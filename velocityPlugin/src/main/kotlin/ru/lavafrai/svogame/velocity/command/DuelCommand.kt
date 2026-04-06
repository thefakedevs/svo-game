package ru.lavafrai.svogame.velocity.command

import com.mojang.brigadier.Command
import com.mojang.brigadier.arguments.StringArgumentType
import com.velocitypowered.api.command.BrigadierCommand
import com.velocitypowered.api.proxy.Player
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.NamedTextColor
import ru.lavafrai.svogame.velocity.SvoVelocityPlugin
import ru.lavafrai.svogame.velocity.command.suggestion.DuelTargetSuggestionProvider
import ru.lavafrai.svogame.velocity.duel.DuelManager

/**
 * `/duel <ник>` — вызвать игрока на дуэль (сообщения в чате).
 * `/duel accept` / `/duel deny` — ответ; `/duel cancel` — отменить свой вызов или [BrigadierCommand.FORWARD] на бекенд.
 * Подсказки: cancel, accept, deny в начале списка, затем онлайн-ники.
 */
object DuelCommand {
    fun register(plugin: SvoVelocityPlugin, duelManager: DuelManager) {
        val suggestions = DuelTargetSuggestionProvider(plugin.server)
        val root = BrigadierCommand.literalArgumentBuilder("duel")
            .requires { it is Player }
            .then(
                BrigadierCommand.requiredArgumentBuilder("player", StringArgumentType.string())
                    .suggests(suggestions)
                    .executes {
                        val player = it.source as Player
                        val raw = StringArgumentType.getString(it, "player")
                        when (raw.lowercase()) {
                            "accept" -> {
                                plugin.pluginScope.launch {
                                    duelManager.acceptChallenge(player)
                                }
                                Command.SINGLE_SUCCESS
                            }
                            "deny" -> {
                                plugin.pluginScope.launch {
                                    duelManager.denyChallenge(player)
                                }
                                Command.SINGLE_SUCCESS
                            }
                            "cancel" -> {
                                val cancelled = runBlocking {
                                    duelManager.cancelOutgoingChallenge(player)
                                }
                                if (cancelled) Command.SINGLE_SUCCESS else BrigadierCommand.FORWARD
                            }
                            else -> {
                                plugin.pluginScope.launch {
                                    duelManager.challengePlayer(player, raw)
                                }
                                Command.SINGLE_SUCCESS
                            }
                        }
                    },
            )
            .executes {
                val src = it.source as Player
                src.sendMessage(
                    Component.translatable("messages.duel.challenge.usage").color(NamedTextColor.GRAY),
                )
                Command.SINGLE_SUCCESS
            }
            .build()
        val cmd = BrigadierCommand(root)
        val meta = plugin.server.commandManager.metaBuilder("duel").build()
        plugin.server.commandManager.register(meta, cmd)
    }
}
