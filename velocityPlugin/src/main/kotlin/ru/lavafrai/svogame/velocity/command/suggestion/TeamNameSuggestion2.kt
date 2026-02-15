package ru.lavafrai.svogame.velocity.command.suggestion

import com.mojang.brigadier.context.CommandContext
import com.mojang.brigadier.suggestion.SuggestionProvider
import com.mojang.brigadier.suggestion.Suggestions
import com.mojang.brigadier.suggestion.SuggestionsBuilder
import com.velocitypowered.api.command.CommandSource
import java.util.concurrent.CompletableFuture

class TeamNameSuggestion2: SuggestionProvider<CommandSource> {
    override fun getSuggestions(
        context: CommandContext<CommandSource?>?,
        builder: SuggestionsBuilder?
    ): CompletableFuture<Suggestions?>? {
        val teamNames = listOf("attack", "defense")
        teamNames.forEach { name ->
            if (name.startsWith(builder!!.remainingLowerCase)) {
                builder.suggest(name)
            }
        }
        return builder!!.buildFuture()
    }
}