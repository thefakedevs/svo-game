package dev.svocraft.test

import com.mojang.logging.LogUtils
import kotlinx.datetime.Instant
import net.minecraft.client.Minecraft
import net.minecraft.client.Screenshot
import net.minecraft.client.gui.screens.DeathScreen
import net.minecraft.core.BlockPos
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.Difficulty
import net.minecraft.world.level.GameRules
import net.minecraft.world.level.GameType
import net.neoforged.neoforge.client.event.RenderFrameEvent
import net.neoforged.neoforge.common.NeoForge
import ru.lavafrai.svogame.gameMod.common.config.CtfSettings
import ru.lavafrai.svogame.gameMod.common.config.ServerConfig
import ru.lavafrai.svogame.gameMod.ctf.CtfWorldProtection
import ru.lavafrai.svogame.gameMod.ctf.client.CtfBoundaryHud
import ru.lavafrai.svogame.gameMod.ctf.listeners.SafezoneListener
import ru.lavafrai.svogame.gameMod.ctf.usecases.CtfBoundaryUseCase
import ru.lavafrai.svogame.gameMod.ctf.usecases.CtfPlayerRosterUseCase
import ru.lavafrai.svogame.gameMod.ctf.usecases.CtfSpawnUseCase
import ru.lavafrai.svogame.gameMod.shared.api.SvoTeamAssignment
import ru.lavafrai.svogame.gameMod.shared.api.SvoTeamResolver
import ru.lavafrai.svogame.gameMod.shared.data.GameServerState
import ru.lavafrai.svogame.gameMod.shared.data.MatchState
import ru.lavafrai.svogame.gameMod.shared.data.TeamManager
import ru.lavafrai.svogame.gameMod.shared.modes.ActiveModeGuard
import ru.lavafrai.svogame.gameMod.shared.runtime.MatchRuntimeAccess
import ru.lavafrai.svogame.gameMod.shared.runtime.MatchRuntimeView
import ru.lavafrai.svogame.shared.models.*
import ru.lavafrai.svogame.shared.models.game.status.OngoingGame
import java.nio.file.Path
import java.util.UUID

/** Dedicated demo world. Exercise the normal packet handler, HUD and damage pipeline. */
object BoundaryHudTest {
    private enum class Phase { BOOT, READY, ALLOWED, INSIDE, CAPTURED, RETURNING, CLEARED, PENALTY, DEAD, RESPAWNED, DONE }
    private enum class Side(val id: String, val roster: SvoTeam, x: Long) {
        ATTACK("attack", SvoTeam.Attack, 6),
        DEFENSE("defense", SvoTeam.Defense, -6),
        GREEN("green", SvoTeam.Attack, 10);

        val zone = AABB("minecraft:overworld", x - 1, -64, -4, x + 1, 128, 4)
        val center = x + 0.5
        val scoreboardName = if (roster == SvoTeam.Attack) TeamManager.ATTACK_TEAM_NAME else TeamManager.DEFENCE_TEAM_NAME
    }

    @Volatile private var side = Side.ATTACK
    @Volatile private var phase = Phase.BOOT
    private var session: Session? = null
    private var clientTicks = 0
    private var readyTicks = 0
    private var respawnRequested = false

    // Inspect the actual client state without replacing the SVO network callback.
    private val stateField by lazy {
        CtfBoundaryHud::class.java.getDeclaredField("state").apply { isAccessible = true }
    }
    private fun hud() = checkNotNull(stateField.get(CtfBoundaryHud))
    private fun Any.field(key: String) = javaClass.getDeclaredField(key).apply { isAccessible = true }.get(this)
    fun cleared() = hud().run { field("active") == false && field("totalMillis") == 1L }
    fun active() = hud().field("active") == true

    fun register() {
        NeoForge.EVENT_BUS.addListener<RenderFrameEvent.Post> {
            if (phase != Phase.INSIDE) return@addListener
            val mc = Minecraft.getInstance()
            if (mc.screen != null || mc.overlay != null || mc.player?.isAlive != true) return@addListener
            val state = hud()
            if (state.field("active") != true || (state.field("outsideElapsedMillis") as Long) < 750) return@addListener
            check(state.field("forbidden") == true && state.field("totalMillis") == 5000L)
            check((state.field("remainingMillis") as Long) in 1L..4250L)
            val suffix = if (side == Side.ATTACK) "" else "-" + side.id
            Screenshot.takeScreenshot(mc.mainRenderTarget).use { it.writeToFile(Path.of("bounds-hud" + suffix + ".png")) }
            println("SUITE PASS bounds-hud")
            phase = Phase.CAPTURED
        }
    }

    fun client(mc: Minecraft) {
        val player = mc.player ?: return
        check(++clientTicks < 1200) { "Timed out on client during " + side.id + " " + phase }
        when (phase) {
            Phase.BOOT -> if (mc.screen == null && mc.overlay == null && ++readyTicks >= 30) {
                mc.options.hideGui = false
                check(cleared())
                phase = Phase.READY
            }
            Phase.ALLOWED -> check(cleared()) { "Unexpected warning for allowed side " + side.id }
            Phase.RETURNING -> if (player.isAlive && player.x in 0.0..1.0 && cleared()) {
                println("SUITE PASS bounds-return")
                phase = Phase.CLEARED
            }
            Phase.DEAD -> if (mc.screen is DeathScreen && !respawnRequested) {
                respawnRequested = true
                player.respawn()
            }
            Phase.RESPAWNED -> if (player.isAlive && player.x in 0.0..1.0 && mc.screen == null && cleared()) {
                println("SUITE PASS bounds-respawn")
                println("SUITE PASS bounds-overlap-" + side.id)
                val next = Side.entries.getOrNull(side.ordinal + 1)
                if (next == null) {
                    phase = Phase.DONE
                    println("SUITE DONE bounds")
                    mc.stop()
                } else {
                    side = next
                    respawnRequested = false
                    phase = Phase.READY
                }
            }
            else -> Unit
        }
    }

    fun server(p: ServerPlayer) {
        if (phase == Phase.BOOT || phase == Phase.DONE || phase == Phase.RESPAWNED) return
        val test = session ?: Session(p, side).also { session = it }
        try {
            test.tick(p)
        } catch (failure: Throwable) {
            test.close()
            throw failure
        }
    }

    private class Session(private val original: ServerPlayer, private val team: Side) {
        private val server = original.server
        private val board = original.serverLevel().scoreboard
        private val name = original.scoreboardName
        // The red and blue players visit each other's forbidden areas first.
        // For green the position AND scoreboard stay unchanged when the provider takes over.
        private val allowed = when (team) {
            Side.ATTACK -> Side.DEFENSE
            Side.DEFENSE -> Side.ATTACK
            Side.GREEN -> Side.GREEN
        }
        private var provider: AutoCloseable? = null
        private val map = MapInfoResult.Success(
            "bounds_hud", "", "", Coordinates("overworld", 0, -60, 0), Coordinates("overworld", 3, -60, 0),
            safezones = Side.entries.map { it.zone }, attackRespawnZone = AABB("overworld", -1, -64, -1, 1, 128, 1),
            bounds = AABB("overworld", -12, -64, -12, 12, 128, 12),
            teamZones = Side.entries.associate { it.id to TeamZones(forbiddenZones = listOf(it.zone)) },
        )
        private val start = Instant.fromEpochMilliseconds(System.currentTimeMillis() - 1000)
        private val game = OngoingGame(
            gameId = UUID.randomUUID(), startTime = start, expectedPreparationsEnd = start,
            expectedEnd = Instant.fromEpochMilliseconds(System.currentTimeMillis() + 120000),
            players = listOf(PlayerId(original.uuid)),
            attackTeam = if (team.roster == SvoTeam.Attack) listOf(PlayerId(original.uuid)) else emptyList(),
            defenseTeam = if (team.roster == SvoTeam.Defense) listOf(PlayerId(original.uuid)) else emptyList(),
            spectatorTeam = emptyList(), mapInfo = map,
        )
        private val match = GameServerState.InGame(MatchState(game, game.modeId))
        private val runtime = object : MatchRuntimeView {
            override val state = match
            override val teams = TeamManager(server)
            override fun isStateInitialized() = true
            override fun isCtfActive() = ActiveModeGuard.isCtfActive()
            override fun getOngoingGameOrNull() = game
        }
        private val protection = SafezoneListener(runtime)
        private val bounds = CtfBoundaryUseCase(server, ServerConfig(ctf = CtfSettings(outOfBoundsSeconds = 5)),
            LogUtils.getLogger(), returnToSpawn = { error("Unexpected preparation return") })
        private var elapsed = 0
        private var allowedTicks = 0
        private var ticks = 0

        init {
            check(!server.isDedicatedServer && MatchRuntimeAccess.currentOrNull() == null)
            check(ActiveModeGuard.getActiveModeValue() == null)
            server.setDifficulty(Difficulty.PEACEFUL, true)
            server.gameRules.getRule(GameRules.RULE_DO_IMMEDIATE_RESPAWN).set(true, server)
            original.setRespawnPosition(original.serverLevel().dimension(), BlockPos(0, -60, 0), 0f, true, false)
            NeoForge.EVENT_BUS.register(protection)
            MatchRuntimeAccess.install(runtime)
            ActiveModeGuard.setFromState(match)
        }

        fun tick(p: ServerPlayer) {
            check(++ticks < 500) { "Timed out on server during " + phase }
            when (phase) {
                Phase.READY -> {
                    p.setGameMode(GameType.SPECTATOR)
                    check(p.isSpectator)
                    val logger = LogUtils.getLogger()
                    val spawn = CtfSpawnUseCase(server, runtime.teams, logger)
                    CtfPlayerRosterUseCase(server, runtime.teams, logger, spawn) {
                        error("Unexpected state transition during roster preparation")
                    }.prepareWorld(game)
                    check(!p.isSpectator && runtime.teams.getPlayerTeam(p) == team.roster)
                    check(board.getPlayersTeam(name)?.name == team.scoreboardName)
                    check(map.violation(team.id, "overworld", p.x, p.y, p.z) == null)
                    println("SUITE PASS bounds-roster")
                    p.connection.teleport(allowed.center, -60.0, .5, 0f, 0f)
                    phase = Phase.ALLOWED
                }
                Phase.ALLOWED -> if (allowedTicks >= 101) {
                    if (team == Side.GREEN) {
                        provider = SvoTeamResolver.register(game.modeId.value) { player ->
                            if (player.uuid == original.uuid) SvoTeamAssignment(team.id) else SvoTeamAssignment.SOLO
                        }
                        check(SvoTeamResolver.resolve(p).teamId == team.id)
                        check(board.getPlayersTeam(name)?.name == TeamManager.ATTACK_TEAM_NAME)
                    } else {
                        p.connection.teleport(team.center, -60.0, .5, 0f, 0f)
                    }
                    phase = Phase.INSIDE
                }
                Phase.CAPTURED -> {
                    p.connection.teleport(.5, -60.0, .5, 0f, 0f)
                    phase = Phase.RETURNING
                }
                Phase.CLEARED -> {
                    p.connection.teleport(team.center, -60.0, .5, 0f, 0f)
                    val health = p.health
                    check(!p.hurt(p.damageSources().generic(), 1f) && p.health == health)
                    phase = Phase.PENALTY
                }
                Phase.DEAD -> {
                    if (p === original) return
                    check(p.uuid == original.uuid && p.isAlive && p.health > 0)
                    p.connection.teleport(.5, -60.0, .5, 0f, 0f)
                    bounds.tick(match)
                    check(!bounds.hasWarnings())
                    close()
                    session = null
                    phase = Phase.RESPAWNED
                    return
                }
                else -> Unit
            }
            bounds.tick(match)
            when (phase) {
                Phase.ALLOWED -> {
                    check(SvoTeamResolver.resolve(p).teamId == team.scoreboardName)
                    check(allowed.zone.contains("minecraft:overworld", p.x, p.y, p.z))
                    check(!bounds.hasWarnings() && p.isAlive)
                    allowedTicks++
                }
                Phase.INSIDE, Phase.CAPTURED -> check(bounds.hasWarnings() && p.isAlive) {
                    "Missing warning tick=$ticks player=${p.position()} alive=${p.isAlive} team=${p.team?.name}"
                }
                Phase.RETURNING, Phase.CLEARED -> check(!bounds.hasWarnings() && p.isAlive)
                Phase.PENALTY -> {
                    check(team.zone.contains("minecraft:overworld", p.x, p.y, p.z))
                    check(CtfWorldProtection.protectsBlock(match, "minecraft:overworld", p.blockPosition()))
                    if (++elapsed <= 100) {
                        check(p.isAlive && bounds.hasWarnings())
                    } else {
                        check(!bounds.hasWarnings() && !p.isAlive && p.health <= 0f) {
                            "Boundary penalty did not kill a protected player, health=" + p.health
                        }
                        println("SUITE PASS bounds-death")
                        phase = Phase.DEAD
                    }
                }
                else -> Unit
            }
        }

        fun close() {
            provider?.close()
            bounds.clear()
            ActiveModeGuard.setIdle()
            MatchRuntimeAccess.clear(runtime)
            NeoForge.EVENT_BUS.unregister(protection)
            board.removePlayerFromTeam(name)
        }
    }
}
