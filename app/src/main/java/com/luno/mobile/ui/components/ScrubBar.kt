package com.luno.mobile.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.luno.mobile.ui.theme.AccentGreen
import com.luno.mobile.ui.theme.PrimaryText
import com.luno.mobile.ui.theme.SecondaryText
import com.luno.mobile.ui.theme.SurfaceElevated
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/** Matches the controller's position sampling interval so the thumb glides. */
private const val PROGRESS_SAMPLE_INTERVAL_MS = 250

/** How long a committed seek may keep the thumb at the target awaiting telemetry. */
private const val SEEK_SETTLE_TIMEOUT_MS = 900L
private const val SEEK_SETTLE_TOLERANCE_MS = 900L

private val SCRUB_BAR_AREA_HEIGHT = 48.dp
private val SCRUB_TRACK_CENTER_Y = 37.dp
private val SCRUB_BUBBLE_HEIGHT = 24.dp
private val SCRUB_BUBBLE_TOP_PADDING = 2.dp
private val SCRUB_THUMB_RADIUS = 5.dp
private val SCRUB_ACTIVE_THUMB_RADIUS = 6.5.dp

/** Pressing this close to the thumb grabs it instead of seeking to the press. */
private val SCRUB_THUMB_GRAB_RADIUS = 24.dp

private data class ScrubUi(
    val positionMs: Long,
    val rateLevel: Int
)

/**
 * Playback scrubber with variable-precision scrubbing.
 *
 * Dragging horizontally seeks. Lifting the finger while scrubbing changes the
 * scrub rate in four steps (half, quarter, eighth, and a fine stage), with each
 * step re-anchored at the thumb so the playhead never jumps. While the finger is
 * moving vertically the horizontal seek axis is frozen, so lifting a few pixels
 * diagonally cannot skip seconds of a long track. A bubble above the thumb shows
 * the target time and the active rate, and rate changes tick haptically. Scrubs
 * commit on whole seconds when the finger is released.
 *
 * The scrubber owns its preview state; callers only supply the current
 * playback position and duration, so the gesture can be reused anywhere a
 * playback timeline is shown.
 */
@Composable
fun ScrubBar(
    positionMs: Long,
    durationMs: Long,
    onSeek: (Long) -> Unit,
    modifier: Modifier = Modifier,
    accentColor: Color = AccentGreen,
    enabled: Boolean = durationMs > 0L
) {
    val density = LocalDensity.current
    val haptics = LocalHapticFeedback.current
    val currentOnSeek by rememberUpdatedState(onSeek)
    val currentEnabled by rememberUpdatedState(enabled)
    val safeDurationMs = durationMs.coerceAtLeast(0L)

    var scrubUi by remember { mutableStateOf<ScrubUi?>(null) }
    var settleTargetMs by remember { mutableStateOf<Long?>(null) }
    var barWidthPx by remember { mutableIntStateOf(0) }

    val progressTarget = positionMs.coerceIn(0L, safeDurationMs)
    // A committed scrub must not animate back towards the stale pre-seek
    // sample; snap once settling so releasing a long drag leaves the thumb on
    // the target immediately.
    val settling = settleTargetMs != null
    val interpolatedProgress by animateFloatAsState(
        targetValue = progressTarget.toFloat(),
        animationSpec = if (settling) {
            snap()
        } else {
            tween(durationMillis = PROGRESS_SAMPLE_INTERVAL_MS, easing = LinearEasing)
        },
        label = "scrubProgress"
    )

    // A seek updates the controller synchronously but the parent may not
    // recompose before the gesture state clears. Keep showing the committed
    // target until the next telemetry sample agrees, then fall back to normal
    // playback interpolation.
    LaunchedEffect(progressTarget, settleTargetMs) {
        val target = settleTargetMs ?: return@LaunchedEffect
        if (abs(progressTarget - target) <= SEEK_SETTLE_TOLERANCE_MS) settleTargetMs = null
    }
    LaunchedEffect(settleTargetMs) {
        if (settleTargetMs != null) {
            delay(SEEK_SETTLE_TIMEOUT_MS)
            settleTargetMs = null
        }
    }

    val activeScrub = scrubUi
    val activeSettleTarget = settleTargetMs
    val displayedPositionMs = when {
        activeScrub != null -> snapScrubPositionMs(activeScrub.positionMs.toFloat())
            .coerceIn(0L, safeDurationMs)
        activeSettleTarget != null -> activeSettleTarget.coerceIn(0L, safeDurationMs)
        else -> interpolatedProgress.roundToLong().coerceIn(0L, safeDurationMs)
    }
    val displayedFraction = if (safeDurationMs > 0L) {
        (displayedPositionMs.toFloat() / safeDurationMs).coerceIn(0f, 1f)
    } else {
        0f
    }
    val currentDisplayedPositionMs by rememberUpdatedState(displayedPositionMs)
    val scrubbing = activeScrub != null
    val rateLevel = activeScrub?.rateLevel ?: 0
    // Keep the bubble measured while idle so its first anchored frame does not
    // jump when a gesture starts; only its alpha/scale animate.
    val bubbleAlpha by animateFloatAsState(
        targetValue = if (scrubbing) 1f else 0f,
        animationSpec = tween(durationMillis = 90),
        label = "scrubBubbleAlpha"
    )
    val bubbleScale by animateFloatAsState(
        targetValue = if (scrubbing) 1f else 0.9f,
        animationSpec = tween(durationMillis = 130),
        label = "scrubBubbleScale"
    )
    val activeColor by animateColorAsState(
        targetValue = if (rateLevel > 0) accentColor else Color.White,
        animationSpec = tween(durationMillis = 120),
        label = "scrubActiveColor"
    )
    val thumbRadius by animateDpAsState(
        targetValue = if (scrubbing) SCRUB_ACTIVE_THUMB_RADIUS else SCRUB_THUMB_RADIUS,
        animationSpec = spring(stiffness = Spring.StiffnessMedium),
        label = "scrubThumbRadius"
    )
    val elapsedColor by animateColorAsState(
        targetValue = if (scrubbing) PrimaryText else SecondaryText,
        animationSpec = tween(durationMillis = 120),
        label = "scrubElapsedColor"
    )

    Column(modifier) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(SCRUB_BAR_AREA_HEIGHT)
                .onSizeChanged { barWidthPx = it.width }
                .testTag(SCRUB_BAR_TEST_TAG)
                .semantics {
                    contentDescription = "Playback position"
                    progressBarRangeInfo = ProgressBarRangeInfo(
                        current = displayedFraction,
                        range = 0f..1f
                    )
                    stateDescription = buildString {
                        append(formatTime(displayedPositionMs))
                        append(" of ")
                        append(formatTime(safeDurationMs))
                        if (scrubbing && rateLevel > 0) {
                            append(", ")
                            append(scrubRateDescription(rateLevel))
                        }
                    }
                    if (currentEnabled && safeDurationMs > 0L) {
                        setProgress { fraction ->
                            val target = snapScrubPositionMs(
                                fraction.coerceIn(0f, 1f) * safeDurationMs
                            ).coerceIn(0L, safeDurationMs)
                            currentOnSeek(target)
                            true
                        }
                    } else {
                        disabled()
                    }
                }
                .pointerInput(safeDurationMs, enabled, barWidthPx) {
                    if (!currentEnabled || safeDurationMs <= 0L || barWidthPx <= 0) {
                        return@pointerInput
                    }
                    val trackWidthPx = barWidthPx.toFloat()
                    val thumbInsetPx = with(density) { SCRUB_ACTIVE_THUMB_RADIUS.toPx() }
                    val grabRadiusPx = with(density) { SCRUB_THUMB_GRAB_RADIUS.toPx() }
                    val engageSlopPx = with(density) { 1.dp.toPx() }
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        down.consume()
                        settleTargetMs = null

                        // A finger is much wider than the thumb. If the press is
                        // close to the current thumb, keep the playhead where it
                        // is instead of seeking to the exact pixel under the
                        // finger, which would be minutes on an hour-long track.
                        val currentThumbX = thumbInsetPx +
                            (currentDisplayedPositionMs.toFloat() / safeDurationMs)
                                .coerceIn(0f, 1f) *
                            (trackWidthPx - thumbInsetPx * 2f).coerceAtLeast(0f)
                        val grabbingThumb =
                            abs(down.position.x - currentThumbX) <= grabRadiusPx

                        val state = ScrubGestureState(
                            durationMs = safeDurationMs,
                            trackWidthPx = trackWidthPx,
                            startXPx = down.position.x,
                            initialPositionMs = if (grabbingThumb) {
                                currentDisplayedPositionMs.toFloat()
                            } else {
                                null
                            }
                        )
                        scrubUi = ScrubUi(
                            positionMs = state.positionMs.roundToLong(),
                            rateLevel = state.rateLevel
                        )
                        val axisTracker = ScrubAxisTracker(engageSlopPx = engageSlopPx)
                        var virtualXPx = down.position.x
                        var lastXPx = down.position.x
                        var lastYPx = down.position.y
                        var horizontalMoved = false
                        var committed = false
                        try {
                            while (true) {
                                val event = awaitPointerEvent()
                                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                change.consume()

                                val dx = change.position.x - lastXPx
                                val dy = change.position.y - lastYPx
                                lastXPx = change.position.x
                                lastYPx = change.position.y

                                // Only approved horizontal movement reaches the
                                // gesture state. Sideways drift while lifting is
                                // dropped, which is what keeps a vertical gear
                                // change from skipping a chunk of the track.
                                if (axisTracker.onMove(dx, dy, change.uptimeMillis)) {
                                    virtualXPx += dx
                                    if (abs(dx) > 0.01f) horizontalMoved = true
                                }

                                val liftDp = with(density) {
                                    (down.position.y - change.position.y).toDp().value
                                }
                                val motion = state.moveTo(virtualXPx, liftDp)
                                scrubUi = ScrubUi(
                                    positionMs = motion.positionMs.roundToLong(),
                                    rateLevel = motion.rateLevel
                                )
                                if (motion.rateChanged) {
                                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                }

                                if (!change.pressed) {
                                    // Grabbing the thumb and releasing without
                                    // dragging must leave playback untouched;
                                    // otherwise truncating to whole seconds
                                    // would nudge the position on every grab.
                                    val shouldSeek = horizontalMoved || !grabbingThumb
                                    scrubUi = null
                                    if (shouldSeek) {
                                        val target = snapScrubPositionMs(motion.positionMs)
                                            .coerceIn(0L, safeDurationMs)
                                        settleTargetMs = target
                                        currentOnSeek(target)
                                    }
                                    committed = true
                                    break
                                }
                            }
                        } finally {
                            if (!committed) {
                                scrubUi = null
                                settleTargetMs = null
                            }
                        }
                    }
                }
        ) {
            val trackWidthPx = barWidthPx.toFloat()
            val thumbCenterX = if (trackWidthPx > 0f) {
                with(density) {
                    val inset = SCRUB_ACTIVE_THUMB_RADIUS.toPx()
                    val usableWidth = (trackWidthPx - inset * 2f).coerceAtLeast(0f)
                    inset + displayedFraction * usableWidth
                }
            } else {
                0f
            }
            val bubbleAnchorFraction = if (trackWidthPx > 0f) {
                (thumbCenterX / trackWidthPx).coerceIn(0f, 1f)
            } else {
                0f
            }

            Canvas(Modifier.fillMaxSize()) {
                val centerY = SCRUB_TRACK_CENTER_Y.toPx()
                val strokeWidth = 2.dp.toPx()
                val thumbCenter = Offset(thumbCenterX, centerY)
                drawLine(
                    color = Color.White.copy(alpha = 0.28f),
                    start = Offset(0f, centerY),
                    end = Offset(size.width, centerY),
                    strokeWidth = strokeWidth,
                    cap = StrokeCap.Round
                )
                if (displayedFraction > 0f) {
                    drawLine(
                        color = activeColor,
                        start = Offset(0f, centerY),
                        end = Offset(thumbCenterX, centerY),
                        strokeWidth = strokeWidth,
                        cap = StrokeCap.Round
                    )
                }
                if (scrubbing) {
                    drawCircle(
                        color = activeColor.copy(alpha = 0.18f),
                        radius = 13.dp.toPx(),
                        center = thumbCenter
                    )
                }
                drawCircle(
                    color = activeColor,
                    radius = thumbRadius.toPx(),
                    center = thumbCenter
                )
            }

            ScrubRateBubble(
                positionMs = displayedPositionMs,
                rateLevel = rateLevel,
                accentColor = accentColor,
                alpha = bubbleAlpha,
                scale = bubbleScale,
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .anchorBubble(bubbleAnchorFraction, SCRUB_BUBBLE_TOP_PADDING)
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = formatTime(displayedPositionMs),
                style = MaterialTheme.typography.bodySmall,
                color = elapsedColor
            )
            Text(
                text = formatTime(safeDurationMs),
                style = MaterialTheme.typography.bodySmall,
                color = SecondaryText
            )
        }
    }
}

@Composable
private fun ScrubRateBubble(
    positionMs: Long,
    rateLevel: Int,
    accentColor: Color,
    alpha: Float,
    scale: Float,
    modifier: Modifier = Modifier
) {
    val chipBackground by animateColorAsState(
        targetValue = if (rateLevel > 0) {
            accentColor.copy(alpha = 0.18f)
        } else {
            Color.White.copy(alpha = 0.08f)
        },
        animationSpec = tween(durationMillis = 140),
        label = "scrubRateChipBackground"
    )
    val chipTextColor by animateColorAsState(
        targetValue = if (rateLevel > 0) accentColor else SecondaryText,
        animationSpec = tween(durationMillis = 140),
        label = "scrubRateChipText"
    )

    Surface(
        modifier = modifier
            .height(SCRUB_BUBBLE_HEIGHT)
            .graphicsLayer {
                this.alpha = alpha
                scaleX = scale
                scaleY = scale
                transformOrigin = TransformOrigin(0.5f, 1f)
            }
            .clearAndSetSemantics { },
        shape = RoundedCornerShape(8.dp),
        color = SurfaceElevated.copy(alpha = 0.97f),
        contentColor = PrimaryText,
        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.08f)),
        shadowElevation = 6.dp
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = formatTime(positionMs),
                style = MaterialTheme.typography.bodySmall.copy(
                    fontWeight = FontWeight.SemiBold
                ),
                color = PrimaryText
            )
            Spacer(Modifier.width(6.dp))
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(4.dp))
                    .background(chipBackground)
                    .padding(horizontal = 5.dp, vertical = 2.dp)
            ) {
                Text(
                    text = scrubRateLabel(rateLevel),
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontWeight = FontWeight.Bold,
                        fontSize = 10.sp
                    ),
                    color = chipTextColor
                )
            }
        }
    }
}

/**
 * Places content at [anchorFraction] across the available width, centred over
 * the thumb and clamped to the bar. Reporting the full width keeps the bubble
 * out of gesture hit-testing and lets it lay itself out without a
 * measure-then-offset pass.
 */
private fun Modifier.anchorBubble(anchorFraction: Float, topPadding: Dp): Modifier =
    layout { measurable, constraints ->
        val placeable = measurable.measure(
            constraints.copy(minWidth = 0, minHeight = 0)
        )
        val availableWidth = if (constraints.hasBoundedWidth) {
            constraints.maxWidth
        } else {
            placeable.width
        }
        val x = (anchorFraction * availableWidth - placeable.width / 2f)
            .coerceIn(0f, (availableWidth - placeable.width).toFloat().coerceAtLeast(0f))
        val top = topPadding.roundToPx()
        layout(availableWidth, placeable.height + top) {
            placeable.place(x.roundToInt(), top)
        }
    }

const val SCRUB_BAR_TEST_TAG = "player-scrubber"
