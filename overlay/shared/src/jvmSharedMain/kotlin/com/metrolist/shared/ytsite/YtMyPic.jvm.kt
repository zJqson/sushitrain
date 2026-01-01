package com.metrolist.shared.ytsite

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

@Composable
internal actual fun rememberYtMediaPicker(): YtMediaPickerActions? = null

@Composable
internal actual fun YtMyPicVideoOverlay(
    url: String,
    fill: Boolean,
    muted: Boolean,
    loop: Boolean,
    isPlaying: Boolean,
    targetMs: Long,
    modifier: Modifier,
) = Unit
