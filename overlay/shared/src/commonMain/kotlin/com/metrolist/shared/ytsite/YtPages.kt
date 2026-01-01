package com.metrolist.shared.ytsite

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import coil3.compose.LocalPlatformContext
import coil3.request.ImageRequest
import com.metrolist.shared.ui.icons.MetrolistIcons
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

/* The pages behind the buttons: a big title, a playlist's top, all subscriptions, settings, search suggestions. */

/** "History", "Your videos": YouTube's large page title. */
@Composable
internal fun YtBigTitle(title: String) {
    Text(title, color = Color.White, fontSize = 30.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(start = 16.dp, top = 8.dp, bottom = 12.dp))
}

/** A playlist's top: its picture, the name, whose it is, how many, and "Play all". */
@Composable
internal fun YtPlaylistHeader(
    title: String,
    owner: String,
    countText: String,
    cover: String?,
    onPlayAll: () -> Unit,
) {
    val context = LocalPlatformContext.current
    val coverReq =
        remember(context, cover) {
            cover?.let {
                ImageRequest
                    .Builder(context)
                    .data(it)
                    .size(640, 360)
                    .memoryCacheKeyExtra("yt_pl_hdr", "640x360")
                    .build()
            }
        }
    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
        Box(Modifier.width(220.dp).aspectRatio(16f / 9f).clip(RoundedCornerShape(10.dp)).background(YtChip), contentAlignment = Alignment.Center) {
            if (coverReq != null) {
                AsyncImage(model = coverReq, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            } else {
                Icon(YtIcons.Playlist, contentDescription = null, tint = Color.White, modifier = Modifier.size(36.dp))
            }
        }
        Text(title, color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.fillMaxWidth().padding(top = 16.dp))
        if (owner.isNotEmpty()) Text("by $owner", color = YtWhite, fontSize = 13.sp, fontWeight = FontWeight.Medium, modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
        val line = listOf("Playlist", countText).filter { it.isNotEmpty() }.joinToString(" • ")
        Text(line, color = YtGrey, fontSize = 12.sp, modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
            modifier = Modifier.padding(top = 12.dp, bottom = 12.dp).fillMaxWidth().height(36.dp).clip(RoundedCornerShape(18.dp)).background(YtWhite).clickable(onClick = onPlayAll),
        ) {
            Icon(MetrolistIcons.Filled.PlayArrow, contentDescription = null, tint = YtBlack, modifier = Modifier.size(20.dp))
            Text("Play all", color = YtBlack, fontSize = 14.sp, fontWeight = FontWeight.Medium, modifier = Modifier.padding(start = 6.dp))
        }
    }
}

/** "All subscriptions": sorted A-Z (or YouTube's order), each with its bell (the way to unsubscribe). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun YtSubscriptionList(
    channels: List<YtChannelTile>,
    byName: Boolean,
    onSort: (Boolean) -> Unit,
    listState: LazyListState,
    onChannel: (YtChannelTile) -> Unit,
    onBell: (YtChannelTile) -> Unit,
    refreshing: Boolean = false,
    onRefresh: (() -> Unit)? = null,
) {
    val sorted = remember(channels, byName) { if (byName) channels.sortedBy { it.name.lowercase() } else channels }
    var menu by remember { mutableStateOf(false) }
    val listContent: @Composable () -> Unit = {
    LazyColumn(state = listState, modifier = Modifier.fillMaxSize()) {
        item(key = "sort", contentType = "header") {
            Box(Modifier.padding(start = 16.dp, top = 4.dp, bottom = 8.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.height(32.dp).clip(RoundedCornerShape(8.dp)).background(YtCard).clickable { menu = true }.padding(horizontal = 12.dp),
                ) {
                    Text(if (byName) "A-Z" else "Most relevant", color = YtWhite, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                    Icon(YtIcons.Down, contentDescription = null, tint = YtWhite, modifier = Modifier.padding(start = 6.dp).size(14.dp))
                }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(text = { Text("Most relevant") }, onClick = { menu = false; onSort(false) })
                    DropdownMenuItem(text = { Text("A-Z") }, onClick = { menu = false; onSort(true) })
                }
            }
        }
        items(sorted, key = { it.id }, contentType = { "channel_row" }) { channel ->
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth().clickable { onChannel(channel) }.padding(start = 16.dp, end = 12.dp, top = 8.dp, bottom = 8.dp),
            ) {
                YtAvatar(channel.name, channel.avatar, Modifier.size(36.dp))
                Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
                    Text(channel.name, color = YtWhite, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (channel.handle.isNotEmpty()) Text(channel.handle, color = YtGrey, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.height(32.dp).clip(RoundedCornerShape(16.dp)).background(YtCard).clickable { onBell(channel) }.padding(horizontal = 12.dp),
                ) {
                    Icon(YtIcons.Bell, contentDescription = "Subscribed to ${channel.name}", tint = Color.White, modifier = Modifier.size(18.dp))
                    Icon(YtIcons.Down, contentDescription = null, tint = Color.White, modifier = Modifier.padding(start = 6.dp).size(12.dp))
                }
            }
        }
    }
    }
    if (onRefresh != null) {
        PullToRefreshBox(
            isRefreshing = refreshing,
            onRefresh = onRefresh,
            state = rememberPullToRefreshState(),
            modifier = Modifier.fillMaxSize(),
        ) { listContent() }
    } else {
        listContent()
    }
}

/** The gear: our few settings, on a page of their own like YouTube's "Settings". */
@Composable
internal fun YtSettingsList(
    homeChips: Boolean,
    onAccount: () -> Unit,
    onHomeChips: () -> Unit,
    onMusic: () -> Unit,
    colourMode: String? = null,
    colourLanguage: String? = null,
    colourStyleSummary: String? = null,
    onColourMode: (() -> Unit)? = null,
    onColourLanguage: (() -> Unit)? = null,
    onColourStyle: (() -> Unit)? = null,
) {
    Column(Modifier.fillMaxSize()) {
        Text("Account", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(start = 16.dp, top = 8.dp, bottom = 4.dp))
        YtSheetRow(YtIcons.Account, "Account and sign-in", onClick = onAccount)
        if (colourMode != null && onColourMode != null) {
            Text("Subtitles", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(start = 16.dp, top = 16.dp, bottom = 4.dp))
            val modeLabel =
                when (colourMode) {
                    COLOUR_IN_VIDEO -> "in the video (our file)"
                    COLOUR_ON_TOP -> "drawn on top"
                    else -> "off"
                }
            YtSheetRow(YtIcons.Captions, "Default subtitle mode: $modeLabel", onClick = onColourMode)
            if (colourLanguage != null && onColourLanguage != null) {
                YtSheetRow(YtIcons.Captions, "Default subtitle language: ${colourLookLabel(colourLanguage)}", onClick = onColourLanguage)
            }
            if (onColourStyle != null) {
                YtSheetRow(YtIcons.Captions, "Subtitle style", detail = colourStyleSummary.orEmpty(), onClick = onColourStyle)
            }
        }
        Text("App", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(start = 16.dp, top = 16.dp, bottom = 4.dp))
        YtSheetRow(YtIcons.Home, "Topic chips on Home: ${if (homeChips) "on" else "off"}", onClick = onHomeChips)
        YtSheetRow(YtIcons.Music, "Music app and its settings", onClick = onMusic)
    }
}

/**
 * What the search box offers while it is edited: recent searches when empty, else YouTube's suggestions. A tap searches,
 * the arrow only fills the box.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun YtSearchSuggestions(
    text: String,
    recent: List<String>,
    suggest: suspend (String) -> List<String>,
    onSearch: (String) -> Unit,
    onFill: (String) -> Unit,
    onRemoveRecent: ((String) -> Unit)? = null,
) {
    var found by remember { mutableStateOf<List<String>>(emptyList()) }
    val typed = text.trim()
    val listState = rememberLazyListState()
    val focusManager = LocalFocusManager.current
    LaunchedEffect(listState.isScrollInProgress) {
        if (listState.isScrollInProgress) focusManager.clearFocus()
    }
    LaunchedEffect(typed) {
        if (typed.isEmpty()) {
            found = emptyList()
            return@LaunchedEffect
        }
        delay(120) // wait for the typing to pause
        found =
            try {
                suggest(typed)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Throwable) {
                emptyList()
            }
    }
    val rows = remember(typed, recent, found) { (if (typed.isEmpty()) recent else found).distinct() }
    LazyColumn(state = listState, modifier = Modifier.fillMaxSize()) {
        items(rows, key = { it }, contentType = { "suggestion" }) { row ->
            val label =
                remember(row, typed) {
                    buildAnnotatedString {
                        if (typed.isNotEmpty() && row.startsWith(typed, ignoreCase = true) && row.length > typed.length) {
                            append(row.substring(0, typed.length))
                            withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(row.substring(typed.length)) }
                        } else {
                            append(row)
                        }
                    }
                }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .combinedClickable(
                            onClick = { onSearch(row) },
                            onLongClick = if (typed.isEmpty() && onRemoveRecent != null) ({ onRemoveRecent(row) }) else null,
                        ),
            ) {
                Box(Modifier.width(56.dp), contentAlignment = Alignment.Center) {
                    Icon(if (typed.isEmpty()) YtIcons.Clock else YtIcons.Search, contentDescription = null, tint = Color.White, modifier = Modifier.size(20.dp))
                }
                Text(label, color = YtWhite, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                Box(Modifier.size(48.dp).clickable { onFill(row) }, contentAlignment = Alignment.Center) {
                    Icon(YtIcons.FillIn, contentDescription = "Fill in $row", tint = Color.White, modifier = Modifier.size(18.dp))
                }
            }
        }
        if (typed.isEmpty() && recent.isEmpty()) {
            item(key = "empty", contentType = "empty") { Text("Type to search", color = YtGrey, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(24.dp)) }
        }
    }
}

/** A channel's tabs: "Videos", "Shorts", "Playlists". */
@Composable
internal fun YtTabRow(
    tabs: List<String>,
    chosen: Int,
    onChoose: (Int) -> Unit,
    trailing: @Composable () -> Unit = {},
) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(end = 16.dp)) {
        for ((index, tab) in tabs.withIndex()) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.clickable { onChoose(index) }.padding(start = 16.dp, top = 8.dp, end = 4.dp, bottom = 8.dp),
            ) {
                Text(tab, color = if (index == chosen) Color.White else YtGrey, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                Box(Modifier.padding(top = 6.dp).width(48.dp).height(3.dp).background(if (index == chosen) Color.White else Color.Transparent, CircleShape))
            }
        }
        Spacer(Modifier.weight(1f))
        trailing()
    }
}

/** A playlist row (the Playlists page, a channel's Playlists tab). */
@Composable
internal fun YtPlaylistRow(
    list: YtPlaylist,
    onClick: () -> Unit,
) {
    val context = LocalPlatformContext.current
    val thumbReq =
        remember(context, list.thumbnail) {
            list.thumbnail?.let {
                ImageRequest
                    .Builder(context)
                    .data(it)
                    .size(320, 180)
                    .memoryCacheKeyExtra("yt_pl_row", "320x180")
                    .build()
            }
        }
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 12.dp, vertical = 6.dp)) {
        Box(Modifier.width(160.dp).aspectRatio(16f / 9f).clip(RoundedCornerShape(8.dp)).background(YtChip)) {
            if (thumbReq != null) {
                AsyncImage(model = thumbReq, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            } else {
                Icon(YtIcons.Playlist, contentDescription = null, tint = Color.White, modifier = Modifier.align(Alignment.Center).size(28.dp))
            }
        }
        Column(Modifier.weight(1f).padding(start = 12.dp)) {
            Text(list.title, color = YtWhite, fontSize = 14.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            val line = listOf(list.detail, list.countText).filter { it.isNotEmpty() }.joinToString(" · ")
            if (line.isNotEmpty()) Text(line, color = YtGrey, fontSize = 12.sp, modifier = Modifier.padding(top = 4.dp))
        }
    }
}
