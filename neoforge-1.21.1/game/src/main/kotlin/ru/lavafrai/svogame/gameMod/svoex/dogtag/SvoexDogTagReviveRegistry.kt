package ru.lavafrai.svogame.gameMod.svoex.dogtag

import net.minecraft.core.HolderLookup
import net.minecraft.core.BlockPos
import net.minecraft.nbt.CompoundTag
import net.minecraft.nbt.ListTag
import net.minecraft.nbt.Tag
import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerLevel
import net.minecraft.world.level.saveddata.SavedData
import java.util.UUID

data class RevivableDogTagEntry(
    val ownerUuid: UUID,
    val teamId: String?,
    val dimension: String,
    val pos: BlockPos,
    val entityUuid: UUID,
)

class SvoexDogTagReviveRegistry : SavedData() {
    private val entries = linkedMapOf<UUID, RevivableDogTagEntry>()

    fun upsert(entry: RevivableDogTagEntry) {
        if (entries[entry.ownerUuid] == entry) return
        entries[entry.ownerUuid] = entry
        setDirty()
    }

    fun remove(ownerUuid: UUID): RevivableDogTagEntry? =
        entries.remove(ownerUuid)?.also { setDirty() }

    fun get(ownerUuid: UUID): RevivableDogTagEntry? = entries[ownerUuid]

    fun all(): List<RevivableDogTagEntry> = entries.values.toList()

    fun hasRevivableTeamMember(teamId: String?, exceptOwner: UUID? = null): Boolean {
        if (teamId == null) return false
        return entries.values.any { it.ownerUuid != exceptOwner && it.teamId == teamId }
    }

    override fun save(tag: CompoundTag, registries: HolderLookup.Provider): CompoundTag {
        val list = ListTag()
        entries.values.forEach { entry ->
            val item = CompoundTag()
            item.putUUID("ownerUuid", entry.ownerUuid)
            entry.teamId?.let { item.putString("teamId", it) }
            item.putString("dimension", entry.dimension)
            item.putInt("x", entry.pos.x)
            item.putInt("y", entry.pos.y)
            item.putInt("z", entry.pos.z)
            item.putUUID("entityUuid", entry.entityUuid)
            list.add(item)
        }
        tag.put("dogTags", list)
        return tag
    }

    companion object {
        private const val DATA_NAME = "svoex_revivable_dog_tags"

        fun data(server: MinecraftServer): SvoexDogTagReviveRegistry =
            data(server.overworld())

        fun data(level: ServerLevel): SvoexDogTagReviveRegistry =
            level.server.overworld().dataStorage.computeIfAbsent(
                SavedData.Factory(::SvoexDogTagReviveRegistry, SvoexDogTagReviveRegistry::load),
                DATA_NAME,
            )

        @JvmStatic
        fun load(tag: CompoundTag, registries: HolderLookup.Provider): SvoexDogTagReviveRegistry {
            val data = SvoexDogTagReviveRegistry()
            val list = tag.getList("dogTags", Tag.TAG_COMPOUND.toInt())
            for (index in 0 until list.size) {
                val item = list.getCompound(index)
                if (!item.hasUUID("ownerUuid") || !item.hasUUID("entityUuid")) continue
                val ownerUuid = item.getUUID("ownerUuid")
                data.entries[ownerUuid] = RevivableDogTagEntry(
                    ownerUuid = ownerUuid,
                    teamId = item.getString("teamId").ifBlank { null },
                    dimension = item.getString("dimension").ifBlank { "minecraft:overworld" },
                    pos = BlockPos(item.getInt("x"), item.getInt("y"), item.getInt("z")),
                    entityUuid = item.getUUID("entityUuid"),
                )
            }
            return data
        }
    }
}
