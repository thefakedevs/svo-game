package dev.baechka.svocraft.fpvfix;

import com.mojang.authlib.GameProfile;
import com.moulberry.flashback.playback.ReplayPlayer;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ClientInformation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Expands Flashback's hotbar-only cache to cover the complete player inventory. */
@Mixin(value = ReplayPlayer.class, remap = false)
public class MixinReplayPlayerInventoryFpv {
    @Shadow
    public ItemStack[] lastFirstPersonHotbarItems;

    @Inject(method = "<init>", at = @At("RETURN"))
    private void svocraft$expandInventoryCache(
            MinecraftServer server,
            ServerLevel level,
            GameProfile profile,
            ClientInformation clientInformation,
            CallbackInfo ci) {
        this.lastFirstPersonHotbarItems = new ItemStack[41];
    }
}
