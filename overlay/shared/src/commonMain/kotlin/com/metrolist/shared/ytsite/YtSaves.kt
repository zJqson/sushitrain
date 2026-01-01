package com.metrolist.shared.ytsite

import androidx.compose.runtime.Composable
import com.metrolist.shared.storage.FRAGMENTED_MP4_HEADER_BYTES
import com.metrolist.shared.storage.clearFragmentedMp4MovieDurations
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.get
import io.ktor.client.request.header
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okio.FileSystem
import okio.Path
import okio.buffer
import okio.use

/*
 * Saving whole videos (picture + sound), as the saver in his S10's YouTube does: pick a quality in a box, it downloads while
 * the app runs and goes on after a restart, and a saved video plays from its file in the same watch page. The files are
 * "Title [id].mp4" in the app's Documents folder, which the Files app shows: On My iPhone > JTube > Videos.
 */

/** One quality the Download box offers (picture height) and the file's size when known. */
data class YtQuality(
    val height: Int,
    val bytes: Long? = null,
)

/** A video saved with picture and sound in one file. */
data class YtSavedVideo(
    val video: YtVideo,
    val height: Int,
    val bytes: Long,
    val file: String,
)

/** A save that runs or waits, or the reason it stopped. */
data class YtSaving(
    val video: YtVideo,
    val height: Int,
    val percent: Int = 0,
    val problem: String? = null,
)

/** One file to fetch. `key` names the format: when a fresh answer has another one, that part starts over. */
data class YtStream(
    val url: String,
    val headers: Map<String, String>,
    val bytes: Long?,
    val key: String,
)

/** Where a quality comes from: the picture and the sound apart, or one file with both (`sound` null). */
data class YtStreams(
    val height: Int,
    val picture: YtStream,
    val sound: YtStream?,
    val available: List<Int> = emptyList(),
)

/** What the phone itself does for a save. */
interface YtSavePlatform {
    suspend fun streams(
        video: YtVideo,
        height: Int,
        fresh: Boolean,
    ): YtStreams

    /** Puts picture and sound into one MP4; null = done, else what went wrong. */
    suspend fun join(
        picture: String,
        sound: String,
        out: String,
    ): String?
}

/** The qualities the box offers, best first: YouTube's usual ones that this video has, up to 1080p. */
internal fun offeredHeights(available: List<Int>): List<Int> {
    val best = available.maxOrNull() ?: return emptyList()
    val usual = listOf(1080, 720, 480, 360).filter { it <= best }
    return usual.ifEmpty { listOf(best) }
}

private fun YtStreams.size(): Long? = picture.bytes?.let { it + (sound?.bytes ?: 0L) }

internal const val YT_SAVE_CHUNK = 2L * 1024 * 1024
private const val SAVE_TRIES = 4

/** "Title [id].mp4" without the characters a file name cannot hold. */
internal fun savedFileName(video: YtVideo): String {
    val title = video.title.map { if (it in "\\/:*?\"<>|" || it < ' ') ' ' else it }.joinToString("").trim().take(80).trim()
    return "${title.ifEmpty { "video" }} [${video.id}].mp4"
}

class YtVideoSaver(
    private val folder: Path,
    private val files: FileSystem,
    private val http: HttpClient,
    private val platform: YtSavePlatform,
    private val scope: CoroutineScope,
    /** The PC's download service; null = always from YouTube. */
    private val pc: YtPcDownload? = null,
) {
    private val savedFlow = MutableStateFlow<List<YtSavedVideo>>(emptyList())
    private val savingFlow = MutableStateFlow<List<YtSaving>>(emptyList())
    val saved: StateFlow<List<YtSavedVideo>> = savedFlow
    val saving: StateFlow<List<YtSaving>> = savingFlow
    private var worker: Job? = null
    private var running: String? = null
    private val index get() = folder / ".saves.json"

    init {
        load()
        work()
    }

    fun path(entry: YtSavedVideo): Path = folder / entry.file

    /** The saved copy of a video, if its file is still there (the Files app can remove it). */
    fun find(videoId: String): YtSavedVideo? = savedFlow.value.firstOrNull { it.video.id == videoId && files.exists(path(it)) }

    /** The box's first look: the quality asked for, plus which others exist. */
    suspend fun look(
        video: YtVideo,
        height: Int,
    ): Pair<YtQuality, List<Int>> {
        val streams = platform.streams(video, height, fresh = false)
        return YtQuality(streams.height, streams.size()) to offeredHeights(streams.available.ifEmpty { listOf(streams.height) })
    }

    suspend fun quality(
        video: YtVideo,
        height: Int,
    ): YtQuality = platform.streams(video, height, fresh = false).let { YtQuality(it.height, it.size()) }

    /** Queues a save; a second press on the same video does nothing while it runs (a failed one starts again). */
    fun save(
        video: YtVideo,
        height: Int,
    ) {
        if (savingFlow.value.any { it.video.id == video.id && it.problem == null }) return
        savingFlow.update { list -> list.filterNot { it.video.id == video.id } + YtSaving(video, height) }
        store()
        work()
    }

    fun delete(videoId: String) {
        savingFlow.update { list -> list.filterNot { it.video.id == videoId } }
        if (running == videoId) {
            worker?.cancel()
            worker = null
            running = null
        }
        savedFlow.value.filter { it.video.id == videoId }.forEach { files.delete(path(it), mustExist = false) }
        savedFlow.update { list -> list.filterNot { it.video.id == videoId } }
        removeParts(videoId)
        store()
        work()
    }

    private fun work() {
        if (worker?.isActive == true) return
        worker =
            scope.launch {
                while (true) {
                    val next = savingFlow.value.firstOrNull { it.problem == null } ?: break
                    running = next.video.id
                    try {
                        fetch(next)
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (error: Throwable) {
                        mark(next.video.id) { it.copy(problem = plainError(error.message)) }
                        store()
                    }
                    running = null
                }
            }
    }

    private suspend fun fetch(job: YtSaving) {
        val id = job.video.id
        // hidden (the Files tab skips them), and with real endings: the iPhone's reader judges a file by its ending
        val pictureFile = folder / ".$id.picture.mp4"
        val soundFile = folder / ".$id.sound.m4a"
        files.createDirectories(folder)
        // the PC's copy first (it downloads each video once for all his phones); YouTube itself only when the PC cannot
        var fromPc = pc?.streams(job.video, job.height) { percent -> mark(id) { it.copy(percent = percent / 2) } }
        var streams = fromPc ?: platform.streams(job.video, job.height, fresh = false)
        val start = if (fromPc != null) 50 else 0
        var attempt = 1
        while (true) {
            try {
                val total = streams.size() ?: 0L
                var before = 0L
                download(streams.picture, pictureFile) { have -> progress(id, have, total, start) }
                before = files.metadataOrNull(pictureFile)?.size ?: 0L
                streams.sound?.let { download(it, soundFile) { have -> progress(id, before + have, total, start) } }
                break
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                if (attempt++ >= SAVE_TRIES) throw error
                // once more from the PC, then from YouTube itself
                fromPc = if (fromPc != null && attempt <= 2) pc?.streams(job.video, job.height) {} else null
                streams = fromPc ?: platform.streams(job.video, job.height, fresh = true)
            }
        }
        val name = savedFileName(job.video)
        val out = folder / name
        files.delete(out, mustExist = false)
        if (streams.sound == null) {
            files.atomicMove(pictureFile, out)
        } else {
            clearDurations(pictureFile)
            clearDurations(soundFile)
            platform.join(pictureFile.toString(), soundFile.toString(), out.toString())?.let { problem ->
                files.delete(out, mustExist = false)
                error("could not join picture and sound: $problem")
            }
        }
        removeParts(id)
        val bytes = files.metadataOrNull(out)?.size ?: 0L
        savedFlow.value.filter { it.video.id == id && it.file != name }.forEach { files.delete(path(it), mustExist = false) }
        val nextSaved = listOf(YtSavedVideo(job.video, streams.height, bytes, name)) + savedFlow.value.filterNot { it.video.id == id }
        val nextSaving = savingFlow.value.filterNot { it.video.id == id }
        savedFlow.value = nextSaved
        // Commit .saves.json before dropping the job from savingFlow so waiters/restarts never observe an uncommitted index.
        store(nextSaved, nextSaving)
        savingFlow.value = nextSaving
    }


    private fun progress(
        id: String,
        have: Long,
        total: Long,
        /** Where the bar starts: 50 after the PC's own download. */
        start: Int,
    ) {
        if (total > 0) mark(id) { it.copy(percent = (start + have * (100 - start) / total).toInt().coerceIn(0, 99)) }
    }

    private fun mark(
        id: String,
        change: (YtSaving) -> YtSaving,
    ) = savingFlow.update { list -> list.map { if (it.video.id == id) change(it) else it } }

    /** Byte ranges into the part file, going on where it stopped. */
    private suspend fun download(
        stream: YtStream,
        target: Path,
        onBytes: (Long) -> Unit,
    ) {
        val tag = folder / "${target.name}.key"
        val old = if (files.exists(tag)) files.read(tag) { readUtf8() } else null
        if (old != stream.key) {
            files.delete(target, mustExist = false)
            files.write(tag) { writeUtf8(stream.key) }
        }
        var have = files.metadataOrNull(target)?.size ?: 0L
        var total = stream.bytes
        while (total == null || have < total) {
            val response =
                http.get(stream.url) {
                    stream.headers.forEach { (name, value) -> header(name, value) }
                    header("Range", "bytes=$have-${have + YT_SAVE_CHUNK - 1}")
                }
            val status = response.status.value
            if (status == 416) break
            if (status != 206 && status != 200) error("YouTube answered $status")
            val bytes = response.body<ByteArray>()
            if (status == 200) {
                files.delete(target, mustExist = false)
                have = 0L
                total = bytes.size.toLong()
            } else {
                response.headers["Content-Range"]?.substringAfter('/')?.trim()?.toLongOrNull()?.let { total = it }
            }
            if (bytes.isEmpty()) break
            files.appendingSink(target).buffer().use { it.write(bytes) }
            have += bytes.size
            onBytes(have)
        }
        if (total != null && have < total) error("the download stopped at $have of $total bytes")
    }

    /** YouTube's fragmented files name their length twice; the phone would add them up (as for saved songs). */
    private fun clearDurations(path: Path) {
        val size = files.metadataOrNull(path)?.size ?: return
        val handle = files.openReadWrite(path)
        try {
            val header = ByteArray(minOf(size, FRAGMENTED_MP4_HEADER_BYTES.toLong()).toInt())
            handle.read(0, header, 0, header.size)
            if (clearFragmentedMp4MovieDurations(header)) handle.write(0, header, 0, header.size)
        } finally {
            handle.close()
        }
    }

    private fun removeParts(id: String) {
        listOf(".$id.picture.mp4", ".$id.sound.m4a", ".$id.picture.mp4.key", ".$id.sound.m4a.key").forEach {
            files.delete(folder / it, mustExist = false)
        }
    }

    private fun store(
        savedList: List<YtSavedVideo> = savedFlow.value,
        queueList: List<YtSaving> = savingFlow.value,
    ) {
        val text =
            buildJsonObject {
                put(
                    "saved",
                    buildJsonArray {
                        savedList.forEach { entry ->
                            add(
                                buildJsonObject {
                                    put("video", entry.video.toJson())
                                    put("height", entry.height)
                                    put("bytes", entry.bytes)
                                    put("file", entry.file)
                                },
                            )
                        }
                    },
                )
                put(
                    "queue",
                    buildJsonArray {
                        queueList.forEach { job ->
                            add(
                                buildJsonObject {
                                    put("video", job.video.toJson())
                                    put("height", job.height)
                                    put("problem", job.problem)
                                },
                            )
                        }
                    },
                )
            }.toString()
        files.createDirectories(folder)
        val next = folder / ".saves.json.tmp"
        files.write(next) { writeUtf8(text) }
        files.atomicMove(next, index)
    }

    private fun load() {
        if (!files.exists(index)) return
        try {
            val root = Json.parseToJsonElement(files.read(index) { readUtf8() }).jsonObject
            savedFlow.value =
                root["saved"]?.jsonArray.orEmpty().map { it.jsonObject }.map {
                    YtSavedVideo(videoFromJson(it.getValue("video")), it.int("height"), it.long("bytes"), it.text("file").orEmpty())
                }.filter { files.exists(path(it)) }
            savingFlow.value =
                root["queue"]?.jsonArray.orEmpty().map { it.jsonObject }.map {
                    YtSaving(videoFromJson(it.getValue("video")), it.int("height"), problem = it.text("problem"))
                }
        } catch (_: Exception) {
            // a broken list must never stop the app: the files stay in the folder
        }
    }
}

private fun YtVideo.toJson(): JsonObject =
    buildJsonObject {
        put("id", id)
        put("title", title)
        put("thumbnail", thumbnail)
        put("channel", channelName)
        put("channelId", channelId)
        put("duration", durationSeconds)
    }

private fun videoFromJson(element: JsonElement): YtVideo {
    val it = element.jsonObject
    val seconds = it.text("duration")?.toLongOrNull()
    return YtVideo(
        id = it.text("id").orEmpty(),
        title = it.text("title").orEmpty(),
        thumbnail = it.text("thumbnail"),
        channelName = it.text("channel").orEmpty(),
        channelId = it.text("channelId"),
        durationText = seconds?.let(::durationText).orEmpty(),
        durationSeconds = seconds,
    )
}

private fun JsonObject.text(name: String): String? = get(name)?.jsonPrimitive?.let { if (it.toString() == "null") null else it.content }

private fun JsonObject.int(name: String): Int = text(name)?.toIntOrNull() ?: 0

private fun JsonObject.long(name: String): Long = text(name)?.toLongOrNull() ?: 0L

/** The phone's saver; null where the app cannot save videos. */
@Composable
expect fun rememberYtVideoSaver(): YtVideoSaver?
