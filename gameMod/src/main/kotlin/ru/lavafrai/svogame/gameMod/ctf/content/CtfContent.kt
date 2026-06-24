package ru.lavafrai.svogame.gameMod.ctf.content

import net.minecraft.world.entity.EntityType
import net.minecraft.world.level.block.Block
import net.minecraftforge.event.entity.EntityAttributeCreationEvent
import net.minecraftforge.eventbus.api.IEventBus
import net.minecraftforge.eventbus.api.SubscribeEvent
import net.minecraftforge.fml.common.Mod
import net.minecraftforge.registries.DeferredRegister
import net.minecraftforge.registries.ForgeRegistries
import net.minecraftforge.registries.RegistryObject
import ru.lavafrai.svogame.gameMod.common.SvoGameIds
import ru.lavafrai.svogame.gameMod.ctf.block.FlagStandBlock
import ru.lavafrai.svogame.gameMod.ctf.entity.FlagEntity
import ru.lavafrai.svogame.gameMod.ctf.item.FlagStandItem

/** Forge registrations owned exclusively by CTF content. */
object CtfContent {
    val BLOCKS: DeferredRegister<Block> = DeferredRegister.create(ForgeRegistries.BLOCKS, SvoGameIds.MOD_ID)
    val ITEMS = DeferredRegister.create(ForgeRegistries.ITEMS, SvoGameIds.MOD_ID)
    val ENTITIES: DeferredRegister<EntityType<*>> =
        DeferredRegister.create(ForgeRegistries.ENTITY_TYPES, SvoGameIds.MOD_ID)

    val FLAG_STAND: RegistryObject<Block> = BLOCKS.register(BlockIds.FLAG_STAND) { FlagStandBlock() }
    val FLAG_STAND_ITEM = ITEMS.register(BlockIds.FLAG_STAND) { FlagStandItem(FLAG_STAND.get()) }
    val FLAG: RegistryObject<EntityType<FlagEntity>> = ENTITIES.register(EntityIds.FLAG) {
        EntityType.Builder.of(::FlagEntity, net.minecraft.world.entity.MobCategory.MISC)
            .sized(0.45f, 2.35f)
            .clientTrackingRange(32)
            .build(EntityIds.FLAG)
    }

    fun register(modBus: IEventBus) {
        BLOCKS.register(modBus)
        ITEMS.register(modBus)
        ENTITIES.register(modBus)
    }

    object BlockIds {
        const val FLAG_STAND = "flag_stand"
    }

    object EntityIds {
        const val FLAG = "flag"
    }

    @Mod.EventBusSubscriber(modid = SvoGameIds.MOD_ID, bus = Mod.EventBusSubscriber.Bus.MOD)
    object ModBusEvents {
        @JvmStatic
        @SubscribeEvent
        fun entityAttributeCreation(event: EntityAttributeCreationEvent) {
            event.put(FLAG.get(), FlagEntity.createAttributes().build())
        }
    }
}
