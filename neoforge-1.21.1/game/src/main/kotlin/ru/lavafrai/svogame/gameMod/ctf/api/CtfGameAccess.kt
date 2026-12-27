package ru.lavafrai.svogame.gameMod.ctf.api

import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.entity.player.Player
import ru.lavafrai.svogame.gameMod.shared.data.GameServerState
import ru.lavafrai.svogame.gameMod.shared.data.TeamManager
import ru.lavafrai.svogame.shared.models.Coordinates
import ru.lavafrai.svogame.shared.models.SvoTeam
import ru.lavafrai.svogame.shared.models.game.status.OngoingGame

/** Narrow CTF-facing controller contract for commands and NeoForge listeners. */
interface CtfGameAccess {
    val server: MinecraftServer
    val state: GameServerState
    val teams: TeamManager

    fun isCtfActive(): Boolean
    fun preparePlayer(player: ServerPlayer)
    fun beginGameOrTechnicalDefeat(game: OngoingGame)
    fun teleportPlayerToSpawn(player: ServerPlayer)
    fun updateDefenseFlagStand(coords: Coordinates?)
    fun onCtfFlagRaised(player: Player)
    fun onCtfFlagDropped(player: Player)
    fun onFlagDropped()
    fun onFlagPickedUp()
    fun onFlagDelivered()
    fun finishGame(wonTeam: SvoTeam?)
}
