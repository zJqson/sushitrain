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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Live Compose subtitle overlay matching S10 LiveSubsDrawable.java (541 + 541b):
 * - 18 offline .ttf/.otf fonts via YtFontStore
 * - ALL 11 effects (incl. true flip+fade reveal with zero box!)
 * - Single-node graphicsLayer perspective per word (zero nested perspective distortion!)
 * - Neon glow halos, 4 plate modes, stacked word glosses, coloured sentence underlines
 */
@OptIn(ExperimentalLayoutApi::class)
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
    modifier: Modifier = Modifier,
) {
    val latch = remember(cues) { YtColourStyle.PerCueLatch() }
    val clock = remember(cues) { YtOverlayClock() }
    val fxState = remember { YtColourStyle.EffectState() }
    var timeSec by remember(cues) { mutableDoubleStateOf((positionMs() - delayMs) / 1000.0) }

    LaunchedEffect(cues, isPlaying, delayMs, if (isPlaying) 0L else pausedAtMs) {
        if (!isPlaying) {
            val raw = positionMs()
            val sm = clock.smooth(raw, isPlaying = false)
            timeSec = (sm - delayMs) / 1000.0
            return@LaunchedEffect
        }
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

    BoxWithConstraints(modifier.fillMaxSize()) {
        val density = LocalDensity.current
        val pw = with(density) { maxWidth.toPx() }
        val ph = with(density) { maxHeight.toPx() }
        if (pw <= 0f || ph <= 0f) return@BoxWithConstraints

        val cueIdx = cues.cueAt(timeSec)
        if (cueIdx < 0) {
            latch.reset()
            return@BoxWithConstraints
        }
        val effT = latch.latch(cueIdx, timeSec)
        val cue = cues.cues[cueIdx]
        val isFlipFade = style.effect == "flip"
        val isFlipOut = style.effect == "flip_out"
        val isBox = style.effect == "box"
        val isKaraoke = style.effect == "karaoke"
        val isTypewriter = style.effect == "typewriter"
        val lineFade = if (isFlipFade) YtColourStyle.flipLineFade(effT, cue.start, cue.end) else 1f
        val plateFade = if (isFlipFade) YtColourStyle.flipPlateFadeIn(effT, cue.start) * lineFade else 1f
        val sentFade = if (isFlipFade) YtColourStyle.flipSentFadeIn(effT, cue.start) * lineFade else 1f

        val vw = max(1, videoWidth).toFloat()
        val vh = max(1, videoHeight).toFloat()
        val scaleFit = min(pw / vw, ph / vh)
        val areaW = vw * scaleFit
        val areaH = vh * scaleFit
        val areaBottomGapPx = (ph - areaH) * 0.5f + areaH * 0.055f

        val fsPx = YtColourStyle.baseFontSize(areaH, style.fontScale)
        val fsSp = with(density) { fsPx.toSp() }
        val glossSp = with(density) { (fsPx * 0.44f).toSp() }
        val sentSp = with(density) { (fsPx * 0.56f).toSp() }
        val fsDp = with(density) { fsPx.toDp() }
        val maxPlateDp = with(density) { (areaW * 0.94f).toDp() }
        val bottomPadDp = with(density) { areaBottomGapPx.toDp() }
        val camDist = max(8f, (420f * max(1f, density.density)) / 72f)

        val basePlateAlpha = YtColourStyle.plateAlpha(style.plate)
        val drawPlateAlpha = (basePlateAlpha / 255f * plateFade).coerceIn(0f, 1f)
        val noPlate = style.plate == "none"
        val plateColor = Color(0xFF0C0E16).copy(alpha = drawPlateAlpha)

        val effLook = YtColourStyle.resolveLook(prefLook, mainLook)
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
                    .align(Alignment.BottomCenter)
                    .padding(bottom = bottomPadDp)
                    .widthIn(max = maxPlateDp)
                    .semantics { contentDescription = "Live subtitles ${style.effect}" }
                    .background(plateColor, RoundedCornerShape(fsDp * 0.42f))
                    .padding(
                        horizontal = if (noPlate) fsDp * 0.30f else fsDp * 0.62f,
                        vertical = if (noPlate) fsDp * 0.12f else fsDp * 0.28f,
                    ),
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(fsDp * 0.34f, Alignment.CenterHorizontally),
                    verticalArrangement = Arrangement.spacedBy(fsDp * 0.14f),
                ) {
                    for (i in cue.tokens.indices) {
                        val tok = cue.tokens[i]
                        YtColourStyle.computeEffect(
                            out = fxState,
                            effect = style.effect,
                            t = effT,
                            s = tok.start,
                            e = tok.end,
                            wordIndex = i,
                            totalCodePoints = tok.codePoints,
                            flipMs = style.flipMs,
                            cueStart = cue.start,
                            cueEnd = cue.end,
                        )
                        val tokAlpha = fxState.opacity.coerceIn(0f, 1f)
                        val metaAlpha = if (isFlipFade || isFlipOut) tokAlpha else 1f
                        val tokColor = Color(YtColourStyle.palColorArgb(tok.colIdx))
                        val actColor = if (isBox) Color(YtColourStyle.ACTIVE_GREEN) else tokColor
                        val drawText =
                            if (isTypewriter && fxState.visibleChars >= 0) {
                                YtColourStyle.sliceCodePoints(tok.text, fxState.visibleChars)
                            } else {
                                tok.text
                            }
                        val hot = fxState.active || ((isFlipFade || isFlipOut) && fxState.flipping)
                        val dyPx = fxState.translateYEm * fsPx

                        // Capture immutable snapshot before Compose records lambdas.
                        val rotY = fxState.rotYDeg
                        val rotX = fxState.rotXDeg
                        val sc = fxState.scale
                        val isActive = fxState.active
                        val showCaret = isTypewriter && fxState.showCaret && fxState.active
                        val kPct = fxState.karaokePct

                        val boxMod =
                            if (isBox && isActive) {
                                Modifier
                                    .background(Color(YtColourStyle.ACTIVE_BOX_FILL), RoundedCornerShape(fsDp * 0.22f))
                                    .border(maxOf(1.dp, fsDp * 0.055f), Color(YtColourStyle.ACTIVE_GREEN), RoundedCornerShape(fsDp * 0.22f))
                            } else {
                                Modifier
                            }

                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = boxMod.padding(horizontal = fsDp * 0.14f, vertical = fsDp * 0.04f),
                        ) {
                            // Single-node perspective transform on the word ONLY (no nested perspective ancestors).
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier =
                                    Modifier.graphicsLayer {
                                        alpha = tokAlpha
                                        translationY = dyPx
                                        scaleX = sc
                                        scaleY = sc
                                        rotationY = rotY
                                        rotationX = rotX
                                        cameraDistance = camDist
                                    },
                            ) {
                                if (isKaraoke) {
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
                                                color = if (style.glow) (if (isActive) actColor else tokColor) else Color(0x99000000),
                                                drawStyle = Stroke(width = max(1.5f, fsPx * 0.07f), join = StrokeJoin.Round, cap = StrokeCap.Round),
                                                shadow = if (style.glow) Shadow(if (isActive) actColor else tokColor, Offset.Zero, fsPx * 0.34f) else null,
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
                                                brush = brush,
                                            ),
                                        maxLines = 1,
                                    )
                                } else if (style.glow) {
                                    val neon = if (hot) actColor else tokColor
                                    Text(
                                        text = drawText,
                                        style =
                                            TextStyle(
                                                fontFamily = wordFont,
                                                fontWeight = FontWeight.Bold,
                                                fontSize = fsSp,
                                                color = neon.copy(alpha = if (hot) 0.55f else 0.36f),
                                                drawStyle = Stroke(width = max(5f, fsPx * 0.24f), join = StrokeJoin.Round, cap = StrokeCap.Round),
                                                shadow = Shadow(neon, Offset.Zero, fsPx * 0.36f),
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
                                                color = neon,
                                                drawStyle = Stroke(width = max(2f, fsPx * (if (hot) 0.095f else 0.072f)), join = StrokeJoin.Round, cap = StrokeCap.Round),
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
                                                color = Color.White,
                                            ),
                                        maxLines = 1,
                                    )
                                } else {
                                    Text(
                                        text = drawText,
                                        style =
                                            TextStyle(
                                                fontFamily = wordFont,
                                                fontWeight = FontWeight.Bold,
                                                fontSize = fsSp,
                                                color = Color(0xD9000000),
                                                drawStyle = Stroke(width = max(2f, fsPx * 0.08f), join = StrokeJoin.Round, cap = StrokeCap.Round),
                                                shadow = Shadow(Color(0xB3000000), Offset(0f, max(1.5f, fsPx * 0.06f)), 1f),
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
                                                color = if (isBox && isActive) Color(YtColourStyle.ACTIVE_GREEN) else tokColor,
                                            ),
                                        maxLines = 1,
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
                            Spacer(Modifier.height(fsDp * 0.06f))
                            val baseUnderAlpha = if (style.glow && noPlate) 140f / 255f else 235f / 255f
                            val underAlpha = (baseUnderAlpha * metaAlpha).coerceIn(0f, 1f)
                            Box(
                                Modifier
                                    .width((fsDp * (drawText.length.coerceAtLeast(1) * 0.56f)).coerceAtLeast(fsDp * 0.45f))
                                    .height(maxOf(2.dp, fsDp * 0.11f))
                                    .background(tokColor.copy(alpha = underAlpha), RoundedCornerShape(999.dp)),
                            )
                            if (tok.gloss.isNotEmpty() && metaAlpha > 0.01f) {
                                Spacer(Modifier.height(fsDp * 0.10f))
                                Box(contentAlignment = Alignment.Center) {
                                    Text(
                                        text = tok.gloss,
                                        style =
                                            TextStyle(
                                                fontFamily = uiBold,
                                                fontWeight = FontWeight.Bold,
                                                fontSize = glossSp,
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
                                                color = tokColor.copy(alpha = metaAlpha),
                                            ),
                                        maxLines = 1,
                                    )
                                }
                            }
                        }
                    }
                }
                if (sentLines.isNotEmpty() && sentFade > 0.01f) {
                    Spacer(Modifier.height(fsDp * 0.22f))
                    for ((lineText, spans) in sentLines) {
                        var layoutResult by remember(lineText, spans, sentSp) { mutableStateOf<TextLayoutResult?>(null) }
                        Box(
                            modifier =
                                Modifier.drawBehind {
                                    val lr = layoutResult ?: return@drawBehind
                                    val strokeW = max(2f, fsPx * 0.06f)
                                    for (sp in spans) {
                                        val len = lineText.length
                                        val a = sp.start.coerceIn(0, len)
                                        val b = sp.end.coerceIn(0, len)
                                        if (b <= a) continue
                                        val col = Color(YtColourStyle.palColorArgb(sp.colIdx)).copy(alpha = sentFade)
                                        val startLine = lr.getLineForOffset(a)
                                        val endLine = lr.getLineForOffset((b - 1).coerceAtLeast(a))
                                        for (ln in startLine..endLine) {
                                            val ls = max(a, lr.getLineStart(ln))
                                            val le = min(b, lr.getLineEnd(ln, visibleEnd = true))
                                            if (le <= ls) continue
                                            val x0 = lr.getHorizontalPosition(ls, usePrimaryDirection = true)
                                            val x1 = lr.getHorizontalPosition(le, usePrimaryDirection = true)
                                            val leftX = min(x0, x1)
                                            val rightX = max(x0, x1)
                                            if (rightX > leftX) {
                                                val uy = lr.getLineBottom(ln) + max(1f, fsPx * 0.03f)
                                                drawLine(col, Offset(leftX, uy), Offset(rightX, uy), strokeWidth = strokeW, cap = StrokeCap.Round)
                                            }
                                        }
                                    }
                                },
                        ) {
                            Text(
                                text = lineText,
                                style =
                                    TextStyle(
                                        fontFamily = uiReg,
                                        fontSize = sentSp,
                                        color = Color(0xE6000000).copy(alpha = 0.9f * sentFade),
                                        drawStyle = Stroke(width = max(2f, fsPx * 0.07f), join = StrokeJoin.Round),
                                    ),
                                textAlign = TextAlign.Center,
                            )
                            Text(
                                text = lineText,
                                style =
                                    TextStyle(
                                        fontFamily = uiReg,
                                        fontSize = sentSp,
                                        color = Color(0xFFF4F6FA).copy(alpha = sentFade),
                                    ),
                                textAlign = TextAlign.Center,
                                onTextLayout = { layoutResult = it },
                            )
                        }
                        Spacer(Modifier.height(fsDp * 0.12f))
                    }
                }
            }
        }
    }
}
