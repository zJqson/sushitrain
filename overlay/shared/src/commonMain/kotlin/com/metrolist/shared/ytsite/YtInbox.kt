package com.metrolist.shared.ytsite

import com.metrolist.innertubex.InnerTube
import com.metrolist.innertubex.models.YouTubeClient
import com.metrolist.shared.network.createHttpClient
import io.ktor.client.HttpClient
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import kotlin.time.Clock

/**
 * The notification list of the signed-in account. The app's YouTube library has no call for it, so this asks
 * www.youtube.com the way the web page does: the same account cookie, the same signature ("SAPISIDHASH").
 * Nothing is stored; the cookie only goes to youtube.com.
 */
class YtInbox(
    private val client: () -> HttpClient = { shared },
) {
    suspend fun fetch(innerTube: InnerTube): String =
        ask(innerTube, "notification/get_notification_menu") { put("notificationsMenuRequestType", "NOTIFICATIONS_MENU_REQUEST_TYPE_INBOX") }

    /** How many notifications are new (asking does not mark them seen). */
    suspend fun fetchUnseen(innerTube: InnerTube): String = ask(innerTube, "notification/get_unseen_count") {}

    private suspend fun ask(
        innerTube: InnerTube,
        path: String,
        extra: JsonObjectBuilder.() -> Unit,
    ): String {
        val cookie = innerTube.cookie.orEmpty()
        val sapisid = sapisidOf(cookie) ?: error("Sign in to see notifications.")
        val visitor = innerTube.visitorData
        val body =
            buildJsonObject {
                putJsonObject("context") {
                    putJsonObject("client") {
                        put("clientName", YouTubeClient.WEB.clientName)
                        put("clientVersion", YouTubeClient.WEB.clientVersion)
                        put("hl", innerTube.locale.hl)
                        put("gl", innerTube.locale.gl)
                        if (visitor != null) put("visitorData", visitor)
                    }
                    putJsonObject("user") {
                        innerTube.dataSyncId?.takeIf { it.isNotBlank() }?.let { put("onBehalfOfUser", it) }
                    }
                }
                extra()
            }
        val now = Clock.System.now().toEpochMilliseconds() / 1000
        val response =
            client().post("$ORIGIN/youtubei/v1/$path?prettyPrint=false") {
                header(HttpHeaders.Cookie, cookie)
                header(HttpHeaders.Authorization, "SAPISIDHASH ${now}_${sha1Hex("$now $sapisid $ORIGIN")}")
                header("X-Goog-AuthUser", innerTube.authUser)
                header("Origin", ORIGIN)
                header("X-Origin", ORIGIN)
                header("Referer", "$ORIGIN/")
                header("X-YouTube-Client-Name", YouTubeClient.WEB.clientId)
                header("X-YouTube-Client-Version", YouTubeClient.WEB.clientVersion)
                if (visitor != null) header("X-Goog-Visitor-Id", visitor)
                header(HttpHeaders.UserAgent, YouTubeClient.WEB.userAgent)
                contentType(ContentType.Application.Json)
                setBody(body.toString())
            }
        check(response.status.isSuccess()) { "YouTube answered ${response.status.value}" }
        return response.bodyAsText()
    }

    private fun sapisidOf(cookie: String): String? {
        val values =
            cookie.split(';').mapNotNull {
                val at = it.indexOf('=')
                if (at <= 0) null else it.substring(0, at).trim() to it.substring(at + 1).trim()
            }.toMap()
        return listOf("SAPISID", "__Secure-3PAPISID", "__Secure-1PAPISID").firstNotNullOfOrNull { values[it]?.takeIf(String::isNotBlank) }
    }

    private companion object {
        const val ORIGIN = "https://www.youtube.com"
        val shared by lazy { createHttpClient() }
    }
}

/** SHA-1 as hex (the web page's request signature uses it). */
internal fun sha1Hex(text: String): String {
    val data = text.encodeToByteArray()
    val bitLength = data.size.toLong() * 8
    val padded = ByteArray(((data.size + 8) / 64 + 1) * 64)
    data.copyInto(padded)
    padded[data.size] = 0x80.toByte()
    for (i in 0 until 8) padded[padded.size - 1 - i] = (bitLength ushr (8 * i)).toByte()
    var h0 = 0x67452301
    var h1 = 0xEFCDAB89.toInt()
    var h2 = 0x98BADCFE.toInt()
    var h3 = 0x10325476
    var h4 = 0xC3D2E1F0.toInt()
    val w = IntArray(80)
    for (chunk in padded.indices step 64) {
        for (i in 0 until 16) {
            var word = 0
            for (byte in 0 until 4) word = (word shl 8) or (padded[chunk + 4 * i + byte].toInt() and 0xff)
            w[i] = word
        }
        for (i in 16 until 80) w[i] = (w[i - 3] xor w[i - 8] xor w[i - 14] xor w[i - 16]).rotateLeft(1)
        var a = h0
        var b = h1
        var c = h2
        var d = h3
        var e = h4
        for (i in 0 until 80) {
            val f: Int
            val k: Int
            when {
                i < 20 -> {
                    f = (b and c) or (b.inv() and d)
                    k = 0x5A827999
                }
                i < 40 -> {
                    f = b xor c xor d
                    k = 0x6ED9EBA1
                }
                i < 60 -> {
                    f = (b and c) or (b and d) or (c and d)
                    k = 0x8F1BBCDC.toInt()
                }
                else -> {
                    f = b xor c xor d
                    k = 0xCA62C1D6.toInt()
                }
            }
            val next = a.rotateLeft(5) + f + e + k + w[i]
            e = d
            d = c
            c = b.rotateLeft(30)
            b = a
            a = next
        }
        h0 += a
        h1 += b
        h2 += c
        h3 += d
        h4 += e
    }
    return listOf(h0, h1, h2, h3, h4).joinToString("") { it.toUInt().toString(16).padStart(8, '0') }
}
