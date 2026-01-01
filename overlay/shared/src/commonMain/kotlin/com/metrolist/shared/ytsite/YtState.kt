package com.metrolist.shared.ytsite

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.metrolist.shared.model.ArtistTiny
import com.metrolist.shared.model.SongItem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** What a list of videos shows. */
sealed interface YtSource {
    data object Home : YtSource

    data object Subscriptions : YtSource

    data object History : YtSource

    data object Liked : YtSource

    data class Search(
        val query: String,
        val sort: YtSort = YtSort.RELEVANCE,
        val filters: YtFilters = YtFilters(),
    ) : YtSource

    /** The home feed narrowed by one of its topic chips. */
    data class Chip(
        val label: String,
        val token: String,
    ) : YtSource

    data class Playlist(
        val id: String,
        val title: String,
    ) : YtSource

    data class Channel(
        val id: String,
        val name: String,
    ) : YtSource
}

/** One scrolling list of videos (home, subscriptions, a search, a channel). Lives as long as the app screen. */
@Stable
class YtFeed(
    private val scope: CoroutineScope,
    private val repository: YtRepository,
    initial: YtSource,
) {
    var source by mutableStateOf(initial)
        private set
    var videos by mutableStateOf<List<YtVideo>>(emptyList())
        private set
    var loading by mutableStateOf(false)
        private set
    var loadingMore by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    var loadedOnce by mutableStateOf(false)
        private set
    var channel by mutableStateOf<YtChannelInfo?>(null)
        private set
    /** The home feed's topic chips; they stay while a chip's list is shown. */
    var chips by mutableStateOf<List<YtFilterChip>>(emptyList())
        private set
    var shorts by mutableStateOf<List<YtVideo>>(emptyList())
        private set
    var channels by mutableStateOf<List<YtChannelResult>>(emptyList())
        private set
    var countText by mutableStateOf("")
        private set
    private var continuation: String? = null
    private var job: Job? = null
    private var generation = 0

    val canLoadMore: Boolean
        get() = continuation != null

    fun show(next: YtSource) {
        if (next == source && loadedOnce && error == null) return
        source = next
        videos = emptyList()
        shorts = emptyList()
        channels = emptyList()
        channel = null
        continuation = null
        countText = ""
        refresh()
    }

    fun refresh() {
        job?.cancel()
        val request = ++generation
        loading = true
        error = null
        job =
            scope.launch {
                try {
                    val page = fetch(source, null)
                    if (request != generation) return@launch
                    videos = page.videos
                    page.channel?.let { channel = it }
                    if (page.chips.isNotEmpty()) chips = page.chips
                    shorts = page.shorts
                    channels = page.channels
                    countText = page.countText
                    continuation = page.continuation
                    loadedOnce = true
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: Throwable) {
                    if (request == generation) error = plainError(failure.message)
                } finally {
                    if (request == generation) loading = false
                }
            }
    }

    fun loadMore() {
        val token = continuation ?: return
        if (loading || loadingMore) return
        val request = generation
        loadingMore = true
        scope.launch {
            try {
                val page = fetch(source, token)
                if (request != generation) return@launch
                val known = videos.mapTo(HashSet()) { it.id }
                videos = videos + page.videos.filter { it.id !in known }
                shorts = (shorts + page.shorts).distinctBy { it.id }
                continuation = page.continuation.takeIf { it != token && page.videos.isNotEmpty() }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Throwable) {
                // the list stays as it is; scrolling again tries again
            } finally {
                loadingMore = false
            }
        }
    }

    private suspend fun fetch(
        from: YtSource,
        token: String?,
    ): YtPage =
        when (from) {
            YtSource.Home -> repository.home(token)
            YtSource.Subscriptions -> repository.subscriptions(token)
            YtSource.History -> repository.history(token)
            YtSource.Liked -> repository.liked(token)
            is YtSource.Search -> repository.search(from.query, token, from.sort, from.filters)
            is YtSource.Chip -> repository.home(token ?: from.token)
            is YtSource.Playlist -> repository.playlist(from.id, token)
            is YtSource.Channel -> repository.channelVideos(from.id, token)
        }
}

/** One thing fetched when first needed, and again on request: the channel strip, playlists, notifications. */
@Stable
class YtLoad<T>(
    private val scope: CoroutineScope,
    private val fetch: suspend () -> T,
) {
    var value by mutableStateOf<T?>(null)
        private set
    var loading by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    private var job: Job? = null
    private var generation = 0

    /** A value the app already knows (the badge is 0 once the list was opened). */
    fun put(next: T) {
        job?.cancel()
        generation += 1
        loading = false
        error = null
        value = next
    }

    fun ensure() {
        if (value == null && !loading && error == null) refresh()
    }

    fun refresh() {
        job?.cancel()
        val request = ++generation
        loading = true
        error = null
        job =
            scope.launch {
                try {
                    val loaded = fetch()
                    if (request == generation) value = loaded
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: Throwable) {
                    if (request == generation) error = plainError(failure.message)
                } finally {
                    if (request == generation) loading = false
                }
            }
    }

    /** Signed in or out: what was loaded belongs to someone else now. */
    fun clear() {
        job?.cancel()
        generation += 1
        value = null
        error = null
        loading = false
    }
}

/**
 * What the YouTube screens know about videos they have shown, so that the watch page has a title and channel at once and can
 * tell a video that it queued from a music track that happens to be playing.
 */
@Stable
private val NO_CONNECTION = listOf("offline", "NSURLErrorDomain", "UnknownHost", "Unable to resolve", "ConnectException", "timed out")

/** A failure in plain words: never an exception dump on screen (the iPhone's offline error filled the whole page). */
internal fun plainError(message: String?): String =
    when {
        message.isNullOrBlank() -> "Could not load. Try again."
        NO_CONNECTION.any { message.contains(it, ignoreCase = true) } ->
            "No connection to YouTube. Saved videos still play in You > Downloads."
        message.length > 120 || '\n' in message -> "Could not load. Try again."
        else -> message
    }

class YtSession {
    private val known = mutableStateMapOf<String, YtVideo>()
    var audioOnly by mutableStateOf(false)

    fun remember(videos: List<YtVideo>) {
        for (video in videos) known[video.id] = video
    }

    fun find(id: String): YtVideo? = known[id]

    fun knows(id: String): Boolean = id in known
}

private val FOUR_BY_THREE_THUMB =
    Regex("""^https?://i\.ytimg\.com/vi(?:_webp)?/([^/?#]+)/(?:hqdefault|sddefault|default)\.(?:jpg|webp)(?:\?.*)?$""", RegexOption.IGNORE_CASE)

private val UPGRADEABLE_YT_THUMB =
    Regex("""^https?://i\.ytimg\.com/vi(?:_webp)?/([^/?#]+)/(?:hqdefault|sddefault|default|mqdefault)\.(?:jpg|webp)(?:\?.*)?$""", RegexOption.IGNORE_CASE)

/** Prefer a 16:9 YouTube thumbnail (mqdefault.jpg always exists without baked 4:3 black bars). */
internal fun wideThumbnailUrl(
    videoId: String,
    thumbnail: String?,
): String {
    if (thumbnail.isNullOrBlank()) return "https://i.ytimg.com/vi/$videoId/mqdefault.jpg"
    val match = FOUR_BY_THREE_THUMB.matchEntire(thumbnail) ?: return thumbnail
    return "https://i.ytimg.com/vi/${match.groupValues[1]}/mqdefault.jpg"
}

/** For the player placeholder: keep existing high-res 16:9 URLs, upgrade null, 4:3, or mqdefault thumbnails to maxresdefault.jpg (caller falls back to mqdefault.jpg on 404). */
internal fun preferHighResWideThumbnail(
    videoId: String,
    thumbnail: String?,
): String {
    if (thumbnail.isNullOrBlank()) return "https://i.ytimg.com/vi/$videoId/maxresdefault.jpg"
    val match = UPGRADEABLE_YT_THUMB.matchEntire(thumbnail) ?: return thumbnail
    return "https://i.ytimg.com/vi/${match.groupValues[1]}/maxresdefault.jpg"
}

/** A YouTube video as the app's player understands it: a song whose type says "this is a video". */
fun YtVideo.toSongItem(): SongItem =
    SongItem(
        id = id,
        title = title,
        thumbnail = wideThumbnailUrl(id, thumbnail),
        artists = listOf(ArtistTiny(id = channelId, name = channelName.ifEmpty { "YouTube" })),
        album = null,
        duration = durationSeconds,
        musicVideoType = if (isLive) "MUSIC_VIDEO_TYPE_LIVE" else "MUSIC_VIDEO_TYPE_UGC",
    )
