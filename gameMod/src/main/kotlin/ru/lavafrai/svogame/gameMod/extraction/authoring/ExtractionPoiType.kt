package ru.lavafrai.svogame.gameMod.extraction.authoring

enum class ExtractionPoiType(val id: String, val defaultPreset: String? = null) {
    LOOT_CONTAINER("loot_container", "common_t1"),
    REVIVE_BEACON("revive_beacon"),
    BOUNTY_TERMINAL("bounty_terminal"),
    SQUAD_SPAWN_MARKER("squad_spawn_marker"),
    EXTRACTION_ZONE_MARKER("extraction_zone_marker");

    companion object {
        fun fromId(id: String): ExtractionPoiType? = entries.firstOrNull { it.id == id }
    }
}
