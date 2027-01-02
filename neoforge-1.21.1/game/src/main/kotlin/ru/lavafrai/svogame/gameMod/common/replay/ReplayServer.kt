package ru.lavafrai.svogame.gameMod.common.replay

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import com.sun.net.httpserver.HttpsConfigurator
import com.sun.net.httpserver.HttpsServer
import org.slf4j.Logger
import ru.lavafrai.svogame.shared.models.configs.ReportArchiveSettings
import java.net.InetSocketAddress
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.security.KeyStore
import java.security.MessageDigest
import java.util.UUID
import java.util.zip.ZipFile
import java.util.concurrent.Executors
import java.util.concurrent.Semaphore
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext

/** Only published recordings and authenticated, UUID-addressed fragments are downloadable. */
internal class ReplayServer(settings: ReportArchiveSettings, private val logger: Logger) {
    private val recordings = Path.of(settings.recordingsDir).toAbsolutePath().normalize()
    private val exports = Path.of(settings.workDir).toAbsolutePath().normalize()
    private val index = exports.resolve("matches")
    private val secret = System.getenv("REPLAY_TOKEN")?.takeIf { it.length >= 32 }
    private val slots = Semaphore(6)
    private val executor = Executors.newVirtualThreadPerTaskExecutor()
    private val server = secret?.let {
        runCatching {
            val port = System.getenv("REPLAY_PORT")?.toInt() ?: 25864
            val store = System.getenv("REPLAY_KEYSTORE")
            val listener = if (store.isNullOrBlank()) {
                // For a local reverse proxy or encrypted tunnel only.
                HttpServer.create(InetSocketAddress("127.0.0.1", port), 32)
            } else {
                val password = System.getenv("REPLAY_KEYSTORE_PASSWORD").toCharArray()
                val keys = KeyStore.getInstance("PKCS12")
                Files.newInputStream(Path.of(store)).use { keys.load(it, password) }
                val factory = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm())
                factory.init(keys, password)
                val context = SSLContext.getInstance("TLS")
                context.init(factory.keyManagers, null, null)
                HttpsServer.create(InetSocketAddress(port), 32).apply {
                    httpsConfigurator = HttpsConfigurator(context)
                }
            }
            listener.apply {
                createContext("/") { exchange ->
                    exchange.use {
                        runCatching { serve(it) }.onFailure { error ->
                            logger.debug("Replay transfer failed", error)
                            if (it.responseCode == -1) it.sendResponseHeaders(500, -1)
                        }
                    }
                }
                executor = this@ReplayServer.executor
                start()
                logger.info("Replay listener active on {}", address)
            }
        }.onFailure { logger.error("Cannot start replay listener", it) }.getOrNull()
    }

    fun publish(name: String, result: Any) {
        val status = result.javaClass.getMethod("getStatus").invoke(result) as Enum<*>
        if (status.name != "SAVED") return
        val path = result.javaClass.getMethod("getPath").invoke(result) as Path
        val root = recordings.toRealPath()
        val file = path.toRealPath()
        require(file.startsWith(root) && Files.isRegularFile(file) && Files.size(file) > 0)
        val id = UUID.fromString(name.removePrefix("match-"))
        Files.createDirectories(index)
        val temp = Files.createTempFile(index, "recording-", ".tmp")
        try {
            Files.writeString(temp, root.relativize(file).toString())
            Files.move(temp, index.resolve("$id.path"), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } finally {
            Files.deleteIfExists(temp)
        }
    }

    private fun matchFile(id: String): Path {
        val pointer = index.resolve("$id.path")
        if (Files.isRegularFile(pointer)) return recordings.resolve(Files.readString(pointer))

        // Older Neoplay recordings predate the index. Never serve a ZIP still being written.
        val folder = recordings.resolve("match-$id")
        require(folder.toRealPath() == recordings.toRealPath().resolve("match-$id"))
        return Files.newDirectoryStream(folder, "*.zip").use { files ->
            files.filter { Files.isRegularFile(it, java.nio.file.LinkOption.NOFOLLOW_LINKS) }
                .sortedByDescending { Files.getLastModifiedTime(it) }
                .first { candidate ->
                    runCatching { ZipFile(candidate.toFile()).use { it.getEntry("metadata.json") != null } }
                        .getOrDefault(false)
                }
        }
    }

    private fun serve(exchange: HttpExchange) {
        fun fail(status: Int) = exchange.sendResponseHeaders(status, -1)
        if (exchange.requestMethod != "GET") return fail(405)
        val auth = exchange.requestHeaders.getFirst("Authorization") ?: return fail(401)
        if (!MessageDigest.isEqual(auth.toByteArray(), "Bearer $secret".toByteArray())) return fail(403)
        if (!slots.tryAcquire()) return fail(503)
        try {
            val parts = exchange.requestURI.rawPath.split('/')
            fun id(i: Int) = UUID.fromString(parts[i]).toString().also { require(it == parts[i]) }
            val file = runCatching {
                val (root, path) = when {
                    parts.size == 3 && parts[1] == "matches" -> recordings to matchFile(id(2))
                    parts.size == 4 && parts[1] == "reports" ->
                        exports to exports.resolve(id(2)).resolve("${id(3)}.zip")
                    else -> return fail(404)
                }
                path.toRealPath().also { require(it.startsWith(root.toRealPath()) && Files.isRegularFile(it)) }
            }.getOrNull() ?: return fail(404)
            Files.newInputStream(file).use { input ->
                exchange.responseHeaders.set("Content-Type", "application/zip")
                exchange.sendResponseHeaders(200, Files.size(file))
                input.transferTo(exchange.responseBody)
            }
        } finally {
            slots.release()
        }
    }

    fun close() {
        server?.stop(1)
        executor.shutdownNow()
    }
}
