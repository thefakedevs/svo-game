package ru.lavafrai.svogame.gameMod.ctf.commands

import com.mojang.brigadier.CommandDispatcher
import com.mojang.brigadier.context.CommandContext
import net.minecraft.commands.CommandSourceStack
import net.minecraft.commands.Commands
import net.minecraft.network.chat.Component
import ru.lavafrai.svogame.gameMod.ctf.model.GamePhase
import ru.lavafrai.svogame.gameMod.ctf.model.ctfState
import ru.lavafrai.svogame.gameMod.ctf.model.*
import ru.lavafrai.svogame.gameMod.shared.data.GameServerState
import ru.lavafrai.svogame.gameMod.ctf.api.CtfGameAccess

class SkipPrepCommand {
    companion object {
        fun register(dispatcher: CommandDispatcher<CommandSourceStack>, matchController: CtfGameAccess) {
            dispatcher.register(
                Commands.literal("svoctf")
                    .requires { source -> source.hasPermission(2) } // Op level 2
                    .then(
                        Commands.literal("skipprep")
                            .executes { context -> skipPrep(context, matchController) }
                    )
            )
        }

        private fun skipPrep(context: CommandContext<CommandSourceStack>, matchController: CtfGameAccess): Int {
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

            if (state.phase != GamePhase.Preparation) {
                source.sendFailure(Component.literal("§cФаза подготовки уже завершена"))
                return 0
            }

            // Пропускаем подготовку, переходя в Game фазу
            matchController.beginGameOrTechnicalDefeat(state.game)
            source.sendSuccess(
                { Component.literal("§aФаза подготовки пропущена, игра началась") },
                true // broadcast to all ops
            )
            return 1
        }
    }
}

