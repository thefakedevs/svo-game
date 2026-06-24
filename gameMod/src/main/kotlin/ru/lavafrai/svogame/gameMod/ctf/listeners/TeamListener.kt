package ru.lavafrai.svogame.gameMod.ctf.listeners

import com.mojang.logging.LogUtils
import io.netty.buffer.Unpooled
import net.minecraft.network.FriendlyByteBuf
import net.minecraft.network.protocol.game.ClientboundCustomPayloadPacket
import net.minecraft.resources.ResourceLocation
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.scores.Scoreboard
import net.minecraft.world.scores.Team
import net.minecraftforge.event.TickEvent
import net.minecraftforge.event.entity.player.PlayerEvent
import net.minecraftforge.eventbus.api.SubscribeEvent
import ru.lavafrai.svogame.gameMod.ctf.api.CtfGameAccess
import java.util.*


class TeamListener(val controller: CtfGameAccess) {
    private val logger = LogUtils.getLogger()

    val LAST_TEAM: MutableMap<UUID?, String?> = HashMap<UUID?, String?>()
    val PENDING_LOGIN_PACKETS: MutableMap<UUID, Int> = HashMap() // UUID -> тики до отправки
    val check_time = 40 // every 2 seconds
    var tick_count = 0
    val LOGIN_PACKET_DELAY = 60 // отправляем пакет через 20 тиков (1 секунда)

    @SubscribeEvent
    fun onPlayerLogin(event: PlayerEvent.PlayerLoggedInEvent) {
        if (!controller.isCtfActive()) return
        val player = event.entity as? ServerPlayer ?: return

        logger.info("Player {} logged in", player.name.string)

        // Добавляем игрока в очередь на отправку пакета с задержкой
        PENDING_LOGIN_PACKETS[player.getUUID()] = LOGIN_PACKET_DELAY

        // Инициализируем в LAST_TEAM с текущей командой
        val sb: Scoreboard = player.getScoreboard()
        val team: Team? = sb.getPlayersTeam(player.getScoreboardName())
        LAST_TEAM[player.getUUID()] = team?.name
    }

    @SubscribeEvent
    fun tickServer(server: TickEvent.ServerTickEvent) {
        if (!controller.isCtfActive()) {
            PENDING_LOGIN_PACKETS.clear()
            LAST_TEAM.clear()
            return
        }
        // Обрабатываем отложенные пакеты при входе
        val loginIterator = PENDING_LOGIN_PACKETS.iterator()
        while (loginIterator.hasNext()) {
            val (uuid, delayRemaining) = loginIterator.next()
            val player = server.server.playerList.getPlayer(uuid)

            if (player == null) {
                loginIterator.remove()
                continue
            }

            if (delayRemaining <= 0) {
                // Время отправить пакет
                val sb: Scoreboard = player.getScoreboard()
                val team: Team? = sb.getPlayersTeam(player.getScoreboardName())
                val teamName = team?.name ?: "none"

                val colorCode = when (team?.name) {
                    "svo_attack" -> "<red>"
                    "svo_defence" -> "<blue>"
                    "svo_spectators" -> "<gray>"
                    else -> "<white>"
                }

                try {
                    val packet = ClientboundCustomPayloadPacket(
                        ResourceLocation.fromNamespaceAndPath("velocitab", "update_custom_name"),
                        FriendlyByteBuf(Unpooled.wrappedBuffer("${colorCode}${player.name.string}".toByteArray()))
                    )

                    player.connection.send(packet)
                    logger.info("Player {} logged in with team {}, sent custom name update packet with color code: {}", player.name.string, teamName, colorCode)
                } catch (e: Exception) {
                    logger.error("Failed to send packet to player {} on login", player.name.string, e)
                }

                loginIterator.remove()
            } else {
                // Уменьшаем счетчик задержки
                PENDING_LOGIN_PACKETS[uuid] = delayRemaining - 1
            }
        }

        // Обрабатываем смену команд каждые 2 секунды
        if (tick_count < check_time) {
            tick_count++
            return
        }
        for (player in server.server.getPlayerList().getPlayers()) {
            val sb: Scoreboard = player.getScoreboard()
            val team: Team? = sb.getPlayersTeam(player.getScoreboardName())
            val current = if (team == null) null else team.getName()
            val prev = LAST_TEAM.get(player.getUUID())

            // Отправляем пакет если: 1) игрок впервые присоединился (prev == null && current != null)
            // или 2) команда игрока изменилась на другую (prev != current && current != null).
            // Не отправляем при выходе из всех команд (current == null) — иначе пакет с неверным цветом.
            if (current != null && (prev == null || prev != current)) {
                val colorCode = when (team?.name) {
                    "svo_attack" -> "<red>"
                    "svo_defence" -> "<blue>"
                    "svo_spectators" -> "<gray>"
                    else -> {"<white>"}
                }

                val packet = ClientboundCustomPayloadPacket(
                    ResourceLocation.fromNamespaceAndPath("velocitab", "update_custom_name"),
                    FriendlyByteBuf(Unpooled.wrappedBuffer("${colorCode}${player.name.string}".toByteArray()))
                )

                player.connection.send(packet)
                logger.info("Player {} changed/joined team {}, sent custom name update packet", player.name.string, team?.name)
            }
            LAST_TEAM[player.getUUID()] = current
        }
        tick_count = 0
    }
}
