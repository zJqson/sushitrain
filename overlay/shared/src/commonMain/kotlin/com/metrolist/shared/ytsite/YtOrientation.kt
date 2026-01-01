package com.metrolist.shared.ytsite

/** Turns the screen sideways for full-screen video (and back). Only the iPhone can do it from inside the app. */
internal expect fun requestVideoLandscape(landscape: Boolean)
