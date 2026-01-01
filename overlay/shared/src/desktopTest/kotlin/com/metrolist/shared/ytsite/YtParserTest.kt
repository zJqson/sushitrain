package com.metrolist.shared.ytsite

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The parser against real (trimmed, signed-out) answers of the YouTube site, saved 2026-12-25. */
class YtParserTest {
    private fun fixture(name: String): JsonElement =
        Json.parseToJsonElement(
            checkNotNull(YtParserTest::class.java.getResource("/ytsite/$name.json")) { "missing fixture $name" }.readText(),
        )

    @Test
    fun searchListsVideos() {
        val page = YtParser.parsePage(fixture("search"))
        val first = page.videos.first()
        assertEquals("WbM7GP7QoEM", first.id)
        assertEquals("Are Rogue Waves Real?", first.title)
        assertEquals("Veritasium", first.channelName)
        assertEquals("16M views", first.viewsText)
        assertEquals("28:04", first.durationText)
        assertEquals(1684L, first.durationSeconds)
        assertNotNull(first.channelId)
        assertNotNull(first.thumbnail)
        assertNotNull(page.continuation)
        assertTrue(page.videos.size >= 2)
        val hero = page.channels.firstOrNull()
        assertNotNull(hero)
        assertEquals("UCHnyfMqiRRG1u-2MsSQLbXA", hero.id)
        assertEquals("Veritasium", hero.name)
        assertEquals("@veritasium", hero.handle)
        assertEquals("21.5M subscribers", hero.subscribersText)
        assertTrue(hero.verified)
    }

    @Test
    fun signedOutHomeIsEmpty() {
        assertTrue(YtParser.parsePage(fixture("home_signedout")).videos.isEmpty())
    }

    @Test
    fun watchPageHasTheDetails() {
        val info = YtParser.parseWatch(fixture("next"), "dQw4w9WgXcQ")
        assertTrue(info.title.startsWith("Rick Astley - Never Gonna Give You Up"))
        assertEquals("1,849,757,968 views", info.viewsText)
        assertEquals("17 years ago", info.dateText)
        assertEquals("19M", info.likeText)
        assertEquals("Rick Astley", info.channelName)
        assertEquals("@RickAstleyYT", info.channelHandle)
        assertEquals("UCuAXFkgsw1L7xaCfnd5JJOw", info.channelId)
        assertEquals("4.57M subscribers", info.subscriberText)
        assertTrue(info.channelVerified)
        assertTrue(info.description.startsWith("The official video for"))
        assertEquals("2.4M", info.commentCountText)
        assertNotNull(info.commentsToken)
        assertEquals("", info.likeStatus)
    }

    @Test
    fun watchPageListsTheNextVideos() {
        val info = YtParser.parseWatch(fixture("next"), "dQw4w9WgXcQ")
        val first = info.related.first()
        assertEquals("H4mHFWOxo4E", first.id)
        assertTrue(first.title.startsWith("80s Music HITS"))
        assertEquals("STEREO NOSTALGIA", first.channelName)
        assertEquals("30K views", first.viewsText)
        assertEquals("4d ago", first.ageText)
        assertEquals(6195L, first.durationSeconds)
        assertNotNull(first.thumbnail)
        assertTrue(info.related.none { it.id == "dQw4w9WgXcQ" })
        assertNotNull(info.relatedContinuation)
    }

    @Test
    fun channelPageHasHeaderAndVideos() {
        val root = fixture("channel_videos")
        val header = assertNotNull(YtParser.parseChannel(root))
        assertEquals("Veritasium", header.name)
        assertEquals("@veritasium", header.handle)
        assertEquals("21.5M subscribers", header.subscribersText)
        assertEquals("560 videos", header.videosText)
        assertTrue(header.description.startsWith("An element of truth"))
        assertNotNull(header.avatar)
        assertNotNull(header.banner)
        val page = YtParser.parsePage(root)
        assertEquals("A_5xGnBny0k", page.videos.first().id)
        assertEquals("10M views", page.videos.first().viewsText)
        assertEquals("2 weeks ago", page.videos.first().ageText)
        assertNotNull(page.continuation)
    }

    @Test
    fun commentsComeInThreadOrder() {
        val comments = YtParser.parseComments(fixture("comments"))
        assertTrue(comments.comments.size >= 3)
        assertEquals("@user1", comments.comments[0].author)
        assertEquals("Comment number 1\nsecond line", comments.comments[0].text)
        assertEquals("1K", comments.comments[0].likesText)
        assertEquals("10", comments.comments[0].replyCount)
        assertEquals("@user3", comments.comments[2].author)
        assertTrue(comments.comments[0].key.isNotEmpty())
        assertNotNull(comments.continuation)
    }

    @Test
    fun otherAnswersHaveNoChannelHeader() {
        assertNull(YtParser.parseChannel(fixture("search")))
    }

    @Test
    fun shortAgeLikeYouTube() {
        assertEquals("17y ago", shortAge("17 years ago"))
        assertEquals("3mo ago", shortAge("3 months ago"))
        assertEquals("1w ago", shortAge("1 week ago"))
        assertEquals("Streamed 4h ago", shortAge("Streamed 4 hours ago"))
        assertEquals("Oct 24, 2009", shortAge("Oct 24, 2009"))
        assertEquals("", shortAge(""))
    }

    @Test
    fun videoBecomesAVideoSong() {
        val song = YtVideo(id = "abc", title = "T", channelName = "C", channelId = "UCx", durationSeconds = 90).toSongItem()
        assertEquals("abc", song.id)
        assertEquals(90L, song.duration)
        assertEquals("https://i.ytimg.com/vi/abc/mqdefault.jpg", song.thumbnail)
        assertEquals("MUSIC_VIDEO_TYPE_UGC", song.musicVideoType)
    }

    @Test
    fun wideThumbnailsArePreferredOverFourByThree() {
        val mixed =
            Json.parseToJsonElement(
                """{"thumbnails":[
                    {"url":"https://i.ytimg.com/vi/abc12345678/mqdefault.jpg","width":320,"height":180},
                    {"url":"https://i.ytimg.com/vi/abc12345678/hqdefault.jpg","width":480,"height":360},
                    {"url":"https://i.ytimg.com/vi/abc12345678/sddefault.jpg","width":640,"height":480}
                ]}""",
            )
        assertEquals("https://i.ytimg.com/vi/abc12345678/mqdefault.jpg", YtParser.bestImage(mixed))

        val withHd =
            Json.parseToJsonElement(
                """{"thumbnails":[
                    {"url":"https://i.ytimg.com/vi/abc12345678/sddefault.jpg","width":640,"height":480},
                    {"url":"https://i.ytimg.com/vi/abc12345678/hq720.jpg?sqp=abc","width":1280,"height":720}
                ]}""",
            )
        assertEquals("https://i.ytimg.com/vi/abc12345678/hq720.jpg?sqp=abc", YtParser.bestImage(withHd))

        val onlySquare =
            Json.parseToJsonElement(
                """{"thumbnails":[
                    {"url":"https://yt3.ggpht.com/a=s88","width":88,"height":88},
                    {"url":"https://yt3.ggpht.com/a=s176","width":176,"height":176}
                ]}""",
            )
        assertEquals("https://yt3.ggpht.com/a=s176", YtParser.bestImage(onlySquare))

        assertEquals("https://i.ytimg.com/vi/abc/mqdefault.jpg", wideThumbnailUrl("abc", null))
        assertEquals("https://i.ytimg.com/vi/abc/mqdefault.jpg", wideThumbnailUrl("abc", "https://i.ytimg.com/vi/abc/hqdefault.jpg"))
        assertEquals("https://i.ytimg.com/vi/abc/mqdefault.jpg", wideThumbnailUrl("abc", "https://i.ytimg.com/vi/abc/sddefault.jpg?sqp=1"))
        assertEquals("https://i.ytimg.com/vi/abc/hq720.jpg?sqp=1", wideThumbnailUrl("abc", "https://i.ytimg.com/vi/abc/hq720.jpg?sqp=1"))
        assertEquals("https://i.ytimg.com/vi/abc/maxresdefault.jpg", preferHighResWideThumbnail("abc", null))
        assertEquals("https://i.ytimg.com/vi/abc/maxresdefault.jpg", preferHighResWideThumbnail("abc", "https://i.ytimg.com/vi/abc/hqdefault.jpg"))
        assertEquals("https://i.ytimg.com/vi/abc/hq720.jpg", preferHighResWideThumbnail("abc", "https://i.ytimg.com/vi/abc/hq720.jpg"))
    }
}
