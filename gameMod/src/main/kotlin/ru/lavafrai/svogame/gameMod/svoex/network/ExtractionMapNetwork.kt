package ru.lavafrai.svogame.gameMod.svoex.network

import net.minecraft.server.level.ServerPlayer
import ru.lavafrai.svogame.gameMod.common.network.SvoGameNetwork

object ExtractionMapNetwork {
    private var registered = false
    private var openHandler: (() -> Unit)? = null
    private var definitionHandler: ((MapDefinitionS2CPacket) -> Unit)? = null
    private var markersHandler: ((ExtractionMarkersS2CPacket) -> Unit)? = null
    private var imageBeginHandler: ((MapImageBeginS2CPacket) -> Unit)? = null
    private var imageChunkHandler: ((MapImageChunkS2CPacket) -> Unit)? = null
    private var imageEndHandler: ((MapImageEndS2CPacket) -> Unit)? = null
    private var pendingOpen = false

    @Synchronized
    fun register() {
        if (registered) return
        SvoGameNetwork.registerClientbound(
            type = MapDefinitionS2CPacket::class.java,
            encode = { message, buffer -> message.encode(buffer) },
            decode = MapDefinitionS2CPacket::decode,
            handleClient = { packet -> definitionHandler?.invoke(packet) },
        )
        SvoGameNetwork.registerClientbound(
            type = ExtractionMarkersS2CPacket::class.java,
            encode = { message, buffer -> message.encode(buffer) },
            decode = ExtractionMarkersS2CPacket::decode,
            handleClient = { packet -> markersHandler?.invoke(packet) },
        )
        SvoGameNetwork.registerClientbound(
            type = MapImageBeginS2CPacket::class.java,
            encode = { message, buffer -> message.encode(buffer) },
            decode = MapImageBeginS2CPacket::decode,
            handleClient = { packet -> imageBeginHandler?.invoke(packet) },
        )
        SvoGameNetwork.registerClientbound(
            type = MapImageChunkS2CPacket::class.java,
            encode = { message, buffer -> message.encode(buffer) },
            decode = MapImageChunkS2CPacket::decode,
            handleClient = { packet -> imageChunkHandler?.invoke(packet) },
        )
        SvoGameNetwork.registerClientbound(
            type = MapImageEndS2CPacket::class.java,
            encode = { message, buffer -> message.encode(buffer) },
            decode = MapImageEndS2CPacket::decode,
            handleClient = { packet -> imageEndHandler?.invoke(packet) },
        )
        SvoGameNetwork.registerClientbound(
            type = OpenExtractionMapPacket::class.java,
            encode = { message, buffer -> message.encode(buffer) },
            decode = OpenExtractionMapPacket::decode,
            handleClient = {
                val handler = openHandler
                if (handler == null) {
                    pendingOpen = true
                } else {
                    handler()
                }
            },
        )
        registered = true
    }

    fun registerClientHandlers(
        open: () -> Unit,
        definition: (MapDefinitionS2CPacket) -> Unit,
        markers: (ExtractionMarkersS2CPacket) -> Unit,
        imageBegin: (MapImageBeginS2CPacket) -> Unit,
        imageChunk: (MapImageChunkS2CPacket) -> Unit,
        imageEnd: (MapImageEndS2CPacket) -> Unit,
    ) {
        openHandler = open
        definitionHandler = definition
        markersHandler = markers
        imageBeginHandler = imageBegin
        imageChunkHandler = imageChunk
        imageEndHandler = imageEnd
        if (pendingOpen) {
            pendingOpen = false
            open()
        }
    }

    fun sendDefinition(player: ServerPlayer, packet: MapDefinitionS2CPacket) {
        SvoGameNetwork.sendToPlayer(player, packet)
    }

    fun sendMarkers(player: ServerPlayer, packet: ExtractionMarkersS2CPacket) {
        SvoGameNetwork.sendToPlayer(player, packet)
    }

    fun sendOpenToPlayer(player: ServerPlayer) {
        SvoGameNetwork.sendToPlayer(player, OpenExtractionMapPacket())
    }

    fun sendImage(player: ServerPlayer, mapId: String, imageHash: String, bytes: ByteArray) {
        if (imageHash.isBlank() || bytes.isEmpty()) return
        SvoGameNetwork.sendToPlayer(player, MapImageBeginS2CPacket(mapId, imageHash, bytes.size))
        var offset = 0
        while (offset < bytes.size) {
            val length = minOf(MAP_IMAGE_CHUNK_SIZE, bytes.size - offset)
            SvoGameNetwork.sendToPlayer(player, MapImageChunkS2CPacket(mapId, imageHash, offset, bytes.copyOfRange(offset, offset + length)))
            offset += length
        }
        SvoGameNetwork.sendToPlayer(player, MapImageEndS2CPacket(mapId, imageHash))
    }
}
