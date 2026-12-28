package mon.launcher.core

/** How much help the clock, date and weather need to be readable on a photo: 0 on a dark one, 1 on a very light one. */
object ClockShade {
    /** [pixels] is the blurred photo behind them, as ARGB rows of [width]. */
    fun of(pixels: IntArray, width: Int): Float {
        // The lightest parts decide: text that is only half readable doesn't help.
        val lightest = photoParts(pixels, width).map { it.brightness }.sortedDescending().take(4)
        return if (lightest.isEmpty()) 0f else ramp(lightest.average(), 0.38, 0.75).toFloat()
    }
}
