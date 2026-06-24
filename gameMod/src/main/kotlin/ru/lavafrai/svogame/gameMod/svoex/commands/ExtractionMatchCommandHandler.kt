package ru.lavafrai.svogame.gameMod.svoex.commands

import com.mojang.brigadier.builder.LiteralArgumentBuilder
import net.minecraft.commands.CommandSourceStack
import net.minecraft.commands.Commands
import net.minecraft.network.chat.Component
import ru.lavafrai.svogame.gameMod.shared.data.GameServerState
import ru.lavafrai.svogame.gameMod.svoex.api.SvoexGameAccess
import ru.lavafrai.svogame.gameMod.svoex.model.extractionState

class ExtractionMatchCommandHandler(private val controller: SvoexGameAccess) {
    fun node(): LiteralArgumentBuilder<CommandSourceStack> = Commands.literal("match")
        .then(Commands.literal("state").executes { state(it.source) })
        .then(Commands.literal("squads").executes { squads(it.source) })
        .then(Commands.literal("score").executes { score(it.source) })
        .then(Commands.literal("force-finish").executes { finish(it.source) })

    private fun current(source: CommandSourceStack): GameServerState.InGame? {
        val match = controller.state as? GameServerState.InGame
        if (match?.extractionState == null) source.sendFailure(Component.literal("[SVOEX] Active extraction match is required"))
        return match?.takeIf { it.extractionState != null }
    }
    private fun state(source: CommandSourceStack): Int {
        val match = current(source) ?: return 0; val extraction = match.extractionState!!
        source.sendSuccess({ Component.literal("[SVOEX] match=" + match.game.gameId + " phase=" + extraction.phase + " squads=" + extraction.roster.sides.size + " players=" + match.game.players.size) }, false); return 1
    }
    private fun squads(source: CommandSourceStack): Int {
        val extraction = current(source)?.extractionState ?: return 0
        extraction.roster.sides.forEach { side -> source.sendSuccess({ Component.literal("[SVOEX] squad=" + (side.squadId ?: side.id) + " players=" + side.players.size) }, false) }; return 1
    }
    private fun score(source: CommandSourceStack): Int {
        val score = current(source)?.extractionState?.score ?: return 0
        source.sendSuccess({ Component.literal("[SVOEX] score=" + score.entries.sortedBy { it.key }.joinToString()) }, false); return 1
    }
    private fun finish(source: CommandSourceStack): Int {
        val match = current(source) ?: return 0; controller.finishGame(null)
        source.sendSuccess({ Component.literal("[SVOEX] force-finish requested match=" + match.game.gameId) }, true); return 1
    }
}
