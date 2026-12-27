package ru.lavafrai.svogame.gameMod.bootstrap.mixin;

import net.minecraft.client.Minecraft;
import net.minecraft.client.player.RemotePlayer;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import ru.lavafrai.svogame.gameMod.common.moderate.ModerationState;

@Mixin(Minecraft.class)
public abstract class MixinModeratorOutline {
    @Inject(method = "shouldEntityAppearGlowing", at = @At("HEAD"), cancellable = true)
    private void svocraft$highlightPlayers(Entity entity, CallbackInfoReturnable<Boolean> result) {
        if (ModerationState.getClientEnabled() && entity instanceof RemotePlayer) {
            result.setReturnValue(true);
        }
    }
}
