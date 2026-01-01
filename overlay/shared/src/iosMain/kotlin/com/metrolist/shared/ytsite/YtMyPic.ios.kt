package com.metrolist.shared.ytsite

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.UIKitView
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.readBytes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.withContext
import platform.AVFoundation.AVLayerVideoGravityResizeAspect
import platform.AVFoundation.AVLayerVideoGravityResizeAspectFill
import platform.AVFoundation.AVPlayer
import platform.AVFoundation.AVPlayerActionAtItemEndNone
import platform.AVFoundation.AVPlayerItem
import platform.AVFoundation.AVPlayerItemDidPlayToEndTimeNotification
import platform.AVFoundation.AVPlayerLayer
import platform.AVFoundation.AVURLAsset
import platform.AVFoundation.actionAtItemEnd
import platform.AVFoundation.currentItem
import platform.AVFoundation.currentTime
import platform.AVFoundation.muted
import platform.AVFoundation.pause
import platform.AVFoundation.play
import platform.AVFoundation.seekToTime
import platform.CoreMedia.CMTimeGetSeconds
import platform.CoreMedia.CMTimeMakeWithSeconds
import platform.Foundation.NSFileManager
import platform.Foundation.NSFileSize
import platform.Foundation.NSNotificationCenter
import platform.Foundation.NSNumber
import platform.Foundation.NSOperationQueue
import platform.Foundation.NSURL
import platform.QuartzCore.CATransaction
import platform.UIKit.UIView
import kotlin.math.abs

/** Implemented in Swift (iosApp.swift) using PHPickerViewController + UIDocumentPickerViewController. */
interface YtMediaPickDone {
    fun picked(
        path: String?,
        name: String?,
        problem: String?,
    )
}

interface YtMediaPicker {
    fun pickGallery(done: YtMediaPickDone)

    fun pickFile(done: YtMediaPickDone)
}

object YtMediaPickerBridge {
    internal var picker: YtMediaPicker? = null

    fun register(picker: YtMediaPicker) {
        this.picker = picker
    }
}

private const val MAX_MYPIC_BYTES = 150L * 1024L * 1024L

@OptIn(ExperimentalForeignApi::class)
private fun pickedMediaFromPath(
    path: String,
    name: String,
): YtPickedMedia {
    val fm = NSFileManager.defaultManager
    val attrs = fm.attributesOfItemAtPath(path, error = null)
    val size = (attrs?.get(NSFileSize) as? NSNumber)?.longLongValue ?: 0L
    return YtPickedMedia(
        name = name,
        sizeBytes = size,
        readBytes = {
            withContext(Dispatchers.IO) {
                check(size in 1L..MAX_MYPIC_BYTES) { "File must be between 1 byte and 150 MB" }
                val data = fm.contentsAtPath(path) ?: error("Could not read picked file")
                val len = data.length.toInt()
                check(len in 1..MAX_MYPIC_BYTES.toInt()) { "File too large" }
                data.bytes?.readBytes(len) ?: error("File data unavailable")
            }
        },
        cleanup = {
            fm.removeItemAtPath(path, error = null)
        },
    )
}

@Composable
internal actual fun rememberYtMediaPicker(): YtMediaPickerActions? =
    remember {
        YtMediaPickerActions(
            pickGallery = { onPicked, onError ->
                val host = YtMediaPickerBridge.picker
                if (host == null) {
                    onError("Photo picker is unavailable")
                    return@YtMediaPickerActions
                }
                host.pickGallery(
                    object : YtMediaPickDone {
                        override fun picked(path: String?, name: String?, problem: String?) {
                            when {
                                problem != null -> onError(problem)
                                path.isNullOrEmpty() -> onPicked(null)
                                else -> onPicked(pickedMediaFromPath(path, name ?: "media.mp4"))
                            }
                        }
                    },
                )
            },
            pickFile = { onPicked, onError ->
                val host = YtMediaPickerBridge.picker
                if (host == null) {
                    onError("File picker is unavailable")
                    return@YtMediaPickerActions
                }
                host.pickFile(
                    object : YtMediaPickDone {
                        override fun picked(path: String?, name: String?, problem: String?) {
                            when {
                                problem != null -> onError(problem)
                                path.isNullOrEmpty() -> onPicked(null)
                                else -> onPicked(pickedMediaFromPath(path, name ?: "media.mp4"))
                            }
                        }
                    },
                )
            },
        )
    }

@OptIn(ExperimentalForeignApi::class)
private class MyPicPlayerHostView : UIView(frame = platform.CoreGraphics.CGRectMake(0.0, 0.0, 0.0, 0.0)) {
    var avLayer: AVPlayerLayer? = null

    override fun layoutSubviews() {
        super.layoutSubviews()
        CATransaction.begin()
        CATransaction.setDisableActions(true)
        avLayer?.frame = bounds
        CATransaction.commit()
    }
}

@OptIn(ExperimentalForeignApi::class)
@Composable
internal actual fun YtMyPicVideoOverlay(
    url: String,
    fill: Boolean,
    muted: Boolean,
    loop: Boolean,
    isPlaying: Boolean,
    targetMs: Long,
    modifier: Modifier,
) {
    val player =
        remember(url) {
            val nsUrl = NSURL.URLWithString(url) ?: NSURL.fileURLWithPath(url)
            val asset = AVURLAsset(uRL = nsUrl, options = null)
            val item = AVPlayerItem(asset = asset)
            AVPlayer(playerItem = item).apply {
                actionAtItemEnd = AVPlayerActionAtItemEndNone
                this.muted = muted
            }
        }
    val layer =
        remember(player) {
            AVPlayerLayer.playerLayerWithPlayer(player).apply {
                videoGravity = if (fill) AVLayerVideoGravityResizeAspectFill else AVLayerVideoGravityResizeAspect
            }
        }

    LaunchedEffect(player, muted) {
        player.muted = muted
    }

    LaunchedEffect(player, isPlaying) {
        if (isPlaying) player.play() else player.pause()
    }

    LaunchedEffect(player, targetMs) {
        val curSec = CMTimeGetSeconds(player.currentTime())
        val wantSec = targetMs / 1000.0
        if (!curSec.isFinite() || abs(curSec - wantSec) > 0.65) {
            val cm = CMTimeMakeWithSeconds(wantSec, 600)
            val zero = CMTimeMakeWithSeconds(0.0, 600)
            player.seekToTime(cm, toleranceBefore = zero, toleranceAfter = zero)
        }
    }

    val latestPlaying = rememberUpdatedState(isPlaying)
    DisposableEffect(player, loop) {
        val observer =
            if (loop) {
                NSNotificationCenter.defaultCenter.addObserverForName(
                    name = AVPlayerItemDidPlayToEndTimeNotification,
                    `object` = player.currentItem,
                    queue = NSOperationQueue.mainQueue,
                ) {
                    player.seekToTime(CMTimeMakeWithSeconds(0.0, 600))
                    if (latestPlaying.value) player.play()
                }
            } else {
                null
            }
        onDispose {
            observer?.let { NSNotificationCenter.defaultCenter.removeObserver(it) }
            player.pause()
        }
    }

    UIKitView(
        factory = {
            MyPicPlayerHostView().apply {
                clipsToBounds = true
                userInteractionEnabled = false
                avLayer = layer
                layer.frame = bounds
                this.layer.addSublayer(layer)
            }
        },
        update = { view ->
            CATransaction.begin()
            CATransaction.setDisableActions(true)
            layer.videoGravity = if (fill) AVLayerVideoGravityResizeAspectFill else AVLayerVideoGravityResizeAspect
            layer.frame = view.bounds
            CATransaction.commit()
        },
        onRelease = { view ->
            if (layer.superlayer === view.layer) {
                layer.removeFromSuperlayer()
            }
        },
        modifier = modifier,
    )
}
