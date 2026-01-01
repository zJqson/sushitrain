package com.metrolist.shared.ytsite

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.ui.icons.MetrolistIcons
import com.metrolist.shared.ui.navigation.NavigationBackHandler
import com.metrolist.shared.ui.playback.LocalPlaybackController
import com.metrolist.shared.ui.playback.PlaybackController
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

internal enum class YtTab { HOME, SUBSCRIPTIONS, YOU }

internal enum class YtYouList { HISTORY, LIKED, DOWNLOADS, FILES }

internal sealed interface YtRoute {
    data object Search : YtRoute

    data class Watch(
        val videoId: String,
    ) : YtRoute

    data class Channel(
        val id: String,
        val name: String,
    ) : YtRoute
}

/** Everything the YouTube screens remember while the app runs (so switching to Music and back loses nothing). */
@Stable
internal class YtShellState(
    scope: CoroutineScope,
    val repository: YtRepository,
    val downloads: YtDownloads = YtDownloads(),
    val localFiles: YtLocalFiles? = null,
    val colour: YtColour = YtColour(null),
    val saver: YtVideoSaver? = null,
) {
    var visible by mutableStateOf(true)
    internal var tab by mutableStateOf(YtTab.HOME)
    internal val stack = mutableStateListOf<YtRoute>()
    val session = YtSession()
    val home = YtFeed(scope, repository, YtSource.Home)
    val subscriptions = YtFeed(scope, repository, YtSource.Subscriptions)
    val you = YtFeed(scope, repository, YtSource.History)
    val search = YtFeed(scope, repository, YtSource.Search(""))
    var searchText by mutableStateOf("")
    var fullscreen by mutableStateOf(false)
    var dismissedSongId by mutableStateOf<String?>(null)
    var loggedIn by mutableStateOf(repository.isLoggedIn())
    internal var youList by mutableStateOf(if (repository.isLoggedIn()) YtYouList.HISTORY else YtYouList.DOWNLOADS)
    var saved by mutableStateOf<List<YtVideo>>(emptyList())
    val homeList = LazyListState()
    val subscriptionsList = LazyListState()
    val youScroll = LazyListState()
    val savedScroll = LazyListState()
    val filesScroll = LazyListState()
    val searchList = LazyListState()
    private val channelFeeds = HashMap<String, Pair<YtFeed, LazyListState>>()
    private val feedScope = scope

    fun channel(
        id: String,
        name: String,
    ): Pair<YtFeed, LazyListState> = channelFeeds.getOrPut(id) { YtFeed(feedScope, repository, YtSource.Channel(id, name)) to LazyListState() }

    fun back() {
        if (fullscreen) {
            fullscreen = false
        } else if (stack.isNotEmpty()) {
            stack.removeAt(stack.lastIndex)
        }
    }
}

/**
 * Draws the YouTube screens over the app's own screens (which stay alive underneath: playback, sign-in and settings are
 * theirs). "Music" hides them; a small "YouTube" button brings them back.
 */
@Composable
internal fun YtOverlayHost(
    playbackController: PlaybackController,
    onSignIn: () -> Unit,
    onShare: (String) -> Unit,
    downloads: YtDownloads,
    localFiles: YtLocalFiles? = rememberYtLocalFiles(),
    saver: YtVideoSaver? = rememberYtVideoSaver(),
    content: @Composable () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val state = remember { YtShellState(scope, YtRepository(), downloads, localFiles, YtColour(ytPcAddress()?.let { YtHttpColourSource(it) }), saver) }
    Box(Modifier.fillMaxSize()) {
        content()
        // The first-run pages of the app must stay usable.
        if (Settings.shared.iosOnboardingComplete) {
            if (state.visible) {
                CompositionLocalProvider(LocalPlaybackController provides playbackController, LocalYtShare provides onShare) {
                    YtShell(state, playbackController, onSignIn = {
                        state.visible = false
                        onSignIn()
                    })
                }
            } else {
                YtReturnButton(Modifier.align(Alignment.TopCenter)) { state.visible = true }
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
    val player by controller.presentationState.collectAsState(initial = controller.state.value)
    val top = state.stack.lastOrNull()
    LaunchedEffect(state) {
        state.downloads.saved.collect { list ->
            // a saved copy knows less (no views, no channel picture): never overwrite what the site told us
            state.session.remember(list.filterNot { state.session.knows(it.id) })
            state.saved = list
        }
    }
    // Signing in (or out) on the app's own pages changes every list.
    LaunchedEffect(state.visible) {
        val now = state.repository.isLoggedIn()
        if (now != state.loggedIn) {
            state.loggedIn = now
            state.youList = if (now) YtYouList.HISTORY else YtYouList.DOWNLOADS
            state.home.refresh()
            state.subscriptions.refresh()
            state.you.refresh()
        }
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
    NavigationBackHandler(enabled = top != null || state.fullscreen, onBack = { state.back() })

    fun open(video: YtVideo) {
        state.session.remember(listOf(video))
        state.dismissedSongId = null
        // The player only shows a picture when this setting is on.
        Settings.shared.musicVideoPlaybackEnabled = true
        if (controller.state.value.currentSong?.id != video.id) {
            val item = video.toSongItem()
            controller.play(item, listOf(item))
        } else {
            controller.resumePlayback()
        }
        if (!state.session.audioOnly) controller.setVideoMode(true)
        if (state.stack.lastOrNull() != YtRoute.Watch(video.id)) state.stack.add(YtRoute.Watch(video.id))
    }

    fun openChannel(
        id: String?,
        name: String,
    ) {
        if (!id.isNullOrEmpty()) state.stack.add(YtRoute.Channel(id, name))
    }

    val savedVideos = state.saver?.saved?.collectAsState()?.value.orEmpty()
    YtTheme {
        CompositionLocalProvider(LocalYtDownloadedIds provides savedVideos.mapTo(HashSet()) { it.video.id }) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
        // a phone held sideways shows a video full screen, as YouTube does
        val fullscreen = state.fullscreen || (maxWidth > maxHeight && top is YtRoute.Watch)
        Box(Modifier.fillMaxSize().background(if (fullscreen) Color.Black else YtBlack).pointerInput(Unit) { detectTapGestures { } }) {
            Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    when (top) {
                        null ->
                            when (state.tab) {
                                YtTab.HOME -> YtFeedPage(state, state.home, state.homeList, ::open, ::openChannel, onSignIn)
                                YtTab.SUBSCRIPTIONS ->
                                    YtFeedPage(state, state.subscriptions, state.subscriptionsList, ::open, ::openChannel, onSignIn)
                                YtTab.YOU ->
                                    YtYouPage(state, ::open, ::openChannel, onSignIn) { file ->
                                        // one sound at a time: the music stops for a file of the folder
                                        if (player.isPlaying) controller.togglePlayPause()
                                        state.localFiles?.play?.invoke(file)
                                    }
                            }

                        YtRoute.Search -> YtSearchPage(state, ::open, ::openChannel)

                        is YtRoute.Watch ->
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
                                    state.youList = YtYouList.DOWNLOADS
                                },
                                colour = state.colour,
                            )

                        is YtRoute.Channel -> YtChannelPage(state, top, ::open, onSignIn)
                    }
                }
                val song = player.currentSong
                if (!fullscreen && song != null && top !is YtRoute.Watch && state.dismissedSongId != song.id) {
                    YtMiniPlayer(
                        thumbnail = song.thumbnail,
                        title = song.title,
                        channel = song.artists.joinToString { it.name },
                        isPlaying = player.isPlaying,
                        onClick = {
                            val known = state.session.find(song.id)
                            if (known != null) state.stack.add(YtRoute.Watch(known.id)) else state.visible = false
                        },
                        onToggle = { controller.togglePlayPause() },
                        onClose = {
                            controller.pausePlayback()
                            state.dismissedSongId = song.id
                        },
                    )
                }
                if (!fullscreen && top !is YtRoute.Watch) {
                    YtBottomBar(
                        state = state,
                        onMusic = { state.visible = false },
                    )
                }
            }
        }
        }
        }
    }
}

@Composable
private fun YtTopBar(onSearch: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().height(52.dp).padding(start = 12.dp, end = 4.dp)) {
        YtLogo()
        Spacer(Modifier.weight(1f))
        IconButton(onClick = onSearch) {
            Icon(MetrolistIcons.Outlined.Search, contentDescription = "Search", tint = Color.White)
        }
    }
}

@Composable
private fun YtFeedPage(
    state: YtShellState,
    feed: YtFeed,
    listState: LazyListState,
    onOpen: (YtVideo) -> Unit,
    onChannel: (String?, String) -> Unit,
    onSignIn: () -> Unit,
) {
    Column(Modifier.fillMaxSize()) {
        YtTopBar(onSearch = { state.stack.add(YtRoute.Search) })
        YtVideoList(
            feed = feed,
            listState = listState,
            onOpen = onOpen,
            onChannel = { onChannel(it.channelId, it.channelName) },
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
private fun YtYouPage(
    state: YtShellState,
    onOpen: (YtVideo) -> Unit,
    onChannel: (String?, String) -> Unit,
    onSignIn: () -> Unit,
    onPlayFile: (YtLocalFile) -> Unit,
) {
    fun choose(list: YtYouList) {
        state.youList = list
        if (state.loggedIn) {
            if (list == YtYouList.HISTORY) state.you.show(YtSource.History)
            if (list == YtYouList.LIKED) state.you.show(YtSource.Liked)
        }
    }
    Column(Modifier.fillMaxSize()) {
        YtTopBar(onSearch = { state.stack.add(YtRoute.Search) })
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 6.dp),
        ) {
            YtChipButton("History", selected = state.youList == YtYouList.HISTORY) { choose(YtYouList.HISTORY) }
            YtChipButton("Liked videos", selected = state.youList == YtYouList.LIKED) { choose(YtYouList.LIKED) }
            YtChipButton("Downloads", selected = state.youList == YtYouList.DOWNLOADS) { choose(YtYouList.DOWNLOADS) }
            if (state.localFiles != null) {
                YtChipButton("Files", selected = state.youList == YtYouList.FILES) { choose(YtYouList.FILES) }
            }
        }
        when {
            state.youList == YtYouList.DOWNLOADS ->
                YtSavedList(state.saved, state.savedScroll, onOpen, state.saver) { choose(YtYouList.DOWNLOADS) }
            state.youList == YtYouList.FILES -> state.localFiles?.let { YtFilesList(it, state.filesScroll, onPlayFile) }
            !state.loggedIn -> YtSignInCard(onSignIn)
            else ->
                YtVideoList(
                    feed = state.you,
                    listState = state.youScroll,
                    onOpen = onOpen,
                    onChannel = { onChannel(it.channelId, it.channelName) },
                    emptyContent = { Text("Nothing here yet.", color = YtGrey, modifier = Modifier.padding(24.dp)) },
                )
        }
    }
}

@Composable
private fun YtSearchPage(
    state: YtShellState,
    onOpen: (YtVideo) -> Unit,
    onChannel: (String?, String) -> Unit,
) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        if (state.searchText.isEmpty()) focus.requestFocus()
    }
    Column(Modifier.fillMaxSize()) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(end = 12.dp)) {
            IconButton(onClick = { state.back() }) {
                Icon(MetrolistIcons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = Color.White)
            }
            // YouTube's search box: a filled dark pill
            BasicTextField(
                value = state.searchText,
                onValueChange = { state.searchText = it },
                singleLine = true,
                textStyle = TextStyle(color = Color.White, fontSize = 16.sp),
                cursorBrush = SolidColor(Color.White),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions =
                    KeyboardActions(onSearch = {
                        val query = state.searchText.trim()
                        if (query.isNotEmpty()) state.search.show(YtSource.Search(query))
                    }),
                modifier = Modifier.weight(1f).focusRequester(focus),
                decorationBox = { field ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.height(40.dp).clip(RoundedCornerShape(20.dp)).background(YtChip).padding(start = 16.dp, end = 4.dp),
                    ) {
                        Box(Modifier.weight(1f)) {
                            if (state.searchText.isEmpty()) Text("Search YouTube", color = YtGrey, fontSize = 16.sp)
                            field()
                        }
                        if (state.searchText.isNotEmpty()) {
                            Box(Modifier.size(32.dp).clip(CircleShape).clickable { state.searchText = "" }, contentAlignment = Alignment.Center) {
                                Icon(MetrolistIcons.Outlined.Close, contentDescription = "Clear", tint = Color.White, modifier = Modifier.size(20.dp))
                            }
                        }
                    }
                },
            )
        }
        val query = (state.search.source as? YtSource.Search)?.query.orEmpty()
        if (query.isNotEmpty()) {
            YtVideoList(
                feed = state.search,
                listState = state.searchList,
                onOpen = onOpen,
                onChannel = { onChannel(it.channelId, it.channelName) },
                emptyContent = { Text("No results.", color = YtGrey, modifier = Modifier.padding(24.dp)) },
            )
        }
    }
}

@Composable
private fun YtChannelPage(
    state: YtShellState,
    route: YtRoute.Channel,
    onOpen: (YtVideo) -> Unit,
    onSignIn: () -> Unit,
) {
    val (feed, listState) = state.channel(route.id, route.name)
    val channel = feed.channel
    Column(Modifier.fillMaxSize()) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().height(52.dp).padding(end = 4.dp)) {
            IconButton(onClick = { state.back() }) {
                Icon(MetrolistIcons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = Color.White)
            }
            Spacer(Modifier.weight(1f))
            IconButton(onClick = { state.stack.add(YtRoute.Search) }) {
                Icon(MetrolistIcons.Outlined.Search, contentDescription = "Search", tint = Color.White)
            }
        }
        val name = channel?.name?.ifEmpty { null } ?: route.name
        YtVideoList(
            feed = feed,
            listState = listState,
            // a channel list carries no channel name of its own: keep the page's for the watch page
            onOpen = {
                onOpen(
                    it.copy(
                        channelName = it.channelName.ifEmpty { name },
                        channelId = it.channelId ?: route.id,
                        channelAvatar = it.channelAvatar ?: channel?.avatar,
                    ),
                )
            },
            onChannel = {},
            compact = true,
            header = { YtChannelHeader(state, route.id, name, channel, feed.videos, onSignIn) },
            emptyContent = { Text("No videos.", color = YtGrey, modifier = Modifier.padding(24.dp)) },
        )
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
    onSignIn: () -> Unit,
) {
    var subscribed by remember(channelId, channel?.subscribed) { mutableStateOf(channel?.subscribed == true) }
    var more by remember(channelId) { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    Column(Modifier.fillMaxWidth()) {
        val banner = channel?.banner
        if (banner != null) {
            AsyncImage(
                model = banner,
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
        Box(
            contentAlignment = Alignment.Center,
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
                        } else {
                            val before = subscribed
                            subscribed = !before
                            scope.launch {
                                try {
                                    state.repository.setSubscribed(channelId, !before)
                                } catch (cancelled: CancellationException) {
                                    throw cancelled
                                } catch (_: Throwable) {
                                    subscribed = before
                                }
                            }
                        }
                    },
        ) {
            Text(if (subscribed) "Subscribed" else "Subscribe", color = if (subscribed) YtWhite else YtBlack, fontSize = 14.sp, fontWeight = FontWeight.Medium)
        }
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(end = 16.dp)) {
            Column(Modifier.padding(start = 16.dp, top = 8.dp, bottom = 12.dp).width(IntrinsicSize.Max)) {
                Text("Videos", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                Box(Modifier.padding(top = 6.dp).fillMaxWidth().height(3.dp).background(Color.White))
            }
            Spacer(Modifier.weight(1f))
            val save = state.downloads.save
            if (save != null && videos.isNotEmpty()) {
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
private fun YtMiniPlayer(
    thumbnail: String?,
    title: String,
    channel: String,
    isPlaying: Boolean,
    onClick: () -> Unit,
    onToggle: () -> Unit,
    onClose: () -> Unit,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().background(YtCard).clickable(onClick = onClick),
    ) {
        AsyncImage(
            model = thumbnail,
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

@Composable
private fun YtBottomBar(
    state: YtShellState,
    onMusic: () -> Unit,
) {
    fun select(tab: YtTab) {
        val again = state.stack.isEmpty() && state.tab == tab
        state.stack.clear()
        state.tab = tab
        // tapping the open tab again refreshes it, as in the YouTube app
        if (again) {
            when (tab) {
                YtTab.HOME -> state.home.refresh()
                YtTab.SUBSCRIPTIONS -> state.subscriptions.refresh()
                YtTab.YOU -> state.you.refresh()
            }
        }
    }
    Row(Modifier.fillMaxWidth().background(YtBlack).height(54.dp)) {
        val onTop = state.stack.isEmpty()
        val home = onTop && state.tab == YtTab.HOME
        val subscriptions = onTop && state.tab == YtTab.SUBSCRIPTIONS
        val you = onTop && state.tab == YtTab.YOU
        YtBottomItem("Home", if (home) MetrolistIcons.Filled.Home else MetrolistIcons.Outlined.Home, home) { select(YtTab.HOME) }
        YtBottomItem("Subscriptions", if (subscriptions) MetrolistIcons.Filled.SmartDisplay else MetrolistIcons.Outlined.SmartDisplay, subscriptions) {
            select(YtTab.SUBSCRIPTIONS)
        }
        YtBottomItem("You", if (you) MetrolistIcons.Filled.AccountCircle else MetrolistIcons.Outlined.AccountCircle, you) { select(YtTab.YOU) }
        YtBottomItem("Music", MetrolistIcons.Outlined.MusicNote, false, onMusic)
    }
}

@Composable
private fun RowScope.YtBottomItem(
    label: String,
    icon: ImageVector,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
        modifier = Modifier.weight(1f).height(54.dp).clickable(onClick = onClick),
    ) {
        Icon(icon, contentDescription = label, tint = if (selected) Color.White else YtGrey, modifier = Modifier.size(24.dp))
        Text(label, color = if (selected) Color.White else YtGrey, fontSize = 10.sp, fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal)
    }
}
