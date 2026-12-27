package ru.lavafrai.svogame.gameMod.svoex.loot

import net.minecraft.core.HolderLookup
import net.minecraft.core.BlockPos
import net.minecraft.core.NonNullList
import net.minecraft.nbt.CompoundTag
import net.minecraft.network.chat.Component
import net.minecraft.world.Container
import net.minecraft.world.ContainerHelper
import net.minecraft.world.MenuProvider
import net.minecraft.world.entity.player.Inventory
import net.minecraft.world.entity.player.Player
import net.minecraft.world.inventory.AbstractContainerMenu
import net.minecraft.world.inventory.ChestMenu
import net.minecraft.world.item.ItemStack
import net.minecraft.world.level.block.entity.BlockEntity
import net.minecraft.world.level.block.state.BlockState
import ru.lavafrai.svogame.gameMod.svoex.content.SvoexContent
import ru.lavafrai.svogame.gameMod.indexed.IndexedBlocks
import java.util.Random

class LootContainerBlockEntity(
    pos: BlockPos,
    state: BlockState,
) : BlockEntity(SvoexContent.LOOT_CONTAINER_BLOCK_ENTITY.get(), pos, state), Container, MenuProvider {
    var lootTableId: String = DEFAULT_LOOT_TABLE_ID
    var lootGenerated: Boolean = false
    var containerDestroyed: Boolean = false
    private val items: NonNullList<ItemStack> = NonNullList.withSize(CONTAINER_SIZE, ItemStack.EMPTY)

    fun configureLootTable(id: String?) {
        lootTableId = id?.ifBlank { null } ?: DEFAULT_LOOT_TABLE_ID
        setChanged()
    }

    override fun saveAdditional(tag: CompoundTag, registries: HolderLookup.Provider) {
        super.saveAdditional(tag, registries)
        tag.putString("lootTableId", lootTableId)
        tag.putBoolean("lootGenerated", lootGenerated)
        tag.putBoolean("containerDestroyed", containerDestroyed)
        ContainerHelper.saveAllItems(tag, items, registries)
    }

    override fun loadAdditional(tag: CompoundTag, registries: HolderLookup.Provider) {
        super.loadAdditional(tag, registries)
        lootTableId = tag.getString("lootTableId").ifBlank { DEFAULT_LOOT_TABLE_ID }
        lootGenerated = tag.getBoolean("lootGenerated")
        containerDestroyed = tag.getBoolean("containerDestroyed")
        items.clear()
        ContainerHelper.loadAllItems(tag, items, registries)
    }

    override fun onLoad() {
        super.onLoad()
        IndexedBlocks.recordPresent(level ?: return, blockPos, blockState.block)
    }

    override fun setRemoved() {
        level?.let { IndexedBlocks.recordRemoved(it, blockPos, blockState.block) }
        super.setRemoved()
    }

    override fun getContainerSize(): Int = CONTAINER_SIZE

    override fun isEmpty(): Boolean = items.all { it.isEmpty }

    override fun getItem(slot: Int): ItemStack = items[slot]

    override fun removeItem(slot: Int, amount: Int): ItemStack {
        val stack = ContainerHelper.removeItem(items, slot, amount)
        if (!stack.isEmpty) setChanged()
        return stack
    }

    override fun removeItemNoUpdate(slot: Int): ItemStack = ContainerHelper.takeItem(items, slot)

    override fun setItem(slot: Int, stack: ItemStack) {
        items[slot] = stack
        if (stack.count > maxStackSize) stack.count = maxStackSize
        setChanged()
    }

    override fun stillValid(player: Player): Boolean = !containerDestroyed && Container.stillValidBlockEntity(this, player)

    override fun clearContent() {
        items.clear()
        setChanged()
    }

    override fun getDisplayName(): Component = Component.literal("SVOEX Case $lootTableId")

    override fun createMenu(containerId: Int, playerInventory: Inventory, player: Player): AbstractContainerMenu {
        return ChestMenu.threeRows(containerId, playerInventory, this)
    }

    fun addLootStacks(stacks: List<ItemStack>, random: Random) {
        val emptySlots = items.indices.filter { items[it].isEmpty }.toMutableList()
        stacks.forEach { stack ->
            if (stack.isEmpty || emptySlots.isEmpty()) return@forEach
            val slot = emptySlots.removeAt(random.nextInt(emptySlots.size))
            items[slot] = stack.copy()
        }
        setChanged()
    }

    fun nonEmptyContainerItems(): Int = items.count { !it.isEmpty }

    companion object {
        const val CONTAINER_SIZE = 27
        const val DEFAULT_LOOT_TABLE_ID = "common_t1"
    }
}
