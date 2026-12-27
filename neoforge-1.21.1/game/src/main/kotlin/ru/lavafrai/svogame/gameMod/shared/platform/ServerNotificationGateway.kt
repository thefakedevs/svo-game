package ru.lavafrai.svogame.gameMod.shared.platform

import com.mojang.logging.LogUtils
import kotlinx.datetime.Instant
import net.minecraft.network.chat.Component
import net.minecraft.network.protocol.game.ClientboundSetSubtitleTextPacket
import net.minecraft.network.protocol.game.ClientboundSetTitleTextPacket
import net.minecraft.network.protocol.game.ClientboundSetTitlesAnimationPacket
import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerPlayer
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/** Minecraft title and chat packet gateway shared by all modes. */
class ServerNotificationGateway(
    private val server: MinecraftServer,
) {
    private val logger = LogUtils.getLogger()

    fun showTitle(
        title: Component,
        subtitle: Component? = null,
        duration: Duration = 3.seconds,
    ) {
        val players: List<ServerPlayer> = server.playerList.players
        val totalTicks = (duration.inWholeMilliseconds / 50).toInt().coerceAtLeast(1)
        val fadeIn = 10
        val fadeOut = 10
        val stay = (totalTicks - fadeIn - fadeOut).coerceAtLeast(1)
        logger.info("[ServerNotificationGateway] title=${title.string} recipients=${players.size}")
        players.forEach { player ->
            player.connection.send(ClientboundSetTitlesAnimationPacket(fadeIn, stay, fadeOut))
            subtitle?.let { player.connection.send(ClientboundSetSubtitleTextPacket(it)) }
            player.connection.send(ClientboundSetTitleTextPacket(title))
        }
    }

    fun broadcastChat(message: Component) {
        server.playerList.players.forEach { it.sendSystemMessage(message) }
    }

    fun sendGenericMessage(message: String) = broadcastChat(Component.literal(message))

    fun sendTranslatableMessage(key: String, vararg args: Any) {
        broadcastChat(Component.translatable(key, *args))
    }

    fun formatServerLocalTime(instant: Instant): String =
        java.time.Instant.ofEpochMilli(instant.toEpochMilliseconds())
            .atZone(java.time.ZoneId.systemDefault())
            .toLocalTime()
            .format(java.time.format.DateTimeFormatter.ofPattern("HH:mm:ss"))
}
