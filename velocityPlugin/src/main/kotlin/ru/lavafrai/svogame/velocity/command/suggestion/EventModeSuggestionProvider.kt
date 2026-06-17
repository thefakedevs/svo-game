package ru.lavafrai.svogame.velocity.command.suggestion

import com.mojang.brigadier.context.CommandContext
import com.mojang.brigadier.suggestion.SuggestionProvider
import com.mojang.brigadier.suggestion.Suggestions
import com.mojang.brigadier.suggestion.SuggestionsBuilder
import com.velocitypowered.api.command.CommandSource
import ru.lavafrai.svogame.velocity.catalog.EventServerCatalog
import java.util.concurrent.CompletableFuture

class EventModeSuggestionProvider(
    private val catalog: EventServerCatalog,
) : SuggestionProvider<CommandSource> {
    override fun getSuggestions(
        context: CommandContext<CommandSource>,
        builder: SuggestionsBuilder
    ): CompletableFuture<Suggestions> {
        catalog.modeIds()
            .filter { it.startsWith(builder.remaining, ignoreCase = true) }
            .forEach(builder::suggest)
        return builder.buildFuture()
    }
}
