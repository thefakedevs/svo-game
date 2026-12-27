package dev.svocraft.test

import com.mojang.blaze3d.platform.NativeImage
import kotlin.math.abs

/** Compare layers on one frame. Inspect the panel above the centre separately from the legacy wallet. */
internal object PixelAudit {
    data class Result(val flag: Int, val cash: Int, val overlap: Int, val baseline: Int) {
        override fun toString() = "$flag\t$cash\t$overlap\t$baseline"

        fun expected(hidden: Boolean, hotbar: Boolean): Boolean = when {
            hidden -> cash < 10 && flag < 10
            hotbar -> cash >= 20
            else -> cash >= 20 && flag >= 15
        }
    }

    /** A colored HUD can still be drawn over a missing street. Check contrast in the scene itself. */
    fun streetVisible(image: NativeImage): Boolean {
        var n = 0
        var sum = 0.0
        var squares = 0.0
        for (x in image.width/8 until 7*image.width/8 step 4) {
            for (y in image.height/4 until 3*image.height/4 step 4) {
                val color = image.getPixelRGBA(x, y)
                val luma = .299 * (color and 255) + .587 * (color shr 8 and 255) + .114 * (color shr 16 and 255)
                n++
                sum += luma
                squares += luma * luma
            }
        }
        val mean = sum / n
        return squares / n - mean * mean >= 21 * 21
    }

    fun hasPicture(image: NativeImage): Boolean {
        var visible = 0
        for (x in 0 until image.width step 25) for (y in 0 until image.height step 25) {
            if (image.getPixelRGBA(x,y) and 0xffffff != 0 && ++visible >= 100) return true
        }
        return false
    }

    fun measure(final: NativeImage, world: NativeImage?, other: NativeImage?, hotbar: Boolean): Result {
        var flag = 0
        var cash = 0
        var overlap = if (world == null || other == null || hotbar) -1 else 0
        var baseline = 0
        val w = final.width
        val h = final.height
        val cashColor = if (hotbar) 0x7987FF else 0xABE3A3
        for (y in 0 until h) for (x in 0 until w) {
            if (x in w * 32 / 100..w * 68 / 100 && !hotbar) continue
            if (y > h / 2 && !hotbar) continue
            val pixel = final.getPixelRGBA(x,y) and 0xffffff
            if (pixel == 0x59DBFF) flag++
            if (close(pixel, cashColor, 4)) cash++
            if (other == null || world == null || hotbar) continue
            val base = other.getPixelRGBA(x,y)
            if (close(world.getPixelRGBA(x,y),base,42)) continue
            baseline++
            if (!close(base,pixel,30)) overlap++
        }
        return Result(flag, cash, overlap, baseline)
    }

    private fun close(a: Int,b: Int, tolerance: Int): Boolean {
        for (shift in 0..16 step 8) if (abs(((a ushr shift) and 255) - ((b ushr shift) and 255)) > tolerance) return false
        return true
    }
}
