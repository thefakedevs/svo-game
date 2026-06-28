package ru.lavafrai.svogame.gameMod.svoex.client

import net.minecraft.client.renderer.blockentity.BlockEntityRendererProvider
import ru.lavafrai.svogame.gameMod.svoex.geo.SvoexGeoBlockEntity
import software.bernie.geckolib.renderer.GeoBlockRenderer

class SvoexGeoBlockRenderer(
    @Suppress("UNUSED_PARAMETER") context: BlockEntityRendererProvider.Context,
) : GeoBlockRenderer<SvoexGeoBlockEntity>(SvoexGeoBlockModel())
