package ru.lavafrai.svogame.shared.models.game.status

sealed class SvoGameStatus {
    class Idle(): SvoGameStatus()
    class PreparingGame(): SvoGameStatus()
    class InGame(val ongoingGame: OngoingGame): SvoGameStatus()
    class WaitingPlayersBackToLobby(): SvoGameStatus()
}