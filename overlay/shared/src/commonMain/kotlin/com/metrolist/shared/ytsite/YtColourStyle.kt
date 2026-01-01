package com.metrolist.shared.ytsite

import com.metrolist.shared.settings.Settings
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Pure Kotlin style settings, 11-effect animation math, per-cue monotonic latch,
 * cues.json parser, looks.json parser, and font manifest parser matching PC YtColorSubs
 * and S10 ColourStyle.java (541 + 541b).
 */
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

    val EFFECTS =
        listOf(
            "box", "flip", "flip_out", "flip_spin", "flipx", "pop", "bounce",
            "wave", "slide", "fade", "karaoke", "typewriter",
        )
    val EFFECT_LABELS =
        listOf(
            "Box (classic)", "Flip + fade (lyrics)", "Flip + fade out (sung)", "Flip 3D (always visible)", "3D Flip X", "Pop", "Bounce",
            "Wave", "Slide", "Fade", "Karaoke sweep", "Typewriter",
        )
    val PLATES = listOf("dark", "darker", "light", "none")
    val PLATE_LABELS = listOf("Dark", "Darker", "Light", "None")
    val ENGINES = listOf("auto", "png", "live")
    val ENGINE_LABELS = listOf("Auto", "PNG (classic)", "Live text")

    const val MIN_SCALE = 0.6
    const val MAX_SCALE = 1.8
    const val MIN_FLIP_MS = 250
    const val MAX_FLIP_MS = 1200

    private val FONT_NAME_RE = Regex("^[A-Za-z0-9][A-Za-z0-9 _.-]{0,63}$")
    private val FONT_FILE_RE = Regex("^[A-Za-z0-9][A-Za-z0-9._ -]{0,120}\\.(ttf|otf)$", RegexOption.IGNORE_CASE)
    private val STYLE_PREF_KEY = "jtube_colour_style_json"
    private val PRESETS_PREF_KEY = "jtube_colour_presets_json"
    private const val MAX_CUSTOM_PRESETS = 30

    val DEFAULT = StyleSettings("default", "box", false, "dark", 1.0, 580, "auto")

    data class StylePreset(
        val name: String,
        val style: StyleSettings,
        val builtin: Boolean = false,
    )

    val BUILTIN_PRESETS =
        listOf(
            StylePreset(
                name = "Classic",
                style = StyleSettings("default", "box", false, "dark", 1.0, 580, "auto"),
                builtin = true,
            ),
            StylePreset(
                name = "Neon Flip",
                style = StyleSettings("Dancing Script", "flip", true, "none", 1.0, 580, "live"),
                builtin = true,
            ),
            StylePreset(
                name = "Neon Flip Out",
                style = StyleSettings("Dancing Script", "flip_out", true, "none", 1.0, 580, "live"),
                builtin = true,
            ),
        )

    data class StyleSettings(
        val font: String,
        val effect: String,
        val glow: Boolean,
        val plate: String,
        val fontScale: Double,
        val flipMs: Int,
        val engine: String,
    ) {
        constructor(
            font: String,
            effect: String,
            glow: Boolean,
            plate: String,
            fontScale: Double,
            flipMs: Int,
            engine: String,
            @Suppress("UNUSED_PARAMETER") normalized: Boolean,
        ) : this(
            sanitizeFont(font),
            sanitizeEffect(effect),
            glow,
            sanitizePlate(plate),
            clampScale(fontScale),
            clampFlipMs(flipMs),
            sanitizeEngine(engine),
        )

        fun clean(): StyleSettings =
            StyleSettings(
                sanitizeFont(font),
                sanitizeEffect(effect),
                glow,
                sanitizePlate(plate),
                clampScale(fontScale),
                clampFlipMs(flipMs),
                sanitizeEngine(engine),
            )

        fun usesLive(): Boolean =
            when (sanitizeEngine(engine)) {
                "live" -> true
                "png" -> false
                else ->
                    sanitizeFont(font) != "default" ||
                        sanitizeEffect(effect) != "box" ||
                        glow ||
                        sanitizePlate(plate) != "dark" ||
                        abs(clampScale(fontScale) - 1.0) > 0.01
            }

        fun summary(): String {
            val f = if (font == "default") "Default" else font
            return "$f, $effect${if (glow) ", glow" else ""}${if (usesLive()) "" else " (classic)"}"
        }

        fun toJson(): String {
            val s = clean()
            val scaleStr = formatTwoDecimals(s.fontScale)
            return """{"font":"${escapeJson(s.font)}","effect":"${s.effect}","glow":${s.glow},"plate":"${s.plate}","font_scale":$scaleStr,"flip_ms":${s.flipMs},"engine":"${s.engine}"}"""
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

    fun sanitizeEffect(raw: String?): String {
        val t = raw?.trim()?.lowercase().orEmpty()
        return if (t in EFFECTS) t else "box"
    }

    fun sanitizePlate(raw: String?): String {
        val t = raw?.trim()?.lowercase().orEmpty()
        return if (t in PLATES) t else "dark"
    }

    fun sanitizeEngine(raw: String?): String {
        val t = raw?.trim()?.lowercase().orEmpty()
        return if (t in ENGINES) t else "auto"
    }

    fun clampScale(v: Double): Double {
        if (v.isNaN() || v.isInfinite()) return 1.0
        val c = v.coerceIn(MIN_SCALE, MAX_SCALE)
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
            StyleSettings(font, effect, glow, plate, scale, flipMs, engine).clean()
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

    fun matchingPresetName(style: StyleSettings, presets: List<StylePreset>): String? {
        val clean = style.clean()
        return presets.firstOrNull { it.style == clean }?.name
    }

    // ------------------------------------------------------------------ 11 effects math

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
        }
    }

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
                when {
                    upcoming -> out.opacity = 1f
                    t < s + flipSec -> {
                        val p = ((t - s) / flipSec).coerceIn(0.0, 1.0)
                        out.rotYDeg = (p * 360.0).toFloat()
                        out.opacity = (1f - flipWordAlpha(p)).coerceIn(0f, 1f)
                        out.flipping = true
                    }
                    else -> out.opacity = 0f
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
                        val count = max(1, kotlin.math.ceil(totalCodePoints * p).toInt()).coerceAtMost(totalCodePoints)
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

    data class Token(
        val text: String,
        val gloss: String,
        val colIdx: Int,
        val start: Double,
        val end: Double,
        val codePoints: Int = codePointCount(text),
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
    )

    class CueList(
        val cues: List<Cue>,
    ) {
        private val starts = DoubleArray(cues.size) { cues[it].start }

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
            val tokens: List<Token> =
                when {
                    tokArr != null && tokArr.isNotEmpty() -> {
                        val rawToks =
                            tokArr.mapNotNull { item ->
                                val row = item as? JsonArray ?: return@mapNotNull null
                                if (row.isEmpty()) return@mapNotNull null
                                Token(
                                    text = row[0].asStr(),
                                    gloss = row.getOrNull(1).asStr(),
                                    colIdx = row.getOrNull(2).asNum(-1.0).roundToInt(),
                                    start = row.getOrNull(3).asNum(Double.NaN),
                                    end = row.getOrNull(4).asNum(Double.NaN),
                                )
                            }
                        normalizeTokens(rawToks, start, cueEnd)
                    }
                    wordsArr != null && wordsArr.isNotEmpty() -> {
                        val rawWords =
                            wordsArr.mapIndexedNotNull { idx, item ->
                                val row = item as? JsonArray ?: return@mapIndexedNotNull null
                                if (row.size < 3) return@mapIndexedNotNull null
                                Token(
                                    text = row[2].asStr().trim(),
                                    gloss = "",
                                    colIdx = idx,
                                    start = row[0].asNum(Double.NaN),
                                    end = row[1].asNum(Double.NaN),
                                )
                            }
                        normalizeTokens(rawWords, start, cueEnd)
                    }
                    src.isNotBlank() -> {
                        val parts = src.trim().split(Regex("\\s+"))
                        parts.mapIndexed { i, w ->
                            val s = start + (cueEnd - start) * (i.toDouble() / parts.size)
                            val e = start + (cueEnd - start) * ((i + 1).toDouble() / parts.size)
                            Token(w, "", i, s, e)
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
