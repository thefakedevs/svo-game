package dev.svolobby;

import dev.svolobby.art.PictureCache;
import dev.svolobby.art.PictureWire;
import net.minecraft.client.Minecraft;
import net.neoforged.neoforge.network.PacketDistributor;

import java.io.*;
import java.nio.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

/** One lifetime per connection. Never interpret a filename supplied by the network. */
final class LobbyMedia implements AutoCloseable {
    private final Minecraft mc;
    private final Path directory;
    private final PictureCache pictures;
    private final ThreadPoolExecutor io = new ThreadPoolExecutor(1, 1, 0, TimeUnit.MILLISECONDS,
        new ArrayBlockingQueue<>(128), Thread.ofPlatform().daemon().name("lobby-cache").factory(),
        new ThreadPoolExecutor.DiscardPolicy());
    private volatile boolean open = true;
    private volatile long nextPicture;
    private volatile int attempts;
    private volatile boolean started;
    private final Set<String> ready = new HashSet<>();
    private final Map<String,Integer> expected = new LinkedHashMap<>();
    private volatile String wanted;
    private volatile long nextDownload;
    private volatile int received;
    private OutputStream out;
    private Path partial;
    private final BroadcastFiles.Program program;

    LobbyMedia(Minecraft mc, BroadcastFiles.Program program) {
        this.mc = mc;
        this.program = program;
        var root = mc.gameDirectory.toPath().resolve("cache/svocraft");
        directory = root.resolve("lobby-v1");
        pictures = new PictureCache(root.resolve("preset-v1"));
        Standby.use(new ScreenProgram(directory, program, Set.of()));
    }
    void tick(boolean nearScreen) {
        long now = System.nanoTime();
        if (attempts < 4 && now >= nextPicture) {
            attempts++;
            nextPicture = now + 15_000_000_000L;
            PacketDistributor.sendToServer(new SvoLobby.Poster(PictureWire.hello()));
        }
        if (!nearScreen || program.playlist().isEmpty()) return;
        if (!started) {
            started = true;
            io.execute(this::scan);
        }
        String id = wanted;
        if (id != null && now >= nextDownload) {
            nextDownload = now + 12_000_000_000L;
            var video = new com.google.gson.JsonObject();
            video.addProperty("action", "VIDEO");
            video.addProperty("hash", id);
            LobbyClient.send(video);
        }
    }
    Map<String,PictureCache.Artwork> art() { return pictures.images(); }
    void picture(byte[] data) {
        io.execute(() -> {
            if (!open) return;
            try {
                if (data[0] == PictureWire.CATALOG) {
                    var fetch = pictures.manifest(data);
                    nextPicture = fetch == null ? Long.MAX_VALUE : System.nanoTime() + 15_000_000_000L;
                    if (fetch != null) mc.execute(() -> {
                        if (open && LobbyClient.connected()) PacketDistributor.sendToServer(new SvoLobby.Poster(fetch));
                    });
                } else if (data[0] == PictureWire.DATA && pictures.accept(data)) {
                    nextPicture = pictures.complete() ? Long.MAX_VALUE : System.nanoTime() + 15_000_000_000L;
                }
            } catch (Exception e) {
                SvoLobby.LOG.warn("Lobby artwork unavailable ({})", e.getClass().getSimpleName());
                nextPicture = System.nanoTime() + 5_000_000_000L;
            }
        });
    }
    private void scan() {
        try {
            long length = 0;
            for (var slot : program.playlist()) {
                if (!slot.hash().matches("[0-9a-f]{64}") || slot.length() < 4 || expected.containsKey(slot.hash())) continue;
                length += slot.length();
                if (length > BroadcastFiles.LIMIT) throw new IOException("Media limit");
                expected.put(slot.hash(), slot.length());
            }
            if (expected.isEmpty()) return;
            Files.createDirectories(directory);
            if (!Files.isDirectory(directory, NOFOLLOW_LINKS)) throw new IOException("Unsafe cache directory");
            try (var contents = Files.list(directory)) {
                for (var old : contents.toList()) {
                    String name = old.getFileName().toString();
                    if (name.matches("[0-9a-f]{64}\\.mjpg") && !expected.containsKey(name.substring(0, 64)) &&
                        Files.isRegularFile(old, NOFOLLOW_LINKS)) Files.deleteIfExists(old);
                }
            }
            for (var file : expected.entrySet()) {
                if (!open) return;
                var cached = directory.resolve(file.getKey() + ".mjpg");
                if (Files.isRegularFile(cached, NOFOLLOW_LINKS) && Files.size(cached) == file.getValue() &&
                    BroadcastFiles.digest(cached).equals(file.getKey())) ready.add(file.getKey());
            }
            advance();
        } catch (Exception e) { SvoLobby.LOG.warn("Cannot load lobby media ({})", e.getClass().getSimpleName()); }
    }
    private void advance() {
        if (!open) return;
        var hashes = Set.copyOf(ready);
        mc.execute(() -> {
            if (!open) return;
            var next = new ScreenProgram(directory, program, hashes);
            Standby.use(next);
            next.prime();
        });
        received = 0;
        nextDownload = System.nanoTime() + 300_000_000L;
        wanted = expected.keySet().stream().filter(k -> !ready.contains(k)).findFirst().orElse(null);
    }
    void video(byte[] data) {
        if (data.length <= 41 || wanted == null) return;
        io.execute(() -> {
            if (!open) return;
            try {
                var chunk = ByteBuffer.wrap(data);
                chunk.get();
                byte[] key = new byte[32]; chunk.get(key);
                String hash = HexFormat.of().formatHex(key);
                int offset = chunk.getInt(), length = chunk.getInt(), bytes = chunk.remaining();
                if (!hash.equals(wanted) || !Objects.equals(expected.get(hash), length) || offset < 0 ||
                    bytes > SvoLobby.CHUNK || offset > length - bytes) return;
                if (offset == 0) {
                    discard();
                    partial = Files.createTempFile(directory, "stream-", ".part");
                    out = new BufferedOutputStream(Files.newOutputStream(partial, NOFOLLOW_LINKS));
                    received = 0;
                }
                if (offset != received || out == null) return;
                out.write(data, chunk.position(), bytes);
                received += bytes;
                nextDownload = System.nanoTime() + 12_000_000_000L;
                if (received == length) {
                    out.close(); out = null;
                    if (!BroadcastFiles.digest(partial).equals(hash)) throw new IOException("Invalid video");
                    Files.move(partial, directory.resolve(hash + ".mjpg"), StandardCopyOption.REPLACE_EXISTING);
                    partial = null;
                    ready.add(hash);
                    advance();
                }
            } catch (Exception e) {
                discard();
                if (wanted != null) expected.remove(wanted);
                advance();
            }
        });
    }
    private void discard() {
        try { if (out != null) out.close(); } catch (IOException ignored) {}
        try { if (partial != null) Files.deleteIfExists(partial); } catch (IOException ignored) {}
        partial = null; out = null;
    }
    public void close() {
        open = false;
        io.getQueue().clear();
        io.execute(this::discard);
        io.shutdown();
        Standby.use(null);
    }
}
