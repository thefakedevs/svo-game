package ru.lavafrai.svogame.gameMod.ctf.client

import net.minecraft.client.Minecraft
import net.minecraft.Util
import net.minecraft.client.gui.GuiGraphics
import net.minecraft.network.chat.Component
import net.neoforged.neoforge.client.event.RenderGuiEvent
import net.neoforged.neoforge.client.event.ClientTickEvent
import net.neoforged.bus.api.SubscribeEvent
import ru.lavafrai.svogame.gameMod.ctf.network.CtfBoundaryStatePacket
import kotlin.math.ceil
import kotlin.math.roundToInt

object CtfBoundaryHud {
    @Volatile
    private var state: HudState = HudState.INACTIVE

    fun reset() {
        state = HudState.INACTIVE
    }

    fun update(packet: CtfBoundaryStatePacket) {
        val now = Util.getMillis()
        val previous = current(now)
        state = if (packet.active) {
            val currentAlpha = previous.redOverlayAlpha(now)
            val fadeStartedAtMillis = when {
                previous.active -> previous.redFadeStartedAtMillis
                currentAlpha > 0.0 -> now - ((currentAlpha / MAX_RED_OVERLAY_ALPHA) * RED_FADE_MILLIS).roundToInt()
                else -> now
            }
            HudState(
                active = true,
                forbidden = packet.forbidden,
                preparation = packet.preparation,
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
    fun onClientTick(event: ClientTickEvent.Post) {
        if (state !== HudState.INACTIVE) current(Util.getMillis())
    }

    // At 20 TPS the server confirms the warning every 250 ms. A proxy transfer
    // can keep the connection open and discard the final inactive packet.
    private fun current(now: Long): HudState {
        val snapshot = state
        if (snapshot === HudState.INACTIVE) return snapshot
        val player = Minecraft.getInstance().player
        val expired = if (snapshot.active) now - snapshot.receivedAtMillis >= STALE_AFTER_MILLIS
            else now - snapshot.redFadeOutStartedAtMillis >= RED_FADE_OUT_MILLIS
        if (expired || player?.isAlive != true || player.isSpectator) {
            reset()
            return HudState.INACTIVE
        }
        return snapshot
    }

    @SubscribeEvent
    fun onRenderGui(event: RenderGuiEvent.Post) {
        val now = Util.getMillis()
        val snapshot = current(now)
        if (snapshot === HudState.INACTIVE) return
        val minecraft = Minecraft.getInstance()
        if (minecraft.options.hideGui) return

        val clientElapsedMillis = (now - snapshot.receivedAtMillis).coerceIn(0L, 250L)
        val remainingMillis = if (snapshot.remainingMillis == 0L) 0L else
            (snapshot.remainingMillis - clientElapsedMillis).coerceAtLeast(1L)
        val redOverlayAlpha = snapshot.redOverlayAlpha(now)
        val alpha = (redOverlayAlpha * 255.0).roundToInt().coerceIn(0, 255)
        val overlayColor = (alpha shl 24) or 0x00FF0000

        val gui = event.guiGraphics
        val window = minecraft.window
        val width = window.guiScaledWidth
        val height = window.guiScaledHeight

        gui.fill(0, 0, width, height, overlayColor)
        if (!snapshot.active) return

        val seconds = ceil(remainingMillis / 1000.0).toInt().coerceAtLeast(0)
        val title = when {
            snapshot.preparation -> "⚠ Во время подготовки оставайтесь на базе ⚠"
            snapshot.forbidden -> "⚠ Запретная зона ⚠"
            else -> "⚠ Вы вышли за карту ⚠"
        }
        val titleWidth = if (snapshot.preparation) width * 0.78f else (width - 12).toFloat()
        drawCenteredScaled(
            gui = gui,
            text = Component.literal(title),
            centerX = width / 2,
            y = (height * 0.34f).roundToInt(),
            scale = minOf(3.0f, titleWidth / minecraft.font.width(title).coerceAtLeast(1)),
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
        val forbidden: Boolean = false,
        val preparation: Boolean = false,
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

    private const val STALE_AFTER_MILLIS = 2_000L
    private const val RED_FADE_MILLIS = 5_000L
    private const val RED_FADE_OUT_MILLIS = 1_000L
    private const val MAX_RED_OVERLAY_ALPHA = 0.3
}
