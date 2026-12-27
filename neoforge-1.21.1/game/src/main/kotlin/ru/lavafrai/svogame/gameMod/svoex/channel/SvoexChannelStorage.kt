package ru.lavafrai.svogame.gameMod.svoex.channel

import net.minecraft.core.HolderLookup
import net.minecraft.core.BlockPos
import net.minecraft.nbt.CompoundTag
import net.minecraft.nbt.ListTag
import net.minecraft.nbt.Tag
import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerLevel
import net.minecraft.world.item.ItemStack
import net.minecraft.world.level.saveddata.SavedData
import java.util.UUID

enum class SvoexChannelKind {
    REVIVE,
    BOUNTY,
}

data class SvoexActiveChannel(
    val key: String,
    val kind: SvoexChannelKind,
    val dimension: String,
    val pos: BlockPos,
    val actorUuid: UUID,
    val teamId: String,
    val ownerUuid: UUID?,
    val ownerShowName: String?,
    val ownerTeamId: String?,
    val insertedTag: ItemStack,
    val startedAtGameTime: Long,
    val durationTicks: Int,
    var restored: Boolean = false,
)

class SvoexChannelStorage : SavedData() {
    private val activeChannels = linkedMapOf<String, SvoexActiveChannel>()
    private val bountyScores = linkedMapOf<String, Int>()

    fun get(key: String): SvoexActiveChannel? = activeChannels[key]

    fun all(): List<SvoexActiveChannel> = activeChannels.values.toList()

    fun put(channel: SvoexActiveChannel): Boolean {
        if (activeChannels.containsKey(channel.key)) return false
        activeChannels[channel.key] = channel
        setDirty()
        return true
    }

    fun remove(key: String): SvoexActiveChannel? {
        val removed = activeChannels.remove(key)
        if (removed != null) setDirty()
        return removed
    }

    fun addBountyScore(teamId: String, score: Int): Int {
        val total = (bountyScores[teamId] ?: 0) + score
        bountyScores[teamId] = total
        setDirty()
        return total
    }

    fun bountyScore(teamId: String): Int = bountyScores[teamId] ?: 0

    override fun save(tag: CompoundTag, registries: HolderLookup.Provider): CompoundTag {
        val channels = ListTag()
        activeChannels.values.forEach { channel ->
            val item = CompoundTag()
            item.putString("key", channel.key)
            item.putString("kind", channel.kind.name)
            item.putString("dimension", channel.dimension)
            item.putLong("pos", channel.pos.asLong())
            item.putUUID("actorUuid", channel.actorUuid)
            item.putString("teamId", channel.teamId)
            channel.ownerUuid?.let { item.putUUID("ownerUuid", it) }
            channel.ownerShowName?.let { item.putString("ownerShowName", it) }
            channel.ownerTeamId?.let { item.putString("ownerTeamId", it) }
            item.put("insertedTag", channel.insertedTag.saveOptional(registries))
            item.putLong("startedAtGameTime", channel.startedAtGameTime)
            item.putInt("durationTicks", channel.durationTicks)
            channels.add(item)
        }
        tag.put("channels", channels)

        val scores = ListTag()
        bountyScores.forEach { (teamId, score) ->
            val item = CompoundTag()
            item.putString("teamId", teamId)
            item.putInt("score", score)
            scores.add(item)
        }
        tag.put("bountyScores", scores)
        return tag
    }

    companion object {
        private const val DATA_NAME = "svoex_channels"

        fun data(server: MinecraftServer): SvoexChannelStorage = data(server.overworld())

        fun data(level: ServerLevel): SvoexChannelStorage =
            level.server.overworld().dataStorage.computeIfAbsent(
                SavedData.Factory(::SvoexChannelStorage, SvoexChannelStorage::load),
                DATA_NAME,
            )

        @JvmStatic
        fun load(tag: CompoundTag, registries: HolderLookup.Provider): SvoexChannelStorage {
            val data = SvoexChannelStorage()
            val channels = tag.getList("channels", Tag.TAG_COMPOUND.toInt())
            for (index in 0 until channels.size) {
                val item = channels.getCompound(index)
                val kind = runCatching { SvoexChannelKind.valueOf(item.getString("kind")) }.getOrNull() ?: continue
                if (!item.hasUUID("actorUuid")) continue
                val insertedTag = ItemStack.parseOptional(registries, item.getCompound("insertedTag"))
                if (insertedTag.isEmpty) continue
                val key = item.getString("key")
                if (key.isBlank()) continue
                data.activeChannels[key] = SvoexActiveChannel(
                    key = key,
                    kind = kind,
                    dimension = item.getString("dimension"),
                    pos = BlockPos.of(item.getLong("pos")),
                    actorUuid = item.getUUID("actorUuid"),
                    teamId = item.getString("teamId"),
                    ownerUuid = if (item.hasUUID("ownerUuid")) item.getUUID("ownerUuid") else null,
                    ownerShowName = item.getString("ownerShowName").ifBlank { null },
                    ownerTeamId = item.getString("ownerTeamId").ifBlank { null },
                    insertedTag = insertedTag,
                    startedAtGameTime = item.getLong("startedAtGameTime"),
                    durationTicks = item.getInt("durationTicks").coerceAtLeast(1),
                    restored = true,
                )
            }

            val scores = tag.getList("bountyScores", Tag.TAG_COMPOUND.toInt())
            for (index in 0 until scores.size) {
                val item = scores.getCompound(index)
                val teamId = item.getString("teamId")
                if (teamId.isBlank()) continue
                data.bountyScores[teamId] = item.getInt("score")
            }
            return data
        }
    }
}
