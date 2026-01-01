package com.metrolist.shared.ytsite

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class YtThumbsTest {
    @Test
    fun parseMapAndRewriteMatchingYouTubeUrlsOnly() {
        YtThumbOverride.clear()
        val parsed = assertNotNull(parseThumbsMap("""{"rev":"abc123","thumbs":{"aaaaaaaaaaa":"/t/aaaaaaaaaaa.jpg?v=c-123","bad":"../x"}}"""))
        assertEquals("abc123", parsed.first)
        assertEquals(mapOf("aaaaaaaaaaa" to "/t/aaaaaaaaaaa.jpg?v=c-123"), parsed.second)

        val vBefore = YtThumbOverride.version
        YtThumbOverride.setAll("https://win11.tail088214.ts.net:7443", parsed.second)
        assertTrue(YtThumbOverride.version > vBefore)
        assertTrue(YtThumbOverride.hasOverride("aaaaaaaaaaa"))
        assertFalse(YtThumbOverride.hasOverride("bbbbbbbbbbb"))

        val swapped = YtThumbOverride.resolveUrl("https://i.ytimg.com/vi/aaaaaaaaaaa/hqdefault.jpg?sqp=1")
        assertEquals("https://win11.tail088214.ts.net:7443/t/aaaaaaaaaaa.jpg?v=c-123", swapped)
        val untouched = YtThumbOverride.resolveUrl("https://i.ytimg.com/vi/bbbbbbbbbbb/hqdefault.jpg")
        assertEquals("https://i.ytimg.com/vi/bbbbbbbbbbb/hqdefault.jpg", untouched)
        val avatar = YtThumbOverride.resolveUrl("https://lh3.googleusercontent.com/abc=s256")
        assertEquals("https://lh3.googleusercontent.com/abc=s256", avatar)

        // Removing single override restores original YouTube URL immediately
        YtThumbOverride.setOne(null, "aaaaaaaaaaa", null)
        assertEquals("https://i.ytimg.com/vi/aaaaaaaaaaa/mqdefault.jpg", YtThumbOverride.resolveUrl("https://i.ytimg.com/vi/aaaaaaaaaaa/mqdefault.jpg"))
        assertEquals("https://i.ytimg.com/vi/aaaaaaaaaaa/mqdefault.jpg", YtThumbOverride.resolve("aaaaaaaaaaa", "https://i.ytimg.com/vi/aaaaaaaaaaa/mqdefault.jpg"))
        YtThumbOverride.clear()
    }

    @Test
    fun parseThumbInfoAndMyPicSpecThumbDefaults() {
        val info = assertNotNull(parseThumbInfo("""{"active":true,"mode":"custom","auto":true,"has_custom":true,"custom_name":"cover.png","url":"/t/aaaaaaaaaaa.jpg?v=c-1","stamp":"c-1"}"""))
        assertTrue(info.active)
        assertTrue(info.hasCustom)
        assertEquals("cover.png", info.customName)

        val spec = assertNotNull(parseMyPicSpec("""{"id":"aaaaaaaaaaa","file":"x.mp4","kind":"video","thumb_auto":false}"""))
        assertFalse(spec.thumbAuto)
        val specDef = assertNotNull(parseMyPicSpec("""{"id":"aaaaaaaaaaa","file":"x.png","kind":"image"}"""))
        assertTrue(specDef.thumbAuto)
    }
}
