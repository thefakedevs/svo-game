package ru.lavafrai.svogame.gameMod.extraction.authoring

import net.minecraft.core.BlockPos
import net.minecraft.server.level.ServerLevel
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

object ExtractionAuthoringRuntime {
    val allowedContainerPresets = setOf(
        "default",
        "common_t1",
        "medical_t1",
        "military_t1",
        "military_t2",
        "technical_t1",
        "intel_t1",
        "rare_cache",
        "military",
        "medical",
        "industrial",
        "rare",
    )
    private val pois = ConcurrentHashMap<String, ExtractionPoiBlockEntity>()
    private val previewAdmins = ConcurrentHashMap.newKeySet<UUID>()

    fun register(blockEntity: ExtractionPoiBlockEntity) {
        pois[key(blockEntity.level?.dimension()?.location()?.toString() ?: "unknown", blockEntity.blockPos)] = blockEntity
    }

    fun unregister(blockEntity: ExtractionPoiBlockEntity) {
        pois.entries.removeIf { it.value === blockEntity }
    }

    fun loadedPois(): List<ExtractionPoiBlockEntity> {
        return pois.values.filter { !it.isRemoved }.distinctBy { it.blockPos }
    }

    fun setPreview(playerId: UUID, enabled: Boolean) {
        if (enabled) previewAdmins.add(playerId) else previewAdmins.remove(playerId)
    }

    fun isPreviewEnabled(playerId: UUID): Boolean = playerId in previewAdmins

    fun clearPreview(playerId: UUID) {
        previewAdmins.remove(playerId)
    }

    fun knownPreset(preset: String?): Boolean {
        return preset == null || preset in allowedContainerPresets
    }

    private fun key(dimension: String, pos: BlockPos): String = "$dimension:${pos.x}:${pos.y}:${pos.z}"
}
