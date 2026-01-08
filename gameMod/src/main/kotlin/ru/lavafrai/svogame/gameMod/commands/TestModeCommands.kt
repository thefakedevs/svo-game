package ru.lavafrai.svogame.gameMod.commands

import com.mojang.brigadier.CommandDispatcher
import com.mojang.brigadier.arguments.StringArgumentType
import net.minecraft.ChatFormatting
import net.minecraft.commands.CommandSourceStack
import net.minecraft.commands.Commands
import net.minecraft.network.chat.Component
import net.minecraftforge.event.RegisterCommandsEvent
import net.minecraftforge.event.entity.player.PlayerEvent
import net.minecraftforge.eventbus.api.SubscribeEvent
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import ru.lavafrai.svogame.gameMod.config.loadConfig
import ru.lavafrai.svogame.gameMod.network.NetworkConnector
import ru.lavafrai.svogame.gameMod.network.redis.RedisIncomingEvent
import ru.lavafrai.svogame.gameMod.startup.StartupConnector
import ru.lavafrai.svogame.shared.models.Coordinates
import ru.lavafrai.svogame.shared.models.MapId
import ru.lavafrai.svogame.shared.models.MapInfoResult
import ru.lavafrai.svogame.shared.models.requests.PregameWipeRequest
import ru.lavafrai.svogame.shared.models.requests.PrepareGameRequest
import ru.lavafrai.svogame.shared.models.toPlayerId
import java.util.UUID

object TestModeCommands : KoinComponent {
    private val network by inject<NetworkConnector>()
    private val startup by inject<StartupConnector>()

    @SubscribeEvent
    fun onRegisterCommands(event: RegisterCommandsEvent) {
        val config = loadConfig()
        if (config?.testMode == true) {
            register(event.dispatcher)
        }
    }

    @SubscribeEvent
    fun onPlayerLogin(event: PlayerEvent.PlayerLoggedInEvent) {
        val config = loadConfig()
        if (config?.testMode == true) {
            event.entity.sendSystemMessage(
                Component.literal("[SVOGame] WARNING: Server is running in DEBUG/TEST MODE")
                    .withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD)
            )
            event.entity.sendSystemMessage(
                Component.literal("Some features are emulated. Use /svogame to control the game.")
                    .withStyle(ChatFormatting.YELLOW)
            )
        }
    }

    fun register(dispatcher: CommandDispatcher<CommandSourceStack>) {
        dispatcher.register(
            Commands.literal("svogame")
                .requires { it.hasPermission(2) } // Operators only
                .then(
                    Commands.literal("wipe")
                    .then(
                        Commands.argument("map", StringArgumentType.string())
                            .executes { context ->
                                val mapId = StringArgumentType.getString(context, "map")
                                val request = PregameWipeRequest(MapId(mapId))
                                network.events.trySend(RedisIncomingEvent.WipeRequest(request))
                                context.source.sendSystemMessage(net.minecraft.network.chat.Component.literal("Emulated WipeRequest for map $mapId"))
                                1
                            }
                    )
                )
                .then(
                    Commands.literal("prepare")
                        .executes { context ->
                            // simple prepare with random gameId and online players
                            val players = context.source.server.playerList.players.map { it.uuid.toPlayerId() }

                            // Determine teams (basic 50/50 split)
                            val shuffled = players.shuffled()
                            val splitIndex = shuffled.size / 2
                            val attack = shuffled.subList(0, splitIndex)
                            val defense = shuffled.subList(splitIndex, shuffled.size)

                            val request = PrepareGameRequest(
                                gameId = UUID.randomUUID(),
                                players = players,
                                attackTeam = attack,
                                defenseTeam = defense,
                                spectatorTeam = emptyList()
                            )
                            network.events.trySend(RedisIncomingEvent.PrepareGame(request))
                            context.source.sendSystemMessage(net.minecraft.network.chat.Component.literal("Emulated PrepareGame request (GameID: ${request.gameId})"))
                            1
                        }
                )
                .then(
                    Commands.literal("emulatemap")
                        .executes { context ->
                            val player = context.source.player
                            if (player == null) {
                                context.source.sendFailure(net.minecraft.network.chat.Component.literal("Command must be executed by a player"))
                                return@executes 0
                            }

                            val pos = player.blockPosition()
                            val coords = Coordinates(
                                dimension = player.level().dimension().location().toString(),
                                x = pos.x.toLong(),
                                y = pos.y.toLong(),
                                z = pos.z.toLong()
                            )

                            val mapInfo = MapInfoResult.Success(
                                mapId = "emulated_map",
                                archivePath = "none",
                                extractPath = "none",
                                attackRespawn = coords,
                                defenseRespawn = coords
                            )

                            startup.setEmulatedMapInfo(mapInfo)
                            context.source.sendSystemMessage(net.minecraft.network.chat.Component.literal("Enabled MapInfo emulation at current position"))
                            1
                        }
                )
        )
    }
}
