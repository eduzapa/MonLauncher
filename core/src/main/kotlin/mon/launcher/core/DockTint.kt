package mon.launcher.core

import kotlin.math.sqrt

/** How much the dock's glass is darkened, from 0 to 1. More over a bright or busy photo, so the logos stay easy to read. */
object DockTint {
    /** Over a dark, calm photo, or no photo. */
    const val LIGHTEST = 0.18f
    private const val DARKEST = 0.60f

    /** [pixels] is the blurred photo behind the dock, as ARGB rows of [width]. */
    fun of(pixels: IntArray, width: Int): Float {
        val parts = photoParts(pixels, width).ifEmpty { return LIGHTEST }
        val brightness = parts.map { it.brightness }.average()
        val detail = parts.map { it.detail }.average()
        val tint = LIGHTEST + 0.34 * ramp(brightness, 0.30, 0.75) + 0.26 * ramp(detail, 0.025, 0.09)
        return tint.toFloat().coerceAtMost(DARKEST)
    }
}

/** One of the parts of a photo, from left to right. Both go from 0 to 1. */
internal class PhotoPart(val brightness: Double, val detail: Double)

/** Measured in parts, so one side being brighter than the other doesn't count as detail. */
internal fun photoParts(pixels: IntArray, width: Int, count: Int = 10): List<PhotoPart> {
    val height = pixels.size / width
    val partWidth = width / count
    if (height == 0 || partWidth == 0) return emptyList()
    return List(count) { part ->
        var sum = 0.0
        var squares = 0.0
        for (y in 0 until height) for (x in part * partWidth until (part + 1) * partWidth) {
            val light = lightness(pixels[y * width + x])
            sum += light
            squares += light * light
        }
        val mean = sum / (height * partWidth)
        PhotoPart(mean, sqrt((squares / (height * partWidth) - mean * mean).coerceAtLeast(0.0)))
    }
}

private fun lightness(argb: Int) =
    (0.299 * (argb shr 16 and 0xFF) + 0.587 * (argb shr 8 and 0xFF) + 0.114 * (argb and 0xFF)) / 255

/** 0 up to [from], 1 from [to] on. */
internal fun ramp(value: Double, from: Double, to: Double) = ((value - from) / (to - from)).coerceIn(0.0, 1.0)
