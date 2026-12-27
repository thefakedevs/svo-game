package ru.lavafrai.svocraft.entry;

import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.concurrent.CompletableFuture;

/** Original, pinned client downloads. Never replace a custom file or expose a partial ZIP. */
record ClientAsset(String name, URI source, int size, String sha512) {
    private static final System.Logger LOG = System.getLogger("SvoCraft Graphics");

    CompletableFuture<Path> prepare(Path folder) {
        return CompletableFuture.supplyAsync(() -> {
            try {
                return install(folder);
            } catch (IOException | RuntimeException e) {
                LOG.log(System.Logger.Level.WARNING, "Optional {0} unavailable. Retrying next start ({1})",
                        name, e.getClass().getSimpleName());
                return null;
            }
        });
    }

    private boolean verified(byte[] data) {
        if (data.length != size) return false;
        try {
            return sha512.equals(HexFormat.of().formatHex(MessageDigest.getInstance("SHA-512").digest(data)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    Path install(Path folder) throws IOException {
        if (Files.isSymbolicLink(folder)) return null;
        Path target = folder.resolve(name);
        if (Files.exists(target, LinkOption.NOFOLLOW_LINKS)) {
            if (Files.isRegularFile(target, LinkOption.NOFOLLOW_LINKS) && Files.size(target) == size
                    && verified(Files.readAllBytes(target))) return target;
            LOG.log(System.Logger.Level.WARNING, "Leaving custom file unchanged: {0}", name);
            return null;
        }
        var remote = (HttpURLConnection) source.toURL().openConnection();
        remote.setConnectTimeout(6000);
        remote.setReadTimeout(12000);
        remote.setInstanceFollowRedirects(false);
        remote.setRequestProperty("User-Agent", "TheFakeDevs/SvoCraft-Entry/1.0.4 (https://svocraft.xyz)");
        byte[] data;
        try {
            if (remote.getResponseCode() != HttpURLConnection.HTTP_OK) throw new IOException("Unexpected CDN response");
            try (var input = remote.getInputStream()) {
                data = input.readNBytes(size + 1);
            }
        } finally {
            remote.disconnect();
        }
        if (!verified(data)) throw new IOException("Unexpected content");
        Files.createDirectories(folder);
        if (Files.isSymbolicLink(folder)) return null;
        Path pending = Files.createTempFile(folder, "svo-graphics-", ".part");
        try {
            Files.write(pending, data);
            Files.move(pending, target);
            LOG.log(System.Logger.Level.INFO, "Installed {0} from Modrinth", name);
            return target;
        } finally {
            Files.deleteIfExists(pending);
        }
    }
}
