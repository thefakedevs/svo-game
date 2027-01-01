package ru.lavafrai.svogame.gameMod.common.client.lobby;

import ru.lavafrai.svogame.shared.pictures.PictureWire;
import ru.lavafrai.svogame.shared.pictures.MotionFrames;
import ru.lavafrai.svogame.shared.pictures.PresetPicture;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;

import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

/** One instance per connection. All writes and image decoding run on a single I/O worker. */
public final class PictureCache {
    private static final long DISK_LIMIT = 32L << 20;
    private static final int FILE_LIMIT = 64;
    private final Path directory;
    private final Map<String, BufferedImage> decoded = new HashMap<>();
    private final Set<String> missing = new LinkedHashSet<>();
    private final Map<String, MotionFrames> clips = new HashMap<>();
    private Map<String, PictureWire.Slot> catalog = Map.of();
    private final Set<String> motionHashes = new LinkedHashSet<>();
    private PartBuffer partial;
    private volatile Map<String, Artwork> visible = Map.of();

    public record Artwork(BufferedImage still, MotionFrames clip, PictureWire.Slot slot) {
        public BufferedImage frame(double position) {
            if (clip == null || position <= 0) return still;
            return clip.at(slot.reverse() ? 1 - position : position);
        }
        public BufferedImage hover(HoverTrack track, boolean focused, long nowMs) {
            return frame(track.sample(focused && clip != null, nowMs, slot.durationMs()));
        }
    }

    public PictureCache(Path directory) { this.directory = directory; }

    /** The renderer may retain this immutable snapshot and compare it by identity. */
    public Map<String, Artwork> images() { return visible; }

    private void publish() {
        var next = new HashMap<String, Artwork>();
        catalog.forEach((id, slot) -> {
            var image = decoded.get(slot.image());
            if (image != null) next.put(id, new Artwork(image, clips.get(slot.motion()), slot));
        });
        visible = Map.copyOf(next);
    }

    /** Returns one request for all missing hashes, or null if the disk/memory cache suffices. */
    public byte[] manifest(byte[] packet) throws IOException {
        var next = PictureWire.readCatalog(packet);
        partial = null;
        missing.clear();
        catalog = next;
        Set<String> stills = new LinkedHashSet<>();
        motionHashes.clear();
        for (var slot : catalog.values()) {
            stills.add(slot.image());
            if (slot.motion() != null) motionHashes.add(slot.motion());
        }
        if (!Collections.disjoint(stills, motionHashes)) throw new IOException("Conflicting image type");
        decoded.keySet().retainAll(stills);
        clips.keySet().retainAll(motionHashes);
        publish(); // never keep an old photo behind a reassigned id
        for (String hash : stills) if (!decoded.containsKey(hash) && !load(hash)) missing.add(hash);
        publish();
        for (String hash : motionHashes) if (!clips.containsKey(hash)) {
            if (!load(hash)) missing.add(hash);
            else publish();
        }
        return missing.isEmpty() ? null : PictureWire.fetch(missing);
    }

    private static final class PartBuffer {
        final String hash;
        final byte[] bytes;
        int offset;
        PartBuffer(PictureWire.Part first) {
            hash = first.hash();
            bytes = new byte[first.total()];
        }
    }

    /** Velocity sends one image at a time, in order. Never allocate from an unrequested hash. */
    public boolean accept(byte[] packet) throws IOException {
        var part = PictureWire.readData(packet);
        if (!missing.contains(part.hash())) return false;
        if (part.offset() == 0) partial = new PartBuffer(part);
        var p = partial;
        if (p == null || !p.hash.equals(part.hash()) || p.bytes.length != part.total() || p.offset != part.offset())
            return false;
        System.arraycopy(part.bytes(), 0, p.bytes, p.offset, part.bytes().length);
        p.offset += part.bytes().length;
        if (p.offset != p.bytes.length) return false;
        partial = null;
        if (!p.hash.equals(PresetPicture.digest(p.bytes))) throw new IOException("Picture digest mismatch");
        decode(p.hash, p.bytes);
        missing.remove(p.hash);
        publish();
        save(p.hash, p.bytes);
        return true;
    }

    public boolean complete() { return missing.isEmpty(); }

    private void decode(String hash, byte[] bytes) throws IOException {
        if (motionHashes.contains(hash)) clips.put(hash, MotionFrames.decode(bytes));
        else decoded.put(hash, PresetPicture.decode(bytes));
    }

    private boolean load(String hash) {
        if (directory == null || !Files.isDirectory(directory, NOFOLLOW_LINKS)) return false;
        try {
            var bytes = PresetPicture.readFile(directory.resolve(hash + ".picture"));
            if (!hash.equals(PresetPicture.digest(bytes))) return false;
            decode(hash, bytes);
            return true;
        } catch (IOException | RuntimeException ignored) {
            return false; // absent or damaged cache entry
        }
    }

    private void save(String hash, byte[] bytes) {
        if (directory == null) return;
        try {
            Files.createDirectories(directory);
            if (!Files.isDirectory(directory, NOFOLLOW_LINKS)) return;
            var tmp = Files.createTempFile(directory, "incoming-", ".tmp");
            try {
                Files.write(tmp, bytes);
                Files.move(tmp, directory.resolve(hash + ".picture"), StandardCopyOption.REPLACE_EXISTING,
                    StandardCopyOption.ATOMIC_MOVE);
            } finally { Files.deleteIfExists(tmp); }
            trim();
        } catch (IOException | RuntimeException ignored) {
            // A read-only profile still has the validated in-memory image.
        }
    }

    private void trim() throws IOException {
        try (var files = Files.list(directory)) {
            var owned = files.filter(p -> p.getFileName().toString().matches("[0-9a-f]{64}\\.picture"))
                .filter(p -> Files.isRegularFile(p, NOFOLLOW_LINKS))
                .sorted(Comparator.comparingLong((Path p) -> p.toFile().lastModified()).reversed()).toList();
            long size = 0;
            int kept = 0;
            for (var file : owned) {
                size += Files.size(file);
                if (++kept > FILE_LIMIT || size > DISK_LIMIT) Files.deleteIfExists(file);
            }
        }
    }
}
