package com.metrolist.shared.ytsite

import com.metrolist.shared.settings.Settings
import com.russhwolf.settings.MapSettings
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class YtColourStyleTest {
    @Test
    fun settingsRoundTripSanitizeAndUsesLive() {
        Settings.replaceSharedForTest(Settings(MapSettings()))
        val def = YtColourStyle.DEFAULT
        assertFalse(def.usesLive())
        assertEquals("default", def.font)
        assertEquals("box", def.effect)
        assertEquals("dark", def.plate)
        assertEquals(1.0, def.fontScale)
        assertEquals(580, def.flipMs)
        assertEquals("auto", def.engine)

        val custom =
            YtColourStyle.StyleSettings(
                font = "Patrick Hand",
                effect = "flip",
                glow = true,
                plate = "none",
                fontScale = 1.35,
                flipMs = 700,
                engine = "auto",
            )
        assertTrue(custom.usesLive())
        YtColourStyle.saveStyle(custom)
        val reloaded = YtColourStyle.loadStyle()
        assertEquals(custom, reloaded)

        // Forced PNG engine overrides live features
        assertFalse(custom.copy(engine = "png").usesLive())
        // Forced live engine enables live even for default box settings
        assertTrue(def.copy(engine = "live").usesLive())

        // Sanitizers block traversal / invalid inputs and clamp bounds
        val bad =
            YtColourStyle.parseStyleJson(
                """{"font":"../evil","effect":"spin_boom","plate":"purple","font_scale":9.9,"flip_ms":10,"engine":"bogus"}""",
            )
        assertEquals("default", bad.font)
        assertEquals("box", bad.effect)
        assertEquals("dark", bad.plate)
        assertEquals(1.8, bad.fontScale)
        assertEquals(250, bad.flipMs)
        assertEquals("auto", bad.engine)
    }

    @Test
    fun allTwelveEffectsComputeCleanlyAndFlipIsTrueFlipFade() {
        assertEquals(12, YtColourStyle.EFFECTS.size)
        assertEquals(12, YtColourStyle.EFFECT_LABELS.size)
        val fx = YtColourStyle.EffectState()

        // flip (541b): upcoming word MUST be completely hidden (opacity == 0), zero box!
        YtColourStyle.computeEffect(fx, "flip", t = 0.9, s = 1.0, e = 1.5, wordIndex = 0, totalCodePoints = 5, flipMs = 580, cueStart = 0.8, cueEnd = 3.0)
        assertEquals(0f, fx.opacity)
        assertFalse(fx.flipping)

        // flip midway: rotating Y, fading in smoothly
        YtColourStyle.computeEffect(fx, "flip", t = 1.29, s = 1.0, e = 1.5, wordIndex = 0, totalCodePoints = 5, flipMs = 580, cueStart = 0.8, cueEnd = 3.0)
        assertTrue(fx.flipping)
        assertTrue(fx.rotYDeg in 150f..210f)
        assertTrue(fx.opacity in 0.8f..1.0f)

        // flip at cue end fades out smoothly
        YtColourStyle.computeEffect(fx, "flip", t = 2.95, s = 1.0, e = 1.5, wordIndex = 0, totalCodePoints = 5, flipMs = 580, cueStart = 0.8, cueEnd = 3.0)
        assertTrue(fx.opacity < 0.5f)
        assertTrue(fx.opacity > 0f)

        // flip_out: full sentence starts 100% visible, flips & fades OUT as sung, stays 0 after sung
        YtColourStyle.computeEffect(fx, "flip_out", t = 0.9, s = 1.0, e = 1.5, wordIndex = 0, totalCodePoints = 5, flipMs = 580, cueStart = 0.8, cueEnd = 3.0)
        assertEquals(1f, fx.opacity)
        assertFalse(fx.flipping)
        YtColourStyle.computeEffect(fx, "flip_out", t = 1.15, s = 1.0, e = 1.5, wordIndex = 0, totalCodePoints = 5, flipMs = 580, cueStart = 0.8, cueEnd = 3.0)
        assertTrue(fx.flipping)
        assertTrue(fx.rotYDeg > 0f && fx.rotYDeg < 180f)
        assertTrue(fx.opacity > 0f && fx.opacity < 1f)
        YtColourStyle.computeEffect(fx, "flip_out", t = 2.0, s = 1.0, e = 1.5, wordIndex = 0, totalCodePoints = 5, flipMs = 580, cueStart = 0.8, cueEnd = 3.0)
        assertEquals(0f, fx.opacity)
        assertFalse(fx.flipping)

        // flip_spin stays always visible even before start
        YtColourStyle.computeEffect(fx, "flip_spin", t = 0.5, s = 1.0, e = 1.5, wordIndex = 0, totalCodePoints = 5, flipMs = 500)
        assertEquals(1f, fx.opacity)
        YtColourStyle.computeEffect(fx, "flipx", t = 1.25, s = 1.0, e = 1.5, wordIndex = 0, totalCodePoints = 5, flipMs = 500)
        assertTrue(fx.rotXDeg in 170f..190f)

        // Verify remaining effects run cleanly
        for (name in listOf("box", "pop", "bounce", "wave", "slide", "fade", "karaoke", "typewriter")) {
            YtColourStyle.computeEffect(fx, name, t = 1.2, s = 1.0, e = 1.6, wordIndex = 1, totalCodePoints = 6, flipMs = 580)
            assertTrue(fx.active, name)
        }
        YtColourStyle.computeEffect(fx, "karaoke", t = 1.25, s = 1.0, e = 1.5, wordIndex = 0, totalCodePoints = 4, flipMs = 580)
        assertTrue(abs(fx.karaokePct - 50f) < 1f)
        YtColourStyle.computeEffect(fx, "typewriter", t = 1.1, s = 1.0, e = 2.0, wordIndex = 0, totalCodePoints = 10, flipMs = 580)
        assertTrue(fx.visibleChars in 1..10)
        assertTrue(fx.showCaret)
    }

    @Test
    fun perCueLatchStopsBackwardJitterWithoutBlockingSeeks() {
        val latch = YtColourStyle.PerCueLatch()
        assertEquals(1.5, latch.latch(cueIdx = 0, t = 1.5))
        // Small backward wobble inside same cue is clamped monotonically
        assertEquals(1.5, latch.latch(cueIdx = 0, t = 1.35))
        // Forward advances cleanly
        assertEquals(1.6, latch.latch(cueIdx = 0, t = 1.6))
        // Large backward seek (>0.60 s) resets latch
        assertEquals(0.2, latch.latch(cueIdx = 0, t = 0.2))
        // New cue resets latch
        assertEquals(0.9, latch.latch(cueIdx = 1, t = 0.9))
    }

    @Test
    fun normalizeTokensAndCuesJsonParserHandleEdgeCases() {
        val raw =
            listOf(
                YtColourStyle.Token("Hello", "xin chao", 0, 1.0, 1.0),
                YtColourStyle.Token("world", "the gioi", 1, 1.0, 1.0),
                YtColourStyle.Token("!", "", 2, 0.9, 0.9),
            )
        val norm = YtColourStyle.normalizeTokens(raw, cueStart = 1.0, cueEnd = 3.0)
        assertEquals(3, norm.size)
        assertTrue(norm[1].start > norm[0].start)
        assertTrue(norm[0].end >= norm[0].start + 0.08)

        // All invalid timestamps distribute evenly across cue
        val bad =
            listOf(
                YtColourStyle.Token("a", "", 0, Double.NaN, Double.NaN),
                YtColourStyle.Token("b", "", 1, -5.0, -4.0),
            )
        val fixed = YtColourStyle.normalizeTokens(bad, cueStart = 2.0, cueEnd = 4.0)
        assertEquals(2.0, fixed[0].start)
        assertEquals(3.0, fixed[1].start)

        // Parse real-shaped cues.json with UTF-8 Vietnamese + spans + skipped heavy keys
        val json =
            """
            [
              {
                "start": 1.0,
                "end": 3.5,
                "lang": "vi",
                "en": "Good morning",
                "vi": "Chao buoi sang",
                "align": {"huge": [1,2,3]},
                "col": {
                  "tok": [["Chao", "Hi", 0, 1.0, 1.6], ["sang", "morning", 1, 1.6, 2.5]],
                  "en": [[0, 4, 0], [5, 12, 1]],
                  "vi": [[0, 4, 0]]
                }
              }
            ]
            """.trimIndent()
        val list = YtColourStyle.parseCuesJson(json)
        assertEquals(1, list.size)
        assertEquals(0, list.cueAt(1.5))
        assertEquals(-1, list.cueAt(0.5))
        assertEquals("Chao", list.cues[0].tokens[0].text)
        assertEquals(2, list.cues[0].enSpans.size)
        assertEquals("xin", YtColourStyle.sliceCodePoints("xin chao", 3))
    }

    @Test
    fun fontsManifestAndLooksJsonStrictlyValidate() {
        val manifest =
            YtColourStyle.parseFontsManifest(
                """
                {"rev":"2:1","fonts":[
                  {"family":"Be Vietnam Pro","category":"sans","vi":true,"files":[
                    {"file":"BeVietnamPro-Regular.ttf","url":"/colour/fonts/BeVietnamPro-Regular.ttf","weight":"400","style":"normal"},
                    {"file":"bad.woff2","url":"/colour/fonts/bad.woff2","weight":"400","style":"normal"},
                    {"file":"../evil.ttf","url":"/colour/fonts/../evil.ttf","weight":"400","style":"normal"}
                  ]}
                ]}
                """.trimIndent(),
            )
        assertEquals(1, manifest.fonts.size)
        assertEquals(listOf("BeVietnamPro-Regular.ttf"), manifest.fonts[0].files.map { it.file })
        assertTrue(YtColourStyle.isSupportedFontFile("PatrickHand-Regular.ttf"))
        assertTrue(YtColourStyle.isSupportedFontFile("Custom-Bold.otf"))
        assertFalse(YtColourStyle.isSupportedFontFile("Bad.woff2"))
        assertFalse(YtColourStyle.isSupportedFontFile("../evil.ttf"))

        val looks =
            assertNotNull(
                YtColourStyle.parseLooksJson("""{"v":1,"main":"en+vi","looks":["en+vi","en"],"absent":{"vi":"no Vietnamese yet"}}"""),
            )
        assertEquals("en+vi", looks.main)
        assertEquals(listOf("en+vi", "en"), looks.looks)
        assertEquals("no Vietnamese yet", looks.absent["vi"])
        assertNull(YtColourStyle.parseLooksJson("not json"))
    }

    @Test
    fun namedStylePresetsSaveReloadOverwriteAndProtectBuiltins() {
        Settings.replaceSharedForTest(Settings(MapSettings()))
        val initial = YtColourStyle.loadPresets()
        assertEquals(listOf("Classic", "Neon Flip", "Neon Flip Out"), initial.map { it.name })
        val neonFlip = initial.first { it.name == "Neon Flip" }
        assertEquals("Dancing Script", neonFlip.style.font)
        assertEquals("flip", neonFlip.style.effect)
        assertTrue(neonFlip.style.glow)
        assertEquals("none", neonFlip.style.plate)
        assertEquals("live", neonFlip.style.engine)
        assertEquals("Neon Flip", YtColourStyle.matchingPresetName(neonFlip.style, initial))

        val neonFlipOut = initial.first { it.name == "Neon Flip Out" }
        assertEquals("Dancing Script", neonFlipOut.style.font)
        assertEquals("flip_out", neonFlipOut.style.effect)
        assertTrue(neonFlipOut.style.glow)
        assertEquals("none", neonFlipOut.style.plate)
        assertEquals("live", neonFlipOut.style.engine)
        assertEquals("Neon Flip Out", YtColourStyle.matchingPresetName(neonFlipOut.style, initial))

        // Built-ins cannot be overwritten or deleted
        YtColourStyle.savePreset("classic", neonFlip.style)
        assertEquals(3, YtColourStyle.loadPresets().size)
        YtColourStyle.deletePreset("Neon Flip")
        YtColourStyle.deletePreset("Neon Flip Out")
        assertEquals(3, YtColourStyle.loadPresets().size)

        // Custom preset saves, persists, overwrites case-insensitively, and deletes cleanly
        val night = YtColourStyle.StyleSettings("Inter", "wave", true, "darker", 1.2, 600, "live")
        val afterAdd = YtColourStyle.savePreset("Night Lyrics", night)
        assertEquals(listOf("Classic", "Neon Flip", "Neon Flip Out", "Night Lyrics"), afterAdd.map { it.name })
        assertEquals(night, YtColourStyle.loadPresets().last().style)
        assertEquals("Night Lyrics", YtColourStyle.matchingPresetName(night, afterAdd))

        val night2 = night.copy(effect = "karaoke", glow = false)
        YtColourStyle.savePreset("night lyrics", night2)
        assertEquals(4, YtColourStyle.loadPresets().size)
        assertEquals(night2, YtColourStyle.loadPresets().last().style)

        val afterDel = YtColourStyle.deletePreset("Night Lyrics")
        assertEquals(listOf("Classic", "Neon Flip", "Neon Flip Out"), afterDel.map { it.name })
    }
}
