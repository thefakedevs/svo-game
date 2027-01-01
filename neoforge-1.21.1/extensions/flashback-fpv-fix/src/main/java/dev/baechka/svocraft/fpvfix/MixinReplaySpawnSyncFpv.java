package dev.baechka.svocraft.fpvfix;

import com.mojang.authlib.GameProfile;
import com.moulberry.flashback.playback.ReplayGamePacketHandler;
import com.moulberry.flashback.playback.ReplayPlayer;
import com.moulberry.flashback.playback.ReplayServer;
import java.util.Objects;
import net.minecraft.network.protocol.game.ClientboundAddEntityPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.GameType;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Keeps remote first-person sync attached to the requested spectate target across respawns. */
@Mixin(value = ReplayGamePacketHandler.class, remap = false)
public class MixinReplaySpawnSyncFpv {
    @Shadow
    @Final
    private ReplayServer replayServer;

    @Inject(method = "spawnPlayer", at = @At("RETURN"))
    private void svocraft$restoreSpectateSync(
            ClientboundAddEntityPacket packet,
            GameProfile profile,
            GameType gameType,
            CallbackInfoReturnable<ServerPlayer> cir) {
        if (cir.getReturnValue() == null) {
            return;
        }
        for (ReplayPlayer viewer : this.replayServer.getReplayViewers()) {
            if (Objects.equals(viewer.spectatingUuid, profile.getId())) {
                viewer.lastFirstPersonDataUUID = profile.getId();
                viewer.forceRespectateTickCount = Math.max(viewer.forceRespectateTickCount, 5);
            }
        }
    }
}
