package ru.lavafrai.svogame.gameMod.client

import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphics
import net.minecraft.network.chat.Component
import net.minecraftforge.api.distmarker.Dist
import net.minecraftforge.client.event.RenderGuiOverlayEvent
import net.minecraftforge.client.gui.overlay.VanillaGuiOverlay
import net.minecraftforge.eventbus.api.SubscribeEvent
import net.minecraftforge.fml.common.Mod
import ru.lavafrai.svogame.gameMod.SvoGameMod
import ru.lavafrai.svogame.gameMod.network.CtfBoundaryStatePacket
import kotlin.math.ceil
import kotlin.math.roundToInt

@Mod.EventBusSubscriber(modid = SvoGameMod.MOD_ID, value = [Dist.CLIENT])
object CtfBoundaryHud {
    @Volatile
    private var state: HudState = HudState.INACTIVE

    fun update(packet: CtfBoundaryStatePacket) {
        val previous = state
        val now = System.currentTimeMillis()
        state = if (packet.active) {
            val currentAlpha = previous.redOverlayAlpha(now)
            val fadeStartedAtMillis = when {
                previous.active -> previous.redFadeStartedAtMillis
                currentAlpha > 0.0 -> now - ((currentAlpha / MAX_RED_OVERLAY_ALPHA) * RED_FADE_MILLIS).roundToInt()
                else -> now
            }
            HudState(
                active = true,
                remainingMillis = packet.remainingMillis.coerceAtLeast(0L),
                totalMillis = packet.totalMillis.coerceAtLeast(1L),
                outsideElapsedMillis = packet.outsideElapsedMillis.coerceAtLeast(0L),
                receivedAtMillis = now,
                redFadeStartedAtMillis = fadeStartedAtMillis,
                redFadeOutStartedAtMillis = 0L,
                redFadeOutStartAlpha = 0.0,
            )
        } else {
            val currentAlpha = previous.redOverlayAlpha(now)
            if (currentAlpha <= 0.0) {
                HudState.INACTIVE
            } else {
                previous.copy(
                    active = false,
                    receivedAtMillis = now,
                    redFadeOutStartedAtMillis = now,
                    redFadeOutStartAlpha = currentAlpha,
                )
            }
        }
    }

    @SubscribeEvent
    fun onRenderGui(event: RenderGuiOverlayEvent.Post) {
        if (event.overlay.id() != VanillaGuiOverlay.CROSSHAIR.id()) return

        val snapshot = state

        val minecraft = Minecraft.getInstance()
        if (minecraft.options.hideGui || minecraft.player == null) return

        val now = System.currentTimeMillis()
        val clientElapsedMillis = (now - snapshot.receivedAtMillis).coerceAtLeast(0L)
        val remainingMillis = (snapshot.remainingMillis - clientElapsedMillis).coerceAtLeast(0L)
        val redOverlayAlpha = snapshot.redOverlayAlpha(now)
        if (!snapshot.active && redOverlayAlpha <= 0.0) {
            state = HudState.INACTIVE
            return
        }
        val alpha = (redOverlayAlpha * 255.0).roundToInt().coerceIn(0, 255)
        val overlayColor = (alpha shl 24) or 0x00FF0000

        val gui = event.guiGraphics
        val window = minecraft.window
        val width = window.guiScaledWidth
        val height = window.guiScaledHeight

        gui.fill(0, 0, width, height, overlayColor)
        if (!snapshot.active) return

        val seconds = ceil(remainingMillis / 1000.0).toInt().coerceAtLeast(0)
        drawCenteredScaled(
            gui = gui,
            text = Component.literal("⚠ Вы вышли за карту ⚠"),
            centerX = width / 2,
            y = (height * 0.34f).roundToInt(),
            scale = 3.0f,
            color = 0xFFFF3333.toInt(),
        )
        drawCenteredScaled(
            gui = gui,
            text = Component.literal(formatSeconds(seconds)),
            centerX = width / 2,
            y = (height * 0.34f).roundToInt() + 34,
            scale = 2.0f,
            color = 0xFFFFFFFF.toInt(),
        )
    }

    private fun drawCenteredScaled(
        gui: GuiGraphics,
        text: Component,
        centerX: Int,
        y: Int,
        scale: Float,
        color: Int,
    ) {
        val minecraft = Minecraft.getInstance()
        val pose = gui.pose()
        pose.pushPose()
        pose.translate(centerX.toDouble(), y.toDouble(), 0.0)
        pose.scale(scale, scale, 1.0f)
        gui.drawCenteredString(minecraft.font, text, 0, 0, color)
        pose.popPose()
    }

    private fun formatSeconds(seconds: Int): String {
        val minutesPart = seconds / 60
        val secondsPart = seconds % 60
        return "%02d:%02d".format(minutesPart, secondsPart)
    }

    private data class HudState(
        val active: Boolean,
        val remainingMillis: Long,
        val totalMillis: Long,
        val outsideElapsedMillis: Long,
        val receivedAtMillis: Long,
        val redFadeStartedAtMillis: Long,
        val redFadeOutStartedAtMillis: Long,
        val redFadeOutStartAlpha: Double,
    ) {
        fun redOverlayAlpha(now: Long): Double {
            return if (active) {
                val redFadeElapsedMillis = (now - redFadeStartedAtMillis).coerceAtLeast(0L)
                (
                    redFadeElapsedMillis.toDouble() / RED_FADE_MILLIS.toDouble() * MAX_RED_OVERLAY_ALPHA
                ).coerceIn(0.0, MAX_RED_OVERLAY_ALPHA)
            } else {
                val redFadeOutElapsedMillis = (now - redFadeOutStartedAtMillis).coerceAtLeast(0L)
                val fadeOutProgress = (
                    redFadeOutElapsedMillis.toDouble() / RED_FADE_OUT_MILLIS.toDouble()
                ).coerceIn(0.0, 1.0)
                (redFadeOutStartAlpha * (1.0 - fadeOutProgress)).coerceIn(0.0, MAX_RED_OVERLAY_ALPHA)
            }
        }

        companion object {
            val INACTIVE = HudState(
                active = false,
                remainingMillis = 0L,
                totalMillis = 1L,
                outsideElapsedMillis = 0L,
                receivedAtMillis = 0L,
                redFadeStartedAtMillis = 0L,
                redFadeOutStartedAtMillis = 0L,
                redFadeOutStartAlpha = 0.0,
            )
        }
    }

    private const val RED_FADE_MILLIS = 5_000L
    private const val RED_FADE_OUT_MILLIS = 1_000L
    private const val MAX_RED_OVERLAY_ALPHA = 0.3
}
