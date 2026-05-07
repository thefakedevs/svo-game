package ru.lavafrai.svogame.velocity.command.sub

import com.mojang.brigadier.Command
import com.mojang.brigadier.builder.LiteralArgumentBuilder
import com.velocitypowered.api.command.BrigadierCommand
import com.velocitypowered.api.command.CommandSource
import com.velocitypowered.api.proxy.Player
import kotlinx.coroutines.launch
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.NamedTextColor
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import ru.lavafrai.svogame.velocity.Permission
import ru.lavafrai.svogame.velocity.SvoVelocityPlugin
import ru.lavafrai.svogame.velocity.backend.SquadBackendClient
import ru.lavafrai.svogame.velocity.backend.SquadBackendException
import ru.lavafrai.svogame.velocity.backend.SquadByUsersResponse
import ru.lavafrai.svogame.velocity.command.api.Subcommand
import ru.lavafrai.svogame.velocity.hasAnyPermission
import java.util.UUID
import kotlin.jvm.optionals.getOrNull

class SquadSubcommand : Subcommand, KoinComponent {
    private val squadBackendClient: SquadBackendClient by inject()

    override fun getNode(plugin: SvoVelocityPlugin): LiteralArgumentBuilder<CommandSource> {
        return BrigadierCommand.literalArgumentBuilder("squad")
            .then(
                BrigadierCommand.literalArgumentBuilder("online")
                    .requires { source -> source.hasAnyPermission(Permission.ADMIN) }
                    .executes { context ->
                        val source = context.source
                        source.sendMessage(Component.translatable("messages.squad.admin.loading").color(NamedTextColor.YELLOW))

                        plugin.pluginScope.launch {
                            val lobbyPlayers = plugin.lobbyServer.playersConnected
                                .sortedBy { it.username.lowercase() }

                            if (lobbyPlayers.isEmpty()) {
                                source.sendMessage(
                                    Component.translatable("messages.squad.admin.no-lobby").color(NamedTextColor.YELLOW),
                                )
                                return@launch
                            }

                            try {
                                val responses = squadBackendClient.getSquadsByUsers(lobbyPlayers.map(Player::getUniqueId))
                                source.sendMessage(buildSquadOnlineComponent(lobbyPlayers, responses))
                            } catch (e: SquadBackendException) {
                                source.sendMessage(
                                    Component.translatable(
                                        "messages.squad.admin.load.failed",
                                        errorMessageComponent(e.message),
                                    ).color(NamedTextColor.RED),
                                )
                            } catch (e: Exception) {
                                source.sendMessage(
                                    Component.translatable(
                                        "messages.squad.admin.load.unexpected",
                                        Component.text(e.message ?: e::class.simpleName.orEmpty()),
                                    ).color(NamedTextColor.RED),
                                )
                            }
                        }

                        Command.SINGLE_SUCCESS
                    },
            )
    }

    private fun errorMessageComponent(message: String?): Component {
        return message
            ?.takeIf { it.isNotBlank() }
            ?.let { Component.text(it) }
            ?: Component.translatable("messages.common.unknown-error")
    }

    private fun buildSquadOnlineComponent(
        lobbyPlayers: List<Player>,
        squads: List<SquadByUsersResponse>,
    ): Component {
        val lobbyByUuid = lobbyPlayers.associateBy { it.uniqueId }
        val assignedLobbyUsers = squads.flatMap { squad ->
            squad.matchedUsers.mapNotNull { user -> runCatching { UUID.fromString(user.id) }.getOrNull() }
        }.toSet()

        val header = Component.translatable(
            "messages.squad.admin.header",
            Component.text(lobbyPlayers.size),
        ).color(NamedTextColor.GOLD)
            .append(Component.newline())

        if (squads.isEmpty()) {
            return header.append(
                Component.translatable("messages.squad.admin.no-squads").color(NamedTextColor.YELLOW),
            )
        }

        val squadsBlock = squads
            .sortedWith(
                compareByDescending<SquadByUsersResponse> { it.matchedUsers.size }
                    .thenBy { it.squad.name.lowercase() },
            )
            .fold(Component.empty()) { acc, squad ->
                acc.append(buildSingleSquadComponent(lobbyByUuid, squad)).append(Component.newline())
            }

        val withoutSquad = lobbyPlayers
            .filter { it.uniqueId !in assignedLobbyUsers }
            .sortedBy { it.username.lowercase() }

        val footer = if (withoutSquad.isEmpty()) {
            Component.empty()
        } else {
            Component.translatable("messages.squad.admin.without-squad").color(NamedTextColor.GRAY)
                .append(Component.text(" (${withoutSquad.size})", NamedTextColor.GRAY))
                .append(Component.text(": ", NamedTextColor.DARK_GRAY))
                .append(joinComponents(withoutSquad.map { Component.text(it.username, NamedTextColor.YELLOW) }))
        }

        return header
            .append(squadsBlock)
            .append(footer)
    }

    private fun buildSingleSquadComponent(
        lobbyByUuid: Map<UUID, Player>,
        squadResponse: SquadByUsersResponse,
    ): Component {
        val onlineUsers = squadResponse.matchedUsers
            .mapNotNull { user ->
                val uuid = runCatching { UUID.fromString(user.id) }.getOrNull() ?: return@mapNotNull null
                val player = lobbyByUuid[uuid]
                SquadMemberLine(
                    username = player?.username ?: user.username,
                    isLeader = squadResponse.squad.leaderUserId == user.id,
                )
            }
            .sortedBy { it.username.lowercase() }

        val offlineCount = (squadResponse.squad.memberCount - onlineUsers.size).coerceAtLeast(0)
        val title = Component.text("\u25A0 ", NamedTextColor.DARK_AQUA)
            .append(Component.text(squadResponse.squad.name, NamedTextColor.AQUA))
            .append(Component.text(" ", NamedTextColor.GRAY))
            .append(Component.text("${onlineUsers.size}/${squadResponse.squad.memberCount}", NamedTextColor.GREEN))
            .append(Component.text(" ", NamedTextColor.GRAY))
            .append(Component.translatable("messages.squad.online.short").color(NamedTextColor.GRAY))
            .append(Component.newline())

        var onlineLine = Component.text("")
        for (member in onlineUsers) {
            onlineLine = onlineLine
                .append(Component.text(" "))
                .append(Component.text(member.username, NamedTextColor.GREEN))
            if (member.isLeader) onlineLine = onlineLine.append(Component.text("*", NamedTextColor.WHITE))
            onlineLine = onlineLine.append(Component.newline())
        }

        var offlineLine = Component.text("")
        if (offlineCount > 0) {
            offlineLine = offlineLine
                .append(
                    Component.translatable(
                        "messages.squad.admin.offline-count",
                        Component.text(offlineCount),
                    ).color(NamedTextColor.GRAY),
                )
                .append(Component.newline())
        }

        return title.append(onlineLine).append(offlineLine)
    }

    private fun joinComponents(parts: List<Component>): Component {
        if (parts.isEmpty()) return Component.empty()
        return parts.drop(1).fold(parts.first()) { acc, part ->
            acc.append(Component.text(", ", NamedTextColor.DARK_GRAY)).append(part)
        }
    }

    private data class SquadMemberLine(
        val username: String,
        val isLeader: Boolean,
    )
}
