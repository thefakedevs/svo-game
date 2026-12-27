package ru.lavafrai.svogame.velocity.command.suggestion

import com.mojang.brigadier.context.CommandContext
import com.mojang.brigadier.suggestion.SuggestionProvider
import com.mojang.brigadier.suggestion.Suggestions
import com.mojang.brigadier.suggestion.SuggestionsBuilder
import com.velocitypowered.api.command.CommandSource
import ru.lavafrai.svogame.velocity.Permission
import ru.lavafrai.svogame.velocity.hasAnyPermission
import java.util.concurrent.CompletableFuture

class TeamNameSuggestion(private val plugin: ru.lavafrai.svogame.velocity.SvoVelocityPlugin): SuggestionProvider<CommandSource> {
    override fun getSuggestions(
        context: CommandContext<CommandSource?>?,
        builder: SuggestionsBuilder?
    ): CompletableFuture<Suggestions?>? {
        val trigger = plugin.triggerLobby.roster()
        val teamNames = trigger?.sides?.map { it.id }?.toMutableList()
            ?: mutableListOf("attack", "defense")

        val canManage = if (trigger != null) Permission.TEAM_MANAGE else Permission.ADMIN
        if (context?.source?.hasAnyPermission(canManage) == true) {
            teamNames.add("spectators")
            if (trigger != null) teamNames.add("auto")
        }
        teamNames.forEach { name ->
            if (name.startsWith(builder!!.remainingLowerCase)) {
                builder.suggest(name)
            }
        }
        return builder!!.buildFuture()
    }
}
