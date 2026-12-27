package ru.lavafrai.svogame.gameMod.common.client.map

import com.mojang.blaze3d.pipeline.TextureTarget
import com.mojang.blaze3d.platform.GlStateManager
import com.mojang.logging.LogUtils
import com.mojang.math.Axis
import net.minecraft.Util
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphics
import net.minecraft.client.player.LocalPlayer
import net.minecraft.world.InteractionHand
import net.neoforged.bus.api.EventPriority
import net.neoforged.bus.api.SubscribeEvent
import net.neoforged.neoforge.client.event.RenderFrameEvent
import net.neoforged.neoforge.client.event.RenderGuiEvent
import net.neoforged.neoforge.client.event.RenderHandEvent
import org.lwjgl.opengl.GL11
import org.lwjgl.opengl.GL30
import ru.lavafrai.svogame.gameMod.common.client.SvoHudVisibility

/** Client-only viewmodel. Input and the server's map subscription end on the actual close edge. */
internal object MapTablet {
    private val mc get() = Minecraft.getInstance()
    private val motion = TabletMotion()
    private var model = TabletModel()
    private var display: TextureTarget? = null
    private var player: LocalPlayer? = null
    private var lowering = false
    private var progress = 0f
    private var lastPage: CommonMapScreen? = null
    private var unavailable = false

    private fun canAnimate() = !unavailable && mc.options.cameraType.isFirstPerson &&
        mc.cameraEntity === mc.player && mc.player?.isAlive == true && mc.isWindowActive && mc.overlay == null &&
        !SvoHudVisibility.instruments(mc)

    fun raise() {
        if (!canAnimate()) return clear()
        if (player !== mc.player) clear()
        player = mc.player
        lastPage = null
        lowering = false
        motion.turn(true, Util.getMillis())
        progress = motion.position(Util.getMillis())
    }

    fun lower(screen: CommonMapScreen) {
        if (player == null || !canAnimate()) return clear()
        lowering = true
        // Capture the final pan/zoom once, on the next GUI pass with the GUI projection installed.
        lastPage = screen
        motion.turn(false, Util.getMillis())
    }

    fun clear() {
        motion.stop()
        progress = 0f
        lowering = false
        lastPage = null
        player = null
        val target = display ?: return
        display = null
        // destroyBuffers unbinds BOTH framebuffers, including a shader pack's current render pass.
        val draw = GlStateManager._getInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING)
        val read = GlStateManager._getInteger(GL30.GL_READ_FRAMEBUFFER_BINDING)
        val texture = GlStateManager._getInteger(GL11.GL_TEXTURE_BINDING_2D)
        val owned = target.frameBufferId
        val ownsTexture = texture == target.colorTextureId || texture == target.depthTextureId
        target.destroyBuffers()
        if (draw != owned) GlStateManager._glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, draw)
        if (read != owned) GlStateManager._glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, read)
        if (!ownsTexture) GlStateManager._bindTexture(texture)
    }

    fun endSession() {
        clear()
        model = TabletModel()
    }

    /** One sample for both hands and the GUI, including the two passes of Iris. */
    @SubscribeEvent(priority = EventPriority.LOWEST)
    fun frame(event: RenderFrameEvent.Pre) {
        if (player == null) return
        progress = motion.position(Util.getMillis())
        if (player !== mc.player || !canAnimate() || (lowering &&
                (mc.screen != null || progress <= 0f))) {
            clear()
        }
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    fun hideHeldItems(event: RenderHandEvent) {
        if (player == null) return
        val down = TabletMotion.holster(progress)
        if (down >= 1f) {
            event.isCanceled = true
        } else if (event.hand == InteractionHand.MAIN_HAND) {
            // Both hands share one camera pose. Only move that pose, never change the held item.
            event.poseStack.translate(0f, -0.16f * down, 0f)
            event.poseStack.mulPose(Axis.XP.rotationDegrees(-43f * down))
        }
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    fun hud(event: RenderGuiEvent.Pre) {
        if (player == null || progress < 0.1f) return
        if (lowering) {
            val page = lastPage
            lastPage = null
            if (page != null && (page.width != mc.window.guiScaledWidth || page.height != mc.window.guiScaledHeight))
                return clear()
            event.isCanceled = draw(event.guiGraphics, page)
        } else if (mc.screen is CommonMapScreen) {
            event.isCanceled = true
        }
    }

    fun opening(g: GuiGraphics, screen: CommonMapScreen): Boolean {
        if (player == null || lowering || progress >= 1f) return false
        return progress < 0.1f || draw(g, screen)
    }

    private fun draw(g: GuiGraphics, page: CommonMapScreen?): Boolean {
        val owner = player ?: return false
        val width = mc.window.width
        val height = mc.window.height
        if (width <= 0 || height <= 0) return false
        g.flush()
        try {
            var target = display
            if (target == null || target.width != width || target.height != height) {
                if (page == null) {
                    clear()
                    return false
                }
                target?.destroyBuffers()
                display = null
                target = try {
                    TextureTarget(width, height, true, Minecraft.ON_OSX)
                } catch (e: RuntimeException) {
                    // A client without a compatible framebuffer can still use the flat map.
                    LogUtils.getLogger().warn("Could not allocate the tactical map viewmodel", e)
                    unavailable = true
                    clear()
                    return false
                }
                display = target
                target.setFilterMode(GL11.GL_LINEAR)
            }
            if (page != null) {
                target.clear(Minecraft.ON_OSX)
                target.bindWrite(true)
                page.drawPage(g, interactive = false)
                g.flush()
            }
        } finally {
            mc.mainRenderTarget.bindWrite(true)
        }
        model.render(g, owner, checkNotNull(display).colorTextureId, width.toFloat() / height, progress)
        return true
    }
}
