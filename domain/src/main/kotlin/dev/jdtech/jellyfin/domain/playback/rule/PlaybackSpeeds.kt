package dev.jdtech.jellyfin.domain.playback.rule

import java.text.NumberFormat
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * CE (#1386): the playback speeds the player offers: the [PRESETS], and every [STEP] from [MIN] to
 * [MAX] (ADR 0005). Phone and TV both take them from here.
 *
 * A speed is always a whole number of hundredths, so a value reached in steps equals the preset of
 * the same speed: 0.95 + 0.05 is 1.
 */
object PlaybackSpeeds {
    const val MIN = 0.25f
    const val MAX = 3f
    const val STEP = 0.05f

    val PRESETS = listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 1.75f, 2f)

    private const val STEP_HUNDREDTHS = 5
    private const val MIN_HUNDREDTHS = 25
    private const val MAX_HUNDREDTHS = 300

    /** How many steps there are from [MIN] to [MAX]. */
    const val STEP_COUNT = (MAX_HUNDREDTHS - MIN_HUNDREDTHS) / STEP_HUNDREDTHS

    /** The offered speed closest to [speed]. */
    fun nearest(speed: Float): Float =
        fromHundredths((speed * 100 / STEP_HUNDREDTHS).roundToInt() * STEP_HUNDREDTHS)

    /** The offered speed one step below the one closest to [speed], or [MIN]. */
    fun slower(speed: Float): Float = fromHundredths(hundredths(nearest(speed)) - STEP_HUNDREDTHS)

    /** The offered speed one step above the one closest to [speed], or [MAX]. */
    fun faster(speed: Float): Float = fromHundredths(hundredths(nearest(speed)) + STEP_HUNDREDTHS)

    /**
     * The speed while the hold gesture is held: [held], or [playing] when that is faster already,
     * so holding never slows the film down.
     */
    fun whileHeld(playing: Float, held: Float): Float = maxOf(playing, held)

    /** The index in [PRESETS] of [speed], or -1 when it is a speed of the user's own. */
    fun presetIndex(speed: Float): Int = PRESETS.indexOfFirst {
        hundredths(it) == hundredths(speed)
    }

    /** The index in [PRESETS] of the preset closest to [speed]. */
    fun nearestPresetIndex(speed: Float): Int =
        PRESETS.indices.minBy { abs(hundredths(PRESETS[it]) - hundredths(speed)) }

    /**
     * [speed] as the user reads it, in [locale]'s number format: "1x", "1.1x", "1,25x", and the
     * language's own digits where it has them, as the rest of the player's numbers.
     */
    fun label(speed: Float, locale: Locale): String {
        val format = NumberFormat.getNumberInstance(locale).apply { maximumFractionDigits = 2 }
        return format.format(hundredths(speed) / 100.0) + "x"
    }

    private fun hundredths(speed: Float): Int = (speed * 100).roundToInt()

    private fun fromHundredths(hundredths: Int): Float =
        hundredths.coerceIn(MIN_HUNDREDTHS, MAX_HUNDREDTHS) / 100f
}
