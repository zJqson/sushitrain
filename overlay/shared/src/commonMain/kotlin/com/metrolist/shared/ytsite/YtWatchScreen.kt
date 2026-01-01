package com.metrolist.shared.ytsite

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import kotlin.math.abs
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import coil3.compose.AsyncImage
import coil3.compose.LocalPlatformContext
import coil3.request.ImageRequest
import androidx.compose.foundation.layout.BoxWithConstraints
import kotlin.math.roundToInt
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.ui.icons.MetrolistIcons
import com.metrolist.shared.ui.theme.rememberArtworkSeedColor
import com.metrolist.shared.ui.mobile.MobileMusicVideoSurface
import com.metrolist.shared.ui.playback.LocalPlaybackController
import com.metrolist.shared.ui.playback.PlaybackController
import com.metrolist.shared.ui.playback.PlaybackUiState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

private const val SEEK_STEP_MS = 10_000L
private const val HOLD_SPEED = 2f
private const val DOUBLE_TAP_WINDOW_MS = 300L
private const val CONTINUE_SEEK_WINDOW_MS = 550L
private const val SEEK_COALESCE_MS = 160L
private val SPEEDS = listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 1.75f, 2f)

private data class YtWatchPlayerState(
    val currentSongId: String?,
    val isPlaying: Boolean,
    val isLoading: Boolean,
    val durationMs: Long,
    val queueSize: Int,
    val currentQueueIndex: Int,
    val isVideoModeActive: Boolean,
    val isVideoResolving: Boolean,
    val videoUrl: String?,
    val playbackSpeed: Float,
)

private fun PlaybackUiState.toYtWatchState(): YtWatchPlayerState =
    YtWatchPlayerState(
        currentSongId = currentSong?.id,
        isPlaying = isPlaying,
        isLoading = isLoading,
        durationMs = durationMs,
        queueSize = queue.size,
        currentQueueIndex = currentQueueIndex,
        isVideoModeActive = isVideoModeActive,
        isVideoResolving = isVideoResolving,
        videoUrl = videoPlaybackResource?.videoUrl,
        playbackSpeed = playbackSpeed,
    )

/**
 * The watch page, laid out like YouTube's (measured on the S10 for our own saver page): the video on top (the app's own player
 * plays it: sound, watch-time reports, background play, lock-screen controls), one-line title, "@channel likes views age
 * ...more", the channel row with Subscribe and the round action buttons, the comments card, then the next videos.
 */
@Composable
internal fun YtWatchScreen(
    videoId: String,
    session: YtSession,
    repository: YtRepository,
    loggedIn: Boolean,
    fullscreen: Boolean,
    onFullscreen: (Boolean) -> Unit,
    onSignIn: () -> Unit,
    onBack: () -> Unit,
    onOpen: (YtVideo) -> Unit,
    onChannel: (String, String) -> Unit,
    savedIds: Set<String> = emptySet(),
    onSave: (suspend (List<SongItem>) -> Int)? = null,
    colour: YtColour = YtColour(null),
    saver: YtVideoSaver? = null,
    onSavedList: () -> Unit = {},
    containerWidth: Dp = 390.dp,
    containerHeight: Dp = 844.dp,
    onDismissProgress: (Float) -> Unit = {},
) {
    val controller = LocalPlaybackController.current
    val state by remember(controller) {
        controller.presentationState.map { it.toYtWatchState() }.distinctUntilChanged()
    }.collectAsState(initial = controller.state.value.toYtWatchState())
    val positions = remember(controller) { controller.positionFlow ?: controller.state.map { it.positionMs }.distinctUntilChanged() }
    val bufferedPositions = remember(controller) { controller.bufferedPositionFlow ?: controller.state.map { it.bufferedPositionMs }.distinctUntilChanged() }

    var shownId by rememberSaveable(videoId) { mutableStateOf(videoId) }
    var info by remember(shownId) { mutableStateOf<YtWatchInfo?>(null) }
    var infoFailed by remember(shownId) { mutableStateOf(false) }
    var attempt by remember { mutableStateOf(0) }
    var expanded by remember(shownId) { mutableStateOf(false) }
    var videoMenu by remember(shownId) { mutableStateOf(false) }
    var speedMenu by remember { mutableStateOf(false) }
    var styleSheetOpen by remember(videoId) { mutableStateOf(false) }
    var looksSheetOpen by remember(shownId) { mutableStateOf(false) }
    var makeSubsSheetOpen by remember(shownId) { mutableStateOf(false) }
    var myPicSheetOpen by remember(shownId) { mutableStateOf(false) }
    var onlineQualitySheetOpen by remember(shownId) { mutableStateOf(false) }
    var timingBarOpen by remember(shownId) { mutableStateOf(false) }
    var onlineHeight by remember(shownId) { mutableStateOf(ytOnlineHeight(shownId)) }
    var myPicSpec by remember(shownId) { mutableStateOf<YtMyPicSpec?>(null) }
    var liveCues by remember(shownId) { mutableStateOf<YtColourStyle.CueList?>(colour.cachedCues(shownId)) }
    var looksInfo by remember(shownId) { mutableStateOf<YtColourStyle.LooksInfo?>(null) }
    var comments by remember(shownId) { mutableStateOf<YtComments?>(null) }
    var commentsOpen by remember(shownId) { mutableStateOf(false) }
    var related by remember(shownId) { mutableStateOf<List<YtVideo>>(emptyList()) }
    var moreToken by remember(shownId) { mutableStateOf<String?>(null) }
    val currentId = state.currentSongId
    val isCurrent = currentId == shownId

    // Autoplay moved on from the video on this page to another one that came from these screens: follow it. (Only then:
    // coming Back to an older page while another video plays must stay on that older page.)
    var previousId by remember { mutableStateOf(currentId) }
    LaunchedEffect(currentId) {
        val previous = previousId
        previousId = currentId
        if (currentId != null && currentId != shownId && previous == shownId && session.knows(currentId)) shownId = currentId
    }
    LaunchedEffect(shownId, attempt, loggedIn) {
        infoFailed = false
        try {
            val loaded = repository.watch(shownId)
            session.remember(loaded.related)
            info = loaded
            related = loaded.related
            moreToken = loaded.relatedContinuation
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            infoFailed = true
        }
    }
    // The comments card shows the top comment, so load the first page of them with the page.
    LaunchedEffect(info?.commentsToken) {
        val token = info?.commentsToken ?: return@LaunchedEffect
        try {
            comments = repository.comments(token)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            comments = YtComments(emptyList())
        }
    }
    // The "up next" videos become the queue, so the next one starts by itself.
    LaunchedEffect(info, currentId) {
        val next = info?.takeIf { it.videoId == currentId }?.related.orEmpty()
        val currentQueue = controller.state.value.queue
        // a fresh play has only this video queued; later, top the queue up when it is about to run out
        if (next.isNotEmpty() && (state.queueSize <= 1 || state.currentQueueIndex >= currentQueue.lastIndex - 1)) {
            val queued = currentQueue.mapTo(HashSet()) { it.id }
            controller.addToQueue(next.filter { it.id !in queued && it.id != currentId }.map { it.toSongItem() })
        }
    }
    // Picture on (unless "Audio only"): the player only shows a video after it is asked to. At most twice per video, so a
    // picture that keeps failing is not asked again and again.
    var pictureTries by remember(shownId, session.audioOnly) { mutableStateOf(0) }
    LaunchedEffect(currentId, shownId, session.audioOnly, state.isVideoModeActive) {
        if (currentId == shownId) {
            if (session.audioOnly) {
                if (state.isVideoModeActive) controller.setVideoMode(false)
            } else if (!state.isVideoModeActive && !state.isVideoResolving && pictureTries < 2) {
                pictureTries += 1
                controller.setVideoMode(true)
            }
        }
    }

    // Colour subtitles from the PC: asked once per page; while the PC is making them, looked at again every 30 s.
    var colourStates by remember(shownId) { mutableStateOf<YtColourStates?>(null) }
    var colourStatesLook by remember(shownId) { mutableStateOf<String?>(null) }
    var colourJob by remember(shownId) { mutableStateOf<YtColourJob?>(null) }
    var colourAsked by remember(shownId) { mutableStateOf(0) }
    val colourScope = rememberCoroutineScope()
    val reqLook = colour.language
    LaunchedEffect(shownId, colourAsked, reqLook) {
        val source = colour.source ?: return@LaunchedEffect
        try {
            while (true) {
                val loaded = colour.states(shownId, look = reqLook)
                colourStates = loaded
                colourStatesLook = reqLook
                if (loaded != null) {
                    colourJob = null
                    if (loaded.custom == null) {
                        colourScope.launch { looksInfo = colour.looks(shownId) }
                    }
                    break
                }
                val job = colour.job(shownId, force = colourAsked > 0)
                colourJob = job
                if (!job.running) break
                delay(15_000)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            // the PC is not reachable: the video plays without them
        }
    }
    val activeResolvedStyle = colour.resolvedStyle(shownId)
    val activeStyle = activeResolvedStyle.settings
    val wantCuesForStyle = activeStyle.usesLive() || colour.scopes.hasLangOverrides()
    LaunchedEffect(shownId, wantCuesForStyle, colourStates != null) {
        if (colour.source == null) return@LaunchedEffect
        if (colourStates != null && colourStates?.custom == null && wantCuesForStyle) {
            if (activeStyle.usesLive()) colourScope.launch { colour.fontStore.ensureSynced(force = false) }
            liveCues = colour.cues(shownId)
        }
    }
    LaunchedEffect(shownId) {
        val client = colour.myPicClient ?: return@LaunchedEffect
        myPicSpec = runCatching { client.getSpec(shownId) }.getOrNull()
    }
    val submitColourJob: (String, Boolean) -> Unit = { lang, force ->
        val asked = shownId
        val title = info?.title?.ifEmpty { null } ?: session.find(asked)?.title.orEmpty()
        colour.clearJob(asked)
        colourScope.launch {
            colourJob =
                try {
                    colour.source?.request(asked, title, lang = lang, force = force)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Throwable) {
                    YtColourJob("failed", reason = "the PC cannot be reached")
                }
            if (colourJob?.running == true) colourAsked += 1
        }
    }
    val cancelColourJob: () -> Unit = {
        val asked = shownId
        colourScope.launch {
            colour.cancelJob(asked)
            colourJob = YtColourJob("none")
        }
    }
    val setStreamOnlineHeight: (Int?) -> Unit = { h ->
        YtStreamOverride.setOnline(shownId, h)
        onlineHeight = h
        if (isCurrent && !session.audioOnly) {
            controller.setVideoMode(false)
            controller.setVideoMode(true)
        }
    }
    val askForColour: () -> Unit = { makeSubsSheetOpen = true }

    // "In the video": once the PC has this video, the player takes its burned copy (skipped in live mode when cues exist or loading).
    val showingUrl = state.videoUrl
    val showsPc = showingUrl != null && colour.source?.isOwn(showingUrl) == true
    val colourLoadedForLook = colourStatesLook == colour.language
    val liveAvailable = isWatchLiveAvailable(activeStyle.usesLive(), liveCues, colourStates?.custom)
    val liveActive = isWatchLiveActive(colour.mode, activeStyle.usesLive(), liveCues, colourStates?.custom)
    val drawsOnTopNow = colour.drawsOnTop(shownId)
    val wantedCopy =
        watchWantedCopy(
            colour = colour,
            videoId = shownId,
            liveActive = liveActive,
            drawsOnTopNow = drawsOnTopNow,
            colourStates = colourStates,
            colourLoadedForLook = colourLoadedForLook,
            showsPc = showsPc,
            showingUrl = showingUrl,
        )
    val switchKey = "${colour.mode}|${colour.language}|$liveActive|$drawsOnTopNow|${wantedCopy ?: "youtube"}"
    var switchedTo by remember(shownId) { mutableStateOf<String?>(null) }
    var prevDrawsOnTop by remember(shownId) { mutableStateOf(drawsOnTopNow) }
    LaunchedEffect(wantedCopy, switchKey, isCurrent, state.isVideoModeActive, colourLoadedForLook, drawsOnTopNow, showingUrl) {
        val flippedToTop = !prevDrawsOnTop && drawsOnTopNow
        prevDrawsOnTop = drawsOnTopNow
        if (!isCurrent || !state.isVideoModeActive || session.audioOnly) return@LaunchedEffect
        // Never tear down an active PC video before states.json finishes loading (unless Live/on-top already won).
        if (showsPc && !colourLoadedForLook && colour.mode != COLOUR_OFF && !liveActive && !drawsOnTopNow) return@LaunchedEffect
        val mismatch = if (wantedCopy != null) showingUrl != wantedCopy else showsPc
        if (!mismatch) {
            switchedTo = null
            return@LaunchedEffect
        }
        // Trigger clean source switch whenever target differs or drawsOnTop flips false -> true mid-playback (Bug A).
        if (flippedToTop || switchedTo != switchKey) {
            switchedTo = switchKey
            controller.setVideoMode(false)
            controller.setVideoMode(true)
        }
    }

    val video =
        session.find(shownId)
            ?: YtVideo(id = shownId, title = info?.title.orEmpty(), channelName = info?.channelName.orEmpty())

    val dismissAnim = remember { Animatable(0f) }
    val dismissScope = rememberCoroutineScope()
    val latestOnDismissProgress by rememberUpdatedState(onDismissProgress)
    var dismissing by remember { mutableStateOf(false) }
    var upDragY by remember { mutableFloatStateOf(0f) }
    val smoothUpY by animateFloatAsState(
        targetValue = upDragY,
        animationSpec = tween(durationMillis = if (upDragY != 0f) 0 else 160),
    )
    LaunchedEffect(fullscreen, shownId) {
        dismissing = false
        upDragY = 0f
        if (dismissAnim.value != 0f) {
            dismissAnim.snapTo(0f)
            latestOnDismissProgress(0f)
        }
    }
    DisposableEffect(Unit) {
        onDispose { latestOnDismissProgress(0f) }
    }

    val density = LocalDensity.current
    val screenW = containerWidth
    val screenH = containerHeight
    var measuredHeightPx by remember { mutableIntStateOf(0) }
    val heightPx = (if (measuredHeightPx > 0) measuredHeightPx.toFloat() else with(density) { screenH.toPx() }).coerceAtLeast(1f)
    val videoH = screenW * (9f / 16f)
    val miniThumbW = 96.dp
    val miniThumbH = 54.dp
    val bottomBarH = 48.dp
    val targetScale = (miniThumbW / screenW).coerceIn(0.20f, 0.38f)
    val targetY = (heightPx - with(density) { (bottomBarH + miniThumbH).toPx() }).coerceAtLeast(0f)
    val dragDistancePx = targetY.coerceAtLeast(with(density) { 260.dp.toPx() })
    val miniShape = remember { RoundedCornerShape(10.dp) }
    val fullShape = remember { RoundedCornerShape(16.dp) }
    // Attach offscreen graphicsLayers only while actively dragging so idle playback/scrolling has zero extra layer cost.
    val isDragging by remember { derivedStateOf { dismissAnim.value > 0.001f || upDragY != 0f } }
    val showMiniDock by remember(fullscreen) { derivedStateOf { !fullscreen && dismissAnim.value > 0.45f } }

    Box(Modifier.fillMaxSize().onSizeChanged { if (it.height > 0 && it.height != measuredHeightPx) measuredHeightPx = it.height }) {
        // Watch background fades out as the video shrinks toward the mini-player dock.
        Box(
            Modifier
                .fillMaxSize()
                .then(
                    if (isDragging) {
                        Modifier.graphicsLayer {
                            val p = dismissAnim.value
                            alpha = if (fullscreen) (1f - p * 0.45f).coerceIn(0.55f, 1f) else (1f - p * 1.15f).coerceIn(0f, 1f)
                        }
                    } else {
                        Modifier
                    },
                )
                .background(if (fullscreen) Color.Black else YtBlack),
        )

        if (showMiniDock) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier =
                    Modifier
                        .align(Alignment.BottomStart)
                        .padding(bottom = bottomBarH)
                        .fillMaxWidth()
                        .height(miniThumbH)
                        .graphicsLayer {
                            alpha = ((dismissAnim.value - 0.45f) / 0.45f).coerceIn(0f, 1f)
                        }
                        .background(YtCard),
            ) {
                Spacer(Modifier.width(miniThumbW))
                Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
                    Text(info?.title?.ifEmpty { null } ?: video.title, color = Color.White, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(info?.channelName?.ifEmpty { null } ?: video.channelName, color = YtGrey, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Icon(
                    if (isCurrent && state.isPlaying) MetrolistIcons.Filled.Pause else MetrolistIcons.Filled.PlayArrow,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.padding(horizontal = 12.dp).size(24.dp),
                )
                Icon(
                    MetrolistIcons.Outlined.Close,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.padding(end = 12.dp).size(24.dp),
                )
            }
        }

        if (!fullscreen) {
            val opened = comments
            Box(
                Modifier
                    .fillMaxSize()
                    .padding(top = videoH)
                    .then(
                        if (isDragging) {
                            Modifier.graphicsLayer {
                                val p = dismissAnim.value
                                alpha = (1f - p * 1.6f).coerceIn(0f, 1f)
                                translationY = p * heightPx * 0.25f
                            }
                        } else {
                            Modifier
                        },
                    ),
            ) {
                if (commentsOpen && opened != null) {
                    YtCommentList(
                        countText = info?.commentCountText.orEmpty(),
                        comments = opened,
                        onClose = { commentsOpen = false },
                        onMore = { token ->
                            val next = repository.comments(token)
                            comments = opened.copy(comments = opened.comments + next.comments, continuation = next.continuation)
                        },
                        onSort = { token ->
                            val sorted = repository.comments(token)
                            comments = opened.copy(comments = sorted.comments, continuation = sorted.continuation)
                        },
                        replies = { token -> repository.comments(token) },
                    )
                } else {
                    val tint = rememberArtworkSeedColor(wideThumbnailUrl(video.id, video.thumbnail))
                    val panel = ambient(tint, 0.24f)
                    val middle = ambient(tint, 0.15f)
                    val listState = rememberLazyListState()
                    LaunchedEffect(listState, moreToken, related.size) {
                        val last = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
                        val token = moreToken
                        if (token != null && related.isNotEmpty() && last >= listState.layoutInfo.totalItemsCount - 3) {
                            try {
                                val page = repository.moreRelated(token)
                                val known = related.mapTo(HashSet()) { it.id }
                                session.remember(page.videos)
                                related = related + page.videos.filter { it.id !in known && it.id != shownId }
                                moreToken = page.continuation.takeIf { it != token && page.videos.isNotEmpty() }
                            } catch (cancelled: CancellationException) {
                                throw cancelled
                            } catch (_: Throwable) {
                                moreToken = null
                            }
                        }
                    }
                    LazyColumn(state = listState, modifier = Modifier.fillMaxSize()) {
                        // YouTube's info block: rounded corners, a tint of the picture's colour fading to black
                        item(key = "info", contentType = "watch_info") {
                            Column(
                                Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(topStart = 12.dp, topEnd = 12.dp))
                                    .background(Brush.verticalGradient(listOf(panel, middle, YtBlack))),
                            ) {
                                val title = info?.title?.ifEmpty { null } ?: video.title
                                Box(Modifier.fillMaxWidth().clickable { expanded = true }.padding(start = 12.dp, top = 17.dp, end = 12.dp)) {
                                    Text(
                                        title,
                                        color = YtWhite,
                                        fontSize = 20.sp,
                                        lineHeight = 26.sp,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1,
                                        softWrap = false,
                                        overflow = TextOverflow.Clip,
                                        modifier = Modifier.fillMaxWidth(),
                                    )
                                    // one line that fades out, as on the phone
                                    Box(
                                        Modifier
                                            .align(Alignment.CenterEnd)
                                            .width(64.dp)
                                            .height(26.dp)
                                            .background(Brush.horizontalGradient(0f to Color.Transparent, 0.75f to panel, 1f to panel)),
                                    )
                                }
                                YtStatsLine(info, video, panel, onClick = { expanded = true })
                                YtChannelRow(
                                    info = info,
                                    video = video,
                                    session = session,
                                    repository = repository,
                                    loggedIn = loggedIn,
                                    controller = controller,
                                    onSignIn = onSignIn,
                                    onChannel = onChannel,
                                    saved = (info?.videoId ?: shownId) in savedIds,
                                    onSave = onSave,
                                    saver = saver,
                                    onSavedList = onSavedList,
                                    colour = colour,
                                    colourReady = colourStates != null,
                                    colourJob = colourJob,
                                    onColour = askForColour,
                                    onCancelColour = cancelColourJob,
                                    onStyle = { styleSheetOpen = true },
                                    myPicSpec = myPicSpec,
                                    onMyPic = if (colour.myPicClient != null) ({ myPicSheetOpen = true }) else null,
                                    onlineHeight = onlineHeight,
                                    onStreamOnline = if (saver?.find(shownId) != null) setStreamOnlineHeight else null,
                                    onMore = { videoMenu = true },
                                )
                                if (info?.commentsToken != null) {
                                    YtCommentsCard(info?.commentCountText.orEmpty(), comments) { if (comments != null) commentsOpen = true }
                                }
                                Spacer(Modifier.height(16.dp))
                            }
                        }
                        if (infoFailed) {
                            item(key = "failed", contentType = "error") {
                                Column(Modifier.padding(12.dp)) {
                                    Text("Could not load the rest of the page.", color = YtGrey)
                                    Spacer(Modifier.height(8.dp))
                                    Button(onClick = { attempt += 1 }) { Text("Try again") }
                                }
                            }
                        } else if (info == null) {
                            item(key = "wait", contentType = "loading") {
                                Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
                                    CircularProgressIndicator(color = YtRed)
                                }
                            }
                        }
                        items(related, key = { "related-" + it.id }, contentType = { "video_card" }) { next ->
                            YtVideoCard(
                                next,
                                onClick = {
                                    session.remember(listOf(next))
                                    onOpen(next)
                                },
                                onChannel = { onChannel(next.channelId.orEmpty(), next.channelName) },
                            )
                        }
                    }
                }
            }
        }

        val playerTransform =
            Modifier
                .zIndex(2f)
                .then(
                    if (isDragging) {
                        Modifier.graphicsLayer {
                            val p = dismissAnim.value
                            if (fullscreen) {
                                val s = 1f - 0.14f * p
                                transformOrigin = TransformOrigin(0.5f, 0.5f)
                                scaleX = s
                                scaleY = s
                                translationY = p * 120.dp.toPx()
                                shape = fullShape
                                clip = p > 0.03f
                            } else {
                                val s = 1f - (1f - targetScale) * p
                                transformOrigin = TransformOrigin(0f, 0f)
                                scaleX = s
                                scaleY = s
                                translationX = 0f
                                translationY = if (p > 0.001f) targetY * p else smoothUpY
                                shape = miniShape
                                clip = p > 0.03f
                            }
                        }
                    } else {
                        Modifier
                    },
                )

        YtPlayerBox(
            video = video,
            isCurrent = isCurrent,
            state = state,
            positions = positions,
            bufferedPositions = bufferedPositions,
            initialPositionMs = if (isCurrent) controller.state.value.positionMs else 0L,
            initialBufferedMs = if (isCurrent) controller.state.value.bufferedPositionMs else 0L,
            controller = controller,
            fullscreen = fullscreen,
            modifier = (if (fullscreen) Modifier.fillMaxSize() else Modifier.fillMaxWidth().aspectRatio(16f / 9f)).then(playerTransform),
            onBack = onBack, // the shell leaves full screen first, then the page
            onFullscreen = { onFullscreen(!fullscreen) },
            onPlayHere = { onOpen(video) },
            colour = colour,
            colourStates = colourStates,
            liveCues = if (liveAvailable) liveCues else null,
            looksMain = looksInfo?.main,
            myPicSpec = myPicSpec,
            myPicUrl = myPicSpec?.let { spec -> colour.myPicClient?.mediaUrl(spec) },
            onSettings = { videoMenu = true },
            isDragging = isDragging,
            dismissProgress = { dismissAnim.value },
            dragDistancePx = dragDistancePx,
            onDragDismiss = { p ->
                if (!dismissing) {
                    latestOnDismissProgress(p)
                    dismissScope.launch { dismissAnim.snapTo(p) }
                }
            },
            onDragDismissEnd = { shouldDismiss ->
                if (dismissing) return@YtPlayerBox
                if (shouldDismiss) {
                    dismissing = true
                    dismissScope.launch {
                        dismissAnim.animateTo(1f, tween(180)) {
                            latestOnDismissProgress(value)
                        }
                        latestOnDismissProgress(1f)
                        if (fullscreen) onFullscreen(false) else onBack()
                    }
                } else {
                    dismissScope.launch {
                        dismissAnim.animateTo(0f, tween(180)) {
                            latestOnDismissProgress(value)
                        }
                        latestOnDismissProgress(0f)
                    }
                }
            },
            onDragUp = { dy -> if (!dismissing) upDragY = dy },
            onDragUpEnd = { enter ->
                upDragY = 0f
                if (enter && !fullscreen && !dismissing) onFullscreen(true)
            },
        )
        if (timingBarOpen && colourStates != null && colour.drawsOnTop(shownId)) {
            YtTimingBar(
                delayMs = colour.delayMs,
                onEarlier = { colour.moveLater(-COLOUR_STEP_MS) },
                onReset = { colour.resetDelay() },
                onLater = { colour.moveLater(COLOUR_STEP_MS) },
                onClose = { timingBarOpen = false },
                modifier = Modifier.align(Alignment.BottomCenter).zIndex(4f).padding(12.dp),
            )
        }
        if (videoMenu) {
            YtWatchMenu(
                video = video.copy(channelId = info?.channelId ?: video.channelId, channelName = info?.channelName?.ifEmpty { null } ?: video.channelName),
                session = session,
                controller = controller,
                colour = colour,
                colourReady = colourStates != null,
                colourJob = colourJob,
                onColour = askForColour,
                onCancelColour = cancelColourJob,
                onStyle = { styleSheetOpen = true },
                onLooks = { looksSheetOpen = true },
                onTimingBar = { timingBarOpen = true },
                myPicSpec = myPicSpec,
                hasMyPic = colour.myPicClient != null,
                onMyPicToggle = {
                    val cur = myPicSpec ?: return@YtWatchMenu
                    val nextOn = !cur.enabled
                    myPicSpec = cur.copy(enabled = nextOn)
                    if (!cur.readonly) {
                        colourScope.launch {
                            colour.myPicClient?.updateSpec(cur.id, cur.where, cur.size, cur.startSeconds, cur.staySeconds, cur.loop, cur.sound, nextOn)
                        }
                    }
                },
                onMyPicEdit = { myPicSheetOpen = true },
                onMyPicRemove = {
                    val cur = myPicSpec ?: return@YtWatchMenu
                    if (!cur.readonly) {
                        colourScope.launch {
                            colour.myPicClient?.delete(cur.id)?.onSuccess { myPicSpec = null }
                        }
                    }
                },
                isSaved = saver?.find(shownId) != null,
                onlineHeight = onlineHeight,
                onOnlineQuality = { onlineQualitySheetOpen = true },
                onChannel = onChannel,
                onSpeed = { speedMenu = true },
                onDismiss = { videoMenu = false },
            )
        }
        if (speedMenu) YtSpeedSheet(controller) { speedMenu = false }
        if (styleSheetOpen) {
            YtStyleSheet(
                colour = colour,
                videoId = shownId,
                detectedLang = colour.detectedLang(shownId),
            ) { styleSheetOpen = false }
        }
        if (looksSheetOpen) {
            YtLooksSheet(
                currentLook = colour.language,
                looksInfo = looksInfo,
                onPick = {
                    colour.chooseLanguage(it)
                    looksSheetOpen = false
                },
                onDismiss = { looksSheetOpen = false },
            )
        }
        if (makeSubsSheetOpen) {
            YtMakeSubsSheet(
                job = colourJob,
                onStart = { lang, force ->
                    submitColourJob(lang, force)
                    makeSubsSheetOpen = false
                },
                onCancelJob = {
                    cancelColourJob()
                    makeSubsSheetOpen = false
                },
                onDismiss = { makeSubsSheetOpen = false },
            )
        }
        if (myPicSheetOpen) {
            val client = colour.myPicClient
            if (client != null) {
                YtMyPicSheet(
                    video = video,
                    client = client,
                    existing = myPicSpec,
                    thumbStore = colour.thumbStore,
                    currentPositionMs = controller::currentPositionMs,
                    onChanged = { myPicSpec = it },
                    onDismiss = { myPicSheetOpen = false },
                )
            } else {
                myPicSheetOpen = false
            }
        }
        if (onlineQualitySheetOpen) {
            YtOnlineQualitySheet(
                currentHeight = onlineHeight,
                onPick = { h ->
                    setStreamOnlineHeight(h)
                    onlineQualitySheetOpen = false
                },
                onDismiss = { onlineQualitySheetOpen = false },
            )
        }
        if (expanded) {
            YtDescriptionSheet(
                title = info?.title?.ifEmpty { null } ?: video.title,
                likes = info?.likeText.orEmpty(),
                views = info?.viewsFull?.removeSuffix(" views").orEmpty(),
                date = info?.dateFull?.ifEmpty { null } ?: info?.dateText.orEmpty(),
                description = info?.description.orEmpty(),
                onDismiss = { expanded = false },
            )
        }
    }
}

/** "@handle  19M likes  1.7B views  16y ago  ...more" on one line; the numbers give way, "more" never does. */
@Composable
private fun YtStatsLine(
    info: YtWatchInfo?,
    video: YtVideo,
    panel: Color,
    onClick: () -> Unit,
) {
    val who = info?.channelHandle?.ifEmpty { null } ?: info?.channelName?.ifEmpty { null } ?: video.channelName
    val likes = info?.likeText.orEmpty()
    val views = compactViews(info?.viewsText?.ifEmpty { null } ?: video.viewsText)
    val date = shortAge(info?.dateText?.ifEmpty { null } ?: video.ageText)
    val rest =
        listOf(
            if (views.isEmpty() || views.contains("view") || views.contains("watching")) views else "$views views",
            if (likes.isEmpty()) "" else "$likes likes",
            date,
        ).filter { it.isNotEmpty() }.joinToString("   ")
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick).padding(start = 12.dp, top = 6.dp, end = 12.dp),
    ) {
        Text(who, color = YtWhite, fontSize = 13.sp, maxLines = 1)
        if (info?.channelVerified == true) {
            Icon(MetrolistIcons.Filled.Verified, contentDescription = "Verified", tint = YtGrey, modifier = Modifier.padding(start = 3.dp).size(12.dp))
        }
        // what does not fit fades out before "more", as on the phone
        var cut by remember { mutableStateOf(false) }
        Box(Modifier.padding(start = 10.dp).weight(1f, fill = false)) {
            Text(
                rest,
                color = YtGrey,
                fontSize = 13.sp,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Clip,
                onTextLayout = { cut = it.hasVisualOverflow },
            )
            if (cut) Box(Modifier.align(Alignment.CenterEnd).width(28.dp).height(18.dp).background(Brush.horizontalGradient(listOf(Color.Transparent, panel))))
        }
        Text("more", color = YtWhite, fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1, modifier = Modifier.padding(start = 10.dp))
    }
}

/** "1,849,757,968 views" as the phone writes it: "1.8B views". Anything else stays. */
internal fun compactViews(text: String): String {
    val match = Regex("""^([\d][\d,. ]*) (views?|watching)$""").find(text.trim()) ?: return text
    val count = match.groupValues[1].filter { it.isDigit() }.toLongOrNull() ?: return text
    val (unit, letter) =
        when {
            count >= 1_000_000_000L -> 1_000_000_000L to "B"
            count >= 1_000_000L -> 1_000_000L to "M"
            count >= 1_000L -> 1_000L to "K"
            else -> return text
        }
    val tenths = count * 10 / unit
    val number = if (tenths >= 100 || tenths % 10 == 0L) "${tenths / 10}" else "${tenths / 10}.${tenths % 10}"
    return "$number$letter ${match.groupValues[2]}"
}

/** The video's main colour as the phone's glow: its hue, stronger, at the given brightness. */
internal fun ambient(
    seed: Color?,
    value: Float,
): Color {
    if (seed == null) return Color.hsv(224f, 0.3f, value * 0.75f)
    val red = seed.red
    val green = seed.green
    val blue = seed.blue
    val high = maxOf(red, green, blue)
    val span = high - minOf(red, green, blue)
    val hue =
        when {
            span == 0f -> 0f
            high == red -> 60f * ((green - blue) / span).mod(6f)
            high == green -> 60f * ((blue - red) / span + 2f)
            else -> 60f * ((red - green) / span + 4f)
        }
    val saturation = if (high == 0f) 0f else span / high
    val strong = if (saturation < 0.08f) saturation else (saturation * 1.6f).coerceIn(0.45f, 0.75f)
    return Color.hsv(hue.coerceIn(0f, 360f), strong, value)
}

/** "15 years ago" as YouTube's watch page writes it: "15y ago". Anything else stays as it is. */
internal fun shortAge(text: String): String {
    val match = Regex("""^(.*?)(\d+) (year|month|week|day|hour|minute|second)s? ago$""").find(text.trim()) ?: return text
    val unit =
        when (match.groupValues[3]) {
            "year" -> "y"
            "month" -> "mo"
            "week" -> "w"
            "day" -> "d"
            "hour" -> "h"
            "minute" -> "m"
            else -> "s"
        }
    return "${match.groupValues[1]}${match.groupValues[2]}$unit ago"
}

/** Round channel picture, white Subscribe pill, then like, dislike, share, audio only and the menu. */
@Composable
private fun YtChannelRow(
    info: YtWatchInfo?,
    video: YtVideo,
    session: YtSession,
    repository: YtRepository,
    loggedIn: Boolean,
    controller: PlaybackController,
    onSignIn: () -> Unit,
    onChannel: (String, String) -> Unit,
    saved: Boolean,
    onSave: (suspend (List<SongItem>) -> Int)?,
    saver: YtVideoSaver?,
    onSavedList: () -> Unit,
    colour: YtColour,
    colourReady: Boolean,
    colourJob: YtColourJob?,
    onColour: () -> Unit,
    onCancelColour: () -> Unit,
    onStyle: () -> Unit,
    myPicSpec: YtMyPicSpec?,
    onMyPic: (() -> Unit)?,
    onlineHeight: Int?,
    onStreamOnline: ((Int?) -> Unit)?,
    onMore: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val share = LocalYtShare.current
    val actions = LocalYtActions.current
    val videoId = info?.videoId ?: video.id
    val channelName = info?.channelName?.ifEmpty { null } ?: video.channelName
    val channelId = info?.channelId ?: video.channelId
    var subscribed by remember(channelId, info?.subscribed) { mutableStateOf(info?.subscribed == true) }
    var like by remember(videoId, info?.likeStatus) { mutableStateOf(info?.likeStatus.orEmpty()) }
    var saving by remember(videoId) { mutableStateOf(false) }

    /** Runs a change of the account (subscribe, like); shows it at once and puts it back if YouTube refuses. */
    fun change(
        apply: () -> Unit,
        undo: () -> Unit,
        send: suspend () -> Unit,
    ) {
        if (!loggedIn) {
            onSignIn()
            return
        }
        apply()
        scope.launch {
            try {
                send()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Throwable) {
                undo()
            }
        }
    }

    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().padding(start = 12.dp, top = 15.dp).height(40.dp),
    ) {
        YtAvatar(
            channelName,
            info?.channelAvatar ?: video.channelAvatar,
            Modifier.size(32.dp).clickable(enabled = !channelId.isNullOrEmpty()) { onChannel(channelId.orEmpty(), channelName) },
        )
        if (!channelId.isNullOrEmpty()) {
            Box(
                contentAlignment = Alignment.Center,
                modifier =
                    Modifier
                        .padding(start = 8.dp)
                        .height(32.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(if (subscribed) YtChip else YtWhite)
                        .clickable {
                            if (subscribed && loggedIn) {
                                actions.subscribed(channelId, channelName) { subscribed = false }
                            } else {
                                change({ subscribed = true }, { subscribed = false }) { repository.setSubscribed(channelId, true) }
                            }
                        }.padding(horizontal = 12.dp),
            ) {
                if (subscribed) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(YtIcons.Bell, contentDescription = "Subscribed", tint = Color.White, modifier = Modifier.size(18.dp))
                        Icon(YtIcons.Down, contentDescription = null, tint = Color.White, modifier = Modifier.padding(start = 6.dp).size(12.dp))
                    }
                } else {
                    Text("Subscribe", color = YtBlack, fontSize = 13.sp, fontWeight = FontWeight.Medium, maxLines = 1)
                }
            }
        }
        Spacer(Modifier.weight(1f))
        YtRound(if (like == "LIKE") YtIcons.LikeFilled else YtIcons.Like, "Like", on = false) {
            val before = like
            change({ like = if (before == "LIKE") "" else "LIKE" }, { like = before }) { repository.setLiked(videoId, before != "LIKE") }
        }
        // the dislike thumb is the like one turned upside down
        YtRound(if (like == "DISLIKE") YtIcons.LikeFilled else YtIcons.Like, "Dislike", flip = true) {
            val before = like
            change({ like = if (before == "DISLIKE") "" else "DISLIKE" }, { like = before }) { repository.setDisliked(videoId, before != "DISLIKE") }
        }
        YtRound(YtIcons.Share, "Share") { share(youtubeLink(videoId)) }
        val shown =
            video.copy(
                id = videoId,
                title = info?.title?.ifEmpty { null } ?: video.title,
                channelName = channelName,
                channelId = channelId,
            )
        // sound only, with the app's own downloader (also the Download box's last choice)
        val saveSound: (() -> Unit)? =
            onSave?.let { send ->
                {
                    if (!saved && !saving) {
                        saving = true
                        scope.launch { send(listOf(shown.toSongItem())) }
                    }
                }
            }
        if (saver != null) {
            // the whole video, as the S10's saver: the box with the qualities, then check badge
            val colourChoice: (@Composable () -> Unit)? =
                when {
                    colour.custom(videoId) != null -> null
                    colourReady -> {
                        {
                            val rs = colour.resolvedStyle(videoId)
                            val scopeTag = if (rs.scope != YtColourStyle.SCOPE_ALL) " [${rs.label()}]" else ""
                            Column {
                                BoxLink("Colour subtitles: ${colourWay(colour, videoId)} (change)") { colour.toggleModeForVideo(videoId) }
                                BoxLink("Subtitle language: ${colourLookLabel(colour.language)} (change)") { colour.nextLanguage() }
                                BoxLink("Subtitle style: ${rs.settings.summary()}$scopeTag", onStyle)
                            }
                        }
                    }
                    colour.source != null && colourJob?.running != true -> { { BoxLink("Make colour subtitles (the PC does it)", onColour) } }
                    colourJob?.running == true -> {
                        {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    "Making: ${colourJob.percent}%${formatEta(colourJob.etaSeconds)}",
                                    color = YtGrey,
                                    fontSize = 13.sp,
                                    modifier = Modifier.weight(1f),
                                )
                                BoxLink("Cancel", onCancelColour)
                            }
                        }
                    }
                    else -> null
                }
            val myPicChoice: (@Composable () -> Unit)? =
                onMyPic?.let { openMyPic ->
                    {
                        val lbl = if (myPicSpec == null) "Add my picture or video" else "My picture: ${if (myPicSpec.enabled) "on" else "off"} (edit)"
                        BoxLink(lbl, openMyPic)
                    }
                }
            YtDownloadButton(
                saver = saver,
                video = shown,
                onSound = saveSound,
                onSavedList = onSavedList,
                colourLine = colourChoice,
                myPicLine = myPicChoice,
                onlineHeight = onlineHeight,
                onStreamOnline = onStreamOnline,
            )
        } else if (saveSound != null) {
            YtRound(if (saved) MetrolistIcons.Filled.Check else YtIcons.Download, if (saved) "Saved" else "Save sound", on = saved) {
                saveSound()
            }
        }
        YtRound(YtIcons.MoreSideways, "More options", nudge = 3.dp, onClick = onMore)
        Spacer(Modifier.width(4.dp))
    }
    val colourLine =
        when {
            colourReady || colourJob == null -> null
            colourJob.running -> "Colour subtitles: the PC is making them (${colourJob.percent} %${formatEta(colourJob.etaSeconds)})"
            colourJob.state == "failed" ->
                if (colourJob.flagged || colourJob.reason.contains("PC's check", ignoreCase = true)) {
                    "Colour copy held (bad sync)"
                } else {
                    "Colour subtitles: ${colourJob.reason}"
                }
            else -> null
        }
    if (colourLine != null) {
        Text(colourLine, color = YtGrey, fontSize = 12.sp, modifier = Modifier.padding(start = 12.dp, top = 6.dp, end = 12.dp))
    }
    if (saving && !saved) {
        Text(
            "Saving the sound: Files > On My iPhone > JTube > Downloads",
            color = YtGrey,
            fontSize = 12.sp,
            modifier = Modifier.padding(start = 12.dp, top = 6.dp, end = 12.dp),
        )
    }
}

private fun formatEta(etaSeconds: Int?): String {
    if (etaSeconds == null || etaSeconds <= 0) return ""
    val mins = (etaSeconds + 30) / 60
    return if (mins >= 1) " · ~${mins} min left" else " · ${etaSeconds} s left"
}

private fun speedLabel(speed: Float): String = if (speed == speed.toInt().toFloat()) "${speed.toInt()}x" else "${speed}x"

internal fun isWatchLiveAvailable(
    styleUsesLive: Boolean,
    liveCues: YtColourStyle.CueList?,
    custom: String?,
): Boolean = styleUsesLive && liveCues != null && liveCues.size > 0 && custom == null

internal fun isWatchLiveActive(
    mode: String,
    styleUsesLive: Boolean,
    liveCues: YtColourStyle.CueList?,
    custom: String?,
): Boolean = mode != COLOUR_OFF && isWatchLiveAvailable(styleUsesLive, liveCues, custom)

internal fun shouldMountLiveOverlay(
    isCurrent: Boolean,
    liveCues: YtColourStyle.CueList?,
): Boolean = isCurrent && liveCues != null

internal fun shouldShowLiveOverlay(mode: String): Boolean = mode != COLOUR_OFF

internal fun watchWantedCopy(
    colour: YtColour,
    videoId: String,
    liveActive: Boolean,
    drawsOnTopNow: Boolean,
    colourStates: YtColourStates?,
    colourLoadedForLook: Boolean,
    showsPc: Boolean,
    showingUrl: String?,
): String? =
    when {
        colour.mode == COLOUR_OFF -> null
        liveActive || drawsOnTopNow -> null
        colour.mode == COLOUR_ON_TOP && colourStates?.custom == null -> null
        colourStates != null && colourLoadedForLook -> colour.copyFor(videoId)
        showsPc -> showingUrl
        else -> null
    }

internal fun colourWay(
    colour: YtColour,
    videoId: String? = null,
): String {
    val delay = if (colour.delayMs == 0) "" else ", ${if (colour.delayMs > 0) "+" else ""}${colour.delayMs} ms"
    if (colour.mode == COLOUR_OFF) return "off"
    if (videoId != null && colour.isLiveActive(videoId)) return "drawn on top (live text)$delay"
    if (videoId != null && colour.drawsOnTop(videoId)) return "drawn on top$delay"
    return when (colour.mode) {
        COLOUR_IN_VIDEO -> "in the video (our file)"
        COLOUR_ON_TOP -> "drawn on top$delay"
        else -> "off"
    }
}

@Composable
private fun YtRound(
    icon: ImageVector,
    label: String,
    flip: Boolean = false,
    on: Boolean = false,
    nudge: Dp = 0.dp,
    onClick: () -> Unit,
) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier.size(width = 41.dp, height = 40.dp).clip(CircleShape).background(if (on) YtChip else Color.Transparent).clickable(onClick = onClick),
    ) {
        Icon(icon, contentDescription = label, tint = YtWhite, modifier = Modifier.offset(x = nudge, y = (-1.5).dp).size(22.dp).graphicsLayer { rotationZ = if (flip) 180f else 0f })
    }
}

/** YouTube's compact comments card: count, the top comments (swipe between them), dots; a tap opens the list. */
@Composable
private fun YtCommentsCard(
    countText: String,
    comments: YtComments?,
    onClick: () -> Unit,
) {
    val top = comments?.comments.orEmpty().take(3)
    val pager = rememberPagerState { top.size.coerceAtLeast(1) }
    Column(
        Modifier
            .fillMaxWidth()
            .padding(start = 12.dp, top = 12.dp, end = 12.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(Color(0x1AFFFFFF))
            .clickable(onClick = onClick)
            .padding(top = 9.dp, bottom = 10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
            Text("Comments", color = YtWhite, fontSize = 15.sp, fontWeight = FontWeight.Medium)
            if (countText.isNotEmpty()) Text(countText, color = YtGrey, fontSize = 12.sp, modifier = Modifier.padding(start = 4.dp))
            Spacer(Modifier.weight(1f))
            if (top.size > 1) {
                for (page in top.indices) {
                    val here = page == pager.currentPage
                    Box(
                        Modifier
                            .padding(start = 4.dp)
                            .size(width = if (here) 12.dp else 5.5.dp, height = 5.5.dp)
                            .clip(RoundedCornerShape(3.dp))
                            .background(if (here) Color.White else Color(0x66FFFFFF)),
                    )
                }
            }
        }
        HorizontalPager(state = pager, modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) { page ->
            val comment = top.getOrNull(page)
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
                YtAvatar(comment?.author?.removePrefix("@").orEmpty(), comment?.avatar, Modifier.size(24.dp))
                Spacer(Modifier.width(9.dp))
                Text(
                    when {
                        comment != null -> comment.text.replace('\n', ' ')
                        comments == null -> "Loading…"
                        else -> "No comments"
                    },
                    color = if (comment != null) Color(0xFFE4E4E4) else YtGrey,
                    fontSize = 13.sp,
                    lineHeight = 19.sp,
                    minLines = 2,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

private fun commentStableKey(comment: YtComment): String =
    comment.key.ifEmpty { "${comment.author}|${comment.ageText}|${comment.text.hashCode()}" }

/** The comment list, in place of the page under the video (like YouTube's comment sheet). */
@Composable
private fun YtCommentList(
    countText: String,
    comments: YtComments,
    onClose: () -> Unit,
    onMore: suspend (String) -> Unit,
    onSort: suspend (String) -> Unit,
    replies: suspend (String) -> YtComments,
) {
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    var loading by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    var newest by remember { mutableStateOf(false) }
    // replies opened under a comment (by stable comment key, not list position)
    val opened = remember(newest) { mutableStateMapOf<String, YtComments>() }
    val retryLoadMore: () -> Unit = {
        val token = comments.continuation
        if (token != null && !loading) {
            failed = false
            loading = true
            scope.launch {
                try {
                    onMore(token)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Throwable) {
                    failed = true
                } finally {
                    loading = false
                }
            }
        } else {
            failed = false
        }
    }
    LaunchedEffect(listState, comments.comments.size) {
        val token = comments.continuation
        if (token != null && !loading && !failed) {
            val last = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            if (last >= comments.comments.size - 3) {
                loading = true
                try {
                    onMore(token)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Throwable) {
                    failed = true
                } finally {
                    loading = false
                }
            }
        }
    }

    fun sort(
        wantNewest: Boolean,
        token: String?,
    ) {
        if (token == null || wantNewest == newest) return
        scope.launch {
            try {
                onSort(token)
                newest = wantNewest
                failed = false
                listState.scrollToItem(0)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Throwable) {
                failed = true
            }
        }
    }

    fun openReplies(
        commentId: String,
        token: String,
    ) {
        scope.launch {
            try {
                val more = replies(token)
                val before = opened[commentId]?.comments.orEmpty()
                opened[commentId] = more.copy(comments = before + more.comments)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Throwable) {
                failed = true
            }
        }
    }
    Column(Modifier.fillMaxSize()) {
        Box(Modifier.align(Alignment.CenterHorizontally).padding(top = 8.dp).width(40.dp).height(4.dp).background(Color(0xFF3F3F3F), RoundedCornerShape(2.dp)))
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().height(52.dp).padding(start = 16.dp, end = 4.dp)) {
            Text("Comments", color = YtWhite, fontSize = 18.sp, fontWeight = FontWeight.Bold)
            if (countText.isNotEmpty()) Text(countText, color = YtGrey, fontSize = 14.sp, modifier = Modifier.padding(start = 8.dp))
            Spacer(Modifier.weight(1f))
            YtRound(MetrolistIcons.Outlined.Close, "Close comments", onClick = onClose)
        }
        if (comments.topToken != null || comments.newestToken != null) {
            Row(Modifier.padding(start = 16.dp, bottom = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                YtChipButton("Top", selected = !newest) { sort(false, comments.topToken) }
                YtChipButton("Newest", selected = newest) { sort(true, comments.newestToken) }
            }
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(YtDivider))
        LazyColumn(state = listState, modifier = Modifier.fillMaxSize()) {
            itemsIndexed(
                comments.comments,
                key = { index, comment -> "${commentStableKey(comment)}#$index" },
                contentType = { _, _ -> "comment" },
            ) { _, comment ->
                val cid = commentStableKey(comment)
                Column {
                    YtCommentRow(comment, 36.dp)
                    val answers = opened[cid]
                    val token = comment.replyToken
                    if (answers == null && comment.replyCount.isNotEmpty() && comment.replyCount != "0") {
                        Text(
                            if (comment.replyCount == "1") "1 reply" else "${comment.replyCount} replies",
                            color = YtBlue,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.padding(start = 64.dp).clickable(enabled = token != null) { openReplies(cid, token.orEmpty()) }.padding(vertical = 6.dp),
                        )
                    }
                    if (answers != null) {
                        Column(Modifier.padding(start = 48.dp)) {
                            answers.comments.forEach { YtCommentRow(it, 24.dp) }
                            val rest = answers.continuation
                            if (rest != null) {
                                Text(
                                    "Show more replies",
                                    color = YtBlue,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Medium,
                                    modifier = Modifier.padding(start = 16.dp).clickable { openReplies(cid, rest) }.padding(vertical = 6.dp),
                                )
                            }
                        }
                    }
                }
            }
            if (loading) {
                item(key = "loading", contentType = "loading") {
                    Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = YtRed) }
                }
            }
            if (failed) {
                item(key = "error", contentType = "error") {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth().padding(16.dp)) {
                        Text("Could not load comments.", color = YtGrey, fontSize = 13.sp)
                        Spacer(Modifier.height(8.dp))
                        Button(onClick = retryLoadMore) { Text("Try again") }
                    }
                }
            }
        }
    }
}

@Composable
private fun YtCommentRow(
    comment: YtComment,
    avatar: Dp,
) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 9.dp)) {
        YtAvatar(comment.author.removePrefix("@"), comment.avatar, Modifier.size(avatar))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text("${comment.author} • ${comment.ageText}", color = YtGrey, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(comment.text, color = YtWhite, fontSize = 14.sp, lineHeight = 19.sp, modifier = Modifier.padding(top = 3.dp))
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 6.dp)) {
                Icon(YtIcons.Like, contentDescription = "Likes", tint = Color.White, modifier = Modifier.size(16.dp))
                Text(comment.likesText, color = YtGrey, fontSize = 12.sp, modifier = Modifier.padding(start = 6.dp))
            }
        }
    }
}

/** The video's three dots (and the player's gear): a sheet like YouTube's. */
@Composable
private fun YtWatchMenu(
    video: YtVideo,
    session: YtSession,
    controller: PlaybackController,
    colour: YtColour,
    colourReady: Boolean,
    colourJob: YtColourJob?,
    onColour: () -> Unit,
    onCancelColour: () -> Unit,
    onStyle: () -> Unit,
    onLooks: () -> Unit,
    onTimingBar: () -> Unit,
    myPicSpec: YtMyPicSpec?,
    hasMyPic: Boolean,
    onMyPicToggle: () -> Unit,
    onMyPicEdit: () -> Unit,
    onMyPicRemove: () -> Unit,
    isSaved: Boolean,
    onlineHeight: Int?,
    onOnlineQuality: () -> Unit,
    onChannel: (String, String) -> Unit,
    onSpeed: () -> Unit,
    onDismiss: () -> Unit,
) {
    val actions = LocalYtActions.current
    val videoId = video.id
    YtSheet(onDismiss) {
        Column(Modifier.heightIn(max = 520.dp).verticalScroll(rememberScrollState())) {
            YtSheetRow(YtIcons.Bookmark, "Save to playlist") {
                onDismiss()
                actions.save(video)
            }
            val speed = controller.state.value.playbackSpeed
            YtSheetRow(YtIcons.Speed, "Playback speed", detail = if (speed == 1f) "Normal" else speedLabel(speed)) {
                onDismiss()
                onSpeed()
            }
            if (isSaved) {
                val qDetail = if (onlineHeight != null) "Online ${onlineHeight}p" else "Saved copy (offline)"
                YtSheetRow(YtIcons.Download, "Quality", detail = qDetail) {
                    onDismiss()
                    onOnlineQuality()
                }
            }
            val custom = colour.custom(videoId)
            if (colourReady && custom != null) {
                val what = if (custom == "image") "picture" else "video"
                YtSheetRow(YtIcons.Captions, "Your custom $what: ${if (colour.mode == COLOUR_OFF) "off" else "on"}") { colour.toggleCustom() }
                colour.drift?.let { YtSheetRow(null, "Picture to sound: $it", enabled = false) {} }
            } else if (colourReady) {
                val rs = colour.resolvedStyle(videoId)
                val styleDetail =
                    if (rs.scope != YtColourStyle.SCOPE_ALL) {
                        "${rs.settings.summary()} (${rs.label()})"
                    } else {
                        rs.settings.summary()
                    }
                YtSheetRow(YtIcons.Captions, "Colour subtitles: ${colourWay(colour, videoId)}") { colour.toggleModeForVideo(videoId) }
                YtSheetRow(YtIcons.Captions, "Subtitle style", detail = styleDetail) {
                    onDismiss()
                    onStyle()
                }
                YtSheetRow(YtIcons.Captions, "Subtitle language: ${colourLookLabel(colour.language)}") {
                    onDismiss()
                    onLooks()
                }
                if (colour.mode == COLOUR_IN_VIDEO && !colour.drawsOnTop(videoId)) {
                    colour.drift?.let { YtSheetRow(null, "Picture to sound: $it", enabled = false) {} }
                }
                if (colour.drawsOnTop(videoId)) {
                    colour.timing()?.let { YtSheetRow(null, "Box timing: $it", enabled = false) {} }
                    YtSheetRow(null, "Colour words later (+50 ms)") { colour.moveLater(COLOUR_STEP_MS) }
                    YtSheetRow(null, "Reset timing (0 ms)", enabled = colour.delayMs != 0) { colour.resetDelay() }
                    YtSheetRow(null, "Colour words earlier (-50 ms)") { colour.moveLater(-COLOUR_STEP_MS) }
                    YtSheetRow(YtIcons.Speed, "Live timing bar (no dim)") {
                        onDismiss()
                        onTimingBar()
                    }
                }
            } else if (colour.source != null) {
                if (colourJob?.running == true) {
                    YtSheetRow(
                        YtIcons.Captions,
                        "Cancel making subtitles",
                        detail = "${colourJob.percent}%${formatEta(colourJob.etaSeconds)}",
                    ) {
                        onDismiss()
                        onCancelColour()
                    }
                } else {
                    YtSheetRow(YtIcons.Captions, "Make colour subtitles") {
                        onDismiss()
                        onColour()
                    }
                }
            }
            if (hasMyPic) {
                if (myPicSpec == null) {
                    YtSheetRow(YtIcons.Plus, "Add my picture or video") {
                        onDismiss()
                        onMyPicEdit()
                    }
                } else {
                    YtSheetRow(
                        YtIcons.YourVideos,
                        "My picture: ${if (myPicSpec.enabled) "on" else "off"}",
                        detail = YtMyPicRules.placeLabel(myPicSpec.where),
                    ) { onMyPicToggle() }
                    YtSheetRow(YtIcons.Gear, "Edit my picture") {
                        onDismiss()
                        onMyPicEdit()
                    }
                    if (!myPicSpec.readonly) {
                        YtSheetRow(YtIcons.Remove, "Remove my picture") {
                            onDismiss()
                            onMyPicRemove()
                        }
                    }
                }
            }
            YtSheetRow(YtIcons.Music, if (session.audioOnly) "Show video" else "Audio only") {
                onDismiss()
                session.audioOnly = !session.audioOnly
            }
            val channelId = video.channelId
            if (!channelId.isNullOrEmpty()) {
                YtSheetRow(YtIcons.Account, "Go to channel") {
                    onDismiss()
                    onChannel(channelId, video.channelName)
                }
            }
        }
    }
}

/** Per-video looks.json picker sheet showing only available looks plus absent reasons. */
@Composable
private fun YtLooksSheet(
    currentLook: String,
    looksInfo: YtColourStyle.LooksInfo?,
    onPick: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val available = looksInfo?.looks ?: COLOUR_LOOKS
    val absent = looksInfo?.absent.orEmpty()
    YtSheet(onDismiss) {
        Text("Subtitle language", color = YtWhite, fontSize = 17.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(start = 16.dp, bottom = 6.dp))
        YtSheetRow(YtIcons.Captions, "Auto", detail = looksInfo?.let { "Video default: ${colourLookLabel(it.main)}" }.orEmpty(), checked = currentLook == COLOUR_LOOK_AUTO) {
            onPick(COLOUR_LOOK_AUTO)
        }
        for (look in COLOUR_LOOKS) {
            if (look == COLOUR_LOOK_AUTO) continue
            val isAvail = look in available
            if (isAvail) {
                YtSheetRow(YtIcons.Captions, colourLookLabel(look), checked = currentLook == look) { onPick(look) }
            } else {
                val why = absent[look] ?: "Not available for this video"
                YtSheetRow(null, colourLookLabel(look), detail = why, enabled = false) {}
            }
        }
    }
}

/** Make-subtitles sheet: speech language (auto|vi|zh), ETA readout, Cancel, and Force (>30 min). */
@Composable
private fun YtMakeSubsSheet(
    job: YtColourJob?,
    onStart: (String, Boolean) -> Unit,
    onCancelJob: () -> Unit,
    onDismiss: () -> Unit,
) {
    var lang by remember { mutableStateOf("auto") }
    val tooLong = job?.state == "failed" && (job.reason.contains("too long", ignoreCase = true) || job.reason.contains("limit", ignoreCase = true))
    YtSheet(onDismiss) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
            Text("Make colour subtitles", color = YtWhite, fontSize = 18.sp, fontWeight = FontWeight.Bold)
            if (job?.running == true) {
                Text(
                    "Making now: ${job.percent}%${formatEta(job.etaSeconds)}",
                    color = YtGrey,
                    fontSize = 13.sp,
                    modifier = Modifier.padding(top = 8.dp, bottom = 12.dp),
                )
                Button(
                    onClick = onCancelJob,
                    colors = ButtonDefaults.buttonColors(containerColor = YtChip, contentColor = YtRed),
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("Cancel job") }
            } else {
                if (job?.state == "failed" && job.reason.isNotEmpty()) {
                    Text(job.reason, color = YtRed, fontSize = 13.sp, modifier = Modifier.padding(top = 6.dp))
                }
                Text("Speech language", color = YtGrey, fontSize = 13.sp, modifier = Modifier.padding(top = 12.dp, bottom = 6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("auto" to "Auto", "vi" to "Vietnamese", "zh" to "Chinese").forEach { (code, lbl) ->
                        YtChipButton(lbl, selected = lang == code) { lang = code }
                    }
                }
                Spacer(Modifier.height(14.dp))
                Button(
                    onClick = { onStart(lang, false) },
                    colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = YtBlack),
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("Start") }
                if (tooLong) {
                    Spacer(Modifier.height(8.dp))
                    Button(
                        onClick = { onStart(lang, true) },
                        colors = ButtonDefaults.buttonColors(containerColor = YtChip, contentColor = YtBlue),
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text("Make anyway (>30 min)") }
                }
            }
            Spacer(Modifier.height(8.dp))
        }
    }
}

/** Non-dimming compact timing stepper floating over the watch page so Jason can sync while watching. */
@Composable
private fun YtTimingBar(
    delayMs: Int,
    onEarlier: () -> Unit,
    onReset: () -> Unit,
    onLater: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val label = if (delayMs > 0) "+${delayMs} ms" else "$delayMs ms"
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        modifier =
            modifier
                .clip(RoundedCornerShape(14.dp))
                .background(Color(0xDD1A1A1A))
                .padding(horizontal = 10.dp, vertical = 6.dp),
    ) {
        YtChipButton("-50 ms", onClick = onEarlier)
        YtChipButton("Reset ($label)", selected = delayMs == 0, onClick = onReset)
        YtChipButton("+50 ms", onClick = onLater)
        YtChipButton("Done", onClick = onClose)
    }
}

/** Online quality picker for saved videos (bypass ytSavedResource or go back to Saved copy). */
@Composable
private fun YtOnlineQualitySheet(
    currentHeight: Int?,
    onPick: (Int?) -> Unit,
    onDismiss: () -> Unit,
) {
    YtSheet(onDismiss) {
        Text("Video quality", color = YtWhite, fontSize = 17.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(start = 16.dp, bottom = 6.dp))
        YtSheetRow(YtIcons.Download, "Saved copy (offline)", checked = currentHeight == null) { onPick(null) }
        for (h in listOf(360, 480, 720, 1080)) {
            YtSheetRow(YtIcons.Speed, "Online ${h}p", checked = currentHeight == h) { onPick(h) }
        }
    }
}

@Composable
private fun YtSpeedSheet(
    controller: PlaybackController,
    onDismiss: () -> Unit,
) {
    val speed = controller.state.value.playbackSpeed
    YtSheet(onDismiss) {
        Text("Playback speed", color = YtWhite, fontSize = 16.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(start = 16.dp, bottom = 4.dp))
        for (option in SPEEDS) {
            YtSheetRow(null, if (option == 1f) "Normal" else speedLabel(option), checked = option == speed) {
                onDismiss()
                controller.setPlaybackSpeed(option)
            }
        }
    }
}

@Composable
private fun YtPlayerBox(
    video: YtVideo,
    isCurrent: Boolean,
    state: YtWatchPlayerState,
    positions: Flow<Long>,
    bufferedPositions: Flow<Long>,
    initialPositionMs: Long,
    initialBufferedMs: Long,
    controller: PlaybackController,
    fullscreen: Boolean,
    modifier: Modifier,
    onBack: () -> Unit,
    onFullscreen: () -> Unit,
    onPlayHere: () -> Unit,
    colour: YtColour,
    colourStates: YtColourStates?,
    liveCues: YtColourStyle.CueList? = null,
    looksMain: String? = null,
    myPicSpec: YtMyPicSpec? = null,
    myPicUrl: String? = null,
    onSettings: () -> Unit,
    isDragging: Boolean = false,
    dismissProgress: () -> Float = { 0f },
    dragDistancePx: Float = 800f,
    onDragDismiss: (Float) -> Unit = {},
    onDragDismissEnd: (Boolean) -> Unit = {},
    onDragUp: (Float) -> Unit = {},
    onDragUpEnd: (Boolean) -> Unit = {},
) {
    var controls by remember { mutableStateOf(true) }
    var boosted by remember { mutableStateOf(false) }
    var speedBeforeHold by remember { mutableStateOf(1f) }
    DisposableEffect(Unit) {
        onDispose {
            if (boosted) {
                boosted = false
                controller.setPlaybackSpeed(speedBeforeHold)
            }
        }
    }
    var drag by remember { mutableStateOf<Float?>(null) }
    var pendingSeekMs by remember(video.id) { mutableStateOf<Long?>(null) }
    var pendingSeekSeq by remember(video.id) { mutableIntStateOf(0) }
    var seekFlashSide by remember { mutableIntStateOf(0) } // -1 left, +1 right, 0 none
    var seekFlashSec by remember { mutableIntStateOf(0) }
    var seekFlashSeq by remember { mutableIntStateOf(0) }
    var lastTapTime by remember { mutableLongStateOf(0L) }
    var lastTapSide by remember { mutableIntStateOf(0) }
    var controlsBeforeFirstTap by remember { mutableStateOf(false) }
    val haptic = LocalHapticFeedback.current
    val duration = if (isCurrent) state.durationMs else 0L
    // Once audio is playing, keep controls responsive and never block the centre with a spinner for background video resolve.
    val busy = isCurrent && (state.isLoading || (state.isVideoResolving && !state.isPlaying && !state.isVideoModeActive))
    val videoResolvingInBackground = isCurrent && state.isVideoResolving && state.isPlaying && !state.isVideoModeActive && !state.isLoading
    val controlsAlpha by animateFloatAsState(
        targetValue = if (controls || busy) 1f else 0f,
        animationSpec = tween(durationMillis = if (controls || busy) 0 else 140),
    )
    val latest by rememberUpdatedState(state)
    val current by rememberUpdatedState(isCurrent)
    val latestDuration by rememberUpdatedState(duration)
    val latestDragDistance by rememberUpdatedState(dragDistancePx)

    LaunchedEffect(controls, state.isPlaying, drag) {
        if (controls && state.isPlaying && isCurrent && drag == null) {
            delay(3000)
            controls = false
        }
    }
    LaunchedEffect(seekFlashSeq) {
        if (seekFlashSeq > 0) {
            delay(650)
            seekFlashSide = 0
            seekFlashSec = 0
        }
    }
    LaunchedEffect(video.id, pendingSeekSeq) {
        if (pendingSeekSeq > 0) {
            val target = pendingSeekMs ?: return@LaunchedEffect
            delay(SEEK_COALESCE_MS)
            if (pendingSeekMs == target) {
                pendingSeekMs = null
                controller.seekTo(target)
            }
        }
    }
    val dragDismiss =
        Modifier.pointerInput(fullscreen) {
            var total = 0f
            var lastY = 0f
            var lastTime = 0L
            var velocityY = 0f
            var hapticFired = false
            detectVerticalDragGestures(
                onDragStart = {
                    total = 0f
                    lastY = 0f
                    lastTime = 0L
                    velocityY = 0f
                    hapticFired = false
                },
                onDragCancel = {
                    onDragUp(0f)
                    onDragDismissEnd(false)
                },
                onDragEnd = {
                    val thresholdDown = 80.dp.toPx()
                    val thresholdUp = -70.dp.toPx()
                    val isFlickDown = velocityY > 0.45f && total > 32.dp.toPx()
                    val dist = latestDragDistance.coerceAtLeast(1f)
                    if (total > thresholdDown || isFlickDown || (!fullscreen && total / dist > 0.22f)) {
                        onDragUp(0f)
                        onDragDismissEnd(true)
                    } else if (!fullscreen && total < thresholdUp) {
                        onDragDismissEnd(false)
                        onDragUp(0f)
                        onDragUpEnd(true)
                    } else {
                        onDragUp(0f)
                        onDragDismissEnd(false)
                    }
                },
            ) { change, dragAmount ->
                total += dragAmount
                val now = change.uptimeMillis
                if (lastTime > 0L && now > lastTime) {
                    velocityY = (total - lastY) / (now - lastTime).toFloat()
                }
                lastY = total
                lastTime = now
                val dist = latestDragDistance.coerceAtLeast(1f)
                if (total >= 0f) {
                    onDragUp(0f)
                    onDragDismiss((total / dist).coerceIn(0f, 1f))
                } else if (!fullscreen) {
                    onDragDismiss(0f)
                    onDragUp(total.coerceIn(-96.dp.toPx(), 0f))
                } else {
                    onDragDismiss(0f)
                }
                if (!hapticFired && (total > 80.dp.toPx() || (!fullscreen && total < -70.dp.toPx()))) {
                    hapticFired = true
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                }
                change.consume()
            }
        }
    Box(modifier.then(dragDismiss).background(Color.Black)) {
        if (isCurrent && state.isVideoModeActive) {
            MobileMusicVideoSurface(Modifier.fillMaxSize(), 0.dp, false, false, null)
        } else {
            val context = LocalPlatformContext.current
            val thumbVer = YtThumbOverride.version
            val hasThumbSwap = remember(video.id, thumbVer) { YtThumbOverride.hasOverride(video.id) }
            val thumbnailCandidates =
                remember(video.id, video.thumbnail, thumbVer) {
                    buildList {
                        val swapped = YtThumbOverride.resolve(video.id, "")
                        if (swapped.isNotEmpty()) add(swapped)
                        add(preferHighResWideThumbnail(video.id, video.thumbnail))
                        val mq = "https://i.ytimg.com/vi/${video.id}/mqdefault.jpg"
                        if (mq !in this) add(mq)
                        val original = video.thumbnail
                        if (!original.isNullOrBlank() && original !in this) add(original)
                    }
                }
            var fallbackStep by remember(video.id, video.thumbnail, thumbVer) { mutableIntStateOf(0) }
            val url = thumbnailCandidates[fallbackStep.coerceIn(0, thumbnailCandidates.lastIndex)]
            val req =
                remember(context, url, hasThumbSwap) {
                    ImageRequest
                        .Builder(context)
                        .data(url)
                        .size(960, 540)
                        .memoryCacheKeyExtra("yt_player", "960x540")
                        .apply { if (hasThumbSwap) diskCachePolicy(coil3.request.CachePolicy.DISABLED) }
                        .build()
                }
            AsyncImage(
                model = req,
                contentDescription = null,
                contentScale = ContentScale.Fit,
                onError = { if (fallbackStep < thumbnailCandidates.lastIndex) fallbackStep += 1 },
                modifier = Modifier.fillMaxSize(),
            )
        }
        // MyPic overlay rendered UNDER subtitles inside YtPlayerBox (client-side, zero PC re-encode).
        if (isCurrent && myPicSpec != null && myPicUrl != null) {
            val myPicPos = positions.collectAsState(initial = initialPositionMs).value
            YtMyPicOverlay(
                spec = myPicSpec,
                mediaUrl = myPicUrl,
                isPlaying = state.isPlaying,
                positionMs = myPicPos,
                modifier = Modifier.fillMaxSize(),
            )
        }
        if (shouldMountLiveOverlay(isCurrent, liveCues)) {
            liveCues?.let { mountedCues ->
                val liveVisible = shouldShowLiveOverlay(colour.mode)
                val pausedAt = if (liveVisible && !state.isPlaying) positions.collectAsState(initial = initialPositionMs).value else 0L
                YtLiveSubsOverlay(
                    cues = mountedCues,
                    videoWidth = colourStates?.width ?: 1280,
                    videoHeight = colourStates?.height ?: 720,
                    mainLook = looksMain ?: COLOUR_LOOK_EN,
                    prefLook = colour.language,
                    style = colour.resolvedStyle(video.id).settings,
                    fontStore = colour.fontStore,
                    delayMs = colour.delayMs,
                    isPlaying = state.isPlaying,
                    pausedAtMs = pausedAt,
                    positionMs = controller::currentPositionMs,
                    visible = liveVisible,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        } else if (isCurrent && colourStates != null && colour.drawsOnTop(video.id)) {
            YtColourOverlayHost(
                colour = colour,
                videoId = video.id,
                states = colourStates,
                isPlaying = state.isPlaying,
                speed = state.playbackSpeed,
                positions = positions,
                initialPositionMs = initialPositionMs,
                positionMs = controller::currentPositionMs,
                modifier = Modifier.fillMaxSize(),
            )
        }
        Box(
            Modifier.fillMaxSize().pointerInput(video.id) {
                val touchSlop = viewConfiguration.touchSlop
                val longPressMs = viewConfiguration.longPressTimeoutMillis
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = true)
                    val downPos = down.position
                    var moved = false
                    var released = false
                    var releaseTime = 0L
                    var pointerUpConsumed = false
                    val upOrSlop =
                        withTimeoutOrNull(longPressMs) {
                            while (true) {
                                val event = awaitPointerEvent()
                                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                if (!change.pressed) {
                                    released = true
                                    releaseTime = change.uptimeMillis
                                    pointerUpConsumed = change.isConsumed
                                    break
                                }
                                if (change.isConsumed || (change.position - downPos).getDistance() > touchSlop) {
                                    moved = true
                                    break
                                }
                            }
                        }
                    if (upOrSlop == null && !moved && !released) {
                        if (current && latest.isPlaying && !boosted) {
                            boosted = true
                            speedBeforeHold = latest.playbackSpeed
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            controller.setPlaybackSpeed(HOLD_SPEED)
                        }
                        try {
                            waitForUpOrCancellation()
                        } finally {
                            if (boosted) {
                                boosted = false
                                controller.setPlaybackSpeed(speedBeforeHold)
                            }
                        }
                    } else if (released && !moved && !pointerUpConsumed) {
                        val side = if (downPos.x < size.width / 2f) -1 else 1
                        val elapsed = releaseTime - lastTapTime
                        val continuingFlash = seekFlashSide == side && elapsed in 0L..CONTINUE_SEEK_WINDOW_MS
                        val isDoubleTap = current && lastTapSide == side && (elapsed in 0L..DOUBLE_TAP_WINDOW_MS || continuingFlash)
                        if (isDoubleTap) {
                            if (!continuingFlash) {
                                controls = controlsBeforeFirstTap
                            }
                            val base = pendingSeekMs ?: controller.currentPositionMs()
                            val maxMs = latestDuration.takeIf { it > 0L } ?: Long.MAX_VALUE
                            pendingSeekMs = (base + side * SEEK_STEP_MS).coerceIn(0L, maxMs)
                            pendingSeekSeq += 1
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            val sameSide = seekFlashSide == side
                            seekFlashSide = side
                            seekFlashSec = if (sameSide) seekFlashSec + 10 else 10
                            seekFlashSeq += 1
                        } else {
                            controlsBeforeFirstTap = controls
                            controls = !controls
                        }
                        lastTapTime = releaseTime
                        lastTapSide = side
                    }
                }
            },
        )
        if (seekFlashSide != 0) {
            val isRight = seekFlashSide > 0
            Box(
                contentAlignment = Alignment.Center,
                modifier =
                    Modifier
                        .fillMaxHeight()
                        .fillMaxWidth(0.45f)
                        .align(if (isRight) Alignment.CenterEnd else Alignment.CenterStart)
                        .background(
                            Color(0x38FFFFFF),
                            if (isRight) RoundedCornerShape(topStart = 999.dp, bottomStart = 999.dp) else RoundedCornerShape(topEnd = 999.dp, bottomEnd = 999.dp),
                        ),
            ) {
                Text(
                    if (isRight) "+${seekFlashSec}s \u25B6\u25B6" else "\u25C0\u25C0 -${seekFlashSec}s",
                    color = Color.White,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
        }
        val overlayFade = if (isDragging) Modifier.graphicsLayer { alpha = (1f - dismissProgress() * 4f).coerceIn(0f, 1f) } else Modifier
        if (controlsAlpha > 0.01f) {
            Box(
                Modifier
                    .fillMaxSize()
                    .graphicsLayer { alpha = controlsAlpha * if (isDragging) (1f - dismissProgress() * 4f).coerceIn(0f, 1f) else 1f }
                    .background(Color(0x55000000)),
            )
        }
        if (boosted) {
            Text(
                "2x ▶▶",
                color = Color.White,
                fontSize = 13.sp,
                modifier =
                    Modifier
                        .align(Alignment.TopCenter)
                        .padding(8.dp)
                        .background(Color(0x99000000), RoundedCornerShape(14.dp))
                        .padding(horizontal = 12.dp, vertical = 4.dp),
            )
        }
        if (busy) CircularProgressIndicator(color = Color.White, modifier = Modifier.align(Alignment.Center).then(overlayFade))
        if (videoResolvingInBackground && !boosted) {
            CircularProgressIndicator(
                color = Color.White.copy(alpha = 0.7f),
                strokeWidth = 2.dp,
                modifier =
                    Modifier
                        .align(Alignment.TopCenter)
                        .padding(top = 12.dp)
                        .size(16.dp)
                        .semantics { contentDescription = "Loading video" }
                        .then(overlayFade),
            )
        }
        if (controlsAlpha > 0.01f) {
            val controlsLayer =
                if (controlsAlpha < 0.99f || isDragging) {
                    Modifier.graphicsLayer { alpha = controlsAlpha * if (isDragging) (1f - dismissProgress() * 4f).coerceIn(0f, 1f) else 1f }
                } else {
                    Modifier
                }
            Box(Modifier.fillMaxSize().then(controlsLayer)) {
                YtPlayerButton(MetrolistIcons.Outlined.KeyboardArrowDown, "Back", 28.dp, Modifier.align(Alignment.TopStart).size(48.dp), onClick = onBack)
                Row(Modifier.align(Alignment.TopEnd).padding(end = 4.dp)) {
                    if (liveCues != null || colourStates != null) {
                        val off = colour.mode == COLOUR_OFF
                        YtPlayerButton(
                            YtIcons.Captions,
                            if (off) "Colour subtitles on" else "Colour subtitles off",
                            24.dp,
                            Modifier.size(48.dp).graphicsLayer { alpha = if (off) 0.5f else 1f },
                            onClick = { colour.toggleCustom() },
                        )
                    }
                    YtPlayerButton(YtIcons.Gear, "Player settings", 22.dp, Modifier.size(48.dp), onClick = onSettings)
                }
                if (!busy) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.align(Alignment.Center)) {
                        YtPlayerButton(
                            MetrolistIcons.Filled.SkipNext,
                            "Previous",
                            22.dp,
                            Modifier.size(40.dp),
                            disc = true,
                            mirrored = true,
                            onClick = { if (current) controller.skipToPrevious() },
                        )
                        Spacer(Modifier.width(36.dp))
                        YtPlayerButton(
                            if (isCurrent && state.isPlaying) MetrolistIcons.Filled.Pause else MetrolistIcons.Filled.PlayArrow,
                            if (isCurrent && state.isPlaying) "Pause" else "Play",
                            34.dp,
                            Modifier.size(56.dp),
                            disc = true,
                            onClick = { if (current) controller.togglePlayPause() else onPlayHere() },
                        )
                        Spacer(Modifier.width(36.dp))
                        YtPlayerButton(
                            MetrolistIcons.Filled.SkipNext,
                            "Next",
                            22.dp,
                            Modifier.size(40.dp),
                            disc = true,
                            onClick = { if (current) controller.skipToNext() },
                        )
                    }
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    // clear of the seek line's touch area inside YtPlayerBox so the full screen button is never a jump
                    modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(start = 12.dp, bottom = if (fullscreen) 30.dp else 22.dp),
                ) {
                    if (duration > 0L) {
                        YtClockText(positions, initialPositionMs, drag, pendingSeekMs, duration)
                    }
                    Spacer(Modifier.weight(1f))
                    YtPlayerButton(
                        if (fullscreen) MetrolistIcons.Outlined.FullscreenExit else MetrolistIcons.Outlined.Fullscreen,
                        "Full screen",
                        24.dp,
                        Modifier.size(44.dp),
                        onClick = onFullscreen,
                    )
                }
            }
        }
        // YouTube's progress line kept 100% inside YtPlayerBox bounds (no clipped negative/outward offset).
        if (duration > 0L && !video.isLive) {
            YtSeekBarHost(
                positions = positions,
                bufferedPositions = bufferedPositions,
                initialPositionMs = initialPositionMs,
                initialBufferedMs = initialBufferedMs,
                duration = duration,
                drag = drag,
                pendingSeekMs = pendingSeekMs,
                handle = controls,
                centeredLine = fullscreen,
                onDrag = { drag = it },
                onSeek = {
                    pendingSeekMs = null
                    controller.seekTo((it * duration).toLong())
                },
                // while the buttons are hidden a tap on the line only brings them back, it does not jump
                onReveal = { controls = true },
                modifier =
                    Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .then(if (fullscreen) Modifier.padding(horizontal = 12.dp, vertical = 4.dp) else Modifier)
                        .then(overlayFade),
            )
        }
    }
}

@Composable
private fun YtColourOverlayHost(
    colour: YtColour,
    videoId: String,
    states: YtColourStates,
    isPlaying: Boolean,
    speed: Float,
    positions: Flow<Long>,
    initialPositionMs: Long,
    positionMs: () -> Long,
    modifier: Modifier,
) {
    // Only subscribe to the video clock while paused so seeks update the subtitle frame without recomposing while playing.
    val pausedAtMs = if (isPlaying) 0L else positions.collectAsState(initial = initialPositionMs).value
    YtColourOverlay(
        colour = colour,
        videoId = videoId,
        states = states,
        isPlaying = isPlaying,
        speed = speed,
        pausedAtMs = pausedAtMs,
        positionMs = positionMs,
        modifier = modifier,
    )
}

@Composable
private fun YtClockText(
    positions: Flow<Long>,
    initialPositionMs: Long,
    drag: Float?,
    pendingSeekMs: Long?,
    duration: Long,
) {
    val shown =
        when {
            drag != null -> (drag * duration).toLong()
            pendingSeekMs != null -> pendingSeekMs
            else -> positions.collectAsState(initial = initialPositionMs).value
        }
    Text("${clock(shown)} / ${clock(duration)}", color = Color.White, fontSize = 13.sp)
}

@Composable
private fun YtSeekBarHost(
    positions: Flow<Long>,
    bufferedPositions: Flow<Long>,
    initialPositionMs: Long,
    initialBufferedMs: Long,
    duration: Long,
    drag: Float?,
    pendingSeekMs: Long?,
    handle: Boolean,
    centeredLine: Boolean,
    onDrag: (Float?) -> Unit,
    onSeek: (Float) -> Unit,
    onReveal: () -> Unit,
    modifier: Modifier,
) {
    val posMs = pendingSeekMs ?: positions.collectAsState(initial = initialPositionMs).value
    val bufferedMs = bufferedPositions.collectAsState(initial = initialBufferedMs).value
    val progress = drag ?: (posMs.toFloat() / duration).coerceIn(0f, 1f)
    val buffered = (bufferedMs.toFloat() / duration).coerceIn(progress, 1f)
    BoxWithConstraints(modifier) {
        val barWidthPx = with(LocalDensity.current) { maxWidth.toPx() }.coerceAtLeast(1f)
        if (drag != null && duration > 0L) {
            val pillWidthPx = with(LocalDensity.current) { 64.dp.toPx() }
            val tipX = (drag * barWidthPx - pillWidthPx / 2f).coerceIn(4f, (barWidthPx - pillWidthPx - 4f).coerceAtLeast(4f))
            Text(
                clock((drag * duration).toLong()),
                color = Color.White,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                modifier =
                    Modifier
                        .align(Alignment.TopStart)
                        .offset { IntOffset(tipX.roundToInt(), (-30).dp.roundToPx()) }
                        .background(Color(0xCC000000), RoundedCornerShape(10.dp))
                        .padding(horizontal = 8.dp, vertical = 3.dp),
            )
        }
        YtSeekBar(
            progress = progress,
            buffered = buffered,
            handle = handle,
            dragging = drag != null,
            centeredLine = centeredLine,
            onDrag = onDrag,
            onSeek = onSeek,
            onReveal = onReveal,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun YtSeekBar(
    progress: Float,
    buffered: Float,
    handle: Boolean,
    dragging: Boolean,
    centeredLine: Boolean,
    onDrag: (Float?) -> Unit,
    onSeek: (Float) -> Unit,
    onReveal: () -> Unit,
    modifier: Modifier,
) {
    val drag by rememberUpdatedState(onDrag)
    val seek by rememberUpdatedState(onSeek)
    val reveal by rememberUpdatedState(onReveal)
    val visible by rememberUpdatedState(handle)
    Canvas(
        modifier
            .height(24.dp)
            .pointerInput(Unit) { detectTapGestures { if (visible) seek((it.x / size.width).coerceIn(0f, 1f)) else reveal() } }
            .pointerInput(Unit) {
                var at = 0f
                detectHorizontalDragGestures(
                    onDragStart = {
                        at = (it.x / size.width).coerceIn(0f, 1f)
                        drag(at)
                    },
                    onDragEnd = {
                        seek(at)
                        drag(null)
                    },
                    onDragCancel = { drag(null) },
                ) { change, _ ->
                    at = (change.position.x / size.width).coerceIn(0f, 1f)
                    drag(at)
                    change.consume()
                }
            },
    ) {
        val y = if (centeredLine) size.height / 2f else size.height - 6.dp.toPx()
        val thickness = (if (handle || dragging) 3.dp else 2.dp).toPx()
        drawLine(Color(0x55FFFFFF), Offset(0f, y), Offset(size.width, y), thickness)
        if (buffered > progress) {
            drawLine(Color(0x88FFFFFF), Offset(size.width * progress, y), Offset(size.width * buffered, y), thickness)
        }
        drawLine(YtRed, Offset(0f, y), Offset(size.width * progress, y), thickness)
        if (handle || dragging) {
            drawCircle(YtRed, (if (dragging) 8.dp else 6.dp).toPx(), Offset(size.width * progress, y))
        }
    }
}

@Composable
private fun YtPlayerButton(
    icon: ImageVector,
    label: String,
    iconSize: Dp,
    modifier: Modifier,
    disc: Boolean = false,
    mirrored: Boolean = false,
    onClick: () -> Unit,
) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier.clip(CircleShape).background(if (disc) Color(0x88000000) else Color.Transparent).clickable(onClick = onClick),
    ) {
        Icon(icon, contentDescription = label, tint = Color.White, modifier = Modifier.size(iconSize).graphicsLayer { scaleX = if (mirrored) -1f else 1f })
    }
}

private fun clock(ms: Long): String {
    val total = (ms / 1000).coerceAtLeast(0)
    val hours = total / 3600
    val minutes = (total % 3600) / 60
    val seconds = total % 60
    val tail = seconds.toString().padStart(2, '0')
    return if (hours > 0) "$hours:${minutes.toString().padStart(2, '0')}:$tail" else "$minutes:$tail"
}
