package ru.lavafrai.svogame.gameMod.svoex.content

import net.minecraft.core.registries.Registries
import net.minecraft.network.chat.Component
import net.minecraft.world.item.BlockItem
import net.minecraft.world.item.CreativeModeTab
import net.minecraft.world.item.Item
import net.minecraft.world.item.ItemStack
import net.minecraft.world.level.block.Block
import net.minecraft.world.level.block.Blocks as VanillaBlocks
import net.minecraft.world.level.block.entity.BlockEntityType
import net.minecraftforge.eventbus.api.IEventBus
import net.minecraftforge.registries.DeferredRegister
import net.minecraftforge.registries.ForgeRegistries
import net.minecraftforge.registries.RegistryObject
import ru.lavafrai.svogame.gameMod.common.SvoGameIds
import ru.lavafrai.svogame.gameMod.svoex.authoring.ReinforcedBlock
import ru.lavafrai.svogame.gameMod.svoex.geo.SvoexGeoBlockEntity
import ru.lavafrai.svogame.gameMod.svoex.geo.SvoexGeoIndexedBlock
import ru.lavafrai.svogame.gameMod.svoex.indexed.SvoexIndexedBlock
import ru.lavafrai.svogame.gameMod.svoex.indexed.SvoexIndexedBlockType
import ru.lavafrai.svogame.gameMod.svoex.item.DogTagItem
import ru.lavafrai.svogame.gameMod.svoex.item.ExtractionMapItem
import ru.lavafrai.svogame.gameMod.svoex.loot.LootContainerBlock
import ru.lavafrai.svogame.gameMod.svoex.loot.LootContainerBlockEntity

/** Forge registrations for SVOEX block infrastructure only. */
object SvoexContent {
    val BLOCKS: DeferredRegister<Block> = DeferredRegister.create(ForgeRegistries.BLOCKS, SvoGameIds.SVOEX_ID)
    val ITEMS: DeferredRegister<Item> = DeferredRegister.create(ForgeRegistries.ITEMS, SvoGameIds.SVOEX_ID)
    val BLOCK_ENTITIES: DeferredRegister<BlockEntityType<*>> =
        DeferredRegister.create(ForgeRegistries.BLOCK_ENTITY_TYPES, SvoGameIds.SVOEX_ID)
    val CREATIVE_TABS: DeferredRegister<CreativeModeTab> =
        DeferredRegister.create(Registries.CREATIVE_MODE_TAB, SvoGameIds.SVOEX_ID)

    val LOOT_CONTAINER: RegistryObject<Block> = BLOCKS.register(BlockIds.LOOT_CONTAINER) {
        LootContainerBlock()
    }
    val REVIVE_BEACON: RegistryObject<Block> = BLOCKS.register(BlockIds.REVIVE_BEACON) {
        SvoexGeoIndexedBlock(SvoexIndexedBlockType.REVIVE_BEACON)
    }
    val BOUNTY_TERMINAL: RegistryObject<Block> = BLOCKS.register(BlockIds.BOUNTY_TERMINAL) {
        SvoexGeoIndexedBlock(SvoexIndexedBlockType.BOUNTY_TERMINAL)
    }
    val SQUAD_SPAWN_MARKER: RegistryObject<Block> = BLOCKS.register(BlockIds.SQUAD_SPAWN_MARKER) {
        SvoexIndexedBlock(SvoexIndexedBlockType.SQUAD_SPAWN_MARKER)
    }
    val EXTRACTION_ZONE_MARKER: RegistryObject<Block> = BLOCKS.register(BlockIds.EXTRACTION_ZONE_MARKER) {
        SvoexIndexedBlock(SvoexIndexedBlockType.EXTRACTION_ZONE_MARKER)
    }
    val REINFORCED_CONCRETE: RegistryObject<Block> = BLOCKS.register(BlockIds.REINFORCED_CONCRETE) {
        ReinforcedBlock(VanillaBlocks.LIGHT_GRAY_CONCRETE)
    }
    val REINFORCED_METAL: RegistryObject<Block> = BLOCKS.register(BlockIds.REINFORCED_METAL) {
        ReinforcedBlock(VanillaBlocks.IRON_BLOCK)
    }
    val REINFORCED_GLASS: RegistryObject<Block> = BLOCKS.register(BlockIds.REINFORCED_GLASS) {
        ReinforcedBlock(VanillaBlocks.GLASS)
    }

    val LOOT_CONTAINER_ITEM: RegistryObject<Item> = ITEMS.register(BlockIds.LOOT_CONTAINER) { BlockItem(LOOT_CONTAINER.get(), Item.Properties()) }
    val REVIVE_BEACON_ITEM: RegistryObject<Item> = ITEMS.register(BlockIds.REVIVE_BEACON) { BlockItem(REVIVE_BEACON.get(), Item.Properties()) }
    val BOUNTY_TERMINAL_ITEM: RegistryObject<Item> = ITEMS.register(BlockIds.BOUNTY_TERMINAL) { BlockItem(BOUNTY_TERMINAL.get(), Item.Properties()) }
    val SQUAD_SPAWN_MARKER_ITEM: RegistryObject<Item> = ITEMS.register(BlockIds.SQUAD_SPAWN_MARKER) { BlockItem(SQUAD_SPAWN_MARKER.get(), Item.Properties()) }
    val EXTRACTION_ZONE_MARKER_ITEM: RegistryObject<Item> = ITEMS.register(BlockIds.EXTRACTION_ZONE_MARKER) { BlockItem(EXTRACTION_ZONE_MARKER.get(), Item.Properties()) }
    val REINFORCED_CONCRETE_ITEM: RegistryObject<Item> = ITEMS.register(BlockIds.REINFORCED_CONCRETE) { BlockItem(REINFORCED_CONCRETE.get(), Item.Properties()) }
    val REINFORCED_METAL_ITEM: RegistryObject<Item> = ITEMS.register(BlockIds.REINFORCED_METAL) { BlockItem(REINFORCED_METAL.get(), Item.Properties()) }
    val REINFORCED_GLASS_ITEM: RegistryObject<Item> = ITEMS.register(BlockIds.REINFORCED_GLASS) { BlockItem(REINFORCED_GLASS.get(), Item.Properties()) }
    val DOG_TAG: RegistryObject<Item> = ITEMS.register(ItemIds.DOG_TAG) { DogTagItem(Item.Properties().stacksTo(1)) }
    val EXTRACTION_MAP: RegistryObject<Item> = ITEMS.register(ItemIds.EXTRACTION_MAP) { ExtractionMapItem(Item.Properties().stacksTo(1)) }

    val LOOT_CONTAINER_BLOCK_ENTITY: RegistryObject<BlockEntityType<LootContainerBlockEntity>> =
        BLOCK_ENTITIES.register("loot_container") {
            @Suppress("NULLABILITY_MISMATCH_BASED_ON_JAVA_ANNOTATIONS")
            BlockEntityType.Builder.of(
                ::LootContainerBlockEntity,
                LOOT_CONTAINER.get(),
            ).build(null)
        }

    val GEO_INDEXED_BLOCK_ENTITY: RegistryObject<BlockEntityType<SvoexGeoBlockEntity>> =
        BLOCK_ENTITIES.register("geo_indexed_block") {
            @Suppress("NULLABILITY_MISMATCH_BASED_ON_JAVA_ANNOTATIONS")
            BlockEntityType.Builder.of(
                ::SvoexGeoBlockEntity,
                REVIVE_BEACON.get(),
                BOUNTY_TERMINAL.get(),
            ).build(null)
        }

    val SVOEX_BLOCKS_TAB: RegistryObject<CreativeModeTab> = CREATIVE_TABS.register("blocks") {
        CreativeModeTab.builder()
            .title(Component.translatable("itemGroup.svoex.blocks"))
            .icon { ItemStack(LOOT_CONTAINER_ITEM.get()) }
            .displayItems { _, output ->
                output.accept(LOOT_CONTAINER_ITEM.get())
                output.accept(REVIVE_BEACON_ITEM.get())
                output.accept(BOUNTY_TERMINAL_ITEM.get())
                output.accept(SQUAD_SPAWN_MARKER_ITEM.get())
                output.accept(EXTRACTION_ZONE_MARKER_ITEM.get())
                output.accept(REINFORCED_CONCRETE_ITEM.get())
                output.accept(REINFORCED_METAL_ITEM.get())
                output.accept(REINFORCED_GLASS_ITEM.get())
                output.accept(DOG_TAG.get())
                output.accept(EXTRACTION_MAP.get())
            }
            .build()
    }

    fun register(modBus: IEventBus) {
        BLOCKS.register(modBus)
        ITEMS.register(modBus)
        BLOCK_ENTITIES.register(modBus)
        CREATIVE_TABS.register(modBus)
    }

    object BlockIds {
        const val LOOT_CONTAINER = "loot_container"
        const val REVIVE_BEACON = "revive_beacon"
        const val BOUNTY_TERMINAL = "bounty_terminal"
        const val SQUAD_SPAWN_MARKER = "squad_spawn_marker"
        const val EXTRACTION_ZONE_MARKER = "extraction_zone_marker"
        const val REINFORCED_CONCRETE = "reinforced_concrete"
        const val REINFORCED_METAL = "reinforced_metal"
        const val REINFORCED_GLASS = "reinforced_glass"
    }

    object ItemIds {
        const val DOG_TAG = "dog_tag"
        const val EXTRACTION_MAP = "extraction_map"
    }
}
