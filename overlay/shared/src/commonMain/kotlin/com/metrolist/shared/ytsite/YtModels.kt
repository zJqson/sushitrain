package com.metrolist.shared.ytsite

/** One video as the normal YouTube site lists it (home, search, channel, "up next"). */
data class YtVideo(
    val id: String,
    val title: String,
    val thumbnail: String? = null,
    val channelName: String = "",
    val channelId: String? = null,
    val channelAvatar: String? = null,
    val viewsText: String = "",
    val ageText: String = "",
    val durationText: String = "",
    val durationSeconds: Long? = null,
    val isLive: Boolean = false,
    /** How much of it was watched before, 0..1. */
    val watched: Float = 0f,
)

data class YtPage(
    val videos: List<YtVideo>,
    val continuation: String? = null,
    /** Only on the first page of a channel. */
    val channel: YtChannelInfo? = null,
    /** The topic chips above the home feed (its first page carries them). */
    val chips: List<YtFilterChip> = emptyList(),
    /** Shorts are not listed with the videos; the Subscriptions "Shorts" chip shows them. */
    val shorts: List<YtVideo> = emptyList(),
    /** A playlist page's "5,000 videos". */
    val countText: String = "",
    /** Channel hero cards returned in search results (e.g. searching "veritasium"). */
    val channels: List<YtChannelResult> = emptyList(),
)

/** A channel card shown in search results. */
data class YtChannelResult(
    val id: String,
    val name: String,
    val avatar: String? = null,
    val handle: String = "",
    val subscribersText: String = "",
    val description: String = "",
    val verified: Boolean = false,
    val subscribed: Boolean = false,
)

/** One topic chip ("All", "Music", "Gaming" ...); [token] loads its list (null = the plain feed). */
data class YtFilterChip(
    val label: String,
    val token: String? = null,
    val selected: Boolean = false,
)

/** The signed-in account as the You tab shows it. */
data class YtAccount(
    val name: String,
    val handle: String = "",
    val avatar: String? = null,
)

/** A channel in the strip above Subscriptions. */
data class YtChannelTile(
    val id: String,
    val name: String,
    val avatar: String? = null,
    /** "@handle" (the "All subscriptions" page). */
    val handle: String = "",
)

/** A playlist tile on the You page. */
data class YtPlaylist(
    val id: String,
    val title: String,
    val thumbnail: String? = null,
    val countText: String = "",
    val detail: String = "",
)

/** One row of the Notifications tab. */
data class YtNotification(
    val text: String,
    val ageText: String = "",
    val videoId: String? = null,
    val thumbnail: String? = null,
    val avatar: String? = null,
    val unread: Boolean = false,
)

data class YtChannelInfo(
    val name: String,
    val avatar: String? = null,
    val banner: String? = null,
    val handle: String = "",
    val subscribersText: String = "",
    val videosText: String = "",
    val description: String = "",
    val subscribed: Boolean = false,
)

data class YtComment(
    val author: String,
    val avatar: String? = null,
    val text: String,
    val ageText: String = "",
    val likesText: String = "",
    val replyCount: String = "",
    /** Loads this comment's replies ("12 replies"). */
    val replyToken: String? = null,
    /** Stable YouTube comment key when present (keeps reply state tied to the comment, not list index). */
    val key: String = "",
)

data class YtComments(
    val comments: List<YtComment>,
    val continuation: String? = null,
    /** The first page carries the "Top" / "Newest" choices. */
    val topToken: String? = null,
    val newestToken: String? = null,
)

/** The watch page of one video: what YouTube shows under the player, plus the "up next" list. */
data class YtWatchInfo(
    val videoId: String,
    val title: String = "",
    val viewsText: String = "",
    val dateText: String = "",
    /** "59,474,792 views" and "Dec 31, 2021" for the description sheet. */
    val viewsFull: String = "",
    val dateFull: String = "",
    val likeText: String = "",
    val channelName: String = "",
    val channelId: String? = null,
    val channelAvatar: String? = null,
    val subscriberText: String = "",
    val subscribed: Boolean = false,
    val description: String = "",
    val related: List<YtVideo> = emptyList(),
    val relatedContinuation: String? = null,
    val channelHandle: String = "",
    val channelVerified: Boolean = false,
    val commentCountText: String = "",
    val commentsToken: String? = null,
    /** "LIKE", "DISLIKE" or empty (only known when signed in). */
    val likeStatus: String = "",
)
