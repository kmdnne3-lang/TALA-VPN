# TALA VPN / تالا وی‌پی‌ان

Advanced Multi-Engine Android VPN Application — Kotlin, Jetpack Compose, Material 3.

TALA VPN یک اپلیکیشن اندرویدی چندموتوره است که معماری اتصال موتورها را از دو پروژه متن‌باز
(AetherMobile و WayOut، هر دو AGPL-3.0) بازطراحی کرده و در یک قالب ماژولار با یک VpnService
مرکزی جمع می‌کند. هیچ اتصال جعلی‌ای وجود ندارد؛ هر قابلیت یا واقعی است یا صادقانه «غیرقابل ادغام»
علامت‌گذاری شده است.

## Modules / ماژول‌ها

| Module | Purpose |
|---|---|
| `:app` | Compose UI (Home, Engine Center, Profiles, Chain, Tools, Diagnostics, Settings, ...) |
| `:core` | Contracts: `VpnEngine`, `ConnectionManager`, `ChainCompatibility`, error taxonomy, models |
| `:vpn-service` | The ONLY `VpnService` — TUN + hev-socks5-tunnel, kill switch, per-app routing |
| `:engine-manager` | Engine registry, central Connection Manager, Smart Engine selector, history |
| `:aether-engine` | Aether core supervisor (WARP over WireGuard / MASQUE H2 / H3+STUN) |
| `:wayout-integration` | WayOut engine: MASQUE entry + Xray exit chain (`sockopt.dialerProxy`) |
| `:xray-core` | Xray exec-binary engine + config builder + chain exit launcher |
| `:aimobix-integration` | Honest capability report — no SDK/source published upstream, so no fake engine |
| `:profile-manager` | Room DB, share-link parsers (VLESS/VMess/Trojan/SS/SOCKS/WireGuard), encrypted credentials |
| `:subscription-manager` | Subscription fetch/parse/auto-update, QR import |
| `:network-monitor` | Real network state, TCP ping, Cloudflare speed test, IP info, DNS leak check |
| `:security-manager` | Android Keystore AES-256-GCM vault, integrity guard |
| `:diagnostics` | Redacted encrypted logs, session timeline, export |
| `:settings` | DataStore settings (DNS, MTU, IPv6, kill switch, per-app, theme, language) |
| `:update-manager` | GitHub releases check, SHA-256 + signature verification |

## Build / ساخت

```bash
# 1) fetch pinned native cores into app/src/main/jniLibs (needs NDK for hev source build)
scripts/fetch-cores.sh
# 2) build
./gradlew assembleDebug          # -> TALA-VPN-debug.apk
./gradlew assembleRelease        # -> TALA-VPN-release.apk (unsigned)
./gradlew testDebugUnitTest      # unit tests
```

Or push to GitHub — `.github/workflows/build.yml` builds test + debug + release artifacts
(`TALA-VPN-debug.apk`, `TALA-VPN-release.apk`) automatically.

## License / مجوز

AGPL-3.0-or-later. Architecture derived from AetherMobile and WayOut (both AGPL-3.0);
bundled cores keep their own licenses (Xray-core MPL-2.0, hev-socks5-tunnel MIT, ...).
See `NOTICE`, `THIRD_PARTY_NOTICES.md`, `docs/INTEGRATION.md`.
