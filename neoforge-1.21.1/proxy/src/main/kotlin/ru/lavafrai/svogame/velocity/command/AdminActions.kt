package ru.lavafrai.svogame.velocity.command

import com.velocitypowered.api.command.CommandSource
import com.velocitypowered.api.proxy.Player
import kotlinx.serialization.json.*
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.event.ClickEvent
import net.kyori.adventure.text.format.NamedTextColor.*
import ru.lavafrai.svogame.shared.models.*
import ru.lavafrai.svogame.shared.models.match.*
import ru.lavafrai.svogame.shared.models.match.ServerPhase.*
import ru.lavafrai.svogame.velocity.match.*
import ru.lavafrai.svogame.velocity.sideOrObserver
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

internal class Confirmations {
    private val pending = mutableMapOf<String, Pair<String, Long>>()
    fun confirm(source: CommandSource, operation: String, yes: Boolean, seconds: Int): Boolean {
        val admin = (source as? Player)?.uniqueId?.toString() ?: "console"
        val now = System.currentTimeMillis()
        pending.entries.removeIf { it.value.second < now }
        if (!yes) {
            pending[admin] = operation to (now + seconds * 1000L)
            return false
        }
        check(pending.remove(admin)?.first == operation) { "Подтверждение устарело. Повторите исходную команду" }
        return true
    }
}

internal class AdminActions(
    private val c: MatchCoordinator,
    private val source: CommandSource,
    private val menu: AdminMenu,
    private val confirmations: Confirmations,
) {
    private fun say(text: String) = source.sendMessage(Component.text(text, GRAY))
    private fun title(text: String) = source.sendMessage(Component.text(text, GOLD))
    private fun buttons(vararg commands: String) {
        var line = Component.empty()
        for (command in commands) {
            val value = command.trim()
            val click = if (command.endsWith(" ")) ClickEvent.suggestCommand("/svo $command")
                else ClickEvent.runCommand("/svo $command")
            line = line.append(Component.text("[$value]  ", AQUA).clickEvent(click))
        }
        source.sendMessage(line)
    }

    private fun confirm(args: List<String>, details: String): Boolean {
        val yes = args.last() == "confirm" && args.size > when (args.first()) {
            "map" -> 4
            "preset" -> 3
            else -> 2
        }
        val command = (if (yes) args.dropLast(1) else args).joinToString(" ")
        val seconds = c.config.tuning.confirmationSeconds
        if (confirmations.confirm(source, "$command|$details", yes, seconds)) return true
        title(details)
        say("Подтверждение действует $seconds с")
        buttons("$command confirm")
        return false
    }

    private fun player(name: String): PlayerId =
        requireNotNull((menu.online.keys + c.flow.ready + c.flow.draft?.roster?.participants().orEmpty())
            .firstOrNull { menu.name(it).equals(name, true) }) { "Игрок $name не найден" }

    private fun names(players: Collection<PlayerId>) =
        players.joinToString(", ", transform = menu::name).ifBlank { "—" }

    private fun roster(roster: MatchRoster? = c.flow.draft?.roster) {
        if (roster == null) { say("Готовы  ${names(c.flow.ready)}"); return }
        val draft = checkNotNull(c.flow.draft)
        val extraction = draft.preset.mode == "extraction"
        val labels = c.plugin.squads.rows.associate { it.squad.id to it.squad.name }
        menu.rosterLines(roster, draft.pins, if (extraction) emptyMap() else c.membership, labels,
            showUnassigned = c.flow.phase == DRAFT && !extraction).forEach { source.sendMessage(it) }
    }

    private fun status(sub: String?) = with(c) {
        when (sub) {
            "players" -> roster()
            "backend" -> say("Сквады онлайн  ${menu.squads.size} · ${plugin.squads.lastError ?: "ошибок нет"}")
            "debug" -> {
                say("${flow.phase} · ID ${flow.matchId ?: "—"} · сверка ${snapshot().synced} · режим ${snapshot().internalPhase ?: "—"}")
                say("Карты ${catalog.maps.size} · пресеты ${presets.entries.size} · ожидание ${flow.waiting.size}")
                say("Последняя ошибка  ${lastError ?: "—"}")
            }
            else -> {
                val now = System.currentTimeMillis()
                title("SVO   ${flow.phase}   ${snapshot().internalPhase.orEmpty()}")
                say("Набор ${if (flow.enabled(now)) "открыт" else "закрыт"} · готовы ${flow.ready.size}/${flow.minimum}")
                flow.ballot?.let { say("Голосование  ${it.votes.size} голосов · до конца ${(it.until-now).coerceAtLeast(0)} мс") }
                flow.draft?.let {
                    say("${it.preset.name} · ${it.preset.mode} · ${it.preset.map} · ${it.roster.participants().size} участников")
                    say("Доступ  ${if (it.public) "общий" else "только через администратора"}")
                    it.autoStartMs?.let { deadline -> say("До запуска  ${(deadline-now).coerceAtLeast(0)} мс") }
                }
                flow.result?.let { result ->
                    val winner = draft.roster.sides.find { it.id == result.winnerId }?.displayName
                    val outcome = if (result.reason == "cancelled") "отмена" else winner ?: "ничья"
                    say("Итог  $outcome  ${result.scores.entries.joinToString { "${it.key} ${it.value}" }}")
                }
                editor.current?.let { say("Редактор  ${it.map} · ${it.pending?.action ?: if (it.loading) "загрузка" else "готов"}") }
                buttons("help", "status players", "status debug")
                when (flow.phase) {
                    LOBBY -> buttons("ready list", "preset list", "setup ", "edit start ")
                    VOTING -> buttons("vote results", "vote select ")
                    DRAFT -> buttons("setup", "team list", "team add ", "start ")
                    IN_GAME -> buttons("match rules", "team list", "team add ")
                    EDITING -> buttons("edit status", "edit saveas ")
                    else -> Unit
                }
            }
        }
    }

    private fun rules(mode: String, overrides: JsonObject? = null) = with(c) {
        val descriptor = catalog.installedModes.single { it.id.value == mode }
        title("Правила $mode")
        if (descriptor.rules.isEmpty()) say("Режим не объявил настраиваемых правил")
        for (rule in descriptor.rules) {
            val current = overrides?.get(rule.id) ?: rule.default
            say("${rule.name} [${rule.id}]  $current · ${rule.type} · по умолчанию ${rule.default}" +
                (rule.min?.let { " · от $it" } ?: "") + (rule.max?.let { " до $it" } ?: "") +
                rule.options.joinToString("") { "  ${it.id}" })
            if (rule.description.isNotBlank()) say(rule.description)
        }
    }

    private fun describe(value: Preset) {
        title("${value.name}  ·  ${value.map} / ${value.mode}  ·  ${value.teams} сторон")
        value.image?.let { say("Изображение · $it") }
        value.hover?.let { say("При наведении · ${it.file} · ${it.durationMs} мс" + if (it.reverse) " · обратно" else "") }
        rules(value.mode, value.effective(c.catalog).rules)
    }

    suspend fun execute(args: List<String>) = with(c) {
        val action = args.getOrNull(1)
        val arg = args.getOrNull(2)
        val now = System.currentTimeMillis()
        when (args.first()) {
            "help" -> {
                title("Команды для ${flow.phase} · /svo")
                menu.help().groupBy { it.substringBefore(' ') }.forEach { (key, commands) ->
                    val options = commands.map { it.substringAfter(' ', "") }.filter(String::isNotBlank)
                    source.sendMessage(Component.text("/svo $key  ", AQUA)
                        .clickEvent(ClickEvent.suggestCommand("/svo $key "))
                        .append(Component.text(options.joinToString("  |  "), GRAY)))
                }
            }
            "status" -> status(action)
            "reload" -> {
                reload(action ?: "all")
                say("Настройки обновлены. Текущее голосование и правила запущенного матча сохранены")
            }
            "balance" -> {
                if (action == "shuffle") flow.shuffleOverride = if (arg == "reset") null else arg!!.toBooleanStrict()
                val setting = if (flow.shuffleOverride == null) "из конфига" else "временно"
                say("Перемешивание при следующем распределении  ${flow.shuffle} ($setting)")
                say("Резерв при отключении  ${config.balance.reconnectGraceSeconds} с")
                if (flow.phase == IN_GAME && flow.allowLateJoin) {
                    val balance = flow.balance(now)
                    say("С учётом резерва  ${balance.sizes.entries.joinToString { "${it.key} ${it.value}" }}")
                    say("Для входа  ${if (draft.public) balance.allowed.joinToString() else "матч закрыт"}")
                }
            }
            "schedule" -> {
                if (action == "reload") reload("schedule")
                val s = config.schedule
                say("${s.open} – ${s.close} · ${s.timezone} · расписание ${if (s.enabled) "включено" else "отключено"}")
            }
            "public" -> {
                when (action) {
                    "open" -> flow.manualOpen = true
                    "close" -> flow.manualOpen = false
                    "reset" -> flow.manualOpen = null
                    "minimum" -> flow.minimumOverride = arg!!.toInt().also { require(it > 0) { "Укажите положительный порог" } }
                }
                tick()
                say("Набор ${if (flow.enabled(now)) "открыт" else "закрыт"} · ${if (flow.manualOpen == null) "расписание" else "вручную"} · порог ${flow.minimum}")
            }
            "ready" -> {
                when (action) {
                    "add", "remove" -> flow.setReady(player(arg!!), action == "add", now)
                    "clear" -> flow.ready.toList().forEach { flow.setReady(it, false, now) }
                }
                say("Готовы ${flow.ready.size}/${flow.minimum}   ${names(flow.ready)}")
            }
            "vote" -> {
                when (action) {
                    "start" -> flow.openVote(now, presets.entries, catalog, true)
                    "stop", "select" -> flow.closeVote(now, catalog, arg)
                    "cancel" -> flow.clear()
                    "restart" -> {
                        val old = checkNotNull(flow.ballot)
                        flow.ballot = old.copy(id = java.util.UUID.randomUUID().toString(),
                            until = now + config.voting.durationSeconds * 1000L, votes = emptyMap())
                    }
                    "extend" -> {
                        val d = Duration.parse(arg!!)
                        require(d.isFinite() && d.isPositive() && d == d.inWholeSeconds.seconds) { "Укажите время в целых секундах" }
                        val old = checkNotNull(flow.ballot)
                        flow.ballot = old.copy(until = Math.addExact(old.until, d.inWholeMilliseconds))
                    }
                }
                val vote = flow.ballot
                if (vote != null) vote.options.forEach { (key, p) ->
                    say("$key · ${p.name} · ${vote.votes.values.count { it == key }}")
                } else status(null)
            }
            "setup" -> setupAction(args)
            "start" -> { launchMatch(); say("Запуск ${flow.matchId}") }
            "cancel" -> { cancel(); status(null) }
            "team" -> team(args)
            "squad" -> squad(args)
            "mm" -> {
                if (action == "preview") roster(distribution(action).roster)
                else { distribute(action ?: "default"); roster() }
            }
            "match" -> when (action) {
                "rematch" -> {
                    rematch(menu.online.keys)
                    status(null)
                }
                "players" -> roster()
                "rules" -> rules(draft.preset.mode, draft.preset.rules)
                "public" -> { setAccess(arg!!.toBooleanStrict()); status(null) }
                "finish", "skipprep" -> { control(action, arg); status(null) }
                else -> status(null)
            }
            "preset" -> presetAction(args)
            "edit", "map" -> maps(args)
            "modes" -> when (action) {
                "rules" -> rules(arg!!)
                "info" -> {
                    val d = catalog.installedModes.single { it.id.value == arg }
                    say("${d.displayName} · команды ${d.teams.joinToString { it.id }} · действия ${d.actions.joinToString()}")
                    say("Поздний вход  ${d.lateJoin}")
                }
                else -> say(catalog.installedModes.joinToString { "${it.id.value} (${it.displayName})" })
            }
            else -> error("Нет такой команды")
        }
        Unit
    }

    private fun setupAction(args: List<String>) = with(c) {
        val key = args.getOrNull(1)
        val arg = args.getOrNull(2)
        fun select(mode: String, map: String, count: String? = null) {
            val teams = if (mode == "extraction") 1 else count?.toInt()
                ?: catalog.map(map).modes[mode]?.maxOrNull() ?: error("$mode недоступен на $map. Укажите совместимую карту")
            setup(Preset("$map · $mode", map, mode, teams))
        }
        if (key != null && arg == null && key in presets.entries &&
            (flow.phase == LOBBY || key !in setOf("rule", "rules", "reset"))) {
            setup(presets.entries.getValue(key), key)
            status(null)
            return@with
        }
        when (key) {
            null -> describe(draft.preset)
            "mode" -> select(arg!!, args.getOrNull(3) ?: draft.preset.map)
            "public" -> replaceDraft(draft.copy(public = arg!!.toBooleanStrict()), false)
            "map", "teams" -> {
                val value = draft.preset
                val next = if (key == "teams") value.copy(teams = arg!!.toInt()) else {
                    val counts = catalog.map(arg!!).modes[value.mode].orEmpty()
                    value.copy(map = arg, teams = if (value.teams in counts) value.teams else counts.maxOrNull() ?: value.teams)
                        .withVisuals(value.takeIf { it.map == arg })
                }
                replaceDraft(draft.resize(next, catalog), false)
                flow.undo = null
            }
            "rule", "rules", "reset" -> {
                val value = draft.preset
                val field = arg?.takeUnless { it == "reset" }
                val schema = value.descriptor(catalog).rules
                val rule = field?.let { id -> schema.single { it.id == id } }
                val text = args.getOrNull(3)
                if (key != "reset" && arg != "reset" && text == null) {
                    if (rule == null) rules(value.mode, value.rules)
                    else say("$field = ${value.rules[field] ?: rule.default} · ${rule.type} · по умолчанию ${rule.default}")
                    return@with
                }
                val overrides = when {
                    field == null -> draft.initial.rules
                    text == null || text == "reset" -> JsonObject((value.rules - field) + draft.initial.rules.filterKeys { it == field })
                    else -> JsonObject(value.rules + (field to requireNotNull(rule).parse(text)))
                }
                val next = value.copy(rules = overrides)
                next.effective(catalog)
                replaceDraft(draft.copy(preset = next), false)
                flow.undo = null
                say("Правила  ${next.rules}")
                return@with
            }
            else -> if (arg == null) setup(presets.entries.getValue(key), key) else select(key, arg, args.getOrNull(3))
        }
        if (key != null) status(null)
    }

    private suspend fun team(args: List<String>) = with(c) {
        val action = args.getOrNull(1)
        val arg = args.getOrNull(2)
        val target = args.getOrNull(3)
        when (action) {
            "add" -> change(player(arg!!), target!!)
            "remove" -> change(player(arg!!), null)
            "join", "leave" -> change(requireNotNull(menu.self), arg)
            "pin", "unpin" -> {
                val id = player(arg!!)
                change(id, target ?: draft.roster.sideOrObserver(id), pin = action == "pin")
                if (action == "unpin") replaceDraft(draft.copy(pins = draft.pins - id.uuid.toString()), false)
            }
            "swap" -> replaceDraft(draft.rotate(arg, target))
            "clear" -> {
                flow.ready.clear()
                flow.undo = null
                replaceDraft(draft.copy(roster = Draft.from(draft.preset, catalog).roster, pins = emptyMap()), false)
            }
        }
        roster()
    }

    private suspend fun squad(args: List<String>) = with(c) {
        val action = args[1]
        if (action == "online") {
            plugin.squads.rows.forEach { row ->
                say("${row.squad.id} · ${row.squad.name} · ${row.matchedUsers.joinToString { it.username }}")
            }
            if (plugin.squads.rows.isEmpty()) say("Сквадов онлайн нет")
            return@with
        }
        val id = args[2]
        val members = membership.filterValues { it == id }.keys
        require(members.isNotEmpty()) { "Нет игроков сквада онлайн" }
        if (action == "info") {
            say("$id · ${names(members)}")
            return@with
        }
        val before = draft
        // The admin is assigning one squad. Choose once so "auto" cannot split it mid-command.
        val together = if (args.getOrNull(3) == "auto") {
            before.roster.sides.singleOrNull { side -> side.players.any { it in members } }?.id
                ?: flow.balance(System.currentTimeMillis()).choose(null)
        } else null
        for (member in members) {
            val old = draft.roster.sideOrObserver(member)
            when (action) {
                "remove" -> if (old != null) change(member, null)
                "unpin" -> replaceDraft(draft.copy(pins = draft.pins - member.uuid.toString()), false)
                else -> change(member, if (together == null) args[3] else old ?: together, pin = action == "pin")
            }
        }
        if (flow.phase == DRAFT && action != "remove") flow.undo = before
        roster()
    }

    private suspend fun presetAction(args: List<String>) = with(c) {
        val action = args[1]
        val id = args.getOrNull(2).orEmpty()
        val entries = presets.entries
        when (action) {
            "list" -> {
                if (entries.isEmpty()) say("Пресеты ещё не созданы")
                entries.forEach { (key, p) -> say("$key · ${p.name} · ${p.mode} · ${p.map} · ${p.teams}") }
                return@with
            }
            "info" -> { describe(entries.getValue(id)); return@with }
            "load" -> { setup(entries.getValue(id), id); status(null); return@with }
            "reload" -> reload("presets")
            "delete" -> {
                if (!confirm(args, "Удалить $id.json · ${entries.getValue(id)}")) return@with
                presets.delete(id, config)
            }
            "save", "update" -> {
                draft.preset.effective(catalog)
                val value = entries[id]?.let { previous ->
                    draft.preset.copy(name = previous.name).withVisuals(previous)
                } ?: draft.preset
                require(id !in config.voting.presets || value.mode != "extraction")
                presets.save(id, value, action == "update")
            }
            "copy" -> presets.save(args[3], entries.getValue(id), false)
        }
        say("Пресеты обновлены · ${presets.entries.size}")
    }

    private fun maps(args: List<String>) = with(c) {
        val action = args[1]
        val arg = args.getOrNull(2)
        when (action) {
            "list" -> catalog.maps.forEach { say("${it.id} · ${it.modes}") }
            "info" -> {
                val info = catalog.map(arg!!)
                say("$arg · ${info.modes} · ${info.archivePath}")
                say("Общий архив  ${catalog.sharedMaps(arg).joinToString()}")
            }
            "backups" -> say(catalog.backups.joinToString("\n").ifBlank { "Резервных копий нет" })
            "status" -> {
                val e = editor.current
                if (e == null) say("Редактор свободен")
                else say("${e.map} · ${e.mode} · ${e.pending?.action ?: if (e.loading) "загрузка" else "готов"} · ${catalog.sharedMaps(e.map)}")
                editor.lastResult?.let(::say)
            }
            "start" -> { editor.open(arg!!, args.getOrNull(3), ::say); say("Загружается $arg") }
            else -> {
                val map = if (action == "restore") arg!! else checkNotNull(editor.current).map
                val affected = catalog.sharedMaps(map)
                val target = when (action) {
                    "restore" -> args[3]
                    "saveas", "switch" -> arg
                    else -> null
                }
                if (action == "restore" || (action == "save" && affected.size > 1)) {
                    val source = if (action == "restore") "из $target" else "из редактора ${editor.current?.id}"
                    if (!confirm(args, "Заменить ${catalog.map(map).archivePath} $source. Карты ${affected.joinToString()}")) return@with
                }
                editor.execute(action, map, target, ::say)
                say("Отправлено  $action $map")
            }
        }
        Unit
    }
}
