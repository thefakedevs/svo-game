package dev.svocraft.test

import com.atsuishio.superbwarfare.event.ClientEventHandler as Sbw
import com.atsuishio.superbwarfare.init.ModItems
import com.atsuishio.superbwarfare.item.misc.MonitorItem
import com.atsuishio.superbwarfare.tools.NBTTool
import com.atsuishio.superbwarfare.tools.CustomExplosion
import com.atsuishio.superbwarfare.tools.ParticleTool
import com.mojang.blaze3d.platform.NativeImage
import com.mojang.blaze3d.systems.RenderSystem
import com.tacz.guns.api.client.gameplay.IClientPlayerGunOperator
import com.tacz.guns.client.gameplay.LocalPlayerDataHolder
import com.tacz.guns.api.item.IGun
import com.tacz.guns.api.item.attachment.AttachmentType
import com.tacz.guns.api.item.builder.AttachmentItemBuilder
import com.tacz.guns.api.item.builder.GunItemBuilder
import com.tacz.guns.api.item.gun.FireMode
import dev.krutlexik.skyfront.compat.sbw.SbwMonitor
import dev.krutlexik.skyfront.drone.MonitorControlEvents
import dev.krutlexik.skyfront.drone.client.DroneControl
import dev.krutlexik.skyfront.drone.entity.DroneEntity
import dev.krutlexik.skyfront.entity.ShahedEntity
import net.minecraft.client.CameraType
import net.minecraft.client.Minecraft
import net.minecraft.client.Screenshot
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.network.chat.contents.TranslatableContents
import net.minecraft.resources.ResourceLocation
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.Difficulty
import net.minecraft.world.InteractionHand.MAIN_HAND
import net.minecraft.world.entity.Entity
import net.minecraft.world.item.ItemStack
import net.minecraft.world.level.GameRules
import net.neoforged.bus.api.EventPriority
import net.neoforged.neoforge.client.event.CustomizeGuiOverlayEvent
import net.neoforged.neoforge.client.event.RenderFrameEvent
import net.neoforged.neoforge.client.event.RenderGuiEvent
import net.neoforged.neoforge.common.NeoForge
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent
import ru.lavafrai.svogame.gameMod.common.client.SvoHudVisibility
import ru.lavafrai.svogame.gameMod.trigger.TriggerHudPacket
import ru.lavafrai.svogame.gameMod.trigger.TriggerMode
import ru.lavafrai.svogame.gameMod.trigger.client.TriggerHud
import ru.lavafrai.svogame.gameMod.trigger.client.TriggerHudSettings
import ru.lavafrai.svogame.score.economy.PlayerBalanceManager
import ru.lavafrai.svogame.score.gui.SvoShopClientState
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption.APPEND

/** Real first-person render passes, only in the isolated demo world. No player account or profile writes. */
object TriggerViewProbe {
    private enum class Scene(val hide: Boolean = false) {
        PREP, EARLY, FINAL, RIFLE, IRON, DOT, ACOG(true), M4, RPG, IGLA(true), JAVELIN(true),
        TRUCK, HELI, TANK, GUNNER(true), ABRAMS, IDLE, MONITOR(true), FPV(true), THERMAL(true), RETURN,
        WALLET, WALLET_SCOPE(true), WALLET_RPG, WALLET_TANK, WALLET_FPV(true), WALLET_BACK,
        SHAHED, FLAMINGO
    }
    private val effects = java.lang.Boolean.getBoolean("svo.suite.effects")
    private val nightWall = java.lang.Boolean.getBoolean("svo.suite.nightWall")
    private val standardScenes = Scene.entries.takeWhile { it <= Scene.WALLET_BACK }
    private val blastScenes = if (nightWall) listOf(Scene.SHAHED, Scene.FLAMINGO)
        else listOf(Scene.RIFLE, Scene.ACOG, Scene.M4, Scene.RPG, Scene.TANK,
        Scene.GUNNER, Scene.SHAHED, Scene.FLAMINGO)
    private fun samples(scene: Scene) = if (nightWall)
        (0..20).toList() + listOf(25, 30, 40, 50, 60, 75, 95, 120, 150, 200)
    else if (scene >= Scene.SHAHED)
        listOf(0, 1, 2, 3, 4, 5, 7, 9, 12, 15, 20, 25, 30, 40, 50, 60, 75, 95, 120, 150)
    else listOf(0, 1, 3, 5, 9, 15, 25, 45, 70)
    @Volatile private var blastAt = -1
    @Volatile private var armed = false
    private data class Mode(val width: Int, val height: Int, val scale: Int)
    private val regular = Mode(1920,1080,2)
    private val modes = listOf(Mode(1920,1080,1), regular, Mode(1920,1080,3), Mode(1920,1080,4),
        Mode(1280,720,2), Mode(1280,720,3), Mode(1024,768,3))
    private fun modes(s: Scene) = if (s <= Scene.FINAL) listOf(regular) else modes
    private val data = Path.of("views.tsv")
    @Volatile private var enabled = false
    @Volatile private var current: Scene? = null
    @Volatile private var complete: Scene? = null
    @Volatile private var elapsed = 0
    private val issues = linkedSetOf<String>()
    private var thermalRequested = false
    private var ready = 0
    private var frame = 0
    private var slot = 0
    private var shots = 0
    private var spawned: Entity? = null
    private var timer = ""
    private var ticket: Mode? = null
    private var under: NativeImage? = null
    private var before: NativeImage? = null
    private val mc get() = Minecraft.getInstance()

    private fun equip(p: ServerPlayer, scene: Scene) {
        val level = p.serverLevel()
        val old = spawned
        if (old is DroneEntity) old.releaseControl(false)
        p.stopRiding()
        old?.discard()
        spawned = null
        p.connection.teleport(1.5,-60.0,0.5,-7f,3f)
        fun create(key: String, y: Double = -59.9, z: Double = 0.5): Entity {
            val entity = checkNotNull(BuiltInRegistries.ENTITY_TYPE.get(ResourceLocation.parse(key)).create(level))
            entity.moveTo(0.5, y, z, 0f, 0f)
            check(level.addFreshEntity(entity))
            spawned = entity
            return entity
        }
        fun rifle(scope: Boolean, sight: String = "scope_acog_ta31"): ItemStack {
            val stack = GunItemBuilder.create().setId(ResourceLocation.parse("tacz:ak47")).setCount(1)
                .setFireMode(FireMode.AUTO).setAmmoCount(29).setAmmoInBarrel(true).build(p.registryAccess())
            if (scope) {
                val gun = checkNotNull(IGun.getIGunOrNull(stack))
                val id = ResourceLocation.parse("tacz:$sight")
                val addon = AttachmentItemBuilder.create().setCount(1).setId(id).build()
                check(gun.allowAttachment(stack, addon))
                gun.installAttachment(p.registryAccess(),stack,addon)
                check(gun.getAttachmentId(stack, AttachmentType.SCOPE) == id)
            }
            return stack
        }
        val stack = when (scene) {
            Scene.IRON, Scene.RIFLE, Scene.RETURN, Scene.WALLET, Scene.WALLET_BACK,
            Scene.SHAHED, Scene.FLAMINGO -> rifle(false)
            Scene.DOT -> rifle(true,"sight_1p87")
            Scene.ACOG, Scene.WALLET_SCOPE -> rifle(true)
            Scene.M4 -> ItemStack(ModItems.M_4.get())
            Scene.RPG, Scene.WALLET_RPG -> ItemStack(ModItems.RPG.get())
            Scene.IGLA -> ItemStack(ModItems.IGLA_9K38.get())
            Scene.JAVELIN -> ItemStack(ModItems.JAVELIN.get())
            Scene.TRUCK, Scene.HELI, Scene.TANK, Scene.ABRAMS, Scene.GUNNER, Scene.WALLET_TANK -> {
                val key = when(scene) {
                    Scene.TRUCK -> "superbwarfare:truck"
                    Scene.HELI -> "superbwarfare:ah_6"
                    Scene.TANK, Scene.GUNNER, Scene.WALLET_TANK -> "superbwarfare:t_90a"
                    else -> "mcsp:m1a2"
                }
                check(p.startRiding(create(key),true))
                ItemStack.EMPTY
            }
            Scene.IDLE, Scene.MONITOR -> {
                val drone = create("superbwarfare:drone",-58.0,3.5)
                val screen = ItemStack(ModItems.MONITOR.get())
                val tag = NBTTool.getTag(screen)
                MonitorItem.link(tag,drone.stringUUID)
                NBTTool.saveTag(screen,tag)
                screen
            }
            Scene.FPV, Scene.WALLET_FPV, Scene.THERMAL -> {
                val id = if (scene != Scene.THERMAL) "fpv_drone" else "thermal_drone"
                val drone = create("skyfront:$id",-58.5,3.5) as DroneEntity
                drone.charge = 1f
                val screen = SbwMonitor.newMonitor()
                SbwMonitor.link(screen,drone)
                check(SbwMonitor.isLinkedTo(screen,drone))
                screen
            }
            else -> return
        }
        p.setItemInHand(MAIN_HAND, stack)
    }

    /** A disposable level with fixed sight lines for direct comparisons across renderers. */
    private fun effectsServer(p: ServerPlayer) {
        val scene = current
        val level = p.serverLevel()
        if (scene == null) {
            p.server.setDifficulty(Difficulty.PEACEFUL, true)
            p.server.gameRules.getRule(GameRules.RULE_DAYLIGHT).set(false, p.server)
            level.dayTime = if (nightWall) 18000L else 5000L
            p.connection.teleport(.5, -60.0, .5, 0f, 0f)
            fun command(line: String) = p.server.commands.performPrefixedCommand(p.createCommandSourceStack().withPermission(4), line)
            command("svotrigger demo 3")
            command("svotrigger skipprep")
            if (nightWall) {
                command("weather clear")
                command("fill -10 -60 -4 12 -51 -4 minecraft:stone_bricks")
                command("fill -2 -59 -4 4 -57 -4 minecraft:white_concrete")
                command("fill -6 -60 -3 8 -60 -3 minecraft:polished_andesite")
            } else for ((id, x) in listOf("mcsp:m1a2" to -4.5, "superbwarfare:truck" to 10.5)) {
                val entity = checkNotNull(BuiltInRegistries.ENTITY_TYPE.get(ResourceLocation.parse(id)).create(level))
                entity.moveTo(x, -59.9, 16.5, 90f, 0f)
                entity.isInvulnerable = true
                check(level.addFreshEntity(entity))
            }
        } else if (complete != scene) {
            check(++elapsed < 500) { "Timed out on effects $scene" }
            if (armed && blastAt < 0) {
                val point = net.minecraft.world.phys.Vec3(3.0, -58.7, 14.5)
                if (scene >= Scene.SHAHED) {
                    // Use the mod's own visual event in this temporary demo world. No input or flight simulation.
                    val flamingo = scene == Scene.FLAMINGO
                    val id = if (flamingo) "skyfront:flamingo_missile" else "skyfront:shahed"
                    val entity = BuiltInRegistries.ENTITY_TYPE.get(ResourceLocation.parse(id)).create(level) as ShahedEntity
                    check(entity.isFlamingo == flamingo)
                    val z = if (nightWall) 32.5 else if (flamingo) 68.5 else 43.5
                    entity.moveTo(if (nightWall) 1.5 else 1.5 + .122 * z, -59.5, z, 0f, 0f)
                    check(level.addFreshEntity(entity))
                    ShahedEntity::class.java.getDeclaredMethod("explode").apply {
                        isAccessible = true
                        invoke(entity)
                    }
                    println("SUITE Skyfront effect $id")
                } else if (scene == Scene.M4) {
                    level.explode(null, point.x, point.y, point.z, 3.5f, net.minecraft.world.level.Level.ExplosionInteraction.NONE)
                } else {
                    CustomExplosion.Builder(p).position(point).particlePosition(point).damage(0f).radius(4f)
                        .keepBlock().withParticleType(if (scene == Scene.RPG) ParticleTool.ParticleType.LARGE
                            else ParticleTool.ParticleType.MEDIUM).explode()
                }
                blastAt = elapsed
            }
            return
        }
        val next = blastScenes.getOrNull(if (scene == null) 0 else blastScenes.indexOf(scene) + 1) ?: return
        elapsed = 0
        armed = false
        blastAt = -1
        equip(p, next)
        if (next >= Scene.SHAHED) {
            if (nightWall) {
                p.setItemInHand(MAIN_HAND, ItemStack.EMPTY)
                p.connection.teleport(1.5, -60.0, .5, 180f, 0f)
            } else p.connection.teleport(1.5, -60.0, .5, -7f, -9f)
            p.connection.resetPosition()
        }
        current = next
    }

    private fun captureEffect(scene: Scene) {
        if (elapsed < (if (nightWall) 95 else 38) || mc.screen != null || mc.overlay != null) return
        val name = scene.name.lowercase()
        val samples = samples(scene)
        val tick = if (slot == 0) -1 else samples[slot - 1]
        if (tick >= 0 && (blastAt < 0 || elapsed - blastAt < tick)) return
        if (nightWall) {
            check(mc.player!!.lookAngle.z < -.999) { "Camera must face the wall away from the effect" }
            check(mc.level!!.dayTime % 24000L == 18000L)
        }
        if (scene == Scene.TANK || scene == Scene.GUNNER) check(mc.player!!.isPassenger)
        if (scene == Scene.ACOG) check(IClientPlayerGunOperator.fromLocalPlayer(mc.player!!).getClientAimingProgress(1f) > .9f)
        Screenshot.takeScreenshot(mc.mainRenderTarget).use { image ->
            check(PixelAudit.hasPicture(image)) { "Blank $scene at $tick" }
            image.writeToFile(Path.of("blast-$name-${if (tick < 0) "before" else tick}.png"))
        }
        if (slot++ == 0) armed = true
        if (slot > samples.size) {
            println("SUITE PASS effects-$name")
            slot = 0
            complete = scene
            if (scene == blastScenes.last()) {
                println("SUITE DONE effects")
                mc.stop()
            }
        }
    }

    fun server(p: ServerPlayer) {
        if (!enabled) return
        if (effects) return effectsServer(p)
        val scene = current
        val server = p.server
        fun cmd(s: String) = server.commands.performPrefixedCommand(p.createCommandSourceStack().withPermission(4),s)
        if (scene != null && scene != complete) {
            check(++elapsed < 650) { "Timed out $scene at scale $slot, timer=$timer, camera=${p.vehicle}" }
            if (elapsed == 32 && scene == Scene.GUNNER) check(p.vehicle === spawned) { "SBW seat lost ${p.vehicle} $spawned" }
            if (elapsed == 9) when(scene) {
                Scene.FPV, Scene.WALLET_FPV, Scene.THERMAL -> {
                    MonitorControlEvents.onUseMonitor(PlayerInteractEvent.RightClickItem(p,MAIN_HAND))
                    check((spawned as DroneEntity).isControlledBy(p))
                }
                Scene.MONITOR -> {
                    p.mainHandItem.use(p.serverLevel(),p,MAIN_HAND)
                    check(NBTTool.getTag(p.mainHandItem).getBoolean(MonitorItem.USING))
                }
                else -> Unit
            }
            return
        }
        val next = standardScenes.getOrNull((scene?.ordinal ?: -1) + 1) ?: return
        when(next) {
            Scene.PREP -> {
                server.setDifficulty(Difficulty.PEACEFUL, true)
                server.gameRules.getRule(GameRules.RULE_DO_IMMEDIATE_RESPAWN).set(true, server)
                server.gameRules.getRule(GameRules.RULE_DAYLIGHT).set(false, server)
                p.connection.teleport(0.5,-60.0,0.5,0f,0f)
                cmd("svotrigger demo 3")
                check(!TriggerMode.inBattle())
                TriggerHudPreview.stage(p, preview = false)
            }
            Scene.EARLY -> {
                cmd("svotrigger skipprep")
                check(TriggerMode.inBattle())
            }
            Scene.FINAL -> Unit
            Scene.WALLET -> {
                cmd("svotrigger stop")
                cmd("title @a clear")
                PlayerBalanceManager.get(p.serverLevel()).setBalance(p.uuid, -20000)
                equip(p,next)
            }
            else -> equip(p,next)
        }
        elapsed = 0
        println("SUITE view $next")
        current = next
    }

    fun client(game: Minecraft) {
        val player = game.player ?: return
        if (!enabled && game.overlay == null && game.screen == null && ++ready > 30) {
            mc.options.hideGui = false
            enabled = true
        }
        if (complete == Scene.WALLET_BACK) {
            check(shots == standardScenes.sumOf { modes(it).size })
            if (issues.isNotEmpty()) {
                println("SUITE FAIL views $issues")
                game.stop()
                return
            }
            println("SUITE PASS views-matrix $shots frames, ${modes.size} display modes")
            println("SUITE DONE trigger-views")
            game.stop()
            return
        }
        val scene = current ?: return
        if (scene == complete || elapsed < 5) return
        game.gui.chat.clearMessages(false)
        game.toasts.clear()
        if (scene !in listOf(Scene.FPV, Scene.WALLET_FPV, Scene.THERMAL, Scene.MONITOR)) game.options.cameraType = CameraType.FIRST_PERSON
        val aim = scene == Scene.IRON || scene == Scene.DOT || scene == Scene.ACOG || scene == Scene.WALLET_SCOPE
        val operator = IClientPlayerGunOperator.fromLocalPlayer(player)
        if (operator.isAim != aim) operator.aim(aim)
        if (elapsed == 24 && aim) println("SUITE aim active=${operator.isAim} amount=${operator.getClientAimingProgress(1f)}")
        Sbw.zoom = scene == Scene.IGLA || scene == Scene.JAVELIN
        Sbw.zoomVehicle = scene == Scene.GUNNER
        if (scene == Scene.THERMAL && !thermalRequested && elapsed >= 18 && DroneControl.isActive()) {
            DroneControl.toggleThermal()
            thermalRequested = true
        }
        if (effects || elapsed < 24) return
        val mode = modes(scene)[slot]
        if (ticket != mode) {
            if (mc.window.width != mode.width || mc.window.height != mode.height)
                mc.window.setWindowed(mode.width,mode.height)
            mc.options.guiScale().set(mode.scale)
            mc.resizeDisplay()
            ticket = mode
            frame = 0
        }
    }

    fun register() {
        Files.writeString(data,"scene\twidth\theight\tscale\thidden\tflag\tcash\totherHudPixels\tbaselinePixels\ttimer\n")
        NeoForge.EVENT_BUS.addListener<CustomizeGuiOverlayEvent.BossEventProgress>(EventPriority.HIGHEST) { e ->
            val name = e.bossEvent.name.contents as? TranslatableContents ?: return@addListener
            if (name.key == TriggerHudPacket.PREPARATION_KEY || name.key == TriggerHudPacket.BATTLE_KEY)
                timer = e.bossEvent.name.string
        }
        NeoForge.EVENT_BUS.addListener<RenderFrameEvent.Pre> {
            timer = ""
            // A hidden window cannot grab the real mouse. Drive the fully aimed end of the animation
            // in the actual mod renderer without taking focus or sending input to the user's desktop.
            val scene = current ?: return@addListener
            if (scene == complete || elapsed < 12) return@addListener
            if (scene == Scene.IRON || scene == Scene.DOT || scene == Scene.ACOG || scene == Scene.WALLET_SCOPE) {
                val data = IClientPlayerGunOperator.fromLocalPlayer(mc.player!!).dataHolder
                data.clientIsAiming = true
                data.clientAimingProgress = 1f
                LocalPlayerDataHolder.oldAimingProgress = 1f
            }
            if (scene == Scene.IGLA || scene == Scene.JAVELIN) {
                Sbw.zoom = true
                Sbw.zoomTime = 1.0
                Sbw.zoomPos = 1.0
            }
            if (scene == Scene.GUNNER) Sbw.zoomVehicle = true
        }
        NeoForge.EVENT_BUS.addListener<RenderGuiEvent.Pre>(EventPriority.HIGHEST) { event ->
            if (sampling()) {
                event.guiGraphics.flush()
                under?.close()
                under = Screenshot.takeScreenshot(mc.mainRenderTarget)
            }
        }
        NeoForge.EVENT_BUS.addListener<RenderGuiEvent.Post>(EventPriority.HIGHEST) { event ->
            if (sampling()) {
                event.guiGraphics.flush()
                before?.close()
                before = Screenshot.takeScreenshot(mc.mainRenderTarget)
            }
        }
        NeoForge.EVENT_BUS.addListener<RenderFrameEvent.Post> { capture() }
    }

    private fun sampling() = ticket != null && frame >= 5 && current != complete &&
        mc.screen == null && mc.overlay == null && current != Scene.FINAL
    private fun capture() {
        val scene = current ?: return
        if (scene == complete || mc.screen != null || mc.overlay != null) return
        if (effects) return captureEffect(scene)
        if (scene == Scene.PREP) check(TriggerHudSettings.highlight.get() == TriggerHudSettings.Highlight.FRAME)
        val mode = ticket ?: return
        if (mc.window.width != mode.width || mc.window.height != mode.height || mc.window.guiScale != mode.scale.toDouble()) return
        if (frame++ < 5) return
        // Some optics render intermediate buffers. Sample a complete GUI pass after a resize.
        if (scene != Scene.FINAL && before == null && !DroneControl.holdsTheScreen()) return
        when(scene) {
            Scene.PREP -> check(timer.startsWith("Подготовка"))
            Scene.EARLY -> check(timer.isEmpty()) { "Early timer $timer" }
            Scene.FINAL -> {
                if (timer.isEmpty()) return
                check(timer.endsWith("15:00")) { "First timer $timer" }
            }
            Scene.FPV, Scene.WALLET_FPV, Scene.THERMAL -> check(DroneControl.isActive())
            Scene.TRUCK, Scene.TANK, Scene.HELI, Scene.ABRAMS, Scene.GUNNER, Scene.WALLET_TANK -> if (!mc.player!!.isPassenger) {
                check(elapsed < 75) { "Not mounted for $scene: camera=${mc.cameraEntity}, tick=$elapsed" }
                return
            }
            Scene.ACOG, Scene.DOT, Scene.IRON, Scene.WALLET_SCOPE -> check(IClientPlayerGunOperator.fromLocalPlayer(mc.player!!).getClientAimingProgress(1f) > .9f)
            else -> Unit
        }
        check(TriggerHud.active == (scene < Scene.WALLET))
        val hidden = SvoHudVisibility.instruments(mc)
        if (hidden != scene.hide) {
            issues.add("visibility $scene")
            println("SUITE FAIL $scene: hidden=$hidden, Sbw=${Sbw.zoom}, ${Sbw.zoomPos}, camera=${mc.cameraEntity}, active=${DroneControl.isActive()}")
        }
        val wallet = checkNotNull(SvoShopClientState.balanceText)
        check(wallet.endsWith(" Ƶ") && '$' !in wallet)
        val name = scene.name.lowercase()
        val file = "view-$name-${mode.width}-${mode.scale}.png"
        Screenshot.takeScreenshot(mc.mainRenderTarget).use { image ->
            // The drone feed briefly clears its render target while changing resolutions.
            // A blank transition frame cannot demonstrate that the instruments were unobstructed.
            if (image.width != mode.width || image.height != mode.height || !PixelAudit.hasPicture(image)) return
            image.writeToFile(Path.of(file))
            val visible = scene == Scene.THERMAL || PixelAudit.streetVisible(image)
            if (!visible || (slot == 0 && mc.player!!.isPassenger)) {
                val camera = mc.gameRenderer.mainCamera
                println("SUITE camera $file eyes=${camera.position} yaw=${camera.yRot} pitch=${camera.xRot} " +
                    "far=${mc.gameRenderer.depthFar} distance=${mc.gameRenderer.renderDistance} " +
                    "fog=${camera.fluidInCamera} ${RenderSystem.getShaderFogStart()}..${RenderSystem.getShaderFogEnd()} " +
                    "rgb=${RenderSystem.getShaderFogColor().contentToString()} world=${under?.let(PixelAudit::streetVisible)} " +
                    "withHud=${before?.let(PixelAudit::streetVisible)}")
            }
            if (!visible) {
                under?.writeToFile(Path.of("world-$file"))
                issues.add("missing street $file")
                println("SUITE WARN missing street $file")
            }
            val stats = PixelAudit.measure(image,under,before,scene >= Scene.WALLET)
            if (!stats.expected(scene.hide, scene >= Scene.WALLET)) issues.add("pixels $file $stats")
            if (scene == Scene.HELI && mode.width == 1280 && mode.scale == 3) {
                under?.writeToFile(Path.of("world.png"))
                before?.writeToFile(Path.of("before-panel.png"))
            }
            val row = "$name\t${mode.width}\t${mode.height}\t${mode.scale}\t$hidden\t$stats\t$timer\n"
            Files.writeString(data,row,APPEND)
            println("SUITE VIEW $row")
        }
        under?.close()
        under = null
        before?.close()
        before = null
        shots++
        ticket = null
        if (++slot == modes(scene).size) {
            println("SUITE PASS views-$name")
            slot = 0
            complete = scene
        }
    }
}
