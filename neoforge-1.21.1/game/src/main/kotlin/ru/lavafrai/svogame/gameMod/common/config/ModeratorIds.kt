package ru.lavafrai.svogame.gameMod.common.config

import com.mojang.logging.LogUtils
import java.nio.file.Files
import java.nio.file.Path
import java.util.UUID

/** Match administration and OP are not sufficient for the all-sides observer view. */
fun loadModeratorIds(path: Path = Path.of("config", "svo-moderators.txt")): Set<UUID> {
    if (Files.notExists(path)) return emptySet()
    return try {
        Files.readAllLines(path).asSequence()
            .map { it.substringBefore('#').trim().removePrefix("\uFEFF") }
            .filter { it.isNotBlank() }
            .map { value -> UUID.fromString(value).also { require(it.toString().equals(value, ignoreCase = true)) } }
            .toSet()
    } catch (error: Exception) {
        LogUtils.getLogger().error("Cannot read {} ({}), /moderate disabled", path, error.javaClass.simpleName)
        emptySet()
    }
}
