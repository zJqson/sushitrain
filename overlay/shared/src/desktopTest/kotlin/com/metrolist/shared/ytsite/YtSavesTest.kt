package com.metrolist.shared.ytsite

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okio.FileSystem
import okio.Path.Companion.toPath
import java.io.File
import java.nio.file.Files
import java.util.Collections
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

internal val PICTURE = ByteArray(5 * 1024 * 1024) { (it % 251).toByte() }
internal val SOUND = ByteArray(3000) { (it % 7).toByte() }

/** YouTube's two streams, each answered in byte ranges; `refuse` names urls that answer 403. */
internal class FakeGoogle(
    private val refuse: (String) -> Boolean = { false },
) {
    val ranges: MutableList<String> = Collections.synchronizedList(ArrayList())
    val client =
        HttpClient(
            MockEngine { request ->
                val url = request.url.toString()
                val data = if ("/picture" in url) PICTURE else SOUND
                val (from, to) = request.headers["Range"]!!.removePrefix("bytes=").split("-").map { it.toLong() }
                ranges += "${if (data === PICTURE) "picture" else "sound"} $from"
                when {
                    refuse(url) -> respond("no", HttpStatusCode.Forbidden)
                    from >= data.size -> respond("", HttpStatusCode.RequestedRangeNotSatisfiable)
                    else -> {
                        val end = minOf(to, data.size - 1L)
                        respond(
                            data.copyOfRange(from.toInt(), end.toInt() + 1),
                            HttpStatusCode.PartialContent,
                            headersOf("Content-Range", "bytes $from-$end/${data.size}"),
                        )
                    }
                }
            },
        )
}

/** A phone whose join is "the picture, then the sound". */
internal class FakeSavePhone : YtSavePlatform {
    var fresh = 0

    override suspend fun streams(
        video: YtVideo,
        height: Int,
        fresh: Boolean,
    ): YtStreams {
        if (fresh) this.fresh++
        val mark = if (fresh) "?new" else ""
        return YtStreams(
            height = height,
            picture = YtStream("https://g.example/picture$mark", emptyMap(), PICTURE.size.toLong(), "137"),
            sound = YtStream("https://g.example/sound$mark", emptyMap(), SOUND.size.toLong(), "140"),
            available = listOf(144, 360, 720, 1080),
        )
    }

    override suspend fun join(
        picture: String,
        sound: String,
        out: String,
    ): String? {
        File(out).writeBytes(File(picture).readBytes() + File(sound).readBytes())
        return null
    }
}

internal fun savesFolder(): File = Files.createTempDirectory("ytsaves").toFile()

internal fun testSaver(
    folder: File,
    google: FakeGoogle,
    phone: YtSavePlatform = FakeSavePhone(),
    pc: YtPcDownload? = null,
) = YtVideoSaver(folder.absolutePath.toPath(), FileSystem.SYSTEM, google.client, phone, CoroutineScope(SupervisorJob() + Dispatchers.Default), pc)

private val WAVES = YtVideo(id = "WbM7GP7QoEM", title = "Phở: \"Waves\"? / 日本 <x>", channelName = "Veritasium", durationSeconds = 600)

private fun YtVideoSaver.finish() =
    runBlocking {
        withTimeout(20_000) { saving.first { list -> list.none { it.problem == null } } }
    }

class YtSavesTest {
    @Test
    fun aVideoIsSavedInPiecesJoinedAndKeptAfterARestart() {
        val folder = savesFolder()
        val google = FakeGoogle()
        val saver = testSaver(folder, google)
        saver.save(WAVES, 720)
        saver.finish()
        val entry = saver.saved.value.single()
        assertEquals("Phở   Waves     日本  x [WbM7GP7QoEM].mp4", entry.file)
        assertEquals((PICTURE.size + SOUND.size).toLong(), entry.bytes)
        assertContentEquals(PICTURE + SOUND, File(folder, entry.file).readBytes())
        assertEquals(listOf("picture 0", "picture 2097152", "picture 4194304", "sound 0"), google.ranges.toList())
        assertEquals(listOf(".saves.json", entry.file), folder.list()!!.sorted())
        val again = testSaver(folder, FakeGoogle())
        assertEquals(720, again.find("WbM7GP7QoEM")?.height)
        again.delete("WbM7GP7QoEM")
        assertTrue(again.saved.value.isEmpty())
        assertFalse(File(folder, entry.file).exists())
        assertNull(testSaver(folder, FakeGoogle()).find("WbM7GP7QoEM"))
    }

    @Test
    fun aSaveStoppedHalfwayGoesOnWhereItStopped() {
        val folder = savesFolder()
        File(folder, ".saves.json").writeText(
            """{"saved":[],"queue":[{"video":{"id":"WbM7GP7QoEM","title":"Waves","channel":"V"},"height":360,"problem":null}]}""",
        )
        File(folder, ".WbM7GP7QoEM.picture.mp4").writeBytes(PICTURE.copyOfRange(0, 1000))
        File(folder, ".WbM7GP7QoEM.picture.mp4.key").writeText("137")
        val google = FakeGoogle()
        val saver = testSaver(folder, google)
        saver.finish()
        assertEquals("picture 1000", google.ranges.first())
        assertContentEquals(PICTURE + SOUND, File(folder, saver.saved.value.single().file).readBytes())
    }

    @Test
    fun aRefusedLinkIsAskedAgainAndAFailureSaysWhy() {
        val phone = FakeSavePhone()
        val saver = testSaver(savesFolder(), FakeGoogle(refuse = { !it.endsWith("?new") }), phone)
        saver.save(WAVES, 720)
        saver.finish()
        assertEquals(1, saver.saved.value.size)
        assertEquals(1, phone.fresh)
        val broken = testSaver(savesFolder(), FakeGoogle(refuse = { true }))
        broken.save(WAVES, 720)
        broken.finish()
        assertEquals("YouTube answered 403", broken.saving.value.single().problem)
        assertTrue(broken.saved.value.isEmpty())
    }

    @Test
    fun failuresAreSaidInPlainWords() {
        val dump = "Exception in http request: Error Domain=NSURLErrorDomain Code=-1009 \"The Internet connection appears to be offline.\""
        assertEquals("No connection to YouTube. Saved videos still play in You > Downloads.", plainError(dump))
        assertEquals("YouTube answered 403", plainError("YouTube answered 403"))
        assertEquals("Could not load. Try again.", plainError("x".repeat(500)))
        assertEquals("Could not load. Try again.", plainError(null))
    }

    @Test
    fun theBoxOffersTheUsualQualities() {
        assertEquals(listOf(1080, 720, 480, 360), offeredHeights(listOf(144, 240, 360, 480, 720, 1080, 2160)))
        assertEquals(listOf(720, 480, 360), offeredHeights(listOf(360, 720)))
        assertEquals(listOf(240), offeredHeights(listOf(144, 240)))
        assertEquals("85 MB", sizeText(85_400_000))
        assertEquals("1.2 GB", sizeText(1_250_000_000))
    }
}
