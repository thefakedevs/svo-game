package ru.lavafrai.svogame.gameMod.indexed

/** Marker for blocks that must be tracked in the world-level indexed block registry. */
interface IndexedBlockProvider {
    val indexedBlockType: String
}
