package ru.lavafrai.svogame.shared.redis

import kotlinx.serialization.Serializable
import ru.lavafrai.svogame.shared.serializers.UuidSerializer
import java.util.UUID

/** Full replacement for one match. Never supplies sides, player names or assignment rules. */
@Serializable
data class VoiceSquads(
    @Serializable(UuidSerializer::class) val matchId: UUID,
    val members: Map<@Serializable(UuidSerializer::class) UUID, String>,
) {
    init {
        require(members.values.none { it.isBlank() }) { "Missing squad ID" }
    }
}
