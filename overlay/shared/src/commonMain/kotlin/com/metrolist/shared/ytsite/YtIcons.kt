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

private const val BELL = "M12 2.6 C7.9 2.6 5.3 5.7 5.3 9.8 L5.3 15.8 L3 19.2 L21 19.2 L18.7 15.8 L18.7 9.8 C18.7 5.7 16.1 2.6 12 2.6 Z"
private const val BELL_CLAPPER = "M9.6 21.6 C10.1 22.6 11 23 12 23 C13 23 13.9 22.6 14.4 21.6"
private const val THUMB_PALM = "M6.5 10.1 L6.5 21.9 L2.2 21.9 L2.2 10.1 Z"
private const val THUMB =
    "M6.5 10.1 L11.3 1.9 C13.1 1.7 14.3 3 14 4.9 L13.3 9.1 L19.9 9.1 C21.6 9.1 22.7 10.6 22.3 12.1 L20.3 19.9 C20 21 19.1 21.9 18 21.9 L6.5 21.9"

internal object YtIcons {
    // the bottom bar's glyphs fill the 24 box like the S10's (about 22 x 20), with its stroke weight
    val Home by lazy {
        icon("yt home", lines = listOf("M2.8 10.3 L12 3 L21.2 10.3 L21.2 21 L14.9 21 L14.9 14.8 L9.1 14.8 L9.1 21 L2.8 21 Z"), width = 2f)
    }
    val HomeFilled by lazy {
        icon("yt home filled", fills = listOf("M2 9.9 L12 2 L22 9.9 L22 22 L14.6 22 L14.6 15.4 L9.4 15.4 L9.4 22 L2 22 Z"))
    }
    val Subscriptions by lazy {
        icon(
            "yt subscriptions",
            lines = listOf("M7.8 2.8 L16.2 2.8", "M5 6.4 L19 6.4", "M2.6 10 L21.4 10 L21.4 21.2 L2.6 21.2 Z"),
            fills = listOf("M10 12.6 L15.8 15.6 L10 18.6 Z"),
            width = 2f,
        )
    }
    val SubscriptionsFilled by lazy {
        icon(
            "yt subscriptions filled",
            lines = listOf("M7.8 2.8 L16.2 2.8", "M5 6.4 L19 6.4"),
            fills = listOf("M1.8 9.2 L22.2 9.2 L22.2 22.2 L1.8 22.2 Z M10 12.4 L10 19 L16.2 15.7 Z"),
            width = 2f,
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
            fills = listOf("M12 3.3 a1.9 1.9 0 1 0 0.01 0 Z", "M12 10.1 a1.9 1.9 0 1 0 0.01 0 Z", "M12 16.9 a1.9 1.9 0 1 0 0.01 0 Z"),
        )
    }
    val MoreSideways by lazy {
        icon(
            "yt more sideways",
            fills = listOf("M5.6 10.1 a1.9 1.9 0 1 0 0.01 0 Z", "M12 10.1 a1.9 1.9 0 1 0 0.01 0 Z", "M18.4 10.1 a1.9 1.9 0 1 0 0.01 0 Z"),
        )
    }
    val Like by lazy { icon("yt like", lines = listOf(THUMB_PALM, THUMB), width = 1.9f) }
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
        icon("yt share", lines = listOf("M13.5 7.8 L13.5 2.6 L23 11.4 L13.5 20.3 L13.5 15.3 C7.4 15.3 3.4 17.5 1.1 21.4 C1.8 14.3 5.6 8.6 13.5 7.8 Z"), width = 1.9f)
    }
    val Download by lazy { icon("yt download", lines = listOf("M12 2.4 L12 15.6", "M6.4 10.2 L12 15.8 L17.6 10.2", "M4 21.4 L20 21.4"), width = 2f) }
    val Mic by lazy {
        icon("yt mic", fills = listOf("M9 6 a3 3 0 0 1 6 0 L15 11 a3 3 0 0 1 -6 0 Z"), lines = listOf("M6.2 11 a5.8 5.8 0 0 0 11.6 0", "M12 16.8 L12 21"), width = 1.9f)
    }
    val YourVideos by lazy { icon("yt your videos", lines = listOf("M3 4.4 L21 4.4 L21 19.6 L3 19.6 Z"), fills = listOf("M9.8 8.6 L15.8 12 L9.8 15.4 Z"), width = 1.8f) }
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
