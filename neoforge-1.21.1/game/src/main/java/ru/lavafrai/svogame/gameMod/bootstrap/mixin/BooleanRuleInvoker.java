package ru.lavafrai.svogame.gameMod.bootstrap.mixin;

import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.GameRules;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

import java.util.function.BiConsumer;

@Mixin(GameRules.BooleanValue.class)
public interface BooleanRuleInvoker {
    @Invoker("create")
    static GameRules.Type<GameRules.BooleanValue> svocraftBooleanRule(
            boolean defaultValue, BiConsumer<MinecraftServer, GameRules.BooleanValue> callback) {
        throw new AssertionError("Boolean rule invoker was not applied");
    }
}
