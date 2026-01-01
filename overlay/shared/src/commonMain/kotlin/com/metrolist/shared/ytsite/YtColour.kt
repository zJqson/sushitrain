package com.metrolist.shared.ytsite

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.youtube.playback.PlaybackResource
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.get
import io.ktor.client.request.parameter
import io.ktor.client.request.post
import io.ktor.client.statement.bodyAsText
import io.ktor.http.isSuccess
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.jetbrains.compose.resources.ExperimentalResourceApi
import org.jetbrains.compose.resources.decodeToImageBitmap
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Our word-by-word colour subtitles: the PC prepares them (the same files the S10 app uses). Two ways, like on the S10:
 * "in the video" plays the PC's copy with the words burned into the picture (the sound stays YouTube's), "drawn on top"
 * draws one picture per change of the highlighted word: `states.json` = frame size, the band the pictures fill, and
 * [start ms, picture] pairs.
 */
internal class YtColourStates(
    val width: Int,
    val height: Int,
    /** The band's top edge inside the frame and its height, in frame pixels. */
    val top: Int,
    val band: Int,
    val starts: LongArray,
    val names: List<String>,
) {
    /**
     * The last change at or before [positionMs] moved by [delayMs] (> 0 = every box later), -1 before the first one. A box is
     * never shown before its start.
     */
    fun indexAt(
        positionMs: Long,
        delayMs: Int = 0,
    ): Int {
        val at = positionMs - delayMs
        var low = 0
        var high = starts.size - 1
        var found = -1
        while (low <= high) {
            val mid = (low + high) ushr 1
            if (starts[mid] <= at) {
                found = mid
                low = mid + 1
            } else {
                high = mid - 1
            }
        }
        return found
    }

    fun name(index: Int): String = names.getOrElse(index) { "" }

    /** The pictures of the next changes after [index]. */
    fun upcoming(
        index: Int,
        count: Int,
    ): List<String> = (index + 1..index + count).map(::name).filter { it.isNotEmpty() }
}

private val pictureName = Regex("[A-Za-z0-9_-]{1,40}\\.png")

internal fun parseColourStates(text: String): YtColourStates {
    val root = Json.parseToJsonElement(text).jsonObject

    fun number(key: String): Int = checkNotNull(root[key]).jsonPrimitive.content.toDouble().toInt()
    val pairs = checkNotNull(root["states"]).jsonArray
    val starts = LongArray(pairs.size)
    val names = ArrayList<String>(pairs.size)
    pairs.forEachIndexed { index, pair ->
        starts[index] = pair.jsonArray[0].jsonPrimitive.content.toDouble().toLong()
        val name = pair.jsonArray[1].jsonPrimitive.content
        names += if (pictureName.matches(name)) name else ""
    }
    return YtColourStates(number("w"), number("h"), number("y"), number("band"), starts, names)
}

/** What the PC's queue says about a video whose subtitles are not ready. */
internal data class YtColourJob(
    val state: String,
    val percent: Int = 0,
    val etaSeconds: Int? = null,
    val reason: String = "",
) {
    val running: Boolean get() = state == "queued" || state == "working"
}

internal fun parseColourJob(text: String): YtColourJob {
    val root = Json.parseToJsonElement(text).jsonObject

    fun value(key: String): JsonElement? = root[key]?.takeUnless { it is JsonObject }
    return YtColourJob(
        state = value("state")?.jsonPrimitive?.content ?: "none",
        percent = value("percent")?.jsonPrimitive?.content?.toDoubleOrNull()?.toInt() ?: 0,
        etaSeconds = value("eta_s")?.jsonPrimitive?.content?.toDoubleOrNull()?.toInt(),
        reason = value("reason")?.jsonPrimitive?.content?.takeUnless { it == "null" }.orEmpty(),
    )
}

/** Where the colour files come from: the PC at home, over the home network or Tailscale. */
internal interface YtColourSource {
    /** null = the PC has none for this video. Throws when the PC cannot be reached. */
    suspend fun states(videoId: String): YtColourStates?

    /** The copy with the words burned into the picture. */
    fun videoUrl(videoId: String): String

    /** Whether a picture address is the PC's (not YouTube's). */
    fun isOwn(url: String): Boolean

    suspend fun picture(
        videoId: String,
        name: String,
    ): ImageBitmap?

    suspend fun job(videoId: String): YtColourJob

    suspend fun request(
        videoId: String,
        title: String,
    ): YtColourJob
}

internal class YtHttpColourSource(
    private val base: String,
    private val client: HttpClient =
        HttpClient {
            install(HttpTimeout) {
                connectTimeoutMillis = 4_000
                requestTimeoutMillis = 15_000
            }
        },
) : YtColourSource {
    override fun videoUrl(videoId: String): String = "$base/colour/$videoId/video.mp4"

    override fun isOwn(url: String): Boolean = url.startsWith("$base/")

    override suspend fun states(videoId: String): YtColourStates? {
        val response = client.get("$base/colour/$videoId/states.json")
        if (response.status.value == 404) return null
        check(response.status.isSuccess()) { "the PC answered ${response.status.value}" }
        return parseColourStates(response.bodyAsText())
    }

    @OptIn(ExperimentalResourceApi::class)
    override suspend fun picture(
        videoId: String,
        name: String,
    ): ImageBitmap? {
        val response = client.get("$base/colour/$videoId/subs/$name")
        return if (response.status.isSuccess()) response.body<ByteArray>().decodeToImageBitmap() else null
    }

    override suspend fun job(videoId: String): YtColourJob = parseColourJob(client.get("$base/colour/$videoId/job").bodyAsText())

    override suspend fun request(
        videoId: String,
        title: String,
    ): YtColourJob = parseColourJob(client.post("$base/colour/$videoId/job") { parameter("title", title) }.bodyAsText())
}

internal const val COLOUR_IN_VIDEO = "video"
internal const val COLOUR_ON_TOP = "top"
internal const val COLOUR_OFF = "off"

/** Asked by the player (iOS) when it takes a video's picture: the PC's burned copy takes the place of YouTube's. */
internal object YtColourVideo {
    var pcCopy: (String) -> String? = { null }
    var broken: (String) -> Unit = {}

    fun apply(
        videoId: String,
        resource: PlaybackResource,
    ): PlaybackResource =
        pcCopy(videoId)?.let {
            // YouTube's headers never go to the PC
            resource.copy(videoUrl = it, headers = emptyMap(), videoHeaders = null, sabrVideoBootstrap = null)
        } ?: resource
}

/** The PC's address (put into the app when it is installed, never in the public code); null = no colour subtitles. */
internal expect fun ytPcAddress(): String?

private const val MODE_KEY = "jtube_colour_mode"
private const val DELAY_KEY = "jtube_colour_delay_ms"
private const val PICTURES_KEPT = 80
private const val PICTURES_AHEAD = 12
internal const val COLOUR_STEP_MS = 50
private const val COLOUR_DELAY_LIMIT = 1000

/** The colour subtitles' settings and what has been fetched. */
@Stable
internal class YtColour(
    val source: YtColourSource?,
) {
    var mode by mutableStateOf(Settings.shared.settings.getString(MODE_KEY, COLOUR_IN_VIDEO))
        private set

    /** Videos whose burned copy did not play: they are drawn on top instead. */
    var broken by mutableStateOf(emptySet<String>())
        private set
    var delayMs by mutableStateOf(Settings.shared.settings.getInt(DELAY_KEY, 0))
        private set
    private val known = HashMap<String, YtColourStates>()
    private val pictures = LinkedHashMap<String, ImageBitmap>()
    private val loading = HashSet<String>()

    init {
        YtColourVideo.pcCopy = ::copyFor
        YtColourVideo.broken = { broken = broken + it }
    }

    /** In the video -> drawn on top -> off -> in the video (the S10's three ways). */
    fun nextMode() {
        mode =
            when (mode) {
                COLOUR_IN_VIDEO -> COLOUR_ON_TOP
                COLOUR_ON_TOP -> COLOUR_OFF
                else -> COLOUR_IN_VIDEO
            }
        Settings.shared.settings.putString(MODE_KEY, mode)
    }

    /** The PC's burned copy that replaces YouTube's picture for this video, or null. */
    fun copyFor(videoId: String): String? =
        source?.takeIf { mode == COLOUR_IN_VIDEO && videoId in known && videoId !in broken }?.videoUrl(videoId)

    fun drawsOnTop(videoId: String): Boolean = mode == COLOUR_ON_TOP || (mode == COLOUR_IN_VIDEO && videoId in broken)

    fun moveLater(byMs: Int) {
        delayMs = (delayMs + byMs).coerceIn(-COLOUR_DELAY_LIMIT, COLOUR_DELAY_LIMIT)
        Settings.shared.settings.putInt(DELAY_KEY, delayMs)
    }

    suspend fun states(videoId: String): YtColourStates? = known[videoId] ?: source?.states(videoId)?.also { known[videoId] = it }

    fun cached(
        videoId: String,
        name: String,
    ): ImageBitmap? = pictures["$videoId/$name"]

    /** Fetches pictures that are not here yet, in the given order, without blocking the caller. */
    fun fetch(
        scope: CoroutineScope,
        videoId: String,
        names: List<String>,
    ) {
        val from = source ?: return
        for (name in names) {
            val key = "$videoId/$name"
            if (key in pictures || !loading.add(key)) continue
            scope.launch {
                try {
                    from.picture(videoId, name)?.let { keep(key, it) }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Throwable) {
                    // the next look asks again
                } finally {
                    loading.remove(key)
                }
            }
        }
    }

    private fun keep(
        key: String,
        picture: ImageBitmap,
    ) {
        pictures[key] = picture
        while (pictures.size > PICTURES_KEPT) pictures.remove(pictures.keys.first())
    }
}

/**
 * The band of colour words over the video, fitted like the video itself. It wakes up when the next word starts (and at least
 * every 100 ms, because the player can stall or jump), so a box comes right after its word starts, never before.
 */
@Composable
internal fun YtColourOverlay(
    colour: YtColour,
    videoId: String,
    states: YtColourStates,
    isPlaying: Boolean,
    speed: Float,
    pausedAtMs: Long,
    positionMs: () -> Long,
    modifier: Modifier,
) {
    var shown by remember(videoId) { mutableStateOf<Pair<String, ImageBitmap>?>(null) }
    val delayMs = colour.delayMs
    LaunchedEffect(videoId, states, isPlaying, speed, delayMs, if (isPlaying) 0L else pausedAtMs) {
        var waited = 0
        while (true) {
            val at = positionMs()
            val index = states.indexAt(at, delayMs)
            val name = states.name(index)
            colour.fetch(this, videoId, listOf(name).filter { it.isNotEmpty() } + states.upcoming(index, PICTURES_AHEAD))
            val picture = colour.cached(videoId, name)
            // while a picture is on its way the one before stays (never a later one)
            if (name.isEmpty()) shown = null else if (picture != null) shown = name to picture
            val loaded = name.isEmpty() || picture != null
            if (!isPlaying && (loaded || waited++ > 100)) break
            val next = states.starts.getOrNull(index + 1)?.let { ((it + delayMs - at) / speed.coerceAtLeast(0.25f)).toLong() + 1 }
            delay(if (!loaded) 40L else (next ?: 100L).coerceIn(5L, 100L))
        }
    }
    val current = shown
    Canvas(modifier.semantics { if (current != null) contentDescription = "Colour words ${current.first}" }) {
        val picture = current?.second ?: return@Canvas
        val scale = min(size.width / states.width, size.height / states.height)
        val left = (size.width - states.width * scale) / 2
        val above = (size.height - states.height * scale) / 2
        drawImage(
            image = picture,
            dstOffset = IntOffset(left.roundToInt(), (above + states.top * scale).roundToInt()),
            dstSize = IntSize((states.width * scale).roundToInt(), (states.band * scale).roundToInt()),
            filterQuality = FilterQuality.Medium,
        )
    }
}

/** The PC file that is put into the app when it is installed: {"url": "https://..."}. */
internal fun pcAddressFrom(text: String): String? =
    runCatching { Json.parseToJsonElement(text).jsonObject["url"]?.jsonPrimitive?.content }
        .getOrNull()
        ?.trimEnd('/')
        ?.takeIf { it.startsWith("https://") }
