package dev.svocraft.test

import com.mojang.authlib.GameProfile
import net.minecraft.nbt.CompoundTag
import net.minecraft.network.chat.Component
import net.minecraft.server.level.ServerLevel
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.neoforged.neoforge.common.util.FakePlayer
import net.neoforged.neoforge.event.entity.player.PlayerEvent
import ru.lavafrai.svogame.score.economy.PlayerBalanceManager
import ru.lavafrai.svogame.score.economy.ShopProduct
import ru.lavafrai.svogame.score.economy.ShopProductDisplay
import ru.lavafrai.svogame.score.economy.ShopTransactionService
import ru.lavafrai.svogame.score.events.PlayerEvents
import ru.lavafrai.svogame.score.gui.ShopTransactionResult
import ru.lavafrai.svogame.score.shop.S3KitDefinition
import ru.lavafrai.svogame.score.shop.S3KitItem
import ru.lavafrai.svogame.score.shop.S3KitSlot
import java.util.UUID

internal fun verifyLifePurchases(level: ServerLevel) {
    val profile = GameProfile(UUID.randomUUID(), "AuditLife")
    val player = FakePlayer(level, profile)
    val wallet = PlayerBalanceManager.get(level)
    val bread = ItemStack(Items.BREAD)
    val display = ShopProductDisplay(bread, Component.literal("Test"))
    val item = ShopProduct.ItemProduct("ration", display, bread, 25, emptyList(), oncePerLife = true)
    val kit = ShopProduct.PaidKitProduct(
        "starter", display, "starter", 0, emptyList(),
        S3KitDefinition("starter", "Test", listOf(S3KitItem(S3KitSlot.Hotbar(0), "minecraft:apple", 1, null))),
        oncePerLife = true,
    )
    fun buy(product: ShopProduct, who: FakePlayer = player) =
        ShopTransactionService.processTransaction(who, product, level)
    val used = ShopTransactionResult.GenericFailure("gui.svoshop.shop.transaction.once_per_life")
    val debt = -4_000
    val paidKit = kit.copy(id = "paid_starter", price = 25)

    wallet.setBalance(player.uuid, debt)
    check(buy(item) == ShopTransactionResult.NotEnoughMoney && buy(paidKit) == ShopTransactionResult.NotEnoughMoney)
    check(player.inventory.isEmpty && wallet.getBalance(player.uuid) == debt)
    check(buy(kit) == ShopTransactionResult.Success) { "Free kit must be granted at balance $debt" }
    check(player.inventory.countItem(Items.APPLE) == 1 && wallet.getBalance(player.uuid) == debt)
    player.inventory.clearContent()
    check(buy(kit.copy()) == used && player.inventory.isEmpty && wallet.getBalance(player.uuid) == debt)
    wallet.setBalance(player.uuid, 50)
    check(buy(item) == ShopTransactionResult.Success)
    check(buy(item) == used && wallet.getBalance(player.uuid) == 25)
    check(player.inventory.countItem(Items.BREAD) == 1)

    val saved = player.saveWithoutId(CompoundTag())
    val rejoined = FakePlayer(level, profile).apply { load(saved) }
    wallet.setBalance(rejoined.uuid, debt)
    PlayerEvents.onRespawn(PlayerEvent.PlayerRespawnEvent(rejoined, true))
    check(buy(kit, rejoined) == used && buy(item, rejoined) == used)
    PlayerEvents.onRespawn(PlayerEvent.PlayerRespawnEvent(rejoined, false))
    check(buy(kit, rejoined) == ShopTransactionResult.Success)
    check(rejoined.inventory.countItem(Items.APPLE) == 1 && wallet.getBalance(rejoined.uuid) == debt)
    check(buy(kit, rejoined) == used && rejoined.inventory.countItem(Items.APPLE) == 1)
    wallet.setBalance(rejoined.uuid, 25)
    check(buy(item, rejoined) == ShopTransactionResult.Success)
    check(wallet.getBalance(player.uuid) == 0)
    println("SUITE PASS shop free kit at balance $debt, one per life, reconnect, End return, respawn, paid item and kit blocked by debt")
}
