package com.metrolist.shared.ytsite

import androidx.compose.runtime.Composable

/** Saving whole videos is built for the iPhone; the screen tests give their own saver. */
@Composable
actual fun rememberYtVideoSaver(): YtVideoSaver? = null
