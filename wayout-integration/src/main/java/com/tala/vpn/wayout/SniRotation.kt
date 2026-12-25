// SPDX-License-Identifier: AGPL-3.0-or-later
// Copyright (C) 2026 TALA VPN contributors
package com.tala.vpn.wayout

/**
 * The MASQUE SNI rotation list, transcribed from the proven WayOut
 * table (Dec 2026 firewall observations, order matters — do not re-sort):
 *
 * chatgpt.com (first, the Irancell name), grok.com (second),
 * www.chess.com (third), then the whole chatgpt family
 * (www.chatgpt.com, chat.openai.com, ws.chatgpt.com,
 * android.chat.openai.com) and chess.com.
 *
 * NOTE: www.cloudflare.com was blocked as a MASQUE SNI upstream around
 * 2026-12-07 and is deliberately NOT in the rotation.
 *
 * WayOut upstream is AGPL-3.0-only: this table is a re-transcription
 * with attribution (see NOTICE), not a wholesale code copy.
 */
object SniRotation {

    /** The rotation order, exactly as proven upstream. */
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

    /**
     * An SNI is valid for rotation only if it is in the proven list;
     * arbitrary user-provided names are rejected, never silently used.
     */
    fun isKnown(sni: String): Boolean = sni.trim().lowercase() in SNIS.map { it.lowercase() }

    /** Rotation order starting at [start] (index into [SNIS]). */
    fun rotationFrom(start: Int): List<String> =
        if (SNIS.isEmpty()) emptyList()
        else List(SNIS.size) { SNIS[Math.floorMod(start + it, SNIS.size)] }
}
