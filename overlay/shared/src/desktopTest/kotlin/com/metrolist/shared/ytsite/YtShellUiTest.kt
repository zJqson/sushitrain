package com.metrolist.shared.ytsite

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.unit.Density
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.ui.playback.LocalPlaybackController
import com.metrolist.shared.ui.playback.PlaybackController
import com.metrolist.shared.ui.playback.PlaybackUiState
import com.metrolist.shared.youtube.playback.PlaybackResource
import com.russhwolf.settings.MapSettings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import java.io.File
import kotlin.random.Random
import kotlin.time.Duration.Companion.minutes
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** A player that only remembers what it was asked to do. */
private class FakePlayer(
    /** Behave like the phone's player: a video picture (which the PC's burned copy can replace) is really shown. */
    private val showsPictures: Boolean = false,
    private val awaitPcCopyInSetVideoMode: Boolean = false,
) : PlaybackController {
    override val state = MutableStateFlow(PlaybackUiState())
    var videoWanted = false
    val videoModeCalls = mutableListOf<Boolean>()

    override fun play(
        song: SongItem,
        queue: List<SongItem>,
        songsOnly: Boolean,
    ) {
        val list = queue.ifEmpty { listOf(song) }
        state.value =
            PlaybackUiState(
                currentSong = song,
                isPlaying = true,
                queue = list,
                currentQueueIndex = list.indexOfFirst { it.id == song.id },
                durationMs = (song.duration ?: 0L) * 1000,
            )
    }

    override fun shuffleQueue(
        songs: List<SongItem>,
        queueTitle: String?,
        songsOnly: Boolean,
    ) = Unit

    override fun togglePlayPause() = state.update { it.copy(isPlaying = !it.isPlaying) }

    override fun seekTo(positionMs: Long) = state.update { it.copy(positionMs = positionMs) }

    override fun skipToNext() = move(1)

    override fun skipToPrevious() = move(-1)

    private fun move(step: Int) {
        val now = state.value
        val next = now.queue.getOrNull(now.currentQueueIndex + step) ?: return
        play(next, now.queue)
    }

    override fun setPlaybackSpeed(speed: Float) = state.update { it.copy(playbackSpeed = speed) }

    override fun startRadio(song: SongItem) = Unit

    override fun playNext(songs: List<SongItem>) = Unit

    override fun addToQueue(songs: List<SongItem>) = state.update { it.copy(queue = it.queue + songs) }

    override fun setVideoMode(wantVideo: Boolean) {
        videoWanted = wantVideo
        videoModeCalls += wantVideo
        val id = state.value.currentSong?.id ?: return
        if (!showsPictures) return
        val picture =
            if (wantVideo) {
                val pcUrl =
                    if (awaitPcCopyInSetVideoMode) {
                        kotlinx.coroutines.runBlocking { YtColourVideo.awaitPcCopy(id) }
                    } else {
                        null
                    }
                if (pcUrl != null) {
                    PlaybackResource(id, "", emptyMap(), null, null, videoUrl = pcUrl)
                } else {
                    YtColourVideo.apply(id, PlaybackResource(id, "https://youtube.invalid/a", emptyMap(), null, null, videoUrl = YOUTUBE_PICTURE))
                }
            } else {
                null
            }
        state.update { it.copy(isVideoModeActive = wantVideo, videoPlaybackResource = picture) }
    }
}

private const val YOUTUBE_PICTURE = "https://youtube.invalid/v"
private const val PC_PICTURE = "https://pc.test/colour/WbM7GP7QoEM/video.mp4"

/** Parsed read-only test fixtures so randomUse never re-reads/re-parses 100 KB JSON on every click. */
private object ParsedFixtures {
    private val jsonCache = HashMap<String, JsonElement>()
    private val pageCache = HashMap<String, YtPage>()
    private val watchCache = HashMap<String, YtWatchInfo>()
    private val commentsCache = HashMap<String, YtComments>()
    private val channelCache = HashMap<String, YtChannelInfo?>()
    private val feedVideosCache: List<YtVideo> by lazy {
        YtParser.parsePage(raw("search")).videos.mapIndexed { index, video ->
            video.copy(
                channelId = "UC${index % 8}",
                isLive = index == 2,
                ageText = if (index == 0) "1 hour ago" else if (index < 3) "${index + 1} hours ago" else video.ageText,
            )
        }
    }
    private val seenVideosCache: List<YtVideo> by lazy {
        feedVideosCache.mapIndexed { index, video -> video.copy(watched = if (index % 3 == 1) 0.6f else 0f) }
    }
    private val facesCache: List<String> by lazy {
        val w = watch("x")
        (listOfNotNull(w.channelAvatar) + w.related.mapNotNull { it.channelAvatar } + feedVideosCache.mapNotNull { it.channelAvatar }).distinct()
    }

    @Synchronized
    fun raw(name: String): JsonElement =
        jsonCache.getOrPut(name) {
            Json.parseToJsonElement(checkNotNull(FakeRepository::class.java.getResource("/ytsite/$name.json")).readText())
        }

    @Synchronized
    fun page(name: String): YtPage = pageCache.getOrPut(name) { YtParser.parsePage(raw(name)) }

    @Synchronized
    fun watch(videoId: String): YtWatchInfo = watchCache.getOrPut(videoId) { YtParser.parseWatch(raw("next"), videoId) }

    @Synchronized
    fun comments(): YtComments = commentsCache.getOrPut("comments") { YtParser.parseComments(raw("comments")).copy(continuation = null) }

    @Synchronized
    fun channel(name: String): YtChannelInfo? = channelCache.getOrPut(name) { YtParser.parseChannel(raw(name)) }

    fun feedVideos(): List<YtVideo> = feedVideosCache

    fun seenVideos(): List<YtVideo> = seenVideosCache

    fun faces(): List<String> = facesCache
}

/** YouTube answered from the saved fixtures; nothing goes to the network but the pictures. */
private class FakeRepository(
    private val failEvery: Int = 0,
    private val signedIn: Boolean = false,
    /** For the pictures: the watch page of the video that was opened, with real-looking comments. */
    private val pretty: Boolean = false,
) : YtRepository(loggedIn = { signedIn }) {
    private var requests = 0

    private fun hit(): Unit {
        requests += 1
        check(failEvery == 0 || requests % failEvery != 0) { "made-up network failure" }
    }

    private fun fixture(name: String): JsonElement {
        hit()
        return ParsedFixtures.raw(name)
    }

    /** The fixtures' videos, with a made-up share watched and one of them live, as a signed-in feed has them. */
    private fun feedVideos(): List<YtVideo> {
        hit()
        return ParsedFixtures.feedVideos()
    }

    /** The videos with some watched, as history and playlists show them. */
    private fun seenVideos(): List<YtVideo> {
        hit()
        return ParsedFixtures.seenVideos()
    }

    private fun pictures(): List<String> = feedVideos().mapNotNull { it.thumbnail }

    /** Real channel pictures from the fixtures. */
    private fun faces(): List<String> {
        hit()
        hit()
        return ParsedFixtures.faces()
    }

    private val chips = listOf("All", "Music", "Live", "Gaming", "Podcasts", "Science", "Recently uploaded")

    override suspend fun home(continuation: String?): YtPage =
        when {
            !signedIn -> YtPage(emptyList())
            continuation == null ->
                YtPage(feedVideos(), chips = chips.mapIndexed { index, label -> YtFilterChip(label, if (index == 0) null else "chip $label", index == 0) })
            else -> YtPage(feedVideos().reversed())
        }

    override suspend fun subscriptions(continuation: String?): YtPage = if (signedIn && continuation == null) YtPage(feedVideos()) else YtPage(emptyList())

    override suspend fun history(continuation: String?): YtPage = if (signedIn && continuation == null) YtPage(seenVideos().reversed()) else YtPage(emptyList())

    override suspend fun liked(continuation: String?): YtPage = history(continuation).copy(countText = "5,000 videos")

    override suspend fun playlist(
        id: String,
        continuation: String?,
    ): YtPage = history(continuation).let { it.copy(videos = it.videos.drop(2)) }

    override suspend fun search(
        query: String,
        continuation: String?,
        sort: YtSort,
        filters: YtFilters,
    ): YtPage {
        if (continuation != null) return YtPage(emptyList())
        hit()
        return ParsedFixtures.page("search")
    }

    override suspend fun suggestions(query: String): List<String> = listOf(query, "$query live", "$query remix", "$query new")

    override suspend fun addToPlaylist(
        playlistId: String,
        videoId: String,
    ) = Unit

    override suspend fun channelShorts(channelId: String): YtPage = YtPage(emptyList(), shorts = feedVideos().take(3))

    override suspend fun channelPlaylists(channelId: String): List<YtPlaylist> = playlists()

    override suspend fun watch(videoId: String): YtWatchInfo {
        hit()
        val info = ParsedFixtures.watch(videoId)
        val opened = if (pretty) feedVideos().firstOrNull { it.id == videoId } else null
        return if (opened == null) {
            info
        } else {
            info.copy(
                title = opened.title,
                channelName = opened.channelName,
                channelHandle = "@veritasium",
                channelAvatar = opened.channelAvatar,
                viewsText = opened.viewsText,
                dateText = opened.ageText,
                likeText = "612K",
            )
        }
    }

    override suspend fun moreRelated(continuation: String): YtPage = YtPage(emptyList())

    override suspend fun comments(continuation: String): YtComments {
        hit()
        val real = ParsedFixtures.comments()
        if (!pretty) return real
        val words =
            listOf(
                "I watched this three times and I still cannot believe that the wave came out of nowhere like that.",
                "The way they rebuilt it in the tank is the best part of the whole video.",
                "My grandfather was a sailor and he told me about one of these, nobody believed him.",
            )
        return real.copy(comments = words.mapIndexed { index, text -> YtComment("@viewer$index", text = text, ageText = "1 day ago", likesText = "1.2K") } + real.comments)
    }

    override suspend fun channelVideos(
        channelId: String,
        continuation: String?,
    ): YtPage {
        if (continuation != null) return YtPage(emptyList())
        hit()
        return ParsedFixtures.page("channel_videos").copy(continuation = null, channel = ParsedFixtures.channel("channel_videos"))
    }

    override fun account(): YtAccount = YtAccount("Alex Example", "@alexexample", runCatching { faces().firstOrNull() }.getOrNull())

    override suspend fun unseenNotifications(): Int {
        fixture("search")
        return 12
    }

    override suspend fun createPlaylist(name: String) = Unit

    override suspend fun ownChannelId(): String? = "UCHnyfMqiRRG1u-2MsSQLbXA"

    override suspend fun subscribedChannels(): List<YtChannelTile> {
        val faces = faces()
        return listOf("Veritasium", "Lofi Girl", "Nhạc Trẻ", "Kurzgesagt", "Rick Astley", "Deng Zi Qi", "Tech Daily", "A very long channel name indeed")
            .mapIndexed { index, name -> YtChannelTile("UC$index", name, faces.getOrNull(index % faces.size.coerceAtLeast(1))) }
    }

    override suspend fun playlists(): List<YtPlaylist> {
        val pictures = feedVideos().map { it.thumbnail }
        return listOf(
            YtPlaylist("PL1", "Business", pictures.getOrNull(1 % pictures.size.coerceAtLeast(1)), "15 videos", "Private · Playlist"),
            YtPlaylist("PL2", "Nhạc buồn", pictures.getOrNull(2 % pictures.size.coerceAtLeast(1)), "120 videos", "Private · Playlist"),
        )
    }

    override suspend fun notifications(): List<YtNotification> {
        val videos = feedVideos()
        return videos.take(8).mapIndexed { index, video ->
            YtNotification("${video.channelName} uploaded: ${video.title}", "${index + 1} hours ago", video.id, video.thumbnail, null, index < 3)
        } + YtNotification("Alex posted: a community post without a video", "2 days ago")
    }

    override suspend fun setSubscribed(
        channelId: String,
        subscribe: Boolean,
    ) = Unit

    override suspend fun setLiked(
        videoId: String,
        like: Boolean,
    ) = Unit

    override suspend fun setDisliked(
        videoId: String,
        dislike: Boolean,
    ) = Unit
}

/** A downloader that only remembers what it was asked to save. */
private fun fakeDownloads(): YtDownloads {
    val saved = MutableStateFlow<List<YtVideo>>(emptyList())
    return YtDownloads(saved) { songs ->
        saved.update { list -> songs.map { YtVideo(it.id, it.title) }.filter { new -> list.none { it.id == new.id } } + list }
        songs.size
    }
}

/** A PC that has colour words for one video (or none yet). */
private class FakeColour(
    var ready: Boolean,
    /** His own video on this one video (no words), as the PC says it for a `colorsubs custom` video. */
    custom: String? = null,
) : YtColourSource {
    var requested = 0
    val reported = mutableListOf<Int>()
    val drifts = java.util.concurrent.CopyOnWriteArrayList<Int>()
    private val states =
        if (custom != null) {
            YtColourStates(1280, 720, 0, 0, LongArray(0), emptyList(), custom)
        } else {
            YtColourStates(1280, 720, 484, 172, longArrayOf(0, 1000, 2000, 30_000), listOf("", "s00000.png", "s00001.png", ""))
        }

    override suspend fun states(videoId: String) = states.takeIf { ready && videoId == "WbM7GP7QoEM" }

    override suspend fun cues(videoId: String): YtColourStyle.CueList? =
        if (ready && videoId == "WbM7GP7QoEM") {
            YtColourStyle.parseCuesJson(
                """[{"start":0.0,"end":10.0,"lang":"vi-VN","en":"Hi","vi":"Chao","col":{"tok":[["Chao","Hi",0,0.0,2.0]]}}]""",
            )
        } else {
            null
        }

    override fun videoUrl(videoId: String) = "https://pc.test/colour/$videoId/video.mp4"

    override fun isOwn(url: String) = url.startsWith("https://pc.test/")

    override suspend fun picture(
        videoId: String,
        name: String,
    ): ImageBitmap {
        val bitmap = ImageBitmap(1280, 172)
        val paint = Paint().apply { color = if (name == "s00000.png") Color.Yellow else Color.Green }
        Canvas(bitmap).drawRect(Rect(240f, 40f, 640f, 140f), paint)
        return bitmap
    }

    override suspend fun job(videoId: String) = YtColourJob(if (requested > 0) "working" else "none", percent = 42)

    override suspend fun request(
        videoId: String,
        title: String,
    ): YtColourJob {
        requested += 1
        return YtColourJob("queued")
    }

    override suspend fun report(
        videoId: String,
        lags: List<Int>,
    ) {
        reported += lags
    }

    override suspend fun reportDrift(
        videoId: String,
        ahead: List<Int>,
    ) {
        drifts += ahead
    }
}

/**
 * The screens drawn at the size of an iPhone 13 Pro (390 x 844 points) and used like a person would; pictures of each step are
 * written to build/ytshots for a look before the real phone.
 */
@OptIn(ExperimentalTestApi::class)
class YtShellUiTest {
    @AfterTest
    fun restoreSettings() {
        YtColourStyle.replaceScopesStorageForTest(null, null)
        Settings.replaceSharedForTest(null)
    }

    private fun ComposeUiTest.shot(name: String) {
        waitForIdle()
        Thread.sleep(2500) // thumbnails come from the network
        waitForIdle()
        val bitmap = onAllNodes(isRoot()).onFirst().captureToImage().asSkiaBitmap() // the page, not an open menu
        val jpeg = checkNotNull(Image.makeFromBitmap(bitmap).encodeToData(EncodedImageFormat.JPEG, 80)).bytes
        File("build/ytshots").mkdirs()
        File("build/ytshots/$name.jpg").writeBytes(jpeg)
    }

    private fun ComposeUiTest.await(text: String) {
        try {
            waitUntil("'$text' on screen", 10_000) { onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty() }
        } catch (failure: Throwable) {
            val seen =
                onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.Text)).fetchSemanticsNodes()
                    .flatMap { node -> node.config[SemanticsProperties.Text].map { it.text.replace('\n', ' ') } }
            throw AssertionError("'$text' missing; on screen: ${seen.joinToString(" | ").take(1500)}", failure)
        }
    }

    /** Every screen signed in, at 375 x 667 points like the iPhone 7 (and the S10 pictures of YouTube beside them). */
    @Test
    fun lookAtEveryScreenLikeTheS10() =
        runDesktopComposeUiTest(width = 720, height = 1280) {
            Settings.replaceSharedForTest(Settings(MapSettings()))
            val player = FakePlayer()
            lateinit var shell: YtShellState
            setContent {
                CompositionLocalProvider(LocalDensity provides Density(1.92f), LocalPlaybackController provides player) {
                    val scope = rememberCoroutineScope()
                    shell = remember { YtShellState(scope, FakeRepository(signedIn = true, pretty = true), fakeDownloads()) }
                    Box(Modifier.fillMaxSize()) { YtShell(shell, player, onSignIn = {}) }
                }
            }
            // every screen is tried even when an earlier one fails, so one run shows them all
            val problems = mutableListOf<String>()
            fun step(
                name: String,
                action: () -> Unit,
            ) {
                try {
                    action()
                } catch (failure: Throwable) {
                    problems += "$name: ${failure.message?.take(600)}"
                }
            }
            step("home") {
                await("Are Rogue Waves Real?")
                waitForIdle()
                assertTrue(onAllNodesWithText("Gaming").fetchSemanticsNodes().isEmpty(), "no chips unless switched on")
                shot("look_home")
            }
            step("search") {
                onNodeWithText("Home").performClick()
                waitForIdle()
                onNodeWithContentDescription("Search").performClick()
                waitForIdle()
                shot("look_search_open")
                onNode(hasSetTextAction()).performTextInput("veritasium")
                onNode(hasSetTextAction()).performImeAction()
                await("Are Rogue Waves Real?")
                shot("look_search")
            }
            step("watch") {
                onAllNodes(hasScrollToNodeAction()).onFirst().performScrollToNode(hasText("Why Is Japan", substring = true))
                onNodeWithText("Why Is Japan", substring = true).performClick()
                await("I watched this three times")
                mainClock.advanceTimeBy(5_000) // the player's buttons go away, as on the phone
                shot("look_watch")
                onNodeWithContentDescription("Like").performClick()
                waitForIdle()
                shot("look_watch_liked")
                runOnIdle { shell.back() }
                waitForIdle()
            }
            step("you") {
                // the S10 picture has no video waiting at the bottom: close ours first
                if (onAllNodesWithContentDescription("Close").fetchSemanticsNodes().isNotEmpty()) onNodeWithContentDescription("Close").performClick()
                onNodeWithText("You").performClick()
                await("View channel")
                await("Liked videos")
                shot("look_you")
                runOnIdle { shell.youList.requestScrollToItem(20) }
                await("Downloads")
                shot("look_you_bottom")
                onNodeWithText("Downloads").performClick()
                waitForIdle()
                runOnIdle { shell.back() }
                waitForIdle()
            }
            step("subscriptions") {
                onNodeWithText("Subscriptions").performClick()
                await("Kurzgesagt")
                shot("look_subscriptions")
            }
            step("today") {
                onNodeWithText("Today").performClick()
                waitForIdle()
                shot("look_subscriptions_today")
            }
            step("notifications") {
                onNodeWithText("Notifications").performClick()
                await("community post")
                shot("look_notifications")
            }
            step("chip") {
                onNodeWithText("You").performClick()
                waitForIdle()
                runOnIdle { shell.youList.requestScrollToItem(0) }
                waitForIdle()
                onNodeWithContentDescription("Settings").performClick()
                onNodeWithText("Topic chips on Home: off").performClick()
                onNodeWithText("Home").performClick()
                await("Gaming")
                onNodeWithText("Music").performClick()
                waitForIdle()
                shot("look_home_chip")
            }
            assertTrue(problems.isEmpty(), problems.joinToString(" || "))
        }

    /**
     * Random taps (some twice fast), back presses, searches in several scripts, skips and pauses, a folder of files that
     * changes, and loads that fail now and then: nothing may break.
     */
    @Test
    fun randomUseNeverBreaks() {
        randomUse(20261225, steps = 180)
        randomUse(7, steps = 250)
        randomUse(4242, steps = 250)
    }

    /** The same signed in: the chips, the channel strip, notifications, playlists and the pages behind them. */
    @Test
    fun randomUseSignedInNeverBreaks() {
        // Skiko's v1 runDesktopComposeUiTest enforces a 1-minute wall-clock runTest limit per seed.
        randomUse(31, steps = 80, signedIn = true)
        randomUse(64, steps = 80, signedIn = true)
    }

    /** The same with whole-video saving (shorter: downloads make each step slower and a round has a one-minute limit). */
    @Test
    fun randomUseWithSavingNeverBreaks() {
        randomUse(99, steps = 130, saves = true)
    }

    private fun randomUse(
        seed: Int,
        steps: Int = 250,
        saves: Boolean = false,
        signedIn: Boolean = false,
    ) {
        runDesktopComposeUiTest(width = 780, height = 1688, testTimeout = 2.minutes) {
            Settings.replaceSharedForTest(Settings(MapSettings()))
            val player = FakePlayer()
            val random = Random(seed)
            val trail = ArrayList<String>()
            val began = System.currentTimeMillis()
            val words = listOf("a", "phở bò", "日本語の動画", "🎬 x", "   ")
            val folder =
                YtLocalFiles(
                    list = {
                        if (random.nextInt(5) == 0) {
                            emptyList()
                        } else {
                            listOf(
                                localFile("/docs", "Phở 日本 🎬.mp4", 5_000_000L, 1L),
                                localFile("/docs", "Downloads/Bài hát.m4a", 900L, 2L),
                            )
                        }
                    },
                    play = { trail += "play ${it.name}" },
                )
            lateinit var shell: YtShellState
            setContent {
                CompositionLocalProvider(LocalDensity provides Density(2f), LocalPlaybackController provides player) {
                    val scope = rememberCoroutineScope()
                    shell =
                        remember {
                            val saver = if (saves) testSaver(savesFolder(), FakeGoogle()) else null
                            YtShellState(scope, FakeRepository(failEvery = if (signedIn) 7 else 4, signedIn = signedIn), fakeDownloads(), folder, saver = saver)
                        }
                    Box(Modifier.fillMaxSize()) { YtShell(shell, player, onSignIn = {}) }
                }
            }
            try {
                // under the test runner's one-minute limit for each seed
                repeat(steps) { step ->
                    val fields = onAllNodes(hasSetTextAction())
                    when {
                        random.nextInt(9) == 0 -> {
                            trail += "back"
                            runOnIdle { shell.back() }
                        }

                        random.nextInt(4) == 0 && fields.fetchSemanticsNodes().isNotEmpty() -> {
                            trail += "search"
                            fields.onFirst().performTextInput(words[random.nextInt(words.size)])
                            fields.onFirst().performImeAction()
                        }

                        random.nextInt(20) == 0 -> {
                            trail += "pause or play from outside"
                            runOnIdle { player.togglePlayPause() }
                        }

                        random.nextInt(20) == 0 -> {
                            trail += "next song from outside"
                            runOnIdle { player.skipToNext() }
                        }

                        else -> {
                            val targets = onAllNodes(hasClickAction())
                            val count = targets.fetchSemanticsNodes().size
                            if (count > 0) {
                                val pick = random.nextInt(count)
                                trail += "tap $pick of $count"
                                try {
                                    targets[pick].performClick()
                                    if (random.nextInt(6) == 0) targets[pick].performClick()
                                } catch (_: AssertionError) {
                                    // scrolled out of view or gone after the first tap: nothing to tap
                                }
                            }
                        }
                    }
                    if (seed == 64 && step < 45) {
                        println("random use seed 64 step $step start at ${System.currentTimeMillis() - began} ms last=${trail.lastOrNull()}")
                        System.out.flush()
                    }
                    waitForIdle()
                    if (seed == 64 && step < 45) {
                        println("random use seed 64 step $step done at ${System.currentTimeMillis() - began} ms")
                        System.out.flush()
                    }
                    if (step % 40 == 39) {
                        println("random use seed $seed progress: ${step + 1}/$steps at ${System.currentTimeMillis() - began} ms last=${trail.lastOrNull()}")
                    }
                }
                repeat(40) { runOnIdle { shell.back() } }
                waitForIdle()
                onNodeWithText("Subscriptions").assertExists()
                println("random use seed $seed: ${trail.size} steps in ${System.currentTimeMillis() - began} ms")
            } catch (failure: Throwable) {
                throw AssertionError("random use (seed $seed) broke after ${trail.size} steps: ${trail.takeLast(12)}", failure)
            } finally {
                println("random use seed $seed exit: ${trail.size} steps in ${System.currentTimeMillis() - began} ms tail=${trail.takeLast(10)}")
            }
        }
    }

    /** A picture of the top layer (the open sheet or box, else the page). */
    private fun ComposeUiTest.shotTop(name: String) {
        waitForIdle()
        Thread.sleep(600)
        waitForIdle()
        val roots = onAllNodes(isRoot())
        val count = roots.fetchSemanticsNodes().size
        val bitmap = roots[count - 1].captureToImage().asSkiaBitmap()
        val jpeg = checkNotNull(Image.makeFromBitmap(bitmap).encodeToData(EncodedImageFormat.JPEG, 80)).bytes
        File("build/ytshots").mkdirs()
        File("build/ytshots/$name.jpg").writeBytes(jpeg)
    }

    /**
     * The button map: each step starts on the bar's Home, presses like a person and keeps a picture of where it got (set
     * beside the same press on YouTube on the S10).
     */
    private fun buttonWalk(steps: ComposeUiTest.((String, ComposeUiTest.() -> Unit) -> Unit) -> Unit) =
        runDesktopComposeUiTest(width = 720, height = 1280) {
            Settings.replaceSharedForTest(Settings(MapSettings()))
            val player = FakePlayer()
            lateinit var shell: YtShellState
            setContent {
                CompositionLocalProvider(LocalDensity provides Density(1.92f), LocalPlaybackController provides player) {
                    val scope = rememberCoroutineScope()
                    shell = remember { YtShellState(scope, FakeRepository(signedIn = true, pretty = true), fakeDownloads()) }
                    Box(Modifier.fillMaxSize()) { YtShell(shell, player, onSignIn = {}) }
                }
            }
            val problems = mutableListOf<String>()
            steps { name, action ->
                try {
                    runOnIdle {
                        shell.menu = null
                        shell.saveFor = null
                        shell.unsubscribe = null
                        shell.stack.clear()
                        shell.tab = YtTab.HOME
                        shell.subscriptionsChannel = null
                        shell.searchText = ""
                    }
                    waitForIdle()
                    action()
                    shotTop(name)
                } catch (failure: Throwable) {
                    problems += "$name: ${failure.message?.take(400)}"
                }
            }
            assertTrue(problems.isEmpty(), problems.joinToString(" || "))
        }

    @Test
    fun whereTheBarAndSubscriptionsButtonsGo() =
        buttonWalk { step ->
            fun ComposeUiTest.subscriptions() {
                onNodeWithText("Subscriptions").performClick()
                await("Kurzgesagt")
            }
            step("nav_01_bar_subscriptions") { subscriptions() }
            step("nav_02_subs_channel_circle") {
                subscriptions()
                onNodeWithText("Kurzgesagt").performClick()
                await("Visit channel")
            }
            step("nav_03_subs_visit_channel") {
                subscriptions()
                onNodeWithText("Kurzgesagt").performClick()
                await("Visit channel")
                onNodeWithText("Visit channel").performClick()
                await("@veritasium")
            }
            step("nav_04_subs_all") {
                subscriptions()
                onAllNodesWithText("All").onFirst().performClick()
                await("All subscriptions")
            }
            step("nav_05_subs_all_bell") {
                subscriptions()
                onAllNodesWithText("All").onFirst().performClick()
                await("All subscriptions")
                onNodeWithContentDescription("Subscribed to Lofi Girl").performClick()
                await("Unsubscribe")
            }
            step("nav_06_subs_chip_today") {
                subscriptions()
                onNodeWithText("Today").performClick()
            }
            step("nav_07_card_menu") {
                onAllNodesWithContentDescription("More").onFirst().performClick()
                await("Play next in queue")
            }
            step("nav_08_save_to_playlist") {
                onAllNodesWithContentDescription("More").onFirst().performClick()
                onNodeWithText("Save to playlist").performClick()
                await("Save video to")
            }
            step("nav_09_bar_notifications") {
                onNodeWithText("Notifications").performClick()
                await("community post")
            }
            step("nav_10_notification_menu") {
                onNodeWithText("Notifications").performClick()
                await("community post")
                onAllNodesWithContentDescription("Notification options").onFirst().performClick()
                await("Play next in queue")
            }
            step("nav_11_search_typing") {
                onNodeWithContentDescription("Search").performClick()
                onNode(hasSetTextAction()).performTextInput("verit")
                await("verit live")
            }
            step("nav_12_search_results") {
                onNodeWithContentDescription("Search").performClick()
                onNode(hasSetTextAction()).performTextInput("veritasium")
                onNode(hasSetTextAction()).performImeAction()
                await("Are Rogue Waves Real?")
            }
            step("nav_13_search_filters") {
                onNodeWithContentDescription("Search").performClick()
                onNode(hasSetTextAction()).performTextInput("veritasium")
                onNode(hasSetTextAction()).performImeAction()
                await("Are Rogue Waves Real?")
                onNodeWithContentDescription("Search options").performClick()
                onNodeWithText("Search filters").performClick()
                await("Upload date")
            }
        }

    @Test
    fun whereTheVideoPageButtonsGo() =
        buttonWalk { step ->
            fun ComposeUiTest.video() {
                await("Are Rogue Waves Real?")
                // the feed's card (the mini player of the step before shows the same title)
                onAllNodesWithText("Are Rogue Waves Real?").onFirst().performClick()
                await("I watched this three times")
            }
            step("nav_20_video") { video() }
            step("nav_21_video_more_description") {
                video()
                onNodeWithText("more").performClick()
                await("Description")
            }
            step("nav_22_video_comments") {
                video()
                onNodeWithText("Comments").performClick()
                await("Newest")
            }
            step("nav_23_video_menu") {
                video()
                onNodeWithContentDescription("More options").performClick()
                await("Playback speed")
            }
            step("nav_24_playback_speed") {
                video()
                onNodeWithContentDescription("More options").performClick()
                onNodeWithText("Playback speed").performClick()
                await("1.75x")
            }
        }

    @Test
    fun whereTheYouTabButtonsGo() =
        buttonWalk { step ->
            fun ComposeUiTest.you() {
                onNodeWithText("You").performClick()
                await("View channel")
                await("Liked videos")
            }
            step("nav_30_you_bell") {
                you()
                onNodeWithContentDescription("Open notifications").performClick()
                await("community post")
            }
            step("nav_31_you_settings") {
                you()
                onNodeWithContentDescription("Settings").performClick()
                await("Account and sign-in")
            }
            step("nav_32_you_history") {
                you()
                onNodeWithText("History").performClick()
                await("Are Rogue Waves Real?")
            }
            step("nav_33_you_playlists") {
                you()
                onNodeWithText("Playlists").performClick()
                await("Watch later")
            }
            step("nav_34_you_liked_videos") {
                you()
                onNodeWithText("Liked videos").performClick()
                await("Play all")
            }
            step("nav_35_you_view_channel") {
                you()
                onNodeWithText("View channel", substring = true).performClick()
                await("@veritasium")
            }
            step("nav_36_you_your_videos") {
                you()
                onAllNodes(hasScrollToNodeAction()).onFirst().performScrollToNode(hasText("Your videos"))
                onNodeWithText("Your videos").performClick()
                await("Your videos")
            }
            step("nav_37_you_downloads") {
                you()
                onAllNodes(hasScrollToNodeAction()).onFirst().performScrollToNode(hasText("Downloads"))
                onNodeWithText("Downloads").performClick()
                await("Saved videos")
            }
        }

    @Test
    fun theFolderOfFilesIsListedAndPlayed() =
        runDesktopComposeUiTest(width = 780, height = 1688, testTimeout = 2.minutes) {
            Settings.replaceSharedForTest(Settings(MapSettings()))
            val player = FakePlayer()
            var played: YtLocalFile? = null
            var files = emptyList<YtLocalFile>()
            val folder = YtLocalFiles(list = { files }, play = { played = it })
            lateinit var shell: YtShellState
            setContent {
                CompositionLocalProvider(LocalDensity provides Density(2f), LocalPlaybackController provides player) {
                    val scope = rememberCoroutineScope()
                    shell = remember { YtShellState(scope, FakeRepository(), fakeDownloads(), folder) }
                    Box(Modifier.fillMaxSize()) { YtShell(shell, player, onSignIn = {}) }
                }
            }
            onNodeWithText("You").performClick()
            onNodeWithText("Files").performClick()
            await("No videos in the folder yet")
            shot("09_files_empty")

            // a file arrives; opening the list again finds it
            files =
                listOf(
                    localFile("/docs", "Trips/Alaska day 1.mp4", 734_003_200L, 2_000L),
                    localFile("/docs", "Song.m4a", 4_200_000L, 1_000L),
                )
            runOnIdle { shell.back() }
            waitForIdle()
            onNodeWithText("Files").performClick()
            await("Trips · 700 MB")
            await("Song.m4a")
            shot("10_files")

            runOnIdle { player.togglePlayPause() }
            assertTrue(player.state.value.isPlaying)
            onNodeWithText("Alaska day 1.mp4").performClick()
            waitForIdle()
            assertEquals("/docs/Trips/Alaska day 1.mp4", played?.path)
            assertFalse(player.state.value.isPlaying, "the music stops for the file")
        }

    @Test
    fun aWholeVideoIsSavedFromItsBoxAndListed() =
        runDesktopComposeUiTest(width = 780, height = 1688, testTimeout = 2.minutes) {
            Settings.replaceSharedForTest(Settings(MapSettings()))
            val player = FakePlayer()
            val saver = testSaver(savesFolder(), FakeGoogle())
            setContent {
                CompositionLocalProvider(LocalDensity provides Density(2f), LocalPlaybackController provides player) {
                    val scope = rememberCoroutineScope()
                    val shell = remember { YtShellState(scope, FakeRepository(), fakeDownloads(), saver = saver) }
                    Box(Modifier.fillMaxSize()) { YtShell(shell, player, onSignIn = {}) }
                }
            }
            openRogueWaves(player)
            waitUntil("download button", 10_000) { onAllNodesWithContentDescription("Download").fetchSemanticsNodes().isNotEmpty() }
            onNodeWithContentDescription("Download").performClick()
            await("Download quality")
            await("1080p")
            shot("download-box")
            onNodeWithText("DOWNLOAD").performClick()
            waitUntil("saved", 20_000) { onAllNodesWithContentDescription("Downloaded").fetchSemanticsNodes().isNotEmpty() }
            shot("saved-watch")
            onNodeWithContentDescription("Downloaded").performClick()
            await("Delete download")
            onNodeWithText("Saved videos").performClick()
            await("720p · ")
            shot("downloads")
            assertEquals(720, saver.saved.value.single().height)
        }

    private fun ComposeUiTest.openRogueWaves(player: FakePlayer) {
        onNodeWithContentDescription("Search").performClick()
        waitForIdle()
        onNode(hasSetTextAction()).performTextInput("veritasium")
        onNode(hasSetTextAction()).performImeAction()
        await("Are Rogue Waves Real?")
        onNodeWithText("Are Rogue Waves Real?").performClick()
        waitUntil("video plays", 10_000) { player.state.value.currentSong?.id == "WbM7GP7QoEM" }
    }

    private fun ComposeUiTest.words(name: String) = onAllNodesWithContentDescription("Colour words $name").fetchSemanticsNodes().isNotEmpty()

    private fun FakePlayer.picture() = state.value.videoPlaybackResource?.videoUrl

    @Test
    fun colourWordsFollowTheVoiceAndNeverRunAhead() =
        runDesktopComposeUiTest(width = 780, height = 1688, testTimeout = 2.minutes) {
            Settings.replaceSharedForTest(Settings(MapSettings()))
            assertEquals(COLOUR_IN_VIDEO, YtColour(null).mode, "in the video is the default (matches S10 mode.txt = file)")
            assertEquals(COLOUR_LOOK_EN, YtColour(null).language, "English is the default look (matches S10 language.txt = en)")
            val player = FakePlayer(showsPictures = true)
            val source = FakeColour(ready = true)
            val colour = YtColour(source)
            setContent {
                CompositionLocalProvider(LocalDensity provides Density(2f), LocalPlaybackController provides player) {
                    val scope = rememberCoroutineScope()
                    val shell = remember { YtShellState(scope, FakeRepository(), fakeDownloads(), colour = colour) }
                    Box(Modifier.fillMaxSize()) { YtShell(shell, player, onSignIn = {}) }
                }
            }
            openRogueWaves(player)
            // "in the video" (the S10's way): the PC's burned copy replaces YouTube's picture
            waitUntil("the PC's copy plays", 10_000) { player.picture() == PC_PICTURE }
            runOnIdle { player.seekTo(1000) }
            assertFalse(words("s00000.png"), "nothing is drawn on a burned picture")

            onNodeWithContentDescription("More options").performClick()
            onNodeWithText("Subtitle language: English").performClick()
            onNodeWithText("Vietnamese").performClick()
            assertEquals(COLOUR_LOOK_VI, colour.language)
            onNodeWithContentDescription("More options").performClick()
            onNodeWithText("Subtitle language: Vietnamese").performClick()
            onNodeWithText("Both (EN+VI)").performClick()
            assertEquals(COLOUR_LOOK_BOTH, colour.language)
            onNodeWithContentDescription("More options").performClick()
            onNodeWithText("Colour subtitles: in the video (our file)").performClick()
            assertEquals(COLOUR_ON_TOP, colour.mode)
            waitUntil("YouTube's picture is back", 10_000) { player.picture() == YOUTUBE_PICTURE }
            waitUntil("first word", 10_000) { words("s00000.png") }
            runOnIdle { player.seekTo(999) }
            waitUntil("gone before its start", 10_000) { !words("s00000.png") }
            runOnIdle { player.seekTo(1003) }
            waitUntil("first word again", 10_000) { words("s00000.png") }
            shot("11_colour_timed")
            // playing into a box times it (3 ms after its start here); a jump does not
            waitUntil("the box was timed", 10_000) { colour.timing() == "typical +3 ms, worst +3 ms (1 boxes)" }
            runOnIdle { player.seekTo(2100) }
            waitUntil("second word", 10_000) { words("s00001.png") }
            shot("11_colour_words")
            runOnIdle { player.togglePlayPause() }
            waitUntil("the timing goes to the PC", 10_000) { source.reported.isNotEmpty() }
            runOnIdle { player.togglePlayPause() }

            onNodeWithText("Colour words later (+50 ms)").performClick()
            assertEquals(50, colour.delayMs)
            runOnIdle { player.seekTo(2030) }
            waitUntil("the box waits 50 ms more", 10_000) { words("s00000.png") }
            onNodeWithText("Reset timing (0 ms)").performClick()
            assertEquals(0, colour.delayMs)
            onNodeWithText("Colour words later (+50 ms)").performClick()
            assertEquals(50, colour.delayMs)
            onNodeWithText("Colour subtitles: drawn on top, +50 ms").performClick()
            waitUntil("switched off", 10_000) { !words("s00000.png") && !words("s00001.png") }
            assertEquals(YOUTUBE_PICTURE, player.picture())
            onNodeWithText("Colour subtitles: off").performClick()
            waitUntil("burned copy again", 10_000) { player.picture() == PC_PICTURE }
        }

    @Test
    fun hisOwnVideoReplacesThePictureUnlessColourIsOff() =
        runDesktopComposeUiTest(width = 780, height = 1688, testTimeout = 2.minutes) {
            Settings.replaceSharedForTest(Settings(MapSettings()))
            val player = FakePlayer(showsPictures = true)
            val source = FakeColour(ready = true, custom = "video")
            val colour = YtColour(source)
            setContent {
                CompositionLocalProvider(LocalDensity provides Density(2f), LocalPlaybackController provides player) {
                    val scope = rememberCoroutineScope()
                    val shell = remember { YtShellState(scope, FakeRepository(), fakeDownloads(), colour = colour) }
                    Box(Modifier.fillMaxSize()) { YtShell(shell, player, onSignIn = {}) }
                }
            }
            openRogueWaves(player)
            // "drawn on top" is the default, but his own video has no words to draw: it still takes the picture's place
            waitUntil("his video plays", 10_000) { player.picture() == PC_PICTURE }
            assertFalse(colour.drawsOnTop("WbM7GP7QoEM"))
            onNodeWithContentDescription("More options").performClick()
            onNodeWithText("Your custom video: on").performClick()
            waitUntil("YouTube's picture is back", 10_000) { player.picture() == YOUTUBE_PICTURE }
            onNodeWithText("Your custom video: off").performClick()
            waitUntil("his video again", 10_000) { player.picture() == PC_PICTURE }
            shot("13_custom_video")
        }

    @Test
    fun howFarThePictureWasFromTheSoundGoesToThePc() {
        Settings.replaceSharedForTest(Settings(MapSettings()))
        val source = FakeColour(ready = true)
        val colour = YtColour(source)
        YtColourVideo.drift("https://youtube.invalid/v", "WbM7GP7QoEM", 500) // YouTube's own picture is not reported
        for (ahead in listOf(12, -40, 3, -8, 20)) YtColourVideo.drift(PC_PICTURE, "WbM7GP7QoEM", ahead)
        assertEquals("typical 12 ms, worst 40 ms", colour.drift)
        val until = System.currentTimeMillis() + 10_000
        while (source.drifts.size < 5 && System.currentTimeMillis() < until) Thread.sleep(10)
        assertEquals(listOf(12, -40, 3, -8, 20), source.drifts.toList())
    }

    @Test
    fun aBurnedCopyThatFailsIsDrawnOnTopInstead() {
        Settings.replaceSharedForTest(Settings(MapSettings()))
        Settings.shared.settings.putString("jtube_colour_mode", COLOUR_IN_VIDEO)
        val colour = YtColour(FakeColour(ready = true))
        kotlinx.coroutines.runBlocking { colour.states("WbM7GP7QoEM") }
        assertEquals(PC_PICTURE, colour.copyFor("WbM7GP7QoEM"))
        assertEquals(null, colour.copyFor("another"))
        YtColourVideo.broken("WbM7GP7QoEM")
        assertEquals(null, colour.copyFor("WbM7GP7QoEM"))
        assertTrue(colour.drawsOnTop("WbM7GP7QoEM"))
    }

    @Test
    fun colourWordsCanBeAskedForFromThePhone() =
        runDesktopComposeUiTest(width = 780, height = 1688, testTimeout = 2.minutes) {
            Settings.replaceSharedForTest(Settings(MapSettings()))
            val player = FakePlayer()
            val source = FakeColour(ready = false)
            setContent {
                CompositionLocalProvider(LocalDensity provides Density(2f), LocalPlaybackController provides player) {
                    val scope = rememberCoroutineScope()
                    val shell = remember { YtShellState(scope, FakeRepository(), colour = YtColour(source)) }
                    Box(Modifier.fillMaxSize()) { YtShell(shell, player, onSignIn = {}) }
                }
            }
            openRogueWaves(player)
            onNodeWithContentDescription("More options").performClick()
            onNodeWithText("Make colour subtitles").performClick()
            onNodeWithText("Start").performClick()
            await("the PC is making them")
            assertEquals(1, source.requested)
            shot("12_colour_asked")
        }

    @Test
    fun heldSidewaysTheVideoFillsTheScreen() =
        runDesktopComposeUiTest(width = 1688, height = 780) {
            Settings.replaceSharedForTest(Settings(MapSettings()))
            val player = FakePlayer()
            setContent {
                CompositionLocalProvider(LocalDensity provides Density(2f), LocalPlaybackController provides player) {
                    val scope = rememberCoroutineScope()
                    val shell = remember { YtShellState(scope, FakeRepository()) }
                    Box(Modifier.fillMaxSize()) { YtShell(shell, player, onSignIn = {}) }
                }
            }
            onNodeWithContentDescription("Search").performClick()
            waitForIdle()
            onNode(hasSetTextAction()).performTextInput("veritasium")
            onNode(hasSetTextAction()).performImeAction()
            await("Are Rogue Waves Real?")
            onNodeWithText("Are Rogue Waves Real?").performClick()
            waitUntil("video plays", 10_000) { player.state.value.currentSong?.id == "WbM7GP7QoEM" }
            waitForIdle()
            assertTrue(onAllNodesWithText("Home").fetchSemanticsNodes().isEmpty(), "no bottom bar over a sideways video")
            assertTrue(onAllNodesWithText("Comments").fetchSemanticsNodes().isEmpty(), "no page under a sideways video")
            shot("08_sideways_video")
        }

    @Test
    fun searchWatchCommentsAndChannel() =
        runDesktopComposeUiTest(width = 780, height = 1688, testTimeout = 2.minutes) {
            Settings.replaceSharedForTest(Settings(MapSettings()))
            val player = FakePlayer()
            var signIns = 0
            lateinit var shell: YtShellState
            setContent {
                CompositionLocalProvider(LocalDensity provides Density(2f), LocalPlaybackController provides player) {
                    val scope = rememberCoroutineScope()
                    shell = remember { YtShellState(scope, FakeRepository(), fakeDownloads()) }
                    Box(Modifier.fillMaxSize()) { YtShell(shell, player, onSignIn = { signIns++ }) }
                }
            }
            await("Sign in")
            shot("01_home_signed_out")

            onNodeWithContentDescription("Search").performClick()
            waitForIdle()
            onNode(hasSetTextAction()).performTextInput("veritasium")
            onNode(hasSetTextAction()).performImeAction()
            await("Are Rogue Waves Real?")
            shot("02_search")

            onNodeWithText("Are Rogue Waves Real?").performClick()
            await("Rick Astley - Never Gonna Give You Up")
            assertEquals("WbM7GP7QoEM", player.state.value.currentSong?.id)
            assertTrue(player.videoWanted, "the video picture was asked for")
            waitUntil("up next queued", 10_000) { player.state.value.queue.size > 1 }
            await("Comment number 1")
            shot("03_watch")

            onNodeWithText("Subscribe").performClick()
            assertEquals(1, signIns, "signed out: Subscribe asks to sign in")

            onNodeWithContentDescription("Save sound").performClick()
            waitUntil("saved", 10_000) { onAllNodesWithContentDescription("Saved").fetchSemanticsNodes().isNotEmpty() }

            // open an "up next" video: it replaces the top Watch entry instead of leaking the back stack
            onNodeWithText("80s Music HITS", substring = true).performClick()
            waitUntil("the next video plays", 10_000) { player.state.value.currentSong?.id == "H4mHFWOxo4E" }
            assertEquals(1, shell.stack.count { it is YtRoute.Watch }, "up-next replaces Watch on the back stack")
            runOnIdle { shell.back() }
            waitForIdle()
            await("Are Rogue Waves Real?")
            assertEquals("H4mHFWOxo4E", player.state.value.currentSong?.id)
            onAllNodesWithText("Are Rogue Waves Real?").onFirst().performClick()
            waitUntil("the older video plays again", 10_000) { player.state.value.currentSong?.id == "WbM7GP7QoEM" }

            await("Comment number 1")
            onNodeWithText("Comments").performClick()
            await("@user3")
            shot("04_comments")
            onNodeWithContentDescription("Close comments").performClick()

            onNodeWithContentDescription("More options").performClick()
            onNodeWithText("Playback speed").performClick()
            onNodeWithText("1.5x").performClick()
            assertEquals(1.5f, player.state.value.playbackSpeed)

            onNodeWithContentDescription("More options").performClick()
            onNodeWithText("Go to channel").performClick()
            await("@veritasium") // the fixtures: a Rick Astley watch page, a Veritasium channel page
            shot("05_channel")

            onAllNodesWithContentDescription("Back").onFirst().performClick()
            await("Comments")
            // the watch page's own back arrow hides while the video plays, so go back the way the arrow does
            runOnIdle { shell.back() }
            await("Are Rogue Waves Real?")
            shot("06_search_again_with_mini_player")

            onNodeWithText("Home").performClick()
            await("Sign in")
            shot("07_home_with_mini_player")
            onNodeWithText("You").performClick()
            await("Sign in")
            shot("09_you_signed_out")
            onNodeWithText("Downloads").performClick()
            await("Rick Astley - Never Gonna Give You Up")
            shot("09_you_downloads")
            runOnIdle { shell.back() }
            waitForIdle()

            onNodeWithText("Music").performClick()
            waitForIdle()
            assertTrue(!shell.visible, "Music hides the YouTube screens")
        }

    @Test
    fun pcCopyReadyAtFirstSetVideoModeSkipsDoubleRestart() =
        runDesktopComposeUiTest(width = 780, height = 1688, testTimeout = 2.minutes) {
            Settings.replaceSharedForTest(Settings(MapSettings()))
            val player = FakePlayer(showsPictures = true, awaitPcCopyInSetVideoMode = true)
            val source = FakeColour(ready = true)
            val colour = YtColour(source)
            setContent {
                CompositionLocalProvider(LocalDensity provides Density(2f), LocalPlaybackController provides player) {
                    val scope = rememberCoroutineScope()
                    val shell = remember { YtShellState(scope, FakeRepository(), fakeDownloads(), colour = colour) }
                    Box(Modifier.fillMaxSize()) { YtShell(shell, player, onSignIn = {}) }
                }
            }
            openRogueWaves(player)
            waitUntil("PC copy plays immediately", 10_000) { player.picture() == PC_PICTURE }
            waitForIdle()
            assertFalse(player.videoModeCalls.contains(false), "expected no setVideoMode(false) restart when PC video.mp4 is ready: ${player.videoModeCalls}")
        }

    @Test
    fun backgroundVideoResolveDoesNotBlockControlsWhileAudioPlays() =
        runDesktopComposeUiTest(width = 780, height = 1688, testTimeout = 2.minutes) {
            Settings.replaceSharedForTest(Settings(MapSettings()))
            val player = FakePlayer()
            setContent {
                CompositionLocalProvider(LocalDensity provides Density(2f), LocalPlaybackController provides player) {
                    val scope = rememberCoroutineScope()
                    val shell = remember { YtShellState(scope, FakeRepository(), fakeDownloads()) }
                    Box(Modifier.fillMaxSize()) { YtShell(shell, player, onSignIn = {}) }
                }
            }
            openRogueWaves(player)
            runOnIdle {
                player.state.update { it.copy(isPlaying = true, isLoading = false, isVideoResolving = true, isVideoModeActive = false) }
            }
            waitForIdle()
            assertTrue(onAllNodesWithContentDescription("Pause").fetchSemanticsNodes().isNotEmpty(), "Pause stays available while video resolves behind playing audio")
            assertTrue(onAllNodesWithContentDescription("Loading video").fetchSemanticsNodes().isNotEmpty(), "Subtle loading indicator is shown during background resolve")

            runOnIdle {
                player.state.update { it.copy(isLoading = true, isVideoResolving = false) }
            }
            waitForIdle()
            assertTrue(onAllNodesWithContentDescription("Pause").fetchSemanticsNodes().isEmpty(), "Genuine audio stall hides Pause behind centre spinner")
        }

    @Test
    fun ytOverlayHostSkipsUnderlyingContentWhileCovering() =
        runDesktopComposeUiTest(width = 780, height = 1688, testTimeout = 2.minutes) {
            Settings.replaceSharedForTest(Settings(MapSettings()).also { it.iosOnboardingComplete = true })
            assertFalse(ytShouldComposeContent(ytVisible = true, onboardingComplete = true))
            assertTrue(ytShouldComposeContent(ytVisible = false, onboardingComplete = true))
            assertTrue(ytShouldComposeContent(ytVisible = true, onboardingComplete = false))

            val player = FakePlayer()
            var underlyingCompositions = 0
            val visibleEvents = mutableListOf<Boolean>()
            setContent {
                CompositionLocalProvider(LocalDensity provides Density(2f)) {
                    YtOverlayHost(
                        playbackController = player,
                        onSignIn = {},
                        onShare = {},
                        downloads = fakeDownloads(),
                        localFiles = null,
                        saver = null,
                        repository = FakeRepository(),
                        onVisibleChange = { visibleEvents += it },
                    ) {
                        underlyingCompositions += 1
                        androidx.compose.material3.Text("HiddenMusicSurface")
                    }
                }
            }
            waitForIdle()
            assertEquals(0, underlyingCompositions, "Underlying MobileApp content must not compose while JTube covers the screen")
            assertTrue(onAllNodesWithText("HiddenMusicSurface").fetchSemanticsNodes().isEmpty())

            onNodeWithText("You").performClick()
            waitForIdle()
            onNodeWithText("Music").performClick()
            waitForIdle()
            assertTrue(underlyingCompositions > 0, "Underlying content composes after switching to Music")
            assertTrue(onAllNodesWithText("HiddenMusicSurface").fetchSemanticsNodes().isNotEmpty())
            assertTrue(visibleEvents.contains(false))

            val beforeReturn = underlyingCompositions
            onNodeWithText("YouTube").performClick()
            waitForIdle()
            assertEquals(beforeReturn, underlyingCompositions, "Returning to JTube stops composing underlying content again")
            assertTrue(onAllNodesWithText("HiddenMusicSurface").fetchSemanticsNodes().isEmpty())
            assertEquals(true, visibleEvents.lastOrNull())
        }

    @Test
    fun flaggedColourJobShowsHeldBadSyncStatusAndCachesJob() =
        runDesktopComposeUiTest(width = 780, height = 1688, testTimeout = 2.minutes) {
            Settings.replaceSharedForTest(Settings(MapSettings()))
            val player = FakePlayer()
            var jobCalls = 0
            val flaggedSource =
                object : YtColourSource {
                    override suspend fun states(videoId: String): YtColourStates? = null

                    override fun videoUrl(videoId: String) = "https://pc.test/colour/$videoId/video.mp4"

                    override fun isOwn(url: String) = url.startsWith("https://pc.test/")

                    override suspend fun picture(
                        videoId: String,
                        name: String,
                    ): ImageBitmap? = null

                    override suspend fun job(videoId: String): YtColourJob {
                        jobCalls += 1
                        return YtColourJob("failed", percent = 100, reason = "the PC's check says the words or timing look wrong", flagged = true)
                    }

                    override suspend fun request(
                        videoId: String,
                        title: String,
                    ) = YtColourJob("failed", flagged = true)

                    override suspend fun report(
                        videoId: String,
                        lags: List<Int>,
                    ) = Unit
                }
            val colour = YtColour(flaggedSource)
            setContent {
                CompositionLocalProvider(LocalDensity provides Density(2f), LocalPlaybackController provides player) {
                    val scope = rememberCoroutineScope()
                    val shell = remember { YtShellState(scope, FakeRepository(), fakeDownloads(), colour = colour) }
                    Box(Modifier.fillMaxSize()) { YtShell(shell, player, onSignIn = {}) }
                }
            }
            openRogueWaves(player)
            waitUntil("Held bad sync label shows", 10_000) {
                onAllNodesWithText("Colour copy held (bad sync)").fetchSemanticsNodes().isNotEmpty()
            }
            assertEquals(1, jobCalls)
        }

    @Test
    fun positionTicksDoNotBreakWatchControlsOrRecomposeStateSlice() =
        runDesktopComposeUiTest(width = 780, height = 1688, testTimeout = 2.minutes) {
            Settings.replaceSharedForTest(Settings(MapSettings()))
            val player = FakePlayer()
            setContent {
                CompositionLocalProvider(LocalDensity provides Density(2f), LocalPlaybackController provides player) {
                    val scope = rememberCoroutineScope()
                    val shell = remember { YtShellState(scope, FakeRepository(), fakeDownloads()) }
                    Box(Modifier.fillMaxSize()) { YtShell(shell, player, onSignIn = {}) }
                }
            }
            openRogueWaves(player)
            repeat(8) { tick ->
                runOnIdle {
                    player.state.update { it.copy(positionMs = (tick + 1) * 500L, bufferedPositionMs = (tick + 2) * 1000L, durationMs = 60_000L) }
                }
            }
            waitForIdle()
            assertTrue(onAllNodesWithContentDescription("Pause").fetchSemanticsNodes().isNotEmpty())
        }

    @Test
    fun switchingClassicToLiveSwitchesSourceUpdatesMenuAndSurvivesAutoplay() =
        runDesktopComposeUiTest(width = 780, height = 1688, testTimeout = 2.minutes) {
            Settings.replaceSharedForTest(Settings(MapSettings()))
            var scopeJson: String? = null
            YtColourStyle.replaceScopesStorageForTest({ scopeJson }, { scopeJson = it; true })
            val player = FakePlayer(showsPictures = true)
            val source = FakeColour(ready = true)
            val colour = YtColour(source)
            lateinit var shell: YtShellState
            setContent {
                CompositionLocalProvider(LocalDensity provides Density(2f), LocalPlaybackController provides player) {
                    val scope = rememberCoroutineScope()
                    shell = remember { YtShellState(scope, FakeRepository(), fakeDownloads(), colour = colour) }
                    Box(Modifier.fillMaxSize()) { YtShell(shell, player, onSignIn = {}) }
                }
            }
            openRogueWaves(player)
            waitUntil("PC copy starts in Classic mode", 10_000) { player.picture() == PC_PICTURE }

            // Open Subtitle style sheet, tap Neon Dust (No Spin) (default scope = Same language when vi detected!)
            onNodeWithContentDescription("More options").performClick()
            onNodeWithText("Subtitle style").performClick()
            await("Apply to:")
            waitUntil("default scope resolves Same language (vi)", 10_000) {
                onAllNodesWithText("Same language (vi)").fetchSemanticsNodes().isNotEmpty()
            }
            // Pause auto-advance before activating 60fps YtLiveSubsOverlay so Skiko waitForIdle() never spins on withFrameNanos.
            mainClock.autoAdvance = false
            onAllNodesWithText("Neon Dust (No Spin)").onFirst().performClick()
            val switchDeadline = System.currentTimeMillis() + 10_000L
            while (player.picture() != YOUTUBE_PICTURE && System.currentTimeMillis() < switchDeadline) {
                mainClock.advanceTimeBy(16)
                Thread.sleep(20)
            }
            // Bug A: switching Classic -> Live mid-playback MUST tear down pc_copy and switch to YouTube stream!
            assertEquals(YOUTUBE_PICTURE, player.picture(), "live overlay must replace burned pc_copy while playing")
            player.state.update { it.copy(isPlaying = false) }
            mainClock.autoAdvance = true
            await("Active: Language (vi)")

            // Bug D: autoplay moving to next video must keep Subtitle style sheet OPEN (never drop taps to Download underneath!)
            runOnIdle {
                val nextVid = checkNotNull(shell.session.find("H4mHFWOxo4E")) { "related video H4mHFWOxo4E must be in session" }
                val nextSong = nextVid.toSongItem()
                player.play(nextSong, listOf(nextSong))
                player.state.update { it.copy(isPlaying = false) }
            }
            waitForIdle()
            assertTrue(onAllNodesWithText("Apply to:").fetchSemanticsNodes().isNotEmpty(), "Subtitle style sheet stayed open across autoplay")

            // Dismiss sheet cleanly
            onNodeWithText("Done").performClick()
            waitForIdle()
            assertTrue(onAllNodesWithText("Apply to:").fetchSemanticsNodes().isEmpty())
        }

    @Test
    fun watchMenuShowsLiveTextLabelWhenDrawsOnTopIsActive() =
        runDesktopComposeUiTest(width = 780, height = 1688, testTimeout = 2.minutes) {
            Settings.replaceSharedForTest(Settings(MapSettings()))
            var scopeJson: String? = null
            YtColourStyle.replaceScopesStorageForTest({ scopeJson }, { scopeJson = it; true })
            val player = FakePlayer(showsPictures = true)
            val source = FakeColour(ready = true)
            val colour = YtColour(source)
            setContent {
                CompositionLocalProvider(LocalDensity provides Density(2f), LocalPlaybackController provides player) {
                    val scope = rememberCoroutineScope()
                    val shell = remember { YtShellState(scope, FakeRepository(), fakeDownloads(), colour = colour) }
                    Box(Modifier.fillMaxSize()) { YtShell(shell, player, onSignIn = {}) }
                }
            }
            openRogueWaves(player)
            waitUntil("PC copy starts in Classic mode", 10_000) { player.picture() == PC_PICTURE }
            onNodeWithContentDescription("More options").performClick()
            onNodeWithText("Subtitle style").performClick()
            waitUntil("default scope resolves Same language (vi)", 10_000) {
                onAllNodesWithText("Same language (vi)").fetchSemanticsNodes().isNotEmpty()
            }
            await("Neon Dust (No Spin)")
            mainClock.autoAdvance = false
            onAllNodesWithText("Neon Dust (No Spin)").onFirst().performClick()
            val switchDeadline = System.currentTimeMillis() + 10_000L
            while (player.picture() != YOUTUBE_PICTURE && System.currentTimeMillis() < switchDeadline) {
                mainClock.advanceTimeBy(16)
                Thread.sleep(20)
            }
            assertEquals(YOUTUBE_PICTURE, player.picture(), "pc_copy must be replaced by YouTube stream")
            player.state.update { it.copy(isPlaying = false) }
            mainClock.autoAdvance = true
            onNodeWithText("Done").performClick()
            waitForIdle()
            onNodeWithContentDescription("More options").performClick()
            await("Colour subtitles: drawn on top (live text)")
            assertTrue(onAllNodesWithText("in the video (our file)", substring = true).fetchSemanticsNodes().isEmpty())
        }

    @Test
    fun liveModeCcButtonTogglesInstantOffOnWithoutReloadingVideo() =
        runDesktopComposeUiTest(width = 780, height = 1688, testTimeout = 2.minutes) {
            Settings.replaceSharedForTest(Settings(MapSettings()))
            var scopeJson: String? = null
            YtColourStyle.replaceScopesStorageForTest({ scopeJson }, { scopeJson = it; true })
            val player = FakePlayer(showsPictures = true)
            val source = FakeColour(ready = true)
            val colour = YtColour(source)
            setContent {
                CompositionLocalProvider(LocalDensity provides Density(2f), LocalPlaybackController provides player) {
                    val scope = rememberCoroutineScope()
                    val shell = remember { YtShellState(scope, FakeRepository(), fakeDownloads(), colour = colour) }
                    Box(Modifier.fillMaxSize()) { YtShell(shell, player, onSignIn = {}) }
                }
            }
            openRogueWaves(player)
            waitUntil("PC copy starts in Classic mode", 10_000) { player.picture() == PC_PICTURE }
            // Pause auto-advance before activating 60fps YtLiveSubsOverlay so Skiko waitForIdle() never spins on withFrameNanos.
            mainClock.autoAdvance = false
            runOnIdle {
                colour.updateStyle(YtColourStyle.BUILTIN_PRESETS.first { it.name == "Neon Dust (No Spin)" }.style)
            }
            val switchDeadline = System.currentTimeMillis() + 10_000L
            while ((player.picture() != YOUTUBE_PICTURE || !colour.isLiveActive("WbM7GP7QoEM")) && System.currentTimeMillis() < switchDeadline) {
                mainClock.advanceTimeBy(16)
                Thread.sleep(20)
            }
            assertEquals(YOUTUBE_PICTURE, player.picture(), "live mode must switch away from burned pc_copy")
            assertTrue(colour.isLiveActive("WbM7GP7QoEM"))
            player.state.update { it.copy(positionMs = 1000L, isPlaying = false) }
            mainClock.advanceTimeBy(16)
            mainClock.autoAdvance = true
            waitForIdle()
            val modeCallsBefore = player.videoModeCalls.size
            assertTrue(onAllNodesWithContentDescription("Live subtitles neon_dust_nospin").fetchSemanticsNodes().isNotEmpty())

            // Tap top-right CC button OFF -> instant hide, zero setVideoMode reload, liveActive == false
            onNodeWithContentDescription("Colour subtitles off").performClick()
            waitForIdle()
            assertEquals(COLOUR_OFF, colour.mode)
            assertFalse(colour.isLiveActive("WbM7GP7QoEM"))
            assertEquals(YOUTUBE_PICTURE, player.picture())
            assertEquals(modeCallsBefore, player.videoModeCalls.size, "Live CC OFF must never reload video surface")
            assertTrue(onAllNodesWithContentDescription("Live subtitles neon_dust_nospin").fetchSemanticsNodes().isEmpty())

            // Tap top-right CC button ON -> instant show, zero setVideoMode reload, liveActive == true
            onNodeWithContentDescription("Colour subtitles on").performClick()
            waitForIdle()
            assertEquals(COLOUR_IN_VIDEO, colour.mode)
            assertTrue(colour.isLiveActive("WbM7GP7QoEM"))
            assertEquals(YOUTUBE_PICTURE, player.picture())
            assertEquals(modeCallsBefore, player.videoModeCalls.size, "Live CC ON must never reload video surface")
            assertTrue(onAllNodesWithContentDescription("Live subtitles neon_dust_nospin").fetchSemanticsNodes().isNotEmpty())

            // Watch menu toggle in Live mode also switches straight OFF -> ON (never stops at COLOUR_ON_TOP)
            onNodeWithContentDescription("More options").performClick()
            onNodeWithText("Colour subtitles: drawn on top (live text)").performClick()
            waitForIdle()
            assertEquals(COLOUR_OFF, colour.mode)
            assertEquals(modeCallsBefore, player.videoModeCalls.size)
            onNodeWithText("Colour subtitles: off").performClick()
            waitForIdle()
            assertEquals(COLOUR_IN_VIDEO, colour.mode)
            assertEquals(modeCallsBefore, player.videoModeCalls.size)
        }
}
