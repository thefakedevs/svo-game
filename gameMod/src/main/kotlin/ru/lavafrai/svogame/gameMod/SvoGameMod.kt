package ru.lavafrai.svogame.gameMod

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import net.minecraft.world.entity.EntityType
import net.minecraft.world.item.Item
import net.minecraft.world.item.BlockItem
import net.minecraft.world.level.block.Block
import net.minecraft.world.level.block.Blocks as VanillaBlocks
import net.minecraft.world.level.block.entity.BlockEntityType
import net.minecraftforge.common.MinecraftForge
import net.minecraftforge.api.distmarker.Dist
import net.minecraftforge.event.entity.EntityAttributeCreationEvent
import net.minecraftforge.event.server.ServerStartedEvent
import net.minecraftforge.eventbus.api.IEventBus
import net.minecraftforge.eventbus.api.SubscribeEvent
import net.minecraftforge.fml.common.Mod
import net.minecraftforge.fml.event.lifecycle.FMLDedicatedServerSetupEvent
import net.minecraftforge.fml.loading.FMLEnvironment
import net.minecraftforge.registries.DeferredRegister
import net.minecraftforge.registries.ForgeRegistries
import net.minecraftforge.registries.RegistryObject
import org.apache.logging.log4j.LogManager
import org.apache.logging.log4j.Logger
import ru.lavafrai.svogame.gameMod.config.ServerConfig
import ru.lavafrai.svogame.gameMod.config.loadConfig
import ru.lavafrai.svogame.gameMod.core.ModListeners
import ru.lavafrai.svogame.gameMod.mode.ActiveModeGuard
import ru.lavafrai.svogame.gameMod.mode.CtfMode
import ru.lavafrai.svogame.gameMod.mode.ExtractionMode
import ru.lavafrai.svogame.gameMod.mode.GameModeRegistry
import ru.lavafrai.svogame.gameMod.extraction.authoring.ExtractionPoiBlock
import ru.lavafrai.svogame.gameMod.extraction.authoring.ExtractionPoiBlockEntity
import ru.lavafrai.svogame.gameMod.extraction.authoring.ExtractionPoiType
import ru.lavafrai.svogame.gameMod.extraction.authoring.ReinforcedBlock
import ru.lavafrai.svogame.gameMod.extraction.item.IntelMapFragmentItem
import ru.lavafrai.svogame.gameMod.extraction.item.OperationMapItem
import ru.lavafrai.svogame.gameMod.mc.block.FlagStandBlock
import ru.lavafrai.svogame.gameMod.mc.entity.FlagEntity
import ru.lavafrai.svogame.gameMod.mc.item.FlagStandItem
import ru.lavafrai.svogame.gameMod.network.SvoGameNetwork
import ru.lavafrai.svogame.gameMod.server.GameController
import thedarkcolour.kotlinforforge.forge.MOD_CONTEXT

@Mod(SvoGameMod.MOD_ID)
class SvoGameMod {
    val gameModScope = CoroutineScope(Dispatchers.Default)
    lateinit var gameController: GameController

    init {
        @Suppress("DEPRECATION", "REMOVAL")
        val modBus: IEventBus = MOD_CONTEXT.getKEventBus()

        Blocks.BLOCKS.register(modBus)
        Blocks.SVOEX_BLOCKS.register(modBus)
        Items.ITEMS.register(modBus)
        Items.SVOEX_ITEMS.register(modBus)
        BlockEntities.BLOCK_ENTITIES.register(modBus)
        Entities.ENTITIES.register(modBus)
        SvoGameNetwork.register()
        GameModeRegistry.register(CtfMode)
        logger.info("${ExtractionMode.LOG_PREFIX} Registering extraction mode")
        GameModeRegistry.register(ExtractionMode)
        logger.info("${ExtractionMode.LOG_PREFIX} Extraction controller loaded")

        MinecraftForge.EVENT_BUS.register(this)
        if (FMLEnvironment.dist == Dist.CLIENT) {
            modBus.register(ClientSetup)
        }
        modBus.register(Entities)

        // Unified Registry Initialization
        ModListeners.register()
        MinecraftForge.EVENT_BUS.register(ru.lavafrai.svogame.gameMod.commands.CommandManager)
        MinecraftForge.EVENT_BUS.register(ru.lavafrai.svogame.gameMod.moderate.ModeratorListener)
    }

    @SubscribeEvent
    fun onServerStarted(event: ServerStartedEvent) {
        val config = loadConfig() ?: run {
            logger.error("[$MOD_ID] Failed to load config, disabling runtime")
            setRuntimeEnabled(false)
            ActiveModeGuard.setIdle()
            return
        }
        if (!shouldEnableRuntime(config, event.server.isDedicatedServer)) {
            logger.info("[$MOD_ID] Runtime disabled (enabled=${config.enabled}, dedicated=${event.server.isDedicatedServer})")
            setRuntimeEnabled(false)
            ActiveModeGuard.setIdle()
            return
        }

        setRuntimeEnabled(true)
        // Инициализируем контроллер как на выделенном сервере, так и на интегрированном (singleplayer)
        if (!this::gameController.isInitialized) {
            logger.info("[$MOD_ID] Initializing GameController (dist=${FMLEnvironment.dist})")
            gameController = GameController(this, event.server)
        } else {
            logger.warn("[$MOD_ID] GameController is already initialized, skipping")
        }
    }

    companion object {
        const val MOD_ID: String = "svocraft"
        const val SVOEX_ID: String = "svoex"
        private val logger: Logger = LogManager.getLogger(MOD_ID)
        @Volatile
        private var runtimeEnabled: Boolean = false

        @JvmStatic
        fun isRuntimeEnabled(): Boolean = runtimeEnabled

        private fun setRuntimeEnabled(enabled: Boolean) {
            runtimeEnabled = enabled
        }

        private fun shouldEnableRuntime(config: ServerConfig, dedicatedServer: Boolean): Boolean {
            if (!config.enabled) return false
            if (config.autoDisableInSingleplayer && !dedicatedServer && !config.singleplayerDevelopment) return false
            return true
        }

        @Mod.EventBusSubscriber(modid = MOD_ID, bus = Mod.EventBusSubscriber.Bus.MOD)
        object ModBusEvents {
            @JvmStatic
            @SubscribeEvent
            fun onDedicatedServerSetup(event: FMLDedicatedServerSetupEvent) {
                logger.info("[$MOD_ID] Сервер стартует: мод инициализирован на стороне сервера")
            }
        }

        object Blocks {
            val BLOCKS: DeferredRegister<Block> = DeferredRegister.create<Block>(ForgeRegistries.BLOCKS, MOD_ID)
            val SVOEX_BLOCKS: DeferredRegister<Block> = DeferredRegister.create<Block>(ForgeRegistries.BLOCKS, SVOEX_ID)
            val FLAG_STAND: RegistryObject<Block> = BLOCKS.register(Ids.FLAG_STAND) { FlagStandBlock() }
            val LOOT_CONTAINER: RegistryObject<Block> = SVOEX_BLOCKS.register(SvoexIds.LOOT_CONTAINER) {
                ExtractionPoiBlock(ExtractionPoiType.LOOT_CONTAINER)
            }
            val REVIVE_BEACON: RegistryObject<Block> = SVOEX_BLOCKS.register(SvoexIds.REVIVE_BEACON) {
                ExtractionPoiBlock(ExtractionPoiType.REVIVE_BEACON)
            }
            val BOUNTY_TERMINAL: RegistryObject<Block> = SVOEX_BLOCKS.register(SvoexIds.BOUNTY_TERMINAL) {
                ExtractionPoiBlock(ExtractionPoiType.BOUNTY_TERMINAL)
            }
            val SQUAD_SPAWN_MARKER: RegistryObject<Block> = SVOEX_BLOCKS.register(SvoexIds.SQUAD_SPAWN_MARKER) {
                ExtractionPoiBlock(ExtractionPoiType.SQUAD_SPAWN_MARKER)
            }
            val EXTRACTION_ZONE_MARKER: RegistryObject<Block> = SVOEX_BLOCKS.register(SvoexIds.EXTRACTION_ZONE_MARKER) {
                ExtractionPoiBlock(ExtractionPoiType.EXTRACTION_ZONE_MARKER)
            }
            val REINFORCED_CONCRETE: RegistryObject<Block> = SVOEX_BLOCKS.register(SvoexIds.REINFORCED_CONCRETE) {
                ReinforcedBlock(VanillaBlocks.LIGHT_GRAY_CONCRETE)
            }
            val REINFORCED_METAL: RegistryObject<Block> = SVOEX_BLOCKS.register(SvoexIds.REINFORCED_METAL) {
                ReinforcedBlock(VanillaBlocks.IRON_BLOCK)
            }
            val REINFORCED_GLASS: RegistryObject<Block> = SVOEX_BLOCKS.register(SvoexIds.REINFORCED_GLASS) {
                ReinforcedBlock(VanillaBlocks.GLASS)
            }

            object Ids {
                const val FLAG_STAND = "flag_stand"
            }

            object SvoexIds {
                const val LOOT_CONTAINER = "loot_container"
                const val REVIVE_BEACON = "revive_beacon"
                const val BOUNTY_TERMINAL = "bounty_terminal"
                const val SQUAD_SPAWN_MARKER = "squad_spawn_marker"
                const val EXTRACTION_ZONE_MARKER = "extraction_zone_marker"
                const val REINFORCED_CONCRETE = "reinforced_concrete"
                const val REINFORCED_METAL = "reinforced_metal"
                const val REINFORCED_GLASS = "reinforced_glass"
            }
        }

        object Items {
            val ITEMS: DeferredRegister<Item> = DeferredRegister.create<Item>(ForgeRegistries.ITEMS, MOD_ID)
            val SVOEX_ITEMS: DeferredRegister<Item> = DeferredRegister.create<Item>(ForgeRegistries.ITEMS, SVOEX_ID)
            val FLAG_STAND_ITEM: RegistryObject<Item> = ITEMS.register(Blocks.Ids.FLAG_STAND) {
                FlagStandItem(
                    Blocks.FLAG_STAND.get()
                )
            }
            val LOOT_CONTAINER_ITEM: RegistryObject<Item> = SVOEX_ITEMS.register(Blocks.SvoexIds.LOOT_CONTAINER) {
                BlockItem(Blocks.LOOT_CONTAINER.get(), Item.Properties())
            }
            val REVIVE_BEACON_ITEM: RegistryObject<Item> = SVOEX_ITEMS.register(Blocks.SvoexIds.REVIVE_BEACON) {
                BlockItem(Blocks.REVIVE_BEACON.get(), Item.Properties())
            }
            val BOUNTY_TERMINAL_ITEM: RegistryObject<Item> = SVOEX_ITEMS.register(Blocks.SvoexIds.BOUNTY_TERMINAL) {
                BlockItem(Blocks.BOUNTY_TERMINAL.get(), Item.Properties())
            }
            val SQUAD_SPAWN_MARKER_ITEM: RegistryObject<Item> = SVOEX_ITEMS.register(Blocks.SvoexIds.SQUAD_SPAWN_MARKER) {
                BlockItem(Blocks.SQUAD_SPAWN_MARKER.get(), Item.Properties())
            }
            val EXTRACTION_ZONE_MARKER_ITEM: RegistryObject<Item> = SVOEX_ITEMS.register(Blocks.SvoexIds.EXTRACTION_ZONE_MARKER) {
                BlockItem(Blocks.EXTRACTION_ZONE_MARKER.get(), Item.Properties())
            }
            val REINFORCED_CONCRETE_ITEM: RegistryObject<Item> = SVOEX_ITEMS.register(Blocks.SvoexIds.REINFORCED_CONCRETE) {
                BlockItem(Blocks.REINFORCED_CONCRETE.get(), Item.Properties())
            }
            val REINFORCED_METAL_ITEM: RegistryObject<Item> = SVOEX_ITEMS.register(Blocks.SvoexIds.REINFORCED_METAL) {
                BlockItem(Blocks.REINFORCED_METAL.get(), Item.Properties())
            }
            val REINFORCED_GLASS_ITEM: RegistryObject<Item> = SVOEX_ITEMS.register(Blocks.SvoexIds.REINFORCED_GLASS) {
                BlockItem(Blocks.REINFORCED_GLASS.get(), Item.Properties())
            }
            val OPERATION_MAP: RegistryObject<Item> = SVOEX_ITEMS.register(Ids.OPERATION_MAP) {
                OperationMapItem(Item.Properties().stacksTo(1))
            }
            val INTEL_MAP_FRAGMENT: RegistryObject<Item> = SVOEX_ITEMS.register(Ids.INTEL_MAP_FRAGMENT) {
                IntelMapFragmentItem(Item.Properties().stacksTo(16))
            }
            val DOG_TAG: RegistryObject<Item> = SVOEX_ITEMS.register(Ids.DOG_TAG) {
                Item(Item.Properties().stacksTo(1))
            }

            object Ids {
                const val OPERATION_MAP = "operation_map"
                const val INTEL_MAP_FRAGMENT = "intel_map_fragment"
                const val DOG_TAG = "dog_tag"
            }
        }

        object BlockEntities {
            val BLOCK_ENTITIES: DeferredRegister<BlockEntityType<*>> =
                DeferredRegister.create(ForgeRegistries.BLOCK_ENTITY_TYPES, SVOEX_ID)

            val EXTRACTION_POI: RegistryObject<BlockEntityType<ExtractionPoiBlockEntity>> =
                BLOCK_ENTITIES.register("extraction_poi") {
                    @Suppress("NULLABILITY_MISMATCH_BASED_ON_JAVA_ANNOTATIONS")
                    BlockEntityType.Builder.of(
                        ::ExtractionPoiBlockEntity,
                        Blocks.LOOT_CONTAINER.get(),
                        Blocks.REVIVE_BEACON.get(),
                        Blocks.BOUNTY_TERMINAL.get(),
                        Blocks.SQUAD_SPAWN_MARKER.get(),
                        Blocks.EXTRACTION_ZONE_MARKER.get(),
                    ).build(null)
                }
        }

        object Entities {
            val ENTITIES: DeferredRegister<EntityType<*>> = DeferredRegister.create(ForgeRegistries.ENTITY_TYPES, MOD_ID)
            val FLAG: RegistryObject<EntityType<FlagEntity>> = ENTITIES.register(Ids.FLAG) {
                EntityType.Builder.of(::FlagEntity, net.minecraft.world.entity.MobCategory.MISC)
                    .sized(0.45f, 2.35f)
                    .clientTrackingRange(32)
                    .build(Ids.FLAG)
            }

            object Ids {
                const val FLAG = "flag"
            }

            @SubscribeEvent
            fun entityAttributeCreation(event: EntityAttributeCreationEvent) {
                logger.info("[$MOD_ID] Регистрируем атрибуты для сущности флага")
                event.put(Entities.FLAG.get(), FlagEntity.createAttributes().build())
            }
        }
    }
}
