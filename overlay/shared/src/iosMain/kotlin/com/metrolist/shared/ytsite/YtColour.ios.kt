package com.metrolist.shared.ytsite

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.readBytes
import platform.Foundation.NSBundle
import platform.Foundation.NSFileManager

internal actual fun ytPcAddress(): String? = ytPcFileText()?.let(::pcAddressFrom)

/** JTubePC.json beside the app (the PC's addresses; written when the app is signed for his phone). */
@OptIn(ExperimentalForeignApi::class)
internal fun ytPcFileText(): String? {
    val path = NSBundle.mainBundle.pathForResource("JTubePC", ofType = "json") ?: return null
    val data = NSFileManager.defaultManager.contentsAtPath(path) ?: return null
    return data.bytes?.readBytes(data.length.toInt())?.decodeToString()
}
