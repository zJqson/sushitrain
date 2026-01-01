package com.metrolist.shared.ytsite

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.readBytes
import platform.Foundation.NSBundle
import platform.Foundation.NSFileManager

@OptIn(ExperimentalForeignApi::class)
internal actual fun ytPcAddress(): String? {
    val path = NSBundle.mainBundle.pathForResource("JTubePC", ofType = "json") ?: return null
    val data = NSFileManager.defaultManager.contentsAtPath(path) ?: return null
    val text = data.bytes?.readBytes(data.length.toInt())?.decodeToString() ?: return null
    return pcAddressFrom(text)
}
