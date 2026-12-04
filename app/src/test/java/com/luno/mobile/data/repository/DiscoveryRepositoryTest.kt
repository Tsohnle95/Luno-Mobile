package com.luno.mobile.data.repository

import com.google.common.truth.Truth.assertThat
import com.luno.mobile.data.db.entity.Track
import com.luno.mobile.data.discovery.Recommendation
import com.luno.mobile.data.discovery.RecommendationResult
import kotlinx.coroutines.runBlocking
import org.junit.Test

class DiscoveryRepositoryTest {
    @Test
    fun filtersSeedLibraryAndDuplicatesBeforeApplyingLimit() = runBlocking {
        val candidates = listOf(
            Recommendation("Seed Artist", "Seed Title"),
            Recommendation("Beyonce", "Halo Live"),
            Recommendation("Taco", "Puttin' on the Ritz"),
            Recommendation("tacó", "Puttin\u00a0on the Ritz"),
            Recommendation("Artist", "New Song"),
            Recommendation("Artist", "Past the Limit")
        )
        val repository = DiscoveryRepository { artist, title, refresh ->
            assertThat(artist).isEqualTo("Seed Artist")
            assertThat(title).isEqualTo("Seed Title")
            assertThat(refresh).isTrue()
            RecommendationResult.Success(candidates)
        }
        val result = repository.getSimilar(
            "Seed Artist",
            "Seed Title",
            limit = 2,
            libraryTracks = listOf(
                Track(uri = "content://owned/1", title = "Halo (Live) [Official Video]", artist = "Beyoncé")
            ),
            refresh = true
        ) as RecommendationResult.Success

        assertThat(result.tracks).containsExactly(candidates[2], candidates[4]).inOrder()
    }

    @Test
    fun largerPageReappliesFilteringToTheCurrentLibrary() = runBlocking {
        val candidates = (1..4).map { Recommendation("Artist", "Song $it") }
        val repository = DiscoveryRepository { _, _, _ -> RecommendationResult.Success(candidates) }

        val first = repository.getSimilar("Seed", "Title", limit = 1) as RecommendationResult.Success
        val larger = repository.getSimilar(
            "Seed", "Title", limit = 2,
            libraryTracks = listOf(Track(uri = "content://owned/1", title = "Song 1", artist = "Artist"))
        ) as RecommendationResult.Success

        assertThat(first.tracks).containsExactly(candidates[0])
        assertThat(larger.tracks).containsExactly(candidates[1], candidates[2]).inOrder()
    }

    @Test
    fun forwardsTemporaryFailure() = runBlocking {
        val failure = RecommendationResult.Failure("Temporary problem")
        val repository = DiscoveryRepository { _, _, _ -> failure }
        assertThat(repository.getSimilar("Artist", "Title")).isEqualTo(failure)
    }
}
