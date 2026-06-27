package ru.lavafrai.svogame.gameMod.svoex.usecases

import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerPlayer
import org.slf4j.Logger
import ru.lavafrai.svogame.gameMod.svoex.model.ExtractionMatchState

/** Resolves SVOEX channel participants and performs the channel-local revive teleport. */
internal class SvoexChannelParticipants(
    private val server: MinecraftServer,
    private val logger: Logger,
    private val squads: SvoexSquads,
) {
    fun holdingPlayers(channel: SvoexChannel, extraction: ExtractionMatchState?): List<ServerPlayer> {
        if (extraction == null) {
            val actor = server.playerList.getPlayer(channel.actorUuid) ?: return emptyList()
            if (actor.level().dimension() != channel.levelKey) return emptyList()
            return if (actor.distanceToSqr(channel.x, channel.y, channel.z) <= channel.radius * channel.radius) listOf(actor) else emptyList()
        }

        val radiusSqr = channel.radius * channel.radius
        return squads.livingOnlinePlayers(channel.actorSquadId, extraction)
            .filter { player -> player.level().dimension() == channel.levelKey }
            .filter { player -> player.distanceToSqr(channel.x, channel.y, channel.z) <= radiusSqr }
    }

    fun bossPlayers(channel: SvoexChannel, extraction: ExtractionMatchState?): List<ServerPlayer> {
        if (extraction == null) return server.playerList.getPlayer(channel.actorUuid)?.let(::listOf) ?: emptyList()
        return squads.onlinePlayers(channel.actorSquadId, extraction)
            .takeIf { it.isNotEmpty() }
            ?: server.playerList.getPlayer(channel.actorUuid)?.let(::listOf)
            ?: emptyList()
    }

    fun teleportRevivedPlayer(player: ServerPlayer, channel: SvoexChannel) {
        val level = server.getLevel(channel.levelKey) ?: server.overworld()
        player.teleportTo(level, channel.x, channel.y + 1.0, channel.z, player.yRot, player.xRot)
        logger.info("[SVOEX] Player revived at beacon player=${player.uuid} indexedBlockId=${channel.indexedBlockId} pos=${channel.x},${channel.y + 1.0},${channel.z}")
    }

}
