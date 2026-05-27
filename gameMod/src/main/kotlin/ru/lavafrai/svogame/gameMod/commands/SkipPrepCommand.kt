package ru.lavafrai.svogame.gameMod.commands

import com.mojang.brigadier.CommandDispatcher
import com.mojang.brigadier.context.CommandContext
import net.minecraft.commands.CommandSourceStack
import net.minecraft.commands.Commands
import net.minecraft.network.chat.Component
import ru.lavafrai.svogame.gameMod.data.GamePhase
import ru.lavafrai.svogame.gameMod.data.GameServerState
import ru.lavafrai.svogame.gameMod.server.GameController

class SkipPrepCommand {
    companion object {
        fun register(dispatcher: CommandDispatcher<CommandSourceStack>) {
            dispatcher.register(
                Commands.literal("svoctf")
                    .requires { source -> source.hasPermission(2) } // Op level 2
                    .then(
                        Commands.literal("skipprep")
                            .executes { context -> skipPrep(context) }
                    )
            )
        }

        private fun skipPrep(context: CommandContext<CommandSourceStack>): Int {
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

            if (state.phase != GamePhase.Preparation) {
                source.sendFailure(Component.literal("§cФаза подготовки уже завершена"))
                return 0
            }

            // Пропускаем подготовку, переходя в Game фазу
            gameController.beginGameOrTechnicalDefeat(state.game)
            source.sendSuccess(
                { Component.literal("§aФаза подготовки пропущена, игра началась") },
                true // broadcast to all ops
            )
            return 1
        }
    }
}

