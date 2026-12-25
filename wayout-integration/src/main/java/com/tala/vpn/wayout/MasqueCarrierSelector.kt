// SPDX-License-Identifier: AGPL-3.0-or-later
// Copyright (C) 2026 TALA VPN contributors
package com.tala.vpn.wayout

import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import java.io.File

/**
 * Evidence-based MASQUE carrier choice (H2 vs H3+STUN), mirroring the
 * WayOut learning behavior: the last carrier that PROVED data-plane
 * RX on a network is preferred; without evidence the attempts split
 * evenly between the two carriers; a carrier that "greets then
 * blackholes" (SOCKS greeting answered but no RX proof within the
 * budget) is flipped for the next round, with bounded flips.
 *
 * Pure decision logic — persistence is delegated to
 * [CarrierMemoryStore]; tests inject an in-memory store. Per-network
 * memory is keyed by the NetworkMonitor's network id ("SSID-less
 * network key"), passed in the EngineProfile options as "network_key".
 */
enum class MasqueCarrier(val type: String) {
    H2("h2"),
    H3_STUN("stun");

    companion object {
        fun fromType(type: String?): MasqueCarrier? =
            entries.find { it.type == type?.lowercase() }
    }
}

@Serializable
data class CarrierMemory(
    /** Carrier type last proven to carry RX on this network. */
    val lastRxProven: String? = null,
    /** Total attempts recorded; drives the even split. */
    val attemptCount: Int = 0,
    /** Blackhole-flip rounds used; bounded at [MasqueCarrierSelector.maxFlipRounds]. */
    val flips: Int = 0,
    /** One-shot override: the carrier the next select() must try. */
    val nextFlipTo: String? = null,
)

/** Persistence seam for per-network memory (a simple map file in production). */
interface CarrierMemoryStore {
    fun load(networkKey: String): CarrierMemory?
    fun save(networkKey: String, memory: CarrierMemory)
}

/** In-memory store for tests and headless use. */
class InMemoryCarrierStore : CarrierMemoryStore {
    private val map = mutableMapOf<String, CarrierMemory>()
    override fun load(networkKey: String): CarrierMemory? = map[networkKey]
    override fun save(networkKey: String, memory: CarrierMemory) {
        map[networkKey] = memory
    }
}

/**
 * File-backed store: one JSON map file under [dir]. Writes are atomic
 * (tmp file + rename). The file holds no secrets — only carrier names
 * and counters.
 */
class FileCarrierMemoryStore(private val dir: File, fileName: String = "masque-carriers.json") :
    CarrierMemoryStore {

    private val file = File(dir, fileName)
    private val json = Json { ignoreUnknownKeys = true }
    private val cache = mutableMapOf<String, CarrierMemory>()
    private var loaded = false

    private fun ensureLoaded() {
        if (loaded) return
        loaded = true
        if (!file.exists()) return
        val text = runCatching { file.readText() }.getOrNull() ?: return
        val parsed = runCatching {
            json.decodeFromString(MEMORY_MAP_SERIALIZER, text)
        }.getOrNull() ?: return
        cache.putAll(parsed)
    }

    override fun load(networkKey: String): CarrierMemory? {
        synchronized(this) {
            ensureLoaded()
            return cache[networkKey]
        }
    }

    override fun save(networkKey: String, memory: CarrierMemory) {
        synchronized(this) {
            ensureLoaded()
            cache[networkKey] = memory
            runCatching {
                dir.mkdirs()
                val tmp = File(dir, file.name + ".tmp")
                tmp.writeText(json.encodeToString(MEMORY_MAP_SERIALIZER, cache))
                if (!tmp.renameTo(file)) {
                    tmp.delete()
                    file.writeText(json.encodeToString(MEMORY_MAP_SERIALIZER, cache))
                }
            }
        }
    }

    private companion object {
        val MEMORY_MAP_SERIALIZER = MapSerializer(
            String.serializer(),
            CarrierMemory.serializer(),
        )
    }
}

class MasqueCarrierSelector(
    private val store: CarrierMemoryStore,
    /** Bounded blackhole flips per network (upstream contract: max 2 rounds). */
    val maxFlipRounds: Int = 2,
) {

    data class Decision(
        val carrier: MasqueCarrier,
        /** Why this carrier was chosen (diagnostics only, no secrets). */
        val reason: String,
        /** True when this decision flips away from a greets-then-blackholes carrier. */
        val flipped: Boolean,
    )

    /** The next carrier for [networkKey], per the evidence rules. */
    fun select(networkKey: String): Decision {
        val memory = store.load(networkKey) ?: CarrierMemory()

        // 1. A one-shot blackhole flip wins (it was just scheduled).
        MasqueCarrier.fromType(memory.nextFlipTo)?.let { flipped ->
            // Single-use: consumed by this select.
            store.save(networkKey, memory.copy(nextFlipTo = null))
            return Decision(flipped, "flip after greets-then-blackholes (round ${memory.flips})", true)
        }

        // 2. Last RX-proven carrier preferred.
        MasqueCarrier.fromType(memory.lastRxProven)?.let { proven ->
            return Decision(proven, "last RX-proven on this network", false)
        }

        // 3. No evidence: even split across attempts.
        val even = if (memory.attemptCount % 2 == 0) MasqueCarrier.H2 else MasqueCarrier.H3_STUN
        return Decision(even, "even split (attempt ${memory.attemptCount + 1})", false)
    }

    /** Real data-plane proof: the carrier is committed for this network. */
    fun recordRxProven(networkKey: String, carrier: MasqueCarrier) {
        val memory = store.load(networkKey) ?: CarrierMemory()
        store.save(
            networkKey,
            memory.copy(
                lastRxProven = carrier.type,
                flips = 0,
                nextFlipTo = null,
                attemptCount = memory.attemptCount + 1,
            ),
        )
    }

    /**
     * Entry greeted but carried no RX within the budget. Schedules a flip
     * to the other carrier — bounded at [maxFlipRounds] rounds; beyond
     * that the same carrier is retried (no endless alternation).
     */
    fun recordGreetsThenBlackholes(networkKey: String, carrier: MasqueCarrier): Boolean {
        val memory = store.load(networkKey) ?: CarrierMemory()
        val flipped = memory.flips < maxFlipRounds
        store.save(
            networkKey,
            memory.copy(
                attemptCount = memory.attemptCount + 1,
                flips = if (flipped) memory.flips + 1 else memory.flips,
                nextFlipTo = if (flipped) other(carrier).type else null,
            ),
        )
        return flipped
    }

    /** The attempt failed outright (no greeting). Counts, no flip scheduled. */
    fun recordFailure(networkKey: String, carrier: MasqueCarrier) {
        val memory = store.load(networkKey) ?: CarrierMemory()
        store.save(networkKey, memory.copy(attemptCount = memory.attemptCount + 1))
    }

    private fun other(carrier: MasqueCarrier): MasqueCarrier =
        if (carrier == MasqueCarrier.H2) MasqueCarrier.H3_STUN else MasqueCarrier.H2
}
