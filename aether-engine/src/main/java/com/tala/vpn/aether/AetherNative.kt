// SPDX-License-Identifier: AGPL-3.0-or-later
// Copyright (C) 2026 TALA VPN contributors
package com.tala.vpn.aether

import android.content.Context
import android.os.Build
import java.io.File

/**
 * Locates and describes the bundled Aether Rust core.
 *
 * Proven upstream shape (AetherMobile / WayOut): the core is NOT an
 * Android shared library — it is shipped as an EXECUTABLE named
 * `libaether.so` inside `jniLibs/<abi>/`. With
 * `android.packagingOptions.jniLibs.useLegacyPackaging = true` the
 * extractor places it in `applicationInfo.nativeLibraryDir`, from
 * where it is exec'd directly with ProcessBuilder.
 *
 * Every value reported here is measured at runtime; a missing binary,
 * a missing version asset or an unknown ABI are honest nulls — never
 * fabricated placeholders.
 */
class AetherNative(private val context: Context) {

    /** Executable name inside jniLibs (ABI directories are flattened by the extractor). */
    val binaryName: String = "libaether.so"

    /** Version asset bundled next to the Kotlin sources by scripts/fetch-cores.sh. */
    val versionAssetPath: String = "aether/CORE_VERSION"

    /**
     * The result of a real filesystem/asset probe. `found == false`
     * means this APK cannot run the Aether engine at all.
     */
    data class AetherNativeStatus(
        val found: Boolean,
        val path: String?,
        val version: String?,
        val abi: String?,
    )

    fun detect(): AetherNativeStatus {
        val nativeDir = context.applicationInfo.nativeLibraryDir
        val binary = File(nativeDir, binaryName)
        val found = binary.exists() && binary.isFile
        return AetherNativeStatus(
            found = found,
            path = if (found) binary.absolutePath else null,
            version = readBundledVersion(),
            abi = detectAbi(),
        )
    }

    /**
     * Reads `assets/aether/CORE_VERSION`, written by scripts/fetch-cores.sh
     * from the release tag the binary was actually downloaded from.
     * Returns null (never a guess) when the asset is absent or unreadable.
     */
    fun readBundledVersion(): String? = runCatching {
        context.assets.open(versionAssetPath).bufferedReader().use { reader ->
            reader.readLine()?.trim()?.takeIf { it.isNotEmpty() }
        }
    }.getOrNull()

    /**
     * The ABI the shipped binary was packaged for, taken from the device's
     * supported ABI list (the jniLibs installer picks the first match).
     */
    fun detectAbi(): String? =
        Build.SUPPORTED_ABIS.firstOrNull { it.isNotBlank() }

    /** Convenience probe used by the engine before any spawn attempt. */
    fun executable(): File? {
        val binary = File(context.applicationInfo.nativeLibraryDir, binaryName)
        return if (binary.exists() && binary.isFile && binary.canExecute()) binary else null
    }
}
