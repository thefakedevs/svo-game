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
    fun check(file: File, full: Boolean = false) = process(file, null, full)
    fun unpack(file: File, destination: Path) = process(file, destination, true)

    private fun process(file: File, destination: Path?, full: Boolean) {
        require(file.isFile) { "Архив карты не найден: ${file.name}" }
        ZipFile(file).use { archive ->
            val files = archive.entries().asSequence().filterNot { it.isDirectory }.toList()
            val level = files.singleOrNull { it.name.matches(Regex("([^/]+/)?level[.]dat")) && it.size > 0 }
            requireNotNull(level) { "В архиве нужен один непустой level.dat" }
            archive.getInputStream(level).use { input ->
                GZIPInputStream(input).use { nbt ->
                    require(nbt.read() == 10) { "Некорректный заголовок level.dat" }
                    if (full) nbt.transferTo(OutputStream.nullOutputStream())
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
                        check(input.copyTo(sink) == entry.size && input.checksum.value == entry.crc) {
                            "Повреждён файл $path"
                        }
                    }
                }
            }
        }
    }
}
