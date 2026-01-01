package com.metrolist.shared.ytsite

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.unit.Density
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.ui.playback.LocalPlaybackController
import com.metrolist.shared.ui.playback.PlaybackController
import com.metrolist.shared.ui.playback.PlaybackUiState
import com.russhwolf.settings.MapSettings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import java.io.File
import kotlin.random.Random
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** A player that only remembers what it was asked to do. */
private class FakePlayer : PlaybackController {
    override val state = MutableStateFlow(PlaybackUiState())
    var videoWanted = false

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
    }
}

/** YouTube answered from the saved fixtures; nothing goes to the network but the pictures. */
private class FakeRepository(
    private val failEvery: Int = 0,
) : YtRepository(loggedIn = { false }) {
    private var requests = 0

    private fun fixture(name: String): JsonElement {
        requests += 1
        check(failEvery == 0 || requests % failEvery != 0) { "made-up network failure" }
        return Json.parseToJsonElement(checkNotNull(FakeRepository::class.java.getResource("/ytsite/$name.json")).readText())
    }

    override suspend fun home(continuation: String?): YtPage = YtPage(emptyList())

    override suspend fun subscriptions(continuation: String?): YtPage = YtPage(emptyList())

    override suspend fun history(continuation: String?): YtPage = YtPage(emptyList())

    override suspend fun search(
        query: String,
        continuation: String?,
    ): YtPage = if (continuation == null) YtParser.parsePage(fixture("search")) else YtPage(emptyList())

    override suspend fun watch(videoId: String): YtWatchInfo = YtParser.parseWatch(fixture("next"), videoId)

    override suspend fun moreRelated(continuation: String): YtPage = YtPage(emptyList())

    override suspend fun comments(continuation: String): YtComments = YtParser.parseComments(fixture("comments")).copy(continuation = null)

    override suspend fun channelVideos(
        channelId: String,
        continuation: String?,
    ): YtPage =
        if (continuation == null) {
            fixture("channel_videos").let { YtParser.parsePage(it).copy(continuation = null, channel = YtParser.parseChannel(it)) }
        } else {
            YtPage(emptyList())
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
        Settings.replaceSharedForTest(null)
    }

    private fun ComposeUiTest.shot(name: String) {
        waitForIdle()
        Thread.sleep(2500) // thumbnails come from the network
        waitForIdle()
        val bitmap = onRoot().captureToImage().asSkiaBitmap()
        val jpeg = checkNotNull(Image.makeFromBitmap(bitmap).encodeToData(EncodedImageFormat.JPEG, 80)).bytes
        File("build/ytshots").mkdirs()
        File("build/ytshots/$name.jpg").writeBytes(jpeg)
    }

    private fun ComposeUiTest.await(text: String) {
        waitUntil("'$text' on screen", 10_000) { onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty() }
    }

    /** Random taps, back presses, searches, skips and pauses with loads that fail now and then: nothing may break. */
    @Test
    fun randomUseNeverBreaks() =
        runDesktopComposeUiTest(width = 780, height = 1688) {
            Settings.replaceSharedForTest(Settings(MapSettings()))
            val player = FakePlayer()
            lateinit var shell: YtShellState
            setContent {
                CompositionLocalProvider(LocalDensity provides Density(2f), LocalPlaybackController provides player) {
                    val scope = rememberCoroutineScope()
                    shell = remember { YtShellState(scope, FakeRepository(failEvery = 4)) }
                    Box(Modifier.fillMaxSize()) { YtShell(shell, player, onSignIn = {}) }
                }
            }
            val random = Random(20261225)
            val trail = ArrayList<String>()
            try {
                repeat(400) {
                    val fields = onAllNodes(hasSetTextAction())
                    when {
                        random.nextInt(9) == 0 -> {
                            trail += "back"
                            runOnIdle { shell.back() }
                        }

                        random.nextInt(4) == 0 && fields.fetchSemanticsNodes().isNotEmpty() -> {
                            trail += "search"
                            fields.onFirst().performTextInput("a")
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
                                } catch (_: AssertionError) {
                                    // scrolled out of view: nothing to tap
                                }
                            }
                        }
                    }
                    waitForIdle()
                }
                repeat(40) { runOnIdle { shell.back() } }
                waitForIdle()
                onNodeWithText("Subscriptions").assertExists()
            } catch (failure: Throwable) {
                throw AssertionError("random use broke after ${trail.size} steps: ${trail.takeLast(12)}", failure)
            }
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
        runDesktopComposeUiTest(width = 780, height = 1688) {
            Settings.replaceSharedForTest(Settings(MapSettings()))
            val player = FakePlayer()
            var signIns = 0
            lateinit var shell: YtShellState
            setContent {
                CompositionLocalProvider(LocalDensity provides Density(2f), LocalPlaybackController provides player) {
                    val scope = rememberCoroutineScope()
                    shell = remember { YtShellState(scope, FakeRepository()) }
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

            // open the first "up next" video and go back: the older page must stay on its own video (not jump forward again)
            onNodeWithText("80s Music HITS", substring = true).performClick()
            waitUntil("the next video plays", 10_000) { player.state.value.currentSong?.id == "H4mHFWOxo4E" }
            runOnIdle { shell.back() }
            waitForIdle()
            assertTrue(onAllNodesWithContentDescription("Play").fetchSemanticsNodes().isNotEmpty(), "back shows the older video, not playing")
            assertEquals("H4mHFWOxo4E", player.state.value.currentSong?.id)
            onAllNodesWithContentDescription("Play").onFirst().performClick()
            waitUntil("the older video plays again", 10_000) { player.state.value.currentSong?.id == "WbM7GP7QoEM" }

            await("Comment number 1")
            onNodeWithText("Comments").performClick()
            await("@user3")
            shot("04_comments")
            onNodeWithContentDescription("Close comments").performClick()

            onAllNodesWithContentDescription("More").onFirst().performClick()
            onNodeWithText("Speed: 1.5x").performClick()
            assertEquals(1.5f, player.state.value.playbackSpeed)

            onAllNodesWithContentDescription("More").onFirst().performClick()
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
            onNodeWithText("Music").performClick()
            waitForIdle()
            assertTrue(!shell.visible, "Music hides the YouTube screens")
        }
}
