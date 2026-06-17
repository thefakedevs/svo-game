package ru.lavafrai.svogame.gameMod.extraction.authoring

import net.minecraft.world.level.block.Block
import net.minecraft.world.level.block.SoundType
import net.minecraft.world.level.block.state.BlockBehaviour

class ReinforcedBlock(base: Block) : Block(
    BlockBehaviour.Properties.copy(base)
        .strength(30.0f, 1200.0f)
        .sound(SoundType.NETHERITE_BLOCK)
        .requiresCorrectToolForDrops()
)
