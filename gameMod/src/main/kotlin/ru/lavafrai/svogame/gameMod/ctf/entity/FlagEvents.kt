package ru.lavafrai.svogame.gameMod.ctf.entity

import net.minecraft.world.entity.player.Player
import ru.lavafrai.svogame.gameMod.shared.api.events.SvoGameEvent
import ru.lavafrai.svogame.shared.models.Coordinates

/**
 * Fired when the defense flag stand position is updated (by command or other means).
 */
class FlagStandUpdatedEvent(val stand: Coordinates?) : SvoGameEvent()

/**
 * Fired when a player picks up the flag.
 */
class FlagPickedUpEvent(val player: Player, val flag: FlagEntity) : SvoGameEvent()

/**
 * Fired when a player drops the flag (manually or by other means).
 */
class FlagDroppedEvent(val player: Player, val flag: FlagEntity) : SvoGameEvent()

/**
 * Fired when a player delivers the flag to the capture point.
 */
class FlagDeliveredEvent(val player: Player, val flag: FlagEntity) : SvoGameEvent()

