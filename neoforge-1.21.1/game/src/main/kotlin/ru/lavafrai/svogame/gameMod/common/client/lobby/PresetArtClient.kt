package ru.lavafrai.svogame.gameMod.common.client.lobby

import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import net.minecraft.Util
import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientPacketListener
import net.neoforged.bus.api.SubscribeEvent
import net.neoforged.neoforge.client.event.ClientTickEvent
import net.neoforged.neoforge.network.PacketDistributor
import org.slf4j.LoggerFactory
import ru.lavafrai.svogame.gameMod.common.network.PicturePacket
import ru.lavafrai.svogame.shared.pictures.PictureWire

/** Read-only cache for the world display and ballot. A missing image must never disable a button. */
object PresetArtClient {
    private val log = LoggerFactory.getLogger("svocraft/PresetArt")
    private var current: Connection? = null

    @JvmStatic fun images(): Map<String, PictureCache.Artwork> = current?.cache?.images().orEmpty()

    private class Connection(val listener: ClientPacketListener, val client: Minecraft) {
        val cache = PictureCache(client.gameDirectory.toPath().resolve("cache/svocraft/preset-v1"))
        val inbox = Channel<ByteArray>(96)
        val worker = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        private var retry = 0L
        private var attempts = 0

        init {
            worker.launch {
                for (bytes in inbox) {
                    try {
                        when (bytes[0].toInt()) {
                            PictureWire.CATALOG -> {
                                val missing = cache.manifest(bytes)
                                client.execute {
                                    if (current !== this@Connection || client.connection !== listener) return@execute
                                    if (missing == null) retry = Long.MAX_VALUE
                                    else PacketDistributor.sendToServer(PicturePacket(missing))
                                }
                            }
                            PictureWire.DATA -> if (cache.accept(bytes) && cache.complete()) {
                                client.execute { if (current === this@Connection) retry = Long.MAX_VALUE }
                            }
                        }
                    } catch (e: CancellationException) { throw e }
                    catch (e: Exception) { log.warn("Ignored invalid lobby artwork ({})", e.javaClass.simpleName) }
                }
            }
        }

        fun tick() {
            val now = Util.getMillis()
            if (now < retry || attempts >= 3) return
            attempts++
            retry = now + 10000
            PacketDistributor.sendToServer(PicturePacket(PictureWire.hello()))
        }

        fun receive(bytes: ByteArray) {
            if (bytes.isEmpty() || bytes[0].toInt() !in listOf(PictureWire.CATALOG, PictureWire.DATA)) return
            if (bytes[0].toInt() == PictureWire.CATALOG && retry == Long.MAX_VALUE) attempts = 1
            retry = Util.getMillis() + 10000
            if (!inbox.trySend(bytes).isSuccess) log.debug("Lobby picture queue full")
        }

        fun close() {
            inbox.cancel()
            worker.cancel()
        }
    }

    @SubscribeEvent
    fun tick(event: ClientTickEvent.Post) {
        val client = Minecraft.getInstance()
        val listener = client.connection
        if (listener == null || client.level == null || client.player == null || client.hasSingleplayerServer() ||
            !listener.hasChannel(PicturePacket.TYPE)) {
            clear()
            return
        }
        if (current?.listener !== listener) {
            clear()
            current = Connection(listener, client)
        }
        current?.tick()
    }

    internal fun receive(bytes: ByteArray) { current?.receive(bytes) }

    fun clear() {
        current?.close()
        current = null
    }
}
