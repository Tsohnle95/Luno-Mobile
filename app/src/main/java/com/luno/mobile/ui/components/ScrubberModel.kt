package com.luno.mobile.ui.components

import kotlin.math.abs
import kotlin.math.floor

/**
 * Gesture and formatting model for [ScrubBar].
 *
 * Kept free of Compose imports so the scrub-rate mapping, axis intent, and the
 * anchor updates that keep gear changes from jumping the playhead can be tested
 * on the JVM.
 */

/** Rate multipliers, from normal scrubbing to the finest precision stage. */
private val SCRUB_RATE_MULTIPLIERS = floatArrayOf(1f, 0.5f, 0.25f, 0.125f, 1f / 64f)

private val SCRUB_RATE_LABELS = arrayOf("1×", "½×", "¼×", "⅛×", "FINE")

private val SCRUB_RATE_DESCRIPTIONS = arrayOf(
    "Normal speed",
    "Half speed",
    "Quarter speed",
    "Eighth speed",
    "Fine speed"
)

/**
 * Upward travel needed to enter each rate level, in dp. The first entry is a
 * dead zone so a normal horizontal drag does not accidentally slow down.
 * The levels are spaced far enough apart to be distinguishable by thumb travel
 * on a phone without reaching the top of the screen.
 */
private val SCRUB_RATE_LIFT_THRESHOLDS_DP = floatArrayOf(0f, 24f, 56f, 92f, 128f)

/** Extra travel required before returning to a faster level. */
private const val SCRUB_RATE_HYSTERESIS_DP = 8f

internal val SCRUB_RATE_MAX_LEVEL: Int get() = SCRUB_RATE_MULTIPLIERS.lastIndex

/**
 * Returns the rate level for an upward lift, applying hysteresis around the
 * thresholds so a finger hovering on a boundary cannot flicker between rates.
 */
internal fun scrubRateLevelForLift(liftDp: Float, currentLevel: Int): Int {
    var level = currentLevel.coerceIn(0, SCRUB_RATE_MAX_LEVEL)
    while (level < SCRUB_RATE_MAX_LEVEL && liftDp >= SCRUB_RATE_LIFT_THRESHOLDS_DP[level + 1]) {
        level++
    }
    while (level > 0 && liftDp < SCRUB_RATE_LIFT_THRESHOLDS_DP[level] - SCRUB_RATE_HYSTERESIS_DP) {
        level--
    }
    return level
}

internal fun scrubRateMultiplier(level: Int): Float =
    SCRUB_RATE_MULTIPLIERS[level.coerceIn(0, SCRUB_RATE_MAX_LEVEL)]

internal fun scrubRateLabel(level: Int): String =
    SCRUB_RATE_LABELS[level.coerceIn(0, SCRUB_RATE_MAX_LEVEL)]

internal fun scrubRateDescription(level: Int): String =
    SCRUB_RATE_DESCRIPTIONS[level.coerceIn(0, SCRUB_RATE_MAX_LEVEL)]

/** Maps a horizontal touch position to a playhead position. */
internal fun scrubPositionForX(xPx: Float, trackWidthPx: Float, durationMs: Long): Float {
    if (trackWidthPx <= 0f || durationMs <= 0L) return 0f
    val fraction = (xPx / trackWidthPx).coerceIn(0f, 1f)
    return fraction * durationMs
}

/**
 * Commits scrubs on exact seconds. Truncating (rather than rounding) matches the
 * elapsed label, so grabbing the thumb at 47:33.6 previews 47:33 instead of
 * visibly jumping to the next second before the finger has moved.
 */
internal fun snapScrubPositionMs(positionMs: Float): Long =
    floor(positionMs.coerceAtLeast(0f) / 1000f).toLong() * 1000L

internal data class ScrubMotion(
    val positionMs: Float,
    val rateLevel: Int,
    val rateChanged: Boolean
)

/**
 * Accumulates one horizontal scrub gesture.
 *
 * Position is advanced per approved horizontal delta using the current rate.
 * Every move re-anchors at the pointer, so entering or leaving a slower rate
 * never makes the playhead jump: the next delta starts from where the thumb is.
 */
internal class ScrubGestureState(
    private val durationMs: Long,
    private val trackWidthPx: Float,
    startXPx: Float,
    initialPositionMs: Float? = null
) {
    var rateLevel: Int = 0
        private set

    var positionMs: Float = (initialPositionMs
        ?: scrubPositionForX(startXPx, trackWidthPx, durationMs))
        .coerceIn(0f, durationMs.toFloat())
        private set

    private var anchorXPx: Float = startXPx
    private var anchorMs: Float = positionMs

    fun moveTo(xPx: Float, liftDp: Float): ScrubMotion {
        val previousLevel = rateLevel
        rateLevel = scrubRateLevelForLift(liftDp, previousLevel)

        val deltaFraction = if (trackWidthPx > 0f) {
            (xPx - anchorXPx) / trackWidthPx
        } else {
            0f
        }
        positionMs = (anchorMs + deltaFraction * durationMs * scrubRateMultiplier(rateLevel))
            .coerceIn(0f, durationMs.toFloat())
        anchorXPx = xPx
        anchorMs = positionMs

        return ScrubMotion(
            positionMs = positionMs,
            rateLevel = rateLevel,
            rateChanged = rateLevel != previousLevel
        )
    }
}

internal enum class ScrubAxis { Undecided, Horizontal, Vertical }

/**
 * Decides whether finger movement is a seek or a gear change.
 *
 * A deliberate lift is predominantly vertical, so horizontal deltas are
 * rejected while the finger is moving up or down. This is what keeps a few
 * pixels of sideways drift during the lift from skipping seconds (or minutes)
 * of a long track. Seeking resumes on a clear horizontal move or shortly after
 * the vertical movement stops.
 */
internal class ScrubAxisTracker(
    private val engageSlopPx: Float,
    private val verticalQuietMs: Long = 60L
) {
    var axis: ScrubAxis = ScrubAxis.Undecided
        private set

    private var lastVerticalEventMs = Long.MIN_VALUE / 2
    private var pendingDxPx = 0f
    private var pendingDyPx = 0f

    /** @return whether the current horizontal delta should move the playhead. */
    fun onMove(dxPx: Float, dyPx: Float, eventTimeMs: Long): Boolean {
        val absDx = abs(dxPx)
        val absDy = abs(dyPx)
        if (absDy >= VERTICAL_ACTIVITY_PX) lastVerticalEventMs = eventTimeMs

        when (axis) {
            ScrubAxis.Undecided -> {
                pendingDxPx += dxPx
                pendingDyPx += dyPx
                val totalDx = abs(pendingDxPx)
                val totalDy = abs(pendingDyPx)
                if (totalDx >= engageSlopPx && totalDx > totalDy * AXIS_DOMINANCE) {
                    axis = ScrubAxis.Horizontal
                } else if (totalDy >= engageSlopPx && totalDy > totalDx * AXIS_DOMINANCE) {
                    axis = ScrubAxis.Vertical
                }
            }

            ScrubAxis.Vertical -> {
                val clearHorizontal = absDx >= engageSlopPx &&
                    absDx > absDy * AXIS_CLEAR_DOMINANCE
                val verticallyQuiet =
                    eventTimeMs - lastVerticalEventMs >= verticalQuietMs
                // Requiring horizontal dominance even after a quiet pause keeps
                // another vertical event (which can arrive slowly) from leaking
                // sideways drift into the playhead.
                if (clearHorizontal ||
                    (verticallyQuiet && absDx > absDy && absDx > 0.01f)
                ) {
                    axis = ScrubAxis.Horizontal
                }
            }

            ScrubAxis.Horizontal -> {
                if (absDy >= engageSlopPx && absDy > absDx * AXIS_CLEAR_DOMINANCE) {
                    axis = ScrubAxis.Vertical
                }
            }
        }

        return axis == ScrubAxis.Horizontal
    }
}

private const val AXIS_DOMINANCE = 1.5f
private const val AXIS_CLEAR_DOMINANCE = 2f
private const val VERTICAL_ACTIVITY_PX = 0.5f

/**
 * Formats milliseconds as `m:ss`, adding an hours field for hour-plus tracks so
 * long recordings stay readable.
 */
internal fun formatTime(ms: Long): String {
    val totalSeconds = ms.coerceAtLeast(0L) / 1000
    val hours = totalSeconds / 3600
    val minutes = (totalSeconds % 3600) / 60
    val seconds = totalSeconds % 60
    return if (hours > 0) {
        "$hours:${minutes.toString().padStart(2, '0')}:${seconds.toString().padStart(2, '0')}"
    } else {
        "$minutes:${seconds.toString().padStart(2, '0')}"
    }
}
