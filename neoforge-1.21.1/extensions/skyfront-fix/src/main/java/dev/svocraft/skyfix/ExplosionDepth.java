// SPDX-License-Identifier: GPL-3.0-only
package dev.svocraft.skyfix;

import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import dev.krutlexik.skyfront.drone.client.render.IrisCompat;
import dev.svocraft.skyfix.mixin.ExplosionGlowEntryAccess;
import dev.svocraft.skyfix.mixin.ExplosionGlowAccess;
import net.minecraft.client.Minecraft;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RenderFrameEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;

@EventBusSubscriber(modid = "svoskyfix", value = Dist.CLIENT)
public final class ExplosionDepth {
    private static final int GL_TEXTURE_BINDING_2D = 0x8069;
    private static int texture = -1;

    private ExplosionDepth() {}

    @SubscribeEvent
    public static void startFrame(RenderFrameEvent.Pre event) {
        texture = -1;
    }

    @SubscribeEvent
    public static void captureBeforeTranslucents(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_BLOCK_ENTITIES
                || texture != -1
                || event.getCamera() != Minecraft.getInstance().gameRenderer.getMainCamera()
                || IrisCompat.renderingShadowPass()
                || !hasExplosion()
                || !ExplosionGlowAccess.skyfix$shows(event.getPartialTick().getGameTimeDeltaPartialTick(false))) {
            return;
        }

        // Reuse Skyfront's texture and resize handling. Only the time of the copy changes.
        int original = ExplosionGlowAccess.skyfix$keptDepth();
        int boundTexture = GlStateManager._getInteger(GL_TEXTURE_BINDING_2D);
        ExplosionGlowAccess.skyfix$keptDepth(-1);
        try {
            ExplosionGlowAccess.skyfix$keepDepth();
            texture = ExplosionGlowAccess.skyfix$keptDepth();
        } finally {
            ExplosionGlowAccess.skyfix$keptDepth(original);
            RenderSystem.bindTexture(boundTexture);
        }
    }

    private static boolean hasExplosion() {
        for (Object glow : ExplosionGlowAccess.skyfix$glows()) {
            if (((ExplosionGlowEntryAccess) glow).skyfix$source() == null) return true;
        }
        return false;
    }

    public static int textureOr(int fallback) {
        return texture == -1 ? fallback : texture;
    }
}
