package ru.lavafrai.svogame.shared.redis

import kotlinx.coroutines.*
import org.slf4j.Logger
import org.apache.commons.pool2.impl.GenericObjectPoolConfig
import redis.clients.jedis.Connection
import redis.clients.jedis.Jedis
import redis.clients.jedis.JedisPooled
import redis.clients.jedis.JedisPubSub
import java.net.URI
import ru.lavafrai.svogame.shared.models.configs.ProxyTimeouts
import ru.lavafrai.svogame.shared.models.configs.RecoveryConfig
import java.time.Duration
import java.util.concurrent.atomic.AtomicLong

/** Pub/sub reconnects do not repair the separate pool used by SET, GET and PUBLISH. */
fun matchRedisPool(url: String, timeouts: ProxyTimeouts = ProxyTimeouts()): JedisPooled {
    val config = GenericObjectPoolConfig<Connection>().apply {
        testOnBorrow = true
        setTimeBetweenEvictionRuns(Duration.ofSeconds(timeouts.redisPoolCheckSeconds.toLong()))
        setMinEvictableIdleDuration(Duration.ofSeconds(timeouts.redisPoolIdleSeconds.toLong()))
        setMaxWait(Duration.ofMillis(timeouts.redisPoolWaitMs.toLong()))
    }
    return JedisPooled(config, URI(url), timeouts.redisConnectMs, timeouts.redisReadMs)
}

/**
 * Jedis disables read timeouts in subscribe(). Heartbeat the actual subscribed socket:
 * PING on a different connection can succeed while the event stream is already dead.
 * The owner closes this socket on cancellation, including while waiting for SUBSCRIBE.
 */
suspend fun readRedisSubscription(
    url: String, topics: List<String>, onReady: () -> Unit, timeouts: ProxyTimeouts = ProxyTimeouts(), receive: (String, String) -> Unit,
) = coroutineScope {
    require(topics.isNotEmpty())
    val ready = CompletableDeferred<Unit>()
    val pongs = AtomicLong()
    val subscriber = object : JedisPubSub() {
        override fun onSubscribe(channel: String, subscribedChannels: Int) {
            if (subscribedChannels == topics.size && ready.complete(Unit)) onReady()
        }
        override fun onMessage(channel: String, message: String) = receive(channel, message)
        override fun onPong(pattern: String?) { pongs.incrementAndGet() }
    }
    Jedis(URI(url), timeouts.redisConnectMs, timeouts.redisReadMs).use { connection ->
        val watchdog = launch(Dispatchers.IO, start = CoroutineStart.UNDISPATCHED) {
            try {
                if (withTimeoutOrNull(timeouts.redisSubscribeMs.toLong()) { ready.await() } == null) return@launch
                while (isActive) {
                    delay(timeouts.redisPingIntervalMs.toLong())
                    val before = pongs.get()
                    subscriber.ping("svo")
                    delay(timeouts.redisPongMs.toLong())
                    if (pongs.get() == before) return@launch
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Closing the reader below wakes the reconnect loop on a failed write.
            } finally {
                runCatching { connection.close() }
            }
        }
        try {
            connection.subscribe(subscriber, *topics.toTypedArray())
        } finally {
            watchdog.cancel()
        }
    }
}

/** Jedis.subscribe blocks. Stop it explicitly when the server scope closes.
 * All arrivals go into the caller's FIFO, preserving Redis delivery order. */
fun CoroutineScope.listenRedis(
    url: () -> String, topics: List<String>, logger: Logger,
    timeouts: () -> ProxyTimeouts = { ProxyTimeouts() }, recovery: () -> RecoveryConfig = { RecoveryConfig() },
    receive: (String, String) -> Unit,
): Job = launch(Dispatchers.IO) {
    var retry = recovery().retryRedisMs.toLong()
    while (isActive) {
        try {
            readRedisSubscription(url(), topics, timeouts = timeouts(), onReady = {
                retry = recovery().retryRedisMs.toLong()
                logger.info("Subscribed to {} Redis topics", topics.size)
            }, receive = receive)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (isActive) logger.warn("Redis subscription interrupted ({}). Retrying in {} ms", e.javaClass.simpleName, retry)
        }
        delay(retry)
        retry = minOf(retry * 2, recovery().retryRedisMaxMs.toLong())
    }
}
