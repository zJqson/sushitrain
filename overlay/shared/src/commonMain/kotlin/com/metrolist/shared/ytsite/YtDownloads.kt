package com.metrolist.shared.ytsite

import com.metrolist.shared.db.entities.Song
import com.metrolist.shared.model.SongItem
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map

/**
 * Saved copies (sound only) through the app's own downloader. Its files are in the app's Documents folder, which the Files
 * app shows: On My iPhone > JTube > Downloads (the folder has the app's name). They play without internet.
 */
class YtDownloads(
    val saved: Flow<List<YtVideo>> = flowOf(emptyList()),
    /** Queues downloads and says how many were new; null = no downloader here. */
    val save: (suspend (List<SongItem>) -> Int)? = null,
)

/** The library's downloaded songs (oldest first) as video rows, newest first. */
fun Flow<List<Song>>.asSavedVideos(): Flow<List<YtVideo>> =
    map { songs ->
        songs.asReversed().map { entry ->
            val seconds = entry.song.duration.takeIf { it > 0 }?.toLong()
            YtVideo(
                id = entry.song.id,
                title = entry.song.title,
                thumbnail = entry.song.thumbnailUrl,
                channelName = entry.artists.joinToString(", ") { it.name },
                channelId = entry.artists.firstOrNull()?.id?.takeIf { it.startsWith("UC") },
                durationText = seconds?.let(::durationText).orEmpty(),
                durationSeconds = seconds,
            )
        }
    }

internal fun durationText(seconds: Long): String {
    val tail = (seconds % 60).toString().padStart(2, '0')
    val minutes = (seconds / 60) % 60
    return if (seconds >= 3600) "${seconds / 3600}:${minutes.toString().padStart(2, '0')}:$tail" else "$minutes:$tail"
}
