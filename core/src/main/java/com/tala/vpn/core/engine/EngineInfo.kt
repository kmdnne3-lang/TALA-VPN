// SPDX-License-Identifier: AGPL-3.0-or-later
// Copyright (C) 2026 TALA VPN contributors
package com.tala.vpn.core.engine

/**
 * Real engine metadata reported by [VpnEngine.engineInfo].
 *
 * Every value must be measured from the running environment (native
 * library probe, bundled core version file, device ABI) — adapters
 * MUST NOT hardcode versions or pretend a core exists when it does not.
 */
data class EngineInfo(
    val engineId: EngineId,
    val displayName: String,
    /** Version string read from the bundled core's version file or binary; null when unknown. */
    val coreVersion: String?,
    /** Whether the engine's native/executable core is present in this APK. */
    val nativeLibraryFound: Boolean,
    /** Absolute path of the native core, null when absent. */
    val nativeLibraryPath: String?,
    /** Primary device ABI the shipped binary was built for (Build.SUPPORTED_ABIS[0]). */
    val abi: String?,
    /** True when the engine is selectable in the UI (see EngineId.selectable). */
    val selectable: Boolean,
)
