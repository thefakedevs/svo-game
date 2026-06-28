package ru.lavafrai.svogame.gameMod.svoex.client

import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphics
import net.minecraft.network.chat.Component
import net.minecraftforge.api.distmarker.Dist
import net.minecraftforge.client.event.RenderGuiEvent
import net.minecraftforge.eventbus.api.SubscribeEvent
import net.minecraftforge.fml.common.Mod
import ru.lavafrai.svogame.gameMod.common.SvoGameIds
import ru.lavafrai.svogame.gameMod.svoex.network.SvoexSpectatorStatePacket
import kotlin.math.ceil

@Mod.EventBusSubscriber(modid = SvoGameIds.MOD_ID, value = [Dist.CLIENT])
object SvoexSpectatorHud {
    @Volatile
    private var state: SvoexSpectatorStatePacket = inactiveState()

    fun update(packet: SvoexSpectatorStatePacket) {
        state = packet
    }

    fun isActive(): Boolean = state.active

    @SubscribeEvent
    fun onRenderGui(event: RenderGuiEvent.Post) {
        val snapshot = state
        if (!snapshot.active) return
        val minecraft = Minecraft.getInstance()
        if (minecraft.options.hideGui || minecraft.player == null) return

        val gui = event.guiGraphics
        val width = minecraft.window.guiScaledWidth
        val height = minecraft.window.guiScaledHeight
        val centerX = width / 2
        val baseY = (height * 0.72f).toInt()
        val panelWidth = 330
        val panelHeight = if (snapshot.squadWiped) 86 else 70
        val left = centerX - panelWidth / 2
        val top = baseY - 12

        gui.fill(left, top, left + panelWidth, top + panelHeight, 0x99000000.toInt())
        gui.fill(left, top, left + 3, top + panelHeight, statusColor(snapshot))

        drawCentered(gui, title(snapshot), centerX, top + 8, 0xFFFFFFFF.toInt())
        drawCentered(gui, targetLine(snapshot), centerX, top + 22, 0xFFE6E6E6.toInt())
        drawCentered(gui, "LMB/RMB: switch camera", centerX, top + 36, 0xFFBFBFBF.toInt())

        val footer = if (snapshot.squadWiped) {
            "Squad wiped | alive ${snapshot.alivePlayers}/${snapshot.totalPlayers} | squads ${snapshot.aliveSquads}/${snapshot.totalSquads} | ${formatMillis(snapshot.matchRemainingMillis)}"
        } else {
            "Squad: ${snapshot.ownSquadName ?: snapshot.ownSquadId ?: "unknown"} | match ${formatMillis(snapshot.matchRemainingMillis)}"
        }
        drawCentered(gui, footer, centerX, top + 52, 0xFFBFBFBF.toInt())
        if (snapshot.squadWiped) {
            drawCentered(gui, "Your squad is down. Watching all living players.", centerX, top + 66, 0xFFFFDD77.toInt())
        }
    }

    private fun title(snapshot: SvoexSpectatorStatePacket): String = when (snapshot.status) {
        "down" -> if (snapshot.squadWiped) "DOWN - squad wiped" else "DOWN - teammate can revive you"
        "eliminated" -> "ELIMINATED - spectating only"
        else -> "SPECTATING"
    }

    private fun targetLine(snapshot: SvoexSpectatorStatePacket): String {
        val target = snapshot.targetName ?: "free camera"
        val squad = snapshot.targetSquadName ?: snapshot.targetSquadId
        return if (squad == null) "Watching: $target" else "Watching: $target ($squad)"
    }

    private fun statusColor(snapshot: SvoexSpectatorStatePacket): Int = when (snapshot.status) {
        "down" -> 0xFFFFDD55.toInt()
        "eliminated" -> 0xFFFF5555.toInt()
        else -> 0xFFAAAAAA.toInt()
    }

    private fun drawCentered(gui: GuiGraphics, text: String, centerX: Int, y: Int, color: Int) {
        gui.drawCenteredString(Minecraft.getInstance().font, Component.literal(text), centerX, y, color)
    }

    private fun formatMillis(millis: Long): String {
        val seconds = ceil(millis.coerceAtLeast(0L) / 1000.0).toInt()
        return "%02d:%02d".format(seconds / 60, seconds % 60)
    }

    private fun inactiveState(): SvoexSpectatorStatePacket = SvoexSpectatorStatePacket(
        active = false,
        status = "alive",
        targetName = null,
        targetSquadId = null,
        targetSquadName = null,
        ownSquadId = null,
        ownSquadName = null,
        squadWiped = false,
        matchRemainingMillis = 0L,
        alivePlayers = 0,
        totalPlayers = 0,
        aliveSquads = 0,
        totalSquads = 0,
    )
}
