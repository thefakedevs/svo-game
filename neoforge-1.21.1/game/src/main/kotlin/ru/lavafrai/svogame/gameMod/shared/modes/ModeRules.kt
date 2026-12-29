package ru.lavafrai.svogame.gameMod.shared.modes

import kotlinx.serialization.json.*
import ru.lavafrai.svogame.shared.models.match.*
import ru.lavafrai.svogame.shared.models.game.status.OngoingGame
import ru.lavafrai.svogame.gameMod.common.config.CtfSettings
import ru.lavafrai.svogame.gameMod.trigger.TriggerRules

internal fun seconds(id: String, name: String, default: Int, min: Int = 1) =
    RuleDescriptor(id, RuleType.DURATION, JsonPrimitive(default), name, min.toDouble(), 86400.0,
        suggestions = listOf("1m","5m","30m","1h"))

internal fun integer(id: String, name: String, default: Int, min: Int = 1, max: Int = 86400) =
    RuleDescriptor(id, RuleType.INTEGER, JsonPrimitive(default), name, min.toDouble(), max.toDouble())

internal fun TriggerRules.schema() = listOf(
    seconds("preparationSeconds", "Подготовка", preparationSeconds, 0),
    seconds("timeoutSeconds", "Продолжительность боя", timeoutSeconds),
    integer("scoreLimit", "Очки для победы", scoreLimit, 1, 1_000_000).copy(suggestions = listOf("100","200","400","600")),
    seconds("pointSeconds", "Интервал начисления очков", pointSeconds),
    seconds("payoutSeconds", "Интервал выплат", payoutSeconds),
    seconds("timerSeconds", "Показ таймера", timerSeconds),
    seconds("warningSeconds", "Предупреждение до конца", warningSeconds, 0),
    integer("checkpointTicks", "Интервал сохранения в тиках", checkpointTicks),
    integer("hudIntervalTicks", "Обновление панели в тиках", hudIntervalTicks, 1, 1200),
)

internal fun CtfSettings.schema() = listOf(
    RuleDescriptor("flagStandSupply", RuleType.ENUM, JsonPrimitive(flagStandSupply.name), "Выдача подставки",
        options = listOf(RuleOption("PUBLIC", "В общих матчах"), RuleOption("ALWAYS", "Во всех матчах"),
            RuleOption("MANUAL", "Вручную")), description = "Первому защитнику с местом в инвентаре во время подготовки"),
    RuleDescriptor("attackRespawnMaxDistance", RuleType.DECIMAL, JsonPrimitive(attackRespawnMaxDistance),
        "Допуск от зоны атаки, блоки", 0.0, 65536.0),
    seconds("preparationSeconds", "Подготовка", preparationSeconds, 0),
    seconds("timeoutSeconds", "Продолжительность боя", timeoutSeconds),
    seconds("flagPickupSeconds", "Подбор флага в овертайме", flagPickupSeconds),
    seconds("outOfBoundsSeconds", "Возврат за границу", Math.toIntExact(outOfBoundsSeconds)),
    RuleDescriptor("flagCaptureRadius", RuleType.DECIMAL, JsonPrimitive(flagCaptureRadius), "Радиус захвата флага", 0.01, 1024.0),
    seconds("timerSeconds", "Показ таймера", timerSeconds),
    seconds("warningSeconds", "Предупреждение до конца", warningSeconds, 0),
    integer("timerUpdateMs", "Обновление таймера, мс", timerUpdateMs),
    integer("overtimeUpdateMs", "Обновление овертайма, мс", overtimeUpdateMs),
    seconds("titleSeconds", "Показ уведомлений", titleSeconds),
    integer("checkIntervalTicks", "Интервал проверки команд", checkIntervalTicks),
    integer("loginDelayTicks", "Задержка при входе", loginDelayTicks, 0),
    integer("phaseDelayMs", "Задержка фазы", phaseDelayMs, 0),
)

internal fun TriggerRules.forMatch(spec: MatchBootSpec?): TriggerRules {
    val effective = schema().resolveRules(spec?.ruleOverrides() ?: JsonObject(emptyMap()))
    return Json.decodeFromJsonElement(TriggerRules.serializer(), effective).also { it.validate() }
}

internal fun CtfSettings.forMatch(spec: MatchBootSpec?): CtfSettings {
    val effective = schema().resolveRules(spec?.ruleOverrides() ?: JsonObject(emptyMap()))
    return Json.decodeFromJsonElement(CtfSettings.serializer(), effective)
}

internal fun CtfSettings.values() = schema().resolveRules(JsonObject(emptyMap()))

/** One immutable payload is reused by every tick and across roster copies. */
private val legacyCtfSettings = CtfSettings()
@Volatile private var decodedCtfSettings: Pair<JsonElement, CtfSettings>? = null

internal val OngoingGame.ctfRules: CtfSettings
    get() {
        check(modeId == GameModeIds.CTF)
        val rules = matchBootSpec?.modePayload?.get("rules") ?: return legacyCtfSettings
        decodedCtfSettings?.let { if (it.first === rules) return it.second }
        val value = Json.decodeFromJsonElement(CtfSettings.serializer(), rules)
        decodedCtfSettings = rules to value
        return value
    }
