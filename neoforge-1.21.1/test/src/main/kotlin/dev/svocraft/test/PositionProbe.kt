package dev.svocraft.test

import net.minecraft.client.Minecraft
import net.minecraft.client.Screenshot
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.EntityType
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.resources.ResourceLocation
import net.neoforged.neoforge.client.event.RenderFrameEvent
import net.neoforged.neoforge.common.NeoForge
import ru.lavafrai.svogame.gameMod.shared.runtime.MatchRuntimeAccess
import ru.lavafrai.svogame.gameMod.shared.api.SvoTeamResolver
import java.nio.file.Path

/** Disposable world with real Trigger, an entity from the installed pack, and a real local player. */
internal object PositionProbe {
    @Volatile private var ready = false
    @Volatile private var ticks = 0
    @Volatile private var shot = false
    private lateinit var sled: Entity

    fun register() {
        NeoForge.EVENT_BUS.addListener<RenderFrameEvent.Post> {
            val mc = Minecraft.getInstance()
            if (ticks in 46..76 && !shot && mc.screen == null && mc.level?.getEntity(sled.id) != null) {
                Screenshot.takeScreenshot(mc.mainRenderTarget).use { it.writeToFile(Path.of("aerosani.png")) }
                shot = true
            }
        }
    }

    fun client(mc: Minecraft) {
        if (mc.screen == null && mc.overlay == null) ready = true
        if (ticks >= 282) {
            check(shot)
            println("SUITE DONE positions")
            mc.stop()
        }
    }

    fun server(p: ServerPlayer) {
        if (!ready) return
        fun command(s: String) = p.server.commands.performPrefixedCommand(p.createCommandSourceStack().withPermission(4), s)
        val level = p.serverLevel()
        when (++ticks) {
            1 -> {
                p.connection.teleport(0.5, -60.0, 0.5, 0f, 4f)
                command("svotrigger demo 2")
                check(MatchRuntimeAccess.currentOrNull()?.getOngoingGameOrNull() != null)
                check(SvoTeamResolver.resolve(p).teamId == "blue")
            }
            8 -> {
                val id = "aerosani:nkl_26"
                check(BuiltInRegistries.ITEM.containsKey(ResourceLocation.parse(id)))
                sled = checkNotNull(EntityType.byString(id).orElseThrow().create(level))
                sled.moveTo(0.5, -60.0, 6.5, 122f, 0f)
                check(level.addFreshEntity(sled))
                p.connection.teleport(0.5, -60.0, 0.5, 0f, 5f)
                println("SUITE PASS sled-spawn")
            }
            80 -> {
                check(shot && sled.isAlive)
                check(p.startRiding(sled, true))
                println("SUITE PASS sled-mounted")
            }
            130 -> {
                p.stopRiding()
                command("svotrigger switch @s spectators")
                check(SvoTeamResolver.resolve(p).observer)
                println("SUITE PASS positions-observer")
            }
            177 -> {
                command("svotrigger switch @s red")
                check(SvoTeamResolver.resolve(p).teamId == "red")
                p.connection.teleport(-12.125, -60.0, 9.75, 0f, 0f)
                println("SUITE PASS positions-side")
            }
            232 -> {
                command("svotrigger stop")
                check(MatchRuntimeAccess.currentOrNull()?.getOngoingGameOrNull() == null)
                println("SUITE PASS positions-end")
            }
        }
    }
}
