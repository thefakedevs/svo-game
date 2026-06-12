package ru.lavafrai.svogame.gameMod.extraction.authoring

import net.minecraft.core.BlockPos
import net.minecraft.core.NonNullList
import net.minecraft.nbt.CompoundTag
import net.minecraft.network.chat.Component
import net.minecraft.world.Container
import net.minecraft.world.ContainerHelper
import net.minecraft.world.entity.player.Inventory
import net.minecraft.world.entity.player.Player
import net.minecraft.world.inventory.AbstractContainerMenu
import net.minecraft.world.inventory.ChestMenu
import net.minecraft.world.item.ItemStack
import net.minecraft.world.level.block.entity.BlockEntity
import net.minecraft.world.level.block.state.BlockState
import ru.lavafrai.svogame.gameMod.SvoGameMod
import java.util.UUID
import java.util.Random

class ExtractionPoiBlockEntity(
    pos: BlockPos,
    state: BlockState,
) : BlockEntity(SvoGameMod.Companion.BlockEntities.EXTRACTION_POI.get(), pos, state), Container, net.minecraft.world.MenuProvider {
    var poiId: String = newPoiId()
    var poiType: String = ExtractionPoiType.LOOT_CONTAINER.id
    var preset: String? = null
    var settingsJson: String = "{}"
    var lootGenerated: Boolean = false
    var containerDestroyed: Boolean = false
    private val items: NonNullList<ItemStack> = NonNullList.withSize(CONTAINER_SIZE, ItemStack.EMPTY)

    fun ensureDefaults(type: ExtractionPoiType, presetFromItem: String?) {
        if (poiId.isBlank()) poiId = newPoiId()
        poiType = type.id
        preset = presetFromItem ?: preset ?: type.defaultPreset
        setChanged()
        ExtractionAuthoringRuntime.register(this)
    }

    fun regenerateId() {
        poiId = newPoiId()
        setChanged()
    }

    override fun saveAdditional(tag: CompoundTag) {
        super.saveAdditional(tag)
        tag.putString("poiId", poiId)
        tag.putString("poiType", poiType)
        preset?.let { tag.putString("preset", it) }
        tag.putString("settingsJson", settingsJson)
        tag.putBoolean("lootGenerated", lootGenerated)
        tag.putBoolean("containerDestroyed", containerDestroyed)
        ContainerHelper.saveAllItems(tag, items)
    }

    override fun load(tag: CompoundTag) {
        super.load(tag)
        poiId = tag.getString("poiId").ifBlank { newPoiId() }
        poiType = tag.getString("poiType").ifBlank { ExtractionPoiType.LOOT_CONTAINER.id }
        preset = tag.getString("preset").ifBlank { null }
        settingsJson = tag.getString("settingsJson").ifBlank { "{}" }
        lootGenerated = tag.getBoolean("lootGenerated")
        containerDestroyed = tag.getBoolean("containerDestroyed")
        items.clear()
        ContainerHelper.loadAllItems(tag, items)
    }

    override fun onLoad() {
        super.onLoad()
        ExtractionAuthoringRuntime.register(this)
    }

    override fun setRemoved() {
        ExtractionAuthoringRuntime.unregister(this)
        super.setRemoved()
    }

    fun toSummary(): String {
        return "poiId=$poiId type=$poiType preset=${preset ?: "-"} pos=${blockPos.x},${blockPos.y},${blockPos.z}"
    }

    override fun getContainerSize(): Int = CONTAINER_SIZE

    override fun isEmpty(): Boolean = items.all { it.isEmpty }

    override fun getItem(slot: Int): ItemStack = items[slot]

    override fun removeItem(slot: Int, amount: Int): ItemStack {
        val stack = ContainerHelper.removeItem(items, slot, amount)
        if (!stack.isEmpty) setChanged()
        return stack
    }

    override fun removeItemNoUpdate(slot: Int): ItemStack {
        return ContainerHelper.takeItem(items, slot)
    }

    override fun setItem(slot: Int, stack: ItemStack) {
        items[slot] = stack
        if (stack.count > maxStackSize) stack.count = maxStackSize
        setChanged()
    }

    override fun stillValid(player: Player): Boolean {
        return !containerDestroyed && Container.stillValidBlockEntity(this, player)
    }

    override fun clearContent() {
        items.clear()
        setChanged()
    }

    override fun getDisplayName(): Component {
        return Component.literal("SVOEX Cache ${preset ?: "unknown"}")
    }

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

        private fun newPoiId(): String = "poi_${UUID.randomUUID().toString().replace("-", "").take(12)}"
    }
}
