package ru.lavafrai.svogame.gameMod.svoex.client

import net.minecraft.client.renderer.blockentity.BlockEntityRendererProvider
import net.minecraft.core.Direction
import ru.lavafrai.svogame.gameMod.svoex.block.SvoexHorizontalBlockSupport
import ru.lavafrai.svogame.gameMod.svoex.geo.SvoexGeoBlockEntity
import software.bernie.geckolib.renderer.GeoBlockRenderer

class SvoexGeoBlockRenderer(
    @Suppress("UNUSED_PARAMETER") context: BlockEntityRendererProvider.Context,
) : GeoBlockRenderer<SvoexGeoBlockEntity>(SvoexGeoBlockModel()) {
    override fun getFacing(animatable: SvoexGeoBlockEntity): Direction =
        animatable.blockState.getValue(SvoexHorizontalBlockSupport.FACING)
}
