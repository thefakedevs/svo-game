package ru.lavafrai.svogame.shared.models.match

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

@Serializable
enum class RuleType { BOOLEAN, INTEGER, DECIMAL, DURATION, ENUM, STRING }

@Serializable
data class RuleOption(val id: String, val name: String = id, val description: String = "")

/** Durations use whole seconds on the wire. No game classes are needed by Velocity. */
@Serializable
data class RuleDescriptor(
    val id: String,
    val type: RuleType,
    val default: JsonPrimitive,
    val name: String = id,
    val min: Double? = null,
    val max: Double? = null,
    val options: List<RuleOption> = emptyList(),
    val suggestions: List<String> = emptyList(),
    val description: String = "",
) {
    init {
        require(id.matches(Regex("[a-zA-Z][a-zA-Z0-9_]*"))) { "Некорректный ID правила $id" }
        require(min?.isFinite() != false && max?.isFinite() != false && (min == null || max == null || min <= max)) { "Границы $id" }
        require((type == RuleType.ENUM) == options.isNotEmpty()) { "Варианты $id" }
        require(options.all { it.id.matches(Regex("[a-zA-Z0-9_.-]+")) && !it.id.equals("reset", true) })
        require(options.distinctBy { it.id.lowercase() }.size == options.size)
        checkValue(default)
        suggestions.forEach { parse(it) }
    }

    private fun invalid(): Nothing = throw IllegalArgumentException("$id: ожидается $type" +
        (min?.let { ", от $it" } ?: "") + (max?.let { ", до $it" } ?: "") +
        (if (options.isEmpty()) "" else options.joinToString(", ", " (", ")") { it.id }))

    fun parse(text: String): JsonPrimitive = checkValue(when (type) {
        RuleType.BOOLEAN -> JsonPrimitive(text.lowercase().toBooleanStrictOrNull() ?: invalid())
        RuleType.INTEGER -> JsonPrimitive(text.toIntOrNull() ?: invalid())
        RuleType.DECIMAL -> JsonPrimitive(text.toDoubleOrNull()?.takeIf(Double::isFinite) ?: invalid())
        RuleType.DURATION -> {
            val value = text.toLongOrNull() ?: run {
                val duration = Duration.parseOrNull(text) ?: invalid()
                if (!duration.isFinite() || duration != duration.inWholeSeconds.seconds) invalid()
                duration.inWholeSeconds
            }
            JsonPrimitive(value)
        }
        RuleType.ENUM, RuleType.STRING -> JsonPrimitive(text)
    })

    fun checkValue(value: JsonElement): JsonPrimitive {
        val v = value as? JsonPrimitive ?: invalid()
        if (v is JsonNull) invalid()
        if (v.isString && type == RuleType.DURATION) return parse(v.content)
        if (v.isString != (type == RuleType.STRING || type == RuleType.ENUM)) invalid()
        val number = when (type) {
            RuleType.INTEGER, RuleType.DURATION -> v.intOrNull?.toDouble() ?: invalid()
            RuleType.DECIMAL -> v.doubleOrNull?.takeIf(Double::isFinite) ?: invalid()
            RuleType.BOOLEAN -> { if (v.booleanOrNull == null) invalid(); return v }
            RuleType.ENUM -> return JsonPrimitive(options.singleOrNull { it.id.equals(v.content, true) }?.id ?: invalid())
            RuleType.STRING -> v.content.length.toDouble()
        }
        if ((min != null && number < min) || (max != null && number > max)) invalid()
        return v
    }

    fun completions(): List<String> = (when (type) {
        RuleType.BOOLEAN -> listOf("true", "false")
        RuleType.ENUM -> options.map { it.id }
        else -> suggestions
    } + default.content + "reset").distinct()
}

fun List<RuleDescriptor>.resolveRules(overrides: JsonObject): JsonObject {
    val index = associateBy { it.id }
    require(index.size == size) { "Повторяются ключи правил" }
    val unknown = overrides.keys - index.keys
    require(unknown.isEmpty()) { "Неизвестные правила: $unknown" }
    return JsonObject(associate { it.id to it.checkValue(overrides[it.id] ?: it.default) })
}

fun MatchBootSpec.ruleOverrides(): JsonObject = modePayload["rules"]?.jsonObject ?: JsonObject(emptyMap())
fun MatchBootSpec.isPublic(): Boolean = modePayload["public"]?.jsonPrimitive?.booleanOrNull == true

@Serializable
data class MapCapability(
    val id: String,
    val archivePath: String,
    val modes: Map<String, List<Int>>,
    val sharedIds: List<String> = emptyList(),
)

@Serializable
data class TeamDescriptor(val id: String, val name: String, val matchmaking: Boolean = true)
