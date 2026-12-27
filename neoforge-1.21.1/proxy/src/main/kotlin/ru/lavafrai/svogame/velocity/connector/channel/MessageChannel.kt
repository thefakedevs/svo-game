package ru.lavafrai.svogame.velocity.connector.channel

import kotlinx.coroutines.channels.ReceiveChannel
import kotlin.time.Duration

data class ChannelMessage(
    val topic: String,
    val payload: String,
)

interface MessageChannel {
    val messages: ReceiveChannel<ChannelMessage>

    fun publish(topic: String, payload: String)

    fun get(key: String): String?

    suspend fun requestResponse(
        requestTopic: String,
        responseTopic: String,
        payload: String,
        timeout: Duration,
    ): String?
}
