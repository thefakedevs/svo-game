package ru.lavafrai.svogame.runtime

import net.minecraft.server.level.ServerPlayer
import net.neoforged.bus.api.Event
import java.util.UUID

/** One completed, uninterrupted interval. A shop may apply exactly one of the two rates. */
class TriggerPayoutEvent(
    val player: ServerPlayer,
    val matchId: UUID,
    val fullTrigger: Boolean,
    val seconds: Int,
) : Event()
