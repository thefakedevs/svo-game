package ru.lavafrai.svogame.startup

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import ru.lavafrai.svogame.shared.models.*
import ru.lavafrai.svogame.shared.models.match.*
import java.nio.channels.FileChannel
import java.nio.file.*
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.nio.file.StandardOpenOption.*
import java.nio.file.attribute.BasicFileAttributes
import java.io.IOException
import java.util.Properties
import java.util.UUID

/** Map preparation is also usable on its own, without the hosting-panel launcher. */
internal val json = Json { ignoreUnknownKeys = true; encodeDefaults = true; prettyPrint = true }
internal val root = Path.of(".").toRealPath()

internal fun writeFile(name: String, data: String) {
    val temporary = Files.createTempFile(root, ".svo-write-", ".tmp")
    try {
        Files.writeString(temporary, data)
        Files.move(temporary, root.resolve(name), REPLACE_EXISTING, ATOMIC_MOVE)
    } finally {
        Files.deleteIfExists(temporary)
    }
}

// Only the two private directories allocated by a single prepare() can be removed.
// Never scan the server for old backups or follow world symlinks.
private fun cleanStaging(directory: Path) {
    require(directory.parent == root && directory.fileName.toString().let {
        it.startsWith(".svo-load-") || it.startsWith(".svo-backup-")
    })
    if (!Files.exists(directory, LinkOption.NOFOLLOW_LINKS)) return
    Files.walkFileTree(directory, object : SimpleFileVisitor<Path>() {
        override fun visitFile(file: Path, attributes: BasicFileAttributes): FileVisitResult {
            Files.delete(file)
            return FileVisitResult.CONTINUE
        }
        override fun postVisitDirectory(dir: Path, error: IOException?): FileVisitResult {
            if (error != null) throw error
            Files.delete(dir)
            return FileVisitResult.CONTINUE
        }
    })
}

internal fun worldPath(info: MapInfoResult.Success): Path {
    val props = Properties()
    Files.newInputStream(root.resolve("server.properties")).use { props.load(it) }
    val name = props.getProperty("level-name", "world")
    val path = root.resolve(name).normalize()
    require(path.parent == root && path.fileName.toString() == name && path == root.resolve(info.extractPath).normalize()) {
        "extractPath and level-name must point to the same direct child of the event server"
    }
    if (Files.exists(path, LinkOption.NOFOLLOW_LINKS)) {
        require(path.toRealPath() == path && !Files.isSymbolicLink(path) &&
            Files.isRegularFile(path.resolve("level.dat"), LinkOption.NOFOLLOW_LINKS)) {
            "Refusing to replace anything other than a local Minecraft world"
        }
        val session = path.resolve("session.lock")
        if (Files.exists(session, LinkOption.NOFOLLOW_LINKS)) {
            require(Files.isRegularFile(session, LinkOption.NOFOLLOW_LINKS))
            FileChannel.open(session, WRITE).use { file ->
                checkNotNull(file.tryLock()) { "World is in use" }.release()
            }
        }
    }
    return path
}

private fun prepare(info: MapInfoResult.Success, request: LockFile, panel: Boolean) {
    val world = worldPath(info)
    val marker = world.resolve(".svo-disposable")
    val disposable = panel && Files.isRegularFile(marker, LinkOption.NOFOLLOW_LINKS) &&
        Files.readString(marker).trim() == world.fileName.toString()
    val next = Files.createTempDirectory(root, ".svo-load-")
    try {
        MapArchive.unpack(root.resolve(info.archivePath).toFile(), next, archiveSettings())
        val nextMarker = next.resolve(marker.fileName)
        // A map archive cannot opt the server in to discarding the previous world.
        require(!Files.exists(nextMarker, LinkOption.NOFOLLOW_LINKS)) { "Reserved map marker" }
        if (disposable) Files.writeString(nextMarker, world.fileName.toString(), CREATE_NEW)
        install(world, next, info, request, disposable)
    } finally {
        cleanStaging(next)
    }
}

private fun install(world: Path, next: Path, info: MapInfoResult.Success, request: LockFile, disposable: Boolean) {
    val previous = root.resolve(".svo-backup-${UUID.randomUUID()}")
    val metadata = root.resolve("mapinfo.json")
    val oldInfo = if (Files.isRegularFile(metadata)) Files.readString(metadata) else null
    val existed = Files.exists(world)
    if (existed) {
        Files.move(world, previous, ATOMIC_MOVE)
    }
    var installed = false
    try {
        Files.move(next, world, ATOMIC_MOVE)
        installed = true
        writeFile("mapinfo.json", json.encodeToString<MapInfoResult>(info))
        writeFile(LockFile.FILE_NAME, json.encodeToString(request.copy(wipe = false)))
    } catch (e: Exception) {
        if (installed) Files.move(world, next, ATOMIC_MOVE)
        if (existed) Files.move(previous, world, ATOMIC_MOVE)
        if (oldInfo != null) writeFile("mapinfo.json", oldInfo)
        else if (installed && Files.isRegularFile(metadata)) Files.delete(metadata)
        throw e
    }
    if (existed) {
        if (disposable) cleanStaging(previous)
        else println("Previous world retained at ${previous.fileName}")
    }
    println("Prepared ${info.mapId} for ${request.modeId}")
}

fun main(args: Array<String>) {
    if (args.contentEquals(arrayOf("--serve")) || args.contentEquals(arrayOf("--serve", "nogui"))) {
        serveEventServer(root) { prepareRequestedMap(panel = true) }
        return
    }
    if (args.isEmpty()) {
        prepareRequestedMap()
        return
    }
    require(args.size == 3 && args.first() == "--check") { "Usage: [--check <map> <2|3> | --serve]" }
    val info = MapCatalog.read(catalog(), MapId(args[1]))
    validateTriggerMap(info, TriggerSides.roster(args[2].toInt()))
    worldPath(info)
    MapArchive.check(root.resolve(info.archivePath).toFile(), full = true, limits = archiveSettings())
    println("Checked ${info.mapId}, ${args[2]} sides. No world changes.")
}

internal fun catalog(): java.io.File {
    val config = root.resolve("svo_game_config.json")
    val catalog = if (Files.exists(config)) json.parseToJsonElement(Files.readString(config))
        .jsonObject["mapsConfigPath"]?.jsonPrimitive?.content else null
    return root.resolve(catalog ?: "maps.json").toFile()
}

internal fun pendingWipe(): LockFile? {
    val lock = root.resolve(LockFile.FILE_NAME)
    if (!Files.isRegularFile(lock)) return null
    return json.decodeFromString<LockFile>(Files.readString(lock)).takeIf { it.wipe }
}

private fun prepareRequestedMap(panel: Boolean = false) {
    if (pendingEdit()) {
        require(pendingWipe() == null) { "Cannot replace and save the world at the same time" }
        finishEdit()
    }
    val request = pendingWipe() ?: return
    require(request.modeId in setOf(GameModeIds.TRIGGER, GameModeIds.CTF, GameModeIds.EXTRACTION)) {
        "Unknown mode in lock file"
    }
    val info = MapCatalog.read(catalog(), requireNotNull(request.mapToLoad))
    if (request.purpose == EventServerPurpose.MATCH && request.modeId == GameModeIds.TRIGGER) {
        val spec = requireNotNull(request.matchBootSpec)
        require(spec.modeId == GameModeIds.TRIGGER && spec.mapId == request.mapToLoad)
        validateTriggerMap(info, spec.roster)
    }
    prepare(info, request, panel)
}
