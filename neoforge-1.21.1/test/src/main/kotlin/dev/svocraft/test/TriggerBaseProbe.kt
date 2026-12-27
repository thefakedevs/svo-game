package dev.svocraft.test

import net.minecraft.Util
import net.minecraft.resources.ResourceLocation
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.world.entity.Entity
import net.minecraft.client.Minecraft
import net.minecraft.client.Screenshot
import net.minecraft.client.gui.screens.DeathScreen
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.Difficulty
import net.minecraft.world.level.GameRules
import net.neoforged.neoforge.client.event.RenderFrameEvent
import net.neoforged.neoforge.common.NeoForge
import ru.lavafrai.svogame.gameMod.bootstrap.controllers.MatchController
import ru.lavafrai.svogame.gameMod.shared.api.SvoTeamResolver
import ru.lavafrai.svogame.gameMod.shared.runtime.MatchRuntimeAccess
import ru.lavafrai.svogame.gameMod.trigger.TriggerHudPacket
import ru.lavafrai.svogame.gameMod.trigger.TriggerMode
import ru.lavafrai.svogame.gameMod.trigger.TriggerZone
import ru.lavafrai.svogame.gameMod.trigger.client.TriggerHud
import java.nio.file.Path
import kotlin.math.abs

/** Two rounds with real, separated spawns and overlapping protection and forbidden areas. */
object TriggerBaseProbe {
    private enum class Phase { READY, BLUE, TRANSFER, RED, PENALTY, WATCH, DONE, THIRD, GREEN, PREVIEW, VEHICLE, CLEAN }
    @Volatile private var phase = Phase.READY
    @Volatile private var started = false
    @Volatile private var hudShot = false
    @Volatile private var restored = false
    @Volatile private var cleaned = false
    private lateinit var truck: Entity
    @Volatile private var vehicleShot = false
    private var hotbar = false
    private var ready = 0
    private var age = 0
    @Volatile private var elapsed = 0
    private var closed = 0
    private var began = 0L
    private var previous: TriggerHudPacket? = null
    private var previousPlayer: ServerPlayer? = null
    private var clientHandler: ((TriggerHudPacket) -> Unit)? = null
    private val packetField by lazy {
        TriggerHud::class.java.getDeclaredField("packet").apply { isAccessible = true }
    }
    private fun hud() = packetField.get(TriggerHud) as? TriggerHudPacket

    fun register() {
        TriggerHudPreview.register()
        NeoForge.EVENT_BUS.addListener<RenderFrameEvent.Post> {
            val mc = Minecraft.getInstance()
            if (phase == Phase.VEHICLE && !vehicleShot && mc.player?.isPassenger == true &&
                mc.screen == null && (hud()?.rows?.lastOrNull()?.players ?: 0) == 1 && elapsed >= 34) {
                Screenshot.takeScreenshot(mc.mainRenderTarget).use { it.writeToFile(Path.of("trigger-truck.png")) }
                println("SUITE PASS trigger-truck")
                vehicleShot = true
            }
            if (phase == Phase.CLEAN && closed >= 24 && mc.screen == null && !hotbar) {
                check(!TriggerHud.active && TriggerHud.balance?.invoke() == "-20 000 Ƶ")
                Screenshot.takeScreenshot(mc.mainRenderTarget).use { it.writeToFile(Path.of("wallet-hotbar.png")) }
                println("SUITE PASS wallet-hotbar")
                hotbar = true
            }
            if (phase == Phase.PREVIEW) TriggerHudPreview.render(mc, hud())
            if (phase != Phase.WATCH || mc.screen != null || mc.overlay != null || hudShot) return@addListener
            val state = hud() ?: return@addListener
            check(state.rows.map { it.side } == listOf("blue", "red") && state.limit == 1000)
            if (state.rows.first().players != 1 || state.rows.first().score < 2) return@addListener
            check(state.own == "blue" && state.zone == TriggerZone.TRIGGER)
            previous = state
            Screenshot.takeScreenshot(mc.mainRenderTarget).use { it.writeToFile(Path.of("trigger-pair.png")) }
            println("SUITE PASS trigger-pair $state")
            hudShot = true
        }
    }

    fun client(mc: Minecraft) {
        val player = mc.player ?: return
        if (!started && mc.overlay == null && mc.screen == null && ++ready > 30) {
            mc.options.hideGui = false
            started = true
        }
        if (mc.screen is DeathScreen) player.respawn()
        if (phase == Phase.WATCH) {
            mc.toasts.clear()
            mc.gui.chat.clearMessages(false)
            if (hudShot && !restored) {
                if (began == 0L) {
                    clientHandler = checkNotNull(TriggerHudPacket.client)
                    TriggerHudPacket.client = {}
                    began = Util.getMillis()
                } else if (clientHandler != null && Util.getMillis() - began > 3600) {
                    check(hud() == null) { "HUD still visible without packets" }
                    TriggerHudPacket.client = clientHandler
                    clientHandler = null
                } else if (clientHandler == null && hud() != null) {
                    val current = checkNotNull(hud())
                    TriggerHud.update(checkNotNull(previous))
                    check(hud() == current)
                    println("SUITE PASS trigger-watchdog")
                    restored = true
                }
            }
        }
        if (phase == Phase.DONE && hud() == null) {
            TriggerHud.update(checkNotNull(previous))
            check(hud() == null)
            cleaned = true
        }
        if (phase == Phase.THIRD) {
            val state = hud() ?: return
            check(state.id != previous!!.id && state.rows.size == 3 && state.rows.all { it.score == 0 })
            TriggerHud.update(checkNotNull(previous))
            check(hud() == state)
        }
        if (phase == Phase.CLEAN || phase == Phase.VEHICLE) {
            mc.gui.chat.clearMessages(false)
        }
        if (phase == Phase.CLEAN && ++closed >= 45) {
            check(hud() == null && hudShot && restored && cleaned && hotbar)
            println("SUITE PASS trigger-round-reset")
            println("SUITE DONE trigger-bases")
            mc.stop()
        }
    }

    private fun step(next: Phase) {
        println("SUITE bases $phase to $next")
        elapsed = 0
        phase = next
    }

    fun server(p: ServerPlayer) {
        if (!started || phase == Phase.CLEAN) return
        check(++age < 2000) { "Trigger bases timeout $phase $elapsed ${p.position()}" }
        elapsed++
        val server = p.server
        val runtime = MatchRuntimeAccess.currentOrNull() as MatchController
        fun cmd(s: String) = server.commands.performPrefixedCommand(server.createCommandSourceStack(), s)
        fun side() = SvoTeamResolver.resolve(p).teamId
        fun at(x: Double, z: Double) = abs(p.x - x - 0.5) < 0.75 && abs(p.z - z - 0.5) < 0.75
        fun kill() {
            previousPlayer = p
            cmd("kill SvoPackDemo")
            check(!p.isAlive) { "Manual /kill in a protected spawn was blocked" }
        }
        when (phase) {
            Phase.READY -> {
                server.setDifficulty(Difficulty.PEACEFUL, true)
                server.gameRules.getRule(GameRules.RULE_DO_IMMEDIATE_RESPAWN).set(true, server)
                cmd("svotrigger start 2")
                check(side() == "blue" && !TriggerMode.inBattle() && at(-310.0, 0.0))
                step(Phase.BLUE)
            }
            Phase.BLUE -> if (elapsed >= 40) {
                check(at(-310.0, 0.0))
                p.health = 14f
                check(!p.hurt(p.damageSources().generic(), 9f) && p.health == 14f)
                println("SUITE PASS trigger-base-protected")
                cmd("svotrigger skipprep")
                check(TriggerMode.inBattle())
                val pos = p.position()
                cmd("svotrigger switch SvoPackDemo red")
                check(p.position() == pos && side() == "red" && p.isAlive && p.health == 14f)
                step(Phase.TRANSFER)
            }
            Phase.TRANSFER -> if (elapsed >= 8) {
                check(p.isAlive && at(-310.0, 0.0))
                kill()
                step(Phase.RED)
            }
            Phase.RED -> if (p !== previousPlayer && p.isAlive && elapsed >= 25) {
                check(side() == "red" && at(310.0, 0.0))
                println("SUITE PASS trigger-base-manual")
                previousPlayer = p
                cmd("svotrigger switch SvoPackDemo blue")
                check(side() == "blue" && p.isAlive && at(310.0, 0.0))
                step(Phase.PENALTY)
            }
            Phase.PENALTY -> if (p !== previousPlayer && p.isAlive && elapsed >= 55) {
                check(side() == "blue" && at(-310.0, 0.0))
                println("SUITE PASS trigger-base-forbidden")
                cmd("svotrigger switch SvoPackDemo spectators")
                check(p.isSpectator && side() == null)
                cmd("svotrigger switch SvoPackDemo blue")
                check(!p.isSpectator && side() == "blue" && at(-310.0, 0.0))
                println("SUITE PASS trigger-base-spectator")
                p.connection.teleport(0.5, -60.0, 0.5, 0f, 4f)
                step(Phase.WATCH)
            }
            Phase.WATCH -> if (restored) {
                cmd("svotrigger stop")
                check(runtime.getOngoingGameOrNull() == null)
                step(Phase.DONE)
            }
            Phase.DONE -> if (cleaned && elapsed > 25) {
                cmd("svotrigger start 3")
                check(!TriggerMode.inBattle() && at(-310.0, 0.0) && side() == "blue")
                step(Phase.THIRD)
            }
            Phase.THIRD -> if (elapsed >= 45) {
                cmd("svotrigger switch SvoPackDemo green")
                check(side() == "green" && p.isAlive && at(-310.0, 0.0))
                kill()
                step(Phase.GREEN)
            }
            Phase.GREEN -> if (p !== previousPlayer && elapsed >= 25 && p.isAlive) {
                check(side() == "green" && at(0.0, 310.0))
                println("SUITE PASS trigger-base-green")
                cmd("svotrigger skipprep")
                TriggerHudPreview.stage(p)
                step(Phase.PREVIEW)
            }
            Phase.PREVIEW -> {
                TriggerHudPreview.server(p, elapsed)
                if (!TriggerHudPreview.complete) return
                truck = checkNotNull(BuiltInRegistries.ENTITY_TYPE.get(ResourceLocation.parse("superbwarfare:truck"))
                    .create(p.serverLevel()))
                truck.moveTo(0.5, -59.9, 0.5, 0f, 0f)
                check(p.serverLevel().addFreshEntity(truck))
                check(p.startRiding(truck, true))
                step(Phase.VEHICLE)
            }
            Phase.VEHICLE -> {
                check(elapsed < 160) { "Truck HUD absent, passenger=${p.isPassenger}" }
                if (!vehicleShot) return
                p.stopRiding()
                truck.discard()
                p.connection.teleport(1.5, -60.0, 0.5, -7f, 3f)
                cmd("svotrigger stop")
                check(runtime.getOngoingGameOrNull() == null)
                cmd("title @a clear")
                step(Phase.CLEAN)
            }
            else -> Unit
        }
    }
}
