package ru.lavafrai.svogame.velocity.connector

sealed class DomainErrors(message: String): Throwable(message) {
    class NoResponseFromGameServer: DomainErrors("No response from game server")
    open class PregameWipeFailed(message: String? = null): DomainErrors(message ?: "Pregame wipe failed")
    class PrepareGameFailed(message: String? = null): DomainErrors(message ?: "Prepare game failed")
    class MapNotFound: PregameWipeFailed("Map not found")
}