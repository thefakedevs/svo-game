package ru.lavafrai.svogame.velocity.command

import ru.lavafrai.svogame.shared.models.*
import ru.lavafrai.svogame.shared.models.configs.*
import ru.lavafrai.svogame.shared.models.match.*
import ru.lavafrai.svogame.shared.models.match.ServerPhase.*
import ru.lavafrai.svogame.velocity.match.*

/** One grammar for help, suggestions and execution. All data is local and immutable for a request. */
internal class AdminMenu(
    val view: MatchView,
    val catalog: EventServerCapabilities,
    val presets: Map<String, Preset>,
    val config: SvoVelocityConfig,
    val online: Map<PlayerId, String>,
    val lobby: Set<PlayerId>,
    val squads: Set<String>,
    val self: PlayerId?,
) {
    private val draft = view.draft
    private val mode = draft?.preset?.mode
    private val descriptor = catalog.installedModes.singleOrNull { it.id.value == mode }
    private val players = draft?.roster?.participants().orEmpty()
    private val canEditRoster = view.phase in setOf(DRAFT, IN_GAME) && mode != "extraction"
    private val teams = draft?.teams.orEmpty()
    private val sides = teams - OBSERVERS
    fun name(id: PlayerId) = online[id] ?: id.uuid.toString()
    private val maps get() = catalog.availableMaps.map { it.id }
    private fun compatible(mode: String?) = if (mode == "extraction") maps
        else catalog.maps.filter { mode in it.modes }.map { it.id }
    private fun counts(mode: String?, map: String?) =
        catalog.maps.singleOrNull { it.id == map }?.modes?.get(mode)?.map { it.toString() }.orEmpty()

    private fun values(key: String, args: List<String>): List<String> = when (key) {
        "<mode>" -> catalog.installedModes.map { it.id.value }
        "<map>" -> maps
        "<compatible>" -> compatible(if (args[1] == "map") mode else args.last())
        "<count>" -> counts(if (args[1] == "teams") mode else args[args.lastIndex-1],
            if (args[1] == "teams") draft?.preset?.map else args.last())
        "<preset>" -> presets.keys.toList()
        "<editable>" -> (presets.keys - config.voting.presets.toSet()).toList()
        "<squad>" -> squads.toList()
        "<participant>" -> players.map(::name)
        "<pinned>" -> players.filter { it.uuid.toString() in draft!!.pins }.map(::name)
        "<player>" -> (online.keys + players).map(::name)
        "<waiting>" -> (lobby - view.ready).map(::name)
        "<ready>" -> view.ready.map(::name)
        "<team>" -> if (mode == "extraction") listOf(OBSERVERS, "auto") else teams + "auto"
        "<side>" -> sides
        "<other>" -> sides - args.last()
        "<rule>" -> descriptor?.rules.orEmpty().map { it.id }
        "<value>" -> descriptor?.rules?.singleOrNull { it.id == args.last() }?.completions().orEmpty()
        "<choice>" -> view.ballot?.options?.keys?.toList().orEmpty()
        "<minimum>" -> listOf(config.publicGames.minReadyPlayers.toString())
        "<duration>" -> listOf("${config.voting.durationSeconds}s")
        "<boolean>" -> listOf("true","false")
        "<shared>" -> view.editor?.let { (catalog.sharedMaps(it.map) - it.map).filter { id -> id in maps } }.orEmpty()
        "<backup>" -> catalog.backups
        "<editMode>" -> (catalog.maps.singleOrNull { it.id == args.last() }?.modes?.keys.orEmpty() + "extraction")
            .filter { id -> catalog.installedModes.any { it.id.value == id } }
        "<newId>", "<archive>" -> emptyList()
        else -> listOf(key)
    }

    private val paths = buildList {
        fun commands(base: String, vararg forms: String) {
            if (forms.isEmpty()) add(base)
            else forms.forEach { add("$base $it".trim()) }
        }
        commands("help")
        commands("status", "", "debug", "players", "backend")
        commands("schedule", "", "reload")
        commands("balance", "", "shuffle <boolean>", "shuffle reset")
        commands("public", "", "open", "close", "reset", "minimum <minimum>")
        commands("reload", "", "all", "config", "catalog", "presets", "schedule")
        commands("map", "list", "info <map>", "backups")
        commands("modes", "", "info <mode>", "rules <mode>")
        commands("preset", "list", "info <preset>", "copy <preset> <newId>", "delete <editable>",
            "delete <editable> confirm", "reload")
        commands("edit status")
        commands("squad", "online", "info <squad>")
        if (!view.synced) return@buildList
        if (view.phase == LOBBY) {
            commands("vote start")
            commands("edit", "start <map>", "start <map> <editMode>")
            commands("map", "restore <map> <backup>", "restore <map> <backup> confirm")
            if (view.hasLast) commands("match rematch")
        }
        if (view.phase in setOf(LOBBY, VOTING, DRAFT)) {
            commands("ready", "list", "remove <ready>")
            if (view.phase != DRAFT || draft?.public == true) commands("ready add <waiting>")
            if (view.phase != DRAFT) commands("ready clear")
        }
        if (view.phase == VOTING) commands("vote", "results", "stop", "cancel", "restart", "extend <duration>", "select <choice>")
        if (view.phase in setOf(LOBBY, DRAFT)) {
            commands("setup", "<preset>", "<mode> <compatible>", "<mode> <compatible> <count>")
            commands("preset load <preset>")
        }
        if (view.phase == DRAFT) {
            commands("start")
            commands("setup", "", "mode <mode>", "mode <mode> <compatible>", "map <compatible>")
            if (mode != "extraction") {
                commands("setup", "teams <count>", "public <boolean>", "rules", "rule <rule>", "rule <rule> <value>",
                    "rules reset", "rule reset", "reset <rule>", "reset")
                commands("mm", "", "preview", "random", "all", "reroll")
                if (view.undo) commands("mm undo")
                commands("team", "pin <participant>", "pin <player> <team>", "unpin <pinned>", "swap",
                    "swap <side> <other>")
                commands("squad", "pin <squad> <team>", "unpin <squad>")
            }
            commands("team clear")
            commands("preset", "save <newId>", "update <preset>")
        }
        if (draft != null) commands("team", "", "list")
        if (canEditRoster || view.phase == DRAFT) {
            commands("team", "add <player> <team>", "remove <participant>")
            if (self != null) {
                commands("team join <team>")
                if (self in players) commands("team leave")
            }
            if (canEditRoster) commands("squad", "add <squad> <team>", "remove <squad>")
        }
        if (view.phase in setOf(VOTING, DRAFT, STARTING, IN_GAME)) commands("cancel")
        if (view.phase in setOf(STARTING, IN_GAME, FINISHING)) {
            commands("match", "", "players", "rules")
            if (view.phase != FINISHING && descriptor?.lateJoin == true) commands("match public <boolean>")
            if (view.phase == IN_GAME && descriptor != null) {
                if ("finish" in descriptor.actions) commands("match", "finish", "finish <side>")
                if ("skipprep" in descriptor.actions && view.internalPhase == "Preparation") commands("match skipprep")
            }
        }
        if (view.phase == EDITING && view.editor?.loading == false && view.editor.pending == null) {
            commands("edit", "stop", "discard", "save", "save confirm", "saveas <archive>")
            if (catalog.maps.count { it.archivePath == catalog.maps.find { it.id == view.editor.map }?.archivePath } > 1)
                commands("edit switch <shared>")
        }
    }.distinct().map { it.split(' ') }

    private fun matches(path: List<String>, words: List<String>): Boolean = words.indices.all { i ->
        val key = path[i]
        val arg = words[i]
        when (key) {
            "<archive>", "<newId>", "<value>", "<duration>", "<minimum>" -> arg.isNotBlank()
            "<participant>", "<player>", "<pinned>", "<waiting>", "<ready>" ->
                values(key, words.take(i)).any { it.equals(arg, true) }
            else -> arg in values(key, words.take(i))
        }
    }

    fun valid(words: List<String>) = paths.any { it.size == words.size && matches(it, words) }
    fun help() = paths.map { it.joinToString(" ") }
    fun suggest(words: List<String>, prefix: String = "") = paths.asSequence()
        .filter { it.size > words.size && matches(it, words) }
        .flatMap { values(it[words.size], words) }.filter { it.startsWith(prefix, true) }.distinct().toList()
}
