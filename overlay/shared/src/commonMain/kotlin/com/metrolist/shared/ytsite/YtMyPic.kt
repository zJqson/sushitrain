package com.metrolist.shared.ytsite

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import coil3.compose.AsyncImage
import coil3.compose.LocalPlatformContext
import coil3.request.ImageRequest
import io.ktor.client.HttpClient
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
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Pure Kotlin placement math matching S10 MyPicRules.java (7 spots, drag, resize, timing window).
 */
internal object YtMyPicRules {
    val PLACES = listOf("full", "fill", "top-left", "top-right", "bottom-left", "bottom-right", "middle")
    val PLACE_LABELS = listOf("Full (fit)", "Fill (crop)", "Top-left", "Top-right", "Bottom-left", "Bottom-right", "Middle")
    const val MARGIN = 0.025f
    const val MIN_SIZE = 0.08f

    data class RectFrac(
        val x: Float,
        val y: Float,
        val w: Float,
        val h: Float,
    )

    fun place(
        where: String,
        size: Float,
        mediaW: Int,
        mediaH: Int,
        frameAspect: Float = 16f / 9f,
    ): RectFrac {
        if (where == "full" || where == "fill") return RectFrac(0f, 0f, 1f, 1f)
        val a = mediaW.coerceAtLeast(1).toFloat() / mediaH.coerceAtLeast(1).toFloat()
        val mx = MARGIN
        val my = MARGIN * frameAspect
        var w = size.coerceIn(MIN_SIZE, 1f)
        var h = w * frameAspect / a
        if (h > 1f - 2f * my) {
            h = (1f - 2f * my).coerceAtLeast(0.05f)
            w = (h * a / frameAspect).coerceIn(MIN_SIZE, 1f)
        }
        val (x, y) =
            when (where) {
                "top-left" -> mx to my
                "top-right" -> (1f - w - mx) to my
                "bottom-left" -> mx to (1f - h - my)
                "bottom-right" -> (1f - w - mx) to (1f - h - my)
                else -> ((1f - w) / 2f) to ((1f - h) / 2f)
            }
        return RectFrac(max(0f, x), max(0f, y), w, h)
    }

    fun isFill(where: String): Boolean = where == "fill"

    fun hasBars(where: String): Boolean = where == "full"

    fun drag(rect: RectFrac, dx: Float, dy: Float): RectFrac {
        val x = (rect.x + dx).coerceIn(0f, (1f - rect.w).coerceAtLeast(0f))
        val y = (rect.y + dy).coerceIn(0f, (1f - rect.h).coerceAtLeast(0f))
        return rect.copy(x = x, y = y)
    }

    fun resize(
        rect: RectFrac,
        size: Float,
        mediaW: Int,
        mediaH: Int,
        frameAspect: Float = 16f / 9f,
    ): RectFrac {
        val a = mediaW.coerceAtLeast(1).toFloat() / mediaH.coerceAtLeast(1).toFloat()
        var w = size.coerceIn(MIN_SIZE, 1f)
        var h = w * frameAspect / a
        if (h > 1f) {
            h = 1f
            w = (h * a / frameAspect).coerceIn(MIN_SIZE, 1f)
        }
        val cx = rect.x + rect.w / 2f
        val cy = rect.y + rect.h / 2f
        return drag(RectFrac(cx - w / 2f, cy - h / 2f, w, h), 0f, 0f)
    }

    /** Nearest named spot for saving a dragged box cleanly to JTubeLink's 7-spot spec. */
    fun nearestSpot(rect: RectFrac): String {
        if (rect.w >= 0.96f && rect.h >= 0.96f) return "full"
        val cx = rect.x + rect.w / 2f
        val cy = rect.y + rect.h / 2f
        return when {
            cx in 0.35f..0.65f && cy in 0.35f..0.65f -> "middle"
            cx < 0.5f && cy < 0.5f -> "top-left"
            cx >= 0.5f && cy < 0.5f -> "top-right"
            cx < 0.5f && cy >= 0.5f -> "bottom-left"
            else -> "bottom-right"
        }
    }

    fun shouldShowAt(spec: YtMyPicSpec, positionMs: Long): Boolean {
        if (!spec.enabled || !spec.ready) return false
        val startMs = (spec.startSeconds * 1000.0).toLong().coerceAtLeast(0L)
        if (positionMs < startMs) return false
        val stayMs = (spec.staySeconds * 1000.0).toLong().coerceAtLeast(0L)
        return stayMs <= 0L || positionMs < startMs + stayMs
    }

    fun formatSeconds(seconds: Double): String {
        val total = seconds.toLong().coerceAtLeast(0L)
        val h = total / 3600
        val m = (total % 3600) / 60
        val s = total % 60
        val ss = s.toString().padStart(2, '0')
        return if (h > 0) "$h:${m.toString().padStart(2, '0')}:$ss" else "$m:$ss"
    }

    fun placeLabel(where: String): String {
        val idx = PLACES.indexOf(where)
        return PLACE_LABELS.getOrElse(idx) { PLACE_LABELS[3] }
    }
}

internal data class YtMyPicSpec(
    val id: String,
    val file: String,
    val name: String,
    val kind: String, // "image" | "video"
    val where: String,
    val size: Float,
    val startSeconds: Double,
    val staySeconds: Double,
    val loop: Boolean,
    val sound: Boolean,
    val enabled: Boolean,
    val width: Int,
    val height: Int,
    val seconds: Double,
    val state: String,
    val ready: Boolean,
    val stamp: String,
    val source: String, // "pc" | "colorsubs"
    val readonly: Boolean,
    val thumbAuto: Boolean = true,
    val thumb: YtThumbInfo? = null,
)

internal fun parseMyPicSpec(text: String): YtMyPicSpec? =
    runCatching {
        val o = Json.parseToJsonElement(text).jsonObject
        val id = (o["id"] as? JsonPrimitive)?.content.orEmpty()
        val file = (o["file"] as? JsonPrimitive)?.content.orEmpty()
        if (id.isEmpty() || file.isEmpty()) return null
        val where = (o["where"] as? JsonPrimitive)?.content?.takeIf { it in YtMyPicRules.PLACES } ?: "top-right"
        val size = (o["size"] as? JsonPrimitive)?.doubleOrNull?.toFloat()?.coerceIn(YtMyPicRules.MIN_SIZE, 1f) ?: 0.35f
        val start = ((o["start_s"] ?: o["start"]) as? JsonPrimitive)?.doubleOrNull ?: 0.0
        val stay = ((o["stay_s"] ?: o["length"]) as? JsonPrimitive)?.doubleOrNull ?: 0.0
        val loop = (o["loop"] as? JsonPrimitive)?.booleanOrNull ?: true
        val sound = (o["sound"] as? JsonPrimitive)?.booleanOrNull ?: false
        val enabled = ((o["enabled"] ?: o["on"]) as? JsonPrimitive)?.booleanOrNull ?: true
        val thumbAuto = (o["thumb_auto"] as? JsonPrimitive)?.booleanOrNull ?: true
        val thumb = (o["thumb"] as? JsonObject)?.let(::parseThumbInfoObject)
        YtMyPicSpec(
            id = id,
            file = file,
            name = (o["name"] as? JsonPrimitive)?.content ?: file,
            kind = (o["kind"] as? JsonPrimitive)?.content ?: "image",
            where = where,
            size = size,
            startSeconds = start.coerceAtLeast(0.0),
            staySeconds = stay.coerceAtLeast(0.0),
            loop = loop,
            sound = sound,
            enabled = enabled,
            width = ((o["w"] as? JsonPrimitive)?.intOrNull ?: 1280).coerceAtLeast(1),
            height = ((o["h"] as? JsonPrimitive)?.intOrNull ?: 720).coerceAtLeast(1),
            seconds = (o["seconds"] as? JsonPrimitive)?.doubleOrNull ?: 0.0,
            state = (o["state"] as? JsonPrimitive)?.content ?: "ready",
            ready = (o["ready"] as? JsonPrimitive)?.booleanOrNull ?: true,
            stamp = (o["stamp"] as? JsonPrimitive)?.content ?: "0",
            source = (o["source"] as? JsonPrimitive)?.content ?: "pc",
            readonly = (o["readonly"] as? JsonPrimitive)?.booleanOrNull ?: false,
            thumbAuto = thumbAuto,
            thumb = thumb,
        )
    }.getOrNull()

internal class YtMyPicClient(
    private val base: String,
    private val client: HttpClient =
        HttpClient {
            install(HttpTimeout) {
                connectTimeoutMillis = 4_000
                requestTimeoutMillis = 120_000
            }
        },
) {
    fun mediaUrl(spec: YtMyPicSpec): String = "$base/mypic/${spec.id}/media/${spec.file}?v=${spec.stamp}"

    fun fullThumbUrl(info: YtThumbInfo): String =
        if (info.url.startsWith("http://") || info.url.startsWith("https://")) info.url else "$base${info.url}"

    suspend fun getSpec(videoId: String): YtMyPicSpec? {
        val res = client.get("$base/mypic/$videoId/spec.json")
        if (res.status.value == 404) return null
        if (!res.status.isSuccess()) return null
        return parseMyPicSpec(res.bodyAsText())
    }

    suspend fun getThumbInfo(videoId: String): YtThumbInfo? {
        val res = client.get("$base/mypic/$videoId/thumb/info")
        if (!res.status.isSuccess()) return null
        return parseThumbInfo(res.bodyAsText())
    }

    suspend fun setThumbAuto(
        videoId: String,
        enabled: Boolean,
    ): Result<YtThumbInfo> =
        runCatching {
            val res =
                client.post("$base/mypic/$videoId/thumb/auto") {
                    contentType(ContentType.Application.Json)
                    setBody("""{"auto":$enabled}""")
                }
            val text = res.bodyAsText()
            check(res.status.isSuccess()) { plainError(text.ifBlank { "HTTP ${res.status.value}" }) }
            checkNotNull(parseThumbInfo(text)) { "PC returned invalid thumbnail info" }
        }

    suspend fun uploadThumb(
        videoId: String,
        fileName: String,
        bytes: ByteArray,
    ): Result<YtThumbInfo> =
        runCatching {
            val res =
                client.post("$base/mypic/$videoId/thumb") {
                    parameter("name", fileName)
                    contentType(ContentType.Application.OctetStream)
                    setBody(bytes)
                }
            val text = res.bodyAsText()
            check(res.status.isSuccess()) { plainError(text.ifBlank { "HTTP ${res.status.value}" }) }
            checkNotNull(parseThumbInfo(text)) { "PC returned invalid thumbnail info" }
        }

    suspend fun deleteThumb(videoId: String): Result<YtThumbInfo> =
        runCatching {
            val res = client.delete("$base/mypic/$videoId/thumb")
            val text = res.bodyAsText()
            check(res.status.isSuccess()) { plainError(text.ifBlank { "HTTP ${res.status.value}" }) }
            val o = Json.parseToJsonElement(text).jsonObject
            (o["thumb"] as? JsonObject)?.let(::parseThumbInfoObject) ?: YtThumbInfo()
        }

    suspend fun upload(
        videoId: String,
        fileName: String,
        bytes: ByteArray,
        where: String,
        size: Float,
        startSeconds: Double,
        staySeconds: Double,
        loop: Boolean,
        sound: Boolean,
        enabled: Boolean,
        thumbAuto: Boolean = true,
    ): Result<YtMyPicSpec> =
        runCatching {
            val res =
                client.post("$base/mypic/$videoId/upload") {
                    parameter("name", fileName)
                    parameter("where", where)
                    parameter("size", size.toString())
                    parameter("start_s", startSeconds.toString())
                    parameter("stay_s", staySeconds.toString())
                    parameter("loop", if (loop) "1" else "0")
                    parameter("sound", if (sound) "1" else "0")
                    parameter("enabled", if (enabled) "1" else "0")
                    parameter("thumb_auto", if (thumbAuto) "1" else "0")
                    contentType(ContentType.Application.OctetStream)
                    setBody(bytes)
                }
            val text = res.bodyAsText()
            check(res.status.isSuccess()) { plainError(text.ifBlank { "HTTP ${res.status.value}" }) }
            checkNotNull(parseMyPicSpec(text)) { "PC returned an invalid spec" }
        }

    suspend fun updateSpec(
        videoId: String,
        where: String,
        size: Float,
        startSeconds: Double,
        staySeconds: Double,
        loop: Boolean,
        sound: Boolean,
        enabled: Boolean,
        thumbAuto: Boolean = true,
    ): Result<YtMyPicSpec> =
        runCatching {
            val body =
                """{"where":"$where","size":$size,"start_s":$startSeconds,"stay_s":$staySeconds,"loop":$loop,"sound":$sound,"enabled":$enabled,"thumb_auto":$thumbAuto}"""
            val res =
                client.post("$base/mypic/$videoId/spec") {
                    contentType(ContentType.Application.Json)
                    setBody(body)
                }
            val text = res.bodyAsText()
            check(res.status.isSuccess()) { plainError(text.ifBlank { "HTTP ${res.status.value}" }) }
            checkNotNull(parseMyPicSpec(text)) { "PC returned an invalid spec" }
        }

    suspend fun delete(videoId: String): Result<Unit> =
        runCatching {
            val res = client.delete("$base/mypic/$videoId")
            check(res.status.isSuccess()) { plainError("HTTP ${res.status.value}") }
        }
}

/** A picked image/video file ready to upload to JTubeLink. */
data class YtPickedMedia(
    val name: String,
    val sizeBytes: Long,
    val readBytes: suspend () -> ByteArray,
    val cleanup: () -> Unit = {},
)

/** Gallery (PHPickerViewController) + Files (UIDocumentPickerViewController) picker seam. */
class YtMediaPickerActions(
    val pickGallery: (onPicked: (YtPickedMedia?) -> Unit, onError: (String) -> Unit) -> Unit,
    val pickFile: (onPicked: (YtPickedMedia?) -> Unit, onError: (String) -> Unit) -> Unit,
)

@Composable
internal expect fun rememberYtMediaPicker(): YtMediaPickerActions?

/** Synced secondary video overlay (AVPlayer on iOS; no-op stub on JVM tests). */
@Composable
internal expect fun YtMyPicVideoOverlay(
    url: String,
    fill: Boolean,
    muted: Boolean,
    loop: Boolean,
    isPlaying: Boolean,
    targetMs: Long,
    modifier: Modifier,
)

/** Draws his own MyPic image or synced video overlay inside YtPlayerBox (UNDER subtitles!). */
@Composable
internal fun YtMyPicOverlay(
    spec: YtMyPicSpec,
    mediaUrl: String,
    isPlaying: Boolean,
    positionMs: Long,
    modifier: Modifier = Modifier,
) {
    if (!YtMyPicRules.shouldShowAt(spec, positionMs)) return
    val startMs = (spec.startSeconds * 1000.0).toLong().coerceAtLeast(0L)
    val localTargetMs = (positionMs - startMs).coerceAtLeast(0L)
    val fill = YtMyPicRules.isFill(spec.where)
    val bars = YtMyPicRules.hasBars(spec.where)

    BoxWithConstraints(modifier.fillMaxSize()) {
        val density = LocalDensity.current
        val pw = with(density) { maxWidth.toPx() }
        val ph = with(density) { maxHeight.toPx() }
        if (pw <= 0f || ph <= 0f) return@BoxWithConstraints
        val rect = YtMyPicRules.place(spec.where, spec.size, spec.width, spec.height, pw / ph)
        val xPx = (rect.x * pw).roundToInt()
        val yPx = (rect.y * ph).roundToInt()
        val wDp = with(density) { (rect.w * pw).toDp() }
        val hDp = with(density) { (rect.h * ph).toDp() }

        Box(
            modifier =
                Modifier
                    .offset { IntOffset(xPx, yPx) }
                    .size(wDp, hDp)
                    .then(if (bars) Modifier.background(Color.Black) else Modifier),
        ) {
            if (spec.kind == "video") {
                YtMyPicVideoOverlay(
                    url = mediaUrl,
                    fill = fill,
                    muted = !spec.sound,
                    loop = spec.loop,
                    isPlaying = isPlaying,
                    targetMs = localTargetMs,
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                val context = LocalPlatformContext.current
                val req =
                    ImageRequest
                        .Builder(context)
                        .data(mediaUrl)
                        .build()
                AsyncImage(
                    model = req,
                    contentDescription = "My picture overlay",
                    contentScale = if (fill) ContentScale.Crop else ContentScale.Fit,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
    }
}
