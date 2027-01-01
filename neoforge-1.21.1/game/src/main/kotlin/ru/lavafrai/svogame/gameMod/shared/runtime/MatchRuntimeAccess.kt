package ru.lavafrai.svogame.gameMod.shared.runtime

import net.minecraft.server.MinecraftServer
import net.minecraft.world.scores.ScoreHolder
import ru.lavafrai.svogame.gameMod.shared.data.GameServerState
import ru.lavafrai.svogame.gameMod.shared.data.TeamManager
import ru.lavafrai.svogame.shared.models.game.status.OngoingGame
import ru.lavafrai.svogame.shared.redis.VoiceSquads

/** Narrow runtime view exposed to static Minecraft bridge entry points. */
interface MatchRuntimeView {
    val state: GameServerState
    val teams: TeamManager
    val voiceSquads: VoiceSquads? get() = null

    fun isStateInitialized(): Boolean
    fun isCtfActive(): Boolean
    fun getOngoingGameOrNull(): OngoingGame?
    fun onTeamJoin(server: MinecraftServer, team: String, targets: Collection<ScoreHolder>) {}
}

/**
 * Bootstrap installs this once when NeoForge creates the match runtime.
 * It keeps mixins and public static APIs away from MatchController singletons or DI lookups.
 */
object MatchRuntimeAccess {
    @Volatile
    private var current: MatchRuntimeView? = null

    fun install(runtime: MatchRuntimeView) {
        current = runtime
    }

    fun clear(runtime: MatchRuntimeView) {
        if (current === runtime) {
            current = null
        }
    }

    fun currentOrNull(): MatchRuntimeView? = current
}
