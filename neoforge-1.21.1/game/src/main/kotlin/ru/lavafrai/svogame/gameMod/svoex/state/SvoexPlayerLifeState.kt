package ru.lavafrai.svogame.gameMod.svoex.state

import net.minecraft.core.HolderLookup
import net.minecraft.nbt.CompoundTag
import net.minecraft.nbt.ListTag
import net.minecraft.nbt.Tag
import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerLevel
import net.minecraft.world.level.saveddata.SavedData
import java.util.UUID

enum class SvoexPlayerLifeState {
    ALIVE,
    DOWN,
    ELIMINATED,
}

data class SvoexPlayerStatus(
    val playerUuid: UUID,
    val state: SvoexPlayerLifeState,
    val teamId: String?,
    val showName: String?,
    val updatedAtMillis: Long,
)

class SvoexPlayerStateStorage : SavedData() {
    private val statuses = linkedMapOf<UUID, SvoexPlayerStatus>()

    fun get(playerUuid: UUID): SvoexPlayerStatus? = statuses[playerUuid]

    fun lifeState(playerUuid: UUID): SvoexPlayerLifeState = statuses[playerUuid]?.state ?: SvoexPlayerLifeState.ALIVE

    fun isAlive(playerUuid: UUID): Boolean = lifeState(playerUuid) == SvoexPlayerLifeState.ALIVE

    fun setState(
        playerUuid: UUID,
        state: SvoexPlayerLifeState,
        teamId: String?,
        showName: String?,
        updatedAtMillis: Long = System.currentTimeMillis(),
    ) {
        if (state == SvoexPlayerLifeState.ALIVE) {
            val removed = statuses.remove(playerUuid)
            if (removed != null) setDirty()
            return
        }
        statuses[playerUuid] = SvoexPlayerStatus(
            playerUuid = playerUuid,
            state = state,
            teamId = teamId,
            showName = showName,
            updatedAtMillis = updatedAtMillis,
        )
        setDirty()
    }

    fun markAlive(playerUuid: UUID) {
        val removed = statuses.remove(playerUuid)
        if (removed != null) setDirty()
    }

    fun statusesForTeam(teamId: String): List<SvoexPlayerStatus> = statuses.values
        .filter { it.teamId == teamId }

    fun all(): List<SvoexPlayerStatus> = statuses.values.toList()

    fun clearAll() {
        if (statuses.isEmpty()) return
        statuses.clear()
        setDirty()
    }

    override fun save(tag: CompoundTag, registries: HolderLookup.Provider): CompoundTag {
        val list = ListTag()
        statuses.values.forEach { status ->
            val item = CompoundTag()
            item.putUUID("playerUuid", status.playerUuid)
            item.putString("state", status.state.name)
            status.teamId?.let { item.putString("teamId", it) }
            status.showName?.let { item.putString("showName", it) }
            item.putLong("updatedAtMillis", status.updatedAtMillis)
            list.add(item)
        }
        tag.put("players", list)
        return tag
    }

    companion object {
        private const val DATA_NAME = "svoex_player_states"

        fun data(server: MinecraftServer): SvoexPlayerStateStorage = data(server.overworld())

        fun data(level: ServerLevel): SvoexPlayerStateStorage =
            level.server.overworld().dataStorage.computeIfAbsent(
                SavedData.Factory(::SvoexPlayerStateStorage, SvoexPlayerStateStorage::load),
                DATA_NAME,
            )

        @JvmStatic
        fun load(tag: CompoundTag, registries: HolderLookup.Provider): SvoexPlayerStateStorage {
            val data = SvoexPlayerStateStorage()
            val list = tag.getList("players", Tag.TAG_COMPOUND.toInt())
            for (index in 0 until list.size) {
                val item = list.getCompound(index)
                if (!item.hasUUID("playerUuid")) continue
                val state = runCatching { SvoexPlayerLifeState.valueOf(item.getString("state")) }
                    .getOrDefault(SvoexPlayerLifeState.ALIVE)
                if (state == SvoexPlayerLifeState.ALIVE) continue
                val playerUuid = item.getUUID("playerUuid")
                data.statuses[playerUuid] = SvoexPlayerStatus(
                    playerUuid = playerUuid,
                    state = state,
                    teamId = item.getString("teamId").ifBlank { null },
                    showName = item.getString("showName").ifBlank { null },
                    updatedAtMillis = item.getLong("updatedAtMillis"),
                )
            }
            return data
        }
    }
}
