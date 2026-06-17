package ru.lavafrai.svogame.gameMod.extraction.definition

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import ru.lavafrai.svogame.shared.models.AABB
import ru.lavafrai.svogame.shared.models.Coordinates

@Serializable
data class ExtractionMapDefinition(
    val schemaVersion: Int = 1,
    val modeId: String = "extraction",
    val mapId: String,
    val bounds: ExtractionMapBounds? = null,
    val mapInfo: ExtractionMapInfoSnapshot? = null,
    val pois: List<ExtractionPoiDefinition> = emptyList(),
    val validation: ExtractionValidationSummary? = null,
)

@Serializable
data class ExtractionMapInfoSnapshot(
    val attackRespawn: Coordinates,
    val defenseRespawn: Coordinates,
    val attackRespawnZone: AABB,
    val safezones: List<AABB> = emptyList(),
)

@Serializable
data class ExtractionMapBounds(
    val minX: Long,
    val minY: Long,
    val minZ: Long,
    val maxX: Long,
    val maxY: Long,
    val maxZ: Long,
) {
    fun contains(pos: ExtractionBlockPos): Boolean {
        return pos.x in minX..maxX && pos.y in minY..maxY && pos.z in minZ..maxZ
    }

    fun isValid(): Boolean = minX <= maxX && minY <= maxY && minZ <= maxZ
}

@Serializable
data class ExtractionPoiDefinition(
    val id: String,
    val type: String,
    val pos: ExtractionBlockPos,
    val dimension: String,
    val facing: String? = null,
    val preset: String? = null,
    val settings: JsonObject = JsonObject(emptyMap()),
    val tags: List<String> = emptyList(),
)

@Serializable
data class ExtractionBlockPos(
    val x: Long,
    val y: Long,
    val z: Long,
)

@Serializable
data class ExtractionValidationReport(
    val errors: Int,
    val warnings: Int,
    val issues: List<ExtractionValidationIssue>,
)

@Serializable
data class ExtractionValidationSummary(
    val errors: Int,
    val warnings: Int,
)

@Serializable
data class ExtractionValidationIssue(
    val severity: ExtractionValidationSeverity,
    val code: String,
    val message: String,
    val poiId: String? = null,
)

@Serializable
enum class ExtractionValidationSeverity {
    @SerialName("ERROR")
    ERROR,

    @SerialName("WARN")
    WARN,
}
