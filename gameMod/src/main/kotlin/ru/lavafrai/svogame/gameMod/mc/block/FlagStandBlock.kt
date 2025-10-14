package ru.lavafrai.svogame.gameMod.mc.block

import net.minecraft.world.level.block.Block
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.state.BlockBehaviour

class FlagStandBlock: Block(
    PROPERTIES
) {
    companion object {
        val PROPERTIES = BlockBehaviour.Properties.copy(Blocks.OAK_PLANKS)
    }
}