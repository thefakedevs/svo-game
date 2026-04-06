package ru.lavafrai.svogame.velocity.spatia

import org.slf4j.Logger
import ru.lavafrai.svogame.velocity.duel.DuelGameStarter
import ru.lavafrai.svogame.velocity.util.VelocityConfigHolder
import java.util.UUID

/**
 * POST /sessions — создаёт Spatia-сессию (дока: spatia-control-http-polling.openapi.json).
 */
class SpatiaDuelGameStarter(
    private val configHolder: VelocityConfigHolder,
    private val client: SpatiaControlClient,
    private val logger: Logger,
) : DuelGameStarter {
    override fun beginMatch(matchId: UUID, playerA: UUID, playerB: UUID) {
        val s = configHolder.config.duel.spatia
        val req = CreateSessionRequest(
            externalSessionId = matchId.toString(),
            presetId = s.presetId,
            mapId = s.mapId,
            players = listOf(
                CreateSessionPlayer(playerId = playerA.toString()),
                CreateSessionPlayer(playerId = playerB.toString()),
            ),
        )
        val prepared = client.createSession(req)
        // externalSessionId в ответе = наш matchId; sessionId — внутренний id Spatia (не ключ матча на прокси).
        logger.info(
            "Spatia session prepared: velocityMatchId={} spatiaSessionId={} arenaId={} players={} vs {}",
            prepared.externalSessionId ?: matchId.toString(),
            prepared.sessionId,
            prepared.arenaId,
            playerA,
            playerB,
        )
    }
}
