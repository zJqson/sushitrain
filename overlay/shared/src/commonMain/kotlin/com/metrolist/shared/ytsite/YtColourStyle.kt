package com.metrolist.shared.ytsite

import com.metrolist.shared.settings.Settings
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Pure Kotlin style settings, 15-effect animation math (incl. Neon Hearts 541d, Neon Dust 541e,
 * Neon Dust No Spin 555, gradual smoothstep fade 555c, 55% black box & per-language fonts 555d),
 * preset scoping (style_scopes.json), per-syllable splitting, sentence controls, separate
 * lyrics/sentence boxes (553), per-cue monotonic latch, cues.json parser, looks.json parser,
 * and font manifest parser matching PC YtColorSubs v1.18 and S10 ColourStyle.java (jtube-555d).
 */
internal expect fun ytReadStyleScopesFile(): String?

internal expect fun ytWriteStyleScopesFileAtomic(text: String): Boolean

internal object YtColourStyle {
    val PALETTE =
        longArrayOf(
            0xFFFF9F40L, 0xFF4C8DFFL, 0xFFA77BFFL, 0xFFFF5A5FL,
            0xFFFFD23FL, 0xFF35D0E8L, 0xFFFF6FB5L, 0xFFC8B568L,
        )
    const val FALLBACK_COLOR = 0xFFD7DBE4L
    const val ACTIVE_GREEN = 0xFF34D399L
    const val ACTIVE_BOX_FILL = 0x4534D399L
    const val PLATE_RGB = 0x000C0E16L

    // Exact 24 fps 54ov7Jwpszs choreography constants (TodoBoard 541d)
    const val CHAR_STAGGER_IN = 0.035
    const val CHAR_DUR_IN = 0.300
    const val RISE_IN_EM = 0.585
    const val EXIT_WAVE_DUR = 1.55
    const val SYLL_FADE_OUT_DUR = 0.35
    const val HEART_LINGER_S = 0.290
    const val HEART_FADE_OUT_S = 0.180
    const val BIG_HEART_DUR_S = 0.750
    const val MAX_HEARTS_PER_LINE = 28
    const val HEART_FILL = 0xFFEE3886L
    const val HEART_STROKE = 0xFFF3BFD6L

    // Neon Dust particle-dissolve + gradual smoothstep fade constants (TodoBoard 541e + 555c + 559)
    const val MAX_DUST_PARTICLES = 120
    const val DUST_PER_SYLL_MIN = 12
    const val DUST_PER_SYLL_MAX = 16
    const val DUST_LIFE_MIN_S = 0.900
    const val DUST_LIFE_MAX_S = 1.300
    const val DUST_MAX_TAIL_S = 2.600
    const val DUST_SENT_TAIL_GAP_S = 0.650
    const val DUST_SENT_TAIL_OVERLAP_S = 0.120
    const val DUST_OVERLAP_LIFT_S = 0.280
    const val DUST_OVERLAP_LIFT_EM = 1.05f
    const val DUST_OVERLAP_CAP_S = 0.300

    // Preset scoping constants (TodoBoard 555b)
    const val SCOPE_ALL = "all"
    const val SCOPE_LANG = "lang"
    const val SCOPE_VIDEO = "video"

    val EFFECTS =
        listOf(
            "box", "flip", "flip_out", "flip_spin", "flipx", "neon_hearts", "neon_dust", "neon_dust_nospin",
            "pop", "bounce", "wave", "slide", "fade", "karaoke", "typewriter",
        )
    val EFFECT_LABELS =
        listOf(
            "Box (classic)", "Flip + fade (lyrics)", "Flip + fade out (sung)", "Flip 3D (always visible)",
            "3D Flip X", "Neon Hearts", "Neon Dust (dissolve)", "Neon Dust (No Spin)", "Pop", "Bounce",
            "Wave", "Slide", "Fade", "Karaoke sweep", "Typewriter",
        )
    val FLIP_FAMILY = setOf("flip", "flip_out", "flip_spin", "flipx", "neon_hearts", "neon_dust", "neon_dust_nospin")
    val PARTICLES = listOf("none", "hearts", "dust")
    val PARTICLE_LABELS = listOf("None", "Hearts", "Dust")
    val SENT_EFFECTS = listOf("none", "fade_lr", "fade", "pop", "slide", "typewriter", "flip")
    val SENT_EFFECT_LABELS = listOf("None", "Fade L->R", "Fade", "Pop", "Slide", "Typewriter", "Flip")
    val PLATES = listOf("dark", "darker", "light", "none")
    val PLATE_LABELS = listOf("Dark", "Darker", "Light", "None")
    val ENGINES = listOf("auto", "png", "live")
    val ENGINE_LABELS = listOf("Auto", "PNG (classic)", "Live text")
    val BOX_SWATCHES =
        listOf(
            "#000000" to "Black",
            "#2b2f3a" to "Dark Grey",
            "#142850" to "Navy",
            "#ffffff" to "White",
        )

    const val MIN_SCALE = 0.6
    const val MAX_SCALE = 1.8
    const val MIN_SENT_SCALE = 0.45
    const val MAX_SENT_SCALE = 0.90
    const val DEFAULT_SENT_SCALE = 0.56
    const val MIN_FLIP_MS = 250
    const val MAX_FLIP_MS = 1200

    private val FONT_NAME_RE = Regex("^[A-Za-z0-9][A-Za-z0-9 _.-]{0,63}$")
    private val FONT_FILE_RE = Regex("^[A-Za-z0-9][A-Za-z0-9._ -]{0,120}\\.(ttf|otf)$", RegexOption.IGNORE_CASE)
    private val HEX_COLOR_RE = Regex("^#[0-9a-fA-F]{6}$")
    private val LANG_CODE_RE = Regex("^[a-z]{2,3}$")
    private val VIDEO_ID_RE = Regex("^[A-Za-z0-9_-]{11}$")
    private val BAD_LANGS = setOf("und", "unk", "mul", "zxx", "none", "null", "auto", "unknown")
    private val STYLE_PREF_KEY = "jtube_colour_style_json"
    private val PRESETS_PREF_KEY = "jtube_colour_presets_json"
    private const val MAX_CUSTOM_PRESETS = 30
    private var scopesReaderOverride: (() -> String?)? = null
    private var scopesWriterOverride: ((String) -> Boolean)? = null

    fun replaceScopesStorageForTest(
        reader: (() -> String?)?,
        writer: ((String) -> Boolean)?,
    ) {
        scopesReaderOverride = reader
        scopesWriterOverride = writer
    }

    val DEFAULT =
        StyleSettings(
            font = "default",
            effect = "box",
            glow = false,
            plate = "dark",
            fontScale = 1.0,
            flipMs = 580,
            engine = "auto",
            particles = "none",
            sentFont = "default",
            sentEffect = "none",
            sentScale = DEFAULT_SENT_SCALE,
            lyricBoxColor = "",
            lyricBoxAlpha = -1,
            sentBoxColor = "",
            sentBoxAlpha = -1,
        )

    data class StylePreset(
        val name: String,
        val style: StyleSettings,
        val builtin: Boolean = false,
    )

    val BUILTIN_PRESETS =
        listOf(
            StylePreset(
                name = "Classic",
                style =
                    StyleSettings(
                        "default", "box", false, "dark", 1.0, 580, "auto",
                        "none", "default", "none", DEFAULT_SENT_SCALE, "", -1, "", -1,
                    ),
                builtin = true,
            ),
            StylePreset(
                name = "Neon Flip",
                style =
                    StyleSettings(
                        "Dancing Script", "flip", true, "none", 1.0, 580, "live",
                        "none", "default", "none", DEFAULT_SENT_SCALE, "", -1, "", -1,
                    ),
                builtin = true,
            ),
            StylePreset(
                name = "Neon Flip Out",
                style =
                    StyleSettings(
                        "Dancing Script", "flip_out", true, "none", 1.0, 580, "live",
                        "none", "default", "none", DEFAULT_SENT_SCALE, "", -1, "", -1,
                    ),
                builtin = true,
            ),
            StylePreset(
                name = "Neon Hearts",
                style =
                    StyleSettings(
                        "Dancing Script", "neon_hearts", true, "none", 1.0, 580, "live",
                        "hearts", "Dancing Script", "fade_lr", DEFAULT_SENT_SCALE, "", -1, "", -1,
                    ),
                builtin = true,
            ),
            StylePreset(
                name = "Neon Dust",
                style =
                    StyleSettings(
                        "Dancing Script", "neon_dust", true, "none", 1.0, 580, "live",
                        "dust", "Dancing Script", "fade_lr", DEFAULT_SENT_SCALE, "", -1, "", -1,
                    ),
                builtin = true,
            ),
            StylePreset(
                name = "Neon Dust (No Spin)",
                style =
                    StyleSettings(
                        "Dancing Script", "neon_dust_nospin", true, "none", 1.0, 580, "live",
                        "dust", "Inter", "fade_lr", DEFAULT_SENT_SCALE, "#000000", 55, "#000000", 55,
                    ),
                builtin = true,
            ),
        )

    private val PRESET_NEON_DUST_NOSPIN = BUILTIN_PRESETS.last()

    /**
     * Per-language automatic font pairs (mainFont, sentFont) matching PC YtColorSubs v1.18 and S10 jtube-555d.
     * vi -> Dancing Script, sentFont Inter
     * zh -> Playpen Sans (handwriting, pinyin tone coverage), sentFont Inter
     * en -> Inter (crisp sans), sentFont Inter
     */
    fun presetLangFonts(
        presetName: String?,
        rawLang: String?,
    ): Pair<String, String>? {
        if (!PRESET_NEON_DUST_NOSPIN.name.equals(presetName?.trim().orEmpty(), ignoreCase = true)) return null
        return when (normalizeLang(rawLang)) {
            "vi" -> "Dancing Script" to "Inter"
            "zh" -> "Playpen Sans" to "Inter"
            "en" -> "Inter" to "Inter"
            else -> null
        }
    }

    fun presetForLang(
        preset: StylePreset,
        rawLang: String?,
    ): StylePreset {
        val pair = presetLangFonts(preset.name, rawLang) ?: return preset
        return preset.copy(style = preset.style.copy(font = pair.first, sentFont = pair.second).clean())
    }

    data class StyleSettings(
        val font: String,
        val effect: String,
        val glow: Boolean,
        val plate: String,
        val fontScale: Double,
        val flipMs: Int,
        val engine: String,
        val particles: String = "none",
        val sentFont: String = "default",
        val sentEffect: String = "none",
        val sentScale: Double = DEFAULT_SENT_SCALE,
        val lyricBoxColor: String = "",
        val lyricBoxAlpha: Int = -1,
        val sentBoxColor: String = "",
        val sentBoxAlpha: Int = -1,
    ) {
        fun clean(): StyleSettings =
            StyleSettings(
                font = sanitizeFont(font),
                effect = sanitizeEffect(effect),
                glow = glow,
                plate = sanitizePlate(plate),
                fontScale = clampScale(fontScale),
                flipMs = clampFlipMs(flipMs),
                engine = sanitizeEngine(engine),
                particles = sanitizeParticles(particles),
                sentFont = sanitizeSentFont(sentFont),
                sentEffect = sanitizeSentEffect(sentEffect),
                sentScale = clampSentScale(sentScale),
                lyricBoxColor = sanitizeBoxColor(lyricBoxColor),
                lyricBoxAlpha = sanitizeBoxAlpha(lyricBoxAlpha),
                sentBoxColor = sanitizeBoxColor(sentBoxColor),
                sentBoxAlpha = sanitizeBoxAlpha(sentBoxAlpha),
            )

        fun isSplitBoxes(): Boolean = sanitizeBoxAlpha(lyricBoxAlpha) >= 0 || sanitizeBoxAlpha(sentBoxAlpha) >= 0

        fun usesLive(): Boolean =
            when (sanitizeEngine(engine)) {
                "live" -> true
                "png" -> false
                else ->
                    sanitizeFont(font) != "default" ||
                        sanitizeEffect(effect) != "box" ||
                        glow ||
                        sanitizePlate(plate) != "dark" ||
                        abs(clampScale(fontScale) - 1.0) > 0.01 ||
                        sanitizeParticles(particles) != "none" ||
                        sanitizeSentFont(sentFont).let { it != "default" && it != "same" } ||
                        sanitizeSentEffect(sentEffect) != "none" ||
                        abs(clampSentScale(sentScale) - DEFAULT_SENT_SCALE) > 0.01 ||
                        sanitizeBoxAlpha(lyricBoxAlpha) >= 0 ||
                        sanitizeBoxAlpha(sentBoxAlpha) >= 0 ||
                        sanitizeBoxColor(lyricBoxColor).isNotEmpty() ||
                        sanitizeBoxColor(sentBoxColor).isNotEmpty()
            }

        fun summary(): String {
            val f = if (font == "default") "Default" else font
            val extras =
                buildList {
                    if (glow) add("glow")
                    if (particles != "none") add(particles)
                    if (isSplitBoxes()) add("custom boxes")
                }
            val tail = if (extras.isEmpty()) "" else ", ${extras.joinToString(", ")}"
            return "$f, $effect$tail${if (usesLive()) "" else " (classic)"}"
        }

        fun toJson(): String {
            val s = clean()
            return "{" +
                "\"font\":\"${escapeJson(s.font)}\"," +
                "\"effect\":\"${s.effect}\"," +
                "\"glow\":${s.glow}," +
                "\"plate\":\"${s.plate}\"," +
                "\"font_scale\":${formatTwoDecimals(s.fontScale)}," +
                "\"flip_ms\":${s.flipMs}," +
                "\"engine\":\"${s.engine}\"," +
                "\"particles\":\"${s.particles}\"," +
                "\"sent_font\":\"${escapeJson(s.sentFont)}\"," +
                "\"sent_effect\":\"${s.sentEffect}\"," +
                "\"sent_scale\":${formatTwoDecimals(s.sentScale)}," +
                "\"lyric_box_color\":\"${s.lyricBoxColor}\"," +
                "\"lyric_box_alpha\":${s.lyricBoxAlpha}," +
                "\"sent_box_color\":\"${s.sentBoxColor}\"," +
                "\"sent_box_alpha\":${s.sentBoxAlpha}" +
                "}"
        }
    }

    private fun formatTwoDecimals(value: Double): String {
        val scaled = (value * 100.0).roundToInt()
        val whole = scaled / 100
        val frac = abs(scaled % 100).toString().padStart(2, '0')
        return "$whole.$frac"
    }

    private fun escapeJson(s: String): String =
        buildString(s.length + 4) {
            for (c in s) {
                when {
                    c == '"' || c == '\\' -> append('\\').append(c)
                    c == '\n' -> append("\\n")
                    c == '\r' -> append("\\r")
                    c == '\t' -> append("\\t")
                    c.code < 0x20 -> append("\\u").append(c.code.toString(16).padStart(4, '0'))
                    else -> append(c)
                }
            }
        }

    fun sanitizeFont(raw: String?): String {
        val t = raw?.trim().orEmpty()
        if (t.isEmpty() || t.equals("default", ignoreCase = true)) return "default"
        if (".." in t || '/' in t || '\\' in t || '\u0000' in t || ':' in t || '%' in t) return "default"
        return if (FONT_NAME_RE.matches(t)) t else "default"
    }

    fun sanitizeSentFont(raw: String?): String {
        val t = raw?.trim().orEmpty()
        if (t.isEmpty() || t.equals("same", ignoreCase = true)) return "same"
        if (t.equals("default", ignoreCase = true)) return "default"
        if (".." in t || '/' in t || '\\' in t || '\u0000' in t || ':' in t || '%' in t) return "same"
        return if (FONT_NAME_RE.matches(t)) t else "same"
    }

    fun sanitizeEffect(raw: String?): String {
        val t = raw?.trim()?.lowercase().orEmpty()
        return if (t in EFFECTS) t else "box"
    }

    fun sanitizeParticles(raw: String?): String {
        val t = raw?.trim()?.lowercase().orEmpty()
        return if (t in PARTICLES) t else "none"
    }

    fun sanitizeSentEffect(raw: String?): String {
        val t = raw?.trim()?.lowercase().orEmpty()
        return if (t in SENT_EFFECTS) t else "none"
    }

    fun sanitizePlate(raw: String?): String {
        val t = raw?.trim()?.lowercase().orEmpty()
        return if (t in PLATES) t else "dark"
    }

    fun sanitizeEngine(raw: String?): String {
        val t = raw?.trim()?.lowercase().orEmpty()
        return if (t in ENGINES) t else "auto"
    }

    fun sanitizeBoxColor(raw: String?): String {
        val t = raw?.trim().orEmpty()
        if (t.isEmpty()) return ""
        return if (HEX_COLOR_RE.matches(t)) t.lowercase() else ""
    }

    fun isValidHexColor(raw: String?): Boolean {
        val t = raw?.trim().orEmpty()
        return t.isEmpty() || HEX_COLOR_RE.matches(t)
    }

    fun sanitizeBoxAlpha(raw: Int): Int =
        when {
            raw < 0 -> -1
            raw > 100 -> 100
            else -> raw
        }

    fun sanitizeBoxAlphaDouble(raw: Double?): Int {
        if (raw == null || raw.isNaN() || raw.isInfinite()) return -1
        return sanitizeBoxAlpha(raw.roundToInt())
    }

    fun parseHexRgb(hex: String, fallbackRgb: Long = 0x000000L): Long {
        val clean = sanitizeBoxColor(hex)
        if (clean.isEmpty()) return fallbackRgb
        return clean.substring(1).toLongOrNull(16) ?: fallbackRgb
    }

    /** Returns Pair(rgb24Long, alpha0to1) matching YtColorSubs overlay.js resolveBoxSpec(). */
    fun resolveBoxSpec(
        colorRaw: String,
        alphaRaw: Int,
        plate: String,
    ): Pair<Long, Float> {
        val plateA =
            when (sanitizePlate(plate)) {
                "darker" -> 0.92f
                "light" -> 0.47f
                "none" -> 0f
                else -> 0.77f
            }
        val cleanA = sanitizeBoxAlpha(alphaRaw)
        val hasAlpha = cleanA >= 0
        val alpha = if (hasAlpha) (cleanA / 100f).coerceIn(0f, 1f) else plateA
        val cleanHex = sanitizeBoxColor(colorRaw)
        val rgb =
            when {
                cleanHex.isNotEmpty() -> parseHexRgb(cleanHex, 0x000000L)
                hasAlpha -> 0x000000L
                else -> PLATE_RGB
            }
        return rgb to alpha
    }

    fun clampScale(v: Double): Double {
        if (v.isNaN() || v.isInfinite()) return 1.0
        val c = v.coerceIn(MIN_SCALE, MAX_SCALE)
        return (c * 100.0).roundToInt() / 100.0
    }

    fun clampSentScale(v: Double): Double {
        if (v.isNaN() || v.isInfinite()) return DEFAULT_SENT_SCALE
        val c = v.coerceIn(MIN_SENT_SCALE, MAX_SENT_SCALE)
        return (c * 100.0).roundToInt() / 100.0
    }

    fun clampFlipMs(v: Int): Int = v.coerceIn(MIN_FLIP_MS, MAX_FLIP_MS)

    fun isSupportedFontFile(name: String?): Boolean {
        if (name.isNullOrEmpty()) return false
        if (".." in name || '/' in name || '\\' in name || '\u0000' in name || ':' in name || '%' in name) return false
        return FONT_FILE_RE.matches(name)
    }

    fun plateAlpha(plate: String): Int =
        when (sanitizePlate(plate)) {
            "darker" -> 235
            "light" -> 120
            "none" -> 0
            else -> 196
        }

    fun plateColorArgb(plate: String): Long = (plateAlpha(plate).toLong() shl 24) or PLATE_RGB

    fun palColorArgb(idx: Int): Long = if (idx < 0) FALLBACK_COLOR else PALETTE[idx % PALETTE.size]

    fun baseFontSize(videoHeight: Float, scale: Double): Float {
        val fs = videoHeight * 0.056f * clampScale(scale).toFloat()
        return fs.coerceIn(12f, 92f)
    }

    /** Aspect-aware font size matching PC YtColorSubs v1.19 & S10 jtube-559 (keeps 1:1/tall videos proportional to width). */
    fun baseFontSize(
        videoWidth: Float,
        videoHeight: Float,
        scale: Double,
    ): Float {
        if (videoWidth <= 0f || videoHeight <= 0f) return baseFontSize(videoHeight, scale)
        val effH = min(videoHeight, max(videoWidth * 0.5625f, min(videoHeight * 0.42f, videoWidth * 0.85f)))
        return baseFontSize(effH, scale)
    }

    fun clampWordLineHeight(
        fs: Float,
        rawHeight: Float,
    ): Float = max(fs * 1.06f, min(rawHeight, fs * 1.24f))

    fun clampGlossLineHeight(
        glossFs: Float,
        rawHeight: Float,
    ): Float = max(glossFs * 1.05f, min(rawHeight, glossFs * 1.22f))

    fun clampSentLineHeight(
        sentFs: Float,
        rawHeight: Float,
    ): Float = max(sentFs * 1.14f, min(rawHeight, sentFs * 1.32f))

    fun compactHeightCapPx(
        areaH: Float,
        scale: Double,
    ): Float {
        val capPct = min(0.46f, 0.30f * max(1f, clampScale(scale).toFloat()))
        return max(0f, areaH * capPct)
    }

    fun fitFontSizeForHeight(
        baseFs: Float,
        curHeight: Float,
        areaH: Float,
        scale: Double,
    ): Float {
        val capH = compactHeightCapPx(areaH, scale)
        if (curHeight > capH && baseFs > 12f) {
            val ratio = max(0.68f, capH / max(1f, curHeight))
            val fitFs = max(12f, baseFs * ratio)
            if (fitFs < baseFs - 0.5f) return fitFs
        }
        return baseFs
    }

    data class PrevBoxAlphas(
        val plateAlpha: Float,
        val lyricBoxAlpha: Float,
        val sentBoxAlpha: Float,
        val sentTextFade: Float,
    )

    /**
     * Computes outer plate, split-box, and sentence-text fades so back-to-back cues (isPrev && hasCur)
     * drop outgoing box/plate backgrounds immediately to 0 (never stacking two 55% black boxes),
     * while gaps (!hasCur) preserve the full 0.65 s sentence/box tail and smoothstep word dissolve.
     */
    fun resolvePrevOverlayFades(
        effect: String,
        effT: Double,
        cueStart: Double,
        cueEnd: Double,
        isPrev: Boolean,
        hasCur: Boolean,
        isSplitBoxes: Boolean,
    ): PrevBoxAlphas {
        val fx = sanitizeEffect(effect)
        val isNeonHearts = fx == "neon_hearts"
        val isNeonDust = fx == "neon_dust" || fx == "neon_dust_nospin"
        val isFlipFade = fx == "flip"
        val isFlipOut = fx == "flip_out"
        val lineFade =
            when {
                isFlipFade || isFlipOut -> flipLineFade(effT, cueStart, cueEnd)
                isNeonHearts -> if (effT > cueEnd) (1.0 - ((effT - cueEnd) / EXIT_WAVE_DUR).coerceIn(0.0, 1.0)).toFloat() else 1f
                else -> 1f
            }
        val plateIn = if (isFlipFade || isNeonHearts || isNeonDust) flipPlateFadeIn(effT, cueStart) else 1f
        val dropPrevBox = isPrev && hasCur && (isNeonHearts || isNeonDust)
        val dustTailSent =
            if (isPrev && isNeonDust) {
                val tailDur = if (hasCur) DUST_SENT_TAIL_OVERLAP_S else DUST_SENT_TAIL_GAP_S
                dustWordAlpha(((effT - cueEnd) / tailDur).coerceIn(0.0, 1.0))
            } else {
                1f
            }
        val plateFade =
            when {
                dropPrevBox -> 0f
                isPrev && isNeonDust -> dustTailSent
                else -> plateIn * lineFade
            }
        val sentTextFade =
            when {
                isPrev && isNeonDust -> dustTailSent
                isPrev ->
                    if (hasCur) {
                        max(0.0, 1.0 - ((effT - cueEnd) / 0.12).coerceIn(0.0, 1.0)).toFloat()
                    } else {
                        max(0.0, 1.0 - ((effT - cueEnd) / 0.55).coerceIn(0.0, 1.0)).toFloat()
                    }
                isNeonHearts || isNeonDust -> if (isSplitBoxes) plateIn else 1f
                isFlipFade -> flipSentFadeIn(effT, cueStart) * lineFade
                isFlipOut -> (if (isSplitBoxes) plateIn else 1f) * lineFade
                else -> 1f
            }
        val sentBoxFade = if (dropPrevBox) 0f else sentTextFade
        return PrevBoxAlphas(
            plateAlpha = if (isSplitBoxes) 0f else plateFade,
            lyricBoxAlpha = if (isSplitBoxes) plateFade else 0f,
            sentBoxAlpha = if (isSplitBoxes) sentBoxFade else 0f,
            sentTextFade = sentTextFade,
        )
    }

    fun effectLabel(effect: String): String {
        val idx = EFFECTS.indexOf(sanitizeEffect(effect))
        return EFFECT_LABELS.getOrElse(idx) { EFFECT_LABELS[0] }
    }

    fun plateLabel(plate: String): String {
        val idx = PLATES.indexOf(sanitizePlate(plate))
        return PLATE_LABELS.getOrElse(idx) { PLATE_LABELS[0] }
    }

    fun engineLabel(engine: String): String {
        val idx = ENGINES.indexOf(sanitizeEngine(engine))
        return ENGINE_LABELS.getOrElse(idx) { ENGINE_LABELS[0] }
    }

    fun parseStyleJson(text: String?): StyleSettings {
        if (text.isNullOrBlank()) return DEFAULT
        return runCatching {
            val m = Json.parseToJsonElement(text).jsonObject
            val font = (m["font"] as? JsonPrimitive)?.content ?: "default"
            val effect = (m["effect"] as? JsonPrimitive)?.content ?: "box"
            val glow = (m["glow"] as? JsonPrimitive)?.booleanOrNull ?: false
            val plate = (m["plate"] as? JsonPrimitive)?.content ?: "dark"
            val scale = (m["font_scale"] as? JsonPrimitive)?.doubleOrNull ?: 1.0
            val flipMs = (m["flip_ms"] as? JsonPrimitive)?.doubleOrNull?.roundToInt() ?: 580
            val engine = ((m["engine"] ?: m["style_engine"]) as? JsonPrimitive)?.content ?: "auto"
            val particles = (m["particles"] as? JsonPrimitive)?.content ?: "none"
            val sentFont = (m["sent_font"] as? JsonPrimitive)?.content ?: "default"
            val sentEffect = (m["sent_effect"] as? JsonPrimitive)?.content ?: "none"
            val sentScale = (m["sent_scale"] as? JsonPrimitive)?.doubleOrNull ?: DEFAULT_SENT_SCALE
            val lyricBoxColor = (m["lyric_box_color"] as? JsonPrimitive)?.content.orEmpty()
            val lyricBoxAlpha = sanitizeBoxAlphaDouble((m["lyric_box_alpha"] as? JsonPrimitive)?.takeIf { it.booleanOrNull == null }?.doubleOrNull)
            val sentBoxColor = (m["sent_box_color"] as? JsonPrimitive)?.content.orEmpty()
            val sentBoxAlpha = sanitizeBoxAlphaDouble((m["sent_box_alpha"] as? JsonPrimitive)?.takeIf { it.booleanOrNull == null }?.doubleOrNull)
            StyleSettings(
                font, effect, glow, plate, scale, flipMs, engine,
                particles, sentFont, sentEffect, sentScale,
                lyricBoxColor, lyricBoxAlpha, sentBoxColor, sentBoxAlpha,
            ).clean()
        }.getOrDefault(DEFAULT)
    }

    fun loadStyle(): StyleSettings = parseStyleJson(Settings.shared.settings.getStringOrNull(STYLE_PREF_KEY))

    fun saveStyle(style: StyleSettings) {
        Settings.shared.settings.putString(STYLE_PREF_KEY, style.clean().toJson())
    }

    fun sanitizePresetName(raw: String?): String =
        raw
            ?.trim()
            ?.replace(Regex("[\\u0000-\\u001F]"), "")
            ?.replace(Regex("\\s+"), " ")
            ?.take(32)
            .orEmpty()

    fun isBuiltinPresetName(name: String): Boolean = BUILTIN_PRESETS.any { it.name.equals(name.trim(), ignoreCase = true) }

    fun serializePresetsJson(custom: List<StylePreset>): String {
        val items =
            custom
                .filter { !it.builtin }
                .take(MAX_CUSTOM_PRESETS)
                .joinToString(",") { p ->
                    val nm = escapeJson(sanitizePresetName(p.name))
                    """{"name":"$nm","style":${p.style.clean().toJson()}}"""
                }
        return "[$items]"
    }

    fun parsePresetsJson(text: String?): List<StylePreset> {
        if (text.isNullOrBlank()) return emptyList()
        return runCatching {
            val arr = Json.parseToJsonElement(text).jsonArray
            val out = ArrayList<StylePreset>(arr.size)
            val seen = HashSet<String>()
            for (el in arr) {
                val obj = el as? JsonObject ?: continue
                val name = sanitizePresetName(obj["name"].asStr())
                if (name.isEmpty() || isBuiltinPresetName(name)) continue
                val key = name.lowercase()
                if (!seen.add(key)) continue
                val styleEl = obj["style"] as? JsonObject ?: continue
                val st = parseStyleJson(styleEl.toString())
                out += StylePreset(name = name, style = st, builtin = false)
                if (out.size >= MAX_CUSTOM_PRESETS) break
            }
            out
        }.getOrDefault(emptyList())
    }

    fun loadPresets(): List<StylePreset> =
        BUILTIN_PRESETS + parsePresetsJson(Settings.shared.settings.getStringOrNull(PRESETS_PREF_KEY))

    fun savePreset(name: String, style: StyleSettings): List<StylePreset> {
        val cleanName = sanitizePresetName(name)
        if (cleanName.isEmpty() || isBuiltinPresetName(cleanName)) return loadPresets()
        val existing = parsePresetsJson(Settings.shared.settings.getStringOrNull(PRESETS_PREF_KEY)).toMutableList()
        val idx = existing.indexOfFirst { it.name.equals(cleanName, ignoreCase = true) }
        val entry = StylePreset(name = cleanName, style = style.clean(), builtin = false)
        if (idx >= 0) {
            existing[idx] = entry
        } else {
            if (existing.size >= MAX_CUSTOM_PRESETS) existing.removeAt(0)
            existing += entry
        }
        Settings.shared.settings.putString(PRESETS_PREF_KEY, serializePresetsJson(existing))
        return BUILTIN_PRESETS + existing
    }

    fun deletePreset(name: String): List<StylePreset> {
        val cleanName = sanitizePresetName(name)
        if (cleanName.isEmpty() || isBuiltinPresetName(cleanName)) return loadPresets()
        val filtered =
            parsePresetsJson(Settings.shared.settings.getStringOrNull(PRESETS_PREF_KEY))
                .filterNot { it.name.equals(cleanName, ignoreCase = true) }
        Settings.shared.settings.putString(PRESETS_PREF_KEY, serializePresetsJson(filtered))
        return BUILTIN_PRESETS + filtered
    }

    fun matchingPresetName(
        style: StyleSettings,
        presets: List<StylePreset>,
        rawLang: String = "",
    ): String? {
        val clean = style.clean()
        val nl = normalizeLang(rawLang)
        for (p in presets) {
            if (nl.isNotEmpty() && presetForLang(p, nl).style.clean() == clean) return p.name
            if (p.style.clean() == clean) return p.name
        }
        return null
    }

    // ------------------------------------------------------------------ scoped style overrides (style_scopes.json)

    fun normalizeLang(raw: String?): String {
        if (raw.isNullOrBlank()) return ""
        val s = raw.trim().lowercase().replace('_', '-')
        val primary = s.substringBefore('-').trim()
        if (primary in BAD_LANGS || !LANG_CODE_RE.matches(primary)) return ""
        return primary
    }

    fun isValidVideoId(raw: String?): Boolean = raw != null && VIDEO_ID_RE.matches(raw)

    /** Default 'Apply to:' scope: Same language when detected, else All videos. */
    fun defaultScope(rawLang: String?): String = if (normalizeLang(rawLang).isEmpty()) SCOPE_ALL else SCOPE_LANG

    data class Scopes(
        val byLang: Map<String, StyleSettings> = emptyMap(),
        val byVideo: Map<String, StyleSettings> = emptyMap(),
    ) {
        fun hasLangOverrides(): Boolean = byLang.isNotEmpty()

        fun hasLangLive(): Boolean = byLang.values.any { it.usesLive() }

        fun hasVideoLive(videoId: String?): Boolean =
            if (isValidVideoId(videoId)) byVideo[videoId]?.usesLive() == true else false

        fun withOverride(
            scope: String,
            videoId: String?,
            rawLang: String?,
            style: StyleSettings,
        ): Scopes {
            val clean = style.clean()
            return when (scope) {
                SCOPE_LANG -> {
                    val nl = normalizeLang(rawLang)
                    if (nl.isEmpty()) this else copy(byLang = LinkedHashMap(byLang).apply { put(nl, clean) })
                }
                SCOPE_VIDEO -> {
                    if (!isValidVideoId(videoId)) {
                        this
                    } else {
                        copy(byVideo = LinkedHashMap(byVideo).apply { put(videoId!!, clean) })
                    }
                }
                else -> this
            }
        }

        fun withoutOverride(
            scope: String?,
            videoId: String?,
            rawLang: String?,
        ): Scopes {
            val sc = scope?.trim()?.lowercase().orEmpty()
            val nl = normalizeLang(rawLang)
            val validVid = isValidVideoId(videoId)
            val target =
                if (sc.isEmpty() || sc == "auto") {
                    when {
                        validVid && byVideo.containsKey(videoId) -> SCOPE_VIDEO
                        nl.isNotEmpty() && byLang.containsKey(nl) -> SCOPE_LANG
                        else -> return this
                    }
                } else {
                    sc
                }
            return when {
                target == SCOPE_VIDEO && validVid && byVideo.containsKey(videoId) ->
                    copy(byVideo = LinkedHashMap(byVideo).apply { remove(videoId) })
                target == SCOPE_LANG && nl.isNotEmpty() && byLang.containsKey(nl) ->
                    copy(byLang = LinkedHashMap(byLang).apply { remove(nl) })
                else -> this
            }
        }

        companion object {
            val EMPTY = Scopes()
        }
    }

    data class ResolvedStyle(
        val settings: StyleSettings,
        val scope: String,
        val key: String,
        val lang: String,
        val videoId: String,
        val hasVideoOverride: Boolean,
        val hasLangOverride: Boolean,
    ) {
        fun label(): String =
            when (scope) {
                SCOPE_VIDEO -> "This video"
                SCOPE_LANG -> "Language ($key)"
                else -> "All videos"
            }

        fun badgeText(): String = "Active: ${label()}"
    }

    /** Priority: This video (by_video) > Same language (by_lang) > All videos (global). */
    fun resolveStyle(
        global: StyleSettings,
        scopes: Scopes,
        videoId: String?,
        rawLang: String?,
    ): ResolvedStyle {
        val base = global.clean()
        val vid = if (isValidVideoId(videoId)) videoId!! else ""
        val nl = normalizeLang(rawLang)
        val hasVid = vid.isNotEmpty() && scopes.byVideo.containsKey(vid)
        val hasLang = nl.isNotEmpty() && scopes.byLang.containsKey(nl)
        if (hasVid) {
            return ResolvedStyle(scopes.byVideo.getValue(vid), SCOPE_VIDEO, vid, nl, vid, true, hasLang)
        }
        if (hasLang) {
            return ResolvedStyle(scopes.byLang.getValue(nl), SCOPE_LANG, nl, nl, vid, false, true)
        }
        if (nl.isNotEmpty() && base == PRESET_NEON_DUST_NOSPIN.style.clean()) {
            return ResolvedStyle(presetForLang(PRESET_NEON_DUST_NOSPIN, nl).style, SCOPE_ALL, "", nl, vid, false, false)
        }
        return ResolvedStyle(base, SCOPE_ALL, "", nl, vid, false, false)
    }

    fun parseScopesJson(text: String?): Scopes {
        if (text.isNullOrBlank()) return Scopes.EMPTY
        return runCatching {
            val cleaned = text.trimStart('\uFEFF')
            val root = Json.parseToJsonElement(cleaned).jsonObject
            val byLang = LinkedHashMap<String, StyleSettings>()
            (root["by_lang"] as? JsonObject)?.forEach { (k, v) ->
                val code = normalizeLang(k)
                val obj = v as? JsonObject ?: return@forEach
                if (code.isNotEmpty()) byLang[code] = parseStyleJson(obj.toString())
            }
            val byVideo = LinkedHashMap<String, StyleSettings>()
            (root["by_video"] as? JsonObject)?.forEach { (k, v) ->
                val obj = v as? JsonObject ?: return@forEach
                if (isValidVideoId(k)) byVideo[k] = parseStyleJson(obj.toString())
            }
            Scopes(byLang = byLang, byVideo = byVideo)
        }.getOrDefault(Scopes.EMPTY)
    }

    fun scopesToJson(scopes: Scopes): String {
        val langEntries =
            scopes.byLang.entries.joinToString(",") { (k, v) ->
                "\"${escapeJson(k)}\":${v.clean().toJson()}"
            }
        val vidEntries =
            scopes.byVideo.entries.joinToString(",") { (k, v) ->
                "\"${escapeJson(k)}\":${v.clean().toJson()}"
            }
        return """{"version":1,"by_lang":{$langEntries},"by_video":{$vidEntries}}"""
    }

    fun loadScopes(): Scopes {
        val raw = runCatching { (scopesReaderOverride ?: ::ytReadStyleScopesFile)() }.getOrNull()
        return parseScopesJson(raw)
    }

    fun saveScopes(scopes: Scopes): Boolean {
        val json = scopesToJson(scopes)
        return runCatching { (scopesWriterOverride ?: ::ytWriteStyleScopesFileAtomic)(json) }.getOrDefault(false)
    }

    // ------------------------------------------------------------------ Effects math (14 effects)

    class EffectState {
        var active = false
        var upcoming = false
        var done = false
        var flipping = false
        var rotYDeg = 0f
        var rotXDeg = 0f
        var scale = 1f
        var translateYEm = 0f
        var opacity = 1f
        var karaokePct = 0f
        var visibleChars = -1
        var showCaret = false
        var bloom = 1f
        var coreAlpha = 1f

        fun reset() {
            active = false
            upcoming = false
            done = false
            flipping = false
            rotYDeg = 0f
            rotXDeg = 0f
            scale = 1f
            translateYEm = 0f
            opacity = 1f
            karaokePct = 0f
            visibleChars = -1
            showCaret = false
            bloom = 1f
            coreAlpha = 1f
        }
    }

    data class SentEffectState(
        val opacity: Float = 1f,
        val scale: Float = 1f,
        val translateYEm: Float = 0f,
        val rotXDeg: Float = 0f,
        /** For fade_lr: edge fraction in 0..118 (percent), or >= 118 when fully revealed. */
        val revealEdgePct: Float = 118f,
        /** For typewriter: -1 means show all characters. */
        val visibleChars: Int = -1,
    )

    fun flipLineFade(t: Double, cueStart: Double, cueEnd: Double): Float {
        val cueDur = cueEnd - cueStart
        if (cueDur <= 0.35) return 1f
        val fadeOutSec = min(0.22, cueDur * 0.25)
        if (t > cueEnd - fadeOutSec) {
            return ((cueEnd - t) / fadeOutSec).coerceIn(0.0, 1.0).toFloat()
        }
        return 1f
    }

    fun flipPlateFadeIn(t: Double, cueStart: Double): Float = ((t - cueStart) / 0.18).coerceIn(0.0, 1.0).toFloat()

    fun flipSentFadeIn(t: Double, cueStart: Double): Float = ((t - cueStart) / 0.25).coerceIn(0.0, 1.0).toFloat()

    fun flipWordAlpha(p: Double): Float {
        val fp = (p / 0.55).coerceIn(0.0, 1.0)
        return (fp * (2.0 - fp)).toFloat()
    }

    fun flipOutAlpha(p: Double): Float {
        val fp = (p / 0.85).coerceIn(0.0, 1.0)
        return (1.0 - fp * fp).toFloat()
    }

    fun dustSmoothstep(p: Double): Double {
        val s = p.coerceIn(0.0, 1.0)
        return s * s * (3.0 - 2.0 * s)
    }

    fun dustWordAlpha(p: Double): Float = (1.0 - dustSmoothstep(p)).toFloat()

    fun dustFadeDur(
        syllDur: Double,
        flipMs: Int,
    ): Double {
        val base = (0.92 + max(0.12, syllDur) * 0.45).coerceIn(0.95, 1.20)
        if (abs(flipMs - 580) < 1) return base
        return (base * (flipMs.toDouble() / 580.0)).coerceIn(0.55, 2.00)
    }

    fun neonFlipDur(syllDur: Double, flipMs: Int): Double {
        val base = max(0.12, syllDur).let { (it * 1.4).coerceIn(0.35, 0.56) }
        if (abs(flipMs - 580) < 1) return base
        return (base * (flipMs.toDouble() / 580.0)).coerceIn(0.25, 1.2)
    }

    fun syllWaveStart(cueEnd: Double, si: Int, totalSylls: Int): Double {
        val frac = if (totalSylls > 1) si.toDouble() / (totalSylls - 1).toDouble() else 0.0
        return cueEnd + frac * (EXIT_WAVE_DUR - SYLL_FADE_OUT_DUR)
    }

    fun hash01(a: Int, b: Int, c: Int): Double {
        var x = (a * 374761393) + (b * 668265263) + (c * 2147483647)
        x = (x xor (x ushr 13)) * 1274126177
        val u = (x xor (x ushr 16)).toLong() and 0xFFFFFFFFL
        return u.toDouble() / 4294967296.0
    }

    fun dustCountForSyll(cueIdx: Int, syllIdx: Int): Int =
        DUST_PER_SYLL_MIN + (hash01(cueIdx, syllIdx, 77) * (DUST_PER_SYLL_MAX - DUST_PER_SYLL_MIN + 1)).toInt()

    fun dustDissolveDur(effect: String, syllDur: Double, flipMs: Int): Double =
        when (sanitizeEffect(effect)) {
            "neon_dust", "neon_dust_nospin" -> dustFadeDur(max(0.12, syllDur), flipMs)
            "flip_out" -> (flipMs / 1000.0).coerceIn(0.25, 1.2)
            else -> max(0.28, min(0.65, syllDur))
        }

    fun computeSentEffect(
        sentEffect: String,
        effT: Double,
        cueStart: Double,
        cueEnd: Double,
        totalCodePoints: Int,
    ): SentEffectState {
        val cueDur = max(0.4, cueEnd - cueStart)
        return when (sanitizeSentEffect(sentEffect)) {
            "fade_lr" -> {
                val revDur = max(0.5, cueDur * 0.78)
                val revP = ((effT - cueStart) / revDur).coerceIn(0.0, 1.0).toFloat()
                SentEffectState(
                    opacity = if (revP <= 0f) 0f else 1f,
                    revealEdgePct = if (revP >= 0.999f) 118f else revP * 118f,
                )
            }
            "fade" -> {
                val p = ((effT - cueStart) / 0.45).coerceIn(0.0, 1.0).toFloat()
                SentEffectState(opacity = p)
            }
            "pop" -> {
                val p = ((effT - cueStart) / 0.38).coerceIn(0.0, 1.0)
                val sc = if (p < 0.6) 0.85 + (p / 0.6) * 0.19 else 1.04 - ((p - 0.6) / 0.4) * 0.04
                SentEffectState(
                    opacity = min(1.0, p * 1.4).toFloat(),
                    scale = if (p >= 0.999) 1f else sc.toFloat(),
                )
            }
            "slide" -> {
                val p = ((effT - cueStart) / 0.38).coerceIn(0.0, 1.0)
                val ease = 1.0 - (1.0 - p) * (1.0 - p)
                SentEffectState(
                    opacity = ease.toFloat(),
                    translateYEm = if (p >= 0.999) 0f else ((1.0 - ease) * 0.45).toFloat(),
                )
            }
            "typewriter" -> {
                val revDur = max(0.5, cueDur * 0.72)
                val p = ((effT - cueStart) / revDur).coerceIn(0.0, 1.0)
                val count = if (p <= 0.0) 0 else min(totalCodePoints, max(1, ceil(totalCodePoints * p).toInt()))
                SentEffectState(visibleChars = count)
            }
            "flip" -> {
                val p = ((effT - cueStart) / 0.42).coerceIn(0.0, 1.0)
                SentEffectState(
                    opacity = min(1.0, p * 1.35).toFloat(),
                    rotXDeg = if (p >= 0.999) 0f else ((1.0 - p) * 90.0).toFloat(),
                )
            }
            else -> SentEffectState()
        }
    }

    fun computeEffect(
        out: EffectState,
        effect: String,
        t: Double,
        s: Double,
        e: Double,
        wordIndex: Int,
        totalCodePoints: Int,
        flipMs: Int,
        cueStart: Double = s,
        cueEnd: Double = max(e, s + 10.0),
        syllIndex: Int = wordIndex,
        totalSyllables: Int = 1,
    ) {
        out.reset()
        val fx = sanitizeEffect(effect)
        val durW = max(0.12, e - s)
        val upcoming = t < s
        val done = t >= e
        val active = !upcoming && !done
        out.upcoming = upcoming
        out.done = done
        out.active = active

        when (fx) {
            "flip" -> {
                val flipSec = (flipMs / 1000.0).coerceIn(0.25, 1.2)
                val lineFade = flipLineFade(t, cueStart, cueEnd)
                when {
                    upcoming -> out.opacity = 0f
                    t < s + flipSec -> {
                        val p = ((t - s) / flipSec).coerceIn(0.0, 1.0)
                        out.rotYDeg = (p * 360.0).toFloat()
                        out.opacity = flipWordAlpha(p) * lineFade
                        out.flipping = true
                    }
                    else -> out.opacity = lineFade
                }
            }
            "flip_out" -> {
                val flipSec = (flipMs / 1000.0).coerceIn(0.25, 1.2)
                val lineFade = flipLineFade(t, cueStart, cueEnd)
                when {
                    upcoming -> out.opacity = 1f
                    t < s + flipSec -> {
                        val p = ((t - s) / flipSec).coerceIn(0.0, 1.0)
                        out.rotYDeg = (p * 360.0).toFloat()
                        out.opacity = (flipOutAlpha(p) * lineFade).coerceIn(0f, 1f)
                        out.flipping = true
                    }
                    else -> out.opacity = 0f
                }
            }
            "neon_hearts" -> {
                val dFlip = neonFlipDur(durW, flipMs)
                val waveStart = syllWaveStart(cueEnd, syllIndex, totalSyllables)
                val fadeOut = if (t <= waveStart) 1.0 else 1.0 - ((t - waveStart) / SYLL_FADE_OUT_DUR).coerceIn(0.0, 1.0)
                val isFlipping = t >= s && t < s + dFlip && fadeOut > 0.01
                out.opacity = fadeOut.toFloat()
                out.flipping = isFlipping
                out.active = t >= s && t < e && fadeOut > 0.01
                if (isFlipping) {
                    val pFlip = ((t - s) / dFlip).coerceIn(0.0, 1.0)
                    val deg = pFlip * 360.0
                    out.rotYDeg = deg.toFloat()
                    out.bloom = (1.0 + 0.35 * sin(pFlip * PI)).toFloat()
                    val edge = abs(sin(deg * PI / 180.0))
                    out.coreAlpha = (1.0 - 0.32 * edge).toFloat()
                }
            }
            "neon_dust", "neon_dust_nospin" -> {
                val noSpin = fx == "neon_dust_nospin"
                val dFlip = neonFlipDur(durW, flipMs)
                val dFade = dustFadeDur(durW, flipMs)
                val started = t >= s
                val isDone = t >= s + dFade
                val isFlipping = started && !isDone
                out.flipping = isFlipping
                out.active = started && t < e
                out.done = isDone
                when {
                    isFlipping -> {
                        if (t < s + dFlip) {
                            val pFlip = ((t - s) / dFlip).coerceIn(0.0, 1.0)
                            out.bloom = (1.0 + 0.35 * sin(pFlip * PI)).toFloat()
                            if (!noSpin) {
                                val deg = pFlip * 360.0
                                out.rotYDeg = deg.toFloat()
                                val edge = abs(sin(deg * PI / 180.0))
                                out.coreAlpha = (1.0 - 0.32 * edge).toFloat()
                            }
                        }
                        val pFade = ((t - s) / dFade).coerceIn(0.0, 1.0)
                        out.opacity = dustWordAlpha(pFade)
                    }
                    isDone -> out.opacity = 0f
                    else -> out.opacity = 1f
                }
            }
            "flip_spin", "flipx" -> {
                val flipSec = (flipMs / 1000.0).coerceIn(0.25, 1.2)
                if (t >= s && t < s + flipSec) {
                    val p = ((t - s) / flipSec).coerceIn(0.0, 1.0)
                    val deg = (p * 360.0).toFloat()
                    out.flipping = true
                    if (fx == "flip_spin") out.rotYDeg = deg else out.rotXDeg = deg
                }
            }
            "pop" -> {
                if (t >= s && t < s + 0.34) {
                    val p = (t - s) / 0.34
                    val sc =
                        when {
                            p < 0.35 -> 0.72 + (p / 0.35) * 0.56
                            p < 0.68 -> 1.28 - ((p - 0.35) / 0.33) * 0.34
                            else -> 0.94 + ((p - 0.68) / 0.32) * 0.08
                        }
                    out.scale = sc.toFloat()
                } else if (active) {
                    out.scale = 1.06f
                }
            }
            "bounce" -> {
                if (t >= s && t < s + 0.42) {
                    val p = (t - s) / 0.42
                    val y =
                        if (p < 0.4) {
                            -sin((p / 0.4) * PI) * 0.34
                        } else {
                            -sin(((p - 0.4) / 0.6) * PI) * 0.12
                        }
                    out.translateYEm = y.toFloat()
                }
            }
            "wave" -> {
                val phase = t * 5.2 - wordIndex * 0.75
                val amp = if (active) 0.2 else 0.12
                out.translateYEm = (sin(phase) * amp).toFloat()
            }
            "slide" -> {
                if (upcoming) {
                    out.translateYEm = 0.45f
                    out.opacity = 0.22f
                } else if (t < s + 0.28) {
                    val p = ((t - s) / 0.28).coerceIn(0.0, 1.0)
                    val ease = 1.0 - (1.0 - p) * (1.0 - p)
                    out.translateYEm = ((1.0 - ease) * 0.45).toFloat()
                    out.opacity = (0.22 + 0.78 * ease).toFloat()
                }
            }
            "fade" -> {
                if (upcoming) {
                    out.scale = 0.97f
                    out.opacity = 0.22f
                } else if (t < s + 0.28) {
                    val p = ((t - s) / 0.28).coerceIn(0.0, 1.0)
                    out.scale = (0.97 + 0.03 * p).toFloat()
                    out.opacity = (0.22 + 0.78 * p).toFloat()
                }
            }
            "karaoke" -> {
                out.karaokePct =
                    when {
                        upcoming -> 0f
                        done -> 100f
                        else -> (((t - s) / durW) * 100.0).coerceIn(0.0, 100.0).toFloat()
                    }
            }
            "typewriter" -> {
                when {
                    upcoming -> {
                        out.opacity = 0.08f
                        out.visibleChars = -1
                    }
                    done -> {
                        out.opacity = 1f
                        out.visibleChars = -1
                    }
                    else -> {
                        val p = ((t - s) / (durW * 0.85)).coerceIn(0.15, 1.0)
                        val count = max(1, ceil(totalCodePoints * p).toInt()).coerceAtMost(totalCodePoints)
                        out.visibleChars = count
                        out.showCaret = true
                    }
                }
            }
        }
    }

    /** Count Unicode code points (KMP-safe without java.lang.String.codePointCount). */
    fun codePointCount(s: String): Int {
        var count = 0
        var i = 0
        while (i < s.length) {
            if (i + 1 < s.length && s[i].isHighSurrogate() && s[i + 1].isLowSurrogate()) {
                i += 2
            } else {
                i += 1
            }
            count += 1
        }
        return count
    }

    fun sliceCodePoints(s: String, maxCodePoints: Int): String {
        if (maxCodePoints < 0) return s
        if (maxCodePoints == 0) return ""
        var count = 0
        var i = 0
        while (i < s.length && count < maxCodePoints) {
            if (i + 1 < s.length && s[i].isHighSurrogate() && s[i + 1].isLowSurrogate()) {
                i += 2
            } else {
                i += 1
            }
            count += 1
        }
        return s.substring(0, i)
    }

    fun splitCodePoints(s: String): List<String> {
        val out = ArrayList<String>(s.length)
        var i = 0
        while (i < s.length) {
            if (i + 1 < s.length && s[i].isHighSurrogate() && s[i + 1].isLowSurrogate()) {
                out += s.substring(i, i + 2)
                i += 2
            } else {
                out += s.substring(i, i + 1)
                i += 1
            }
        }
        return out
    }

    private fun normWord(str: String): String =
        buildString(str.length) {
            for (ch in str.lowercase()) {
                if (ch.isLetterOrDigit()) append(ch)
            }
        }

    /** Per-cue monotonic latch matching LiveSubsDrawable.java (prevents backward jitter re-triggering flips). */
    class PerCueLatch {
        private var latchCueIdx = -2
        private var latchT = -1e9

        fun reset() {
            latchCueIdx = -2
            latchT = -1e9
        }

        fun latch(cueIdx: Int, t: Double): Double {
            if (cueIdx != latchCueIdx || t < latchT - 0.60 || t > latchT + 2.0) {
                latchCueIdx = cueIdx
                latchT = t
                return t
            }
            if (t < latchT) return latchT
            latchT = t
            return t
        }
    }

    // ------------------------------------------------------------------ cues.json model + parser

    data class RawWord(
        val text: String,
        val norm: String,
        val start: Double,
        val end: Double,
    )

    data class Syllable(
        val text: String,
        val start: Double,
        val end: Double,
        val phraseIdx: Int,
        val colIdx: Int,
        val syllIdx: Int,
        val chars: List<String> = splitCodePoints(text),
        val charStartGlobal: Int = 0,
    )

    data class Token(
        val text: String,
        val gloss: String,
        val colIdx: Int,
        val start: Double,
        val end: Double,
        val codePoints: Int = codePointCount(text),
        val orig: String = text,
    )

    data class Span(
        val start: Int,
        val end: Int,
        val colIdx: Int,
    )

    data class Cue(
        val start: Double,
        val end: Double,
        val lang: String,
        val en: String,
        val vi: String,
        val tokens: List<Token>,
        val enSpans: List<Span>,
        val viSpans: List<Span>,
        val words: List<RawWord> = emptyList(),
    )

    /** Exact port of overlay.js splitPhraseSyllables(). */
    fun splitCueSyllables(cue: Cue, splitPhrases: Boolean): List<List<Syllable>> {
        val cueStart = cue.start
        val cueEnd = max(cueStart + 0.25, cue.end)
        val cueWords = if (splitPhrases) cue.words else emptyList()
        val totalSylls =
            cue.tokens.sumOf { tk ->
                if (splitPhrases) max(1, tk.text.trim().split(Regex("\\s+")).count { it.isNotEmpty() }) else 1
            }
        var cursor = 0
        var syllOffset = 0
        var globalSyllIdx = 0
        var globalCharIdx = 0
        val byPhrase = ArrayList<List<Syllable>>(cue.tokens.size)
        for ((phraseIdx, tk) in cue.tokens.withIndex()) {
            val parts =
                if (splitPhrases) {
                    tk.text.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
                } else {
                    listOf(tk.text)
                }
            if (parts.size <= 1) {
                if (cueWords.isNotEmpty()) {
                    val pn = normWord(parts.firstOrNull() ?: tk.text)
                    val on = normWord(tk.orig)
                    for (j in cursor until cueWords.size) {
                        if ((pn.isNotEmpty() && cueWords[j].norm == pn) || (on.isNotEmpty() && cueWords[j].norm == on)) {
                            cursor = j + 1
                            break
                        }
                    }
                }
                val chars = splitCodePoints(tk.text)
                byPhrase +=
                    listOf(
                        Syllable(
                            text = tk.text,
                            start = tk.start,
                            end = tk.end,
                            phraseIdx = phraseIdx,
                            colIdx = tk.colIdx,
                            syllIdx = globalSyllIdx++,
                            chars = chars,
                            charStartGlobal = globalCharIdx,
                        ),
                    )
                globalCharIdx += chars.count { it.isNotBlank() }
                syllOffset += 1
                continue
            }
            val origParts = tk.orig.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
            val origChars = splitCodePoints(tk.orig.trim())
            var matched: List<RawWord>? = null
            if (cueWords.size >= parts.size) {
                for (j in cursor..(cueWords.size - parts.size)) {
                    var ok = true
                    for (k in parts.indices) {
                        val wn = cueWords[j + k].norm
                        val pNorm = normWord(parts[k])
                        val oNorm = if (origParts.size == parts.size) normWord(origParts[k]) else ""
                        val cNorm = if (origChars.size == parts.size) normWord(origChars[k]) else ""
                        if (wn.isEmpty() || (wn != pNorm && (oNorm.isEmpty() || wn != oNorm) && (cNorm.isEmpty() || wn != cNorm))) {
                            ok = false
                            break
                        }
                    }
                    if (ok) {
                        matched = cueWords.subList(j, j + parts.size)
                        cursor = j + parts.size
                        break
                    }
                }
                if (matched == null && cueWords.size == totalSylls && syllOffset + parts.size <= cueWords.size) {
                    matched = cueWords.subList(syllOffset, syllOffset + parts.size)
                    cursor = syllOffset + parts.size
                }
            }
            val span = max(0.08 * parts.size, tk.end - tk.start)
            val list = ArrayList<Syllable>(parts.size)
            val m = matched
            if (m != null && m.size == parts.size && (m.last().end - m.first().start) > 0.04) {
                val ws0 = m.first().start
                val weLast = m.last().end
                val wSpan = weLast - ws0
                val tightlyAligned = abs(ws0 - tk.start) <= 0.08 && abs(weLast - tk.end) <= 0.08
                for (k in parts.indices) {
                    var s: Double
                    var e: Double
                    if (tightlyAligned) {
                        s = m[k].start.coerceIn(cueStart, cueEnd)
                        e = m[k].end.coerceIn(s + 0.04, max(cueEnd, s + 0.04))
                    } else {
                        val relS = ((m[k].start - ws0) / wSpan).coerceIn(0.0, 1.0)
                        val relE = ((m[k].end - ws0) / wSpan).coerceIn(relS, 1.0)
                        s = tk.start + span * relS
                        e = tk.start + span * relE
                    }
                    if (list.isNotEmpty() && s < list.last().start) s = list.last().start
                    if (e <= s) {
                        val nextS = if (k + 1 < parts.size) tk.start + span * ((k + 1).toDouble() / parts.size) else tk.end
                        e = max(s + 0.06, nextS)
                    }
                    val chars = splitCodePoints(parts[k])
                    list += Syllable(parts[k], s, e, phraseIdx, tk.colIdx, globalSyllIdx++, chars, globalCharIdx)
                    globalCharIdx += chars.count { it.isNotBlank() }
                }
            } else {
                for (k in parts.indices) {
                    val s = tk.start + span * (k.toDouble() / parts.size)
                    val e = tk.start + span * ((k + 1).toDouble() / parts.size)
                    val chars = splitCodePoints(parts[k])
                    list += Syllable(parts[k], s, e, phraseIdx, tk.colIdx, globalSyllIdx++, chars, globalCharIdx)
                    globalCharIdx += chars.count { it.isNotBlank() }
                }
            }
            byPhrase += list
            syllOffset += parts.size
        }
        return byPhrase
    }

    private fun dominantLang(counts: Map<String, Int>): String {
        var best = ""
        var bestN = -1
        for ((code, n) in counts) {
            if (n > bestN) {
                best = code
                bestN = n
            }
        }
        return best
    }

    class CueList(
        val cues: List<Cue>,
    ) {
        private val starts = DoubleArray(cues.size) { cues[it].start }
        val detectedLang: String

        init {
            val counts = LinkedHashMap<String, Int>()
            for (c in cues) {
                val nl = normalizeLang(c.lang)
                if (nl.isNotEmpty()) counts[nl] = (counts[nl] ?: 0) + 1
            }
            detectedLang = dominantLang(counts)
        }

        val size: Int get() = cues.size

        fun cueAt(t: Double): Int {
            var lo = 0
            var hi = starts.size - 1
            var at = -1
            while (lo <= hi) {
                val mid = (lo + hi) ushr 1
                if (starts[mid] <= t) {
                    at = mid
                    lo = mid + 1
                } else {
                    hi = mid - 1
                }
            }
            return if (at >= 0 && t < cues[at].end) at else -1
        }

        fun prevCueForOverlap(curIdx: Int, t: Double): Int {
            val maxTail = max(EXIT_WAVE_DUR + HEART_LINGER_S + HEART_FADE_OUT_S, DUST_MAX_TAIL_S)
            val cand =
                if (curIdx >= 0) {
                    if (curIdx > 0) curIdx - 1 else -1
                } else {
                    var lo = 0
                    var hi = starts.size - 1
                    var at = -1
                    while (lo <= hi) {
                        val mid = (lo + hi) ushr 1
                        if (starts[mid] <= t) {
                            at = mid
                            lo = mid + 1
                        } else {
                            hi = mid - 1
                        }
                    }
                    at
                }
            if (cand < 0) return -1
            val pc = cues[cand]
            val pe = max(pc.start + 0.25, pc.end)
            return if (t >= pe && t < pe + maxTail) cand else -1
        }
    }

    /** Exact port of ColourStyle.normalizeTokens(). */
    fun normalizeTokens(raw: List<Token>, cueStart: Double, cueEnd: Double): List<Token> {
        val n = raw.size
        if (n == 0) return raw
        val safeEnd = if (cueEnd > cueStart + 0.25) cueEnd else cueStart + 0.25
        val span = safeEnd - cueStart
        val allBad =
            raw.none { tk ->
                !tk.start.isNaN() && !tk.start.isInfinite() && tk.start >= cueStart - 0.05 && tk.start <= safeEnd + 0.05
            }
        if (allBad) {
            return raw.mapIndexed { i, tk ->
                val s = cueStart + span * (i.toDouble() / n)
                val e = cueStart + span * ((i + 1).toDouble() / n)
                tk.copy(start = s, end = e)
            }
        }
        val maxS = safeEnd - 0.04
        var prevS = -1e9
        val starts = DoubleArray(n)
        for (i in 0 until n) {
            var s = raw[i].start
            if (s.isNaN() || s.isInfinite()) s = cueStart + span * (i.toDouble() / n)
            if (s < cueStart) s = cueStart
            if (s < prevS) {
                s = prevS
            } else if (i > 0 && abs(s - prevS) < 0.001) {
                val step = min(0.05, max(0.0, (maxS - prevS) / max(2, n - i + 1)))
                s = prevS + step
            }
            if (s > maxS) s = max(cueStart, maxS)
            starts[i] = s
            prevS = s
        }
        return raw.mapIndexed { i, tk ->
            val s = starts[i]
            var e = tk.end
            if (e.isNaN() || e.isInfinite() || e <= s) {
                val nextS = if (i + 1 < n) starts[i + 1] else safeEnd
                e = if (nextS > s) nextS else min(safeEnd, s + 0.25)
            }
            if (e < s + 0.08) e = s + 0.08
            tk.copy(start = s, end = e)
        }
    }

    private fun JsonElement?.asStr(): String = (this as? JsonPrimitive)?.content.orEmpty()

    private fun JsonElement?.asNum(default: Double): Double = (this as? JsonPrimitive)?.doubleOrNull ?: default

    private fun parseSpans(arr: JsonArray?): List<Span> {
        if (arr == null) return emptyList()
        val out = ArrayList<Span>(arr.size)
        for (el in arr) {
            val row = el as? JsonArray ?: continue
            if (row.size < 3) continue
            val a = row[0].asNum(0.0).roundToInt()
            val b = row[1].asNum(0.0).roundToInt()
            val ci = row[2].asNum(-1.0).roundToInt()
            if (a >= 0 && b > a) out += Span(a, b, ci)
        }
        return out.sortedBy { it.start }
    }

    fun parseCuesJson(text: String): CueList {
        if (text.isBlank()) return CueList(emptyList())
        val cleaned = text.trimStart('\uFEFF')
        val root = runCatching { Json.parseToJsonElement(cleaned).jsonArray }.getOrNull() ?: return CueList(emptyList())
        val cues = ArrayList<Cue>(root.size)
        for (el in root) {
            val obj = el as? JsonObject ?: continue
            val start = obj["start"].asNum(0.0)
            val endRaw = obj["end"].asNum(0.0)
            val cueEnd = if (endRaw > start) endRaw else start + 1.0
            val src = obj["src"].asStr()
            val lang = obj["lang"].asStr()
            val en = obj["en"].asStr()
            val vi = obj["vi"].asStr()
            val col = obj["col"] as? JsonObject
            val tokArr = col?.get("tok") as? JsonArray
            val wordsArr = obj["words"] as? JsonArray
            val parsedWords =
                wordsArr?.mapNotNull { item ->
                    val row = item as? JsonArray ?: return@mapNotNull null
                    if (row.size < 3) return@mapNotNull null
                    val txt = row[2].asStr().trim()
                    val ws = row[0].asNum(Double.NaN)
                    val we = row[1].asNum(Double.NaN)
                    if (txt.isEmpty() || ws.isNaN() || we.isNaN()) return@mapNotNull null
                    RawWord(txt, normWord(txt), ws, we)
                }.orEmpty()
            val tokens: List<Token> =
                when {
                    tokArr != null && tokArr.isNotEmpty() -> {
                        val rawToks =
                            tokArr.mapNotNull { item ->
                                val row = item as? JsonArray ?: return@mapNotNull null
                                if (row.isEmpty()) return@mapNotNull null
                                val txt = row[0].asStr()
                                val orig = row.getOrNull(5).asStr().ifEmpty { txt }
                                Token(
                                    text = txt,
                                    gloss = row.getOrNull(1).asStr(),
                                    colIdx = row.getOrNull(2).asNum(-1.0).roundToInt(),
                                    start = row.getOrNull(3).asNum(Double.NaN),
                                    end = row.getOrNull(4).asNum(Double.NaN),
                                    orig = orig,
                                )
                            }
                        normalizeTokens(rawToks, start, cueEnd)
                    }
                    wordsArr != null && wordsArr.isNotEmpty() -> {
                        val rawWords =
                            wordsArr.mapIndexedNotNull { idx, item ->
                                val row = item as? JsonArray ?: return@mapIndexedNotNull null
                                if (row.size < 3) return@mapIndexedNotNull null
                                val txt = row[2].asStr().trim()
                                Token(
                                    text = txt,
                                    gloss = "",
                                    colIdx = idx,
                                    start = row[0].asNum(Double.NaN),
                                    end = row[1].asNum(Double.NaN),
                                    orig = txt,
                                )
                            }
                        normalizeTokens(rawWords, start, cueEnd)
                    }
                    src.isNotBlank() -> {
                        val parts = src.trim().split(Regex("\\s+"))
                        parts.mapIndexed { i, w ->
                            val s = start + (cueEnd - start) * (i.toDouble() / parts.size)
                            val e = start + (cueEnd - start) * ((i + 1).toDouble() / parts.size)
                            Token(w, "", i, s, e, orig = w)
                        }
                    }
                    else -> emptyList()
                }
            cues +=
                Cue(
                    start = start,
                    end = cueEnd,
                    lang = lang,
                    en = en,
                    vi = vi,
                    tokens = tokens,
                    enSpans = parseSpans(col?.get("en") as? JsonArray),
                    viSpans = parseSpans(col?.get("vi") as? JsonArray),
                    words = parsedWords,
                )
        }
        return CueList(cues)
    }

    fun resolveLook(prefLook: String?, videoMainLook: String?): String {
        val pref = prefLook?.trim()?.lowercase().orEmpty()
        if (pref.isNotEmpty() && pref != "auto") return pref
        val main = videoMainLook?.trim()?.lowercase().orEmpty()
        return main.ifEmpty { "en" }
    }

    // ------------------------------------------------------------------ fonts manifest & looks.json parsers

    data class FontFileEntry(
        val file: String,
        val url: String,
        val weight: String,
        val style: String,
        val size: Long = 0L,
    ) {
        val isVariable: Boolean get() = ' ' in weight.trim()
        val weightNum: Int get() = weight.trim().substringBefore(' ').toIntOrNull() ?: 400
    }

    data class FontFamilyEntry(
        val family: String,
        val category: String,
        val vi: Boolean,
        val files: List<FontFileEntry>,
    ) {
        fun regularFile(): FontFileEntry? =
            files.firstOrNull { !it.isVariable && it.weightNum < 600 }
                ?: files.firstOrNull { it.isVariable }
                ?: files.firstOrNull()

        fun boldFile(): FontFileEntry? =
            files.firstOrNull { !it.isVariable && it.weightNum >= 600 }
                ?: files.firstOrNull { it.isVariable }
                ?: files.firstOrNull()
    }

    data class FontManifest(
        val rev: String,
        val fonts: List<FontFamilyEntry>,
    )

    fun parseFontsManifest(text: String): FontManifest {
        val root = runCatching { Json.parseToJsonElement(text).jsonObject }.getOrNull() ?: return FontManifest("0:0", emptyList())
        val rev = root["rev"].asStr().ifEmpty { "0:0" }
        val arr = root["fonts"] as? JsonArray ?: return FontManifest(rev, emptyList())
        val out = ArrayList<FontFamilyEntry>(arr.size)
        for (el in arr) {
            val obj = el as? JsonObject ?: continue
            val family = sanitizeFont(obj["family"].asStr())
            if (family == "default") continue
            val category = obj["category"].asStr().ifEmpty { "custom" }
            val vi = (obj["vi"] as? JsonPrimitive)?.booleanOrNull ?: true
            val fArr = obj["files"] as? JsonArray ?: continue
            val files =
                fArr.mapNotNull { fe ->
                    val fo = fe as? JsonObject ?: return@mapNotNull null
                    val fname = fo["file"].asStr()
                    if (!isSupportedFontFile(fname)) return@mapNotNull null
                    val url = fo["url"].asStr().ifEmpty { "/colour/fonts/$fname" }
                    FontFileEntry(
                        file = fname,
                        url = url,
                        weight = fo["weight"].asStr().ifEmpty { "400" },
                        style = fo["style"].asStr().ifEmpty { "normal" },
                        size = (fo["size"] as? JsonPrimitive)?.content?.toLongOrNull() ?: 0L,
                    )
                }
            if (files.isNotEmpty()) out += FontFamilyEntry(family, category, vi, files)
        }
        return FontManifest(rev, out)
    }

    fun isValidFontMagic(bytes: ByteArray): Boolean {
        if (bytes.size < 12) return false
        val b0 = bytes[0].toInt() and 0xFF
        val b1 = bytes[1].toInt() and 0xFF
        val b2 = bytes[2].toInt() and 0xFF
        val b3 = bytes[3].toInt() and 0xFF
        val isTtf = (b0 == 0 && b1 == 1 && b2 == 0 && b3 == 0)
        val tag = "${b0.toChar()}${b1.toChar()}${b2.toChar()}${b3.toChar()}"
        return isTtf || tag == "true" || tag == "typ1" || tag == "OTTO"
    }

    data class LooksInfo(
        val main: String,
        val looks: List<String>,
        val absent: Map<String, String>,
    )

    fun parseLooksJson(text: String): LooksInfo? =
        runCatching {
            val obj = Json.parseToJsonElement(text).jsonObject
            val main = obj["main"].asStr().ifEmpty { COLOUR_LOOK_EN }
            val looks =
                (obj["looks"] as? JsonArray)
                    ?.mapNotNull { (it as? JsonPrimitive)?.content?.takeIf { l -> l in COLOUR_LOOKS } }
                    .orEmpty()
                    .distinct()
            val absent =
                (obj["absent"] as? JsonObject)
                    ?.entries
                    ?.associate { (k, v) -> k to (if (v is JsonPrimitive) v.content else v.toString()) }
                    .orEmpty()
            LooksInfo(main = main, looks = if (looks.isEmpty()) listOf(main) else looks, absent = absent)
        }.getOrNull()
}
