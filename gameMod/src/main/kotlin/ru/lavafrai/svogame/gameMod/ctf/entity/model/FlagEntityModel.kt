package ru.lavafrai.svogame.gameMod.ctf.entity.model

import ru.lavafrai.svogame.gameMod.common.SvoGameIds
import com.mojang.blaze3d.vertex.PoseStack
import com.mojang.blaze3d.vertex.VertexConsumer
import net.minecraft.client.model.EntityModel
import net.minecraft.client.model.geom.ModelLayerLocation
import net.minecraft.client.model.geom.ModelPart
import net.minecraft.client.model.geom.PartPose
import net.minecraft.client.model.geom.builders.CubeDeformation
import net.minecraft.client.model.geom.builders.CubeListBuilder
import net.minecraft.client.model.geom.builders.LayerDefinition
import net.minecraft.client.model.geom.builders.MeshDefinition
import net.minecraft.resources.ResourceLocation
import ru.lavafrai.svogame.gameMod.ctf.entity.FlagEntity

class FlagEntityModel(root: ModelPart): EntityModel<FlagEntity>() {
    private val wood: ModelPart = root.getChild("wood")
    private val bone: ModelPart = root.getChild("bone")
    private val bone2: ModelPart = root.getChild("bone2")

    override fun setupAnim(
        entity: FlagEntity,
        limbSwing: Float,
        limbSwingAmount: Float,
        ageInTicks: Float,
        netHeadYaw: Float,
        headPitch: Float
    ) {
        // No animations
    }

    override fun renderToBuffer(
        poseStack: PoseStack,
        vertexConsumer: VertexConsumer,
        packedLight: Int,
        packedOverlay: Int,
        red: Float,
        green: Float,
        blue: Float,
        alpha: Float
    ) {
        wood.render(poseStack, vertexConsumer, packedLight, packedOverlay, red, green, blue, alpha)
        bone.render(poseStack, vertexConsumer, packedLight, packedOverlay, red, green, blue, alpha)
        bone2.render(poseStack, vertexConsumer, packedLight, packedOverlay, red, green, blue, alpha)
    }

    companion object {
        @Suppress("REMOVAL", "DEPRECATION")
        val LAYER_LOCATION = ModelLayerLocation(ResourceLocation(SvoGameIds.MOD_ID, "flag"), "main")

        fun createBodyLayer(): LayerDefinition {
            val meshdefinition = MeshDefinition()
            val partdefinition = meshdefinition.root

            partdefinition.addOrReplaceChild(
                "wood",
                CubeListBuilder.create()
                    .texOffs(0, 0).addBox(9.0f, -44.0f, -4.0f, -12.0f, 2.0f, 1.0f, CubeDeformation(0.0f))
                    .texOffs(0, 31).addBox(2.0f, -44.0f, -3.0f, 2.0f, 40.0f, 2.0f, CubeDeformation(0.0f))
                    .texOffs(0, 0).addBox(9.0f, -44.0f, -1.0f, -12.0f, 2.0f, 1.0f, CubeDeformation(0.0f)),
                PartPose.offset(-3.0f, 28.0f, 2.0f)
            )

            partdefinition.addOrReplaceChild(
                "bone",
                CubeListBuilder.create()
                    .texOffs(0, 0)
                    .addBox(-6.0f, -1.0f, -1.0f, 12.0f, 30.0f, 1.0f, CubeDeformation(0.0f)),
                PartPose.offset(0.0f, -15.0f, -2.0f)
            )

            partdefinition.addOrReplaceChild(
                "bone2",
                CubeListBuilder.create()
                    .texOffs(26, 0)
                    .addBox(-6.0f, -1.0f, 0.0f, 12.0f, 30.0f, 1.0f, CubeDeformation(0.0f)),
                PartPose.offset(0.0f, -15.0f, 2.0f)
            )

            return LayerDefinition.create(meshdefinition, 128, 128)
        }
    }
}