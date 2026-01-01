package com.metrolist.shared.ytsite

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class YtColourTest {
    private val states =
        parseColourStates(
            """{"w":1280,"h":720,"y":484,"band":172,
               "states":[[0,""],[690,"s00000.png"],[990,"s00001.png"],[3060,""],[3560,"s00007.png"]]}""",
        )

    private fun at(
        position: Long,
        delayMs: Int = 0,
    ) = states.name(states.indexAt(position, delayMs))

    @Test
    fun aBoxNeverShowsBeforeItsStart() {
        assertEquals("", at(-5))
        assertEquals("", at(689))
        assertEquals("s00000.png", at(690))
        assertEquals("s00000.png", at(989))
        assertEquals("s00001.png", at(990))
        assertEquals("", at(3100))
        assertEquals("s00007.png", at(10_000))
        assertEquals(484, states.top)
        assertEquals(172, states.band)
    }

    @Test
    fun timingMovesEveryBoxLaterOrEarlier() {
        assertEquals("", at(700, delayMs = 50))
        assertEquals("s00000.png", at(740, delayMs = 50))
        assertEquals("s00000.png", at(640, delayMs = -50))
    }

    @Test
    fun picturesAheadAndOddNames() {
        assertEquals(listOf("s00001.png", "s00007.png"), states.upcoming(1, 4))
        val odd = parseColourStates("""{"w":1,"h":1,"y":0,"band":1,"states":[[5,"../secret.png"],[9,"a/b.png"]]}""")
        assertEquals(listOf("", ""), odd.names)
    }

    @Test
    fun theQueuesAnswerAndThePcAddress() {
        val working = parseColourJob("""{"state":"working","percent":42,"eta_s":90,"reason":""}""")
        assertEquals(true, working.running)
        assertEquals(42, working.percent)
        assertEquals(90, working.etaSeconds)
        assertEquals("none", parseColourJob("""{}""").state)
        assertEquals("kids rule", parseColourJob("""{"state":"failed","reason":"kids rule"}""").reason)
        assertEquals("https://pc.example.ts.net:7443", pcAddressFrom("""{"url":"https://pc.example.ts.net:7443/"}"""))
        assertEquals("http://192.168.0.2:47841", pcAddressFrom("""{"url":"http://192.168.0.2:47841"}"""))
        assertNull(pcAddressFrom("""{"url":"http://pc.example.com"}"""))
        assertNull(pcAddressFrom("not json"))
    }
}
