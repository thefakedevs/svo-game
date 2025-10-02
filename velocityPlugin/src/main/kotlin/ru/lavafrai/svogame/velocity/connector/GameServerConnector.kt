package ru.lavafrai.svogame.velocity.connector

interface GameServerConnector {
    suspend fun pregameWipe(map: String): Result<Unit>
}