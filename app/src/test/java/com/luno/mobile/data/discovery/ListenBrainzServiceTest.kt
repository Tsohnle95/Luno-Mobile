package com.luno.mobile.data.discovery

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.EventListener
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(manifest = Config.NONE, sdk = [34])
class ListenBrainzServiceTest {
    private val server = MockWebServer()
    private var now = 0L
    private lateinit var service: ListenBrainzService

    @Before
    fun start() {
        server.start()
        service = ListenBrainzService(server.url("/").toString(), requestSpacingMs = 0, nowMs = { now })
    }

    @After
    fun stop() {
        server.shutdown()
    }

    @Test
    fun resolvesSeedAndReturnsRankedCandidatesWithCoverArtArchiveArtwork() = runBlocking {
        enqueueSeed()
        enqueueCandidates()

        val result = service.getSimilar("  Portishead ", "Roads") as RecommendationResult.Success

        assertThat(result.tracks).containsExactly(
            Recommendation("Massive Attack", "Teardrop", "https://coverartarchive.org/release/$RELEASE/12203062606-250"),
            Recommendation("Zero 7", "In the Waiting Line")
        ).inOrder()
        val lookup = server.takeRequest()
        assertThat(lookup.requestUrl?.encodedPath).isEqualTo("/acr-lookup/json")
        assertThat(lookup.requestUrl?.queryParameter("artist_credit_name")).isEqualTo("Portishead")
        assertThat(lookup.requestUrl?.queryParameter("recording_name")).isEqualTo("Roads")
        assertThat(lookup.getHeader("User-Agent")).contains("LunoMobile")
        val similarity = server.takeRequest()
        assertThat(similarity.requestUrl?.encodedPath).isEqualTo("/similar-recordings/json")
        assertThat(similarity.requestUrl?.queryParameter("recording_mbids")).isEqualTo(SEED)
        assertThat(similarity.requestUrl?.queryParameter("algorithm")).startsWith("session_based_")
        assertThat(service.getSimilar("PORTÍSHEAD", "roads")).isEqualTo(result)
        assertThat(server.requestCount).isEqualTo(2)
    }

    @Test
    fun ignoresAnUploadLabelButPreservesTheRecordingVersion() = runBlocking {
        enqueueSeed(title = "Roads (Live)")
        respond("[]")

        assertThat(service.getSimilar("Portishead", "Roads (Live) [Official Music Video]"))
            .isEqualTo(RecommendationResult.Success(emptyList()))
        assertThat(server.takeRequest().requestUrl?.queryParameter("recording_name"))
            .isEqualTo("Roads (Live)")
        assertThat(server.takeRequest().requestUrl?.queryParameter("recording_mbids")).isEqualTo(SEED)
    }

    @Test
    fun rejectsWrongRecordingAndCachesEmptyResultUntilRefresh() = runBlocking {
        enqueueSeed(title = "Roads (Live)")
        val empty = RecommendationResult.Success(emptyList())
        assertThat(service.getSimilar("Portishead", "Roads")).isEqualTo(empty)
        assertThat(service.getSimilar("Portishead", "Roads")).isEqualTo(empty)
        assertThat(server.requestCount).isEqualTo(1)

        enqueueSeed()
        respond("[]")
        assertThat(service.getSimilar("Portishead", "Roads", refresh = true)).isEqualTo(empty)
        assertThat(server.requestCount).isEqualTo(3)
    }

    @Test
    fun malformedSimilarityResponseIsRetryableAndNotCached() = runBlocking {
        enqueueSeed()
        respond("[{}]")
        assertThat(service.getSimilar("Portishead", "Roads")).isInstanceOf(RecommendationResult.Failure::class.java)

        enqueueSeed()
        enqueueCandidates()
        assertThat(service.getSimilar("Portishead", "Roads")).isInstanceOf(RecommendationResult.Success::class.java)
        assertThat(server.requestCount).isEqualTo(4)
    }

    @Test
    fun rateLimitUsesStaleResultsAndHonorsCooldown() = runBlocking {
        enqueueSeed()
        enqueueCandidates()
        val cached = service.getSimilar("Portishead", "Roads")
        now += TimeUnit.DAYS.toMillis(8)
        server.enqueue(MockResponse().setResponseCode(429).setHeader("Retry-After", "5"))

        assertThat(service.getSimilar("Portishead", "Roads")).isEqualTo(cached)
        assertThat(service.getSimilar("New Artist", "New Song")).isInstanceOf(RecommendationResult.Failure::class.java)
        assertThat(server.requestCount).isEqualTo(3)

        now += 5_000
        respond("[]")
        assertThat(service.getSimilar("New Artist", "New Song"))
            .isEqualTo(RecommendationResult.Success(emptyList()))
        assertThat(server.requestCount).isEqualTo(4)
    }

    @Test
    fun cancelingARequestReleasesTheProviderForTheNextSeed() = runBlocking {
        val failures = java.util.concurrent.ConcurrentLinkedQueue<String>()
        val client = OkHttpClient.Builder().eventListener(object : EventListener() {
            override fun callFailed(call: Call, ioe: java.io.IOException) {
                failures.add("${call.request().url.queryParameter("recording_name")}: $ioe")
            }
        }).build()
        service = ListenBrainzService(server.url("/").toString(), client, requestSpacingMs = 0)
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse =
                MockResponse().setBody("[]").addHeader("Connection", "close").apply {
                    if (request.requestUrl?.queryParameter("recording_name") == "Old Song") {
                        setBodyDelay(2, TimeUnit.SECONDS)
                    }
                }
        }
        val abandoned = launch { service.getSimilar("Old Artist", "Old Song") }
        val first = withContext(Dispatchers.IO) { server.takeRequest(2, TimeUnit.SECONDS) }
        assertThat(first?.requestUrl?.queryParameter("recording_name")).isEqualTo("Old Song")
        abandoned.cancelAndJoin()

        val next = service.getSimilar("New Artist", "New Song")
        com.google.common.truth.Truth.assertWithMessage("$failures; requests=${server.requestCount}")
            .that(next)
            .isEqualTo(RecommendationResult.Success(emptyList()))
        assertThat(server.requestCount).isEqualTo(2)
    }

    private fun respond(body: String) {
        server.enqueue(MockResponse().setBody(body))
    }

    private fun enqueueSeed(title: String = "Roads") = respond(
        """[{"recording_mbid":"$SEED","artist_credit_name":"Portishead","recording_name":"$title"}]"""
    )

    private fun enqueueCandidates() = respond(
        """[
            {"recording_mbid":"$SEED","reference_mbid":"$SEED"},
            {"recording_mbid":"f3bba4cd-8018-468b-902e-bc8f029593e5","reference_mbid":"$SEED",
             "recording_name":"Teardrop","artist_credit_name":"Massive Attack",
             "caa_id":12203062606,"caa_release_mbid":"$RELEASE","score":350},
            {"recording_mbid":"0e6871fc-d16f-4cc8-86fc-c8d368f906d4","reference_mbid":"$SEED",
             "recording_name":"In the Waiting Line","artist_credit_name":"Zero 7",
             "caa_id":null,"caa_release_mbid":null,"score":153}
        ]"""
    )

    private companion object {
        const val SEED = "8a49dba0-253a-4535-b87f-78bb035336ce"
        const val RELEASE = "6e512ec0-1316-4abb-b6b6-07dbd8b005ed"
    }
}
