package ru.lavafrai.svogame.shared.models

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*
import java.io.File

/** Decode only the selected entry. Old CTF maps may have no trigger settings.
 * Trigger-only maps need no flag stand or attack/defence assignments. */
object MapCatalog {
    private val format = Json { ignoreUnknownKeys = true }

    @Serializable
    private data class Respawns(val attackRespawn: Coordinates, val defenseRespawn: Coordinates)

    @Serializable
    private data class Entry(
        val id: String,
        val archivePath: String,
        val extractPath: String = "world",
        val bounds: AABB,
        val safezones: List<AABB> = emptyList(),
        val respawns: Respawns? = null,
        val attackRespawnZone: AABB? = null,
        val trigger: TriggerMap? = null,
    )

    fun read(file: File, id: MapId): MapInfoResult.Success {
        val entries = format.parseToJsonElement(file.readText()).jsonObject.getValue("maps").jsonArray
        val matches = entries.map { it.jsonObject }.filter { it["id"]?.jsonPrimitive?.content == id.id }
        require(matches.size == 1) { "Нужна ровно одна запись ${id.id} в ${file.name}" }
        val raw = matches.single()
        val entry = format.decodeFromJsonElement<Entry>(raw)
        val attack = requireNotNull(entry.respawns?.attackRespawn ?: entry.trigger?.spawns?.get("red")) {
            "Нет спауна red или attackRespawn"
        }
        val defense = requireNotNull(entry.respawns?.defenseRespawn ?: entry.trigger?.spawns?.get("blue")) {
            "Нет спауна blue или defenseRespawn"
        }
        val zone = entry.attackRespawnZone ?: AABB(attack.dimension, attack.x, attack.y, attack.z, attack.x, attack.y, attack.z)
        val forbidden = raw["forbidden_zones"] ?: raw["forbiddenZones"]
        val teamZones = raw["team_zones"] ?: raw["teamZones"]
        return MapInfoResult.Success(
            entry.id, entry.archivePath, entry.extractPath, attack, defense, entry.safezones, zone, entry.bounds,
            forbidden?.let { format.decodeFromJsonElement<List<AABB>>(it) }.orEmpty(),
            teamZones?.let { format.decodeFromJsonElement<Map<String, TeamZones>>(it) }.orEmpty(),
            entry.trigger,
        )
    }
}
