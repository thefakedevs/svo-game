package dev.svocraft.test

import com.google.gson.Gson
import com.tacz.guns.api.event.common.GunShootEvent
import com.tacz.guns.api.event.common.GunFireEvent
import com.tacz.guns.api.item.IGun
import com.tacz.guns.api.item.builder.AttachmentItemBuilder
import com.tacz.guns.api.item.builder.GunItemBuilder
import com.tacz.guns.api.item.gun.FireMode
import net.minecraft.resources.ResourceLocation
import ru.lavafrai.svogame.score.items.ShopItemData
import ru.lavafrai.svogame.score.gui.ShopTransactionResult
import net.neoforged.neoforge.common.util.FakePlayer
import com.mojang.authlib.GameProfile
import java.util.UUID
import com.tacz.guns.api.item.attachment.AttachmentType
import com.tacz.guns.util.HitboxHelper
import net.minecraft.client.CameraType
import net.minecraft.client.Minecraft
import net.minecraft.client.Screenshot
import net.minecraft.core.BlockPos
import net.minecraft.nbt.TagParser
import net.minecraft.network.protocol.game.ClientboundBlockUpdatePacket
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.inventory.ClickType
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.level.storage.LevelResource
import net.neoforged.fml.LogicalSide
import net.neoforged.neoforge.common.NeoForge
import ru.lavafrai.svogame.f5blocker.ClientCamera
import ru.lavafrai.svogame.gameMod.shared.data.TeamManager
import ru.lavafrai.svogame.score.Registration
import ru.lavafrai.svogame.score.blocks.CasinoBlockEntity
import ru.lavafrai.svogame.score.blocks.SvoShopBlockEntity
import ru.lavafrai.svogame.score.economy.*
import ru.lavafrai.svogame.score.gui.CasinoMenu
import ru.lavafrai.svogame.score.gui.CasinoScreen
import ru.lavafrai.svogame.score.gui.SvoShopMenu
import ru.lavafrai.svogame.score.gui.SvoShopScreen
import ru.lavafrai.svogame.shared.models.SvoTeam
import team.creative.playerrevive.server.PlayerReviveServer
import java.nio.file.Files
import java.nio.file.Path

/** One isolated flat demo. Never call from a normal game. */
object GameplayAudit {
    @Volatile private var phase = 0
    private var frames = 0
    private var tick = 0
    private var phaseTick = 0
    private var previous = 0
    private val pos = BlockPos(2, -60, 1)
    private val dir = Path.of("audit")
    private fun shot(mc: Minecraft, name: String) {
        Screenshot.takeScreenshot(mc.mainRenderTarget).use { it.writeToFile(dir.resolve("$name.png")) }
    }
    fun client(mc: Minecraft) {
        val player = mc.player ?: return
        val menu = player.containerMenu as? SvoShopMenu
        val casino = player.containerMenu as? CasinoMenu
        if (phase != previous) { frames = 0; previous = phase }
        if (mc.screen != null && menu == null && casino == null) return
        frames++
        when (phase) {
            0 -> if (frames >= 25) {
                mc.toasts.clear()
                phase = 1
            }
            15 -> if (mc.screen is SvoShopScreen && menu != null && !menu.currentSnapshot().loading) {
                check(player.level().getBlockEntity(pos) == null)
                check(menu.stillValid(player) && menu.currentSnapshot().balance == 30000)
                check(!menu.currentSnapshot().pageEntries.first().icon.isEmpty)
                mc.gameMode!!.handleInventoryMouseClick(menu.containerId, 36, 0, ClickType.PICKUP, player)
                phase = 16
            }
            17 -> if (menu != null && menu.currentSnapshot().balance == 29000 &&
                player.level().getBlockEntity(pos) is SvoShopBlockEntity) {
                check(menu.stillValid(player))
                phase = 18
            }
            19 -> if (menu == null && player.level().getBlockEntity(pos) == null) phase = 20
            21 -> if (mc.screen is CasinoScreen && casino != null && !casino.currentSnapshot().loading) {
                check(player.level().getBlockEntity(pos) == null && casino.stillValid(player))
                phase = 22
            }
            23 -> if (casino == null && player.level().getBlockEntity(pos) == null) phase = 24
            25 -> if (player.level().getBlockEntity(pos) is SvoShopBlockEntity) phase = 26
            2 -> if (menu != null && !menu.currentSnapshot().loading && menu.currentSnapshot().pageEntries.isNotEmpty() && frames > 18) {
                shot(mc, "shop-legacy")
                phase = 3
            }
            4 -> if (menu != null && frames >= 8) {
                phase = 5
                mc.gameMode!!.handleInventoryMouseClick(menu.containerId, 36, 0, ClickType.PICKUP, player)
            }
            6 -> if (menu == null && frames >= 6) {
                check(!ClientCamera.isBlocked())
                mc.options.cameraType = CameraType.THIRD_PERSON_FRONT
                phase = 7
            }
            7 -> if (frames > 15) {
                check(mc.options.cameraType == CameraType.THIRD_PERSON_FRONT)
                shot(mc, "armband")
                phase = 8
            }
            9 -> if (ClientCamera.isBlocked()) {
                mc.options.cameraType = CameraType.THIRD_PERSON_BACK
                check(mc.options.cameraType == CameraType.FIRST_PERSON)
                println("SUITE PASS audit-f5 free then forced first person")
                phase = 10
            }
            11 -> if (frames > 18) {
                shot(mc, "downed")
                phase = 12
            }
            13 -> if (frames > 35) {
                shot(mc, "shop-purchased")
                println("SUITE DONE audit")
                mc.stop()
                phase = 14
            }
        }
    }

    private fun legacy(p: ServerPlayer) {
        Files.createDirectories(dir)
        val rows = Files.readAllLines(Path.of("legacy-guns.tsv")).map { it.substringAfter('\t') }
        val products = rows.mapIndexed { i, snbt ->
            ShopProductConfig(id="audit$i", type="item", item="tacz:modern_kinetic_gun", price=1000, nbt=snbt)
        }
        val tab = ShopTabConfig(id="audit", name="Арсенал", icon="minecraft:iron_ingot",
            filters=listOf("team:svo_attack"), products=products)
        val file = p.server.getWorldPath(LevelResource.ROOT).resolve("svoshop.json")
        check(!Files.exists(file))
        Files.writeString(file, Gson().toJson(ShopConfig(tabs=listOf(tab))))
        ShopConfigManager.load(p.server, "world")
        val actual = ShopConfigManager.getConfiguredTabs().single().products
        var matches = 0
        var total = 0
        var guns = 0
        Files.newBufferedWriter(dir.resolve("attachments.tsv")).use { out ->
            out.write("loadout\tmodel\tslot\texpected\tactual\titem_present\n")
            for (product in actual.filterIsInstance<ShopProduct.ItemProduct>()) {
                val n = product.id.removePrefix("audit").toInt()
                val original = TagParser.parseTag(rows[n])
                val stack = product.grantItemStack
                val gun = checkNotNull(IGun.getIGunOrNull(stack))
                val model = gun.getGunId(stack)
                if (model.toString() == original.getString("GunId")) guns++
                for (slot in AttachmentType.values()) {
                    val key = "Attachment" + slot.name
                    val expected = original.getCompound(key).getCompound("tag").getString("AttachmentId")
                    if (expected.isBlank()) continue
                    val id = runCatching { gun.getAttachmentId(stack, slot).toString() }.getOrElse { it.javaClass.simpleName }
                    val present = runCatching { !gun.getAttachment(p.registryAccess(), stack, slot).isEmpty }.getOrDefault(false)
                    if (id == expected && present) matches++
                    total++
                    out.write("${n+1}\t$model\t$slot\t$expected\t$id\t$present\n")
                }
            }
        }
        println("SUITE PASS audit-legacy requested=${rows.size} products=${actual.size} guns=$guns attachments=$matches/$total")
    }

    /** Build fresh stacks through TaCZ, serialize through SvoShop, then purchase each one. */
    private fun modern(p: ServerPlayer) {
        val source = Files.readAllLines(Path.of("legacy-guns.tsv")).map { TagParser.parseTag(it.substringAfter('\t')) }
        val cases = source.mapIndexed { i, tag ->
            val id = ResourceLocation.parse(tag.getString("GunId"))
            val stack = GunItemBuilder.create().setId(id).setCount(1)
                .setFireMode(FireMode.valueOf(tag.getString("GunFireMode")))
                .setAmmoCount(tag.getInt("GunCurrentAmmoCount")).setAmmoInBarrel(true).build(p.registryAccess())
            val gun = checkNotNull(IGun.getIGunOrNull(stack))
            for (slot in AttachmentType.values()) {
                val part = tag.getCompound("Attachment" + slot.name).getCompound("tag").getString("AttachmentId")
                if (part.isBlank()) continue
                val addon = AttachmentItemBuilder.create().setCount(1).setId(ResourceLocation.parse(part)).build()
                check(gun.allowAttachment(stack, addon) && gun.allowAttachmentType(stack, slot))
                gun.installAttachment(p.registryAccess(),stack,addon)
                check(gun.getAttachmentId(stack, slot).toString() == part)
            }
            ShopProductConfig(id="case$i", type="item", item="tacz:modern_kinetic_gun", price=1000,
                grantNbt=checkNotNull(ShopItemData.export(stack)), filters=listOf("team:svo_attack"))
        }
        val tab = ShopTabConfig(id="validation", name="Контроль", icon="minecraft:iron_ingot",
            filters=listOf("team:svo_attack"), products=cases)
        val file = p.server.getWorldPath(LevelResource.ROOT).resolve("svoshop.json")
        Files.writeString(file, Gson().toJson(ShopConfig(tabs=listOf(tab))))
        ShopConfigManager.load(p.server, "world")
        val products = ShopConfigManager.getConfiguredTabs().single().products
        val test = FakePlayer(p.serverLevel(), GameProfile(UUID.randomUUID(), "KitTest"))
        val teams = TeamManager(p.server)
        val wallet = PlayerBalanceManager.get(p.serverLevel())
        wallet.setBalance(test.uuid, 30000)
        teams.addPlayerToTeam(test, SvoTeam.Defense)
        fun buy(product: ShopProduct) = ShopTransactionService.processTransaction(test,product,p.serverLevel())
        check(buy(products.first()) == ShopTransactionResult.PermissionDenied && wallet.getBalance(test.uuid)==30000)
        teams.addPlayerToTeam(test, SvoTeam.Attack)
        var guns = 0
        var parts = 0
        var expected = 0
        var icons = 0
        Files.newBufferedWriter(dir.resolve("modern.tsv")).use { out ->
            out.write("model\tgranted\ticon\tattachments_ok\tattachments_expected\tammo\texpected_ammo\n")
            for ((i,prod) in products.withIndex()) {
                val tag = source[i]
                test.inventory.clearContent()
                check(buy(prod) == ShopTransactionResult.Success)
                val stack = test.inventory.items.first { !it.isEmpty }
                val gun = checkNotNull(IGun.getIGunOrNull(stack))
                val actual = gun.getGunId(stack).toString()
                val icon = gun.getGunId(prod.display.icon).toString()
                val id = tag.getString("GunId")
                if (actual == id) guns++
                if (icon == id) icons++
                var hits = 0
                var all = 0
                for (slot in AttachmentType.values()) {
                    val part = tag.getCompound("Attachment" + slot.name).getCompound("tag").getString("AttachmentId")
                    if (part.isBlank()) continue
                    all++
                    if (gun.getAttachmentId(stack, slot).toString() == part) hits++
                }
                parts += hits
                expected += all
                if (id == "tacz:m4a1") p.setItemInHand(net.minecraft.world.InteractionHand.MAIN_HAND, stack.copy())
                out.write("$id\t$actual\t$icon\t$hits\t$all\t${gun.getCurrentAmmoCount(stack)}\t${tag.getInt("GunCurrentAmmoCount")}\n")
            }
        }
        p.scoreboard.removePlayerFromTeam(test.scoreboardName)
        println("SUITE PASS audit-modern products=${products.size} models=$guns icons=$icons parts=$parts/$expected deniedWrongTeam=true balance=${wallet.getBalance(test.uuid)}")
    }

    private fun wound(p: ServerPlayer, downed: Boolean) {
        val shoot = NeoForge.EVENT_BUS.post(GunShootEvent(p, ItemStack.EMPTY, LogicalSide.SERVER))
        val fire = NeoForge.EVENT_BUS.post(GunFireEvent(p, ItemStack.EMPTY, LogicalSide.SERVER))
        val height = HitboxHelper.getFixedBoundingBox(p,p).ysize
        println("AUDIT revive bleeding=${PlayerReviveServer.isBleeding(p)} shoot=${shoot.isCanceled} fire=${fire.isCanceled} height=$height")
        check(PlayerReviveServer.isBleeding(p) == downed && shoot.isCanceled == downed && fire.isCanceled == downed)
    }

    fun server(p: ServerPlayer) {
        check(++tick < 1200) { "Audit timed out in phase $phase" }
        val level = p.serverLevel()
        val wallet = PlayerBalanceManager.get(level)
        val teams = TeamManager(p.server)
        when (phase) {
            1 -> {
                legacy(p)
                teams.prepareTeams()
                teams.addPlayerToTeam(p, SvoTeam.Attack)
                p.connection.teleport(.5,-60.0,.5,0f,0f)
                wallet.setBalance(p.uuid, 30000)
                // Open in the placement tick. Withhold the client block update until
                // the first purchase so the original race is deterministic.
                check(level.setBlock(pos, Registration.SVO_SHOP_BLOCK.defaultBlockState(), 0))
                check(p.openMenu(level.getBlockEntity(pos) as SvoShopBlockEntity, pos).isPresent)
                phase = 15
            }
            16 -> if (wallet.getBalance(p.uuid) == 29000) {
                check(p.inventory.items.count { IGun.getIGunOrNull(it) != null } == 1)
                check(p.containerMenu is SvoShopMenu && p.containerMenu.stillValid(p))
                p.connection.send(ClientboundBlockUpdatePacket(level, pos))
                phase = 17
            }
            18 -> {
                val menu = p.containerMenu as SvoShopMenu
                check(level.removeBlock(pos, false) && !menu.stillValid(p))
                phase = 19
            }
            20 -> {
                check(p.containerMenu === p.inventoryMenu && wallet.getBalance(p.uuid) == 29000)
                println("SUITE PASS shop-early open and purchase before block sync, close on removal")
                check(level.setBlock(pos, Registration.CASINO_BLOCK.defaultBlockState(), 0))
                check(p.openMenu(level.getBlockEntity(pos) as CasinoBlockEntity, pos).isPresent)
                phase = 21
            }
            22 -> {
                val menu = p.containerMenu as CasinoMenu
                check(menu.stillValid(p))
                check(level.removeBlock(pos, false) && !menu.stillValid(p))
                phase = 23
            }
            24 -> {
                check(p.containerMenu === p.inventoryMenu)
                println("SUITE PASS casino-early open before block sync, close on removal")
                p.inventory.clearContent()
                wallet.setBalance(p.uuid, 30000)
                check(level.setBlockAndUpdate(pos, Registration.SVO_SHOP_BLOCK.defaultBlockState()))
                phase = 25
            }
            26 -> {
                check(p.openMenu(level.getBlockEntity(pos) as SvoShopBlockEntity, pos).isPresent)
                phase = 2
            }
            3 -> {
                teams.addPlayerToTeam(p, SvoTeam.Defense)
                check(!ShopConfigManager.checkFilters(p, listOf("team:svo_attack")))
                phaseTick = tick
                phase = 4
            }
            5 -> if (tick - phaseTick > 35) {
                val gunCount = p.inventory.items.count { IGun.getIGunOrNull(it) != null }
                check(wallet.getBalance(p.uuid) == 30000 && gunCount == 0)
                println("SUITE PASS audit-switch tab=team:svo_attack now=${p.team?.name} balance=${wallet.getBalance(p.uuid)} guns=$gunCount")
                p.closeContainer()
                p.inventory.clearContent()
                phase = 6
            }
            8 -> {
                p.server.commands.performPrefixedCommand(p.server.createCommandSourceStack(), "gamerule disableF5View true")
                phase = 9
            }
            10 -> {
                p.scoreboard.removePlayerFromTeam(p.scoreboardName)
                wound(p,false)
                PlayerReviveServer.startBleeding(p,p.damageSources().generic())
                wound(p,true)
                phase = 11
            }
            12 -> {
                PlayerReviveServer.revive(p)
                wound(p,false)
                println("SUITE PASS audit-revive")
                modern(p)
                phase = 13
            }
        }
    }
}
