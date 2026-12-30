package ru.lavafrai.svogame.velocity.match

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*
import ru.lavafrai.svogame.shared.models.configs.SvoVelocityConfig
import ru.lavafrai.svogame.shared.models.match.*
import kotlinx.serialization.Transient
import ru.lavafrai.svogame.shared.pictures.PresetPicture
import ru.lavafrai.svogame.shared.pictures.PictureWire
import java.nio.file.*
import java.nio.file.LinkOption.NOFOLLOW_LINKS

@Serializable
data class HoverClip(val file: String, val durationMs: Int = 1400, val reverse: Boolean = false)

@Serializable
data class Preset(
    val name: String,
    val map: String,
    val mode: String,
    val teams: Int,
    val rules: JsonObject = JsonObject(emptyMap()),
    val image: String? = null,
    val hover: HoverClip? = null,
    @Transient val picture: PresetPicture? = null,
    @Transient val clip: PresetPicture? = null,
) {
    fun option(id: String) = VoteOption(id, name, mode, map, teams, rules, picture?.hash(),
        clip?.let { HoverImage(it.hash(), checkNotNull(hover).durationMs, hover.reverse) })

    fun withVisuals(other: Preset?) = copy(image = other?.image, picture = other?.picture,
        hover = other?.hover, clip = other?.clip)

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

    private fun attach(id: String, preset: Preset, loaded: MutableMap<String, PresetPicture>): Preset {
        require(preset.hover == null || preset.image != null && preset.hover.durationMs in 200..5000) {
            "$id.json: для hover нужны image и durationMs от 200 до 5000"
        }
        val file = preset.image ?: return preset.withVisuals(null)
        require(PictureWire.validId(id)) { "Слишком длинный ID пресета с картинкой: $id" }
        fun load(name: String, motion: Boolean): PresetPicture {
            val key = (if (motion) "clip:" else "image:") + name
            return loaded.getOrPut(key) {
                val previous = entries.values.firstNotNullOfOrNull { old ->
                    if (motion) old.clip.takeIf { old.hover?.file == name }
                    else old.picture.takeIf { old.image == name }
                }
                runCatching { PresetPicture.load(directory.resolve("images"), name, motion, previous) }
                    .getOrElse { error("$id.json: проверьте presets/images/$name (${it.message})") }
            }
        }
        return preset.copy(picture = load(file, false), clip = preset.hover?.let { load(it.file, true) })
    }

    /** Redis stores the preset reference, never pixels. Don't apply another map's picture after recovery. */
    fun restore(draft: Draft?): Draft? {
        val current = entries[draft?.source ?: return draft] ?: return draft
        fun restore(value: Preset) = if (current.map == value.map && current.mode == value.mode)
            value.withVisuals(current) else value.withVisuals(null)
        return draft.copy(preset = restore(draft.preset), initial = restore(draft.initial))
    }

    /** At startup a missing optional asset must not block a match. Reload stays strictly atomic. */
    fun read(config: SvoVelocityConfig, startupWarning: ((String) -> Unit)? = null): Map<String, Preset> {
        Files.createDirectories(directory)
        val loaded = mutableMapOf<String, PresetPicture>()
        val rows = Files.newDirectoryStream(directory, "*.json").use { files ->
            files.associate { file ->
                val id = file.fileName.toString().removeSuffix(".json")
                require(path(id) == file && Files.isRegularFile(file, NOFOLLOW_LINKS))
                val preset = runCatching { format.decodeFromString<Preset>(Files.readString(file)) }
                    .getOrElse { error("$id.json: ${it.message}") }
                require(preset.name.isNotBlank() && preset.map.isNotBlank() && preset.mode.isNotBlank() && preset.teams > 0) {
                    "Проверьте поля $id.json"
                }
                val candidate = try {
                    attach(id, preset, loaded)
                } catch (e: Exception) {
                    if (startupWarning == null) throw e
                    startupWarning(e.message ?: "Не удалось открыть изображение $id")
                    val still = runCatching { attach(id, preset.copy(hover = null), loaded).picture }.getOrNull()
                    preset.copy(picture = still, clip = null)
                }
                id to candidate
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
        val installed = attach(id, preset, mutableMapOf())
        val tmp = Files.createTempFile(directory, ".save-", ".tmp")
        try {
            Files.writeString(tmp, format.encodeToString(Preset.serializer(), preset))
            if (overwrite) Files.move(tmp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            else Files.move(tmp, target)
            entries = (entries + (id to installed)).toSortedMap()
        } finally { Files.deleteIfExists(tmp) }
    }

    fun delete(id: String, config: SvoVelocityConfig) {
        require(id in entries && id !in config.voting.presets) { "Проверьте ID и ссылки в voting.presets" }
        Files.delete(path(id))
        entries = entries - id
    }
}
