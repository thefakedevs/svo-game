package ru.lavafrai.svogame.gameMod.ctf.content

import net.minecraft.world.entity.EntityType
import net.minecraft.world.level.block.Block
import net.neoforged.neoforge.event.entity.EntityAttributeCreationEvent
import net.neoforged.bus.api.IEventBus
import net.neoforged.neoforge.registries.DeferredRegister
import net.minecraft.core.registries.BuiltInRegistries
import java.util.function.Supplier
import ru.lavafrai.svogame.gameMod.common.SvoGameIds
import ru.lavafrai.svogame.gameMod.ctf.block.FlagStandBlock
import ru.lavafrai.svogame.gameMod.ctf.entity.FlagEntity
import ru.lavafrai.svogame.gameMod.ctf.item.FlagStandItem

/** NeoForge registrations owned exclusively by CTF content. */
object CtfContent {
    val BLOCKS: DeferredRegister<Block> = DeferredRegister.create(BuiltInRegistries.BLOCK, SvoGameIds.MOD_ID)
    val ITEMS = DeferredRegister.create(BuiltInRegistries.ITEM, SvoGameIds.MOD_ID)
    val ENTITIES: DeferredRegister<EntityType<*>> =
        DeferredRegister.create(BuiltInRegistries.ENTITY_TYPE, SvoGameIds.MOD_ID)

    val FLAG_STAND: Supplier<Block> = BLOCKS.register(BlockIds.FLAG_STAND) { -> FlagStandBlock() }
    val FLAG_STAND_ITEM = ITEMS.register(BlockIds.FLAG_STAND) { -> FlagStandItem(FLAG_STAND.get()) }
    val FLAG: Supplier<EntityType<FlagEntity>> = ENTITIES.register(EntityIds.FLAG) { ->
        EntityType.Builder.of(::FlagEntity, net.minecraft.world.entity.MobCategory.MISC)
            .sized(0.45f, 2.35f)
            .clientTrackingRange(32)
            .build(EntityIds.FLAG)
    }

    fun register(modBus: IEventBus) {
        BLOCKS.register(modBus)
        ITEMS.register(modBus)
        ENTITIES.register(modBus)
        modBus.addListener(EntityAttributeCreationEvent::class.java, ::entityAttributeCreation)
    }

    private fun entityAttributeCreation(event: EntityAttributeCreationEvent) {
        event.put(FLAG.get(), FlagEntity.createAttributes().build())
    }

    object BlockIds {
        const val FLAG_STAND = "flag_stand"
    }

    object EntityIds {
        const val FLAG = "flag"
    }
}
