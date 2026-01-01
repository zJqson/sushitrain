package com.metrolist.shared.ytsite

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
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
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import coil3.compose.AsyncImage
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.ui.icons.MetrolistIcons
import com.metrolist.shared.ui.theme.rememberArtworkSeedColor
import com.metrolist.shared.ui.mobile.MobileMusicVideoSurface
import com.metrolist.shared.ui.playback.LocalPlaybackController
import com.metrolist.shared.ui.playback.PlaybackController
import com.metrolist.shared.ui.playback.PlaybackUiState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

private const val SEEK_STEP_MS = 10_000L
private const val HOLD_SPEED = 2f
private val SPEEDS = listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 1.75f, 2f)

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
) {
    val controller = LocalPlaybackController.current
    val state by controller.presentationState.collectAsState(initial = controller.state.value)
    val positions = remember(controller) { controller.positionFlow ?: controller.state.map { it.positionMs }.distinctUntilChanged() }
    val position by positions.collectAsState(initial = controller.state.value.positionMs)

    var shownId by rememberSaveable(videoId) { mutableStateOf(videoId) }
    var info by remember(shownId) { mutableStateOf<YtWatchInfo?>(null) }
    var infoFailed by remember(shownId) { mutableStateOf(false) }
    var attempt by remember { mutableStateOf(0) }
    var expanded by remember(shownId) { mutableStateOf(false) }
    var comments by remember(shownId) { mutableStateOf<YtComments?>(null) }
    var commentsOpen by remember(shownId) { mutableStateOf(false) }
    var related by remember(shownId) { mutableStateOf<List<YtVideo>>(emptyList()) }
    var moreToken by remember(shownId) { mutableStateOf<String?>(null) }
    val currentId = state.currentSong?.id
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
        // a fresh play has only this video queued; later, top the queue up when it is about to run out
        if (next.isNotEmpty() && (state.queue.size <= 1 || state.currentQueueIndex >= state.queue.lastIndex - 1)) {
            val queued = state.queue.mapTo(HashSet()) { it.id }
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
    var colourJob by remember(shownId) { mutableStateOf<YtColourJob?>(null) }
    var colourAsked by remember(shownId) { mutableStateOf(0) }
    val colourScope = rememberCoroutineScope()
    LaunchedEffect(shownId, colourAsked) {
        val source = colour.source ?: return@LaunchedEffect
        try {
            while (true) {
                colourStates = colour.states(shownId)
                if (colourStates != null) {
                    colourJob = null
                    break
                }
                val job = source.job(shownId)
                colourJob = job
                if (!job.running) break
                delay(30_000)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            // the PC is not reachable: the video plays without them
        }
    }
    val askForColour: () -> Unit = {
        val asked = shownId
        val title = info?.title?.ifEmpty { null } ?: session.find(asked)?.title.orEmpty()
        colourScope.launch {
            colourJob =
                try {
                    colour.source?.request(asked, title)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Throwable) {
                    YtColourJob("failed", reason = "the PC cannot be reached")
                }
            if (colourJob?.running == true) colourAsked += 1
        }
    }

    // "In the video": once the PC has this video, the player takes its burned copy (and gives it back when switched off).
    val wantedCopy = if (colourStates != null) colour.copyFor(shownId) else null
    val showingUrl = state.videoPlaybackResource?.videoUrl
    var switchedTo by remember(shownId) { mutableStateOf<String?>(null) }
    LaunchedEffect(wantedCopy, isCurrent, state.isVideoModeActive) {
        if (!isCurrent || !state.isVideoModeActive || session.audioOnly) return@LaunchedEffect
        val showsPc = showingUrl != null && colour.source?.isOwn(showingUrl) == true
        val mismatch = if (wantedCopy != null) showingUrl != wantedCopy else showsPc
        // once per choice, so a player that cannot take the copy is not restarted over and over
        if (mismatch && switchedTo != (wantedCopy ?: "youtube")) {
            switchedTo = wantedCopy ?: "youtube"
            controller.setVideoMode(false)
            controller.setVideoMode(true)
        }
    }

    val video =
        session.find(shownId)
            ?: YtVideo(id = shownId, title = info?.title.orEmpty(), channelName = info?.channelName.orEmpty())

    Column(Modifier.fillMaxSize().background(if (fullscreen) Color.Black else YtBlack)) {
        YtPlayerBox(
            video = video,
            isCurrent = isCurrent,
            state = state,
            positionMs = if (isCurrent) position else 0L,
            controller = controller,
            fullscreen = fullscreen,
            modifier = if (fullscreen) Modifier.fillMaxSize() else Modifier.zIndex(1f).fillMaxWidth().aspectRatio(16f / 9f),
            onBack = onBack, // the shell leaves full screen first, then the page
            onFullscreen = { onFullscreen(!fullscreen) },
            onPlayHere = { onOpen(video) },
            colour = colour,
            colourStates = colourStates,
        )
        if (fullscreen) return@Column
        val opened = comments
        if (commentsOpen && opened != null) {
            YtCommentList(
                countText = info?.commentCountText.orEmpty(),
                comments = opened,
                onClose = { commentsOpen = false },
                onMore = { token ->
                    val next = repository.comments(token)
                    comments = YtComments(opened.comments + next.comments, next.continuation)
                },
            )
            return@Column
        }
        val tint = rememberArtworkSeedColor(video.thumbnail ?: "https://i.ytimg.com/vi/${video.id}/hqdefault.jpg")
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
            item(key = "info") {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(topStart = 12.dp, topEnd = 12.dp))
                        .background(Brush.verticalGradient(listOf(panel, middle, YtBlack))),
                ) {
                    val title = info?.title?.ifEmpty { null } ?: video.title
                    Box(Modifier.fillMaxWidth().clickable { expanded = !expanded }.padding(start = 12.dp, top = 17.dp, end = 12.dp)) {
                        Text(
                            title,
                            color = YtWhite,
                            fontSize = 20.sp,
                            lineHeight = 26.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = if (expanded) 6 else 1,
                            softWrap = expanded,
                            overflow = TextOverflow.Clip,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        // one line that fades out, as on the phone
                        if (!expanded) {
                            Box(
                                Modifier
                                    .align(Alignment.CenterEnd)
                                    .width(64.dp)
                                    .height(26.dp)
                                    .background(Brush.horizontalGradient(0f to Color.Transparent, 0.75f to panel, 1f to panel)),
                            )
                        }
                    }
                    YtStatsLine(info, video, panel, onClick = { expanded = !expanded })
                    if (expanded) {
                        val description = info?.description.orEmpty()
                        Text(
                            description.ifEmpty { "No description." },
                            color = if (description.isEmpty()) YtGrey else YtWhite,
                            fontSize = 13.sp,
                            lineHeight = 18.sp,
                            modifier = Modifier.padding(start = 12.dp, top = 10.dp, end = 12.dp),
                        )
                    }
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
                    )
                    if (info?.commentsToken != null) {
                        YtCommentsCard(info?.commentCountText.orEmpty(), comments) { if (comments != null) commentsOpen = true }
                    }
                    Spacer(Modifier.height(16.dp))
                }
            }
            if (infoFailed) {
                item(key = "failed") {
                    Column(Modifier.padding(12.dp)) {
                        Text("Could not load the rest of the page.", color = YtGrey)
                        Spacer(Modifier.height(8.dp))
                        Button(onClick = { attempt += 1 }) { Text("Try again") }
                    }
                }
            } else if (info == null) {
                item(key = "wait") {
                    Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(color = YtRed)
                    }
                }
            }
            items(related, key = { "related-" + it.id }) { next ->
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
) {
    val scope = rememberCoroutineScope()
    val share = LocalYtShare.current
    val videoId = info?.videoId ?: video.id
    val channelName = info?.channelName?.ifEmpty { null } ?: video.channelName
    val channelId = info?.channelId ?: video.channelId
    var subscribed by remember(channelId, info?.subscribed) { mutableStateOf(info?.subscribed == true) }
    var like by remember(videoId, info?.likeStatus) { mutableStateOf(info?.likeStatus.orEmpty()) }
    var menu by remember { mutableStateOf(false) }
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
                            val before = subscribed
                            change({ subscribed = !before }, { subscribed = before }) { repository.setSubscribed(channelId, !before) }
                        }.padding(horizontal = 12.dp),
            ) {
                Text(
                    if (subscribed) "Subscribed" else "Subscribe",
                    color = if (subscribed) YtWhite else YtBlack,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                )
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
            // the whole video, as the S10's saver: the box with the qualities, then ✓ Downloaded
            val colourChoice: (@Composable () -> Unit)? =
                when {
                    colour.custom(videoId) != null -> null
                    colourReady -> { { BoxLink("Colour subtitles: ${colourWay(colour)} (change)") { colour.nextMode() } } }
                    colour.source != null && colourJob?.running != true -> { { BoxLink("Make colour subtitles (the PC does it)", onColour) } }
                    colourJob?.running == true -> { { Text("Colour subtitles: the PC is making them (${colourJob.percent} %)", color = YtGrey, fontSize = 13.sp) } }
                    else -> null
                }
            YtDownloadButton(saver, shown, saveSound, onSavedList, colourChoice)
        } else if (saveSound != null) {
            YtRound(if (saved) MetrolistIcons.Filled.Check else YtIcons.Download, if (saved) "Saved" else "Save sound", on = saved) {
                saveSound()
            }
        }
        Box {
            YtRound(YtIcons.MoreSideways, "More options", nudge = 3.dp) { menu = true }
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                DropdownMenuItem(
                    text = { Text(if (session.audioOnly) "Show video" else "Audio only") },
                    onClick = { menu = false; session.audioOnly = !session.audioOnly },
                )
                val custom = colour.custom(videoId)
                if (colourReady && custom != null) {
                    val what = if (custom == "image") "picture" else "video"
                    DropdownMenuItem(
                        text = { Text("Your custom $what: ${if (colour.mode == COLOUR_OFF) "off" else "on"}") },
                        onClick = { colour.toggleCustom() },
                    )
                    colour.drift?.let { DropdownMenuItem(text = { Text("Picture to sound: $it") }, enabled = false, onClick = {}) }
                } else if (colourReady) {
                    // press to change: in the video -> drawn on top -> off (the menu stays open)
                    DropdownMenuItem(text = { Text("Colour subtitles: ${colourWay(colour)}") }, onClick = { colour.nextMode() })
                    if (colour.mode == COLOUR_IN_VIDEO && !colour.drawsOnTop(videoId)) {
                        colour.drift?.let { DropdownMenuItem(text = { Text("Picture to sound: $it") }, enabled = false, onClick = {}) }
                    }
                    if (colour.drawsOnTop(videoId)) {
                        colour.timing()?.let { DropdownMenuItem(text = { Text("Box timing: $it") }, enabled = false, onClick = {}) }
                        // the menu stays open: press again for more
                        DropdownMenuItem(text = { Text("Colour words later (+50 ms)") }, onClick = { colour.moveLater(COLOUR_STEP_MS) })
                        DropdownMenuItem(text = { Text("Colour words earlier (-50 ms)") }, onClick = { colour.moveLater(-COLOUR_STEP_MS) })
                    }
                } else if (colour.source != null && colourJob?.running != true) {
                    DropdownMenuItem(text = { Text("Make colour subtitles") }, onClick = { menu = false; onColour() })
                }
                if (!channelId.isNullOrEmpty()) {
                    DropdownMenuItem(text = { Text("Go to channel") }, onClick = { menu = false; onChannel(channelId, channelName) })
                }
                val speed = controller.state.value.playbackSpeed
                for (option in SPEEDS) {
                    DropdownMenuItem(
                        text = { Text(if (option == 1f) "Speed: normal" else "Speed: ${speedLabel(option)}") },
                        trailingIcon = {
                            if (option == speed) Icon(MetrolistIcons.Filled.Check, contentDescription = null)
                        },
                        onClick = { menu = false; controller.setPlaybackSpeed(option) },
                    )
                }
            }
        }
        Spacer(Modifier.width(4.dp))
    }
    val colourLine =
        when {
            colourReady || colourJob == null -> null
            colourJob.running -> "Colour subtitles: the PC is making them (${colourJob.percent} %)"
            colourJob.state == "failed" -> "Colour subtitles: ${colourJob.reason}"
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

private fun speedLabel(speed: Float): String = if (speed == speed.toInt().toFloat()) "${speed.toInt()}x" else "${speed}x"

private fun colourWay(colour: YtColour): String {
    val delay = if (colour.delayMs == 0) "" else ", ${if (colour.delayMs > 0) "+" else ""}${colour.delayMs} ms"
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

/** The comment list, in place of the page under the video (like YouTube's comment sheet). */
@Composable
private fun YtCommentList(
    countText: String,
    comments: YtComments,
    onClose: () -> Unit,
    onMore: suspend (String) -> Unit,
) {
    val listState = rememberLazyListState()
    var loading by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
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
    Column(Modifier.fillMaxSize()) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().height(52.dp).padding(start = 16.dp, end = 4.dp)) {
            Text("Comments", color = YtWhite, fontSize = 16.sp, fontWeight = FontWeight.Bold)
            if (countText.isNotEmpty()) Text(countText, color = YtGrey, fontSize = 14.sp, modifier = Modifier.padding(start = 8.dp))
            Spacer(Modifier.weight(1f))
            YtRound(MetrolistIcons.Outlined.Close, "Close comments", onClick = onClose)
        }
        LazyColumn(state = listState, modifier = Modifier.fillMaxSize()) {
            items(comments.comments) { comment ->
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 9.dp)) {
                    YtAvatar(comment.author.removePrefix("@"), comment.avatar, Modifier.size(36.dp))
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text("${comment.author}  ${comment.ageText}", color = YtGrey, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(comment.text, color = YtWhite, fontSize = 14.sp, lineHeight = 19.sp, modifier = Modifier.padding(top = 3.dp))
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 6.dp)) {
                            Icon(YtIcons.Like, contentDescription = "Likes", tint = YtGrey, modifier = Modifier.size(16.dp))
                            Text(comment.likesText, color = YtGrey, fontSize = 12.sp, modifier = Modifier.padding(start = 6.dp))
                            if (comment.replyCount.isNotEmpty() && comment.replyCount != "0") {
                                Text(
                                    if (comment.replyCount == "1") "1 reply" else "${comment.replyCount} replies",
                                    color = Color(0xFF3EA6FF),
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Medium,
                                    modifier = Modifier.padding(start = 18.dp),
                                )
                            }
                        }
                    }
                }
            }
            if (loading) {
                item {
                    Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = YtRed) }
                }
            }
        }
    }
}

/**
 * The picture and its controls: tap shows / hides them, double tap left or right jumps 10 s, holding plays at 2x, the thin red
 * progress line stays at the bottom edge, "full screen" fills the screen.
 */
@Composable
private fun YtPlayerBox(
    video: YtVideo,
    isCurrent: Boolean,
    state: PlaybackUiState,
    positionMs: Long,
    controller: PlaybackController,
    fullscreen: Boolean,
    modifier: Modifier,
    onBack: () -> Unit,
    onFullscreen: () -> Unit,
    onPlayHere: () -> Unit,
    colour: YtColour,
    colourStates: YtColourStates?,
) {
    var controls by remember { mutableStateOf(true) }
    var boosted by remember { mutableStateOf(false) }
    var speedBeforeHold by remember { mutableStateOf(1f) }
    var drag by remember { mutableStateOf<Float?>(null) }
    val latest by rememberUpdatedState(state)
    val current by rememberUpdatedState(isCurrent)
    val duration = if (isCurrent) state.durationMs else 0L
    val busy = isCurrent && (state.isLoading || state.isVideoResolving)

    LaunchedEffect(controls, state.isPlaying, drag) {
        if (controls && state.isPlaying && isCurrent && drag == null) {
            delay(3000)
            controls = false
        }
    }
    Box(modifier.background(Color.Black)) {
        if (isCurrent && state.isVideoModeActive) {
            MobileMusicVideoSurface(Modifier.fillMaxSize(), 0.dp, false, false, null)
        } else {
            AsyncImage(
                model = video.thumbnail ?: "https://i.ytimg.com/vi/${video.id}/hqdefault.jpg",
                contentDescription = null,
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize(),
            )
        }
        if (isCurrent && colourStates != null && colour.drawsOnTop(video.id)) {
            YtColourOverlay(
                colour = colour,
                videoId = video.id,
                states = colourStates,
                isPlaying = state.isPlaying,
                speed = state.playbackSpeed,
                pausedAtMs = positionMs,
                positionMs = controller::currentPositionMs,
                modifier = Modifier.fillMaxSize(),
            )
        }
        Box(
            Modifier.fillMaxSize().pointerInput(Unit) {
                detectTapGestures(
                    onTap = { controls = !controls },
                    onDoubleTap = { offset ->
                        if (current) {
                            val step = if (offset.x < size.width / 2) -SEEK_STEP_MS else SEEK_STEP_MS
                            controller.seekTo((controller.currentPositionMs() + step).coerceAtLeast(0L))
                        }
                    },
                    onLongPress = {
                        if (current && latest.isPlaying && !boosted) {
                            boosted = true
                            speedBeforeHold = latest.playbackSpeed
                            controller.setPlaybackSpeed(HOLD_SPEED)
                        }
                    },
                    onPress = {
                        tryAwaitRelease()
                        if (boosted) {
                            boosted = false
                            controller.setPlaybackSpeed(speedBeforeHold)
                        }
                    },
                )
            },
        )
        if (controls) Box(Modifier.fillMaxSize().background(Color(0x55000000)))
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
        if (busy) CircularProgressIndicator(color = Color.White, modifier = Modifier.align(Alignment.Center))
        if (controls) {
            YtPlayerButton(MetrolistIcons.Outlined.KeyboardArrowDown, "Back", 28.dp, Modifier.align(Alignment.TopStart).size(48.dp), onClick = onBack)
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
                // clear of the seek line's touch area (it sits under them), so the full screen button is not a jump
                modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(start = 12.dp, bottom = if (fullscreen) 30.dp else 12.dp),
            ) {
                if (duration > 0L) {
                    val shown = drag?.let { (it * duration).toLong() } ?: positionMs
                    Text("${clock(shown)} / ${clock(duration)}", color = Color.White, fontSize = 13.sp)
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
        // YouTube's progress line on the bottom edge: with a round handle while the controls show; tap or drag to seek.
        if (duration > 0L && !video.isLive) {
            YtSeekBar(
                progress = drag ?: (positionMs.toFloat() / duration).coerceIn(0f, 1f),
                handle = controls,
                onDrag = { drag = it },
                onSeek = { controller.seekTo((it * duration).toLong()) },
                // while the buttons are hidden a tap on the line only brings them back, it does not jump
                onReveal = { controls = true },
                modifier =
                    Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .then(if (fullscreen) Modifier.padding(horizontal = 12.dp, vertical = 4.dp) else Modifier.offset(y = 12.dp)),
            )
        }
    }
}

@Composable
private fun YtSeekBar(
    progress: Float,
    handle: Boolean,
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
        val y = size.height / 2
        val thickness = (if (handle) 3.dp else 2.dp).toPx()
        drawLine(Color(0x55FFFFFF), Offset(0f, y), Offset(size.width, y), thickness)
        drawLine(YtRed, Offset(0f, y), Offset(size.width * progress, y), thickness)
        if (handle) drawCircle(YtRed, 6.dp.toPx(), Offset(size.width * progress, y))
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
