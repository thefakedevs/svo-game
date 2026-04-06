package ru.lavafrai.svogame.velocity.duel

import com.velocitypowered.api.proxy.Player
import com.velocitypowered.api.proxy.ProxyServer
import org.slf4j.Logger
import ru.lavafrai.svogame.velocity.util.VelocityConfigHolder
import java.util.UUID

class StubDuelTransport(
    private val server: ProxyServer,
    private val configHolder: VelocityConfigHolder,
    private val logger: Logger,
) : DuelTransport {
    override fun sendToDuelMatch(player: Player, matchId: UUID, opponentUuid: UUID) {
        val config = configHolder.config
        if (opponentUuid == player.uniqueId) {
            logger.warn(
                "[DuelTransport stub] opponent UUID equals own UUID ({} / {}) — check startMatch(a,b)",
                player.username,
                player.uniqueId,
            )
        }
        logger.info(
            "[DuelTransport stub] {} ({}) → velocityMatchId {} (opponent {})",
            player.username,
            player.uniqueId,
            matchId,
            opponentUuid,
        )
        val duel = server.getServer(config.duel.duelServerName).orElse(null)
        if (duel != null) {
            player.createConnectionRequest(duel).fireAndForget()
        } else {
            logger.warn("No Velocity server named \"{}\" — player stays on current server", config.duel.duelServerName)
        }
    }
}
