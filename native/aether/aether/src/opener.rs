use std::net::SocketAddr;
use std::sync::Mutex;
use std::time::{Duration, Instant};

use rand::{Rng, RngExt};
use tokio::net::UdpSocket;

use crate::error::{AetherError, Result};
use crate::quic;

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub(crate) struct Opener {
    stun: bool,
    quic_v2: bool,
}

tokio::task_local! {
    static PROBE_OPENER: Opener;
}

static ADOPTED: Mutex<Option<Opener>> = Mutex::new(None);

pub fn validate(setting: &str) -> Result<()> {
    Opener::parse(setting, true).map(|_| ())
}

impl Opener {
    pub(crate) const NONE: Self = Self {
        stun: false,
        quic_v2: false,
    };

    fn parse(setting: &str, quic_v2: bool) -> Result<Self> {
        let (stun, quic_v2) = match setting.trim().to_ascii_lowercase().as_str() {
            "" | "auto" => (true, quic_v2),
            "stun" => (true, false),
            "quic-v2" => (false, true),
            "off" => (false, false),
            _ => {
                return Err(AetherError::Other(
                    "opener must be auto, stun, quic-v2 or off".into(),
                ));
            }
        };
        Ok(Self { stun, quic_v2 })
    }

    pub(crate) fn current() -> Result<Self> {
        if let Ok(opener) = PROBE_OPENER.try_with(|opener| *opener) {
            return Ok(opener);
        }
        Ok(Self::candidates()?[0])
    }

    pub(crate) fn candidates() -> Result<Vec<Self>> {
        let setting = crate::settings::var("AETHER_OPENER").unwrap_or_default();
        let quic_v2 = quic::quic_v2_bait_enabled();
        let lead = Self::parse(&setting, quic_v2)?;
        if !setting.trim().is_empty() && !setting.trim().eq_ignore_ascii_case("auto") {
            return Ok(vec![lead]);
        }
        let mut choices = vec![lead];
        for choice in ["stun", "quic-v2", "off"] {
            if choice == "quic-v2" && !quic_v2 {
                continue;
            }
            let opener = Self::parse(choice, quic_v2)?;
            if !choices.contains(&opener) {
                choices.push(opener);
            }
        }
        let adopted = *ADOPTED
            .lock()
            .unwrap_or_else(std::sync::PoisonError::into_inner);
        if let Some(index) =
            adopted.and_then(|opener| choices.iter().position(|item| *item == opener))
        {
            choices.swap(0, index);
        }
        Ok(choices)
    }

    pub(crate) fn adopt(self) {
        *ADOPTED
            .lock()
            .unwrap_or_else(std::sync::PoisonError::into_inner) = Some(self);
    }

    pub(crate) async fn during<F: std::future::Future>(self, operation: F) -> F::Output {
        PROBE_OPENER.scope(self, operation).await
    }

    pub(crate) async fn send(
        self,
        socket: &UdpSocket,
        target: SocketAddr,
        wait: Duration,
        tries: usize,
    ) {
        self.send_stun(socket, target).await;
        if self.quic_v2 {
            quic::send_version_bait(socket, target, wait, tries).await;
        }
    }

    async fn send_stun(self, socket: &UdpSocket, target: SocketAddr) {
        if self.stun {
            for check in connectivity_checks() {
                let sent = match socket.peer_addr() {
                    Ok(_) => socket.send(&check).await,
                    Err(_) => socket.send_to(&check, target).await,
                };
                if let Err(error) = sent {
                    log::debug!("[opener] STUN send failed: {error}");
                }
            }
        }
    }
}

const STUN_IDLE_LIMIT: Duration = Duration::from_secs(15);

pub(crate) struct KeptOpen {
    opener: Opener,
    last_packet: Instant,
}

impl KeptOpen {
    pub(crate) fn new(opener: Opener) -> Self {
        Self {
            opener,
            last_packet: Instant::now(),
        }
    }

    pub(crate) async fn before_packet(&mut self, socket: &UdpSocket, target: SocketAddr) {
        let now = Instant::now();
        let idle = now.duration_since(self.last_packet);
        self.last_packet = now;
        if idle >= STUN_IDLE_LIMIT {
            self.opener.send_stun(socket, target).await;
        }
    }
}

// The ICE-style STUN requests below are carried from CluvexStudio/Aether v2.5.0.
const STUN_BINDING_REQUEST: u16 = 0x0001;
const STUN_MAGIC_COOKIE: u32 = 0x2112_a442;
const STUN_FINGERPRINT_MASK: u32 = 0x5354_554e;
const PEER_REFLEXIVE_PRIORITY: u32 = 0x6e7f_1eff;

fn connectivity_checks() -> [Vec<u8>; 2] {
    const ICE_CHARS: &[u8] = b"ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/";
    let mut rng = rand::rng();
    let mut username = [b':'; 9];
    for (at, byte) in username.iter_mut().enumerate() {
        if at != 4 {
            *byte = ICE_CHARS[rng.random_range(0..ICE_CHARS.len())];
        }
    }
    let mut tie_breaker = [0u8; 8];
    rng.fill_bytes(&mut tie_breaker);
    [
        connectivity_check(&username, &tie_breaker),
        connectivity_check(&username, &tie_breaker),
    ]
}

fn connectivity_check(username: &[u8], tie_breaker: &[u8; 8]) -> Vec<u8> {
    let mut rng = rand::rng();
    let mut transaction = [0u8; 12];
    let mut integrity = [0u8; 20];
    rng.fill_bytes(&mut transaction);
    rng.fill_bytes(&mut integrity);

    let mut message = Vec::with_capacity(108);
    message.extend_from_slice(&STUN_BINDING_REQUEST.to_be_bytes());
    message.extend_from_slice(&[0, 0]);
    message.extend_from_slice(&STUN_MAGIC_COOKIE.to_be_bytes());
    message.extend_from_slice(&transaction);
    put_attribute(&mut message, 0x0006, username);
    put_attribute(&mut message, 0xc057, &[0, 1, 0, 10]);
    put_attribute(&mut message, 0x802a, tie_breaker);
    put_attribute(&mut message, 0x0024, &PEER_REFLEXIVE_PRIORITY.to_be_bytes());
    put_attribute(&mut message, 0x0008, &integrity);
    let length = (message.len() - 20 + 8) as u16;
    message[2..4].copy_from_slice(&length.to_be_bytes());
    let fingerprint = crc32(&message) ^ STUN_FINGERPRINT_MASK;
    put_attribute(&mut message, 0x8028, &fingerprint.to_be_bytes());
    message
}

fn put_attribute(message: &mut Vec<u8>, kind: u16, value: &[u8]) {
    message.extend_from_slice(&kind.to_be_bytes());
    message.extend_from_slice(&(value.len() as u16).to_be_bytes());
    message.extend_from_slice(value);
    message.resize(message.len().next_multiple_of(4), 0);
}

fn crc32(data: &[u8]) -> u32 {
    !data.iter().fold(u32::MAX, |crc, byte| {
        (0..8).fold(crc ^ u32::from(*byte), |crc, _| {
            (crc >> 1) ^ (0xedb8_8320 & (crc & 1).wrapping_neg())
        })
    })
}

#[cfg(test)]
mod tests {
    use super::*;

    #[tokio::test]
    async fn a_stun_path_is_refreshed_after_idle_before_quic_sends() {
        let sender = UdpSocket::bind("127.0.0.1:0").await.unwrap();
        let receiver = UdpSocket::bind("127.0.0.1:0").await.unwrap();
        let target = receiver.local_addr().unwrap();
        let mut path = KeptOpen::new(Opener::parse("stun", false).unwrap());
        path.before_packet(&sender, target).await;
        let mut packet = [0; 128];
        assert_eq!(
            receiver.try_recv_from(&mut packet).unwrap_err().kind(),
            std::io::ErrorKind::WouldBlock
        );
        path.last_packet = Instant::now() - STUN_IDLE_LIMIT;
        path.before_packet(&sender, target).await;
        tokio::time::timeout(Duration::from_secs(1), receiver.recv_from(&mut packet))
            .await
            .unwrap()
            .unwrap();
        assert_eq!(&packet[4..8], &STUN_MAGIC_COOKIE.to_be_bytes());
    }

    #[test]
    fn opener_modes_and_legacy_quic_switch() {
        let auto = Opener::parse("auto", true).unwrap();
        assert!(auto.stun && auto.quic_v2);
        assert_eq!(
            Opener::parse("", false).unwrap(),
            Opener::parse("stun", true).unwrap()
        );
        let quic = Opener::parse("quic-v2", false).unwrap();
        assert!(!quic.stun && quic.quic_v2);
        let off = Opener::parse("off", true).unwrap();
        assert!(!off.stun && !off.quic_v2);
        assert!(validate("invalid").is_err());
    }

    #[tokio::test]
    async fn stun_requests_are_sent_to_the_tunnel_peer() {
        let sender = UdpSocket::bind("127.0.0.1:0").await.unwrap();
        let receiver = UdpSocket::bind("127.0.0.1:0").await.unwrap();
        let address = receiver.local_addr().unwrap();
        Opener::parse("stun", false)
            .unwrap()
            .send(&sender, address, Duration::ZERO, 0)
            .await;
        let mut packet = [0; 128];
        for _ in 0..2 {
            let (len, _) =
                tokio::time::timeout(Duration::from_secs(1), receiver.recv_from(&mut packet))
                    .await
                    .unwrap()
                    .unwrap();
            assert_eq!(&packet[..2], &STUN_BINDING_REQUEST.to_be_bytes());
            assert_eq!(&packet[4..8], &STUN_MAGIC_COOKIE.to_be_bytes());
            assert_eq!(
                usize::from(u16::from_be_bytes([packet[2], packet[3]])) + 20,
                len
            );
        }
    }
}
