package com.luno.mobile.data.repository

import com.luno.mobile.data.db.entity.Track
import com.luno.mobile.data.discovery.ListenBrainzService
import com.luno.mobile.data.discovery.RecommendationResult
import com.luno.mobile.data.discovery.normalizedRecommendationKey
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Filters ranked candidates locally; the provider never receives the library. */
class DiscoveryRepository(
    private val fetch: suspend (String, String, Boolean) -> RecommendationResult =
        ListenBrainzService()::getSimilar
) {
    suspend fun getSimilar(
        artist: String,
        title: String,
        limit: Int = 20,
        libraryTracks: List<Track> = emptyList(),
        refresh: Boolean = false
    ): RecommendationResult {
        if (limit <= 0) return RecommendationResult.Success(emptyList())
        val result = fetch(artist, title, refresh)
        if (result !is RecommendationResult.Success) return result

        return withContext(Dispatchers.Default) {
            val seen = libraryTracks.mapTo(mutableSetOf()) {
                normalizedRecommendationKey(it.artist, it.title)
            }
            seen += normalizedRecommendationKey(artist, title)
            RecommendationResult.Success(
                result.tracks.asSequence()
                    .filter { seen.add(normalizedRecommendationKey(it)) }
                    .take(limit)
                    .toList()
            )
        }
    }
}
