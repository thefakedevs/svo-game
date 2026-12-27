package ru.lavafrai.svogame.gameMod.shared.api

import net.minecraft.server.MinecraftServer
import net.minecraft.world.level.GameRules
import ru.lavafrai.svogame.gameMod.bootstrap.mixin.BooleanRuleInvoker
import ru.lavafrai.svogame.gameMod.bootstrap.mixin.GameRulesInvoker
import java.util.function.BiConsumer

/** Registers custom game rules during mod setup, before worlds are loaded. */
object SvoGameRules {
    @JvmStatic
    @JvmOverloads
    fun registerBoolean(
        key: String,
        category: GameRules.Category,
        defaultValue: Boolean,
        changed: BiConsumer<MinecraftServer, GameRules.BooleanValue> = BiConsumer { _, _ -> },
    ): GameRules.Key<GameRules.BooleanValue> =
        GameRulesInvoker.svocraftRegisterRule(key, category, BooleanRuleInvoker.svocraftBooleanRule(defaultValue, changed))
}
