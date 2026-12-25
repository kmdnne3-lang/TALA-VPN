# Integration report — TALA VPN / گزارش یکپارچه‌سازی — تالا وی‌پی‌ان

> SPDX-License-Identifier: AGPL-3.0-or-later
> Copyright (C) 2026 TALA VPN contributors

---

## English

### What each upstream repository really contains (verified by code analysis)

| Repository | Contents (facts) | License |
|---|---|---|
| **Aether** (CluvexStudio/Aether, v2.5.x; patterniha fork v2.5.4 used by WayOut) | A Rust multi-protocol core (WARP-over-MASQUE, WARP-over-WireGuard, optional Psiphon/Tor roads) plus a Kotlin Android app that supervises it. The core is shipped as an **executable** named `libaether.so` inside jniLibs and spawned with `ProcessBuilder`. | AGPL-3.0 |
| **WayOut** (justVisiting992/WayOut) | A Kotlin app that supervises the Aether core (SOCKS-greeting readiness, MASQUE carrier learning H2 vs H3+STUN, SNI rotation, TLS fingerprint rotation) and chains an **Xray exit** through `sockopt.dialerProxy` (OutboundBuilder). | AGPL-3.0-only |
| **Aimobix** | **README.md, NOTICE, LICENSE only.** No source code, no SDK, no API — although its README names Lantern / Proton VPN / Mozilla VPN as connection methods. | Apache-2.0 |

### What was integrated into TALA and how

* **Adapter pattern, one `VpnEngine` contract.** Every engine
  (`:aether-engine`, `:wayout-integration`, `:xray-core`,
  `:aimobix-integration`) implements the single `VpnEngine` interface in
  `:core` and publishes the shared `ConnectionState` machine. There is
  exactly ONE `VpnService` and one TUN for the whole app; engines are
  supervised pipelines inside it, never standalone VPN services.
* **Aether engine (`:aether-engine`).** `AetherNative` locates
  `libaether.so` in `nativeLibraryDir`, reads the bundled core version
  from `assets/aether/CORE_VERSION` and reports the device ABI honestly.
  `AetherSupervisor` spawns the core with the proven flag contract —
  `--bind 127.0.0.1:<port> --protocol masque|wireguard --scan <mode>
  --ip both --masque-sni <sni> [--h2] [--opener stun] --log-level info`,
  the five TLS fingerprint flag blocks, and the env vars
  `AETHER_CONFIG` / `AETHER_MASQUE_CONFIG` / `AETHER_WG_CONFIG`,
  `HOME`, `TMPDIR` pointing into `context.filesDir/aether/`. Readiness
  is the SOCKS5 greeting (`0x05 0x01 0x00` → `0x05 0x00`) answered on
  the bound port (default 10819), polled within the connect budget
  (`connect_timeout_sec`, default 120 s). Bootstrap narration lines
  ("no masque identity found; provisioning", "enrolling MASQUE key",
  "registration", "enabling warp", "loaded existing masque identity")
  are mapped to real `ConnectionState` detail strings, and the exit IP
  is captured from the real core line `[+] masque exit: <ip> ...`.
  All log lines pass through the core `Redactor` before storage.
* **WayOut engine (`:wayout-integration`).** Supervises the same Aether
  core with the WayOut conventions: per-network MASQUE carrier memory
  (`MasqueCarrierSelector`, last RX-proven carrier preferred, even split
  otherwise, bounded blackhole flips — max 2 rounds), the real SNI
  rotation list (chatgpt.com, grok.com, www.chess.com, www.chatgpt.com,
  chat.openai.com, ws.chatgpt.com, android.chat.openai.com, chess.com)
  and the five TLS fingerprint profiles (CHROME, CHROME_120, FIREFOX,
  SEMI_PYTHON, GO) with their exact flag mappings. Data-plane proof is
  a real measurement (`RxProver`: a genuine SOCKS5 CONNECT plus an HTTP
  request through the entry, or a TUN-side measurement injected by the
  app) — a greeting alone is readiness to try, never proof. When the
  profile chains an exit, the injected `XrayChainLauncher` (implemented
  in `:xray-core`) starts Xray whose exit outbound carries
  `sockopt.dialerProxy` → the Aether entry tag; the final exposed port
  is Xray's serving inbound.
* **Xray engine (`:xray-core`).** Official XTLS Android binaries are
  installed as `libxray.so` and exec'd (`run -c config`). Configs are
  built by `XrayConfigBuilder` (kotlinx.serialization): loopback SOCKS5
  inbound with UDP and sniffing OFF, protocol outbounds for
  VLESS/VMess/Trojan/Shadowsocks/SOCKS/WireGuard/HTTP including REALITY
  (pbk/sid), ws/grpc/httpupgrade/xhttp stream settings, optional TLS
  fragment hop, explicit MUX OFF, chain-shaped policy (handshake 30 s,
  connIdle 1800 s) and TCP DNS (`tcp://1.1.1.1:53`, `tcp://8.8.8.8:53`)
  when chained. Config files go to `noBackupFilesDir/xray/` with
  owner-only permissions and are deleted on stop; the stdout log is
  redacted; unexpected deaths trigger bounded automatic restarts (max 2).
* **Chain matrix.** Entry→exit chains follow the proven compatibility
  matrix in `:core` (`ChainCompatibility`): Aether/WayOut are entries,
  Xray is an exit, the AETHER→XRAY / WAYOUT→XRAY chains use the
  `sockopt.dialerProxy` shape proven upstream.
* **Aimobix (`:aimobix-integration`) — the anti-fake-engine.** Since
  the repo publishes nothing to integrate against, TALA ships a real
  capability report (`CapabilityProbe`) and an honest engine adapter
  (`AimobixEngine`, selectable=false, `connect()` always raises
  `DEPENDENCY_MISSING` with the documented reason). Nothing is faked.

### What was NOT integrated and why

* **Aimobix's methods** — no source/SDK exists in its repository.
* **Psiphon standalone** — psiphon-tunnel-core is GPL-3 and reaches
  Android only through the Aether core build; TALA does not bundle a
  separate GPL-3 integration.
* **Lantern** — radiance core is GPL-3 with no embeddable SDK; a build
  path exists upstream (AetherMobile `scripts/build-lantern.sh`) but is
  not shipped here.
* **Proton VPN / Mozilla VPN** — account-based standalone apps with no
  public embeddable Android SDK/API.

### License compliance checklist

- [x] Project licensed AGPL-3.0-or-later (`LICENSE`, verbatim GNU text).
- [x] Attribution to AetherMobile (AGPL-3.0-or-later) and WayOut
      (AGPL-3.0-only) in `NOTICE` and `THIRD_PARTY_NOTICES.md`.
- [x] Bundled engine licenses listed (Aether AGPL-3.0, Xray MPL-2.0,
      hev MIT; psiphon-tunnel-core GPL-3 and arti MIT/Apache-2.0 noted
      as inside-Aether components).
- [x] Aimobix (Apache-2.0) acknowledged, no code reused.
- [ ] **Distributor's duty:** for every distributed APK, publish the
      complete corresponding source and keep these notices (see
      `THIRD_PARTY_NOTICES.md` for the full AGPL checklist).

### Build instructions

1. **Prerequisites:** Android Studio (AGP 8.7.x), JDK 17, Android SDK
   35, Android NDK (for the hev build), `curl`, `unzip`, `git`, `make`.
2. **Fetch the cores first** (downloads pinned binaries into
   `app/src/main/jniLibs/<abi>/` and the version assets):

   ```bash
   scripts/fetch-cores.sh
   scripts/verify-build.sh
   ```

   Pin updates are deliberate: re-run with `TALA_UPDATE_PINS=1` after a
   reviewed version bump. `GITHUB_TOKEN` (env only) helps with rate
   limits.
3. **Build:** open the project in Android Studio, or
   `gradle assembleDebug`. Unit tests: `gradle testDebugUnitTest`.
4. **CI:** `.github/workflows/build.yml` builds on every push/PR:
   fetch-cores → verify-build → `testDebugUnitTest` → `assembleDebug` +
   `assembleRelease`. Release signing happens only when the four
   `TALA_SIGNING_*` secrets are provided via the environment; otherwise
   the release APK is unsigned. Artifacts: `TALA-VPN-debug.apk`,
   `TALA-VPN-release.apk`, and the test reports.

---

## فارسی

### آنچه هر مخزن مرجع واقعاً در خود دارد (بررسی‌شده با تحلیل کد)

| مخزن | محتوا (واقعیت) | مجوز |
|---|---|---|
| **Aether** (CluvexStudio/Aether نسخه ۲.۵.x؛ فورک patterniha نسخه ۲.۵.۴ استفاده‌شده در WayOut) | یک هستهٔ چندپروتکلی Rust (WARP روی MASQUE، WARP روی WireGuard و راه‌های اختیاری Psiphon/Tor) به‌همراه اپ اندروید Kotlin که آن را ناظرتی اجرا می‌کند. هسته به‌صورت **فایل اجرایی** `libaether.so` در jniLibs منتشر و با `ProcessBuilder` اجرا می‌شود. | AGPL-3.0 |
| **WayOut** | اپ Kotlin که هستهٔ Aether را ناظرتی اجرا می‌کند (آمادگی با سلام SOCKS، یادگیری ناقل MASQUE یعنی H2 در برابر H3+STUN، چرخش SNI و چرخش اثر انگشت TLS) و خروجی **Xray** را با `sockopt.dialerProxy` زنجیر می‌کند. | AGPL-3.0-only |
| **Aimobix** | **فقط README و NOTICE و LICENSE.** هیچ سورس‌کد، SDK یا API منتشر نشده، هرچند README آن از Lantern / Proton VPN / Mozilla VPN به‌عنوان روش اتصال نام می‌برد. | Apache-2.0 |

### چه چیزی در تالا یکپارچه شد و چگونه

* **الگوی آداپتور با یک قرارداد `VpnEngine`.** همهٔ موتورها
  (`:aether-engine`، `:wayout-integration`، `:xray-core` و
  `:aimobix-integration`) قرارداد `VpnEngine` را در `:core` پیاده‌سازی
  می‌کنند و وضعیت مشترک `ConnectionState` را منتشر می‌کنند. تنها یک
  `VpnService` و یک TUN برای کل اپ وجود دارد؛ موتورها خط لوله‌های
  ناظرت‌شدهٔ داخل آن هستند، نه سرویس‌های VPN مستقل.
* **موتور Aether.** `AetherNative` مسیر `libaether.so` را در
  `nativeLibraryDir` پیدا می‌کند، نسخهٔ هسته را از
  `assets/aether/CORE_VERSION` می‌خواند و ABI دستگاه را صادقانه گزارش
  می‌کند. `AetherSupervisor` هسته را با قرارداد پرچم‌های اثبات‌شده اجرا
  می‌کند: `--bind 127.0.0.1:<port> --protocol masque|wireguard --scan
  <mode> --ip both --masque-sni <sni> [--h2] [--opener stun]
  --log-level info`، پنج بلوک پرچم اثر انگشت TLS و متغیرهای محیطی
  `AETHER_CONFIG` / `AETHER_MASQUE_CONFIG` / `AETHER_WG_CONFIG` و
  `HOME` و `TMPDIR` که به `context.filesDir/aether/` اشاره می‌کنند.
  آمادگی یعنی پاسخ سلام SOCKS5 (`0x05 0x01 0x00` → `0x05 0x00`) روی
  پورت مقیدشده (پیش‌فرض 10819) در بودجهٔ اتصال
  (`connect_timeout_sec`، پیش‌فرض ۱۲۰ ثانیه). خط‌های روایت بوت‌استرپ
  به جزئیات واقعی `ConnectionState` نگاشت می‌شوند و IP خروجی از خط
  واقعی `[+] masque exit: <ip> ...` استخراج می‌شود. همهٔ خط‌های لاگ
  پیش از ذخیره از `Redactor` هسته می‌گذرند.
* **موتور WayOut.** همان هستهٔ Aether با قراردادهای WayOut: حافظهٔ
  ناقل MASQUE برای هر شبکه (`MasqueCarrierSelector`؛ اولویت با ناقلِ
  ثابت‌شدهٔ RX، در غیر این صورت تقسیم مساوی، و چرخش محدود پس از سیاه‌چاله
  — حداکثر ۲ راند)، فهرست واقعی چرخش SNI و پنج پروفایل اثر انگشت TLS
  با نگاشت دقیق پرچم‌ها. اثبات صفحهٔ داده یک اندازه‌گیری واقعی است
  (`RxProver`)؛ سلامِتنها فقط آمادگی برای تلاش است، نه اثبات. اگر
  پروفایل زنجیر داشته باشد، `XrayChainLauncher` تزریق‌شده Xray را با
  `sockopt.dialerProxy` به تگ خروجی Aether اجرا می‌کند و پورت نهایی،
  پورت سروِ Xray است.
* **موتور Xray.** باینری‌های رسمی اندروید XTLS به‌صورت `libxray.so`
  نصب و مستقیم اجرا می‌شوند (`run -c config`). پیکربندی‌ها با
  `XrayConfigBuilder` ساخته می‌شوند: inbound ورودی روی 127.0.0.1 با UDP
  روشن و sniffing خاموش، outbound برای VLESS/VMess/Trojan/Shadowsocks/
  SOCKS/WireGuard/HTTP شامل REALITY و ترنسپورت‌های ws/grpc/httpupgrade/
  xhttp، هاپ اختیاری fragment، MUX خاموش، سیاست با بودجهٔ زنجیره‌ای و
  DNS از نوع TCP هنگام زنجیر. فایل کانفیگ در `noBackupFilesDir/xray/`
  با دسترسی فقط‌مالک نوشته و در توقف حذف می‌شود؛ لاگ رداکتی می‌شود و
  مرگ غیرمنتظره حداکثر ۲ بار راه‌اندازی مجدد خودکار دارد.
* **ماتریس زنجیر.** زنجیرهای ورودی→خروجی از ماتریس سازگاری اثبات‌شده در
  `:core` پیروی می‌کنند؛ زنجیرهای AETHER→XRAY و WAYOUT→XRAY با شکل
  `sockopt.dialerProxy` اجرا می‌شوند.
* **Aimobix — الگوی موتورِ ساختگیِ ممنوع.** چون مخزن هیچ چیزی برای
  یکپارچه‌سازی منتشر نکرده، تالا یک گزارش قابلیت واقعی
  (`CapabilityProbe`) و آداپتور صادق (`AimobixEngine` با selectable=false
  و رد شدن همیشگی connect با دلیل مستند) ارائه می‌کند. هیچ چیزی
  ساختگی نیست.

### چه چیزی یکپارچه نشد و چرا

* **روش‌های Aimobix** — هیچ سورس یا SDK در مخزن آن وجود ندارد.
* **Psiphon مستقل** — هستهٔ psiphon-tunnel-core با مجوز GPL-3 فقط از
  راه ساخت هستهٔ Aether به اندروید می‌رسد؛ تالا یکپارچه‌سازی جداگانهٔ
  GPL-3 را باندل نمی‌کند.
* **Lantern** — هستهٔ radiance با مجوز GPL-3 و بدون SDK قابل‌جاسازی؛
  مسیر ساخت در بالادست (اسکریپت `scripts/build-lantern.sh` در
  AetherMobile) هست ولی در اینجا عرضه نشده است.
* **Proton VPN / Mozilla VPN** — اپ‌های مستقل مبتنی بر حساب کاربری،
  بدون SDK عمومی اندروید.

### چک‌لیست انطباق مجوز

- [x] پروژه با AGPL-3.0-or-later (متن کامل GNU) مجوز دارد.
- [x] ارجاع به AetherMobile و WayOut در `NOTICE` و
      `THIRD_PARTY_NOTICES.md`.
- [x] مجوز موتورهای باندل‌شده فهرست شده است.
- [x] Aimobix (Apache-2.0) تأیید شده، بدون استفاده از هیچ کدی.
- [ ] **وظیفهٔ توزیع‌کننده:** برای هر APK منتشرشده، سورس متناظر کامل را
      منتشر کنید و این اعلان‌ها را نگه دارید.

### راهنمای ساخت

1. **پیش‌نیازها:** Android Studio، JDK 17، SDK 35، NDK اندروید،
   `curl`، `unzip`، `git` و `make`.
2. **ابتدا هسته‌ها را دریافت کنید:**

   ```bash
   scripts/fetch-cores.sh
   scripts/verify-build.sh
   ```

   به‌روزرسانی پین‌ها باید آگاهانه باشد: پس از بررسی نسخهٔ جدید، با
   `TALA_UPDATE_PINS=1` اجرا کنید. `GITHUB_TOKEN` (فقط از محیط) برای
   محدودیت نرخ GitHub استفاده می‌شود.
3. **ساخت:** پروژه را در Android Studio باز کنید یا `gradle
   assembleDebug` را اجرا کنید. تست‌های واحد: `gradle
   testDebugUnitTest`.
4. **CI:** فایل `.github/workflows/build.yml` روی هر push/PR اجرا
   می‌شود: دریافت هسته‌ها → تأیید چیدمان → تست → ساخت APK دیباگ و
   ریلیز. امضای ریلیز فقط وقتی انجام می‌شود که چهار راز
   `TALA_SIGNING_*` از طریق محیط داده شده باشد؛ در غیر این صورت APK
   ریلیز بدون امضا است. خروجی‌ها: `TALA-VPN-debug.apk` و
   `TALA-VPN-release.apk` و گزارش تست‌ها.
