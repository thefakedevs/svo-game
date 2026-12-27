package ru.lavafrai.svogame.gameMod.trigger.client

import net.neoforged.neoforge.common.ModConfigSpec

object TriggerHudSettings {
    enum class Layout { COLUMNS, ROWS, COMPACT }
    enum class Highlight { CARD, FRAME }
    private val builder = ModConfigSpec.Builder()
    val layout = builder.comment("Trigger panel style. Change in game with /svohud columns, rows or compact.")
        .defineEnum("layout", Layout.COLUMNS)
    val highlight = builder.comment("How to mark your own zone on the team panel. /svohud zone card or frame.")
        .defineEnum("highlight", Highlight.FRAME)
    val spec: ModConfigSpec = builder.build()
}
