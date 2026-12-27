package ru.lavafrai.svogame.gameMod.common.startup

import java.io.File
import net.minecraft.core.registries.Registries
import net.minecraft.resources.ResourceKey
import net.minecraft.resources.ResourceLocation
import net.minecraft.server.MinecraftServer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import ru.lavafrai.svogame.shared.models.AABB
import ru.lavafrai.svogame.shared.models.MapInfoResult
import ru.lavafrai.svogame.shared.models.TeamZones
import ru.lavafrai.svogame.shared.models.TriggerMap

/** Legacy startup writes a fixed subset of maps.json to mapinfo.json. Read
 * only the selected entry's extra fields, once when preparing a match. */
object BoundaryCatalog {
    private val fields = setOf("trigger", "forbidden_zones", "forbiddenZones", "team_zones", "teamZones")

    fun apply(info: MapInfoResult.Success, catalog: File): MapInfoResult.Success {
        if (!catalog.isFile) return info
        val hasBoundaries = info.teamZones.isNotEmpty() || info.forbiddenZones.isNotEmpty()
        if (hasBoundaries && info.trigger != null) return info
        val entries = Json.parseToJsonElement(catalog.readText()).jsonObject["maps"]?.jsonArray ?: return info
        val candidates = entries.filterIsInstance<JsonObject>().filter { it["id"]?.jsonPrimitive?.content == info.mapId }
        if (candidates.none { entry -> fields.any { it in entry } }) return info
        require(candidates.size == 1) { "Ambiguous map id in maps.json: ${info.mapId}" }
        val entry = candidates.single()
        fun field(snake: String, camel: String) = entry[snake] ?: entry[camel]
        val trigger = info.trigger ?: entry["trigger"]?.let { Json.decodeFromJsonElement<TriggerMap>(it) }
        if (hasBoundaries) return info.copy(trigger = trigger)
        return info.copy(
            trigger = trigger,
            forbiddenZones = field("forbidden_zones", "forbiddenZones")
                ?.let { Json.decodeFromJsonElement<List<AABB>>(it) }.orEmpty(),
            teamZones = field("team_zones", "teamZones")
                ?.let { Json.decodeFromJsonElement<Map<String, TeamZones>>(it) }.orEmpty(),
        )
    }

    /** Reject a configuration that would start a countdown at a team's own spawn. */
    fun validateCtf(map: MapInfoResult.Success, server: MinecraftServer): String? {
        for ((side, spawn) in listOf("attack" to map.attackRespawn, "defense" to map.defenseRespawn)) {
            val location = ResourceLocation.tryParse(spawn.dimension)
            if (location == null || server.getLevel(ResourceKey.create(Registries.DIMENSION, location)) == null)
                return "Map ${map.mapId}: $side spawn uses unknown dimension ${spawn.dimension}"
            val violation = map.violation(side, spawn.dimension, spawn.x + 0.5, spawn.y + 0.5, spawn.z + 0.5,
                ignoreY = false, preparing = true)
            if (violation != null) return "Map ${map.mapId}: $side spawn $spawn violates $violation"
        }
        return null
    }
}
