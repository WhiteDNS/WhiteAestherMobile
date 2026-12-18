//! HTTP/3 handoff adapted from CluvexStudio/Aether v2.5.0 (88393a6).
use std::collections::VecDeque;
use std::net::{IpAddr, Ipv4Addr, SocketAddr, SocketAddrV4};
use std::sync::Arc;
use std::time::{Duration, Instant};

use octets::OctetsMut;
use quiche::h3;
use quiche::h3::NameValue;
use rand::{Rng, RngExt};
use tokio::net::UdpSocket;
use tokio::sync::{mpsc, oneshot};

use crate::consts;
use crate::error::{AetherError, Result};
use crate::masque::{self, CapsuleParser};
use crate::masque_h2::{self, H2TunnelConfig};
use crate::opener::{KeptOpen, Opener};
use crate::quic::{self, AssignedAddr, Control, Internals, TunnelConfig};
use crate::tls::{self, TlsParams};
use crate::upstream::Upstream;

const H2_STARTUP_TIMEOUT: Duration = Duration::from_secs(12);
const OUTER_STARTUP_TIMEOUT: Duration = Duration::from_secs(12);
const HANDSHAKE_TIMEOUT: Duration = Duration::from_secs(10);
const MIGRATE_TIMEOUT: Duration = Duration::from_secs(10);
const MIGRATE_TRY: Duration = Duration::from_millis(1600);
const SETTLE_TIME: Duration = Duration::from_millis(1200);
const BOOTSTRAP_BUDGET: Duration = Duration::from_secs(120);
const MAX_NET_BATCH: usize = 64;
const MAX_TRANSIENT_RECV_ERRORS: u32 = 8;
const TRANSIENT_RECV_BACKOFF: Duration = Duration::from_millis(10);

fn is_transient_socket_error(error: &std::io::Error) -> bool {
    matches!(
        error.kind(),
        std::io::ErrorKind::Interrupted
            | std::io::ErrorKind::ConnectionReset
            | std::io::ErrorKind::ConnectionRefused
    )
}
const MAX_OUTBOUND_BATCH: usize = 64;
const MAX_PENDING_OUTBOUND: usize = 256;
const MAX_PENDING_INBOUND: usize = 512;
const BACKPRESSURE_WAKE: Duration = Duration::from_millis(2);

fn jittered_pad_target(max_dgram: usize) -> usize {
    let hi = max_dgram.saturating_sub(4).min(1150);
    let lo = hi.saturating_sub(64).max(1060.min(hi));
    if hi > lo {
        rand::rng().random_range(lo..=hi)
    } else {
        hi
    }
}

struct ReaderSlot {
    handle: tokio::task::JoinHandle<()>,
    _detour: crate::upstream::DetourGuard,
}

impl Drop for ReaderSlot {
    fn drop(&mut self) {
        self.handle.abort();
    }
}

fn spawn_direct_reader(
    sock: Arc<UdpSocket>,
    actual_local: SocketAddr,
    net_tx: mpsc::Sender<(SocketAddr, Vec<u8>)>,
) -> tokio::task::JoinHandle<()> {
    tokio::spawn(async move {
        let mut buf = vec![0u8; 65535];
        let mut transient_errors = 0u32;
        loop {
            match sock.recv_from(&mut buf).await {
                Ok((n, observed)) => {
                    transient_errors = 0;
                    let from = crate::upstream::real_source(actual_local, observed);
                    if net_tx.send((from, buf[..n].to_vec())).await.is_err() {
                        break;
                    }
                    let mut drained = 1usize;
                    while drained < MAX_NET_BATCH {
                        match sock.try_recv_from(&mut buf) {
                            Ok((n2, obs2)) => {
                                let from2 = crate::upstream::real_source(actual_local, obs2);
                                if net_tx.send((from2, buf[..n2].to_vec())).await.is_err() {
                                    return;
                                }
                                drained += 1;
                            }
                            Err(_) => break,
                        }
                    }
                }
                Err(e)
                    if is_transient_socket_error(&e)
                        && transient_errors < MAX_TRANSIENT_RECV_ERRORS =>
                {
                    transient_errors += 1;
                    tokio::time::sleep(TRANSIENT_RECV_BACKOFF).await;
                }
                Err(_) => break,
            }
        }
    })
}

#[derive(Clone)]
enum Via {
    Region(String),
    Proxy(Upstream),
}

fn parse(raw: &str) -> Result<Option<Via>> {
    if raw.len() > 4096 || raw.chars().any(char::is_control) {
        return Err(AetherError::Other(
            "invalid handshake-via helper value".into(),
        ));
    }
    let value = raw.trim();
    if value.is_empty() {
        return Ok(None);
    }
    if value.len() == 2 && value.bytes().all(|byte| byte.is_ascii_alphabetic()) {
        return Ok(Some(Via::Region(value.to_ascii_uppercase())));
    }
    Upstream::parse(value)
        .map(|proxy| Some(Via::Proxy(proxy)))
        .map_err(|_| {
            AetherError::Other(
                "handshake-via requires a two-letter region or a valid SOCKS5/HTTP proxy".into(),
            )
        })
}

fn setting() -> Result<Option<Via>> {
    parse(&std::env::var("AETHER_HANDSHAKE_VIA").unwrap_or_default())
}

pub(crate) fn enabled() -> bool {
    std::env::var("AETHER_HANDSHAKE_VIA").is_ok_and(|value| !value.trim().is_empty())
}

pub fn validate_options(
    raw: &str,
    supports_h3: bool,
    ipv6_only: bool,
    has_upstream: bool,
) -> Result<()> {
    let Some(via) = parse(raw)? else {
        return Ok(());
    };
    if !supports_h3 || ipv6_only {
        return Err(AetherError::Other(
            "handshake-via requires an HTTP/3 tunnel and an IPv4 gateway".into(),
        ));
    }
    if matches!(via, Via::Proxy(_)) && has_upstream {
        return Err(AetherError::Other(
            "handshake-via with a proxy cannot be combined with an upstream proxy".into(),
        ));
    }
    if matches!(via, Via::Region(_)) && cfg!(target_os = "android") {
        return Err(AetherError::Other(
            "handshake-via on Android requires a proxy URL".into(),
        ));
    }
    Ok(())
}

pub(crate) fn validate_current() -> Result<()> {
    validate_options(
        &std::env::var("AETHER_HANDSHAKE_VIA").unwrap_or_default(),
        !masque_h2::enabled(),
        matches!(
            crate::prober::IpScan::parse(&std::env::var("AETHER_IP").unwrap_or_default()),
            crate::prober::IpScan::V6
        ),
        crate::upstream::configured().is_some(),
    )?;
    if enabled() {
        if matches!(
            crate::tor::mode(),
            crate::tor::Mode::Only | crate::tor::Mode::Reverse
        ) || matches!(
            crate::psiphon::mode(),
            crate::psiphon::Mode::Only | crate::psiphon::Mode::Reverse
        ) {
            return Err(AetherError::Other(
                "handshake-via requires an outer HTTP/3 tunnel".into(),
            ));
        }
        if let Ok(protocol) = std::env::var("AETHER_PROTOCOL") {
            check_protocol(crate::Protocol::parse(&protocol))?;
        }
    }
    Ok(())
}

pub(crate) fn check_protocol(protocol: crate::Protocol) -> Result<()> {
    if enabled()
        && matches!(
            protocol,
            crate::Protocol::WireGuard | crate::Protocol::WarpInWarp
        )
    {
        return Err(AetherError::Other(format!(
            "handshake-via requires an outer HTTP/3 tunnel (selected {})",
            protocol.label()
        )));
    }
    Ok(())
}

pub(crate) fn startup_budget(default: Duration) -> Duration {
    match setting() {
        Ok(Some(Via::Region(_))) => default.max(crate::psiphon::ready_timeout() + BOOTSTRAP_BUDGET),
        Ok(Some(Via::Proxy(_))) => default.max(BOOTSTRAP_BUDGET),
        _ => default,
    }
}

struct Helper {
    upstream: Upstream,
    _psiphon: crate::psiphon::Running,
    _carrier: Option<Carrier>,
    _state_permit: tokio::sync::SemaphorePermit<'static>,
}

struct Carrier {
    url: String,
    _ctrl: mpsc::Sender<Control>,
    _tasks: crate::TaskGuard,
}

fn ip_checksum(data: &[u8]) -> u16 {
    let mut sum = 0u32;
    let mut i = 0;
    while i + 1 < data.len() {
        sum += u16::from_be_bytes([data[i], data[i + 1]]) as u32;
        i += 2;
    }
    if i < data.len() {
        sum += (data[i] as u32) << 8;
    }
    while (sum >> 16) != 0 {
        sum = (sum & 0xffff) + (sum >> 16);
    }
    !(sum as u16)
}

fn build_ipv4_udp(
    src_ip: Ipv4Addr,
    src_port: u16,
    dst_ip: Ipv4Addr,
    dst_port: u16,
    payload: &[u8],
) -> Vec<u8> {
    let udp_len = (8 + payload.len()) as u16;
    let total_len = 20 + udp_len;
    let mut pkt = vec![0u8; total_len as usize];
    pkt[0] = 0x45;
    pkt[2..4].copy_from_slice(&total_len.to_be_bytes());
    let id: u16 = rand::rng().random();
    pkt[4..6].copy_from_slice(&id.to_be_bytes());
    pkt[6] = 0x40;
    pkt[8] = 64;
    pkt[9] = 17;
    pkt[12..16].copy_from_slice(&src_ip.octets());
    pkt[16..20].copy_from_slice(&dst_ip.octets());
    let csum = ip_checksum(&pkt[..20]);
    pkt[10..12].copy_from_slice(&csum.to_be_bytes());

    pkt[20..22].copy_from_slice(&src_port.to_be_bytes());
    pkt[22..24].copy_from_slice(&dst_port.to_be_bytes());
    pkt[24..26].copy_from_slice(&udp_len.to_be_bytes());
    pkt[28..].copy_from_slice(payload);

    let mut pseudo = Vec::with_capacity(12 + udp_len as usize);
    pseudo.extend_from_slice(&src_ip.octets());
    pseudo.extend_from_slice(&dst_ip.octets());
    pseudo.push(0);
    pseudo.push(17);
    pseudo.extend_from_slice(&udp_len.to_be_bytes());
    pseudo.extend_from_slice(&pkt[20..]);
    let mut ucsum = ip_checksum(&pseudo);
    if ucsum == 0 {
        ucsum = 0xffff;
    }
    pkt[26..28].copy_from_slice(&ucsum.to_be_bytes());
    pkt
}

fn parse_ipv4_udp(pkt: &[u8]) -> Option<(Ipv4Addr, u16, Ipv4Addr, u16, &[u8])> {
    if pkt.len() < 28 || (pkt[0] >> 4) != 4 || pkt[9] != 17 {
        return None;
    }
    let ihl = ((pkt[0] & 0x0f) as usize) * 4;
    if ihl < 20 || pkt.len() < ihl + 8 {
        return None;
    }
    let src_ip = Ipv4Addr::new(pkt[12], pkt[13], pkt[14], pkt[15]);
    let dst_ip = Ipv4Addr::new(pkt[16], pkt[17], pkt[18], pkt[19]);
    let src_port = u16::from_be_bytes([pkt[ihl], pkt[ihl + 1]]);
    let dst_port = u16::from_be_bytes([pkt[ihl + 2], pkt[ihl + 3]]);
    let udp_len = u16::from_be_bytes([pkt[ihl + 4], pkt[ihl + 5]]) as usize;
    if udp_len < 8 || pkt.len() < ihl + udp_len {
        return None;
    }
    Some((
        src_ip,
        src_port,
        dst_ip,
        dst_port,
        &pkt[ihl + 8..ihl + udp_len],
    ))
}

fn build_padded_dns_probe(local_v4: Ipv4Addr, target_ip_len: usize) -> Vec<u8> {
    let mut dns = Vec::with_capacity(target_ip_len);
    let tx_id: u16 = rand::rng().random();
    dns.extend_from_slice(&tx_id.to_be_bytes());
    dns.extend_from_slice(&[0x01, 0x00, 0x00, 0x01, 0x00, 0x00, 0x00, 0x00, 0x00, 0x01]);
    dns.push(10);
    dns.extend_from_slice(b"cloudflare");
    dns.push(3);
    dns.extend_from_slice(b"com");
    dns.push(0);
    dns.extend_from_slice(&[0x00, 0x01, 0x00, 0x01]);

    let min_opt_overhead = 15usize;
    let max_udp_payload = target_ip_len.saturating_sub(28);
    let pad_bytes = max_udp_payload.saturating_sub(dns.len() + min_opt_overhead);
    let rdlen = (4 + pad_bytes) as u16;
    dns.push(0x00);
    dns.extend_from_slice(&41u16.to_be_bytes());
    dns.extend_from_slice(&1232u16.to_be_bytes());
    dns.extend_from_slice(&[0x00, 0x00, 0x00, 0x00]);
    dns.extend_from_slice(&rdlen.to_be_bytes());
    dns.extend_from_slice(&12u16.to_be_bytes());
    dns.extend_from_slice(&(pad_bytes as u16).to_be_bytes());
    dns.resize(dns.len() + pad_bytes, 0);

    let src_port = 40_000 + (rand::rng().random::<u16>() % 20_000);
    build_ipv4_udp(local_v4, src_port, Ipv4Addr::new(1, 1, 1, 1), 53, &dns)
}

fn encode_ip_datagram_into(stream_id: u64, ip_packet: &[u8], out: &mut Vec<u8>) -> Result<()> {
    let qsid = masque::quarter_stream_id(stream_id);
    let ctx = consts::CONNECT_IP_CONTEXT_ID;
    let total = octets::varint_len(qsid) + octets::varint_len(ctx) + ip_packet.len();
    out.resize(total, 0);
    let mut b = OctetsMut::with_slice(out);
    b.put_varint(qsid)
        .map_err(|e| AetherError::Masque(format!("dgram encode: {e:?}")))?;
    b.put_varint(ctx)
        .map_err(|e| AetherError::Masque(format!("dgram encode: {e:?}")))?;
    b.put_bytes(ip_packet)
        .map_err(|e| AetherError::Masque(format!("dgram encode: {e:?}")))?;
    Ok(())
}

async fn bind_direct_udp(peer: SocketAddr) -> Result<UdpSocket> {
    quic::bind_udp_fast(quic::bind_addr_for(&peer)).await
}

struct BootstrapH2 {
    outbound_tx: mpsc::Sender<Vec<u8>>,
    inbound_rx: mpsc::Receiver<Vec<u8>>,
    ctrl_tx: mpsc::Sender<Control>,
    task: tokio::task::JoinHandle<Result<()>>,
}

impl BootstrapH2 {
    async fn close_gracefully(mut self) {
        let _ = self.ctrl_tx.try_send(Control::Close);
        let _ = tokio::time::timeout(Duration::from_millis(250), &mut self.task).await;
        self.task.abort();
    }
}

impl Drop for BootstrapH2 {
    fn drop(&mut self) {
        self.task.abort();
    }
}

async fn open_carrier(cfg: &TunnelConfig) -> Result<Carrier> {
    let mut tasks = crate::TaskGuard::new();
    let (chans, internals) = quic::channels();
    let quic::Channels {
        outbound_tx,
        inbound_rx,
        ctrl_tx,
    } = chans;
    let (outer_ready_tx, outer_ready_rx) = oneshot::channel();
    let outer_cfg = TunnelConfig {
        peer: cfg.peer,
        sni: cfg.sni.clone(),
        authority: cfg.authority.clone(),
        path: cfg.path.clone(),
        cert_pem: cfg.cert_pem.clone(),
        key_pem: cfg.key_pem.clone(),
        ech_config_list: cfg.ech_config_list.clone(),
        noize: cfg.noize.clone(),
        local_ipv4: cfg.local_ipv4,
        quiet: true,
        max_datagram: cfg.max_datagram,
        version_bait: cfg.version_bait,
    };
    let stack = crate::netstack::spawn(
        &format!("{}/32", cfg.local_ipv4),
        "2606:4700:110::2/128",
        1280,
        inbound_rx,
        outbound_tx,
    )?;
    let (addr_tx, mut addr_rx) = mpsc::channel::<AssignedAddr>(8);
    let bridge_stack = stack.clone();
    let addr_task = tokio::spawn(async move {
        while let Some(a) = addr_rx.recv().await {
            match a.ip {
                IpAddr::V4(v4) => {
                    let _ = bridge_stack.set_addrs(Some((v4, a.prefix)), None).await;
                }
                IpAddr::V6(v6) => {
                    let _ = bridge_stack.set_addrs(None, Some((v6, a.prefix))).await;
                }
            }
        }
    });
    tasks.push(addr_task.abort_handle());
    let outer_task = tokio::spawn(quic::run(
        outer_cfg,
        internals,
        Some(addr_tx),
        Some(outer_ready_tx),
    ));
    tasks.push(outer_task.abort_handle());
    tokio::time::timeout(OUTER_STARTUP_TIMEOUT, outer_ready_rx)
        .await
        .map_err(|_| {
            AetherError::Masque(format!(
                "handoff: the tunnel to {} that psiphon would start through timed out",
                cfg.peer
            ))
        })?
        .map_err(|_| {
            AetherError::Masque(format!(
                "handoff: the tunnel to {} that psiphon would start through carried no data",
                cfg.peer
            ))
        })?;
    let listener = crate::socks::bind_listener(
        "handoff socks5",
        SocketAddr::new(IpAddr::V4(Ipv4Addr::LOCALHOST), 0),
    )
    .await?;
    let outer_addr = listener.local_addr()?;
    let socks_task = tokio::spawn(async move {
        let _ = crate::socks::serve_private(listener, stack).await;
    });
    tasks.push(socks_task.abort_handle());
    Ok(Carrier {
        url: format!("socks5://{outer_addr}"),
        _ctrl: ctrl_tx,
        _tasks: tasks,
    })
}

async fn open_region_helper(cfg: &TunnelConfig, region: &str) -> Result<Helper> {
    // Regional helpers use the same Psiphon state files across gateway attempts.
    static REGION_STARTUP: tokio::sync::Semaphore = tokio::sync::Semaphore::const_new(1);
    let state_permit = REGION_STARTUP
        .acquire()
        .await
        .map_err(|_| AetherError::Cancelled)?;
    let (psiphon_upstream, carrier) = match crate::upstream::configured() {
        Some(existing) => (Some(existing.psiphon_url()), None),
        None => match open_carrier(cfg).await {
            Ok(carrier) => (Some(carrier.url.clone()), Some(carrier)),
            Err(error) => {
                log::warn!("[-] {error}; psiphon starts straight from this line instead");
                (None, None)
            }
        },
    };

    let base = std::env::var("AETHER_CONFIG").unwrap_or_else(|_| "aether.toml".to_string());
    let state = crate::psiphon::state_dir(&base).join("handshake");
    log::info!("[*] [handoff] starting psiphon in {region} for the handshake");
    let running = crate::psiphon::start_for_region(&state, psiphon_upstream, region).await?;
    let address = crate::socks::dialable(running.socks);
    let upstream = Upstream::parse(&format!("socks5://{address}"))?;
    log::info!("[+] [handoff] psiphon in {region} is up on {address}");
    Ok(Helper {
        upstream,
        _psiphon: running,
        _carrier: carrier,
        _state_permit: state_permit,
    })
}

async fn open_bootstrap_h2(cfg: &TunnelConfig, upstream: Upstream) -> Result<BootstrapH2> {
    let fallback: IpAddr = "162.159.199.2".parse().expect("a static edge");
    let mut candidates = Vec::new();
    for port in [443u16, 8443, 4443, 8095] {
        for ip in [cfg.peer.ip(), fallback] {
            let candidate = SocketAddr::new(ip, port);
            if !candidates.contains(&candidate) {
                candidates.push(candidate);
            }
        }
    }

    let mut last_err = AetherError::Masque("handoff: no bootstrap tunnel came up".into());
    for (idx, h2_peer) in candidates.into_iter().enumerate() {
        let (chans, internals) = quic::channels();
        let (ready_tx, ready_rx) = oneshot::channel();
        let h2_cfg = H2TunnelConfig {
            peer: h2_peer,
            sni: cfg.sni.clone(),
            authority: cfg.authority.clone(),
            path: cfg.path.clone(),
            cert_pem: cfg.cert_pem.clone(),
            key_pem: cfg.key_pem.clone(),
            local_ipv4: cfg.local_ipv4,
            quiet: true,
            pin_endpoint: true,
            expected_pins: consts::masque_pins()
                .iter()
                .map(|pin| pin.to_vec())
                .collect(),
            ech_config_list: cfg.ech_config_list.clone(),
        };
        let task = tokio::spawn(crate::upstream::through(
            upstream.clone(),
            masque_h2::run(h2_cfg, internals, None, Some(ready_tx)),
        ));
        let mut bootstrap = BootstrapH2 {
            outbound_tx: chans.outbound_tx,
            inbound_rx: chans.inbound_rx,
            ctrl_tx: chans.ctrl_tx,
            task,
        };
        let failed = match tokio::time::timeout(H2_STARTUP_TIMEOUT, ready_rx).await {
            Ok(Ok(_)) => return Ok(bootstrap),
            Ok(Err(_)) => {
                let ended = Duration::from_millis(250);
                match tokio::time::timeout(ended, &mut bootstrap.task).await {
                    Ok(Ok(Err(e))) => format!("failed: {e}"),
                    _ => "ended before it was up".to_string(),
                }
            }
            Err(_) => "timed out".to_string(),
        };
        last_err = AetherError::Masque(format!(
            "handoff: the bootstrap tunnel to {h2_peer} {failed}"
        ));
        if idx == 0 {
            tokio::time::sleep(Duration::from_millis(250)).await;
        }
    }
    Err(last_err)
}

fn poll_h3(
    conn: &mut quiche::Connection,
    h3c: &mut h3::Connection,
    req_stream: u64,
    capsules: &mut CapsuleParser,
    addr_tx: &Option<mpsc::Sender<AssignedAddr>>,
    quiet: bool,
    body: &mut [u8],
) -> Result<bool> {
    let mut got_200 = false;
    loop {
        match h3c.poll(conn) {
            Ok((stream_id, h3::Event::Headers { list, .. })) => {
                for h in &list {
                    if h.name() == b":status" {
                        let status = String::from_utf8_lossy(h.value()).to_string();
                        quic::log_or_debug(quiet, format!("[handoff] connect-ip status: {status}"));
                        if stream_id == req_stream {
                            if status.starts_with('2') {
                                got_200 = true;
                            } else {
                                return Err(AetherError::Masque(format!(
                                    "the edge refused connect-ip with status {status}"
                                )));
                            }
                        }
                    }
                }
            }
            Ok((stream_id, h3::Event::Data)) => {
                if stream_id != req_stream {
                    continue;
                }
                while let Ok(n) = h3c.recv_body(conn, stream_id, body) {
                    if n == 0 {
                        break;
                    }
                    capsules.push(&body[..n]);
                }
                quic::drain_capsules(capsules, addr_tx);
            }
            Ok((stream_id, h3::Event::Finished)) if stream_id == req_stream => {
                return Err(AetherError::Masque(
                    "the edge closed the connect-ip stream".into(),
                ));
            }
            Ok((stream_id, h3::Event::Reset(code))) if stream_id == req_stream => {
                return Err(AetherError::Masque(format!(
                    "the edge reset the connect-ip stream (code 0x{code:x})"
                )));
            }
            Ok(_) => {}
            Err(h3::Error::Done) => break,
            Err(e) => return Err(AetherError::H3(e)),
        }
    }
    Ok(got_200)
}

fn drain_pending_outbound(
    conn: &mut quiche::Connection,
    req_stream: u64,
    pending: &mut VecDeque<Vec<u8>>,
    enc_buf: &mut Vec<u8>,
) {
    while let Some(ip_packet) = pending.pop_front() {
        if encode_ip_datagram_into(req_stream, &ip_packet, enc_buf).is_err() {
            continue;
        }
        match conn.dgram_send(enc_buf) {
            Ok(()) => {}
            Err(quiche::Error::Done) => {
                pending.push_front(ip_packet);
                break;
            }
            Err(_) => {}
        }
    }
}

fn drain_pending_inbound(
    pending: &mut VecDeque<Vec<u8>>,
    inbound_tx: &mpsc::Sender<Vec<u8>>,
) -> bool {
    while let Some(pkt) = pending.pop_front() {
        match inbound_tx.try_send(pkt) {
            Ok(()) => {}
            Err(mpsc::error::TrySendError::Full(returned)) => {
                pending.push_front(returned);
                return true;
            }
            Err(mpsc::error::TrySendError::Closed(_)) => {
                pending.clear();
                return false;
            }
        }
    }
    false
}

fn drain_datagrams(
    conn: &mut quiche::Connection,
    req_stream: u64,
    inbound_tx: &mpsc::Sender<Vec<u8>>,
    pending_inbound: &mut VecDeque<Vec<u8>>,
    buf: &mut [u8],
) -> bool {
    let mut delivered = false;
    let mut backpressured = drain_pending_inbound(pending_inbound, inbound_tx);

    while pending_inbound.len() < MAX_PENDING_INBOUND {
        match conn.dgram_recv(buf) {
            Ok(n) => {
                if let Ok(Some(ip_packet)) = masque::decode_ip_datagram(&buf[..n], req_stream) {
                    delivered = true;
                    if backpressured {
                        pending_inbound.push_back(ip_packet);
                        continue;
                    }
                    match inbound_tx.try_send(ip_packet) {
                        Ok(()) => {}
                        Err(mpsc::error::TrySendError::Full(returned)) => {
                            pending_inbound.push_back(returned);
                            backpressured = true;
                        }
                        Err(mpsc::error::TrySendError::Closed(_)) => return delivered,
                    }
                }
            }
            Err(quiche::Error::Done) | Err(_) => break,
        }
    }
    delivered
}

async fn flush_direct(
    conn: &mut quiche::Connection,
    sock: &Arc<UdpSocket>,
    active_local: SocketAddr,
    out: &mut [u8],
    kept: &mut KeptOpen,
) -> Result<usize> {
    let mut total = 0usize;
    loop {
        match conn.send(out) {
            Ok((write, send_info)) => {
                let to = crate::upstream::relay_target(active_local, send_info.to);
                kept.before_packet(sock, to).await;
                sock.send_to(&out[..write], to).await?;
                total += write;
            }
            Err(quiche::Error::Done) => break,
            Err(e) => return Err(AetherError::Quic(e)),
        }
    }
    Ok(total)
}

pub(crate) async fn run(
    mut cfg: TunnelConfig,
    internals: Internals,
    addr_tx: Option<mpsc::Sender<AssignedAddr>>,
    ready_tx: Option<oneshot::Sender<bool>>,
) -> Result<()> {
    let Some(via) = setting()?.filter(|_| cfg.version_bait) else {
        return quic::run(cfg, internals, addr_tx, ready_tx).await;
    };
    validate_current()?;
    if cfg.peer.is_ipv6() {
        return Err(AetherError::Other(
            "handshake-via requires an IPv4 gateway".into(),
        ));
    }
    if crate::upstream::configured().is_some_and(|proxy| proxy.kind == crate::upstream::Kind::Http)
    {
        return Err(AetherError::Other(
            "handoff traffic needs a UDP-capable upstream proxy".into(),
        ));
    }

    static STARTUPS: tokio::sync::Semaphore = tokio::sync::Semaphore::const_new(2);
    let permit = STARTUPS
        .acquire()
        .await
        .map_err(|_| AetherError::Cancelled)?;
    let (upstream, helper) = match via {
        Via::Proxy(proxy) => (proxy, None),
        Via::Region(region) => {
            let helper = open_region_helper(&cfg, &region).await?;
            (helper.upstream.clone(), Some(helper))
        }
    };
    let h2 = open_bootstrap_h2(&cfg, upstream).await?;
    if cfg.ech_config_list.is_some() {
        if let Some(fresh) = tls::session_ech() {
            cfg.ech_config_list = Some(fresh);
        }
    }
    run_with_bootstrap(cfg, internals, addr_tx, ready_tx, h2, permit, helper).await
}

pub(crate) async fn verify(p: &quic::VerifyParams) -> Result<Duration> {
    let started = Instant::now();
    let budget = startup_budget(p.timeout);
    let (_channels, internals) = quic::channels();
    let (ready, confirmed) = oneshot::channel();
    let cfg = TunnelConfig {
        peer: p.peer,
        sni: p.sni.clone(),
        authority: p.authority.clone(),
        path: p.path.clone(),
        cert_pem: p.cert_pem.clone(),
        key_pem: p.key_pem.clone(),
        ech_config_list: p.ech_config_list.clone(),
        noize: p.noize.clone(),
        local_ipv4: p.local_ipv4,
        quiet: true,
        max_datagram: quic::MAX_DATAGRAM_SIZE,
        version_bait: true,
    };
    tokio::select! {
        biased;
        result = run(cfg, internals, None, Some(ready)) => {
            result?;
            Err(AetherError::Masque("handoff probe closed before validation".into()))
        }
        answer = confirmed => {
            answer.map_err(|_| AetherError::Masque("handoff probe ended before validation".into()))?;
            Ok(started.elapsed())
        }
        _ = tokio::time::sleep(budget) => Err(AetherError::Masque("handoff probe timed out".into())),
    }
}

async fn run_with_bootstrap(
    cfg: TunnelConfig,
    internals: Internals,
    addr_tx: Option<mpsc::Sender<AssignedAddr>>,
    ready_tx: Option<oneshot::Sender<bool>>,
    mut h2: BootstrapH2,
    permit: tokio::sync::SemaphorePermit<'_>,
    helper: Option<Helper>,
) -> Result<()> {
    let peer = cfg.peer;
    let peer_v4 = match peer.ip() {
        IpAddr::V4(v4) => v4,
        IpAddr::V6(_) => {
            return Err(AetherError::Masque(
                "handoff: the gateway must be IPv4".into(),
            ));
        }
    };
    let peer_port = peer.port();
    let quiet = cfg.quiet;
    let opener = Opener::current()?;
    let inner_port: u16 = 40_000 + (rand::rng().random::<u16>() % 20_000);
    let logical_local = SocketAddr::V4(SocketAddrV4::new(cfg.local_ipv4, inner_port));

    let mut config = tls::build_config(&TlsParams {
        cert_pem: &cfg.cert_pem,
        key_pem: &cfg.key_pem,
        pin_endpoint: true,
        expected_pins: &consts::masque_pins(),
    })?;
    let datagram = cfg.datagram_budget();
    config.set_max_send_udp_payload_size(datagram);
    config.set_max_recv_udp_payload_size(datagram);
    config.set_disable_active_migration(false);

    let mut current_ech = cfg.ech_config_list.clone();
    let mut ech_retried = false;

    let open_conn =
        |config: &mut quiche::Config, ech: Option<&[u8]>| -> Result<quiche::Connection> {
            let mut scid_bytes = [0u8; 16];
            rand::rng().fill_bytes(&mut scid_bytes);
            let scid = quiche::ConnectionId::from_ref(&scid_bytes);
            let mut c = quiche::connect(Some(&cfg.sni), &scid, logical_local, peer, config)?;
            tls::prepare_quic(&mut c)?;
            if let Some(e) = ech {
                tls::inject_ech(&mut c, e)?;
            }
            Ok(c)
        };
    let mut conn = open_conn(&mut config, current_ech.as_deref())?;

    let h3_config = h3::Config::new()?;
    let mut h3_conn: Option<h3::Connection> = None;
    let mut req_stream: Option<u64> = None;
    let mut connect_200 = false;
    let mut capsules = CapsuleParser::new();
    let mut h3_body_buf = vec![0u8; 65535];
    let mut tx_out_buf = vec![0u8; datagram];
    let mut dgram_buf = vec![0u8; 65535];
    let mut enc_buf = Vec::with_capacity(datagram);

    let hs_deadline = Instant::now() + HANDSHAKE_TIMEOUT;
    while Instant::now() < hs_deadline && !connect_200 {
        while let Ok((w, _)) = conn.send(&mut tx_out_buf) {
            let ip_pkt = build_ipv4_udp(
                cfg.local_ipv4,
                inner_port,
                peer_v4,
                peer_port,
                &tx_out_buf[..w],
            );
            if h2.outbound_tx.send(ip_pkt).await.is_err() {
                h2.close_gracefully().await;
                return Err(AetherError::Masque(
                    "handoff: the bootstrap tunnel closed during the quic handshake".into(),
                ));
            }
        }

        let wait = conn
            .timeout()
            .unwrap_or(Duration::from_millis(30))
            .min(Duration::from_millis(50));
        match tokio::time::timeout(wait, h2.inbound_rx.recv()).await {
            Ok(Some(ip_pkt)) => {
                if let Some((src, sp, _, dp, payload)) = parse_ipv4_udp(&ip_pkt) {
                    if src == peer_v4 && sp == peer_port && dp == inner_port {
                        let mut p = payload.to_vec();
                        let _ = conn.recv(
                            &mut p,
                            quiche::RecvInfo {
                                from: peer,
                                to: logical_local,
                            },
                        );
                    }
                }
            }
            Ok(None) => {
                return Err(AetherError::Masque(
                    "handoff: the bootstrap tunnel closed before connect-ip".into(),
                ));
            }
            Err(_) => {
                conn.on_timeout();
            }
        }

        if conn.is_established() && h3_conn.is_none() {
            if cfg.ech_config_list.is_some() && !tls::ech_accepted(&mut conn) {
                return Err(AetherError::Ech("the handshake went without ECH".into()));
            }
            quic::log_or_debug(
                quiet,
                "[handoff] quic handshake done through the helper".to_string(),
            );
            let mut h3c = h3::Connection::with_transport(&mut conn, &h3_config)?;
            let headers = masque::connect_ip_request(&cfg.authority, &cfg.path);
            let sid = h3c.send_request(&mut conn, &headers, false)?;
            req_stream = Some(sid);
            h3_conn = Some(h3c);
        }

        if let (Some(h3c), Some(sid)) = (h3_conn.as_mut(), req_stream) {
            if poll_h3(
                &mut conn,
                h3c,
                sid,
                &mut capsules,
                &addr_tx,
                quiet,
                &mut h3_body_buf,
            )? {
                connect_200 = true;
            }
        }

        if (conn.is_draining() || conn.is_closed())
            && !ech_retried
            && current_ech.is_some()
            && tls::ech_rejected(&conn)
        {
            if let Some(retry) = tls::extract_ech_retry_configs(&mut conn) {
                log::warn!(
                    "[handoff] ech_required: retrying the handshake with the server's retry_configs ({} bytes)",
                    retry.len()
                );
                tls::adopt_ech_retry(&retry);
                ech_retried = true;
                current_ech = Some(retry);
                conn = open_conn(&mut config, current_ech.as_deref())?;
                h3_conn = None;
                req_stream = None;
                capsules = CapsuleParser::new();
                continue;
            }
        }

        if conn.is_closed() {
            h2.close_gracefully().await;
            return Err(AetherError::Masque(
                "handoff: the quic connection closed during the handshake".into(),
            ));
        }
    }

    if !connect_200 {
        h2.close_gracefully().await;
        return Err(AetherError::Masque(
            "handoff: the quic handshake through the helper timed out".into(),
        ));
    }

    let Some(sid) = req_stream else {
        h2.close_gracefully().await;
        return Err(AetherError::Masque("handoff: no connect-ip stream".into()));
    };
    let Some(mut h3c) = h3_conn else {
        h2.close_gracefully().await;
        return Err(AetherError::Masque("handoff: no h3 connection".into()));
    };

    {
        let settle_probe = masque::build_dns_probe_packet(cfg.local_ipv4);
        if encode_ip_datagram_into(sid, &settle_probe, &mut enc_buf).is_ok() {
            let _ = conn.dgram_send(&enc_buf);
        }
        let settle_deadline = Instant::now() + SETTLE_TIME;
        let mut settled = false;
        while Instant::now() < settle_deadline && !settled {
            while let Ok((w, _)) = conn.send(&mut tx_out_buf) {
                let ip_pkt = build_ipv4_udp(
                    cfg.local_ipv4,
                    inner_port,
                    peer_v4,
                    peer_port,
                    &tx_out_buf[..w],
                );
                if h2.outbound_tx.send(ip_pkt).await.is_err() {
                    break;
                }
            }
            let wait = conn
                .timeout()
                .unwrap_or(Duration::from_millis(30))
                .min(Duration::from_millis(50));
            match tokio::time::timeout(wait, h2.inbound_rx.recv()).await {
                Ok(Some(ip_pkt)) => {
                    if let Some((src, sp, _, dp, payload)) = parse_ipv4_udp(&ip_pkt) {
                        if src == peer_v4 && sp == peer_port && dp == inner_port {
                            let mut p = payload.to_vec();
                            let _ = conn.recv(
                                &mut p,
                                quiche::RecvInfo {
                                    from: peer,
                                    to: logical_local,
                                },
                            );
                        }
                    }
                }
                Ok(None) => break,
                Err(_) => conn.on_timeout(),
            }
            while let Ok(dn) = conn.dgram_recv(&mut dgram_buf) {
                if let Ok(Some(_)) = masque::decode_ip_datagram(&dgram_buf[..dn], sid) {
                    settled = true;
                }
            }
        }
    }

    let max_dgram = conn
        .dgram_max_writable_len()
        .unwrap_or_else(|| datagram.saturating_sub(64));
    let pad_target = jittered_pad_target(max_dgram);
    let padded_probe = build_padded_dns_probe(cfg.local_ipv4, pad_target);
    let mut rbuf = vec![0u8; 65535];
    let mut h2_open = true;
    let mig_deadline = Instant::now() + MIGRATE_TIMEOUT;

    let (direct_sock, direct_detour, active_local, mut kept) = loop {
        let direct_sock = bind_direct_udp(peer).await?;
        let direct_detour = crate::upstream::attach_detour(&direct_sock, peer).await?;
        let active_local = direct_sock.local_addr()?;
        opener
            .send(
                &direct_sock,
                crate::upstream::relay_target(active_local, peer),
                quic::QUIC_V2_BAIT_WAIT,
                1,
            )
            .await;
        let mut kept = KeptOpen::new(opener);
        let direct_sock = Arc::new(direct_sock);

        let _ = conn.send_ack_eliciting();
        if encode_ip_datagram_into(sid, &padded_probe, &mut enc_buf).is_ok() {
            let _ = conn.dgram_send(&enc_buf);
        }
        let _ = flush_direct(
            &mut conn,
            &direct_sock,
            active_local,
            &mut tx_out_buf,
            &mut kept,
        )
        .await?;

        let mut direct_rx_accepted = 0usize;
        let mut direct_dgram_confirmed = false;
        let mut last_probe = Instant::now();
        let mut probe_attempt: u32 = 0;
        let mut transient_recv_errors = 0u32;
        let try_deadline = Instant::now() + MIGRATE_TRY;

        while Instant::now() < mig_deadline
            && (direct_rx_accepted > 0 || Instant::now() < try_deadline)
        {
            if last_probe.elapsed() >= Duration::from_millis(450) {
                probe_attempt = probe_attempt.wrapping_add(1);
                let _ = conn.send_ack_eliciting();
                let encoded = if probe_attempt % 2 == 1 {
                    let small_probe = masque::build_dns_probe_packet(cfg.local_ipv4);
                    encode_ip_datagram_into(sid, &small_probe, &mut enc_buf)
                } else {
                    encode_ip_datagram_into(sid, &padded_probe, &mut enc_buf)
                };
                if encoded.is_ok() {
                    let _ = conn.dgram_send(&enc_buf);
                }
                last_probe = Instant::now();
            }

            let wait = conn
                .timeout()
                .unwrap_or(Duration::from_millis(40))
                .min(Duration::from_millis(60));
            let mut received_from_direct = false;

            tokio::select! {
                r = direct_sock.recv_from(&mut rbuf) => {
                    match r {
                        Ok((n, observed)) => {
                            transient_recv_errors = 0;
                            let from = crate::upstream::real_source(active_local, observed);
                            if conn.recv(&mut rbuf[..n], quiche::RecvInfo { from, to: logical_local }).is_ok() {
                                direct_rx_accepted += 1;
                                received_from_direct = true;
                            }
                        }
                        Err(e) if is_transient_socket_error(&e)
                            && transient_recv_errors < MAX_TRANSIENT_RECV_ERRORS =>
                        {
                            transient_recv_errors += 1;
                            tokio::time::sleep(TRANSIENT_RECV_BACKOFF).await;
                        }
                        Err(e) => {
                            h2.close_gracefully().await;
                            return Err(AetherError::Io(e));
                        }
                    }
                }
                h2_pkt = h2.inbound_rx.recv(), if h2_open => {
                    match h2_pkt {
                        Some(ip_pkt) => {
                            if let Some((src, sp, _, dp, payload)) = parse_ipv4_udp(&ip_pkt) {
                                if src == peer_v4 && sp == peer_port && dp == inner_port {
                                    let mut p = payload.to_vec();
                                    let _ = conn.recv(&mut p, quiche::RecvInfo { from: peer, to: logical_local });
                                }
                            }
                        }
                        None => h2_open = false,
                    }
                }
                _ = tokio::time::sleep(wait) => {
                    conn.on_timeout();
                }
            }

            let _ = poll_h3(
                &mut conn,
                &mut h3c,
                sid,
                &mut capsules,
                &addr_tx,
                quiet,
                &mut h3_body_buf,
            )?;

            while let Ok(dn) = conn.dgram_recv(&mut dgram_buf) {
                if let Ok(Some(_)) = masque::decode_ip_datagram(&dgram_buf[..dn], sid) {
                    if received_from_direct {
                        direct_dgram_confirmed = true;
                    }
                }
            }

            let _ = flush_direct(
                &mut conn,
                &direct_sock,
                active_local,
                &mut tx_out_buf,
                &mut kept,
            )
            .await?;

            if direct_rx_accepted > 0 && direct_dgram_confirmed {
                break;
            }
            if conn.is_closed() {
                h2.close_gracefully().await;
                return Err(AetherError::Masque(
                    "handoff: the quic connection closed while moving to this line".into(),
                ));
            }
        }

        if direct_rx_accepted > 0 && direct_dgram_confirmed {
            break (direct_sock, direct_detour, active_local, kept);
        }
        if Instant::now() >= mig_deadline {
            h2.close_gracefully().await;
            let _ = conn.close(true, 0x00, b"handoff-timeout");
            let _ = flush_direct(
                &mut conn,
                &direct_sock,
                active_local,
                &mut tx_out_buf,
                &mut kept,
            )
            .await;
            return Err(AetherError::Masque(
                "handoff: the connection did not carry over to this line in time; udp may be blocked, or the helper reaches another Cloudflare node".into(),
            ));
        }
        log::debug!(
            "[handoff] nothing came back to {active_local}; moving from another port instead"
        );
    };

    h2.close_gracefully().await;

    drop(helper);
    drop(permit);
    quic::log_or_debug(
        quiet,
        format!("[+] [handoff] moved to this line, {active_local} -> {peer}"),
    );
    if let Some(tx) = ready_tx {
        let _ = tx.send(tls::negotiated_post_quantum(conn.as_mut()));
    }

    let (mut outbound_rx, inbound_tx, mut ctrl_rx) = internals.into_parts();
    let (net_tx, mut net_rx) =
        mpsc::channel::<(SocketAddr, Vec<u8>)>(crate::sysprofile::channel_capacity().max(1024));
    let active_reader = ReaderSlot {
        handle: spawn_direct_reader(direct_sock.clone(), active_local, net_tx),
        _detour: direct_detour,
    };

    let mut pending_outbound: VecDeque<Vec<u8>> = VecDeque::new();
    let mut pending_inbound: VecDeque<Vec<u8>> = VecDeque::new();
    let mut keepalive_interval = tokio::time::interval(Duration::from_secs(20));
    keepalive_interval.set_missed_tick_behavior(tokio::time::MissedTickBehavior::Skip);
    let mut ctrl_open = true;
    let mut outbound_open = true;

    let res = loop {
        let conn_timeout = conn.timeout();
        let aux_timeout = if !pending_inbound.is_empty() || !pending_outbound.is_empty() {
            Some(BACKPRESSURE_WAKE)
        } else {
            None
        };

        tokio::select! {
            _ = keepalive_interval.tick() => {
                if conn.is_established() {
                    let _ = conn.send_ack_eliciting();
                }
            }
            pkt = net_rx.recv() => {
                match pkt {
                    Some((from, mut data)) => {
                        let _ = conn.recv(&mut data, quiche::RecvInfo { from, to: logical_local });
                    }
                    None => break Err(AetherError::Masque("handoff: the udp reader of this line stopped".into())),
                }
            }
            ctrl = ctrl_rx.recv(), if ctrl_open => {
                match ctrl {
                    Some(Control::Close) | None => {
                        ctrl_open = false;
                        let _ = conn.close(true, 0x00, b"bye");
                    }
                    Some(Control::Migrate) => break Err(AetherError::Masque("handoff: network changed; reconnecting".into())),
                }
            }
            pkt = outbound_rx.recv(), if outbound_open && pending_outbound.len() < MAX_PENDING_OUTBOUND => {
                match pkt {
                    Some(ip_packet) => pending_outbound.push_back(ip_packet),
                    None => {
                        outbound_open = false;
                        let _ = conn.close(true, 0x00, b"eof");
                    }
                }
            }
            _ = quic::sleep_opt(conn_timeout) => {
                conn.on_timeout();
            }
            _ = quic::sleep_opt(aux_timeout) => {}
        }

        let mut net_extra = 0usize;
        while net_extra < MAX_NET_BATCH {
            match net_rx.try_recv() {
                Ok((from2, mut data2)) => {
                    let _ = conn.recv(
                        &mut data2,
                        quiche::RecvInfo {
                            from: from2,
                            to: logical_local,
                        },
                    );
                    net_extra += 1;
                }
                Err(_) => break,
            }
        }

        let mut ob_extra = 0usize;
        while outbound_open
            && ob_extra < MAX_OUTBOUND_BATCH
            && pending_outbound.len() < MAX_PENDING_OUTBOUND
        {
            match outbound_rx.try_recv() {
                Ok(more) => {
                    pending_outbound.push_back(more);
                    ob_extra += 1;
                }
                Err(mpsc::error::TryRecvError::Empty) => break,
                Err(mpsc::error::TryRecvError::Disconnected) => {
                    outbound_open = false;
                    let _ = conn.close(true, 0x00, b"eof");
                    break;
                }
            }
        }

        if let Err(e) = poll_h3(
            &mut conn,
            &mut h3c,
            sid,
            &mut capsules,
            &addr_tx,
            quiet,
            &mut h3_body_buf,
        ) {
            break Err(e);
        }

        drain_pending_outbound(&mut conn, sid, &mut pending_outbound, &mut enc_buf);
        drain_datagrams(
            &mut conn,
            sid,
            &inbound_tx,
            &mut pending_inbound,
            &mut dgram_buf,
        );

        if let Err(e) = flush_direct(
            &mut conn,
            &direct_sock,
            active_local,
            &mut tx_out_buf,
            &mut kept,
        )
        .await
        {
            break Err(e);
        }

        if conn.is_closed() {
            break Ok(());
        }
    };

    drop(active_reader);
    res
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn a_helper_requires_http3_ipv4_and_an_unambiguous_route() {
        let proxy = "socks5://127.0.0.1:1080";
        assert!(validate_options(proxy, true, false, false).is_ok());
        assert!(validate_options(proxy, false, false, false).is_err());
        assert!(validate_options(proxy, true, true, false).is_err());
        assert!(validate_options(proxy, true, false, true).is_err());
        let error = validate_options("socks5://user:secret@127.0.0.1:noport", true, false, false)
            .unwrap_err();
        assert!(!error.to_string().contains("secret"));
    }
}
