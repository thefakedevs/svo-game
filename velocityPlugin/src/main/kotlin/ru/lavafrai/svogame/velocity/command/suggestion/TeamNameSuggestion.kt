package ru.lavafrai.svogame.velocity.command.suggestion

import com.mojang.brigadier.context.CommandContext
import com.mojang.brigadier.suggestion.SuggestionProvider
import com.mojang.brigadier.suggestion.Suggestions
import com.mojang.brigadier.suggestion.SuggestionsBuilder
import com.velocitypowered.api.command.CommandSource
import ru.lavafrai.svogame.velocity.Permission
import ru.lavafrai.svogame.velocity.Permission.TRUSTED_PLAYER
import ru.lavafrai.svogame.velocity.hasAnyPermission
import java.util.concurrent.CompletableFuture

class TeamNameSuggestion: SuggestionProvider<CommandSource> {
    override fun getSuggestions(
        context: CommandContext<CommandSource?>?,
        builder: SuggestionsBuilder?
    ): CompletableFuture<Suggestions?>? {
        val teamNames = mutableListOf("attack", "defense")

        //if player have admin permission, suggest all teams, otherwise suggest only playable teams
        if (context?.source?.hasAnyPermission(Permission.ADMIN) ?: false) {
            teamNames.add("spectators")
        }
        teamNames.forEach { name ->
            if (name.startsWith(builder!!.remainingLowerCase)) {
                builder.suggest(name)
            }
        }
        return builder!!.buildFuture()
    }
}