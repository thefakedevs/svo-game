package ru.lavafrai.svogame.gameMod.svoex.usecases

import net.minecraft.network.chat.Component
import net.minecraft.world.item.Item
import net.minecraft.world.item.ItemStack
import ru.lavafrai.svogame.gameMod.svoex.model.ExtractionDeathCardState
import java.util.UUID

/** Owns the SVOEX dog-tag ItemStack/NBT contract. */
class SvoexDogTagItemUseCase(
    private val dogTagItem: () -> Item,
    private val currentMatchId: () -> String?,
) {
    fun createStack(card: ExtractionDeathCardState): ItemStack {
        val stack = ItemStack(dogTagItem())
        stack.setHoverName(Component.literal("SVOEX Dog Tag [${card.kind}] squad=${card.ownerSquadId ?: "unknown"}"))
        val tag = stack.getOrCreateTag()
        customModelData(card.kind)?.let { tag.putInt("CustomModelData", it) }
        tag.putString("svoexItem", "dog_tag")
        currentMatchId()?.let { tag.putString("svoexMatchId", it) }
        tag.putString("svoexDeathId", card.deathId)
        tag.putString("svoexOwnerPlayerUuid", card.ownerPlayerUuid ?: "")
        tag.putString("svoexOwnerSquadId", card.ownerSquadId ?: "")
        tag.putString("svoexKind", card.kind)
        tag.putInt("svoexScoreValue", card.scoreValue)
        tag.putBoolean("svoexReviveable", card.reviveable)
        return stack
    }

    fun selectInteractionStack(selected: ItemStack, other: ItemStack): ItemStack =
        if (isDogTag(selected)) selected else if (isDogTag(other)) other else selected

    fun isDogTag(stack: ItemStack): Boolean = stack.item == dogTagItem()

    fun isFromAnotherMatch(stack: ItemStack): Boolean {
        val matchId = currentMatchId() ?: return false
        val tagMatchId = stack.tag?.getString("svoexMatchId")?.ifBlank { null } ?: return false
        return tagMatchId != matchId
    }

    fun deathId(stack: ItemStack): String? = stack.tag?.getString("svoexDeathId")?.ifBlank { null }

    fun fallbackCard(stack: ItemStack): ExtractionDeathCardState = ExtractionDeathCardState(
        deathId = deathId(stack) ?: UUID.randomUUID().toString(),
        ownerPlayerUuid = stack.tag?.getString("svoexOwnerPlayerUuid")?.ifBlank { null },
        ownerSquadId = stack.tag?.getString("svoexOwnerSquadId")?.ifBlank { null },
        kind = stack.tag?.getString("svoexKind")?.ifBlank { null } ?: "unknown",
        scoreValue = stack.tag?.getInt("svoexScoreValue")?.takeIf { it > 0 } ?: 1,
        reviveable = false,
    )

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
