package ru.lavafrai.svogame.gameMod.ctf.entity.renderer

import com.mojang.blaze3d.vertex.PoseStack
import com.mojang.math.Axis
import net.minecraft.client.renderer.MultiBufferSource
import net.minecraft.client.renderer.RenderType
import net.minecraft.client.renderer.entity.EntityRenderer
import net.minecraft.client.renderer.entity.EntityRendererProvider
import net.minecraft.client.renderer.entity.LivingEntityRenderer.getOverlayCoords
import net.minecraft.resources.ResourceLocation
import ru.lavafrai.svogame.gameMod.ctf.entity.FlagEntity
import ru.lavafrai.svogame.gameMod.ctf.entity.model.FlagEntityModel

class FlagEntityRenderer(
    context: EntityRendererProvider.Context,
): EntityRenderer<FlagEntity>(context) {
    @Suppress("DEPRECATION", "removal")
    private val textureLocation: ResourceLocation = ResourceLocation("svocraft:textures/entity/flag.png")

    private val model = FlagEntityModel(
        context.bakeLayer(FlagEntityModel.LAYER_LOCATION)
    )

    override fun render(
        entity: FlagEntity,
        entityYaw: Float,
        partialTicks: Float,
        poseStack: PoseStack,
        bufferSource: MultiBufferSource,
        packedLight: Int
    ) {
        poseStack.pushPose()
        poseStack.translate(0.0, 1.5, 0.0)
        poseStack.mulPose(Axis.YP.rotationDegrees(180f - entityYaw))
        poseStack.mulPose(Axis.XP.rotationDegrees(180f))

        val vertexConsumer = bufferSource.getBuffer(RenderType.entityCutout(getTextureLocation(entity)))

        model.renderToBuffer(
            poseStack,
            vertexConsumer,
            packedLight,
            getOverlayCoords(entity, 0.0f),
            1.0f, 1.0f, 1.0f, 1.0f
        )

        poseStack.popPose()
        super.render(entity, entityYaw, partialTicks, poseStack, bufferSource, packedLight)
    }

    override fun getTextureLocation(entity: FlagEntity): ResourceLocation {
        return textureLocation
    }
}