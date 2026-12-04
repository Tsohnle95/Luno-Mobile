package com.luno.mobile.ui.library

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import com.luno.mobile.LunoApp
import com.luno.mobile.data.db.entity.Track
import com.luno.mobile.playback.MusicController
import com.luno.mobile.playback.PlaybackSource
import com.luno.mobile.ui.theme.LunoTheme
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = LunoApp::class, sdk = [33], qualifiers = "w420dp-h920dp")
class PlaylistShuffleTest {
    @get:Rule val compose = createComposeRule()

    private val controller = MusicController(ApplicationProvider.getApplicationContext<LunoApp>())
    private val source = PlaybackSource("Home", "Made for you playlist")
    private val tracks = (1..8).map { Track(uri = "file:///track-$it.mp3", title = "Song $it") }

    @After
    fun releaseController() {
        controller.release()
    }

    @Test
    fun tappingShuffleStartsPlaybackAndPicksAgainOnEachTap() {
        showPlaylist(shuffleEnabled = false)

        assertRandomStarts("Shuffle playlist")
        compose.runOnIdle { assertThat(controller.shuffleFor(source)).isTrue() }
    }

    @Test
    fun tappingPlayWithShuffleEnabledDoesNotAlwaysStartAtTheFirstSong() {
        showPlaylist(shuffleEnabled = true)

        assertRandomStarts("Play playlist")
    }

    @Test
    fun tappingPlayWithShuffleDisabledStartsAtTheFirstSong() {
        showPlaylist(shuffleEnabled = false)

        compose.onNodeWithContentDescription("Play playlist").performClick()
        compose.runOnIdle {
            val request = checkNotNull(controller.pendingRequest)
            assertThat(request.startIndex).isEqualTo(0)
            assertThat(request.shuffle).isNotEqualTo(true)
        }
    }

    private fun showPlaylist(shuffleEnabled: Boolean) {
        controller.setContextShuffle(source, shuffleEnabled)
        compose.setContent {
            LunoTheme {
                PlaylistDetailScreen(
                    playlistId = -1L,
                    musicController = controller,
                    onBack = {},
                    virtualName = source.name,
                    virtualTracks = tracks
                )
            }
        }
    }

    private fun assertRandomStarts(button: String) {
        val requests = List(16) { tap ->
            compose.onNodeWithContentDescription(button).performClick()
            compose.runOnIdle {
                val request = checkNotNull(controller.pendingRequest) { "Tap did not request playback" }
                assertThat(controller.playRequestRevision.value).isEqualTo(tap + 1L)
                assertThat(request.items.map { it.uri }).containsExactlyElementsIn(tracks.map { it.uri }).inOrder()
                assertThat(request.items.map { it.playbackSource }.distinct()).containsExactly(source)
                assertThat(request.startIndex).isIn(tracks.indices.toList())
                request
            }
        }
        // A single shuffle may legitimately choose track zero or repeat the previous pick.
        assertThat(requests.map { it.startIndex }.distinct().size).isGreaterThan(1)
        assertThat(requests.map { it.shuffle }.distinct()).containsExactly(true)
    }
}
