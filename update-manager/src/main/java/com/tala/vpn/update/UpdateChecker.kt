// SPDX-License-Identifier: AGPL-3.0-or-later
// Copyright (C) 2026 TALA VPN contributors
package com.tala.vpn.update

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import com.tala.vpn.core.security.Redactor
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * Real GitHub Releases update checker.
 *
 *  - [checkLatest] queries `https://api.github.com/repos/{repo}/releases/latest`
 *    (repo configurable; default "TALA-VPN/TALA-VPN") and parses tag_name,
 *    the changelog body and assets.
 *  - [downloadAsset] streams to disk while computing SHA-256; when an
 *    expected hash (from a release body line `sha256:<hex> [filename]`)
 *    is supplied, a mismatch deletes the partial file and refuses to
 *    complete the download.
 *  - [verifySignature] computes the APK signing-certificate SHA-256 digest
 *    and compares it to [expectedReleaseFingerprint]. NOTE: the release
 *    fingerprint MUST be configured by the app layer (build config /
 *    settings); without it verification refuses to pass rather than
 *    guessing. There are NO silent installs — the caller (UI) drives the
 *    PackageInstaller intent explicitly with the returned verification.
 */
class UpdateChecker(
    private val repository: String = DEFAULT_REPO,
    baseClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .build(),
    /** Configured release signing-certificate fingerprint (hex, colons optional). */
    private val expectedReleaseFingerprint: String? = null,
) {
    data class ReleaseAsset(val name: String, val url: String, val size: Long)

    data class ReleaseInfo(
        val tagName: String,
        val name: String?,
        val changelog: String?,
        val assets: List<ReleaseAsset>,
    )

    data class UpdateCheckResult(
        val currentVersion: String,
        val latestTag: String?,
        val updateAvailable: Boolean,
        val release: ReleaseInfo?,
        val error: String?,
    )

    data class SignatureVerification(
        val verified: Boolean,
        val computedFingerprint: String?,
        val expectedFingerprint: String?,
        val reason: String,
    )

    private val client = baseClient
    private val json = Json { ignoreUnknownKeys = true }

    suspend fun checkLatest(currentVersion: String): UpdateCheckResult =
        withContext(Dispatchers.IO) {
            try {
                val request = Request.Builder()
                    .url("https://api.github.com/repos/$repository/releases/latest")
                    .header("Accept", "application/vnd.github+json")
                    .header("User-Agent", USER_AGENT)
                    .build()
                client.newCall(request).execute().use { response ->
                    if (response.code == 404) {
                        return@use UpdateCheckResult(currentVersion, null, false, null, "no releases published yet")
                    }
                    if (!response.isSuccessful) {
                        throw IOException("GitHub API HTTP ${response.code}")
                    }
                    val root = json.parseToJsonElement(response.body?.string() ?: throw IOException("empty body")).jsonObject
                    val tag = root.str("tag_name") ?: throw IOException("missing tag_name")
                    val assets = (root["assets"] as? JsonArray ?: JsonArray(emptyList()))
                        .mapNotNull { el ->
                            val o = el as? JsonObject ?: return@mapNotNull null
                            val name = o.str("name") ?: return@mapNotNull null
                            val url = o.str("browser_download_url") ?: return@mapNotNull null
                            val size = (o["size"] as? JsonPrimitive)?.content?.toLongOrNull() ?: 0L
                            ReleaseAsset(name, url, size)
                        }
                    val release = ReleaseInfo(tag, root.str("name"), root.str("body"), assets)
                    UpdateCheckResult(
                        currentVersion = currentVersion,
                        latestTag = tag,
                        updateAvailable = VersionComparator.isNewer(tag, currentVersion),
                        release = release,
                        error = null,
                    )
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                UpdateCheckResult(
                    currentVersion,
                    null,
                    false,
                    null,
                    Redactor.redact(e.message ?: e.javaClass.simpleName),
                )
            }
        }

    /**
     * Parses expected SHA-256 values from the release body, lines of the form
     * `sha256:<hex>` or `sha256:<hex> <asset-filename>`. When no filename is
     * given and there is exactly one APK asset, the hash applies to it.
     */
    fun expectedSha256For(release: ReleaseInfo?): Map<String, String> {
        val body = release?.changelog ?: return emptyMap()
        val regex = Regex("sha256:\\s*([0-9a-fA-F]{64})(?:\\s+([\\w.\\-]+))?")
        val out = mutableMapOf<String, String>()
        regex.findAll(body).forEach { m ->
            val hash = m.groupValues[1].lowercase()
            val file = m.groupValues[2]
            if (file.isNotBlank()) {
                out[file] = hash
            } else if (out.size == 0 && release.assets.size == 1) {
                out[release.assets.single().name] = hash
            }
        }
        return out
    }

    /** Streams the asset into [targetFile], verifying SHA-256 when provided. */
    suspend fun downloadAsset(
        url: String,
        targetFile: File,
        expectedSha256: String? = null,
    ): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            if (!url.startsWith("https://")) throw IOException("download url must be https")
            val digest = MessageDigest.getInstance("SHA-256")
            val request = Request.Builder().url(url).header("User-Agent", USER_AGENT).build()
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) throw IOException("HTTP ${response.code} while downloading")
                val tmp = File(targetFile.parentFile, targetFile.name + ".part")
                try {
                    tmp.outputStream().use { out ->
                        response.body?.byteStream()?.use { src ->
                            val buf = ByteArray(64 * 1024)
                            while (true) {
                                val r = src.read(buf)
                                if (r < 0) break
                                digest.update(buf, 0, r)
                                out.write(buf, 0, r)
                            }
                        } ?: throw IOException("empty download body")
                    }
                    val hash = digest.digest().joinToString("") { "%02x".format(it) }
                    if (expectedSha256 != null && !hash.equals(expectedSha256.replace(":", "").lowercase(), ignoreCase = true)) {
                        tmp.delete()
                        throw IllegalStateException(
                            "sha256 mismatch: expected $expectedSha256, downloaded $hash — refusing to install",
                        )
                    }
                    if (!tmp.renameTo(targetFile)) {
                        tmp.copyTo(targetFile, overwrite = true)
                        tmp.delete()
                    }
                    targetFile
                } catch (t: Throwable) {
                    tmp.delete()
                    throw t
                }
            }
        }
    }

    /**
     * Computes the APK signing certificate SHA-256 and compares it with the
     * configured release fingerprint. No install is ever performed here.
     */
    fun verifySignature(context: Context, file: File): SignatureVerification {
        val expected = expectedReleaseFingerprint?.replace(":", "")?.lowercase()
        val pm = context.packageManager
        val flags = PackageManager.GET_SIGNING_CERTIFICATES or PackageManager.GET_SIGNATURES
        val info = pm.getPackageArchiveInfo(file.absolutePath, flags)
        if (info == null) {
            return SignatureVerification(false, null, expected, "APK could not be parsed; refusing verification")
        }
        val certs: List<ByteArray> = if (Build.VERSION.SDK_INT >= 28) {
            info.signingInfo?.signingCertificateHistory?.map { it.toByteArray() } ?: emptyList()
        } else {
            @Suppress("DEPRECATION")
            info.signatures?.map { it.toByteArray() } ?: emptyList()
        }
        if (certs.isEmpty()) {
            return SignatureVerification(false, null, expected, "no signing certificates found in the APK")
        }
        val fingerprints = certs.map { cert ->
            MessageDigest.getInstance("SHA-256").digest(cert).joinToString("") { "%02x".format(it) }
        }
        val computed = fingerprints.first()
        if (expected == null) {
            return SignatureVerification(
                false,
                computed,
                null,
                "no release fingerprint configured — set it before trusting an update",
            )
        }
        val matched = fingerprints.any { it.equals(expected, ignoreCase = true) }
        return SignatureVerification(
            matched,
            computed,
            expected,
            if (matched) "signing certificate matches the configured release fingerprint"
            else "signing certificate does NOT match the configured release fingerprint",
        )
    }

    private fun JsonObject.str(key: String): String? =
        (this[key] as? JsonPrimitive)?.content?.takeIf { it.isNotBlank() }

    companion object {
        const val DEFAULT_REPO = "TALA-VPN/TALA-VPN"
        private const val USER_AGENT = "TALA-VPN"
    }
}
