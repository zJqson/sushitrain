package com.metrolist.shared.ytsite

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import io.ktor.http.isSuccess
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonObject
import kotlin.concurrent.Volatile

internal data class YtThumbInfo(
    val active: Boolean = false,
    val mode: String = "none", // "none" | "auto" | "custom"
    val sourceKind: String = "",
    val auto: Boolean = true,
    val hasCustom: Boolean = false,
    val customName: String = "",
    val url: String = "",
    val stamp: String = "0",
)

internal fun parseThumbInfo(text: String): YtThumbInfo? =
    runCatching {
        parseThumbInfoObject(Json.parseToJsonElement(text).jsonObject)
    }.getOrNull()

internal fun parseThumbInfoObject(o: JsonObject): YtThumbInfo =
    YtThumbInfo(
        active = (o["active"] as? JsonPrimitive)?.booleanOrNull ?: false,
        mode = (o["mode"] as? JsonPrimitive)?.content ?: "none",
        sourceKind = (o["source_kind"] as? JsonPrimitive)?.content.orEmpty(),
        auto = (o["auto"] as? JsonPrimitive)?.booleanOrNull ?: true,
        hasCustom = (o["has_custom"] as? JsonPrimitive)?.booleanOrNull ?: false,
        customName = (o["custom_name"] as? JsonPrimitive)?.content.orEmpty(),
        url = (o["url"] as? JsonPrimitive)?.content.orEmpty(),
        stamp = (o["stamp"] as? JsonPrimitive)?.content ?: "0",
    )

internal fun parseThumbsMap(text: String): Pair<String, Map<String, String>>? =
    runCatching {
        val root = Json.parseToJsonElement(text).jsonObject
        val rev = (root["rev"] as? JsonPrimitive)?.content ?: "0"
        val mapObj = (root["thumbs"] as? JsonObject) ?: JsonObject(emptyMap())
        val out = LinkedHashMap<String, String>(mapObj.size)
        for ((k, v) in mapObj) {
            val path = (v as? JsonPrimitive)?.content.orEmpty()
            if (YT_ID_REGEX.matches(k) && path.startsWith("/t/")) {
                out[k] = path
            }
        }
        rev to out
    }.getOrNull()

private val YT_ID_REGEX = Regex("^[A-Za-z0-9_-]{11}$")
private val YT_THUMB_URL_REGEX =
    Regex(
        """^https?://(?:i|img)\.(?:ytimg|youtube)\.com/vi(?:_webp)?/([A-Za-z0-9_-]{11})/(?:[A-Za-z0-9_-]+\.(?:jpg|jpeg|webp))(?:\?.*)?$""",
        RegexOption.IGNORE_CASE,
    )

/**
 * Global thread-safe thumbnail override map read by Coil's ArtworkSizingInterceptor
 * and Compose thumbnail views (TodoBoard 548).
 *
 * Choosing ArtworkSizingInterceptor over NSURLProtocol.registerClass covers every Coil 3 /
 * Ktor Darwin image load reliably without custom URLSession deadlock risks and is unit-tested in CI.
 */
object YtThumbOverride {
    @Volatile
    private var pcBase: String? = null

    @Volatile
    private var map: Map<String, String> = emptyMap()

    /** Observed in Compose so toggling/uploading/removing updates visible cards immediately. */
    var version by mutableIntStateOf(0)
        private set

    fun setAll(
        base: String?,
        relativeThumbs: Map<String, String>,
    ) {
        val cleanBase = base?.trimEnd('/')
        pcBase = cleanBase
        val next =
            if (cleanBase.isNullOrEmpty() || relativeThumbs.isEmpty()) {
                emptyMap()
            } else {
                buildMap(relativeThumbs.size) {
                    for ((vid, rel) in relativeThumbs) {
                        if (!YT_ID_REGEX.matches(vid)) continue
                        if (rel.startsWith("http://") || rel.startsWith("https://")) {
                            put(vid, rel)
                        } else if (rel.startsWith("/")) {
                            put(vid, "$cleanBase$rel")
                        }
                    }
                }
            }
        if (next != map) {
            map = next
            version += 1
        }
    }

    fun setOne(
        base: String?,
        videoId: String,
        relativeUrl: String?,
    ) {
        if (!YT_ID_REGEX.matches(videoId)) return
        val cleanBase = base?.trimEnd('/') ?: pcBase
        val next = LinkedHashMap(map)
        val full =
            when {
                relativeUrl.isNullOrBlank() -> null
                relativeUrl.startsWith("http://") || relativeUrl.startsWith("https://") -> relativeUrl
                !cleanBase.isNullOrEmpty() && relativeUrl.startsWith("/") -> "$cleanBase$relativeUrl"
                else -> null
            }
        if (full == null) {
            if (next.remove(videoId) != null) {
                map = next
                version += 1
            }
        } else if (next[videoId] != full) {
            next[videoId] = full
            map = next
            version += 1
        }
    }

    fun clear() {
        pcBase = null
        if (map.isNotEmpty()) {
            map = emptyMap()
        }
        version += 1
    }

    fun extractVideoId(url: String): String? = YT_THUMB_URL_REGEX.matchEntire(url)?.groupValues?.get(1)

    /** Returns override PC thumbnail URL for a YouTube videoId, or [fallback] unchanged. */
    fun resolve(
        videoId: String,
        fallback: String,
    ): String = map[videoId] ?: fallback

    /** Coil interceptor hook: rewrites matching ytimg/youtube thumbnail URLs to PC /t/<ID>.jpg?v=... */
    fun resolveUrl(url: String): String {
        val current = map
        if (current.isEmpty()) return url
        val vid = extractVideoId(url) ?: return url
        return current[vid] ?: url
    }

    fun hasOverride(videoId: String): Boolean = map.containsKey(videoId)
}

@Stable
internal class YtThumbStore(
    private val base: String?,
    private val client: HttpClient =
        HttpClient {
            install(HttpTimeout) {
                connectTimeoutMillis = 4_000
                requestTimeoutMillis = 12_000
            }
        },
) {
    private var lastRev: String = ""

    suspend fun refresh(force: Boolean = false) {
        val cleanBase = base?.trimEnd('/') ?: return
        runCatching {
            val res = client.get("$cleanBase/thumbs")
            if (!res.status.isSuccess()) return
            val parsed = parseThumbsMap(res.bodyAsText()) ?: return
            val (rev, map) = parsed
            if (force || rev != lastRev) {
                lastRev = rev
                YtThumbOverride.setAll(cleanBase, map)
            }
        }
    }

    fun applyLocal(
        videoId: String,
        info: YtThumbInfo?,
    ) {
        val cleanBase = base?.trimEnd('/') ?: return
        if (info != null && info.active && info.url.isNotEmpty()) {
            YtThumbOverride.setOne(cleanBase, videoId, info.url)
        } else {
            YtThumbOverride.setOne(cleanBase, videoId, null)
        }
        lastRev = "" // next refresh reconciles full server map
    }
}
