package ru.lavafrai.svogame.velocity.util

import eu.vendeli.rethis.ReThis
import eu.vendeli.rethis.command.pubsub.publish
import eu.vendeli.rethis.command.pubsub.subscribe
import eu.vendeli.rethis.command.pubsub.unsubscribe
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withTimeout
import java.util.concurrent.CancellationException
import kotlin.runCatching
import kotlin.time.Duration


@Suppress("TooGenericExceptionCaught")
suspend fun <R> ReThis.requestResponse(
    requestChannel: String,
    responseChannel: String,
    requestMessage: String,
    timeout: Duration,
    onTimeoutError: () -> Throwable = { CancellationException("Timeout waiting for response on $responseChannel") },
    transform: (String) -> Result<R>,
): Result<R> {
    val deferred = CompletableDeferred<Result<R>>()

    // 1. Подписка
    try {
        subscribe(responseChannel) { _, message ->
            if (!deferred.isCompleted) {
                val mapped = try {
                    transform(message)
                } catch (e: Exception) {
                    Result.failure<R>(e)
                }
                deferred.complete(mapped)
            }
        }
    } catch (e: Exception) {
        return Result.failure(e)
    }

    // 2. Отправка запроса
    try {
        publish(requestChannel, requestMessage)
    } catch (e: Exception) {
        runCatching { unsubscribe(responseChannel) }
        return Result.failure(e)
    }

    // 3. Ожидание ответа / timeout
    val result = try {
        withTimeout(timeout) { deferred.await() }
    } catch (e: TimeoutCancellationException) {
        Result.failure(onTimeoutError())
    } catch (e: Exception) {
        Result.failure(e)
    }

    // 4. Отписка (best-effort)
    runCatching { unsubscribe(responseChannel) }

    return result
}

