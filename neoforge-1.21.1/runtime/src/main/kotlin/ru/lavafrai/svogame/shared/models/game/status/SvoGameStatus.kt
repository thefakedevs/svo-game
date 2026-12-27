package ru.lavafrai.svogame.shared.models.game.status

import ru.lavafrai.svogame.shared.models.MapId
import ru.lavafrai.svogame.shared.models.match.GameModeId
import java.util.UUID

sealed class SvoGameStatus {
    class Idle(): SvoGameStatus()
    class PreparingGame(): SvoGameStatus()
    class InGame(val ongoingGame: OngoingGame): SvoGameStatus()
    class EditingMap(
        val modeId: GameModeId,
        val map: MapId,
        val editSessionId: UUID,
    ): SvoGameStatus()
    class WaitingPlayersBackToLobby(): SvoGameStatus()
}
