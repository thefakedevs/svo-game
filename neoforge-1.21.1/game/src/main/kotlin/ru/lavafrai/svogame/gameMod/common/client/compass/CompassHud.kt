package ru.lavafrai.svogame.gameMod.common.client.compass

import net.minecraft.Util
import net.minecraft.client.KeyMapping
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.screens.ChatScreen
import net.neoforged.bus.api.EventPriority
import net.neoforged.bus.api.SubscribeEvent
import net.neoforged.neoforge.client.event.ClientTickEvent
import net.neoforged.neoforge.client.event.CustomizeGuiOverlayEvent
import net.neoforged.neoforge.client.event.RenderGuiEvent
import net.neoforged.neoforge.network.PacketDistributor
import org.lwjgl.glfw.GLFW
import ru.lavafrai.svogame.gameMod.common.client.SvoHudVisibility
import ru.lavafrai.svogame.gameMod.common.map.network.CompassKind
import ru.lavafrai.svogame.gameMod.common.map.network.CompassPacket
import ru.lavafrai.svogame.gameMod.common.map.network.CompassPoint
import ru.lavafrai.svogame.gameMod.common.map.network.QuickPinRequest

/** Match HUD only. A map screen, its filters and its network subscription are never needed here. */
object CompassHud {
    val key = KeyMapping("key.svocraft.quick_pin", GLFW.GLFW_KEY_I, "key.categories.svocraft")
    private var held = false
    private var packet = CompassPacket.CLEAR
    private var received = 0L
    private var previousFlag: CompassPoint? = null
    private var bossBottom = 0
    private var bossRight = 0

    fun reset() {
        packet = CompassPacket.CLEAR
        received = 0
        previousFlag = null
        held = false
    }

    fun update(next: CompassPacket) {
        if (next.match == null) return reset()
        val now = Util.getMillis()
        if (packet.match != next.match || packet.dimension != next.dimension || now - received > 3000L) reset()
        val from = interpolatedFlag(now)
        val to = next.points.firstOrNull()
        previousFlag = from?.takeIf {
            to?.kind == CompassKind.FLAG && to != it && it.distanceSquared(to.x, to.z) < 32 * 32
        }
        // Never brighten a fading pin due to a late heartbeat. Replacement pins get a new ID.
        val oldPin = packet.points.firstNotNullOfOrNull { it.pin }
        packet = if (oldPin == null) next else next.copy(points = next.points.map {
            if (it.pin?.id == oldPin.id && it.pin.lifetime.expiresAtMillis > oldPin.lifetime.expiresAtMillis)
                it.copy(pin = oldPin) else it
        })
        received = now
    }

    private fun interpolatedFlag(now: Long): CompassPoint? {
        val target = packet.points.firstOrNull()?.takeIf { it.kind == CompassKind.FLAG } ?: return null
        val from = previousFlag ?: return target
        val progress = ((now - received) / 250.0).coerceIn(0.0, 1.0)
        if (progress >= 1.0) return target
        return target.copy(x = from.x + (target.x - from.x) * progress, z = from.z + (target.z - from.z) * progress)
    }

    @SubscribeEvent
    fun tick(event: ClientTickEvent.Post) {
        val mc = Minecraft.getInstance()
        val player = mc.player
        val click = key.consumeClick()
        while (key.consumeClick()) { /* ignore key repeats */ }
        val press = click && !held
        held = key.isDown
        if (packet.match == null) return
        if (player == null || Util.getMillis() - received > 3000L) return reset()
        if (!press || mc.screen != null || mc.overlay != null || !mc.isWindowActive ||
            !player.isAlive || player.isSpectator || mc.cameraEntity !== player ||
            player.level().dimension().location().toString() != packet.dimension ||
            SvoHudVisibility.instruments(mc)) return
        if (mc.connection?.hasChannel(QuickPinRequest.TYPE) == true) PacketDistributor.sendToServer(QuickPinRequest)
    }

    @SubscribeEvent
    fun start(event: RenderGuiEvent.Pre) {
        bossBottom = 0
        bossRight = 0
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    fun boss(event: CustomizeGuiOverlayEvent.BossEventProgress) {
        if (!event.isCanceled && event.y + 5 > bossBottom) {
            bossBottom = event.y + 5
            bossRight = event.x + 182
        }
    }

    @SubscribeEvent
    fun draw(event: RenderGuiEvent.Post) {
        if (packet.match == null) return
        val mc = Minecraft.getInstance()
        val player = mc.player ?: return
        if (mc.options.hideGui || !player.isAlive || player.isSpectator ||
            (mc.screen != null && mc.screen !is ChatScreen) ||
            player.level().dimension().location().toString() != packet.dimension ||
            SvoHudVisibility.instruments(mc)) return

        val now = Util.getMillis()
        val flag = interpolatedFlag(now)
        val points = if (flag == null || flag === packet.points.first()) packet.points
            else packet.points.toMutableList().apply { set(0, flag) }
        val position = player.getPosition(event.partialTick.getGameTimeDeltaPartialTick(false))
        val course = CompassLayout.heading(mc.gameRenderer.mainCamera.yRot.toDouble())
        val icons = CompassLayout.project(points, position.x, position.z, course, now)
        CompassRenderer(event.guiGraphics, mc.font).draw(course, bossBottom, bossRight, icons)
    }
}
