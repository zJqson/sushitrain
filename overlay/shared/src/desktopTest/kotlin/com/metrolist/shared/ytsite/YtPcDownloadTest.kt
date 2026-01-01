package com.metrolist.shared.ytsite

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.HttpTimeout
import io.ktor.http.HttpMethod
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
import java.util.Collections
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

private val VIDEO = YtVideo(id = "WbM7GP7QoEM", title = "Waves", channelName = "Veritasium", durationSeconds = 600)

/** The PC's service: its answers, and YouTube behind it (the phone must not ask YouTube when the PC gives the files). */
private class FakePc(
    private val up: Boolean = true,
    private val failure: String? = null,
) {
    val calls: MutableList<String> = Collections.synchronizedList(ArrayList())
    val client =
        HttpClient(
            MockEngine { request ->
                val path = request.url.encodedPath
                val host = request.url.host
                calls += "${request.method.value} $host$path"
                val auth = request.headers["Authorization"]
                val json = headersOf("Content-Type", "application/json")
                when {
                    host == "pc.test" && !up -> respond("", HttpStatusCode.ServiceUnavailable)

                    host == "pc.test" && path == "/v1/ping" -> respond("""{"ok":true}""", headers = json)

                    host == "pc.test" && auth != "Bearer secret" -> respond("", HttpStatusCode.Unauthorized)

                    host == "pc.test" && request.method == HttpMethod.Post ->
                        respond("""{"state":"downloading","rev":1,"percent":40,"height":720}""", headers = json)

                    host == "pc.test" && path == "/v1/videos/WbM7GP7QoEM" ->
                        if (failure != null) {
                            respond("""{"state":"failed","rev":2,"error":{"kind":"$failure","reason":"because"}}""", headers = json)
                        } else {
                            respond(
                                """{"state":"ready","rev":2,"percent":100,"height":720,"files":{
                                "picture":{"path":"/v1/videos/WbM7GP7QoEM/files/v136.mp4","bytes":${PICTURE.size},"itag":136},
                                "sound":{"path":"/v1/videos/WbM7GP7QoEM/files/a140.m4a","bytes":${SOUND.size},"itag":140}}}""",
                                headers = json,
                            )
                        }

                    else -> {
                        val data = if ("/v136" in path || "/picture" in path) PICTURE else SOUND
                        val (from, to) = request.headers["Range"]!!.removePrefix("bytes=").split("-").map { it.toLong() }
                        val end = minOf(to, data.size - 1L)
                        respond(
                            data.copyOfRange(from.toInt(), end.toInt() + 1),
                            HttpStatusCode.PartialContent,
                            headersOf("Content-Range", "bytes $from-$end/${data.size}"),
                        )
                    }
                }
            },
        ) {
            install(HttpTimeout)
        }
}

private fun saver(
    folder: File,
    pc: FakePc,
    phone: FakeSavePhone = FakeSavePhone(),
) = YtVideoSaver(
    folder.absolutePath.toPath(),
    FileSystem.SYSTEM,
    pc.client,
    phone,
    CoroutineScope(SupervisorJob() + Dispatchers.Default),
    YtPcDownload(YtPcPairing(listOf("https://pc.test"), "secret"), pc.client),
)

private fun YtVideoSaver.finish() =
    runBlocking {
        withTimeout(20_000) { saving.first { list -> list.none { it.problem == null } } }
    }

class YtPcDownloadTest {
    @Test
    fun theAddressAndKeyComeFromTheFileBesideTheApp() {
        val pairing = pcPairingFrom("""{"url":"https://a.test","download":{"urls":["https://b.test/","ftp://x"],"key":"k"}}""")
        assertEquals(listOf("https://b.test"), pairing?.urls)
        assertEquals("k", pairing?.key)
        assertNull(pcPairingFrom("""{"url":"https://a.test"}"""))
        assertNull(pcPairingFrom("not json"))
    }

    @Test
    fun thePcDownloadsItAndThePhoneTakesItFromThePc() {
        val folder = savesFolder()
        val pc = FakePc()
        val saver = saver(folder, pc)
        saver.save(VIDEO, 720)
        saver.finish()
        val entry = saver.saved.value.single()
        assertContentEquals(PICTURE + SOUND, File(folder, entry.file).readBytes())
        assertEquals(720, entry.height)
        assertTrue(pc.calls.all { "pc.test" in it }, "nothing was asked from YouTube: ${pc.calls}")
    }

    @Test
    fun withoutThePcThePhoneDownloadsFromYouTubeItself() {
        val folder = savesFolder()
        val pc = FakePc(up = false)
        val saver = saver(folder, pc)
        saver.save(VIDEO, 720)
        saver.finish()
        val entry = saver.saved.value.single()
        assertContentEquals(PICTURE + SOUND, File(folder, entry.file).readBytes())
        assertTrue(pc.calls.any { "g.example/picture" in it }, "asked YouTube: ${pc.calls}")
    }

    @Test
    fun aVideoNobodyCanSaveSaysWhyAndYouTubeIsNotAsked() {
        val folder = savesFolder()
        val pc = FakePc(failure = "private")
        val saver = saver(folder, pc)
        saver.save(VIDEO, 720)
        saver.finish()
        assertTrue(saver.saved.value.isEmpty())
        assertTrue(saver.saving.value.single().problem.orEmpty().contains("because"), saver.saving.value.toString())
        assertTrue(pc.calls.all { "pc.test" in it }, "${pc.calls}")
    }

    @Test
    fun whenYouTubeSlowsThePcDownASaveHePressedStillGoesToThePhonesOwnSignIn() {
        val folder = savesFolder()
        val pc = FakePc(failure = "blocked")
        val saver = saver(folder, pc)
        saver.save(VIDEO, 720)
        saver.finish()
        assertEquals(1, saver.saved.value.size)
        assertTrue(pc.calls.any { "g.example" in it })
    }

    @Test
    fun whatThePcCannotGetBecauseItNeedsSigningInThePhoneGetsItself() {
        val folder = savesFolder()
        val pc = FakePc(failure = "signin")
        val saver = saver(folder, pc)
        saver.save(VIDEO, 720)
        saver.finish()
        assertEquals(1, saver.saved.value.size)
        assertTrue(pc.calls.any { "g.example" in it })
    }
}
