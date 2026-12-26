//! TLS record splitting followed by bounded TCP writes. The TLS handshake
//! bytes are preserved; only their record and write boundaries change.
use std::{
    io,
    pin::Pin,
    task::{Context, Poll},
    time::Duration,
};
use tokio::io::AsyncWrite;

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum HelloShape {
    Records,
    Compact,
    /// Keeps the single ClientHello TLS record intact while splitting the
    /// 5-byte TLS record header across TCP writes (2 + 3 bytes) and then
    /// mid-SNI. Bypasses CDN anti-fragmentation RST traps that drop
    /// multi-record ClientHello splits.
    HeaderSplit,
}

impl HelloShape {
    pub fn from_env() -> Option<Self> {
        match std::env::var("AETHER_HELLO_SHAPE").as_deref() {
            Ok("records") => Some(Self::Records),
            Ok("compact") => Some(Self::Compact),
            Ok("header-split") => Some(Self::HeaderSplit),
            _ => None,
        }
    }

    /// Accept complete ClientHello records only. A partial or unrelated TLS
    /// write is left untouched, including any records following ClientHello.
    pub fn encode(self, input: &[u8]) -> Option<Vec<u8>> {
        if input.len() < 9 || input[0] != 22 || input[5] != 1 {
            return None;
        }
        let end = 5 + usize::from(u16::from_be_bytes([input[3], input[4]]));
        if end > input.len() {
            return None;
        }
        let hello_len = 4
            + ((usize::from(input[6]) << 16)
                | (usize::from(input[7]) << 8)
                | usize::from(input[8]));
        if hello_len != end - 5 {
            return None;
        }
        if self == Self::HeaderSplit {
            // Preserve the single TLS record verbatim; PendingHello splits at
            // TCP write boundaries (2, 3, mid-SNI, remainder).
            return Some(input.to_vec());
        }
        let lengths = match self {
            Self::Records => [5, 94, 1],
            Self::Compact => [0, 104, 1],
            Self::HeaderSplit => unreachable!(),
        };
        let limit = match self {
            Self::Records => 355,
            Self::Compact => 1024,
            Self::HeaderSplit => unreachable!(),
        };
        let data = &input[5..end];
        let mut out = Vec::with_capacity(input.len() + 5 * limit.min(data.len() + 1));
        let mut offset = 0;
        for index in 0..limit {
            let length = if index + 1 == limit {
                data.len() - offset
            } else {
                lengths[index.min(2)].min(data.len() - offset)
            };
            out.extend_from_slice(&input[..3]);
            out.extend_from_slice(&(length as u16).to_be_bytes());
            out.extend_from_slice(&data[offset..offset + length]);
            offset += length;
            if offset == data.len() {
                break;
            }
        }
        out.extend_from_slice(&input[end..]);
        Some(out)
    }

    pub fn pending(self, bytes: Vec<u8>) -> PendingHello {
        if self == Self::HeaderSplit {
            let total = bytes.len();
            let rec_end = if total >= 5 {
                (5 + usize::from(u16::from_be_bytes([bytes[3], bytes[4]]))).min(total)
            } else {
                total
            };
            let cut = crate::fragment::sni_host_range(&bytes)
                .map(|(start, end)| start + (end - start).max(2) / 2)
                .filter(|&c| c > 5 && c < rec_end)
                .unwrap_or_else(|| 5 + (rec_end.saturating_sub(5) / 2));
            let mut plan = Vec::with_capacity(4);
            for b in [2usize, 5, cut, total] {
                let clamped = b.min(total);
                if clamped > 0 && plan.last().copied() != Some(clamped) {
                    plan.push(clamped);
                }
            }
            if plan.is_empty() && total > 0 {
                plan.push(total);
            }
            let first = plan.first().copied().unwrap_or(total);
            return PendingHello {
                bytes,
                offset: 0,
                boundary: first,
                chunks: 0,
                limit: plan.len(),
                plan: Some(plan),
                delay_ms: 12,
                delay: None,
            };
        }
        let (first, limit) = match self {
            Self::Records => (109, 355),
            Self::Compact => (114, 11),
            Self::HeaderSplit => unreachable!(),
        };
        let boundary = first.min(bytes.len());
        PendingHello {
            bytes,
            offset: 0,
            boundary,
            chunks: 0,
            limit,
            plan: None,
            delay_ms: 1,
            delay: None,
        }
    }
}

/// Rewritten bytes awaiting transmission. AsyncWrite reports completion only
/// after they drain; a pending BIO write retains its original input for retry.
pub struct PendingHello {
    bytes: Vec<u8>,
    offset: usize,
    boundary: usize,
    chunks: usize,
    limit: usize,
    plan: Option<Vec<usize>>,
    delay_ms: u64,
    delay: Option<Pin<Box<tokio::time::Sleep>>>,
}

impl PendingHello {
    pub fn poll_drain<S: AsyncWrite + Unpin>(
        &mut self,
        stream: &mut S,
        cx: &mut Context<'_>,
    ) -> Poll<io::Result<()>> {
        use std::future::Future;
        while self.offset < self.bytes.len() {
            if let Some(delay) = &mut self.delay {
                if delay.as_mut().poll(cx).is_pending() {
                    return Poll::Pending;
                }
                self.delay = None;
            }
            let written = std::task::ready!(
                Pin::new(&mut *stream).poll_write(cx, &self.bytes[self.offset..self.boundary])
            )?;
            if written == 0 {
                return Poll::Ready(Err(io::ErrorKind::WriteZero.into()));
            }
            self.offset += written;
            if self.offset == self.boundary && self.offset < self.bytes.len() {
                self.chunks += 1;
                self.boundary = if let Some(plan) = &self.plan {
                    plan.get(self.chunks).copied().unwrap_or(self.bytes.len())
                } else if self.chunks + 1 >= self.limit {
                    self.bytes.len()
                } else {
                    self.offset + 1
                };
                self.delay = Some(Box::pin(tokio::time::sleep(Duration::from_millis(
                    self.delay_ms,
                ))));
            }
        }
        Poll::Ready(Ok(()))
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn hello(payload: usize) -> Vec<u8> {
        let mut record = vec![22, 3, 1];
        record.extend_from_slice(&((payload + 4) as u16).to_be_bytes());
        record.extend_from_slice(&[1, 0, (payload >> 8) as u8, payload as u8]);
        record.extend((0..payload).map(|n| n as u8));
        record
    }

    #[test]
    fn splitting_preserves_every_handshake_byte_and_following_records() {
        for shape in [HelloShape::Records, HelloShape::Compact] {
            for size in [1, 100, 1500, 16000] {
                let original = hello(size);
                let suffix = [20, 3, 3, 0, 1, 1];
                let mut input = original.clone();
                input.extend_from_slice(&suffix);
                let out = shape.encode(&input).unwrap();
                let mut at = 0;
                let mut decoded = Vec::new();
                while decoded.len() < original.len() - 5 {
                    assert_eq!(&out[at..at + 3], &original[..3]);
                    let n = usize::from(u16::from_be_bytes([out[at + 3], out[at + 4]]));
                    decoded.extend_from_slice(&out[at + 5..at + 5 + n]);
                    at += 5 + n;
                }
                assert_eq!(decoded, original[5..]);
                assert_eq!(out[at..], suffix);
            }
        }
    }

    #[test]
    fn incomplete_hello_and_application_data_are_never_rewritten() {
        let packet = hello(100);
        for length in 0..packet.len() {
            assert!(HelloShape::Records.encode(&packet[..length]).is_none());
            assert!(HelloShape::HeaderSplit.encode(&packet[..length]).is_none());
        }
        let mut packet = packet;
        packet[0] = 23;
        assert!(HelloShape::Compact.encode(&packet).is_none());
        assert!(HelloShape::HeaderSplit.encode(&packet).is_none());
    }

    #[tokio::test]
    async fn header_split_preserves_record_and_splits_header_and_sni() {
        #[derive(Default)]
        struct Capture {
            chunks: Vec<Vec<u8>>,
        }
        impl AsyncWrite for Capture {
            fn poll_write(
                mut self: Pin<&mut Self>,
                _cx: &mut Context<'_>,
                buf: &[u8],
            ) -> Poll<io::Result<usize>> {
                self.chunks.push(buf.to_vec());
                Poll::Ready(Ok(buf.len()))
            }
            fn poll_flush(self: Pin<&mut Self>, _cx: &mut Context<'_>) -> Poll<io::Result<()>> {
                Poll::Ready(Ok(()))
            }
            fn poll_shutdown(self: Pin<&mut Self>, _cx: &mut Context<'_>) -> Poll<io::Result<()>> {
                Poll::Ready(Ok(()))
            }
        }

        let host = b"www.cloudflare.com";
        let mut sni = vec![0x00];
        sni.extend_from_slice(&(host.len() as u16).to_be_bytes());
        sni.extend_from_slice(host);
        let mut list = (sni.len() as u16).to_be_bytes().to_vec();
        list.extend_from_slice(&sni);
        let mut ext = vec![0x00, 0x00];
        ext.extend_from_slice(&(list.len() as u16).to_be_bytes());
        ext.extend_from_slice(&list);
        let mut body = vec![0x03, 0x03];
        body.extend_from_slice(&[0u8; 32]);
        body.push(0x00);
        body.extend_from_slice(&[0x00, 0x02, 0x13, 0x01, 0x01, 0x00]);
        body.extend_from_slice(&(ext.len() as u16).to_be_bytes());
        body.extend_from_slice(&ext);
        let mut hs = vec![0x01, 0x00, (body.len() >> 8) as u8, body.len() as u8];
        hs.extend_from_slice(&body);
        let mut record = vec![0x16, 0x03, 0x01];
        record.extend_from_slice(&(hs.len() as u16).to_be_bytes());
        record.extend_from_slice(&hs);

        let encoded = HelloShape::HeaderSplit.encode(&record).unwrap();
        assert_eq!(encoded, record);
        let mut pending = HelloShape::HeaderSplit.pending(encoded);
        let mut cap = Capture::default();
        std::future::poll_fn(|cx| pending.poll_drain(&mut cap, cx))
            .await
            .unwrap();
        assert_eq!(cap.chunks.len(), 4);
        assert_eq!(cap.chunks[0].len(), 2);
        assert_eq!(cap.chunks[1].len(), 3);
        let reassembled: Vec<u8> = cap.chunks.into_iter().flatten().collect();
        assert_eq!(reassembled, record);
        let (sni_start, sni_end) = crate::fragment::sni_host_range(&record).unwrap();
        assert!(pending.plan.as_ref().unwrap()[2] > sni_start);
        assert!(pending.plan.as_ref().unwrap()[2] < sni_end);
    }
}
