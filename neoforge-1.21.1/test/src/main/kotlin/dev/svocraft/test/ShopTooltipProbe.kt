package dev.svocraft.test

import com.google.gson.Gson
import com.tacz.guns.api.item.IGun
import net.minecraft.client.Minecraft
import net.minecraft.client.Screenshot
import net.minecraft.core.BlockPos
import net.minecraft.core.component.DataComponents
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.neoforged.fml.ModList
import net.neoforged.neoforge.client.ClientHooks
import net.minecraft.world.level.storage.LevelResource
import net.neoforged.neoforge.client.event.RenderTooltipEvent
import net.neoforged.neoforge.client.event.ScreenEvent
import net.neoforged.neoforge.common.NeoForge
import ru.lavafrai.svogame.score.Registration
import ru.lavafrai.svogame.score.blocks.SvoShopBlockEntity
import ru.lavafrai.svogame.score.economy.ShopConfig
import ru.lavafrai.svogame.score.economy.ShopConfigManager
import ru.lavafrai.svogame.score.economy.ShopProduct
import ru.lavafrai.svogame.score.economy.PlayerBalanceManager
import ru.lavafrai.svogame.score.gui.SvoShopScreen
import ru.lavafrai.svogame.score.network.SvoShopNetwork
import ru.lavafrai.svogame.score.network.packets.SvoShopActionPacket
import java.nio.file.Files
import java.nio.file.Path

/** Hover actual slots and observe the NeoForge components, including TaCZ's non-text gun panel. */
internal object ShopTooltipProbe {
    private val marker = DataComponents.HIDE_ADDITIONAL_TOOLTIP
    private val shots = listOf("kit", "claimed", "inventory", "gun")
    @Volatile private var start = false
    private var setupTicks = 0
    private var step = 0
    private var frames = 0
    private var ticks = 0
    private var capturing = false
    private var matched = false
    private var expected = emptyList<String>()
    private var lastInput = -1
    private var inputTick = 0
    private var oldVersion = 0L
    private var oldHand = ItemStack.EMPTY
    private var pageStep = 0
    private var pageTicks = 0
    private var firstOnSecond = ""

    fun server(p: ServerPlayer) {
        if (!start) return
        val pos = BlockPos(2, -60, 1)
        // Let the client acknowledge the teleport and block before exercising menu input.
        if (++setupTicks == 8) {
            check(p.openMenu(p.serverLevel().getBlockEntity(pos) as SvoShopBlockEntity, pos).isPresent)
            return
        }
        if (setupTicks != 1) return
        val path = p.server.getWorldPath(LevelResource.ROOT).resolve("svoshop.json")
        check(Files.notExists(path))
        val original = Files.readString(Path.of("tooltip-catalog.json"))
        val gson = Gson()
        val config = gson.fromJson(original, ShopConfig::class.java)
        val tabs = config.tabs!!
        val kit = tabs.first { it.id == "kits" }.products!!.first()
        val gun = tabs.first { it.id == "guns" }.products!!.first()
        val mixed = listOf(kit, gun, kit.copy(showItemTooltip = true), gun.copy(showItemTooltip = false))
        for (setting in listOf(null, false, true)) {
            val tab = tabs.first().copy(products = mixed, showItemTooltip = setting)
            Files.writeString(path, gson.toJson(ShopConfig(tabs = listOf(tab))))
            ShopConfigManager.load(p.server, "world")
            val products = ShopConfigManager.getConfiguredTabs().single().products
            check(products.map { !it.display.icon.has(marker) } == listOf(setting ?: false, setting ?: true, true, false))
            check(products.filterIsInstance<ShopProduct.ItemProduct>().none { it.grantItemStack.has(marker) })
        }
        Files.writeString(path, original)
        ShopConfigManager.load(p.server, "world")
        val kits = ShopConfigManager.getConfiguredTabs().single { it.id == "kits" }.products
        check(kits.size == 21 && kits.all { it.display.icon.has(marker) })
        val gear = tabs.single { it.id == "gear" }.products!!
        val supplies = tabs.single { it.id == "supplies" }.products!!
        check(gear.size == 27 && gear.last().id == "armor_plate")
        check((gear + supplies).none { it.id!!.endsWith("-sosna") })
        check(supplies.count { it.id!!.startsWith("ghillie-") && it.id!!.endsWith("-winter") } == 3)
        check(tabs.single { it.id == "ordnance" }.products!!.drop(3).take(4).map { it.id } ==
            listOf("gp25", "m203", "m_79", "grenade_40mm"))
        // The live gear tab fits on one page. Exercise paging only in this test world.
        val overflow = supplies.filter { it.id == "parachute" || it.id!!.startsWith("panama-") || it.id!!.startsWith("ghillie-") }
        check(overflow.size == 6)
        firstOnSecond = overflow.first().item!!
        val paged = tabs.map { tab ->
            when (tab.id) {
                "gear" -> tab.copy(products = gear + overflow)
                "supplies" -> tab.copy(products = supplies - overflow.toSet())
                else -> tab
            }
        }
        Files.writeString(path, gson.toJson(config.copy(tabs = paged)))
        ShopConfigManager.load(p.server, "world")
        val blue = p.scoreboard.getPlayerTeam("blue") ?: p.scoreboard.addPlayerTeam("blue")
        p.scoreboard.addPlayerToTeam(p.scoreboardName, blue)
        println("SUITE PASS shop-tooltip-config defaults, overrides, 21 kits, clean grants")
        PlayerBalanceManager.get(p.serverLevel()).setBalance(p.uuid, 20_000)
        p.connection.teleport(.5, -60.0, .5, 0f, 0f)
        val level = p.serverLevel()
        check(level.setBlockAndUpdate(pos, Registration.SVO_SHOP_BLOCK.defaultBlockState()))
    }

    fun register() {
        NeoForge.EVENT_BUS.addListener<RenderTooltipEvent.GatherComponents> { e ->
            if (capturing) {
                if (step < 2) {
                    check(e.itemStack.isEmpty && e.tooltipElements.all { it.left().isPresent })
                    check(e.tooltipElements.map { it.left().get().string } == expected)
                } else {
                    check(IGun.getIGunOrNull(e.itemStack) != null && !e.itemStack.has(marker))
                    check(e.tooltipElements.any { it.right().isPresent })
                }
                matched = true
            }
        }
        NeoForge.EVENT_BUS.addListener<ScreenEvent.Render.Pre> { e ->
            val screen = e.screen as? SvoShopScreen ?: return@addListener
            val menu = screen.menu
            val snapshot = menu.currentSnapshot()
            if (snapshot.loading || step >= shots.size) return@addListener
            val first = snapshot.pageEntries.first()
            if (step == 1 && first.countText != "×") return@addListener
            if (step == 3 && snapshot.tabs[snapshot.selectedTab].id != "guns") return@addListener
            val slot = menu.slots[if (step == 2) 27 else 36]
            if (!slot.hasItem()) return@addListener
            if (step < 2) {
                val icon = first.icon
                check(icon.has(marker) && IGun.getIGunOrNull(icon) != null)
                expected = listOf(icon.hoverName.string) + icon.get(DataComponents.LORE)!!.lines().map { it.string }
                check(expected.size >= 7 && expected.first().contains("Стрелок"))
            }
            // Supply hover coordinates to this screen only. Leave the desktop mouse untouched.
            e.isCanceled = true
            matched = false
            capturing = true
            try {
                screen.renderWithTooltip(e.guiGraphics, screen.guiLeft + slot.x + 7, screen.guiTop + slot.y + 7, e.partialTick)
            } finally { capturing = false }
            check(matched) { "Missing tooltip for ${shots[step]}" }
            frames++
        }
    }

    private fun click(screen: SvoShopScreen, x: Double, y: Double, button: Int) {
        if (!ClientHooks.onScreenMouseClickedPre(screen, x, y, button)) screen.mouseClicked(x, y, button)
        if (!ClientHooks.onScreenMouseReleasedPre(screen, x, y, button)) screen.mouseReleased(x, y, button)
    }

    private fun pages(mc: Minecraft, screen: SvoShopScreen) {
        val menu = screen.menu
        val view = menu.currentSnapshot()
        if (view.loading || ++pageTicks < 7) return
        pageTicks = 0
        check(view.balance == 19_750 && menu.carried.isEmpty)
        val tab = view.tabs[view.selectedTab]
        val slot = menu.slots[36]
        val x = screen.guiLeft + slot.x + 7.0
        val y = screen.guiTop + slot.y + 7.0
        fun wheel(dy: Double, dx: Double = 0.0) {
            val pre = ScreenEvent.MouseScrolled.Pre(screen, x, y, dx, dy)
            check(!NeoForge.EVENT_BUS.post(pre).isCanceled && screen.mouseScrolled(x, y, dx, dy))
        }
        fun shot(id: String) {
            Screenshot.takeScreenshot(mc.mainRenderTarget).use { it.writeToFile(Path.of("tooltip-$id.png")) }
        }
        fun page(n: Int) {
            check(tab.id == "gear" && tab.pageCount == 2 && view.selectedPage == n)
            check(view.pageEntries.count { !it.icon.isEmpty } == if (n == 0) 27 else 6)
            if (n == 1) check(BuiltInRegistries.ITEM.getKey(slot.item.item).toString() == firstOnSecond)
        }
        when (pageStep++) {
            0 -> {
                check(tab.id == "guns" && tab.pageCount == 1 && tab.totalEntries == 27)
                check(view.tabs.size == 11 && view.tabs.last().id == "svoshop:loadouts")
                check(view.tabs.sumOf { it.totalEntries } == 190)
                fun icon(id: String) = view.tabs.single { it.id == id }.icon
                check(icon("guns").get(DataComponents.CUSTOM_DATA)!!.copyTag().getString("GunId") == "tacz:ak74m")
                check(icon("mods").get(DataComponents.CUSTOM_DATA)!!.copyTag().getString("AttachmentId") == "tacz:scope_acog_ta31")
                check(icon("vehicles").get(DataComponents.BLOCK_ENTITY_DATA)!!.copyTag().getString("EntityType") == "superbwarfare:t_90a")
                click(screen, screen.guiLeft + 4 * 27 + 12.0, screen.guiTop - 14.0, 0)
            }
            1 -> {
                page(0)
                shot("gear")
                wheel(1.0)
                wheel(0.0, -1.0)
                menu.carried = ItemStack(Items.BREAD)
                wheel(-1.0)
                check(menu.carried.item == Items.BREAD && menu.currentSnapshot() === view)
                menu.carried = ItemStack.EMPTY
                wheel(-1.0)
                val loading = menu.currentSnapshot()
                check(loading.loading)
                wheel(1.0)
                click(screen, x, y, 0)
                check(menu.currentSnapshot() === loading)
            }
            2 -> {
                page(1)
                shot("gear-end")
                wheel(-3.0)
                check(menu.currentSnapshot() === view)
                wheel(0.5)
            }
            3 -> {
                page(0)
                click(screen, screen.guiLeft + 166.0, screen.guiTop + 75.0, 0)
            }
            4 -> {
                page(1)
                wheel(1.0)
            }
            5 -> {
                page(0)
                click(screen, screen.guiLeft + 190.0, screen.guiTop + 78.0, 0)
            }
            6 -> {
                check(tab.id == "vehicles" && tab.totalEntries == 11 && tab.pageCount == 1)
                shot("vehicles")
                println("SUITE PASS shop 190 offers, loadouts, 3 tab icons, 27+6 fixture, wheel, arrows, loading, cursor, balance")
                println("SUITE DONE shop tooltips")
                mc.stop()
            }
        }
    }

    private fun checkInput(screen: SvoShopScreen, x: Double, y: Double): Boolean {
        val menu = screen.menu
        val player = menu.player
        if (lastInput != step) {
            lastInput = step
            inputTick = ticks
            oldHand = player.mainHandItem.copy()
            oldVersion = menu.currentSnapshot().version
            check(ModList.get().isLoaded("mousetweaks"))
            for (dy in listOf(-1.0, 1.0, -3.0, 0.5)) {
                val pre = ScreenEvent.MouseScrolled.Pre(screen, x, y, 0.0, dy)
                if (!NeoForge.EVENT_BUS.post(pre).isCanceled && !screen.mouseScrolled(x, y, 0.0, dy)) {
                    NeoForge.EVENT_BUS.post(ScreenEvent.MouseScrolled.Post(screen, x, y, 0.0, dy))
                }
            }
            // Exercise the mod hook directly as well, even when the screen consumed the event.
            NeoForge.EVENT_BUS.post(ScreenEvent.MouseScrolled.Post(screen, x, y, 0.0, -1.0))
            click(screen, x, y, 1)
            click(screen, x, y, 2)
            menu.carried = ItemStack(Items.BREAD)
            NeoForge.EVENT_BUS.post(ScreenEvent.MouseScrolled.Post(screen, x, y, 0.0, -1.0))
            for (button in listOf(0, 1)) {
                val drag = ScreenEvent.MouseDragged.Pre(screen, x, y, button, 18.0, 0.0)
                if (!NeoForge.EVENT_BUS.post(drag).isCanceled) screen.mouseDragged(x, y, button, 18.0, 0.0)
            }
            click(screen, x, y, 0)
            check(menu.carried.item == Items.BREAD)
            menu.carried = ItemStack.EMPTY
            return false
        }
        if (ticks - inputTick < 18) return false
        check(menu.carried.isEmpty && ItemStack.matches(oldHand, player.mainHandItem)) { "Scroll changed held item" }
        check(menu.currentSnapshot().version == oldVersion && menu.currentSnapshot().balance == 20_000) {
            "Unintended transaction after scroll, right/middle or occupied click"
        }
        println("SUITE PASS shop input ${shots[step]} Mouse Tweaks")
        return true
    }

    fun client(mc: Minecraft) {
        if (++ticks % 120 == 0) {
            val menu = mc.player?.containerMenu
            val view = (menu as? ru.lavafrai.svogame.score.gui.SvoShopMenu)?.currentSnapshot()
            println("SUITE shop step=$step/$pageStep frames=$frames screen=${mc.screen?.javaClass?.simpleName}" +
                " menu=${menu?.javaClass?.simpleName} loading=${view?.loading} page=${view?.selectedPage} balance=${view?.balance}")
        }
        check(ticks < 700) { "Tooltip test timed out, step=$step/$pageStep" }
        if (!start && ticks > 30 && mc.screen == null) {
            mc.toasts.clear()
            mc.options.advancedItemTooltips = true
            start = true
        }
        if (step == shots.size) {
            val screen = mc.screen as? SvoShopScreen ?: return
            val menu = screen.menu
            if (menu.currentSnapshot().loading || menu.currentSnapshot().balance != 19_750) return
            if (menu.player.inventory.items.count { IGun.getIGunOrNull(it) != null } != 2) return
            if (pageStep == 0 && pageTicks == 0) println("SUITE PASS shop single paid click")
            pages(mc, screen)
            return
        }
        if (frames < 12) return
        val screen = mc.screen as SvoShopScreen
        val menu = screen.menu
        val x = screen.guiLeft + menu.slots[36].x + 7.0
        val y = screen.guiTop + menu.slots[36].y + 7.0
        if ((step == 0 || step == 3) && !checkInput(screen, x, y)) return
        Screenshot.takeScreenshot(mc.mainRenderTarget).use { it.writeToFile(Path.of("tooltip-${shots[step]}.png")) }
        println("SUITE PASS tooltip ${shots[step]}")
        frames = 0
        when (step++) {
            0 -> click(screen, x, y, 0)
            2 -> SvoShopNetwork.sendToServer(SvoShopActionPacket(menu.currentSnapshot().tabs.indexOfFirst { it.id == "guns" }, 0))
            3 -> click(screen, x, y, 0)
        }
    }
}
