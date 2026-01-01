package com.metrolist.shared.ytsite

import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.platform.Typeface
import org.jetbrains.skia.FontMgr
import java.io.File

private val jvmFontDir: File by lazy {
    File(System.getProperty("java.io.tmpdir"), "jtube_fonts").apply { mkdirs() }
}

internal actual suspend fun ytCacheFontBytes(
    fileName: String,
    bytes: ByteArray,
): String? {
    if (!YtColourStyle.isSupportedFontFile(fileName) || !YtColourStyle.isValidFontMagic(bytes)) return null
    val out = File(jvmFontDir, fileName)
    val tmp = File(jvmFontDir, "$fileName.tmp")
    tmp.writeBytes(bytes)
    tmp.renameTo(out)
    val probe = runCatching { FontMgr.default.makeFromFile(out.absolutePath) }.getOrNull() ?: run {
        out.delete()
        return null
    }
    probe.close()
    return out.absolutePath
}

internal actual fun ytCachedFontPath(fileName: String): String? {
    if (!YtColourStyle.isSupportedFontFile(fileName)) return null
    val f = File(jvmFontDir, fileName)
    return f.absolutePath.takeIf { f.isFile }
}

internal actual fun ytCachedFontNames(): Set<String> =
    jvmFontDir.listFiles()?.filter { it.isFile && YtColourStyle.isSupportedFontFile(it.name) }?.map { it.name }?.toSet().orEmpty()

internal actual fun ytBuildFontFamily(
    fileName: String,
    bold: Boolean,
): FontFamily? =
    runCatching {
        val path = ytCachedFontPath(fileName) ?: return null
        val typeface = FontMgr.default.makeFromFile(path) ?: return null
        FontFamily(Typeface(typeface))
    }.getOrNull()
