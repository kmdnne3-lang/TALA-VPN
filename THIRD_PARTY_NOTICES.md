# Third-party notices — TALA VPN

TALA VPN is licensed under **AGPL-3.0-or-later** (see `LICENSE`).
This file lists every component the project builds on, executes, or
bundles, with the license obligations that apply to a distribution.

## Component table

| Component | Role | License | How it ships |
|---|---|---|---|
| Aether core (CluvexStudio/Aether; patterniha fork used by WayOut) | WARP/MASQUE/WireGuard engine executable | AGPL-3.0 | Executed as `libaether.so` from jniLibs (separate process) |
| WayOut (github.com/justVisiting992/WayOut) | Architecture reference (carrier learning, SNI rotation, Xray chain) | AGPL-3.0-only | Patterns re-implemented with attribution; no wholesale copying |
| AetherMobile (github.com/QW-AI-Code/Aether) | Architecture reference (core supervision, Xray exec pattern) | AGPL-3.0-or-later | Patterns re-implemented with attribution |
| Xray-core (XTLS/Xray-core) | Xray engine executable (official Android binaries) | MPL-2.0 | Executed as `libxray.so` from jniLibs (separate process) |
| hev-socks5-tunnel (github.com/heiher/hev-socks5-tunnel) | TUN↔SOCKS5 transport for the single VpnService | MIT | Built from source with the NDK as `libhev-socks5-tunnel.so` |
| psiphon-tunnel-core (inside Aether builds) | Optional Psiphon road inside the Aether core | GPL-3 | Present inside the Aether release binaries; TALA does not separately distribute it |
| arti / Tor crates (inside Aether builds) | Optional Tor road inside the Aether core | MIT OR Apache-2.0 | Inside Aether release binaries; noted here for completeness |
| ZXing (core + zxing-android-embedded) | QR import of share links | Apache-2.0 | Gradle dependency |
| OkHttp | Subscription fetching | Apache-2.0 | Gradle dependency |
| kotlinx-coroutines, kotlinx-serialization | Concurrency, JSON config/profiles | Apache-2.0 | Gradle dependency |
| BouncyCastle (bcprov-jdk18on) | Crypto helpers | MIT-style (Bouncy Castle license) | Gradle dependency |
| Jetpack Compose, Room, DataStore, AndroidX | UI, storage, preferences | Apache-2.0 | Gradle dependency |
| Aimobix | Referenced for the honest capability report | Apache-2.0 | **No code reused** — the repo contains only README/NOTICE/LICENSE |

## AGPL compliance obligations

TALA VPN derives its architecture from AGPL-licensed projects
(AetherMobile, WayOut) and executes an AGPL core (Aether). Whoever
distributes a TALA VPN APK must:

1. **Publish corresponding source** for every distributed APK build —
   the complete corresponding source of the app and the supervision
   code, with the exact version tag of every bundled core binary
   (recorded in `scripts/pins.sha256` and the `*_VERSION` assets).
2. **Keep notices intact** — this file and `NOTICE` must accompany any
   redistribution, together with the upstream licenses.
3. **Forks get their own identity** (pattern from WayOut's
   `FORKING.md`): a fork must use its own name, application id/package,
   signing keys and branding; it may not present itself as TALA VPN or
   as WayOut/Aether. Renaming also avoids trademark conflicts with the
   upstream projects.
4. **Network use is distribution** (AGPL §13): if a modified TALA VPN
   is offered as a service, the corresponding source of that modified
   version must be offered to its users.
5. **Separate-process engines**: Xray-core (MPL-2.0) and
   hev-socks5-tunnel (MIT) are executed as separate processes and stay
   under their own licenses; their notices and license texts must be
   included in any distribution.
