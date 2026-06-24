package ru.lavafrai.svogame.gameMod.shared.data

import kotlinx.serialization.Serializable
import ru.lavafrai.svogame.shared.models.MapId
import ru.lavafrai.svogame.shared.models.match.GameModeId
import ru.lavafrai.svogame.shared.models.match.GameModeIds
import ru.lavafrai.svogame.shared.models.match.EventServerPurpose
import ru.lavafrai.svogame.shared.serializers.UuidSerializer
import java.util.UUID

@Serializable
sealed class GameServerState {
    object Idle: GameServerState()
    @Serializable data class AwaitingWipe(
        val map: MapId,
        val modeId: GameModeId = GameModeIds.CTF,
        val purpose: EventServerPurpose = EventServerPurpose.MATCH,
    ): GameServerState()
    @Serializable data class EditingMap(
        val map: MapId,
        val modeId: GameModeId,
        @Serializable(UuidSerializer::class) val editSessionId: UUID,
    ): GameServerState()
    @Serializable data class InGame(val match: MatchState): GameServerState() {
        /** Convenience for lifecycle code; mode payload remains opaque here. */
        val game get() = match.game
    }
}
