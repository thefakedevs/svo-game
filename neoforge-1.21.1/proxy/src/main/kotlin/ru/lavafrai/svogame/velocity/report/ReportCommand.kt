package ru.lavafrai.svogame.velocity.report

import com.mojang.brigadier.arguments.StringArgumentType
import com.mojang.brigadier.builder.RequiredArgumentBuilder
import com.velocitypowered.api.command.BrigadierCommand
import com.velocitypowered.api.command.CommandSource
import com.velocitypowered.api.proxy.Player
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.NamedTextColor
import ru.lavafrai.svogame.velocity.SvoVelocityPlugin

/** Brigadier entry point. Storage/check integrations stay behind ReportService and ReportDelivery. */
class ReportCommand(
    private val plugin: SvoVelocityPlugin,
    private val service: ReportService,
) {
    fun buildCommand(): BrigadierCommand {
        val root = BrigadierCommand.literalArgumentBuilder("report")
            .executes { usage(it.source); 1 }
        val target = RequiredArgumentBuilder.argument<CommandSource, String>("target", StringArgumentType.word())
            .suggests { _, builder ->
                val prefix = builder.remaining.lowercase()
                plugin.server.allPlayers.asSequence()
                    .map { it.username }
                    .filter { it.lowercase().startsWith(prefix) }
                    .sortedBy { it.lowercase() }
                    .forEach { builder.suggest(it) }
                builder.buildFuture()
            }
            .executes { usage(it.source); 1 }
        val reason = RequiredArgumentBuilder.argument<CommandSource, String>("reason", StringArgumentType.greedyString())
            .executes { context ->
                val source = context.source
                val player = source as? Player
                if (player == null) {
                    source.sendMessage(Component.text("Команда /report доступна только игрокам", NamedTextColor.RED))
                    0
                } else {
                    val targetName = StringArgumentType.getString(context, "target")
                    val reasonText = StringArgumentType.getString(context, "reason")
                    plugin.pluginScope.launch {
                        val outcome = try {
                            service.submit(ReportPlayer(player.uniqueId, player.username), targetName, reasonText)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            null
                        } catch (_: LinkageError) {
                            null
                        }
                        val accepted = outcome is ReportOutcome.Accepted
                        val text = outcome?.let(::message)
                            ?: "Не удалось обработать жалобу; она не сохранена"
                        player.sendMessage(Component.text(text, if (accepted) NamedTextColor.GREEN else NamedTextColor.RED))
                    }
                    1
                }
            }
        return BrigadierCommand(root.then(target.then(reason)).build())
    }

    fun buildMeta() = plugin.server.commandManager.metaBuilder("report").build()
    fun register() = plugin.server.commandManager.register(buildMeta(), buildCommand())

    private fun usage(source: CommandSource) {
        source.sendMessage(Component.text("Использование: /report <ник> <причина>", NamedTextColor.YELLOW))
    }

    private fun message(outcome: ReportOutcome): String = when (outcome) {
        is ReportOutcome.Accepted -> "Жалоба сохранена. ID: ${outcome.report.reportId}"
        is ReportOutcome.Rejected -> when (outcome.status) {
            ReportRejectionStatus.INVALID_REASON -> "Использование: /report <ник> <причина>"
            ReportRejectionStatus.COOLDOWN ->
                "Подождите ещё ${outcome.retryAfterSeconds ?: 180} с перед следующей жалобой"
            ReportRejectionStatus.NO_ACTIVE_MATCH -> "Жалобы доступны только во время активного матча"
            ReportRejectionStatus.TARGET_NOT_FOUND -> "Игрок не найден"
            ReportRejectionStatus.SELF_REPORT -> "Нельзя пожаловаться на себя"
            ReportRejectionStatus.REPORTER_NOT_IN_MATCH -> "Вы не участвуете в активном матче"
            ReportRejectionStatus.TARGET_NOT_IN_MATCH -> "Игрок не участвует в вашем активном матче"
            ReportRejectionStatus.SPECTATOR -> "Зрители не могут отправлять жалобы и быть их целью"
            ReportRejectionStatus.TEAM_UNCONFIRMED -> "Не удалось подтвердить команду участника; жалоба не сохранена"
            ReportRejectionStatus.DUPLICATE_TARGET -> "Вы уже отправляли жалобу на этого игрока в текущем матче"
            ReportRejectionStatus.TARGET_ADMIN -> "Нельзя отправить жалобу на администратора"
            ReportRejectionStatus.ROLE_UNCONFIRMED ->
                "Не удалось проверить группу LuckPerms цели; жалоба не сохранена"
            ReportRejectionStatus.MATCH_CHANGED -> "Матч или состав изменились; повторите команду"
            ReportRejectionStatus.PLAYER_LEFT -> "Один из игроков уже отключился; жалоба не сохранена"
            ReportRejectionStatus.DELIVERY_NOT_SAVED -> when (outcome.deliveryError) {
                ReportDeliveryError.UNAVAILABLE -> "Хранилище жалоб не настроено; лимит не израсходован"
                ReportDeliveryError.REJECTED -> "Хранилище отклонило жалобу; лимит не израсходован"
                else -> "Жалоба не сохранена; лимит не израсходован"
            }
            ReportRejectionStatus.DELIVERY_UNDETERMINED ->
                "Статус сохранения неизвестен. ID: ${outcome.report?.reportId}. Не отправляйте повтор автоматически"
        }
    }
}
