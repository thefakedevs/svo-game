package ru.lavafrai.svogame.velocity.match

import com.velocitypowered.api.event.Subscribe
import com.velocitypowered.api.event.connection.DisconnectEvent
import com.velocitypowered.api.event.connection.PluginMessageEvent
import com.velocitypowered.api.event.player.ServerConnectedEvent
import com.velocitypowered.api.proxy.Player
import com.velocitypowered.api.proxy.messages.MinecraftChannelIdentifier
import com.velocitypowered.api.proxy.server.RegisteredServer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import ru.lavafrai.svogame.shared.pictures.PictureWire
import ru.lavafrai.svogame.shared.pictures.PresetPicture
import ru.lavafrai.svogame.velocity.SvoVelocityPlugin
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/** Preload the public pool while people gather. Ballots and active public matches own their snapshots. */
internal class PictureOffer private constructor(
    val slots: Map<String, PictureWire.Slot>,
    private val files: Map<String, PresetPicture>,
) {
    val manifest by lazy { PictureWire.catalog(slots) }

    fun requested(packet: ByteArray): List<PresetPicture>? {
        val wanted = runCatching { PictureWire.readFetch(packet) }.getOrNull() ?: return null
        if (!files.keys.containsAll(wanted)) return null
        // Always finish the small posters before the optional camera tracks, even for an unordered request.
        return files.filterKeys { it in wanted }.values.toList()
    }

    companion object {
        val EMPTY = PictureOffer(emptyMap(), emptyMap())

        fun from(flow: PublicFlow, presets: Map<String, Preset>): PictureOffer {
            val candidates = linkedMapOf<String, Preset>()
            fun current(draft: Draft?) {
                val id = draft?.source ?: return
                if (draft.public && PictureWire.validId(id)) candidates.putIfAbsent(id, draft.preset)
            }
            current(flow.draft)
            val vote = flow.ballot
            if (vote != null) candidates.putAll(vote.options)
            else for (id in flow.config.voting.presets) presets[id]?.let { candidates.putIfAbsent(id, it) }
            current(flow.last)
            val slots = linkedMapOf<String, PictureWire.Slot>()
            val files = linkedMapOf<String, PresetPicture>()
            val clips = linkedMapOf<String, PresetPicture>()
            for ((id, p) in candidates) {
                val picture = p.picture ?: continue
                if (!PictureWire.validId(id)) continue
                val clip = p.clip
                slots[id] = if (clip == null) PictureWire.Slot(picture.hash()) else {
                    val hover = checkNotNull(p.hover)
                    clips[clip.hash()] = clip
                    PictureWire.Slot(picture.hash(), clip.hash(), hover.durationMs, hover.reverse)
                }
                files[picture.hash()] = picture
                if (slots.size == PictureWire.MAX_SLOTS) break
            }
            if (slots.isEmpty()) return EMPTY
            files.putAll(clips)
            return PictureOffer(slots, files)
        }
    }
}

/** Only an opted-in player on the lobby connection can receive an offer. No filesystem reads on packet events. */
internal class PictureChannel(private val scope: CoroutineScope, private val lobby: () -> RegisteredServer) {
    private val channel = MinecraftChannelIdentifier.from(PictureWire.CHANNEL)
    private val clients = ConcurrentHashMap<UUID, Client>()
    @Volatile private var offer = PictureOffer.EMPTY

    fun register(plugin: SvoVelocityPlugin) {
        plugin.server.channelRegistrar.register(channel)
        plugin.server.eventManager.register(plugin, this)
    }

    /** Called under the coordinator lock. Sending and pacing run on the plugin scope. */
    fun refresh(flow: PublicFlow, entries: Map<String, Preset>) {
        val next = PictureOffer.from(flow, entries)
        if (next.slots == offer.slots) return
        offer = next
        clients.values.forEach { it.announce(false) }
    }

    private fun inLobby(player: Player) = player.isActive &&
        player.currentServer.orElse(null)?.server == lobby()

    private inner class Client(val player: Player) {
        private var issued: PictureOffer? = null
        private var transfer: Job? = null
        private var nextHello = 0L
        @Volatile private var retired = false

        @Synchronized fun close() {
            retired = true
            transfer?.cancel()
            issued = null
        }

        @Synchronized fun announce(hello: Boolean) {
            val now = System.currentTimeMillis()
            if (retired || hello && now < nextHello) return
            nextHello = now + 3000L
            val snapshot = offer
            issued = snapshot
            transfer?.cancel()
            transfer = scope.launch {
                if (!retired && snapshot === offer && inLobby(player))
                    player.sendPluginMessage(channel, snapshot.manifest)
            }
        }

        @Synchronized fun fetch(bytes: ByteArray) {
            val snapshot = issued ?: return
            if (retired || snapshot !== offer) return
            val pictures = snapshot.requested(bytes) ?: return
            issued = null // at most one batch per announcement
            transfer = scope.launch {
                for (file in pictures) for (offset in 0 until file.length() step PictureWire.CHUNK) {
                    if (retired || snapshot !== offer || !inLobby(player)) return@launch
                    if (!player.sendPluginMessage(channel, file.chunk(offset))) return@launch
                    delay(16)
                }
            }
        }
    }

    @Subscribe fun onMessage(event: PluginMessageEvent) {
        if (event.identifier != channel) return
        event.result = PluginMessageEvent.ForwardResult.handled()
        val player = event.source as? Player ?: return
        if (!inLobby(player)) return
        val packet = event.data
        if (packet.isEmpty() || packet.size > PictureWire.MAX_REQUEST) return
        if (packet.contentEquals(PictureWire.hello())) {
            clients.compute(player.uniqueId) { _, old ->
                if (old?.player === player) old else { old?.close(); Client(player) }
            }?.announce(true)
        } else if (packet[0].toInt() == PictureWire.FETCH) {
            clients[player.uniqueId]?.takeIf { it.player === player }?.fetch(packet)
        }
    }

    private fun close(player: Player) {
        clients.computeIfPresent(player.uniqueId) { _, old ->
            if (old.player !== player) old else { old.close(); null }
        }
    }

    @Subscribe fun disconnect(event: DisconnectEvent) = close(event.player)
    @Subscribe fun switched(event: ServerConnectedEvent) {
        if (event.server != lobby()) close(event.player)
    }
}
