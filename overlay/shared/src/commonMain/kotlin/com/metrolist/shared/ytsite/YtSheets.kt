package com.metrolist.shared.ytsite

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.metrolist.shared.ui.components.ModalBottomSheet
import com.metrolist.shared.ui.components.rememberModalSheetState
import com.metrolist.shared.ui.icons.MetrolistIcons

/*
 * YouTube's bottom sheets and menus: a card's three dots, "Save to playlist", "Unsubscribe", the description, the
 * search filters.
 */

/** What the three dots of a card (and a few other buttons) can ask the screens to open. */
internal interface YtActions {
    /** The menu of one video; [onChannel] null = no "Go to channel" row. */
    fun videoMenu(
        video: YtVideo,
        onChannel: (() -> Unit)?,
    )

    /** "Save to playlist". */
    fun save(video: YtVideo)

    /** The menu behind "Subscribed": only its "Unsubscribe" row unsubscribes. [done] after it did. */
    fun subscribed(
        channelId: String,
        name: String,
        done: () -> Unit,
    )
}

internal val LocalYtActions =
    staticCompositionLocalOf<YtActions> {
        object : YtActions {
            override fun videoMenu(
                video: YtVideo,
                onChannel: (() -> Unit)?,
            ) = Unit

            override fun save(video: YtVideo) = Unit

            override fun subscribed(
                channelId: String,
                name: String,
                done: () -> Unit,
            ) = Unit
        }
    }

/** Videos taken out of the lists with "Not interested" (until the app is closed). */
internal val LocalYtHidden = staticCompositionLocalOf<Set<String>> { emptySet() }

internal data class YtMenuRequest(
    val video: YtVideo,
    val onChannel: (() -> Unit)?,
)

internal data class YtUnsubscribeRequest(
    val channelId: String,
    val name: String,
    val done: () -> Unit,
)

/** YouTube's sheet: black, rounded top, a grey handle, a little narrower than the screen; opens fully. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun YtSheet(
    onDismiss: () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalSheetState(enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded)),
        modifier = Modifier.padding(horizontal = 8.dp),
        shape = RoundedCornerShape(topStart = 14.dp, topEnd = 14.dp),
        containerColor = Color(0xFF0F0F0F),
        contentColor = YtWhite,
        dragHandle = {
            Box(Modifier.padding(top = 10.dp, bottom = 8.dp).width(40.dp).height(4.dp).background(Color(0xFF3F3F3F), RoundedCornerShape(2.dp)))
        },
    ) {
        content()
        Spacer(Modifier.height(8.dp))
    }
}

/** One row of a sheet: icon, words, sometimes a small line below and a tick. */
@Composable
internal fun YtSheetRow(
    icon: ImageVector?,
    label: String,
    detail: String = "",
    checked: Boolean = false,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(enabled = enabled, onClick = onClick).padding(vertical = 4.dp),
    ) {
        Box(Modifier.width(56.dp), contentAlignment = Alignment.Center) {
            if (icon != null) Icon(icon, contentDescription = null, tint = if (enabled) Color.White else YtGrey, modifier = Modifier.size(22.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(label, color = if (enabled) YtWhite else YtGrey, fontSize = 15.sp)
            if (detail.isNotEmpty()) Text(detail, color = YtGrey, fontSize = 12.sp)
        }
        if (checked) {
            Icon(MetrolistIcons.Filled.Check, contentDescription = "On", tint = Color.White, modifier = Modifier.padding(end = 16.dp).size(20.dp))
        }
    }
}

/** A card's three dots, as on the phone. */
@Composable
internal fun YtVideoMenuSheet(
    video: YtVideo,
    onDismiss: () -> Unit,
    onPlayNext: () -> Unit,
    onWatchLater: () -> Unit,
    onSave: () -> Unit,
    onDownload: (() -> Unit)? = null,
    onShare: () -> Unit,
    onChannel: (() -> Unit)?,
    onUnsubscribe: (() -> Unit)?,
    onHide: (() -> Unit)?,
) {
    YtSheet(onDismiss) {
        fun then(action: () -> Unit): () -> Unit = {
            onDismiss()
            action()
        }
        YtSheetRow(YtIcons.Queue, "Play next in queue", onClick = then(onPlayNext))
        YtSheetRow(YtIcons.Clock, "Save to Watch later", onClick = then(onWatchLater))
        YtSheetRow(YtIcons.Bookmark, "Save to playlist", onClick = then(onSave))
        if (onDownload != null) YtSheetRow(YtIcons.Download, "Download", onClick = then(onDownload))
        YtSheetRow(YtIcons.Share, "Share", onClick = then(onShare))
        if (onChannel != null && !video.channelId.isNullOrEmpty()) YtSheetRow(YtIcons.Account, "Go to channel", onClick = then(onChannel))
        if (onUnsubscribe != null) YtSheetRow(YtIcons.Remove, "Unsubscribe", onClick = then(onUnsubscribe))
        if (onHide != null) YtSheetRow(YtIcons.Block, "Not interested", onClick = then(onHide))
    }
}

/** "Save video to...": Watch later and the account's own playlists. */
@Composable
internal fun YtSaveSheet(
    playlists: List<YtPlaylist>?,
    onDismiss: () -> Unit,
    onPick: (YtPlaylist) -> Unit,
) {
    YtSheet(onDismiss) {
        Text("Save video to…", color = YtWhite, fontSize = 17.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(start = 16.dp, bottom = 8.dp))
        val rows = listOf(YtPlaylist("WL", "Watch later", detail = "Private")) + playlists.orEmpty().filter { it.id != "WL" && it.id != "LL" }
        LazyColumn(Modifier.heightIn(max = 420.dp)) {
            items(rows, key = { it.id }, contentType = { "playlist_row" }) { list ->
                YtSheetRow(if (list.id == "WL") YtIcons.Clock else YtIcons.Playlist, list.title, list.detail) {
                    onDismiss()
                    onPick(list)
                }
            }
            if (playlists == null) item(key = "loading", contentType = "loading") { Text("Loading your playlists…", color = YtGrey, fontSize = 13.sp, modifier = Modifier.padding(16.dp)) }
        }
    }
}

/** Behind "Subscribed". */
@Composable
internal fun YtUnsubscribeSheet(
    name: String,
    onDismiss: () -> Unit,
    onUnsubscribe: () -> Unit,
) {
    YtSheet(onDismiss) {
        Text(name, color = YtWhite, fontSize = 16.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = 16.dp, bottom = 8.dp))
        YtSheetRow(YtIcons.Bell, "Subscribed", checked = true, onClick = onDismiss)
        YtSheetRow(YtIcons.Remove, "Unsubscribe") {
            onDismiss()
            onUnsubscribe()
        }
    }
}

/** Behind "...more": likes, views, the day, and the whole description. */
@Composable
internal fun YtDescriptionSheet(
    title: String,
    likes: String,
    views: String,
    date: String,
    description: String,
    onDismiss: () -> Unit,
) {
    YtSheet(onDismiss) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp)) {
            Text("Description", color = YtWhite, fontSize = 18.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.weight(1f))
            Box(Modifier.size(44.dp).clickable(onClick = onDismiss), contentAlignment = Alignment.Center) {
                Icon(MetrolistIcons.Outlined.Close, contentDescription = "Close description", tint = Color.White, modifier = Modifier.size(22.dp))
            }
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(YtDivider))
        Column(Modifier.heightIn(max = 430.dp).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
            Text(title, color = YtWhite, fontSize = 17.sp, lineHeight = 23.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 14.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp)) {
                for ((value, label) in listOf(likes to "Likes", views to "Views", date to "Date")) {
                    if (value.isEmpty()) continue
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier.weight(1f).clip(RoundedCornerShape(10.dp)).background(YtCard).padding(vertical = 10.dp, horizontal = 4.dp),
                    ) {
                        Text(value, color = YtWhite, fontSize = 15.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(label, color = YtGrey, fontSize = 12.sp)
                    }
                }
            }
            Text(
                description.ifEmpty { "No description." },
                color = if (description.isEmpty()) YtGrey else YtWhite,
                fontSize = 14.sp,
                lineHeight = 20.sp,
                modifier = Modifier.padding(bottom = 16.dp),
            )
        }
    }
}

/** One choice of the search filters: the name, the value with a small arrow, a menu. */
@Composable
private fun <T> FilterRow(
    name: String,
    options: List<T>,
    chosen: T,
    label: (T) -> String,
    onChoose: (T) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().height(44.dp)) {
        Text(name, color = YtGrey, fontSize = 14.sp, modifier = Modifier.width(96.dp))
        Box(Modifier.weight(1f).clickable { open = true }) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(label(chosen), color = YtWhite, fontSize = 15.sp)
                Spacer(Modifier.weight(1f))
                Icon(YtIcons.Down, contentDescription = null, tint = YtWhite, modifier = Modifier.size(16.dp))
            }
            DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                for (option in options) {
                    DropdownMenuItem(
                        text = { Text(label(option)) },
                        onClick = {
                            open = false
                            onChoose(option)
                        },
                    )
                }
            }
        }
    }
}

/** YouTube's "Search filters" box. */
@Composable
internal fun YtFiltersDialog(
    sort: YtSort,
    filters: YtFilters,
    onCancel: () -> Unit,
    onApply: (YtSort, YtFilters) -> Unit,
) {
    var chosenSort by remember { mutableStateOf(sort) }
    var chosen by remember { mutableStateOf(filters) }
    AlertDialog(
        onDismissRequest = onCancel,
        containerColor = Color(0xFF0F0F0F),
        title = { Text("Search filters", color = YtWhite, fontSize = 20.sp) },
        text = {
            Column {
                FilterRow("Duration", YtDuration.entries, chosen.duration, { it.label }) { chosen = chosen.copy(duration = it) }
                FilterRow("Upload date", YtUploaded.entries, chosen.uploaded, { it.label }) { chosen = chosen.copy(uploaded = it) }
                FilterRow("Prioritize", YtSort.entries, chosenSort, { it.label }) { chosenSort = it }
                Text("Features", color = YtGrey, fontSize = 14.sp, modifier = Modifier.padding(top = 10.dp, bottom = 6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (feature in YtFeature.entries) {
                        val on = feature in chosen.features
                        Box(
                            Modifier
                                .height(32.dp)
                                .clip(RoundedCornerShape(16.dp))
                                .background(if (on) YtBlue else Color(0xFF1F2A3A))
                                .clickable { chosen = chosen.copy(features = if (on) chosen.features - feature else chosen.features + feature) }
                                .padding(horizontal = 11.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(feature.label, color = if (on) YtBlack else YtBlue, fontSize = 13.sp, maxLines = 1)
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { onApply(chosenSort, chosen) }) { Text("Apply", color = YtBlue) } },
        dismissButton = { TextButton(onClick = onCancel) { Text("Cancel", color = YtBlue) } },
    )
}
