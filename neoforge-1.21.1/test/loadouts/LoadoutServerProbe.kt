package dev.svocraft.test

import com.mojang.authlib.GameProfile
import net.minecraft.core.component.DataComponents
import net.minecraft.nbt.CompoundTag
import net.minecraft.server.level.ServerLevel
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.neoforged.fml.common.Mod
import net.neoforged.neoforge.common.NeoForge
import net.neoforged.neoforge.common.util.FakePlayer
import net.neoforged.neoforge.event.entity.player.PlayerEvent
import net.neoforged.neoforge.event.server.ServerStartedEvent
import ru.lavafrai.svogame.score.SvoShopMod
import ru.lavafrai.svogame.score.config.SvoShopCommonConfig
import ru.lavafrai.svogame.score.economy.*
import ru.lavafrai.svogame.score.events.PlayerEvents
import ru.lavafrai.svogame.score.gui.ShopTransactionResult
import ru.lavafrai.svogame.score.loadout.*
import java.util.UUID

/** Dedicated-server counterpart of LoadoutProbe. Uses only the disposable local game or lobby. */
@Mod("loadoutserverprobe")
class LoadoutServerProbe {
    init {
        val role = System.getProperty("svo.loadout.role")
        check(role == "lobby" || role == "game")
        NeoForge.EVENT_BUS.addListener<ServerStartedEvent> { event ->
            runCatching {
                val game = role == "game"
                check(SvoShopMod.serverEnabled == game)
                check(SvoShopCommonConfig.offerLoadoutsOnRespawn.get() == game)
                val rolePlayer = FakePlayer(event.server.overworld(), GameProfile(UUID.randomUUID(), "RoleTest"))
                LoadoutHistory.record(rolePlayer, listOf(LoadoutLine("bread")))
                NeoForge.EVENT_BUS.post(PlayerEvent.PlayerRespawnEvent(rolePlayer, false))
                check(LoadoutHistory.last(rolePlayer).isNotEmpty() == game)
                check(LoadoutHistory.current(rolePlayer).isEmpty() == game)
                if (game) {
                    verifyLifePurchases(event.server.overworld())
                    verifyOrders(event.server.overworld())
                    verifyInventory(event.server.overworld())
                }
                println("LOADOUT PASS $role")
            }.onFailure { println("LOADOUT FAIL " + it.stackTraceToString()) }
            event.server.halt(false)
        }
    }

    private fun verifyOrders(level: ServerLevel) {
        val profile = GameProfile(UUID.randomUUID(), "ShopTester")
        val p = FakePlayer(level, profile)
        val wallet = PlayerBalanceManager.get(level)
        val catalog = LoadoutCatalog.get()
        fun resolve(vararg ids: String) = catalog.resolve(p, ids.map { LoadoutLine(it) })
        fun buy(vararg ids: String) = LoadoutPurchase.buy(p, resolve(*ids))
        fun balance() = wallet.getBalance(p.uuid)
        fun respawn() {
            p.inventory.clearContent()
            PlayerEvents.onRespawn(PlayerEvent.PlayerRespawnEvent(p, false))
        }
        check(resolve("rifleman", "rifleman").offer.status == LoadoutStatus.CLAIMED)
        check(resolve("atv_4x4_blue").offer.status == LoadoutStatus.MISSING)
        check(resolve("ak12", "removed").offer.status == LoadoutStatus.MISSING)
        check(catalog.resolve(p, List(129) { LoadoutLine("bread") }).offer.status == LoadoutStatus.TOO_LARGE)
        val kit = resolve("motor_rifle", "hand_grenade", "medical_kit")
        check(kit.offer.price == 4400)
        check(kit.offer.highlights.any { it.string.contains("Граната", ignoreCase = true) && "3" in it.string })
        check(kit.offer.highlights.first().string.contains("АК-12") && kit.offer.other > 0)

        wallet.setBalance(p.uuid, -200)
        check(buy("rifleman", "bread") == ShopTransactionResult.NotEnoughMoney && balance() == -200)
        check(p.inventory.isEmpty && LoadoutHistory.current(p).isEmpty())
        check(buy("rifleman") == ShopTransactionResult.Success && balance() == -200)
        check(resolve("rifleman").offer.status == LoadoutStatus.CLAIMED)
        check(p.inventory.countItem(Items.BREAD) == 4 && p.inventory.armor[3].isEmpty.not())
        check(LoadoutHistory.save(p, catalog.capture(p).lines))
        PlayerEvents.onRespawn(PlayerEvent.PlayerRespawnEvent(p, true))
        check(resolve("rifleman").offer.status == LoadoutStatus.CLAIMED && LoadoutHistory.last(p).isEmpty())
        respawn()
        check(LoadoutHistory.last(p) == listOf(LoadoutLine("rifleman")) && LoadoutHistory.current(p).isEmpty())
        respawn()
        check(LoadoutHistory.last(p) == listOf(LoadoutLine("rifleman")))
        println("LOADOUT PASS empty life, End return, debt, limit, missing products, no vehicles")

        wallet.setBalance(p.uuid, 5000)
        for (i in 0..34) p.inventory.setItem(i, ItemStack(Items.STONE, 64))
        check(buy("rifleman", "hand_grenade") == ShopTransactionResult.NoSpace)
        check(balance() == 5000 && p.inventory.armor.all { it.isEmpty } && p.inventory.getItem(35).isEmpty)
        check(LoadoutHistory.current(p).isEmpty() && resolve("rifleman").offer.status == LoadoutStatus.READY)
        p.inventory.clearContent()
        p.inventory.setItem(0, ItemStack(Items.DIAMOND))
        p.inventory.armor[3] = ItemStack(Items.IRON_HELMET)
        check(LoadoutPurchase.buy(p, kit) == ShopTransactionResult.Success && balance() == 600)
        check(p.inventory.getItem(0).item == Items.DIAMOND && p.inventory.armor[3].item == Items.IRON_HELMET)
        check(p.inventory.items.any { it.get(DataComponents.CUSTOM_DATA)?.copyTag()?.getString("GunId") == "tacz:ak12" })
        val receipt = listOf("motor_rifle", "hand_grenade", "medical_kit").map { LoadoutLine(it) }
        check(LoadoutHistory.current(p) == receipt)
        val inventory = catalog.capture(p)
        check(inventory.skipped && inventory.lines.none { it.slot == 0 || it.slot == 39 })
        check(LoadoutHistory.save(p, inventory.lines))
        val restored = FakePlayer(level, profile).apply { load(p.saveWithoutId(CompoundTag())) }
        check(LoadoutHistory.current(restored) == receipt && LoadoutHistory.saved(restored) == inventory.lines)
        respawn()
        val fresh = FakePlayer(level, profile)
        LoadoutHistory.onLogin(fresh)
        check(LoadoutHistory.current(fresh).isEmpty() && LoadoutHistory.saved(fresh) == inventory.lines && LoadoutHistory.last(fresh) == receipt)
        val personal = catalog.resolve(fresh, LoadoutHistory.saved(fresh))
        // The diamond pushed the rifle past the pistol in slot 1.
        check(personal.offer.price == 4400 && personal.offer.weapon.contains("Glock")) { personal.offer }
        val stranger = FakePlayer(level, GameProfile(UUID.randomUUID(), "ShopOther"))
        LoadoutHistory.onLogin(stranger)
        check(LoadoutHistory.saved(stranger).isEmpty() && LoadoutHistory.last(stranger).isEmpty())
        println("LOADOUT PASS capacity, atomic delivery, armor, paid re-buy, login, world switch and UUID isolation")
    }

    private fun verifyInventory(level: ServerLevel) {
        val p = FakePlayer(level, GameProfile(UUID.randomUUID(), "InventoryTest"))
        val catalog = LoadoutCatalog.get()
        val wallet = PlayerBalanceManager.get(level)
        wallet.setBalance(p.uuid, 50000)
        val inv = p.inventory
        fun item(id: String) = catalog.resolve(p, listOf(LoadoutLine(id))).stacks.single().item.copy()
        fun captured() = catalog.resolve(p, catalog.capture(p).lines)
        inv.setItem(0, item("m18_smoke_grenade").copyWithCount(2))
        inv.setItem(39, item("panama-green"))
        check(LoadoutHistory.current(p).isEmpty())
        val smoke = captured()
        check(smoke.offer.price == 350 && smoke.offer.weapon.isEmpty() && smoke.stacks.size == 2) { smoke.offer }
        check(LoadoutHistory.save(p, smoke.lines))
        inv.clearContent()
        check(!LoadoutHistory.save(p, catalog.capture(p).lines))
        check(LoadoutPurchase.buy(p, catalog.resolve(p, LoadoutHistory.saved(p))) == ShopTransactionResult.Success)
        check(catalog.capture(p).lines == smoke.lines && wallet.getBalance(p.uuid) == 49650)
        inv.clearContent()
        PlayerEvents.onRespawn(PlayerEvent.PlayerRespawnEvent(p, false))
        check(LoadoutHistory.last(p) == smoke.lines)
        check(catalog.resolve(p, LoadoutHistory.last(p)).offer == smoke.offer)
        inv.setItem(0, item("hand_grenade"))
        inv.setItem(5, item("glock_17"))
        inv.setItem(7, item("ak74m"))
        inv.setItem(9, item("ak12"))
        inv.setItem(30, item("m4a1"))
        inv.setItem(40, item("m18_smoke_grenade"))
        check(captured().offer.weapon.contains("Glock")) { captured().offer }
        inv.setItem(5, ItemStack.EMPTY)
        check(captured().offer.weapon.contains("74"))
        inv.setItem(7, ItemStack.EMPTY)
        check(captured().offer.weapon.contains("12"))
        inv.setItem(9, ItemStack.EMPTY)
        inv.setItem(30, ItemStack.EMPTY)
        check(captured().offer.weapon.isEmpty())
        inv.setItem(1, item("ammo_545x39").copyWithCount(20))
        inv.setItem(20, item("ammo_545x39").copyWithCount(15))
        val sparse = captured()
        check(sparse.offer.price == 365) { sparse.offer }
        inv.clearContent()
        check(LoadoutPurchase.buy(p, sparse) == ShopTransactionResult.Success)
        check(catalog.capture(p).lines == sparse.lines && inv.getItem(40).count == 1)
        check(inv.getItem(1).count == 20 && inv.getItem(20).count == 15)
        println("LOADOUT PASS inventory without sales, exact stacks, offhand, hotbar order, backpack fallback, empty weapon")

        inv.clearContent()
        val armed = catalog.resolve(p, listOf(LoadoutLine("motor_rifle"))).stacks.first().item.copy()
        inv.setItem(4, armed)
        val custom = captured()
        check(custom.offer.price == 3050 && custom.lines.single().mounts.size == 3) { custom.offer }
        check(custom.lines.single().mounts["AttachmentGRIP"] == "gp25")
        check(mountsOf(custom.stacks.single().item) == mountsOf(armed))
        check(catalog.resolve(p, listOf(LoadoutLine("ak12", 4, 2))).offer.status == LoadoutStatus.MISSING)
        check(catalog.resolve(p, listOf(LoadoutLine("ak12", 4, 1, mapOf("AttachmentSCOPE" to "ak74m")))).offer.status == LoadoutStatus.MISSING)
        inv.clearContent()
        val kits = ShopConfigManager.getConfiguredTabs().flatMap { it.products }.filterIsInstance<ShopProduct.PaidKitProduct>()
        for (kit in kits.filter { it.definition != null }) {
            inv.clearContent()
            val catalogOrder = catalog.resolve(p, listOf(LoadoutLine(kit.id)))
            for (stack in catalogOrder.stacks) inv.setItem(checkNotNull(stack.slot), stack.item.copy())
            val snapshot = catalog.capture(p)
            val restored = catalog.resolve(p, snapshot.lines)
            check(!snapshot.skipped && restored.offer.price == kit.price && restored.stacks.size == catalogOrder.stacks.size) {
                kit.id + " " + restored.offer + " lines=" + snapshot
            }
            if (kit.id.startsWith("drone_rpg_")) {
                check(restored.offer.weapon.isEmpty())
                check(snapshot.lines.single().id == kit.id.removePrefix("drone_"))
            } else {
                check(restored.offer.weapon.isNotEmpty())
            }
        }
        println("LOADOUT PASS attachments, invalid entries and full kit prices " + kits.size)
    }
}
