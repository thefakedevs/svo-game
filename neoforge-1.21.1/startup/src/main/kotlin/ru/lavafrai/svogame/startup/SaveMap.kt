package ru.lavafrai.svogame.startup

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.*
import ru.lavafrai.svogame.shared.models.*
import ru.lavafrai.svogame.shared.models.match.EventServerPurpose
import ru.lavafrai.svogame.shared.models.requests.EditStopRequest
import ru.lavafrai.svogame.shared.models.responses.EditStopResponse
import java.nio.file.*
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.StandardCopyOption.*
import java.nio.file.attribute.BasicFileAttributes
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

internal fun archiveSettings(): ArchiveSettings {
    val config = root.resolve("svo_game_config.json")
    if (!Files.isRegularFile(config)) return ArchiveSettings()
    val section = json.parseToJsonElement(Files.readString(config)).jsonObject["archives"] ?: return ArchiveSettings()
    return json.decodeFromJsonElement<ArchiveSettings>(section)
}

internal fun pendingEdit() = Files.isRegularFile(root.resolve(MapEdit.JOB), NOFOLLOW_LINKS)

internal fun finishEdit() {
    val job = root.resolve(MapEdit.JOB)
    val request = json.decodeFromString<EditStopRequest>(Files.readString(job))
    val requestId = requireNotNull(request.requestId)
    require(UUID.fromString(requestId).toString() == requestId)
    val done = MapEdit.result()
    if (done == null) {
        val result = try {
            EditStopResponse(true, ArchiveTransaction(request, archiveSettings()).commit(), requestId)
        } catch (e: Exception) {
            System.err.println("Edit failed: ${e.message}")
            EditStopResponse(false, e.message ?: e.javaClass.simpleName, requestId)
        }
        writeFile(MapEdit.RESULT, json.encodeToString(result))
        println("Editor ${request.action} ${result.success}: ${result.message}")
    } else check(done.requestId == requestId) { "Previous edit has not been acknowledged" }
    Files.delete(job)
}

/** The server must have stopped cleanly. The live world is read-only throughout the transaction. */
private class ArchiveTransaction(private val request: EditStopRequest, private val limits: ArchiveSettings) {
    private val directory = root.resolve("maps")
    private val backups = directory.resolve("backups")
    private val catalogPath = catalog().toPath().normalize()
    private val id = MapId(requireNotNull(request.map))
    private val restore = request.action == "restore"
    private val saveAs = request.action == "saveas"

    private fun localFile(path: Path) = Files.isRegularFile(path, NOFOLLOW_LINKS) && path.toRealPath() == path
    private fun requireLocalDirectory(path: Path) {
        require(Files.isDirectory(path, NOFOLLOW_LINKS) && path.toRealPath() == path) { "Недопустимый каталог $path" }
    }

    fun commit(): String {
        require(request.action in setOf("save","saveas","restore"))
        requireLocalDirectory(directory)
        require(catalogPath.startsWith(root) && localFile(catalogPath))
        val oldCatalog = Files.readString(catalogPath)
        val maps = json.parseToJsonElement(oldCatalog).jsonObject
        MapEdit.checkReferences(request, maps)
        val info = MapCatalog.read(catalogPath.toFile(), id)
        val source = root.resolve(info.archivePath).normalize()
        require(source.parent == directory && source.fileName.toString().endsWith(".zip") && localFile(source)) {
            "Архив должен быть обычным ZIP в maps"
        }
        if (!Files.exists(backups, NOFOLLOW_LINKS)) Files.createDirectory(backups)
        requireLocalDirectory(backups)
        val destination = if (saveAs) {
            val name = requireNotNull(request.target).removeSuffix(".zip")
            require(name.matches(Regex("[a-zA-Z0-9_-]+"))) { "Недопустимое имя архива" }
            require(maps.getValue("maps").jsonArray.none {
                it.jsonObject["archivePath"]?.jsonPrimitive?.content.equals("maps/$name.zip", true)
            }) { "На такой архив уже ссылается карта" }
            directory.resolve("$name.zip").also {
                require(!Files.exists(it, NOFOLLOW_LINKS)) { "Архив уже существует" }
            }
        } else source
        val stage = Files.createTempFile(directory, ".svo-archive-", ".tmp")
        try {
            if (restore) {
                val name = requireNotNull(request.target)
                require(name in MapEdit.backupNames())
                val copy = backups.resolve(name)
                require(copy.parent == backups && localFile(copy) && Files.size(copy) <= limits.maxZipBytes)
                Files.copy(copy, stage, REPLACE_EXISTING)
            } else {
                val lock = json.decodeFromString<LockFile>(Files.readString(root.resolve(LockFile.FILE_NAME)))
                require(!lock.wipe && lock.purpose == EventServerPurpose.MAP_EDIT && request.sessionId != null &&
                    lock.matchBootSpec?.matchId?.toString() == request.sessionId) { "Сессия редактирования сменилась" }
                val loaded = json.decodeFromString<MapInfoResult>(Files.readString(root.resolve("mapinfo.json")))
                require(loaded is MapInfoResult.Success && loaded.mapId == id.id && loaded.archivePath == info.archivePath &&
                    loaded.extractPath == info.extractPath) { "Загружена другая карта" }
                val world = worldPath(info)
                require(world != directory && world != backups && localFile(world.resolve("level.dat")))
                pack(world, stage)
            }
            MapArchive.check(stage.toFile(), full = true, limits = limits)
            if (!restore) MapArchive.check(source.toFile(), full = true, limits = limits)
            require(oldCatalog == Files.readString(catalogPath)) { "Каталог карт изменился" }
            val backup = backup(source)
            if (saveAs) fork(stage, destination, maps, oldCatalog, info)
            else Files.move(stage, destination, REPLACE_EXISTING, ATOMIC_MOVE)
            val affected = if (saveAs) id.id else request.affected.joinToString()
            return "$affected · maps/${destination.fileName} · копия maps/backups/${backup.fileName}"
        } finally { Files.deleteIfExists(stage) }
    }

    private fun backup(source: Path): Path {
        val date = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm-ss-SSS"))
        val stem = source.fileName.toString().removeSuffix(".zip")
        val prefix = "${stem}_$date"
        var target = backups.resolve("$prefix.zip")
        var suffix = 0
        while (Files.exists(target, NOFOLLOW_LINKS)) target = backups.resolve("$prefix-${++suffix}.zip")
        val temp = Files.createTempFile(backups, ".svo-copy-", ".tmp")
        try {
            Files.copy(source, temp, REPLACE_EXISTING)
            require(Files.mismatch(source, temp) == -1L) { "Не удалось проверить резервную копию" }
            Files.move(temp, target)
            return target
        } finally { Files.deleteIfExists(temp) }
    }

    private fun fork(stage: Path, destination: Path, maps: JsonObject, oldCatalog: String, info: MapInfoResult.Success) {
        val link = "maps/${destination.fileName}"
        val entries = maps.getValue("maps").jsonArray.map { row ->
            if (row.jsonObject["id"]?.jsonPrimitive?.content != id.id) row
            else JsonObject(row.jsonObject + ("archivePath" to JsonPrimitive(link)))
        }
        val text = json.encodeToString(JsonObject(maps + ("maps" to JsonArray(entries))))
        val metadata = root.resolve("mapinfo.json")
        val previous = Files.readString(metadata)
        val next = json.encodeToString<MapInfoResult>(info.copy(archivePath = link))
        // Publish the new ZIP before its reference. The old archive always remains available.
        Files.move(stage, destination)
        try {
            require(oldCatalog == Files.readString(catalogPath)) { "Каталог карт изменился" }
            MapEdit.write(metadata, next)
            try {
                MapEdit.write(catalogPath, text)
            } catch (e: Exception) {
                MapEdit.write(metadata, previous)
                throw e
            }
        } catch (e: Exception) {
            Files.deleteIfExists(destination)
            throw e
        }
    }

    private fun pack(world: Path, target: Path) {
        val omitted = setOf(".svo-disposable","session.lock","playerdata","players","advancements","stats")
        var remaining = limits.maxWorldBytes
        var entries = 0
        ZipOutputStream(Files.newOutputStream(target).buffered()).use { zip ->
            zip.setLevel(limits.compressionLevel)
            Files.walkFileTree(world, object : SimpleFileVisitor<Path>() {
                override fun preVisitDirectory(dir: Path, attrs: BasicFileAttributes): FileVisitResult {
                    requireLocalDirectory(dir)
                    if (dir != world && dir.fileName.toString() in omitted) return FileVisitResult.SKIP_SUBTREE
                    return FileVisitResult.CONTINUE
                }
                override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                    require(attrs.isRegularFile && localFile(file)) { "Недопустимый файл $file" }
                    if (file.fileName.toString() in omitted) return FileVisitResult.CONTINUE
                    require(++entries <= limits.maxEntries && attrs.size() <= remaining) { "Превышен лимит мира" }
                    remaining -= attrs.size()
                    val name = world.relativize(file).joinToString("/")
                    zip.putNextEntry(ZipEntry(name))
                    require(Files.copy(file, zip) == attrs.size()) { "Файл изменился при сохранении $name" }
                    zip.closeEntry()
                    require(Files.size(target) <= limits.maxZipBytes) { "Превышен archives.maxZipBytes" }
                    return FileVisitResult.CONTINUE
                }
            })
        }
    }
}
