package ru.lavafrai.svogame.shared.pictures;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import javax.imageio.ImageIO;
import javax.imageio.stream.MemoryCacheImageInputStream;

/** Independent JPEG frames can be read in either direction without a native video player. */
public final class MotionFrames {
    public static final int MAX_FRAMES = 180;
    private static final long PIXEL_LIMIT = 20_000_000L;
    private final BufferedImage[] frames;

    private MotionFrames(BufferedImage[] frames) { this.frames = frames; }

    public static void validate(byte[] bytes) throws IOException { read(bytes, false); }
    public static MotionFrames decode(byte[] bytes) throws IOException { return read(bytes, true); }

    private static MotionFrames read(byte[] bytes, boolean retain) throws IOException {
        int n = bytes.length;
        if (n < 8 || n > PictureWire.MAX_BYTES || bytes[0] != -1 || bytes[1] != (byte)0xd8 ||
            bytes[n - 2] != -1 || bytes[n - 1] != (byte)0xd9) throw new IOException("Incomplete MJPEG");
        var reader = ImageIO.getImageReadersByFormatName("JPEG").next();
        try (var input = new MemoryCacheImageInputStream(new ByteArrayInputStream(bytes))) {
            reader.setInput(input, false, true);
            int count = reader.getNumImages(true);
            if (count < 2 || count > MAX_FRAMES) throw new IOException("Expected 2..180 JPEG frames");
            int w = reader.getWidth(0), h = reader.getHeight(0);
            if (w < 1 || h < 1 || w > 640 || h > 400 || (long) w * h * count > PIXEL_LIMIT)
                throw new IOException("Motion dimensions out of range");
            var frames = new BufferedImage[count];
            for (int i = 0; i < count; i++) {
                if (reader.getWidth(i) != w || reader.getHeight(i) != h)
                    throw new IOException("MJPEG frame size changed");
                var frame = reader.read(i);
                if (retain) frames[i] = frame;
            }
            return new MotionFrames(frames);
        } finally { reader.dispose(); }
    }

    public int count() { return frames.length; }
    public BufferedImage at(double progress) {
        return frames[(int)Math.round(Math.clamp(progress, 0.0, 1.0) * (frames.length - 1))];
    }
}
