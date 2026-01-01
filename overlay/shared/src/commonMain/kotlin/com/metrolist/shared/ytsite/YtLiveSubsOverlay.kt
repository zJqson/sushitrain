package com.metrolist.shared.ytsite

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.PI
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

private data class HeartSprite(
    val x: Float,
    val y: Float,
    val sz: Float,
    val alpha: Float,
    val prio: Int,
)

private data class DustParticle(
    val x: Float,
    val y: Float,
    val sz: Float,
    val alpha: Float,
    val color: Color,
    val hot: Boolean,
)

/**
 * Live Compose subtitle overlay matching PC YtColorSubs v1.18 (541 + 541d + 541e + 553 + 555 + 555c + 555d):
 * - 18 offline .ttf/.otf fonts via YtFontStore (incl. per-language vi/zh/en mapping)
 * - ALL 15 effects (incl. Neon Hearts 3-phase exit wave, Neon Dust & Neon Dust No Spin smoothstep gradual fade)
 * - Per-syllable splitting for flip family, single-node graphicsLayer perspective (no nested distortion!)
 * - Heart & dust particles drawn on one lightweight Canvas (zero shadowBlur!)
 * - Separate sentence font/effect/scale + separate lyrics/sentence rounded boxes (lifting cleanly on overlap)
 */
@Composable
internal fun YtLiveSubsOverlay(
    cues: YtColourStyle.CueList,
    videoWidth: Int,
    videoHeight: Int,
    mainLook: String,
    prefLook: String,
    style: YtColourStyle.StyleSettings,
    fontStore: YtFontStore,
    delayMs: Int,
    isPlaying: Boolean,
    pausedAtMs: Long,
    positionMs: () -> Long,
    visible: Boolean = true,
    modifier: Modifier = Modifier,
) {
    val latch = remember(cues) { YtColourStyle.PerCueLatch() }
    val clock = remember(cues) { YtOverlayClock() }
    var timeSec by remember(cues) { mutableDoubleStateOf((positionMs() - delayMs) / 1000.0) }
    val syllBounds = remember(cues) { mutableStateMapOf<String, Rect>() }
    var overlayOrigin by remember { mutableStateOf(Offset.Zero) }

    LaunchedEffect(cues, isPlaying, visible, delayMs, if (isPlaying) 0L else pausedAtMs) {
        if (!visible) return@LaunchedEffect
        val initialRaw = positionMs()
        val initialSm = clock.smooth(initialRaw, isPlaying = isPlaying)
        timeSec = (initialSm - delayMs) / 1000.0
        if (!isPlaying) return@LaunchedEffect
        while (true) {
            withFrameNanos {
                val raw = positionMs()
                val sm = clock.smooth(raw, isPlaying = true)
                timeSec = (sm - delayMs) / 1000.0
            }
        }
    }

    val fontVer = fontStore.version
    val wordFont: FontFamily =
        remember(style.font, fontVer) {
            fontStore.fontFamily(style.font) ?: fontStore.uiFontFamily(bold = true) ?: FontFamily.SansSerif
        }
    val uiReg: FontFamily = remember(fontVer) { fontStore.uiFontFamily(bold = false) ?: FontFamily.SansSerif }
    val uiBold: FontFamily = remember(fontVer) { fontStore.uiFontFamily(bold = true) ?: FontFamily.SansSerif }
    val sentFont: FontFamily =
        remember(style.sentFont, style.font, fontVer) {
            when (YtColourStyle.sanitizeSentFont(style.sentFont)) {
                "same" -> wordFont
                "default" -> uiReg
                else -> fontStore.fontFamily(style.sentFont) ?: uiReg
            }
        }

    // Keep cues, latch, clock, and font families warm in composition while hiding in 0 ms.
    if (!visible) return

    BoxWithConstraints(
        modifier
            .fillMaxSize()
            .onGloballyPositioned { overlayOrigin = it.boundsInRoot().topLeft },
    ) {
        val density = LocalDensity.current
        val pw = with(density) { maxWidth.toPx() }
        val ph = with(density) { maxHeight.toPx() }
        if (pw <= 0f || ph <= 0f) return@BoxWithConstraints

        val isNeonHearts = style.effect == "neon_hearts"
        val isNeonDust = style.effect == "neon_dust" || style.effect == "neon_dust_nospin"
        val wantHearts = style.particles == "hearts"
        val wantDust = style.particles == "dust"

        val curIdx = cues.cueAt(timeSec)
        val prevIdx =
            if (isNeonHearts || wantHearts || isNeonDust || wantDust) {
                cues.prevCueForOverlap(curIdx, timeSec)
            } else {
                -1
            }
        if (curIdx < 0 && prevIdx < 0) {
            latch.reset()
            return@BoxWithConstraints
        }
        val anchor = if (curIdx >= 0) curIdx else -(prevIdx + 1000)
        val effT = latch.latch(anchor, timeSec)

        val vw = max(1, videoWidth).toFloat()
        val vh = max(1, videoHeight).toFloat()
        val scaleFit = min(pw / vw, ph / vh)
        val areaW = vw * scaleFit
        val areaH = vh * scaleFit
        val areaBottomGapPx = (ph - areaH) * 0.5f + areaH * 0.055f

        val fsPx = YtColourStyle.baseFontSize(areaW, areaH, style.fontScale)
        val maxPlateDp = with(density) { (areaW * 0.94f).toDp() }
        val bottomPadDp = with(density) { areaBottomGapPx.toDp() }
        val camDist = max(8f, (420f * max(1f, density.density)) / 72f)
        val effLook = YtColourStyle.resolveLook(prefLook, mainLook)

        val activeParticleCueIdxs =
            buildList {
                if (prevIdx >= 0) add(prevIdx)
                if (curIdx >= 0) add(curIdx)
            }

        val pLiftY =
            if (prevIdx >= 0 && isNeonDust && curIdx >= 0) {
                val pEnd = max(cues.cues[prevIdx].start + 0.25, cues.cues[prevIdx].end)
                if (effT > pEnd) {
                    (-YtColourStyle.dustSmoothstep(((effT - pEnd) / YtColourStyle.DUST_OVERLAP_LIFT_S).coerceIn(0.0, 1.0)) *
                        YtColourStyle.DUST_OVERLAP_LIFT_EM * fsPx).toFloat()
                } else {
                    0f
                }
            } else {
                0f
            }

        // Previous cue layer (drawn for Neon Hearts overlapping L->R exit wave and Neon Dust smoothstep dissolve/lift)
        if (prevIdx >= 0 && (isNeonHearts || isNeonDust || wantDust)) {
            val pcue = cues.cues[prevIdx]
            val pVisible = isNeonHearts || isNeonDust
            Box(
                modifier =
                    Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = bottomPadDp)
                        .widthIn(max = maxPlateDp)
                        .graphicsLayer { alpha = if (pVisible) 1f else 0f },
            ) {
                LiveCueLayer(
                    cueIdx = prevIdx,
                    cue = pcue,
                    effT = effT,
                    effLook = effLook,
                    style = style,
                    wordFont = wordFont,
                    sentFont = sentFont,
                    uiBold = uiBold,
                    baseFsPx = fsPx,
                    areaW = areaW,
                    areaH = areaH,
                    camDist = camDist,
                    isPrev = true,
                    hasCur = curIdx >= 0,
                    liftY = pLiftY,
                    recordSyllBounds = wantHearts || wantDust,
                    overlayOrigin = overlayOrigin,
                    syllBounds = syllBounds,
                )
            }
        }

        // Current active cue layer
        if (curIdx >= 0) {
            val cue = cues.cues[curIdx]
            Box(
                modifier =
                    Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = bottomPadDp)
                        .widthIn(max = maxPlateDp)
                        .semantics { contentDescription = "Live subtitles ${style.effect}" },
            ) {
                LiveCueLayer(
                    cueIdx = curIdx,
                    cue = cue,
                    effT = effT,
                    effLook = effLook,
                    style = style,
                    wordFont = wordFont,
                    sentFont = sentFont,
                    uiBold = uiBold,
                    baseFsPx = fsPx,
                    areaW = areaW,
                    areaH = areaH,
                    camDist = camDist,
                    isPrev = false,
                    hasCur = true,
                    liftY = 0f,
                    recordSyllBounds = wantHearts || wantDust,
                    overlayOrigin = overlayOrigin,
                    syllBounds = syllBounds,
                )
            }
        }

        // Particle layer (hearts or matching-color dust dissolve, zero shadowBlur)
        if ((wantHearts || wantDust) && activeParticleCueIdxs.isNotEmpty()) {
            val splitSylls = style.effect in YtColourStyle.FLIP_FAMILY
            val flipSec = (style.flipMs / 1000.0).coerceIn(0.25, 1.2)
            Canvas(Modifier.fillMaxSize()) {
                if (wantHearts) {
                    val fillCol = Color(YtColourStyle.HEART_FILL)
                    val strokeCol = Color(YtColourStyle.HEART_STROKE)
                    for (ci in activeParticleCueIdxs) {
                        val cue = cues.cues[ci]
                        val sylls = YtColourStyle.splitCueSyllables(cue, splitSylls).flatten()
                        val n = sylls.size
                        val sprites = ArrayList<HeartSprite>(min(n * 3, 48))
                        for (sy in sylls) {
                            val r = syllBounds["$ci:${sy.syllIdx}"] ?: continue
                            val cx = r.left + r.width * 0.5f
                            val top = r.top
                            // 1 big rising heart per syllable flip
                            if (effT >= sy.start && effT < sy.start + YtColourStyle.BIG_HEART_DUR_S) {
                                val p = (effT - sy.start) / YtColourStyle.BIG_HEART_DUR_S
                                val rise = (p.pow(1.5) * 2.05 * fsPx).toFloat()
                                val a = if (p > 0.80) max(0.0, 1.0 - (p - 0.80) / 0.20) else min(1.0, p / 0.08)
                                val sz = (0.78 * fsPx * (if (p < 0.12) 0.65 + (p / 0.12) * 0.35 else 1.0)).toFloat()
                                val sway = ((YtColourStyle.hash01(ci, sy.syllIdx, 99) - 0.5) * 0.18 * fsPx).toFloat()
                                sprites += HeartSprite(cx + sway, top - rise, sz, a.toFloat(), 2)
                            }
                            // 2 small ribbon hearts lingering 290ms after syllable alpha hits 0
                            val syllZeroT =
                                when (style.effect) {
                                    "neon_hearts" -> YtColourStyle.syllWaveStart(max(cue.start + 0.25, cue.end), sy.syllIdx, n) + YtColourStyle.SYLL_FADE_OUT_DUR
                                    "flip_out" -> sy.start + flipSec * 0.85
                                    else -> max(cue.start + 0.25, cue.end)
                                }
                            for (pIdx in 0 until 2) {
                                val t0 = sy.start + 0.03 + pIdx * 0.14
                                val tLingerEnd = syllZeroT + YtColourStyle.HEART_LINGER_S
                                val tEnd = tLingerEnd + YtColourStyle.HEART_FADE_OUT_S
                                if (effT >= t0 && effT < tEnd) {
                                    val age = effT - t0
                                    val inA = min(1.0, age / 0.12)
                                    val outA = if (effT <= tLingerEnd) 1.0 else max(0.0, 1.0 - (effT - tLingerEnd) / YtColourStyle.HEART_FADE_OUT_S)
                                    val a = (0.95 * inA * outA).toFloat()
                                    if (a <= 0.01f) continue
                                    val offX = ((YtColourStyle.hash01(ci, sy.syllIdx, pIdx * 2 + 1) - 0.5) * max(r.width.toDouble(), fsPx * 0.55)).toFloat()
                                    val offY = ((YtColourStyle.hash01(ci, sy.syllIdx, pIdx * 2 + 2) - 0.5) * 0.18 * fsPx).toFloat()
                                    val sway = (sin(age * 3.1 + YtColourStyle.hash01(ci, sy.syllIdx, pIdx + 10) * 6.283) * 0.10 * fsPx).toFloat()
                                    val sz = (0.32 * fsPx * (0.9 + 0.2 * YtColourStyle.hash01(ci, sy.syllIdx, pIdx + 30))).toFloat()
                                    sprites += HeartSprite(cx + offX + sway, top + 0.10f * fsPx + offY - (age * 0.68 * fsPx).toFloat(), sz, a, 1)
                                }
                            }
                        }
                        if (sprites.size > YtColourStyle.MAX_HEARTS_PER_LINE) {
                            sprites.sortWith(compareByDescending<HeartSprite> { it.prio }.thenByDescending { it.alpha })
                        }
                        val limit = min(sprites.size, YtColourStyle.MAX_HEARTS_PER_LINE)
                        val heartPath = Path()
                        for (i in 0 until limit) {
                            val sp = sprites[i]
                            if (!sp.alpha.isFinite() || !sp.sz.isFinite() || !sp.x.isFinite() || !sp.y.isFinite()) continue
                            if (sp.alpha <= 0.01f || sp.sz <= 0.5f) continue
                            val s = sp.sz / 32f
                            heartPath.reset()
                            heartPath.moveTo(16f * s, 27.2f * s)
                            heartPath.cubicTo(6.2f * s, 20.6f * s, 2.8f * s, 14.2f * s, 2.8f * s, 9.8f * s)
                            heartPath.cubicTo(2.8f * s, 5.7f * s, 6.0f * s, 2.8f * s, 9.9f * s, 2.8f * s)
                            heartPath.cubicTo(12.6f * s, 2.8f * s, 14.8f * s, 4.3f * s, 16f * s, 6.6f * s)
                            heartPath.cubicTo(17.2f * s, 4.3f * s, 19.4f * s, 2.8f * s, 22.1f * s, 2.8f * s)
                            heartPath.cubicTo(26.0f * s, 2.8f * s, 29.2f * s, 5.7f * s, 29.2f * s, 9.8f * s)
                            heartPath.cubicTo(29.2f * s, 14.2f * s, 25.8f * s, 20.6f * s, 16f * s, 27.2f * s)
                            heartPath.close()
                            translate(sp.x - sp.sz * 0.5f, sp.y - sp.sz * 0.5f) {
                                drawPath(heartPath, color = fillCol.copy(alpha = sp.alpha))
                                drawPath(
                                    heartPath,
                                    color = strokeCol.copy(alpha = sp.alpha),
                                    style = Stroke(width = max(1.2f, sp.sz * 0.042f), join = StrokeJoin.Round),
                                )
                            }
                        }
                    }
                } else {
                    val pool = ArrayList<DustParticle>(64)
                    for (ci in activeParticleCueIdxs) {
                        val cue = cues.cues[ci]
                        val sylls = YtColourStyle.splitCueSyllables(cue, splitSylls).flatten()
                        for (sy in sylls) {
                            val r = syllBounds["$ci:${sy.syllIdx}"] ?: continue
                            val cx = r.left + r.width * 0.5f
                            val dDissolve = YtColourStyle.dustDissolveDur(style.effect, sy.end - sy.start, style.flipMs)
                            val count = YtColourStyle.dustCountForSyll(ci, sy.syllIdx)
                            val baseCol = Color(YtColourStyle.palColorArgb(sy.colIdx))
                            for (pIdx in 0 until count) {
                                val pFrac = 0.05 + YtColourStyle.hash01(ci, sy.syllIdx, 100 + pIdx * 7) * 0.90
                                val t0 = sy.start + pFrac * dDissolve
                                val life =
                                    YtColourStyle.DUST_LIFE_MIN_S +
                                        YtColourStyle.hash01(ci, sy.syllIdx, 101 + pIdx * 7) *
                                        (YtColourStyle.DUST_LIFE_MAX_S - YtColourStyle.DUST_LIFE_MIN_S)
                                if (effT < t0 || effT >= t0 + life) continue
                                val age = effT - t0
                                val u = (age / life).coerceIn(0.0, 1.0)
                                val hSx = YtColourStyle.hash01(ci, sy.syllIdx, 102 + pIdx * 7)
                                val hSy = YtColourStyle.hash01(ci, sy.syllIdx, 103 + pIdx * 7)
                                val hOut = YtColourStyle.hash01(ci, sy.syllIdx, 104 + pIdx * 7)
                                val hVx = YtColourStyle.hash01(ci, sy.syllIdx, 105 + pIdx * 7)
                                val hVy = YtColourStyle.hash01(ci, sy.syllIdx, 106 + pIdx * 7)
                                val hSz = YtColourStyle.hash01(ci, sy.syllIdx, 107 + pIdx * 7)
                                val hTw = YtColourStyle.hash01(ci, sy.syllIdx, 108 + pIdx * 7)
                                val hPh = YtColourStyle.hash01(ci, sy.syllIdx, 109 + pIdx * 7)

                                val syLift = if (ci == prevIdx) pLiftY else 0f
                                val sx = cx + ((hSx - 0.5) * max(r.width.toDouble(), fsPx * 0.35)).toFloat()
                                val sy0 = r.top + syLift + ((0.12 + hSy * 0.72) * max(r.height.toDouble(), fsPx * 0.85)).toFloat()
                                val outward = (if (sx >= cx) 1.0 else -1.0) * (0.10 + hOut * 0.35) * fsPx
                                val uEaseX = u.pow(0.9)
                                val uEaseY = u.pow(0.85)
                                val sway = sin(age * (4.0 + hTw * 3.5) + hPh * 6.283185) * 0.14 * fsPx * u
                                val x = sx + ((0.35 + hVx * 0.75) * fsPx * uEaseX + outward * uEaseX + sway).toFloat()
                                val y = sy0 - ((1.05 + hVy * 1.15) * fsPx * uEaseY).toFloat()
                                val baseSz = ((0.19 + hSz * 0.19) * fsPx).toFloat()
                                val sz = baseSz * (1.0f - 0.62f * u.toFloat())
                                val inA = min(1.0, u / 0.10)
                                val outA = (1.0 - u).pow(1.35)
                                val twinkle = 0.78 + 0.22 * sin(u * (10.0 + hTw * 8.0) + hPh * 6.283185)
                                val a = (inA * outA * twinkle).toFloat()
                                if (a <= 0.01f) continue
                                pool += DustParticle(x, y, sz, a, baseCol, hot = (pIdx % 10) < 3)
                            }
                        }
                    }
                    if (pool.size > YtColourStyle.MAX_DUST_PARTICLES) {
                        pool.sortByDescending { it.alpha }
                    }
                    val limit = min(pool.size, YtColourStyle.MAX_DUST_PARTICLES)
                    for (k in 0 until limit) {
                        val pt = pool[k]
                        val r = pt.sz * 0.5f
                        drawCircle(
                            brush =
                                Brush.radialGradient(
                                    0f to pt.color.copy(alpha = pt.alpha * 0.98f),
                                    0.35f to pt.color.copy(alpha = pt.alpha * 0.72f),
                                    0.72f to pt.color.copy(alpha = pt.alpha * 0.22f),
                                    1f to pt.color.copy(alpha = 0f),
                                    center = Offset(pt.x, pt.y),
                                    radius = r.coerceAtLeast(1f),
                                ),
                            radius = r.coerceAtLeast(1f),
                            center = Offset(pt.x, pt.y),
                        )
                        if (pt.hot) {
                            val cr = r * 0.58f
                            drawCircle(
                                color = Color.White.copy(alpha = min(1f, pt.alpha * 1.12f)),
                                radius = cr.coerceAtLeast(0.8f),
                                center = Offset(pt.x, pt.y),
                            )
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LiveCueLayer(
    cueIdx: Int,
    cue: YtColourStyle.Cue,
    effT: Double,
    effLook: String,
    style: YtColourStyle.StyleSettings,
    wordFont: FontFamily,
    sentFont: FontFamily,
    uiBold: FontFamily,
    baseFsPx: Float,
    areaW: Float,
    areaH: Float,
    camDist: Float,
    isPrev: Boolean,
    hasCur: Boolean,
    liftY: Float,
    recordSyllBounds: Boolean,
    overlayOrigin: Offset,
    syllBounds: MutableMap<String, Rect>,
) {
    val density = LocalDensity.current
    var fsPx by remember(cueIdx, cue, style, areaW, areaH, effLook) { mutableFloatStateOf(baseFsPx) }
    var fitApplied by remember(cueIdx, cue, style, areaW, areaH, effLook) { mutableStateOf(false) }
    val clampedWordH = YtColourStyle.clampWordLineHeight(fsPx, fsPx * 1.12f)
    val glossPx = fsPx * 0.41f
    val clampedGlossH = YtColourStyle.clampGlossLineHeight(glossPx, glossPx * 1.08f)
    val sentPx = fsPx * style.sentScale.toFloat().coerceIn(0.45f, 0.90f)
    val clampedSentH = YtColourStyle.clampSentLineHeight(sentPx, sentPx * 1.18f)
    val fsSp = with(density) { fsPx.toSp() }
    val wordLineHSp = with(density) { clampedWordH.toSp() }
    val glossSp = with(density) { glossPx.toSp() }
    val glossLineHSp = with(density) { clampedGlossH.toSp() }
    val sentSp = with(density) { sentPx.toSp() }
    val sentLineHSp = with(density) { clampedSentH.toSp() }
    val sentLineHDp = with(density) { clampedSentH.toDp() }
    val fsDp = with(density) { fsPx.toDp() }
    val tightLineHeightStyle = remember { LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.Both) }

    val fxState = remember { YtColourStyle.EffectState() }
    val splitSylls = style.effect in YtColourStyle.FLIP_FAMILY
    val byPhrase = remember(cue, style.font, splitSylls) { YtColourStyle.splitCueSyllables(cue, splitSylls) }
    val totalSylls = remember(byPhrase) { byPhrase.sumOf { it.size }.coerceAtLeast(1) }

    val isFlipFade = style.effect == "flip"
    val isFlipOut = style.effect == "flip_out"
    val isNeonHearts = style.effect == "neon_hearts"
    val isNeonDust = style.effect == "neon_dust" || style.effect == "neon_dust_nospin"
    val isBox = style.effect == "box"
    val isKaraoke = style.effect == "karaoke"
    val isTypewriter = style.effect == "typewriter"
    val perCharIn = isNeonHearts || isNeonDust
    val cueStart = cue.start
    val cueEnd = max(cueStart + 0.25, cue.end)

    val splitBoxes = style.isSplitBoxes()
    val noPlate = style.plate == "none"
    val fades = YtColourStyle.resolvePrevOverlayFades(style.effect, effT, cueStart, cueEnd, isPrev, hasCur, splitBoxes)
    val outerPlateAlpha =
        if (splitBoxes || noPlate) {
            0f
        } else {
            (YtColourStyle.plateAlpha(style.plate) / 255f * fades.plateAlpha).coerceIn(0f, 1f)
        }
    val outerPlateColor = Color(0xFF0C0E16).copy(alpha = outerPlateAlpha)

    val lyricBoxSpec = remember(style.lyricBoxColor, style.lyricBoxAlpha, style.plate) {
        YtColourStyle.resolveBoxSpec(style.lyricBoxColor, style.lyricBoxAlpha, style.plate)
    }
    val sentBoxSpec = remember(style.sentBoxColor, style.sentBoxAlpha, style.plate) {
        YtColourStyle.resolveBoxSpec(style.sentBoxColor, style.sentBoxAlpha, style.plate)
    }
    val lyricBoxMod =
        if (splitBoxes && lyricBoxSpec.second > 0.004f) {
            val lAlpha = (lyricBoxSpec.second * fades.lyricBoxAlpha).coerceIn(0f, 1f)
            val basePad = Modifier.padding(start = fsDp * 0.36f, end = fsDp * 0.36f, top = fsDp * 0.14f, bottom = fsDp * 0.14f)
            if (lAlpha > 0.004f) {
                Modifier
                    .background(Color((0xFF000000L or lyricBoxSpec.first)).copy(alpha = lAlpha), RoundedCornerShape(fsDp * 0.34f))
                    .then(basePad)
            } else {
                basePad
            }
        } else {
            Modifier
        }

    val sentLines =
        remember(cue, effLook) {
            buildList {
                val hasEn = cue.en.isNotBlank()
                val hasVi = cue.vi.isNotBlank()
                when (effLook) {
                    "en+vi" -> {
                        if (hasEn) add(cue.en.trim() to cue.enSpans)
                        if (hasVi) add(cue.vi.trim() to cue.viSpans)
                    }
                    "vi" -> {
                        if (hasVi) {
                            add(cue.vi.trim() to cue.viSpans)
                        } else if (hasEn && !cue.lang.equals("vi", ignoreCase = true)) {
                            add(cue.en.trim() to cue.enSpans)
                        }
                    }
                    else -> {
                        if (hasEn) {
                            add(cue.en.trim() to cue.enSpans)
                        } else if (hasVi) {
                            add(cue.vi.trim() to cue.viSpans)
                        }
                    }
                }
            }
        }

    Box(
        modifier =
            Modifier
                .onSizeChanged { sz ->
                    if (!fitApplied && sz.height > 0) {
                        val nextFs = YtColourStyle.fitFontSizeForHeight(baseFsPx, sz.height.toFloat(), areaH, style.fontScale)
                        fitApplied = true
                        if (nextFs < fsPx - 0.5f) {
                            fsPx = nextFs
                        }
                    }
                }.background(outerPlateColor, RoundedCornerShape(fsDp * 0.36f))
                .padding(
                    start = if (noPlate || splitBoxes) fsDp * 0.18f else fsDp * 0.48f,
                    end = if (noPlate || splitBoxes) fsDp * 0.18f else fsDp * 0.48f,
                    top = if (noPlate || splitBoxes) fsDp * 0.06f else fsDp * 0.20f,
                    bottom = if (noPlate || splitBoxes) fsDp * 0.06f else fsDp * 0.22f,
                ),
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(fsDp * 0.24f, Alignment.CenterHorizontally),
                verticalArrangement = Arrangement.spacedBy(fsDp * 0.08f),
                modifier = Modifier.graphicsLayer { translationY = liftY }.then(lyricBoxMod),
            ) {
                for (i in cue.tokens.indices) {
                    val tok = cue.tokens[i]
                    val phraseSylls = byPhrase[i]
                    val tokColor = Color(YtColourStyle.palColorArgb(tok.colIdx))
                    val actColor = if (isBox) Color(YtColourStyle.ACTIVE_GREEN) else tokColor
                    val tokActive = effT >= tok.start && effT < tok.end

                    val boxMod =
                        if (isBox && tokActive) {
                            Modifier
                                .background(Color(YtColourStyle.ACTIVE_BOX_FILL), RoundedCornerShape(fsDp * 0.20f))
                                .border(maxOf(1.dp, fsDp * 0.055f), Color(YtColourStyle.ACTIVE_GREEN), RoundedCornerShape(fsDp * 0.20f))
                        } else {
                            Modifier
                        }

                    var metaSum = 0f
                    var anyCharIn = 0f
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = boxMod.padding(start = fsDp * 0.08f, end = fsDp * 0.08f, top = fsDp * 0.02f, bottom = fsDp * 0.03f),
                    ) {
                        Row(horizontalArrangement = Arrangement.spacedBy(fsDp * 0.16f), verticalAlignment = Alignment.Bottom) {
                            for (sy in phraseSylls) {
                                YtColourStyle.computeEffect(
                                    out = fxState,
                                    effect = style.effect,
                                    t = effT,
                                    s = sy.start,
                                    e = sy.end,
                                    wordIndex = i,
                                    totalCodePoints = YtColourStyle.codePointCount(sy.text),
                                    flipMs = style.flipMs,
                                    cueStart = cueStart,
                                    cueEnd = cueEnd,
                                    syllIndex = sy.syllIdx,
                                    totalSyllables = totalSylls,
                                )
                                val overlapCap =
                                    if (isPrev && isNeonDust && hasCur && effT > cueEnd) {
                                        YtColourStyle.dustWordAlpha(((effT - cueEnd) / YtColourStyle.DUST_OVERLAP_CAP_S).coerceIn(0.0, 1.0))
                                    } else {
                                        1f
                                    }
                                val tokAlpha = min(fxState.opacity.coerceIn(0f, 1f), overlapCap)
                                val rotY = fxState.rotYDeg
                                val rotX = fxState.rotXDeg
                                val sc = fxState.scale
                                val dyPx = fxState.translateYEm * fsPx
                                val hot = fxState.active || (style.effect in YtColourStyle.FLIP_FAMILY && fxState.flipping)
                                val bloom = fxState.bloom
                                val coreA = fxState.coreAlpha
                                val showCaret = isTypewriter && fxState.showCaret && fxState.active
                                val kPct = fxState.karaokePct
                                val drawText =
                                    if (isTypewriter && fxState.visibleChars >= 0) {
                                        YtColourStyle.sliceCodePoints(sy.text, fxState.visibleChars)
                                    } else {
                                        sy.text
                                    }
                                metaSum += tokAlpha
                                val boundsKey = "$cueIdx:${sy.syllIdx}"

                                // Single-node perspective transform on the syllable ONLY (zero nested perspective distortion).
                                Box(
                                    contentAlignment = Alignment.Center,
                                    modifier =
                                        Modifier
                                            .then(
                                                if (recordSyllBounds) {
                                                    Modifier.onGloballyPositioned { coords ->
                                                        val b = coords.boundsInRoot()
                                                        if (b.width > 0f && b.height > 0f && b.left.isFinite() && b.top.isFinite()) {
                                                            val nextRect =
                                                                Rect(
                                                                    left = b.left - overlayOrigin.x,
                                                                    top = b.top - overlayOrigin.y - liftY,
                                                                    right = b.right - overlayOrigin.x,
                                                                    bottom = b.bottom - overlayOrigin.y - liftY,
                                                                )
                                                            val prevRect = syllBounds[boundsKey]
                                                            if (prevRect == null ||
                                                                kotlin.math.abs(prevRect.left - nextRect.left) > 0.5f ||
                                                                kotlin.math.abs(prevRect.top - nextRect.top) > 0.5f ||
                                                                kotlin.math.abs(prevRect.right - nextRect.right) > 0.5f ||
                                                                kotlin.math.abs(prevRect.bottom - nextRect.bottom) > 0.5f
                                                            ) {
                                                                syllBounds[boundsKey] = nextRect
                                                            }
                                                        }
                                                    }
                                                } else {
                                                    Modifier
                                                },
                                            ).graphicsLayer {
                                                alpha = tokAlpha
                                                translationY = dyPx
                                                scaleX = sc
                                                scaleY = sc
                                                rotationY = rotY
                                                rotationX = rotX
                                                cameraDistance = camDist
                                            },
                                ) {
                                    if (perCharIn) {
                                        Row(verticalAlignment = Alignment.Bottom) {
                                            for ((cOff, ch) in sy.chars.withIndex()) {
                                                val ci = sy.charStartGlobal + cOff
                                                val tChar = cueStart + ci * YtColourStyle.CHAR_STAGGER_IN
                                                val startedDust = isNeonDust && effT >= sy.start
                                                val pIn = if (startedDust) 1.0 else ((effT - tChar) / YtColourStyle.CHAR_DUR_IN).coerceIn(0.0, 1.0)
                                                val ease = (pIn * (2.0 - pIn)).toFloat()
                                                if (ease > anyCharIn) anyCharIn = ease
                                                val dyChar = ((1f - ease) * YtColourStyle.RISE_IN_EM.toFloat() * fsPx)
                                                StyledGlyph(
                                                    text = ch,
                                                    wordFont = wordFont,
                                                    fsPx = fsPx,
                                                    fsSp = fsSp,
                                                    lineHeightSp = wordLineHSp,
                                                    lineHeightStyle = tightLineHeightStyle,
                                                    tokColor = tokColor,
                                                    actColor = actColor,
                                                    glow = style.glow,
                                                    hot = hot,
                                                    bloom = bloom,
                                                    coreAlpha = coreA,
                                                    isBoxActive = false,
                                                    modifier =
                                                        Modifier.graphicsLayer {
                                                            alpha = ease
                                                            translationY = dyChar
                                                        },
                                                )
                                            }
                                        }
                                    } else if (isKaraoke) {
                                        val p = (kPct / 100f).coerceIn(0f, 1f)
                                        val fillCol = if (style.glow) Color.White else tokColor
                                        val dimCol = if (style.glow) Color.White.copy(alpha = 0.28f) else Color.White.copy(alpha = 0.42f)
                                        val brush =
                                            Brush.horizontalGradient(
                                                colorStops =
                                                    arrayOf(
                                                        0f to fillCol,
                                                        p.coerceAtLeast(0.001f) to fillCol,
                                                        (p + 0.02f).coerceAtMost(1f) to dimCol,
                                                        1f to dimCol,
                                                    ),
                                            )
                                        Text(
                                            text = drawText,
                                            style =
                                                TextStyle(
                                                    fontFamily = wordFont,
                                                    fontWeight = FontWeight.Bold,
                                                    fontSize = fsSp,
                                                    lineHeight = wordLineHSp,
                                                    lineHeightStyle = tightLineHeightStyle,
                                                    color = if (style.glow) (if (fxState.active) actColor else tokColor) else Color(0x99000000),
                                                    drawStyle = Stroke(width = max(1.5f, fsPx * 0.07f), join = StrokeJoin.Round, cap = StrokeCap.Round),
                                                    shadow = if (style.glow) Shadow(if (fxState.active) actColor else tokColor, Offset.Zero, fsPx * 0.34f) else null,
                                                ),
                                            maxLines = 1,
                                        )
                                        Text(
                                            text = drawText,
                                            style =
                                                TextStyle(
                                                    fontFamily = wordFont,
                                                    fontWeight = FontWeight.Bold,
                                                    fontSize = fsSp,
                                                    lineHeight = wordLineHSp,
                                                    lineHeightStyle = tightLineHeightStyle,
                                                    brush = brush,
                                                ),
                                            maxLines = 1,
                                        )
                                    } else {
                                        anyCharIn = 1f
                                        StyledGlyph(
                                            text = drawText,
                                            wordFont = wordFont,
                                            fsPx = fsPx,
                                            fsSp = fsSp,
                                            lineHeightSp = wordLineHSp,
                                            lineHeightStyle = tightLineHeightStyle,
                                            tokColor = tokColor,
                                            actColor = actColor,
                                            glow = style.glow,
                                            hot = hot,
                                            bloom = bloom,
                                            coreAlpha = coreA,
                                            isBoxActive = isBox && fxState.active,
                                            modifier = Modifier,
                                        )
                                    }
                                    if (showCaret) {
                                        Box(
                                            Modifier
                                                .align(Alignment.CenterEnd)
                                                .offset { IntOffset((fsPx * 0.14f).roundToInt(), 0) }
                                                .width(maxOf(2.dp, fsDp * 0.07f))
                                                .height(fsDp * 0.85f)
                                                .background(actColor),
                                        )
                                    }
                                }
                            }
                        }
                        val avgOut = (metaSum / max(1, phraseSylls.size)).coerceIn(0f, 1f)
                        val metaAlpha =
                            when {
                                isNeonHearts || isNeonDust -> anyCharIn * avgOut
                                isFlipFade || isFlipOut -> avgOut
                                else -> 1f
                            }
                        Spacer(Modifier.height(fsDp * 0.04f))
                        val baseUnderAlpha = if (style.glow && noPlate) 140f / 255f else 235f / 255f
                        val underAlpha = (baseUnderAlpha * metaAlpha).coerceIn(0f, 1f)
                        Box(
                            Modifier
                                .width((fsDp * (tok.text.length.coerceAtLeast(1) * 0.56f)).coerceAtLeast(fsDp * 0.45f))
                                .height(maxOf(2.dp, fsDp * 0.09f))
                                .background(tokColor.copy(alpha = underAlpha), RoundedCornerShape(999.dp)),
                        )
                        if (tok.gloss.isNotEmpty() && metaAlpha > 0.01f) {
                            Spacer(Modifier.height(fsDp * 0.08f))
                            Box(contentAlignment = Alignment.Center) {
                                Text(
                                    text = tok.gloss,
                                    style =
                                        TextStyle(
                                            fontFamily = uiBold,
                                            fontWeight = FontWeight.Bold,
                                            fontSize = glossSp,
                                            lineHeight = glossLineHSp,
                                            lineHeightStyle = tightLineHeightStyle,
                                            color = Color(0xE6000000).copy(alpha = 0.9f * metaAlpha),
                                            drawStyle = Stroke(width = max(1.5f, fsPx * 0.06f), join = StrokeJoin.Round),
                                        ),
                                    maxLines = 1,
                                )
                                Text(
                                    text = tok.gloss,
                                    style =
                                        TextStyle(
                                            fontFamily = uiBold,
                                            fontWeight = FontWeight.Bold,
                                            fontSize = glossSp,
                                            lineHeight = glossLineHSp,
                                            lineHeightStyle = tightLineHeightStyle,
                                            color = tokColor.copy(alpha = metaAlpha),
                                        ),
                                    maxLines = 1,
                                )
                            }
                        }
                    }
                }
            }
            val keepMinSent = isNeonHearts || isNeonDust
            val sentTextFade = fades.sentTextFade
            if (sentLines.isNotEmpty() && sentTextFade > 0.01f) {
                Spacer(Modifier.height(fsDp * 0.12f))
                val sentBoxMod =
                    if (splitBoxes && sentBoxSpec.second > 0.004f) {
                        val basePad = Modifier.padding(horizontal = fsDp * 0.36f, vertical = fsDp * 0.10f)
                        if (fades.sentBoxAlpha > 0.004f) {
                            // Raw alpha on sentence box so sentTextFade fades the whole block once; 0f immediately on back-to-back takeover
                            Modifier
                                .background(
                                    Color((0xFF000000L or sentBoxSpec.first)).copy(alpha = sentBoxSpec.second),
                                    RoundedCornerShape(fsDp * 0.30f),
                                ).then(basePad)
                        } else {
                            basePad
                        }
                    } else {
                        Modifier
                    }
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = sentBoxMod.graphicsLayer { alpha = sentTextFade },
                ) {
                    for ((lineText, spans) in sentLines) {
                        val cpCount = remember(lineText) { YtColourStyle.codePointCount(lineText) }
                        val sfx = YtColourStyle.computeSentEffect(style.sentEffect, effT, cueStart, cueEnd, cpCount)
                        val shownText =
                            if (sfx.visibleChars >= 0) YtColourStyle.sliceCodePoints(lineText, sfx.visibleChars) else lineText
                        var layoutResult by remember(shownText, spans, sentSp) { mutableStateOf<TextLayoutResult?>(null) }
                        val isMasked = style.sentEffect == "fade_lr" && sfx.revealEdgePct < 117.5f
                        val maskMod =
                            if (isMasked) {
                                Modifier
                                    .graphicsLayer {
                                        compositingStrategy = CompositingStrategy.Offscreen
                                        alpha = sfx.opacity
                                        scaleX = sfx.scale
                                        scaleY = sfx.scale
                                        translationY = sfx.translateYEm * fsPx
                                        rotationX = sfx.rotXDeg
                                        cameraDistance = camDist
                                    }.drawWithContent {
                                        drawContent()
                                        val edge = (sfx.revealEdgePct / 100f).coerceIn(0f, 1.18f)
                                        val lead = (edge - 0.18f).coerceIn(0f, 1f)
                                        val end = edge.coerceIn(0.001f, 1f)
                                        val brush =
                                            if (edge >= 1f) {
                                                Brush.horizontalGradient(
                                                    0f to Color.Black,
                                                    lead.coerceAtMost(0.99f) to Color.Black,
                                                    1f to Color.Black.copy(alpha = ((edge - 1f) / 0.18f).coerceIn(0f, 1f)),
                                                )
                                            } else {
                                                Brush.horizontalGradient(
                                                    0f to Color.Black,
                                                    lead.coerceAtMost(end - 0.001f) to Color.Black,
                                                    end to Color.Transparent,
                                                    1f to Color.Transparent,
                                                )
                                            }
                                        drawRect(brush = brush, blendMode = BlendMode.DstIn)
                                    }
                            } else {
                                Modifier.graphicsLayer {
                                    alpha = sfx.opacity
                                    scaleX = sfx.scale
                                    scaleY = sfx.scale
                                    translationY = sfx.translateYEm * fsPx
                                    rotationX = sfx.rotXDeg
                                    cameraDistance = camDist
                                }
                            }
                        Box(
                            modifier =
                                maskMod.drawBehind {
                                    val lr = layoutResult ?: return@drawBehind
                                    val strokeW = max(2f, fsPx * 0.06f)
                                    val len = min(shownText.length, lr.layoutInput.text.length)
                                    if (len <= 0 || lr.lineCount <= 0) return@drawBehind
                                    for (sp in spans) {
                                        val a = sp.start.coerceIn(0, len)
                                        val b = sp.end.coerceIn(0, len)
                                        if (b <= a) continue
                                        val col = Color(YtColourStyle.palColorArgb(sp.colIdx))
                                        val startLine = lr.getLineForOffset(a).coerceIn(0, lr.lineCount - 1)
                                        val endLine = lr.getLineForOffset((b - 1).coerceAtLeast(a)).coerceIn(startLine, lr.lineCount - 1)
                                        for (ln in startLine..endLine) {
                                            val ls = max(a, lr.getLineStart(ln)).coerceIn(0, len)
                                            val le = min(b, lr.getLineEnd(ln, visibleEnd = true)).coerceIn(0, len)
                                            if (le <= ls) continue
                                            val x0 = lr.getHorizontalPosition(ls, usePrimaryDirection = true)
                                            val x1 = lr.getHorizontalPosition(le, usePrimaryDirection = true)
                                            if (!x0.isFinite() || !x1.isFinite()) continue
                                            val leftX = min(x0, x1)
                                            val rightX = max(x0, x1)
                                            if (rightX > leftX) {
                                                val uy = min(size.height - strokeW * 0.5f, lr.getLineBottom(ln) + max(1f, fsPx * 0.02f))
                                                drawLine(col, Offset(leftX, uy), Offset(rightX, uy), strokeWidth = strokeW, cap = StrokeCap.Round)
                                            }
                                        }
                                    }
                                },
                        ) {
                            Text(
                                text = shownText,
                                style =
                                    TextStyle(
                                        fontFamily = sentFont,
                                        fontSize = sentSp,
                                        lineHeight = sentLineHSp,
                                        lineHeightStyle = tightLineHeightStyle,
                                        color = Color(0xE6000000),
                                        drawStyle = Stroke(width = max(2f, fsPx * 0.07f), join = StrokeJoin.Round),
                                    ),
                                textAlign = TextAlign.Center,
                            )
                            Text(
                                text = shownText,
                                style =
                                    TextStyle(
                                        fontFamily = sentFont,
                                        fontSize = sentSp,
                                        lineHeight = sentLineHSp,
                                        lineHeightStyle = tightLineHeightStyle,
                                        color = Color(0xFFF4F6FA),
                                    ),
                                textAlign = TextAlign.Center,
                                onTextLayout = { layoutResult = it },
                            )
                        }
                        Spacer(Modifier.height(fsDp * 0.08f))
                    }
                }
            } else if (keepMinSent && sentLines.isEmpty()) {
                Spacer(Modifier.height(fsDp * 0.12f + sentLineHDp))
            }
        }
    }
}

@Composable
private fun StyledGlyph(
    text: String,
    wordFont: FontFamily,
    fsPx: Float,
    fsSp: TextUnit,
    lineHeightSp: TextUnit,
    lineHeightStyle: LineHeightStyle,
    tokColor: Color,
    actColor: Color,
    glow: Boolean,
    hot: Boolean,
    bloom: Float,
    coreAlpha: Float,
    isBoxActive: Boolean,
    modifier: Modifier,
) {
    Box(contentAlignment = Alignment.Center, modifier = modifier) {
        if (glow) {
            val neon = if (hot) actColor else tokColor
            Text(
                text = text,
                style =
                    TextStyle(
                        fontFamily = wordFont,
                        fontWeight = FontWeight.Bold,
                        fontSize = fsSp,
                        lineHeight = lineHeightSp,
                        lineHeightStyle = lineHeightStyle,
                        color = neon.copy(alpha = if (hot) 0.55f else 0.36f),
                        drawStyle = Stroke(width = max(5f, fsPx * 0.24f), join = StrokeJoin.Round, cap = StrokeCap.Round),
                        shadow = Shadow(neon, Offset.Zero, fsPx * 0.36f * bloom),
                    ),
                maxLines = 1,
            )
            Text(
                text = text,
                style =
                    TextStyle(
                        fontFamily = wordFont,
                        fontWeight = FontWeight.Bold,
                        fontSize = fsSp,
                        lineHeight = lineHeightSp,
                        lineHeightStyle = lineHeightStyle,
                        color = neon,
                        drawStyle = Stroke(width = max(2f, fsPx * (if (hot) 0.095f else 0.072f)), join = StrokeJoin.Round, cap = StrokeCap.Round),
                    ),
                maxLines = 1,
            )
            Text(
                text = text,
                style =
                    TextStyle(
                        fontFamily = wordFont,
                        fontWeight = FontWeight.Bold,
                        fontSize = fsSp,
                        lineHeight = lineHeightSp,
                        lineHeightStyle = lineHeightStyle,
                        color = Color.White.copy(alpha = coreAlpha.coerceIn(0f, 1f)),
                    ),
                maxLines = 1,
            )
        } else {
            Text(
                text = text,
                style =
                    TextStyle(
                        fontFamily = wordFont,
                        fontWeight = FontWeight.Bold,
                        fontSize = fsSp,
                        lineHeight = lineHeightSp,
                        lineHeightStyle = lineHeightStyle,
                        color = Color(0xD9000000),
                        drawStyle = Stroke(width = max(2f, fsPx * 0.08f), join = StrokeJoin.Round, cap = StrokeCap.Round),
                        shadow = Shadow(Color(0xB3000000), Offset(0f, max(1.5f, fsPx * 0.06f)), 1f),
                    ),
                maxLines = 1,
            )
            Text(
                text = text,
                style =
                    TextStyle(
                        fontFamily = wordFont,
                        fontWeight = FontWeight.Bold,
                        fontSize = fsSp,
                        lineHeight = lineHeightSp,
                        lineHeightStyle = lineHeightStyle,
                        color = if (isBoxActive) Color(YtColourStyle.ACTIVE_GREEN) else tokColor,
                    ),
                maxLines = 1,
            )
        }
    }
}
