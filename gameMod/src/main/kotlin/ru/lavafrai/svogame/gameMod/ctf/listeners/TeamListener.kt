package ru.lavafrai.svogame.gameMod.ctf.listeners

import com.mojang.logging.LogUtils
import io.netty.buffer.Unpooled
import net.minecraft.ChatFormatting
import net.minecraft.network.FriendlyByteBuf
import net.minecraft.network.protocol.game.ClientboundCustomPayloadPacket
import net.minecraft.resources.ResourceLocation
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.scores.Team
import net.minecraftforge.event.TickEvent
import net.minecraftforge.event.entity.player.PlayerEvent
import net.minecraftforge.eventbus.api.SubscribeEvent
import ru.lavafrai.svogame.gameMod.ctf.api.CtfGameAccess
import ru.lavafrai.svogame.gameMod.shared.data.GameServerState
import ru.lavafrai.svogame.gameMod.shared.data.TeamManager
import ru.lavafrai.svogame.shared.models.match.GameModeIds
import java.util.UUID

class TeamListener(private val controller: CtfGameAccess) {
    private val logger = LogUtils.getLogger()
    private val lastTeam: MutableMap<UUID, String?> = HashMap()
    private val pendingLoginPackets: MutableMap<UUID, Int> = HashMap()
    private var tickCount = 0

    @SubscribeEvent
    fun onPlayerLogin(event: PlayerEvent.PlayerLoggedInEvent) {
        if (!isSupportedModeActive()) return
        val player = event.entity as? ServerPlayer ?: return

        logger.info("Player {} logged in", player.name.string)
        pendingLoginPackets[player.uuid] = LOGIN_PACKET_DELAY_TICKS
        lastTeam[player.uuid] = currentTeam(player)?.name
    }

    @SubscribeEvent
    fun tickServer(event: TickEvent.ServerTickEvent) {
        if (event.phase != TickEvent.Phase.END) return
        if (!isSupportedModeActive()) {
            pendingLoginPackets.clear()
            lastTeam.clear()
            return
        }

        val loginIterator = pendingLoginPackets.iterator()
        while (loginIterator.hasNext()) {
            val (uuid, delayRemaining) = loginIterator.next()
            val player = event.server.playerList.getPlayer(uuid)
            if (player == null) {
                loginIterator.remove()
                continue
            }

            if (delayRemaining <= 0) {
                sendTabColorPacket(player, currentTeam(player), "login")
                loginIterator.remove()
            } else {
                pendingLoginPackets[uuid] = delayRemaining - 1
            }
        }

        if (tickCount < TEAM_CHECK_INTERVAL_TICKS) {
            tickCount++
            return
        }

        for (player in event.server.playerList.players) {
            val team = currentTeam(player)
            val current = team?.name
            val previous = lastTeam[player.uuid]
            if (current != null && (previous == null || previous != current)) {
                sendTabColorPacket(player, team, "team_changed")
            }
            lastTeam[player.uuid] = current
        }
        tickCount = 0
    }

    private fun isSupportedModeActive(): Boolean {
        val state = controller.state as? GameServerState.InGame ?: return false
        return state.game.modeId == GameModeIds.CTF || state.game.modeId == GameModeIds.EXTRACTION
    }

    private fun currentTeam(player: ServerPlayer): Team? =
        player.scoreboard.getPlayersTeam(player.scoreboardName)

    private fun sendTabColorPacket(player: ServerPlayer, team: Team?, reason: String) {
        val colorCode = velocitabColorTag(team)
        try {
            val packet = ClientboundCustomPayloadPacket(
                ResourceLocation.fromNamespaceAndPath("velocitab", "update_custom_name"),
                FriendlyByteBuf(Unpooled.wrappedBuffer("${colorCode}${player.name.string}".toByteArray()))
            )
            player.connection.send(packet)
            logger.info(
                "Player {} tab color updated reason={} team={} color={}",
                player.name.string,
                reason,
                team?.name ?: "none",
                colorCode,
            )
        } catch (error: Exception) {
            logger.error("Failed to send VelocityTab color packet to player {}", player.name.string, error)
        }
    }

    private fun velocitabColorTag(team: Team?): String {
        val teamName = team?.name ?: return "<white>"
        return when (teamName) {
            TeamManager.ATTACK_TEAM_NAME -> "<red>"
            TeamManager.DEFENCE_TEAM_NAME -> "<blue>"
            TeamManager.SPECTATOR_TEAM_NAME -> "<gray>"
            TeamManager.EXTRACTION_OBSERVERS_TEAM_NAME -> "<gray>"
            else -> {
                if (teamName.startsWith(TeamManager.EXTRACTION_TEAM_PREFIX)) {
                    team.color.toVelocityTabTag()
                } else {
                    "<white>"
                }
            }
        }
    }

    private fun ChatFormatting.toVelocityTabTag(): String = when (this) {
        ChatFormatting.BLACK -> "<black>"
        ChatFormatting.DARK_BLUE -> "<dark_blue>"
        ChatFormatting.DARK_GREEN -> "<dark_green>"
        ChatFormatting.DARK_AQUA -> "<dark_aqua>"
        ChatFormatting.DARK_RED -> "<dark_red>"
        ChatFormatting.DARK_PURPLE -> "<dark_purple>"
        ChatFormatting.GOLD -> "<gold>"
        ChatFormatting.GRAY -> "<gray>"
        ChatFormatting.DARK_GRAY -> "<dark_gray>"
        ChatFormatting.BLUE -> "<blue>"
        ChatFormatting.GREEN -> "<green>"
        ChatFormatting.AQUA -> "<aqua>"
        ChatFormatting.RED -> "<red>"
        ChatFormatting.LIGHT_PURPLE -> "<light_purple>"
        ChatFormatting.YELLOW -> "<yellow>"
        ChatFormatting.WHITE -> "<white>"
        else -> "<white>"
    }

    companion object {
        private const val TEAM_CHECK_INTERVAL_TICKS = 40
        private const val LOGIN_PACKET_DELAY_TICKS = 60
    }
}
