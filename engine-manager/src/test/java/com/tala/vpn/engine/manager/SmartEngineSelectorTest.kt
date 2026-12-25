// SPDX-License-Identifier: AGPL-3.0-or-later
// Copyright (C) 2026 TALA VPN contributors
package com.tala.vpn.engine.manager

import com.tala.vpn.core.engine.EngineId
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SmartEngineSelectorTest {

    private val now = 1_000_000_000_000L // fixed clock

    private fun selector(history: Map<EngineId, EngineHistoryStore.EngineRecord>) =
        SmartEngineSelector(historySnapshot = { history }, nowMs = { now }, currentApi = 33)

    private fun rec(
        id: EngineId,
        successAt: Long? = null,
        failureAt: Long? = null,
        streak: Int = 0,
        ping: Int? = null,
        errorCode: String? = null,
    ) = EngineHistoryStore.EngineRecord(id, successAt, failureAt, streak, ping, errorCode)

    private val online = NetworkFacts(online = true, metered = false, ipv6Available = false)

    private fun candidate(id: EngineId, lib: Boolean = true, minApi: Int = 21) =
        SmartCandidate(id, id.displayName, minApi, lib)

    @Test
    fun `missing native library is a hard veto`() = runBlocking {
        val result = selector(emptyMap()).rank(
            listOf(candidate(EngineId.AETHER, lib = false)),
            online,
        )
        val rec = result.single()
        assertTrue(rec.vetoed)
        assertEquals(Double.NEGATIVE_INFINITY, rec.score, 0.0)
        assertTrue(rec.reasons.first().contains("کتابخانه بومی"))
    }

    @Test
    fun `engine below android requirement is vetoed with real version numbers`() = runBlocking {
        val result = selector(emptyMap()).rank(
            listOf(candidate(EngineId.XRAY, minApi = 40)),
            online,
        )
        val rec = result.single()
        assertTrue(rec.vetoed)
        assertTrue(rec.reasons.first().contains("۴۰"))
    }

    @Test
    fun `offline network vetoes everything`() = runBlocking {
        val result = selector(emptyMap()).rank(
            listOf(candidate(EngineId.AETHER)),
            NetworkFacts(online = false, metered = false, ipv6Available = false),
        )
        assertTrue(result.single().vetoed)
    }

    @Test
    fun `recent success outranks no history`() = runBlocking {
        val ranked = selector(
            mapOf(EngineId.AETHER to rec(EngineId.AETHER, successAt = now - 2 * 3_600_000L)),
        ).rank(
            listOf(candidate(EngineId.XRAY), candidate(EngineId.AETHER)),
            online,
        )
        assertEquals(EngineId.AETHER, ranked.first().engineId)
        assertTrue(ranked.first().score > ranked.last().score)
        assertTrue(ranked.first().reasons.any { it.contains("آخرین اتصال موفق") && it.contains("۲ ساعت پیش") })
    }

    @Test
    fun `proven ping contributes and null ping contributes nothing`() = runBlocking {
        val withPing = selector(
            mapOf(EngineId.AETHER to rec(EngineId.AETHER, successAt = now, ping = 100)),
        ).rank(listOf(candidate(EngineId.AETHER)), online).single()
        val withoutPing = selector(
            mapOf(EngineId.AETHER to rec(EngineId.AETHER, successAt = now)),
        ).rank(listOf(candidate(EngineId.AETHER)), online).single()

        assertEquals(0.4 * (500 - 100) / 500, withPing.score - withoutPing.score, 0.001)
        assertTrue(withPing.reasons.any { it.contains("۱۰۰") })
        assertFalse(withoutPing.reasons.any { it.contains("تأخیر") })
    }

    @Test
    fun `failure streak penalizes`() = runBlocking {
        val penalized = selector(
            mapOf(EngineId.AETHER to rec(EngineId.AETHER, failureAt = now, streak = 4, errorCode = "CONNECTION_TIMEOUT")),
        ).rank(listOf(candidate(EngineId.AETHER)), online).single()
        val clean = selector(emptyMap()).rank(listOf(candidate(EngineId.AETHER)), online).single()

        assertEquals(-0.4 - 4 * 0.15, penalized.score - clean.score, 0.001)
        assertTrue(penalized.reasons.any { it.contains("۴ بار متوالی ناموفق") })
        assertTrue(penalized.reasons.any { it.contains("CONNECTION_TIMEOUT") })
    }

    @Test
    fun `ranking is descending and vetoes land last`() = runBlocking {
        val ranked = selector(
            mapOf(
                EngineId.AETHER to rec(EngineId.AETHER, successAt = now, ping = 50),
                EngineId.XRAY to rec(EngineId.XRAY, failureAt = now - 1000, streak = 3),
            ),
        ).rank(
            listOf(
                candidate(EngineId.TOR, lib = false),
                candidate(EngineId.XRAY),
                candidate(EngineId.AETHER),
            ),
            online,
        )
        assertEquals(listOf(EngineId.AETHER, EngineId.XRAY, EngineId.TOR), ranked.map { it.engineId })
        assertTrue(ranked.last().vetoed)
    }

    @Test
    fun `persian relative time formatting is exact`() {
        assertEquals("همین حالا", SmartEngineSelector.relativeTimeFa(now - 30_000, now))
        assertEquals("۵ دقیقه پیش", SmartEngineSelector.relativeTimeFa(now - 5 * 60_000, now))
        assertEquals("۳ ساعت پیش", SmartEngineSelector.relativeTimeFa(now - 3 * 3_600_000, now))
        assertEquals("۲ روز پیش", SmartEngineSelector.relativeTimeFa(now - 2 * 86_400_000, now))
    }

    @Test
    fun `persian digit conversion is exact`() {
        assertEquals("۲", SmartEngineSelector.faDigits(2))
        assertEquals("۴۰", SmartEngineSelector.faDigits(40))
    }
}
