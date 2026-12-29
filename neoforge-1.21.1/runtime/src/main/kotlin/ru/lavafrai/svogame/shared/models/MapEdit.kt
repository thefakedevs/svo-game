package ru.lavafrai.svogame.shared.models

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.*
import ru.lavafrai.svogame.shared.models.requests.EditStopRequest
import ru.lavafrai.svogame.shared.models.responses.EditStopResponse
import java.nio.file.*
import java.nio.file.LinkOption.NOFOLLOW_LINKS

@Serializable
data class ArchiveSettings(
    val maxZipBytes: Long = 32L * 1024 * 1024 * 1024,
    val maxWorldBytes: Long = 128L * 1024 * 1024 * 1024,
    val maxLevelBytes: Long = 64L * 1024 * 1024,
    val maxEntries: Int = 1_000_000,
    val compressionLevel: Int = 6,
    val stopTimeoutSeconds: Int = 60,
) {
    init {
        require(maxZipBytes > 0 && maxWorldBytes > 0 && maxLevelBytes > 0 && maxEntries > 0 &&
            compressionLevel in 0..9 && stopTimeoutSeconds > 0) { "Проверьте параметры archives" }
    }
}

/** Local, one-shot handoff to the parent process. It owns the world after the JVM has exited. */
object MapEdit {
    const val JOB = "svo-edit.pending.json"
    const val RESULT = "svo-edit.result.json"
    val json = Json { encodeDefaults = true; ignoreUnknownKeys = true; prettyPrint = true }

    fun write(path: Path, text: String) {
        val temp = Files.createTempFile(path.toAbsolutePath().parent, ".svo-edit-", ".tmp")
        try {
            Files.writeString(temp, text)
            Files.move(temp, path, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } finally { Files.deleteIfExists(temp) }
    }

    fun stage(request: EditStopRequest) {
        require(request.action in setOf("save","saveas","restore"))
        require(!Files.exists(Path.of(JOB), NOFOLLOW_LINKS)) { "Сохранение уже выполняется" }
        require(!Files.exists(Path.of(RESULT), NOFOLLOW_LINKS)) { "Сначала подтвердите предыдущую операцию" }
        write(Path.of(JOB), json.encodeToString(request))
    }

    fun result(): EditStopResponse? = Path.of(RESULT).takeIf { Files.isRegularFile(it, NOFOLLOW_LINKS) }?.let {
        json.decodeFromString<EditStopResponse>(Files.readString(it))
    }

    fun backupNames(): List<String> {
        val path = Path.of("maps", "backups")
        if (!Files.isDirectory(path.parent, NOFOLLOW_LINKS) || !Files.isDirectory(path, NOFOLLOW_LINKS)) return emptyList()
        return Files.newDirectoryStream(path, "*.zip").use { dir ->
            dir.filter { Files.isRegularFile(it, NOFOLLOW_LINKS) }.map { it.fileName.toString() }.sortedDescending()
        }
    }

    fun checkReferences(request: EditStopRequest, maps: JsonObject) {
        val affected = maps.getValue("maps").jsonArray.map { it.jsonObject }
            .filter { it["archivePath"]?.jsonPrimitive?.content == request.archivePath }
            .map { it.getValue("id").jsonPrimitive.content }.sorted()
        require(request.map in affected && affected == request.affected) {
            "Изменились ссылки на архив. Проверьте $affected и повторите команду"
        }
    }
}
