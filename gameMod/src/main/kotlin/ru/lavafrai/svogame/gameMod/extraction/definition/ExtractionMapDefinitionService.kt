package ru.lavafrai.svogame.gameMod.extraction.definition

import com.mojang.logging.LogUtils
import kotlinx.serialization.SerializationException
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import net.minecraft.core.Direction
import net.minecraft.server.level.ServerLevel
import ru.lavafrai.svogame.gameMod.extraction.authoring.ExtractionAuthoringRuntime
import ru.lavafrai.svogame.gameMod.extraction.authoring.ExtractionPoiBlockEntity
import ru.lavafrai.svogame.gameMod.extraction.authoring.ExtractionPoiType
import ru.lavafrai.svogame.gameMod.extraction.loot.ExtractionLootService
import ru.lavafrai.svogame.shared.models.AABB
import ru.lavafrai.svogame.shared.models.MapInfoResult
import java.io.File
import kotlin.math.sqrt

object ExtractionMapDefinitionService {
    const val RUNTIME_SQUAD_SPAWN = "squad_spawn"
    const val RUNTIME_EXTRACTION_ZONE = "extraction_zone"

    private val logger = LogUtils.getLogger()
    private val json = Json {
        prettyPrint = true
        ignoreUnknownKeys = true
        isLenient = true
    }

    fun definitionFile(mapId: String): File {
        return File("config/svoex/extraction/maps/$mapId/map_definition.generated.json")
    }

    fun loadMapInfoFromDisk(): MapInfoResult {
        val file = File("mapinfo.json")
        if (!file.exists()) return MapInfoResult.Error("Map info file not found")
        return runCatching {
            json.decodeFromString(MapInfoResult.serializer(), file.readText())
        }.getOrElse { error ->
            MapInfoResult.Error("Failed to parse map info: ${error.message}")
        }
    }

    fun snapshotLoadedPois(): List<ExtractionPoiSnapshot> {
        return ExtractionAuthoringRuntime.loadedPois()
            .map { it.toSnapshot() }
            .sortedWith(compareBy<ExtractionPoiSnapshot> { it.type }.thenBy { it.id })
    }

    fun buildDefinition(
        mapId: String,
        mapInfo: MapInfoResult.Success,
        pois: List<ExtractionPoiSnapshot>,
    ): ExtractionMapDefinition {
        val definitionPois = pois.map { it.toDefinition() }
        val bounds = mapInfo.bounds.toBounds()
        val report = validateDefinition(definitionPois, bounds)
        return ExtractionMapDefinition(
            mapId = mapId,
            bounds = bounds,
            mapInfo = ExtractionMapInfoSnapshot(
                attackRespawn = mapInfo.attackRespawn,
                defenseRespawn = mapInfo.defenseRespawn,
                attackRespawnZone = mapInfo.attackRespawnZone,
                safezones = mapInfo.safezones,
            ),
            pois = definitionPois,
            validation = ExtractionValidationSummary(report.errors, report.warnings),
        )
    }

    fun exportDefinition(definition: ExtractionMapDefinition): File {
        val file = definitionFile(definition.mapId)
        file.parentFile?.mkdirs()
        file.writeText(json.encodeToString(definition))
        return file
    }

    fun loadDefinition(mapId: String): Result<ExtractionMapDefinition> {
        val file = definitionFile(mapId)
        if (!file.exists()) {
            return Result.failure(IllegalStateException("Generated extraction map definition not found: ${file.path}"))
        }
        return runCatching {
            json.decodeFromString(ExtractionMapDefinition.serializer(), file.readText())
        }
    }

    fun loadOrCreateTemplateDefinition(mapId: String, mapInfo: MapInfoResult.Success): Result<ExtractionMapDefinition> {
        val file = definitionFile(mapId)
        if (file.exists()) {
            return loadDefinition(mapId).map { definition ->
                definition.withMapInfoBounds(mapInfo)
            }
        }

        val definition = buildTemplateDefinition(mapId, mapInfo)
        file.parentFile?.mkdirs()
        file.writeText(json.encodeToString(definition))
        logger.warn(
            "[SVOEX] Generated fallback extraction map definition mapId=$mapId path=${file.path} pois=${definition.pois.size}. Replace it with authored /svoex export data before production."
        )
        return Result.success(definition)
    }

    private fun ExtractionMapDefinition.withMapInfoBounds(mapInfo: MapInfoResult.Success): ExtractionMapDefinition {
        val bounds = mapInfo.bounds.toBounds()
        val report = validateDefinition(pois, bounds)
        if (this.bounds != null && this.bounds != bounds) {
            logger.info(
                "[SVOEX] Runtime map bounds overridden from mapinfo mapId=$mapId fileBounds=${this.bounds} mapInfoBounds=$bounds"
            )
        }
        return copy(
            bounds = bounds,
            mapInfo = ExtractionMapInfoSnapshot(
                attackRespawn = mapInfo.attackRespawn,
                defenseRespawn = mapInfo.defenseRespawn,
                attackRespawnZone = mapInfo.attackRespawnZone,
                safezones = mapInfo.safezones,
            ),
            validation = ExtractionValidationSummary(report.errors, report.warnings),
        )
    }

    private fun buildTemplateDefinition(mapId: String, mapInfo: MapInfoResult.Success): ExtractionMapDefinition {
        val bounds = mapInfo.bounds.toBounds()
        val dimension = mapInfo.attackRespawn.dimension
        val y = mapInfo.attackRespawn.y
        val minX = bounds.minX
        val maxX = bounds.maxX
        val minZ = bounds.minZ
        val maxZ = bounds.maxZ
        val centerX = (minX + maxX) / 2
        val centerZ = (minZ + maxZ) / 2
        val quarterX = ((maxX - minX) / 4).coerceAtLeast(24)
        val quarterZ = ((maxZ - minZ) / 4).coerceAtLeast(24)

        val pois = buildList {
            add(templatePoi("spawn_north_west", RUNTIME_SQUAD_SPAWN, dimension, minX + quarterX / 2, y, minZ + quarterZ / 2, "south"))
            add(templatePoi("spawn_north_east", RUNTIME_SQUAD_SPAWN, dimension, maxX - quarterX / 2, y, minZ + quarterZ / 2, "south"))
            add(templatePoi("spawn_south_west", RUNTIME_SQUAD_SPAWN, dimension, minX + quarterX / 2, y, maxZ - quarterZ / 2, "north"))
            add(templatePoi("spawn_south_east", RUNTIME_SQUAD_SPAWN, dimension, maxX - quarterX / 2, y, maxZ - quarterZ / 2, "north"))

            add(templatePoi("revive_west", ExtractionPoiType.REVIVE_BEACON.id, dimension, centerX - quarterX, y, centerZ, "east", settings = reviveSettings(centerX - quarterX, y, centerZ)))
            add(templatePoi("revive_east", ExtractionPoiType.REVIVE_BEACON.id, dimension, centerX + quarterX, y, centerZ, "west", settings = reviveSettings(centerX + quarterX, y, centerZ)))
            add(templatePoi("bounty_north", ExtractionPoiType.BOUNTY_TERMINAL.id, dimension, centerX, y, centerZ - quarterZ, "south"))
            add(templatePoi("bounty_south", ExtractionPoiType.BOUNTY_TERMINAL.id, dimension, centerX, y, centerZ + quarterZ, "north"))

            add(templatePoi("extraction_center", RUNTIME_EXTRACTION_ZONE, dimension, centerX, y, centerZ, "north", settings = extractionZoneSettings()))
            add(templatePoi("extraction_north", RUNTIME_EXTRACTION_ZONE, dimension, centerX, y, minZ + quarterZ, "south", settings = extractionZoneSettings()))
            add(templatePoi("extraction_south", RUNTIME_EXTRACTION_ZONE, dimension, centerX, y, maxZ - quarterZ, "north", settings = extractionZoneSettings()))
            add(templatePoi("extraction_west", RUNTIME_EXTRACTION_ZONE, dimension, minX + quarterX, y, centerZ, "east", settings = extractionZoneSettings()))
            add(templatePoi("extraction_east", RUNTIME_EXTRACTION_ZONE, dimension, maxX - quarterX, y, centerZ, "west", settings = extractionZoneSettings()))

            val containerPoints = listOf(
                minX + quarterX to minZ + quarterZ,
                centerX to minZ + quarterZ,
                maxX - quarterX to minZ + quarterZ,
                minX + quarterX to centerZ,
                centerX - quarterX / 2 to centerZ - quarterZ / 2,
                centerX + quarterX / 2 to centerZ - quarterZ / 2,
                centerX - quarterX / 2 to centerZ + quarterZ / 2,
                centerX + quarterX / 2 to centerZ + quarterZ / 2,
                maxX - quarterX to centerZ,
                minX + quarterX to maxZ - quarterZ,
                centerX to maxZ - quarterZ,
                maxX - quarterX to maxZ - quarterZ,
            )
            containerPoints.forEachIndexed { index, (x, z) ->
                add(templatePoi("container_${(index + 1).toString().padStart(2, '0')}", ExtractionPoiType.LOOT_CONTAINER.id, dimension, x, y, z, "north", preset = "common_t1"))
            }
        }

        val report = validateDefinition(pois, bounds)
        return ExtractionMapDefinition(
            mapId = mapId,
            bounds = bounds,
            mapInfo = ExtractionMapInfoSnapshot(
                attackRespawn = mapInfo.attackRespawn,
                defenseRespawn = mapInfo.defenseRespawn,
                attackRespawnZone = mapInfo.attackRespawnZone,
                safezones = mapInfo.safezones,
            ),
            pois = pois,
            validation = ExtractionValidationSummary(report.errors, report.warnings),
        )
    }

    private fun templatePoi(
        id: String,
        type: String,
        dimension: String,
        x: Long,
        y: Long,
        z: Long,
        facing: String,
        preset: String? = null,
        settings: JsonObject = JsonObject(emptyMap()),
    ): ExtractionPoiDefinition {
        return ExtractionPoiDefinition(
            id = id,
            type = type,
            pos = ExtractionBlockPos(x, y, z),
            dimension = dimension,
            facing = facing,
            preset = preset,
            settings = settings,
        )
    }

    private fun reviveSettings(x: Long, y: Long, z: Long): JsonObject {
        return JsonObject(
            mapOf(
                "activationRadius" to JsonPrimitive(7),
                "channelTimeTicks" to JsonPrimitive(160),
                "spawnPoints" to JsonArray(
                    listOf(
                        JsonObject(
                            mapOf(
                                "x" to JsonPrimitive(x),
                                "y" to JsonPrimitive(y),
                                "z" to JsonPrimitive(z),
                            )
                        )
                    )
                ),
            )
        )
    }

    private fun extractionZoneSettings(): JsonObject {
        return JsonObject(
            mapOf(
                "radius" to JsonPrimitive(12),
                "activationPhase" to JsonPrimitive("EVACUATION"),
            )
        )
    }

    fun validateSnapshots(
        mapInfo: MapInfoResult.Success?,
        pois: List<ExtractionPoiSnapshot>,
    ): ExtractionValidationReport {
        val bounds = mapInfo?.bounds?.toBounds()
        return validateDefinition(pois.map { it.toDefinition() }, bounds)
    }

    fun validateDefinition(
        definition: ExtractionMapDefinition,
    ): ExtractionValidationReport {
        return validateDefinition(definition.pois, definition.bounds)
    }

    private fun validateDefinition(
        pois: List<ExtractionPoiDefinition>,
        bounds: ExtractionMapBounds?,
    ): ExtractionValidationReport {
        val issues = mutableListOf<ExtractionValidationIssue>()

        if (bounds == null || !bounds.isValid()) {
            issues += ExtractionValidationIssue(
                severity = ExtractionValidationSeverity.ERROR,
                code = "map_bounds_missing",
                message = "Map bounds are missing or invalid",
            )
        }

        pois.groupBy { it.id }
            .filter { (id, duplicates) -> id.isBlank() || duplicates.size > 1 }
            .forEach { (id, duplicates) ->
                issues += ExtractionValidationIssue(
                    severity = ExtractionValidationSeverity.ERROR,
                    code = "duplicate_id",
                    message = "POI id '${id.ifBlank { "<blank>" }}' is used ${duplicates.size} times",
                    poiId = id.ifBlank { null },
                )
            }

        pois.forEach { poi ->
            if (!isKnownRuntimeType(poi.type)) {
                issues += ExtractionValidationIssue(
                    severity = ExtractionValidationSeverity.ERROR,
                    code = "unknown_poi_type",
                    message = "Unknown POI type '${poi.type}'",
                    poiId = poi.id,
                )
            }
            if (poi.type == ExtractionPoiType.LOOT_CONTAINER.id) {
                val preset = poi.preset ?: "common_t1"
                val loadedPreset = ExtractionLootService.loadPresets()[preset]
                if (loadedPreset == null && !ExtractionAuthoringRuntime.knownPreset(preset)) {
                    issues += ExtractionValidationIssue(
                        severity = ExtractionValidationSeverity.WARN,
                        code = "unknown_container_preset",
                        message = "Unknown container preset '$preset'",
                        poiId = poi.id,
                    )
                }
                val lootTable = loadedPreset?.lootTable
                if (lootTable != null && ExtractionLootService.loadLootTables()[lootTable] == null) {
                    issues += ExtractionValidationIssue(
                        severity = ExtractionValidationSeverity.WARN,
                        code = "unknown_loot_table",
                        message = "Unknown loot table '$lootTable' for preset '$preset'",
                        poiId = poi.id,
                    )
                }
            }
            if (bounds != null && bounds.isValid() && !bounds.contains(poi.pos)) {
                issues += ExtractionValidationIssue(
                    severity = ExtractionValidationSeverity.WARN,
                    code = "poi_outside_bounds",
                    message = "POI is outside map bounds",
                    poiId = poi.id,
                )
            }
            if (poi.type == ExtractionPoiType.REVIVE_BEACON.id && poi.settings["spawnPoints"] == null) {
                issues += ExtractionValidationIssue(
                    severity = ExtractionValidationSeverity.WARN,
                    code = "revive_without_spawn_points",
                    message = "Revive beacon has no explicit spawn points",
                    poiId = poi.id,
                )
            }
        }

        if (pois.none { it.type == ExtractionPoiType.REVIVE_BEACON.id }) {
            issues += ExtractionValidationIssue(
                severity = ExtractionValidationSeverity.ERROR,
                code = "no_revive_points",
                message = "No revive beacons found",
            )
        }
        if (pois.none { it.type == ExtractionPoiType.BOUNTY_TERMINAL.id }) {
            issues += ExtractionValidationIssue(
                severity = ExtractionValidationSeverity.ERROR,
                code = "no_bounty_terminals",
                message = "No bounty terminals found",
            )
        }
        if (pois.none { it.type == RUNTIME_SQUAD_SPAWN }) {
            issues += ExtractionValidationIssue(
                severity = ExtractionValidationSeverity.ERROR,
                code = "no_spawn_markers",
                message = "No squad spawn markers found",
            )
        }
        val extractionZones = pois.count { it.type == RUNTIME_EXTRACTION_ZONE }
        if (extractionZones < 3) {
            issues += ExtractionValidationIssue(
                severity = ExtractionValidationSeverity.WARN,
                code = "too_few_extraction_zones",
                message = "Expected at least 3 extraction zones, found $extractionZones",
            )
        }

        warnClosePairs(pois, issues)

        val errors = issues.count { it.severity == ExtractionValidationSeverity.ERROR }
        val warnings = issues.count { it.severity == ExtractionValidationSeverity.WARN }
        return ExtractionValidationReport(errors = errors, warnings = warnings, issues = issues)
    }

    private fun warnClosePairs(
        pois: List<ExtractionPoiDefinition>,
        issues: MutableList<ExtractionValidationIssue>,
    ) {
        val interactive = pois.filter {
            it.type == ExtractionPoiType.REVIVE_BEACON.id || it.type == ExtractionPoiType.BOUNTY_TERMINAL.id
        }
        for (leftIndex in interactive.indices) {
            for (rightIndex in leftIndex + 1 until interactive.size) {
                val left = interactive[leftIndex]
                val right = interactive[rightIndex]
                if (left.dimension != right.dimension) continue
                if (left.pos.distanceTo(right.pos) < 6.0) {
                    issues += ExtractionValidationIssue(
                        severity = ExtractionValidationSeverity.WARN,
                        code = "bounty_revive_too_close",
                        message = "Bounty/revive POIs are closer than 6 blocks: ${left.id} and ${right.id}",
                        poiId = left.id,
                    )
                }
            }
        }
    }

    private fun isKnownRuntimeType(type: String): Boolean {
        return ExtractionPoiType.fromId(type) != null ||
            type == RUNTIME_SQUAD_SPAWN ||
            type == RUNTIME_EXTRACTION_ZONE
    }

    private fun ExtractionPoiBlockEntity.toSnapshot(): ExtractionPoiSnapshot {
        val state = blockState
        val facing = state.properties
            .firstOrNull { it.name == "facing" }
            ?.let { property -> state.getValue(property).toString() }
            ?: Direction.NORTH.serializedName
        val dimension = (level as? ServerLevel)?.dimension()?.location()?.toString() ?: "minecraft:overworld"
        val settings = parseSettings(settingsJson, poiId)
        return ExtractionPoiSnapshot(
            id = poiId,
            type = poiType,
            preset = preset,
            settings = settings,
            dimension = dimension,
            x = blockPos.x.toLong(),
            y = blockPos.y.toLong(),
            z = blockPos.z.toLong(),
            facing = facing,
        )
    }

    private fun parseSettings(raw: String, poiId: String): JsonObject {
        if (raw.isBlank()) return JsonObject(emptyMap())
        return try {
            json.parseToJsonElement(raw).jsonObject
        } catch (e: SerializationException) {
            logger.warn("[SVOEX] Invalid settingsJson poiId=$poiId error=${e.message}")
            JsonObject(emptyMap())
        } catch (e: IllegalArgumentException) {
            logger.warn("[SVOEX] Invalid settingsJson poiId=$poiId error=${e.message}")
            JsonObject(emptyMap())
        }
    }

    private fun ExtractionPoiSnapshot.toDefinition(): ExtractionPoiDefinition {
        return ExtractionPoiDefinition(
            id = id,
            type = when (type) {
                ExtractionPoiType.SQUAD_SPAWN_MARKER.id -> RUNTIME_SQUAD_SPAWN
                ExtractionPoiType.EXTRACTION_ZONE_MARKER.id -> RUNTIME_EXTRACTION_ZONE
                else -> type
            },
            pos = ExtractionBlockPos(x, y, z),
            dimension = dimension,
            facing = facing,
            preset = preset,
            settings = settings,
        )
    }

    private fun AABB.toBounds(): ExtractionMapBounds {
        return ExtractionMapBounds(
            minX = minX,
            minY = minY,
            minZ = minZ,
            maxX = maxX,
            maxY = maxY,
            maxZ = maxZ,
        )
    }

    private fun ExtractionBlockPos.distanceTo(other: ExtractionBlockPos): Double {
        val dx = x - other.x
        val dy = y - other.y
        val dz = z - other.z
        return sqrt((dx * dx + dy * dy + dz * dz).toDouble())
    }
}

data class ExtractionPoiSnapshot(
    val id: String,
    val type: String,
    val preset: String?,
    val settings: JsonObject,
    val dimension: String,
    val x: Long,
    val y: Long,
    val z: Long,
    val facing: String?,
)
