package ru.lavafrai.svogame.gameMod.common.network.channel

import kotlinx.coroutines.channels.ReceiveChannel

data class ChannelMessage(
    val topic: String,
    val payload: String,
)

interface MessageChannel {
    val messages: ReceiveChannel<ChannelMessage>

    fun close() {}
    fun publish(topic: String, payload: String)
    fun set(key: String, value: String)
    fun get(key: String): String?
    fun delete(key: String)
    fun complete(stateKey: String, resultKey: String, data: String)
}
