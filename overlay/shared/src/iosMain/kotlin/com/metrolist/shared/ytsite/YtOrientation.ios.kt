package com.metrolist.shared.ytsite

import platform.Foundation.NSNotificationCenter

// The turn itself happens in iosApp.swift (patch 0005): its classes exist from iOS 16, and naming one of them in Kotlin stops
// the whole app from starting on iOS 15 (dyld "Symbol not found: UIWindowSceneGeometryPreferencesIOS", his iPhone 7, 12-25).
internal actual fun requestVideoLandscape(landscape: Boolean) {
    NSNotificationCenter.defaultCenter.postNotificationName("JTubeVideoLandscape", null, mapOf<Any?, Any>("landscape" to landscape))
}
