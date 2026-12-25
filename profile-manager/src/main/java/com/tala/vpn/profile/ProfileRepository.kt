// SPDX-License-Identifier: AGPL-3.0-or-later
// Copyright (C) 2026 TALA VPN contributors
package com.tala.vpn.profile

import com.tala.vpn.core.model.ParsedProfile
import com.tala.vpn.core.model.Protocol
import com.tala.vpn.core.model.Security
import com.tala.vpn.core.model.Transport
import com.tala.vpn.profile.db.ProfileDao
import com.tala.vpn.profile.db.ProfileDatabase
import com.tala.vpn.profile.db.ProfileEntity
import com.tala.vpn.security.KeystoreVault
import com.tala.vpn.security.LocalDbGuard
import java.util.UUID
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put

/** A profile row with its decrypted credential fields (memory only, never logged). */
data class ProfileView(
    val entity: ProfileEntity,
    val credential: String?,
    val secondaryCredential: String?,
    val extraJson: String?,
)

/**
 * CRUD over the Room profile store with field-level encryption of all
 * credential material (keystore AES-256-GCM). [exportRedacted] never
 * includes secrets; [importRedacted] therefore restores connectivity
 * metadata only, exactly as exported.
 */
class ProfileRepository(
    db: ProfileDatabase,
    vault: KeystoreVault,
) {
    private val dao: ProfileDao = db.profileDao()
    private val crypto = LocalDbGuard.ProfileCrypto(vault)
    private val json = Json { ignoreUnknownKeys = true }

    fun observeProfiles(): Flow<List<ProfileEntity>> = dao.observeAll()

    fun observeFavorites(): Flow<List<ProfileEntity>> = dao.observeFavorites()

    suspend fun get(id: String): ProfileEntity? = dao.getById(id)

    suspend fun count(): Int = dao.count()

    /** Decrypts the credential fields of one entity (or null when absent). */
    suspend fun view(id: String): ProfileView? {
        val entity = dao.getById(id) ?: return null
        return ProfileView(
            entity = entity,
            credential = crypto.decryptField(entity.encryptedCredential),
            secondaryCredential = crypto.decryptField(entity.encryptedSecondary),
            extraJson = crypto.decryptField(entity.encryptedExtraJson),
        )
    }

    /** Persists a parsed profile, encrypting every credential field first. */
    suspend fun addFromParsed(
        parsed: ParsedProfile,
        category: String = "general",
        subscriptionId: String? = null,
    ): String {
        val entity = ProfileEntity(
            id = parsed.id,
            name = parsed.name,
            category = category,
            protocol = parsed.protocol.name,
            address = parsed.address,
            port = parsed.port,
            transport = parsed.transport.name,
            security = parsed.security.name,
            sni = parsed.sni,
            method = parsed.method,
            encryptedCredential = crypto.encryptField(parsed.credential),
            encryptedSecondary = crypto.encryptField(parsed.secondaryCredential),
            encryptedExtraJson = crypto.encryptField(extraJsonOf(parsed)),
            isDefault = dao.count() == 0,
            addedAt = System.currentTimeMillis(),
            subscriptionId = subscriptionId,
        )
        dao.upsert(entity)
        return entity.id
    }

    /** Rebuilds a [ParsedProfile] from the stored (decrypted) row. */
    suspend fun asParsedProfile(id: String): ParsedProfile? {
        val view = view(id) ?: return null
        val e = view.entity
        val extra = view.extraJson?.let { runCatching { json.parseToJsonElement(it).jsonObject }.getOrNull() }
        return ParsedProfile(
            id = e.id,
            name = e.name,
            protocol = runCatching { Protocol.valueOf(e.protocol) }.getOrDefault(Protocol.UNKNOWN),
            address = e.address,
            port = e.port,
            credential = view.credential,
            secondaryCredential = view.secondaryCredential,
            method = e.method,
            transport = runCatching { Transport.valueOf(e.transport) }.getOrDefault(Transport.TCP),
            security = runCatching { Security.valueOf(e.security) }.getOrDefault(Security.NONE),
            sni = e.sni,
            fingerprint = extra?.str("fingerprint"),
            publicKey = extra?.str("publicKey"),
            shortId = extra?.str("shortId"),
            path = extra?.str("path"),
            serviceName = extra?.str("serviceName"),
            hostHeader = extra?.str("hostHeader"),
            flow = extra?.str("flow"),
            allowInsecure = extra?.let { (it["allowInsecure"] as? JsonPrimitive)?.content == "true" } ?: false,
            fragment = extra?.let { (it["fragment"] as? JsonPrimitive)?.content == "true" } ?: false,
            rawLink = null,
            wireguard = extra?.get("wireguard")?.let {
                runCatching { json.decodeFromJsonElement(ParsedProfile.WireGuardConfig.serializer(), it.jsonObject) }.getOrNull()
            },
        )
    }

    suspend fun rename(id: String, name: String) = dao.rename(id, name)

    suspend fun categorize(id: String, category: String) = dao.categorize(id, category)

    suspend fun setDefault(id: String) = dao.setDefault(id)

    suspend fun setFavorite(id: String, favorite: Boolean) = dao.setFavorite(id, favorite)

    suspend fun delete(id: String) = dao.delete(id)

    /** Records a REAL latency test result (measured by the caller). */
    suspend fun markTested(id: String, latencyMs: Int?, ok: Boolean) =
        dao.markTested(id, System.currentTimeMillis(), latencyMs, ok)

    // ---------- redacted export / import ----------

    /**
     * Exports profiles WITHOUT any secret material: credential columns and
     * the encrypted extra blob are excluded entirely. The result is a JSON
     * array of connectivity metadata only.
     */
    suspend fun exportRedacted(): String {
        val rows = dao.observeAll().first()
        val list = rows.map { e ->
            buildJsonObject {
                put("name", e.name)
                put("category", e.category)
                put("protocol", e.protocol)
                put("address", e.address)
                put("port", e.port)
                put("transport", e.transport)
                put("security", e.security)
                put("isDefault", e.isDefault)
                put("isFavorite", e.isFavorite)
            }
        }
        return json.encodeToString(JsonArray.serializer(), JsonArray(list))
    }

    /**
     * Imports a redacted export. Profiles are restored WITHOUT credentials —
     * callers must attach credentials through re-import of real share links
     * if they want usable rows. Returns the number of imported rows.
     */
    suspend fun importRedacted(jsonText: String): Int {
        val array = json.parseToJsonElement(jsonText).let {
            it as? kotlinx.serialization.json.JsonArray
        } ?: return 0
        val now = System.currentTimeMillis()
        val rows = array.mapNotNull { el ->
            val o = el as? JsonObject ?: return@mapNotNull null
            val name = o.str("name") ?: return@mapNotNull null
            val address = o.str("address") ?: return@mapNotNull null
            val port = (o["port"] as? JsonPrimitive)?.content?.toIntOrNull() ?: return@mapNotNull null
            ProfileEntity(
                id = UUID.randomUUID().toString(),
                name = name,
                category = o.str("category") ?: "imported",
                protocol = o.str("protocol") ?: Protocol.UNKNOWN.name,
                address = address,
                port = port,
                transport = o.str("transport") ?: Transport.TCP.name,
                security = o.str("security") ?: Security.NONE.name,
                sni = o.str("sni"),
                method = o.str("method"),
                encryptedCredential = null,
                encryptedSecondary = null,
                encryptedExtraJson = null,
                addedAt = now,
            )
        }
        dao.upsertAll(rows)
        return rows.size
    }

    // ---------- helpers ----------

    private fun extraJsonOf(parsed: ParsedProfile): String = buildJsonObject {
        parsed.fingerprint?.let { put("fingerprint", it) }
        parsed.publicKey?.let { put("publicKey", it) }
        parsed.shortId?.let { put("shortId", it) }
        parsed.path?.let { put("path", it) }
        parsed.serviceName?.let { put("serviceName", it) }
        parsed.hostHeader?.let { put("hostHeader", it) }
        parsed.flow?.let { put("flow", it) }
        put("allowInsecure", parsed.allowInsecure)
        put("fragment", parsed.fragment)
        parsed.wireguard?.let { wg ->
            put("wireguard", Json.encodeToString(ParsedProfile.WireGuardConfig.serializer(), wg))
        }
    }.let { obj ->
        json.encodeToString(JsonObject.serializer(), obj)
    }

    private fun JsonObject.str(key: String): String? =
        (this[key] as? JsonPrimitive)?.content?.takeIf { it.isNotBlank() && it != "null" }
}
