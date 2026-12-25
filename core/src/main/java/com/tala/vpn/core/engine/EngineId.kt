// SPDX-License-Identifier: AGPL-3.0-or-later
// Copyright (C) 2026 TALA VPN contributors
package com.tala.vpn.core.engine

/**
 * Stable identifiers for every engine known to TALA VPN.
 *
 * The [hierarchy] field encodes real parent/child relationships:
 * WARP and MASQUE are transport carriers *inside* the Aether engine
 * (verified against AetherMobile/Aether and WayOut: both supervise the
 * Aether Rust core with `--protocol masque` / `--protocol wireguard`),
 * therefore they are NOT standalone selectable engines in the UI.
 */
enum class EngineId(
    val displayName: String,
    /** Parent engine id when this is a carrier/sub-capability, null for top-level engines. */
    val parent: EngineId? = null,
    /** Whether the engine can be selected as an independent connection engine. */
    val selectable: Boolean = true,
) {
    AETHER("Aether Engine"),
    WAYOUT("WayOut Engine"),
    XRAY("Xray Engine"),
    LANTERN("Lantern"),
    PSIPHON("Psiphon"),
    TOR("Tor"),
    WIREGUARD("WireGuard"),
    WARP("WARP", parent = AETHER, selectable = false),
    MASQUE("MASQUE", parent = AETHER, selectable = false),
    /**
     * Aimobix is a documented, non-selectable entry: its repository
     * publishes no source/SDK (README/NOTICE/LICENSE only), so TALA
     * ships an honest capability report instead of an integration.
     */
    AIMOBIX("Aimobix", selectable = false),
    CUSTOM("Custom Profiles");

    /** Full chain of ids from this engine up to its top-level parent. */
    val hierarchy: List<EngineId>
        get() = buildList {
            add(this@EngineId)
            var p = parent
            while (p != null) {
                add(p)
                p = p.parent
            }
        }
}
