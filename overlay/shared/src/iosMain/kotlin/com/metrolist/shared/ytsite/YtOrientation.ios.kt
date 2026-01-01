package com.metrolist.shared.ytsite

import platform.UIKit.*

internal actual fun requestVideoLandscape(landscape: Boolean) {
    // the scene rotation request exists from iOS 16
    if ((UIDevice.currentDevice.systemVersion.substringBefore('.').toIntOrNull() ?: 0) < 16) return
    val scene = UIApplication.sharedApplication.connectedScenes.filterIsInstance<UIWindowScene>().firstOrNull() ?: return
    val mask = if (landscape) UIInterfaceOrientationMaskLandscapeRight else UIInterfaceOrientationMaskPortrait
    scene.requestGeometryUpdateWithPreferences(UIWindowSceneGeometryPreferencesIOS(interfaceOrientations = mask), errorHandler = null)
}
