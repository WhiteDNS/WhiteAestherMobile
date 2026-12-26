# Aether upstream provenance

- Repository: https://github.com/CluvexStudio/Aether
- Revision: `88393a60b4976f334446ce59f125fa7426fa4ec7` (`v2.5.0`).
- Version: Aether 2.5.0 with the existing Android embedded interfaces and identity store.
- Imported: 2026-08-09; baseline updated to 2.5.0 on 2026-12-13.
- The 2.4 integration adds authenticated API-name/edge fallback, resumable WARP
  activation, updated gateway inputs, extended TLS fingerprint controls, a third
  MASQUE pin and early ownership of embedded SOCKS ports. Boring/tokio-boring
  use 5.3. Android remains API 26; its reconnect coordinator and independent
  carrier processes are retained. See `docs/AETHER_2_4_MERGE.md` for the boundaries.
- The embedded dispatcher, identity store, task-local WOM registration proxy,
  socket protection, cancellation and authenticated LAN sharing remain this
  fork's. ECH now covers H2/H3 and WARP registration, with configurable DNS,
  offerability checks and retry keys. TLS fingerprint options and Happy Eyeballs
  are carried. The gateway history holds eight validated routes with the Android
  proof of framing, ECH and TLS settings; verified scan prefers known inner
  gateways and different ranges when possible.
- Certificate pinning stays enabled by default. API/DoH HTTPS validates system
  certificates. The existing fragmented registration fallback remains available
  when ECH and a custom enrollment address are not requested. Fragment defaults
  stay 16–32 bytes with SNI splitting to preserve existing profiles.
- Upstream helper modules are vendored, but Android continues to run its own
  Psiphon/Tor carriers and traffic meter. Exit-country enforcement is not wired
  into embedded TUN sessions. The optional `tor` dependencies and upstream C FFI
  remain omitted. The CLI retains this fork's protocol names.
- License: GNU Affero General Public License v3.0; see `LICENSE`.
- Android recovery additions (2026-10-10): WARP WireGuard over MASQUE is
  adapted from `patterniha/Aether` 2.3.0, commit
  `512726803eb7245802d0d877eb9682243a31bac5`. The embedded TUN lifecycle,
  identity store, cancellation and socket protection remain this fork's.
  The `wg`/`wiw`/`gool` meanings of existing profiles are preserved; the new
  embedded transport is `wom` (`wg-over-masque` in the engine).
  TLS record/write splitting follows the algorithm in `patterniha/Xray-core`
  commit `aa7886b51c14` (`transport/internet/finalmask/fragment/conn.go`), under
  that repository's MPL-2.0 license; the Rust implementation is original.

Earlier releases of this app name `MatinSenPai/Aether`, which carries the
revision shipped up to v1.2.1 and stops at its own v1.3.0. The two hold
identical objects for the tags they share; 1.7.0 onwards come from CluvexStudio.
`THIRD_PARTY_NOTICES.md` in the repository root is the fuller record, and
`docs/AETHER_2_0_MERGE.md` records the earlier merge;
`docs/AETHER_2_3_MERGE.md` records the previous update;
`docs/AETHER_2_4_MERGE.md` records this update and its validation.

Upstream's `tor` feature is deliberately not carried; see that document.

This tracked snapshot is the Android integration baseline. Android-specific
refactoring must preserve upstream copyright, trademark, and license notices.
- Out-of-band API bootstrap (2026-11-14): the ClientHello desync methods in
  `src/oob.rs` are adapted from the AGPL-3.0 Aether fork in
  `Floxu1/UAC-SNI-Spoofer-Android` (`core/aether/src/oob.rs`), commit
  `200de3b1f029839d2860042680afebf8817c3a90`. They run as one more lane of the
  verified API race; certificate checks are unchanged.
- Aether 2.5.0 backports (`88393a6`): HTTP/3 STUN and QUIC opener selection,
  bounded HTTP/2 reconnects on CONNECT-IP 400, keeping the UDP detour bound
  after its relay stops, certificate verification for Zero Trust and Tor
  bridge requests, and NAT64 for the inner WireGuard hop of `wom`.
  Existing sessions have NAT64 disabled by default. Its relays are reached
  through the outer MASQUE tunnel. The HTTP/3 bootstrap handoff, the preferred
  consumer gateway scan inputs and the SOCKS UDP relay bind behavior also come
  from 2.5.0 and are adapted to the clients' own transport entry points.
  See `docs/AETHER_2_5_PORT.md` for the current integration status.
