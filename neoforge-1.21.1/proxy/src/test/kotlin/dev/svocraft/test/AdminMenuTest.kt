package dev.svocraft.test

import ru.lavafrai.svogame.shared.models.*
import ru.lavafrai.svogame.shared.models.configs.*
import ru.lavafrai.svogame.shared.models.match.ServerPhase.*
import net.kyori.adventure.text.TextComponent
import ru.lavafrai.svogame.velocity.command.AdminMenu
import ru.lavafrai.svogame.velocity.command.rosterLines
import ru.lavafrai.svogame.velocity.match.*
import java.util.UUID

fun testMenu() {
    val p = PlayerId(UUID(0,1))
    val q = PlayerId(UUID(0,2))
    val config = SvoVelocityConfig(voting = VotingConfig(presets = listOf("c","a")))
    fun menu(view: MatchView) = AdminMenu(view.copy(synced = true), testCatalog, testPresets, config,
        mapOf(p to "Pilot", q to "Other"), setOf(p,q), setOf("sq1"), p)
    val l = menu(MatchView())
    check(l.suggest(listOf("balance","shuffle")).toSet() == setOf("true","false","reset"))
    check(!l.valid(listOf("balance","shuffle","maybe")))
    check(!l.valid(listOf("start")) && l.valid(listOf("setup","a")))
    check(l.suggest(listOf("setup","trigger")).toSet() == setOf("two","three"))
    check(l.suggest(listOf("setup","ctf")) == listOf("flag"))
    check(l.suggest(listOf("preset","delete")).toSet() == setOf("b","d"))
    check(l.suggest(listOf("squad","info")) == listOf("sq1"))
    val draft = Draft.from(testPresets.getValue("a"), testCatalog).assign(p, "red")
    val d = menu(MatchView(DRAFT, draft))
    check(d.suggest(listOf("setup","rule","win")) == listOf("points","time","reset"))
    check(!d.valid(listOf("team","add","Pilot","green")))
    check(d.suggest(listOf("team","remove")) == listOf("Pilot"))
    check(d.suggest(listOf("team","add"), "pil") == listOf("Pilot"))
    check(d.valid(listOf("team","join","auto")))
    check("shuffle" !in d.suggest(listOf("team")) && !d.valid(listOf("team","shuffle")))
    check(d.valid(listOf("mm","random")) && d.valid(listOf("mm","reroll")))
    fun lines(candidate: Draft, showFree: Boolean = true) = d.rosterLines(
        candidate.roster, candidate.pins, mapOf(p to "sq1", q to "sq1"), mapOf("sq1" to "Alpha"), showFree,
    ).map { (it as TextComponent).content() }
    check(lines(draft).any { it == "Без команды  1   Other" })
    check(lines(draft, false).none { it.startsWith("Без команды") })
    check(lines(draft.assign(q, "spectators")).none { it.startsWith("Без команды") })
    check(lines(draft.assign(q, "red")).any { "[Alpha] Other, Pilot" in it })
    check(lines(draft.assign(q, "blue")).any { it == "Разбитые сквады  Alpha" })
    val edit = menu(MatchView(EDITING, editor = Editor("id","two","trigger",false)))
    check(edit.suggest(listOf("edit","switch")) == listOf("three"))
    check(!edit.valid(listOf("edit","switch","flag")))
    check(!edit.valid(listOf("team","list")))
    val committed = menu(MatchView(STARTING, draft, matchId = UUID.randomUUID()))
    check(!committed.valid(listOf("team","add","Pilot","red")))
    check(committed.valid(listOf("match","public","true")))
    val active = menu(MatchView(IN_GAME, draft))
    check(active.valid(listOf("team","add","Pilot","red")))
    check(!active.valid(listOf("team","pin","Pilot")))
    println("PASS command phases, dynamic rule, squad, team, preset and shared archive suggestions")
}
