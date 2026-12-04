package com.luno.mobile.data.discovery

import com.luno.mobile.BuildConfig
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/** Adapter for the unversioned ListenBrainz Labs dataset endpoints. */
class ListenBrainzService(
    private val baseUrl: String = "https://labs.api.listenbrainz.org/",
    private val client: OkHttpClient = OkHttpClient.Builder()
        .callTimeout(4, TimeUnit.SECONDS)
        .build(),
    private val requestSpacingMs: Long = 1_000,
    private val nowMs: () -> Long = { TimeUnit.NANOSECONDS.toMillis(System.nanoTime()) }
) {
    private data class Entry(val tracks: List<Recommendation>, val storedAt: Long)

    private val lock = Mutex()
    private val cache = LinkedHashMap<String, Entry>(16, 0.75f, true)
    private var nextRequestAt: Long? = null
    private var cooldownUntil: Long? = null

    suspend fun getSimilar(artist: String, title: String, refresh: Boolean = false): RecommendationResult {
        val key = normalizedRecommendationKey(artist, title)
        if (key.startsWith('|') || key.endsWith('|')) {
            return RecommendationResult.Success(emptyList())
        }
        return withTimeoutOrNull(10_000) {
            lock.withLock {
                val cached = cache[key]
                val age = cached?.let { nowMs() - it.storedAt }
                if (!refresh && cached != null && age != null) {
                    val ttl = if (cached.tracks.isEmpty()) EMPTY_TTL_MS else POSITIVE_TTL_MS
                    if (age < ttl) return@withLock RecommendationResult.Success(cached.tracks)
                }
                fun unavailable(): RecommendationResult =
                    if (cached != null && cached.tracks.isNotEmpty() &&
                        age != null && age < STALE_TTL_MS
                    ) {
                        RecommendationResult.Success(cached.tracks)
                    } else {
                        RecommendationResult.Failure(UNAVAILABLE)
                    }
                try {
                    val tracks = fetch(artist.trim(), recordingLookupTitle(title), key)
                    cache[key] = Entry(tracks, nowMs())
                    if (cache.size > 128) cache.remove(cache.keys.first())
                    RecommendationResult.Success(tracks)
                } catch (_: IOException) {
                    unavailable()
                } catch (_: JSONException) {
                    unavailable()
                }
            }
        } ?: RecommendationResult.Failure(UNAVAILABLE)
    }

    private suspend fun fetch(artist: String, title: String, key: String): List<Recommendation> {
        val matches = query("acr-lookup", "artist_credit_name" to artist, "recording_name" to title)
        val mbid = matches.rows().mapNotNull { row ->
            row.id("recording_mbid").takeIf {
                normalizedRecommendationKey(
                    row.requiredText("artist_credit_name"),
                    row.requiredText("recording_name")
                ) == key
            }
        }.distinct().singleOrNull() ?: return emptyList()

        return query("similar-recordings", "recording_mbids" to mbid, "algorithm" to ALGORITHM)
            .rows()
            .mapNotNull { row ->
                val id = row.id("recording_mbid")
                if (row.id("reference_mbid") != mbid) throw JSONException("Unexpected reference recording")
                if (id == mbid) return@mapNotNull null
                val candidateArtist = row.requiredText("artist_credit_name")
                val candidateTitle = row.requiredText("recording_name")
                val release = row.text("caa_release_mbid").takeIf(MBID::matches)
                val image = row.optLong("caa_id").takeIf { it > 0 }
                Recommendation(
                    candidateArtist,
                    candidateTitle,
                    if (release != null && image != null) {
                        "https://coverartarchive.org/release/$release/$image-250"
                    } else null
                )
            }.toList()
    }

    private suspend fun query(dataset: String, vararg params: Pair<String, String>): JSONArray {
        if (cooldownUntil?.let { it > nowMs() } == true) throw IOException("Labs cooling down")
        nextRequestAt?.let { delay((it - nowMs()).coerceAtLeast(0)) }
        val url = baseUrl.toHttpUrl().newBuilder()
            .addPathSegment(dataset)
            .addPathSegment("json")
            .apply { params.forEach { (key, value) -> addQueryParameter(key, value) } }
            .build()
        val request = Request.Builder().url(url)
            .header("User-Agent", "LunoMobile/${BuildConfig.VERSION_NAME} (https://github.com/Tsohnle95/Luno-Mobile)")
            .build()
        nextRequestAt = nowMs() + requestSpacingMs
        val reply = suspendCancellableCoroutine<Reply> { continuation ->
            val call = client.newCall(request)
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) =
                    continuation.resumeWithException(e)

                override fun onResponse(call: Call, response: Response) {
                    val result = runCatching {
                        response.use {
                            Reply(
                                code = it.code,
                                retryAfter = it.header("Retry-After"),
                                resetIn = it.header("X-RateLimit-Reset-In"),
                                exhausted = it.header("X-RateLimit-Remaining") == "0",
                                body = if (it.isSuccessful) it.body?.string() else null
                            )
                        }
                    }
                    result.fold(continuation::resume, continuation::resumeWithException)
                }
            })
        }
        if (reply.code == 429 || reply.code == 503 || reply.exhausted) {
            val waitSeconds = (reply.retryAfter?.toLongOrNull() ?: reply.resetIn?.toLongOrNull())
                ?.coerceAtLeast(1) ?: 30
            cooldownUntil = nowMs() + waitSeconds.coerceAtMost(86_400) * 1_000
        }
        return JSONArray(reply.body ?: throw IOException("Labs HTTP ${reply.code}"))
    }

    private data class Reply(
        val code: Int,
        val retryAfter: String?,
        val resetIn: String?,
        val exhausted: Boolean,
        val body: String?
    )

    private fun JSONArray.rows(): Sequence<JSONObject> =
        (0 until length()).asSequence().map { getJSONObject(it) }

    private fun JSONObject.text(key: String): String =
        (opt(key) as? String)?.trim().orEmpty()

    private fun JSONObject.requiredText(key: String): String =
        text(key).ifBlank { throw JSONException("Missing $key") }

    private fun JSONObject.id(key: String): String =
        text(key).takeIf(MBID::matches) ?: throw JSONException("Invalid $key")

    private companion object {
        // Labs requires an explicit algorithm; keep the dependency isolated here.
        const val ALGORITHM =
            "session_based_days_7500_session_300_contribution_5_threshold_15_limit_50_skip_30_top_n_listeners_1000"
        const val UNAVAILABLE = "Could not load recommendations. Try again later."
        val MBID = "[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}".toRegex()
        val EMPTY_TTL_MS = TimeUnit.MINUTES.toMillis(30)
        val POSITIVE_TTL_MS = TimeUnit.DAYS.toMillis(7)
        val STALE_TTL_MS = TimeUnit.DAYS.toMillis(30)
    }
}
