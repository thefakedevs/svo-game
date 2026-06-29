package ru.lavafrai.svogame.gameMod.svoex.client

import net.minecraft.resources.ResourceLocation
import ru.lavafrai.svogame.gameMod.common.SvoGameIds
import ru.lavafrai.svogame.gameMod.svoex.content.SvoexContent
import ru.lavafrai.svogame.gameMod.svoex.geo.SvoexGeoBlockEntity
import software.bernie.geckolib.model.GeoModel

class SvoexGeoBlockModel : GeoModel<SvoexGeoBlockEntity>() {
    override fun getModelResource(animatable: SvoexGeoBlockEntity): ResourceLocation =
        resource("geo/${assetName(animatable)}.geo.json")

    override fun getTextureResource(animatable: SvoexGeoBlockEntity): ResourceLocation =
        resource("textures/block/${assetName(animatable)}_geo.png")

    override fun getAnimationResource(animatable: SvoexGeoBlockEntity): ResourceLocation =
        resource("animations/empty.animation.json")

    private fun assetName(animatable: SvoexGeoBlockEntity): String = when (animatable.blockState.block) {
        SvoexContent.BOUNTY_TERMINAL.get() -> SvoexContent.BlockIds.BOUNTY_TERMINAL
        else -> SvoexContent.BlockIds.REVIVE_BEACON
    }

    private fun resource(path: String): ResourceLocation =
        ResourceLocation.fromNamespaceAndPath(SvoGameIds.SVOEX_ID, path)
}
