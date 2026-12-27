package dev.svocraft.test

import com.mojang.authlib.GameProfile
import com.tacz.guns.api.item.IGun
import net.minecraft.client.Minecraft
import net.minecraft.client.Screenshot
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.nbt.TagParser
import net.minecraft.network.chat.Component
import net.minecraft.resources.ResourceLocation
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.neoforged.neoforge.common.util.FakePlayer
import ru.lavafrai.svogame.gameMod.shared.api.SvoTeamAssignment
import ru.lavafrai.svogame.gameMod.shared.api.SvoTeamResolver
import ru.lavafrai.svogame.metrics.game.MatchTeams
import ru.lavafrai.svogame.score.economy.*
import ru.lavafrai.svogame.score.gui.ShopTransactionResult
import ru.lavafrai.svogame.score.items.ShopItemData
import java.nio.file.Files
import java.nio.file.Path
import java.util.UUID

/** Disposable integration world only. Records observations, including known deviations. */
object AuditProbe {
    private val dir = Path.of("audit")
    private var frame = 0

    fun capture(mc: Minecraft): Boolean {
        if (++frame < 7) return false
        Screenshot.takeScreenshot(mc.mainRenderTarget).use { it.writeToFile(dir.resolve("shop.png")) }
        println("SUITE PASS audit-shop-ui")
        return true
    }

    fun run(p: ServerPlayer) {
        Files.createDirectories(dir)
        Files.newBufferedWriter(dir.resolve("registry.tsv")).use { out ->
            for ((type, registry) in listOf("item" to BuiltInRegistries.ITEM,
                "entity" to BuiltInRegistries.ENTITY_TYPE, "block" to BuiltInRegistries.BLOCK)) {
                for (id in registry.keySet().sorted()) out.write("$type\t$id\n")
            }
        }
        val level = p.serverLevel()
        val fake = FakePlayer(level, GameProfile(UUID.randomUUID(), "AuditAlly"))
        val wallet = PlayerBalanceManager.get(level)
        val stack = ItemStack(Items.GOLD_INGOT, 2)
        val label = ShopProductDisplay(stack, Component.literal("Test"))
        val product = ShopProduct.ItemProduct("audit",label,stack,100,emptyList())
        val entity = ShopProduct.EntityProduct("audit_vehicle", label, ResourceLocation.parse("minecraft:boat"),
            listOf("audit"), null, 100, emptyList())
        fun buy(what: ShopProduct) = ShopTransactionService.processTransaction(fake, what, level)
        fun balance() = wallet.getBalance(fake.uuid)
        check(buy(product) == ShopTransactionResult.NotEnoughMoney && balance() == 0)
        wallet.setBalance(fake.uuid, 500)
        check(buy(product.copy(filters = listOf("team:other"))) == ShopTransactionResult.PermissionDenied && balance() == 500)
        check(buy(product) == ShopTransactionResult.Success && balance() == 400 && fake.inventory.countItem(Items.GOLD_INGOT) == 2)
        for (i in 0..35) fake.inventory.setItem(i, ItemStack(Items.DIRT, 64))
        fake.inventory.setItem(0, ItemStack(Items.GOLD_INGOT, 63))
        check(buy(product) == ShopTransactionResult.NoSpace && balance() == 400 && fake.inventory.countItem(Items.GOLD_INGOT) == 63)
        println("SUITE PASS audit-inventory balance, team filter, success, partial-space refund")
        val old = SpawnPlatformManager.getPlatforms()
        try {
            SpawnPlatformManager.setPlatforms(emptyList())
            check(buy(entity) is ShopTransactionResult.NoSpawnPlatforms && balance() == 400)
            val pad = SpawnPlatform("audit", "audit", p.x, p.y, p.z, level.dimension())
            SpawnPlatformManager.setPlatforms(listOf(pad))
            check(buy(entity) is ShopTransactionResult.SpawnPlatformOccupied && balance() == 400)
            SpawnPlatformManager.setPlatforms(listOf(pad.copy(x = p.x + 12.0)))
            check(buy(entity.copy(entityType = ResourceLocation.parse("audit:absent"))) == ShopTransactionResult.EntitySpawnFailed && balance() == 400)
            check(buy(entity) is ShopTransactionResult.EntitySpawned && balance() == 300)
            check(buy(entity) is ShopTransactionResult.SpawnPlatformOccupied && balance() == 300)
            println("SUITE PASS audit-platform missing, occupied, absent entity, real spawn, repeat denied")
        } finally { SpawnPlatformManager.setPlatforms(old) }
        val board = p.scoreboard
        check(board.getPlayersTeam(fake.scoreboardName) == null)
        val key = "audit_side"
        val team = board.addPlayerTeam(key)
        try {
            board.addPlayerToTeam(fake.scoreboardName, team)
            board.addPlayerToTeam(p.scoreboardName, team)
            check(MatchTeams.sameTeam(p, fake))
            check(ShopConfigManager.checkFilters(p, listOf("team:audit_*")))
            board.removePlayerFromTeam(fake.scoreboardName)
            SvoTeamResolver.register(SvoTeamResolver.DEFAULT_MODE) { SvoTeamAssignment("green") }.use {
                verifyLifePurchases(level)
                check(SvoTeamResolver.resolve(p).teamId == SvoTeamResolver.resolve(fake).teamId)
                val metric = MatchTeams.sameTeam(p, fake)
                val shop = ShopConfigManager.checkFilters(p, listOf("team:green"))
                check(metric && shop && !ShopConfigManager.checkFilters(p, listOf("team:audit_*")))
                check(MatchTeams.timelineName(p, null) == "green")
                check(dev.baechka.playerrevive_compat.ReviveCompat.teamId(fake) == "green")
                println("SUITE PASS unified-team custom provider, shop, revive and metrics")
                println("AUDIT custom-team sameSide=true sameTeamMetrics=$metric shopGreen=$shop")
            }
        } finally { board.removePlayerTeam(team) }
        val nether = checkNotNull(p.server.getLevel(net.minecraft.world.level.Level.NETHER))
        println("AUDIT dimensions overworld=${balance()} nether=${PlayerBalanceManager.get(nether).getBalance(fake.uuid)}")
        val gunItem = BuiltInRegistries.ITEM.get(ResourceLocation.parse("tacz:modern_kinetic_gun"))
        check(gunItem != Items.AIR)
        val grant = ItemStack(gunItem)
        ShopItemData.apply(grant, TagParser.parseTag("{GunId:'tacz:ak47',GunCurrentAmmoCount:17}"))
        val copy = ItemStack(gunItem)
        ShopItemData.apply(copy, TagParser.parseTag(checkNotNull(ShopItemData.export(grant))))
        val igun = checkNotNull(IGun.getIGunOrNull(copy))
        println("AUDIT tacz legacy requested=tacz:ak47 ammo=17 result=${igun.getGunId(copy)} ammo=${igun.getCurrentAmmoCount(copy)}")
        println("SUITE PASS audit-registry")
    }
}
