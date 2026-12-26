# Third-party notices

WhiteAestherMobile is [AGPL-3.0](LICENSE). It embeds components under AGPL-3.0
and GPL-3.0; both are listed below with where to get their source.

AGPL-3.0 section 13 expressly permits combining an AGPL-3.0 work with a work
under GPL-3.0 into a single combined work. The AGPL-3.0 parts remain AGPL-3.0
and the GPL-3.0 parts remain GPL-3.0.

## Aether — AGPL-3.0

The native engine is vendored from `CluvexStudio/Aether` revision
`d58f9d568083129ce2c767c85054021eb3ee6a38`, released as `v2.4.0`, with
Android adaptations listed in `native/aether/UPSTREAM.md`. The original license and revision
record are included under `native/aether/`.

The WARP WireGuard-over-MASQUE orchestration is adapted from
[`patterniha/Aether`](https://github.com/patterniha/Aether/tree/512726803eb7245802d0d877eb9682243a31bac5),
version 2.3.0, under AGPL-3.0-only. It is integrated with this project's
Android bridge and identity store, rather than replacing the engine baseline.
The original Rust TLS record splitting follows the behaviour documented and
implemented by [`patterniha/Xray-core`](https://github.com/patterniha/Xray-core/tree/aa7886b51c14)
(MPL-2.0). That Rust implementation remains part of Aether's own path.

## Xray-core — MPL-2.0

The independent Worker connection runs the upstream Xray CLI from
[`XTLS/Xray-core` revision a4a3dff5b20c](https://github.com/XTLS/Xray-core/tree/a4a3dff5b20c),
the revision pinned by BPB-VPN 381df1270e3b81feaa7a878603ae049cf79a560f.
`native/xray/go.mod` and `go.sum` pin its build; `native/xray/build.ps1` produces
separate Android executables, not another in-process Go/JNI library.
The build adapts the staged source to limit Browser Dialer's CORS and WebSocket
Origin checks to its own loopback page; the adaptation is in the build script.
The license is included in `licenses/MPL-2.0-Xray.txt`. Worker configuration
and Browser Dialer behavior follow the BPB source credited below.

The project moved: earlier releases name `MatinSenPai/Aether`, which still
carries the revision shipped up to v1.2.1 but stops at its own `v1.3.0`. Both
hold identical objects for the tags they share.

The vendored copy is not byte-identical to that revision. It is formatted with
`cargo fmt`, its line endings are normalised to LF, and `aether/src/ffi.rs` is
omitted -- nothing here calls upstream's C API, `native/android-bridge` serves
that purpose, and the omitted file does not build against this tree.

Upstream's optional `tor` feature is also not built. The six crates behind it --
`arti-client`, `tor-chanmgr`, `tor-rtcompat`, `tokio-util`, `liblzma` and
`tracing-subscriber` -- have no Tor feature declarations in `aether/Cargo.toml`,
so the Tor engine is not built. Some helpers, such as `tokio-util`, are also
transitive dependencies of unrelated HTTP code. `aether/src/tor.rs` and `aether/src/bridges.rs`
are vendored for completeness and compile to their feature-off stubs; this app
reaches tor through `info.guardianproject:tor-android` instead. See
`docs/AETHER_2_0_MERGE.md` for why.

Source for the complete original is at the revision named above.

Shipped as `libwhiteaesther_core.so`.

## FlClash core — GPL-3.0

The exit chain's Go library is built from the `core` directory of
[chen08209/FlClash](https://github.com/chen08209/FlClash), revision
`62addf738a76b1a492e19af2dbabdb6d572b9e72`.

## mihomo (Clash.Meta) — GPL-3.0

The proxy engine inside that library is
[chen08209/Clash.Meta](https://github.com/chen08209/Clash.Meta), revision
`80362fc1895dcf60b79b562896653046e0687413`, a fork of
[MetaCubeX/mihomo](https://github.com/MetaCubeX/mihomo).

**Modified by WhiteAesther.** One change, kept as a patch rather than a fork so
it is legible on its own: `native/chain/patches/0001-reality-client-version.patch`.
mihomo advertises a hardcoded REALITY client version of 1.8.2 in the ClientHello
session id, while Xray builds those bytes from its own version, so a current
Xray server rejects the handshake outright.

Shipped as `libwhiteaestherchain.so`.

### Getting the source

No GPL-3.0 component is committed to this repository. The chain's two are
fetched at build time, at the exact revisions above, by `native/chain/setup.ps1`;
psiphon-tunnel-core is resolved as a pinned maven dependency from Psiphon's own
distribution, and its source for that version is the `v2.0.41` tag of the
repository named above. Those
revisions are pinned in that script, so the source corresponding to any binary
we ship can be obtained by running it, or by fetching the revisions directly
from the upstreams named above. `native/chain/README.md` describes the build.

The GPL-3.0 text is in [licenses/GPL-3.0.txt](licenses/GPL-3.0.txt).

## psiphon-tunnel-core — GPL-3.0

The Psiphon carrier is
[Psiphon-Labs/psiphon-tunnel-core](https://github.com/Psiphon-Labs/psiphon-tunnel-core),
taken as `ca.psiphon:psiphontunnel:2.0.41` from Psiphon's own maven
distribution at
`https://raw.githubusercontent.com/Psiphon-Labs/psiphon-tunnel-core-Android-library/master`,
which corresponds to the `v2.0.41` tag of the source repository.

Unmodified. It runs in its own process (`:psiphon`) and this app talks to it
through the library's published `PsiphonTunnel` API only.

Shipped inside the APK as `libgojni.so`, which is the library that aar contains.

**The server list.** `app/src/main/assets/psiphon_server_entries.txt` is
Psiphon's public bootstrap list of server entries, fetched at build time by
`native/psiphon/setup.ps1` at the pinned revision named in that script rather
than committed here. It is data Psiphon publishes for clients to start from, not
code. Every entry carries Psiphon's signature. tunnel-core checks it only when
given the public key, which is `native/psiphon/server_entry_signature_key.txt`,
and `setup.ps1` checks the whole list with tunnel-core's own code against that
key before packaging it -- refusing any list whose entries do not all verify.

**The identifiers.** `PropagationChannelId` and `SponsorId` in
`core/PsiphonConfig.kt` are the placeholder values documented in tunnel-core's
own sample configuration, not a channel issued to this app. See
`native/psiphon/README.md`.

## tor — BSD-3-Clause, via Guardian Project

The Tor carrier is [`info.guardianproject:tor-android:0.4.9.11`](https://github.com/guardianproject/tor-android),
Guardian Project's Android build of [tor](https://gitlab.torproject.org/tpo/core/tor)
0.4.9.11 — the same build Orbot uses — together with
`info.guardianproject:jtorctl:0.4.5.7` for its control protocol. Both come from
Maven Central and neither is modified.

tor is BSD-3-Clause and both wrappers are BSD-3-Clause. Shipped inside the APK
as `libtor.so`.

## lyrebird and snowflake — BSD-3-Clause

Tor's pluggable transports, built from source at the revisions pinned in
`native/tor/setup.ps1`:

- [lyrebird](https://gitlab.torproject.org/tpo/anti-censorship/pluggable-transports/lyrebird)
  `lyrebird-0.8.1`, which provides obfs4
- [snowflake](https://gitlab.torproject.org/tpo/anti-censorship/pluggable-transports/snowflake)
  `v2.14.1`

Both are BSD-3-Clause and neither is modified. They are ordinary Go programs,
cross-compiled for Android and shipped in the APK as `liblyrebird.so` and
`libsnowflake.so` — executables named like libraries because that is the only
form Android extracts and leaves executable. Neither is committed; both are
fetched and built by `native/tor/setup.ps1` and `native/tor/build.ps1`.

## mihomo, and this combination

Both GPL-3.0 components above are combined with this AGPL-3.0 app under
AGPL-3.0 section 13, which expressly permits it. Each part keeps its own
licence; the GPL-3.0 text is in [licenses/GPL-3.0.txt](licenses/GPL-3.0.txt).

## BoringSSL Rust bindings — MIT

`boring-sys` 5.3.0 is vendored under `native/third-party/boring-sys-5.3` under its
MIT license. WhiteAesther normalizes `.exe` paths from cargo-ndk on Windows and
quotes the generated NASM include path in BoringSSL's CMake file so host builds
work in directories containing spaces. Cryptographic runtime source is not
modified. Details are in `native/third-party/README.md`.

Aether's optional TLS certificate compression links `flate2` (MIT OR Apache-2.0),
`brotli-decompressor` (BSD-3-Clause OR MIT), and `zstd` / `zstd-safe` (BSD-3-Clause), with
`zstd-sys` and the upstream Zstandard implementation (BSD-3-Clause). Their
versions and transitive dependencies are recorded in both native Cargo lockfiles.

## Vazirmatn — SIL Open Font License 1.1

The Persian interface is set in Vazirmatn v33.003 by Saber Rastikerdar, from
`rastikerdar/vazirmatn`. Four weights of its UI cut ship in `res/font-fa/`, so
they are used only where the app is set to Persian; the Latin interface keeps
Inter.

Bundled rather than fetched. A font requested at runtime is a request to a third
party naming this device, from an app whose whole purpose is not to make those.

The OFL permits redistribution inside a bundle like this one provided the font
is not sold on its own and the licence travels with it. Unmodified, and named
Vazirmatn -- the OFL's reserved-name clause forbids a modified copy keeping the
name, which is a reason not to modify it rather than a reason to rename.

The licence text is in
[licenses/OFL-1.1-Vazirmatn.txt](licenses/OFL-1.1-Vazirmatn.txt).

## BPB Worker proxy — GPL-3.0

`app/src/main/assets/worker.js` is adapted from
[bia-pain-bache/BPB-VPN](https://github.com/bia-pain-bache/BPB-VPN/blob/381df1270e3b81feaa7a878603ae049cf79a560f/worker/worker.js),
revision `381df1270e3b81feaa7a878603ae049cf79a560f`, under GPL-3.0.
Changes add bounded initial-header buffering and destination validation, await
TCP setup, close completed connections, and remove the implicit third-party
fallback relay. Relays are used only when the user explicitly configures one.
The upstream license is included in `licenses/GPL-3.0-BPB.txt`.

## FilterNet diagnostic engine — MIT

`native/chain/filternet/` is vendored from
[v7lthronyx1/filternet](https://github.com/v7lthronyx1/filternet) revision
`0b0054c` (`v2.5.1`, pure Go standard library), compiled into
`libwhiteaestherchain.so` so the process keeps a single Go runtime.
Android adaptations add `LocalDNS`, `LocalGateway`, `DisableRemoteRegionFetch`
(preventing silent background GitHub fetches), and a bounded `RunPreFlight`
helper. Regional configs in `app/src/main/res/raw/filternet_region_*.json` are
bundled verbatim from the same revision.
The license text is in [licenses/MIT-FilterNet.txt](licenses/MIT-FilterNet.txt).

## Everything else

Other Kotlin, Rust, and Go dependencies retain their respective upstream
licenses. The Gradle, Cargo, and Go lockfiles identify the exact resolved
versions.
