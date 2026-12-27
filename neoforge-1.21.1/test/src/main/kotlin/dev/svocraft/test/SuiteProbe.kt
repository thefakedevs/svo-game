package dev.svocraft.test

import net.minecraft.client.Minecraft
import net.minecraft.client.gui.screens.TitleScreen
import net.minecraft.core.BlockPos
import net.minecraft.core.component.DataComponents
import net.minecraft.nbt.TagParser
import net.minecraft.world.item.ItemStack
import ru.lavafrai.svogame.score.items.ShopItemData
import net.minecraft.core.registries.Registries
import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.inventory.ClickType
import net.minecraft.world.item.Items
import net.minecraft.world.level.levelgen.WorldOptions
import net.minecraft.world.level.levelgen.presets.WorldPresets
import net.neoforged.fml.common.Mod
import net.neoforged.neoforge.client.event.ClientTickEvent
import net.neoforged.neoforge.common.NeoForge
import net.neoforged.neoforge.event.tick.PlayerTickEvent
import net.neoforged.neoforge.event.tick.ServerTickEvent
import ru.lavafrai.svogame.gameMod.common.client.map.CommonMapClientState
import ru.lavafrai.svogame.gameMod.common.map.network.CommonMapNetwork
import ru.lavafrai.svogame.gameMod.common.map.network.MapDefinitionS2CPacket
import ru.lavafrai.svogame.runtime.ZonePresenceEvent
import ru.lavafrai.svogame.runtime.ZonePresenceTracker
import ru.lavafrai.svogame.score.network.packets.SvoShopSnapshotPacket
import io.netty.buffer.Unpooled
import net.minecraft.network.ConnectionProtocol
import net.minecraft.network.RegistryFriendlyByteBuf
import net.minecraft.network.protocol.PacketFlow
import net.minecraft.network.protocol.common.custom.CustomPacketPayload
import net.minecraft.resources.ResourceLocation
import net.neoforged.neoforge.network.registration.NetworkRegistry
import net.neoforged.neoforge.network.connection.ConnectionType
import ru.lavafrai.svogame.score.Registration
import ru.lavafrai.svogame.score.blocks.SvoShopBlockEntity
import ru.lavafrai.svogame.score.economy.PlayerBalanceManager
import ru.lavafrai.svogame.score.gui.SvoShopMenu
import ru.lavafrai.svogame.score.gui.SvoShopClientState

@Mod("svosuiteprobe")
class SuiteProbe {
    @Volatile private var starting = false
    @Volatile private var serverTicks = 0
    @Volatile private var finished = false
    private var clickSent = false
    @Volatile private var walletFrames = 0
    @Volatile private var ready = 0
    private var opened = false
    private var match = ""
    private lateinit var presence: ZonePresenceTracker
    private val pos = BlockPos(2, -60, 1)
    private val viewMode = java.lang.Boolean.getBoolean("svo.suite.views")
    private val baseMode = java.lang.Boolean.getBoolean("svo.suite.bases")
    private val triggerMode = java.lang.Boolean.getBoolean("svo.suite.trigger")
    private val boundsMode = java.lang.Boolean.getBoolean("svo.suite.bounds")
    private val auditMode = java.lang.Boolean.getBoolean("svo.suite.audit")
    private val tooltipMode = java.lang.Boolean.getBoolean("svo.suite.shopTooltips")
    private val positionsMode = java.lang.Boolean.getBoolean("svo.suite.positions")
    init {
        check(java.lang.Boolean.getBoolean("svo.suite.test"))
        if (java.lang.Boolean.getBoolean("svo.suite.mapShortcut")) MapShortcutAcceptance()
        else if (java.lang.Boolean.getBoolean("svo.suite.mapTeleport")) MapTeleportAcceptance()
        else if (java.lang.Boolean.getBoolean("svo.suite.mapTablet")) MapTabletAcceptance()
        else if (java.lang.Boolean.getBoolean("svo.suite.mapVehicle")) MapVehicleAcceptance()
        else if (java.lang.Boolean.getBoolean("svo.suite.mapBoundary")) MapBoundaryAcceptance()
        else registerSuite()
    }

    private fun registerSuite() {
        if (viewMode || tooltipMode || positionsMode) {
            // A packaged launch client would otherwise try to connect to the live proxy.
            NeoForge.EVENT_BUS.addListener<net.neoforged.neoforge.client.event.ScreenEvent.Opening>(
                net.neoforged.bus.api.EventPriority.LOWEST
            ) { e ->
                if (!starting && Minecraft.getInstance().isDemo &&
                    e.newScreen?.javaClass?.name == "ru.lavafrai.svocraft.entry.EntryScreen")
                    e.newScreen = TitleScreen()
            }
        }
        if (positionsMode) PositionProbe.register()
        else if (tooltipMode) ShopTooltipProbe.register()
        else if (viewMode) TriggerViewProbe.register()
        else if (baseMode) TriggerBaseProbe.register()
        else if (triggerMode) TriggerProbe.register()
        else if (boundsMode) BoundaryHudTest.register() else MapProbe.register()
        NeoForge.EVENT_BUS.addListener<ClientTickEvent.Post> { client() }
        // Teleports issued inside Player.tick() can be overwritten by the
        // packet listener's position restore. Tick the match like EventServerRuntime.
        if (boundsMode || auditMode || triggerMode || baseMode || viewMode || tooltipMode || positionsMode) NeoForge.EVENT_BUS.addListener<ServerTickEvent.Post> { event ->
            if (starting && !event.server.isDedicatedServer)
                event.server.playerList.getPlayerByName("SvoPackDemo")?.let {
                    if (positionsMode) PositionProbe.server(it)
                    else if (tooltipMode) ShopTooltipProbe.server(it)
                    else if (viewMode) TriggerViewProbe.server(it)
                    else if (baseMode) TriggerBaseProbe.server(it)
                    else if (triggerMode) TriggerProbe.server(it)
                    else if (auditMode) GameplayAudit.server(it)
                    else if (BoundaryWatchdogTest.server(it)) BoundaryHudTest.server(it)
                }
        } else NeoForge.EVENT_BUS.addListener<PlayerTickEvent.Post> { event ->
            val p = event.entity as? ServerPlayer
            if (starting && p != null && !p.server.isDedicatedServer && p.gameProfile.name == "SvoPackDemo") server(p)
        }
    }

    private fun client() {
        val mc = Minecraft.getInstance()
        if (!mc.isDemo) return
        if (!starting && mc.screen is TitleScreen && mc.overlay == null) {
            starting = true
            mc.createWorldOpenFlows().createFreshLevel("Suite-" + System.currentTimeMillis(), MinecraftServer.DEMO_SETTINGS,
                WorldOptions(42L, false, false), { reg ->
                    reg.registryOrThrow(Registries.WORLD_PRESET).getOrThrow(WorldPresets.FLAT).createWorldDimensions()
                }, checkNotNull(mc.screen))
            return
        }
        val player = mc.player ?: return
        if (!starting || !mc.hasSingleplayerServer()) return
        if (mc.screen?.javaClass?.simpleName == "DemoIntroScreen") mc.setScreen(null)
        if (positionsMode) return PositionProbe.client(mc)
        if (tooltipMode) return ShopTooltipProbe.client(mc)
        if (viewMode) return TriggerViewProbe.client(mc)
        if (baseMode) return TriggerBaseProbe.client(mc)
        if (triggerMode) return TriggerProbe.client(mc)
        if (auditMode) return GameplayAudit.client(mc)
        if (boundsMode) {
            if (BoundaryWatchdogTest.client(mc)) BoundaryHudTest.client(mc)
            return
        }
        val menu = player.containerMenu as? SvoShopMenu
        if (mc.screen == null && mc.overlay == null) ready++
        if (menu != null && !clickSent && !menu.currentSnapshot().loading && mc.screen != null) {
            check(CommonMapClientState.mapId == "suite")
            println("SUITE PASS map")
            val snapshot = menu.currentSnapshot()
            check(snapshot.balance == 55000 && snapshot.pageEntries.first().icon.item == Items.DIAMOND) { snapshot }
            check(SvoShopClientState.balanceText == "55 000 Ƶ")
            if (!AuditProbe.capture(mc)) return
            val buf = RegistryFriendlyByteBuf(Unpooled.buffer(), player.registryAccess(), ConnectionType.NEOFORGE)
            try {
                SvoShopSnapshotPacket.CODEC.encode(buf, SvoShopSnapshotPacket(snapshot))
                val copy = SvoShopSnapshotPacket.CODEC.decode(buf).snapshot
                check(copy.balance == snapshot.balance && copy.tabs.size == snapshot.tabs.size)
                check(copy.pageEntries.first().icon.item == Items.DIAMOND && !buf.isReadable)
            } finally { buf.release() }
            println("SUITE PASS shop-codec")
            println("SUITE PASS gui " + mc.screen?.javaClass?.name)
            clickSent = true
            mc.gameMode!!.handleInventoryMouseClick(menu.containerId, 36, 0, ClickType.PICKUP, player)
        }
        if (menu != null && clickSent && SvoShopClientState.latestBalance == 54000 && walletFrames < 7) {
            if (++walletFrames == 6) {
                check(SvoShopClientState.balanceText == "54 000 Ƶ")
                net.minecraft.client.Screenshot.takeScreenshot(mc.mainRenderTarget).use {
                    it.writeToFile(java.nio.file.Path.of("audit", "shop-after.png"))
                }
                println("SUITE PASS shop-live-wallet")
            }
        }
        if (finished && serverTicks > 145) {
            check(clickSent)
            if (!MapProbe.client(mc)) return
            println("SUITE DONE " + match)
            mc.stop()
        }
    }

    private fun server(p: ServerPlayer) {
        val tick = ++serverTicks
        val level = p.serverLevel()
        fun balance() = PlayerBalanceManager.get(level).getBalance(p.uuid)
        if (tick == 1) p.connection.teleport(.5, -60.0, .5, 0f, 0f)
        if (tick == 18) {
            BoundsCatalogTest.run()
            SafezoneTest.run(p)
            MapTeamTest.run(p.server)
            BoundsTeamTest.run(p.server)
            AuditProbe.run(p)
            val stack = ItemStack(Items.PAPER)
            ShopItemData.apply(stack, TagParser.parseTag("{GunId:'tacz:ak47'}"))
            val restored = ItemStack(Items.PAPER)
            ShopItemData.apply(restored, TagParser.parseTag(checkNotNull(ShopItemData.export(stack))))
            check(restored.get(DataComponents.CUSTOM_DATA)?.copyTag()?.getString("GunId") == "tacz:ak47")
            println("SUITE PASS components")
            match = MatchTest.start(p)
            check(balance() == 0)
            MatchTest.frag(p, true, false)
            MatchTest.frag(p, false, true)
            check(balance() == 0)
            MatchTest.frag(p, false, false)
            check(balance() == 30000)
            NeoForge.EVENT_BUS.post(ZonePresenceEvent(p, match, 239))
            check(balance() == 30000)
            presence = ZonePresenceTracker(match)
            val key = ResourceLocation.parse("svocraft:mapdefinitions2cpacket")
            val codec = checkNotNull(NetworkRegistry.getCodec(key, ConnectionProtocol.PLAY, PacketFlow.CLIENTBOUND))
            val buf = RegistryFriendlyByteBuf(Unpooled.buffer(), level.registryAccess(), ConnectionType.NEOFORGE)
            try {
                MapDefinitionS2CPacket("suite", "tactical", -32, -32, 32, 32, 64, 64, "").encode(buf)
                val decoded: CustomPacketPayload = codec.decode(buf)
                check(decoded.type().id() == key && !buf.isReadable)
            } finally { buf.release() }
            println("SUITE PASS map-codec")
            level.setBlockAndUpdate(pos, Registration.SVO_SHOP_BLOCK.defaultBlockState())
        }
        if (tick in 20..29 || tick in 50..59) {
            presence.inside(p)
            presence.inside(p)
        }
        if (tick in 20..58) check(balance() == 30000)
        if (tick == 59) {
            check(balance() == 55000)
            println("SUITE PASS rewards")
        }
        if (tick > 85 && ready > 30 && !opened) {
            opened = true
            CommonMapNetwork.sendDefinition(p, MapDefinitionS2CPacket("suite", "tactical", -32, -32, 32, 32, 64, 64, ""))
            val id = p.openMenu(level.getBlockEntity(pos) as SvoShopBlockEntity, pos)
            check(id.isPresent && p.containerMenu.stillValid(p))
        }
        if (tick > 45 && !finished && walletFrames >= 7 && p.inventory.countItem(Items.DIAMOND) == 1) {
            check(balance() == 54000)
            p.closeContainer()
            println("SUITE PASS purchase")
            MatchTest.end()
            println("SUITE PASS match " + match)
            finished = true
        }
        if (finished && tick > 145) MapProbe.server(p)
        check(tick < 1250) { "Demo timed out with " + p.containerMenu + " balance=" + balance() }
    }
}
