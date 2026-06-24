package ru.lavafrai.svogame.gameMod.svoex.content

import net.minecraft.world.item.BlockItem
import net.minecraft.world.item.Item
import net.minecraft.world.level.block.Block
import net.minecraft.world.level.block.Blocks as VanillaBlocks
import net.minecraft.world.level.block.entity.BlockEntityType
import net.minecraftforge.eventbus.api.IEventBus
import net.minecraftforge.registries.DeferredRegister
import net.minecraftforge.registries.ForgeRegistries
import net.minecraftforge.registries.RegistryObject
import ru.lavafrai.svogame.gameMod.common.SvoGameIds
import ru.lavafrai.svogame.gameMod.svoex.authoring.ExtractionPoiBlock
import ru.lavafrai.svogame.gameMod.svoex.authoring.ExtractionPoiBlockEntity
import ru.lavafrai.svogame.gameMod.svoex.authoring.ExtractionPoiType
import ru.lavafrai.svogame.gameMod.svoex.authoring.ReinforcedBlock
import ru.lavafrai.svogame.gameMod.svoex.item.IntelMapFragmentItem
import ru.lavafrai.svogame.gameMod.svoex.item.OperationMapItem

/** Forge registrations owned exclusively by SVOEX content. */
object SvoexContent {
    val BLOCKS: DeferredRegister<Block> = DeferredRegister.create(ForgeRegistries.BLOCKS, SvoGameIds.SVOEX_ID)
    val ITEMS: DeferredRegister<Item> = DeferredRegister.create(ForgeRegistries.ITEMS, SvoGameIds.SVOEX_ID)
    val BLOCK_ENTITIES: DeferredRegister<BlockEntityType<*>> =
        DeferredRegister.create(ForgeRegistries.BLOCK_ENTITY_TYPES, SvoGameIds.SVOEX_ID)

    val LOOT_CONTAINER: RegistryObject<Block> = BLOCKS.register(BlockIds.LOOT_CONTAINER) {
        ExtractionPoiBlock(ExtractionPoiType.LOOT_CONTAINER)
    }
    val REVIVE_BEACON: RegistryObject<Block> = BLOCKS.register(BlockIds.REVIVE_BEACON) {
        ExtractionPoiBlock(ExtractionPoiType.REVIVE_BEACON)
    }
    val BOUNTY_TERMINAL: RegistryObject<Block> = BLOCKS.register(BlockIds.BOUNTY_TERMINAL) {
        ExtractionPoiBlock(ExtractionPoiType.BOUNTY_TERMINAL)
    }
    val SQUAD_SPAWN_MARKER: RegistryObject<Block> = BLOCKS.register(BlockIds.SQUAD_SPAWN_MARKER) {
        ExtractionPoiBlock(ExtractionPoiType.SQUAD_SPAWN_MARKER)
    }
    val EXTRACTION_ZONE_MARKER: RegistryObject<Block> = BLOCKS.register(BlockIds.EXTRACTION_ZONE_MARKER) {
        ExtractionPoiBlock(ExtractionPoiType.EXTRACTION_ZONE_MARKER)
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
    val OPERATION_MAP = ITEMS.register(ItemIds.OPERATION_MAP) { OperationMapItem(Item.Properties().stacksTo(1)) }
    val INTEL_MAP_FRAGMENT = ITEMS.register(ItemIds.INTEL_MAP_FRAGMENT) { IntelMapFragmentItem(Item.Properties().stacksTo(16)) }
    val DOG_TAG = ITEMS.register(ItemIds.DOG_TAG) { Item(Item.Properties().stacksTo(1)) }

    val EXTRACTION_POI: RegistryObject<BlockEntityType<ExtractionPoiBlockEntity>> =
        BLOCK_ENTITIES.register("extraction_poi") {
            @Suppress("NULLABILITY_MISMATCH_BASED_ON_JAVA_ANNOTATIONS")
            BlockEntityType.Builder.of(
                ::ExtractionPoiBlockEntity,
                LOOT_CONTAINER.get(),
                REVIVE_BEACON.get(),
                BOUNTY_TERMINAL.get(),
                SQUAD_SPAWN_MARKER.get(),
                EXTRACTION_ZONE_MARKER.get(),
            ).build(null)
        }

    fun register(modBus: IEventBus) {
        BLOCKS.register(modBus)
        ITEMS.register(modBus)
        BLOCK_ENTITIES.register(modBus)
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
        const val OPERATION_MAP = "operation_map"
        const val INTEL_MAP_FRAGMENT = "intel_map_fragment"
        const val DOG_TAG = "dog_tag"
    }
}
