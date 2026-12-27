package ru.lavafrai.svogame.gameMod.trigger

import ru.lavafrai.svogame.gameMod.shared.api.events.SvoGameEvent
import java.util.UUID

/** Cumulative counters by participant UUID and side. Repeating a checkpoint never adds time. */
class TriggerPresenceEvent(
    val gameId: UUID,
    val ticks: Int,
    val players: Map<String, Map<String, SidePresence>>,
) : SvoGameEvent()
