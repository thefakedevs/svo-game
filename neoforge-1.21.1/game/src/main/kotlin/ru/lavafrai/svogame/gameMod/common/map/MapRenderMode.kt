package ru.lavafrai.svogame.gameMod.common.map

enum class MapRenderMode(val commandName: String) {
    RAW("raw"),
    TERRAIN("terrain"),
    TACTICAL("tactical"),
    URBAN("urban"),
    VANILLA("vanilla"),
    RKKA("rkka"),
    DEBUG_CLASS("debug_class"),
    DEBUG_ROOFS("debug_roofs"),
    TOPO("topo"),
    WINTER("winter");

    val isTopographic get() = this == TOPO || this == WINTER

    companion object {
        val commandNames: List<String> = values().map { it.commandName }

        fun fromCommand(value: String): MapRenderMode? {
            val normalized = value.lowercase()
            return values().firstOrNull { it.commandName == normalized || it.name.lowercase() == normalized }
        }

        fun availableList(): String = commandNames.joinToString(", ")
    }
}

enum class SurfaceClass {
    WATER,
    VEGETATION,
    ROAD,
    BUILDING,
    GROUND,
    RAIL,
    OTHER,
}

enum class RoofKind {
    NONE,
    FLAT,
    PITCHED,
}
