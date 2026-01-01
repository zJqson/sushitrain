package com.metrolist.shared.ytsite

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.jtube_icon
import com.metrolist.shared.ui.icons.MetrolistIcons
import org.jetbrains.compose.resources.painterResource

internal val YtRed = Color(0xFFFF0033)
// pure black like the S10's (its screen is AMOLED)
internal val YtBlack = Color(0xFF000000)
internal val YtCard = Color(0xFF212121)
internal val YtChip = Color(0xFF272727)
internal val YtGrey = Color(0xFFAAAAAA)
internal val YtWhite = Color(0xFFF1F1F1)
internal val YtPanel = Color(0xFF1F1F1F)
internal val YtField = Color(0xFF353535)

private val YtColors =
    darkColorScheme(
        primary = Color(0xFF3EA6FF),
        onPrimary = Color(0xFF0F0F0F),
        background = YtBlack,
        onBackground = Color(0xFFF1F1F1),
        surface = YtBlack,
        onSurface = Color(0xFFF1F1F1),
        surfaceVariant = YtChip,
        onSurfaceVariant = YtGrey,
        outline = Color(0xFF3F3F3F),
    )

/** The YouTube screens are always dark, like the look on Jason's phone, whatever the app's own theme is. */
@Composable
internal fun YtTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = YtColors, typography = MaterialTheme.typography, content = content)
}

/** A scrolling list of full-width video cards (the home feed, a search, a channel, history). */
@Composable
internal fun YtVideoList(
    feed: YtFeed,
    listState: LazyListState,
    onOpen: (YtVideo) -> Unit,
    onChannel: (YtVideo) -> Unit,
    header: (@Composable () -> Unit)? = null,
    /** Small rows (picture left) as on a channel's "Videos" tab, instead of the big cards. */
    compact: Boolean = false,
    emptyContent: @Composable () -> Unit,
) {
    val nearEnd by remember(listState) {
        derivedStateOf {
            val info = listState.layoutInfo
            val last = info.visibleItemsInfo.lastOrNull()?.index ?: 0
            info.totalItemsCount > 0 && last >= info.totalItemsCount - 4
        }
    }
    LaunchedEffect(nearEnd, feed.videos.size) {
        if (nearEnd && feed.videos.isNotEmpty()) feed.loadMore()
    }
    LaunchedEffect(feed) {
        if (!feed.loadedOnce && !feed.loading) feed.refresh()
    }
    LazyColumn(state = listState, modifier = Modifier.fillMaxSize()) {
        if (header != null) item(key = "header") { header() }
        val error = feed.error
        if (error != null) {
            item(key = "error") {
                Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth().padding(24.dp)) {
                    Text(error, color = YtGrey)
                    Spacer(Modifier.height(12.dp))
                    Button(onClick = { feed.refresh() }) { Text("Try again") }
                }
            }
        }
        if (feed.loading && feed.videos.isEmpty()) {
            item(key = "loading") {
                Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = YtRed) }
            }
        } else if (feed.videos.isEmpty() && error == null && feed.loadedOnce) {
            item(key = "empty") { emptyContent() }
        }
        items(feed.videos, key = { it.id }) { video ->
            if (compact) {
                YtVideoRow(video, onClick = { onOpen(video) })
            } else {
                YtVideoCard(video, onClick = { onOpen(video) }, onChannel = { onChannel(video) })
            }
        }
        if (feed.loadingMore) {
            item(key = "more") {
                Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = YtRed) }
            }
        }
    }
}

/** How the screens share a video link (the app's own share sheet). */
internal val LocalYtShare = staticCompositionLocalOf<(String) -> Unit> { {} }

internal fun youtubeLink(videoId: String) = "https://youtu.be/$videoId"

/** Thumbnail on top; channel picture, title, "channel · views · age" and the three dots below, like the YouTube app. */
@Composable
internal fun YtVideoCard(
    video: YtVideo,
    onClick: () -> Unit,
    onChannel: () -> Unit,
) {
    Column(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(bottom = 16.dp)) {
        YtThumbnail(video, Modifier.fillMaxWidth().aspectRatio(16f / 9f))
        Row(Modifier.fillMaxWidth().padding(start = 12.dp, top = 12.dp, end = 4.dp)) {
            YtAvatar(video.channelName, video.channelAvatar, Modifier.size(36.dp).clickable(onClick = onChannel))
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    downloadedTitle(video.title, video.id in LocalYtDownloadedIds.current),
                    color = YtWhite,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Medium,
                    lineHeight = 20.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                val line = listOf(video.channelName, video.viewsText, video.ageText).filter { it.isNotEmpty() }.joinToString(" · ")
                if (line.isNotEmpty()) {
                    Text(line, color = YtGrey, fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 4.dp))
                }
            }
            YtCardMenu(video, onChannel)
        }
    }
}

/** A compact row: picture left, title and "views · age" right (a channel's videos). */
@Composable
private fun YtVideoRow(
    video: YtVideo,
    onClick: () -> Unit,
) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(start = 12.dp, top = 6.dp, end = 4.dp, bottom = 6.dp)) {
        YtThumbnail(video, Modifier.width(160.dp).aspectRatio(16f / 9f).clip(RoundedCornerShape(8.dp)))
        Column(Modifier.weight(1f).padding(start = 12.dp)) {
            Text(
                downloadedTitle(video.title, video.id in LocalYtDownloadedIds.current),
                color = YtWhite,
                fontSize = 14.sp,
                lineHeight = 18.sp,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
            val line = listOf(video.viewsText, video.ageText).filter { it.isNotEmpty() }.joinToString(" · ")
            if (line.isNotEmpty()) Text(line, color = YtGrey, fontSize = 12.sp, modifier = Modifier.padding(top = 4.dp))
        }
        YtCardMenu(video, onChannel = {})
    }
}

/** The saved copies (they play without internet): whole videos first, then sound-only ones. */
@Composable
internal fun YtSavedList(
    sounds: List<YtVideo>,
    listState: LazyListState,
    onOpen: (YtVideo) -> Unit,
    saver: YtVideoSaver? = null,
    onSavedList: () -> Unit = {},
) {
    val saved = saver?.saved?.collectAsState()?.value.orEmpty()
    val saving = saver?.saving?.collectAsState()?.value.orEmpty()
    if (sounds.isEmpty() && saved.isEmpty() && saving.isEmpty()) {
        Text(
            "Nothing saved yet. Tap the download button under a video.",
            color = YtGrey,
            modifier = Modifier.padding(24.dp),
        )
        return
    }
    LazyColumn(state = listState, modifier = Modifier.fillMaxSize()) {
        if (saver != null) {
            items(saving, key = { "saving ${it.video.id}" }) { job ->
                val line = job.problem?.let { "Stopped: $it" } ?: "Saving ${job.height}p: ${job.percent} %"
                YtSavedVideoRow(saver, job.video, line, job.height, job.problem, onClick = { onOpen(job.video) }, onSavedList)
            }
            items(saved.filter { entry -> saving.none { it.video.id == entry.video.id } }, key = { "video ${it.video.id}" }) { entry ->
                val line = listOf(entry.video.channelName, "${entry.height}p", sizeText(entry.bytes)).filter { it.isNotEmpty() }.joinToString(" · ")
                YtSavedVideoRow(saver, entry.video, line, entry.height, null, onClick = { onOpen(entry.video) }, onSavedList)
            }
        }
        if (sounds.isNotEmpty() && (saved.isNotEmpty() || saving.isNotEmpty())) {
            item(key = "sound title") { Text("Sound only", color = YtGrey, fontSize = 13.sp, modifier = Modifier.padding(12.dp)) }
        }
        items(sounds, key = { it.id }) { video -> YtVideoRow(video, onClick = { onOpen(video) }) }
    }
}

@Composable
private fun YtCardMenu(
    video: YtVideo,
    onChannel: () -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    val share = LocalYtShare.current
    Box {
        Box(Modifier.size(40.dp).clip(CircleShape).clickable { open = true }, contentAlignment = Alignment.Center) {
            Icon(MetrolistIcons.Outlined.MoreVert, contentDescription = "More", tint = YtWhite, modifier = Modifier.size(20.dp))
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            if (!video.channelId.isNullOrEmpty()) {
                DropdownMenuItem(text = { Text("Go to channel") }, onClick = { open = false; onChannel() })
            }
            DropdownMenuItem(text = { Text("Share") }, onClick = { open = false; share(youtubeLink(video.id)) })
        }
    }
}

@Composable
internal fun YtThumbnail(
    video: YtVideo,
    modifier: Modifier,
) {
    Box(modifier.background(YtChip)) {
        AsyncImage(
            model = video.thumbnail ?: "https://i.ytimg.com/vi/${video.id}/hqdefault.jpg",
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize(),
        )
        val badge = if (video.isLive) "LIVE" else video.durationText
        if (badge.isNotEmpty()) {
            Text(
                badge,
                color = Color.White,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                modifier =
                    Modifier
                        .align(Alignment.BottomEnd)
                        .padding(8.dp)
                        .background(if (video.isLive) YtRed else Color(0xB3000000), RoundedCornerShape(4.dp))
                        .padding(horizontal = 5.dp, vertical = 2.dp),
            )
        }
        if (video.watched > 0f) {
            Box(Modifier.align(Alignment.BottomStart).fillMaxWidth().height(3.dp).background(Color(0x66FFFFFF)))
            Box(Modifier.align(Alignment.BottomStart).fillMaxWidth(video.watched).height(3.dp).background(YtRed))
        }
    }
}

@Composable
internal fun YtAvatar(
    name: String,
    url: String?,
    modifier: Modifier,
) {
    val initial = name.trimStart('@', ' ').take(1).uppercase().ifEmpty { "?" }
    val hue = ((name.hashCode() % 360) + 360) % 360
    Box(modifier.clip(CircleShape).background(Color.hsv(hue.toFloat(), 0.45f, 0.42f)), contentAlignment = Alignment.Center) {
        Text(initial, color = Color.White, fontSize = 13.sp)
        if (url != null) {
            AsyncImage(model = url, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        }
    }
}

/** A grey rounded chip; white when selected. */
@Composable
internal fun YtChipButton(
    label: String,
    selected: Boolean = false,
    onClick: () -> Unit,
) {
    Text(
        label,
        color = if (selected) YtBlack else Color.White,
        fontSize = 14.sp,
        modifier =
            Modifier
                .clip(RoundedCornerShape(8.dp))
                .background(if (selected) Color.White else YtChip)
                .clickable(onClick = onClick)
                .padding(horizontal = 12.dp, vertical = 7.dp),
    )
}

/** The app's own mark where the S10 app shows its logo. */
@Composable
internal fun YtLogo() {
    Row(verticalAlignment = Alignment.CenterVertically) {
        // the app's own icon and name (JTube), where the S10 app shows its logo
        Image(painterResource(Res.drawable.jtube_icon), contentDescription = null, modifier = Modifier.size(26.dp).clip(RoundedCornerShape(6.dp)))
        Spacer(Modifier.width(6.dp))
        Text("JTube", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.5).sp)
    }
}

@Composable
internal fun YtSignInCard(onSignIn: () -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth().padding(24.dp)) {
        Text("Sign in to see your own home feed, subscriptions and history.", color = Color.White, fontSize = 15.sp, textAlign = TextAlign.Center)
        Text("Search works without signing in.", color = YtGrey, fontSize = 13.sp, modifier = Modifier.padding(top = 4.dp))
        Spacer(Modifier.height(16.dp))
        Button(onClick = onSignIn, colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = YtBlack)) {
            Text("Sign in")
        }
    }
}
