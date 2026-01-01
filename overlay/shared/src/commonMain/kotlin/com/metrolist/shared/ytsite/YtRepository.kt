package com.metrolist.shared.ytsite

import com.metrolist.innertubex.InnerTube
import com.metrolist.innertubex.models.YouTubeClient
import com.metrolist.shared.auth.hasSupportedYouTubeAuthCookie
import com.metrolist.shared.network.createHttpClient
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.state.GlobalInnerTube
import io.ktor.client.request.get
import io.ktor.client.request.parameter
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.isSuccess
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

/**
 * The normal YouTube site (not YouTube Music) through the app's own InnerTube client, with the WEB profile: it talks to
 * www.youtube.com with the account cookie when there is one, so the home feed and suggestions are the account's.
 */
open class YtRepository(
    private val innerTube: () -> InnerTube = { GlobalInnerTube.instance },
    private val loggedIn: () -> Boolean = { hasSupportedYouTubeAuthCookie(Settings.shared.innerTubeCookie) },
    private val inbox: YtInbox = YtInbox(),
) {
    open fun isLoggedIn(): Boolean = loggedIn()

    private val suggestClient by lazy { createHttpClient() }

    /** The home feed. Signed out, YouTube sends an empty page: the screen then offers search and sign-in. */
    open suspend fun home(continuation: String? = null): YtPage = browsePage(browseId = "FEwhat_to_watch", continuation = continuation)

    open suspend fun subscriptions(continuation: String? = null): YtPage = browsePage(browseId = "FEsubscriptions", continuation = continuation)

    open suspend fun history(continuation: String? = null): YtPage = browsePage(browseId = "FEhistory", continuation = continuation)

    /** The "Liked videos" playlist of the account. */
    open suspend fun liked(continuation: String? = null): YtPage = browsePage(browseId = "VLLL", continuation = continuation)

    /** The channel's "Videos" tab; the first page also carries the channel header. */
    open suspend fun channelVideos(
        channelId: String,
        continuation: String? = null,
    ): YtPage = browsePage(browseId = channelId, params = VIDEOS_TAB, continuation = continuation)

    open suspend fun comments(continuation: String): YtComments =
        ask({ it.next(YouTubeClient.WEB, continuation = continuation) }, YtParser::parseComments)

    /** Dislike / remove it (the same call removes a like). */
    open suspend fun setDisliked(
        videoId: String,
        dislike: Boolean,
    ) {
        withContext(Dispatchers.Default) {
            if (dislike) innerTube().dislikeVideo(YouTubeClient.WEB, videoId) else innerTube().unlikeVideo(YouTubeClient.WEB, videoId)
        }
    }

    /** What the app learned about the account when it signed in (no request). */
    open fun account(): YtAccount =
        YtAccount(Settings.shared.accountName, Settings.shared.accountChannelHandle, Settings.shared.accountThumbnail.ifEmpty { null })

    /** The account's own channel ("Your videos", "View channel"). */
    open suspend fun ownChannelId(): String? = ask({ it.accountMenu(YouTubeClient.WEB) }, YtParser::parseOwnChannelId)

    /** Every subscribed channel (the strip above Subscriptions and its "All" page). */
    open suspend fun subscribedChannels(): List<YtChannelTile> {
        val channels = ArrayList<YtChannelTile>()
        var token: String? = null
        for (page in 0 until CHANNEL_PAGES) {
            val (more, next) =
                ask(
                    {
                        val continuation = token
                        if (continuation == null) {
                            it.browse(YouTubeClient.WEB, browseId = "FEchannels", setLogin = loggedIn())
                        } else {
                            it.browse(YouTubeClient.WEB, continuation = continuation, setLogin = loggedIn())
                        }
                    },
                    YtParser::parseChannels,
                )
            channels += more
            token = next
            if (token == null || more.isEmpty()) break
        }
        return channels.distinctBy { it.id }
    }

    /** The account's playlists (without "Liked videos" and "Watch later", which the screen adds itself). */
    open suspend fun playlists(): List<YtPlaylist> =
        ask({ it.browse(YouTubeClient.WEB, browseId = "FEplaylist_aggregation", setLogin = loggedIn()) }, YtParser::parsePlaylists)

    open suspend fun playlist(
        id: String,
        continuation: String? = null,
    ): YtPage = browsePage(browseId = "VL$id", continuation = continuation)

    /** How many new notifications there are (the number on the bell). */
    open suspend fun unseenNotifications(): Int =
        withContext(Dispatchers.Default) { YtParser.parseUnseenCount(Json.parseToJsonElement(inbox.fetchUnseen(innerTube()))) }

    /** A new private playlist. */
    open suspend fun createPlaylist(name: String) {
        withContext(Dispatchers.Default) { innerTube().createPlaylist(YouTubeClient.WEB, name) }
    }

    /** Incognito: what is watched is not put in the account's watch history. */
    open fun isIncognito(): Boolean = Settings.shared.pauseListenHistory

    open fun setIncognito(on: Boolean) {
        Settings.shared.pauseListenHistory = on
    }

    open suspend fun notifications(): List<YtNotification> =
        withContext(Dispatchers.Default) { YtParser.parseNotifications(Json.parseToJsonElement(inbox.fetch(innerTube()))) }

    open suspend fun search(
        query: String,
        continuation: String? = null,
        sort: YtSort = YtSort.RELEVANCE,
        filters: YtFilters = YtFilters(),
    ): YtPage =
        ask(
            {
                if (continuation == null) {
                    it.search(YouTubeClient.WEB, query = query, params = searchParams(sort, filters))
                } else {
                    it.search(YouTubeClient.WEB, continuation = continuation)
                }
            },
            YtParser::parsePage,
        )

    /** YouTube's own search suggestions while typing (the public suggestion service of its search box). */
    open suspend fun suggestions(query: String): List<String> =
        withContext(Dispatchers.Default) {
            val answer =
                suggestClient
                    .get("https://suggestqueries.google.com/complete/search") {
                        parameter("client", "firefox")
                        parameter("ds", "yt")
                        parameter("oe", "utf-8")
                        parameter("q", query)
                    }.bodyAsText()
            YtParser.parseSuggestions(Json.parseToJsonElement(answer))
        }

    /** Puts a video into one of the account's playlists ("WL" = Watch later). */
    open suspend fun addToPlaylist(
        playlistId: String,
        videoId: String,
    ) {
        withContext(Dispatchers.Default) {
            val response = innerTube().addToPlaylist(YouTubeClient.WEB, playlistId, videoId)
            check(response.status.isSuccess()) { "YouTube answered ${response.status.value}" }
        }
    }

    /** The channel's "Shorts" tab (they come back in [YtPage.shorts]). */
    open suspend fun channelShorts(channelId: String): YtPage = browsePage(browseId = channelId, params = SHORTS_TAB)

    /** The channel's "Playlists" tab. */
    open suspend fun channelPlaylists(channelId: String): List<YtPlaylist> =
        ask({ it.browse(YouTubeClient.WEB, browseId = channelId, params = PLAYLISTS_TAB, setLogin = loggedIn()) }, YtParser::parsePlaylists)

    open suspend fun watch(videoId: String): YtWatchInfo =
        ask({ it.next(YouTubeClient.WEB, videoId = videoId) }) { YtParser.parseWatch(it, videoId) }

    /** More "up next" videos (the token comes from the watch page). */
    open suspend fun moreRelated(continuation: String): YtPage =
        ask({ it.next(YouTubeClient.WEB, continuation = continuation) }, YtParser::parsePage)

    /** Subscribe / unsubscribe the signed-in account (only ever called from a tap on the button). */
    open suspend fun setSubscribed(
        channelId: String,
        subscribe: Boolean,
    ) {
        withContext(Dispatchers.Default) {
            if (subscribe) innerTube().subscribeChannel(YouTubeClient.WEB, channelId) else innerTube().unsubscribeChannel(YouTubeClient.WEB, channelId)
        }
    }

    /** Like / remove the like of a video for the signed-in account. */
    open suspend fun setLiked(
        videoId: String,
        like: Boolean,
    ) {
        withContext(Dispatchers.Default) {
            if (like) innerTube().likeVideo(YouTubeClient.WEB, videoId) else innerTube().unlikeVideo(YouTubeClient.WEB, videoId)
        }
    }

    private suspend fun browsePage(
        browseId: String,
        params: String? = null,
        continuation: String? = null,
    ): YtPage =
        ask(
            {
                if (continuation == null) {
                    it.browse(YouTubeClient.WEB, browseId = browseId, params = params, setLogin = loggedIn())
                } else {
                    it.browse(YouTubeClient.WEB, continuation = continuation, setLogin = loggedIn())
                }
            },
        ) { answer ->
            YtParser.parsePage(answer).copy(
                channel = YtParser.parseChannel(answer),
                chips = YtParser.parseChips(answer),
                countText = YtParser.parseVideoCount(answer),
            )
        }

    /** One request; the (large) JSON answer is read off the main thread. */
    private suspend fun <T> ask(
        request: suspend (InnerTube) -> HttpResponse,
        read: (JsonElement) -> T,
    ): T =
        withContext(Dispatchers.Default) {
            val response = request(innerTube())
            check(response.status.isSuccess()) { "YouTube answered ${response.status.value}" }
            read(Json.parseToJsonElement(response.bodyAsText()))
        }

    private companion object {
        const val VIDEOS_TAB = "EgZ2aWRlb3PyBgQKAjoA"
        const val SHORTS_TAB = "EgZzaG9ydHPyBgUKA5oBAA%3D%3D"
        const val PLAYLISTS_TAB = "EglwbGF5bGlzdHPyBgQKAkIA"
        const val CHANNEL_PAGES = 6
    }
}

/** "Prioritize" in the search filters (YouTube's own sort codes). */
enum class YtSort(
    val label: String,
    val code: Int,
) {
    RELEVANCE("Relevance", 0),
    UPLOAD_DATE("Upload date", 2),
    VIEWS("View count", 3),
}

enum class YtUploaded(
    val label: String,
    val code: Int,
) {
    ANYTIME("Anytime", 0),
    HOUR("Last hour", 1),
    TODAY("Today", 2),
    WEEK("This week", 3),
    MONTH("This month", 4),
    YEAR("This year", 5),
}

enum class YtDuration(
    val label: String,
    val code: Int,
) {
    ANY("Any", 0),
    SHORT("Under 4 minutes", 1),
    MEDIUM("4 - 20 minutes", 3),
    LONG("Over 20 minutes", 2),
}

/** The feature chips (their field numbers in YouTube's filter message). */
enum class YtFeature(
    val label: String,
    val field: Int,
) {
    HD("HD", 4),
    SUBTITLES("Subtitles/CC", 5),
    LIVE("Live", 8),
    FOUR_K("4K", 14),
}

/** The result page's "Search filters" (videos only: the list shows videos). */
data class YtFilters(
    val uploaded: YtUploaded = YtUploaded.ANYTIME,
    val duration: YtDuration = YtDuration.ANY,
    val features: Set<YtFeature> = emptySet(),
)

/** YouTube's search "params": a small protobuf message (the sort, then the filters) in base64. */
@OptIn(ExperimentalEncodingApi::class)
internal fun searchParams(
    sort: YtSort,
    filters: YtFilters,
): String {
    fun varint(
        out: MutableList<Byte>,
        value: Int,
    ) {
        var left = value
        while (left >= 0x80) {
            out.add((left and 0x7F or 0x80).toByte())
            left = left ushr 7
        }
        out.add(left.toByte())
    }

    fun field(
        out: MutableList<Byte>,
        number: Int,
        value: Int,
    ) {
        varint(out, number shl 3)
        varint(out, value)
    }
    val inner = mutableListOf<Byte>()
    if (filters.uploaded.code > 0) field(inner, 1, filters.uploaded.code)
    field(inner, 2, 1) // videos
    if (filters.duration.code > 0) field(inner, 3, filters.duration.code)
    filters.features.sortedBy { it.field }.forEach { field(inner, it.field, 1) }
    val out = mutableListOf<Byte>()
    if (sort.code > 0) field(out, 1, sort.code)
    varint(out, (2 shl 3) or 2)
    varint(out, inner.size)
    out.addAll(inner)
    return Base64.encode(out.toByteArray())
}
