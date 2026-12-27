package ru.lavafrai.svogame.velocity.connector

sealed class DomainErrors(message: String): Exception(message) {
    class NoResponseFromGameServer: DomainErrors("Игровой сервер не ответил вовремя. Проверьте состояние матча перед повтором.")
    open class PregameWipeFailed(message: String? = null): DomainErrors(message ?: "Pregame wipe failed")
    class PrepareGameFailed(message: String? = null): DomainErrors(message ?: "Prepare game failed")
    class AddPlayerFailed(message: String? = null): DomainErrors(message ?: "Add player failed")
    class MapNotFound: PregameWipeFailed("Map not found")
}
