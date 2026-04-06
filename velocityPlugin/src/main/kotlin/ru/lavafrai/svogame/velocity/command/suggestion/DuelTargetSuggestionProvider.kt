package ru.lavafrai.svogame.velocity.command.suggestion

import com.mojang.brigadier.context.CommandContext
import com.mojang.brigadier.suggestion.SuggestionProvider
import com.mojang.brigadier.suggestion.Suggestions
import com.mojang.brigadier.suggestion.SuggestionsBuilder
import com.velocitypowered.api.command.CommandSource
import com.velocitypowered.api.proxy.Player
import com.velocitypowered.api.proxy.ProxyServer
import java.util.concurrent.CompletableFuture

/**
 * Подсказки для `/duel <…>`: сначала cancel / accept / deny, затем онлайн-ники (кроме отправителя).
 */
class DuelTargetSuggestionProvider(
    private val server: ProxyServer,
) : SuggestionProvider<CommandSource> {
    override fun getSuggestions(
        context: CommandContext<CommandSource>,
        builder: SuggestionsBuilder,
    ): CompletableFuture<Suggestions> {
        val remaining = builder.remaining
        val prefix = remaining.lowercase()
        val self = (context.source as? Player)?.username?.lowercase().orEmpty()

        val subcommands = listOf("cancel", "accept", "deny")
        for (cmd in subcommands) {
            if (cmd.startsWith(prefix)) {
                builder.suggest(cmd)
            }
        }

        val names = server.allPlayers
            .asSequence()
            .map { it.username }
            .filter { it.lowercase() != self }
            .filter { it.lowercase().startsWith(prefix) }
            .sortedBy { it.lowercase() }
            .toList()
        for (name in names) {
            builder.suggest(name)
        }

        return builder.buildFuture()
    }
}
