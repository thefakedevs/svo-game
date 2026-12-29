package ru.lavafrai.svogame.shared.models

import java.io.File
import java.io.OutputStream
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption.*
import java.util.zip.CRC32
import java.util.zip.CheckedInputStream
import java.util.zip.GZIPInputStream
import java.util.zip.ZipFile

/** Inspect the directory and level header before requesting a restart.
 * A full verification (or installation) additionally reads and checks every entry. */
object MapArchive {
    fun check(file: File, full: Boolean = false, limits: ArchiveSettings = ArchiveSettings()) = process(file, null, full, limits)
    fun unpack(file: File, destination: Path, limits: ArchiveSettings = ArchiveSettings()) = process(file, destination, true, limits)

    private fun process(file: File, destination: Path?, full: Boolean, limits: ArchiveSettings) {
        require(file.isFile) { "Архив карты не найден: ${file.name}" }
        require(file.length() <= limits.maxZipBytes) { "Превышен archives.maxZipBytes" }
        ZipFile(file).use { archive ->
            require(archive.size() <= limits.maxEntries) { "Превышен archives.maxEntries" }
            val files = archive.entries().asSequence().filterNot { it.isDirectory }.toList()
            var remaining = limits.maxWorldBytes
            for (entry in files) {
                require(entry.size in 0..remaining) { "Превышен archives.maxWorldBytes" }
                remaining -= entry.size
            }
            val level = files.singleOrNull { it.name.matches(Regex("([^/]+/)?level[.]dat")) && it.size > 0 }
            requireNotNull(level) { "В архиве нужен один непустой level.dat" }
            archive.getInputStream(level).use { input ->
                GZIPInputStream(input).use { nbt ->
                    require(nbt.read() == 10) { "Некорректный заголовок level.dat" }
                    if (full) nbt.copyLimited(OutputStream.nullOutputStream(), limits.maxLevelBytes - 1)
                }
            }
            val prefix = level.name.removeSuffix("level.dat")
            val normalized = HashSet<Path>()
            for (entry in files) {
                require(entry.name.startsWith(prefix) && '\\' !in entry.name &&
                    ':' !in entry.name && entry.name.split('/').none { it == ".." || it == "." || it.isEmpty() }) {
                    "Unexpected archive entry ${entry.name}"
                }
                val path = Path.of(entry.name.removePrefix(prefix))
                require(!path.isAbsolute && normalized.add(path)) { "Duplicate or absolute entry $path" }
                require(path.toString() != ".svo-disposable") { "Запрещён служебный маркер" }
                if (!full) continue
                val output = if (destination == null || path.toString() == "session.lock") OutputStream.nullOutputStream()
                else {
                    val target = destination.resolve(path).normalize()
                    require(target.startsWith(destination))
                    Files.createDirectories(target.parent)
                    Files.newOutputStream(target, CREATE_NEW, WRITE)
                }
                output.use { sink ->
                    CheckedInputStream(archive.getInputStream(entry), CRC32()).use { input ->
                        check(input.copyLimited(sink, entry.size) == entry.size && input.checksum.value == entry.crc) {
                            "Повреждён файл $path"
                        }
                    }
                }
            }
        }
    }
}

private fun java.io.InputStream.copyLimited(output: OutputStream, limit: Long): Long {
    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
    var total = 0L
    while (true) {
        val length = read(buffer)
        if (length == -1) return total
        require(length <= limit - total) { "Превышен допустимый размер данных" }
        total += length
        output.write(buffer, 0, length)
    }
}
