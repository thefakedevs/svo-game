package ru.lavafrai.svogame.velocity.duel

import com.velocitypowered.api.proxy.Player
import java.util.UUID

/**
 * Перенос игрока на дуэльный сервер в активный матч.
 *
 * Реализации подключаются в Koin ([ru.lavafrai.svogame.velocity.di.velocityModule]): по умолчанию
 * [ru.lavafrai.svogame.velocity.duel.StubDuelTransport] (подключение к серверу из конфига).
 */
fun interface DuelTransport {
    fun sendToDuelMatch(player: Player, matchId: UUID, opponentUuid: UUID)
}
