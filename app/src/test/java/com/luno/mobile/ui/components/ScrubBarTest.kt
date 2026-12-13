package com.luno.mobile.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import com.google.common.truth.Truth.assertThat
import com.luno.mobile.LunoApp
import com.luno.mobile.ui.theme.LunoTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = LunoApp::class, sdk = [33], qualifiers = "w400dp-h800dp-mdpi")
class ScrubBarTest {
    @get:Rule val compose = createComposeRule()

    private var lastSeek: Long? = null

    private fun setScrubber(
        positionMs: Long = 0L,
        durationMs: Long = 600_000L
    ) {
        lastSeek = null
        compose.setContent {
            LunoTheme {
                Box(
                    modifier = Modifier.width(400.dp).height(600.dp),
                    contentAlignment = Alignment.Center
                ) {
                    ScrubBar(
                        positionMs = positionMs,
                        durationMs = durationMs,
                        onSeek = { lastSeek = it }
                    )
                }
            }
        }
    }

    private val scrubber get() = compose.onNodeWithTag(SCRUB_BAR_TEST_TAG)

    @Test
    fun rendersElapsedAndDurationLabels() {
        setScrubber(positionMs = 65_000L, durationMs = 3_725_000L)

        compose.onNodeWithText("1:05").assertExists()
        compose.onNodeWithText("1:02:05").assertExists()
    }

    @Test
    fun horizontalDragCommitsTheScrubbedPositionOnRelease() {
        setScrubber()

        scrubber.performTouchInput {
            down(center)
            moveBy(Offset(width * 0.1f, 0f))
            up()
        }

        assertThat(lastSeek).isNotNull()
        // Pressed at 50 %, then moved another 10 % of the track.
        assertThat(lastSeek!!.toDouble()).isWithin(2_000.0).of(360_000.0)
    }

    @Test
    fun grabbingTheCurrentThumbDoesNotJumpThePlayhead() {
        setScrubber(positionMs = 300_000L)

        scrubber.performTouchInput {
            down(Offset(center.x - 10f, center.y))
            moveBy(Offset(40f, 0f))
            up()
        }

        assertThat(lastSeek).isNotNull()
        // 50 % start + 10 % of the track, not 47.5 % from the slightly-off press.
        assertThat(lastSeek!!.toDouble()).isWithin(2_000.0).of(360_000.0)
    }

    @Test
    fun liftingTheFingerChangesHowFarTheSameHorizontalDistanceSeeks() {
        setScrubber()

        scrubber.performTouchInput {
            down(center)
            moveBy(Offset(0f, -100f))
            moveBy(Offset(width * 0.1f, 0f))
            up()
        }

        // 50 % start + (10 % of 10 minutes at eighth speed) = 307.5 s.
        assertThat(lastSeek).isNotNull()
        assertThat(lastSeek!!.toDouble()).isWithin(2_000.0).of(307_500.0)
    }

    @Test
    fun liftingVerticallyDoesNotMoveThePlayhead() {
        setScrubber(positionMs = 300_000L)

        scrubber.performTouchInput {
            down(center)
            moveBy(Offset(30f, -120f))
            moveBy(Offset(2f, -40f))
            up()
        }

        // Sideways drift while changing gear must not seek into the track.
        assertThat(lastSeek).isNull()
    }

    @Test
    fun tappingTheThumbDoesNotSeek() {
        setScrubber(positionMs = 300_400L)

        scrubber.performTouchInput {
            down(center)
            up()
        }

        // Grabbing and releasing the thumb leaves the fractional position alone.
        assertThat(lastSeek).isNull()
    }

    @Test
    fun tappingTheTrackSeeksToThatSecond() {
        setScrubber(positionMs = 0L)

        scrubber.performTouchInput {
            down(center)
            up()
        }

        assertThat(lastSeek).isEqualTo(300_000L)
    }

    @Test
    fun fineStageSnapsToWholeSeconds() {
        setScrubber(positionMs = 300_000L)

        scrubber.performTouchInput {
            down(center)
            moveBy(Offset(0f, -150f))
            moveBy(Offset(50f, 0f))
            up()
        }

        assertThat(lastSeek).isNotNull()
        assertThat(lastSeek!! % 1_000L).isEqualTo(0L)
        // 50 px at FINE is just over one second into the ten-minute track.
        assertThat(lastSeek!!.toDouble()).isWithin(2_000.0).of(301_000.0)
    }

    @Test
    fun accessibilityCanSetTheProgressDirectly() {
        setScrubber()

        scrubber.performSemanticsAction(SemanticsActions.SetProgress) { it(0.25f) }

        assertThat(lastSeek).isEqualTo(150_000L)
    }

    @Test
    fun unknownDurationIsNotInteractive() {
        setScrubber(durationMs = 0L)

        scrubber.performTouchInput {
            down(center)
            moveBy(Offset(width * 0.4f, 0f))
            up()
        }

        assertThat(lastSeek).isNull()
    }
}
