package ru.lavafrai.svogame.gameMod.ctf.mixin;

import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import ru.lavafrai.svogame.gameMod.ctf.usecases.BoundsPenaltySource;

/** PlayerRevive checks this both during the downed damage cooldown and on death. */
@Pseudo
@Mixin(targets = "team.creative.playerrevive.server.ReviveEventServer", remap = false)
public abstract class MixinPlayerReviveBoundsPenalty {
    @Inject(method = "doesByPass", at = @At("HEAD"), cancellable = true, require = 1)
    private void svo_game$allowBoundsPenalty(Player player, DamageSource source, CallbackInfoReturnable<Boolean> cir) {
        if (source instanceof BoundsPenaltySource) cir.setReturnValue(true);
    }
}
