# Aether 2.5.0 integration status

Android and Desktop use the [upstream Aether 2.5.0 baseline](https://github.com/CluvexStudio/Aether/releases/tag/v2.5.0) with their existing embedded and process interfaces. Desktop takes the upstream source and compatibility patch from its checksummed core manifest.

| Upstream change | WhiteAesther status |
| --- | --- |
| HTTP/3 opener | Settings, validation and traffic-verified probes use the same opener. Auto sends STUN and respects the QUIC v2 opener switch. Active outer paths also refresh STUN after idle time. The internal gateway hunt rotates openers and retains the winning choice for the live connection. |
| Multiple MASQUE server names | Both clients use the upstream built-in server names as automatic fallbacks when a custom list is empty. The saved custom list is tried with H2 and H3. A fixed name takes priority. The internal gateway hunt rotates names, prioritizes the lead profile, and retains the winning name. A user list reaches the engine as a native pool. The public discovery UI still verifies each explicit profile separately. |
| NAT64 for WireGuard over MASQUE | Available for `wom` with either outer transport on both clients. Existing Android profiles use H2 unless H3 is selected. Existing profiles start with NAT64 off. Auto probes the public relays and can use a direct inner hop inside MASQUE. Named relays require a translated route. |
| HTTP/2 reconnect after CONNECT-IP 400 | The shared connection code retries with a new connection up to four total attempts within the existing startup budget. |
| UDP upstream relay failure | The SOCKS5 UDP association ends with its TCP control connection. Its socket keeps the detour mapping until the owner drops it. |
| Zero Trust and bridge certificate verification | Those HTTPS clients validate certificates. The MASQUE pinning policy is preserved. |
| Handshake through a helper followed by QUIC migration | The shared core can start through a SOCKS5 or HTTP proxy, confirm traffic on the protected IPv4 UDP path, then close the bootstrap tunnel. Both clients expose the proxy URL. Desktop accepts a country code and uses its bundled Psiphon console and bootstrap list. Android's shared Psiphon service still needs a separate bootstrap lifecycle before country selection can be offered. |
| Faster gateway scan, faster nested MASQUE setup, and new-account GOOL startup | The four verified consumer gateways lead each port's scan queue. The product already provisions the inner WireGuard identity through the outer MASQUE tunnel and saves it before activation. The native compatibility path also retries untranslated inner WireGuard routes twice, matching the upstream retry count. Nested MASQUE and device behavior still need field verification. |
| UDP relay on wildcard SOCKS listeners | The native SOCKS listener now binds each UDP relay to the interface reached by its TCP control connection. It retains IPv6 scope and handles IPv4-mapped addresses. |
| Authenticated Tor upstream and route rules on carrier listeners | The clients run external Tor and Psiphon services. These features still need implementation at the public entry points without changing internal transport routing. |
| Native helper discovery and Android carrier startup | The clients use their own helper packaging and lifecycle. The upstream changes need comparison with those paths. |
| CLI protocol aliases, binding validation and library API changes | The saved `wiw` and `wom` modes retain their own protocol and identities. A malformed proxy bind is rejected before a listener starts. The embedded APIs and desktop process contract still require reconciliation with the upstream library. |

The Android JVM suite passed 399 tests, the Android JNI suite passed 19 tests,
and the desktop Node suite passed 74 tests. The desktop Rust suite passed 290
tests and ignored five live or manual tests. The shared desktop patch was
reapplied to a fresh archive of its pinned engine. The Windows console matched
31 core features and 10 commands and rejected incompatible handoff settings.
The final native engine suite passed 559 tests, including handoff option
validation, gateway ordering, and UDP relay address selection. Seven live
engine tests were ignored.

A Windows smoke test used a loopback HTTP CONNECT helper and a temporary WARP
identity. It observed the HTTP/3 handshake through the helper, the move to the
direct IPv4 path, and a successful HTTPS request over the local SOCKS proxy.
The local helper used the test machine's same internet connection. Another
Windows run requested Canada through the bundled Psiphon console, completed
the handshake through that proxy, migrated to the direct path, and carried an
HTTPS request. The desktop passes a stock-Psiphon configuration with its signed
bootstrap list for regional handoff. Automatic handoff probes and desktop
recovery use a startup budget for the selected helper. The desktop deadline
regression test passed. A live run with no pinned endpoint, using the automatic
turbo setting, migrated through the regional helper and carried an HTTPS
request. The run used an early gateway candidate without expanding the scan.
See the [Psiphon configuration source](https://github.com/Psiphon-Labs/psiphon-tunnel-core/blob/v2.0.44/psiphon/config.go) for the bundled client's fetcher option.

The Android x86-64 JNI library built successfully. REA reported a complete ELF
export table with 16 WhiteAesther JNI entry points, including socket protection,
endpoint scan, migration, and run. Evidence `ev_ef10d41cacca8c54af6c3a56d74f5818429bcb664c87ee7d6fdb921a471a033e`.

Earlier integration builds integrated 2.5.0 capsule parsing and WireGuard probe
inputs, adds the upstream DNS retry over TCP for truncated UDP answers, and
accepts bare IPv6 addresses in routing rules. Focused tests passed for gateway
rotation, the DNS probe query, IPv6 routing, and SNI option precedence on Android
and Desktop.
The final Android x86-64 build retained all 23 JNI exports from the previous
artifact. REA evidence `ev_be7ff3dbade99bcf554530aa3d8b879c6301c45dbf484740f713691e0a3d6d4b`.
The fresh Desktop x86-64 console accepted a multi-name SNI list and advertised
`native-masque-sni-pool`. REA evidence
`ev_01dadeff366584e7b100de83a20842c51ce3b58745f9a3cb36fae2ce2731bb7d`.

The baseline change carries the embedded dispatcher, account store, and desktop capability reporting forward. The test counts above are from the earlier integration builds.

Before release, verify live H2/H3 connections, both nested
transports, upstream relay interruption, and Android VPN socket protection
through a network change. Test a cold Psiphon start against the automatic scan
and reconnect deadlines before treating the regional helper as field-verified.
