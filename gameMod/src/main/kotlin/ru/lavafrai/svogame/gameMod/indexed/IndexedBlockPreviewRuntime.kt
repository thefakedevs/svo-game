package ru.lavafrai.svogame.gameMod.indexed

import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

object IndexedBlockPreviewRuntime {
    private val previewAdmins = ConcurrentHashMap.newKeySet<UUID>()

    fun setPreview(playerId: UUID, enabled: Boolean) {
        if (enabled) previewAdmins += playerId else previewAdmins -= playerId
    }

    fun clearPreview(playerId: UUID) {
        previewAdmins -= playerId
    }

    fun isPreviewEnabled(playerId: UUID): Boolean = playerId in previewAdmins
}
