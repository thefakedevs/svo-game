package ru.lavafrai.svogame.velocity.command

import com.mojang.brigadier.arguments.StringArgumentType
import com.mojang.brigadier.builder.RequiredArgumentBuilder
import com.velocitypowered.api.command.BrigadierCommand
import com.velocitypowered.api.command.CommandSource
import com.velocitypowered.api.proxy.Player
import kotlinx.coroutines.*
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.NamedTextColor
import ru.lavafrai.svogame.velocity.SvoVelocityPlugin
import ru.lavafrai.svogame.velocity.match.MatchView
import ru.lavafrai.svogame.velocity.util.toPlayerId

const val ADMIN_PERMISSION = "svogame.admin"

class SvoVelocityCommands(private val plugin: SvoVelocityPlugin) {
    private val matches get() = plugin.matches
    private val confirmations = Confirmations()

    private fun menu(source: CommandSource, snapshot: MatchView) = AdminMenu(
        snapshot, matches.catalog, matches.presets.entries, matches.config,
        plugin.server.allPlayers.associate { it.toPlayerId() to it.username }, matches.lobby.toSet(),
        plugin.squads.rows.map { it.squad.id }.toSet(), (source as? Player)?.toPlayerId())

    private fun words(raw: String) = raw.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }

    suspend fun execute(source: CommandSource, raw: String): Boolean {
        if (!source.hasPermission(ADMIN_PERMISSION)) return false
        return try {
            matches.serial {
                require(source.hasPermission(ADMIN_PERMISSION))
                refreshPhase()
                val menu = menu(source, snapshot())
                val args = words(raw).ifEmpty { listOf("status") }
                require(menu.valid(args)) {
                    val hints = menu.help().filter { it.startsWith(args.first() + " ") }
                    if (hints.isEmpty()) "Действие недоступно в ${flow.phase}. Используйте /svo help"
                    else hints.joinToString("\n") { "/svo $it" }
                }
                AdminActions(this, source, menu, confirmations).execute(args)
                refreshPhase()
                true
            }
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) {
            source.sendMessage(Component.text(e.message ?: "Не удалось выполнить команду", NamedTextColor.RED))
            if (e !is IllegalArgumentException && e !is IllegalStateException) matches.report(e)
            false
        }
    }

    private fun submit(source: CommandSource, raw: String): Int {
        if (!source.hasPermission(ADMIN_PERMISSION)) return 0
        plugin.pluginScope.launch { execute(source, raw) }
        return 1
    }

    fun buildCommand(): BrigadierCommand {
        val root = BrigadierCommand.literalArgumentBuilder("svo")
            .requires { it.hasPermission(ADMIN_PERMISSION) }
            .executes { submit(it.source, "status") }
        val arguments = RequiredArgumentBuilder.argument<CommandSource, String>("args", StringArgumentType.greedyString())
            .suggests { context, builder ->
                if (!context.source.hasPermission(ADMIN_PERMISSION)) return@suggests builder.buildFuture()
                val input = builder.remaining
                val at = input.lastIndexOf(' ') + 1
                val out = builder.createOffset(builder.start + at)
                menu(context.source, matches.view).suggest(words(input.take(at)), input.drop(at)).forEach { out.suggest(it) }
                out.buildFuture()
            }
            .executes { submit(it.source, StringArgumentType.getString(it, "args")) }
        return BrigadierCommand(root.then(arguments).build())
    }

    fun buildMeta() = plugin.server.commandManager.metaBuilder("svo").aliases("svogame").build()
    fun register() = plugin.server.commandManager.register(buildMeta(), buildCommand())
}
