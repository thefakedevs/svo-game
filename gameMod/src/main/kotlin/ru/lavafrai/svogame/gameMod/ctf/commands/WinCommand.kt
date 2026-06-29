package ru.lavafrai.svogame.gameMod.ctf.commands

import com.mojang.brigadier.CommandDispatcher
import com.mojang.brigadier.context.CommandContext
import net.minecraft.commands.CommandSourceStack
import net.minecraft.commands.Commands
import net.minecraft.network.chat.Component
import ru.lavafrai.svogame.gameMod.shared.data.GameServerState
import ru.lavafrai.svogame.gameMod.ctf.api.CtfGameAccess
import ru.lavafrai.svogame.shared.models.SvoTeam

class WinCommand {
    companion object {
        fun register(dispatcher: CommandDispatcher<CommandSourceStack>, matchController: CtfGameAccess) {
            dispatcher.register(
                Commands.literal("svoctf")
                    .requires { source -> source.hasPermission(2) }
                    .then(
                        Commands.literal("win")
                            .then(
                                Commands.literal("attack")
                                    .executes { context -> win(context, SvoTeam.Attack, matchController) }
                            )
                            .then(
                                Commands.literal("defense")
                                    .executes { context -> win(context, SvoTeam.Defense, matchController) }
                            )
                    )
            )
        }

        private fun win(context: CommandContext<CommandSourceStack>, team: SvoTeam, matchController: CtfGameAccess): Int {
            val source = context.source

            if (!matchController.isCtfActive()) {
                source.sendFailure(Component.literal("CTF mode is not active"))
                return 0
            }

            val state = matchController.state
            if (state !is GameServerState.InGame) {
                source.sendFailure(Component.literal("§cИгра не запущена"))
                return 0
            }

            // Завершаем игру с победой указанной команды
            matchController.finishGame(team)
            source.sendSuccess(
                { Component.literal("§a${team.name} побеждает!") },
                true // broadcast to all ops
            )
            return 1
        }
    }
}

