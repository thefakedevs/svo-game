package ru.lavafrai.svogame.gameMod.commands

import com.mojang.brigadier.CommandDispatcher
import com.mojang.brigadier.context.CommandContext
import net.minecraft.commands.CommandSourceStack
import net.minecraft.commands.Commands
import net.minecraft.network.chat.Component
import ru.lavafrai.svogame.gameMod.data.GameServerState
import ru.lavafrai.svogame.gameMod.server.GameController
import ru.lavafrai.svogame.shared.models.SvoTeam

class WinCommand {
    companion object {
        fun register(dispatcher: CommandDispatcher<CommandSourceStack>) {
            dispatcher.register(
                Commands.literal("svoctf")
                    .requires { source -> source.hasPermission(2) }
                    .then(
                        Commands.literal("win")
                            .then(
                                Commands.literal("attack")
                                    .executes { context -> win(context, SvoTeam.Attack) }
                            )
                            .then(
                                Commands.literal("defense")
                                    .executes { context -> win(context, SvoTeam.Defense) }
                            )
                    )
            )
        }

        private fun win(context: CommandContext<CommandSourceStack>, team: SvoTeam): Int {
            val source = context.source

            val gameController = GameController.getInstance()
            if (gameController == null) {
                source.sendFailure(Component.literal("§cGameController не инициализирован"))
                return 0
            }

            if (!gameController.isCtfActive()) {
                source.sendFailure(Component.literal("CTF mode is not active"))
                return 0
            }

            val state = gameController.state
            if (state !is GameServerState.InGame) {
                source.sendFailure(Component.literal("§cИгра не запущена"))
                return 0
            }

            // Завершаем игру с победой указанной команды
            gameController.finishGame(team)
            source.sendSuccess(
                { Component.literal("§a${team.name} побеждает!") },
                true // broadcast to all ops
            )
            return 1
        }
    }
}

