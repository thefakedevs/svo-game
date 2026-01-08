package ru.lavafrai.svogame.gameMod

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import net.minecraft.world.entity.EntityType
import net.minecraft.world.item.Item
import net.minecraft.world.level.block.Block
import net.minecraftforge.common.MinecraftForge
import net.minecraftforge.event.entity.EntityAttributeCreationEvent
import net.minecraftforge.event.server.ServerStartedEvent
import net.minecraftforge.eventbus.api.IEventBus
import net.minecraftforge.eventbus.api.SubscribeEvent
import net.minecraftforge.fml.common.Mod
import net.minecraftforge.fml.event.lifecycle.FMLDedicatedServerSetupEvent
import net.minecraftforge.fml.javafmlmod.FMLJavaModLoadingContext
import net.minecraftforge.fml.loading.FMLEnvironment
import net.minecraftforge.registries.DeferredRegister
import net.minecraftforge.registries.ForgeRegistries
import net.minecraftforge.registries.RegistryObject
import org.apache.logging.log4j.LogManager
import org.apache.logging.log4j.Logger
import ru.lavafrai.svogame.gameMod.commands.TestModeCommands
import ru.lavafrai.svogame.gameMod.mc.block.FlagStandBlock
import ru.lavafrai.svogame.gameMod.mc.entity.FlagEntity
import ru.lavafrai.svogame.gameMod.mc.entity.FlagListener
import ru.lavafrai.svogame.gameMod.mc.item.FlagStandItem
import ru.lavafrai.svogame.gameMod.server.GameController
import ru.lavafrai.svogame.gameMod.server.OvertimeGameListener
import thedarkcolour.kotlinforforge.forge.MOD_CONTEXT

@Mod(SvoGameMod.MOD_ID)
class SvoGameMod {
    val gameModScope = CoroutineScope(Dispatchers.Default)
    lateinit var gameController: GameController

    init {
        @Suppress("DEPRECATION", "REMOVAL")
        val modBus: IEventBus = MOD_CONTEXT.getKEventBus()

        Blocks.BLOCKS.register(modBus)
        Items.ITEMS.register(modBus)
        Entities.ENTITIES.register(modBus)

        MinecraftForge.EVENT_BUS.register(this)
        modBus.register(ClientSetup)
        modBus.register(Entities)

        MinecraftForge.EVENT_BUS.register(FlagListener)
        MinecraftForge.EVENT_BUS.register(TestModeCommands)
    }

    @SubscribeEvent
    fun onServerStarted(event: ServerStartedEvent) {
        // Инициализируем контроллер как на выделенном сервере, так и на интегрированном (singleplayer)
        if (!this::gameController.isInitialized) {
            logger.info("[$MOD_ID] Initializing GameController (dist=${FMLEnvironment.dist})")
            gameController = GameController(this, event.server)
            // Регистрируем OvertimeGameListener
            MinecraftForge.EVENT_BUS.register(OvertimeGameListener(gameController))
        } else {
            logger.warn("[$MOD_ID] GameController is already initialized, skipping")
        }
    }

    companion object {
        const val MOD_ID: String = "svocraft"
        private val logger: Logger = LogManager.getLogger(MOD_ID)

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
            val FLAG_STAND: RegistryObject<Block> = BLOCKS.register(Ids.FLAG_STAND) { FlagStandBlock() }

            object Ids {
                const val FLAG_STAND = "flag_stand"
            }
        }

        object Items {
            val ITEMS: DeferredRegister<Item> = DeferredRegister.create<Item>(ForgeRegistries.ITEMS, MOD_ID)
            val FLAG_STAND_ITEM: RegistryObject<Item> = ITEMS.register(Blocks.Ids.FLAG_STAND) {
                FlagStandItem(
                    Blocks.FLAG_STAND.get()
                )
            }
        }

        object Entities {
            val ENTITIES: DeferredRegister<EntityType<*>> = DeferredRegister.create(ForgeRegistries.ENTITY_TYPES, MOD_ID)
            val FLAG: RegistryObject<EntityType<FlagEntity>> = ENTITIES.register(Ids.FLAG) {
                EntityType.Builder.of(::FlagEntity, net.minecraft.world.entity.MobCategory.MISC)
                    .sized(1.0f, 2.5f)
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
