package ru.lavafrai.svogame.gameMod.server.command

import net.minecraftforge.api.distmarker.Dist
import net.minecraftforge.event.RegisterCommandsEvent
import net.minecraftforge.eventbus.api.SubscribeEvent
import net.minecraftforge.fml.common.Mod
import ru.lavafrai.svogame.gameMod.SvoGameMod

@Mod.EventBusSubscriber(modid = SvoGameMod.MOD_ID, bus = Mod.EventBusSubscriber.Bus.FORGE, value = [Dist.DEDICATED_SERVER])
@Suppress("unused")
object CommandRegistry {
    @SubscribeEvent
    @JvmStatic
    fun onCommandsRegister(event: RegisterCommandsEvent) {
        SkipPrepCommand.register(event.dispatcher)
    }
}

