// SPDX-License-Identifier: AGPL-3.0-or-later
// Copyright (C) 2026 TALA VPN contributors
package com.tala.vpn.aimobix

/**
 * Honest capability report for the Aimobix integration attempt.
 *
 * FACTS (verified by repository inspection, not assumption):
 *  * The Aimobix repository (Apache-2.0) contains ONLY README.md,
 *    NOTICE and LICENSE — no source code whatsoever. Its README
 * *claims* Lantern, Proton VPN and Mozilla VPN as connection
 * methods, but nothing in the repo implements or exposes them.
 *  * No official SDK or public API exists for embedding any of the
 * three named methods.
 *
 * TALA therefore reports these methods as NOT_AVAILABLE with the
 * real reasons and the real official route for each — this is the
 * anti-fake-engine pattern: an adapter that honestly refuses instead
 * of pretending.
 */
object CapabilityProbe {

    enum class Status { NOT_AVAILABLE }

    data class MethodStatus(
        val name: String,
        val status: Status,
        /** The verified reason this method cannot be embedded. */
        val reason: String,
        /** The real, official route a user can take instead. */
        val officialReference: String,
    )

    /** The three methods Aimobix's README names — none embeddable. */
    val methods: List<MethodStatus> = listOf(
        MethodStatus(
            name = "Lantern",
            status = Status.NOT_AVAILABLE,
            reason = "Lantern's radiance core is GPL-3 licensed and ships no " +
                "embeddable Android SDK or public API; using it would require " +
                "building the GPL-3 native core (possible via AetherMobile's " +
                "scripts/build-lantern.sh upstream build scripts, not bundled " +
                "in TALA). No Lantern integration is shipped here.",
            officialReference = "Lantern app (getlantern.org); GPL-3 core build " +
                "path: AetherMobile scripts/build-lantern.sh " +
                "(github.com/QW-AI-Code/Aether)",
        ),
        MethodStatus(
            name = "Proton VPN",
            status = Status.NOT_AVAILABLE,
            reason = "Proton VPN is an account-based full client. Its client " +
                "is open source but is a standalone application, not an " +
                "embeddable engine; there is no public Android SDK/API for " +
                "third-party hosts.",
            officialReference = "Proton VPN Android app (github.com/ProtonVPN/" +
                "android-app) — use the official app directly",
        ),
        MethodStatus(
            name = "Mozilla VPN",
            status = Status.NOT_AVAILABLE,
            reason = "Mozilla VPN publishes no public Android SDK or embeddable " +
                "API; its client is a standalone app.",
            officialReference = "Mozilla VPN app (mozilla.org/products/vpn) — " +
                "use the official app directly",
        ),
    )

    /** The integration blocker, stated as the fact it is. */
    const val AIMOBIX_BLOCKER: String =
        "The Aimobix repository contains only README.md, NOTICE and LICENSE " +
            "(Apache-2.0). It publishes no source code, SDK or API for the " +
            "methods its README names, so there is nothing to integrate " +
            "against. TALA will not fake an integration."

    /** Full report, as consumed by the engine diagnostics and the UI detail page. */
    fun probe(): List<MethodStatus> = methods

    /** True when a method by [name] exists in the report (any status). */
    fun knows(name: String): Boolean =
        methods.any { it.name.equals(name, ignoreCase = true) }

    /** The report line for a method name, or null when unknown. */
    fun byName(name: String): MethodStatus? =
        methods.find { it.name.equals(name, ignoreCase = true) }
}
