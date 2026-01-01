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

private const val BELL = "M12 3.6 C8.6 3.6 6.4 6.2 6.4 9.6 L6.4 14.6 L4.4 17.6 L19.6 17.6 L17.6 14.6 L17.6 9.6 C17.6 6.2 15.4 3.6 12 3.6 Z"
private const val BELL_CLAPPER = "M10 20 C10.4 20.8 11.1 21.2 12 21.2 C12.9 21.2 13.6 20.8 14 20"

internal object YtIcons {
    val Home by lazy { icon("yt home", lines = listOf("M4 10.4 L12 3.7 L20 10.4 L20 20.2 L14.6 20.2 L14.6 14.4 L9.4 14.4 L9.4 20.2 L4 20.2 Z")) }
    val HomeFilled by lazy { icon("yt home filled", fills = listOf("M3.3 10.1 L12 2.8 L20.7 10.1 L20.7 21 L14.2 21 L14.2 14.8 L9.8 14.8 L9.8 21 L3.3 21 Z")) }
    val Subscriptions by lazy {
        icon("yt subscriptions", lines = listOf("M7.5 3.5 L16.5 3.5", "M5.5 6.5 L18.5 6.5", "M3.8 9.6 L20.2 9.6 L20.2 20.4 L3.8 20.4 Z"), fills = listOf("M10 12.2 L15.4 15 L10 17.8 Z"))
    }
    val SubscriptionsFilled by lazy {
        icon("yt subscriptions filled", lines = listOf("M7.5 3.5 L16.5 3.5", "M5.5 6.5 L18.5 6.5"), fills = listOf("M3 9 L21 9 L21 21 L3 21 Z M10 12 L10 18 L15.8 15 Z"))
    }
    val Bell by lazy { icon("yt bell", lines = listOf(BELL, BELL_CLAPPER)) }
    val BellFilled by lazy { icon("yt bell filled", fills = listOf(BELL), lines = listOf(BELL_CLAPPER)) }
    val Search by lazy { icon("yt search", lines = listOf("M10.6 4.2 A6.4 6.4 0 1 1 10.59 4.2 Z", "M15.3 15.3 L20.3 20.3"), width = 1.8f) }
    val Back by lazy { icon("yt back", lines = listOf("M20 12 L5 12", "M11.5 5.5 L5 12 L11.5 18.5"), width = 1.8f) }
    val Chevron by lazy { icon("yt chevron", lines = listOf("M9 5 L16 12 L9 19"), width = 1.8f) }
    val More by lazy {
        icon(
            "yt more",
            fills = listOf("M12 3.6 a1.7 1.7 0 1 0 0.01 0 Z", "M12 10.3 a1.7 1.7 0 1 0 0.01 0 Z", "M12 17 a1.7 1.7 0 1 0 0.01 0 Z"),
        )
    }
    val MoreSideways by lazy {
        icon(
            "yt more sideways",
            fills = listOf("M4.8 10.3 a1.7 1.7 0 1 0 0.01 0 Z", "M12 10.3 a1.7 1.7 0 1 0 0.01 0 Z", "M19.2 10.3 a1.7 1.7 0 1 0 0.01 0 Z"),
        )
    }
    val Like by lazy {
        icon(
            "yt like",
            lines =
                listOf(
                    "M7.4 10.4 L7.4 20.2 L3.8 20.2 L3.8 10.4 Z",
                    "M7.4 10.4 L11.4 3.6 C12.9 3.4 13.9 4.5 13.7 6.1 L13.1 9.6 L18.6 9.6 C20 9.6 20.9 10.8 20.6 12.1 L18.9 18.6 C18.7 19.5 17.9 20.2 17 20.2 L7.4 20.2",
                ),
        )
    }
    val LikeFilled by lazy {
        icon(
            "yt like filled",
            fills =
                listOf(
                    "M3 10 L7 10 L7 21 L3 21 Z",
                    "M8.2 10.2 L11.3 3 C13.3 2.7 14.6 4.2 14.4 6.1 L13.9 9 L19 9 C20.6 9 21.7 10.6 21.3 12.2 L19.5 19 C19.2 20.2 18.2 21 17 21 L8.2 21 Z",
                ),
        )
    }
    val Share by lazy { icon("yt share", lines = listOf("M13.2 8.6 L13.2 4.4 L21 11.5 L13.2 18.6 L13.2 14.6 C8.2 14.6 5 16.4 3.2 19.6 C3.7 13.8 6.8 9.2 13.2 8.6 Z")) }
    val Download by lazy { icon("yt download", lines = listOf("M12 3.6 L12 15", "M7.2 10.4 L12 15.2 L16.8 10.4", "M5 20.2 L19 20.2"), width = 1.7f) }
    val Mic by lazy {
        icon("yt mic", fills = listOf("M9 6 a3 3 0 0 1 6 0 L15 11 a3 3 0 0 1 -6 0 Z"), lines = listOf("M6.4 11 a5.6 5.6 0 0 0 11.2 0", "M12 16.6 L12 20.6"))
    }
    val YourVideos by lazy { icon("yt your videos", lines = listOf("M3.8 5 L20.2 5 L20.2 19 L3.8 19 Z"), fills = listOf("M10 9 L15.2 12 L10 15 Z")) }
    val Folder by lazy { icon("yt folder", lines = listOf("M3.5 6 L9.4 6 L11.4 8 L20.5 8 L20.5 18.4 L3.5 18.4 Z")) }
    val Music by lazy { icon("yt music", lines = listOf("M12 3.8 a8.2 8.2 0 1 0 0.01 0 Z"), fills = listOf("M9.6 8.4 L16 12 L9.6 15.6 Z")) }
    val Playlist by lazy { icon("yt playlist", lines = listOf("M4 7 L17 7", "M4 12 L12 12", "M4 17 L12 17"), fills = listOf("M14.5 11.5 L20.5 15 L14.5 18.5 Z")) }
    val Person by lazy {
        icon("yt switch account", lines = listOf("M4.6 4.6 L19.4 4.6 L19.4 19.4 L4.6 19.4 Z", "M12 8 a2.4 2.4 0 1 0 0.01 0 Z", "M7.6 17 C8.6 14.4 15.4 14.4 16.4 17"))
    }
    val Gear by lazy { icon("yt settings", lines = listOf("M10.26 5.01 L10.55 2.81 L13.45 2.81 L13.74 5.01 L15.71 5.83 L17.47 4.48 L19.52 6.53 L18.17 8.29 L18.99 10.26 L21.19 10.55 L21.19 13.45 L18.99 13.74 L18.17 15.71 L19.52 17.47 L17.47 19.52 L15.71 18.17 L13.74 18.99 L13.45 21.19 L10.55 21.19 L10.26 18.99 L8.29 18.17 L6.53 19.52 L4.48 17.47 L5.83 15.71 L5.01 13.74 L2.81 13.45 L2.81 10.55 L5.01 10.26 L5.83 8.29 L4.48 6.53 L6.53 4.48 L8.29 5.83 Z", "M12 8.8 a3.2 3.2 0 1 0 0.01 0 Z")) }
    val Account by lazy {
        icon("yt account", lines = listOf("M12 3.4 a8.6 8.6 0 1 0 0.01 0 Z", "M12 7.6 a3 3 0 1 0 0.01 0 Z", "M6.2 18.2 C7.6 15.8 16.4 15.8 17.8 18.2"))
    }
    val History by lazy { icon("yt history", lines = listOf("M4.2 12 a7.8 7.8 0 1 0 2.3 -5.5", "M4 4.5 L4 8.5 L8 8.5", "M12 8 L12 12.4 L15 14.2")) }
}
