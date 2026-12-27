// SPDX-License-Identifier: GPL-3.0-only
package dev.svocraft.skyfix.mixin;

import dev.krutlexik.skyfront.detector.client.FeedRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

@Mixin(value = FeedRenderer.class, remap = false)
abstract class DetectorFeedMixin {
    // The detector draws its own scene to a TextureTarget at RenderFrameEvent.Pre,
    // before Iris starts the player's world pass. Keep the camera and link checks.
    @Redirect(method = "renderFrame(F)V", at = @At(value = "INVOKE",
            target = "Ldev/krutlexik/skyfront/drone/client/render/IrisCompat;shaderPackInUse()Z"),
            require = 1, allow = 1)
    private static boolean svo$useDetectorRenderTarget() {
        return false;
    }
}
