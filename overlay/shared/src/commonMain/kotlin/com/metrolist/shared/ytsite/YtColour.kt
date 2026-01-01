package com.metrolist.shared.ytsite

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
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
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.parameter
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.concurrent.Volatile
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.jetbrains.compose.resources.ExperimentalResourceApi
import org.jetbrains.compose.resources.decodeToImageBitmap
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.time.TimeSource

/**
 * Our word-by-word colour subtitles: the PC prepares them (the same files the S10 app uses). Two ways, like on the S10:
 * "in the video" (the default, matching the S10's mode.txt = file) plays the PC's copy with the words burned into the picture
 * (the sound stays YouTube's); "drawn on top" draws one picture per change of the highlighted word over YouTube's picture and
 * times each box it paints.
 * `states.json` = frame size, the band the pictures fill, and [start ms, picture] pairs.
 * The same way carries his own video or picture on one video (`colorsubs custom` on the PC): states.json then says
 * "custom", and the PC's picture replaces YouTube's unless colour subtitles are off.
 */
internal class YtColourStates(
    val width: Int,
    val height: Int,
    /** The band's top edge inside the frame and its height, in frame pixels. */
    val top: Int,
    val band: Int,
    val starts: LongArray,
    val names: List<String>,
    /** "video" or "image": his own picture for this video (no words), else null. */
    val custom: String? = null,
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
    val custom = (root["custom"] as? JsonPrimitive)?.content?.takeIf { it == "video" || it == "image" }
    return YtColourStates(number("w"), number("h"), number("y"), number("band"), starts, names, custom)
}

/** What the PC's queue says about a video whose subtitles are not ready. */
internal data class YtColourJob(
    val state: String,
    val percent: Int = 0,
    val etaSeconds: Int? = null,
    val reason: String = "",
    val flagged: Boolean = false,
    val viPending: Int = 0,
) {
    val running: Boolean get() = state == "queued" || state == "working"
}

internal fun parseColourJob(text: String): YtColourJob {
    val root = Json.parseToJsonElement(text).jsonObject

    fun value(key: String): JsonElement? = root[key]?.takeUnless { it is JsonObject }
    val reason = value("reason")?.jsonPrimitive?.content?.takeUnless { it == "null" }.orEmpty()
    val flagged = value("flagged")?.jsonPrimitive?.content?.equals("true", ignoreCase = true) == true
    val viPending = value("vi_pending")?.jsonPrimitive?.content?.toDoubleOrNull()?.toInt()?.coerceAtLeast(0) ?: 0
    return YtColourJob(
        state = value("state")?.jsonPrimitive?.content ?: "none",
        percent = value("percent")?.jsonPrimitive?.content?.toDoubleOrNull()?.toInt() ?: 0,
        etaSeconds = value("eta_s")?.jsonPrimitive?.content?.toDoubleOrNull()?.toInt(),
        reason = reason,
        flagged = flagged,
        viPending = viPending,
    )
}

/** Per-video online quality override so saved videos can switch to online streaming (and back). */
internal object YtStreamOverride {
    @Volatile
    private var heights: Map<String, Int> = emptyMap()

    fun heightFor(videoId: String): Int? = heights[videoId]

    fun setOnline(videoId: String, height: Int?) {
        val next = HashMap(heights)
        if (height == null || height <= 0) {
            next.remove(videoId)
        } else {
            next[videoId] = height
        }
        heights = next
    }
}

internal fun ytOnlineHeight(videoId: String): Int? = YtStreamOverride.heightFor(videoId)

/** Where the colour files come from: the PC at home, over the home network or Tailscale. */
internal interface YtColourSource {
    /** Base URL of the PC server (used for MyPic), or null for offline/fake sources. */
    val baseUrl: String? get() = null

    /** null = the PC has none for this video. Throws when the PC cannot be reached. */
    suspend fun states(videoId: String): YtColourStates?

    /** Same as [states], asking the PC for a specific subtitle look (auto, en, vi, en+vi). */
    suspend fun states(
        videoId: String,
        look: String,
    ): YtColourStates? = states(videoId)

    /** Per-video looks.json (null if absent or custom). */
    suspend fun looks(videoId: String): YtColourStyle.LooksInfo? = null

    /** Live subtitle cues.json (null if absent, custom, or flagged). */
    suspend fun cues(videoId: String): YtColourStyle.CueList? = null

    /** Font manifest JSON of strictly .ttf/.otf files. */
    suspend fun fontsManifest(): YtColourStyle.FontManifest? = null

    /** Raw bytes of one .ttf/.otf font file. */
    suspend fun fontBytes(fileName: String): ByteArray? = null

    /** The copy with the words burned into the picture. */
    fun videoUrl(videoId: String): String

    /** Same as [videoUrl], for a specific subtitle look. */
    fun videoUrl(
        videoId: String,
        look: String,
    ): String = videoUrl(videoId)

    /** Whether a picture address is the PC's (not YouTube's). */
    fun isOwn(url: String): Boolean

    suspend fun picture(
        videoId: String,
        name: String,
    ): ImageBitmap?

    /** Same as [picture], for a specific subtitle look. */
    suspend fun picture(
        videoId: String,
        name: String,
        look: String,
    ): ImageBitmap? = picture(videoId, name)

    suspend fun job(videoId: String): YtColourJob

    suspend fun request(
        videoId: String,
        title: String,
    ): YtColourJob

    suspend fun request(
        videoId: String,
        title: String,
        lang: String,
        force: Boolean = false,
    ): YtColourJob = request(videoId, title)

    suspend fun cancelJob(videoId: String): Boolean = false

    /** How late boxes were painted (ms after their own time), for the PC's log. */
    suspend fun report(
        videoId: String,
        lags: List<Int>,
    )

    /** How far the PC's picture was ahead of the sound (ms) while it played "in the video". */
    suspend fun reportDrift(
        videoId: String,
        ahead: List<Int>,
    ) = Unit

    /** One-shot watch-open startup timing summary (fire-and-forget JSON <= 1 KB). */
    suspend fun reportPerf(
        videoId: String,
        payload: String,
    ) = Unit
}

internal class YtHttpColourSource(
    private val base: String,
    private val client: HttpClient =
        HttpClient {
            install(HttpTimeout) {
                connectTimeoutMillis = 4_000
                requestTimeoutMillis = 20_000
            }
        },
) : YtColourSource {
    override val baseUrl: String get() = base

    private fun lookQuery(look: String): String =
        if (look in COLOUR_LOOKS && look != COLOUR_LOOK_AUTO) "?look=$look" else "?look=$COLOUR_LOOK_AUTO"

    override fun videoUrl(videoId: String): String = videoUrl(videoId, COLOUR_LOOK_EN)

    override fun videoUrl(
        videoId: String,
        look: String,
    ): String = "$base/colour/$videoId/video.mp4${lookQuery(look)}"

    override fun isOwn(url: String): Boolean = url.startsWith("$base/")

    override suspend fun states(videoId: String): YtColourStates? = states(videoId, COLOUR_LOOK_EN)

    override suspend fun states(
        videoId: String,
        look: String,
    ): YtColourStates? {
        val response = client.get("$base/colour/$videoId/states.json${lookQuery(look)}")
        if (response.status.value == 404) return null
        check(response.status.isSuccess()) { "the PC answered ${response.status.value}" }
        return parseColourStates(response.bodyAsText())
    }

    override suspend fun looks(videoId: String): YtColourStyle.LooksInfo? {
        val response = client.get("$base/colour/$videoId/looks.json")
        if (!response.status.isSuccess()) return null
        return YtColourStyle.parseLooksJson(response.bodyAsText())
    }

    override suspend fun cues(videoId: String): YtColourStyle.CueList? {
        val response = client.get("$base/colour/$videoId/cues.json")
        if (!response.status.isSuccess()) return null
        val parsed = YtColourStyle.parseCuesJson(response.bodyAsText())
        return parsed.takeIf { it.size > 0 }
    }

    override suspend fun fontsManifest(): YtColourStyle.FontManifest? {
        val response = client.get("$base/colour/fonts")
        if (!response.status.isSuccess()) return null
        return YtColourStyle.parseFontsManifest(response.bodyAsText())
    }

    override suspend fun fontBytes(fileName: String): ByteArray? {
        if (!YtColourStyle.isSupportedFontFile(fileName)) return null
        val response = client.get("$base/colour/fonts/$fileName")
        return if (response.status.isSuccess()) response.body<ByteArray>() else null
    }

    @OptIn(ExperimentalResourceApi::class)
    override suspend fun picture(
        videoId: String,
        name: String,
    ): ImageBitmap? = picture(videoId, name, COLOUR_LOOK_EN)

    @OptIn(ExperimentalResourceApi::class)
    override suspend fun picture(
        videoId: String,
        name: String,
        look: String,
    ): ImageBitmap? {
        val response = client.get("$base/colour/$videoId/subs/$name${lookQuery(look)}")
        return if (response.status.isSuccess()) response.body<ByteArray>().decodeToImageBitmap() else null
    }

    override suspend fun job(videoId: String): YtColourJob = parseColourJob(client.get("$base/colour/$videoId/job").bodyAsText())

    override suspend fun request(
        videoId: String,
        title: String,
    ): YtColourJob = request(videoId, title, lang = "auto", force = false)

    override suspend fun request(
        videoId: String,
        title: String,
        lang: String,
        force: Boolean,
    ): YtColourJob {
        val response =
            client.post("$base/colour/$videoId/job") {
                parameter("title", title)
                parameter("lang", lang)
                if (force) parameter("force", "1")
            }
        return parseColourJob(response.bodyAsText())
    }

    override suspend fun cancelJob(videoId: String): Boolean {
        val response = client.delete("$base/colour/$videoId/job")
        return response.status.isSuccess()
    }

    override suspend fun report(
        videoId: String,
        lags: List<Int>,
    ) {
        client.post("$base/colour/$videoId/timing") { setBody(lags.joinToString(",")) }
    }

    override suspend fun reportDrift(
        videoId: String,
        ahead: List<Int>,
    ) {
        client.post("$base/colour/$videoId/drift") { setBody(ahead.joinToString(",")) }
    }

    override suspend fun reportPerf(
        videoId: String,
        payload: String,
    ) {
        client.post("$base/colour/$videoId/perf") {
            contentType(ContentType.Application.Json)
            setBody(payload)
        }
    }
}

internal const val COLOUR_IN_VIDEO = "video"
internal const val COLOUR_ON_TOP = "top"
internal const val COLOUR_OFF = "off"

internal const val COLOUR_LOOK_AUTO = "auto"
internal const val COLOUR_LOOK_EN = "en"
internal const val COLOUR_LOOK_VI = "vi"
internal const val COLOUR_LOOK_BOTH = "en+vi"
internal val COLOUR_LOOKS = listOf(COLOUR_LOOK_AUTO, COLOUR_LOOK_EN, COLOUR_LOOK_VI, COLOUR_LOOK_BOTH)

internal fun colourLookLabel(look: String): String =
    when (look) {
        COLOUR_LOOK_AUTO -> "Auto"
        COLOUR_LOOK_EN -> "English"
        COLOUR_LOOK_VI -> "Vietnamese"
        COLOUR_LOOK_BOTH -> "Both (EN+VI)"
        else -> "English"
    }

/**
 * Light EMA smoother matching S10's OverlayClock (alpha = 0.2): damps small player report wobble during playback, snaps
 * immediately on seeks (> 250 ms), pause, reset, or when a reading stays unchanged (steady/paused/seeked test clock).
 */
internal class YtOverlayClock(
    private val alpha: Double = 0.2,
    private val jumpThresholdMs: Long = 250L,
) {
    private var hasValue = false
    private var lastRawMs = 0L
    private var smoothedMs = 0.0

    fun reset() {
        hasValue = false
        lastRawMs = 0L
        smoothedMs = 0.0
    }

    fun smooth(
        rawMs: Long,
        isPlaying: Boolean,
    ): Long {
        if (!hasValue || !isPlaying || abs(rawMs - smoothedMs) > jumpThresholdMs || rawMs == lastRawMs) {
            hasValue = true
            lastRawMs = rawMs
            smoothedMs = rawMs.toDouble()
            return rawMs
        }
        lastRawMs = rawMs
        smoothedMs += alpha * (rawMs - smoothedMs)
        return smoothedMs.roundToInt().toLong()
    }
}

private val perfTokenRegex = Regex("^[A-Za-z0-9_.:-]{1,32}$")

internal fun sanitizePerfToken(raw: String?): String? {
    if (raw.isNullOrBlank()) return null
    val cleaned = raw.trim().replace(Regex("[^A-Za-z0-9_.:-]"), "_").take(32)
    return cleaned.takeIf { perfTokenRegex.matches(it) }
}

private fun formatWaitSeconds(waitMs: Long): String {
    val clamped = waitMs.coerceIn(0L, 600_000L)
    val whole = clamped / 1000L
    val frac = (clamped % 1000L).toString().padStart(3, '0')
    return "$whole.$frac"
}

/** Tracks startup timing and bounded failure telemetry per watch open (sent to POST /colour/<id>/perf). */
internal class YtPerfTracker(
    private val clockMs: () -> Long,
) {
    private var videoId: String? = null
    private var openAtMs: Long = 0L
    private var audioMs: Long? = null
    private var audioRtpMs: Long? = null
    private var audioPlayMs: Long? = null
    private var audioWaitMs: Long? = null
    private var audioTap: Int? = null
    private var audioSrc: String? = null
    private var audioRoute: String? = null
    private var audioErr: String? = null
    private var pcWaitMs: Long? = null
    private var videoReadyMs: Long? = null
    private var videoReady2Ms: Long? = null
    private var firstFrameMs: Long? = null
    private var vidW: Int? = null
    private var vidH: Int? = null
    private var retry: Int = 0
    private var path: String? = null
    private var detail: String? = null
    private var sent: Boolean = false
    private var audioPlaySent: Boolean = false
    private val sentFailureStages = LinkedHashSet<String>()

    fun markOpen(id: String) {
        videoId = id
        openAtMs = clockMs()
        audioMs = null
        audioRtpMs = null
        audioPlayMs = null
        audioWaitMs = null
        audioTap = null
        audioSrc = null
        audioRoute = null
        audioErr = null
        pcWaitMs = null
        videoReadyMs = null
        videoReady2Ms = null
        firstFrameMs = null
        vidW = null
        vidH = null
        retry = 0
        path = null
        detail = null
        sent = false
        audioPlaySent = false
        sentFailureStages.clear()
    }

    fun markAudioReady(id: String) {
        if (videoId != id || audioMs != null) return
        audioMs = (clockMs() - openAtMs).coerceIn(0L, 600_000L)
    }

    fun markAudioItemReady(id: String) {
        if (videoId != id || audioRtpMs != null) return
        audioRtpMs = (clockMs() - openAtMs).coerceIn(0L, 600_000L)
    }

    fun markAudioError(
        id: String,
        err: String,
    ) {
        if (videoId != id) return
        sanitizePerfToken(err)?.let { audioErr = it }
    }

    fun markAudioRoute(
        id: String,
        route: String,
    ) {
        if (videoId != id) return
        sanitizePerfToken(route)?.let { audioRoute = it }
    }

    /**
     * Records audio reaching AVPlayerTimeControlStatusPlaying. If frame 1 already fired before audio
     * started (for example while automaticallyWaitsToMinimizeStalling buffered audio), returns one
     * follow-up "audio_play" JSON payload so audio_play_ms / audio_wait_s are never lost.
     */
    fun markAudioPlaying(
        id: String,
        waitMs: Long,
        tapInstalled: Boolean,
        src: String,
        route: String,
        err: String?,
    ): String? {
        if (videoId != id) return null
        if (audioPlayMs == null) audioPlayMs = (clockMs() - openAtMs).coerceIn(0L, 600_000L)
        audioWaitMs = waitMs.coerceIn(0L, 600_000L)
        audioTap = if (tapInstalled) 1 else 0
        sanitizePerfToken(src)?.let { audioSrc = it }
        sanitizePerfToken(route)?.let { audioRoute = it }
        sanitizePerfToken(err)?.let { audioErr = it }
        if (!sent || audioPlaySent) return null
        audioPlaySent = true
        val fields = ArrayList<String>(10)
        appendAudioFields(fields)
        path?.takeIf { it == "pc" || it == "yt" }?.let { fields += "\"path\":\"$it\"" }
        fields += "\"stage\":\"audio_play\""
        return "{${fields.joinToString(",")}}"
    }

    private fun appendAudioFields(fields: ArrayList<String>) {
        audioMs?.let { fields += "\"audio_ms\":$it" }
        audioRtpMs?.let { fields += "\"audio_rtp_ms\":$it" }
        audioPlayMs?.let { fields += "\"audio_play_ms\":$it" }
        audioWaitMs?.let { fields += "\"audio_wait_s\":${formatWaitSeconds(it)}" }
        audioTap?.let { fields += "\"audio_tap\":$it" }
        audioSrc?.let { fields += "\"audio_src\":\"$it\"" }
        audioRoute?.let { fields += "\"audio_route\":\"$it\"" }
        audioErr?.let { fields += "\"audio_err\":\"$it\"" }
    }

    fun markPcWaitDone(
        id: String,
        foundPc: Boolean,
    ) {
        if (videoId != id || pcWaitMs != null) return
        pcWaitMs = (clockMs() - openAtMs).coerceIn(0L, 600_000L)
        if (path == null) path = if (foundPc) "pc" else "yt"
    }

    fun markVideoReady(
        id: String,
        videoPath: String,
        videoDetail: String? = null,
    ) {
        if (videoId != id) return
        if (videoReadyMs == null) videoReadyMs = (clockMs() - openAtMs).coerceIn(0L, 600_000L)
        if (videoPath == "pc" || videoPath == "yt") path = videoPath
        sanitizePerfToken(videoDetail)?.let { detail = it }
    }

    /** Records an alternate-path retry attempt so Attempt 2 reports retry + video_ready2_ms cleanly. */
    fun markAttempt(
        id: String,
        attemptRetry: Int,
        videoPath: String,
        videoDetail: String? = null,
    ) {
        if (videoId != id) return
        val clamped = attemptRetry.coerceIn(0, 10)
        retry = clamped
        if (videoPath == "pc" || videoPath == "yt") path = videoPath
        sanitizePerfToken(videoDetail)?.let { detail = it }
        if (clamped >= 1) {
            videoReady2Ms = (clockMs() - openAtMs).coerceIn(0L, 600_000L)
        }
    }

    /** Returns a failure telemetry JSON payload once per stage (max 6 per watch open), else null. */
    fun markFailure(
        id: String,
        stage: String,
        failureDetail: String? = null,
    ): String? {
        if (videoId != id) return null
        val safeStage = sanitizePerfToken(stage) ?: "unknown"
        if (safeStage in sentFailureStages || sentFailureStages.size >= 6) return null
        sentFailureStages += safeStage
        val safeDetail = sanitizePerfToken(failureDetail) ?: detail
        val fields = ArrayList<String>(18)
        appendAudioFields(fields)
        pcWaitMs?.let { fields += "\"pc_wait_ms\":$it" }
        videoReadyMs?.let { fields += "\"video_ready_ms\":$it" }
        videoReady2Ms?.let { fields += "\"video_ready2_ms\":$it" }
        vidW?.let { fields += "\"vid_w\":$it" }
        vidH?.let { fields += "\"vid_h\":$it" }
        if (retry > 0) fields += "\"retry\":$retry"
        path?.takeIf { it == "pc" || it == "yt" }?.let { fields += "\"path\":\"$it\"" }
        fields += "\"stage\":\"$safeStage\""
        safeDetail?.let { fields += "\"detail\":\"$it\"" }
        return "{${fields.joinToString(",")}}"
    }

    /** Returns the JSON payload once per watch open when the first video frame renders, else null. */
    fun markFirstFrame(
        id: String,
        videoWidth: Int = 0,
        videoHeight: Int = 0,
    ): String? {
        if (videoId != id || sent) return null
        sent = true
        firstFrameMs = (clockMs() - openAtMs).coerceIn(0L, 600_000L)
        if (videoWidth > 0 && videoHeight > 0) {
            vidW = videoWidth.coerceIn(0, 8192)
            vidH = videoHeight.coerceIn(0, 8192)
        }
        if (audioPlayMs != null) audioPlaySent = true
        val stage = if (retry > 0) "attempt2_ok" else "ok"
        val fields = ArrayList<String>(18)
        appendAudioFields(fields)
        pcWaitMs?.let { fields += "\"pc_wait_ms\":$it" }
        videoReadyMs?.let { fields += "\"video_ready_ms\":$it" }
        videoReady2Ms?.let { fields += "\"video_ready2_ms\":$it" }
        firstFrameMs?.let { fields += "\"first_frame_ms\":$it" }
        vidW?.let { fields += "\"vid_w\":$it" }
        vidH?.let { fields += "\"vid_h\":$it" }
        if (retry > 0) fields += "\"retry\":$retry"
        path?.takeIf { it == "pc" || it == "yt" }?.let { fields += "\"path\":\"$it\"" }
        fields += "\"stage\":\"$stage\""
        detail?.let { fields += "\"detail\":\"$it\"" }
        return "{${fields.joinToString(",")}}"
    }
}

/** Asked by the player (iOS) when it takes a video's picture: the PC's burned copy takes the place of YouTube's. */
internal object YtColourVideo {
    var pcCopy: (String) -> String? = { null }
    var awaitPcCopy: suspend (String) -> String? = { id -> pcCopy(id) }
    var prefetch: (String) -> Unit = {}
    var isAudioOnly: () -> Boolean = { false }
    var isOwnUrl: (String) -> Boolean = { false }
    var broken: (String) -> Unit = {}
    var drifted: (String, String, Int) -> Unit = { _, _, _ -> }
    var trail: (String) -> Long = { 0L }
    var onOpen: (String) -> Unit = {}
    var onAudioReady: (String) -> Unit = {}
    var onAudioItemReady: (String) -> Unit = {}
    var onAudioError: (String, String) -> Unit = { _, _ -> }
    var onAudioRoute: (String, String) -> Unit = { _, _ -> }
    var onAudioPlaying: (String, Long, Boolean, String, String, String?) -> Unit = { _, _, _, _, _, _ -> }
    var onPcWaitDone: (String, Boolean) -> Unit = { _, _ -> }
    var onVideoReady: (String, String) -> Unit = { _, _ -> }
    var onVideoReadyDetail: (String, String, String?) -> Unit = { id, path, _ -> onVideoReady(id, path) }
    var onAttempt: (String, Int, String, String?) -> Unit = { _, _, _, _ -> }
    var onFailure: (String, String, String?) -> Unit = { _, _, _ -> }
    var onFirstFrame: (String) -> Unit = {}
    var onFirstFrameSize: (String, Int, Int) -> Unit = { id, _, _ -> onFirstFrame(id) }

    /** Whether [url] is served by our PC server (never true for YouTube URLs). */
    fun isOwn(url: String): Boolean = isOwnUrl(url)

    /** Asked by the player: how many ms the picture at [url] should stay behind the sound. */
    fun trailMs(url: String): Long = trail(url)

    /** Asked by the player: how far the picture at [url] was ahead of the sound. */
    fun drift(
        url: String,
        videoId: String,
        aheadMs: Int,
    ) = drifted(url, videoId, aheadMs)

    fun markOpen(videoId: String) = onOpen(videoId)

    fun markAudioReady(videoId: String) = onAudioReady(videoId)

    fun markAudioItemReady(videoId: String) = onAudioItemReady(videoId)

    fun markAudioError(
        videoId: String,
        err: String,
    ) = onAudioError(videoId, err)

    fun markAudioRoute(
        videoId: String,
        route: String,
    ) = onAudioRoute(videoId, route)

    fun markAudioPlaying(
        videoId: String,
        waitMs: Long,
        tapInstalled: Boolean,
        src: String,
        route: String,
        err: String?,
    ) = onAudioPlaying(videoId, waitMs, tapInstalled, src, route, err)

    fun markPcWaitDone(
        videoId: String,
        foundPc: Boolean,
    ) = onPcWaitDone(videoId, foundPc)

    fun markVideoReady(
        videoId: String,
        path: String,
        detail: String? = null,
    ) = onVideoReadyDetail(videoId, path, detail)

    fun markAttempt(
        videoId: String,
        retry: Int,
        path: String,
        detail: String? = null,
    ) = onAttempt(videoId, retry, path, detail)

    fun markFailure(
        videoId: String,
        stage: String,
        detail: String? = null,
    ) = onFailure(videoId, stage, detail)

    fun markFirstFrame(
        videoId: String,
        videoWidth: Int = 0,
        videoHeight: Int = 0,
    ) = onFirstFrameSize(videoId, videoWidth, videoHeight)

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
private const val LAST_ON_KEY = "jtube_colour_last_on"
private const val LOOK_KEY = "jtube_colour_language"
private const val DELAY_KEY = "jtube_colour_delay_ms"
private const val STATES_KEPT = 64
private const val STATES_TTL_MS = 300_000L
private const val MISSING_STATES_TTL_MS = 30_000L
private const val JOB_TTL_MS = 8_000L
private const val STATES_AWAIT_TIMEOUT_MS = 1_500L
private const val PICTURES_KEPT = 80
private const val PICTURES_AHEAD = 8
private const val MAX_PREFETCH_IN_FLIGHT = 4
internal const val COLOUR_STEP_MS = 50
private const val COLOUR_DELAY_LIMIT = 1000
private const val TIMINGS_KEPT = 400
private const val TIMINGS_SENT = 10
private const val DRIFTS_KEPT = 60
private const val DRIFTS_SENT = 5
private const val PICTURE_TRAIL_MS = 40L // +-20 ms of play: 20..60 after the voice, never before

/** Which box is on the way to be painted, for timing it. */
private class ColourMarks {
    var index = -2
    var fresh = -2
    var painted = -2
}

private data class ShownPicture(
    val name: String,
    val picture: ImageBitmap,
    val index: Int,
)

private data class CachedStates(
    val states: YtColourStates?,
    val fetchedAtMs: Long,
)

private data class CachedJob(
    val job: YtColourJob,
    val fetchedAtMs: Long,
)

/** The colour subtitles' settings and what has been fetched. */
@Stable
internal class YtColour(
    val source: YtColourSource?,
    private val clockMs: (() -> Long)? = null,
) {
    // Default "in the video" (file) and English ("en"), matching Jason's S10 mode.txt and language.txt.
    var mode by mutableStateOf(Settings.shared.settings.getString(MODE_KEY, COLOUR_IN_VIDEO))
        private set

    var language by mutableStateOf(
        Settings.shared.settings.getString(LOOK_KEY, COLOUR_LOOK_EN).takeIf { it in COLOUR_LOOKS } ?: COLOUR_LOOK_EN,
    )
        private set

    /** Videos whose burned copy did not play: they are drawn on top instead. */
    var broken by mutableStateOf(emptySet<String>())
        private set
    var delayMs by mutableStateOf(Settings.shared.settings.getInt(DELAY_KEY, 0))
        private set
    var style by mutableStateOf(YtColourStyle.loadStyle())
        private set
    var scopes by mutableStateOf(YtColourStyle.loadScopes())
        private set
    val fontStore = YtFontStore(source)
    val myPicClient: YtMyPicClient? = source?.baseUrl?.let { YtMyPicClient(it) }
    val thumbStore = YtThumbStore(source?.baseUrl)
    private val origin = TimeSource.Monotonic.markNow()
    private val statesMutex = Mutex()
    private val known = LinkedHashMap<String, CachedStates>()
    @Volatile
    private var knownSnapshot: Map<String, CachedStates> = emptyMap()
    private val inflightStates = HashMap<String, CompletableDeferred<YtColourStates?>>()
    private val cuesMutex = Mutex()
    private val knownCues = LinkedHashMap<String, YtColourStyle.CueList?>()
    @Volatile
    private var cuesSnapshot: Map<String, YtColourStyle.CueList?> = emptyMap()
    private val knownLangs = LinkedHashMap<String, String>()
    @Volatile
    private var langSnapshot: Map<String, String> = emptyMap()
    /** Incremented whenever cues.json or its detected language updates so Compose recomposes immediately. */
    var cuesVersion by mutableIntStateOf(0)
        private set
    private val looksMutex = Mutex()
    private val knownLooks = LinkedHashMap<String, YtColourStyle.LooksInfo?>()
    private val jobsMutex = Mutex()
    private val knownJobs = LinkedHashMap<String, CachedJob>()
    private val perfTracker = YtPerfTracker { nowMs() }
    private val pictures = LinkedHashMap<String, ImageBitmap>()
    private val loading = HashSet<String>()

    private val sender = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val drifts = ArrayList<Int>()
    private var unsentDrifts = ArrayList<Int>()

    /** "typical 12 ms, worst 40 ms": how far the PC's picture was from the sound, measured while it played. */
    var drift by mutableStateOf<String?>(null)
        private set

    init {
        YtColourVideo.pcCopy = ::copyFor
        YtColourVideo.awaitPcCopy = { videoId -> awaitCopyFor(videoId) }
        YtColourVideo.prefetch = { videoId -> prefetch(videoId) }
        YtColourVideo.isOwnUrl = { url -> source?.isOwn(url) == true }
        YtColourVideo.broken = { broken = broken + it }
        YtColourVideo.drifted = ::drifted
        // the PC's picture: a box must light just after its word starts, never before (his rule), plus his own +/- delay
        YtColourVideo.trail = { url -> if (source?.isOwn(url) == true) PICTURE_TRAIL_MS + delayMs else 0L }
        YtColourVideo.onOpen = { videoId -> perfTracker.markOpen(videoId) }
        YtColourVideo.onAudioReady = { videoId -> perfTracker.markAudioReady(videoId) }
        YtColourVideo.onAudioItemReady = { videoId -> perfTracker.markAudioItemReady(videoId) }
        YtColourVideo.onAudioError = { videoId, err -> perfTracker.markAudioError(videoId, err) }
        YtColourVideo.onAudioRoute = { videoId, route -> perfTracker.markAudioRoute(videoId, route) }
        YtColourVideo.onAudioPlaying = ::sendAudioPlayingPerf
        YtColourVideo.onPcWaitDone = { videoId, foundPc -> perfTracker.markPcWaitDone(videoId, foundPc) }
        YtColourVideo.onVideoReady = { videoId, path -> perfTracker.markVideoReady(videoId, path) }
        YtColourVideo.onVideoReadyDetail = { videoId, path, detail -> perfTracker.markVideoReady(videoId, path, detail) }
        YtColourVideo.onAttempt = { videoId, retry, path, detail -> perfTracker.markAttempt(videoId, retry, path, detail) }
        YtColourVideo.onFailure = ::sendFailurePerf
        YtColourVideo.onFirstFrame = { videoId -> sendFirstFramePerf(videoId, 0, 0) }
        YtColourVideo.onFirstFrameSize = ::sendFirstFramePerf
    }

    internal fun markOpen(videoId: String) = perfTracker.markOpen(videoId)

    private fun postPerf(
        videoId: String,
        payload: String,
    ) {
        val to = source ?: return
        sender.launch {
            try {
                to.reportPerf(videoId, payload)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Throwable) {
                // fire-and-forget telemetry never impacts UI or playback
            }
        }
    }

    private fun sendAudioPlayingPerf(
        videoId: String,
        waitMs: Long,
        tapInstalled: Boolean,
        src: String,
        route: String,
        err: String?,
    ) {
        val payload = perfTracker.markAudioPlaying(videoId, waitMs, tapInstalled, src, route, err) ?: return
        postPerf(videoId, payload)
    }

    private fun sendFirstFramePerf(
        videoId: String,
        videoWidth: Int,
        videoHeight: Int,
    ) {
        val payload = perfTracker.markFirstFrame(videoId, videoWidth, videoHeight) ?: return
        postPerf(videoId, payload)
    }

    private fun sendFailurePerf(
        videoId: String,
        stage: String,
        detail: String?,
    ) {
        val payload = perfTracker.markFailure(videoId, stage, detail) ?: return
        postPerf(videoId, payload)
    }

    /** Short TTL cache for /job so reopening a flagged video does not spam the PC. */
    suspend fun job(
        videoId: String,
        force: Boolean = false,
    ): YtColourJob {
        val from = source ?: return YtColourJob("none")
        val now = nowMs()
        if (!force) {
            jobsMutex.withLock {
                val cached = knownJobs[videoId]
                if (cached != null && (now - cached.fetchedAtMs) in 0L..JOB_TTL_MS) {
                    return cached.job
                }
            }
        }
        val loaded = from.job(videoId)
        jobsMutex.withLock {
            knownJobs.remove(videoId)
            knownJobs[videoId] = CachedJob(loaded, nowMs())
            while (knownJobs.size > STATES_KEPT) knownJobs.remove(knownJobs.keys.first())
        }
        return loaded
    }

    fun clearJob(videoId: String) {
        sender.launch {
            jobsMutex.withLock { knownJobs.remove(videoId) }
        }
    }

    private fun nowMs(): Long = clockMs?.invoke() ?: origin.elapsedNow().inWholeMilliseconds

    private fun isFresh(
        cached: CachedStates,
        now: Long = nowMs(),
    ): Boolean {
        val ttl = if (cached.states != null) STATES_TTL_MS else MISSING_STATES_TTL_MS
        return (now - cached.fetchedAtMs) in 0L..ttl
    }

    private fun drifted(
        url: String,
        videoId: String,
        aheadMs: Int,
    ) {
        val to = source?.takeIf { it.isOwn(url) } ?: return
        drifts += aheadMs
        if (drifts.size > DRIFTS_KEPT) drifts.removeAt(0)
        val sorted = drifts.map { abs(it) }.sorted()
        drift = "typical ${sorted[sorted.size / 2]} ms, worst ${sorted.last()} ms"
        unsentDrifts += aheadMs
        if (unsentDrifts.size < DRIFTS_SENT) return
        val batch = unsentDrifts
        unsentDrifts = ArrayList()
        sender.launch {
            try {
                to.reportDrift(videoId, batch)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Throwable) {
                // the PC is away: these numbers are lost
            }
        }
    }

    private fun stateKey(
        videoId: String,
        look: String = language,
    ): String = "$videoId|$look"

    private fun picKey(
        videoId: String,
        look: String,
        name: String,
    ): String = "$videoId|$look/$name"

    private fun knownStates(videoId: String): YtColourStates? = knownSnapshot[stateKey(videoId)]?.states

    /** "video" / "image" when the PC shows his own picture for this video. */
    fun custom(videoId: String): String? = knownStates(videoId)?.custom

    private var lastOn =
        Settings.shared.settings
            .getString(LAST_ON_KEY, mode.takeIf { it == COLOUR_IN_VIDEO || it == COLOUR_ON_TOP } ?: COLOUR_IN_VIDEO)
            .takeIf { it == COLOUR_IN_VIDEO || it == COLOUR_ON_TOP }
            ?: COLOUR_IN_VIDEO

    /** Instant ON/OFF toggle that persists the last enabled mode (video or on-top) across restarts. */
    fun toggleCustom() {
        if (mode == COLOUR_OFF) {
            mode = lastOn.takeIf { it == COLOUR_IN_VIDEO || it == COLOUR_ON_TOP } ?: COLOUR_IN_VIDEO
        } else {
            lastOn = mode.takeIf { it == COLOUR_IN_VIDEO || it == COLOUR_ON_TOP } ?: COLOUR_IN_VIDEO
            Settings.shared.settings.putString(LAST_ON_KEY, lastOn)
            mode = COLOUR_OFF
        }
        Settings.shared.settings.putString(MODE_KEY, mode)
    }

    /** In the video -> drawn on top -> off -> in the video (the S10's three ways). */
    fun nextMode() {
        mode =
            when (mode) {
                COLOUR_IN_VIDEO -> COLOUR_ON_TOP
                COLOUR_ON_TOP -> COLOUR_OFF
                else -> COLOUR_IN_VIDEO
            }
        if (mode == COLOUR_IN_VIDEO || mode == COLOUR_ON_TOP) {
            lastOn = mode
            Settings.shared.settings.putString(LAST_ON_KEY, lastOn)
        }
        Settings.shared.settings.putString(MODE_KEY, mode)
    }

    fun chooseLanguage(look: String) {
        if (look !in COLOUR_LOOKS || look == language) return
        language = look
        Settings.shared.settings.putString(LOOK_KEY, look)
    }

    /** Cycles Auto -> English -> Vietnamese -> Both (EN+VI) -> Auto. */
    fun nextLanguage() {
        val index = COLOUR_LOOKS.indexOf(language)
        val next = COLOUR_LOOKS[(index + 1) % COLOUR_LOOKS.size]
        chooseLanguage(next)
    }

    /** The PC's picture that replaces YouTube's for this video (burned words, or his own picture), or null. */
    fun copyFor(videoId: String): String? {
        val look = language
        val states = knownSnapshot[stateKey(videoId, look)]?.states ?: return null
        if (states.custom == null && resolvedStyle(videoId).settings.usesLive()) {
            // Bug C fix: while Live text is preferred, never fetch burned video.mp4 before cues.json finishes loading.
            if (!cuesSnapshot.containsKey(videoId) || hasCues(videoId)) return null
        }
        val wanted = mode == COLOUR_IN_VIDEO || (mode != COLOUR_OFF && states.custom != null)
        return source?.takeIf { wanted && videoId !in broken }?.videoUrl(videoId, look)
    }

    fun updateStyle(next: YtColourStyle.StyleSettings) {
        val clean = next.clean()
        style = clean
        YtColourStyle.saveStyle(clean)
    }

    fun detectedLang(videoId: String?): String {
        val ignored = cuesVersion
        if (ignored < 0 || videoId.isNullOrEmpty()) return ""
        val fromCues = cuesSnapshot[videoId]?.detectedLang.orEmpty()
        if (fromCues.isNotEmpty()) return fromCues
        return langSnapshot[videoId].orEmpty()
    }

    fun resolvedStyle(
        videoId: String?,
        langOverride: String? = null,
    ): YtColourStyle.ResolvedStyle =
        YtColourStyle.resolveStyle(
            global = style,
            scopes = scopes,
            videoId = videoId,
            rawLang = langOverride ?: detectedLang(videoId),
        )

    fun setScopedStyle(
        scope: String,
        videoId: String?,
        rawLang: String?,
        next: YtColourStyle.StyleSettings,
    ): Boolean {
        val clean = next.clean()
        if (scope == YtColourStyle.SCOPE_ALL) {
            updateStyle(clean)
            return true
        }
        val updated = scopes.withOverride(scope, videoId, rawLang, clean)
        if (updated == scopes) return false
        val ok = YtColourStyle.saveScopes(updated)
        if (ok) scopes = updated
        return ok
    }

    fun clearStyleOverride(
        scope: String?,
        videoId: String?,
        rawLang: String?,
    ): YtColourStyle.ResolvedStyle {
        val updated = scopes.withoutOverride(scope, videoId, rawLang)
        if (updated != scopes) {
            if (YtColourStyle.saveScopes(updated)) scopes = updated
        }
        return resolvedStyle(videoId, rawLang)
    }

    /** True when Live text mode governs this video (regardless of the ON/OFF toggle). */
    fun isLiveMode(videoId: String): Boolean =
        custom(videoId) == null &&
            resolvedStyle(videoId).settings.usesLive() &&
            hasCues(videoId)

    fun isLiveActive(videoId: String): Boolean = mode != COLOUR_OFF && isLiveMode(videoId)

    /** Instant ON/OFF toggle in Live mode or custom media; 3-way cycle in Classic mode. */
    fun toggleModeForVideo(videoId: String) {
        if (isLiveMode(videoId) || custom(videoId) != null) {
            toggleCustom()
        } else {
            nextMode()
        }
    }

    fun cuesKnown(videoId: String): Boolean {
        val ignored = cuesVersion
        return ignored >= 0 && cuesSnapshot.containsKey(videoId)
    }

    fun hasCues(videoId: String): Boolean {
        val ignored = cuesVersion
        return ignored >= 0 && (cuesSnapshot[videoId]?.size ?: 0) > 0
    }

    fun cachedCues(videoId: String): YtColourStyle.CueList? {
        val ignored = cuesVersion
        return if (ignored >= 0) cuesSnapshot[videoId] else null
    }

    suspend fun cues(videoId: String, force: Boolean = false): YtColourStyle.CueList? {
        val from = source ?: return null
        if (!force && cuesSnapshot.containsKey(videoId)) return cuesSnapshot[videoId]
        val loaded =
            try {
                withContext(Dispatchers.Default) { from.cues(videoId) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Throwable) {
                null
            }
        cuesMutex.withLock {
            knownCues.remove(videoId)
            knownCues[videoId] = loaded
            while (knownCues.size > 16) knownCues.remove(knownCues.keys.first())
            cuesSnapshot = LinkedHashMap(knownCues)
            val det = loaded?.detectedLang.orEmpty()
            if (det.isNotEmpty()) {
                knownLangs.remove(videoId)
                knownLangs[videoId] = det
                while (knownLangs.size > 64) knownLangs.remove(knownLangs.keys.first())
                langSnapshot = LinkedHashMap(knownLangs)
            }
        }
        cuesVersion += 1
        return loaded
    }

    suspend fun looks(videoId: String, force: Boolean = false): YtColourStyle.LooksInfo? {
        val from = source ?: return null
        if (!force) {
            looksMutex.withLock {
                if (knownLooks.containsKey(videoId)) return knownLooks[videoId]
            }
        }
        val loaded =
            try {
                withContext(Dispatchers.Default) { from.looks(videoId) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Throwable) {
                null
            }
        looksMutex.withLock {
            knownLooks.remove(videoId)
            knownLooks[videoId] = loaded
            while (knownLooks.size > 32) knownLooks.remove(knownLooks.keys.first())
        }
        return loaded
    }

    fun resetDelay() {
        delayMs = 0
        Settings.shared.settings.putInt(DELAY_KEY, 0)
    }

    suspend fun cancelJob(videoId: String): Boolean {
        val from = source ?: return false
        clearJob(videoId)
        return runCatching { from.cancelJob(videoId) }.getOrDefault(false)
    }

    private fun mayPreferLive(videoId: String): Boolean =
        style.usesLive() || scopes.hasLangLive() || scopes.hasVideoLive(videoId) || resolvedStyle(videoId).settings.usesLive()

    /** Start fetching states.json (and cues.json when Live text may be active) in parallel with audio resolve. */
    fun prefetch(
        videoId: String,
        look: String = language,
    ) {
        if (source == null || mode == COLOUR_OFF || videoId in broken) return
        val cached = knownSnapshot[stateKey(videoId, look)]
        if (cached == null || !isFresh(cached)) {
            sender.launch {
                runCatching { states(videoId, look = look) }
            }
        }
        if (mayPreferLive(videoId) && !cuesSnapshot.containsKey(videoId)) {
            sender.launch {
                runCatching { cues(videoId) }
            }
        }
    }

    /** Bounded wait for states.json (and cues.json in Live mode so video.mp4 is never fetched unnecessarily). */
    suspend fun awaitCopyFor(
        videoId: String,
        timeoutMs: Long = STATES_AWAIT_TIMEOUT_MS,
    ): String? {
        val look = language
        if (source == null || mode == COLOUR_OFF || videoId in broken) return null
        val cached = knownSnapshot[stateKey(videoId, look)]
        if (cached == null || !isFresh(cached)) {
            withTimeoutOrNull(timeoutMs) {
                try {
                    states(videoId, look = look)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Throwable) {
                    null
                }
            }
        }
        val st = knownSnapshot[stateKey(videoId, look)]?.states ?: return null
        if (st.custom == null && mayPreferLive(videoId)) {
            if (!cuesSnapshot.containsKey(videoId)) {
                withTimeoutOrNull(timeoutMs) {
                    runCatching { cues(videoId) }
                }
            }
            // Wait/gate video.mp4 when Live text is preferred unless cues.json completed as missing/empty.
            if (!cuesSnapshot.containsKey(videoId) || hasCues(videoId)) return null
        }
        return copyFor(videoId)
    }

    fun drawsOnTop(videoId: String): Boolean {
        if (custom(videoId) != null || mode == COLOUR_OFF) return false
        if (resolvedStyle(videoId).settings.usesLive() && hasCues(videoId)) return true
        return mode == COLOUR_ON_TOP || (mode == COLOUR_IN_VIDEO && videoId in broken)
    }

    fun moveLater(byMs: Int) {
        delayMs = (delayMs + byMs).coerceIn(-COLOUR_DELAY_LIMIT, COLOUR_DELAY_LIMIT)
        Settings.shared.settings.putInt(DELAY_KEY, delayMs)
    }

    private val lags = ArrayList<Int>()
    private var unsent = ArrayList<Int>()

    /** A box drawn on top was painted [lagMs] after its own time on the audio player's clock. */
    fun painted(lagMs: Int) {
        lags += lagMs
        if (lags.size > TIMINGS_KEPT) lags.removeAt(0)
        unsent += lagMs
    }

    /** "typical +12 ms, worst +35 ms (40 boxes)", or null before the first timed box. */
    fun timing(): String? {
        if (lags.isEmpty()) return null
        val sorted = lags.sorted()
        val typical = sorted[sorted.size / 2]
        val worst = if (-sorted.first() > sorted.last()) sorted.first() else sorted.last()

        fun signed(ms: Int) = if (ms > 0) "+$ms" else "$ms"
        return "typical ${signed(typical)} ms, worst ${signed(worst)} ms (${lags.size} boxes)"
    }

    /** Sends the new timings to the PC (its log keeps them), once there are at least [atLeast]. */
    fun report(
        scope: CoroutineScope,
        videoId: String,
        atLeast: Int,
    ) {
        val to = source ?: return
        if (unsent.size < atLeast) return
        val batch = unsent
        unsent = ArrayList()
        scope.launch {
            try {
                to.report(videoId, batch)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Throwable) {
                // the PC is away: these timings are simply lost
            }
        }
    }

    /** Cached per (videoId, look) with coalesced in-flight requests to avoid repeated states.json fetches. */
    suspend fun states(
        videoId: String,
        look: String = language,
        force: Boolean = false,
    ): YtColourStates? {
        val from = source ?: return null
        val key = stateKey(videoId, look)
        val hit = knownSnapshot[key]
        if (!force && hit != null && isFresh(hit, nowMs())) return hit.states
        var ownedTask: CompletableDeferred<YtColourStates?>? = null
        val task: CompletableDeferred<YtColourStates?> =
            statesMutex.withLock {
                val now = nowMs()
                val existing = known[key]
                if (!force && existing != null && isFresh(existing, now)) {
                    // Do not copy knownSnapshot on cache hits; only rebuild snapshot on insert/evict.
                    return existing.states
                }
                val inflight = inflightStates[key]
                if (!force && inflight != null) {
                    return@withLock inflight
                }
                CompletableDeferred<YtColourStates?>().also { created ->
                    ownedTask = created
                    inflightStates[key] = created
                }
            }
        val started = ownedTask
        if (started != null) {
            val stale = knownSnapshot[key]
            sender.launch {
                try {
                    val loaded = from.states(videoId, look)
                    statesMutex.withLock {
                        if (inflightStates[key] === started) inflightStates.remove(key)
                        known.remove(key)
                        known[key] = CachedStates(loaded, nowMs())
                        while (known.size > STATES_KEPT) known.remove(known.keys.first())
                        knownSnapshot = LinkedHashMap(known)
                    }
                    started.complete(loaded)
                } catch (cancelled: CancellationException) {
                    statesMutex.withLock {
                        if (inflightStates[key] === started) inflightStates.remove(key)
                    }
                    started.cancel(cancelled)
                } catch (failure: Throwable) {
                    statesMutex.withLock {
                        if (inflightStates[key] === started) inflightStates.remove(key)
                    }
                    if (stale != null) {
                        started.complete(stale.states)
                    } else {
                        started.completeExceptionally(failure)
                    }
                }
            }
        }
        return task.await()
    }

    fun cached(
        videoId: String,
        name: String,
        look: String = language,
    ): ImageBitmap? {
        if (name.isEmpty()) return null
        val key = picKey(videoId, look, name)
        val hit = pictures.remove(key) ?: return null
        pictures[key] = hit // keep recently used frames hot when seeking back and forth
        return hit
    }

    /**
     * Fetches pictures that are not here yet, in the given order, without blocking the caller.
     * The [urgent] frame starts immediately; background prefetches are capped so seeks never trigger a 13-way decode burst.
     */
    fun fetch(
        scope: CoroutineScope,
        videoId: String,
        names: List<String>,
        urgent: String = "",
        look: String = language,
    ) {
        val from = source ?: return
        if (urgent.isNotEmpty()) launchFetch(scope, from, videoId, look, urgent)
        for (name in names) {
            if (name.isEmpty() || name == urgent) continue
            if (loading.size >= MAX_PREFETCH_IN_FLIGHT) break
            launchFetch(scope, from, videoId, look, name)
        }
    }

    private fun launchFetch(
        scope: CoroutineScope,
        from: YtColourSource,
        videoId: String,
        look: String,
        name: String,
    ) {
        val key = picKey(videoId, look, name)
        if (key in pictures || !loading.add(key)) return
        scope.launch {
            try {
                withContext(Dispatchers.Default) { from.picture(videoId, name, look) }?.let { keep(key, it) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Throwable) {
                // the next look asks again
            } finally {
                loading.remove(key)
            }
        }
    }

    private fun keep(
        key: String,
        picture: ImageBitmap,
    ) {
        pictures.remove(key)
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
    var shown by remember(videoId, colour.language) { mutableStateOf<ShownPicture?>(null) }
    val marks = remember(videoId, states) { ColourMarks() }
    val clock = remember(videoId, states) { YtOverlayClock() }
    val reports = rememberCoroutineScope()
    val delayMs = colour.delayMs
    val look = colour.language
    LaunchedEffect(videoId, states, look, isPlaying, speed, delayMs, if (isPlaying) 0L else pausedAtMs) {
        var waited = 0
        while (true) {
            val rawAt = positionMs()
            val at = clock.smooth(rawAt, isPlaying)
            val index = states.indexAt(at, delayMs)
            if (index != marks.index) {
                // only a box reached by playing on (not by a jump) is timed when it is painted
                marks.fresh = if (isPlaying && index == marks.index + 1) index else -2
                marks.index = index
            }
            val name = states.name(index)
            // Use the composable scope (not LaunchedEffect's) so pause/resume/seek never cancels in-flight PNG downloads.
            colour.fetch(reports, videoId, states.upcoming(index, PICTURES_AHEAD), urgent = name, look = look)
            val picture = colour.cached(videoId, name, look = look)
            // while a picture is on its way the one before stays (never a later one)
            if (name.isEmpty()) {
                if (shown != null) shown = null
            } else if (picture != null && (shown?.name != name || shown?.index != index)) {
                shown = ShownPicture(name, picture, index)
            }
            val loaded = name.isEmpty() || picture != null
            colour.report(reports, videoId, if (isPlaying) TIMINGS_SENT else 1)
            if (!isPlaying && (loaded || waited++ > 100)) break
            val next = states.starts.getOrNull(index + 1)?.let { ((it + delayMs - at) / speed.coerceAtLeast(0.25f)).toLong() + 1 }
            delay(if (!loaded) 40L else (next ?: 100L).coerceIn(5L, 100L))
        }
    }
    val current = shown
    Canvas(modifier.semantics { if (current != null) contentDescription = "Colour words ${current.name}" }) {
        val now = current ?: return@Canvas
        val scale = min(size.width / states.width, size.height / states.height)
        val left = (size.width - states.width * scale) / 2
        val above = (size.height - states.height * scale) / 2
        drawImage(
            image = now.picture,
            dstOffset = IntOffset(left.roundToInt(), (above + states.top * scale).roundToInt()),
            dstSize = IntSize((states.width * scale).roundToInt(), (states.band * scale).roundToInt()),
            filterQuality = FilterQuality.Low,
        )
        if (now.index == marks.fresh && now.index != marks.painted) {
            marks.painted = now.index
            // the sound's position at the moment the box is painted, against the box's own time
            val lag = positionMs() - (states.starts[now.index] + delayMs)
            if (lag in -2_000L..3_000L) colour.painted(lag.toInt())
        }
    }
}

/**
 * The PC file that is put into the app when it is installed: {"url": "https://..."} (over Tailscale), or an address on the
 * home network for a test phone without Tailscale.
 */
internal fun pcAddressFrom(text: String): String? =
    runCatching { Json.parseToJsonElement(text).jsonObject["url"]?.jsonPrimitive?.content }
        .getOrNull()
        ?.trimEnd('/')
        ?.takeIf { it.startsWith("https://") || it.startsWith("http://192.168.") }
