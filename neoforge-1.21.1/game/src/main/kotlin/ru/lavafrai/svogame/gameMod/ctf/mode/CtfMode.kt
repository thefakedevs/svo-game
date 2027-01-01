package ru.lavafrai.svogame.gameMod.ctf.mode

import net.minecraft.server.level.ServerPlayer
import ru.lavafrai.svogame.gameMod.ctf.entity.FlagUtils
import ru.lavafrai.svogame.gameMod.shared.api.ModeMapLayer
import ru.lavafrai.svogame.gameMod.shared.data.GameServerState
import ru.lavafrai.svogame.shared.models.Coordinates
import ru.lavafrai.svogame.shared.models.match.GameModeIds
import ru.lavafrai.svogame.gameMod.shared.modes.GameMode
import ru.lavafrai.svogame.gameMod.shared.modes.schema
import ru.lavafrai.svogame.gameMod.common.config.ServerConfig
import ru.lavafrai.svogame.shared.models.match.GameModeDescriptor
import ru.lavafrai.svogame.shared.models.match.TeamDescriptor
import ru.lavafrai.svogame.gameMod.shared.data.TeamManager

object CtfMode : GameMode, ModeMapLayer {
    override val mapLayer get() = this

    override fun flagDestination(state: GameServerState.InGame, player: ServerPlayer, side: String?): Coordinates? {
        if (side != TeamManager.ATTACK_TEAM_NAME || !FlagUtils.isCarryingFlag(player)) return null
        val map = state.game.mapInfo
        return map.attackRespawn.takeIf {
            map.bounds.sameDimension(player.level().dimension().location().toString()) &&
                map.bounds.sameDimension(it.dimension)
        }
    }

    override fun sideCounts(row: kotlinx.serialization.json.JsonObject): List<Int> {
        val respawns = row["respawns"] as? kotlinx.serialization.json.JsonObject ?: return emptyList()
        return if ("attackRespawn" in respawns && "defenseRespawn" in respawns) listOf(2) else emptyList()
    }

    override fun descriptor(config: ServerConfig) = GameModeDescriptor(
        id, displayName, config.ctf.schema(),
        listOf(TeamDescriptor("attack", "Атака"), TeamDescriptor("defense", "Оборона")) +
            TeamDescriptor("spectators", "Наблюдатели", matchmaking = false),
        listOf("skipprep", "finish", "cancel"), lateJoin = true,
    )

    override val id = GameModeIds.CTF
    override val displayName = "CTF"

    override fun scoreboardSide(teamName: String): String? = when (teamName) {
        TeamManager.ATTACK_TEAM_NAME, TeamManager.DEFENCE_TEAM_NAME -> teamName
        else -> null
    }
}
