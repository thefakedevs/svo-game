package ru.lavafrai.svogame.gameMod.extraction.kit

import com.mojang.logging.LogUtils
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.nbt.TagParser
import net.minecraft.resources.ResourceLocation
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.item.ItemStack
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.ConcurrentHashMap

object ExtractionKitService {
    private val logger = LogUtils.getLogger()
    private val kitIdPattern = Regex("^[a-z0-9_\\-]+$")
    private val kits = ConcurrentHashMap<String, ExtractionKitDefinition>()

    private var kitsPath: Path = Path.of("config", "svoex", "extraction", "kits")

    fun configure(path: String) {
        kitsPath = Path.of(path)
        ensureDefaults()
        reload()
    }

    fun reload() {
        ensureDefaults()
        kits.clear()
        Files.list(kitsPath).use { paths ->
            paths
                .filter { Files.isRegularFile(it) && (it.toString().endsWith(".yml") || it.toString().endsWith(".yaml")) }
                .forEach { file ->
                    runCatching {
                        val kit = parseKit(file)
                        kits[kit.id] = kit
                        logger.info("[SVOEX] Kit loaded kitId=${kit.id} path=${file.toAbsolutePath()}")
                    }.onFailure { error ->
                        logger.warn("[SVOEX] Kit load failed path=${file.toAbsolutePath()} error=${error.message}")
                    }
                }
        }
        logger.info("[SVOEX] Kits reloaded count=${kits.size} path=${kitsPath.toAbsolutePath()}")
    }

    fun kitIds(): Set<String> {
        ensureLoaded()
        return kits.keys
    }

    fun applyKit(player: ServerPlayer, kitId: String, clearInventory: Boolean = true): Boolean {
        ensureLoaded()
        val kit = kits[kitId]
        if (kit == null) {
            logger.warn("[SVOEX] Kit missing kitId=$kitId player=${player.uuid}")
            return false
        }

        if (clearInventory) player.inventory.clearContent()
        player.removeAllEffects()
        player.health = player.maxHealth
        player.foodData.setFoodLevel(20)
        player.foodData.setSaturation(5.0f)
        player.foodData.setExhaustion(0.0f)
        player.remainingFireTicks = 0
        player.fallDistance = 0.0f
        player.arrowCount = 0

        kit.items.forEach { entry ->
            val stack = createStack(entry)
            setSlot(player, entry.slot, stack)
        }
        player.inventory.setChanged()
        player.containerMenu.broadcastChanges()
        logger.info("[SVOEX] Kit applied kitId=$kitId player=${player.uuid} items=${kit.items.size}")
        return true
    }

    fun exportFromPlayer(player: ServerPlayer, kitId: String): Path {
        val normalizedId = kitId.trim().lowercase()
        require(normalizedId.isNotBlank()) { "Kit id must not be blank" }
        require(kitIdPattern.matches(normalizedId)) { "Kit id must match [a-z0-9_-]+" }

        ensureDefaults()
        val definition = captureKit(player, normalizedId)
        val target = kitsPath.resolve("$normalizedId.yml")
        Files.writeString(target, renderYaml(definition))
        kits[normalizedId] = definition
        logger.info("[SVOEX] Kit exported kitId=$normalizedId player=${player.uuid} path=${target.toAbsolutePath()}")
        return target
    }

    private fun ensureLoaded() {
        if (kits.isEmpty()) reload()
    }

    private fun ensureDefaults() {
        Files.createDirectories(kitsPath)
        writeDefaultIfMissing("extraction_start.yml", DEFAULT_START_KIT)
        writeDefaultIfMissing("extraction_revive.yml", DEFAULT_REVIVE_KIT)
    }

    private fun writeDefaultIfMissing(fileName: String, content: String) {
        val target = kitsPath.resolve(fileName)
        if (!Files.exists(target)) {
            Files.writeString(target, content.trimStart())
            logger.info("[SVOEX] Default kit created path=${target.toAbsolutePath()}")
        }
    }

    private fun parseKit(file: Path): ExtractionKitDefinition {
        val lines = Files.readAllLines(file)
        val id = findScalar(lines, "id")?.trim()?.ifBlank { null }
            ?: file.fileName.toString().substringBeforeLast('.')
        val displayName = unquote(findScalar(lines, "displayName") ?: id)
        val items = mutableListOf<ExtractionKitItemEntry>()

        var index = 0
        while (index < lines.size) {
            val trimmed = lines[index].trim()
            if (!trimmed.startsWith("- slot:")) {
                index++
                continue
            }

            val values = linkedMapOf<String, String>()
            values["slot"] = trimmed.substringAfter(":").trim()
            index++
            while (index < lines.size) {
                val line = lines[index]
                val inner = line.trim()
                if (inner.startsWith("- slot:")) break
                if (inner.startsWith("item:")) values["item"] = inner.substringAfter(":").trim()
                if (inner.startsWith("count:")) values["count"] = inner.substringAfter(":").trim()
                if (inner.startsWith("nbt:")) {
                    val nbtLines = mutableListOf<String>()
                    index++
                    while (index < lines.size && !lines[index].trim().startsWith("- slot:")) {
                        nbtLines += lines[index].removePrefix("      ")
                        index++
                    }
                    values["nbt"] = nbtLines.joinToString("\n").trim().ifBlank { "" }
                    continue
                }
                index++
            }

            items += ExtractionKitItemEntry(
                slot = ExtractionKitSlot.parse(values["slot"] ?: error("Kit item entry is missing slot")),
                itemId = values["item"] ?: error("Kit item entry is missing item"),
                count = values["count"]?.toIntOrNull()?.coerceAtLeast(1) ?: 1,
                nbt = values["nbt"]?.ifBlank { null },
            )
        }

        return ExtractionKitDefinition(id = id, displayName = displayName, items = items)
    }

    private fun findScalar(lines: List<String>, key: String): String? {
        return lines.firstOrNull { it.trimStart().startsWith("$key:") }
            ?.substringAfter(":")
            ?.trim()
    }

    private fun unquote(value: String): String {
        val trimmed = value.trim()
        return when {
            trimmed.length >= 2 && trimmed.first() == '"' && trimmed.last() == '"' -> trimmed.drop(1).dropLast(1)
            trimmed.length >= 2 && trimmed.first() == '\'' && trimmed.last() == '\'' -> trimmed.drop(1).dropLast(1).replace("''", "'")
            else -> trimmed
        }
    }

    private fun createStack(entry: ExtractionKitItemEntry): ItemStack {
        val key = ResourceLocation.tryParse(entry.itemId)
            ?: throw IllegalArgumentException("Invalid item id '${entry.itemId}'")
        val item = BuiltInRegistries.ITEM.get(key)
        if (item == BuiltInRegistries.ITEM.get(ResourceLocation("minecraft", "air")) && entry.itemId != "minecraft:air") {
            throw IllegalArgumentException("Unknown item '${entry.itemId}'")
        }
        val stack = ItemStack(item, entry.count)
        entry.nbt?.let { stack.tag = TagParser.parseTag(it) }
        return stack
    }

    private fun setSlot(player: ServerPlayer, slot: ExtractionKitSlot, stack: ItemStack) {
        when (slot) {
            is ExtractionKitSlot.Hotbar -> player.inventory.items[slot.index] = stack
            is ExtractionKitSlot.MainInventory -> player.inventory.items[slot.index + 9] = stack
            ExtractionKitSlot.Offhand -> player.inventory.offhand[0] = stack
            ExtractionKitSlot.ArmorHead -> player.inventory.armor[3] = stack
            ExtractionKitSlot.ArmorChest -> player.inventory.armor[2] = stack
            ExtractionKitSlot.ArmorLegs -> player.inventory.armor[1] = stack
            ExtractionKitSlot.ArmorFeet -> player.inventory.armor[0] = stack
        }
    }

    private fun captureKit(player: ServerPlayer, kitId: String): ExtractionKitDefinition {
        val entries = mutableListOf<ExtractionKitItemEntry>()
        for (index in 0..8) captureSlot(entries, ExtractionKitSlot.Hotbar(index), player.inventory.items[index])
        for (index in 0..26) captureSlot(entries, ExtractionKitSlot.MainInventory(index), player.inventory.items[index + 9])
        captureSlot(entries, ExtractionKitSlot.ArmorHead, player.inventory.armor[3])
        captureSlot(entries, ExtractionKitSlot.ArmorChest, player.inventory.armor[2])
        captureSlot(entries, ExtractionKitSlot.ArmorLegs, player.inventory.armor[1])
        captureSlot(entries, ExtractionKitSlot.ArmorFeet, player.inventory.armor[0])
        captureSlot(entries, ExtractionKitSlot.Offhand, player.inventory.offhand[0])
        return ExtractionKitDefinition(kitId, kitId, entries)
    }

    private fun captureSlot(entries: MutableList<ExtractionKitItemEntry>, slot: ExtractionKitSlot, stack: ItemStack) {
        if (stack.isEmpty) return
        entries += ExtractionKitItemEntry(
            slot = slot,
            itemId = BuiltInRegistries.ITEM.getKey(stack.item).toString(),
            count = stack.count,
            nbt = stack.tag?.toString(),
        )
    }

    private fun renderYaml(definition: ExtractionKitDefinition): String = buildString {
        append("id: ").append(definition.id).append('\n')
        append("displayName: ").append(yamlQuote(definition.displayName)).append('\n')
        if (definition.items.isEmpty()) {
            append("items: []\n")
            return@buildString
        }
        append("items:\n")
        definition.items.forEach { item ->
            append("  - slot: ").append(slotToYaml(item.slot)).append('\n')
            append("    item: ").append(item.itemId).append('\n')
            append("    count: ").append(item.count).append('\n')
            if (!item.nbt.isNullOrBlank()) {
                append("    nbt: |-\n")
                item.nbt.lines().forEach { line -> append("      ").append(line).append('\n') }
            }
        }
    }

    private fun slotToYaml(slot: ExtractionKitSlot): String = when (slot) {
        is ExtractionKitSlot.Hotbar -> "hotbar.${slot.index}"
        is ExtractionKitSlot.MainInventory -> "inventory.${slot.index}"
        ExtractionKitSlot.ArmorHead -> "armor.head"
        ExtractionKitSlot.ArmorChest -> "armor.chest"
        ExtractionKitSlot.ArmorLegs -> "armor.legs"
        ExtractionKitSlot.ArmorFeet -> "armor.feet"
        ExtractionKitSlot.Offhand -> "offhand"
    }

    private fun yamlQuote(value: String): String = "'${value.replace("'", "''")}'"

    private const val DEFAULT_START_KIT = """
id: extraction_start
displayName: "Extraction Start Kit"
items:
  - slot: hotbar.0
    item: minecraft:iron_sword
    count: 1
  - slot: hotbar.1
    item: minecraft:bread
    count: 8
  - slot: hotbar.8
    item: minecraft:arrow
    count: 16
"""

    private const val DEFAULT_REVIVE_KIT = """
id: extraction_revive
displayName: "Extraction Revive Kit"
items:
  - slot: hotbar.0
    item: minecraft:stone_sword
    count: 1
  - slot: hotbar.1
    item: minecraft:bread
    count: 4
"""
}

data class ExtractionKitDefinition(
    val id: String,
    val displayName: String,
    val items: List<ExtractionKitItemEntry>,
)

data class ExtractionKitItemEntry(
    val slot: ExtractionKitSlot,
    val itemId: String,
    val count: Int,
    val nbt: String?,
)

sealed interface ExtractionKitSlot {
    data class Hotbar(val index: Int) : ExtractionKitSlot
    data class MainInventory(val index: Int) : ExtractionKitSlot
    data object ArmorHead : ExtractionKitSlot
    data object ArmorChest : ExtractionKitSlot
    data object ArmorLegs : ExtractionKitSlot
    data object ArmorFeet : ExtractionKitSlot
    data object Offhand : ExtractionKitSlot

    companion object {
        fun parse(raw: String): ExtractionKitSlot {
            val normalized = raw.trim().lowercase()
            return when {
                normalized.startsWith("hotbar.") -> Hotbar(normalized.substringAfter('.').toInt().coerceIn(0, 8))
                normalized.startsWith("inventory.") -> MainInventory(normalized.substringAfter('.').toInt().coerceIn(0, 26))
                normalized == "armor.head" -> ArmorHead
                normalized == "armor.chest" -> ArmorChest
                normalized == "armor.legs" -> ArmorLegs
                normalized == "armor.feet" -> ArmorFeet
                normalized == "offhand" -> Offhand
                else -> throw IllegalArgumentException("Unknown kit slot '$raw'")
            }
        }
    }
}
