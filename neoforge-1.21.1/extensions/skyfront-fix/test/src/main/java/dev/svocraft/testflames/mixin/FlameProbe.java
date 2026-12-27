package dev.svocraft.testflames.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(targets="dev.krutlexik.skyfront.client.renderer.JetFlames", remap=false)
abstract class FlameProbe {
    @Unique private static int svo$frames;
    @Inject(method="groundFire", at=@At(value="INVOKE", ordinal=1, shift=At.Shift.AFTER,
        target="Ldev/krutlexik/skyfront/client/renderer/JetFlames;quad(Lcom/mojang/blaze3d/vertex/VertexConsumer;Lcom/mojang/blaze3d/vertex/PoseStack;Lorg/joml/Quaternionf;Lnet/minecraft/world/phys/Vec3;FFFFF)V"))
    private static void svo$drawn(CallbackInfo ci) {
        ++svo$frames;
        if (svo$frames==1 || svo$frames%10==0) System.out.println("SVO-FX groundFire complete "+svo$frames);
    }
}
