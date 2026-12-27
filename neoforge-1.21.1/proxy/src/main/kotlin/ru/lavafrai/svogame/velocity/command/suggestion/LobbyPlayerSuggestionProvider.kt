package ru.lavafrai.svogame.velocity.command.suggestion

import com.mojang.brigadier.context.CommandContext
import com.mojang.brigadier.suggestion.SuggestionProvider
import com.mojang.brigadier.suggestion.Suggestions
import com.mojang.brigadier.suggestion.SuggestionsBuilder
import com.velocitypowered.api.command.CommandSource
import ru.lavafrai.svogame.velocity.SvoVelocityPlugin
import java.util.concurrent.CompletableFuture

class LobbyPlayerSuggestionProvider(
    val plugin: SvoVelocityPlugin,
): SuggestionProvider<CommandSource> {
    override fun getSuggestions(
        context: CommandContext<CommandSource>,
        builder: SuggestionsBuilder
    ): CompletableFuture<Suggestions> {
        val candidates = if (plugin.triggerLobby.roster() != null) plugin.server.allPlayers
            else plugin.lobbyServer.playersConnected
        val players = candidates
            .mapNotNull { player -> player.username }
            .filter { name -> name.startsWith(builder.remaining ?: "", ignoreCase = true) }
            .sorted()
        players.forEach { name -> builder.suggest(name) }
        return builder.buildFuture()
    }
}
