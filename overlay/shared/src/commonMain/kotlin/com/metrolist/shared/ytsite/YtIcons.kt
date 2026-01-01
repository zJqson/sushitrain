package com.metrolist.shared.ytsite

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

/*
 * Our own icons drawn in the shape of the YouTube app's (house, subscriptions box, bell, round magnifier, thumbs, share
 * arrow, download), 24 x 24, tinted where they are used.
 */

private fun icon(
    name: String,
    lines: List<String> = emptyList(),
    fills: List<String> = emptyList(),
    width: Float = 1.6f,
): ImageVector {
    val builder = ImageVector.Builder(name = name, defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f)
    fills.forEach {
        builder.addPath(pathData = addPathNodes(it), fill = SolidColor(Color.White), pathFillType = PathFillType.EvenOdd)
    }
    lines.forEach {
        builder.addPath(
            pathData = addPathNodes(it),
            stroke = SolidColor(Color.White),
            strokeLineWidth = width,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        )
    }
    return builder.build()
}

private const val BELL = "M12 2.6 C8.2 2.6 5.9 5.6 5.9 9.6 L5.9 15.8 L3.9 19.2 L20.1 19.2 L18.1 15.8 L18.1 9.6 C18.1 5.6 15.8 2.6 12 2.6 Z"
private const val BELL_CLAPPER = "M9.6 21 C10.1 22 11 22.4 12 22.4 C13 22.4 13.9 22 14.4 21"
private const val THUMB_PALM = "M6.5 10.1 L6.5 21.9 L2.2 21.9 L2.2 10.1 Z"
private const val THUMB =
    "M6.5 10.1 L11.3 1.9 C13.1 1.7 14.3 3 14 4.9 L13.3 9.1 L19.9 9.1 C21.6 9.1 22.7 10.6 22.3 12.1 L20.3 19.9 C20 21 19.1 21.9 18 21.9 L6.5 21.9"

internal object YtIcons {
    // the bottom bar's glyphs as the S10's app draws them: a house whose roof overhangs the walls, and one bar over a
    // rounded screen for Subscriptions (measured from its bar, 1 unit = 1 dp)
    val Home by lazy {
        icon(
            "yt home",
            lines =
                listOf(
                    "M2 9.1 L12 3 L22 9.1",
                    "M4 8.4 L4 19.5 C4 20.4 4.6 21 5.5 21 L9.9 21 L9.9 15.2 C9.9 14.5 10.4 14 11.1 14 L12.9 14 C13.6 14 14.1 14.5 14.1 15.2 L14.1 21 L18.5 21 C19.4 21 20 20.4 20 19.5 L20 8.4",
                ),
            width = 2.1f,
        )
    }
    val HomeFilled by lazy {
        icon(
            "yt home filled",
            fills =
                listOf(
                    "M12 2 L22.7 8.6 C23.4 9 23.1 10 22.3 10 L21.1 10 L21.1 20.5 C21.1 21.4 20.5 22 19.6 22 L14.2 22 L14.2 14 L9.8 14 L9.8 22 L4.4 22 C3.5 22 2.9 21.4 2.9 20.5 L2.9 10 L1.7 10 C0.9 10 0.6 9 1.3 8.6 Z",
                ),
        )
    }
    val Subscriptions by lazy {
        icon(
            "yt subscriptions",
            lines =
                listOf(
                    "M5.4 2.4 L18.6 2.4",
                    "M3.5 6.2 L20.5 6.2 C21.4 6.2 22 6.8 22 7.7 L22 19.5 C22 20.4 21.4 21 20.5 21 L3.5 21 C2.6 21 2 20.4 2 19.5 L2 7.7 C2 6.8 2.6 6.2 3.5 6.2 Z",
                ),
            fills = listOf("M10 9.8 L16.2 13.6 L10 17.4 Z"),
            width = 2.1f,
        )
    }
    val SubscriptionsFilled by lazy {
        icon(
            "yt subscriptions filled",
            lines = listOf("M5.4 2.4 L18.6 2.4"),
            fills =
                listOf(
                    "M3 5 L21 5 C22.2 5 23 5.8 23 7 L23 19.8 C23 21 22.2 21.8 21 21.8 L3 21.8 C1.8 21.8 1 21 1 19.8 L1 7 C1 5.8 1.8 5 3 5 Z M10 9.4 L10 17.4 L16.6 13.4 Z",
                ),
            width = 2.2f,
        )
    }
    // the glyphs of the menus
    val Queue by lazy { icon("yt play next", lines = listOf("M3 6 L17 6", "M3 11 L13 11", "M3 16 L11 16"), fills = listOf("M14.5 12.5 L21.5 16.5 L14.5 20.5 Z"), width = 2f) }
    val Clock by lazy { icon("yt clock", lines = listOf("M12 3 A9 9 0 1 1 11.99 3 Z", "M12 7 L12 12 L15.6 14.2"), width = 1.9f) }
    val Bookmark by lazy { icon("yt save", lines = listOf("M6 3.5 L18 3.5 L18 20.5 L12 16.2 L6 20.5 Z"), width = 1.9f) }
    val Remove by lazy { icon("yt remove", lines = listOf("M12 3 A9 9 0 1 1 11.99 3 Z", "M8.8 8.8 L15.2 15.2", "M15.2 8.8 L8.8 15.2"), width = 1.9f) }
    val Block by lazy { icon("yt not interested", lines = listOf("M12 3 A9 9 0 1 1 11.99 3 Z", "M5.8 5.8 L18.2 18.2"), width = 1.9f) }
    val Speed by lazy { icon("yt speed", lines = listOf("M5 18.5 A9 9 0 1 1 19 18.5", "M12 13 L16.5 8.5"), width = 2f) }
    val Down by lazy { icon("yt down", lines = listOf("M5 9 L12 16 L19 9"), width = 2f) }
    val FillIn by lazy { icon("yt fill in", lines = listOf("M17.5 17.5 L6.5 6.5", "M6.5 15 L6.5 6.5 L15 6.5"), width = 2f) }
    val Captions by lazy {
        icon(
            "yt captions",
            lines = listOf("M3 5.5 L21 5.5 L21 18.5 L3 18.5 Z", "M10.6 10 C9 9 6.6 9.5 6.6 12 C6.6 14.5 9 15 10.6 14", "M17.4 10 C15.8 9 13.4 9.5 13.4 12 C13.4 14.5 15.8 15 17.4 14"),
            width = 1.8f,
        )
    }
    val Bell by lazy { icon("yt bell", lines = listOf(BELL, BELL_CLAPPER), width = 2f) }
    val BellFilled by lazy { icon("yt bell filled", fills = listOf(BELL), lines = listOf(BELL_CLAPPER), width = 2f) }
    val Search by lazy { icon("yt search", lines = listOf("M10 3.3 A6.8 6.8 0 1 1 9.99 3.3 Z", "M15 15 L21 21"), width = 2f) }
    val Back by lazy { icon("yt back", lines = listOf("M20.5 12 L4.5 12", "M11.5 5 L4.5 12 L11.5 19"), width = 2f) }
    val Chevron by lazy { icon("yt chevron", lines = listOf("M8.5 4.5 L16 12 L8.5 19.5"), width = 2f) }
    val Plus by lazy { icon("yt plus", lines = listOf("M12 3.5 L12 20.5", "M3.5 12 L20.5 12"), width = 1.8f) }
    val More by lazy {
        icon(
            "yt more",
            fills = listOf("M12 3.1 a2.1 2.1 0 1 0 0.01 0 Z", "M12 9.9 a2.1 2.1 0 1 0 0.01 0 Z", "M12 16.7 a2.1 2.1 0 1 0 0.01 0 Z"),
        )
    }
    val MoreSideways by lazy {
        icon(
            "yt more sideways",
            fills = listOf("M5.6 9.9 a2.1 2.1 0 1 0 0.01 0 Z", "M12 9.9 a2.1 2.1 0 1 0 0.01 0 Z", "M18.4 9.9 a2.1 2.1 0 1 0 0.01 0 Z"),
        )
    }
    val Like by lazy { icon("yt like", lines = listOf(THUMB_PALM, THUMB), width = 2.2f) }
    val LikeFilled by lazy {
        icon(
            "yt like filled",
            fills =
                listOf(
                    "M1.6 9.6 L6.2 9.6 L6.2 22.4 L1.6 22.4 Z",
                    "M7.6 9.8 L11.2 1.2 C13.6 0.9 15.1 2.6 14.9 4.9 L14.2 8.4 L20.4 8.4 C22.2 8.4 23.5 10.3 23.1 12.2 L21 20.2 C20.6 21.6 19.4 22.4 18 22.4 L7.6 22.4 Z",
                ),
        )
    }
    val Share by lazy {
        icon("yt share", lines = listOf("M13.5 7.8 L13.5 2.6 L23 11.4 L13.5 20.3 L13.5 15.3 C7.4 15.3 3.4 17.5 1.1 21.4 C1.8 14.3 5.6 8.6 13.5 7.8 Z"), width = 2.2f)
    }
    val Download by lazy { icon("yt download", lines = listOf("M12 3 L12 15.4", "M6.6 10 L12 15.6 L17.4 10", "M5 21 L19 21"), width = 2.3f) }
    val Mic by lazy {
        icon("yt mic", fills = listOf("M7.8 5.6 a4.2 4.2 0 0 1 8.4 0 L16.2 10.4 a4.2 4.2 0 0 1 -8.4 0 Z"), lines = listOf("M4.6 10.6 a7.4 7.4 0 0 0 14.8 0", "M12 18.2 L12 22.4"), width = 2.6f)
    }
    val YourVideos by lazy { icon("yt your videos", lines = listOf("M2 4.4 L22 4.4 L22 19.6 L2 19.6 Z"), fills = listOf("M9.6 8.4 L16.2 12 L9.6 15.6 Z"), width = 2.2f) }
    val Folder by lazy { icon("yt folder", lines = listOf("M3 5.4 L9.4 5.4 L11.6 7.8 L21 7.8 L21 19 L3 19 Z"), width = 1.8f) }
    val Music by lazy { icon("yt music", lines = listOf("M12 3 a9 9 0 1 0 0.01 0 Z"), fills = listOf("M9.4 7.9 L16.4 12 L9.4 16.1 Z"), width = 1.8f) }
    val Playlist by lazy { icon("yt playlist", lines = listOf("M3 6.5 L18 6.5", "M3 12 L12 12", "M3 17.5 L12 17.5"), fills = listOf("M14.5 11 L21.5 15 L14.5 19 Z"), width = 2f) }
    val Person by lazy {
        icon("yt switch account", lines = listOf("M3.6 3.6 L20.4 3.6 L20.4 20.4 L3.6 20.4 Z", "M12 7.4 a2.8 2.8 0 1 0 0.01 0 Z", "M7 18 C8.2 15 15.8 15 17 18"), width = 1.8f)
    }
    val Account by lazy {
        icon("yt account", lines = listOf("M12 2.8 a9.2 9.2 0 1 0 0.01 0 Z", "M12 7.2 a3.2 3.2 0 1 0 0.01 0 Z", "M5.8 18.4 C7.4 15.8 16.6 15.8 18.2 18.4"), width = 1.8f)
    }
    /** The hat and glasses of Incognito. */
    val Incognito by lazy {
        icon(
            "yt incognito",
            lines = listOf("M6.4 10.4 L8.2 3.8 L11 5 L13 5 L15.8 3.8 L17.6 10.4", "M2.6 11 L21.4 11", "M10.4 16.6 C11.4 15.6 12.6 15.6 13.6 16.6"),
            fills = listOf("M7.2 14.2 a3 3 0 1 0 0.01 0 Z M7.2 15.9 a1.3 1.3 0 1 0 0.01 0 Z", "M16.8 14.2 a3 3 0 1 0 0.01 0 Z M16.8 15.9 a1.3 1.3 0 1 0 0.01 0 Z"),
            width = 1.8f,
        )
    }
    /** The "((•))" of a live badge. */
    val Live by lazy {
        icon(
            "yt live",
            fills = listOf("M12 9.6 a2.4 2.4 0 1 0 0.01 0 Z"),
            lines = listOf("M7.6 7.6 C5.2 10 5.2 14 7.6 16.4", "M16.4 7.6 C18.8 10 18.8 14 16.4 16.4", "M4.4 4.6 C0.4 8.8 0.4 15.2 4.4 19.4", "M19.6 4.6 C23.6 8.8 23.6 15.2 19.6 19.4"),
            width = 2f,
        )
    }
    val Gear by lazy { icon("yt settings", lines = listOf("M10.26 5.01 L10.55 2.81 L13.45 2.81 L13.74 5.01 L15.71 5.83 L17.47 4.48 L19.52 6.53 L18.17 8.29 L18.99 10.26 L21.19 10.55 L21.19 13.45 L18.99 13.74 L18.17 15.71 L19.52 17.47 L17.47 19.52 L15.71 18.17 L13.74 18.99 L13.45 21.19 L10.55 21.19 L10.26 18.99 L8.29 18.17 L6.53 19.52 L4.48 17.47 L5.83 15.71 L5.01 13.74 L2.81 13.45 L2.81 10.55 L5.01 10.26 L5.83 8.29 L4.48 6.53 L6.53 4.48 L8.29 5.83 Z", "M12 8.8 a3.2 3.2 0 1 0 0.01 0 Z"), width = 1.9f) }
    val History by lazy { icon("yt history", lines = listOf("M3.6 12 a8.4 8.4 0 1 0 2.5 -6", "M3.4 3.6 L3.4 8.2 L8 8.2", "M12 7.6 L12 12.4 L15.4 14.4"), width = 1.8f) }
}
