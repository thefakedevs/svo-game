package dev.baechka.svocraft.fpvfix;

import com.moulberry.flashback.Flashback;
import com.raiiiden.taczadditions.client.GunTuckHandler;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.AbstractClientPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Keeps local-viewer wall collision from tucking a recorded player's first-person gun. */
@Mixin(value = GunTuckHandler.class, remap = false)
public class MixinGunTuckHandlerFpv {
    @Inject(method = "update", at = @At("HEAD"), cancellable = true)
    private static void svocraft$resetSpectatedTuck(float target, float deltaTime, CallbackInfo ci) {
        Minecraft minecraft = Minecraft.getInstance();
        boolean spectating = Flashback.isInReplay()
                && minecraft.options.getCameraType().isFirstPerson()
                && minecraft.getCameraEntity() instanceof AbstractClientPlayer
                && minecraft.getCameraEntity() != minecraft.player;
        if (spectating) {
            GunTuckHandler.tuckProgress = 0.0F;
            ci.cancel();
        }
    }
}
