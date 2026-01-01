package com.metrolist.shared.ytsite

import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.platform.Typeface
import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.withContext
import org.jetbrains.skia.FontMgr
import platform.Foundation.NSData
import platform.Foundation.NSDocumentDirectory
import platform.Foundation.NSFileManager
import platform.Foundation.NSSearchPathForDirectoriesInDomains
import platform.Foundation.NSUserDomainMask
import platform.Foundation.create
import platform.Foundation.writeToFile

@OptIn(ExperimentalForeignApi::class)
private fun ytFontsDir(): String? {
    val docs =
        NSSearchPathForDirectoriesInDomains(NSDocumentDirectory, NSUserDomainMask, true).firstOrNull() as? String
            ?: return null
    val dir = "$docs/fonts"
    NSFileManager.defaultManager.createDirectoryAtPath(
        dir,
        withIntermediateDirectories = true,
        attributes = null,
        error = null,
    )
    return dir
}

@OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)
internal actual suspend fun ytCacheFontBytes(
    fileName: String,
    bytes: ByteArray,
): String? =
    withContext(Dispatchers.IO) {
        if (!YtColourStyle.isSupportedFontFile(fileName) || !YtColourStyle.isValidFontMagic(bytes)) return@withContext null
        val dir = ytFontsDir() ?: return@withContext null
        val path = "$dir/$fileName"
        val ok =
            bytes.usePinned {
                NSData.create(it.addressOf(0), bytes.size.toULong()).writeToFile(path, atomically = true)
            }
        if (!ok) return@withContext null
        // Validate with Skia before keeping so a corrupt file can never break rendering.
        val probe = runCatching { FontMgr.default.makeFromFile(path) }.getOrNull()
        if (probe == null) {
            NSFileManager.defaultManager.removeItemAtPath(path, error = null)
            return@withContext null
        }
        probe.close()
        path
    }

@OptIn(ExperimentalForeignApi::class)
internal actual fun ytCachedFontPath(fileName: String): String? {
    if (!YtColourStyle.isSupportedFontFile(fileName)) return null
    val dir = ytFontsDir() ?: return null
    val path = "$dir/$fileName"
    return path.takeIf { NSFileManager.defaultManager.fileExistsAtPath(it) }
}

@OptIn(ExperimentalForeignApi::class)
internal actual fun ytCachedFontNames(): Set<String> {
    val dir = ytFontsDir() ?: return emptySet()
    val items = NSFileManager.defaultManager.contentsOfDirectoryAtPath(dir, error = null) ?: return emptySet()
    return items.filterIsInstance<String>().filter(YtColourStyle::isSupportedFontFile).toSet()
}

internal actual fun ytBuildFontFamily(
    fileName: String,
    bold: Boolean,
): FontFamily? =
    runCatching {
        val path = ytCachedFontPath(fileName) ?: return null
        val typeface = FontMgr.default.makeFromFile(path) ?: return null
        FontFamily(Typeface(typeface))
    }.getOrNull()
