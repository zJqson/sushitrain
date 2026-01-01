package com.metrolist.shared.ytsite

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.PlaceholderVerticalAlign
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.ui.icons.MetrolistIcons
import kotlinx.coroutines.CancellationException

private val BoxColor = Color(0xFF212121)

/** The ids saved with picture and sound: lists mark them with a crisp check badge icon before the name. */
internal val LocalYtDownloadedIds = compositionLocalOf<Set<String>> { emptySet() }

internal const val DOWNLOADED_BADGE_ID = "yt_downloaded_badge"

internal val downloadedInlineContent: Map<String, InlineTextContent> =
    mapOf(
        DOWNLOADED_BADGE_ID to
            InlineTextContent(
                placeholder =
                    Placeholder(
                        width = 18.sp,
                        height = 14.sp,
                        placeholderVerticalAlign = PlaceholderVerticalAlign.Center,
                    ),
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier.size(14.dp).clip(CircleShape).background(YtBlue).semantics { contentDescription = "Downloaded" },
                ) {
                    Icon(
                        MetrolistIcons.Filled.Check,
                        contentDescription = null,
                        tint = YtBlack,
                        modifier = Modifier.size(10.dp),
                    )
                }
            },
    )

internal fun downloadedTitle(
    title: String,
    downloaded: Boolean,
): AnnotatedString =
    buildAnnotatedString {
        if (downloaded) {
            appendInlineContent(DOWNLOADED_BADGE_ID, "Downloaded")
            append(" ")
        }
        append(title)
    }

internal fun sizeText(bytes: Long?): String =
    when {
        bytes == null || bytes <= 0 -> ""
        bytes >= 1_000_000_000 -> "${bytes / 1_000_000_000}.${bytes / 100_000_000 % 10} GB"
        else -> "${maxOf(1, bytes / 1_000_000)} MB"
    }

/** "Ask each time" and the last quality, as the S10's box keeps them. */
internal object YtSavePrefs {
    var ask: Boolean
        get() = Settings.shared.settings.getBoolean("jtube_save_ask", true)
        set(value) = Settings.shared.settings.putBoolean("jtube_save_ask", value)
    var height: Int
        get() = Settings.shared.settings.getInt("jtube_save_height", 720)
        set(value) = Settings.shared.settings.putInt("jtube_save_height", value)
}

/** The Download button under a video: press = the box (or save at once), hold = the box; then ✓ "Downloaded". */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun YtDownloadButton(
    saver: YtVideoSaver,
    video: YtVideo,
    onSound: (() -> Unit)?,
    onSavedList: () -> Unit,
    colourLine: (@Composable () -> Unit)? = null,
    myPicLine: (@Composable () -> Unit)? = null,
    onlineHeight: Int? = null,
    onStreamOnline: ((Int?) -> Unit)? = null,
) {
    val saved by saver.saved.collectAsState()
    val saving by saver.saving.collectAsState()
    val entry = saved.firstOrNull { it.video.id == video.id }
    val job = saving.firstOrNull { it.video.id == video.id }
    // the box keeps the video it was opened for: autoplay may move the page on while it is open (seen on the iPhone 7)
    var box by remember { mutableStateOf<YtVideo?>(null) }
    var done by remember { mutableStateOf<YtVideo?>(null) }
    var again by remember { mutableStateOf<YtVideo?>(null) }
    val running = job != null && job.problem == null

    fun press() {
        when {
            running || entry != null -> done = video
            job?.problem != null || YtSavePrefs.ask -> box = video
            else -> saver.save(video, YtSavePrefs.height)
        }
    }

    Box(
        contentAlignment = Alignment.Center,
        modifier =
            Modifier
                .size(width = 41.dp, height = 40.dp)
                .clip(CircleShape)
                .combinedClickable(onClick = ::press, onLongClick = { if (!running) box = video })
                .semantics { contentDescription = if (running) "Saving ${job?.percent}%" else if (entry != null) "Downloaded" else "Download" },
    ) {
        when {
            running -> Text("${job?.percent ?: 0}%", color = YtBlue, fontSize = 12.sp, fontWeight = FontWeight.Bold)
            entry != null -> Icon(MetrolistIcons.Filled.Check, contentDescription = null, tint = YtBlue, modifier = Modifier.size(24.dp))
            else -> Icon(YtIcons.Download, contentDescription = null, tint = YtWhite, modifier = Modifier.size(24.dp))
        }
    }
    box?.let { target ->
        val problem = saving.firstOrNull { it.video.id == target.id }?.problem
        val here = target.id == video.id // the page's own extras (sound, colour) only while it still shows that video
        YtQualityBox(
            saver = saver,
            video = target,
            problem = problem,
            onSound = if (here) onSound else null,
            onClose = { box = null },
            onSavedList = onSavedList,
            colourLine = if (here) colourLine else null,
            myPicLine = if (here) myPicLine else null,
        )
    }
    done?.let { target ->
        val here = target.id == video.id
        YtDownloadedBox(
            entry = saved.firstOrNull { it.video.id == target.id },
            job = saving.firstOrNull { it.video.id == target.id },
            onDelete = {
                saver.delete(target.id)
                done = null
            },
            onAgain = {
                done = null
                again = target
            },
            onSavedList = {
                done = null
                onSavedList()
            },
            onClose = { done = null },
            colourLine = if (here) colourLine else null,
            myPicLine = if (here) myPicLine else null,
            onlineHeight = if (here) onlineHeight else null,
            onStreamOnline = if (here) onStreamOnline else null,
        )
    }
    again?.let { target -> YtQualityBox(saver, target, null, null, { again = null }, onSavedList) }
}

/** The S10's box: the qualities with their size, "Ask each time", CANCEL / DOWNLOAD, and the saved videos. */
@Composable
internal fun YtQualityBox(
    saver: YtVideoSaver,
    video: YtVideo,
    problem: String?,
    onSound: (() -> Unit)?,
    onClose: () -> Unit,
    onSavedList: () -> Unit,
    colourLine: (@Composable () -> Unit)? = null,
    myPicLine: (@Composable () -> Unit)? = null,
) {
    var rows by remember(video.id) { mutableStateOf<List<YtQuality>>(emptyList()) }
    var chosen by remember(video.id) { mutableStateOf<Int?>(null) }
    var failed by remember(video.id) { mutableStateOf(problem) }
    var ask by remember { mutableStateOf(YtSavePrefs.ask) }
    var soundOnly by remember { mutableStateOf(false) }
    LaunchedEffect(video.id) {
        try {
            val (first, heights) = saver.look(video, YtSavePrefs.height)
            rows = heights.map { if (it == first.height) first else YtQuality(it) }
            chosen = heights.firstOrNull { it <= YtSavePrefs.height } ?: heights.lastOrNull()
            for (height in heights) {
                if (height == first.height) continue
                val quality = saver.quality(video, height)
                rows = rows.map { if (it.height == height) YtQuality(height, quality.bytes) else it }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            if (rows.isEmpty()) failed = plainError(error.message)
        }
    }
    AlertDialog(
        onDismissRequest = onClose,
        containerColor = BoxColor,
        title = { Text("Download quality", color = YtWhite, fontSize = 18.sp) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                failed?.let { Text(it, color = YtRed, fontSize = 13.sp, modifier = Modifier.padding(bottom = 6.dp)) }
                if (rows.isEmpty() && failed == null) Text("Looking for the qualities...", color = YtGrey)
                rows.forEach { row ->
                    QualityRow("${row.height}p", sizeText(row.bytes), selected = !soundOnly && chosen == row.height) {
                        soundOnly = false
                        chosen = row.height
                    }
                }
                if (onSound != null) QualityRow("Sound only", "", selected = soundOnly) { soundOnly = true }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth().clickable { ask = !ask },
                ) {
                    Checkbox(checked = ask, onCheckedChange = { ask = it })
                    Text("Ask each time", color = YtWhite, fontSize = 14.sp)
                }
                colourLine?.invoke()
                myPicLine?.invoke()
                BoxLink("Saved videos") {
                    onClose()
                    onSavedList()
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = soundOnly || chosen != null,
                onClick = {
                    YtSavePrefs.ask = ask
                    if (soundOnly) {
                        onSound?.invoke()
                    } else {
                        chosen?.let {
                            YtSavePrefs.height = it
                            saver.save(video, it)
                        }
                    }
                    onClose()
                },
            ) { Text("DOWNLOAD", color = YtBlue) }
        },
        dismissButton = { TextButton(onClick = onClose) { Text("CANCEL", color = YtBlue) } },
    )
}

/** A blue line at the bottom of the box (colour subtitles, saved videos). */
@Composable
internal fun BoxLink(
    text: String,
    onClick: () -> Unit,
) {
    Text(text, color = YtBlue, fontSize = 14.sp, modifier = Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 10.dp))
}

@Composable
private fun QualityRow(
    name: String,
    size: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().height(40.dp).clickable(onClick = onClick)) {
        RadioButton(selected = selected, onClick = onClick)
        Text(name, color = YtWhite, fontSize = 15.sp)
        Spacer(Modifier.weight(1f))
        Text(size, color = YtGrey, fontSize = 13.sp)
        Spacer(Modifier.width(4.dp))
    }
}

/** Pressing "Downloaded" (or a running save): delete (asks first), online quality toggle, another quality, saved videos. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun YtDownloadedBox(
    entry: YtSavedVideo?,
    job: YtSaving?,
    onDelete: () -> Unit,
    onAgain: () -> Unit,
    onSavedList: () -> Unit,
    onClose: () -> Unit,
    colourLine: (@Composable () -> Unit)? = null,
    myPicLine: (@Composable () -> Unit)? = null,
    onlineHeight: Int? = null,
    onStreamOnline: ((Int?) -> Unit)? = null,
) {
    var sure by remember { mutableStateOf(false) }
    val running = job != null && job.problem == null
    AlertDialog(
        onDismissRequest = onClose,
        containerColor = BoxColor,
        title = { Text(if (running) "Saving" else "Downloaded", color = YtWhite, fontSize = 18.sp) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                val line =
                    if (running) {
                        "${job?.height}p, ${job?.percent} %"
                    } else {
                        entry?.let { "${it.height}p, ${sizeText(it.bytes)}" }.orEmpty()
                    }
                Text(line, color = YtGrey, fontSize = 13.sp, modifier = Modifier.padding(bottom = 4.dp))
                if (!running && onStreamOnline != null) {
                    Text(
                        if (onlineHeight != null) "Playing: Online ${onlineHeight}p" else "Playing: Saved copy",
                        color = YtBlue,
                        fontSize = 13.sp,
                        modifier = Modifier.padding(top = 4.dp, bottom = 4.dp),
                    )
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(null to "Saved", 360 to "360p", 480 to "480p", 720 to "720p", 1080 to "1080p").forEach { (h, lbl) ->
                            val sel = onlineHeight == h
                            Box(
                                Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(if (sel) YtWhite else YtChip)
                                    .clickable {
                                        onStreamOnline(h)
                                        onClose()
                                    }.padding(horizontal = 10.dp, vertical = 6.dp),
                            ) {
                                Text(lbl, color = if (sel) YtBlack else YtWhite, fontSize = 12.sp)
                            }
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                }
                BoxLine(if (sure) "Delete it? Press again" else if (running) "Stop and delete" else "Delete download") {
                    if (sure) onDelete() else sure = true
                }
                if (!running) BoxLine("Download again in another quality", onAgain)
                colourLine?.invoke()
                myPicLine?.invoke()
                BoxLine("Saved videos", onSavedList)
            }
        },
        confirmButton = { TextButton(onClick = onClose) { Text("CANCEL", color = YtBlue) } },
    )
}

@Composable
private fun BoxLine(
    text: String,
    onClick: () -> Unit,
) {
    Text(text, color = YtWhite, fontSize = 15.sp, modifier = Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 10.dp))
}

/** One saved (or saving) video in You > Downloads, with its three dots. */
@Composable
internal fun YtSavedVideoRow(
    saver: YtVideoSaver,
    video: YtVideo,
    line: String,
    height: Int,
    problem: String?,
    onClick: () -> Unit,
    onSavedList: () -> Unit,
) {
    var menu by remember { mutableStateOf(false) }
    var sure by remember { mutableStateOf(false) }
    var again by remember { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(start = 12.dp, top = 6.dp, end = 4.dp, bottom = 6.dp),
    ) {
        YtThumbnail(video, Modifier.width(160.dp).height(90.dp), thumbWidth = 320, thumbHeight = 180)
        Column(Modifier.weight(1f).padding(start = 12.dp)) {
            Text(video.title, color = YtWhite, fontSize = 14.sp, lineHeight = 18.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(line, color = if (problem != null) YtRed else YtGrey, fontSize = 12.sp, modifier = Modifier.padding(top = 4.dp))
        }
        Box {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier.size(40.dp).clip(CircleShape).clickable { menu = true },
            ) {
                Icon(MetrolistIcons.Outlined.MoreVert, contentDescription = "Saved menu", tint = YtWhite, modifier = Modifier.size(20.dp))
            }
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false; sure = false }) {
                if (problem != null) {
                    DropdownMenuItem(text = { Text("Try again") }, onClick = { menu = false; saver.save(video, height) })
                }
                DropdownMenuItem(
                    text = { Text(if (sure) "Delete it? Press again" else "Delete download") },
                    onClick = {
                        if (sure) {
                            menu = false
                            sure = false
                            saver.delete(video.id)
                        } else {
                            sure = true
                        }
                    },
                )
                DropdownMenuItem(text = { Text("Download again in another quality") }, onClick = { menu = false; again = true })
            }
        }
    }
    if (again) YtQualityBox(saver, video, null, null, { again = false }, onSavedList)
}
