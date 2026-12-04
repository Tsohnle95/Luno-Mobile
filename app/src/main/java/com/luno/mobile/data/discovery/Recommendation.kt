package com.luno.mobile.data.discovery

import java.text.Normalizer
import java.util.Locale

data class Recommendation(
    val artist: String,
    val title: String,
    val imageUrl: String? = null
)

sealed interface RecommendationResult {
    data class Success(val tracks: List<Recommendation>) : RecommendationResult
    data class Failure(val message: String) : RecommendationResult
}

/** Stable artist/title identity used for both lookup validation and library filtering. */
fun normalizedRecommendationKey(artist: String, title: String): String =
    "${normalizeRecommendationPart(artist)}|${normalizeRecommendationPart(recordingLookupTitle(title))}"

fun normalizedRecommendationKey(track: Recommendation): String =
    normalizedRecommendationKey(track.artist, track.title)

private val combiningMarks = "\\p{M}+".toRegex()
private val separators = "[^\\p{L}\\p{N}]+".toRegex()
private const val videoLabel = "(?:official (?:music )?video|official audio|official lyric video|lyric video|lyrics|official visuali[sz]er)"
private val videoTitleSuffix = Regex(
    """\s*(?:\($videoLabel\)|\[$videoLabel\]|\s[-–—]\s$videoLabel)\s*$""",
    RegexOption.IGNORE_CASE
)

// Source-upload labels describe the video, not a different recording.
internal fun recordingLookupTitle(title: String): String =
    title.trim().replace(videoTitleSuffix, "").trim().ifBlank { title.trim() }

private fun normalizeRecommendationPart(value: String): String = Normalizer
    .normalize(value, Normalizer.Form.NFKD)
    .replace(combiningMarks, "")
    .lowercase(Locale.ROOT)
    .replace(separators, " ")
    .trim()
