package com.metrolist.shared.ytsite

import androidx.compose.runtime.Composable
import com.metrolist.innertubex.extraction.AudioQuality
import com.metrolist.shared.playback.withIosAudioCapabilities
import com.metrolist.shared.youtube.extraction.models.toContentHints
import com.metrolist.shared.youtube.playback.PlaybackResource
import com.metrolist.shared.youtube.playback.StreamResolver
import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.suspendCancellableCoroutine
import okio.FileSystem
import okio.Path.Companion.toPath
import org.koin.mp.KoinPlatform
import platform.Foundation.NSDocumentDirectory
import platform.Foundation.NSSearchPathForDirectoriesInDomains
import platform.Foundation.NSURL
import platform.Foundation.NSUserDomainMask
import kotlin.coroutines.resume

/** How the end of a join is told (an interface, not a lambda: the Swift side sees it plainly). */
interface YtJoinDone {
    fun finished(problem: String?)
}

/** Joins picture and sound into one MP4 (AVFoundation, iosApp.swift). */
interface YtJoiner {
    fun join(
        picture: String,
        sound: String,
        output: String,
        done: YtJoinDone,
    )
}

object YtJoinerBridge {
    internal var joiner: YtJoiner? = null

    fun register(joiner: YtJoiner) {
        this.joiner = joiner
    }
}

private class IosSavePlatform : YtSavePlatform {
    override suspend fun streams(
        video: YtVideo,
        height: Int,
        fresh: Boolean,
    ): YtStreams {
        val resolver = KoinPlatform.getKoin().get<StreamResolver>()
        val song = video.toSongItem()
        val hints =
            song
                .toContentHints(wantVideo = true)
                .withIosAudioCapabilities(allowHls = false, allowSabr = false, allowBoundedRange = true)
                .copy(maxVideoHeight = height)
        // MP4 = AAC sound, which the iPhone can put into the file as it is
        val found =
            if (fresh) {
                resolver.refresh(video.id, hints, AudioQuality.MP4, song)
            } else {
                resolver.resolve(video.id, hints, AudioQuality.MP4, song)
            }
        val picture = found.videoUrl
        if (picture == null) {
            check(found.isDirectFile && found.mimeType.orEmpty().startsWith("video/")) { "YouTube gives no picture for this video" }
            return YtStreams(
                height = found.videoHeight ?: 360,
                picture = YtStream(found.url, found.headers, found.contentLengthBytes, "${found.itag}"),
                sound = null,
                available = found.availableVideoHeights,
            )
        }
        check(found.hasDirectVideo) { "YouTube gives this video in a form the phone cannot save" }
        val codec = (found.videoCodecs ?: found.videoMimeType).orEmpty()
        check("avc1" in codec) { "YouTube has no ${height}p picture the iPhone can use" }
        check(found.isDirectFile && found.mimeType.orEmpty().startsWith("audio/mp4")) { "YouTube gives no sound the iPhone can use" }
        return YtStreams(
            height = found.videoHeight ?: height,
            picture = YtStream(picture, found.videoHeaders ?: found.headers, found.videoContentLengthBytes, "${found.videoItag}"),
            sound = YtStream(found.url, found.headers, found.contentLengthBytes, "${found.itag}"),
            available = found.availableVideoHeights,
        )
    }

    override suspend fun join(
        picture: String,
        sound: String,
        out: String,
    ): String? {
        val joiner = YtJoinerBridge.joiner ?: return "the joiner is missing"
        return suspendCancellableCoroutine { continuation ->
            joiner.join(
                picture,
                sound,
                out,
                object : YtJoinDone {
                    override fun finished(problem: String?) {
                        continuation.resume(problem)
                    }
                },
            )
        }
    }
}

private val iosSaver: YtVideoSaver by lazy {
    val documents = NSSearchPathForDirectoriesInDomains(NSDocumentDirectory, NSUserDomainMask, true).first() as String
    val http =
        HttpClient {
            install(HttpTimeout) {
                requestTimeoutMillis = 90_000
                connectTimeoutMillis = 30_000
            }
        }
    YtVideoSaver(
        folder = "$documents/Videos".toPath(),
        files = FileSystem.SYSTEM,
        http = http,
        platform = IosSavePlatform(),
        scope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
        // the PC downloads it once for all his phones, when this app knows the PC
        pc = ytPcFileText()?.let(::pcPairingFrom)?.let { YtPcDownload(it, http) },
    )
}

@Composable
actual fun rememberYtVideoSaver(): YtVideoSaver? = iosSaver

/** The playback code asks this before it asks YouTube: a saved video plays from its file (also without internet). */
internal fun ytSavedResource(
    videoId: String,
    picture: Boolean,
): PlaybackResource? {
    val entry = iosSaver.find(videoId) ?: return null
    val url = NSURL.fileURLWithPath(iosSaver.path(entry).toString()).absoluteString ?: return null
    return PlaybackResource(
        videoId = videoId,
        url = url,
        headers = emptyMap(),
        loudnessDb = null,
        expiresAt = null,
        contentLengthBytes = entry.bytes,
        mimeType = "video/mp4",
        clientName = "local",
        profileId = "saved-video",
        requireBoundedRange = false,
        durationSeconds = entry.video.durationSeconds,
        allowPlaybackTrackingFallback = true,
        videoUrl = url.takeIf { picture },
        videoHeight = entry.height.takeIf { picture },
        videoMimeType = "video/mp4".takeIf { picture },
        videoCodecs = "avc1".takeIf { picture },
    )
}
