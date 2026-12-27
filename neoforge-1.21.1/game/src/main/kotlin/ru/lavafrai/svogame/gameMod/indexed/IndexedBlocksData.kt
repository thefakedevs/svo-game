package ru.lavafrai.svogame.gameMod.indexed

import net.minecraft.core.HolderLookup
import net.minecraft.core.BlockPos
import net.minecraft.nbt.CompoundTag
import net.minecraft.nbt.ListTag
import net.minecraft.nbt.Tag
import net.minecraft.world.level.saveddata.SavedData

data class IndexedBlockEntry(
    val type: String,
    val dimension: String,
    val pos: BlockPos,
    val blockId: String,
) {
    val key: String = key(dimension, pos)

    companion object {
        fun key(dimension: String, pos: BlockPos): String = dimension + ":" + pos.x + ":" + pos.y + ":" + pos.z
    }
}

class IndexedBlocksData : SavedData() {
    private val entries = linkedMapOf<String, IndexedBlockEntry>()

    fun upsert(entry: IndexedBlockEntry) {
        entries[entry.key] = entry
        setDirty()
    }

    fun remove(dimension: String, pos: BlockPos) {
        if (entries.remove(IndexedBlockEntry.key(dimension, pos)) != null) {
            setDirty()
        }
    }

    fun all(): List<IndexedBlockEntry> =
        entries.values.sortedWith(
            compareBy<IndexedBlockEntry> { it.dimension }
                .thenBy { it.type }
                .thenBy { it.pos.x }
                .thenBy { it.pos.y }
                .thenBy { it.pos.z }
        )

    override fun save(tag: CompoundTag, registries: HolderLookup.Provider): CompoundTag {
        val list = ListTag()
        entries.values.forEach { entry ->
            val item = CompoundTag()
            item.putString("type", entry.type)
            item.putString("dimension", entry.dimension)
            item.putInt("x", entry.pos.x)
            item.putInt("y", entry.pos.y)
            item.putInt("z", entry.pos.z)
            item.putString("blockId", entry.blockId)
            list.add(item)
        }
        tag.put("blocks", list)
        return tag
    }

    companion object {
        const val DATA_NAME = "indexed_blocks"

        @JvmStatic
        fun load(tag: CompoundTag, registries: HolderLookup.Provider): IndexedBlocksData {
            val data = IndexedBlocksData()
            val blocks = tag.getList("blocks", Tag.TAG_COMPOUND.toInt())
            for (index in 0 until blocks.size) {
                val item = blocks.getCompound(index)
                val dimension = item.getString("dimension").ifBlank { "minecraft:overworld" }
                val pos = BlockPos(item.getInt("x"), item.getInt("y"), item.getInt("z"))
                val type = item.getString("type").ifBlank { "unknown" }
                val blockId = item.getString("blockId").ifBlank { "unknown" }
                val entry = IndexedBlockEntry(type, dimension, pos, blockId)
                data.entries[entry.key] = entry
            }
            return data
        }
    }
}
