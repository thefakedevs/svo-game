package ru.lavafrai.svocraft.entry.mixin;

import com.mojang.blaze3d.systems.RenderSystem;
import java.util.function.Supplier;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.CubeMap;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.resources.ResourceLocation;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import ru.lavafrai.svocraft.entry.PanoramaCycle;
import ru.lavafrai.svocraft.entry.PanoramaSchedule.Selection;

@Mixin(value = CubeMap.class, remap = false)
abstract class CubeMapMixin {
    @Shadow @Final private ResourceLocation[] images;
    @Unique private Selection svoentry$selection;
    @Unique private int svoentry$previousSampler;
    @Unique private boolean svoentry$blending;

    @Inject(method = "render", at = @At("HEAD"))
    private void svoentry$select(Minecraft mc, float pitch, float yaw, float alpha, CallbackInfo ci) {
        svoentry$selection = PanoramaCycle.isStandard(images[0]) ? PanoramaCycle.select(mc) : null;
        svoentry$blending = svoentry$selection != null && svoentry$selection.current() != svoentry$selection.next();
        if (svoentry$blending) svoentry$previousSampler = RenderSystem.getShaderTexture(1);
    }

    @Redirect(method = "render", at = @At(value = "INVOKE",
            target = "Lcom/mojang/blaze3d/systems/RenderSystem;setShader(Ljava/util/function/Supplier;)V"))
    private void svoentry$shader(Supplier<ShaderInstance> original) {
        if (!svoentry$blending) {
            RenderSystem.setShader(original);
            return;
        }
        ShaderInstance shader = PanoramaCycle.blendShader();
        shader.getUniform("PanoramaBlend").set(svoentry$selection.blend());
        RenderSystem.setShader(() -> shader);
    }

    @Redirect(method = "render", at = @At(value = "INVOKE",
            target = "Lcom/mojang/blaze3d/systems/RenderSystem;setShaderTexture(ILnet/minecraft/resources/ResourceLocation;)V"))
    private void svoentry$bindFace(int slot, ResourceLocation original) {
        if (svoentry$selection == null) {
            RenderSystem.setShaderTexture(slot, original);
            return;
        }
        for (int side = 0; side < images.length; side++) {
            if (images[side].equals(original)) {
                RenderSystem.setShaderTexture(slot, PanoramaCycle.face(svoentry$selection.current(), side));
                if (svoentry$blending) {
                    RenderSystem.setShaderTexture(1, PanoramaCycle.face(svoentry$selection.next(), side));
                }
                return;
            }
        }
        RenderSystem.setShaderTexture(slot, original);
    }

    @Inject(method = "render", at = @At("RETURN"))
    private void svoentry$restore(Minecraft mc, float pitch, float yaw, float alpha, CallbackInfo ci) {
        if (svoentry$blending) RenderSystem.setShaderTexture(1, svoentry$previousSampler);
        svoentry$selection = null;
        svoentry$blending = false;
    }
}
