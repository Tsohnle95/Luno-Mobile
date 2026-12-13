package com.luno.mobile.ui.components

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class ScrubberModelTest {

    @Test
    fun formatsShortDurationsAsMinutesAndSeconds() {
        assertThat(formatTime(0L)).isEqualTo("0:00")
        assertThat(formatTime(1_000L)).isEqualTo("0:01")
        assertThat(formatTime(59_999L)).isEqualTo("0:59")
        assertThat(formatTime(60_000L)).isEqualTo("1:00")
        assertThat(formatTime(3_599_999L)).isEqualTo("59:59")
    }

    @Test
    fun formatsHourPlusDurationsWithAnHoursField() {
        assertThat(formatTime(3_600_000L)).isEqualTo("1:00:00")
        assertThat(formatTime(7_445_000L)).isEqualTo("2:04:05")
    }

    @Test
    fun rateLevelsUseADeadZoneBeforeSlowing() {
        assertThat(scrubRateLevelForLift(liftDp = 0f, currentLevel = 0)).isEqualTo(0)
        assertThat(scrubRateLevelForLift(liftDp = 23.9f, currentLevel = 0)).isEqualTo(0)
        assertThat(scrubRateLevelForLift(liftDp = 24f, currentLevel = 0)).isEqualTo(1)
        assertThat(scrubRateLevelForLift(liftDp = 56f, currentLevel = 1)).isEqualTo(2)
        assertThat(scrubRateLevelForLift(liftDp = 92f, currentLevel = 2)).isEqualTo(3)
        assertThat(scrubRateLevelForLift(liftDp = 127.9f, currentLevel = 3)).isEqualTo(3)
        assertThat(scrubRateLevelForLift(liftDp = 128f, currentLevel = 3)).isEqualTo(4)
        assertThat(scrubRateLevelForLift(liftDp = 400f, currentLevel = 0)).isEqualTo(4)
    }

    @Test
    fun rateLevelsUseHysteresisWhenLoweringTheFinger() {
        assertThat(scrubRateLevelForLift(liftDp = 16f, currentLevel = 1)).isEqualTo(1)
        assertThat(scrubRateLevelForLift(liftDp = 15.9f, currentLevel = 1)).isEqualTo(0)
        assertThat(scrubRateLevelForLift(liftDp = 48f, currentLevel = 2)).isEqualTo(2)
        assertThat(scrubRateLevelForLift(liftDp = 47.9f, currentLevel = 2)).isEqualTo(1)
        assertThat(scrubRateLevelForLift(liftDp = 84f, currentLevel = 3)).isEqualTo(3)
        assertThat(scrubRateLevelForLift(liftDp = 83.9f, currentLevel = 3)).isEqualTo(2)
        assertThat(scrubRateLevelForLift(liftDp = 120f, currentLevel = 4)).isEqualTo(4)
        assertThat(scrubRateLevelForLift(liftDp = 119.9f, currentLevel = 4)).isEqualTo(3)
        assertThat(scrubRateLevelForLift(liftDp = 0f, currentLevel = 4)).isEqualTo(0)
    }

    @Test
    fun rateMultipliersAndLabelsMatchEveryStage() {
        assertThat(scrubRateMultiplier(0)).isEqualTo(1f)
        assertThat(scrubRateMultiplier(1)).isEqualTo(0.5f)
        assertThat(scrubRateMultiplier(2)).isEqualTo(0.25f)
        assertThat(scrubRateMultiplier(3)).isEqualTo(0.125f)
        assertThat(scrubRateMultiplier(4)).isEqualTo(1f / 64f)
        assertThat(scrubRateMultiplier(8)).isEqualTo(1f / 64f)
        assertThat(
            (0..SCRUB_RATE_MAX_LEVEL).map(::scrubRateLabel)
        ).containsExactly("1×", "½×", "¼×", "⅛×", "FINE").inOrder()
        assertThat(scrubRateDescription(3)).isEqualTo("Eighth speed")
        assertThat(scrubRateDescription(4)).isEqualTo("Fine speed")
    }

    @Test
    fun scrubTargetsSnapToWholeSeconds() {
        assertThat(snapScrubPositionMs(0f)).isEqualTo(0L)
        assertThat(snapScrubPositionMs(1_499f)).isEqualTo(1_000L)
        assertThat(snapScrubPositionMs(1_500f)).isEqualTo(1_000L)
        assertThat(snapScrubPositionMs(1_999f)).isEqualTo(1_000L)
        assertThat(snapScrubPositionMs(2_000f)).isEqualTo(2_000L)
        assertThat(snapScrubPositionMs(150_400f)).isEqualTo(150_000L)
        assertThat(snapScrubPositionMs(-500f)).isEqualTo(0L)
    }

    @Test
    fun initialPositionFollowsTheTouchAcrossTheTrack() {
        assertThat(scrubPositionForX(250f, 1_000f, 600_000L)).isEqualTo(150_000f)
        assertThat(scrubPositionForX(-40f, 1_000f, 600_000L)).isEqualTo(0f)
        assertThat(scrubPositionForX(4_000f, 1_000f, 600_000L)).isEqualTo(600_000f)
        assertThat(scrubPositionForX(500f, 0f, 600_000L)).isEqualTo(0f)
        assertThat(scrubPositionForX(500f, 1_000f, 0L)).isEqualTo(0f)
    }

    @Test
    fun horizontalDragAtNormalRateMovesProportionally() {
        val gesture = ScrubGestureState(
            durationMs = 600_000L,
            trackWidthPx = 1_000f,
            startXPx = 250f
        )
        assertThat(gesture.positionMs).isEqualTo(150_000f)

        val motion = gesture.moveTo(xPx = 350f, liftDp = 0f)

        assertThat(motion.rateLevel).isEqualTo(0)
        assertThat(motion.rateChanged).isFalse()
        assertThat(motion.positionMs).isWithin(0.01f).of(210_000f)
    }

    @Test
    fun liftingTheFingerSlowsMovementWithoutMovingThePlayhead() {
        val gesture = ScrubGestureState(
            durationMs = 600_000L,
            trackWidthPx = 1_000f,
            startXPx = 250f
        )
        gesture.moveTo(xPx = 350f, liftDp = 0f)

        val lift = gesture.moveTo(xPx = 350f, liftDp = 30f)
        assertThat(lift.rateChanged).isTrue()
        assertThat(lift.rateLevel).isEqualTo(1)
        assertThat(lift.positionMs).isWithin(0.01f).of(210_000f)

        val halfSpeed = gesture.moveTo(xPx = 450f, liftDp = 30f)
        assertThat(halfSpeed.positionMs).isWithin(0.01f).of(240_000f)

        gesture.moveTo(xPx = 450f, liftDp = 60f)
        val quarterSpeed = gesture.moveTo(xPx = 550f, liftDp = 60f)
        assertThat(quarterSpeed.positionMs).isWithin(0.01f).of(255_000f)

        gesture.moveTo(xPx = 550f, liftDp = 100f)
        val fine = gesture.moveTo(xPx = 650f, liftDp = 100f)
        assertThat(fine.rateLevel).isEqualTo(3)
        assertThat(fine.positionMs).isWithin(0.01f).of(262_500f)

        gesture.moveTo(xPx = 650f, liftDp = 140f)
        val finest = gesture.moveTo(xPx = 750f, liftDp = 140f)
        assertThat(finest.rateLevel).isEqualTo(4)
        assertThat(finest.positionMs).isWithin(0.01f).of(263_437.5f)
    }

    @Test
    fun verticalLiftIgnoresHorizontalDrift() {
        val tracker = ScrubAxisTracker(engageSlopPx = 3f)

        assertThat(tracker.onMove(dxPx = 0f, dyPx = -20f, eventTimeMs = 0L)).isFalse()
        assertThat(tracker.axis).isEqualTo(ScrubAxis.Vertical)
        assertThat(tracker.onMove(dxPx = 4f, dyPx = -8f, eventTimeMs = 16L)).isFalse()
        assertThat(tracker.onMove(dxPx = 1f, dyPx = -6f, eventTimeMs = 32L)).isFalse()
    }

    @Test
    fun clearHorizontalMoveResumesSeekingAfterALift() {
        val tracker = ScrubAxisTracker(engageSlopPx = 3f)

        tracker.onMove(dxPx = 0f, dyPx = -20f, eventTimeMs = 0L)

        assertThat(tracker.onMove(dxPx = 30f, dyPx = 0f, eventTimeMs = 100L)).isTrue()
        assertThat(tracker.axis).isEqualTo(ScrubAxis.Horizontal)
    }

    @Test
    fun slowVerticalEventsBeyondQuietStillDoNotSeek() {
        val tracker = ScrubAxisTracker(engageSlopPx = 3f, verticalQuietMs = 60L)

        tracker.onMove(dxPx = 0f, dyPx = -20f, eventTimeMs = 0L)

        assertThat(tracker.onMove(dxPx = 40f, dyPx = -100f, eventTimeMs = 500L)).isFalse()
        assertThat(tracker.axis).isEqualTo(ScrubAxis.Vertical)
    }

    @Test
    fun shortVerticalQuietAllowsSlowHorizontalAdjustment() {
        val tracker = ScrubAxisTracker(engageSlopPx = 3f, verticalQuietMs = 60L)

        tracker.onMove(dxPx = 0f, dyPx = -20f, eventTimeMs = 0L)

        assertThat(tracker.onMove(dxPx = 1f, dyPx = 0f, eventTimeMs = 30L)).isFalse()
        assertThat(tracker.onMove(dxPx = 1f, dyPx = 0f, eventTimeMs = 90L)).isTrue()
    }

    @Test
    fun horizontalDragTakesTheSeekAxis() {
        val tracker = ScrubAxisTracker(engageSlopPx = 3f)

        assertThat(tracker.onMove(dxPx = 10f, dyPx = 2f, eventTimeMs = 0L)).isTrue()
        assertThat(tracker.axis).isEqualTo(ScrubAxis.Horizontal)
    }

    @Test
    fun deliberateLiftFreezesAnActiveSeek() {
        val tracker = ScrubAxisTracker(engageSlopPx = 3f)

        tracker.onMove(dxPx = 10f, dyPx = 0f, eventTimeMs = 0L)

        assertThat(tracker.onMove(dxPx = 1f, dyPx = -10f, eventTimeMs = 16L)).isFalse()
        assertThat(tracker.axis).isEqualTo(ScrubAxis.Vertical)
    }

    @Test
    fun tinyUndecidedJitterDoesNotSeek() {
        val tracker = ScrubAxisTracker(engageSlopPx = 3f)

        assertThat(tracker.onMove(dxPx = 1f, dyPx = 1f, eventTimeMs = 0L)).isFalse()
        assertThat(tracker.axis).isEqualTo(ScrubAxis.Undecided)
    }

    @Test
    fun grabbingTheCurrentThumbKeepsThePlayheadBeforeTheDrag() {
        val gesture = ScrubGestureState(
            durationMs = 600_000L,
            trackWidthPx = 1_000f,
            startXPx = 490f,
            initialPositionMs = 300_000f
        )

        // Pressing ten pixels off-centre must not snap the playhead to 294 s.
        assertThat(gesture.positionMs).isWithin(0.01f).of(300_000f)

        val motion = gesture.moveTo(xPx = 590f, liftDp = 0f)
        assertThat(motion.positionMs).isWithin(0.01f).of(360_000f)
    }

    @Test
    fun returningTowardsTheBarRestoresNormalScrubSpeed() {
        val gesture = ScrubGestureState(
            durationMs = 600_000L,
            trackWidthPx = 1_000f,
            startXPx = 0f
        )
        gesture.moveTo(xPx = 100f, liftDp = 100f)

        val restore = gesture.moveTo(xPx = 100f, liftDp = 0f)
        assertThat(restore.rateChanged).isTrue()
        assertThat(restore.rateLevel).isEqualTo(0)

        val normal = gesture.moveTo(xPx = 200f, liftDp = 0f)
        assertThat(normal.positionMs).isWithin(0.01f).of(67_500f)
    }

    @Test
    fun positionClampsToTheTrackBounds() {
        val gesture = ScrubGestureState(
            durationMs = 100_000L,
            trackWidthPx = 1_000f,
            startXPx = 1_500f
        )
        assertThat(gesture.positionMs).isEqualTo(100_000f)

        val back = gesture.moveTo(xPx = 0f, liftDp = 0f)
        assertThat(back.positionMs).isEqualTo(0f)

        val pastEnd = gesture.moveTo(xPx = 5_000f, liftDp = 0f)
        assertThat(pastEnd.positionMs).isEqualTo(100_000f)
    }

    @Test
    fun zeroWidthOrDurationGesturesAreSafe() {
        val zeroWidth = ScrubGestureState(
            durationMs = 100_000L,
            trackWidthPx = 0f,
            startXPx = 500f
        )
        assertThat(zeroWidth.positionMs).isEqualTo(0f)
        assertThat(zeroWidth.moveTo(xPx = 700f, liftDp = 0f).positionMs).isEqualTo(0f)

        val zeroDuration = ScrubGestureState(
            durationMs = 0L,
            trackWidthPx = 1_000f,
            startXPx = 500f
        )
        assertThat(zeroDuration.positionMs).isEqualTo(0f)
        assertThat(zeroDuration.moveTo(xPx = 800f, liftDp = 0f).positionMs).isEqualTo(0f)
    }

    @Test
    fun fineScrubGivesHourLongTracksSubSecondPrecision() {
        val gesture = ScrubGestureState(
            durationMs = 3_600_000L,
            trackWidthPx = 1_000f,
            startXPx = 500f
        )
        gesture.moveTo(xPx = 500f, liftDp = 140f)

        val onePixel = gesture.moveTo(xPx = 501f, liftDp = 140f)

        // The FINE stage moves 0.056 s for one pixel of a one-hour track.
        assertThat(onePixel.positionMs - 1_800_000f).isWithin(0.01f).of(56.25f)
    }
}
