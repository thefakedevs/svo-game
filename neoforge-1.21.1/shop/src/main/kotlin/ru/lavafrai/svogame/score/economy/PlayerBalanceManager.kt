package ru.lavafrai.svogame.score.economy

import net.minecraft.core.HolderLookup
import net.minecraft.nbt.CompoundTag
import net.minecraft.server.level.ServerLevel
import net.minecraft.world.level.saveddata.SavedData
import net.neoforged.neoforge.common.NeoForge
import ru.lavafrai.svogame.metrics.api.SvoMoneyMovementEvent
import java.util.UUID

data class BalanceChangeContext(
    val reason: String,
    val actorId: String? = null,
    val counterpartyId: String? = null,
    val transactionId: String? = null,
    val metadata: Map<String, String> = emptyMap(),
)

class PlayerBalanceManager: SavedData() {
    private val balances = HashMap<UUID, Int>()
    private val lastStartBonus = HashMap<UUID, UUID>()

    fun getBalance(player: UUID): Int {
        return balances.getOrDefault(player, 0)
    }

    internal fun grantStartBonus(player: UUID, matchId: UUID): Int {
        if (lastStartBonus.put(player, matchId) == matchId) return 0
        setDirty()
        val amount = minOf(1_000L, Int.MAX_VALUE.toLong() - getBalance(player)).toInt()
        addBalance(player, amount, BalanceChangeContext(
            reason = "start_bonus",
            actorId = player.toString(),
            metadata = mapOf("matchId" to matchId.toString()),
        ))
        return amount
    }

    fun setBalance(player: UUID, amount: Int, context: BalanceChangeContext? = null) {
        changeBalance(player, amount, context)
    }

    fun addBalance(player: UUID, amount: Int, context: BalanceChangeContext? = null) {
        changeBalance(player, getBalance(player) + amount, context)
    }

    fun removeBalance(player: UUID, amount: Int, context: BalanceChangeContext? = null): Boolean {
        val current = getBalance(player)
        if (current >= amount) {
            changeBalance(player, current - amount, context)
            return true
        }
        return false
    }

    private fun changeBalance(player: UUID, amount: Int, context: BalanceChangeContext?) {
        val before = getBalance(player)
        val delta = amount - before
        if (delta == 0) {
            return
        }

        balances[player] = amount
        setDirty()

        NeoForge.EVENT_BUS.post(
            SvoMoneyMovementEvent(
                timestampMs = System.currentTimeMillis(),
                playerId = player.toString(),
                amountDelta = delta,
                balanceBefore = before,
                balanceAfter = amount,
                reason = context?.reason ?: "unknown",
                actorId = context?.actorId,
                counterpartyId = context?.counterpartyId,
                transactionId = context?.transactionId,
                metadata = context?.metadata ?: emptyMap(),
            )
        )
    }

    override fun save(tag: CompoundTag, registries: HolderLookup.Provider): CompoundTag {
        val balancesTag = CompoundTag()
        balances.forEach { (uuid, balance) ->
            balancesTag.putInt(uuid.toString(), balance)
        }
        tag.put("balances", balancesTag)
        val startBonusTag = CompoundTag()
        lastStartBonus.forEach { (player, match) -> startBonusTag.putUUID(player.toString(), match) }
        tag.put("lastStartBonus", startBonusTag)
        return tag
    }

    companion object {
        fun load(tag: CompoundTag): PlayerBalanceManager {
            val data = PlayerBalanceManager()
            val balancesTag = tag.getCompound("balances")
            balancesTag.allKeys.forEach { key ->
                try {
                    data.balances[UUID.fromString(key)] = balancesTag.getInt(key)
                } catch (@Suppress("UNUSED_PARAMETER") e: Exception) {
                    // Ignore invalid UUIDs
                }
            }
            val startBonusTag = tag.getCompound("lastStartBonus")
            for (key in startBonusTag.allKeys) {
                val player = runCatching { UUID.fromString(key) }.getOrNull()
                if (player != null && startBonusTag.hasUUID(key)) {
                    data.lastStartBonus[player] = startBonusTag.getUUID(key)
                }
            }
            return data
        }

        fun get(level: ServerLevel): PlayerBalanceManager {
            return level.dataStorage.computeIfAbsent(
                SavedData.Factory(::PlayerBalanceManager, { tag, _ -> load(tag) }, null),
                "svo_score_money"
            )
        }
    }
}

