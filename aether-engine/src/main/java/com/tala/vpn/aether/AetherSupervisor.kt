// SPDX-License-Identifier: AGPL-3.0-or-later
// Copyright (C) 2026 TALA VPN contributors
package com.tala.vpn.aether

import android.content.Context
import com.tala.vpn.core.security.Redactor
import java.io.BufferedReader
import java.io.File
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Supervises the Aether Rust core as a child process.
 *
 * Spawn contract mirrored from the proven upstream projects
 * (AetherMobile, CluvexStudio/Aether v2.5.x; patterniha fork v2.5.4
 * used by WayOut — both AGPL-3.0, re-implemented with attribution,
 * not copied wholesale):
 *
 *  * the core is an EXECUTABLE (`libaether.so`) exec'd from
 *    [AetherNative] with ProcessBuilder;
 *  * flags: `--bind 127.0.0.1:<port> --protocol masque|wireguard
 *    --scan <mode> --ip both --masque-sni <sni> [--h2] [--opener stun]
 *    --log-level info`, plus the TLS fingerprint flag block;
 *  * environment: `AETHER_CONFIG`, `AETHER_MASQUE_CONFIG`,
 *    `AETHER_WG_CONFIG` (TOML identity files in a private work dir),
 *    `HOME`, `TMPDIR`;
 *  * readiness = a SOCKS5 greeting (`0x05 0x01 0x00`) answered with
 *    `0x05 0x00` on the bound loopback port (WayOut uses 10819);
 *  * bootstrap narration lines the core prints when provisioning:
 *    "no masque identity found; provisioning", "enrolling MASQUE key",
 *    "registration", "enabling warp", "loaded existing masque identity",
 *    and the exit proof "[+] masque exit: <ip> ...".
 *
 * Greeting is readiness to TRY, never proof the road carries data
 * (WayOut's contract); data-plane proof is the caller's concern.
 *
 * The supervisor owns: the SNI rotation within the connect budget,
 * the redacted ring log, the death callback, and a bounded stop
 * sequence (destroy → waitFor 3 s → destroyForcibly). It owns NO
 * app-level reconnect loop: the core handles its own reconnection.
 *
 * NOTE: the identity TOML files are written by the core itself on
 * first provisioning; this class only creates the work dir, writes a
 * caller-supplied identity (if one was exported earlier) and points
 * the environment variables at the paths. Identity files persist
 * across sessions so the core can "loaded existing masque identity".
 */
class AetherSupervisor(
    private val context: Context,
    private val native: AetherNative,
) {

    // ---------------------------------------------------------------- options

    /** Resolved spawn options; [fromOptions] reads the EngineProfile option map keys. */
    data class SpawnOptions(
        /** "masque" | "wireguard" */
        val protocol: String = PROTOCOL_MASQUE,
        /** "masque" (H3 default) | "h2" (--h2) | "stun" (H3 + --opener stun) */
        val carrier: String = CARRIER_MASQUE,
        /** Explicit SNI, or null to rotate through [SniList.SNIS] within the budget. */
        val sni: String? = null,
        /** Fingerprint profile name, see [Fingerprints]. Default CHROME. */
        val fingerprint: String = "CHROME",
        /** "balanced" | "verified" */
        val scan: String = "balanced",
        /** Loopback port the core binds its SOCKS5 listener on. */
        val port: Int = DEFAULT_PORT,
        /** Overall readiness budget in seconds. */
        val connectTimeoutSec: Int = DEFAULT_CONNECT_TIMEOUT_SEC,
        /** Previously exported WARP/WireGuard identity TOML to seed the work dir. */
        val wgIdentityToml: String? = null,
        /** Previously exported MASQUE identity TOML to seed the work dir. */
        val masqueIdentityToml: String? = null,
    ) {
        companion object {
            const val PROTOCOL_MASQUE = "masque"
            const val PROTOCOL_WIREGUARD = "wireguard"
            const val CARRIER_MASQUE = "masque"
            const val CARRIER_H2 = "h2"
            const val CARRIER_STUN = "stun"
            const val DEFAULT_PORT = 10819
            const val DEFAULT_CONNECT_TIMEOUT_SEC = 120

            /** The EngineProfile option keys this supervisor consumes. */
            const val OPT_CARRIER = "carrier"
            const val OPT_SNI = "sni"
            const val OPT_FINGERPRINT = "fingerprint"
            const val OPT_SCAN = "scan"
            const val OPT_PROTOCOL = "protocol"
            const val OPT_PORT = "port"
            const val OPT_CONNECT_TIMEOUT_SEC = "connect_timeout_sec"
            const val OPT_WG_IDENTITY_TOML = "wg_identity_toml"
            const val OPT_MASQUE_IDENTITY_TOML = "masque_identity_toml"

            fun fromOptions(options: Map<String, String>): SpawnOptions {
                val base = SpawnOptions()
                fun pick(key: String): String? =
                    options[key]?.trim()?.takeIf { it.isNotEmpty() }
                val protocol = pick(OPT_PROTOCOL)?.lowercase()
                val carrier = pick(OPT_CARRIER)?.lowercase()
                val scan = pick(OPT_SCAN)?.lowercase()
                val sni = pick(OPT_SNI)?.takeIf { it != "rotate" }
                val port = pick(OPT_PORT)?.toIntOrNull()?.takeIf { it in 1024..65535 }
                val timeout = pick(OPT_CONNECT_TIMEOUT_SEC)?.toIntOrNull()
                    ?.takeIf { it in 5..600 }
                return base.copy(
                    protocol = when (protocol) {
                        PROTOCOL_WIREGUARD -> PROTOCOL_WIREGUARD
                        PROTOCOL_MASQUE, null -> PROTOCOL_MASQUE
                        else -> PROTOCOL_MASQUE
                    },
                    carrier = when (carrier) {
                        CARRIER_H2, CARRIER_STUN -> carrier
                        else -> CARRIER_MASQUE
                    },
                    sni = sni,
                    fingerprint = pick(OPT_FINGERPRINT)?.uppercase() ?: base.fingerprint,
                    scan = when (scan) {
                        "verified" -> "verified"
                        else -> "balanced"
                    },
                    port = port ?: base.port,
                    connectTimeoutSec = timeout ?: base.connectTimeoutSec,
                    wgIdentityToml = pick(OPT_WG_IDENTITY_TOML),
                    masqueIdentityToml = pick(OPT_MASQUE_IDENTITY_TOML),
                )
            }
        }
    }

    /** Result of one full start (possibly several rotation attempts). */
    data class SpawnOutcome(
        val ready: Boolean,
        val socksPort: Int,
        val exitIp: String?,
        val exitRegion: String?,
        val attempts: Int,
        val elapsedMs: Long,
        val lastError: String?,
    )

    // ------------------------------------------------------------- data tables
    // Transcribed from the upstream MASQUE SNI rotation (WayOut, Dec 2026
    // firewall observations; order matters, do not re-sort). The canonical
    // copy for the WayOut engine lives in :wayout-integration SniRotation;
    // both are transcriptions of the same upstream table.

    object SniList {
        val SNIS: List<String> = listOf(
            "chatgpt.com",
            "grok.com",
            "www.chess.com",
            "www.chatgpt.com",
            "chat.openai.com",
            "ws.chatgpt.com",
            "android.chat.openai.com",
            "chess.com",
        )
    }

    /**
     * The five ClientHello fingerprint profiles and their exact core flags.
     * Transcribed from PattNG's AetherFingerprint table via WayOut's
     * AetherFingerprint.kt (AGPL-3.0, attributed re-implementation).
     */
    object Fingerprints {
        data class Profile(
            val name: String,
            val ciphers: String,
            val grease: Boolean,
            val groups: String,
            val sigalgs: String,
            val tls13Ciphers: String? = null,
            val keyShares: String? = null,
            val greaseSigalgs: Boolean = false,
            val certCompression: String? = null,
            val alps: String? = null,
            val trustAnchors: String? = null,
            val serverPadding: Int? = null,
            val echGrease: Boolean = false,
            val ocspStapling: Boolean = true,
            val sct: Boolean = true,
            val sessionTicket: Boolean = true,
            val permuteExtensions: Boolean = true,
        ) {
            fun arguments(): List<String> = buildList {
                addAll(listOf("--tls-ciphers", ciphers))
                tls13Ciphers?.let { addAll(listOf("--tls13-ciphers", it)) }
                addAll(listOf("--tls-groups", groups))
                keyShares?.let { addAll(listOf("--tls-key-shares", it)) }
                addAll(listOf("--tls-sigalgs", sigalgs))
                certCompression?.let { addAll(listOf("--tls-cert-compression", it)) }
                alps?.let { addAll(listOf("--tls-alps", it)) }
                trustAnchors?.let { addAll(listOf("--tls-trust-anchors", it)) }
                serverPadding?.let { addAll(listOf("--tls-server-padding", it.toString())) }
                if (!grease) add("--disable-grease")
                if (greaseSigalgs) add("--enable-grease-sigalgs")
                if (echGrease) add("--enable-ech-grease")
                if (!ocspStapling) add("--disable-ocsp-stapling")
                if (!sct) add("--disable-sct")
                if (!sessionTicket) add("--disable-session-ticket")
                if (!permuteExtensions) add("--disable-extension-permutation")
            }
        }

        private const val CHROME_EIGHT_SIGALGS =
            "ecdsa_secp256r1_sha256:rsa_pss_rsae_sha256:rsa_pkcs1_sha256:" +
                "ecdsa_secp384r1_sha384:rsa_pss_rsae_sha384:rsa_pkcs1_sha384:" +
                "rsa_pss_rsae_sha512:rsa_pkcs1_sha512"

        private const val CHROME_TRUST_ANCHORS =
            "44947.2.1:44947.2.6:44947.2.13:44947.2.14:44947.2.15:44947.2.18:44947.2.19:" +
                "44947.2.20:52580.200109.1.7:52580.200109.1.8:52580.200109.1.9:" +
                "52580.200109.1.10:52580.200109.1.11:52580.200109.1.12:" +
                "52580.200109.1.13:52580.200109.1.18:52580.200109.1.19:11129.9.1:" +
                "11129.9.4:11129.9.5:11129.9.6:11129.9.7:11129.9.8:11129.9.10:" +
                "11129.9.11:11129.9.12:11129.9.13:11129.9.15"

        val CHROME = Profile(
            name = "CHROME",
            ciphers = "ALL:!aPSK:!ECDSA+SHA1:!3DES",
            grease = true,
            groups = "X25519MLKEM768:X25519:P-256:P-384",
            sigalgs = "mldsa44:mldsa65:mldsa87:$CHROME_EIGHT_SIGALGS",
            greaseSigalgs = true,
            certCompression = "brotli",
            alps = "new",
            trustAnchors = CHROME_TRUST_ANCHORS,
            echGrease = true,
            permuteExtensions = false,
        )

        val CHROME_120 = Profile(
            name = "CHROME_120",
            ciphers = "ALL:!aPSK:!ECDSA+SHA1:!3DES",
            grease = true,
            groups = "X25519:P-256:P-384",
            sigalgs = CHROME_EIGHT_SIGALGS,
            certCompression = "brotli",
            alps = "old",
            echGrease = true,
            permuteExtensions = false,
        )

        val FIREFOX = Profile(
            name = "FIREFOX",
            ciphers = "ECDHE-ECDSA-AES128-GCM-SHA256:ECDHE-RSA-AES128-GCM-SHA256:" +
                "ECDHE-ECDSA-CHACHA20-POLY1305:ECDHE-RSA-CHACHA20-POLY1305:" +
                "ECDHE-ECDSA-AES256-GCM-SHA384:ECDHE-RSA-AES256-GCM-SHA384:" +
                "ECDHE-RSA-AES128-SHA:ECDHE-RSA-AES256-SHA:AES128-GCM-SHA256:" +
                "AES256-GCM-SHA384:AES128-SHA:AES256-SHA",
            grease = false,
            groups = "X25519MLKEM768:X25519:P-256:P-384:P-521",
            sigalgs = "ecdsa_secp256r1_sha256:ecdsa_secp384r1_sha384:ecdsa_secp521r1_sha512:" +
                "rsa_pss_rsae_sha256:rsa_pss_rsae_sha384:rsa_pss_rsae_sha512:" +
                "rsa_pkcs1_sha256:rsa_pkcs1_sha384:rsa_pkcs1_sha512:ecdsa_sha1:rsa_pkcs1_sha1",
            tls13Ciphers = "TLS_AES_128_GCM_SHA256:TLS_CHACHA20_POLY1305_SHA256:" +
                "TLS_AES_256_GCM_SHA384",
            keyShares = "X25519MLKEM768:X25519:P-256",
            certCompression = "zlib:brotli:zstd",
            echGrease = true,
            sessionTicket = false,
            permuteExtensions = false,
        )

        val SEMI_PYTHON = Profile(
            name = "SEMI_PYTHON",
            ciphers = "ECDHE-ECDSA-AES256-GCM-SHA384:ECDHE-RSA-AES256-GCM-SHA384:" +
                "ECDHE-ECDSA-AES128-GCM-SHA256:ECDHE-RSA-AES128-GCM-SHA256:" +
                "ECDHE-ECDSA-CHACHA20-POLY1305:ECDHE-RSA-CHACHA20-POLY1305:" +
                "ECDHE-ECDSA-AES256-SHA:ECDHE-RSA-AES256-SHA:" +
                "ECDHE-ECDSA-AES128-SHA256:ECDHE-RSA-AES128-SHA256",
            grease = false,
            groups = "X25519MLKEM768:X25519:P-256:P-384:P-521",
            sigalgs = "mldsa65:mldsa87:mldsa44:ecdsa_secp256r1_sha256:" +
                "ecdsa_secp384r1_sha384:ecdsa_secp521r1_sha512:ed25519:" +
                "rsa_pss_rsae_sha256:rsa_pss_rsae_sha384:rsa_pss_rsae_sha512:" +
                "rsa_pkcs1_sha256:rsa_pkcs1_sha384:rsa_pkcs1_sha512",
            tls13Ciphers = "TLS_AES_256_GCM_SHA384:TLS_CHACHA20_POLY1305_SHA256:" +
                "TLS_AES_128_GCM_SHA256",
            ocspStapling = false,
            sct = false,
            permuteExtensions = false,
        )

        val GO = Profile(
            name = "GO",
            ciphers = "ECDHE-ECDSA-AES128-GCM-SHA256:ECDHE-RSA-AES128-GCM-SHA256:" +
                "ECDHE-ECDSA-AES256-GCM-SHA384:ECDHE-RSA-AES256-GCM-SHA384:" +
                "ECDHE-ECDSA-CHACHA20-POLY1305:ECDHE-RSA-CHACHA20-POLY1305:" +
                "ECDHE-ECDSA-AES128-SHA:ECDHE-RSA-AES128-SHA:" +
                "ECDHE-ECDSA-AES256-SHA:ECDHE-RSA-AES256-SHA",
            grease = false,
            groups = "X25519MLKEM768:X25519:P-256:P-384:P-521",
            sigalgs = "mldsa44:mldsa65:mldsa87:rsa_pss_rsae_sha256:" +
                "ecdsa_secp256r1_sha256:ed25519:rsa_pss_rsae_sha384:" +
                "rsa_pss_rsae_sha512:rsa_pkcs1_sha256:rsa_pkcs1_sha384:" +
                "rsa_pkcs1_sha512:ecdsa_secp384r1_sha384:ecdsa_secp521r1_sha512",
            sessionTicket = false,
            permuteExtensions = false,
        )

        val ALL: Map<String, Profile> = mapOf(
            CHROME.name to CHROME,
            CHROME_120.name to CHROME_120,
            FIREFOX.name to FIREFOX,
            SEMI_PYTHON.name to SEMI_PYTHON,
            GO.name to GO,
        )

        /** Unknown names resolve to CHROME (the supervisor's documented default). */
        fun byName(name: String?): Profile = ALL[name?.uppercase()] ?: CHROME
    }

    // ------------------------------------------------------------- narration

    /**
     * Maps a raw core stdout line to a ConnectionState detail string.
     * Only real parsed values are ever produced; unmatched lines map to null.
     */
    fun narrationDetail(line: String): String? {
        val l = line.lowercase()
        return when {
            "no masque identity found; provisioning" in l -> "Provisioning WARP identity"
            "no warp identity found; provisioning" in l -> "Provisioning WARP identity"
            "enrolling masque key" in l -> "Enrolling MASQUE key"
            "registration" in l -> "Registering with Cloudflare"
            "enabling warp" in l -> "Enabling WARP"
            "loaded existing masque identity" in l -> "Loaded existing MASQUE identity"
            "loaded existing warp identity" in l -> "Loaded existing WARP identity"
            EXIT_LINE_MARKER in l -> {
                val ip = parseExitIp(line)
                val region = parseExitRegion(line)
                buildString {
                    append("Exit proven")
                    ip?.let { append(": $it") }
                    region?.let { append(" ($it)") }
                }
            }
            else -> null
        }
    }

    // "[+] masque exit: <ip>, IR via FRA, 2400ms to cloudflare, warp on"
    private fun parseExitIp(line: String): String? =
        EXIT_IP_REGEX.find(line)?.groupValues?.get(1)

    private fun parseExitRegion(line: String): String? =
        EXIT_REGION_REGEX.find(line)?.groupValues?.get(1)?.trim()?.takeIf { it.isNotEmpty() }

    // ----------------------------------------------------------------- state

    private val lock = Any()
    private val ringLog = ArrayDeque<String>()
    private var process: Process? = null
    private var currentSocksPort: Int = SpawnOptions.DEFAULT_PORT
    private var startedAtEpochMs: Long? = null
    private var stoppedAtEpochMs: Long? = null
    private var lastFailure: String? = null
    private val intentionalStop = AtomicBoolean(false)
    private val checks = mutableListOf<ReadinessRecord>()

    data class ReadinessRecord(
        val name: String,
        val passed: Boolean,
        val detail: String?,
        val durationMs: Long,
    )

    /** Caller-injected callbacks. */
    var onNarration: ((detail: String) -> Unit)? = null
    var onDeath: ((exitCode: Int?) -> Unit)? = null

    fun isRunning(): Boolean = process?.isAlive == true

    fun lastSocksPort(): Int = currentSocksPort

    fun exitIp(): String? = synchronized(lock) { _exitIp }

    fun exitRegion(): String? = synchronized(lock) { _exitRegion }

    fun failure(): String? = synchronized(lock) { lastFailure }

    fun startedAt(): Long? = synchronized(lock) { startedAtEpochMs }

    fun stoppedAt(): Long? = synchronized(lock) { stoppedAtEpochMs }

    /** Bounded, redacted ring log (all lines already passed through Redactor). */
    fun logSnapshot(): List<String> = synchronized(lock) { ringLog.toList() }

    fun readinessSnapshot(): List<ReadinessRecord> = synchronized(lock) { checks.toList() }

    @Volatile
    private var _exitIp: String? = null

    @Volatile
    private var _exitRegion: String? = null

    // ------------------------------------------------------------------ work

    /** Private work dir: context.filesDir/aether (identity TOMLs live here). */
    fun workDir(): File = File(context.filesDir, "aether")

    private fun prepareWorkDir(options: SpawnOptions): File {
        val dir = workDir()
        dir.mkdirs()
        // Identity files: write caller-supplied TOMLs when given; otherwise
        // keep whatever the core provisioned in a previous session.
        options.wgIdentityToml?.let {
            writeOwnerOnly(File(dir, "aether-wg.toml"), it)
        }
        options.masqueIdentityToml?.let {
            writeOwnerOnly(File(dir, "aether-masque.toml"), it)
        }
        return dir
    }

    private fun writeOwnerOnly(file: File, content: String) {
        file.writeText(content)
        runCatching {
            file.setReadable(false, false); file.setReadable(true, true)
            file.setWritable(false, false); file.setWritable(true, true)
            file.setExecutable(false, false)
        }
    }

    // ----------------------------------------------------------------- start

    /**
     * Full start: stops any current process, then attempts readiness within
     * the connect budget. Without an explicit SNI, the MASQUE SNI rotation
     * runs through [SniList.SNIS], each attempt receiving an equal share of
     * the remaining budget, bounded by the list length. Returns the outcome;
     * never throws for a "did not become ready" result (spawn failures throw).
     */
    fun start(options: SpawnOptions): SpawnOutcome {
        stopInternal(reason = "superseded by a new start")
        val workDir = prepareWorkDir(options)
        val binary = native.executable()
            ?: throw IllegalStateException(
                "This APK does not contain the Aether core (libaether.so); " +
                    "run scripts/fetch-cores.sh and rebuild.",
            )
        val overallDeadline = System.currentTimeMillis() + options.connectTimeoutSec * 1000L

        intentionalStop.set(false)
        synchronized(lock) {
            startedAtEpochMs = System.currentTimeMillis()
            stoppedAtEpochMs = null
            lastFailure = null
            _exitIp = null
            _exitRegion = null
        }

        val fingerprint = Fingerprints.byName(options.fingerprint)
        // MASQUE-only flags: the SNI and the fingerprint block shape MASQUE
        // handshakes; the wireguard protocol path gets the minimal flag set.
        // Without an explicit SNI the rotation runs the full list.
        val snis: List<String> =
            if (options.protocol == SpawnOptions.PROTOCOL_MASQUE && options.sni == null) {
                SniList.SNIS
            } else {
                listOf(options.sni ?: "")
            }
        val maxAttempts = snis.size.coerceAtLeast(1)

        var attempts = 0
        var lastError: String? = null
        while (attempts < maxAttempts) {
            val remainingMs = overallDeadline - System.currentTimeMillis()
            if (remainingMs <= 0) {
                lastError = "connect budget exhausted before attempt ${attempts + 1}"
                break
            }
            val attemptsLeft = maxAttempts - attempts
            val budgetMs = remainingMs / attemptsLeft
            val sni = snis[attempts]
            attempts++
            val outcome = attemptOnce(
                binary, workDir, options, fingerprint, sni, budgetMs,
            )
            if (outcome.second) {
                recordCheck("socks greeting", true, "answered on 127.0.0.1:${options.port}", budgetMs)
                return SpawnOutcome(
                    ready = true,
                    socksPort = options.port,
                    exitIp = exitIp(),
                    exitRegion = exitRegion(),
                    attempts = attempts,
                    elapsedMs = System.currentTimeMillis() - (startedAt() ?: 0L),
                    lastError = null,
                )
            }
            lastError = outcome.first ?: "attempt $attempts did not become ready"
            recordCheck("socks greeting (attempt $attempts)", false, lastError, budgetMs)
            stopInternal(reason = "rotation: $lastError")
        }
        synchronized(lock) {
            stoppedAtEpochMs = System.currentTimeMillis()
            lastFailure = lastError
        }
        return SpawnOutcome(
            ready = false,
            socksPort = options.port,
            exitIp = null,
            exitRegion = null,
            attempts = attempts,
            elapsedMs = System.currentTimeMillis() - (startedAt() ?: 0L),
            lastError = lastError,
        )
    }

    /** One rotation attempt: spawn + readiness poll. Returns (error, ready). */
    private fun attemptOnce(
        binary: File,
        workDir: File,
        options: SpawnOptions,
        fingerprint: Fingerprints.Profile,
        sni: String,
        budgetMs: Long,
    ): Pair<String?, Boolean> {
        recordCheck("native binary", true, binary.absolutePath, 0)

        val args = buildList {
            add(binary.absolutePath)
            addAll(listOf("--bind", "127.0.0.1:${options.port}"))
            addAll(listOf("--protocol", options.protocol))
            if (options.protocol == SpawnOptions.PROTOCOL_MASQUE) {
                addAll(listOf("--scan", options.scan))
                addAll(listOf("--ip", "both"))
                addAll(listOf("--masque-sni", sni))
                if (options.carrier == SpawnOptions.CARRIER_H2) add("--h2")
                addAll(fingerprint.arguments())
                if (options.carrier == SpawnOptions.CARRIER_STUN) {
                    addAll(listOf("--opener", "stun"))
                }
            } else {
                // wireguard: the verified contract passes --ip both and the
                // log level; scan/fingerprint/SNI flags are MASQUE-only.
                addAll(listOf("--ip", "both"))
            }
            addAll(listOf("--log-level", "info"))
        }

        val builder = ProcessBuilder(args)
            .directory(workDir)
            .redirectErrorStream(true)
        builder.environment().apply {
            put("AETHER_CONFIG", File(workDir, "aether.toml").absolutePath)
            put("AETHER_MASQUE_CONFIG", File(workDir, "aether-masque.toml").absolutePath)
            put("AETHER_WG_CONFIG", File(workDir, "aether-wg.toml").absolutePath)
            put("HOME", workDir.absolutePath)
            put("TMPDIR", context.cacheDir.absolutePath)
        }

        val proc = try {
            builder.start()
        } catch (e: Exception) {
            return Pair("spawn failed: ${e.message}", false)
        }
        // NOTE: Android's java.lang.Process (libcore) does NOT expose pid();
        // read the real pid reflectively when the platform provides it.
        val pidText: String = runCatching {
            (proc.javaClass.getMethod("pid").invoke(proc) as Number).toString()
        }.getOrElse {
            runCatching {
                val f = proc.javaClass.getDeclaredField("pid")
                f.isAccessible = true
                (f.get(proc) as Number).toString()
            }.getOrElse { "unknown" }
        }
        recordCheck("process spawn", true, "pid $pidText", 0)

        synchronized(lock) { process = proc }
        currentSocksPort = options.port

        val reader = Thread({
            readOutput(proc)
        }, "aether-out")
        reader.isDaemon = true
        reader.start()

        val deadline = System.currentTimeMillis() + budgetMs
        var bindFailed = false
        var linkerFailed = false
        while (System.currentTimeMillis() < deadline) {
            if (!proc.isAlive) {
                lastFailureLine()?.let { last ->
                    if (last.contains("address already in use", ignoreCase = true)) bindFailed = true
                    if (isLinkerFailure(last)) linkerFailed = true
                }
                return when {
                    linkerFailed -> Pair("core failed to load (Android linker); wrong ABI build?", false)
                    bindFailed -> Pair("port ${options.port} already in use", false)
                    else -> Pair("core exited (code ${proc.exitValue()}) during readiness wait", false)
                }
            }
            if (answersSocks(options.port)) return Pair(null, true)
            try {
                Thread.sleep(READINESS_POLL_MS)
            } catch (e: InterruptedException) {
                Thread.currentThread().interrupt()
                return Pair("readiness wait interrupted", false)
            }
        }
        return Pair("greeting not answered within budget", false)
    }

    private fun isLinkerFailure(line: String): Boolean =
        line.contains("CANNOT LINK EXECUTABLE") ||
            line.contains("cannot locate symbol", ignoreCase = true) ||
            line.contains("dlopen failed", ignoreCase = true)

    private fun lastFailureLine(): String? = synchronized(lock) { ringLog.lastOrNull() }

    // ---------------------------------------------------------------- reader

    private fun readCappedLine(reader: BufferedReader, cap: Int = 8_192): String? {
        val sb = StringBuilder()
        var c: Int
        while (reader.read().also { c = it } >= 0) {
            if (c == '\n'.code) return sb.toString()
            if (sb.length < cap) sb.append(c.toChar())
        }
        return if (sb.isEmpty()) null else sb.toString()
    }

    private fun readOutput(proc: Process) {
        try {
            proc.inputStream.bufferedReader().use { reader ->
                while (true) {
                    val line = readCappedLine(reader) ?: break
                    onOutputLine(line)
                }
            }
        } catch (_: Exception) {
            // stream torn down by stop(); nothing to recover
        } finally {
            if (!intentionalStop.get()) {
                val code = runCatching { proc.exitValue() }.getOrNull()
                synchronized(lock) {
                    stoppedAtEpochMs = System.currentTimeMillis()
                    if (lastFailure == null) {
                        lastFailure = "core exited unexpectedly (code $code)"
                    }
                }
                onDeath?.invoke(code)
            }
        }
    }

    private fun onOutputLine(raw: String) {
        val redacted = Redactor.redact(raw)
        synchronized(lock) {
            if (ringLog.size >= RING_CAPACITY) ringLog.removeFirst()
            ringLog.addLast(redacted)
        }
        narrationDetail(raw)?.let { detail ->
            if (raw.contains(EXIT_LINE_MARKER)) {
                parseExitIp(raw)?.let { _exitIp = it }
                parseExitRegion(raw)?.let { _exitRegion = it }
            }
            onNarration?.invoke(detail)
        }
    }

    // -------------------------------------------------------------- greeting

    private val socksGreeting = byteArrayOf(0x05, 0x01, 0x00)

    /** Proven greeting probe: connect, self-connect guard, expect 0x05 0x00 back. */
    private fun answersSocks(port: Int): Boolean = try {
        Socket().use { socket ->
            socket.connect(InetSocketAddress("127.0.0.1", port), GREETING_CONNECT_TIMEOUT_MS)
            // Self-connect guard: a probe whose source port equals the
            // listener port would read its own greeting back as an answer.
            if (socket.localSocketAddress == socket.remoteSocketAddress) return false
            socket.soTimeout = GREETING_CONNECT_TIMEOUT_MS
            socket.getOutputStream().write(socksGreeting)
            socket.getOutputStream().flush()
            val input = socket.getInputStream()
            input.read() == 0x05 && input.read() == 0x00
        }
    } catch (_: Exception) {
        false
    }

    // ------------------------------------------------------------------ stop

    /**
     * Bounded stop: destroy → waitFor(3 s) → destroyForcibly → reap.
     * Identity TOMLs are intentionally kept for the next session.
     */
    fun stop() {
        intentionalStop.set(true)
        stopInternal(reason = "requested stop")
        synchronized(lock) {
            stoppedAtEpochMs = System.currentTimeMillis()
        }
    }

    private fun stopInternal(reason: String) {
        val proc = synchronized(lock) {
            val p = process
            process = null
            p
        } ?: return
        try {
            proc.destroy()
            if (!proc.waitFor(3, TimeUnit.SECONDS)) {
                proc.destroyForcibly()
                proc.waitFor(2, TimeUnit.SECONDS)
            }
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            runCatching { proc.destroyForcibly() }
        }
    }

    // --------------------------------------------------------------- helpers

    private fun recordCheck(name: String, passed: Boolean, detail: String?, durationMs: Long) {
        synchronized(lock) {
            checks.add(ReadinessRecord(name, passed, detail, durationMs))
            if (checks.size > MAX_CHECKS) checks.removeAt(0)
        }
    }

    companion object {
        const val EXIT_LINE_MARKER = "masque exit:"
        const val RING_CAPACITY = 512
        const val MAX_CHECKS = 64
        const val READINESS_POLL_MS = 250L
        const val GREETING_CONNECT_TIMEOUT_MS = 1_000
        private val EXIT_IP_REGEX = Regex("""masque exit:\s*([0-9a-fA-F:.]+)""")
        private val EXIT_REGION_REGEX = Regex("""masque exit:\s*[^,\s]+,\s*([^,]+),""")
    }
}
