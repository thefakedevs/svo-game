package dev.baechka.svocraft.fpvfix;

import com.moulberry.flashback.playback.ReplayPlayer;
import com.moulberry.flashback.playback.ReplayServer;
import java.util.Collection;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Repeats full first-person state during the short respawn/reconnect window. */
@Mixin(value = ReplayServer.class, remap = false)
public abstract class MixinReplayServerSyncFpv {
    @Shadow
    public abstract Collection<ReplayPlayer> getReplayViewers();

    @Inject(method = "tickServer", at = @At("HEAD"))
    private void svocraft$refreshTransitionSync(CallbackInfo ci) {
        for (ReplayPlayer viewer : this.getReplayViewers()) {
            if (viewer.spectatingUuid != null && viewer.forceRespectateTickCount > 0) {
                viewer.lastFirstPersonDataUUID = null;
            }
        }
    }
}
