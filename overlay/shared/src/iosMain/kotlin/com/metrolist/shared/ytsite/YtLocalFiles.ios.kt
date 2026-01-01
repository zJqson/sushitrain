package com.metrolist.shared.ytsite

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.uikit.LocalUIViewController
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.withContext
import platform.AVFAudio.AVAudioSession
import platform.AVFAudio.AVAudioSessionCategoryPlayback
import platform.AVFAudio.setActive
import platform.AVFoundation.AVPlayer
import platform.AVFoundation.AVPlayerItem
import platform.AVFoundation.AVURLAsset
import platform.AVFoundation.play
import platform.AVFoundation.replaceCurrentItemWithPlayerItem
import platform.AVKit.AVPlayerViewController
import platform.Foundation.NSDate
import platform.Foundation.NSDocumentDirectory
import platform.Foundation.NSFileManager
import platform.Foundation.NSFileModificationDate
import platform.Foundation.NSFileSize
import platform.Foundation.NSNumber
import platform.Foundation.NSSearchPathForDirectoriesInDomains
import platform.Foundation.NSURL
import platform.Foundation.NSUserDomainMask
import platform.Foundation.timeIntervalSince1970
import platform.UIKit.UIViewController

/** The app's Documents folder (Info.plist shares it with the Files app) played by the system's own video screen. */
@Composable
actual fun rememberYtLocalFiles(): YtLocalFiles? {
    val presenter = LocalUIViewController.current
    return remember(presenter) {
        YtLocalFiles(
            list = { withContext(Dispatchers.IO) { documentsFiles() } },
            play = { file -> playWithSystemPlayer(presenter, file) },
        )
    }
}

@OptIn(ExperimentalForeignApi::class)
private fun documentsFiles(): List<YtLocalFile> {
    val root =
        NSSearchPathForDirectoriesInDomains(NSDocumentDirectory, NSUserDomainMask, true).firstOrNull() as? String
            ?: return emptyList()
    val manager = NSFileManager.defaultManager
    val names = manager.subpathsAtPath(root)?.filterIsInstance<String>().orEmpty()
    return names.filter(::isPlayableFile).mapNotNull { relative ->
        val attributes = manager.attributesOfItemAtPath("$root/$relative", error = null) ?: return@mapNotNull null
        val size = (attributes[NSFileSize] as? NSNumber)?.longLongValue ?: 0L
        val modified = (attributes[NSFileModificationDate] as? NSDate)?.timeIntervalSince1970 ?: 0.0
        localFile(root, relative, size, (modified * 1000).toLong())
    }
}

/** The system's player brings its own controls, AirPlay, picture-in-picture and speed. */
@OptIn(ExperimentalForeignApi::class)
private fun playWithSystemPlayer(
    presenter: UIViewController,
    file: YtLocalFile,
) {
    val session = AVAudioSession.sharedInstance()
    session.setCategory(AVAudioSessionCategoryPlayback, error = null)
    session.setActive(true, error = null)
    val player = AVPlayer()
    player.replaceCurrentItemWithPlayerItem(
        AVPlayerItem(asset = AVURLAsset(uRL = NSURL.fileURLWithPath(file.path), options = null)),
    )
    val screen = AVPlayerViewController()
    screen.player = player
    presenter.presentViewController(screen, animated = true) { player.play() }
}
