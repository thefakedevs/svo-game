package ru.lavafrai.svogame.gameMod

import com.mojang.logging.LogUtils
import net.minecraft.network.chat.Component
import net.minecraft.network.protocol.game.ClientboundSetSubtitleTextPacket
import net.minecraft.network.protocol.game.ClientboundSetTitleTextPacket
import net.minecraft.network.protocol.game.ClientboundSetTitlesAnimationPacket
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.entity.player.Player
import ru.lavafrai.svogame.gameMod.server.GameController
import ru.lavafrai.svogame.shared.models.SvoTeam
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

class NotificationManager(
    val controller: GameController,
) {
    private val logger = LogUtils.getLogger()

    private fun notifyPlayersTitle(
        title: Component,
        subtitle: Component? = null,
        duration: Duration = 3.seconds,
    ) {
        val players: List<ServerPlayer> = controller.server.playerList.players

        // Конвертация длительности в тики (20 тиков = 1 сек)
        val totalTicks = (duration.inWholeMilliseconds / 50).toInt().coerceAtLeast(1)
        val fadeIn = 10
        val fadeOut = 10
        val stay = (totalTicks - fadeIn - fadeOut).coerceAtLeast(1)

        logger.info("[NotificationManager] Sending title to ${players.size} players: title='${title.string}', subtitle='${subtitle?.string}', fadeIn=$fadeIn, stay=$stay, fadeOut=$fadeOut")

        players.forEach { sp ->
            val connection = sp.connection
            connection.send(ClientboundSetTitlesAnimationPacket(fadeIn, stay, fadeOut))
            subtitle?.let { connection.send(ClientboundSetSubtitleTextPacket(it)) }
            connection.send(ClientboundSetTitleTextPacket(title))
        }
    }

    fun broadcastChat(message: Component) {
        val players: List<ServerPlayer> = controller.server.playerList.players
        players.forEach { sp -> sp.sendSystemMessage(message) }
    }

    fun notifyGameStarted() {
        val title = Component.translatable("notification.game_started.title")
        val subtitle = Component.translatable("notification.game_started.subtitle")
            .append(Component.literal(" "))
            .append(Component.translatable("notification.game_started.gogogo"))
        notifyPlayersTitle(title, subtitle, 5.seconds)
    }

    fun notifyDefenseWinByTimeout() {
        val title = Component.translatable("notification.defense_win_by_timeout.title")
        val subtitle = Component.translatable("notification.defense_win_by_timeout.subtitle")
        notifyPlayersTitle(title, subtitle, 5.seconds)
    }

    fun notifyFiveMinutesToPreparationEnd() {
        broadcastChat(Component.translatable("notification.five_minutes_to_preparation_end"))
    }

    fun notifyFlagRaised(player: Player) {
        val team = controller.teams.getPlayerTeam(player)
        if (team != null) {
            val title = Component.translatable("notification.flag_raised.title", team.toString())
            val subtitle = Component.translatable("notification.flag_raised.subtitle", player.displayName)
            notifyPlayersTitle(title, subtitle, 5.seconds)
        }
    }

    fun notifyFlagDropped(player: Player) {
        val team = controller.teams.getPlayerTeam(player)
        if (team != null) {
            val title = Component.translatable("notification.flag_dropped.title", team.toString())
            val subtitle = Component.translatable("notification.flag_dropped.subtitle", player.displayName)
            notifyPlayersTitle(title, subtitle, 5.seconds)
        }
    }

    fun createTeamVictoryMessage(team: SvoTeam): Component {
        when (team) {
            SvoTeam.Attack -> return Component.translatable("notification.team_victory.attack", team.toString())
            SvoTeam.Defense -> return Component.translatable("notification.team_victory.defense", team.toString())
            else -> {}
        }
        return Component.translatable("notification.team_victory.generic", team.toString())
    }

    fun createGenericMessage(message: String): Component {
        return Component.literal(message)
    }
}