package com.metrolist.shared.ytsite

import com.metrolist.innertubex.InnerTube
import com.metrolist.innertubex.models.YouTubeClient
import com.metrolist.shared.auth.hasSupportedYouTubeAuthCookie
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.state.GlobalInnerTube
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.isSuccess
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement

/**
 * The normal YouTube site (not YouTube Music) through the app's own InnerTube client, with the WEB profile: it talks to
 * www.youtube.com with the account cookie when there is one, so the home feed and suggestions are the account's.
 */
open class YtRepository(
    private val innerTube: () -> InnerTube = { GlobalInnerTube.instance },
    private val loggedIn: () -> Boolean = { hasSupportedYouTubeAuthCookie(Settings.shared.innerTubeCookie) },
) {
    open fun isLoggedIn(): Boolean = loggedIn()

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

    open suspend fun search(
        query: String,
        continuation: String? = null,
    ): YtPage =
        ask(
            {
                if (continuation == null) {
                    it.search(YouTubeClient.WEB, query = query, params = VIDEOS_ONLY)
                } else {
                    it.search(YouTubeClient.WEB, continuation = continuation)
                }
            },
            YtParser::parsePage,
        )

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
        ) { answer -> YtParser.parsePage(answer).copy(channel = YtParser.parseChannel(answer)) }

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
        const val VIDEOS_ONLY = "EgIQAQ=="
        const val VIDEOS_TAB = "EgZ2aWRlb3PyBgQKAjoA"
    }
}
