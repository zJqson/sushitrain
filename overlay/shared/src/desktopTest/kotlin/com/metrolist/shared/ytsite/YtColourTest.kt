package com.metrolist.shared.ytsite

import androidx.compose.ui.graphics.ImageBitmap
import com.metrolist.shared.settings.Settings
import com.russhwolf.settings.MapSettings
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class YtColourTest {
    private val states =
        parseColourStates(
            """{"w":1280,"h":720,"y":484,"band":172,
               "states":[[0,""],[690,"s00000.png"],[990,"s00001.png"],[3060,""],[3560,"s00007.png"]]}""",
        )

    private fun at(
        position: Long,
        delayMs: Int = 0,
    ) = states.name(states.indexAt(position, delayMs))

    @Test
    fun aBoxNeverShowsBeforeItsStart() {
        assertEquals("", at(-5))
        assertEquals("", at(689))
        assertEquals("s00000.png", at(690))
        assertEquals("s00000.png", at(989))
        assertEquals("s00001.png", at(990))
        assertEquals("", at(3100))
        assertEquals("s00007.png", at(10_000))
        assertEquals(484, states.top)
        assertEquals(172, states.band)
    }

    @Test
    fun timingMovesEveryBoxLaterOrEarlier() {
        assertEquals("", at(700, delayMs = 50))
        assertEquals("s00000.png", at(740, delayMs = 50))
        assertEquals("s00000.png", at(640, delayMs = -50))
    }

    @Test
    fun picturesAheadAndOddNames() {
        assertEquals(listOf("s00001.png", "s00007.png"), states.upcoming(1, 4))
        val odd = parseColourStates("""{"w":1,"h":1,"y":0,"band":1,"states":[[5,"../secret.png"],[9,"a/b.png"]]}""")
        assertEquals(listOf("", ""), odd.names)
    }

    @Test
    fun theQueuesAnswerAndThePcAddress() {
        val working = parseColourJob("""{"state":"working","percent":42,"eta_s":90,"reason":""}""")
        assertEquals(true, working.running)
        assertEquals(42, working.percent)
        assertEquals(90, working.etaSeconds)
        assertEquals("none", parseColourJob("""{}""").state)
        assertEquals("kids rule", parseColourJob("""{"state":"failed","reason":"kids rule"}""").reason)
        assertEquals("https://pc.example.ts.net:7443", pcAddressFrom("""{"url":"https://pc.example.ts.net:7443/"}"""))
        assertEquals("http://192.168.0.2:47841", pcAddressFrom("""{"url":"http://192.168.0.2:47841"}"""))
        assertNull(pcAddressFrom("""{"url":"http://pc.example.com"}"""))
        assertNull(pcAddressFrom("not json"))
    }

    @Test
    fun overlayClockSmoothsWobbleAndSnapsOnSeekOrSteady() {
        val clock = YtOverlayClock(alpha = 0.2, jumpThresholdMs = 250L)
        assertEquals(1000L, clock.smooth(1000L, isPlaying = true))
        // small forward wobble is damped (1000 + 0.2 * 50 = 1010)
        assertEquals(1010L, clock.smooth(1050L, isPlaying = true))
        // backward jitter does not snap all the way down
        assertEquals(1006L, clock.smooth(990L, isPlaying = true))
        // steady unchanged reading snaps immediately (preserves exact seek timing tests)
        assertEquals(990L, clock.smooth(990L, isPlaying = true))
        // large jump (> 250 ms) snaps immediately
        assertEquals(5000L, clock.smooth(5000L, isPlaying = true))
        // paused always snaps
        assertEquals(5050L, clock.smooth(5050L, isPlaying = false))
    }

    @Test
    fun colourLookLabelsCoverSupportedValues() {
        assertEquals(listOf("auto", "en", "vi", "en+vi"), COLOUR_LOOKS)
        assertEquals("English", colourLookLabel(COLOUR_LOOK_EN))
        assertEquals("Vietnamese", colourLookLabel(COLOUR_LOOK_VI))
        assertEquals("Both (EN+VI)", colourLookLabel(COLOUR_LOOK_BOTH))
        assertEquals("Auto", colourLookLabel(COLOUR_LOOK_AUTO))
    }

    @Test
    fun statesCacheCoalescesRespectsTtlAndIsolatesLooks() =
        runBlocking {
            Settings.replaceSharedForTest(Settings(MapSettings()))
            var now = 0L
            val calls = AtomicInteger(0)
            val missingCalls = AtomicInteger(0)
            val lookedUp = mutableListOf<String>()
            val source =
                object : YtColourSource {
                    override suspend fun states(videoId: String): YtColourStates? = states(videoId, COLOUR_LOOK_EN)

                    override suspend fun states(
                        videoId: String,
                        look: String,
                    ): YtColourStates? {
                        synchronized(lookedUp) { lookedUp += "$videoId|$look" }
                        if (videoId == "missing") {
                            missingCalls.incrementAndGet()
                            return null
                        }
                        calls.incrementAndGet()
                        delay(40)
                        return states
                    }

                    override fun videoUrl(videoId: String) = videoUrl(videoId, COLOUR_LOOK_EN)

                    override fun videoUrl(
                        videoId: String,
                        look: String,
                    ) = "https://pc.test/colour/$videoId/video.mp4?look=$look"

                    override fun isOwn(url: String) = url.startsWith("https://pc.test/")

                    override suspend fun picture(
                        videoId: String,
                        name: String,
                    ): ImageBitmap? = null

                    override suspend fun job(videoId: String) = YtColourJob("none")

                    override suspend fun request(
                        videoId: String,
                        title: String,
                    ) = YtColourJob("none")

                    override suspend fun report(
                        videoId: String,
                        lags: List<Int>,
                    ) = Unit
                }
            val colour = YtColour(source, clockMs = { now })

            // Concurrent callers coalesce into a single fetch.
            val a = async { colour.states("vid1", COLOUR_LOOK_EN) }
            val b = async { colour.states("vid1", COLOUR_LOOK_EN) }
            val c = async { colour.states("vid1", COLOUR_LOOK_EN) }
            assertEquals(listOf(states, states, states), listOf(a.await(), b.await(), c.await()))
            assertEquals(1, calls.get())

            // Found states stay cached for 5 min (still warm at 4 min, expired past 5 min).
            now = 240_000L
            colour.states("vid1", COLOUR_LOOK_EN)
            assertEquals(1, calls.get())

            // Switching look bypasses the old look's cache immediately.
            colour.chooseLanguage(COLOUR_LOOK_VI)
            assertEquals("https://pc.test/colour/vid1/video.mp4?look=vi", colour.awaitCopyFor("vid1"))
            assertEquals(2, calls.get())
            assertTrue("vid1|vi" in lookedUp)

            // Past 5 min, English refetches.
            now = 301_000L
            colour.chooseLanguage(COLOUR_LOOK_EN)
            colour.states("vid1", COLOUR_LOOK_EN)
            assertEquals(3, calls.get())

            // Missing (404) stays cached for only 30 s.
            assertNull(colour.states("missing", COLOUR_LOOK_EN))
            now = 310_000L
            assertNull(colour.states("missing", COLOUR_LOOK_EN))
            assertEquals(1, missingCalls.get())
            now = 335_000L
            assertNull(colour.states("missing", COLOUR_LOOK_EN))
            assertEquals(2, missingCalls.get())
        }

    @Test
    fun awaitCopyForReturnsPcUrlSkipsWhenOffAndBoundsTimeout() =
        runBlocking {
            Settings.replaceSharedForTest(Settings(MapSettings()))
            val calls = AtomicInteger(0)
            val source =
                object : YtColourSource {
                    override suspend fun states(videoId: String): YtColourStates? {
                        calls.incrementAndGet()
                        if (videoId == "slow") delay(5_000) else delay(60)
                        return states
                    }

                    override fun videoUrl(videoId: String) = videoUrl(videoId, COLOUR_LOOK_EN)

                    override fun videoUrl(
                        videoId: String,
                        look: String,
                    ) = "https://pc.test/colour/$videoId/video.mp4?look=$look"

                    override fun isOwn(url: String) = url.startsWith("https://pc.test/")

                    override suspend fun picture(
                        videoId: String,
                        name: String,
                    ): ImageBitmap? = null

                    override suspend fun job(videoId: String) = YtColourJob("none")

                    override suspend fun request(
                        videoId: String,
                        title: String,
                    ) = YtColourJob("none")

                    override suspend fun report(
                        videoId: String,
                        lags: List<Int>,
                    ) = Unit
                }
            val colour = YtColour(source)
            assertEquals("https://pc.test/colour/fast/video.mp4?look=en", colour.awaitCopyFor("fast", timeoutMs = 1_000L))
            assertEquals(1, calls.get())

            // Timeout returns null promptly instead of hanging startup.
            assertNull(colour.awaitCopyFor("slow", timeoutMs = 120L))

            // Mode OFF skips network completely.
            Settings.shared.settings.putString("jtube_colour_mode", COLOUR_OFF)
            val offColour = YtColour(source)
            val before = calls.get()
            assertNull(offColour.awaitCopyFor("another", timeoutMs = 1_000L))
            assertEquals(before, calls.get())
        }
}
