package ru.lavafrai.svogame.gameMod.common.commands

import com.mojang.brigadier.CommandDispatcher
import net.minecraft.commands.arguments.EntityArgument
import net.minecraft.commands.CommandSourceStack
import net.minecraft.commands.Commands
import net.minecraft.network.chat.Component
import net.minecraft.server.level.ServerPlayer
import ru.lavafrai.svogame.gameMod.common.moderate.ModeratorManager
import java.util.UUID

class ModerateCommand(
    private val allowed: Set<UUID>,
    private val runtimeEnabled: () -> Boolean,
) {
    private fun permitted(player: ServerPlayer): Boolean = player.uuid in allowed

    fun register(dispatcher: CommandDispatcher<CommandSourceStack>) {
        dispatcher.register(
            Commands.literal("moderate")
                .requires { source -> source.source === source.server || source.player?.let(::permitted) == true }
                .executes { toggleModerate(it.source, it.source.player) }
                .then(Commands.argument("player", EntityArgument.player())
                    .requires { it.source === it.server }
                    .executes { toggleModerate(it.source, EntityArgument.getPlayer(it, "player")) })
        )
    }

    private fun toggleModerate(source: CommandSourceStack, player: ServerPlayer?): Int {
        if (!runtimeEnabled()) {
            source.sendFailure(Component.literal("SVO game runtime is disabled"))
            return 0
        }

        if (player == null) {
            source.sendFailure(Component.literal("Использование из консоли: moderate <игрок>"))
            return 0
        }
        if (!permitted(player)) {
            source.sendFailure(Component.literal("Этому игроку режим модерации недоступен."))
            return 0
        }

        val enabled = !ModeratorManager.isModerating(player)
        ModeratorManager.setModerating(player, enabled)
        val status = if (enabled) "включён" else "выключен"
        player.sendSystemMessage(Component.literal("Режим модерации $status."))
        if (source.player == null) {
            source.sendSuccess({ Component.literal("Режим модерации $status для ${player.scoreboardName}") }, false)
        }
        return 1
    }
}
