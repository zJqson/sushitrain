package com.metrolist.shared.ytsite

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.foundation.lazy.itemsIndexed
import coil3.compose.LocalPlatformContext
import coil3.request.ImageRequest
import kotlin.math.abs
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import coil3.toUri
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.ui.icons.MetrolistIcons
import com.metrolist.shared.ui.navigation.NavigationBackHandler
import com.metrolist.shared.ui.playback.LocalPlaybackController
import com.metrolist.shared.ui.playback.PlaybackController
import com.metrolist.shared.ui.theme.rememberArtworkSeedColor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

internal enum class YtTab { HOME, SUBSCRIPTIONS, NOTIFICATIONS, YOU }

/** The chips above Subscriptions (YouTube's own, without Shorts and Posts). */
internal enum class YtSubFilter(
    val label: String,
) {
    ALL("All"),
    TODAY("Today"),
    VIDEOS("Videos"),
    SHORTS("Shorts"),
    LIVE("Live"),
    WATCHING("Continue watching"),
    UNWATCHED("Unwatched"),
    ;

    fun matches(video: YtVideo): Boolean =
        when (this) {
            ALL -> true
            TODAY -> video.isLive || Regex("""\b(second|minute|hour)s? ago""").containsMatchIn(video.ageText)
            VIDEOS -> !video.isLive
            SHORTS -> true // that chip shows the feed's Shorts list instead
            LIVE -> video.isLive
            UNWATCHED -> video.watched <= 0f
            WATCHING -> video.watched > 0f && video.watched < 0.95f
        }
}

internal sealed interface YtRoute {
    data object Search : YtRoute

    data class Watch(
        val videoId: String,
    ) : YtRoute

    data class Channel(
        val id: String,
        val name: String,
    ) : YtRoute

    /** A plain list of videos: history, liked videos, watch later or one playlist. */
    data class Videos(
        val source: YtSource,
        val title: String,
    ) : YtRoute

    data object Playlists : YtRoute

    data object Channels : YtRoute

    data object Downloads : YtRoute

    data object Files : YtRoute

    /** The bell on the You tab: notifications with a back arrow. */
    data object Notifications : YtRoute

    /** The gear: our settings. */
    data object Options : YtRoute
}

private const val SEEN_KEY = "jtube_subs_seen"
private const val CHIPS_KEY = "jtube_home_chips"
private const val SEARCHES_KEY = "jtube_searches"
private const val VIDEO_ID_LENGTH = 11
private const val RECENT_SEARCHES = 20
private val LIKED = YtRoute.Videos(YtSource.Liked, "Liked videos")
private val WATCH_LATER = YtRoute.Videos(YtSource.Playlist("WL", "Watch later"), "Watch later")

/** Everything the YouTube screens remember while the app runs (so switching to Music and back loses nothing). */
@Stable
internal class YtShellState(
    private val scope: CoroutineScope,
    val repository: YtRepository,
    val downloads: YtDownloads = YtDownloads(),
    val localFiles: YtLocalFiles? = null,
    val colour: YtColour = YtColour(null),
    val saver: YtVideoSaver? = null,
) {
    var visible by mutableStateOf(true)
    var onVisibleChanged: ((Boolean) -> Unit)? = null

    fun updateVisible(next: Boolean) {
        visible = next
        onVisibleChanged?.invoke(next)
    }
    internal var tab by mutableStateOf(YtTab.HOME)
    internal val stack = mutableStateListOf<YtRoute>()
    val session = YtSession()
    val home = YtFeed(scope, repository, YtSource.Home)
    val subscriptions = YtFeed(scope, repository, YtSource.Subscriptions)
    val history = YtFeed(scope, repository, YtSource.History)
    val search = YtFeed(scope, repository, YtSource.Search(""))
    var searchText by mutableStateOf("")
    var homeChip by mutableStateOf<String?>(null)
    internal var subscriptionFilter by mutableStateOf(YtSubFilter.ALL)
    var fullscreen by mutableStateOf(false)
    var dismissedSongId by mutableStateOf<String?>(null)
    var loggedIn by mutableStateOf(repository.isLoggedIn())
    var saved by mutableStateOf<List<YtVideo>>(emptyList())
    val channels = YtLoad(scope) { repository.subscribedChannels() }
    val playlists = YtLoad(scope) { repository.playlists() }
    val inbox = YtLoad(scope) { repository.notifications() }
    val ownChannel = YtLoad(scope) { repository.ownChannelId().orEmpty() }
    val unseen = YtLoad(scope) { repository.unseenNotifications() }
    /** The newest subscriptions video already looked at (the red dot on Subscriptions shows for a newer one). */
    var seenSubscription by mutableStateOf(Settings.shared.settings.getString(SEEN_KEY, ""))
        private set
    /** Home's topic chips: off by default, like the S10's JTube (the gear on You turns them on). */
    var homeChipsShown by mutableStateOf(Settings.shared.settings.getBoolean(CHIPS_KEY, false))
        private set
    var incognito by mutableStateOf(repository.isIncognito())
        private set

    /** A card's three dots, "Save to playlist", "Subscribed": the sheet that is open. */
    var menu by mutableStateOf<YtMenuRequest?>(null)
    var saveFor by mutableStateOf<YtVideo?>(null)
    var unsubscribe by mutableStateOf<YtUnsubscribeRequest?>(null)
    var styleSheetOpen by mutableStateOf(false)
    var feedDownloadFor by mutableStateOf<YtVideo?>(null)

    /** A short line at the bottom ("Saved to Watch later"). */
    var notice by mutableStateOf<String?>(null)
    var hidden by mutableStateOf<Set<String>>(emptySet())

    /** Subscriptions narrowed to one channel (its circle was tapped). */
    var subscriptionsChannel by mutableStateOf<YtChannelTile?>(null)

    /** "All subscriptions": A-Z, or YouTube's own order. */
    var channelsByName by mutableStateOf(true)
    var recentSearches by mutableStateOf(Settings.shared.settings.getString(SEARCHES_KEY, "").split('\n').filter { it.isNotEmpty() })
        private set
    val channelShorts = HashMap<String, YtLoad<List<YtVideo>>>()
    val channelPlaylists = HashMap<String, YtLoad<List<YtPlaylist>>>()

    fun rememberSearch(query: String) {
        recentSearches = (listOf(query) + recentSearches.filter { it != query }).take(RECENT_SEARCHES)
        Settings.shared.settings.putString(SEARCHES_KEY, recentSearches.joinToString("\n"))
    }

    fun removeRecentSearch(query: String) {
        recentSearches = recentSearches.filterNot { it == query }
        Settings.shared.settings.putString(SEARCHES_KEY, recentSearches.joinToString("\n"))
    }

    /** The search results' own query (empty while nothing was searched). */
    val searched: String
        get() = (search.source as? YtSource.Search)?.query.orEmpty()

    fun loadShorts(channelId: String): YtLoad<List<YtVideo>> = channelShorts.getOrPut(channelId) { YtLoad(scope) { repository.channelShorts(channelId).shorts } }

    fun loadPlaylists(channelId: String): YtLoad<List<YtPlaylist>> =
        channelPlaylists.getOrPut(channelId) { YtLoad(scope) { repository.channelPlaylists(channelId) } }

    val newInSubscriptions: Boolean
        get() = subscriptions.videos.firstOrNull()?.id?.let { it != seenSubscription } == true

    fun sawSubscriptions(videoId: String) {
        seenSubscription = videoId
        Settings.shared.settings.putString(SEEN_KEY, videoId)
    }

    fun showHomeChips(on: Boolean) {
        homeChipsShown = on
        Settings.shared.settings.putBoolean(CHIPS_KEY, on)
        if (!on) {
            homeChip = null
            home.show(YtSource.Home)
        }
    }

    fun toggleIncognito() {
        repository.setIncognito(!incognito)
        incognito = repository.isIncognito()
    }
    val homeList = LazyListState()
    val subscriptionsList = LazyListState()
    val youList = LazyListState()
    val savedScroll = LazyListState()
    val filesScroll = LazyListState()
    val searchList = LazyListState()
    val inboxList = LazyListState()
    val channelList = LazyListState()
    val playlistList = LazyListState()
    private val videoLists = HashMap<YtSource, Pair<YtFeed, LazyListState>>()

    /** The list behind a sub page (a channel, liked videos, a playlist), kept while the app runs. */
    fun list(source: YtSource): Pair<YtFeed, LazyListState> =
        videoLists.getOrPut(source) {
            if (source == YtSource.History) history to LazyListState() else YtFeed(scope, repository, source) to LazyListState()
        }

    fun back() {
        if (fullscreen) {
            fullscreen = false
        } else if (stack.isNotEmpty()) {
            stack.removeAt(stack.lastIndex)
        } else if (tab == YtTab.SUBSCRIPTIONS) {
            subscriptionsChannel = null
        }
    }

    /** Signed in or out on the app's own pages: every list belongs to someone else now. */
    fun accountChanged(now: Boolean) {
        loggedIn = now
        homeChip = null
        subscriptionsChannel = null
        hidden = emptySet()
        home.show(YtSource.Home)
        home.refresh()
        subscriptions.refresh()
        history.refresh()
        videoLists.values.forEach { if (it.first !== history) it.first.refresh() }
        channels.clear()
        playlists.clear()
        inbox.clear()
        ownChannel.clear()
        unseen.clear()
    }
}

internal fun ytShouldComposeContent(
    ytVisible: Boolean,
    onboardingComplete: Boolean,
): Boolean = !(ytVisible && onboardingComplete)

private data class YtShellPlayerState(
    val currentSong: com.metrolist.shared.model.SongItem?,
    val durationMs: Long,
    val isPlaying: Boolean,
)

/**
 * Draws the YouTube screens over the app's own screens. While JTube covers the screen (after onboarding), the underlying
 * screens are not composed at all so hidden view models, shimmer animations, and DB collectors stay idle; "Music" (on the You
 * tab) brings them back, and a small "YouTube" button returns here.
 */
@Composable
internal fun YtOverlayHost(
    playbackController: PlaybackController,
    onSignIn: () -> Unit,
    onShare: (String) -> Unit,
    downloads: YtDownloads,
    localFiles: YtLocalFiles? = rememberYtLocalFiles(),
    saver: YtVideoSaver? = rememberYtVideoSaver(),
    repository: YtRepository = remember { YtRepository() },
    onVisibleChange: ((Boolean) -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val state = remember { YtShellState(scope, repository, downloads, localFiles, YtColour(ytPcAddress()?.let { YtHttpColourSource(it) }), saver) }
    state.onVisibleChanged = onVisibleChange
    val onboardingComplete = Settings.shared.iosOnboardingComplete
    val composeUnderlying = ytShouldComposeContent(state.visible, onboardingComplete)
    Box(Modifier.fillMaxSize()) {
        if (composeUnderlying) {
            content()
        }
        // The first-run pages of the app must stay usable.
        if (onboardingComplete) {
            if (state.visible) {
                CompositionLocalProvider(LocalPlaybackController provides playbackController, LocalYtShare provides onShare) {
                    YtShell(state, playbackController, onSignIn = {
                        state.updateVisible(false)
                        onSignIn()
                    })
                }
            } else {
                YtReturnButton(Modifier.align(Alignment.TopCenter)) { state.updateVisible(true) }
            }
        }
    }
}

@Composable
private fun YtReturnButton(
    modifier: Modifier,
    onClick: () -> Unit,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier =
            modifier
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .padding(top = 4.dp)
                .background(Color(0xCC000000), RoundedCornerShape(16.dp))
                .clickable(onClick = onClick)
                .padding(horizontal = 10.dp, vertical = 5.dp),
    ) {
        Icon(MetrolistIcons.Filled.PlayArrow, contentDescription = null, tint = YtRed, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(4.dp))
        Text("YouTube", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
internal fun YtShell(
    state: YtShellState,
    controller: PlaybackController,
    onSignIn: () -> Unit,
) {
    val player by remember(controller) {
        controller.presentationState
            .map { YtShellPlayerState(it.currentSong, it.durationMs, it.isPlaying) }
            .distinctUntilChanged()
    }.collectAsState(
        initial = controller.state.value.let { YtShellPlayerState(it.currentSong, it.durationMs, it.isPlaying) },
    )
    val top = state.stack.lastOrNull()
    LaunchedEffect(state) {
        YtColourVideo.isAudioOnly = { state.session.audioOnly }
        launch { state.colour.thumbStore.refresh() }
        state.downloads.saved.collect { list ->
            // a saved copy knows less (no views, no channel picture): never overwrite what the site told us
            state.session.remember(list.filterNot { state.session.knows(it.id) })
            state.saved = list
        }
    }
    // what the bar's badges need, asked once like the YouTube app does when it opens
    LaunchedEffect(state.loggedIn) {
        if (state.loggedIn) {
            state.unseen.ensure()
            if (!state.subscriptions.loadedOnce && !state.subscriptions.loading) state.subscriptions.refresh()
        }
    }
    // Signing in (or out) on the app's own pages changes every list.
    LaunchedEffect(state.visible) {
        val now = state.repository.isLoggedIn()
        if (now != state.loggedIn) state.accountChanged(now)
        if (state.visible) state.colour.thumbStore.refresh()
    }

    // The full-screen button turns the screen (only on changes, so opening the app never forces a way up).
    var turned by remember { mutableStateOf(false) }
    LaunchedEffect(state.fullscreen) {
        if (state.fullscreen != turned) {
            turned = state.fullscreen
            requestVideoLandscape(state.fullscreen)
        }
    }
    // The iPhone's swipe from the left edge goes back one page (or leaves full screen).
    val filtered = state.tab == YtTab.SUBSCRIPTIONS && state.subscriptionsChannel != null
    NavigationBackHandler(enabled = top != null || state.fullscreen || filtered, onBack = { state.back() })

    fun open(video: YtVideo) {
        state.session.remember(listOf(video))
        state.dismissedSongId = null
        // The player only shows a picture when this setting is on.
        Settings.shared.musicVideoPlaybackEnabled = true
        if (controller.state.value.currentSong?.id != video.id) {
            // requestPlayback() resets perf tracking on track change; set markOpen here only for immediate prefetch visibility
            state.colour.markOpen(video.id)
        }
        if (!state.session.audioOnly) state.colour.prefetch(video.id)
        if (controller.state.value.currentSong?.id != video.id) {
            val item = video.toSongItem()
            controller.play(item, listOf(item))
        } else {
            controller.resumePlayback()
        }
        if (!state.session.audioOnly) controller.setVideoMode(true)
        val watchRoute = YtRoute.Watch(video.id)
        if (state.stack.lastOrNull() is YtRoute.Watch) {
            state.stack[state.stack.lastIndex] = watchRoute
        } else {
            state.stack.add(watchRoute)
        }
    }

    fun go(route: YtRoute) {
        if (state.stack.lastOrNull() != route) state.stack.add(route)
    }

    fun openChannel(
        id: String?,
        name: String,
    ) {
        if (!id.isNullOrEmpty()) go(YtRoute.Channel(id, name))
    }

    val playFile: (YtLocalFile) -> Unit = { file ->
        // one sound at a time: the music stops for a file of the folder
        if (controller.state.value.isPlaying) controller.togglePlayPause()
        state.localFiles?.play?.invoke(file)
    }
    val music: () -> Unit = { state.updateVisible(false) }

    val savedVideos = state.saver?.saved?.collectAsState()?.value.orEmpty()
    val actions =
        remember(state) {
            object : YtActions {
                override fun videoMenu(
                    video: YtVideo,
                    onChannel: (() -> Unit)?,
                ) {
                    state.menu = YtMenuRequest(video, onChannel)
                }

                override fun save(video: YtVideo) {
                    state.saveFor = video
                    state.playlists.ensure()
                }

                override fun subscribed(
                    channelId: String,
                    name: String,
                    done: () -> Unit,
                ) {
                    state.unsubscribe = YtUnsubscribeRequest(channelId, name, done)
                }
            }
        }
    YtTheme {
        CompositionLocalProvider(
            LocalYtDownloadedIds provides savedVideos.mapTo(HashSet()) { it.video.id },
            LocalYtActions provides actions,
            LocalYtHidden provides state.hidden,
        ) {
            BoxWithConstraints(Modifier.fillMaxSize()) {
                val shellW = maxWidth
                val shellH = maxHeight
                // a phone held sideways shows a video full screen, as YouTube does
                val fullscreen = state.fullscreen || (shellW > shellH && top is YtRoute.Watch)
                val watchDismissProgress = remember { mutableFloatStateOf(0f) }
                LaunchedEffect(top is YtRoute.Watch) {
                    if (top !is YtRoute.Watch) watchDismissProgress.floatValue = 0f
                }
                val showUnderWatch by remember(top is YtRoute.Watch, fullscreen) {
                    derivedStateOf { top is YtRoute.Watch && !fullscreen && watchDismissProgress.floatValue > 0.001f }
                }
                val underWatch = if (top is YtRoute.Watch) state.stack.dropLast(1).lastOrNull { it !is YtRoute.Watch } else null
                Box(Modifier.fillMaxSize().background(if (fullscreen) Color.Black else YtBlack).pointerInput(Unit) { detectTapGestures { } }) {
                    Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
                        Box(Modifier.weight(1f).fillMaxWidth()) {
                            // While swiping down on a video, keep the page beneath visible behind the shrinking watch screen.
                            if (showUnderWatch) {
                                Box(Modifier.fillMaxSize()) {
                                    Column(Modifier.fillMaxSize()) {
                                        Box(Modifier.weight(1f).fillMaxWidth()) {
                                            YtNonWatchRoute(underWatch, state, ::open, ::openChannel, ::go, onSignIn, music, playFile)
                                        }
                                        Spacer(Modifier.height(48.dp))
                                    }
                                    Box(
                                        Modifier
                                            .fillMaxSize()
                                            .graphicsLayer {
                                                alpha = (1f - watchDismissProgress.floatValue).coerceIn(0f, 1f) * 0.6f
                                            }
                                            .background(Color.Black),
                                    )
                                    Box(
                                        Modifier
                                            .align(Alignment.BottomCenter)
                                            .fillMaxWidth()
                                            .graphicsLayer {
                                                val p = watchDismissProgress.floatValue
                                                alpha = p.coerceIn(0f, 1f)
                                                translationY = (1f - p) * 20.dp.toPx()
                                            },
                                    ) {
                                        YtBottomBar(state)
                                    }
                                }
                            }
                            if (top is YtRoute.Watch) {
                                YtWatchScreen(
                                    videoId = top.videoId,
                                    session = state.session,
                                    repository = state.repository,
                                    loggedIn = state.loggedIn,
                                    fullscreen = fullscreen,
                                    onFullscreen = {
                                        state.fullscreen = it
                                        if (!it) requestVideoLandscape(false)
                                    },
                                    onSignIn = onSignIn,
                                    onBack = { state.back() },
                                    onOpen = ::open,
                                    onChannel = { id, name -> openChannel(id, name) },
                                    savedIds = state.saved.mapTo(HashSet()) { it.id },
                                    onSave = state.downloads.save,
                                    saver = state.saver,
                                    onSavedList = {
                                        state.stack.clear()
                                        state.tab = YtTab.YOU
                                        go(YtRoute.Downloads)
                                    },
                                    colour = state.colour,
                                    containerWidth = shellW,
                                    containerHeight = shellH,
                                    onDismissProgress = { watchDismissProgress.floatValue = it },
                                )
                            } else {
                                YtNonWatchRoute(top, state, ::open, ::openChannel, ::go, onSignIn, music, playFile)
                            }
                        }
                        val song = player.currentSong
                        if (!fullscreen && song != null && top !is YtRoute.Watch && state.dismissedSongId != song.id) {
                            YtMiniPlayerHost(
                                controller = controller,
                                durationMs = player.durationMs,
                                thumbnail = song.thumbnail,
                                title = song.title,
                                channel = song.artists.joinToString { it.name },
                                isPlaying = player.isPlaying,
                                onClick = {
                                    // after a restart the screens do not know the song yet: it is a YouTube video all the same
                                    // (only a file or other non-YouTube item goes to the Music screens)
                                    if (state.session.find(song.id) != null || song.id.length == VIDEO_ID_LENGTH) {
                                        if (state.session.find(song.id) == null) {
                                            state.session.remember(
                                                listOf(
                                                    YtVideo(
                                                        id = song.id,
                                                        title = song.title,
                                                        thumbnail = song.thumbnail,
                                                        channelName = song.artists.joinToString { it.name },
                                                        channelId = song.artists.firstOrNull()?.id,
                                                    ),
                                                ),
                                            )
                                        }
                                        go(YtRoute.Watch(song.id))
                                    } else {
                                        state.updateVisible(false)
                                    }
                                },
                                onToggle = { controller.togglePlayPause() },
                                onNext = { controller.skipToNext() },
                                onPrev = { controller.skipToPrevious() },
                                onClose = {
                                    controller.pausePlayback()
                                    state.dismissedSongId = song.id
                                },
                            )
                        }
                        state.notice?.let { notice -> YtNotice(notice) { state.notice = null } }
                        // the S10's search page has no bottom bar while a search is being typed (only its results do)
                        val typing = top == YtRoute.Search && (state.searched.isEmpty() || state.searchText.trim() != state.searched)
                        if (!fullscreen && top !is YtRoute.Watch && !typing) YtBottomBar(state)
                    }
                    YtSheets(state, onSignIn)
                }
            }
        }
    }
}

/** Renders every non-Watch route (shared between normal view and the peek-behind underlay during swipe-down). */
@Composable
private fun YtNonWatchRoute(
    route: YtRoute?,
    state: YtShellState,
    open: (YtVideo) -> Unit,
    openChannel: (String?, String) -> Unit,
    go: (YtRoute) -> Unit,
    onSignIn: () -> Unit,
    music: () -> Unit,
    playFile: (YtLocalFile) -> Unit,
) {
    when (route) {
        null ->
            when (state.tab) {
                YtTab.HOME -> YtHomePage(state, open, openChannel, onSignIn)
                YtTab.SUBSCRIPTIONS -> YtSubscriptionsPage(state, open, openChannel, go, onSignIn)
                YtTab.NOTIFICATIONS -> YtNotificationsPage(state, open, go, onSignIn)
                YtTab.YOU -> YtYouPage(state, open, openChannel, go, onSignIn, music)
            }

        YtRoute.Search -> YtSearchPage(state, open, openChannel)

        is YtRoute.Watch -> Unit

        is YtRoute.Channel -> YtChannelPage(state, route, open, go, onSignIn)

        is YtRoute.Videos -> YtVideosPage(state, route, open, openChannel, go)

        YtRoute.Playlists -> YtPlaylistsPage(state, go)

        YtRoute.Channels -> YtChannelsPage(state, openChannel, go)

        YtRoute.Notifications -> YtNotificationsPage(state, open, go, onSignIn, onBack = { state.back() })

        YtRoute.Options ->
            Column(Modifier.fillMaxSize()) {
                YtPageHeader("Settings", onBack = { state.back() })
                YtSettingsList(
                    homeChips = state.homeChipsShown,
                    onAccount = onSignIn,
                    onHomeChips = { state.showHomeChips(!state.homeChipsShown) },
                    onMusic = music,
                    colourMode = state.colour.mode,
                    colourLanguage = state.colour.language,
                    colourStyleSummary = state.colour.resolvedStyle(null).settings.summary(),
                    onColourMode = { state.colour.nextMode() },
                    onColourLanguage = { state.colour.nextLanguage() },
                    onColourStyle = { state.styleSheetOpen = true },
                )
            }

        YtRoute.Downloads ->
            Column(Modifier.fillMaxSize()) {
                YtPageHeader("Saved videos", onBack = { state.back() }, onSearch = { go(YtRoute.Search) })
                YtSavedList(state.saved, state.savedScroll, open, state.saver) {}
            }

        YtRoute.Files ->
            Column(Modifier.fillMaxSize()) {
                YtPageHeader("Files", onBack = { state.back() })
                state.localFiles?.let { YtFilesList(it, state.filesScroll, playFile) }
            }
    }
}

/** The short line at the bottom, gone by itself after a few seconds. */
@Composable
private fun YtNotice(
    text: String,
    onGone: () -> Unit,
) {
    LaunchedEffect(text) {
        delay(3500)
        onGone()
    }
    Text(
        text,
        color = YtBlack,
        fontSize = 14.sp,
        maxLines = 2,
        modifier = Modifier.fillMaxWidth().padding(8.dp).background(YtWhite, RoundedCornerShape(4.dp)).padding(horizontal = 14.dp, vertical = 12.dp),
    )
}

/** The sheets behind the buttons: a card's three dots, "Save to playlist", "Unsubscribe". */
@Composable
private fun YtSheets(
    state: YtShellState,
    onSignIn: () -> Unit,
) {
    val controller = LocalPlaybackController.current
    val share = LocalYtShare.current
    val scope = rememberCoroutineScope()

    fun run(
        done: String,
        failed: String,
        job: suspend () -> Unit,
    ) {
        scope.launch {
            state.notice =
                try {
                    job()
                    done
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Throwable) {
                    failed
                }
        }
    }

    fun save(
        video: YtVideo,
        list: YtPlaylist,
    ) {
        if (!state.loggedIn) {
            onSignIn()
        } else {
            run("Saved to ${list.title}", "Could not save it") { state.repository.addToPlaylist(list.id, video.id) }
        }
    }

    state.menu?.let { request ->
        val video = request.video
        val channelId = video.channelId.orEmpty()
        val onSubscriptions = state.tab == YtTab.SUBSCRIPTIONS && state.stack.isEmpty()
        YtVideoMenuSheet(
            video = video,
            onDismiss = { state.menu = null },
            onPlayNext = {
                state.session.remember(listOf(video))
                controller.playNext(listOf(video.toSongItem()))
                state.notice = "Plays next"
            },
            onWatchLater = { save(video, YtPlaylist("WL", "Watch later")) },
            onSave = {
                if (!state.loggedIn) {
                    onSignIn()
                } else {
                    state.saveFor = video
                    state.playlists.ensure()
                }
            },
            onDownload =
                state.saver?.let {
                    {
                        state.feedDownloadFor = video
                    }
                },
            onShare = { share(youtubeLink(video.id)) },
            onChannel = request.onChannel,
            onUnsubscribe =
                if (onSubscriptions && state.loggedIn && channelId.isNotEmpty()) {
                    {
                        state.unsubscribe =
                            YtUnsubscribeRequest(channelId, video.channelName) {
                                state.subscriptions.refresh()
                                state.channels.clear()
                            }
                    }
                } else {
                    null
                },
            onHide = { state.hidden = state.hidden + video.id },
        )
    }
    state.saveFor?.let { video ->
        YtSaveSheet(state.playlists.value, onDismiss = { state.saveFor = null }) { save(video, it) }
    }
    state.unsubscribe?.let { request ->
        YtUnsubscribeSheet(request.name, onDismiss = { state.unsubscribe = null }) {
            run("Unsubscribed from ${request.name}", "Could not unsubscribe") {
                state.repository.setSubscribed(request.channelId, false)
                request.done()
            }
        }
    }
    if (state.styleSheetOpen) {
        val activeId = (state.stack.lastOrNull() as? YtRoute.Watch)?.videoId ?: controller.state.value.currentSong?.id
        YtStyleSheet(
            colour = state.colour,
            videoId = activeId,
            detectedLang = state.colour.detectedLang(activeId),
        ) { state.styleSheetOpen = false }
    }
    state.feedDownloadFor?.let { dlVideo ->
        val saver = state.saver
        if (saver != null) {
            YtQualityBox(
                saver = saver,
                video = dlVideo,
                problem = null,
                onSound = null,
                onClose = { state.feedDownloadFor = null },
                onSavedList = {
                    state.feedDownloadFor = null
                    state.stack.clear()
                    state.tab = YtTab.YOU
                    state.stack.add(YtRoute.Downloads)
                },
            )
        } else {
            state.feedDownloadFor = null
        }
    }
}

/** A round icon button of the headers (24 dp icon in a 48 dp touch area). */
@Composable
private fun YtBarButton(
    icon: ImageVector,
    label: String,
    modifier: Modifier = Modifier.size(48.dp),
    /** A number on the icon (the bell). */
    badge: Int = 0,
    iconSize: Dp = 24.dp,
    onClick: () -> Unit,
) {
    // a clipped circle would cut the badge off at its corner
    Box(modifier.then(if (badge > 0) Modifier else Modifier.clip(CircleShape)).clickable(onClick = onClick), contentAlignment = Alignment.Center) {
        YtBadged(count = badge, at = DpOffset(10.5.dp, (-1.5).dp), color = YtBadge) { Icon(icon, contentDescription = label, tint = Color.White, modifier = Modifier.size(iconSize)) }
    }
}

/** The logo left and search right: the header of Home and Subscriptions. */
@Composable
private fun YtTopBar(
    onSearch: () -> Unit,
    onLogo: () -> Unit = {},
) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(start = 16.dp, bottom = 8.dp).height(48.dp)) {
        Box(Modifier.clickable(onClick = onLogo)) { YtLogo() }
        Spacer(Modifier.weight(1f))
        YtBarButton(YtIcons.Search, "Search", onClick = onSearch)
    }
}

/** A sub page's header: back, the title, search. */
@Composable
private fun YtPageHeader(
    title: String,
    onBack: () -> Unit,
    onSearch: (() -> Unit)? = null,
) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().height(56.dp).padding(start = 4.dp)) {
        YtBarButton(YtIcons.Back, "Back", onClick = onBack)
        Text(
            title,
            color = Color.White,
            fontSize = 20.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f).padding(start = 8.dp),
        )
        if (onSearch != null) YtBarButton(YtIcons.Search, "Search", onClick = onSearch)
    }
}

@Composable
private fun YtHomePage(
    state: YtShellState,
    onOpen: (YtVideo) -> Unit,
    onChannel: (String?, String) -> Unit,
    onSignIn: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    Column(Modifier.fillMaxSize()) {
        YtTopBar(
            onSearch = { state.stack.add(YtRoute.Search) },
            onLogo = {
                scope.launch { state.homeList.scrollToItem(0) }
                state.home.refresh()
            },
        )
        val chips = state.home.chips
        val header: (@Composable () -> Unit)? =
            if (!state.homeChipsShown || chips.size < 2) {
                null
            } else {
                {
                    YtChipRow(chips.map { it.label }, state.homeChip ?: chips.first().label) { label ->
                        val chip = chips.first { it.label == label }
                        val token = chip.token
                        state.homeChip = label
                        state.home.show(if (token == null || chip == chips.first()) YtSource.Home else YtSource.Chip(label, token))
                        scope.launch { state.homeList.scrollToItem(0) }
                    }
                }
            }
        YtVideoList(
            feed = state.home,
            listState = state.homeList,
            onOpen = onOpen,
            onChannel = { onChannel(it.channelId, it.channelName) },
            header = header,
            emptyContent = {
                if (!state.loggedIn) {
                    YtSignInCard(onSignIn)
                } else {
                    Text("Nothing here yet.", color = YtGrey, modifier = Modifier.padding(24.dp))
                }
            },
        )
    }
}

@Composable
private fun YtSubscriptionsPage(
    state: YtShellState,
    onOpen: (YtVideo) -> Unit,
    onChannel: (String?, String) -> Unit,
    onRoute: (YtRoute) -> Unit,
    onSignIn: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    LaunchedEffect(state.loggedIn) { if (state.loggedIn) state.channels.ensure() }
    val newest = state.subscriptions.videos.firstOrNull()?.id
    LaunchedEffect(newest) { if (newest != null) state.sawSubscriptions(newest) }
    val chosen = state.subscriptionsChannel?.takeIf { state.loggedIn }
    val choose: (YtChannelTile) -> Unit = { channel ->
        state.subscriptionsChannel = if (state.subscriptionsChannel?.id == channel.id) null else channel
    }
    Column(Modifier.fillMaxSize()) {
        // a blue dot: that channel has an unwatched video of the last day
        val fresh =
            state.subscriptions.videos
                .filter { it.watched <= 0f && YtSubFilter.TODAY.matches(it) }
                .mapNotNullTo(HashSet()) { it.channelId }
        val channels = state.channels.value.orEmpty()
        if (chosen != null) {
            YtPageHeader(chosen.name, onBack = { state.subscriptionsChannel = null }, onSearch = { onRoute(YtRoute.Search) })
            val (feed, listState) = state.list(YtSource.Channel(chosen.id, chosen.name))
            val filled: (YtVideo) -> YtVideo = {
                it.copy(
                    channelName = it.channelName.ifEmpty { chosen.name },
                    channelId = it.channelId ?: chosen.id,
                    channelAvatar = it.channelAvatar ?: chosen.avatar,
                )
            }
            YtVideoList(
                feed = feed,
                listState = listState,
                onOpen = onOpen,
                onChannel = { onChannel(chosen.id, chosen.name) },
                fill = filled,
                header = {
                    Column(Modifier.fillMaxWidth()) {
                        YtChannelStrip(channels, fresh, chosen.id, onChannel = choose, onAll = { onRoute(YtRoute.Channels) })
                        Row(Modifier.fillMaxWidth().padding(end = 12.dp, bottom = 8.dp), horizontalArrangement = Arrangement.End) {
                            YtPill(YtIcons.Account, "Visit channel") { onChannel(chosen.id, chosen.name) }
                        }
                    }
                },
                emptyContent = { Text("No videos.", color = YtGrey, modifier = Modifier.padding(24.dp)) },
            )
            return@Column
        }
        YtTopBar(onSearch = { onRoute(YtRoute.Search) })
        val choice = state.subscriptionFilter
        val header: (@Composable () -> Unit)? =
            if (!state.loggedIn) {
                null
            } else {
                {
                    Column(Modifier.fillMaxWidth()) {
                        if (channels.isNotEmpty()) {
                            YtChannelStrip(channels, fresh, null, onChannel = choose, onAll = { onRoute(YtRoute.Channels) })
                        }
                        YtChipRow(YtSubFilter.entries.map { it.label }, choice.label) { label ->
                            state.subscriptionFilter = YtSubFilter.entries.first { it.label == label }
                            scope.launch { state.subscriptionsList.scrollToItem(0) }
                        }
                    }
                }
            }
        YtVideoList(
            feed = state.subscriptions,
            listState = state.subscriptionsList,
            onOpen = onOpen,
            onChannel = { onChannel(it.channelId, it.channelName) },
            header = header,
            filter = { choice.matches(it) },
            filterKey = choice,
            override = if (choice == YtSubFilter.SHORTS) state.subscriptions.shorts else null,
            emptyContent = {
                if (!state.loggedIn) {
                    YtSignInCard(onSignIn)
                } else {
                    Text("Nothing here yet.", color = YtGrey, modifier = Modifier.padding(24.dp))
                }
            },
        )
    }
}

/** The round pictures of the subscribed channels, with "All" at the right end. */
@Composable
private fun YtChannelStrip(
    channels: List<YtChannelTile>,
    fresh: Set<String>,
    selected: String?,
    onChannel: (YtChannelTile) -> Unit,
    onAll: () -> Unit,
) {
    Row(Modifier.fillMaxWidth().height(100.dp)) {
        LazyRow(Modifier.weight(1f), contentPadding = PaddingValues(start = 4.dp)) {
            items(channels, key = { it.id }, contentType = { "channel_circle" }) { channel ->
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.width(72.dp).clickable { onChannel(channel) }.padding(top = 2.dp),
                ) {
                    val here = channel.id == selected
                    Box {
                        // the chosen one has a white ring, as on the phone
                        YtAvatar(channel.name, channel.avatar, Modifier.size(56.dp).then(if (here) Modifier.border(2.dp, Color.White, CircleShape).padding(4.dp) else Modifier))
                        if (channel.id in fresh) {
                            Box(Modifier.align(Alignment.BottomEnd).offset(x = (-1.5).dp, y = (-1.5).dp).size(15.dp).clip(CircleShape).background(YtBlack).padding(2.dp)) {
                                Box(Modifier.fillMaxSize().clip(CircleShape).background(YtBlue))
                            }
                        }
                    }
                    Text(
                        channel.name,
                        color = if (selected == null || here) Color(0xFFE4E4E4) else YtGrey,
                        fontWeight = if (here) FontWeight.Bold else FontWeight.Normal,
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(start = 4.dp, top = 16.dp, end = 4.dp),
                    )
                }
            }
        }
        Box(Modifier.width(48.dp).height(60.dp).clickable(onClick = onAll), contentAlignment = Alignment.Center) {
            Text("All", color = Color(0xFF3DC0FF), fontSize = 13.sp, fontWeight = FontWeight.Medium)
        }
    }
}

@Composable
private fun YtChannelsPage(
    state: YtShellState,
    onChannel: (String?, String) -> Unit,
    onRoute: (YtRoute) -> Unit,
) {
    LaunchedEffect(Unit) { state.channels.ensure() }
    val actions = LocalYtActions.current
    Column(Modifier.fillMaxSize()) {
        YtPageHeader("All subscriptions", onBack = { state.back() }, onSearch = { onRoute(YtRoute.Search) })
        val channels = state.channels.value
        if (channels == null) {
            YtWaiting(state.channels)
        } else {
            YtSubscriptionList(
                channels = channels,
                byName = state.channelsByName,
                onSort = { state.channelsByName = it },
                listState = state.channelList,
                onChannel = { onChannel(it.id, it.name) },
                onBell = { channel -> actions.subscribed(channel.id, channel.name) { state.channels.refresh() } },
                refreshing = state.channels.loading && channels.isNotEmpty(),
                onRefresh = { if (!state.channels.loading) state.channels.refresh() },
            )
        }
    }
}

/** A spinner while something loads, or what went wrong with a way to try again. */
@Composable
private fun YtWaiting(load: YtLoad<*>) {
    val error = load.error
    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth().padding(32.dp)) {
        if (error != null) {
            Text(error, color = YtGrey)
            Spacer(Modifier.height(12.dp))
            Button(onClick = { load.refresh() }) { Text("Try again") }
        } else {
            CircularProgressIndicator(color = YtRed)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun YtNotificationsPage(
    state: YtShellState,
    onOpen: (YtVideo) -> Unit,
    onRoute: (YtRoute) -> Unit,
    onSignIn: () -> Unit,
    /** Set when opened from the You tab's bell. */
    onBack: (() -> Unit)? = null,
) {
    LaunchedEffect(state.loggedIn) {
        if (state.loggedIn) {
            state.inbox.ensure()
            state.unseen.put(0)
        }
    }
    var filter by remember { mutableStateOf("All") }
    Column(Modifier.fillMaxSize()) {
        if (onBack != null) {
            YtPageHeader("Notifications", onBack = onBack, onSearch = { onRoute(YtRoute.Search) })
        } else {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().height(56.dp).padding(start = 16.dp)) {
                Text("Notifications", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.weight(1f))
                YtBarButton(YtIcons.Search, "Search", onClick = { onRoute(YtRoute.Search) })
            }
        }
        val actions = LocalYtActions.current
        val hidden = LocalYtHidden.current
        val list = state.inbox.value
        val filtered =
            remember(list, hidden, filter) {
                list.orEmpty().filter { note ->
                    (note.videoId == null || note.videoId !in hidden) &&
                        (filter == "All" || note.text.contains("mentioned", true) || note.text.contains("replied", true) || note.text.contains("commented", true))
                }
            }
        when {
            !state.loggedIn -> YtSignInCard(onSignIn)
            list == null -> YtWaiting(state.inbox)
            list.isEmpty() -> Text("No notifications.", color = YtGrey, modifier = Modifier.padding(24.dp))
            else ->
                PullToRefreshBox(
                    isRefreshing = state.inbox.loading && list.isNotEmpty(),
                    onRefresh = { if (!state.inbox.loading) state.inbox.refresh() },
                    state = rememberPullToRefreshState(),
                    modifier = Modifier.fillMaxSize(),
                ) {
                    LazyColumn(state = state.inboxList, modifier = Modifier.fillMaxSize()) {
                        item(key = "chips", contentType = "chips") {
                            YtChipRow(listOf("All", "Mentions"), filter) { filter = it }
                        }
                        if (filtered.isEmpty()) {
                            item(key = "empty_filter", contentType = "empty") {
                                Text("No mentions yet.", color = YtGrey, modifier = Modifier.padding(24.dp))
                            }
                        }
                        itemsIndexed(
                            filtered,
                            key = { index, note -> "${note.videoId.orEmpty()}_${note.ageText}_${note.text.hashCode()}_$index" },
                            contentType = { _, _ -> "notification" },
                        ) { _, note ->
                            val video =
                                note.videoId?.let { id ->
                                    val title = note.text.substringAfter(": ", note.text)
                                    val channel = note.text.substringBefore(" uploaded", "").trim()
                                    YtVideo(id = id, title = title, thumbnail = note.thumbnail, channelName = channel, channelAvatar = note.avatar)
                                }
                            YtNotificationRow(note, onMenu = video?.let { v -> { actions.videoMenu(v, null) } }) {
                                if (video != null) onOpen(video)
                            }
                        }
                    }
                }
        }
    }
}

@Composable
private fun YtNotificationRow(
    note: YtNotification,
    onMenu: (() -> Unit)?,
    onClick: () -> Unit,
) {
    val context = LocalPlatformContext.current
    val thumbVer = YtThumbOverride.version
    val thumbReq =
        remember(context, note.thumbnail, thumbVer) {
            note.thumbnail?.let { raw ->
                val resolved = YtThumbOverride.resolveUrl(raw)
                val swapped = resolved != raw
                ImageRequest
                    .Builder(context)
                    .data(resolved)
                    .size(256, 144)
                    .memoryCacheKeyExtra("yt_notif", "256x144")
                    .apply { if (swapped) diskCachePolicy(coil3.request.CachePolicy.DISABLED) }
                    .build()
            }
        }
    val formattedText =
        remember(note.text) {
            val splitAt =
                listOf(" uploaded", " posted", " went live", " is live", " replied", " commented", " mentioned", ": ")
                    .mapNotNull { marker -> note.text.indexOf(marker).takeIf { it > 0 } }
                    .minOrNull()
            buildAnnotatedString {
                if (splitAt != null) {
                    withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(note.text.substring(0, splitAt)) }
                    append(note.text.substring(splitAt))
                } else {
                    append(note.text)
                }
            }
        }
    Row(Modifier.fillMaxWidth().clickable(enabled = note.videoId != null, onClick = onClick).padding(vertical = 10.dp)) {
        Box(Modifier.width(16.dp).height(48.dp), contentAlignment = Alignment.Center) {
            if (note.unread) Box(Modifier.size(6.dp).clip(CircleShape).background(YtBlue))
        }
        YtAvatar(note.text, note.avatar, Modifier.size(48.dp))
        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
            Text(formattedText, color = YtWhite, fontSize = 14.sp, lineHeight = 19.sp, maxLines = 3, overflow = TextOverflow.Ellipsis)
            if (note.ageText.isNotEmpty()) Text(note.ageText, color = YtGrey, fontSize = 12.sp, modifier = Modifier.padding(top = 4.dp))
        }
        if (thumbReq != null) {
            AsyncImage(
                model = thumbReq,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.width(86.dp).aspectRatio(16f / 9f).clip(RoundedCornerShape(6.dp)).background(YtChip),
            )
        } else {
            Box(Modifier.width(86.dp).aspectRatio(16f / 9f).clip(RoundedCornerShape(6.dp)).background(YtChip))
        }
        if (onMenu != null) {
            Box(Modifier.width(32.dp).height(32.dp).clip(CircleShape).clickable(onClick = onMenu), contentAlignment = Alignment.Center) {
                Icon(YtIcons.More, contentDescription = "Notification options", tint = YtWhite, modifier = Modifier.size(18.dp))
            }
        } else {
            Spacer(Modifier.width(12.dp))
        }
    }
}

/** The "You" tab: the account, history and playlists as rows of cards, then the list of places. */
@Composable
private fun YtYouPage(
    state: YtShellState,
    onOpen: (YtVideo) -> Unit,
    onChannel: (String?, String) -> Unit,
    onRoute: (YtRoute) -> Unit,
    onSignIn: () -> Unit,
    onMusic: () -> Unit,
) {
    val loggedIn = state.loggedIn
    val liked = state.list(LIKED.source).first
    val later = state.list(WATCH_LATER.source).first
    LaunchedEffect(loggedIn) {
        if (loggedIn) {
            for (feed in listOf(state.history, liked, later)) if (!feed.loadedOnce && !feed.loading) feed.refresh()
            state.playlists.ensure()
            state.ownChannel.ensure()
        }
    }
    val uri = LocalUriHandler.current
    val share = LocalYtShare.current
    val scope = rememberCoroutineScope()
    val channelId = state.ownChannel.value.orEmpty()
    val account = remember(loggedIn) { state.repository.account() }
    var creating by remember { mutableStateOf(false) }
    var createFailed by remember { mutableStateOf(false) }
    if (creating) {
        YtNewPlaylist { name ->
            creating = false
            if (name != null) {
                createFailed = false
                scope.launch {
                    try {
                        state.repository.createPlaylist(name)
                        state.playlists.refresh()
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Throwable) {
                        createFailed = true
                    }
                }
            }
        }
    }
    Column(Modifier.fillMaxSize()) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.End, modifier = Modifier.fillMaxWidth().height(48.dp)) {
        if (loggedIn) {
            YtBarButton(YtIcons.Bell, "Open notifications", badge = state.unseen.value ?: 0, onClick = { onRoute(YtRoute.Notifications) })
        }
        YtBarButton(YtIcons.Search, "Search", onClick = { onRoute(YtRoute.Search) })
        YtBarButton(YtIcons.Gear, "Settings", onClick = { onRoute(YtRoute.Options) })
    }
    LazyColumn(state = state.youList, modifier = Modifier.weight(1f).fillMaxWidth()) {
        if (loggedIn) {
            item(key = "account", contentType = "account") {
                Row(Modifier.fillMaxWidth().padding(start = 12.dp, top = 12.dp, end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    YtAvatar(account.name, account.avatar, Modifier.size(72.dp))
                    Column(Modifier.padding(start = 12.dp)) {
                        Text(account.name.ifEmpty { "You" }, color = YtWhite, fontSize = 24.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 2.dp)) {
                            if (account.handle.isNotEmpty()) Text(account.handle, color = YtWhite, fontSize = 13.sp, maxLines = 1)
                            if (channelId.isNotEmpty()) {
                                Text(
                                    "  •  View channel",
                                    color = YtGrey,
                                    fontSize = 13.sp,
                                    maxLines = 1,
                                    modifier = Modifier.clickable { onChannel(channelId, account.name) },
                                )
                                Icon(YtIcons.Chevron, contentDescription = null, tint = YtGrey, modifier = Modifier.size(16.dp))
                            }
                        }
                    }
                }
            }
            item(key = "pills", contentType = "pills") {
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth().padding(top = 20.dp),
                ) {
                    item(key = "switch", contentType = "pill") { YtPill(YtIcons.Person, "Switch account", onClick = onSignIn) }
                    item(key = "google", contentType = "pill") { YtPill(null, "Google Account", letter = "G") { runCatching { uri.openUri("https://myaccount.google.com/") } } }
                    item(key = "incognito", contentType = "pill") {
                        YtPill(YtIcons.Incognito, if (state.incognito) "Turn off Incognito" else "Turn on Incognito") { state.toggleIncognito() }
                    }
                    if (channelId.isNotEmpty()) {
                        item(key = "share_channel", contentType = "pill") {
                            YtPill(YtIcons.Share, "Share channel") { share("https://www.youtube.com/channel/$channelId") }
                        }
                    }
                }
                if (state.incognito) {
                    Text("Incognito: what you watch is not saved to your history.", color = YtGrey, fontSize = 12.sp, modifier = Modifier.padding(start = 16.dp, top = 8.dp))
                }
            }
            item(key = "history title", contentType = "section_header") { YtSectionHeader("History", onClick = { onRoute(YtRoute.Videos(YtSource.History, "History")) }) }
            item(key = "history", contentType = "carousel") {
                val videos = state.history.videos
                when {
                    videos.isNotEmpty() ->
                        LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                            items(videos.take(SHELF), key = { it.id }, contentType = { "shelf_card" }) { video ->
                                YtShelfCard(video, onClick = { onOpen(video) }, onChannel = { onChannel(video.channelId, video.channelName) })
                            }
                        }

                    state.history.loading -> Box(Modifier.fillMaxWidth().height(96.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = YtRed) }

                    else -> Text(state.history.error ?: "No history yet.", color = YtGrey, fontSize = 13.sp, modifier = Modifier.padding(horizontal = 16.dp))
                }
            }
            item(key = "playlists title", contentType = "section_header") {
                YtSectionHeader("Playlists", onClick = { onRoute(YtRoute.Playlists) }) {
                    YtBarButton(YtIcons.Plus, "New playlist", Modifier.size(40.dp)) { creating = true }
                }
                if (createFailed) Text("Could not make the playlist.", color = YtGrey, fontSize = 12.sp, modifier = Modifier.padding(horizontal = 16.dp))
            }
            item(key = "playlists", contentType = "carousel") {
                // Live S10 order: Watch later first (Clock icon), Liked videos second (filled thumb), then user playlists.
                val all = state.playlists.value.orEmpty()
                val watchLaterItem = all.firstOrNull { it.id == "WL" } ?: YtPlaylist("WL", "Watch later", detail = "Private")
                val own = all.filter { it.id != "LL" && it.id != "WL" }
                LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    item(key = "WL", contentType = "playlist_card") {
                        val wlCount = watchLaterItem.countText.ifEmpty { later.countText }.takeWhile { it.isDigit() || it == ',' }
                        val wlPic = watchLaterItem.thumbnail ?: later.videos.firstOrNull()?.thumbnail
                        YtPlaylistCard("WL", watchLaterItem.title, watchLaterItem.detail.ifEmpty { "Private" }, wlPic, watchLater = true, count = wlCount) { onRoute(WATCH_LATER) }
                    }
                    item(key = "LL", contentType = "playlist_card") {
                        val count = liked.countText.takeWhile { it.isDigit() || it == ',' }
                        YtPlaylistCard("LL", "Liked videos", "Private", liked.videos.firstOrNull()?.thumbnail, liked = true, count = count) { onRoute(LIKED) }
                    }
                    items(own, key = { it.id }, contentType = { "playlist_card" }) { list ->
                        YtPlaylistCard(list.id, list.title, list.detail.ifEmpty { "Playlist" }, list.thumbnail, count = list.countText) {
                            onRoute(YtRoute.Videos(YtSource.Playlist(list.id, list.title), list.title))
                        }
                    }
                }
            }
            item(key = "places", contentType = "spacer") { Spacer(Modifier.height(20.dp)) }
        } else {
            item(key = "signin", contentType = "signin") { YtSignInCard(onSignIn) }
        }
        if (loggedIn && channelId.isNotEmpty()) {
            item(key = "your videos", contentType = "menu_row") {
                YtMenuRow(YtIcons.YourVideos, "Your videos") { onRoute(YtRoute.Videos(YtSource.Channel(channelId, account.name), "Your videos")) }
            }
        }
        item(key = "downloads", contentType = "menu_row") { YtMenuRow(YtIcons.Download, "Downloads") { onRoute(YtRoute.Downloads) } }
        if (state.localFiles != null) {
            item(key = "files", contentType = "menu_row") { YtMenuRow(YtIcons.Folder, "Files") { onRoute(YtRoute.Files) } }
        }
        item(key = "line", contentType = "divider") { Box(Modifier.fillMaxWidth().padding(vertical = 6.dp).height(1.dp).background(YtDivider)) }
        item(key = "music", contentType = "menu_row") { YtMenuRow(YtIcons.Music, "Music") { onMusic() } }
        item(key = "end", contentType = "spacer") { Spacer(Modifier.height(12.dp)) }
    }
    }
}

private const val SHELF = 20

@Composable
private fun YtPill(
    icon: ImageVector?,
    label: String,
    letter: String = "",
    onClick: () -> Unit,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier =
            Modifier.height(32.dp).clip(RoundedCornerShape(16.dp)).background(YtCard).clickable(onClick = onClick)
                .padding(horizontal = if (letter.isEmpty()) 9.dp else 12.dp),
    ) {
        if (icon != null) {
            Icon(icon, contentDescription = null, tint = Color.White, modifier = Modifier.padding(end = 4.dp).size(16.dp))
        }
        if (letter.isNotEmpty()) Text(letter, color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(end = 4.dp))
        Text(label, color = YtWhite, fontSize = 13.5.sp, fontWeight = FontWeight.Medium, maxLines = 1)
    }
}

@Composable
private fun YtSectionHeader(
    title: String,
    onClick: () -> Unit,
    trailing: @Composable () -> Unit = {},
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().padding(top = 18.dp, bottom = 8.dp).height(32.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.clickable(onClick = onClick).padding(start = 16.dp, end = 8.dp)) {
            Text(title, color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold)
            Icon(YtIcons.Chevron, contentDescription = null, tint = Color.White, modifier = Modifier.padding(start = 4.dp).size(20.dp))
        }
        Spacer(Modifier.weight(1f))
        trailing()
        Spacer(Modifier.width(12.dp))
    }
}

/** A history card: the picture, two lines of title, the channel. */
@Composable
private fun YtShelfCard(
    video: YtVideo,
    onClick: () -> Unit,
    onChannel: () -> Unit,
) {
    Column(Modifier.width(144.dp).clickable(onClick = onClick)) {
        YtThumbnail(video, Modifier.width(144.dp).height(81.dp).clip(RoundedCornerShape(10.dp)), thumbWidth = 320, thumbHeight = 180)
        Row(Modifier.padding(top = 8.dp)) {
            Column(Modifier.weight(1f)) {
                Text(video.title, color = YtWhite, fontSize = 14.sp, lineHeight = 18.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (video.channelName.isNotEmpty()) {
                    Text(video.channelName, color = YtGrey, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 2.dp))
                }
            }
            YtCardMenu(video, onChannel)
        }
    }
}

/** A playlist card with the little "stack" line above the picture and its three dots. */
@Composable
private fun YtPlaylistCard(
    id: String,
    title: String,
    detail: String,
    thumbnail: String?,
    liked: Boolean = false,
    watchLater: Boolean = false,
    count: String = "",
    onClick: () -> Unit,
) {
    var menu by remember { mutableStateOf(false) }
    val share = LocalYtShare.current
    val context = LocalPlatformContext.current
    val thumbVer = YtThumbOverride.version
    val thumbReq =
        remember(context, thumbnail, thumbVer) {
            thumbnail?.let { raw ->
                val resolved = YtThumbOverride.resolveUrl(raw)
                val swapped = resolved != raw
                ImageRequest
                    .Builder(context)
                    .data(resolved)
                    .size(320, 180)
                    .memoryCacheKeyExtra("yt_pl_card", "320x180")
                    .apply { if (swapped) diskCachePolicy(coil3.request.CachePolicy.DISABLED) }
                    .build()
            }
        }
    Column(Modifier.width(152.dp).clickable(onClick = onClick)) {
        // Clamp tab tint luminance over dark thumbnails so near-black artwork never yields a bright silver strip.
        val seed = rememberArtworkSeedColor(thumbnail)
        val tint =
            when {
                seed == null -> Color(0xFF424850)
                maxOf(seed.red, seed.green, seed.blue) - minOf(seed.red, seed.green, seed.blue) < 0.16f -> Color(0xFF3A3A3A)
                (0.299f * seed.red + 0.587f * seed.green + 0.114f * seed.blue) < 0.18f -> Color(0xFF3A3A3A)
                else -> lerp(seed, Color(0xFF383838), 0.72f)
            }
        Box(Modifier.padding(horizontal = 7.dp).fillMaxWidth().height(4.5.dp).clip(RoundedCornerShape(topStart = 9.dp, topEnd = 9.dp)).background(tint))
        Box(Modifier.padding(top = 1.dp).width(152.dp).height(85.5.dp).clip(RoundedCornerShape(10.dp)).background(Color(0xFF182635))) {
            if (thumbReq != null) AsyncImage(model = thumbReq, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            val number = count.takeWhile { it.isDigit() || it == ',' }
            if (liked || watchLater) {
                Box(Modifier.fillMaxSize().background(Color(0x99000000)))
                Column(Modifier.align(Alignment.Center).offset(y = 2.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(
                        if (watchLater) YtIcons.Clock else YtIcons.LikeFilled,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(if (watchLater) 20.dp else 18.dp),
                    )
                    if (number.isNotEmpty()) Text(number, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Medium, modifier = Modifier.padding(top = 5.dp))
                }
            } else if (number.isNotEmpty()) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.align(Alignment.BottomEnd).padding(6.dp).background(Color(0xCC000000), RoundedCornerShape(6.dp)).padding(horizontal = 5.dp, vertical = 2.dp),
                ) {
                    Icon(YtIcons.Playlist, contentDescription = null, tint = Color.White, modifier = Modifier.size(14.dp))
                    Text(number, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Medium, modifier = Modifier.padding(start = 3.dp))
                }
            }
        }
        Row(Modifier.padding(top = 8.dp)) {
            Column(Modifier.weight(1f)) {
                Text(title, color = YtWhite, fontSize = 14.sp, lineHeight = 18.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(detail, color = YtGrey, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Box {
                Box(Modifier.size(width = 24.dp, height = 24.dp).clip(CircleShape).clickable { menu = true }, contentAlignment = Alignment.Center) {
                    Icon(YtIcons.More, contentDescription = "Playlist options", tint = YtWhite, modifier = Modifier.size(19.dp))
                }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(text = { Text("Open") }, onClick = { menu = false; onClick() })
                    DropdownMenuItem(text = { Text("Share") }, onClick = { menu = false; share("https://www.youtube.com/playlist?list=$id") })
                }
            }
        }
    }
}

/** A row of the You tab's list: the icon, the name. */
@Composable
private fun YtMenuRow(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().height(55.dp).clickable(onClick = onClick)) {
        Box(Modifier.width(72.dp), contentAlignment = Alignment.Center) {
            Icon(icon, contentDescription = null, tint = Color.White, modifier = Modifier.size(24.dp))
        }
        Text(label, color = YtWhite, fontSize = 17.sp)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun YtPlaylistsPage(
    state: YtShellState,
    onRoute: (YtRoute) -> Unit,
) {
    LaunchedEffect(Unit) { state.playlists.ensure() }
    Column(Modifier.fillMaxSize()) {
        YtPageHeader("", onBack = { state.back() }, onSearch = { onRoute(YtRoute.Search) })
        val own = state.playlists.value
        if (own == null) {
            YtBigTitle("Playlists")
            YtWaiting(state.playlists)
        } else {
            val rows =
                listOf(YtPlaylist("WL", "Watch later", detail = "Private"), YtPlaylist("LL", "Liked videos", detail = "Private")) +
                    own.filter { it.id != "LL" && it.id != "WL" }
            PullToRefreshBox(
                isRefreshing = state.playlists.loading && own.isNotEmpty(),
                onRefresh = { if (!state.playlists.loading) state.playlists.refresh() },
                state = rememberPullToRefreshState(),
                modifier = Modifier.fillMaxSize(),
            ) {
                LazyColumn(state = state.playlistList, modifier = Modifier.fillMaxSize()) {
                    item(key = "title", contentType = "header") { YtBigTitle("Playlists") }
                    items(rows, key = { it.id }, contentType = { "playlist_row" }) { list ->
                        YtPlaylistRow(list) {
                            onRoute(
                                when (list.id) {
                                    "LL" -> LIKED
                                    "WL" -> WATCH_LATER
                                    else -> YtRoute.Videos(YtSource.Playlist(list.id, list.title), list.title)
                                },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun YtVideosPage(
    state: YtShellState,
    route: YtRoute.Videos,
    onOpen: (YtVideo) -> Unit,
    onChannel: (String?, String) -> Unit,
    onRoute: (YtRoute) -> Unit,
) {
    val (feed, listState) = state.list(route.source)
    val controller = LocalPlaybackController.current
    val source = route.source
    val playlist = source == YtSource.Liked || source is YtSource.Playlist
    val owner = remember(state.loggedIn) { if (state.loggedIn) state.repository.account().name else "" }
    Column(Modifier.fillMaxSize()) {
        YtPageHeader("", onBack = { state.back() }, onSearch = { onRoute(YtRoute.Search) })
        YtVideoList(
            feed = feed,
            listState = listState,
            onOpen = onOpen,
            onChannel = { onChannel(it.channelId, it.channelName) },
            compact = true,
            header = {
                if (playlist) {
                    YtPlaylistHeader(
                        title = route.title,
                        owner = owner,
                        countText = feed.countText,
                        cover = feed.videos.firstOrNull()?.thumbnail,
                        onPlayAll = {
                            val all = feed.videos
                            val first = all.firstOrNull() ?: return@YtPlaylistHeader
                            state.session.remember(all)
                            controller.play(first.toSongItem(), all.map { it.toSongItem() })
                            onOpen(first)
                        },
                    )
                } else {
                    YtBigTitle(route.title)
                }
            },
            emptyContent = { Text("Nothing here yet.", color = YtGrey, modifier = Modifier.padding(24.dp)) },
        )
    }
}

@Composable
private fun YtSearchPage(
    state: YtShellState,
    onOpen: (YtVideo) -> Unit,
    onChannel: (String?, String) -> Unit,
) {
    val focus = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current
    val scope = rememberCoroutineScope()
    LaunchedEffect(Unit) {
        if (state.searchText.isEmpty()) focus.requestFocus()
    }
    val source = state.search.source as? YtSource.Search
    val query = source?.query.orEmpty()
    // while the box says something else than what was searched, it offers suggestions (empty box = recent searches)
    val editing = query.isEmpty() || state.searchText.trim() != query
    var filtering by remember { mutableStateOf(false) }

    fun search(
        text: String,
        sort: YtSort = source?.sort ?: YtSort.RELEVANCE,
        filters: YtFilters = source?.filters ?: YtFilters(),
    ) {
        if (text.isEmpty()) return
        focusManager.clearFocus()
        state.searchText = text
        state.rememberSearch(text)
        state.search.show(YtSource.Search(text, sort, filters))
        scope.launch { state.searchList.scrollToItem(0) }
    }
    if (filtering) {
        YtFiltersDialog(source?.sort ?: YtSort.RELEVANCE, source?.filters ?: YtFilters(), onCancel = { filtering = false }) { sort, filters ->
            filtering = false
            search(query, sort, filters)
        }
    }
    Column(Modifier.fillMaxSize()) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().height(48.dp)) {
            Box(Modifier.width(54.dp).height(48.dp).clickable { state.back() }, contentAlignment = Alignment.Center) {
                Icon(YtIcons.Back, contentDescription = "Back", tint = Color.White, modifier = Modifier.size(24.dp))
            }
            // YouTube's search box: a filled dark pill
            BasicTextField(
                value = state.searchText,
                onValueChange = { state.searchText = it },
                singleLine = true,
                textStyle = TextStyle(color = Color.White, fontSize = 17.sp, fontFamily = ytFont()),
                cursorBrush = SolidColor(Color.White),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { search(state.searchText.trim()) }),
                modifier = Modifier.weight(1f).focusRequester(focus),
                decorationBox = { field ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.height(32.dp).clip(RoundedCornerShape(16.dp)).background(YtField).padding(start = 12.dp),
                    ) {
                        Box(Modifier.weight(1f).padding(start = 2.dp)) {
                            if (state.searchText.isEmpty()) Text("Search YouTube", color = YtGrey, fontSize = 17.sp, maxLines = 1, modifier = Modifier.padding(start = 1.dp))
                            field()
                        }
                        if (state.searchText.isNotEmpty()) {
                            Box(
                                Modifier.padding(end = 2.dp).size(32.dp).clip(CircleShape).clickable {
                                    state.searchText = ""
                                    focus.requestFocus()
                                },
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(MetrolistIcons.Outlined.Close, contentDescription = "Clear", tint = Color.White, modifier = Modifier.size(18.dp))
                            }
                        }
                    }
                },
            )
            Spacer(Modifier.width(if (!editing) 14.dp else 8.dp))
            // Hide the mic icon while typing non-empty text (matching live S10 search suggestions).
            if (state.searchText.isEmpty()) {
                Box(Modifier.size(32.dp).clip(CircleShape).background(YtField).clickable { focus.requestFocus() }, contentAlignment = Alignment.Center) {
                    Icon(YtIcons.Mic, contentDescription = "Voice search", tint = Color.White, modifier = Modifier.size(24.dp))
                }
            }
            if (!editing) {
                var menu by remember { mutableStateOf(false) }
                Spacer(Modifier.width(8.dp))
                Box {
                    YtBarButton(YtIcons.More, "Search options", Modifier.padding(end = 2.dp).width(40.dp).height(48.dp), iconSize = 22.dp) { menu = true }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        DropdownMenuItem(
                            text = { Text("Search filters") },
                            onClick = {
                                menu = false
                                filtering = true
                            },
                        )
                    }
                }
            } else {
                Spacer(Modifier.width(8.dp))
            }
        }
        if (editing) {
            YtSearchSuggestions(
                text = state.searchText,
                recent = state.recentSearches,
                suggest = { state.repository.suggestions(it) },
                onSearch = { search(it) },
                onFill = {
                    state.searchText = it
                    focus.requestFocus()
                },
                onRemoveRecent = { state.removeRecentSearch(it) },
            )
        } else {
            LaunchedEffect(state.searchList.isScrollInProgress) {
                if (state.searchList.isScrollInProgress) focusManager.clearFocus()
            }
            val heroChannel = state.search.channels.firstOrNull()
            YtVideoList(
                feed = state.search,
                listState = state.searchList,
                onOpen = onOpen,
                onChannel = { onChannel(it.channelId, it.channelName) },
                header =
                    heroChannel?.let { ch ->
                        { YtChannelHeroCard(ch) { onChannel(ch.id, ch.name) } }
                    },
                emptyContent = { Text("No results.", color = YtGrey, modifier = Modifier.padding(24.dp)) },
            )
        }
    }
}

@Composable
private fun YtChannelHeroCard(
    channel: YtChannelResult,
    onClick: () -> Unit,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 12.dp),
    ) {
        YtAvatar(channel.name, channel.avatar, Modifier.size(64.dp))
        Column(Modifier.weight(1f).padding(start = 14.dp, end = 8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(channel.name, color = YtWhite, fontSize = 18.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (channel.verified) {
                    Icon(MetrolistIcons.Filled.Verified, contentDescription = "Verified", tint = YtGrey, modifier = Modifier.padding(start = 4.dp).size(14.dp))
                }
            }
            val meta = listOf(channel.handle, channel.subscribersText).filter { it.isNotEmpty() }.joinToString(" · ")
            if (meta.isNotEmpty()) Text(meta, color = YtGrey, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (channel.description.isNotEmpty()) {
                Text(channel.description, color = YtGrey, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 2.dp))
            }
        }
        Box(
            contentAlignment = Alignment.Center,
            modifier =
                Modifier
                    .height(32.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(if (channel.subscribed) YtChip else YtWhite)
                    .clickable(onClick = onClick)
                    .padding(horizontal = 12.dp),
        ) {
            Text(if (channel.subscribed) "Subscribed" else "View", color = if (channel.subscribed) YtWhite else YtBlack, fontSize = 13.sp, fontWeight = FontWeight.Medium)
        }
    }
}

@Composable
private fun YtChannelPage(
    state: YtShellState,
    route: YtRoute.Channel,
    onOpen: (YtVideo) -> Unit,
    onRoute: (YtRoute) -> Unit,
    onSignIn: () -> Unit,
) {
    val (feed, listState) = state.list(YtSource.Channel(route.id, route.name))
    key(route.id) {
    val shortsList = rememberLazyListState()
    val playlistsList = rememberLazyListState()
    val pagerState = rememberPagerState(pageCount = { 3 })
    val scope = rememberCoroutineScope()
    val channel = feed.channel
    val tab = pagerState.currentPage
    LaunchedEffect(state.loggedIn) { if (state.loggedIn) state.ownChannel.ensure() }
    Column(Modifier.fillMaxSize()) {
        YtPageHeader("", onBack = { state.back() }, onSearch = { onRoute(YtRoute.Search) })
        val name = channel?.name?.ifEmpty { null } ?: route.name
        val filled: (YtVideo) -> YtVideo = {
            // a channel list carries no channel name of its own: keep the page's for the watch page
            it.copy(
                channelName = it.channelName.ifEmpty { name },
                channelId = it.channelId ?: route.id,
                channelAvatar = it.channelAvatar ?: channel?.avatar,
            )
        }
        val onTab: (Int) -> Unit = { target -> scope.launch { pagerState.scrollToPage(target) } }
        val header: @Composable () -> Unit = {
            YtChannelHeader(state, route.id, name, channel, feed.videos, tab, onTab, onSignIn)
        }
        HorizontalPager(state = pagerState, beyondViewportPageCount = 0, modifier = Modifier.fillMaxSize()) { page ->
            when (page) {
                0 ->
                    YtVideoList(
                        feed = feed,
                        listState = listState,
                        onOpen = { onOpen(filled(it)) },
                        onChannel = {},
                        compact = true,
                        header = header,
                        emptyContent = { Text("No videos.", color = YtGrey, modifier = Modifier.padding(24.dp)) },
                    )

                1 -> {
                    val shorts = state.loadShorts(route.id)
                    LaunchedEffect(route.id) { shorts.ensure() }
                    LazyColumn(state = shortsList, modifier = Modifier.fillMaxSize()) {
                        item(key = "header", contentType = "header") { header() }
                        val videos = shorts.value
                        if (videos == null) {
                            item(key = "wait", contentType = "loading") { YtWaiting(shorts) }
                        } else if (videos.isEmpty()) {
                            item(key = "none", contentType = "empty") { Text("No Shorts.", color = YtGrey, modifier = Modifier.padding(24.dp)) }
                        } else {
                            items(videos, key = { it.id }, contentType = { "video_row" }) { video -> YtVideoRow(filled(video), onClick = { onOpen(filled(video)) }) }
                        }
                    }
                }

                else -> {
                    val lists = state.loadPlaylists(route.id)
                    LaunchedEffect(route.id) { lists.ensure() }
                    LazyColumn(state = playlistsList, modifier = Modifier.fillMaxSize()) {
                        item(key = "header", contentType = "header") { header() }
                        val playlists = lists.value
                        if (playlists == null) {
                            item(key = "wait", contentType = "loading") { YtWaiting(lists) }
                        } else if (playlists.isEmpty()) {
                            item(key = "none", contentType = "empty") { Text("No playlists.", color = YtGrey, modifier = Modifier.padding(24.dp)) }
                        } else {
                            items(playlists, key = { it.id }, contentType = { "playlist_row" }) { list ->
                                YtPlaylistRow(list) { onRoute(YtRoute.Videos(YtSource.Playlist(list.id, list.title), list.title)) }
                            }
                        }
                    }
                }
            }
        }
    }
    }
}

/** Banner, round picture, name, "@handle", "subscribers · videos", description, Subscribe and the "Videos" tab. */
@Composable
private fun YtChannelHeader(
    state: YtShellState,
    channelId: String,
    name: String,
    channel: YtChannelInfo?,
    videos: List<YtVideo>,
    tab: Int,
    onTab: (Int) -> Unit,
    onSignIn: () -> Unit,
) {
    var subscribed by remember(channelId, channel?.subscribed) { mutableStateOf(channel?.subscribed == true) }
    val actions = LocalYtActions.current
    val own = state.ownChannel.value == channelId
    var more by remember(channelId) { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    Column(Modifier.fillMaxWidth()) {
        val banner = channel?.banner
        if (banner != null) {
            val context = LocalPlatformContext.current
            val bannerReq =
                remember(context, banner) {
                    ImageRequest
                        .Builder(context)
                        // as a Uri, not text: the app's picture loader adds its own size to Google picture links, which breaks
                        // the banner's crop code (HTTP 400, an empty space on the iPhone)
                        .data(banner.toUri())
                        .size(1080, 300)
                        .memoryCacheKeyExtra("yt_banner", "1080x300")
                        .build()
                }
            AsyncImage(
                model = bannerReq,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.padding(horizontal = 16.dp).fillMaxWidth().aspectRatio(3.65f).clip(RoundedCornerShape(12.dp)),
            )
        }
        Row(Modifier.padding(start = 16.dp, top = 12.dp, end = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            YtAvatar(name, channel?.avatar, Modifier.size(72.dp))
            Spacer(Modifier.width(16.dp))
            Column {
                Text(name, color = Color.White, fontSize = 24.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                val handle = channel?.handle.orEmpty()
                if (handle.isNotEmpty()) Text(handle, color = YtWhite, fontSize = 13.sp)
                val counts = listOfNotNull(channel?.subscribersText, channel?.videosText).filter { it.isNotEmpty() }.joinToString(" • ")
                if (counts.isNotEmpty()) Text(counts, color = YtGrey, fontSize = 13.sp)
            }
        }
        val description = channel?.description.orEmpty()
        if (description.isNotEmpty()) {
            Text(
                description,
                color = YtGrey,
                fontSize = 13.sp,
                maxLines = if (more) 100 else 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.fillMaxWidth().clickable { more = !more }.padding(horizontal = 16.dp, vertical = 8.dp),
            )
        }
        // your own channel has no Subscribe button; "Subscribed" asks before it unsubscribes, as on the phone
        if (!own) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center,
                modifier =
                    Modifier
                        .padding(horizontal = 16.dp, vertical = 6.dp)
                        .fillMaxWidth()
                        .height(36.dp)
                        .clip(RoundedCornerShape(18.dp))
                        .background(if (subscribed) YtChip else YtWhite)
                        .clickable {
                            if (!state.loggedIn) {
                                onSignIn()
                            } else if (subscribed) {
                                actions.subscribed(channelId, name) { subscribed = false }
                            } else {
                                subscribed = true
                                scope.launch {
                                    try {
                                        state.repository.setSubscribed(channelId, true)
                                    } catch (cancelled: CancellationException) {
                                        throw cancelled
                                    } catch (_: Throwable) {
                                        subscribed = false
                                    }
                                }
                            }
                        },
            ) {
                if (subscribed) Icon(YtIcons.Bell, contentDescription = null, tint = Color.White, modifier = Modifier.padding(end = 8.dp).size(18.dp))
                Text(if (subscribed) "Subscribed" else "Subscribe", color = if (subscribed) YtWhite else YtBlack, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                if (subscribed) Icon(YtIcons.Down, contentDescription = null, tint = Color.White, modifier = Modifier.padding(start = 8.dp).size(14.dp))
            }
        }
        YtTabRow(listOf("Videos", "Shorts", "Playlists"), tab, onTab) {
            val save = state.downloads.save
            if (tab == 0 && save != null && videos.isNotEmpty()) {
                var queued by remember(channelId) { mutableStateOf(false) }
                YtChipButton(if (queued) "Saving…" else "Save all (sound)") {
                    if (!queued) {
                        queued = true
                        scope.launch {
                            save(videos.map { it.copy(channelName = it.channelName.ifEmpty { name }, channelId = it.channelId ?: channelId).toSongItem() })
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun YtMiniPlayerHost(
    controller: PlaybackController,
    durationMs: Long,
    thumbnail: String?,
    title: String,
    channel: String,
    isPlaying: Boolean,
    onClick: () -> Unit,
    onToggle: () -> Unit,
    onNext: () -> Unit,
    onPrev: () -> Unit,
    onClose: () -> Unit,
) {
    // Isolate position ticks here so the active feed/page does not recompose while the mini-player plays.
    val positions = remember(controller) { controller.positionFlow ?: controller.state.map { it.positionMs }.distinctUntilChanged() }
    val position = positions.collectAsState(initial = controller.state.value.positionMs)
    val progressLambda =
        remember(durationMs) {
            { if (durationMs > 0) (position.value.toFloat() / durationMs).coerceIn(0f, 1f) else 0f }
        }
    YtMiniPlayer(
        progress = progressLambda,
        thumbnail = thumbnail,
        title = title,
        channel = channel,
        isPlaying = isPlaying,
        onClick = onClick,
        onToggle = onToggle,
        onNext = onNext,
        onPrev = onPrev,
        onClose = onClose,
    )
}

@Composable
private fun YtMiniPlayer(
    progress: () -> Float,
    thumbnail: String?,
    title: String,
    channel: String,
    isPlaying: Boolean,
    onClick: () -> Unit,
    onToggle: () -> Unit,
    onNext: () -> Unit,
    onPrev: () -> Unit,
    onClose: () -> Unit,
) {
    var dragX by remember { mutableFloatStateOf(0f) }
    var dragY by remember { mutableFloatStateOf(0f) }
    var dragging by remember { mutableStateOf(false) }
    val animX by animateFloatAsState(targetValue = if (dragging) dragX else 0f, animationSpec = tween(durationMillis = if (dragging) 0 else 160))
    val animY by animateFloatAsState(targetValue = if (dragging) dragY else 0f, animationSpec = tween(durationMillis = if (dragging) 0 else 160))
    val isMoving = dragging || animX != 0f || animY != 0f
    val haptic = LocalHapticFeedback.current
    val context = LocalPlatformContext.current
    val thumbReq =
        remember(context, thumbnail) {
            ImageRequest
                .Builder(context)
                .data(thumbnail)
                .size(320, 180)
                .memoryCacheKeyExtra("yt_mini", "320")
                .build()
        }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier =
            Modifier
                .fillMaxWidth()
                .then(
                    if (isMoving) {
                        Modifier.graphicsLayer {
                            translationX = animX
                            translationY = animY
                            alpha = (1f - (abs(animY) + abs(animX) * 0.5f) / 360f).coerceIn(0.45f, 1f)
                        }
                    } else {
                        Modifier
                    },
                )
                .background(YtCard)
                .pointerInput(Unit) {
                    val slop = viewConfiguration.touchSlop
                    val closePx = 44.dp.toPx()
                    val skipPx = 80.dp.toPx()
                    val maxDown = 110.dp.toPx()
                    val maxUp = -90.dp.toPx()
                    val maxSide = 160.dp.toPx()
                    val flickCloseMin = 18.dp.toPx()
                    val flickSkipMin = 24.dp.toPx()
                    val flickVelocity = 0.45f // px/ms
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = true)
                        var totalX = 0f
                        var totalY = 0f
                        var axis = 0 // 0 undecided, 1 horizontal, 2 vertical
                        var fired = false
                        var lastTime = down.uptimeMillis
                        var lastVal = 0f
                        var velocity = 0f
                        var lastPos = down.position
                        var cancelled = false
                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == down.id }
                            if (change == null) {
                                cancelled = true
                                break
                            }
                            if (!change.pressed) break
                            val delta = change.position - lastPos
                            lastPos = change.position
                            totalX += delta.x
                            totalY += delta.y
                            if (axis == 0) {
                                if (abs(totalX) > slop || abs(totalY) > slop) {
                                    axis = if (abs(totalX) >= abs(totalY)) 1 else 2
                                    dragging = true
                                }
                            }
                            if (axis != 0) {
                                change.consume()
                                val now = change.uptimeMillis
                                val cur = if (axis == 1) totalX else totalY
                                if (now > lastTime) {
                                    velocity = (cur - lastVal) / (now - lastTime).toFloat()
                                }
                                lastVal = cur
                                lastTime = now
                                if (axis == 1) {
                                    dragX = totalX.coerceIn(-maxSide, maxSide)
                                    if (!fired && abs(totalX) > skipPx) {
                                        fired = true
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    }
                                } else {
                                    dragY = totalY.coerceIn(maxUp, maxDown)
                                    if (!fired && abs(totalY) > closePx) {
                                        fired = true
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    }
                                }
                            }
                        }
                        if (axis != 0) {
                            dragging = false
                            if (!cancelled) {
                                if (axis == 2) {
                                    if (totalY > closePx || (velocity > flickVelocity && totalY > flickCloseMin)) onClose()
                                    else if (totalY < -closePx || (velocity < -flickVelocity && totalY < -flickCloseMin)) onClick()
                                } else {
                                    if (totalX < -skipPx || (velocity < -flickVelocity && totalX < -flickSkipMin)) onNext()
                                    else if (totalX > skipPx || (velocity > flickVelocity && totalX > flickSkipMin)) onPrev()
                                }
                            }
                            dragX = 0f
                            dragY = 0f
                        }
                    }
                }
                .clickable(onClick = onClick)
                .drawWithContent {
                    drawContent()
                    val line = 2.dp.toPx()
                    drawRect(Color(0x40FFFFFF), topLeft = Offset(0f, size.height - line), size = Size(size.width, line))
                    drawRect(YtRed, topLeft = Offset(0f, size.height - line), size = Size(size.width * progress(), line))
                },
    ) {
        AsyncImage(
            model = thumbReq,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.width(96.dp).aspectRatio(16f / 9f),
        )
        Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
            Text(title, color = Color.White, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(channel, color = YtGrey, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        IconButton(onClick = onToggle) {
            Icon(
                if (isPlaying) MetrolistIcons.Filled.Pause else MetrolistIcons.Filled.PlayArrow,
                contentDescription = if (isPlaying) "Pause" else "Play",
                tint = Color.White,
            )
        }
        IconButton(onClick = onClose) {
            Icon(MetrolistIcons.Outlined.Close, contentDescription = "Close", tint = Color.White)
        }
    }
}

/** Home, Subscriptions, Notifications, You: the S10's bar (a thin line, outline icons, the chosen one filled). */
@Composable
private fun YtBottomBar(state: YtShellState) {
    val scope = rememberCoroutineScope()
    fun select(tab: YtTab) {
        val again = state.stack.isEmpty() && state.tab == tab
        state.stack.clear()
        state.tab = tab
        // tapping the open tab again scrolls back to the top and refreshes it, as in the YouTube app
        if (again) {
            when (tab) {
                YtTab.HOME -> {
                    scope.launch { state.homeList.scrollToItem(0) }
                    state.home.refresh()
                }
                YtTab.SUBSCRIPTIONS -> {
                    state.subscriptionsChannel = null
                    scope.launch { state.subscriptionsList.scrollToItem(0) }
                    state.subscriptions.refresh()
                    state.channels.refresh()
                }
                YtTab.NOTIFICATIONS -> {
                    scope.launch { state.inboxList.scrollToItem(0) }
                    state.inbox.refresh()
                }
                YtTab.YOU -> {
                    scope.launch { state.youList.scrollToItem(0) }
                    state.history.refresh()
                    state.playlists.refresh()
                }
            }
        }
    }
    val account = remember(state.loggedIn) { if (state.loggedIn) state.repository.account() else null }
    Column(Modifier.fillMaxWidth().background(YtBlack)) {
        Box(Modifier.fillMaxWidth().height(1.dp).background(YtDivider))
        Row(Modifier.fillMaxWidth().height(47.dp)) {
            val tab = state.tab
            YtBottomItem("Home", tab == YtTab.HOME, onClick = { select(YtTab.HOME) }) { chosen ->
                Icon(if (chosen) YtIcons.HomeFilled else YtIcons.Home, contentDescription = null, tint = Color.White, modifier = Modifier.size(24.dp))
            }
            val fresh = tab != YtTab.SUBSCRIPTIONS && state.newInSubscriptions
            YtBottomItem("Subscriptions", tab == YtTab.SUBSCRIPTIONS, onClick = { select(YtTab.SUBSCRIPTIONS) }) { chosen ->
                YtBadged(dot = fresh) {
                    Icon(if (chosen) YtIcons.SubscriptionsFilled else YtIcons.Subscriptions, contentDescription = null, tint = Color.White, modifier = Modifier.size(24.dp))
                }
            }
            YtBottomItem("Notifications", tab == YtTab.NOTIFICATIONS, onClick = { select(YtTab.NOTIFICATIONS) }) { chosen ->
                YtBadged(count = state.unseen.value ?: 0) {
                    Icon(if (chosen) YtIcons.BellFilled else YtIcons.Bell, contentDescription = null, tint = Color.White, modifier = Modifier.size(24.dp))
                }
            }
            YtBottomItem("You", tab == YtTab.YOU, onClick = { select(YtTab.YOU) }) { chosen ->
                if (account == null) {
                    Icon(YtIcons.Account, contentDescription = null, tint = Color.White, modifier = Modifier.size(24.dp))
                } else {
                    Box(
                        Modifier.size(24.dp).then(if (chosen) Modifier.border(2.25.dp, Color.White, CircleShape).padding(3.25.dp) else Modifier),
                        contentAlignment = Alignment.Center,
                    ) {
                        YtAvatar(account.name, account.avatar, Modifier.fillMaxSize())
                    }
                }
            }
        }
    }
}

@Composable
private fun RowScope.YtBottomItem(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    icon: @Composable (Boolean) -> Unit,
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier.weight(1f).height(47.dp).clickable(onClick = onClick).padding(top = 4.dp),
    ) {
        icon(selected)
        Text(label, color = Color.White, fontSize = 10.sp, lineHeight = 12.sp, maxLines = 1, modifier = Modifier.padding(top = 2.dp))
    }
}


/** The S10's marks on an icon: a red dot, or a red number ("9+" from ten). */
@Composable
private fun YtBadged(
    dot: Boolean = false,
    count: Int = 0,
    /** Where the pill starts, measured from the icon's top left (the S10's places). */
    at: DpOffset = DpOffset(14.5.dp, (-1.5).dp),
    color: Color = YtRed,
    icon: @Composable () -> Unit,
) {
    Box {
        icon()
        if (count > 0) {
            // the black ring separates it from the bell, as on the phone
            Box(Modifier.align(Alignment.TopStart).offset(x = at.x, y = at.y).background(Color.Black, RoundedCornerShape(11.dp)).padding(1.5.dp)) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier.height(17.dp).defaultMinSize(minWidth = 21.dp).background(color, RoundedCornerShape(9.dp)).padding(horizontal = 4.dp),
                ) {
                    Text(if (count > 9) "9+" else count.toString(), color = Color.White, fontSize = 10.5.sp, lineHeight = 12.sp)
                }
            }
        } else if (dot) {
            // the black rim cuts the icon under the dot, as on the phone
            Box(Modifier.align(Alignment.TopEnd).offset(x = 1.5.dp, y = (-1.5).dp).size(11.dp).background(Color.Black, CircleShape).padding(1.5.dp)) {
                Box(Modifier.fillMaxSize().background(YtBadge, CircleShape))
            }
        }
    }
}

/** "+" on Playlists: a name, then a new private playlist in the account. */
@Composable
private fun YtNewPlaylist(
    onDone: (String?) -> Unit,
) {
    var name by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = { onDone(null) },
        containerColor = Color(0xFF212121),
        title = { Text("New playlist") },
        text = {
            BasicTextField(
                value = name,
                onValueChange = { name = it },
                singleLine = true,
                textStyle = TextStyle(color = Color.White, fontSize = 16.sp, fontFamily = ytFont()),
                cursorBrush = SolidColor(Color.White),
                decorationBox = { field ->
                    Column {
                        Box(Modifier.padding(bottom = 6.dp)) {
                            if (name.isEmpty()) Text("Title", color = YtGrey, fontSize = 16.sp)
                            field()
                        }
                        Box(Modifier.fillMaxWidth().height(1.dp).background(Color.White))
                    }
                },
            )
        },
        confirmButton = { TextButton(onClick = { onDone(name.trim().takeIf { it.isNotEmpty() }) }) { Text("Create") } },
        dismissButton = { TextButton(onClick = { onDone(null) }) { Text("Cancel") } },
    )
}
