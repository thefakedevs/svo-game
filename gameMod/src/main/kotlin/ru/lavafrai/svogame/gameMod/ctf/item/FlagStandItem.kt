package ru.lavafrai.svogame.gameMod.ctf.item

import net.minecraft.world.item.BlockItem
import net.minecraft.world.item.Rarity
import net.minecraft.world.level.block.Block

class FlagStandItem(block: Block): BlockItem(block, PROPERTIES) {
    companion object {
        val PROPERTIES = Properties()
            .stacksTo(1)
            .rarity(Rarity.EPIC)
            .fireResistant()
    }
}