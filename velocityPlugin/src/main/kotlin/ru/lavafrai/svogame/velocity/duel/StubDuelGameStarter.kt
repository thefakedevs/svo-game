package ru.lavafrai.svogame.velocity.duel

import org.slf4j.Logger
import java.util.UUID

class StubDuelGameStarter(
    private val logger: Logger,
) : DuelGameStarter {
    override fun beginMatch(matchId: UUID, playerA: UUID, playerB: UUID) {
        logger.info("[DuelGameStarter stub] beginMatch {} — {} vs {}", matchId, playerA, playerB)
    }
}
