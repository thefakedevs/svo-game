package ru.lavafrai.svogame.gameMod.shared.lifecycle

import ru.lavafrai.svogame.gameMod.shared.data.GameServerState

/** Single authoritative state holder for the active event-server lifecycle. */
class MatchStateStore {
    private var value: GameServerState? = null

    fun isInitialized(): Boolean = value != null

    fun require(): GameServerState = checkNotNull(value) { "Match state was accessed before server startup" }

    fun replace(next: GameServerState) {
        value = next
    }
}
