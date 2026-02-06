package ru.lavafrai.svogame.gameMod.listeners

import io.netty.buffer.Unpooled
import net.minecraft.network.FriendlyByteBuf
import net.minecraft.network.protocol.game.ClientboundCustomPayloadPacket
import net.minecraft.resources.ResourceLocation
import net.minecraft.world.scores.Scoreboard
import net.minecraft.world.scores.Team
import net.minecraftforge.event.TickEvent
import net.minecraftforge.eventbus.api.SubscribeEvent
import java.util.*


class TeamListener() {
    val LAST_TEAM: MutableMap<UUID?, String?> = HashMap<UUID?, String?>()
    val check_time = 40 // every 2 seconds
    var tick_count = 0

    @SubscribeEvent
    fun tickServer(server: TickEvent.ServerTickEvent) {
        if (tick_count < check_time) {
            tick_count++
            return
        }
        for (player in server.server.getPlayerList().getPlayers()) {
            val sb: Scoreboard = player.getScoreboard()
            val team: Team? = sb.getPlayersTeam(player.getScoreboardName())
            val current = if (team == null) null else team.getName()
            val prev = LAST_TEAM.get(player.getUUID())

            if (prev == null && current != null) {
                val colorCode = when (team?.name) {
                    "svo_attack" -> "<red>"
                    "svo_defence" -> "<blue>"
                    "svo_spectators" -> "<gray>"
                    else -> {"<white>"}
                }

                val packet = ClientboundCustomPayloadPacket(
                    ResourceLocation.fromNamespaceAndPath("velocitab", "update_custom_name"),
                    FriendlyByteBuf(Unpooled.wrappedBuffer("${colorCode}${player.name}".toByteArray()))
                )

                player.connection.send(packet)
            }
            LAST_TEAM[player.getUUID()] = current
        }
        tick_count++
    }
}