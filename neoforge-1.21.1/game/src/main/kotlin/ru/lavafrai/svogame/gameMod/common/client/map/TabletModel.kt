package ru.lavafrai.svogame.gameMod.common.client.map

import com.mojang.blaze3d.platform.Lighting
import com.mojang.blaze3d.systems.RenderSystem
import com.mojang.blaze3d.vertex.BufferBuilder
import com.mojang.blaze3d.vertex.BufferUploader
import com.mojang.blaze3d.vertex.DefaultVertexFormat
import com.mojang.blaze3d.vertex.PoseStack
import com.mojang.blaze3d.vertex.Tesselator
import com.mojang.blaze3d.vertex.VertexFormat
import com.mojang.blaze3d.vertex.VertexSorting
import com.mojang.math.Axis
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphics
import net.minecraft.client.model.PlayerModel
import net.minecraft.client.model.geom.ModelLayers
import net.minecraft.client.player.LocalPlayer
import net.minecraft.client.renderer.GameRenderer
import net.minecraft.client.renderer.LevelRenderer
import net.minecraft.client.renderer.RenderType
import net.minecraft.client.renderer.texture.OverlayTexture
import net.minecraft.client.resources.PlayerSkin
import net.minecraft.world.entity.player.PlayerModelPart
import org.joml.Matrix4f
import org.joml.Quaternionf
import org.joml.Vector3f
import org.lwjgl.opengl.GL11
import kotlin.math.atan

/** A short, camera-space viewmodel pass. Local +Y is up, the glass lies on Z=0. */
internal class TabletModel {
    // Separate baked parts avoid changing a PlayerRenderer that TaCZ/SBW may also be animating.
    private val wide by lazy { arms(false) }
    private val slim by lazy { arms(true) }

    private fun arms(narrow: Boolean): PlayerModel<LocalPlayer> {
        val layer = if (narrow) ModelLayers.PLAYER_SLIM else ModelLayers.PLAYER
        return PlayerModel<LocalPlayer>(Minecraft.getInstance().entityModels.bakeLayer(layer), narrow).apply {
            for (part in listOf(leftArm, rightArm, leftSleeve, rightSleeve)) {
                part.setPos(0f, 0f, 0f)
                part.setRotation(0f, 0f, 0f)
            }
        }
    }

    fun render(g: GuiGraphics, player: LocalPlayer, texture: Int, aspect: Float, progress: Float) {
        val pose = TabletMotion.Pose(progress)
        val stack = PoseStack()
        stack.translate(pose.x, pose.y, -pose.distance)
        stack.mulPose(Axis.ZP.rotationDegrees(pose.roll))
        stack.mulPose(Axis.YP.rotationDegrees(pose.yaw))
        stack.mulPose(Axis.XP.rotationDegrees(pose.pitch))

        val projection = Matrix4f(RenderSystem.getProjectionMatrix())
        val sorting = RenderSystem.getVertexSorting()
        val shader = RenderSystem.getShader()
        val color = RenderSystem.getShaderColor().clone()
        val bound = RenderSystem.getShaderTexture(0)
        val modelView = RenderSystem.getModelViewStack()
        modelView.pushMatrix()
        try {
            modelView.identity()
            RenderSystem.applyModelViewMatrix()
            // At rest every projected corner lands exactly on its GUI corner at any aspect ratio.
            val fov = 2f * atan(0.5f / TabletMotion.EYE)
            RenderSystem.setProjectionMatrix(Matrix4f().perspective(fov, aspect, 0.02f, 8f),
                VertexSorting.DISTANCE_TO_ORIGIN)
            RenderSystem.setShaderColor(1f, 1f, 1f, 1f)
            RenderSystem.depthMask(true)
            RenderSystem.enableDepthTest()
            RenderSystem.clear(GL11.GL_DEPTH_BUFFER_BIT, Minecraft.ON_OSX)
            RenderSystem.disableCull()
            RenderSystem.disableBlend()

            val half = aspect * 0.5f
            val matrix = stack.last().pose()
            drawHousing(matrix, half)
            drawGlass(matrix, half, texture)
            RenderSystem.enableCull()
            if (!player.isInvisible) {
                // Item-preview lighting comes from the side and leaves one forearm in total shade.
                RenderSystem.setShaderLights(keyLight, fillLight)
                try {
                    drawArms(g, stack, player, half, pose.grip)
                } finally {
                    Lighting.setupFor3DItems()
                }
            }
        } finally {
            RenderSystem.depthMask(true)
            RenderSystem.clear(GL11.GL_DEPTH_BUFFER_BIT, Minecraft.ON_OSX)
            RenderSystem.enableCull()
            RenderSystem.enableDepthTest()
            RenderSystem.setProjectionMatrix(projection, sorting)
            modelView.popMatrix()
            RenderSystem.applyModelViewMatrix()
            RenderSystem.setShader { shader }
            RenderSystem.setShaderTexture(0, bound)
            RenderSystem.setShaderColor(color[0], color[1], color[2], color[3])
        }
    }

    private val keyLight = Vector3f(-0.74f, 0.94f, 0.64f).normalize()
    private val fillLight = Vector3f(0.73f, 0.87f, 0.56f).normalize()

    private fun drawArms(g: GuiGraphics, stack: PoseStack, player: LocalPlayer, half: Float, lift: Float) {
        val skin = player.skin
        val narrow = skin.model() == PlayerSkin.Model.SLIM
        val model = if (narrow) slim else wide
        val light = LevelRenderer.getLightColor(player.level(), player.blockPosition().above())
        val buffers = g.bufferSource()
        for (right in listOf(false, true)) {
            val side = if (right) 1f else -1f
            val arm = if (right) model.rightArm else model.leftArm
            val sleeve = if (right) model.rightSleeve else model.leftSleeve
            val part = if (right) PlayerModelPart.RIGHT_SLEEVE else PlayerModelPart.LEFT_SLEEVE
            stack.pushPose()
            // Anchor the hand end of the vanilla arm to the side rail. Shoulders remain below the eye.
            val gap = if (narrow) 0.087f else 0.11f
            stack.translate(side * (half + gap), -0.29f + side * 0.027f, 0.014f)
            stack.mulPose(Quaternionf().rotationTo(0f, 1f, 0f,
                -side * (0.25f + 0.14f * lift), 0.58f, -0.51f - 0.14f * lift))
            stack.mulPose(Axis.YP.rotationDegrees(180f + side * (19f + 9f * lift)))
            stack.scale(0.92f, 1f, 0.92f)
            stack.translate(side * (if (narrow) 0.5f else 1f) / 16f, -8.7f / 16f, 0f)
            arm.render(stack, buffers.getBuffer(RenderType.entitySolid(skin.texture())), light, OverlayTexture.NO_OVERLAY)
            if (player.isModelPartShown(part)) {
                sleeve.render(stack, buffers.getBuffer(RenderType.entityTranslucent(skin.texture())), light, OverlayTexture.NO_OVERLAY)
            }
            stack.popPose()
        }
        buffers.endBatch()
    }

    private fun drawGlass(mat: Matrix4f, w: Float, texture: Int) {
        RenderSystem.setShader(GameRenderer::getPositionTexShader)
        RenderSystem.setShaderTexture(0, texture)
        val quad = Tesselator.getInstance().begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_TEX)
        quad.addVertex(mat, -w, -0.5f, 0f).setUv(0f, 0f)
        quad.addVertex(mat, w, -0.5f, 0f).setUv(1f, 0f)
        quad.addVertex(mat, w, 0.5f, 0f).setUv(1f, 1f)
        quad.addVertex(mat, -w, 0.5f, 0f).setUv(0f, 1f)
        BufferUploader.drawWithShader(quad.buildOrThrow())
    }

    /** 128 pixels tall. Rubber corner guards, two recessed grips and the orange power key. */
    private fun drawHousing(mat: Matrix4f, w: Float) {
        RenderSystem.setShader(GameRenderer::getPositionColorShader)
        val buf = Tesselator.getInstance().begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_COLOR)
        val scaled = Matrix4f(mat).scale(1f / 128f)
        val x = w * 128f
        val case = Housing(buf, scaled)
        case.box(-x - 6, -70f, -8f, x + 6, 70f, -0.3f, 0x14191a)
        for (sign in listOf(-1f, 1f)) {
            case.box(-x - 4, sign * 65, -7f, x + 4, sign * 70, 1f, 0x444c43)
            case.box(-x - 1, sign * 64, -1f, x + 1, sign * 65, 1f, 0x161b1a)
            case.box(-x + 5, sign * 69, 1f, x - 5, sign * 70, 1.2f, 0x666d60)
            case.box(sign * (x + 1), -66f, -7f, sign * (x + 7), 66f, 1f, 0x454d44)
            case.box(sign * x, -64f, -1f, sign * (x + 1), 64f, 1f, 0x161b1a)
            case.box(sign * (x + 2), -48f, 1f, sign * (x + 8), 18f, 2f, 0x222827)
            repeat(13) { n ->
                val y = 15f - 5 * n
                case.box(sign * (x + 3), y - 2, 2f, sign * (x + 8), y, 2.7f, 0x363d38)
            }
            for (vertical in listOf(-1f, 1f)) {
                case.box(sign * (x - 4), vertical * 65, -9f, sign * (x + 7), vertical * 71, 2f, 0x272d2c)
                case.box(sign * (x + 1), vertical * 58, -9f, sign * (x + 9), vertical * 69, 2f, 0x272d2c)
                case.box(sign * (x + 3), vertical * 65, 2f, sign * (x + 6), vertical * 68, 2.4f, 0x111515)
                case.box(sign * (x + 3), vertical * 66, 2.4f, sign * (x + 5), vertical * 67, 2.6f, 0x60665b)
            }
        }
        case.box(x - 29, 70f, -6f, x - 17, 72f, -1f, 0xf7a41d)
        BufferUploader.drawWithShader(buf.buildOrThrow())
    }

    /** The back faces always point away from the first-person camera. */
    private class Housing(val buf: BufferBuilder, val mat: Matrix4f) {
        fun box(ax: Float, ay: Float, back: Float, bx: Float, by: Float, front: Float, color: Int) {
            val x0 = minOf(ax, bx)
            val x1 = maxOf(ax, bx)
            val y0 = minOf(ay, by)
            val y1 = maxOf(ay, by)
            fun face(x: Float, y: Float, z: Float, dx: Float, dy: Float, dz: Float, shade: Int) {
                val r = (color shr 16) * shade / 100
                val g = (color shr 8 and 255) * shade / 100
                val b = (color and 255) * shade / 100
                val tint = -0x1000000 or (r shl 16) or (g shl 8) or b
                buf.addVertex(mat, x, y, z).setColor(tint)
                buf.addVertex(mat, x + dx, y, z + if (dy != 0f) dz else 0f).setColor(tint)
                buf.addVertex(mat, x + dx, y + dy, z + dz).setColor(tint)
                buf.addVertex(mat, x, y + dy, z + if (dy == 0f) dz else 0f).setColor(tint)
            }
            face(x0, y0, front, x1 - x0, y1 - y0, 0f, 100)
            face(x0, y0, back, x1 - x0, 0f, front - back, 52)
            face(x0, y1, back, x1 - x0, 0f, front - back, 94)
            face(x0, y0, back, 0f, y1 - y0, front - back, 75)
            face(x1, y0, back, 0f, y1 - y0, front - back, 64)
        }
    }
}
