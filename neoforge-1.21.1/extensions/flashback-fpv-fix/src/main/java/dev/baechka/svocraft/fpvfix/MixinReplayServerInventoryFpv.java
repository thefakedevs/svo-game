package dev.baechka.svocraft.fpvfix;

import com.moulberry.flashback.playback.ReplayServer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.Constant;
import org.spongepowered.asm.mixin.injection.ModifyConstant;

/** Sends the complete major inventory, not only the nine hotbar slots. */
@Mixin(value = ReplayServer.class, remap = false)
public class MixinReplayServerInventoryFpv {
    @ModifyConstant(
            method = "tickServer(Ljava/util/function/BooleanSupplier;)V",
            constant = @Constant(intValue = 9),
            expect = 2
    )
    private int svocraft$expandInventorySync(int original) {
        return 36;
    }
}
