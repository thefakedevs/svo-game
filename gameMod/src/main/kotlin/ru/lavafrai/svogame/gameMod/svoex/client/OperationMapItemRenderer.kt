package ru.lavafrai.svogame.gameMod.svoex.client

import com.mojang.blaze3d.vertex.PoseStack
import com.mojang.blaze3d.vertex.VertexConsumer
import net.minecraft.client.Minecraft
import net.minecraft.client.renderer.BlockEntityWithoutLevelRenderer
import net.minecraft.client.renderer.LightTexture
import net.minecraft.client.renderer.MultiBufferSource
import net.minecraft.client.renderer.RenderType
import net.minecraft.resources.ResourceLocation
import net.minecraft.world.item.ItemDisplayContext
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.MapItem
import org.joml.Matrix3f
import org.joml.Matrix4f

/**
 * Renders the custom SVOEX item through Minecraft's MapRenderer and then adds SVOEX-specific glyphs.
 * The backing `map` id is synced by OperationMapItem, so no separate terrain protocol is required.
 */
object OperationMapItemRenderer : BlockEntityWithoutLevelRenderer(
    Minecraft.getInstance().blockEntityRenderDispatcher,
    Minecraft.getInstance().entityModels,
) {
    private val whiteTexture = ResourceLocation("minecraft", "textures/misc/white.png")

    override fun renderByItem(
        stack: ItemStack,
        displayContext: ItemDisplayContext,
        poseStack: PoseStack,
        bufferSource: MultiBufferSource,
        packedLight: Int,
        packedOverlay: Int,
    ) {
        val minecraft = Minecraft.getInstance()
        val level = minecraft.level ?: return
        val mapId = MapItem.getMapId(stack) ?: return
        val mapData = MapItem.getSavedData(stack, level) ?: return

        poseStack.pushPose()
        // MapRenderer works in a 128 x 128 map-space; item rendering works in block-space.
        poseStack.scale(1.0f / MAP_SIZE, 1.0f / MAP_SIZE, 1.0f / MAP_SIZE)
        minecraft.gameRenderer.mapRenderer.render(
            poseStack,
            bufferSource,
            mapId,
            mapData,
            false,
            LightTexture.FULL_BRIGHT,
        )
        renderSvoexMarkers(stack, mapData.centerX, mapData.centerZ, mapData.scale, poseStack, bufferSource, packedOverlay)
        poseStack.popPose()
    }

    private fun renderSvoexMarkers(
        stack: ItemStack,
        centerX: Int,
        centerZ: Int,
        scale: Byte,
        poseStack: PoseStack,
        bufferSource: MultiBufferSource,
        packedOverlay: Int,
    ) {
        val markerRows = stack.tag?.getString("markers")
            ?.split(';')
            ?.filter { it.isNotBlank() }
            ?: return
        val blocksPerPixel = 1 shl scale.toInt()
        markerRows.forEach { row ->
            val values = row.split('|')
            if (values.size != 4) return@forEach
            val type = values[1]
            val worldX = values[2].toDoubleOrNull() ?: return@forEach
            val worldZ = values[3].toDoubleOrNull() ?: return@forEach
            val x = 64.0f + ((worldX - centerX) / blocksPerPixel).toFloat()
            val z = 64.0f + ((worldZ - centerZ) / blocksPerPixel).toFloat()
            if (x !in 0.0f..128.0f || z !in 0.0f..128.0f) return@forEach
            renderMarker(type, x, z, poseStack, bufferSource, packedOverlay)
        }
    }

    private fun renderMarker(
        type: String,
        x: Float,
        z: Float,
        poseStack: PoseStack,
        bufferSource: MultiBufferSource,
        packedOverlay: Int,
    ) {
        val buffer = bufferSource.getBuffer(RenderType.entityTranslucentEmissive(whiteTexture))
        val (red, green, blue) = markerColor(type)
        when (type) {
            "revive_beacon" -> {
                rectangle(buffer, poseStack, x - 3, z - 1, x + 3, z + 1, red, green, blue, packedOverlay)
                rectangle(buffer, poseStack, x - 1, z - 3, x + 1, z + 3, red, green, blue, packedOverlay)
            }
            "bounty_terminal" -> diamond(buffer, poseStack, x, z, 3.5f, red, green, blue, packedOverlay)
            "active_extraction" -> {
                diamond(buffer, poseStack, x, z, 4.0f, red, green, blue, packedOverlay)
                diamond(buffer, poseStack, x, z, 1.5f, 24, 30, 24, packedOverlay)
            }
            "expected_extraction" -> cross(buffer, poseStack, x, z, red, green, blue, packedOverlay)
            else -> rectangle(buffer, poseStack, x - 2, z - 2, x + 2, z + 2, red, green, blue, packedOverlay)
        }
    }

    private fun markerColor(type: String): Triple<Int, Int, Int> = when {
        type == "revive_beacon" -> Triple(75, 210, 255)
        type == "bounty_terminal" -> Triple(255, 82, 74)
        type == "active_extraction" -> Triple(72, 255, 130)
        type == "expected_extraction" -> Triple(255, 205, 72)
        type.contains("rare") -> Triple(190, 105, 255)
        type.contains("medical") -> Triple(112, 255, 186)
        type.contains("military") -> Triple(255, 180, 80)
        type.contains("technical") -> Triple(105, 190, 255)
        else -> Triple(238, 238, 220)
    }

    private fun cross(
        buffer: VertexConsumer,
        poseStack: PoseStack,
        x: Float,
        z: Float,
        red: Int,
        green: Int,
        blue: Int,
        packedOverlay: Int,
    ) {
        rectangle(buffer, poseStack, x - 3, z - 1, x + 3, z + 1, red, green, blue, packedOverlay)
        rectangle(buffer, poseStack, x - 1, z - 3, x + 1, z + 3, red, green, blue, packedOverlay)
    }

    private fun diamond(
        buffer: VertexConsumer,
        poseStack: PoseStack,
        x: Float,
        z: Float,
        radius: Float,
        red: Int,
        green: Int,
        blue: Int,
        packedOverlay: Int,
    ) {
        val pose = poseStack.last()
        val matrix = pose.pose()
        val normal = pose.normal()
        vertex(buffer, matrix, normal, x, z - radius, -0.05f, red, green, blue, packedOverlay)
        vertex(buffer, matrix, normal, x + radius, z, -0.05f, red, green, blue, packedOverlay)
        vertex(buffer, matrix, normal, x, z + radius, -0.05f, red, green, blue, packedOverlay)
        vertex(buffer, matrix, normal, x - radius, z, -0.05f, red, green, blue, packedOverlay)
    }

    private fun rectangle(
        buffer: VertexConsumer,
        poseStack: PoseStack,
        minX: Float,
        minZ: Float,
        maxX: Float,
        maxZ: Float,
        red: Int,
        green: Int,
        blue: Int,
        packedOverlay: Int,
    ) {
        val pose = poseStack.last()
        val matrix = pose.pose()
        val normal = pose.normal()
        vertex(buffer, matrix, normal, minX, minZ, -0.05f, red, green, blue, packedOverlay)
        vertex(buffer, matrix, normal, maxX, minZ, -0.05f, red, green, blue, packedOverlay)
        vertex(buffer, matrix, normal, maxX, maxZ, -0.05f, red, green, blue, packedOverlay)
        vertex(buffer, matrix, normal, minX, maxZ, -0.05f, red, green, blue, packedOverlay)
    }

    private fun vertex(
        buffer: VertexConsumer,
        matrix: Matrix4f,
        normal: Matrix3f,
        x: Float,
        z: Float,
        depth: Float,
        red: Int,
        green: Int,
        blue: Int,
        packedOverlay: Int,
    ) {
        buffer.vertex(matrix, x, z, depth)
            .color(red, green, blue, 255)
            .uv(0.0f, 0.0f)
            .overlayCoords(packedOverlay)
            .uv2(LightTexture.FULL_BRIGHT)
            .normal(normal, 0.0f, 0.0f, 1.0f)
            .endVertex()
    }

    private const val MAP_SIZE = 128.0f
}
