package com.metrolist.shared.ytsite

import androidx.compose.ui.graphics.ImageBitmap
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.utils.bucketedArtworkUrl
import com.metrolist.shared.utils.isYouTubeArtworkUrl
import com.metrolist.shared.youtube.playback.HlsStreamVariant
import com.metrolist.shared.youtube.playback.isIosH264Codec
import com.metrolist.shared.youtube.playback.parseHlsItag
import com.metrolist.shared.youtube.playback.parseHlsMasterPlaylist
import com.metrolist.shared.youtube.playback.selectHlsVideoVariant
import com.russhwolf.settings.MapSettings
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class YtColourTest {
    @AfterTest
    fun resetScopes() {
        YtColourStyle.replaceScopesStorageForTest(null, null)
        Settings.replaceSharedForTest(null)
    }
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

    @Test
    fun feedThumbnailBucketDoesNotPromoteMqdefaultToMaxres() {
        val mq = "https://i.ytimg.com/vi/nVufQUfZaco/mqdefault.jpg"
        assertEquals(mq, bucketedArtworkUrl(mq, 320))
        assertEquals(mq, bucketedArtworkUrl(mq, 480))
        assertEquals("https://i.ytimg.com/vi/nVufQUfZaco/maxresdefault.jpg", bucketedArtworkUrl(mq, 960))
        assertTrue(isYouTubeArtworkUrl(mq))
        assertTrue(!isYouTubeArtworkUrl("https://lh3.googleusercontent.com/abc=s256"))
    }

    @Test
    fun jobCacheRespectsTtlClearAndFlaggedField() =
        runBlocking {
            Settings.replaceSharedForTest(Settings(MapSettings()))
            var now = 0L
            val jobCalls = AtomicInteger(0)
            val source =
                object : YtColourSource {
                    override suspend fun states(videoId: String): YtColourStates? = null

                    override fun videoUrl(videoId: String) = "https://pc.test/colour/$videoId/video.mp4"

                    override fun isOwn(url: String) = url.startsWith("https://pc.test/")

                    override suspend fun picture(
                        videoId: String,
                        name: String,
                    ): ImageBitmap? = null

                    override suspend fun job(videoId: String): YtColourJob {
                        jobCalls.incrementAndGet()
                        return parseColourJob("""{"state":"failed","flagged":true,"percent":100,"reason":"the PC's check says the words or timing look wrong"}""")
                    }

                    override suspend fun request(
                        videoId: String,
                        title: String,
                    ) = YtColourJob("queued")

                    override suspend fun report(
                        videoId: String,
                        lags: List<Int>,
                    ) = Unit
                }
            val colour = YtColour(source, clockMs = { now })
            val first = colour.job("O-NBEY9NUAs")
            assertEquals("failed", first.state)
            assertTrue(first.flagged)
            assertEquals(1, jobCalls.get())

            // Re-open within 8 s reuses cache instead of spamming /job.
            now = 5_000L
            assertTrue(colour.job("O-NBEY9NUAs").flagged)
            assertEquals(1, jobCalls.get())

            // Past 8 s TTL refetches.
            now = 9_000L
            colour.job("O-NBEY9NUAs")
            assertEquals(2, jobCalls.get())

            // Force bypasses cache.
            colour.job("O-NBEY9NUAs", force = true)
            assertEquals(3, jobCalls.get())
        }

    @Test
    fun perfTrackerEmitsOncePerWatchOpenAndIgnoresStaleIds() {
        var now = 1_000L
        val tracker = YtPerfTracker { now }
        tracker.markOpen("nVufQUfZaco")
        now = 1_120L
        tracker.markPcWaitDone("nVufQUfZaco", foundPc = true)
        now = 1_410L
        tracker.markAudioReady("nVufQUfZaco")
        tracker.markAudioReady("wrongVideo1")
        now = 1_460L
        tracker.markAudioItemReady("nVufQUfZaco")
        tracker.markAudioError("nVufQUfZaco", "ok")
        tracker.markAudioRoute("nVufQUfZaco", "Speaker")
        now = 1_530L
        tracker.markVideoReady("nVufQUfZaco", "pc", "pc_copy")
        now = 1_620L
        assertNull(
            tracker.markAudioPlaying("nVufQUfZaco", waitMs = 210L, tapInstalled = true, src = "sabr", route = "Speaker", err = "ok"),
        )
        now = 1_690L
        assertEquals(
            """{"audio_ms":410,"audio_rtp_ms":460,"audio_play_ms":620,"audio_wait_s":0.210,"audio_tap":1,"audio_src":"sabr","audio_route":"Speaker","audio_err":"ok","pc_wait_ms":120,"video_ready_ms":530,"first_frame_ms":690,"vid_w":1280,"vid_h":720,"path":"pc","stage":"ok","detail":"pc_copy"}""",
            tracker.markFirstFrame("nVufQUfZaco", videoWidth = 1280, videoHeight = 720),
        )
        // Second call for the same open sends nothing, and audio_play follow-up is skipped since audio was already included.
        assertNull(tracker.markFirstFrame("nVufQUfZaco", videoWidth = 1280, videoHeight = 720))
        assertNull(tracker.markAudioPlaying("nVufQUfZaco", waitMs = 210L, tapInstalled = true, src = "sabr", route = "Speaker", err = "ok"))
        // Next watch open: Attempt 1 fails, deduplicates same stage, Attempt 2 succeeds with retry + video_ready2_ms.
        now = 5_000L
        tracker.markOpen("otherVideo1")
        now = 5_250L
        tracker.markVideoReady("otherVideo1", "yt", "hls_232")
        now = 5_600L
        assertEquals(
            """{"video_ready_ms":250,"path":"yt","stage":"av_err_-11800","detail":"hls_232"}""",
            tracker.markFailure("otherVideo1", "av_err_-11800", "hls_232"),
        )
        assertNull(tracker.markFailure("otherVideo1", "av_err_-11800", "hls_232"))
        now = 6_100L
        tracker.markAttempt("otherVideo1", 1, "yt", "mp4_136")
        now = 6_400L
        assertEquals(
            """{"video_ready_ms":250,"video_ready2_ms":1100,"first_frame_ms":1400,"vid_w":640,"vid_h":360,"retry":1,"path":"yt","stage":"attempt2_ok","detail":"mp4_136"}""",
            tracker.markFirstFrame("otherVideo1", videoWidth = 640, videoHeight = 360),
        )
        // Stale ID failure is ignored.
        assertNull(tracker.markFailure("wrongVideo1", "no_video", "yt"))
        // Slow audio (playing AFTER first frame rendered) emits one follow-up stage="audio_play" line.
        now = 10_000L
        tracker.markOpen("slowAudio11")
        now = 10_150L
        tracker.markAudioItemReady("slowAudio11")
        now = 10_250L
        tracker.markVideoReady("slowAudio11", "pc", "pc_copy")
        now = 10_300L
        assertEquals(
            """{"audio_rtp_ms":150,"video_ready_ms":250,"first_frame_ms":300,"vid_w":1280,"vid_h":692,"path":"pc","stage":"ok","detail":"pc_copy"}""",
            tracker.markFirstFrame("slowAudio11", videoWidth = 1280, videoHeight = 692),
        )
        now = 11_450L
        assertEquals(
            """{"audio_rtp_ms":150,"audio_play_ms":1450,"audio_wait_s":1.250,"audio_tap":0,"audio_src":"VISIONOS","audio_route":"BluetoothA2DPOutput","audio_err":"OSStatus:560030580","path":"pc","stage":"audio_play"}""",
            tracker.markAudioPlaying(
                "slowAudio11",
                waitMs = 1_250L,
                tapInstalled = false,
                src = "VISIONOS",
                route = "BluetoothA2DPOutput",
                err = "OSStatus:560030580",
            ),
        )
        assertNull(tracker.markAudioPlaying("slowAudio11", waitMs = 1_300L, tapInstalled = false, src = "VISIONOS", route = "Speaker", err = "ok"))
    }

    @Test
    fun highResThumbnailUpgradesMqdefaultWithoutChangingFeedUrl() {
        val mq = "https://i.ytimg.com/vi/nVufQUfZaco/mqdefault.jpg"
        assertEquals("https://i.ytimg.com/vi/nVufQUfZaco/maxresdefault.jpg", preferHighResWideThumbnail("nVufQUfZaco", mq))
        assertEquals(mq, wideThumbnailUrl("nVufQUfZaco", "https://i.ytimg.com/vi/nVufQUfZaco/hqdefault.jpg"))
        assertEquals("https://i.ytimg.com/vi/nVufQUfZaco/hq720.jpg", preferHighResWideThumbnail("nVufQUfZaco", "https://i.ytimg.com/vi/nVufQUfZaco/hq720.jpg"))
        assertEquals("https://lh3.googleusercontent.com/abc=s256", preferHighResWideThumbnail("nVufQUfZaco", "https://lh3.googleusercontent.com/abc=s256"))
    }

    @Test
    fun sanitizePerfTokenStripsUnsafeCharsAndCapsLength() {
        assertEquals("a_b_c:1-2.3", sanitizePerfToken("a b/c:1-2.3"))
        assertEquals("x".repeat(32), sanitizePerfToken("x".repeat(50)))
        assertNull(sanitizePerfToken("   "))
        assertNull(sanitizePerfToken(null))
    }

    @Test
    fun iosHlsCodecFilterSelectsOnlyH264AndExcludesVp9Av1() {
        val master =
            """
            #EXTM3U
            #EXT-X-STREAM-INF:BANDWIDTH=1800000,CODECS="vp09.00.40.08,mp4a.40.2",RESOLUTION=1920x1080
            https://manifest.googlevideo.com/api/manifest/hls_playlist/itag/248/index.m3u8
            #EXT-X-STREAM-INF:BANDWIDTH=2600000,CODECS="avc1.640028,mp4a.40.2",RESOLUTION=1920x1080
            https://manifest.googlevideo.com/api/manifest/hls_playlist/itag/270/index.m3u8
            #EXT-X-STREAM-INF:BANDWIDTH=1239483,CODECS="vp09.00.31.08,mp4a.40.2",RESOLUTION=1280x720
            https://manifest.googlevideo.com/api/manifest/hls_playlist/itag/247/index.m3u8
            #EXT-X-STREAM-INF:BANDWIDTH=711028,CODECS="vp09.00.30.08,mp4a.40.2",RESOLUTION=854x480
            https://manifest.googlevideo.com/api/manifest/hls_playlist/itag/244/index.m3u8
            #EXT-X-STREAM-INF:BANDWIDTH=692851,CODECS="avc1.4D401F,mp4a.40.2",RESOLUTION=854x480
            https://manifest.googlevideo.com/api/manifest/hls_playlist/itag/231/index.m3u8
            #EXT-X-STREAM-INF:BANDWIDTH=1247175,CODECS="av01.0.05M.08,mp4a.40.2",RESOLUTION=1280x720
            https://manifest.googlevideo.com/api/manifest/hls_playlist/itag/398/index.m3u8
            #EXT-X-STREAM-INF:BANDWIDTH=393689,CODECS="avc1.4D401E,mp4a.40.2",RESOLUTION=640x360
            https://manifest.googlevideo.com/api/manifest/hls_playlist/itag/230/index.m3u8
            """.trimIndent()
        val variants = parseHlsMasterPlaylist("https://manifest.googlevideo.com/master.m3u8", master)
        assertEquals(7, variants.size)
        val picked720 = selectHlsVideoVariant(variants, maxHeight = 720, requireH264 = true)
        assertEquals(480, picked720?.height)
        assertEquals(231, parseHlsItag(picked720!!.url))
        assertTrue(isIosH264Codec(picked720.codecs))
        // Fallback when none <= 240: lowest H.264 variant (360p itag=230), never VP9/AV1.
        val pickedLow = selectHlsVideoVariant(variants, maxHeight = 240, requireH264 = true)
        assertEquals(230, parseHlsItag(pickedLow!!.url))
        // Playlists with only VP9/AV1/unknown return null for iOS H.264.
        val noH264 =
            listOf(
                HlsStreamVariant("https://example.com/1.m3u8", 100, 1280, 720, "vp09.00.31.08"),
                HlsStreamVariant("https://example.com/2.m3u8", 100, 1280, 720, "av01.0.05M.08"),
                HlsStreamVariant("https://example.com/3.m3u8", 100, 1280, 720, ""),
            )
        assertNull(selectHlsVideoVariant(noH264, maxHeight = 720, requireH264 = true))
        // Non-H264-strict iOS live filter still drops vp09/vp9/av01.
        assertNull(selectHlsVideoVariant(noH264.take(2), maxHeight = 720, requireH264 = false))
    }

    @Test
    fun liveModeSkipsBurnedCopyWhenCuesExistAndJobParsesViPending() =
        runBlocking {
            Settings.replaceSharedForTest(Settings(MapSettings()))
            val sampleCues =
                YtColourStyle.parseCuesJson(
                    """[{"start":0.0,"end":2.0,"lang":"en","en":"Hi","col":{"tok":[["Hi","",0,0.0,1.0]]}}]""",
                )
            val source =
                object : YtColourSource {
                    override suspend fun states(videoId: String) = states
                    override suspend fun cues(videoId: String) = sampleCues
                    override fun videoUrl(videoId: String) = "https://pc.test/colour/$videoId/video.mp4"
                    override fun isOwn(url: String) = url.startsWith("https://pc.test/")
                    override suspend fun picture(videoId: String, name: String): ImageBitmap? = null
                    override suspend fun job(videoId: String) = YtColourJob("none")
                    override suspend fun request(videoId: String, title: String) = YtColourJob("queued")
                    override suspend fun report(videoId: String, lags: List<Int>) = Unit
                }
            val colour = YtColour(source)
            colour.states("vidLive1")
            // Classic default uses burned PC copy
            assertEquals("https://pc.test/colour/vidLive1/video.mp4", colour.copyFor("vidLive1"))
            // Switching to live effect + loading cues skips burned copy and draws on top
            colour.updateStyle(YtColourStyle.DEFAULT.copy(effect = "flip"))
            colour.cues("vidLive1")
            assertNull(colour.copyFor("vidLive1"))
            assertTrue(colour.drawsOnTop("vidLive1"))
            // vi_pending parses cleanly
            assertEquals(7, parseColourJob("""{"state":"done","percent":100,"vi_pending":7}""").viPending)
        }

    @Test
    fun liveModeGatesVideoMp4UntilCuesLoadAndFixesColourWayLabel() =
        runBlocking {
            Settings.replaceSharedForTest(Settings(MapSettings()))
            var scopeJson: String? = null
            YtColourStyle.replaceScopesStorageForTest({ scopeJson }, { scopeJson = it; true })
            val viCues =
                YtColourStyle.parseCuesJson(
                    """[{"start":0.0,"end":2.0,"lang":"vi","en":"Hi","col":{"tok":[["Hi","",0,0.0,1.0]]}}]""",
                )
            val cuesCalls = AtomicInteger(0)
            val source =
                object : YtColourSource {
                    override suspend fun states(videoId: String) = states
                    override suspend fun cues(videoId: String): YtColourStyle.CueList? {
                        cuesCalls.incrementAndGet()
                        delay(80)
                        return if (videoId == "noCuesVid11") null else viCues
                    }
                    override fun videoUrl(videoId: String) = "https://pc.test/colour/$videoId/video.mp4"
                    override fun isOwn(url: String) = url.startsWith("https://pc.test/")
                    override suspend fun picture(videoId: String, name: String): ImageBitmap? = null
                    override suspend fun job(videoId: String) = YtColourJob("none")
                    override suspend fun request(videoId: String, title: String) = YtColourJob("queued")
                    override suspend fun report(videoId: String, lags: List<Int>) = Unit
                }
            val colour = YtColour(source)
            // Bug B: Classic mode reports "in the video (our file)"
            colour.states("viVideo0001")
            assertEquals("in the video (our file)", colourWay(colour, "viVideo0001"))

            // Switch to Live text via by_lang["vi"] scope while global stays Classic
            val noSpin = YtColourStyle.BUILTIN_PRESETS.first { it.name == "Neon Dust (No Spin)" }
            assertTrue(colour.setScopedStyle(YtColourStyle.SCOPE_LANG, "viVideo0001", "vi", noSpin.style))
            // Bug C: even before cues.json finishes loading, awaitCopyFor MUST wait and return null (no 18-37 MB video.mp4!)
            assertNull(colour.copyFor("viVideo0002"))
            val copy = colour.awaitCopyFor("viVideo0002", timeoutMs = 1_500L)
            assertNull(copy)
            assertEquals(1, cuesCalls.get())
            assertTrue(colour.isLiveActive("viVideo0002"))
            assertTrue(colour.drawsOnTop("viVideo0002"))
            assertEquals("vi", colour.detectedLang("viVideo0002"))
            // Bug B: Live text active reports accurate live label, NOT "in the video (our file)"!
            assertEquals("drawn on top (live text)", colourWay(colour, "viVideo0002"))

            // Missing cues.json falls back cleanly to burned video.mp4
            val fallback = colour.awaitCopyFor("noCuesVid11", timeoutMs = 1_500L)
            assertEquals("https://pc.test/colour/noCuesVid11/video.mp4", fallback)
            assertFalse(colour.isLiveActive("noCuesVid11"))
            assertEquals("in the video (our file)", colourWay(colour, "noCuesVid11"))
        }

    @Test
    fun toggleCustomPersistsLastOnAcrossRestartAndRestoresOnTop() {
        val sharedSettings = Settings(MapSettings())
        Settings.replaceSharedForTest(sharedSettings)
        val first = YtColour(null)
        assertEquals(COLOUR_IN_VIDEO, first.mode)

        // Move to COLOUR_ON_TOP, turn OFF, recreate YtColour (simulating app restart), turn ON -> restores COLOUR_ON_TOP
        first.nextMode()
        assertEquals(COLOUR_ON_TOP, first.mode)
        assertEquals(COLOUR_ON_TOP, sharedSettings.settings.getString("jtube_colour_last_on", ""))
        first.toggleCustom()
        assertEquals(COLOUR_OFF, first.mode)
        assertEquals(COLOUR_ON_TOP, sharedSettings.settings.getString("jtube_colour_last_on", ""))

        val restarted = YtColour(null)
        assertEquals(COLOUR_OFF, restarted.mode)
        restarted.toggleCustom()
        assertEquals(COLOUR_ON_TOP, restarted.mode)

        // Invalid persisted last_on falls back cleanly to COLOUR_IN_VIDEO
        sharedSettings.settings.putString("jtube_colour_mode", COLOUR_OFF)
        sharedSettings.settings.putString("jtube_colour_last_on", "bogus")
        val sanitized = YtColour(null)
        sanitized.toggleCustom()
        assertEquals(COLOUR_IN_VIDEO, sanitized.mode)
    }

    @Test
    fun liveModeToggleZeroReloadWantedCopyAndMountedOverlayState() =
        runBlocking {
            Settings.replaceSharedForTest(Settings(MapSettings()))
            val liveCues =
                YtColourStyle.parseCuesJson(
                    """[{"start":0.0,"end":2.0,"lang":"en","en":"Hi","col":{"tok":[["Hi","",0,0.0,1.0]]}}]""",
                )
            val source =
                object : YtColourSource {
                    override suspend fun states(videoId: String) = states
                    override suspend fun cues(videoId: String) = liveCues
                    override fun videoUrl(videoId: String) = "https://pc.test/colour/$videoId/video.mp4"
                    override fun isOwn(url: String) = url.startsWith("https://pc.test/")
                    override suspend fun picture(videoId: String, name: String): ImageBitmap? = null
                    override suspend fun job(videoId: String) = YtColourJob("none")
                    override suspend fun request(videoId: String, title: String) = YtColourJob("queued")
                    override suspend fun report(videoId: String, lags: List<Int>) = Unit
                }
            val colour = YtColour(source)
            val vid = "live564Vid1"
            val loadedStates = colour.states(vid)
            colour.updateStyle(YtColourStyle.DEFAULT.copy(effect = "neon_dust_nospin"))
            colour.cues(vid)

            // Live ON with COLOUR_IN_VIDEO -> wantedCopy == null, liveActive == true, mounted & visible
            assertTrue(colour.isLiveMode(vid))
            assertTrue(colour.isLiveActive(vid))
            assertTrue(isWatchLiveAvailable(true, liveCues, null))
            assertTrue(isWatchLiveActive(colour.mode, true, liveCues, null))
            assertTrue(shouldMountLiveOverlay(isCurrent = true, liveCues = liveCues))
            assertTrue(shouldShowLiveOverlay(colour.mode))
            assertNull(
                watchWantedCopy(colour, vid, liveActive = true, drawsOnTopNow = colour.drawsOnTop(vid), colourStates = loadedStates, colourLoadedForLook = true, showsPc = false, showingUrl = "https://youtube.invalid/v"),
            )

            // Instant video toggle in Live mode goes straight IN_VIDEO -> OFF (never stops at COLOUR_ON_TOP!)
            colour.toggleModeForVideo(vid)
            assertEquals(COLOUR_OFF, colour.mode)
            assertFalse(colour.isLiveActive(vid))
            assertFalse(isWatchLiveActive(colour.mode, true, liveCues, null))
            assertTrue(isWatchLiveAvailable(true, liveCues, null))
            assertTrue(shouldMountLiveOverlay(isCurrent = true, liveCues = liveCues))
            assertFalse(shouldShowLiveOverlay(colour.mode))
            assertNull(
                watchWantedCopy(colour, vid, liveActive = false, drawsOnTopNow = colour.drawsOnTop(vid), colourStates = loadedStates, colourLoadedForLook = true, showsPc = false, showingUrl = "https://youtube.invalid/v"),
            )

            // Restart while OFF still preserves IN_VIDEO (and ON_TOP when ON_TOP was active)
            val restarted = YtColour(source)
            restarted.states(vid)
            restarted.cues(vid)
            assertEquals(COLOUR_OFF, restarted.mode)
            restarted.toggleModeForVideo(vid)
            assertEquals(COLOUR_IN_VIDEO, restarted.mode)
            assertTrue(restarted.isLiveActive(vid))
            assertTrue(shouldShowLiveOverlay(restarted.mode))
            assertNull(
                watchWantedCopy(restarted, vid, liveActive = true, drawsOnTopNow = restarted.drawsOnTop(vid), colourStates = loadedStates, colourLoadedForLook = true, showsPc = false, showingUrl = "https://youtube.invalid/v"),
            )

            // Classic burned-in MP4 swaps PC URL <-> null cleanly on toggleCustom
            restarted.updateStyle(YtColourStyle.DEFAULT)
            assertFalse(restarted.isLiveMode(vid))
            val pcUrl = "https://pc.test/colour/$vid/video.mp4"
            assertEquals(
                pcUrl,
                watchWantedCopy(restarted, vid, liveActive = false, drawsOnTopNow = false, colourStates = loadedStates, colourLoadedForLook = true, showsPc = false, showingUrl = "https://youtube.invalid/v"),
            )
            restarted.toggleCustom()
            assertEquals(COLOUR_OFF, restarted.mode)
            assertNull(
                watchWantedCopy(restarted, vid, liveActive = false, drawsOnTopNow = false, colourStates = loadedStates, colourLoadedForLook = true, showsPc = true, showingUrl = pcUrl),
            )
            restarted.toggleCustom()
            assertEquals(COLOUR_IN_VIDEO, restarted.mode)
            assertEquals(
                pcUrl,
                watchWantedCopy(restarted, vid, liveActive = false, drawsOnTopNow = false, colourStates = loadedStates, colourLoadedForLook = true, showsPc = false, showingUrl = "https://youtube.invalid/v"),
            )
        }
}
