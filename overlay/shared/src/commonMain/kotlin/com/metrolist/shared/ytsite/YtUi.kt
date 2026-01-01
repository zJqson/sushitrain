package com.metrolist.shared.ytsite

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import coil3.compose.LocalPlatformContext
import coil3.request.ImageRequest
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

/** A scrolling list of full-width video cards (the home feed, a search, a channel, history). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun YtVideoList(
    feed: YtFeed,
    listState: LazyListState,
    onOpen: (YtVideo) -> Unit,
    onChannel: (YtVideo) -> Unit,
    header: (@Composable () -> Unit)? = null,
    /** Small rows (picture left) as on a channel's "Videos" tab, instead of the big cards. */
    compact: Boolean = false,
    /** Which of the loaded videos to show (the Subscriptions chips); [filterKey] names the choice. */
    filter: (YtVideo) -> Boolean = { true },
    filterKey: Any = Unit,
    /** Shown instead of the feed's videos (the "Shorts" chip). */
    override: List<YtVideo>? = null,
    /** Completes a video before it is shown (a channel's cards carry no channel of their own). */
    fill: (YtVideo) -> YtVideo = { it },
    emptyContent: @Composable () -> Unit,
) {
    val hidden = LocalYtHidden.current
    val nearEnd by remember(listState) {
        derivedStateOf {
            val info = listState.layoutInfo
            val last = info.visibleItemsInfo.lastOrNull()?.index ?: 0
            info.totalItemsCount > 0 && last >= info.totalItemsCount - 4
        }
    }
    var matchedBefore by remember(feed, filterKey) { mutableStateOf(-1) }
    LaunchedEffect(nearEnd, feed.videos.size, filterKey) {
        if (!nearEnd || feed.videos.isEmpty()) return@LaunchedEffect
        val matching = feed.videos.count(filter)
        // with a chip on, stop once another page brought nothing that fits it (else it would load every page)
        if (matching < feed.videos.size && matching == matchedBefore) return@LaunchedEffect
        matchedBefore = matching
        feed.loadMore()
    }
    LaunchedEffect(feed) {
        if (!feed.loadedOnce && !feed.loading) feed.refresh()
    }
    val shown =
        remember(override, feed.videos, hidden, filterKey) {
            (override ?: feed.videos.filter(filter)).filterNot { it.id in hidden }.map(fill)
        }
    val pullState = rememberPullToRefreshState()
    val refreshing = feed.loading && feed.videos.isNotEmpty()
    PullToRefreshBox(
        isRefreshing = refreshing,
        onRefresh = { if (!feed.loading) feed.refresh() },
        state = pullState,
        modifier = Modifier.fillMaxSize(),
    ) {
    LazyColumn(state = listState, modifier = Modifier.fillMaxSize()) {
        // always one item at the top, never 0 high (a list skips a 0-high first item, and chips that arrive with the
        // videos would then sit scrolled out of sight)
        item(key = "header", contentType = "header") { if (header != null) header() else Spacer(Modifier.height(1.dp)) }
        val error = feed.error
        if (error != null) {
            item(key = "error", contentType = "error") {
                Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth().padding(24.dp)) {
                    Text(error, color = YtGrey)
                    Spacer(Modifier.height(12.dp))
                    Button(onClick = { feed.refresh() }) { Text("Try again") }
                }
            }
        }
        if (feed.loading && feed.videos.isEmpty()) {
            item(key = "loading", contentType = "loading") {
                Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = YtRed) }
            }
        } else if (feed.videos.isEmpty() && error == null && feed.loadedOnce) {
            item(key = "empty", contentType = "empty") { emptyContent() }
        }
        if (shown.isEmpty() && feed.videos.isNotEmpty() && !feed.loadingMore) {
            item(key = "none", contentType = "empty") { Text("Nothing like that in the newest videos.", color = YtGrey, modifier = Modifier.padding(24.dp)) }
        }
        items(shown, key = { it.id }, contentType = { if (compact) "video_row" else "video_card" }) { video ->
            if (compact) {
                YtVideoRow(video, onClick = { onOpen(video) })
            } else {
                YtVideoCard(video, onClick = { onOpen(video) }, onChannel = { onChannel(video) })
            }
        }
        if (feed.loadingMore) {
            item(key = "more", contentType = "loading") {
                Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = YtRed) }
            }
        }
    }
    }
}

/** The chips row (home topics, subscription filters): white when chosen, scrolls sideways. */
@Composable
internal fun YtChipRow(
    labels: List<String>,
    selected: String,
    onChoose: (String) -> Unit,
) {
    LazyRow(
        contentPadding = PaddingValues(horizontal = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(7.dp),
        modifier = Modifier.fillMaxWidth().padding(top = 1.dp, bottom = 8.dp),
    ) {
        items(labels, key = { it }, contentType = { "chip" }) { label -> YtChipButton(label, selected = label == selected) { onChoose(label) } }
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
    Column(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(bottom = 22.dp)) {
        YtThumbnail(video, Modifier.fillMaxWidth().aspectRatio(16f / 9f))
        Row(Modifier.fillMaxWidth().padding(start = 12.dp, top = 12.dp, end = 11.dp)) {
            if (video.isLive) {
                // a live channel's picture has a red ring and a "LIVE" tag, as on the phone
                Box(Modifier.size(36.dp).clickable(onClick = onChannel), contentAlignment = Alignment.Center) {
                    YtAvatar(video.channelName, video.channelAvatar, Modifier.size(36.dp).border(2.dp, YtRed, CircleShape).padding(3.dp))
                    Text(
                        "LIVE",
                        color = Color.White,
                        fontSize = 8.sp,
                        lineHeight = 9.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.align(Alignment.BottomCenter).offset(y = 3.dp).background(YtRed, RoundedCornerShape(3.dp)).padding(horizontal = 3.dp),
                    )
                }
            } else {
                YtAvatar(video.channelName, video.channelAvatar, Modifier.size(36.dp).clickable(onClick = onChannel))
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    downloadedTitle(video.title, video.id in LocalYtDownloadedIds.current),
                    inlineContent = downloadedInlineContent,
                    color = YtWhite,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Medium,
                    lineHeight = 22.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                val line = listOf(video.channelName, video.viewsText, video.ageText).filter { it.isNotEmpty() }.joinToString(" · ")
                if (line.isNotEmpty()) {
                    Text(
                        line,
                        color = YtGrey,
                        fontSize = 13.sp,
                        lineHeight = 18.sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 3.dp),
                    )
                }
            }
            Box(Modifier.offset(y = (-4).dp)) { YtCardMenu(video, onChannel) }
        }
    }
}

/** A compact row: picture left, title and "views · age" right (a channel's videos). */
@Composable
internal fun YtVideoRow(
    video: YtVideo,
    onClick: () -> Unit,
) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(start = 12.dp, top = 6.dp, end = 4.dp, bottom = 6.dp)) {
        YtThumbnail(video, Modifier.width(160.dp).aspectRatio(16f / 9f).clip(RoundedCornerShape(8.dp)), thumbWidth = 320, thumbHeight = 180)
        Column(Modifier.weight(1f).padding(start = 12.dp)) {
            Text(
                downloadedTitle(video.title, video.id in LocalYtDownloadedIds.current),
                inlineContent = downloadedInlineContent,
                color = YtWhite,
                fontSize = 14.sp,
                lineHeight = 18.sp,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
            if (video.channelName.isNotEmpty()) {
                Text(video.channelName, color = YtGrey, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 4.dp))
            }
            val line = listOf(video.viewsText, video.ageText).filter { it.isNotEmpty() }.joinToString(" · ")
            if (line.isNotEmpty()) Text(line, color = YtGrey, fontSize = 12.sp, modifier = Modifier.padding(top = 2.dp))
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
            items(saving, key = { "saving ${it.video.id}" }, contentType = { "saved_row" }) { job ->
                val line = job.problem?.let { "Stopped: $it" } ?: "Saving ${job.height}p: ${job.percent} %"
                YtSavedVideoRow(saver, job.video, line, job.height, job.problem, onClick = { onOpen(job.video) }, onSavedList)
            }
            items(saved.filter { entry -> saving.none { it.video.id == entry.video.id } }, key = { "video ${it.video.id}" }, contentType = { "saved_row" }) { entry ->
                val line = listOf(entry.video.channelName, "${entry.height}p", sizeText(entry.bytes)).filter { it.isNotEmpty() }.joinToString(" · ")
                YtSavedVideoRow(saver, entry.video, line, entry.height, null, onClick = { onOpen(entry.video) }, onSavedList)
            }
        }
        if (sounds.isNotEmpty() && (saved.isNotEmpty() || saving.isNotEmpty())) {
            item(key = "sound title", contentType = "header") { Text("Sound only", color = YtGrey, fontSize = 13.sp, modifier = Modifier.padding(12.dp)) }
        }
        items(sounds, key = { it.id }, contentType = { "video_row" }) { video -> YtVideoRow(video, onClick = { onOpen(video) }) }
    }
}

@Composable
internal fun YtCardMenu(
    video: YtVideo,
    onChannel: () -> Unit,
) {
    val actions = LocalYtActions.current
    Box(Modifier.size(width = 36.dp, height = 32.dp).clip(CircleShape).clickable { actions.videoMenu(video, onChannel) }, contentAlignment = Alignment.Center) {
        Icon(YtIcons.More, contentDescription = "More", tint = YtWhite, modifier = Modifier.size(22.dp))
    }
}

@Composable
internal fun YtThumbnail(
    video: YtVideo,
    modifier: Modifier,
    thumbWidth: Int = 480,
    thumbHeight: Int = 270,
) {
    val context = LocalPlatformContext.current
    val thumbVer = YtThumbOverride.version
    val hasOverride = remember(video.id, thumbVer) { YtThumbOverride.hasOverride(video.id) }
    val url = remember(video.id, video.thumbnail, thumbVer) { YtThumbOverride.resolve(video.id, wideThumbnailUrl(video.id, video.thumbnail)) }
    val req =
        remember(context, url, thumbWidth, thumbHeight, hasOverride) {
            ImageRequest
                .Builder(context)
                .data(url)
                .size(thumbWidth, thumbHeight)
                .memoryCacheKeyExtra("yt_thumb", "${thumbWidth}x$thumbHeight")
                .apply { if (hasOverride) diskCachePolicy(coil3.request.CachePolicy.DISABLED) }
                .build()
        }
    Box(modifier.background(YtChip)) {
        AsyncImage(
            model = req,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize(),
        )
        val badge = if (video.isLive) "LIVE" else video.durationText
        if (badge.isNotEmpty()) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier =
                    Modifier
                        .align(Alignment.BottomEnd)
                        .padding(start = 8.dp, end = 8.dp, bottom = 5.dp)
                        .background(if (video.isLive) Color(0xFFD80D35) else Color(0x99000000), RoundedCornerShape(6.dp))
                        .padding(horizontal = if (video.isLive) 7.dp else 6.dp, vertical = 3.dp),
            ) {
                if (video.isLive) Icon(YtIcons.Live, contentDescription = null, tint = Color.White, modifier = Modifier.padding(end = 3.dp).size(12.dp))
                Text(badge, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Medium)
            }
        }
        if (video.watched > 0f) {
            Box(Modifier.align(Alignment.BottomStart).fillMaxWidth().height(3.dp).background(Color(0x40FFFFFF)))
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
    val initial = remember(name) { name.trimStart('@', ' ').take(1).uppercase().ifEmpty { "?" } }
    val bg = remember(name) { Color.hsv((((name.hashCode() % 360) + 360) % 360).toFloat(), 0.45f, 0.42f) }
    val context = LocalPlatformContext.current
    val req =
        remember(context, url) {
            url?.let {
                ImageRequest
                    .Builder(context)
                    .data(it)
                    .size(128, 128)
                    .memoryCacheKeyExtra("yt_avatar", "128")
                    .build()
            }
        }
    Box(modifier.clip(CircleShape).background(bg), contentAlignment = Alignment.Center) {
        Text(initial, color = Color.White, fontSize = 13.sp)
        if (req != null) {
            AsyncImage(model = req, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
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
    Box(
        contentAlignment = Alignment.Center,
        modifier =
            Modifier
                .height(32.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(if (selected) YtWhite else YtChip)
                .clickable(onClick = onClick)
                .padding(horizontal = 13.5.dp),
    ) {
        Text(label, color = if (selected) YtBlack else Color.White, fontSize = 15.sp, fontWeight = FontWeight.Medium, maxLines = 1)
    }
}

/** The app's own mark where the S10 app shows its logo: our icon and "JTube" in a narrow bold face. */
@Composable
internal fun YtLogo() {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Image(painterResource(Res.drawable.jtube_icon), contentDescription = null, modifier = Modifier.size(20.dp).clip(RoundedCornerShape(5.dp)))
        Spacer(Modifier.width(4.dp))
        Text("JTube", color = Color.White, fontSize = 20.sp, fontFamily = ytWordFont(), fontWeight = FontWeight.Bold, letterSpacing = (-0.4).sp)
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
