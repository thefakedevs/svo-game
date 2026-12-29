package ru.lavafrai.svogame.velocity.match

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*
import ru.lavafrai.svogame.shared.models.configs.SvoVelocityConfig
import ru.lavafrai.svogame.shared.models.match.*
import java.nio.file.*
import java.nio.file.LinkOption.NOFOLLOW_LINKS

@Serializable
data class Preset(
    val name: String,
    val map: String,
    val mode: String,
    val teams: Int,
    val rules: JsonObject = JsonObject(emptyMap()),
) {
    fun option(id: String) = VoteOption(id, name, mode, map, teams, rules)

    fun descriptor(catalog: EventServerCapabilities): GameModeDescriptor {
        require(catalog.runtimeEnabled) { "Игровой сервер пока не опубликовал режимы" }
        val descriptor = requireNotNull(catalog.installedModes.singleOrNull { it.id.value == mode }) {
            "Режим $mode недоступен"
        }
        require(catalog.availableMaps.any { it.id == map }) { "Карта $map недоступна" }
        if (mode != GameModeIds.EXTRACTION.value) {
            val compatible = catalog.maps.singleOrNull { it.id == map }?.modes?.get(mode)
            require(compatible != null && teams in compatible) { "$map не поддерживает $mode на $teams сторон" }
            require(teams in 1..descriptor.teams.count { it.matchmaking }) { "Неизвестный состав команд $mode" }
        }
        return descriptor
    }

    fun effective(catalog: EventServerCapabilities): Preset {
        val schema = descriptor(catalog).rules
        val values = schema.resolveRules(rules)
        if (mode == "trigger" && "pointSeconds" in values)
            require(values.getValue("pointSeconds").jsonPrimitive.int <= values.getValue("timeoutSeconds").jsonPrimitive.int) {
                "Интервал очков превышает время боя"
            }
        return copy(rules = values)
    }

    fun sides(catalog: EventServerCapabilities): List<String> =
        descriptor(catalog).teams.filter { it.matchmaking }.take(teams).map { it.id }
}

/** Files are local to Velocity. Reload builds a whole candidate before exposing it. */
class PresetStore(private val directory: Path = Path.of("presets")) {
    private val format = Json { prettyPrint = true; encodeDefaults = true }
    @Volatile var entries: Map<String, Preset> = emptyMap()
        private set

    private fun path(id: String): Path {
        require(id.matches(Regex("[a-zA-Z0-9_-]+"))) { "Недопустимый ID пресета: $id" }
        return directory.resolve("$id.json")
    }

    fun read(config: SvoVelocityConfig): Map<String, Preset> {
        Files.createDirectories(directory)
        val rows = Files.newDirectoryStream(directory, "*.json").use { files ->
            files.associate { file ->
                val id = file.fileName.toString().removeSuffix(".json")
                require(path(id) == file && Files.isRegularFile(file, NOFOLLOW_LINKS))
                val preset = runCatching { format.decodeFromString<Preset>(Files.readString(file)) }
                    .getOrElse { error("$id.json: ${it.message}") }
                require(preset.name.isNotBlank() && preset.map.isNotBlank() && preset.mode.isNotBlank() && preset.teams > 0) {
                    "Проверьте поля $id.json"
                }
                id to preset
            }
        }.toSortedMap()
        config.voting.presets.forEach { id ->
            val selected = requireNotNull(rows[id]) { "В voting.presets отсутствует файл $id.json" }
            require(selected.mode != "extraction") { "Extraction запускается вручную: $id" }
        }
        return rows
    }

    fun install(next: Map<String,Preset>) { entries = next }

    fun save(id: String, preset: Preset, overwrite: Boolean) {
        val target = path(id)
        require(overwrite == (id in entries) && overwrite == Files.exists(target, NOFOLLOW_LINKS)) {
            if (overwrite) "Нет пресета $id" else "Пресет $id уже существует"
        }
        val tmp = Files.createTempFile(directory, ".save-", ".tmp")
        try {
            Files.writeString(tmp, format.encodeToString(Preset.serializer(), preset))
            if (overwrite) Files.move(tmp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            else Files.move(tmp, target)
            entries = (entries + (id to preset)).toSortedMap()
        } finally { Files.deleteIfExists(tmp) }
    }

    fun delete(id: String, config: SvoVelocityConfig) {
        require(id in entries && id !in config.voting.presets) { "Проверьте ID и ссылки в voting.presets" }
        Files.delete(path(id))
        entries = entries - id
    }
}
