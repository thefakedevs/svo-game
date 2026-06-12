package ru.lavafrai.svogame.gameMod.commands

import com.mojang.brigadier.CommandDispatcher
import com.mojang.brigadier.context.CommandContext
import net.minecraft.commands.CommandSourceStack
import net.minecraft.commands.Commands
import net.minecraft.network.chat.Component
import net.minecraft.server.level.ServerPlayer
import ru.lavafrai.svogame.gameMod.SvoGameMod
import ru.lavafrai.svogame.gameMod.moderate.ModeratorManager

object ModerateCommand {
    fun register(dispatcher: CommandDispatcher<CommandSourceStack>) {
        dispatcher.register(
            Commands.literal("moderate")
                .requires { source -> source.hasPermission(4) }
                .executes { context -> toggleModerate(context) }
        )
    }

    private fun toggleModerate(context: CommandContext<CommandSourceStack>): Int {
        val source = context.source
        if (!SvoGameMod.isRuntimeEnabled()) {
            source.sendFailure(Component.literal("SVO game runtime is disabled"))
            return 0
        }

        val player = source.player
        if (player == null) {
            source.sendFailure(Component.literal("§cЭту команду может использовать только игрок"))
            return 0
        }

        return if (ModeratorManager.isModerating(player)) {
            disableModerateForPlayer(player, source)
        } else {
            enableModerateForPlayer(player, source)
        }
    }

    private fun enableModerateForPlayer(player: ServerPlayer, source: CommandSourceStack): Int {
        ModeratorManager.enableModeration(player)
        source.sendSuccess(
            { Component.literal("§aРежим модерации включён. Теперь вы видите всех игроков со свечением.") },
            false
        )
        return 1
    }

    private fun disableModerateForPlayer(player: ServerPlayer, source: CommandSourceStack): Int {
        ModeratorManager.disableModeration(player)
        source.sendSuccess(
            { Component.literal("§cРежим модерации выключен.") },
            false
        )
        return 1
    }
}
