package ru.lavafrai.svogame.gameMod.svoex.loot

import ru.lavafrai.svogame.gameMod.svoex.content.SvoexContent
import com.mojang.logging.LogUtils
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import net.minecraft.network.chat.Component
import net.minecraft.resources.ResourceLocation
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraftforge.registries.ForgeRegistries
import java.io.File
import java.util.UUID
import java.util.Random

object ExtractionLootService {
    private val logger = LogUtils.getLogger()
    private val json = Json {
        prettyPrint = true
        ignoreUnknownKeys = true
        isLenient = true
    }

    private val lootTablesDir = File("config/svoex/extraction/loot_tables")

    @Volatile
    private var cachedTables: Map<String, ExtractionLootTableFile>? = null

    fun loadLootTables(): Map<String, ExtractionLootTableFile> {
        cachedTables?.let { return it }
        ensureDefaultConfig()
        val loaded = lootTablesDir.listFiles { file -> file.isFile && file.extension == "json" }
            ?.mapNotNull { file ->
                runCatching {
                    val table = json.decodeFromString(ExtractionLootTableFile.serializer(), file.readText())
                    table.id to table
                }.getOrElse { error ->
                    logger.warn("[SVOEX] Loot table load failed path=${file.path} error=${error.message}")
                    null
                }
            }
            ?.toMap()
            ?: emptyMap()
        cachedTables = loaded
        logger.info("[SVOEX] Loot tables loaded count=${loaded.size}")
        return loaded
    }

    fun reload() {
        cachedTables = null
        loadLootTables()
    }

    fun generateForContainer(
        blockEntity: LootContainerBlockEntity,
        matchSeed: Long,
    ): ExtractionLootGenerationResult {
        if (blockEntity.lootGenerated) {
            return ExtractionLootGenerationResult(
                generatedNow = false,
                lootTableId = blockEntity.lootTableId,
                generatedStacks = blockEntity.nonEmptyContainerItems(),
            )
        }

        val lootTableId = blockEntity.lootTableId.ifBlank { LootContainerBlockEntity.DEFAULT_LOOT_TABLE_ID }
        val table = loadLootTables()[lootTableId]
        if (table == null) {
            logger.warn("[SVOEX] Container loot skipped reason=unknown_loot_table indexedId=${containerSeedId(blockEntity)} lootTableId=$lootTableId")
            blockEntity.lootGenerated = true
            blockEntity.setChanged()
            return ExtractionLootGenerationResult(true, lootTableId, 0)
        }

        val random = Random(seed(matchSeed, containerSeedId(blockEntity), table.id))
        val generated = mutableListOf<ItemStack>()
        repeat(table.rolls.coerceAtLeast(0)) {
            pickEntry(table.entries, random)?.let { entry ->
                val specialStack = createSpecialStack(entry)
                if (specialStack != null) {
                    generated += specialStack
                    return@let
                }
                val item = ForgeRegistries.ITEMS.getValue(ResourceLocation(entry.item))
                if (item != null && item != Items.AIR) {
                    val min = entry.minCount.coerceAtLeast(1)
                    val max = entry.maxCount.coerceAtLeast(min)
                    val count = if (max == min) min else min + random.nextInt(max - min + 1)
                    val stack = ItemStack(item)
                    stack.count = count.coerceAtMost(stack.maxStackSize)
                    generated += stack
                }
            }
        }

        blockEntity.addLootStacks(generated, random)
        blockEntity.lootGenerated = true
        blockEntity.setChanged()
        return ExtractionLootGenerationResult(true, table.id, generated.size)
    }

    fun simulate(tableId: String, runs: Int): Map<String, Int> {
        val table = loadLootTables()[tableId] ?: return emptyMap()
        val totals = linkedMapOf<String, Int>()
        val random = Random(tableId.hashCode().toLong())
        repeat(runs.coerceAtLeast(0)) {
            repeat(table.rolls.coerceAtLeast(0)) {
                val entry = pickEntry(table.entries, random)
                if (entry != null) {
                    val min = entry.minCount.coerceAtLeast(1)
                    val max = entry.maxCount.coerceAtLeast(min)
                    val count = if (max == min) min else min + random.nextInt(max - min + 1)
                    totals[entry.item] = (totals[entry.item] ?: 0) + count
                }
            }
        }
        return totals
    }

    private fun pickEntry(entries: List<ExtractionLootEntry>, random: Random): ExtractionLootEntry? {
        val valid = entries.filter { it.weight > 0 }
        val total = valid.sumOf { it.weight }
        if (total <= 0) return null
        var roll = random.nextInt(total)
        for (entry in valid) {
            roll -= entry.weight
            if (roll < 0) return entry
        }
        return valid.lastOrNull()
    }

    private fun containerSeedId(blockEntity: LootContainerBlockEntity): String {
        val levelId = blockEntity.level?.dimension()?.location()?.toString() ?: "minecraft:overworld"
        val pos = blockEntity.blockPos
        return "$levelId:${pos.x}:${pos.y}:${pos.z}"
    }

    private fun seed(matchSeed: Long, containerId: String, lootTableId: String): Long {
        var value = matchSeed
        value = value * 31 + containerId.hashCode()
        value = value * 31 + lootTableId.hashCode()
        return value
    }

    private fun createSpecialStack(entry: ExtractionLootEntry): ItemStack? {
        return when (entry.item) {
            "svoex:intel_map_fragment" -> {
                val stack = ItemStack(SvoexContent.INTEL_MAP_FRAGMENT.get())
                stack.getOrCreateTag().putString("svoexReveal", "loot")
                stack.setHoverName(Component.literal("SVOEX Intel [loot]"))
                stack
            }
            "svoex:dog_tag" -> {
                val stack = ItemStack(SvoexContent.DOG_TAG.get())
                val tag = stack.getOrCreateTag()
                tag.putInt("CustomModelData", 1300)
                tag.putString("svoexItem", "dog_tag")
                tag.putString("svoexDeathId", UUID.randomUUID().toString())
                tag.putString("svoexKind", "unknown")
                tag.putInt("svoexScoreValue", 1)
                tag.putBoolean("svoexReviveable", false)
                stack.setHoverName(Component.literal("SVOEX Unknown Dog Tag"))
                stack
            }
            else -> null
        }
    }

    private fun ensureDefaultConfig() {
        if (!lootTablesDir.exists()) lootTablesDir.mkdirs()
        defaultLootTables().forEach { table ->
            val file = File(lootTablesDir, "${table.id}.json")
            if (!file.exists()) file.writeText(json.encodeToString(table))
        }
    }

    private fun defaultLootTables(): List<ExtractionLootTableFile> {
        return listOf(
            ExtractionLootTableFile(
                id = "common_t1",
                rolls = 4,
                entries = listOf(
                    ExtractionLootEntry("minecraft:bread", weight = 40, minCount = 1, maxCount = 4),
                    ExtractionLootEntry("minecraft:iron_ingot", weight = 20, minCount = 1, maxCount = 3),
                    ExtractionLootEntry("minecraft:coal", weight = 30, minCount = 2, maxCount = 8),
                    ExtractionLootEntry("minecraft:arrow", weight = 10, minCount = 4, maxCount = 12),
                ),
            ),
            ExtractionLootTableFile(
                id = "medical_t1",
                rolls = 4,
                entries = listOf(
                    ExtractionLootEntry("minecraft:golden_apple", weight = 5, minCount = 1, maxCount = 1),
                    ExtractionLootEntry("minecraft:apple", weight = 25, minCount = 2, maxCount = 5),
                    ExtractionLootEntry("minecraft:honey_bottle", weight = 20, minCount = 1, maxCount = 3),
                    ExtractionLootEntry("minecraft:bread", weight = 30, minCount = 2, maxCount = 4),
                ),
            ),
            ExtractionLootTableFile(
                id = "military_t1",
                rolls = 4,
                entries = listOf(
                    ExtractionLootEntry("minecraft:iron_sword", weight = 8, minCount = 1, maxCount = 1),
                    ExtractionLootEntry("minecraft:crossbow", weight = 8, minCount = 1, maxCount = 1),
                    ExtractionLootEntry("minecraft:arrow", weight = 35, minCount = 8, maxCount = 24),
                    ExtractionLootEntry("minecraft:iron_ingot", weight = 20, minCount = 2, maxCount = 5),
                ),
            ),
            ExtractionLootTableFile(
                id = "military_t2",
                rolls = 5,
                entries = listOf(
                    ExtractionLootEntry("minecraft:diamond_sword", weight = 3, minCount = 1, maxCount = 1),
                    ExtractionLootEntry("minecraft:shield", weight = 12, minCount = 1, maxCount = 1),
                    ExtractionLootEntry("minecraft:crossbow", weight = 14, minCount = 1, maxCount = 1),
                    ExtractionLootEntry("minecraft:arrow", weight = 35, minCount = 16, maxCount = 32),
                    ExtractionLootEntry("minecraft:golden_apple", weight = 8, minCount = 1, maxCount = 2),
                ),
            ),
            ExtractionLootTableFile(
                id = "technical_t1",
                rolls = 4,
                entries = listOf(
                    ExtractionLootEntry("minecraft:redstone", weight = 30, minCount = 4, maxCount = 12),
                    ExtractionLootEntry("minecraft:iron_ingot", weight = 25, minCount = 2, maxCount = 6),
                    ExtractionLootEntry("minecraft:copper_ingot", weight = 25, minCount = 3, maxCount = 9),
                    ExtractionLootEntry("minecraft:repeater", weight = 8, minCount = 1, maxCount = 2),
                ),
            ),
            ExtractionLootTableFile(
                id = "intel_t1",
                rolls = 3,
                entries = listOf(
                    ExtractionLootEntry("svoex:intel_map_fragment", weight = 30, minCount = 1, maxCount = 1),
                    ExtractionLootEntry("minecraft:paper", weight = 35, minCount = 2, maxCount = 8),
                    ExtractionLootEntry("minecraft:compass", weight = 10, minCount = 1, maxCount = 1),
                ),
            ),
            ExtractionLootTableFile(
                id = "rare_cache",
                rolls = 5,
                entries = listOf(
                    ExtractionLootEntry("minecraft:diamond", weight = 12, minCount = 1, maxCount = 3),
                    ExtractionLootEntry("minecraft:emerald", weight = 18, minCount = 2, maxCount = 6),
                    ExtractionLootEntry("minecraft:golden_apple", weight = 12, minCount = 1, maxCount = 2),
                    ExtractionLootEntry("minecraft:netherite_scrap", weight = 2, minCount = 1, maxCount = 1),
                    ExtractionLootEntry("svoex:intel_map_fragment", weight = 10, minCount = 1, maxCount = 1),
                    ExtractionLootEntry("svoex:dog_tag", weight = 4, minCount = 1, maxCount = 1),
                ),
            ),
        )
    }
}
