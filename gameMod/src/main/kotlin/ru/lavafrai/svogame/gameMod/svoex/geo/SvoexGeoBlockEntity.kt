package ru.lavafrai.svogame.gameMod.svoex.geo

import net.minecraft.core.BlockPos
import net.minecraft.world.level.block.entity.BlockEntity
import net.minecraft.world.level.block.state.BlockState
import ru.lavafrai.svogame.gameMod.svoex.content.SvoexContent
import software.bernie.geckolib.animatable.GeoBlockEntity
import software.bernie.geckolib.core.animatable.instance.AnimatableInstanceCache
import software.bernie.geckolib.core.animation.AnimatableManager
import software.bernie.geckolib.util.GeckoLibUtil

class SvoexGeoBlockEntity(
    pos: BlockPos,
    state: BlockState,
) : BlockEntity(SvoexContent.GEO_INDEXED_BLOCK_ENTITY.get(), pos, state), GeoBlockEntity {
    private val cache = GeckoLibUtil.createInstanceCache(this)

    override fun registerControllers(controllers: AnimatableManager.ControllerRegistrar) = Unit

    override fun getAnimatableInstanceCache(): AnimatableInstanceCache = cache
}
