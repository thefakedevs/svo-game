package dev.svocraft.test

import net.minecraft.client.Minecraft
import net.minecraft.client.Screenshot
import net.minecraft.client.gui.components.AbstractWidget
import net.minecraft.client.gui.components.Checkbox
import net.minecraft.client.gui.screens.*
import net.minecraft.client.gui.screens.options.OptionsScreen
import net.minecraft.core.BlockPos
import net.minecraft.core.component.DataComponents
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.entity.player.Player
import net.minecraft.world.level.GameRules
import net.minecraft.world.level.GameType
import net.neoforged.bus.api.SubscribeEvent
import net.neoforged.fml.common.Mod
import net.neoforged.neoforge.client.event.*
import net.neoforged.neoforge.common.NeoForge
import org.lwjgl.glfw.GLFW
import ru.lavafrai.svogame.score.Registration
import ru.lavafrai.svogame.score.blocks.SvoShopBlockEntity
import ru.lavafrai.svogame.score.config.SvoShopClientConfig
import ru.lavafrai.svogame.score.config.SvoShopCommonConfig
import ru.lavafrai.svogame.score.economy.*
import ru.lavafrai.svogame.score.gui.*
import ru.lavafrai.svogame.score.loadout.*
import ru.lavafrai.svogame.score.network.SvoShopNetwork
import ru.lavafrai.svogame.score.network.packets.LoadoutActionPacket
import java.nio.file.Path

/** Disposable world only. Drive the real menus, death packets and vanilla render target. */
@Mod("loadoutprobe")
class LoadoutProbe {
    init {
        check(java.lang.Boolean.getBoolean("svo.suite.loadout"))
        NeoForge.EVENT_BUS.register(this)
    }

    private val mc get() = Minecraft.getInstance()
    private var opened = false
    private var age = 0
    private var step = 0
    private var wait = 0
    private var done = false
    @Volatile private var failed = false
    @Volatile private var pending = false
    private var pointer = -1 to -1
    private val spawn = BlockPos(136, 85, -165)
    private val pos = spawn.offset(2, 0, 0)

    private fun fail(t: Throwable) {
        println("LOADOUT FAIL step=$step " + t.stackTraceToString())
        failed = true
    }

    private fun next(delay: Int = 9) {
        step++
        age = 0
        wait = delay
        println("LOADOUT step $step")
    }

    private fun server(action: (ServerPlayer) -> Unit) {
        val server = checkNotNull(mc.singleplayerServer)
        pending = true
        server.execute {
            try { action(checkNotNull(server.playerList.getPlayerByName("SvoPackDemo"))) }
            catch (t: Throwable) { fail(t) }
            finally { pending = false }
        }
    }

    private fun open(player: ServerPlayer) {
        val be = checkNotNull(player.serverLevel().getBlockEntity(pos) as? SvoShopBlockEntity)
        check(player.openMenu(be, pos).isPresent)
    }

    private fun buy(player: ServerPlayer, id: String) {
        val product = ShopConfigManager.getConfiguredTabs().flatMap { it.products }.single { it.id == id }
        check(ShopTransactionService.processTransaction(player, product, player.serverLevel()) == ShopTransactionResult.Success)
    }

    private fun setup(player: ServerPlayer) {
        val level = player.serverLevel()
        check(SvoShopCommonConfig.offerLoadoutsOnRespawn.get())
        player.persistentData.getCompound(Player.PERSISTED_NBT_TAG).remove("svoshop:loadouts")
        LifePurchaseLimits.reset(player)
        level.gameRules.getRule(GameRules.RULE_DO_IMMEDIATE_RESPAWN).set(true, player.server)
        level.gameRules.getRule(GameRules.RULE_KEEPINVENTORY).set(false, player.server)
        level.gameRules.getRule(GameRules.RULE_DOMOBSPAWNING).set(false, player.server)
        level.gameRules.getRule(GameRules.RULE_DAYLIGHT).set(false, player.server)
        level.setDayTime(3350)
        level.setWeatherParameters(12000, 0, false, false)
        val board = player.scoreboard
        board.addPlayerToTeam(player.scoreboardName, board.getPlayerTeam("blue") ?: board.addPlayerTeam("blue"))
        player.setGameMode(GameType.SURVIVAL)
        player.isInvulnerable = false
        player.inventory.clearContent()
        player.inventory.selected = 0
        player.setRespawnPosition(level.dimension(), spawn, 155f, true, false)
        player.connection.teleport(136.5, 85.1, -164.5, 155f, 1f)
        level.setBlockAndUpdate(pos, Registration.SVO_SHOP_BLOCK.defaultBlockState())
        PlayerBalanceManager.get(level).setBalance(player.uuid, 9000)
        println("LOADOUT setup ${ShopConfigManager.getConfiguredTabs().size} tabs")
    }

    private fun kill(p: ServerPlayer) {
        p.inventory.clearContent()
        p.kill()
    }

    private fun click(x: Int, y: Int) {
        val screen = checkNotNull(mc.screen)
        screen.mouseClicked(x.toDouble(), y.toDouble(), 0)
        screen.mouseReleased(x.toDouble(), y.toDouble(), 0)
    }
    private fun shot(name: String) {
        Screenshot.takeScreenshot(mc.mainRenderTarget).use { it.writeToFile(Path.of("shots", "$name.png")) }
        println("LOADOUT shot $name")
    }

    @SubscribeEvent
    fun render(event: ScreenEvent.Render.Pre) {
        if (event.screen !is SvoShopScreen && event.screen !is RespawnLoadoutScreen && event.screen !is OptionsScreen) return
        event.isCanceled = true
        event.screen.renderWithTooltip(event.guiGraphics, pointer.first, pointer.second, event.partialTick)
    }

    @SubscribeEvent
    fun client(event: ClientTickEvent.Post) {
        if (done) return
        if (failed || (step == 48 && !pending)) {
            done = true
            if (!failed) println("LOADOUT PASS complete")
            if (mc.level != null) { mc.level!!.disconnect(); mc.disconnect() }
            mc.stop()
            return
        }
        try {
            if (!opened && mc.screen is TitleScreen && mc.overlay == null) {
                check(mc.user.name == "SvoPackDemo")
                opened = true
                mc.options.pauseOnLostFocus = false
                GLFW.glfwHideWindow(mc.window.window)
                SvoShopClientConfig.setVisible(true)
                mc.createWorldOpenFlows().openWorld("Preview", mc::stop)
                return
            }
            if (!opened || pending) return
            if (mc.screen is DeathScreen) { mc.player?.respawn(); return }
            if (mc.screen is PauseScreen) mc.setScreen(null)
            if (mc.player == null || mc.overlay != null) return
            mc.gui.chat.clearMessages(false)
            mc.toasts.clear()
            if (++age % 60 == 0) println("LOADOUT waiting $step ${mc.screen?.javaClass?.simpleName} bal=${SvoShopClientState.latestBalance}")
            check(age < 240) { "Timed out ${mc.screen}" }
            if (age < wait) return
            run()
        } catch (t: Throwable) { fail(t) }
    }

    private fun run() {
        val shop = mc.screen as? SvoShopScreen
        val popup = mc.screen as? RespawnLoadoutScreen
        val snapshot = shop?.menu?.currentSnapshot()
        if (snapshot?.loading == true) return
        val view = snapshot?.loadouts
        val bal = SvoShopClientState.latestBalance
        val x = mc.window.guiScaledWidth / 2
        val y = mc.window.guiScaledHeight / 2
        fun book() {
            check(snapshot!!.tabs.last().id == LOADOUT_TAB) { snapshot.tabs.map { it.id } }
            click(shop.guiLeft + 190, shop.guiTop + 135)
        }
        fun canReplace() = shop!!.children().filterIsInstance<AbstractWidget>()
            .any { it.message.string == "Заменить" && it.visible && it.active }
        when (step) {
            0 -> { if (mc.screen != null) return; server(::setup); next(38) }
            1 -> { server(::open); next() }
            2 -> {
                if (shop == null) return
                println("LOADOUT tabs " + snapshot!!.tabs.map { it.id + "=" + it.totalEntries })
                shot("shop")
                click(shop.guiLeft + 33, shop.guiTop + 26)
                next()
            }
            3 -> { if (bal != 5000) return; book(); next() }
            4 -> {
                if (view == null) return
                check(view.current.price == 4000 && !view.hasSaved)
                pointer = x + 40 to shop.guiTop + 62
                next()
            }
            5 -> { shot("save"); click(pointer.first, pointer.second); pointer = -1 to -1; next() }
            6 -> {
                if (view?.saved?.price != 4000) return
                println("LOADOUT PASS saved AK12 via shop")
                shop.onClose()
                next()
            }
            7 -> { server(::kill); next(18) }
            8 -> {
                if (popup == null) return
                shot("same")
                popup.keyPressed(GLFW.GLFW_KEY_ESCAPE, 0, 0)
                next()
            }
            9 -> {
                check(mc.screen == null && bal == 5000)
                server { p ->
                    check(LoadoutHistory.current(p).isEmpty() && LoadoutHistory.saved(p).first().id == "ak12")
                    buy(p, "rifleman")
                    buy(p, "medical_kit")
                    repeat(2) { buy(p, "m18_smoke_grenade") }
                }
                next()
            }
            10 -> { check(bal == 4500); server(::kill); next(26) }
            11 -> {
                if (popup == null) return
                shot("respawn")
                pointer = x + 14 to y - 28
                next()
            }
            12 -> { shot("saved"); pointer = x + 20 to y - 11; next() }
            13 -> {
                shot("last")
                val box = popup!!.children().filterIsInstance<Checkbox>().single()
                click(box.x + 5, box.y + 5)
                check(!SvoShopClientConfig.showOnRespawn.get())
                click(pointer.first, pointer.second)
                pointer = -1 to -1
                next(18)
            }
            14 -> {
                check(mc.screen == null && bal == 4000) { "buy last: $bal" }
                server { p ->
                    check(LoadoutHistory.current(p) == LoadoutHistory.last(p))
                    check(p.mainHandItem.get(DataComponents.CUSTOM_DATA)!!.copyTag().getString("GunId") == "tacz:ak74m")
                    check(p.inventory.armor.any { !it.isEmpty })
                    println("LOADOUT PASS repeat 500 with armor and weapons")
                    kill(p)
                }
                next(36)
            }
            15 -> {
                check(mc.screen == null)
                mc.setScreen(OptionsScreen(PauseScreen(true), mc.options))
                next()
            }
            16 -> {
                shot("options-off")
                val btn = mc.screen!!.children().filterIsInstance<AbstractWidget>().single { "Быстрый закуп" in it.message.string }
                click(btn.x + 10, btn.y + 9)
                check(SvoShopClientConfig.showOnRespawn.get())
                next()
            }
            17 -> { shot("options"); mc.setScreen(null); next() }
            18 -> {
                server { p -> buy(p, "ak74m"); buy(p, "hand_grenade"); open(p) }
                next()
            }
            19 -> { if (shop == null) return; book(); next() }
            20 -> {
                if (view == null) return
                check(view.saved.price == 4000 && view.last.price == 500 && view.current.price == 450)
                shot("tab")
                pointer = x + 30 to shop.guiTop + 26
                next()
            }
            21 -> {
                shot("short")
                pointer = -1 to -1
                click(x + 24, shop!!.guiTop + 62)
                next()
            }
            22 -> {
                shot("replace")
                shop!!.keyPressed(GLFW.GLFW_KEY_ESCAPE, 0, 0)
                check(mc.screen === shop)
                next()
            }
            23 -> { click(x + 24, shop!!.guiTop + 62); next() }
            24 -> { if (!canReplace()) return; click(x - 35, shop!!.guiTop + 60); next() }
            25 -> {
                if (view?.saved?.price != 450) return
                println("LOADOUT PASS overwrite/cancel, vanilla options, hidden during one respawn")
                shop.onClose()
                next()
            }
            26 -> { server(::kill); next(20) }
            27 -> {
                if (popup == null) return
                click(x, y - 28)
                next(12)
            }
            28 -> {
                check(bal == 3100) { "buy saved: $bal" }
                server { p ->
                    check(LoadoutHistory.current(p).map { it.id } == listOf("ak74m", "hand_grenade"))
                    println("LOADOUT PASS repeat saved 450")
                    SvoShopCommonConfig.offerLoadoutsOnRespawn.set(false)
                    kill(p)
                }
                next(36)
            }
            29 -> {
                check(mc.screen == null && mc.player!!.isAlive && SvoShopClientConfig.showOnRespawn.get())
                println("LOADOUT PASS server disabled while client enabled")
                server(::open)
                next()
            }
            30 -> { if (shop == null) return; book(); next() }
            31 -> {
                if (view == null) return
                check(view.saved.price == 450 && view.current.status == LoadoutStatus.EMPTY)
                click(x + 24, shop.guiTop + 26)
                // A duplicated click on an old quote must never bill or deliver twice.
                SvoShopNetwork.sendToServer(LoadoutActionPacket(view.token, LoadoutAction.BUY_SAVED))
                next(18)
            }
            32 -> {
                check(view?.current?.status == LoadoutStatus.DUPLICATE && bal == 2650)
                check(mc.player!!.inventory.items.filter { !it.isEmpty }.size == 2)
                println("LOADOUT PASS manual rebuy with server popup disabled and replayed packet")
                shop.onClose()
                next()
            }
            33 -> {
                server { p ->
                    SvoShopCommonConfig.offerLoadoutsOnRespawn.set(true)
                    buy(p, "medical_kit")
                    kill(p)
                }
                next(22)
            }
            34 -> {
                if (popup == null) return
                mc.options.guiScale().set(4)
                mc.resizeDisplay()
                next()
            }
            35 -> {
                check(popup != null)
                pointer = x + 18 to y - 28
                next()
            }
            36 -> {
                shot("large-gui")
                popup!!.onClose()
                mc.options.guiScale().set(3)
                mc.resizeDisplay()
                next()
            }
            37 -> {
                server { p ->
                    buy(p, "rifleman")
                    buy(p, "medical_kit")
                    repeat(2) { buy(p, "m18_smoke_grenade") }
                    open(p)
                }
                next()
            }
            38 -> { if (shop == null) return; book(); next() }
            39 -> {
                if (view == null) return
                check(view.current.price == 500 && view.current.weapon.contains("74"))
                server { p ->
                    // Same inventory as the playtest: discarded rifle, ammo, bread and medkit.
                    val smoke = p.inventory.items.single { itemKey(it) == "superbwarfare:m18_smoke_grenade" }
                    check(smoke.count == 2)
                    p.inventory.items.clear()
                    p.inventory.setItem(0, smoke)
                    p.inventory.setChanged()
                }
                next(14)
            }
            40 -> {
                if (view?.current?.price != 350) return
                check(view.current.weapon.isEmpty() && view.current.highlights.none { "АК" in it.string })
                check(view.current.highlights.any { "Панама" in it.string })
                pointer = x + 24 to shop.guiTop + 62
                next()
            }
            41 -> {
                shot("inventory-only")
                click(pointer.first, pointer.second)
                pointer = -1 to -1
                next()
            }
            42 -> {
                if (!canReplace()) return
                shot("no-gun-replace")
                click(x - 35, shop!!.guiTop + 60)
                next()
            }
            43 -> {
                if (view?.saved?.price != 350) return
                check(view.saved.weapon.isEmpty())
                shop.onClose()
                next()
            }
            44 -> { server(::kill); next(20) }
            45 -> { if (popup == null) return; pointer = x + 15 to y - 28; next() }
            46 -> {
                shot("no-gun-saved")
                click(pointer.first, pointer.second)
                next(16)
            }
            47 -> {
                check(mc.screen == null && bal == 1600) { "saved inventory balance: $bal" }
                server { p ->
                    check(p.inventory.items.count { !it.isEmpty } == 1)
                    check(p.inventory.getItem(0).count == 2 && itemKey(p.inventory.getItem(0)) == "superbwarfare:m18_smoke_grenade")
                    check(itemKey(p.inventory.armor[3]) == "warbornrenewed:panama-green")
                    check(LoadoutHistory.last(p).first().id == "rifleman")
                    println("LOADOUT PASS live inventory changes, no weapon label, two smokes and hat for 350")
                }
                next()
            }
        }
    }
}
