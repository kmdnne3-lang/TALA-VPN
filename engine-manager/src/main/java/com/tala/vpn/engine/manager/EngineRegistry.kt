// SPDX-License-Identifier: AGPL-3.0-or-later
// Copyright (C) 2026 TALA VPN contributors
package com.tala.vpn.engine.manager

import android.content.Context
import com.tala.vpn.core.engine.EngineId
import com.tala.vpn.core.engine.VpnEngine
import java.io.File

/**
 * Registry of engine adapters, populated once at app startup.
 *
 * Install status is computed really: the engine's declared native libraries
 * are looked up in the APK's `nativeLibraryDir` on the filesystem, and/or
 * the engine's own [com.tala.vpn.core.engine.EngineInfo.nativeLibraryFound]
 * probe is honored when no explicit library names were registered.
 */
class EngineRegistry(private val context: Context) {

    data class EngineInstallStatus(
        val engineId: EngineId,
        /** Base names whose `lib<name>.so` was found in nativeLibraryDir. */
        val foundLibraries: List<String>,
        /** Base names declared but missing on disk. */
        val missingLibraries: List<String>,
        /** True when the engine's core is actually available to run. */
        val available: Boolean,
        /** True when availability came from the engine's own EngineInfo probe. */
        val detectedViaEngineInfo: Boolean,
    )

    private val engines = LinkedHashMap<EngineId, VpnEngine>()

    /**
     * Base names declared per engine by the integration modules, e.g.
     * `["aether"]` for `libaether.so`. Registration happens at startup.
     */
    private val declaredLibraries = mutableMapOf<EngineId, List<String>>()

    fun register(engine: VpnEngine) {
        engines[engine.id] = engine
    }

    /** Declares which native library base names belong to an engine. */
    fun registerNativeLibraries(engineId: EngineId, baseNames: List<String>) {
        declaredLibraries[engineId] = baseNames.filter { it.isNotBlank() }
    }

    fun all(): List<VpnEngine> = engines.values.toList()

    fun find(id: EngineId): VpnEngine? = engines[id]

    fun nativeLibraryDir(): File? =
        context.applicationInfo.nativeLibraryDir?.let { File(it) }?.takeIf { it.isDirectory }

    /** Real filesystem probe for `lib<baseName>.so`. */
    fun isNativeLibraryPresent(baseName: String): Boolean =
        nativeLibraryDir()?.let { dir -> File(dir, "lib$baseName.so").exists() } ?: false

    /** Every shared object shipped in the APK (real scan, no guessing). */
    fun listShippedNativeLibraries(): List<String> =
        nativeLibraryDir()?.listFiles()
            ?.filter { it.isFile && it.name.endsWith(".so") }
            ?.map { it.name }
            ?.sorted()
            ?: emptyList()

    fun installStatus(id: EngineId): EngineInstallStatus {
        val engine = engines[id]
        val declared = declaredLibraries[id]
            ?: engine?.engineInfo()?.nativeLibraryPath?.let { path ->
                listOf(File(path).name.removePrefix("lib").removeSuffix(".so"))
            }
            ?: emptyList()
        val dir = nativeLibraryDir()
        val found = declared.filter { dir != null && File(dir, "lib$it.so").exists() }
        val missing = declared.filterNot { it in found }
        val viaEngineInfo = engine?.engineInfo()?.nativeLibraryFound ?: false
        val available = if (declared.isEmpty()) viaEngineInfo else found.isNotEmpty()
        return EngineInstallStatus(
            engineId = id,
            foundLibraries = found,
            missingLibraries = missing,
            available = available,
            detectedViaEngineInfo = declared.isEmpty() && viaEngineInfo,
        )
    }

    fun installStatusForAll(): Map<EngineId, EngineInstallStatus> =
        engines.keys.associateWith { installStatus(it) }
}
