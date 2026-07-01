package ru.lavafrai.svogame.gameMod.common.map

import kotlin.math.abs

object RoofDetector {
    fun apply(data: MapRenderData) {
        val visited = BooleanArray(data.width * data.height)
        for (y in 0 until data.height) {
            for (x in 0 until data.width) {
                val index = data.index(x, y)
                val sample = data.samples[index]
                val manmade = neighborhoodManmadeScore(data, x, y)
                val flatness = flatnessScore(data, x, y)
                val slope = slopeCoherenceScore(data, x, y)
                val flatScore = sample.materialScore * 0.45f + sample.roofMaterialScore * 0.25f + manmade * 0.2f + flatness * 0.1f
                val pitchedScore = sample.roofMaterialScore * 0.45f + manmade * 0.2f + slope * 0.35f
                when {
                    flatScore >= 0.68f && flatness >= 0.45f -> data.flatRoofMask[index] = true
                    pitchedScore >= 0.62f && sample.roofMaterialScore >= 0.55f -> data.pitchedRoofMask[index] = true
                }
                data.roofMask[index] = data.flatRoofMask[index] || data.pitchedRoofMask[index]
            }
        }
        filterComponents(data, visited)
    }

    private fun filterComponents(data: MapRenderData, visited: BooleanArray) {
        val queue = ArrayDeque<Int>()
        val component = mutableListOf<Int>()
        for (start in data.roofMask.indices) {
            if (!data.roofMask[start] || visited[start]) continue
            queue.clear()
            component.clear()
            visited[start] = true
            queue.add(start)
            var pitchedScore = 0
            while (queue.isNotEmpty()) {
                val current = queue.removeFirst()
                component += current
                if (data.pitchedRoofMask[current]) pitchedScore++
                val x = current % data.width
                val y = current / data.width
                forEachNeighbor(data, x, y) { neighbor ->
                    if (data.roofMask[neighbor] && !visited[neighbor]) {
                        visited[neighbor] = true
                        queue.add(neighbor)
                    }
                }
            }
            val keep = component.size >= 6 || (component.size >= 2 && pitchedScore >= component.size / 2)
            if (!keep) {
                component.forEach { index ->
                    data.roofMask[index] = false
                    data.flatRoofMask[index] = false
                    data.pitchedRoofMask[index] = false
                }
            }
        }
    }

    private fun neighborhoodManmadeScore(data: MapRenderData, x: Int, y: Int): Float {
        var total = 0
        var manmade = 0
        for (dy in -2..2) for (dx in -2..2) {
            val nx = x + dx
            val ny = y + dy
            if (nx !in 0 until data.width || ny !in 0 until data.height) continue
            total++
            when (data.surfaceClasses[data.index(nx, ny)]) {
                SurfaceClass.BUILDING, SurfaceClass.ROAD, SurfaceClass.RAIL -> manmade++
                else -> Unit
            }
        }
        return if (total == 0) 0f else manmade.toFloat() / total.toFloat()
    }

    private fun flatnessScore(data: MapRenderData, x: Int, y: Int): Float {
        val center = data.heightAt(x, y)
        var total = 0
        var close = 0
        for (dy in -1..1) for (dx in -1..1) {
            val nx = x + dx
            val ny = y + dy
            if (nx !in 0 until data.width || ny !in 0 until data.height) continue
            total++
            if (abs(data.heightAt(nx, ny) - center) <= 1) close++
        }
        return if (total == 0) 0f else close.toFloat() / total.toFloat()
    }

    private fun slopeCoherenceScore(data: MapRenderData, x: Int, y: Int): Float {
        val center = data.heightAt(x, y)
        var slopeNeighbors = 0
        var sampled = 0
        for (dy in -1..1) for (dx in -1..1) {
            if (dx == 0 && dy == 0) continue
            val nx = x + dx
            val ny = y + dy
            if (nx !in 0 until data.width || ny !in 0 until data.height) continue
            sampled++
            val delta = abs(data.heightAt(nx, ny) - center)
            if (delta in 1..3) slopeNeighbors++
        }
        return if (sampled == 0) 0f else slopeNeighbors.toFloat() / sampled.toFloat()
    }

    private fun forEachNeighbor(data: MapRenderData, x: Int, y: Int, visit: (Int) -> Unit) {
        val neighbors = arrayOf(x - 1 to y, x + 1 to y, x to y - 1, x to y + 1)
        neighbors.forEach { (nx, ny) -> if (nx in 0 until data.width && ny in 0 until data.height) visit(data.index(nx, ny)) }
    }
}
