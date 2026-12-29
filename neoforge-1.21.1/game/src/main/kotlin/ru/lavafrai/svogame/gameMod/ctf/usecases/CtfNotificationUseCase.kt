package ru.lavafrai.svogame.gameMod.ctf.usecases

import kotlinx.datetime.Instant
import net.minecraft.network.chat.Component
import net.minecraft.world.entity.player.Player
import ru.lavafrai.svogame.gameMod.shared.data.TeamManager
import ru.lavafrai.svogame.gameMod.shared.platform.ServerNotificationGateway
import ru.lavafrai.svogame.shared.models.SvoTeam
import kotlin.time.Duration.Companion.seconds

/** CTF-owned message and title presentation built on the generic packet gateway. */
class CtfNotificationUseCase(
    private val gateway: ServerNotificationGateway,
    private val teams: TeamManager,
    private val titleSeconds: () -> Int,
) {
    fun gameStarted() {
        gateway.showTitle(
            Component.translatable("notification.game_started.title"),
            Component.translatable("notification.game_started.subtitle")
                .append(Component.literal(" "))
                .append(Component.translatable("notification.game_started.gogogo")),
            titleSeconds().seconds,
        )
    }

    fun defenseWonByTimeout() = gateway.showTitle(
        Component.translatable("notification.defense_win_by_timeout.title"),
        Component.translatable("notification.defense_win_by_timeout.subtitle"),
        titleSeconds().seconds,
    )

    fun warning(preparing: Boolean, seconds: Int) = gateway.showTitle(
        Component.literal(if (preparing) "До окончания подготовки" else "До конца боя"),
        Component.literal("$seconds с"),
        titleSeconds().seconds,
    )

    fun flagRaised(player: Player) = notifyFlag(player, "notification.flag_raised.title", "notification.flag_raised.subtitle")

    fun flagDropped(player: Player) = notifyFlag(player, "notification.flag_dropped.title", "notification.flag_dropped.subtitle")

    fun announceOutcome(team: SvoTeam?) {
        when (team) {
            SvoTeam.Attack -> notifyTeamVictory(team)
            SvoTeam.Defense -> notifyTeamVictory(team)
            SvoTeam.Spectators -> gateway.sendGenericMessage("Spectators cannot win")
            null -> gateway.sendGenericMessage("Game ended in a draw")
        }
    }

    fun gameEndTime(expectedEnd: Instant) {
        gateway.sendTranslatableMessage("notification.game.ends", gateway.formatServerLocalTime(expectedEnd))
    }

    private fun notifyFlag(player: Player, titleKey: String, subtitleKey: String) {
        val team = teams.getPlayerTeam(player) ?: return
        gateway.showTitle(
            Component.translatable(titleKey, team.toString()),
            Component.translatable(subtitleKey, player.displayName),
            titleSeconds().seconds,
        )
    }

    private fun notifyTeamVictory(team: SvoTeam) {
        val key = when (team) {
            SvoTeam.Attack -> "notification.team_victory.attack"
            SvoTeam.Defense -> "notification.team_victory.defense"
            SvoTeam.Spectators -> "notification.team_victory.generic"
        }
        gateway.showTitle(Component.translatable(key, team.toString()), duration = titleSeconds().seconds)
    }
}
