package com.metrolist.shared.ytsite

import io.ktor.client.HttpClient
import io.ktor.client.plugins.timeout
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.request.post
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.isSuccess
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/*
 * The PC downloads each YouTube video once and hands it to the phones (our own "OneDownload" service on the PC, with a
 * key, over the private network). The phone takes a video from YouTube itself only when the PC cannot give it.
 */

/** The PC's addresses and the key, from the file beside the app. */
internal data class YtPcPairing(
    val urls: List<String>,
    val key: String,
)

/** The "download" part of JTubePC.json: {"urls": [...], "key": "..."}; null when the app has none. */
internal fun pcPairingFrom(text: String): YtPcPairing? =
    runCatching {
        val download = Json.parseToJsonElement(text).jsonObject.getValue("download").jsonObject
        val urls =
            download.getValue("urls").jsonArray
                .map { it.jsonPrimitive.content.trimEnd('/') }
                .filter { it.startsWith("https://") || it.startsWith("http://192.168.") }
        val key = download.getValue("key").jsonPrimitive.content
        YtPcPairing(urls, key).takeIf { urls.isNotEmpty() && key.isNotEmpty() }
    }.getOrNull()

class YtPcDownload internal constructor(
    private val pairing: YtPcPairing,
    private val http: HttpClient,
) {
    private class Job(
        val state: String,
        val rev: Long,
        val percent: Int,
        val answer: JsonObject,
    )

    /**
     * The PC's copy of a video (its two files), or null when the phone must fetch it from YouTube itself: the PC cannot be
     * reached, needs a sign-in, or YouTube told the PC to slow down (a save he pressed may still use the phone's sign-in).
     * Throws when nobody can save it (gone, private, live, protected). [onPercent] shows the PC's own download.
     */
    internal suspend fun streams(
        video: YtVideo,
        height: Int,
        onPercent: (Int) -> Unit,
    ): YtStreams? {
        val base = reachable() ?: return null
        var job =
            attempt {
                job(
                    http.post("$base/v1/videos/${video.id}") {
                        authorize()
                        parameter("height", height)
                        parameter("title", video.title.take(150))
                        timeout { requestTimeoutMillis = ASK_TIMEOUT }
                    },
                )
            } ?: return null
        var looks = 0
        while (job.state == "queued" || job.state == "asking" || job.state == "downloading") {
            onPercent(job.percent)
            if (++looks > MAX_LOOKS) return null
            val rev = job.rev
            job =
                attempt {
                    // the PC holds the answer until something changes (at most 25 s): no polling in a tight loop
                    job(
                        http.get("$base/v1/videos/${video.id}") {
                            authorize()
                            parameter("height", height)
                            parameter("rev", rev)
                            parameter("wait", WAIT_SECONDS)
                            timeout { requestTimeoutMillis = ASK_TIMEOUT }
                        },
                    )
                } ?: return null
        }
        if (job.state == "ready") return files(base, job.answer, height)
        val failure = job.answer["error"] as? JsonObject
        val reason = failure?.text("reason").orEmpty()
        if (failure?.text("kind") in NOBODY_CAN_SAVE) error(reason.ifEmpty { "This video cannot be saved" })
        return null
    }

    private suspend fun reachable(): String? =
        pairing.urls.firstOrNull { url ->
            attempt { http.get("$url/v1/ping") { timeout { requestTimeoutMillis = PING_TIMEOUT } }.status.isSuccess() } == true
        }

    private fun io.ktor.client.request.HttpRequestBuilder.authorize() {
        header("Authorization", "Bearer ${pairing.key}")
        header("X-Device", "iphone")
    }

    private suspend fun job(response: HttpResponse): Job {
        check(response.status.isSuccess()) { "the PC answered ${response.status.value}" }
        val answer = Json.parseToJsonElement(response.bodyAsText()).jsonObject
        return Job(
            state = answer.text("state").orEmpty(),
            rev = answer.text("rev")?.toLongOrNull() ?: 0L,
            percent = answer.text("percent")?.toIntOrNull() ?: 0,
            answer = answer,
        )
    }

    private fun files(
        base: String,
        answer: JsonObject,
        height: Int,
    ): YtStreams? {
        val files = answer["files"] as? JsonObject ?: return null
        fun stream(name: String): YtStream? {
            val file = files[name] as? JsonObject ?: return null
            val path = file.text("path") ?: return null
            val bytes = file.text("bytes")?.toLongOrNull() ?: return null
            return YtStream(base + path, mapOf("Authorization" to "Bearer ${pairing.key}", "X-Device" to "iphone"), bytes, "pc-${file.text("itag")}-$bytes")
        }
        val picture = stream("picture") ?: return null
        val sound = stream("sound") ?: return null
        return YtStreams(height = answer.text("height")?.toIntOrNull() ?: height, picture = picture, sound = sound)
    }

    private suspend fun <T> attempt(action: suspend () -> T): T? =
        try {
            action()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }

    private fun JsonObject.text(name: String): String? = get(name)?.let { runCatching { it.jsonPrimitive }.getOrNull() }?.let { if (it.toString() == "null") null else it.content }

    private companion object {
        const val PING_TIMEOUT = 4_000L
        const val ASK_TIMEOUT = 40_000L
        const val WAIT_SECONDS = 25
        const val MAX_LOOKS = 500
        val NOBODY_CAN_SAVE = setOf("gone", "private", "live", "drm")
    }
}
