package ru.lavafrai.svogame.gameMod.svoex.usecases

import net.minecraft.network.chat.Component
import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.entity.item.ItemEntity
import net.minecraft.world.item.ItemStack
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3
import org.slf4j.Logger
import ru.lavafrai.svogame.gameMod.svoex.model.ExtractionDeathCardState
import ru.lavafrai.svogame.gameMod.svoex.model.ExtractionDeathCardStatus
import ru.lavafrai.svogame.gameMod.svoex.model.ExtractionMatchState
import ru.lavafrai.svogame.gameMod.svoex.model.ExtractionPlayerStatus
import java.util.UUID

/** Owns SVOEX death-card index and dog-tag physical rules. */
class SvoexDeathCardUseCase(
    private val server: MinecraftServer,
    private val logger: Logger,
    private val dogTags: SvoexDogTagItemUseCase,
    private val squads: SvoexSquads,
) {
    fun create(playerUuid: UUID, extraction: ExtractionMatchState, offline: Boolean): Pair<ExtractionDeathCardState, DogTagData> {
        val playerKey = playerUuid.toString()
        val squadId = squads.squadIdOf(playerUuid, extraction)
        val squadMemberUuids = squadId
            ?.let { squads.memberUuids(it, extraction).map(UUID::toString) }
            ?: emptyList()
        val livingSquadmates = squadMemberUuids.count { uuid ->
            uuid != playerKey && squads.isAlive(UUID.fromString(uuid), extraction)
        }
        val kind = when {
            livingSquadmates == 0 -> "squad_wipe"
            offline -> "offline"
            else -> "player"
        }
        val deathId = UUID.randomUUID().toString()
        val card = ExtractionDeathCardState(
            deathId = deathId,
            ownerPlayerUuid = playerKey,
            ownerSquadId = squadId,
        )
        val data = DogTagData(
            deathId = deathId,
            ownerPlayerUuid = playerKey,
            ownerSquadId = squadId,
            kind = kind,
            scoreValue = if (kind == "squad_wipe") 3 else 1,
            reviveable = kind == "player" || kind == "offline",
        )
        return card to data
    }

    fun createDogTag(data: DogTagData): ItemStack = dogTags.createStack(data)

    fun dropDogTag(level: ServerLevel, x: Double, y: Double, z: Double, stack: ItemStack) {
        val entity = ItemEntity(level, x, y + 0.35, z, stack)
        entity.setDefaultPickUpDelay()
        entity.setUnlimitedLifetime()
        level.addFreshEntity(entity)
    }

    fun dropDogTagsFromInventory(player: ServerPlayer) {
        for (slot in 0 until player.inventory.containerSize) {
            val stack = player.inventory.getItem(slot)
            if (!dogTags.isDogTag(stack)) continue
            val copy = stack.copy()
            player.inventory.setItem(slot, ItemStack.EMPTY)
            dropDogTag(player.serverLevel(), player.x, player.y, player.z, copy)
        }
    }

    fun discardDogTags(deathId: String): Int {
        var removed = 0
        server.playerList.players.forEach { player ->
            for (slot in 0 until player.inventory.containerSize) {
                val stack = player.inventory.getItem(slot)
                if (!isDogTagForDeath(stack, deathId)) continue
                removed += stack.count
                player.inventory.setItem(slot, ItemStack.EMPTY)
            }
        }

        val worldBounds = AABB.ofSize(Vec3(0.0, 128.0, 0.0), 60_000_000.0, 1024.0, 60_000_000.0)
        server.allLevels.forEach { level ->
            level.getEntitiesOfClass(ItemEntity::class.java, worldBounds) { entity ->
                isDogTagForDeath(entity.item, deathId)
            }.forEach { entity ->
                removed += entity.item.count
                entity.discard()
            }
        }
        if (removed > 0) {
            logger.info("[SVOEX] Dog tag copies discarded deathId=$deathId count=$removed")
        }
        return removed
    }

    fun discardUntouchedDogTag(deathId: String): Boolean {
        var removed = false
        val worldBounds = AABB.ofSize(Vec3(0.0, 128.0, 0.0), 60_000_000.0, 1024.0, 60_000_000.0)
        server.allLevels.forEach { level ->
            level.getEntitiesOfClass(ItemEntity::class.java, worldBounds) { entity ->
                dogTags.isDogTag(entity.item) && dogTags.deathId(entity.item) == deathId
            }.forEach { entity ->
                if (dogTags.isUntouched(entity.item)) {
                    entity.discard()
                    removed = true
                }
            }
        }
        if (removed) {
            logger.info("[SVOEX] Untouched dog tag discarded on reconnect deathId=$deathId")
        }
        return removed
    }

    fun handlePickup(player: ServerPlayer, stack: ItemStack, extraction: ExtractionMatchState): Boolean {
        if (!dogTags.isDogTag(stack)) return true
        if (dogTags.isFromAnotherMatch(stack)) {
            val deathId = dogTags.deathId(stack)
            player.sendSystemMessage(Component.literal("[SVOEX] This dog tag belongs to another operation."))
            discardStack(stack, "another_match", deathId)
            logger.info("[SVOEX] Dog tag pickup rejected reason=another_match player=${player.uuid}")
            return false
        }
        if (!squads.isAlive(player, extraction)) {
            player.sendSystemMessage(Component.literal("[SVOEX] Eliminated players cannot pick up dog tags."))
            logger.info("[SVOEX] Dog tag pickup rejected reason=player_not_alive player=${player.uuid}")
            return false
        }
        val deathId = dogTags.deathId(stack)
        if (deathId == null) {
            player.sendSystemMessage(Component.literal("[SVOEX] This dog tag is missing death data."))
            discardStack(stack, "malformed", null)
            logger.info("[SVOEX] Dog tag pickup rejected reason=malformed player=${player.uuid}")
            return false
        }
        val card = extraction.deathCards[deathId]
        if (card == null) {
            player.sendSystemMessage(Component.literal("[SVOEX] This dog tag is not registered in the current operation."))
            discardStack(stack, "unknown_death_card", deathId)
            logger.info("[SVOEX] Dog tag pickup rejected reason=unknown_death_card deathId=$deathId player=${player.uuid}")
            return false
        }
        if (card.status == ExtractionDeathCardStatus.CONFIRMED || card.status == ExtractionDeathCardStatus.REVIVED) {
            player.sendSystemMessage(Component.literal("[SVOEX] This dog tag is already resolved."))
            discardStack(stack, "resolved", deathId)
            logger.info("[SVOEX] Dog tag pickup rejected reason=resolved deathId=$deathId player=${player.uuid}")
            return false
        }
        logger.info("[SVOEX] Dog tag picked up deathId=$deathId player=${player.uuid}")
        dogTags.markTouched(stack)
        return true
    }

    private fun discardStack(stack: ItemStack, reason: String, deathId: String?) {
        val count = stack.count
        stack.count = 0
        logger.info("[SVOEX] Dog tag stack discarded reason=$reason deathId=${deathId ?: "-"} count=$count")
    }

    private fun isDogTagForDeath(stack: ItemStack, deathId: String): Boolean =
        dogTags.isDogTag(stack) && dogTags.deathId(stack) == deathId
}
