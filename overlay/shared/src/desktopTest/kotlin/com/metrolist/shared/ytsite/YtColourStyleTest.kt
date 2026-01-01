package com.metrolist.shared.ytsite

import com.metrolist.shared.settings.Settings
import com.russhwolf.settings.MapSettings
import kotlin.math.abs
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class YtColourStyleTest {
    @AfterTest
    fun resetTestOverrides() {
        YtColourStyle.replaceScopesStorageForTest(null, null)
        Settings.replaceSharedForTest(null)
    }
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
        assertEquals("none", def.particles)
        assertEquals("default", def.sentFont)
        assertEquals("none", def.sentEffect)
        assertEquals(0.56, def.sentScale)
        assertEquals("", def.lyricBoxColor)
        assertEquals(-1, def.lyricBoxAlpha)
        assertEquals("", def.sentBoxColor)
        assertEquals(-1, def.sentBoxAlpha)
        assertFalse(def.isSplitBoxes())

        val custom =
            YtColourStyle.StyleSettings(
                font = "Patrick Hand",
                effect = "neon_hearts",
                glow = true,
                plate = "none",
                fontScale = 1.35,
                flipMs = 700,
                engine = "auto",
                particles = "hearts",
                sentFont = "Dancing Script",
                sentEffect = "fade_lr",
                sentScale = 0.64,
                lyricBoxColor = "#142850",
                lyricBoxAlpha = 65,
                sentBoxColor = "#000000",
                sentBoxAlpha = 90,
            )
        assertTrue(custom.usesLive())
        assertTrue(custom.isSplitBoxes())
        YtColourStyle.saveStyle(custom)
        val reloaded = YtColourStyle.loadStyle()
        assertEquals(custom, reloaded)

        // Forced PNG engine overrides live features
        assertFalse(custom.copy(engine = "png").usesLive())
        // Forced live engine enables live even for default box settings
        assertTrue(def.copy(engine = "live").usesLive())
        // Separate box alone activates live mode in auto engine
        assertTrue(def.copy(sentBoxAlpha = 80).usesLive())
        assertTrue(def.copy(sentBoxAlpha = 80).isSplitBoxes())

        // Sanitizers block traversal / invalid inputs and clamp bounds
        val bad =
            YtColourStyle.parseStyleJson(
                """{"font":"../evil","effect":"spin_boom","plate":"purple","font_scale":9.9,"flip_ms":10,"engine":"bogus","particles":"spark","sent_font":"../x","sent_effect":"boom","sent_scale":0.1,"lyric_box_color":"red","lyric_box_alpha":200,"sent_box_color":"#ZZZZZZ","sent_box_alpha":true}""",
            )
        assertEquals("default", bad.font)
        assertEquals("box", bad.effect)
        assertEquals("dark", bad.plate)
        assertEquals(1.8, bad.fontScale)
        assertEquals(250, bad.flipMs)
        assertEquals("auto", bad.engine)
        assertEquals("none", bad.particles)
        assertEquals("same", bad.sentFont)
        assertEquals("none", bad.sentEffect)
        assertEquals(0.45, bad.sentScale)
        assertEquals("", bad.lyricBoxColor)
        assertEquals(100, bad.lyricBoxAlpha)
        assertEquals("", bad.sentBoxColor)
        assertEquals(-1, bad.sentBoxAlpha)
    }

    @Test
    fun allFifteenEffectsComputeCleanlyInclNeonHeartsAndNeonDustNoSpin() {
        assertEquals(15, YtColourStyle.EFFECTS.size)
        assertEquals(15, YtColourStyle.EFFECT_LABELS.size)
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

        // neon_hearts: stays lit before/during flip, blooms to ~1.35x, softens edge-on, then exits in 1.55s L->R wave
        YtColourStyle.computeEffect(fx, "neon_hearts", t = 0.9, s = 1.0, e = 1.3, wordIndex = 0, totalCodePoints = 4, flipMs = 580, cueStart = 0.5, cueEnd = 3.0, syllIndex = 0, totalSyllables = 3)
        assertEquals(1f, fx.opacity)
        assertFalse(fx.flipping)
        val nhDur = YtColourStyle.neonFlipDur(0.3, 580)
        assertTrue(nhDur in 0.35..0.56)
        YtColourStyle.computeEffect(fx, "neon_hearts", t = 1.0 + nhDur * 0.25, s = 1.0, e = 1.3, wordIndex = 0, totalCodePoints = 4, flipMs = 580, cueStart = 0.5, cueEnd = 3.0, syllIndex = 0, totalSyllables = 3)
        assertTrue(fx.flipping)
        assertTrue(fx.rotYDeg in 80f..100f)
        assertTrue(fx.coreAlpha < 0.75f)
        assertTrue(fx.bloom > 1.2f)
        // Post-cue wave fades syllable 0 before syllable 2
        val w0 = YtColourStyle.syllWaveStart(3.0, 0, 3)
        val w2 = YtColourStyle.syllWaveStart(3.0, 2, 3)
        assertEquals(3.0, w0, 0.001)
        assertEquals(3.0 + (YtColourStyle.EXIT_WAVE_DUR - YtColourStyle.SYLL_FADE_OUT_DUR), w2, 0.001)
        YtColourStyle.computeEffect(fx, "neon_hearts", t = 3.4, s = 1.0, e = 1.3, wordIndex = 0, totalCodePoints = 4, flipMs = 580, cueStart = 0.5, cueEnd = 3.0, syllIndex = 0, totalSyllables = 3)
        assertEquals(0f, fx.opacity)
        YtColourStyle.computeEffect(fx, "neon_hearts", t = 3.4, s = 1.0, e = 1.3, wordIndex = 0, totalCodePoints = 4, flipMs = 580, cueStart = 0.5, cueEnd = 3.0, syllIndex = 2, totalSyllables = 3)
        assertEquals(1f, fx.opacity)

        // neon_dust: visible before sung, spins briskly then upright while melting smoothly, 0 after done
        val ndFade = YtColourStyle.dustFadeDur(0.3, 580)
        val ndFlip = YtColourStyle.neonFlipDur(0.3, 580)
        assertTrue(ndFade in 0.95..1.20)
        assertEquals(ndFade, YtColourStyle.dustDissolveDur("neon_dust", 0.3, 580), 0.0001)
        assertEquals(ndFade, YtColourStyle.dustDissolveDur("neon_dust_nospin", 0.3, 580), 0.0001)
        YtColourStyle.computeEffect(fx, "neon_dust", t = 0.9, s = 1.0, e = 1.3, wordIndex = 0, totalCodePoints = 4, flipMs = 580, cueStart = 0.5, cueEnd = 3.0)
        assertEquals(1f, fx.opacity)
        YtColourStyle.computeEffect(fx, "neon_dust", t = 1.2, s = 1.0, e = 1.3, wordIndex = 0, totalCodePoints = 4, flipMs = 580, cueStart = 0.5, cueEnd = 3.0)
        assertTrue(fx.flipping)
        assertTrue(fx.rotYDeg > 0f)
        assertTrue(fx.opacity > 0.8f && fx.opacity < 1f)
        // After crisp spin completes, word stays upright while continuing gradual melt
        YtColourStyle.computeEffect(fx, "neon_dust", t = 1.0 + ndFlip + 0.25, s = 1.0, e = 1.3, wordIndex = 0, totalCodePoints = 4, flipMs = 580, cueStart = 0.5, cueEnd = 3.0)
        assertTrue(fx.flipping)
        assertEquals(0f, fx.rotYDeg)
        assertEquals(1f, fx.coreAlpha)
        assertTrue(fx.opacity in 0.1f..0.7f)
        YtColourStyle.computeEffect(fx, "neon_dust", t = 1.0 + ndFade + 0.05, s = 1.0, e = 1.3, wordIndex = 0, totalCodePoints = 4, flipMs = 580, cueStart = 0.5, cueEnd = 3.0)
        assertEquals(0f, fx.opacity)
        assertTrue(fx.done)

        // neon_dust_nospin (555 + 555c): exact same smoothstep dissolve timing & bloom, ZERO rotateY spin & full coreAlpha
        YtColourStyle.computeEffect(fx, "neon_dust_nospin", t = 0.9, s = 1.0, e = 1.3, wordIndex = 0, totalCodePoints = 4, flipMs = 580, cueStart = 0.5, cueEnd = 3.0)
        assertEquals(1f, fx.opacity)
        assertEquals(0f, fx.rotYDeg)
        assertEquals(0f, fx.rotXDeg)
        YtColourStyle.computeEffect(fx, "neon_dust_nospin", t = 1.2, s = 1.0, e = 1.3, wordIndex = 0, totalCodePoints = 4, flipMs = 580, cueStart = 0.5, cueEnd = 3.0)
        assertTrue(fx.flipping)
        assertEquals(0f, fx.rotYDeg)
        assertEquals(0f, fx.rotXDeg)
        assertEquals(1f, fx.coreAlpha)
        assertTrue(fx.bloom > 1.0f)
        assertTrue(fx.opacity > 0.8f && fx.opacity < 1f)
        YtColourStyle.computeEffect(fx, "neon_dust_nospin", t = 1.0 + ndFade + 0.05, s = 1.0, e = 1.3, wordIndex = 0, totalCodePoints = 4, flipMs = 580, cueStart = 0.5, cueEnd = 3.0)
        assertEquals(0f, fx.opacity)
        assertTrue(fx.done)

        // Dust particle count is deterministic and bounded 12..16
        val dCount = YtColourStyle.dustCountForSyll(2, 1)
        assertTrue(dCount in 12..16)
        assertEquals(dCount, YtColourStyle.dustCountForSyll(2, 1))

        // Sentence fade_lr progression
        val sf0 = YtColourStyle.computeSentEffect("fade_lr", effT = 1.0, cueStart = 1.0, cueEnd = 3.0, totalCodePoints = 10)
        assertEquals(0f, sf0.opacity)
        val sfMid = YtColourStyle.computeSentEffect("fade_lr", effT = 1.78, cueStart = 1.0, cueEnd = 3.0, totalCodePoints = 10)
        assertTrue(sfMid.revealEdgePct in 50f..70f)
        val sfEnd = YtColourStyle.computeSentEffect("fade_lr", effT = 3.0, cueStart = 1.0, cueEnd = 3.0, totalCodePoints = 10)
        assertEquals(118f, sfEnd.revealEdgePct)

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
    fun perSyllableSplittingAndOverlapTailWork() {
        val json =
            """
            [
              {
                "start": 1.0,
                "end": 3.0,
                "lang": "vi",
                "en": "my dear friend",
                "vi": "người ơi bạn",
                "words": [[1.0, 1.4, "người"], [1.4, 1.8, "ơi"], [1.8, 2.5, "bạn"]],
                "col": {
                  "tok": [["người ơi", "my dear", 0, 1.0, 1.8], ["bạn", "friend", 1, 1.8, 2.5]],
                  "en": [[0, 7, 0]]
                }
              }
            ]
            """.trimIndent()
        val list = YtColourStyle.parseCuesJson(json)
        val split = YtColourStyle.splitCueSyllables(list.cues[0], splitPhrases = true)
        assertEquals(2, split.size)
        assertEquals(listOf("người", "ơi"), split[0].map { it.text })
        assertEquals(1.0, split[0][0].start, 0.01)
        assertEquals(1.4, split[0][1].start, 0.01)
        assertEquals(listOf("bạn"), split[1].map { it.text })
        // Overlap tail stays active right after cue end
        assertEquals(0, list.prevCueForOverlap(curIdx = -1, t = 3.5))
        assertEquals(-1, list.prevCueForOverlap(curIdx = -1, t = 6.0))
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
    fun namedStylePresetsIncludeAllSixBuiltinsAndSaveBoxes() {
        Settings.replaceSharedForTest(Settings(MapSettings()))
        val initial = YtColourStyle.loadPresets()
        assertEquals(listOf("Classic", "Neon Flip", "Neon Flip Out", "Neon Hearts", "Neon Dust", "Neon Dust (No Spin)"), initial.map { it.name })

        val neonHearts = initial.first { it.name == "Neon Hearts" }
        assertEquals("Dancing Script", neonHearts.style.font)
        assertEquals("neon_hearts", neonHearts.style.effect)
        assertEquals("hearts", neonHearts.style.particles)
        assertEquals("Dancing Script", neonHearts.style.sentFont)
        assertEquals("fade_lr", neonHearts.style.sentEffect)
        assertTrue(neonHearts.style.glow)
        assertEquals("none", neonHearts.style.plate)

        val neonDust = initial.first { it.name == "Neon Dust" }
        assertEquals("Dancing Script", neonDust.style.font)
        assertEquals("neon_dust", neonDust.style.effect)
        assertEquals("dust", neonDust.style.particles)
        assertEquals("fade_lr", neonDust.style.sentEffect)

        val neonDustNoSpin = initial.first { it.name == "Neon Dust (No Spin)" }
        assertEquals("Dancing Script", neonDustNoSpin.style.font)
        assertEquals("Inter", neonDustNoSpin.style.sentFont)
        assertEquals("neon_dust_nospin", neonDustNoSpin.style.effect)
        assertEquals("dust", neonDustNoSpin.style.particles)
        assertEquals("none", neonDustNoSpin.style.plate)
        assertEquals("fade_lr", neonDustNoSpin.style.sentEffect)
        assertEquals("#000000", neonDustNoSpin.style.lyricBoxColor)
        assertEquals(55, neonDustNoSpin.style.lyricBoxAlpha)
        assertEquals("#000000", neonDustNoSpin.style.sentBoxColor)
        assertEquals(55, neonDustNoSpin.style.sentBoxAlpha)
        assertTrue(neonDustNoSpin.style.isSplitBoxes())

        // Built-ins cannot be overwritten or deleted
        YtColourStyle.savePreset("classic", neonHearts.style)
        YtColourStyle.deletePreset("Neon Hearts")
        YtColourStyle.deletePreset("Neon Dust")
        YtColourStyle.deletePreset("Neon Dust (No Spin)")
        assertEquals(6, YtColourStyle.loadPresets().size)

        // Custom preset preserves particles, sent_*, and separate boxes
        val night =
            YtColourStyle.StyleSettings(
                "Inter", "wave", true, "darker", 1.2, 600, "live",
                particles = "dust", sentFont = "Nunito", sentEffect = "slide", sentScale = 0.72,
                lyricBoxColor = "#142850", lyricBoxAlpha = 70, sentBoxColor = "#000000", sentBoxAlpha = 85,
            )
        val afterAdd = YtColourStyle.savePreset("Night Lyrics", night)
        assertEquals(7, afterAdd.size)
        assertEquals(night, YtColourStyle.loadPresets().last().style)
        assertEquals("Night Lyrics", YtColourStyle.matchingPresetName(night, afterAdd))

        val afterDel = YtColourStyle.deletePreset("Night Lyrics")
        assertEquals(6, afterDel.size)
    }

    @Test
    fun gradualSmoothstepDustFadeHasNoSteepCliffDrop() {
        val medianDur = YtColourStyle.dustFadeDur(0.28, 580)
        assertTrue(medianDur in 1.04..1.06, "median dustFadeDur was $medianDur")
        assertEquals(0.974, YtColourStyle.dustFadeDur(0.05, 580), 0.001)
        assertEquals(1.20, YtColourStyle.dustFadeDur(0.90, 580), 0.001)
        // Scaling with flipMs works cleanly
        assertTrue(YtColourStyle.dustFadeDur(0.28, 870) > medianDur)
        assertTrue(YtColourStyle.dustFadeDur(0.28, 290) < medianDur)

        val fx = YtColourStyle.EffectState()
        for (syllDur in listOf(0.18, 0.28, 0.60)) {
            val dFade = YtColourStyle.dustFadeDur(syllDur, 580)
            var prevA = 1f
            var maxDrop150 = 0f
            var t = 1.0
            while (t <= 1.0 + dFade + 0.01) {
                YtColourStyle.computeEffect(fx, "neon_dust_nospin", t, 1.0, 1.0 + syllDur, 0, 4, 580, 0.5, 4.0)
                assertTrue(fx.opacity <= prevA + 0.0001f, "must fade monotonically")
                assertEquals(0f, fx.rotYDeg)
                assertEquals(0f, fx.rotXDeg)
                prevA = fx.opacity
                if (t + 0.15 <= 1.0 + dFade) {
                    val aNow = fx.opacity
                    YtColourStyle.computeEffect(fx, "neon_dust_nospin", t + 0.15, 1.0, 1.0 + syllDur, 0, 4, 580, 0.5, 4.0)
                    val drop = aNow - fx.opacity
                    if (drop > maxDrop150) maxDrop150 = drop
                }
                t += 0.02
            }
            assertTrue(maxDrop150 <= 0.25f, "max 150 ms drop for syllDur=$syllDur was $maxDrop150 (must be <= 0.25)")
        }
        assertEquals(0.900, YtColourStyle.DUST_LIFE_MIN_S, 0.0001)
        assertEquals(1.300, YtColourStyle.DUST_LIFE_MAX_S, 0.0001)
        assertEquals(2.600, YtColourStyle.DUST_MAX_TAIL_S, 0.0001)
        assertEquals(0.650, YtColourStyle.DUST_SENT_TAIL_GAP_S, 0.0001)
        assertEquals(0.120, YtColourStyle.DUST_SENT_TAIL_OVERLAP_S, 0.0001)
        assertEquals(0.280, YtColourStyle.DUST_OVERLAP_LIFT_S, 0.0001)
        assertEquals(1.05f, YtColourStyle.DUST_OVERLAP_LIFT_EM, 0.0001f)
        assertEquals(0.300, YtColourStyle.DUST_OVERLAP_CAP_S, 0.0001)
    }

    @Test
    fun compactBoxes559AspectFontClampedMetricsAutoFitAndNoStackedPrevBox() {
        // Aspect-aware font sizing (TodoBoard 559, matching PC v1.19 & S10 jtube-559)
        val sq720 = YtColourStyle.baseFontSize(720f, 720f, 1.0)
        val wide720 = YtColourStyle.baseFontSize(720f, 405f, 1.0)
        val hd1280 = YtColourStyle.baseFontSize(1280f, 720f, 1.0)
        val tall405 = YtColourStyle.baseFontSize(405f, 720f, 1.0)
        val pip273 = YtColourStyle.baseFontSize(273f, 273f, 1.0)
        assertEquals(22.68f, sq720, 0.05f)
        assertEquals(wide720, sq720, 0.05f)
        assertEquals(40.32f, hd1280, 0.05f)
        assertEquals(16.93f, tall405, 0.05f)
        assertEquals(12.0f, pip273, 0.01f)
        // Old 2-arg overload remains untouched
        assertEquals(40.32f, YtColourStyle.baseFontSize(720f, 1.0), 0.05f)

        // Clamped vertical metrics tame Playpen Sans (hhea 1.51 em / win 1.80 em)
        val fs = sq720
        assertEquals(fs * 1.24f, YtColourStyle.clampWordLineHeight(fs, fs * 1.80f), 0.01f)
        assertEquals(fs * 1.24f, YtColourStyle.clampWordLineHeight(fs, fs * 1.51f), 0.01f)
        assertEquals(fs * 1.06f, YtColourStyle.clampWordLineHeight(fs, fs * 0.90f), 0.01f)
        assertEquals(fs * 1.12f, YtColourStyle.clampWordLineHeight(fs, fs * 1.12f), 0.01f)
        val gfs = fs * 0.41f
        assertEquals(gfs * 1.22f, YtColourStyle.clampGlossLineHeight(gfs, gfs * 1.80f), 0.01f)
        assertEquals(gfs * 1.05f, YtColourStyle.clampGlossLineHeight(gfs, gfs * 0.90f), 0.01f)
        val sfs = fs * 0.56f
        assertEquals(sfs * 1.32f, YtColourStyle.clampSentLineHeight(sfs, sfs * 1.80f), 0.01f)
        assertEquals(sfs * 1.14f, YtColourStyle.clampSentLineHeight(sfs, sfs * 0.90f), 0.01f)

        // 1-step max-height auto-fit cap (<= 30% of areaH at 1.0x, min 0.68x / 12 px)
        assertEquals(216f, YtColourStyle.compactHeightCapPx(720f, 1.0), 0.1f)
        assertEquals(0.46f * 720f, YtColourStyle.compactHeightCapPx(720f, 1.8), 0.1f)
        assertEquals(22.68f, YtColourStyle.fitFontSizeForHeight(22.68f, 180f, 720f, 1.0), 0.01f)
        assertEquals(40f * 0.68f, YtColourStyle.fitFontSizeForHeight(40f, 400f, 720f, 1.0), 0.05f)
        assertEquals(12f, YtColourStyle.fitFontSizeForHeight(14f, 400f, 720f, 1.0), 0.01f)

        // Back-to-back cues (isPrev && hasCur) drop outgoing box/plate alpha to 0 IMMEDIATELY
        for (fx in listOf("neon_dust_nospin", "neon_dust", "neon_hearts")) {
            val splitB2b = YtColourStyle.resolvePrevOverlayFades(fx, effT = 2.02, cueStart = 0.0, cueEnd = 2.0, isPrev = true, hasCur = true, isSplitBoxes = true)
            assertEquals(0f, splitB2b.plateAlpha, "$fx split plateAlpha")
            assertEquals(0f, splitB2b.lyricBoxAlpha, "$fx split lyricBoxAlpha")
            assertEquals(0f, splitB2b.sentBoxAlpha, "$fx split sentBoxAlpha")
            assertTrue(splitB2b.sentTextFade > 0.1f && splitB2b.sentTextFade < 1f, "$fx split sentTextFade mid-fade")

            val splitB2bDone = YtColourStyle.resolvePrevOverlayFades(fx, effT = 2.13, cueStart = 0.0, cueEnd = 2.0, isPrev = true, hasCur = true, isSplitBoxes = true)
            assertEquals(0f, splitB2bDone.sentTextFade, "$fx split sentTextFade gone after 0.12 s")

            val plateB2b = YtColourStyle.resolvePrevOverlayFades(fx, effT = 2.02, cueStart = 0.0, cueEnd = 2.0, isPrev = true, hasCur = true, isSplitBoxes = false)
            assertEquals(0f, plateB2b.plateAlpha, "$fx non-split plateAlpha")
        }

        // Gap mode (!hasCur) keeps full 0.65 s sentence/box tail alive for smooth dissolve
        val gapMid = YtColourStyle.resolvePrevOverlayFades("neon_dust_nospin", effT = 2.30, cueStart = 0.0, cueEnd = 2.0, isPrev = true, hasCur = false, isSplitBoxes = true)
        assertTrue(gapMid.lyricBoxAlpha > 0.4f, "gap lyricBoxAlpha should linger: ${gapMid.lyricBoxAlpha}")
        assertTrue(gapMid.sentBoxAlpha > 0.4f, "gap sentBoxAlpha should linger: ${gapMid.sentBoxAlpha}")
        assertEquals(gapMid.lyricBoxAlpha, gapMid.sentBoxAlpha, 0.001f)
    }

    @Test
    fun styleScopesPrecedenceDefaultsClearAndLangFonts555d() {
        Settings.replaceSharedForTest(Settings(MapSettings()))
        var storedJson: String? = null
        YtColourStyle.replaceScopesStorageForTest(
            reader = { storedJson },
            writer = { text ->
                storedJson = text
                true
            },
        )

        // Normalization & defaultScope
        assertEquals("vi", YtColourStyle.normalizeLang("vi-VN"))
        assertEquals("zh", YtColourStyle.normalizeLang("ZH_Hans"))
        assertEquals("en", YtColourStyle.normalizeLang("en-US"))
        assertEquals("", YtColourStyle.normalizeLang("und"))
        assertEquals("", YtColourStyle.normalizeLang("auto"))
        assertEquals("", YtColourStyle.normalizeLang(""))
        assertEquals(YtColourStyle.SCOPE_LANG, YtColourStyle.defaultScope("vi-VN"))
        assertEquals(YtColourStyle.SCOPE_ALL, YtColourStyle.defaultScope(""))

        // Dominant cue.lang detection (ignores empty/unknown)
        val cuesMulti =
            YtColourStyle.parseCuesJson(
                """[
                    {"start":0.0,"end":1.0,"lang":"vi-VN","en":"a","col":{"tok":[["a","",0,0.0,1.0]]}},
                    {"start":1.0,"end":2.0,"lang":"en","en":"b","col":{"tok":[["b","",0,1.0,2.0]]}},
                    {"start":2.0,"end":3.0,"lang":"vi","en":"c","col":{"tok":[["c","",0,2.0,3.0]]}},
                    {"start":3.0,"end":4.0,"lang":"und","en":"d","col":{"tok":[["d","",0,3.0,4.0]]}}
                ]""",
            )
        assertEquals("vi", cuesMulti.detectedLang)
        assertEquals("", YtColourStyle.parseCuesJson("""[{"start":0.0,"end":1.0,"lang":"","en":"a"}]""").detectedLang)

        // Per-language fonts on Neon Dust (No Spin)
        val noSpin = YtColourStyle.BUILTIN_PRESETS.first { it.name == "Neon Dust (No Spin)" }
        val viPreset = YtColourStyle.presetForLang(noSpin, "vi")
        val zhPreset = YtColourStyle.presetForLang(noSpin, "zh")
        val enPreset = YtColourStyle.presetForLang(noSpin, "en")
        assertEquals("Dancing Script", viPreset.style.font)
        assertEquals("Inter", viPreset.style.sentFont)
        assertEquals("Playpen Sans", zhPreset.style.font)
        assertEquals("Inter", zhPreset.style.sentFont)
        assertEquals("Inter", enPreset.style.font)
        assertEquals("Inter", enPreset.style.sentFont)
        assertEquals("Neon Dust (No Spin)", YtColourStyle.matchingPresetName(viPreset.style, YtColourStyle.BUILTIN_PRESETS, "vi"))
        assertEquals("Neon Dust (No Spin)", YtColourStyle.matchingPresetName(zhPreset.style, YtColourStyle.BUILTIN_PRESETS, "zh"))
        assertEquals("Neon Dust (No Spin)", YtColourStyle.matchingPresetName(enPreset.style, YtColourStyle.BUILTIN_PRESETS, "en"))

        // Global Neon Dust (No Spin) auto-adapts per language, keeping global pref untouched
        YtColourStyle.saveStyle(noSpin.style)
        val resolvedZhGlobal = YtColourStyle.resolveStyle(YtColourStyle.loadStyle(), YtColourStyle.Scopes.EMPTY, "aaaaaaaaaaa", "zh")
        assertEquals("Playpen Sans", resolvedZhGlobal.settings.font)
        assertEquals("Inter", resolvedZhGlobal.settings.sentFont)
        assertEquals("Active: All videos", resolvedZhGlobal.badgeText())
        assertEquals("Dancing Script", YtColourStyle.loadStyle().font)

        // Explicit manual override wins over automatic preset fonts
        val manualVi = noSpin.style.copy(font = "Patrick Hand", sentFont = "Nunito")
        val langOverride = YtColourStyle.Scopes.EMPTY.withOverride(YtColourStyle.SCOPE_LANG, "aaaaaaaaaaa", "vi-VN", manualVi)
        val videoOverride = langOverride.withOverride(YtColourStyle.SCOPE_VIDEO, "aaaaaaaaaaa", "vi-VN", YtColourStyle.DEFAULT.copy(font = "Charm"))
        assertTrue(YtColourStyle.saveScopes(videoOverride))
        assertNotNull(storedJson)
        val loaded = YtColourStyle.loadScopes()

        // Priority: This video > Same language > All videos
        val rVid = YtColourStyle.resolveStyle(noSpin.style, loaded, "aaaaaaaaaaa", "vi-VN")
        assertEquals(YtColourStyle.SCOPE_VIDEO, rVid.scope)
        assertEquals("Charm", rVid.settings.font)
        assertEquals("Active: This video", rVid.badgeText())
        assertTrue(rVid.hasVideoOverride && rVid.hasLangOverride)

        val rLang = YtColourStyle.resolveStyle(noSpin.style, loaded, "bbbbbbbbbbb", "vi")
        assertEquals(YtColourStyle.SCOPE_LANG, rLang.scope)
        assertEquals("Patrick Hand", rLang.settings.font)
        assertEquals("Nunito", rLang.settings.sentFont)
        assertEquals("Active: Language (vi)", rLang.badgeText())
        assertFalse(rLang.hasVideoOverride)
        assertTrue(rLang.hasLangOverride)

        // Clear winning override (video) falls back cleanly to lang override, not all!
        val afterClearVid = loaded.withoutOverride("auto", "aaaaaaaaaaa", "vi")
        val rAfter1 = YtColourStyle.resolveStyle(noSpin.style, afterClearVid, "aaaaaaaaaaa", "vi")
        assertEquals(YtColourStyle.SCOPE_LANG, rAfter1.scope)
        assertEquals("Patrick Hand", rAfter1.settings.font)
        assertEquals("Active: Language (vi)", rAfter1.badgeText())

        // Clear remaining lang override falls back cleanly to global All videos
        val afterClearLang = afterClearVid.withoutOverride("auto", "aaaaaaaaaaa", "vi")
        val rAfter2 = YtColourStyle.resolveStyle(noSpin.style, afterClearLang, "aaaaaaaaaaa", "vi")
        assertEquals(YtColourStyle.SCOPE_ALL, rAfter2.scope)
        assertEquals("Dancing Script", rAfter2.settings.font)
        assertEquals("Active: All videos", rAfter2.badgeText())

        // Corrupt scopes JSON falls back safely to empty
        assertEquals(YtColourStyle.Scopes.EMPTY, YtColourStyle.parseScopesJson("{bad json"))
    }
}
