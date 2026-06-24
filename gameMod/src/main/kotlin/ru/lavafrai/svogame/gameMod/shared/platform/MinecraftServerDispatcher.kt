package ru.lavafrai.svogame.gameMod.shared.platform

import kotlinx.coroutines.CoroutineDispatcher
import net.minecraft.server.MinecraftServer
import kotlin.coroutines.CoroutineContext

/** Dispatches coroutine continuations through Minecraft's authoritative server executor. */
class MinecraftServerDispatcher(
    private val server: MinecraftServer,
) : CoroutineDispatcher() {
    override fun dispatch(context: CoroutineContext, block: Runnable) {
        server.execute(block)
    }
}
