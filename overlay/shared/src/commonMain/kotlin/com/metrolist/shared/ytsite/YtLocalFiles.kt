package com.metrolist.shared.ytsite

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.metrolist.shared.ui.icons.MetrolistIcons

/** A video or sound file in the app's own folder (the Files app shows it as On My iPhone > Metrolist). */
data class YtLocalFile(
    val path: String,
    val name: String,
    /** The folder inside the app's folder that holds it; empty for the top. */
    val folder: String,
    val sizeBytes: Long,
    val modifiedMillis: Long,
) {
    val isVideo: Boolean get() = fileType(name) in videoFileTypes
}

/** His folder of files: what is in it, and how one file is played. */
class YtLocalFiles(
    val list: suspend () -> List<YtLocalFile>,
    val play: (YtLocalFile) -> Unit,
)

/** The phone's folder; null where there is none. */
@Composable
expect fun rememberYtLocalFiles(): YtLocalFiles?

/** What the system's player can play. */
private val videoFileTypes = setOf("mp4", "m4v", "mov")
private val soundFileTypes = setOf("m4a", "mp3", "aac", "wav", "aiff", "caf", "flac")

private const val MIB = 1024L * 1024
private const val GIB = 1024L * MIB

private fun fileType(name: String): String = name.substringAfterLast('/').substringAfterLast('.', "").lowercase()

/** A file of the folder listing that can be played: hidden and half-written files are left out. */
internal fun isPlayableFile(relativePath: String): Boolean =
    relativePath.split('/').none { it.startsWith(".") } &&
        fileType(relativePath).let { it in videoFileTypes || it in soundFileTypes }

internal fun localFile(
    root: String,
    relativePath: String,
    sizeBytes: Long,
    modifiedMillis: Long,
) = YtLocalFile(
    path = "$root/$relativePath",
    name = relativePath.substringAfterLast('/'),
    folder = relativePath.substringBeforeLast('/', ""),
    sizeBytes = sizeBytes,
    modifiedMillis = modifiedMillis,
)

internal fun fileSizeText(bytes: Long): String =
    when {
        bytes >= GIB -> "${bytes * 10 / GIB / 10}.${bytes * 10 / GIB % 10} GB"
        bytes >= MIB -> "${bytes / MIB} MB"
        else -> "${(bytes + 1023) / 1024} KB"
    }

/** Everything playable in the folder, newest first. */
@Composable
internal fun YtFilesList(
    files: YtLocalFiles,
    listState: LazyListState,
    onPlay: (YtLocalFile) -> Unit,
) {
    var found by remember { mutableStateOf<List<YtLocalFile>?>(null) }
    var looks by remember { mutableStateOf(0) }
    // files can arrive through the Files app while this app is in the background
    LifecycleResumeEffect(Unit) {
        looks++
        onPauseOrDispose {}
    }
    LaunchedEffect(files, looks) { found = files.list().sortedByDescending { it.modifiedMillis } }
    val shown = found ?: return
    if (shown.isEmpty()) {
        Text(
            "No videos in the folder yet. In the Files app, put them in On My iPhone > JTube.",
            color = YtGrey,
            modifier = Modifier.padding(24.dp),
        )
        return
    }
    LazyColumn(state = listState, modifier = Modifier.fillMaxSize()) {
        items(shown, key = { it.path }, contentType = { "local_file" }) { file -> YtFileRow(file) { onPlay(file) } }
    }
}

@Composable
private fun YtFileRow(
    file: YtLocalFile,
    onClick: () -> Unit,
) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 12.dp, vertical = 6.dp)) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier.width(160.dp).aspectRatio(16f / 9f).background(YtChip, RoundedCornerShape(8.dp)),
        ) {
            Icon(
                if (file.isVideo) MetrolistIcons.Filled.PlayArrow else MetrolistIcons.Filled.MusicNote,
                contentDescription = null,
                tint = YtWhite,
                modifier = Modifier.size(32.dp),
            )
        }
        Column(Modifier.weight(1f).padding(start = 12.dp)) {
            Text(file.name, color = YtWhite, fontSize = 14.sp, lineHeight = 18.sp, maxLines = 3, overflow = TextOverflow.Ellipsis)
            val line = listOf(file.folder, fileSizeText(file.sizeBytes)).filter { it.isNotEmpty() }.joinToString(" · ")
            Text(line, color = YtGrey, fontSize = 12.sp, modifier = Modifier.padding(top = 4.dp))
        }
    }
}
