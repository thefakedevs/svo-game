package dev.svocraft.test

import com.velocitypowered.api.event.connection.PluginMessageEvent
import com.velocitypowered.api.event.player.ServerConnectedEvent
import com.velocitypowered.api.proxy.Player
import com.velocitypowered.api.proxy.ServerConnection
import com.velocitypowered.api.proxy.messages.MinecraftChannelIdentifier
import com.velocitypowered.api.proxy.server.RegisteredServer
import kotlinx.coroutines.*
import ru.lavafrai.svogame.gameMod.common.client.lobby.PictureCache
import ru.lavafrai.svogame.shared.models.configs.*
import ru.lavafrai.svogame.shared.pictures.PictureWire
import ru.lavafrai.svogame.velocity.match.*
import java.lang.reflect.Proxy
import java.nio.file.Path
import java.util.Optional
import java.util.UUID
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/** Real Velocity 4 event types. Only the player connection and the registered servers are doubles. */
private inline fun <reified T> endpoint(crossinline call: (String, Array<out Any?>) -> Any?): T =
    Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { self, method, args ->
        when (method.name) {
            "hashCode" -> System.identityHashCode(self)
            "equals" -> self === args?.firstOrNull()
            "toString" -> "test/" + T::class.java.simpleName
            else -> call(method.name, args ?: emptyArray())
        }
    } as T

fun main() {
    checkLobbyChannel()
    val channel = MinecraftChannelIdentifier.from(PictureWire.CHANNEL)
    val outbound = LinkedBlockingQueue<ByteArray>()
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    val lobby = endpoint<RegisteredServer> { _, _ -> null }
    val game = endpoint<RegisteredServer> { _, _ -> null }
    val target = java.util.concurrent.atomic.AtomicReference(game)
    val link = endpoint<ServerConnection> { method, _ -> if (method == "getServer") target.get() else null }
    val player = endpoint<Player> { method, args ->
        when (method) {
            "getUniqueId" -> UUID(0, 7)
            "isActive" -> true
            "getCurrentServer" -> Optional.of(link)
            "sendPluginMessage" -> { check(args[0] == channel); outbound.add(args[1] as ByteArray) }
            else -> null
        }
    }
    val transport = PictureChannel(scope) { lobby }
    val a = "voiskagrad_2_trigger"
    val b = "voiskagrad_3_trigger"
    val cfg = SvoVelocityConfig(voting = VotingConfig(presets = listOf(a, b)))
    val store = PresetStore(Path.of(System.getProperty("svo.match.examples"), "presets"))
    val entries = store.read(cfg)
    val flow = PublicFlow(cfg)
    fun send(bytes: ByteArray) {
        val event = PluginMessageEvent(player, link, channel, bytes)
        transport.onMessage(event)
        check(!event.result.isAllowed)
    }
    fun receive() = checkNotNull(outbound.poll(8, TimeUnit.SECONDS)) { "No plugin message" }
    try {
        transport.refresh(flow, entries)
        send(PictureWire.hello())
        check(outbound.isEmpty())
        target.set(lobby)
        val backend = PluginMessageEvent(link, player, channel, PictureWire.hello())
        transport.onMessage(backend)
        check(!backend.result.isAllowed && outbound.isEmpty())
        send(PictureWire.hello())
        val cache = PictureCache(null)
        val request = checkNotNull(cache.manifest(receive()))
        check(PictureWire.readFetch(request).size == 3)
        send(PictureWire.fetch(setOf("f".repeat(64))))
        send(request)
        send(request)
        while (!cache.complete()) cache.accept(receive())
        check(cache.images().keys == setOf(a, b) && outbound.isEmpty())
        check(cache.images().getValue(a).clip() === cache.images().getValue(b).clip())
        val updated = entries + (a to entries.getValue(a).withVisuals(entries.getValue(b)))
        transport.refresh(flow, updated)
        check(cache.manifest(receive()) == null)
        check(cache.images().getValue(a).still() === cache.images().getValue(b).still())
        transport.refresh(flow, updated)
        check(outbound.isEmpty())
        target.set(game)
        transport.switched(ServerConnectedEvent(player, game, lobby))
        transport.refresh(flow, entries)
        send(request)
        check(outbound.poll(120, TimeUnit.MILLISECONDS) == null)
        println("PASS Velocity 4 events -> bounded stream -> client cache, live replacement, duplicate GET, server switch")
    } finally { scope.cancel() }
}
