package ru.lavafrai.svogame.gameMod.common.map.network

import net.minecraft.server.level.ServerPlayer
import ru.lavafrai.svogame.gameMod.common.map.PlayerMapMarkerRegistry
import ru.lavafrai.svogame.gameMod.common.network.SvoGameNetwork

object CommonMapNetwork {
    private var registered = false
    private var openHandler: (() -> Unit)? = null
    private var definitionHandler: ((MapDefinitionS2CPacket) -> Unit)? = null
    private var markersHandler: ((MapMarkersS2CPacket) -> Unit)? = null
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
            type = MapMarkersS2CPacket::class.java,
            encode = { message, buffer -> message.encode(buffer) },
            decode = MapMarkersS2CPacket::decode,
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
            type = OpenCommonMapPacket::class.java,
            encode = { message, buffer -> message.encode(buffer) },
            decode = OpenCommonMapPacket::decode,
            handleClient = {
                val handler = openHandler
                if (handler == null) {
                    pendingOpen = true
                } else {
                    handler()
                }
            },
        )
        SvoGameNetwork.registerServerbound(
            type = SetPlayerMapMarkerC2SPacket::class.java,
            encode = { message, buffer -> message.encode(buffer) },
            decode = SetPlayerMapMarkerC2SPacket::decode,
            handleServer = { packet, player -> PlayerMapMarkerRegistry.handleSet(player, packet) },
        )
        SvoGameNetwork.registerServerbound(
            type = RemovePlayerMapMarkerC2SPacket::class.java,
            encode = { message, buffer -> message.encode(buffer) },
            decode = RemovePlayerMapMarkerC2SPacket::decode,
            handleServer = { packet, player -> PlayerMapMarkerRegistry.handleRemove(player, packet) },
        )
        registered = true
    }

    fun registerClientHandlers(
        open: () -> Unit,
        definition: (MapDefinitionS2CPacket) -> Unit,
        markers: (MapMarkersS2CPacket) -> Unit,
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

    fun sendMarkers(player: ServerPlayer, packet: MapMarkersS2CPacket) {
        SvoGameNetwork.sendToPlayer(player, packet)
    }

    fun sendOpenToPlayer(player: ServerPlayer) {
        SvoGameNetwork.sendToPlayer(player, OpenCommonMapPacket())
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

    fun setPlayerMarker(mapId: String, x: Double, z: Double) {
        SvoGameNetwork.sendToServer(SetPlayerMapMarkerC2SPacket(mapId, x, z))
    }

    fun removePlayerMarker(mapId: String) {
        SvoGameNetwork.sendToServer(RemovePlayerMapMarkerC2SPacket(mapId))
    }
}
