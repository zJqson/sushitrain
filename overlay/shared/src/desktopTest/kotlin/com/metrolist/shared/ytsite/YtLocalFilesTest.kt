package com.metrolist.shared.ytsite

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class YtLocalFilesTest {
    @Test
    fun onlyFinishedPlayableFilesAreListed() {
        assertTrue(isPlayableFile("clip.MP4"))
        assertTrue(isPlayableFile("Downloads/Artist - Song.m4a"))
        assertFalse(isPlayableFile("Downloads/.abc-0A1B2C3D-0000-0000-0000-000000000000.part"))
        assertFalse(isPlayableFile(".Trash/old.mp4"))
        assertFalse(isPlayableFile("notes.txt"))
        assertFalse(isPlayableFile("film.mkv"))
        assertFalse(isPlayableFile("mp4"))
    }

    @Test
    fun aFileKnowsItsFolderAndSize() {
        val file = localFile("/docs", "Trips/day 1.mov", 1_610_612_736L, 5L)
        assertEquals("/docs/Trips/day 1.mov", file.path)
        assertEquals("day 1.mov", file.name)
        assertEquals("Trips", file.folder)
        assertTrue(file.isVideo)
        assertFalse(localFile("/docs", "a.mp3", 1L, 1L).isVideo)
        assertEquals("", localFile("/docs", "a.mp3", 1L, 1L).folder)
        assertEquals("1.5 GB", fileSizeText(file.sizeBytes))
        assertEquals("700 MB", fileSizeText(734_003_200L))
        assertEquals("1 KB", fileSizeText(1L))
    }
}
