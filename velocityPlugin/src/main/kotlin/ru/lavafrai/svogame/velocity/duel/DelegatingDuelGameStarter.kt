package ru.lavafrai.svogame.velocity.duel

import ru.lavafrai.svogame.velocity.spatia.SpatiaDuelGameStarter
import ru.lavafrai.svogame.velocity.util.VelocityConfigHolder
import java.util.UUID

/**
 * Выбор Spatia vs stub по актуальному конфигу (в т.ч. после /svo reloadconfig).
 */
class DelegatingDuelGameStarter(
    private val configHolder: VelocityConfigHolder,
    private val spatia: SpatiaDuelGameStarter,
    private val stub: StubDuelGameStarter,
) : DuelGameStarter {
    override fun beginMatch(matchId: UUID, playerA: UUID, playerB: UUID) {
        val d = configHolder.config.duel
        if (d.enabled && d.spatia.enabled && d.spatia.secret.isNotBlank()) {
            spatia.beginMatch(matchId, playerA, playerB)
        } else {
            stub.beginMatch(matchId, playerA, playerB)
        }
    }
}
