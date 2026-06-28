package ru.lavafrai.svogame.gameMod.svoex.usecases

import net.minecraft.network.chat.Component
import net.minecraft.world.item.Item
import net.minecraft.world.item.ItemStack

/** Physical dog-tag data carried in ItemStack NBT. */
data class DogTagData(
    val deathId: String,
    val ownerPlayerUuid: String?,
    val ownerSquadId: String?,
    val kind: String,
    val scoreValue: Int,
    val reviveable: Boolean,
)

/** Owns the SVOEX dog-tag ItemStack/NBT contract. NBT is the physical source of truth. */
class SvoexDogTagItemUseCase(
    private val dogTagItem: () -> Item,
    private val currentMatchId: () -> String?,
) {
    fun createStack(data: DogTagData): ItemStack {
        val stack = ItemStack(dogTagItem())
        stack.setHoverName(Component.literal("SVOEX Dog Tag [${data.kind}] squad=${data.ownerSquadId ?: "unknown"}"))
        val tag = stack.getOrCreateTag()
        customModelData(data.kind)?.let { tag.putInt("CustomModelData", it) }
        tag.putString("svoexItem", "dog_tag")
        currentMatchId()?.let { tag.putString("svoexMatchId", it) }
        tag.putString("svoexDeathId", data.deathId)
        tag.putString("svoexOwnerPlayerUuid", data.ownerPlayerUuid ?: "")
        tag.putString("svoexOwnerSquadId", data.ownerSquadId ?: "")
        tag.putString("svoexKind", data.kind)
        tag.putInt("svoexScoreValue", data.scoreValue)
        tag.putBoolean("svoexReviveable", data.reviveable)
        tag.putBoolean("svoexUntouched", true)
        return stack
    }

    fun readData(stack: ItemStack): DogTagData? {
        val tag = stack.tag ?: return null
        val deathId = tag.getString("svoexDeathId").ifBlank { null } ?: return null
        return DogTagData(
            deathId = deathId,
            ownerPlayerUuid = tag.getString("svoexOwnerPlayerUuid").ifBlank { null },
            ownerSquadId = tag.getString("svoexOwnerSquadId").ifBlank { null },
            kind = tag.getString("svoexKind").ifBlank { "player" },
            scoreValue = tag.getInt("svoexScoreValue").takeIf { it > 0 } ?: 1,
            reviveable = tag.getBoolean("svoexReviveable"),
        )
    }

    fun markTouched(stack: ItemStack) {
        if (!isDogTag(stack)) return
        stack.getOrCreateTag().putBoolean("svoexUntouched", false)
    }

    fun isUntouched(stack: ItemStack): Boolean =
        isDogTag(stack) && stack.tag?.getBoolean("svoexUntouched") != false

    fun selectInteractionStack(selected: ItemStack, other: ItemStack): ItemStack =
        if (isDogTag(selected)) selected else if (isDogTag(other)) other else selected

    fun isDogTag(stack: ItemStack): Boolean = stack.item == dogTagItem()

    fun isFromAnotherMatch(stack: ItemStack): Boolean {
        val matchId = currentMatchId() ?: return false
        val tagMatchId = stack.tag?.getString("svoexMatchId")?.ifBlank { null } ?: return false
        return tagMatchId != matchId
    }

    fun deathId(stack: ItemStack): String? = stack.tag?.getString("svoexDeathId")?.ifBlank { null }

    private fun customModelData(kind: String): Int? = when (kind) {
        "offline" -> DOG_TAG_OFFLINE_CUSTOM_MODEL_DATA
        "squad_wipe" -> DOG_TAG_SQUAD_WIPE_CUSTOM_MODEL_DATA
        "unknown" -> DOG_TAG_UNKNOWN_CUSTOM_MODEL_DATA
        else -> null
    }

    private companion object {
        const val DOG_TAG_OFFLINE_CUSTOM_MODEL_DATA = 1100
        const val DOG_TAG_SQUAD_WIPE_CUSTOM_MODEL_DATA = 1200
        const val DOG_TAG_UNKNOWN_CUSTOM_MODEL_DATA = 1300
    }
}
