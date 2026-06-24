package ru.lavafrai.svogame.gameMod.svoex.usecases

import net.minecraft.network.chat.Component
import net.minecraft.network.protocol.game.ClientboundSetSubtitleTextPacket
import net.minecraft.network.protocol.game.ClientboundSetTitleTextPacket
import net.minecraft.network.protocol.game.ClientboundSetTitlesAnimationPacket
import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerPlayer
import org.slf4j.Logger
import ru.lavafrai.svogame.gameMod.svoex.model.ExtractionMatchState

/** SVOEX squad-facing Minecraft presentation: chat messages and title packets. */
class SvoexSquadNotifierUseCase(
    private val server: MinecraftServer,
    private val logger: Logger,
) {
    fun notify(
        squadId: String,
        extraction: ExtractionMatchState,
        chat: String,
        title: String? = null,
        subtitle: String? = null,
    ) {
        val players = onlinePlayers(squadId, extraction)
        players.forEach { player ->
            player.sendSystemMessage(Component.literal(chat))
            if (title != null) {
                sendTitle(
                    player,
                    Component.literal("[SVOEX] $title"),
                    subtitle?.let { Component.literal(it) },
                )
            }
        }
        logger.info("[SVOEX] Squad notification squad=$squadId players=${players.size} title=${title ?: "-"} chat=$chat")
    }

    fun onlinePlayers(squadId: String, extraction: ExtractionMatchState): List<ServerPlayer> {
        return extraction.roster.sides
            .firstOrNull { side -> (side.squadId ?: side.id) == squadId }
            ?.players
            ?.mapNotNull { player -> server.playerList.getPlayer(player.uuid) }
            ?: emptyList()
    }

    private fun sendTitle(player: ServerPlayer, title: Component, subtitle: Component? = null) {
        player.connection.send(ClientboundSetTitlesAnimationPacket(10, 50, 10))
        subtitle?.let { player.connection.send(ClientboundSetSubtitleTextPacket(it)) }
        player.connection.send(ClientboundSetTitleTextPacket(title))
    }
}
