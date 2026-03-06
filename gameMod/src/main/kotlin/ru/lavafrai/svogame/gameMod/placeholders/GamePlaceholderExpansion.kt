package ru.lavafrai.svogame.gameMod.placeholders

import com.mojang.logging.LogUtils
import io.github.miniplaceholders.api.Expansion
import net.kyori.adventure.audience.Audience
import net.kyori.adventure.text.minimessage.Context
import net.kyori.adventure.text.minimessage.tag.Tag
import net.kyori.adventure.text.minimessage.tag.resolver.ArgumentQueue
import net.minecraft.server.level.ServerPlayer
import ru.lavafrai.svogame.gameMod.server.GameController
import ru.lavafrai.svogame.shared.models.SvoTeam

/**
 * Expansion для MiniPlaceholders, возвращающая префикс команды игрока.
 * Placeholder: <svo:command_prefix>
 */
class GamePlaceholderExpansion {
    private val logger = LogUtils.getLogger()

    fun register() {
        try {
            val expansion = Expansion.builder("svo")
                .audiencePlaceholder("command_prefix") { audience: Audience, _: ArgumentQueue, _: Context ->
                    resolveCommandPrefix(audience)
                }
                .build()

            expansion.register()
            logger.info("MiniPlaceholders expansion 'svo' with placeholder 'command_prefix' registered")
        } catch (e: Exception) {
            logger.error("Failed to register MiniPlaceholders expansion", e)
        }
    }

    private fun resolveCommandPrefix(audience: Audience?): Tag {
        return try {
            val controller = GameController.getInstance() ?: return Tag.preProcessParsed("<white>")

            // Пытаемся получить ServerPlayer из Audience
            val serverPlayer = audience as? ServerPlayer
                ?: return Tag.preProcessParsed("<white>")

            // Получаем команду игрока через TeamManager
            val team = controller.teams.getPlayerTeam(serverPlayer)

            val colorCode = when (team) {
                SvoTeam.Attack -> "<red>"
                SvoTeam.Defense -> "<blue>"
                SvoTeam.Spectators -> "<gray>"
                null -> "<white>"
            }

            Tag.preProcessParsed(colorCode)
        } catch (e: Exception) {
            logger.error("Error while resolving command prefix placeholder", e)
            Tag.preProcessParsed("<white>")
        }
    }
}

