package dev.svocraft.test

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import ru.lavafrai.svogame.gameMod.common.startup.BoundaryCatalog
import ru.lavafrai.svogame.shared.models.AABB
import ru.lavafrai.svogame.shared.models.BoundaryViolation
import ru.lavafrai.svogame.shared.models.Coordinates
import ru.lavafrai.svogame.shared.models.MapInfoResult
import ru.lavafrai.svogame.shared.models.TeamZones
import java.io.File

/** The old launcher copies only selected fields from maps.json into mapinfo.json. */
object BoundsCatalogTest {
    private const val DIM = "minecraft:overworld"

    private fun legacyInfo(entry: JsonObject): MapInfoResult.Success {
        val respawns = entry.getValue("respawns").jsonObject
        val legacy = buildJsonObject {
            put("type", "success")
            put("map_id", entry.getValue("id"))
            put("archive_path", "")
            put("extract_path", "")
            put("attack_respawn", respawns.getValue("attackRespawn"))
            put("defense_respawn", respawns.getValue("defenseRespawn"))
            for (key in listOf("bounds", "safezones", "attackRespawnZone")) put(key, entry.getValue(key))
        }
        return Json.decodeFromJsonElement(MapInfoResult.serializer(), legacy) as MapInfoResult.Success
    }

    private fun MapInfoResult.Success.at(team: String, p: Coordinates) =
        violation(team, DIM, p.x + 0.5, p.y + 0.5, p.z + 0.5)

    private fun MapInfoResult.Success.protectedIndex(p: Coordinates): Int =
        safezones.indexOfFirst { it.containsBlock(DIM, p.x, p.y, p.z) }

    fun run() {
        val source = checkNotNull(javaClass.getResourceAsStream("/legacy-maps.json"))
            .bufferedReader().use { it.readText() }
        val entries = Json.parseToJsonElement(source).jsonObject.getValue("maps").jsonArray.map { it.jsonObject }
        val maps = entries.map(::legacyInfo).associateBy { it.mapId }
        // Zero-based indices of the protected spawn volumes. The order varies between maps.
        val expected = mapOf(
            "epstein" to (-1 to 0), "poland" to (1 to 0), "zovod" to (1 to 0),
            "svo_new2" to (0 to 1), "svo" to (0 to 1), "svo_void" to (0 to 1),
        )
        check(entries.size == 6 && maps.keys == expected.keys)
        val catalog = File.createTempFile("svo-bounds-", ".json")
        try {
            catalog.writeText(source)
            for ((id, info) in maps) {
                val map = BoundaryCatalog.apply(info, catalog)
                check(map == info && map.forbiddenZones.isEmpty() && map.teamZones.isEmpty()) { id }
                check(map.at("svo_attack", map.attackRespawn) == null) { "Attack spawn outside $id" }
                check(map.at("svo_defence", map.defenseRespawn) == null) { "Defense spawn outside $id" }
                check((map.protectedIndex(map.attackRespawn) to map.protectedIndex(map.defenseRespawn)) == expected[id]) { id }
            }
            checkOverrides(catalog, entries, maps)
        } finally {
            catalog.delete()
        }
        println("SUITE PASS bounds-catalog 6 legacy maps, 12 spawns, exact IDs, per-team areas and mapinfo precedence")
    }

    private fun checkOverrides(catalog: File, entries: List<JsonObject>, maps: Map<String, MapInfoResult.Success>) {
        val info = maps.getValue("svo")
        val own = info.safezones[0]
        val enemy = info.safezones[1]
        val common = AABB("overworld", 10, 0, 10, 12, 3, 12)
        val team = AABB("overworld", -10, 0, -10, -12, 3, -12)
        val extra = Json.parseToJsonElement("""
            {
              "forbidden_zones": [{"dimension":"overworld","x1":10,"y1":0,"z1":10,"x2":12,"y2":3,"z2":12}],
              "team_zones": {
                "attack": {"forbidden_zones": [${Json.encodeToString(AABB.serializer(), enemy)}]},
                "defense": {"bounds": [${Json.encodeToString(AABB.serializer(), enemy)}]},
                "green": {"bounds": [${Json.encodeToString(AABB.serializer(), team)}]}
              }
            }
        """).jsonObject
        val enriched = entries.map { entry ->
            if (legacyInfo(entry).mapId == info.mapId) JsonObject(entry + extra) else entry
        }
        catalog.writeText(buildJsonObject { put("maps", JsonArray(enriched)) }.toString())
        val result = BoundaryCatalog.apply(info, catalog)
        val rules = mapOf(
            "attack" to TeamZones(forbiddenZones = listOf(enemy)),
            "defense" to TeamZones(bounds = listOf(enemy)),
            "green" to TeamZones(bounds = listOf(team)),
        )
        check(result == info.copy(forbiddenZones = listOf(common), teamZones = rules))
        check(result.at("svo_attack", info.attackRespawn) == null)
        check(result.at("svo_attack", info.defenseRespawn) == BoundaryViolation.FORBIDDEN)
        check(result.at("svo_defence", info.defenseRespawn) == null)
        check(result.at("svo_defence", info.attackRespawn) == BoundaryViolation.OUTSIDE)
        check(result.violation("green", DIM, -10.5, 0.5, -10.5) == null)
        check(result.violation("svo_attack", DIM, 10.5, 0.5, 10.5) == BoundaryViolation.FORBIDDEN)

        for (foreign in maps.values.filter { it.mapId != info.mapId } + info.copy(mapId = "SVO")) {
            check(BoundaryCatalog.apply(foreign, catalog) == foreign) { "Rules leaked to ${foreign.mapId}" }
        }
        // Either explicit field in mapinfo.json wins as a whole, even if the other is empty.
        for (direct in listOf(
            info.copy(forbiddenZones = listOf(team)),
            info.copy(teamZones = mapOf("attack" to TeamZones(bounds = listOf(own)))),
        )) {
            val text = Json.encodeToString(MapInfoResult.serializer(), direct)
            val decoded = Json.decodeFromString(MapInfoResult.serializer(), text) as MapInfoResult.Success
            check(BoundaryCatalog.apply(decoded, catalog) == direct)
        }
    }
}
