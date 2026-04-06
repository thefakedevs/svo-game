package ru.lavafrai.svogame.velocity.duel

import java.util.UUID

/**
 * Уведомление внешней дуэльной системы о начале матча (например Spatia `POST /sessions`).
 *
 * Реализации: [ru.lavafrai.svogame.velocity.duel.StubDuelGameStarter] (лог) или
 * [ru.lavafrai.svogame.velocity.spatia.SpatiaDuelGameStarter], выбор в
 * [ru.lavafrai.svogame.velocity.di.velocityModule] по `duel.spatia`.
 */
fun interface DuelGameStarter {
    fun beginMatch(matchId: UUID, playerA: UUID, playerB: UUID)
}
