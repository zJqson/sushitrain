package com.metrolist.shared.ytsite

import com.metrolist.innertubex.InnerTube
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.content.TextContent
import io.ktor.http.HttpHeaders
import io.ktor.http.headersOf
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The readers of the You tab, the chips and notifications, against the shapes the site answers with. */
class YtExtraTest {
    private fun json(text: String) = Json.parseToJsonElement(text)

    @Test
    fun chipsOfBothKinds() {
        val chips =
            YtParser.parseChips(
                json(
                    """{"a":{"chipBarViewModel":{"chips":[
                    {"chipViewModel":{"text":"All","selected":true}},
                    {"chipViewModel":{"text":"Music","selected":false,"tapCommand":{"innertubeCommand":{"continuationCommand":{"token":"T1"}}}}}]}},
                    "b":{"feedFilterChipBarRenderer":{"contents":[
                    {"chipCloudChipRenderer":{"text":{"simpleText":"Live"},"navigationEndpoint":{"continuationCommand":{"token":"T2"}},"isSelected":false}},
                    {"chipCloudChipRenderer":{"text":{"runs":[{"text":"Music"}]}}}]}}}""",
                ),
            )
        assertEquals(listOf("All", "Music", "Live"), chips.map { it.label })
        assertTrue(chips.first().selected)
        assertNull(chips.first().token)
        assertEquals("T1", chips[1].token)
        assertEquals("T2", chips[2].token)
    }

    @Test
    fun subscribedChannelsAndMore() {
        val (channels, more) =
            YtParser.parseChannels(
                json(
                    """{"items":[{"channelRenderer":{"channelId":"UC1","title":{"simpleText":"Veritasium"},
                    "thumbnail":{"thumbnails":[{"url":"//yt3.ggpht.com/a=s88","width":88},{"url":"//yt3.ggpht.com/a=s176","width":176}]}}},
                    {"continuationItemRenderer":{"continuationEndpoint":{"continuationCommand":{"token":"MORE"}}}}]}""",
                ),
            )
        assertEquals(listOf("UC1"), channels.map { it.id })
        assertEquals("Veritasium", channels.single().name)
        assertEquals("https://yt3.ggpht.com/a=s176", channels.single().avatar)
        assertEquals("MORE", more)
    }

    @Test
    fun playlistTiles() {
        val playlists =
            YtParser.parsePlaylists(
                json(
                    """{"a":[{"lockupViewModel":{"contentId":"PLx","contentType":"LOCKUP_CONTENT_TYPE_PLAYLIST",
                    "contentImage":{"collectionThumbnailViewModel":{"primaryThumbnail":{"thumbnailViewModel":{
                    "image":{"sources":[{"url":"https://i.ytimg.com/vi/x/hqdefault.jpg","width":480}]},
                    "overlays":[{"thumbnailOverlayBadgeViewModel":{"thumbnailBadges":[{"thumbnailBadgeViewModel":{"text":"15 videos"}}]}}]}}}},
                    "metadata":{"lockupMetadataViewModel":{"title":{"content":"Business"},"metadata":{"contentMetadataViewModel":{"metadataRows":[
                    {"metadataParts":[{"text":{"content":"Private"}},{"text":{"content":"Playlist"}}]}]}}}}}},
                    {"lockupViewModel":{"contentId":"v1","contentType":"LOCKUP_CONTENT_TYPE_VIDEO"}},
                    {"gridPlaylistRenderer":{"playlistId":"PLy","title":{"simpleText":"Old kind"},"videoCountShortText":{"simpleText":"3"}}}]}""",
                ),
            )
        assertEquals(listOf("PLx", "PLy"), playlists.map { it.id })
        assertEquals("Business", playlists[0].title)
        assertEquals("15 videos", playlists[0].countText)
        assertEquals("Private · Playlist", playlists[0].detail)
        assertNotNull(playlists[0].thumbnail)
        assertEquals("3", playlists[1].countText)
    }

    private val notificationMenu =
        """{"actions":[{"openPopupAction":{"popup":{"multiPageMenuRenderer":{"sections":[{"multiPageMenuNotificationSectionRenderer":{"items":[
        {"notificationRenderer":{"shortMessage":{"simpleText":"Lofi Girl uploaded: Rain 🌧 3 hours"},"sentTimeText":{"simpleText":"2 hours ago"},
        "videoThumbnail":{"thumbnails":[{"url":"https://i.ytimg.com/vi/abc/hq.jpg","width":360}]},"thumbnail":{"thumbnails":[{"url":"https://yt3.ggpht.com/c","width":88}]},
        "navigationEndpoint":{"watchEndpoint":{"videoId":"abc"}},"read":false}},
        {"notificationRenderer":{"shortMessage":{"simpleText":"A short"},"navigationEndpoint":{"reelWatchEndpoint":{"videoId":"s1"}}}},
        {"notificationRenderer":{"shortMessage":{"simpleText":"Someone posted: hello"},"read":true}}]}}]}}}}]}"""

    @Test
    fun notificationsWithoutShorts() {
        val list = YtParser.parseNotifications(json(notificationMenu))
        assertEquals(listOf("abc", null), list.map { it.videoId })
        assertTrue(list[0].unread)
        assertEquals("2 hours ago", list[0].ageText)
        assertNotNull(list[0].thumbnail)
        assertEquals(false, list[1].unread)
    }

    @Test
    fun ownChannelFromTheAccountMenu() {
        val id =
            YtParser.parseOwnChannelId(
                json("""{"a":[{"browseEndpoint":{"browseId":"FEwhat"}},{"compactLinkRenderer":{"navigationEndpoint":{"browseEndpoint":{"browseId":"UCme"}}}}]}"""),
            )
        assertEquals("UCme", id)
    }

    @Test
    fun shortsAreKeptApartAndCountsRead() {
        val page =
            YtParser.parsePage(
                json(
                    """{"a":[{"richItemRenderer":{"content":{"shortsLockupViewModel":{
                    "onTap":{"innertubeCommand":{"reelWatchEndpoint":{"videoId":"short000001"}}},
                    "overlayMetadata":{"primaryText":{"content":"A short"},"secondaryText":{"content":"1.2M views"}}}}}},
                    {"reelShelfRenderer":{"items":[{"reelItemRenderer":{"videoId":"short000002","headline":{"simpleText":"Old kind"}}},
                    {"continuationItemRenderer":{"continuationEndpoint":{"continuationCommand":{"token":"SHELF"}}}}]}},
                    {"continuationItemRenderer":{"continuationEndpoint":{"continuationCommand":{"token":"FEED"}}}}]}""",
                ),
            )
        assertEquals(emptyList(), page.videos)
        assertEquals(listOf("short000001", "short000002"), page.shorts.map { it.id })
        assertEquals("1.2M views", page.shorts.first().viewsText)
        assertEquals("FEED", page.continuation, "the shelf's own token is not the feed's")
        assertEquals("5,000 videos", YtParser.parseVideoCount(json("""{"h":{"metadata":[{"text":{"content":"Private"}},{"text":{"content":"5,000 videos"}}]}}""")))
        assertEquals("15 videos", YtParser.parseVideoCount(json("""{"playlistHeaderRenderer":{"numVideosText":{"runs":[{"text":"15"},{"text":" videos"}]}}}""")))
        assertEquals(12, YtParser.parseUnseenCount(json("""{"actions":[{"updateNotificationsUnreadCountAction":{"unreadCount":12}}]}""")))
        assertEquals(0, YtParser.parseUnseenCount(json("""{"responseContext":{}}""")))
    }

    @Test
    fun bigViewCountsAreShortLikeThePhone() {
        assertEquals("1.8B views", compactViews("1,849,757,968 views"))
        assertEquals("19M views", compactViews("19,000,123 views"))
        assertEquals("4.5K watching", compactViews("4,512 watching"))
        assertEquals("999 views", compactViews("999 views"))
        assertEquals("33M views", compactViews("33M views"))
        assertEquals("", compactViews(""))
    }

    @Test
    fun sha1MatchesTheStandard() {
        assertEquals("a9993e364706816aba3e25717850c26c9cd0d89d", sha1Hex("abc"))
        assertEquals("da39a3ee5e6b4b0d3255bfef95601890afd80709", sha1Hex(""))
        assertEquals("84983e441c3bd26ebaae4aa1f95129e5e54670f1", sha1Hex("abcdbcdecdefdefgefghfghighijhijkijkljklmklmnlmnomnopnopq"))
        assertEquals(40, sha1Hex("x".repeat(200)).length)
    }

    @Test
    fun theInboxIsAskedWithTheAccountsSignature() =
        runBlocking {
            var seen: HttpRequestData? = null
            val engine =
                MockEngine { request ->
                    seen = request
                    respond(notificationMenu, headers = headersOf(HttpHeaders.ContentType, "application/json"))
                }
            val tube = InnerTube(HttpClient(engine))
            tube.cookie = "SID=1; SAPISID=abc123; HSID=2"
            val answer = YtInbox { HttpClient(engine) }.fetch(tube)
            assertEquals(2, YtParser.parseNotifications(json(answer)).size)
            val request = checkNotNull(seen)
            assertEquals("www.youtube.com", request.url.host)
            assertTrue(request.url.encodedPath.endsWith("notification/get_notification_menu"))
            assertTrue(request.headers[HttpHeaders.Authorization].orEmpty().matches(Regex("""SAPISIDHASH \d+_[0-9a-f]{40}""")))
            assertTrue(request.headers[HttpHeaders.Cookie].orEmpty().contains("SAPISID=abc123"))
            assertTrue((request.body as TextContent).text.contains("NOTIFICATIONS_MENU_REQUEST_TYPE_INBOX"))
        }
}
