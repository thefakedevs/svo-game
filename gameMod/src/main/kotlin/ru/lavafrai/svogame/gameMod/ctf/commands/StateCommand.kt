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
import kotlinx.datetime.Instant

class StateCommand {
    companion object {
        fun register(dispatcher: CommandDispatcher<CommandSourceStack>, matchController: CtfGameAccess) {
            dispatcher.register(
                Commands.literal("svoctf")
                    .requires { source -> source.hasPermission(2) }
                    .then(
                        Commands.literal("state")
                            .executes { context -> showState(context, matchController) }
                    )
            )
        }

        private fun showState(context: CommandContext<CommandSourceStack>, matchController: CtfGameAccess): Int {
            val source = context.source

            if (!matchController.isCtfActive()) {
                source.sendSuccess(
                    { Component.literal("CTF mode is not active") },
                    false
                )
                return 1
            }

            val state = matchController.state

            // Header
            source.sendSuccess(
                { Component.literal("§6§l=== Состояние игры ===") },
                false
            )

            when (state) {
                is GameServerState.Idle -> {
                    source.sendSuccess(
                        { Component.literal("§eСтатус: §aБез активной игры (Idle)") },
                        false
                    )
                }
                is GameServerState.AwaitingWipe -> {
                    source.sendSuccess(
                        { Component.literal("§eСтатус: §aОжидание вайпа") },
                        false
                    )
                    source.sendSuccess(
                        { Component.literal("§eКарта: §f${state.map}") },
                        false
                    )
                }
                is GameServerState.EditingMap -> {
                    source.sendSuccess(
                        { Component.literal("§eСтатус: §aРедактирование карты (${state.modeId.value})") },
                        false
                    )
                    source.sendSuccess(
                        { Component.literal("§eКарта: §f${state.map.id}") },
                        false
                    )
                    source.sendSuccess(
                        { Component.literal("§eEdit session: §f${state.editSessionId}") },
                        false
                    )
                }
                is GameServerState.InGame -> {
                    val game = state.game
                    val ctf = state.ctfState

                    source.sendSuccess(
                        { Component.literal("§eСтатус: §aИгра идет") },
                        false
                    )

                    source.sendSuccess(
                        { Component.literal("§eФаза: §f${ctf?.phase?.let(::getPhaseDisplayName) ?: "-"}") },
                        false
                    )

                    source.sendSuccess(
                        { Component.literal("§eКарта: §f${game.mapInfo.mapId}") },
                        false
                    )

                    source.sendSuccess(
                        { Component.literal("§eID игры: §f${game.gameId}") },
                        false
                    )

                    // Time information
                    val now = Instant.fromEpochMilliseconds(System.currentTimeMillis())
                    val startTime = game.startTime
                    val prepEndTime = game.expectedPreparationsEnd
                    val gameEndTime = game.expectedEnd

                    source.sendSuccess(
                        { Component.literal("§eВремя начала: §f${formatTime(startTime)}") },
                        false
                    )

                    if (ctf?.phase == GamePhase.Preparation) {
                        val remainingMs = (prepEndTime.toEpochMilliseconds() - now.toEpochMilliseconds())
                        val remainingSeconds = remainingMs / 1000
                        source.sendSuccess(
                            { Component.literal("§eОставшееся время подготовки: §f${remainingSeconds}s") },
                            false
                        )
                    } else {
                        val remainingMs = (gameEndTime.toEpochMilliseconds() - now.toEpochMilliseconds())
                        val remainingSeconds = remainingMs / 1000
                        source.sendSuccess(
                            { Component.literal("§eОставшееся время игры: §f${remainingSeconds}s") },
                            false
                        )
                    }

                    // Overtime information
                    ctf?.overtimeStartTime?.let { overtimeStartTime ->
                        source.sendSuccess(
                            { Component.literal("§eОвертайм начался: §f${formatTime(overtimeStartTime)}") },
                            false
                        )
                    }

                    // Flag information
                    ctf?.flagDroppedTime?.let { flagDroppedTime ->
                        source.sendSuccess(
                            { Component.literal("§eФлаг упал: §f${formatTime(flagDroppedTime)}") },
                            false
                        )
                    }

                    ctf?.defenseFlagStand?.let { coords ->
                        source.sendSuccess(
                            { Component.literal("§eПозиция флага: §f${coords.x.toInt()}, ${coords.y.toInt()}, ${coords.z.toInt()}") },
                            false
                        )
                    }

                    // Team information
                    source.sendSuccess(
                        { Component.literal("§6--- Команды ---") },
                        false
                    )

                    source.sendSuccess(
                        { Component.literal("§cАтака: §f${game.attackTeam.size} игроков") },
                        false
                    )

                    source.sendSuccess(
                        { Component.literal("§9Оборона: §f${game.defenseTeam.size} игроков") },
                        false
                    )

                    source.sendSuccess(
                        { Component.literal("§7Зрители: §f${game.spectatorTeam.size} игроков") },
                        false
                    )

                    source.sendSuccess(
                        { Component.literal("§eВсего игроков: §f${game.players.size}") },
                        false
                    )
                }
            }

            source.sendSuccess(
                { Component.literal("§6§l========================") },
                false
            )

            return 1
        }

        private fun getPhaseDisplayName(phase: GamePhase): String {
            return when (phase) {
                GamePhase.Preparation -> "§eПодготовка"
                GamePhase.Game -> "§aИгра"
                GamePhase.Overtime -> "§cОвертайм"
            }
        }

        private fun formatTime(instant: Instant): String {
            val millis = instant.toEpochMilliseconds()
            val localTimeStr = java.time.Instant.ofEpochMilli(millis)
                .atZone(java.time.ZoneId.systemDefault())
                .toLocalTime()
                .format(java.time.format.DateTimeFormatter.ofPattern("HH:mm:ss"))
            return localTimeStr
        }
    }
}

