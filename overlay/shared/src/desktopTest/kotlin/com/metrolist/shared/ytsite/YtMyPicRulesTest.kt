package com.metrolist.shared.ytsite

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class YtMyPicRulesTest {
    @Test
    fun allSevenSpotsPlaceCorrectlyWithinFrame() {
        assertEquals(7, YtMyPicRules.PLACES.size)
        val full = YtMyPicRules.place("full", 0.35f, 1280, 720, 16f / 9f)
        assertEquals(YtMyPicRules.RectFrac(0f, 0f, 1f, 1f), full)
        assertTrue(YtMyPicRules.hasBars("full"))
        assertFalse(YtMyPicRules.isFill("full"))

        val fill = YtMyPicRules.place("fill", 0.35f, 1280, 720, 16f / 9f)
        assertEquals(YtMyPicRules.RectFrac(0f, 0f, 1f, 1f), fill)
        assertTrue(YtMyPicRules.isFill("fill"))
        assertFalse(YtMyPicRules.hasBars("fill"))

        for (spot in listOf("top-left", "top-right", "bottom-left", "bottom-right", "middle")) {
            val r = YtMyPicRules.place(spot, 0.35f, 1600, 900, 16f / 9f)
            assertTrue(r.x >= 0f && r.y >= 0f, spot)
            assertTrue(r.x + r.w <= 1.001f && r.y + r.h <= 1.001f, spot)
            assertTrue(abs(r.w - 0.35f) < 0.001f, spot)
            assertTrue(abs(r.h - 0.35f) < 0.001f, spot)
        }
        val tl = YtMyPicRules.place("top-left", 0.3f, 16, 9, 16f / 9f)
        val br = YtMyPicRules.place("bottom-right", 0.3f, 16, 9, 16f / 9f)
        assertTrue(tl.x < br.x && tl.y < br.y)
        assertEquals("top-left", YtMyPicRules.nearestSpot(tl))
        assertEquals("bottom-right", YtMyPicRules.nearestSpot(br))
    }

    @Test
    fun dragAndResizeStayInsideFrameAndTimingWindowWorks() {
        val start = YtMyPicRules.place("middle", 0.4f, 16, 9, 16f / 9f)
        val clamped = YtMyPicRules.drag(start, dx = 5f, dy = -5f)
        assertTrue(abs(clamped.x - (1f - clamped.w)) < 0.001f)
        assertEquals(0f, clamped.y)

        val resized = YtMyPicRules.resize(start, size = 0.8f, mediaW = 16, mediaH = 9, frameAspect = 16f / 9f)
        assertTrue(resized.x >= 0f && resized.y >= 0f)
        assertTrue(resized.x + resized.w <= 1.001f && resized.y + resized.h <= 1.001f)

        val spec =
            assertNotNull(
                parseMyPicSpec(
                    """{"id":"aaaaaaaaaaa","file":"cat.png","name":"cat.png","kind":"image","where":"top-right","size":0.3,"start_s":10,"stay_s":5,"loop":true,"sound":false,"enabled":true,"w":400,"h":400,"ready":true,"stamp":"abc","source":"pc","readonly":false}""",
                ),
            )
        assertFalse(YtMyPicRules.shouldShowAt(spec, 9_999L))
        assertTrue(YtMyPicRules.shouldShowAt(spec, 10_000L))
        assertTrue(YtMyPicRules.shouldShowAt(spec, 14_999L))
        assertFalse(YtMyPicRules.shouldShowAt(spec, 15_000L))
        assertFalse(YtMyPicRules.shouldShowAt(spec.copy(enabled = false), 12_000L))
        assertEquals("1:05", YtMyPicRules.formatSeconds(65.0))
        assertEquals("1:01:05", YtMyPicRules.formatSeconds(3665.0))
    }
}
