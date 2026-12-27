package ru.lavafrai.svogame.velocity.command.sub

import com.mojang.brigadier.Command
import com.mojang.brigadier.builder.LiteralArgumentBuilder
import com.velocitypowered.api.command.BrigadierCommand
import com.velocitypowered.api.command.CommandSource
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.NamedTextColor
import ru.lavafrai.svogame.shared.models.game.status.SvoGameStatus
import ru.lavafrai.svogame.shared.models.match.GameModeIds
import ru.lavafrai.svogame.velocity.Permission
import ru.lavafrai.svogame.velocity.SvoVelocityPlugin
import ru.lavafrai.svogame.velocity.command.api.Subcommand
import ru.lavafrai.svogame.velocity.hasAnyPermission

class CancelSubcommand : Subcommand {
    override fun getNode(plugin: SvoVelocityPlugin): LiteralArgumentBuilder<CommandSource> {
        return BrigadierCommand.literalArgumentBuilder("cancel")
            .requires { s -> s.hasAnyPermission(Permission.ADMIN) }
            .executes {
                if (plugin.isIdle()) {
                    val msg = Component.translatable("messages.cancel-game.nothing").color(NamedTextColor.RED)
                    it.source.sendMessage(msg)
                    return@executes 0
                }

                val trigger = (plugin.getStatus() as? SvoGameStatus.InGame)?.ongoingGame?.modeId == GameModeIds.TRIGGER
                val cancelled = plugin.cancelGame(it.source)
                if (trigger && cancelled) return@executes Command.SINGLE_SUCCESS
                if (cancelled) {
                    val msg = Component.translatable("messages.cancel-game.done").color(NamedTextColor.GREEN)
                    it.source.sendMessage(msg)
                    Command.SINGLE_SUCCESS
                } else 0
            }
    }
}
