package dev.baechka.svocraft.fpvfix;

import com.mojang.blaze3d.audio.Channel;
import com.moulberry.flashback.Flashback;
import com.moulberry.flashback.playback.ReplayServer;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import net.minecraft.client.sounds.ChannelAccess.ChannelHandle;
import net.minecraft.client.sounds.SoundEngine;
import net.minecraft.client.resources.sounds.SoundInstance;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Pauses only replay-owned looping channels and freezes their tickable instances. */
@Mixin(SoundEngine.class)
public abstract class MixinSoundEngineFpv {
    @Shadow
    @Final
    private Map<SoundInstance, ChannelHandle> instanceToChannel;

    @Unique
    private final List<ChannelHandle> svocraft$ownedChannels = new ArrayList<>();
    @Unique
    private final List<ChannelHandle> svocraft$stopPending = new ArrayList<>();
    @Unique
    private ReplayServer svocraft$server;
    @Unique
    private boolean svocraft$wasReplayPaused;
    @Unique
    private boolean svocraft$resumeWhenUnpaused;
    @Unique
    private int svocraft$lastReplayTick = Integer.MIN_VALUE;

    @Inject(method = "tick", at = @At("HEAD"))
    private void svocraft$updateReplayAudio(boolean isGamePaused, CallbackInfo ci) {
        this.svocraft$stopPending.removeIf(ChannelHandle::isStopped);
        ReplayServer server = Flashback.getReplayServer();
        if (server == null) {
            this.svocraft$clearChannels(true);
            this.svocraft$server = null;
            this.svocraft$wasReplayPaused = false;
            this.svocraft$lastReplayTick = Integer.MIN_VALUE;
            return;
        }

        int replayTick = server.getReplayTick();
        if (this.svocraft$server != server) {
            this.svocraft$clearChannels(true);
            this.svocraft$server = server;
            this.svocraft$wasReplayPaused = false;
            this.svocraft$lastReplayTick = replayTick;
        }

        boolean replayPaused = server.replayPaused && !Flashback.isExporting();
        if (replayPaused && replayTick != this.svocraft$lastReplayTick) {
            this.svocraft$clearChannels(true);
            this.svocraft$wasReplayPaused = false;
        }
        this.svocraft$lastReplayTick = replayTick;

        if (replayPaused) {
            if (!this.svocraft$wasReplayPaused) {
                this.svocraft$captureAndPause();
                this.svocraft$wasReplayPaused = true;
                this.svocraft$resumeWhenUnpaused = true;
            } else {
                this.svocraft$pauseOwnedChannels();
            }
            return;
        }

        this.svocraft$wasReplayPaused = false;
        if (!isGamePaused && this.svocraft$resumeWhenUnpaused) {
            this.svocraft$resumeOwnedChannels();
        }
    }

    @Inject(method = "tickNonPaused", at = @At("HEAD"), cancellable = true)
    private void svocraft$freezeReplayTickables(CallbackInfo ci) {
        ReplayServer server = Flashback.getReplayServer();
        if (server != null && server.replayPaused && !Flashback.isExporting()) {
            ci.cancel();
        }
    }

    @Inject(method = "resume", at = @At("RETURN"))
    private void svocraft$keepReplayChannelsPaused(CallbackInfo ci) {
        if (this.svocraft$server != null && this.svocraft$server.replayPaused) {
            this.svocraft$pauseOwnedChannels();
        }
    }

    @Inject(method = "stopAll", at = @At("HEAD"))
    private void svocraft$forgetStoppedChannels(CallbackInfo ci) {
        this.svocraft$clearChannels(false);
        this.svocraft$wasReplayPaused = false;
        this.svocraft$lastReplayTick = Integer.MIN_VALUE;
    }

    @Unique
    private void svocraft$captureAndPause() {
        for (Map.Entry<SoundInstance, ChannelHandle> entry : this.instanceToChannel.entrySet()) {
            SoundInstance instance = entry.getKey();
            ChannelHandle handle = entry.getValue();
            if (!instance.isLooping() || handle == null || handle.isStopped()
                    || this.svocraft$stopPending.contains(handle)) {
                continue;
            }
            this.svocraft$ownedChannels.add(handle);
            handle.execute(Channel::pause);
        }
    }

    @Unique
    private void svocraft$pauseOwnedChannels() {
        for (ChannelHandle handle : this.svocraft$ownedChannels) {
            if (!handle.isStopped() && !this.svocraft$stopPending.contains(handle)) {
                handle.execute(Channel::pause);
            }
        }
    }

    @Unique
    private void svocraft$resumeOwnedChannels() {
        for (ChannelHandle handle : this.svocraft$ownedChannels) {
            if (!handle.isStopped() && !this.svocraft$stopPending.contains(handle)) {
                handle.execute(Channel::unpause);
            }
        }
        this.svocraft$ownedChannels.clear();
        this.svocraft$resumeWhenUnpaused = false;
    }

    @Unique
    private void svocraft$clearChannels(boolean stop) {
        if (stop) {
            for (ChannelHandle handle : this.svocraft$ownedChannels) {
                if (!handle.isStopped()) {
                    if (!this.svocraft$stopPending.contains(handle)) {
                        this.svocraft$stopPending.add(handle);
                    }
                    handle.execute(Channel::stop);
                }
            }
        } else {
            this.svocraft$stopPending.clear();
        }
        this.svocraft$ownedChannels.clear();
        this.svocraft$resumeWhenUnpaused = false;
    }
}
