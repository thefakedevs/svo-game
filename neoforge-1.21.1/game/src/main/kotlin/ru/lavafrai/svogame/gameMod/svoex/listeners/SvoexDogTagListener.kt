package ru.lavafrai.svogame.gameMod.svoex.listeners

import net.minecraft.core.component.DataComponents
import net.minecraft.world.item.component.CustomData
import com.mojang.logging.LogUtils
import net.minecraft.core.BlockPos
import net.minecraft.core.particles.ParticleTypes
import net.minecraft.core.registries.Registries
import net.minecraft.resources.ResourceKey
import net.minecraft.resources.ResourceLocation
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.sounds.SoundEvents
import net.minecraft.sounds.SoundSource
import net.minecraft.world.entity.item.ItemEntity
import net.minecraft.world.item.ItemStack
import net.neoforged.neoforge.event.tick.LevelTickEvent
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent
import net.neoforged.neoforge.event.entity.item.ItemExpireEvent
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent
import net.neoforged.neoforge.event.entity.player.ItemEntityPickupEvent
import net.neoforged.neoforge.event.entity.player.PlayerEvent
import net.neoforged.bus.api.SubscribeEvent
import ru.lavafrai.svogame.gameMod.ctf.api.CtfGameAccess
import ru.lavafrai.svogame.gameMod.shared.data.GameServerState
import ru.lavafrai.svogame.gameMod.svoex.content.SvoexContent
import ru.lavafrai.svogame.gameMod.svoex.dogtag.RevivableDogTagEntry
import ru.lavafrai.svogame.gameMod.svoex.dogtag.SvoexDogTagEntityRules
import ru.lavafrai.svogame.gameMod.svoex.dogtag.SvoexDogTagReviveRegistry
import ru.lavafrai.svogame.gameMod.svoex.item.DogTagData
import ru.lavafrai.svogame.gameMod.svoex.spectator.SvoexSpectatorBridge
import ru.lavafrai.svogame.gameMod.svoex.state.SvoexPlayerStateStorage
import ru.lavafrai.svogame.shared.models.match.GameModeIds
import java.util.UUID

class SvoexDogTagListener(
    private val controller: CtfGameAccess,
) {
    private val logger = LogUtils.getLogger()

    @SubscribeEvent
    fun onPlayerDeath(event: LivingDeathEvent) {
        if (!isExtractionActive()) return
        val player = event.entity as? ServerPlayer ?: return
        val teamId = controller.teams.getExtractionSquadId(player)
        logger.info("[SVOEX][DOGTAG][DEATH] player=${playerSummary(player)} team=$teamId source=${event.source.msgId}")
        val deathPos = player.position()
        val droppedInventory = dropInventoryDogTags(player, deathPos)
        SvoexDogTagReviveRegistry.data(player.server).remove(player.uuid)
        SvoexSpectatorBridge.markDown(player, teamId)
        val teamWiped = SvoexSpectatorBridge.isSquadWiped(player, teamId)
        val entity = dropDogTag(
            dropOrigin = player,
            owner = player,
            teamId = teamId,
            allowsRevive = false,
            isSquadWipe = teamWiped,
            registerRevive = false,
            pos = deathPos,
        )
        SvoexSpectatorBridge.eliminateSquadIfWiped(player, teamId)
        logger.info("[SVOEX][DOGTAG][DEATH_DONE] player=${playerSummary(player)} droppedInventoryDogTags=$droppedInventory teamWiped=$teamWiped entity=${entitySummary(entity)} state=${SvoexPlayerStateStorage.data(player.server).lifeState(player.uuid)}")
    }

    @SubscribeEvent
    fun onPlayerLogout(event: PlayerEvent.PlayerLoggedOutEvent) {
        if (!isExtractionActive()) return
        val player = event.entity as? ServerPlayer ?: return
        logger.info("[SVOEX][DOGTAG][LOGOUT] player=${playerSummary(player)} alive=${SvoexSpectatorBridge.isPlayerAlive(player)}")
        val droppedInventory = dropInventoryDogTags(player)

        val teamId = controller.teams.getExtractionSquadId(player)
        if (!SvoexSpectatorBridge.isPlayerAlive(player)) {
            logger.info("[SVOEX][DOGTAG][LOGOUT_DONE] player=${playerSummary(player)} droppedInventoryDogTags=$droppedInventory offlineDrop=false reason=not_alive")
            return
        }
        val entity = dropDogTag(
            dropOrigin = player,
            owner = player,
            teamId = teamId,
            allowsRevive = true,
            isSquadWipe = false,
            registerRevive = true,
        )
        logger.info("[SVOEX][DOGTAG][LOGOUT_DONE] player=${playerSummary(player)} droppedInventoryDogTags=$droppedInventory offlineDrop=true entity=${entitySummary(entity)}")
    }

    @SubscribeEvent
    fun onPlayerLogin(event: PlayerEvent.PlayerLoggedInEvent) {
        if (!isExtractionActive()) return
        val player = event.entity as? ServerPlayer ?: return
        logger.info("[SVOEX][DOGTAG][LOGIN] player=${playerSummary(player)}")
        controller.preparePlayer(player)
        val registry = SvoexDogTagReviveRegistry.data(player.server)
        val entry = registry.get(player.uuid)
        if (entry == null) {
            logger.info("[SVOEX][DOGTAG][LOGIN_NO_ENTRY] player=${playerSummary(player)}")
            return
        }
        logger.info("[SVOEX][DOGTAG][LOGIN_ENTRY] player=${playerSummary(player)} entry=${entrySummary(entry)}")
        val dogTag = loadRevivableDogTag(player, entry)
        if (dogTag != null) {
            dogTag.discard()
            registry.remove(player.uuid)
            SvoexSpectatorBridge.markAlive(player)
            playDogTagLoginReviveEffect(player)
            logger.info("[SVOEX][DOGTAG][LOGIN_RESTORED] player=${playerSummary(player)} removedEntity=${entitySummary(dogTag)}")
            return
        }

        registry.remove(player.uuid)
        SvoexSpectatorBridge.markDown(player, entry.teamId)
        SvoexSpectatorBridge.eliminateSquadIfWiped(player, entry.teamId)
        logger.info("[SVOEX][DOGTAG][LOGIN_DOWN] player=${playerSummary(player)} reason=revivable_tag_missing entry=${entrySummary(entry)}")
    }

    @SubscribeEvent
    fun onDogTagPickup(event: ItemEntityPickupEvent.Pre) {
        if (!isExtractionActive()) return
        val itemEntity = event.itemEntity
        val stack = itemEntity.item
        if (!stack.isDogTag()) return
        val data = DogTagData.from(stack)
        val player = event.player as? ServerPlayer ?: return
        logger.info("[SVOEX][DOGTAG][PICKUP] player=${playerSummary(player)} entity=${entitySummary(itemEntity)} tag=${dogTagDataSummary(data)}")
        if (!data.allowsRevive || data.ownerUuid == null) {
            logger.info("[SVOEX][DOGTAG][PICKUP_NORMAL] player=${playerSummary(player)} entity=${entitySummary(itemEntity)}")
            return
        }

        val registry = SvoexDogTagReviveRegistry.data(player.server)
        registry.remove(data.ownerUuid)
        SvoexSpectatorBridge.markDown(player, data.ownerUuid, data.teamId, data.ownerShowName)
        val teamWiped = SvoexSpectatorBridge.isSquadWiped(player, data.teamId)
        CustomData.update(DataComponents.CUSTOM_DATA, stack) { tag ->
            tag.putBoolean(DogTagData.ALLOWS_REVIVE, false)
            tag.putBoolean(DogTagData.IS_SQUAD_WIPE, teamWiped)
        }
        SvoexSpectatorBridge.eliminateSquadIfWiped(player, data.teamId)
        playDogTagRevivableCapturedEffect(player)
        logger.info("[SVOEX][DOGTAG][PICKUP_REVIVABLE_DONE] player=${playerSummary(player)} owner=${data.ownerUuid} teamWiped=$teamWiped tagNow=${dogTagSummary(stack)}")
    }

    @SubscribeEvent
    fun onDogTagExpire(event: ItemExpireEvent) {
        if (event.entity.item.isDogTag()) {
            logger.info("[SVOEX][DOGTAG][EXPIRE_CANCELLED] entity=${entitySummary(event.entity)} tag=${dogTagSummary(event.entity.item)}")
            event.addExtraLife(6000)
        }
    }

    @SubscribeEvent
    fun onDogTagJoinLevel(event: EntityJoinLevelEvent) {
        val itemEntity = event.entity as? ItemEntity ?: return
        if (itemEntity.item.isDogTag()) {
            SvoexDogTagEntityRules.normalize(itemEntity)
            logger.info("[SVOEX][DOGTAG][JOIN_LEVEL] entity=${entitySummary(itemEntity)} tag=${dogTagSummary(itemEntity.item)}")
        }
    }

    @SubscribeEvent
    fun onLevelTick(event: LevelTickEvent.Post) {
        val level = event.level as? ServerLevel ?: return
        level.allEntities.forEach { entity ->
            val itemEntity = entity as? ItemEntity ?: return@forEach
            if (!itemEntity.item.isDogTag()) return@forEach
            SvoexDogTagEntityRules.tickDogTagEntity(level, itemEntity)
            refreshRevivableDogTagRegistry(level, itemEntity)
        }
    }

    private fun dropInventoryDogTags(player: ServerPlayer, pos: net.minecraft.world.phys.Vec3 = player.position()): Int {
        var dropped = 0
        val inventory = player.inventory
        for (slot in 0 until inventory.containerSize) {
            val stack = inventory.getItem(slot)
            if (!stack.isDogTag()) continue
            logger.info("[SVOEX][DOGTAG][DROP_INVENTORY] player=${playerSummary(player)} slot=$slot tag=${dogTagSummary(stack)}")
            normalizeInventoryDogTag(player, stack)
            inventory.setItem(slot, ItemStack.EMPTY)
            dropStackAt(player, pos, stack)
            dropped += 1
        }
        return dropped
    }

    private fun normalizeInventoryDogTag(player: ServerPlayer, stack: ItemStack) {
        val data = DogTagData.from(stack)
        if (!data.allowsRevive || data.ownerUuid == null) return
        logger.info("[SVOEX][DOGTAG][NORMALIZE_INVENTORY] player=${playerSummary(player)} tag=${dogTagDataSummary(data)}")
        SvoexDogTagReviveRegistry.data(player.server).remove(data.ownerUuid)
        SvoexSpectatorBridge.markDown(player, data.ownerUuid, data.teamId, data.ownerShowName)
        CustomData.update(DataComponents.CUSTOM_DATA, stack) { tag ->
            tag.putBoolean(DogTagData.ALLOWS_REVIVE, false)
            tag.putBoolean(DogTagData.IS_SQUAD_WIPE, SvoexSpectatorBridge.isSquadWiped(player, data.teamId))
        }
        SvoexSpectatorBridge.eliminateSquadIfWiped(player, data.teamId)
        logger.info("[SVOEX][DOGTAG][NORMALIZE_INVENTORY_DONE] owner=${data.ownerUuid} tagNow=${dogTagSummary(stack)}")
    }

    private fun dropDogTag(
        dropOrigin: ServerPlayer,
        owner: ServerPlayer,
        teamId: String?,
        allowsRevive: Boolean,
        isSquadWipe: Boolean,
        registerRevive: Boolean,
        pos: net.minecraft.world.phys.Vec3 = dropOrigin.position(),
    ): ItemEntity {
        val stack = ItemStack(SvoexContent.DOG_TAG.get())
        CustomData.update(DataComponents.CUSTOM_DATA, stack) { tag ->
            tag.putUUID(DogTagData.OWNER_UUID, owner.uuid)
            tag.putString(DogTagData.OWNER_SHOW_NAME, owner.name.string)
            tag.putBoolean(DogTagData.ALLOWS_REVIVE, allowsRevive)
            teamId?.let { tag.putString(DogTagData.TEAM_ID, it) }
            tag.putBoolean(DogTagData.IS_SQUAD_WIPE, isSquadWipe)
        }
        logger.info("[SVOEX][DOGTAG][DROP_CREATE] dropOrigin=${playerSummary(dropOrigin)} owner=${owner.uuid} team=$teamId allowsRevive=$allowsRevive squadWipe=$isSquadWipe registerRevive=$registerRevive tag=${dogTagSummary(stack)}")
        val entity = dropStackAt(dropOrigin, pos, stack)
        if (registerRevive) {
            val entry = RevivableDogTagEntry(
                ownerUuid = owner.uuid,
                teamId = teamId,
                dimension = dimensionId(dropOrigin.serverLevel()),
                pos = entity.blockPosition(),
                entityUuid = entity.uuid,
            )
            SvoexDogTagReviveRegistry.data(dropOrigin.server).upsert(entry)
            logger.info("[SVOEX][DOGTAG][REVIVE_REGISTRY_UPSERT] entry=${entrySummary(entry)}")
        }
        return entity
    }

    private fun dropStackAt(dropOrigin: ServerPlayer, pos: net.minecraft.world.phys.Vec3, stack: ItemStack): ItemEntity {
        val entity = ItemEntity(dropOrigin.level(), pos.x, pos.y, pos.z, stack.copy())
        SvoexDogTagEntityRules.normalize(entity)
        entity.setPickUpDelay(DOG_TAG_PICKUP_DELAY_TICKS)
        dropOrigin.level().addFreshEntity(entity)
        playDogTagDropEffect(dropOrigin, entity)
        logger.info("[SVOEX][DOGTAG][DROP_ENTITY] dropOrigin=${playerSummary(dropOrigin)} entity=${entitySummary(entity)} tag=${dogTagSummary(entity.item)}")
        return entity
    }


    private fun playDogTagDropEffect(player: ServerPlayer, entity: ItemEntity) {
        val level = player.level() as? ServerLevel ?: return
        val data = DogTagData.from(entity.item)
        val particle = if (data.allowsRevive) ParticleTypes.ENCHANT else ParticleTypes.SMOKE
        val pitch = if (data.allowsRevive) 1.25f else 0.85f
        level.playSound(null, entity.blockPosition(), SoundEvents.EXPERIENCE_ORB_PICKUP, SoundSource.PLAYERS, 0.45f, pitch)
        level.sendParticles(particle, entity.x, entity.y + 0.25, entity.z, 12, 0.25, 0.25, 0.25, 0.025)
        logger.info("[SVOEX][DOGTAG][FX] event=drop entity=${entitySummary(entity)} allowsRevive=${data.allowsRevive}")
    }

    private fun playDogTagRevivableCapturedEffect(player: ServerPlayer) {
        val level = player.level() as? ServerLevel ?: return
        level.playSound(null, player.blockPosition(), SoundEvents.BEACON_DEACTIVATE, SoundSource.PLAYERS, 0.55f, 1.15f)
        level.sendParticles(ParticleTypes.SMOKE, player.x, player.y + 0.9, player.z, 14, 0.35, 0.45, 0.35, 0.02)
        logger.info("[SVOEX][DOGTAG][FX] event=revivable_captured player=${playerSummary(player)}")
    }

    private fun playDogTagLoginReviveEffect(player: ServerPlayer) {
        val level = player.level() as? ServerLevel ?: return
        level.playSound(null, player.blockPosition(), SoundEvents.PLAYER_LEVELUP, SoundSource.PLAYERS, 0.8f, 1.35f)
        level.sendParticles(ParticleTypes.TOTEM_OF_UNDYING, player.x, player.y + 1.0, player.z, 28, 0.65, 0.8, 0.65, 0.08)
        logger.info("[SVOEX][DOGTAG][FX] event=login_revive player=${playerSummary(player)}")
    }

    private fun loadRevivableDogTag(player: ServerPlayer, entry: RevivableDogTagEntry): ItemEntity? {
        val level = levelById(player, entry.dimension)
        if (level == null) {
            logger.warn("[SVOEX][DOGTAG][LOAD_REVIVABLE_FAIL] reason=dimension_missing player=${playerSummary(player)} entry=${entrySummary(entry)}")
            return null
        }
        logger.info("[SVOEX][DOGTAG][LOAD_REVIVABLE] player=${playerSummary(player)} entry=${entrySummary(entry)} radius=$REVIVABLE_DOG_TAG_SEARCH_RADIUS_BLOCKS")
        loadChunksAround(level, entry.pos, REVIVABLE_DOG_TAG_SEARCH_RADIUS_BLOCKS)
        val searchBox = net.minecraft.world.phys.AABB.ofSize(
            entry.pos.center,
            REVIVABLE_DOG_TAG_SEARCH_RADIUS_BLOCKS * 2.0,
            REVIVABLE_DOG_TAG_SEARCH_RADIUS_BLOCKS * 2.0,
            REVIVABLE_DOG_TAG_SEARCH_RADIUS_BLOCKS * 2.0,
        )
        val nearby = level.getEntitiesOfClass(ItemEntity::class.java, searchBox)
            .filter { entity -> entity.item.isRevivableDogTagFor(entry.ownerUuid) }
        logger.info("[SVOEX][DOGTAG][LOAD_REVIVABLE_SEARCH] player=${playerSummary(player)} nearby=${nearby.size} exactEntity=${nearby.any { it.uuid == entry.entityUuid }} candidates=${nearby.joinToString { entitySummary(it) }}")
        val selected = nearby.firstOrNull { it.uuid == entry.entityUuid }
            ?: nearby.minByOrNull { it.distanceToSqr(entry.pos.x + 0.5, entry.pos.y + 0.5, entry.pos.z + 0.5) }
            ?: findLoadedRevivableDogTag(player, entry.ownerUuid)
        logger.info("[SVOEX][DOGTAG][LOAD_REVIVABLE_RESULT] player=${playerSummary(player)} selected=${selected?.let(::entitySummary)}")
        return selected
    }

    private fun findLoadedRevivableDogTag(player: ServerPlayer, ownerUuid: UUID): ItemEntity? {
        logger.info("[SVOEX][DOGTAG][LOAD_REVIVABLE_FALLBACK] player=${playerSummary(player)} owner=$ownerUuid scanningLoadedLevels=${player.server.allLevels.count()}")
        for (level in player.server.allLevels) {
            for (entity in level.allEntities) {
                val itemEntity = entity as? ItemEntity ?: continue
                if (itemEntity.item.isRevivableDogTagFor(ownerUuid)) {
                    logger.info("[SVOEX][DOGTAG][LOAD_REVIVABLE_FALLBACK_FOUND] player=${playerSummary(player)} entity=${entitySummary(itemEntity)}")
                    return itemEntity
                }
            }
        }
        logger.info("[SVOEX][DOGTAG][LOAD_REVIVABLE_FALLBACK_MISS] player=${playerSummary(player)} owner=$ownerUuid")
        return null
    }

    private fun refreshRevivableDogTagRegistry(level: ServerLevel, itemEntity: ItemEntity) {
        val data = DogTagData.from(itemEntity.item)
        if (!data.allowsRevive || data.ownerUuid == null) return
        SvoexDogTagReviveRegistry.data(level.server).upsert(
            RevivableDogTagEntry(
                ownerUuid = data.ownerUuid,
                teamId = data.teamId,
                dimension = dimensionId(level),
                pos = itemEntity.blockPosition(),
                entityUuid = itemEntity.uuid,
            )
        )
    }

    private fun loadChunksAround(level: ServerLevel, center: BlockPos, radiusBlocks: Int) {
        val minChunkX = (center.x - radiusBlocks) shr 4
        val maxChunkX = (center.x + radiusBlocks) shr 4
        val minChunkZ = (center.z - radiusBlocks) shr 4
        val maxChunkZ = (center.z + radiusBlocks) shr 4
        logger.info("[SVOEX][DOGTAG][LOAD_CHUNKS] dim=${dimensionId(level)} center=${posSummary(center)} chunkX=$minChunkX..$maxChunkX chunkZ=$minChunkZ..$maxChunkZ")
        for (chunkX in minChunkX..maxChunkX) {
            for (chunkZ in minChunkZ..maxChunkZ) {
                level.chunkSource.getChunk(chunkX, chunkZ, true)
            }
        }
    }

    private fun isExtractionActive(): Boolean {
        val current = controller.state as? GameServerState.InGame ?: return false
        return current.game.modeId == GameModeIds.EXTRACTION
    }

    private fun ItemStack.isDogTag(): Boolean = item == SvoexContent.DOG_TAG.get()

    private fun ItemStack.isRevivableDogTagFor(ownerUuid: UUID): Boolean {
        val data = DogTagData.from(this)
        return data.ownerUuid == ownerUuid && data.allowsRevive
    }

    private fun dimensionId(level: ServerLevel): String = level.dimension().location().toString()

    private fun levelById(player: ServerPlayer, dimension: String): ServerLevel? {
        val location = ResourceLocation.tryParse(dimension) ?: return null
        val key = ResourceKey.create(Registries.DIMENSION, location)
        return player.server.getLevel(key)
    }

    private fun playerSummary(player: ServerPlayer): String =
        "${player.scoreboardName}{uuid=${player.uuid},team=${controller.teams.getExtractionSquadId(player)},life=${SvoexPlayerStateStorage.data(player.server).lifeState(player.uuid)},pos=${posSummary(player.blockPosition())}}"

    private fun entitySummary(entity: ItemEntity): String =
        "${entity.uuid}{dim=${dimensionId(entity.level() as ServerLevel)},pos=${posSummary(entity.blockPosition())},age=${entity.age}}"

    private fun dogTagSummary(stack: ItemStack): String =
        if (!stack.isDogTag()) "item=${stack.item} count=${stack.count}" else "item=${stack.item} count=${stack.count} ${dogTagDataSummary(DogTagData.from(stack))}"

    private fun dogTagDataSummary(data: DogTagData): String =
        "owner=${data.ownerUuid} ownerName=${data.ownerShowName} team=${data.teamId} allowsRevive=${data.allowsRevive} squadWipe=${data.isSquadWipe}"

    private fun entrySummary(entry: RevivableDogTagEntry): String =
        "owner=${entry.ownerUuid} team=${entry.teamId} dim=${entry.dimension} pos=${posSummary(entry.pos)} entity=${entry.entityUuid}"

    private fun posSummary(pos: BlockPos): String = "${pos.x},${pos.y},${pos.z}"

    companion object {
        private const val DOG_TAG_PICKUP_DELAY_TICKS = 40
        private const val REVIVABLE_DOG_TAG_SEARCH_RADIUS_BLOCKS = 64
    }
}
