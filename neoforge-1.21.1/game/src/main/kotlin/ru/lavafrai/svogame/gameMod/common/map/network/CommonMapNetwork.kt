package ru.lavafrai.svogame.gameMod.common.map.network

import net.minecraft.server.level.ServerPlayer
import ru.lavafrai.svogame.gameMod.common.map.PlayerMapMarkerRegistry
import ru.lavafrai.svogame.gameMod.common.map.CommonMapServerState
import ru.lavafrai.svogame.gameMod.common.network.SvoGameNetwork

object CommonMapNetwork {
    private var registered = false
    private var openHandler: ((Boolean) -> Unit)? = null
    private var definitionHandler: ((MapDefinitionS2CPacket) -> Unit)? = null
    private var markersHandler: ((MapMarkersS2CPacket) -> Unit)? = null
    private var limitsHandler: ((MapLimitsPacket) -> Unit)? = null
    private var imageBeginHandler: ((MapImageBeginS2CPacket) -> Unit)? = null
    private var imageChunkHandler: ((MapImageChunkS2CPacket) -> Unit)? = null
    private var imageEndHandler: ((MapImageEndS2CPacket) -> Unit)? = null
    private var pendingOpen: OpenCommonMapPacket? = null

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
            decode = { MapMarkersS2CPacket.decode(it) },
            handleClient = { packet -> markersHandler?.invoke(packet) },
        )
        SvoGameNetwork.registerOptionalClientbound(
            type = MapMarkersV2S2CPacket::class.java,
            encode = { message, buffer -> message.snapshot.encode(buffer, extended = true) },
            decode = { MapMarkersV2S2CPacket(MapMarkersS2CPacket.decode(it, extended = true)) },
            handleClient = { packet -> markersHandler?.invoke(packet.snapshot) },
        )
        SvoGameNetwork.registerClientbound(
            type = MapLimitsPacket::class.java,
            encode = { message, buffer -> message.encode(buffer) },
            decode = MapLimitsPacket::decode,
            handleClient = { packet -> limitsHandler?.invoke(packet) },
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
            handleClient = { packet ->
                val handler = openHandler
                if (handler == null) {
                    pendingOpen = packet
                } else {
                    handler(packet.fromHotkey)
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
        SvoGameNetwork.registerServerbound(
            type = CloseMapC2SPacket::class.java,
            encode = { _, _ -> },
            decode = { CloseMapC2SPacket() },
            handleServer = { _, player -> CommonMapServerState.close(player) }
        )
        SvoGameNetwork.registerServerbound(
            type = RequestMapImageC2SPacket::class.java,
            encode = { message, buffer -> buffer.writeUtf(message.mapId, 128).writeUtf(message.imageHash, 64) },
            decode = { RequestMapImageC2SPacket(it.readUtf(128), it.readUtf(64)) },
            handleServer = { packet, player ->
                CommonMapServerState.requestImage(player, packet.mapId, packet.imageHash)
            }
        )
        registered = true
    }

    fun registerClientHandlers(
        open: (Boolean) -> Unit,
        definition: (MapDefinitionS2CPacket) -> Unit,
        markers: (MapMarkersS2CPacket) -> Unit,
        limits: (MapLimitsPacket) -> Unit,
        imageBegin: (MapImageBeginS2CPacket) -> Unit,
        imageChunk: (MapImageChunkS2CPacket) -> Unit,
        imageEnd: (MapImageEndS2CPacket) -> Unit,
    ) {
        openHandler = open
        definitionHandler = definition
        markersHandler = markers
        limitsHandler = limits
        imageBeginHandler = imageBegin
        imageChunkHandler = imageChunk
        imageEndHandler = imageEnd
        pendingOpen?.let {
            pendingOpen = null
            open(it.fromHotkey)
        }
    }

    fun sendDefinition(player: ServerPlayer, packet: MapDefinitionS2CPacket) {
        SvoGameNetwork.sendToPlayer(player, packet)
    }

    fun sendMarkers(player: ServerPlayer, packet: MapMarkersS2CPacket) {
        if (!SvoGameNetwork.sendOptionalToPlayer(player, MapMarkersV2S2CPacket(packet))) {
            SvoGameNetwork.sendToPlayer(player, packet.forLegacyClient())
        }
    }

    fun sendLimits(player: ServerPlayer, packet: MapLimitsPacket) {
        SvoGameNetwork.sendToPlayer(player, packet)
    }

    fun sendOpenToPlayer(player: ServerPlayer, fromHotkey: Boolean) {
        SvoGameNetwork.sendToPlayer(player, OpenCommonMapPacket(fromHotkey))
    }

    fun closeMap() = SvoGameNetwork.sendToServer(CloseMapC2SPacket())

    fun requestImage(mapId: String, imageHash: String) =
        SvoGameNetwork.sendToServer(RequestMapImageC2SPacket(mapId, imageHash))

    fun setPlayerMarker(mapId: String, x: Double, z: Double) {
        SvoGameNetwork.sendToServer(SetPlayerMapMarkerC2SPacket(mapId, x, z))
    }

    fun removePlayerMarker(mapId: String) {
        SvoGameNetwork.sendToServer(RemovePlayerMapMarkerC2SPacket(mapId))
    }
}
