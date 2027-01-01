package ru.lavafrai.svogame.gameMod.common.client.lobby.render;

import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.ResourceLocation;
import ru.lavafrai.svogame.gameMod.common.client.lobby.HoverTrack;
import ru.lavafrai.svogame.gameMod.common.client.lobby.PictureCache;
import ru.lavafrai.svogame.shared.pictures.PictureWire;

import java.awt.image.BufferedImage;
import java.awt.image.DataBufferByte;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Render-thread owner for one photo cutout. Keep one per card and close it with the screen.
 * Headers, borders and the cached main panel do not need a new upload when the camera moves.
 */
public final class PresetCardTexture implements AutoCloseable {
    private static final AtomicInteger NEXT = new AtomicInteger();
    private final ResourceLocation id = ResourceLocation.fromNamespaceAndPath("svocraft",
        "dynamic/lobby_card_" + NEXT.incrementAndGet());
    private HoverTrack track = new HoverTrack();
    private PictureWire.Slot slot;
    private BufferedImage previous;
    private DynamicTexture texture;

    /** With posterUnderneath=true only the moving region is drawn, above an existing static thumbnail. */
    public void draw(GuiGraphics gg, PictureCache.Artwork art, boolean hovered, long nowMs,
                     int x, int y, int width, int height, int inset, boolean posterUnderneath) {
        if (art == null) { close(); return; }
        if (!art.slot().equals(slot)) {
            track = new HoverTrack();
            slot = art.slot();
        }
        double t = track.sample(hovered && art.clip() != null, nowMs, slot.durationMs());
        if (posterUnderneath && t <= 0) return;
        var frame = art.frame(t);
        int w = frame.getWidth(), h = frame.getHeight();
        int destW = width - 2 * inset, destH = height - inset;
        if (destW <= 0 || destH <= 0) return;
        if (frame != previous) upload(frame);
        double scale = Math.max((double)width / w, (double)height / h);
        float u = (float)((w - destW / scale) * .5), v = (float)((h - height / scale) * .5);
        gg.blit(id, x + inset, y, destW, destH, u, v, Math.max(1, (int)Math.round(destW / scale)),
            Math.max(1, (int)Math.round(destH / scale)), w, h);
    }

    private void upload(BufferedImage image) {
        int w = image.getWidth(), h = image.getHeight();
        if (texture == null || previous == null || w != previous.getWidth() || h != previous.getHeight()) {
            releaseTexture();
            texture = new DynamicTexture(w, h, false);
            Minecraft.getInstance().getTextureManager().register(id, texture);
        }
        NativeImage pixels = texture.getPixels();
        // JPEG reader output is contiguous BGR. Avoid getRGB and an ARGB scratch array per video frame.
        if (image.getType() == BufferedImage.TYPE_3BYTE_BGR &&
            image.getRaster().getDataBuffer() instanceof DataBufferByte db && db.getOffset() == 0 &&
            db.getData().length == 3 * w * h) {
            byte[] data = db.getData();
            for (int j = 0, pos = 0; j < h; j++) for (int i = 0; i < w; i++) {
                int b = data[pos++] & 255, g = data[pos++] & 255, r = data[pos++] & 255;
                pixels.setPixelRGBA(i, j, 0xff000000 | (b << 16) | (g << 8) | r);
            }
        } else {
            for (int j = 0; j < h; j++) for (int i = 0; i < w; i++) {
                int argb = image.getRGB(i, j);
                pixels.setPixelRGBA(i, j, (argb & 0xff00ff00) | ((argb >> 16) & 255) | ((argb & 255) << 16));
            }
        }
        texture.upload();
        texture.setFilter(true, false);
        previous = image;
    }

    private void releaseTexture() {
        if (texture != null) Minecraft.getInstance().getTextureManager().release(id);
        texture = null;
        previous = null;
    }

    @Override public void close() {
        releaseTexture();
        slot = null;
    }
}
