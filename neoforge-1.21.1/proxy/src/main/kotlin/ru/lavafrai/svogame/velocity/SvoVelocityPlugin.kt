package ru.lavafrai.svogame.velocity

import com.google.inject.Inject
import com.velocitypowered.api.event.Subscribe
import com.velocitypowered.api.event.proxy.ProxyInitializeEvent
import com.velocitypowered.api.event.proxy.ProxyShutdownEvent
import com.velocitypowered.api.plugin.Plugin
import com.velocitypowered.api.proxy.Player
import com.velocitypowered.api.proxy.ProxyServer
import com.velocitypowered.api.proxy.server.RegisteredServer
import kotlinx.coroutines.*
import kotlinx.serialization.json.Json
import net.kyori.adventure.key.Key
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.NamedTextColor
import net.kyori.adventure.title.Title
import net.kyori.adventure.translation.GlobalTranslator
import net.kyori.adventure.translation.TranslationStore
import org.koin.core.context.startKoin
import org.koin.dsl.module
import org.slf4j.Logger
import ru.lavafrai.svogame.shared.models.MapId
import ru.lavafrai.svogame.shared.models.PlayerId
import ru.lavafrai.svogame.shared.models.SvoTeam
import ru.lavafrai.svogame.shared.models.match.GameModeIds
import ru.lavafrai.svogame.shared.models.match.MatchBootSpec
import ru.lavafrai.svogame.shared.models.match.MatchRoster
import ru.lavafrai.svogame.shared.models.match.MatchSide
import ru.lavafrai.svogame.shared.models.match.MatchResult
import ru.lavafrai.svogame.shared.models.match.participants
import ru.lavafrai.svogame.velocity.command.SvoVelocityCommands
import ru.lavafrai.svogame.velocity.connector.GameServerConnector
import ru.lavafrai.svogame.velocity.report.LittleMiceReportCheckRequester
import ru.lavafrai.svogame.velocity.report.startPunishmentWorker
import ru.lavafrai.svogame.velocity.report.ReportCommand
import ru.lavafrai.svogame.velocity.report.ReportFollowUpService
import ru.lavafrai.svogame.velocity.report.ReportHttpClient
import ru.lavafrai.svogame.velocity.report.ReportService
import ru.lavafrai.svogame.velocity.report.RedisReportRecordingClient
import ru.lavafrai.svogame.velocity.report.VelocityReportPlayerDirectory
import ru.lavafrai.svogame.velocity.report.createLuckPermsRoleChecker
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import ru.lavafrai.svogame.velocity.returning.ReturnToLobbyService
import ru.lavafrai.svogame.velocity.di.velocityModule
import ru.lavafrai.svogame.velocity.util.JedisConnectionHolder
import ru.lavafrai.svogame.velocity.util.VelocityConfigHolder
import ru.lavafrai.svogame.velocity.util.tryToLoadConfig
import ru.lavafrai.svogame.velocity.backend.SquadBackendClient
import ru.lavafrai.svogame.velocity.backend.SquadBackendException
import ru.lavafrai.svogame.velocity.backend.SquadMembershipCache
import ru.lavafrai.svogame.velocity.catalog.EventServerCatalog
import ru.lavafrai.svogame.shared.models.toPlayerId
import java.util.*


@Plugin(
    id = "svo-velocity-plugin",
    name = "svo-velocity-plugin",
    version = "1.3.0-test.6"
)
class SvoVelocityPlugin @Inject constructor(
    val server: ProxyServer,
    val logger: Logger,
): KoinComponent {
    val jedisHolder: JedisConnectionHolder by inject()
    val returns: ReturnToLobbyService by inject()
    val configHolder: VelocityConfigHolder by inject()
    val squads: SquadMembershipCache by inject()
    val connector: GameServerConnector by inject()
    private val squadBackendClient: SquadBackendClient by inject()
    val eventServerCatalog: EventServerCatalog by inject()
    val pluginScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    init {
        val initialConfig = tryToLoadConfig()
        val module = module {
            single<SvoVelocityPlugin> { this@SvoVelocityPlugin }
            single<Logger> { this@SvoVelocityPlugin.logger }
            single<ProxyServer> { this@SvoVelocityPlugin.server }
            single { VelocityConfigHolder(initialConfig) }
            single { JedisConnectionHolder(get()) }
            single<CoroutineScope> { pluginScope }
        }

        startKoin {
            modules(module, velocityModule)
        }

    }

    internal val pictures = ru.lavafrai.svogame.velocity.match.PictureChannel(pluginScope) { lobbyServer }
    val matches = ru.lavafrai.svogame.velocity.match.MatchCoordinator(this)
    val commands = SvoVelocityCommands(this)
    val reportHttpClient = ReportHttpClient(configHolder)
    val reportRecordingClient = RedisReportRecordingClient(
        jedisHolder,
        configHolder,
        pluginScope,
        logger,
        Json { ignoreUnknownKeys = true; encodeDefaults = true; explicitNulls = true },
    )
    val reportFollowUp = ReportFollowUpService(
        scope = pluginScope,
        requester = LittleMiceReportCheckRequester(server),
        updates = reportHttpClient,
        logger = logger,
        replayMarker = reportRecordingClient,
        recordTicks = reportHttpClient,
        archiveStatuses = reportHttpClient,
        archiveStarter = reportRecordingClient,
    )
    val reportService = ReportService(
        matchView = { matches.view },
        players = VelocityReportPlayerDirectory(server),
        roles = createLuckPermsRoleChecker(),
        delivery = reportHttpClient,
        recordingPosition = reportRecordingClient,
        acceptanceListeners = listOf(reportFollowUp),
        listenerErrorHandler = { logger.warn("Report follow-up scheduling failed", it) },
    )
    val reports = ReportCommand(this, reportService)

    lateinit var lobbyServer: RegisteredServer
    lateinit var gameServer: RegisteredServer


    @Subscribe
    fun onProxyInitialization(event: ProxyInitializeEvent) {
        val config = configHolder.config
        logger.info("Initializing SvoVelocityPlugin version 1.3.0-test.6")
        lobbyServer = findServerByName(config.lobbyServerName)
        gameServer = findServerByName(config.gameServerName)

        squads.start()
        initTranslations()

        server.eventManager.register(this, SvoVelocityPluginListener(this))

        try {
            SvoPlaceholderExpansion(squads) { matches.view.draft?.roster }.register()
            logger.info("MiniPlaceholders expansion registered")
        } catch (e: NoClassDefFoundError) {
            logger.warn("MiniPlaceholders not found, skipping placeholder expansion registration")
        }

        commands.register()
        reports.register()
        if (server.pluginManager.isLoaded("libertybans")) {
            pluginScope.startPunishmentWorker(reportHttpClient, logger)
        } else {
            logger.warn("LibertyBans missing, report punishment worker disabled")
        }
        pictures.register(this)
        ru.lavafrai.svogame.velocity.match.LobbyChannel(matches).register()
        matches.start()
    }

    @Subscribe
    fun onProxyShutdown(event: ProxyShutdownEvent) {
        pluginScope.cancel()
        jedisHolder.pooled().close()
    }

    private fun initTranslations() {
        val store = TranslationStore.messageFormat(Key.key("svogame:messages"))
        val baseName = "messages"
        val locales = listOf(Locale.forLanguageTag("en-US"), Locale.forLanguageTag("ru-RU"))
        for (locale in locales) {
            try {
                // Java 21+ reads UTF-8 bundles natively. Velocity 4 no longer ships Adventure's control.
                val bundle = ResourceBundle.getBundle(baseName, locale, javaClass.classLoader)
                store.registerAll(locale, bundle, true)
                logger.info("Registered translations for locale ${locale.toLanguageTag()}")
            } catch (_: MissingResourceException) {
                logger.warn("No resource bundle found for locale ${locale.toLanguageTag()}")
            }
        }
        GlobalTranslator.translator().addSource(store)
        logger.info("GlobalTranslator messageFormat source registered")
    }

    private fun findServerByName(name: String): RegisteredServer {
        val server = server.allServers.firstOrNull { it.serverInfo.name == name } ?: run {
            logger.error("Failed to initialize SvoVelocityPlugin: server \"$name\" not found")
            error("Не найден сервер $name")
        }
        return server
    }

    fun selectPlayerInitialServer(player: Player): RegisteredServer =
        if (matches.view.routesToGame(player.uniqueId)) gameServer else lobbyServer

    fun buildExtractionBootSpec(map: MapId, observers: List<PlayerId>): MatchBootSpec {
        val onlinePlayers = server.allPlayers.sortedBy { it.username.lowercase() }
        val onlineByUuid = onlinePlayers.associateBy { it.uniqueId }
        val spectators = observers
            .mapNotNull { playerId -> onlineByUuid[playerId.uuid]?.uniqueId?.toPlayerId() }
            .distinctBy { it.uuid }
        val spectatorUuids = spectators.map { it.uuid }.toSet()
        val squadPlayers = onlinePlayers
            .filter { it.uniqueId !in spectatorUuids }
            .map { it.uniqueId.toPlayerId() }
            .distinctBy { it.uuid }

        val sides = buildExtractionSidesFromBackend(squadPlayers)

        logger.info("[SVOEX] Squad roster built squadCount=${sides.size} players=${squadPlayers.size}")
        return MatchBootSpec(
            matchId = UUID.randomUUID(),
            modeId = GameModeIds.EXTRACTION,
            mapId = map,
            roster = MatchRoster(
                sides = sides,
                spectators = spectators,
            ),
        )
    }

    private fun buildExtractionSidesFromBackend(players: List<PlayerId>): List<MatchSide> {
        if (players.isEmpty()) return emptyList()
        val playerUuidSet = players.map { it.uuid }.toSet()
        val playerByUuid = players.associateBy { it.uuid }
        val sides = mutableListOf<MatchSide>()
        val assigned = mutableSetOf<UUID>()

        try {
            val responses = squadBackendClient.getSquadsByUsers(players.map { it.uuid })
            responses
                .sortedWith(compareBy({ it.squad.name.lowercase() }, { it.squad.id }))
                .forEach { response ->
                    val members = response.matchedUsers
                        .mapNotNull { user -> runCatching { UUID.fromString(user.id) }.getOrNull() }
                        .filter { it in playerUuidSet }
                        .distinct()
                        .mapNotNull { uuid -> playerByUuid[uuid] }
                    if (members.isEmpty()) return@forEach

                    members.chunked(configHolder.config.tuning.extractionSquadSize).forEachIndexed { chunkIndex, chunk ->
                        val suffix = if (chunkIndex == 0) "" else "_${chunkIndex + 1}"
                        val squadId = uniqueExtractionSquadId(
                            sanitizeExtractionSquadId(response.squad.id, fallback = "squad_${sides.size + 1}") + suffix,
                            sides,
                        )
                        sides += MatchSide(
                            id = squadId,
                            displayName = if (chunkIndex == 0) response.squad.name else "${response.squad.name} ${chunkIndex + 1}",
                            players = chunk,
                        )
                        assigned += chunk.map { it.uuid }
                    }
                }
        } catch (e: SquadBackendException) {
            logger.warn("[SVOEX] Failed to load backend squads for extraction: {}", e.message)
        } catch (e: Exception) {
            logger.warn("[SVOEX] Unexpected error while loading backend squads for extraction", e)
        }

        players
            .filter { it.uuid !in assigned }
            .sortedBy { it.uuid.toString() }
            .forEach { player ->
                val squadId = uniqueExtractionSquadId("solo_${player.uuid.toString().take(8)}", sides)
                sides += MatchSide(
                    id = squadId,
                    displayName = "Solo ${player.uuid.toString().take(8)}",
                    players = listOf(player),
                )
            }

        return sides
    }

    private fun sanitizeExtractionSquadId(raw: String, fallback: String): String {
        val sanitized = raw.lowercase()
            .map { char -> if (char.isLetterOrDigit() || char == '_' || char == '-') char else '_' }
            .joinToString("")
            .trim('_', '-')
        return sanitized.ifBlank { fallback }
    }

    private fun uniqueExtractionSquadId(base: String, existing: List<MatchSide>): String {
        val used = existing.map { it.id }.toSet()
        if (base !in used) return base
        var index = 2
        while ("${base}_$index" in used) {
            index++
        }
        return "${base}_$index"
    }

    fun showGameFinishedMessage(wonTeam: SvoTeam?, result: MatchResult?, match: MatchRoster, public: Boolean) {
        val members = match.participants().map { it.uuid }.toSet()
        val teams = match.sides.associate { it.id to it.displayName }
        val winner = result?.winnerId ?: wonTeam?.name?.lowercase()
        val status = when {
            result?.reason == "cancelled" -> "Матч отменён"
            winner == null -> "Ничья"
            else -> "Победила команда ${teams[winner] ?: winner}"
        }
        val scores = result?.scores.orEmpty().entries.joinToString("   ") { (id, points) ->
            "${teams[id] ?: id} $points"
        }
        val titleText = Component.translatable("messages.game-finished.title").color(NamedTextColor.GOLD)
        val subtitleText = Component.text(if (scores.isEmpty()) status else "$status   ·   $scores", NamedTextColor.YELLOW)
        lobbyServer.playersConnected.forEach { p ->
            if (!public && p.uniqueId !in members) return@forEach
            val title = Title.title(titleText, subtitleText)
            p.showTitle(title)
        }
    }
}
