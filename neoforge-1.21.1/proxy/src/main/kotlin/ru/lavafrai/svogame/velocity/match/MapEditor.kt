package ru.lavafrai.svogame.velocity.match

import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import ru.lavafrai.svogame.shared.models.MapId
import ru.lavafrai.svogame.shared.models.match.*
import ru.lavafrai.svogame.shared.models.match.ServerPhase.*
import ru.lavafrai.svogame.shared.models.requests.EditStopRequest
import ru.lavafrai.svogame.shared.models.responses.EditStopResponse
import ru.lavafrai.svogame.shared.redis.RedisPaths
import ru.lavafrai.svogame.velocity.connector.DomainErrors
import java.util.UUID

fun EventServerCapabilities.map(id: String) = requireNotNull(maps.singleOrNull { it.id == id }) { "Нет карты $id" }
fun EventServerCapabilities.sharedMaps(id: String): List<String> {
    val selected = map(id)
    if (selected.sharedIds.isNotEmpty()) return selected.sharedIds.sorted()
    val archive = selected.archivePath
    return maps.filter { it.archivePath == archive }.map { it.id }.sorted()
}

class MapEditor(private val coordinator: MatchCoordinator) {
    var current: Editor? = null
        private set
    var lastResult: String? = null
        private set

    internal fun restore(value: Editor?) { current = value }

    private fun update(next: Editor?) = with(coordinator) {
        val old = current
        val before = flow.phase
        current = next
        flow.phase = if (next != null) EDITING else LOBBY
        try { persist() } catch (e: Exception) { current = old; flow.phase = before; throw e }
        flow.ready.clear()
    }

    fun open(map: String, preferred: String?, reply: (String) -> Unit) = with(coordinator) {
        check(flow.phase == LOBBY)
        val info = catalog.map(map)
        val mode = preferred ?: info.modes.keys.firstOrNull() ?: "extraction"
        require(catalog.installedModes.any { it.id.value == mode })
        require(mode in info.modes || mode == "extraction")
        val boot = MatchBootSpec(UUID.randomUUID(), GameModeId(mode), MapId(map))
        val session = Editor(boot.matchId.toString(), map, mode)
        update(session)
        scope.launch {
            val result = connector.pregameWipe(boot.modeId, map, boot, EventServerPurpose.MAP_EDIT)
            serial {
                if (current?.id != session.id) return@serial
                if (result.isSuccess) {
                    update(session.copy(loading = false))
                    reply("Редактор $map готов. Вход через /server ${config.gameServerName}")
                } else {
                    val error = result.exceptionOrNull()!!
                    report(error)
                    if (error is DomainErrors.PregameWipeFailed || error is IllegalStateException) update(null)
                    reply("Не удалось подтвердить загрузку $map. ${error.message}")
                }
            }
        }
        Unit
    }

    fun execute(action: String, map: String, target: String?, reply: (String) -> Unit) = with(coordinator) {
        val restore = action == "restore"
        val session = if (restore) {
            require(flow.phase == LOBBY && target in catalog.backups)
            Editor(UUID.randomUUID().toString(), map, "", false, maintenance = true)
        } else checkNotNull(current)
        require(session.map == map && session.pending == null && !session.loading)
        val shared = catalog.sharedMaps(map)
        when (action) {
            "switch" -> require(target != map && target in shared && catalog.maps.any { it.id == target }) { "Другая карта должна использовать тот же архив" }
            "saveas" -> require(target != null && target.matches(Regex("[a-zA-Z0-9_-]+(\\.zip)?"))) {
                "Укажите новое имя архива без пути"
            }
            "stop", "discard", "save", "restore" -> Unit
            else -> error("Нет такого действия")
        }
        val request = EditStopRequest(action = action, requestId = UUID.randomUUID().toString(),
            sessionId = session.id.takeUnless { restore }, map = map, target = target,
            archivePath = catalog.map(map).archivePath, affected = shared)
        update(session.copy(pending = request, since = System.currentTimeMillis()))
        scope.launch {
            val result = connector.edit(request)
            serial {
                if (current?.pending?.requestId != request.requestId) return@serial
                if (result.exceptionOrNull() is DomainErrors.NoResponseFromGameServer) {
                    reply("Нет ответа, проверяю состояние редактора")
                    return@serial
                }
                complete(request, result.isSuccess, result.getOrNull() ?: result.exceptionOrNull()?.message)
                reply(lastResult.orEmpty())
            }
        }
        Unit
    }

    private fun complete(request: EditStopRequest, ok: Boolean, message: String?) {
        val session = checkNotNull(current)
        lastResult = if (ok) message?.ifBlank { null } ?: "Готово" else "Ошибка. $message"
        coordinator.plugin.eventServerCatalog.refresh()
        update(when {
            session.maintenance || (ok && request.action in setOf("stop", "discard")) -> null
            ok && request.action == "switch" -> session.copy(map = checkNotNull(request.target), pending = null)
            else -> session.copy(pending = null)
        })
    }

    internal fun reconcile(state: RemoteState) = with(coordinator) {
        val session = current
        val pending = session?.pending
        if (pending != null) {
            val response = plugin.jedisHolder.pooled().get(RedisPaths.LAST_EDIT)?.let {
                Json.decodeFromString<EditStopResponse>(it)
            }
            if (response != null && response.requestId == pending.requestId) {
                complete(pending, response.success, response.message)
            } else if (System.currentTimeMillis() - session.since > config.timeouts.editorSeconds * 1000L) {
                lastResult = "Нет подтверждения операции. Проверьте архив и журнал игрового сервера"
                if (state.editSessionId != null) update(session.copy(map = state.map!!.id, pending = null))
                else if (state.matchId == null) update(null)
            }
        } else if (state.editSessionId != null && state.map != null) {
            if (session?.loading != false || session.id != state.editSessionId || session.map != state.map.id) {
                update(Editor(state.editSessionId, state.map.id, checkNotNull(state.modeId).value, false))
            }
        } else if (session != null && state.matchId == null &&
            System.currentTimeMillis() - session.since > config.recovery.startupGraceSeconds * 1000L) update(null)
    }
}
