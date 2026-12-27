package ru.lavafrai.svocraft.entry.mixin;

import net.minecraft.client.Options;
import net.minecraft.client.tutorial.TutorialSteps;
import net.minecraft.sounds.SoundSource;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Constant;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.ModifyConstant;
import org.spongepowered.asm.mixin.injection.Slice;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = Options.class, remap = false)
abstract class OptionsMixin {
    // Change only the boxed initial value. Zero stays selectable as Auto, and options.txt loads later.
    @ModifyArg(method = "<init>", index = 0, allow = 1,
            slice = @Slice(from = @At(value = "CONSTANT", args = "stringValue=options.guiScale"),
                    to = @At(value = "FIELD", target = "Lnet/minecraft/client/Options;guiScale:Lnet/minecraft/client/OptionInstance;")),
            at = @At(value = "INVOKE", target = "Ljava/lang/Integer;valueOf(I)Ljava/lang/Integer;"))
    private int svoentry$guiScaleDefault(int original) {
        return 2;
    }

    // The options file is read afterwards. Personal volumes always win.
    @ModifyConstant(method = "createSoundSliderOptionInstance", constant = @Constant(doubleValue = 1.0))
    private double svoentry$musicDefault(double original, String label, SoundSource category) {
        return category == SoundSource.MUSIC ? 0.05 : original;
    }

    @Shadow public boolean onboardAccessibility;
    @Shadow public boolean joinedFirstServer;
    @Shadow public boolean hideBundleTutorial;
    @Shadow public TutorialSteps tutorialStep;

    // Apply after options.txt was read and before Minecraft builds its first-run screen chain.
    // Preserve language, narration, accessibility, controls and account notices.
    @Inject(method = "<init>", at = @At("RETURN"))
    private void svoentry$profileDefaults(CallbackInfo ci) {
        onboardAccessibility = false;
        joinedFirstServer = true;
        hideBundleTutorial = true;
        tutorialStep = TutorialSteps.NONE;
    }
}
