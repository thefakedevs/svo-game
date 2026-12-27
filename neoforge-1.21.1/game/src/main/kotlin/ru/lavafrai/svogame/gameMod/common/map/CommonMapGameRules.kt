package ru.lavafrai.svogame.gameMod.common.map

import com.mojang.brigadier.arguments.BoolArgumentType
import com.mojang.brigadier.arguments.StringArgumentType
import com.mojang.brigadier.builder.LiteralArgumentBuilder
import net.minecraft.commands.CommandSourceStack
import net.minecraft.commands.Commands
import net.minecraft.commands.SharedSuggestionProvider
import net.minecraft.core.HolderLookup
import net.minecraft.nbt.CompoundTag
import net.minecraft.network.chat.Component
import net.minecraft.server.MinecraftServer
import net.minecraft.world.level.GameRules
import net.minecraft.world.level.saveddata.SavedData
import ru.lavafrai.svogame.gameMod.shared.api.SvoGameRules
import ru.lavafrai.svogame.gameMod.shared.modes.GameModeRegistry

data class CommonMapPolicy(
    val showTeammates: Boolean = true,
    val allowMarkers: Boolean = true,
    val syncTeamMarkers: Boolean = true,
)

/** Only fields explicitly overridden for a mode are saved. The rest follow world rules. */
private class CommonMapSettings : SavedData() {
    private val byMode = CompoundTag()

    fun policy(mode: String, rules: GameRules): CommonMapPolicy {
        val overrides = byMode.getCompound(mode)
        fun option(key: String, fallback: GameRules.Key<GameRules.BooleanValue>) =
            if (overrides.contains(key)) overrides.getBoolean(key) else rules.getBoolean(fallback)
        return CommonMapPolicy(
            option("teammates", CommonMapGameRules.SHOW_TEAMMATES),
            option("markers", CommonMapGameRules.ALLOW_MARKERS),
            option("sync", CommonMapGameRules.SYNC_TEAM_MAP_MARKERS),
        )
    }

    fun set(mode: String, key: String, value: Boolean) {
        val overrides = byMode.getCompound(mode)
        overrides.putBoolean(key, value)
        byMode.put(mode, overrides)
        setDirty()
    }

    fun reset(mode: String) {
        byMode.remove(mode)
        setDirty()
    }

    override fun save(tag: CompoundTag, registries: HolderLookup.Provider): CompoundTag =
        tag.apply { put("modes", byMode.copy()) }

    companion object {
        private val factory = SavedData.Factory(::CommonMapSettings, { tag, _ ->
            CommonMapSettings().apply { byMode.merge(tag.getCompound("modes")) }
        })

        fun get(server: MinecraftServer): CommonMapSettings =
            server.overworld().dataStorage.computeIfAbsent(factory, "svocraft_map_settings")
    }
}

object CommonMapGameRules {
    lateinit var MAP_HOTKEY: GameRules.Key<GameRules.BooleanValue>
        private set
    lateinit var SHOW_TEAMMATES: GameRules.Key<GameRules.BooleanValue>
        private set
    lateinit var ALLOW_MARKERS: GameRules.Key<GameRules.BooleanValue>
        private set
    lateinit var SYNC_TEAM_MAP_MARKERS: GameRules.Key<GameRules.BooleanValue>
        private set

    fun register() {
        fun rule(name: String) = SvoGameRules.registerBoolean(name, GameRules.Category.PLAYER, true) { server, _ ->
            CommonMapServerState.refreshMarkersForAll(server)
        }
        MAP_HOTKEY = rule("svoMapHotkey")
        SHOW_TEAMMATES = rule("svoMapShowTeammates")
        ALLOW_MARKERS = rule("svoMapAllowMarkers")
        // The pre-port svoSyncTeamMapMarkers defaulted to false, including saved worlds.
        SYNC_TEAM_MAP_MARKERS = rule("svoMapSyncTeamMarkers")
    }

    fun policy(server: MinecraftServer, mode: String = activeMode(server)): CommonMapPolicy =
        CommonMapSettings.get(server).policy(mode, server.overworld().gameRules)

    private fun activeMode(server: MinecraftServer) = MapMatch.current(server).mode

    fun settingsCommand(): LiteralArgumentBuilder<CommandSourceStack> {
        val mode = Commands.argument("mode", StringArgumentType.word())
            .suggests { context, builder ->
                SharedSuggestionProvider.suggest(
                    setOf("current", "vanilla", activeMode(context.source.server)) + GameModeRegistry.installedModes().map { it.id.value },
                    builder
                )
            }
            .executes { show(it.source, resolve(it.source.server, StringArgumentType.getString(it, "mode"))) }
            .then(Commands.literal("reset").executes {
                val server = it.source.server
                val id = resolve(server, StringArgumentType.getString(it, "mode"))
                CommonMapSettings.get(server).reset(id)
                CommonMapServerState.refreshMarkersForAll(server)
                show(it.source, id)
            })

        for (key in listOf("teammates", "markers", "sync")) {
            mode.then(Commands.literal(key).then(Commands.argument("value", BoolArgumentType.bool()).executes {
                val server = it.source.server
                val id = resolve(server, StringArgumentType.getString(it, "mode"))
                CommonMapSettings.get(server).set(id, key, BoolArgumentType.getBool(it, "value"))
                CommonMapServerState.refreshMarkersForAll(server)
                show(it.source, id)
            }))
        }

        return Commands.literal("settings")
            .requires { it.hasPermission(2) }
            .executes { show(it.source, activeMode(it.source.server)) }
            .then(mode)
    }

    private fun resolve(server: MinecraftServer, id: String) = if (id == "current") activeMode(server) else id

    private fun show(source: CommandSourceStack, id: String): Int {
        val policy = policy(source.server, id)
        source.sendSuccess({ Component.literal(
            "Карта [$id]  teammates=${policy.showTeammates}  markers=${policy.allowMarkers}  sync=${policy.syncTeamMarkers}"
        ) }, false)
        return 1
    }
}

