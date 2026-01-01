package com.metrolist.shared.ytsite

import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.readBytes
import kotlinx.cinterop.usePinned
import platform.Foundation.NSData
import platform.Foundation.NSDocumentDirectory
import platform.Foundation.NSFileManager
import platform.Foundation.NSSearchPathForDirectoriesInDomains
import platform.Foundation.NSUserDomainMask
import platform.Foundation.create
import platform.Foundation.writeToFile

@OptIn(ExperimentalForeignApi::class)
private fun ytStyleScopesPath(): String? {
    val docs =
        NSSearchPathForDirectoriesInDomains(NSDocumentDirectory, NSUserDomainMask, true).firstOrNull() as? String
            ?: return null
    return "$docs/style_scopes.json"
}

@OptIn(ExperimentalForeignApi::class)
internal actual fun ytReadStyleScopesFile(): String? {
    val path = ytStyleScopesPath() ?: return null
    val data = NSFileManager.defaultManager.contentsAtPath(path) ?: return null
    val len = data.length.toInt()
    if (len <= 0) return ""
    return data.bytes?.readBytes(len)?.decodeToString()
}

@OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)
internal actual fun ytWriteStyleScopesFileAtomic(text: String): Boolean {
    val path = ytStyleScopesPath() ?: return false
    val bytes = text.encodeToByteArray()
    return runCatching {
        if (bytes.isEmpty()) {
            NSData().writeToFile(path, atomically = true)
        } else {
            bytes.usePinned { pinned ->
                NSData.create(pinned.addressOf(0), bytes.size.toULong()).writeToFile(path, atomically = true)
            }
        }
    }.getOrDefault(false)
}
