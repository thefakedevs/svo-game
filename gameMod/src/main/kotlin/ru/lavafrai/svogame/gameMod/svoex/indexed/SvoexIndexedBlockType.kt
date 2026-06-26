package ru.lavafrai.svogame.gameMod.svoex.indexed

import net.minecraft.world.level.block.Block
import ru.lavafrai.svogame.gameMod.indexed.IndexedBlockProvider

/** Blocks that are tracked as plain world infrastructure, outside match state. */
enum class SvoexIndexedBlockType(val id: String) {
    LOOT_CONTAINER("loot_container"),
    REVIVE_BEACON("revive_beacon"),
    BOUNTY_TERMINAL("bounty_terminal"),
    SQUAD_SPAWN_MARKER("squad_spawn_marker"),
    EXTRACTION_ZONE_MARKER("extraction_zone_marker");

    companion object {
        fun fromId(id: String): SvoexIndexedBlockType? = entries.firstOrNull { it.id == id }

        fun fromBlock(block: Block): SvoexIndexedBlockType? =
            (block as? IndexedBlockProvider)?.indexedBlockType?.let(::fromId)
    }
}
