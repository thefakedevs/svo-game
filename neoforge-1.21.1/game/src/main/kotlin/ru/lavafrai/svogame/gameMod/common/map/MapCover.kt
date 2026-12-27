package ru.lavafrai.svogame.gameMod.common.map

import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.world.level.block.LeavesBlock
import net.minecraft.world.level.block.state.BlockState

/** A material hint for the topographic renderer. Elevation decides whether paving is a roof. */
enum class MapCover(val groundReference: Boolean = false) {
    OPEN(true), POWDER(true), BANK(true), WATER(true), PATH(true),
    FOREST, RAIL, ROAD, SHOULDER, OBSTACLE, OTHER, ROOF;

    companion object {
        private val paving = setOf(
            "stone", "andesite", "polished_andesite", "smooth_stone", "cobblestone", "mossy_cobblestone",
            "cracked_stone_bricks", "stone_bricks", "black_concrete", "gray_concrete", "light_gray_concrete",
            "white_concrete_powder", "deepslate_bricks", "tuff",
        )
        private val water = setOf("ice", "water", "blue_ice", "packed_ice", "frosted_ice")
        private val land = setOf(
            "snow_block", "snow", "grass_block", "moss_block", "podzol", "short_grass", "tall_grass",
            "fern", "large_fern", "mycelium",
        )
        private val tracks = setOf(
            "gravel", "dirt", "coarse_dirt", "dirt_path", "rooted_dirt", "packed_mud",
            "mud", "mud_bricks", "brown_concrete_powder",
        )
        private val obstacles = setOf(
            "iron_bars", "chain", "lantern", "soul_lantern", "vine", "torch", "end_rod",
            "glass_pane", "lightning_rod", "cobweb", "scaffolding", "ladder", "tripwire",
        )
        private val narrow = listOf("_wall", "_fence", "_fence_gate", "_pane", "_banner", "_trapdoor", "_button")

        /** Called once per distinct block state, on the server thread. */
        fun classify(state: BlockState): MapCover {
            val name = BuiltInRegistries.BLOCK.getKey(state.block).path
            return when {
                state.block is LeavesBlock || name.endsWith("_log") || name.endsWith("_wood") -> FOREST
                name in water -> WATER
                name in land || state.isAir -> OPEN
                name == "powder_snow" -> POWDER
                name == "sand" || name == "red_sand" -> BANK
                name in tracks -> PATH
                name.endsWith("rail") -> RAIL
                name in obstacles || narrow.any(name::endsWith) -> OBSTACLE
                name in paving -> ROAD
                name.endsWith("_slab") || name.endsWith("_stairs") -> SHOULDER
                else -> OTHER
            }
        }
    }
}
