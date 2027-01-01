package ru.lavafrai.svogame.shared.pictures;

import java.awt.image.BufferedImage;
import java.io.*;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.regex.Pattern;
import javax.imageio.ImageIO;
import javax.imageio.stream.MemoryCacheImageInputStream;

import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

/** Immutable file snapshot. Runtime data only, never persisted with sessions or embedded in lobby JSON. */
public final class PresetPicture {
    private static final Pattern FILE = Pattern.compile("[a-zA-Z0-9_-][a-zA-Z0-9._-]{0,119}\\.(?:jpg|jpeg|png)", Pattern.CASE_INSENSITIVE);
    private static final Pattern CLIP = Pattern.compile("[a-zA-Z0-9_-][a-zA-Z0-9._-]{0,119}\\.mjpeg", Pattern.CASE_INSENSITIVE);
    private final String hash;
    private final byte[] bytes;

    private PresetPicture(byte[] bytes) {
        this.bytes = bytes;
        this.hash = digest(bytes);
    }

    public String hash() { return hash; }
    public int length() { return bytes.length; }
    public byte[] chunk(int offset) { return PictureWire.data(hash, bytes, offset); }
    @Override public String toString() { return hash; }
    @Override public int hashCode() { return hash.hashCode(); }
    @Override public boolean equals(Object other) { return other instanceof PresetPicture p && p.hash.equals(hash); }

    public static PresetPicture load(Path directory, String file) throws IOException {
        return load(directory, file, false);
    }

    public static PresetPicture load(Path directory, String file, boolean clip) throws IOException {
        return load(directory, file, clip, null);
    }

    /** Reuse already validated bytes only when the file still matches, even if its name and time did not change. */
    public static PresetPicture load(Path directory, String file, boolean clip, PresetPicture previous) throws IOException {
        if (!(clip ? CLIP : FILE).matcher(file).matches() || file.contains("..")) throw new IOException("Invalid picture filename");
        if (!Files.isDirectory(directory, NOFOLLOW_LINKS)) throw new IOException("Missing image directory");
        var path = directory.resolve(file);
        if (!path.toRealPath().getParent().equals(directory.toRealPath())) throw new IOException("Picture outside directory");
        var bytes = readFile(path);
        if (previous != null && java.util.Arrays.equals(previous.bytes, bytes)) return previous;
        if (clip) MotionFrames.validate(bytes);
        else decode(bytes); // validate before the candidate catalog is installed
        return new PresetPicture(bytes);
    }

    public static byte[] readFile(Path file) throws IOException {
        if (!Files.isRegularFile(file, NOFOLLOW_LINKS) || Files.size(file) > PictureWire.MAX_BYTES)
            throw new IOException("Missing or oversized preset image");
        try (var input = Files.newInputStream(file, NOFOLLOW_LINKS)) {
            var bytes = input.readNBytes(PictureWire.MAX_BYTES + 1);
            if (bytes.length == 0 || bytes.length > PictureWire.MAX_BYTES) throw new IOException("Invalid image length");
            return bytes;
        }
    }

    public static String digest(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Reject oversized dimensions before allocating the raster. No URLs or ImageIO temporary files. */
    public static BufferedImage decode(byte[] bytes) throws IOException {
        if (bytes.length < 8 || bytes.length > PictureWire.MAX_STILL) throw new IOException("Invalid picture length");
        try (var input = new MemoryCacheImageInputStream(new ByteArrayInputStream(bytes))) {
            var readers = ImageIO.getImageReaders(input);
            if (!readers.hasNext()) throw new IOException("Invalid image");
            var reader = readers.next();
            try {
                String type = reader.getFormatName();
                if (!"jpeg".equalsIgnoreCase(type) && !"png".equalsIgnoreCase(type)) throw new IOException("Expected JPEG or PNG");
                reader.setInput(input, true, true);
                int w = reader.getWidth(0), h = reader.getHeight(0);
                if (w < 1 || h < 1 || w > 2048 || h > 2048 || (long) w * h > 2048L * 1152)
                    throw new IOException("Invalid picture dimensions");
                var image = reader.read(0);
                if (image == null || image.getWidth() != w || image.getHeight() != h) throw new IOException("Invalid picture");
                return image;
            } finally { reader.dispose(); }
        }
    }
}
