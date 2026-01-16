package ru.lavafrai.svogame.gameMod.api.events

import net.minecraftforge.eventbus.api.Event
import ru.lavafrai.svogame.gameMod.data.GamePhase
import ru.lavafrai.svogame.shared.models.SvoTeam
import ru.lavafrai.svogame.shared.models.game.status.OngoingGame

/**
 * Base class for all SvO Game events.
 */
abstract class SvoGameEvent : Event()

/**
 * Fired when a game starts (transitions to PREPARATION or GAME phase from IDLE).
 */
class GameStartedEvent(val game: OngoingGame) : SvoGameEvent()

/**
 * Fired when a game is resumed from storage during mod initialization.
 */
class GameResumedEvent(val game: OngoingGame) : SvoGameEvent()

/**
 * Fired when the game phase changes (e.g. PREPARATION -> GAME, GAME -> OVERTIME).
 */
class GamePhaseChangedEvent(
    val game: OngoingGame,
    val oldPhase: GamePhase,
    val newPhase: GamePhase
) : SvoGameEvent()

/**
 * Fired when the game ends.
 */
class GameEndedEvent(
    val game: OngoingGame,
    val winner: SvoTeam?
) : SvoGameEvent()

