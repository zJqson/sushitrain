package com.metrolist.shared.ytsite

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * Reads YouTube's (WEB client) JSON. The site changes its layout often, so this does not follow one fixed path: it walks the
 * whole answer in document order and picks every video-like item it knows (`videoRenderer` and friends, and the newer
 * `lockupViewModel`), skipping Shorts. A list that carries none of them simply gives no videos.
 */
object YtParser {
    private val rendererKeys = setOf("videoRenderer", "compactVideoRenderer", "gridVideoRenderer", "playlistVideoRenderer")
    private val durationPattern = Regex("""^\d{1,3}(:\d{2}){1,2}$""")

    fun parsePage(root: JsonElement): YtPage {
        val videos = LinkedHashMap<String, YtVideo>()
        val shorts = LinkedHashMap<String, YtVideo>()
        val channels = LinkedHashMap<String, YtChannelResult>()
        var continuation: String? = null

        fun short(video: YtVideo?) {
            if (video != null) shorts.getOrPut(video.id) { video }
        }
        walk(root) { key, value ->
            when {
                key in rendererKeys -> {
                    fromRenderer(value)?.let { videos.getOrPut(it.id) { it } }
                    true
                }

                key == "channelRenderer" -> {
                    fromChannelResult(value)?.let { channels.getOrPut(it.id) { it } }
                    true
                }

                key == "lockupViewModel" -> {
                    fromLockup(value)?.let { videos.getOrPut(it.id) { it } }
                    true
                }

                key == "continuationItemRenderer" || key == "continuationItemViewModel" -> {
                    continuationToken(value)?.let { continuation = it }
                    true
                }

                // Shorts are not listed with the videos (they are only kept for the Subscriptions "Shorts" chip).
                key == "shortsLockupViewModel" -> {
                    short(fromShortLockup(value))
                    true
                }

                key == "reelItemRenderer" -> {
                    short(fromReelItem(value))
                    true
                }

                key == "reelShelfRenderer" -> {
                    // looked into separately: its own "more" token must not replace the feed's
                    walk(value) { inner, item ->
                        when (inner) {
                            "shortsLockupViewModel" -> {
                                short(fromShortLockup(item))
                                true
                            }
                            "reelItemRenderer" -> {
                                short(fromReelItem(item))
                                true
                            }
                            else -> false
                        }
                    }
                    true
                }

                else -> false
            }
        }
        return YtPage(videos.values.toList(), continuation, shorts = shorts.values.toList(), channels = channels.values.toList())
    }

    private fun fromChannelResult(value: JsonElement): YtChannelResult? {
        val id = value.at("channelId").string() ?: return null
        val name = text(value.at("title"))
        if (name.isEmpty()) return null
        val subField = text(value.at("subscriberCountText"))
        val countField = text(value.at("videoCountText"))
        // YouTube puts @handle in subscriberCountText and "21.5M subscribers" in videoCountText on some search layouts.
        val handle =
            subField.takeIf { it.startsWith("@") }
                ?: countField.takeIf { it.startsWith("@") }
                ?: value.at("navigationEndpoint", "browseEndpoint", "canonicalBaseUrl").string()
                    ?.removePrefix("/")
                    ?.takeIf { it.startsWith("@") }
                    .orEmpty()
        val subscribers =
            listOf(countField, subField).firstOrNull { it.contains("subscriber", ignoreCase = true) }.orEmpty()
        val verified =
            (value.at("ownerBadges") as? JsonArray)?.any {
                it.at("metadataBadgeRenderer", "style").string()?.contains("VERIFIED") == true
            } == true
        return YtChannelResult(
            id = id,
            name = name,
            avatar = bestImage(value.at("thumbnail")),
            handle = handle,
            subscribersText = subscribers,
            description = text(value.at("descriptionSnippet")),
            verified = verified,
            subscribed = value.at("subscriptionButton", "subscribed").isTrue(),
        )
    }

    private fun fromShortLockup(lockup: JsonElement): YtVideo? {
        val id = lockup.at("onTap", "innertubeCommand", "reelWatchEndpoint", "videoId").string() ?: return null
        return YtVideo(
            id = id,
            title = lockup.at("overlayMetadata", "primaryText", "content").string().orEmpty(),
            thumbnail = bestImage(lockup.at("thumbnail")) ?: bestImage(lockup.at("thumbnailViewModel", "thumbnailViewModel", "image")),
            viewsText = lockup.at("overlayMetadata", "secondaryText", "content").string().orEmpty(),
        )
    }

    private fun fromReelItem(item: JsonElement): YtVideo? {
        val id = item.at("videoId").string() ?: return null
        return YtVideo(id = id, title = text(item.at("headline")), thumbnail = bestImage(item.at("thumbnail")), viewsText = text(item.at("viewCountText")))
    }

    /** The topic chips above a feed (the old chip bar and the newer one). */
    fun parseChips(root: JsonElement): List<YtFilterChip> {
        val chips = ArrayList<YtFilterChip>()
        walk(root) { key, value ->
            when (key) {
                "chipCloudChipRenderer" -> {
                    val label = text(value.at("text"))
                    if (label.isNotEmpty()) {
                        chips.add(YtFilterChip(label, value.at("navigationEndpoint", "continuationCommand", "token").string(), value.at("isSelected").isTrue()))
                    }
                    true
                }

                "chipViewModel" -> {
                    val label = value.at("text").string().orEmpty()
                    if (label.isNotEmpty()) {
                        val token = value.at("tapCommand", "innertubeCommand", "continuationCommand", "token").string()
                        chips.add(YtFilterChip(label, token, value.at("selected").isTrue()))
                    }
                    true
                }

                else -> false
            }
        }
        return chips.distinctBy { it.label }
    }

    /** The subscribed channels ("Manage subscriptions" page), and the token for more of them. */
    fun parseChannels(root: JsonElement): Pair<List<YtChannelTile>, String?> {
        val channels = LinkedHashMap<String, YtChannelTile>()
        var continuation: String? = null
        walk(root) { key, value ->
            when (key) {
                "channelRenderer", "gridChannelRenderer" -> {
                    val id = value.at("channelId").string()
                    if (id != null) {
                        channels.getOrPut(id) {
                            // YouTube puts the @handle where the subscriber count used to be
                            val handle = text(value.at("subscriberCountText")).takeIf { it.startsWith("@") }.orEmpty()
                            YtChannelTile(id, text(value.at("title")), bestImage(value.at("thumbnail")), handle)
                        }
                    }
                    true
                }

                "continuationItemRenderer" -> {
                    continuationToken(value)?.let { continuation = it }
                    true
                }

                else -> false
            }
        }
        return channels.values.toList() to continuation
    }

    /** The account's playlists (the newer `lockupViewModel` tiles and the older renderers). */
    fun parsePlaylists(root: JsonElement): List<YtPlaylist> {
        val playlists = LinkedHashMap<String, YtPlaylist>()
        walk(root) { key, value ->
            when (key) {
                "lockupViewModel" -> {
                    val id = value.at("contentId").string()
                    val meta = value.at("metadata", "lockupMetadataViewModel")
                    val title = meta.at("title", "content").string().orEmpty()
                    if (id != null && title.isNotEmpty() && value.at("contentType").string()?.endsWith("PLAYLIST") == true) {
                        val picture = value.at("contentImage", "collectionThumbnailViewModel", "primaryThumbnail", "thumbnailViewModel")
                        val rows = meta.at("metadata", "contentMetadataViewModel", "metadataRows") as? JsonArray
                        val detail =
                            (rows?.firstOrNull().at("metadataParts") as? JsonArray)
                                ?.mapNotNull { it.at("text", "content").string() }
                                ?.joinToString(" · ")
                                .orEmpty()
                        playlists.getOrPut(id) {
                            YtPlaylist(
                                id = id,
                                title = title,
                                thumbnail = bestImage(picture.at("image")),
                                countText = findFirst(picture, "thumbnailBadgeViewModel").at("text").string().orEmpty(),
                                detail = detail,
                            )
                        }
                    }
                    true
                }

                "gridPlaylistRenderer", "playlistRenderer" -> {
                    val id = value.at("playlistId").string()
                    if (id != null) {
                        playlists.getOrPut(id) {
                            YtPlaylist(
                                id = id,
                                title = text(value.at("title")),
                                thumbnail = bestImage(value.at("thumbnail")) ?: bestImage((value.at("thumbnails") as? JsonArray)?.firstOrNull()),
                                countText = text(value.at("videoCountShortText")).ifEmpty { text(value.at("videoCountText")) },
                            )
                        }
                    }
                    true
                }

                else -> false
            }
        }
        return playlists.values.toList()
    }

    /** The notification menu (a list of `notificationRenderer`s); Shorts are left out. */
    fun parseNotifications(root: JsonElement): List<YtNotification> {
        val list = ArrayList<YtNotification>()
        walk(root) { key, value ->
            if (key != "notificationRenderer") return@walk false
            val target = value.at("navigationEndpoint")
            val message = text(value.at("shortMessage"))
            if (message.isNotEmpty() && findFirst(target, "reelWatchEndpoint") == null) {
                list.add(
                    YtNotification(
                        text = message,
                        ageText = text(value.at("sentTimeText")),
                        videoId = findFirst(target, "watchEndpoint").at("videoId").string(),
                        thumbnail = bestImage(value.at("videoThumbnail")),
                        avatar = bestImage(value.at("thumbnail")),
                        unread = value.at("read") != null && !value.at("read").isTrue(),
                    ),
                )
            }
            true
        }
        return list
    }

    /** The first channel link of the account menu is "Your channel". */
    fun parseOwnChannelId(root: JsonElement): String? {
        var found: String? = null
        walk(root) { key, value ->
            if (found == null && key == "browseEndpoint") found = value.at("browseId").string()?.takeIf { it.startsWith("UC") }
            found != null
        }
        return found
    }

    /** "5,000 videos" from a playlist page's header. */
    fun parseVideoCount(root: JsonElement): String {
        findFirst(root, "numVideosText")?.let { return text(it) }
        var found = ""
        val count = Regex("""^[\d,.]+ videos?$""")
        walk(root) { key, value ->
            if (found.isEmpty() && key == "content") value.string()?.takeIf { count.matches(it) }?.let { found = it }
            found.isNotEmpty()
        }
        return found
    }

    /** The number of new notifications. */
    fun parseUnseenCount(root: JsonElement): Int {
        var found: Int? = null
        walk(root) { key, value ->
            if (found == null && (key == "unreadCount" || key == "unseenCount")) found = (value as? JsonPrimitive)?.content?.toIntOrNull()
            found != null
        }
        return found ?: 0
    }

    private fun JsonElement?.isTrue(): Boolean = (this as? JsonPrimitive)?.content == "true"

    fun parseWatch(
        root: JsonElement,
        videoId: String,
    ): YtWatchInfo {
        val results = root.at("contents", "twoColumnWatchNextResults")
        val primary = findFirst(results.at("results"), "videoPrimaryInfoRenderer")
        val secondary = findFirst(results.at("results"), "videoSecondaryInfoRenderer")
        val owner = secondary.at("owner", "videoOwnerRenderer")
        val related = results.at("secondaryResults")?.let(::parsePage) ?: YtPage(emptyList())
        return YtWatchInfo(
            videoId = videoId,
            title = text(primary.at("title")),
            viewsText =
                text(primary.at("viewCount", "videoViewCountRenderer", "shortViewCount")).ifEmpty {
                    text(primary.at("viewCount", "videoViewCountRenderer", "viewCount"))
                },
            dateText = text(primary.at("relativeDateText")).ifEmpty { text(primary.at("dateText")) },
            viewsFull = text(primary.at("viewCount", "videoViewCountRenderer", "viewCount")),
            dateFull = text(primary.at("dateText")),
            likeText = likeText(primary),
            channelName = text(owner.at("title")),
            channelId = browseId(owner.at("navigationEndpoint")) ?: browseId(owner.at("title")),
            channelAvatar = bestImage(owner.at("thumbnail")),
            subscriberText = text(owner.at("subscriberCountText")),
            subscribed = (secondary.at("subscribeButton", "subscribeButtonRenderer", "subscribed") as? JsonPrimitive)?.content == "true",
            description = secondary.at("attributedDescription", "content").string().orEmpty(),
            related = related.videos.filter { it.id != videoId },
            relatedContinuation = related.continuation,
            channelHandle =
                owner.at("navigationEndpoint", "browseEndpoint", "canonicalBaseUrl").string()
                    ?.removePrefix("/")
                    ?.takeIf { it.startsWith("@") }
                    .orEmpty(),
            channelVerified =
                (owner.at("badges") as? JsonArray)?.any {
                    it.at("metadataBadgeRenderer", "style").string()?.contains("VERIFIED") == true
                } == true,
            commentCountText = commentCount(root),
            commentsToken = commentsToken(results.at("results", "results", "contents")),
            likeStatus =
                findFirst(root.at("frameworkUpdates"), "likeStatusEntity").at("likeStatus").string()
                    ?.takeIf { it == "LIKE" || it == "DISLIKE" }
                    .orEmpty(),
        )
    }

    private fun commentCount(root: JsonElement): String {
        val panels = root.at("engagementPanels") as? JsonArray ?: return ""
        val panel =
            panels
                .mapNotNull { it.at("engagementPanelSectionListRenderer") }
                .firstOrNull { it.at("panelIdentifier").string() == "engagement-panel-comments-section" }
        return text(panel.at("header", "engagementPanelTitleHeaderRenderer", "contextualInfo"))
    }

    private fun commentsToken(rows: JsonElement?): String? {
        val section =
            (rows as? JsonArray)
                ?.mapNotNull { it.at("itemSectionRenderer") }
                ?.firstOrNull { it.at("sectionIdentifier").string() == "comment-item-section" }
                ?: return null
        return continuationToken(findFirst(section, "continuationItemRenderer") ?: return null)
    }

    /** The answer to the comments token: the threads name their comment by key, the texts are in frameworkUpdates. */
    fun parseComments(root: JsonElement): YtComments {
        val byKey = HashMap<String, JsonElement>()
        (root.at("frameworkUpdates", "entityBatchUpdate", "mutations") as? JsonArray)?.forEach { mutation ->
            val entity = mutation.at("payload", "commentEntityPayload") ?: return@forEach
            val key = entity.at("key").string() ?: return@forEach
            byKey[key] = entity
        }
        val order = ArrayList<String>()
        val replyTokens = HashMap<String, String>()
        var next: String? = null
        var top: String? = null
        var newest: String? = null
        (root.at("onResponseReceivedEndpoints") as? JsonArray)?.forEach { endpoint ->
            val command = endpoint.at("reloadContinuationItemsCommand") ?: endpoint.at("appendContinuationItemsAction")
            (command.at("continuationItems") as? JsonArray)?.forEach { item ->
                val thread = item.at("commentThreadRenderer")
                val reply = item.at("commentViewModel")
                val header = item.at("commentsHeaderRenderer")
                if (thread != null) {
                    findFirst(thread.at("commentViewModel"), "commentKey")?.string()?.let { key ->
                        order.add(key)
                        val replies = thread.at("replies", "commentRepliesRenderer", "contents") as? JsonArray
                        replies?.firstOrNull().at("continuationItemRenderer")?.let { continuationToken(it) }?.let { replyTokens[key] = it }
                    }
                } else if (reply != null) {
                    // the answer to a "replies" token lists the comments themselves
                    findFirst(reply, "commentKey")?.string()?.let { order.add(it) }
                } else if (header != null) {
                    val sorts = header.at("sortMenu", "sortFilterSubMenuRenderer", "subMenuItems") as? JsonArray
                    top = sorts?.getOrNull(0).at("serviceEndpoint", "continuationCommand", "token").string()
                    newest = sorts?.getOrNull(1).at("serviceEndpoint", "continuationCommand", "token").string()
                } else {
                    item.at("continuationItemRenderer")?.let { token -> continuationToken(token)?.let { next = it } }
                }
            }
        }
        val comments =
            order.mapNotNull { key ->
                val entity = byKey[key] ?: return@mapNotNull null
                val properties = entity.at("properties")
                val body = properties.at("content", "content").string() ?: return@mapNotNull null
                YtComment(
                    author = entity.at("author", "displayName").string().orEmpty(),
                    avatar = entity.at("author", "avatarThumbnailUrl").string(),
                    text = body,
                    ageText = properties.at("publishedTime").string().orEmpty(),
                    likesText = entity.at("toolbar", "likeCountNotliked").string().orEmpty(),
                    replyCount = entity.at("toolbar", "replyCount").string().orEmpty(),
                    replyToken = replyTokens[key],
                    key = key,
                )
            }
        return YtComments(comments, next, top, newest)
    }

    /** The suggestion service's answer: ["typed", ["suggestion", ...], ...]. */
    fun parseSuggestions(root: JsonElement): List<String> =
        ((root as? JsonArray)?.getOrNull(1) as? JsonArray)?.mapNotNull { it.string() }.orEmpty()

    /** The header of a channel page (null on the following pages, which carry none). */
    fun parseChannel(root: JsonElement): YtChannelInfo? {
        val header = root.at("header", "pageHeaderRenderer") ?: return null
        val model = header.at("content", "pageHeaderViewModel") ?: return null
        val parts =
            (model.at("metadata", "contentMetadataViewModel", "metadataRows") as? JsonArray)
                ?.flatMap { row -> (row.at("metadataParts") as? JsonArray)?.mapNotNull { it.at("text", "content").string() }.orEmpty() }
                .orEmpty()
        return YtChannelInfo(
            name = header.at("pageTitle").string().orEmpty(),
            avatar = bestImage(model.at("image", "decoratedAvatarViewModel", "avatar", "avatarViewModel", "image")),
            banner = bestImage(model.at("banner", "imageBannerViewModel", "image")),
            handle = parts.firstOrNull { it.startsWith("@") }.orEmpty(),
            subscribersText = parts.firstOrNull { it.endsWith("subscribers") || it.endsWith("subscriber") }.orEmpty(),
            videosText = parts.firstOrNull { it.endsWith("videos") || it.endsWith("video") }.orEmpty(),
            description = model.at("description", "descriptionPreviewViewModel", "description", "content").string().orEmpty(),
            subscribed = findFirst(root.at("frameworkUpdates"), "subscriptionStateEntity").at("subscribed").let { (it as? JsonPrimitive)?.content == "true" },
        )
    }

    // ------------------------------------------------------------------------------------------------------------------

    private fun fromRenderer(renderer: JsonElement): YtVideo? {
        val id = renderer.at("videoId").string() ?: return null
        val title = text(renderer.at("title"))
        if (title.isEmpty()) return null
        val byline = renderer.at("ownerText") ?: renderer.at("longBylineText") ?: renderer.at("shortBylineText")
        val duration = text(renderer.at("lengthText"))
        val badges = renderer.at("badges") as? JsonArray
        val live =
            badges?.any { it.at("metadataBadgeRenderer", "style").string() == "BADGE_STYLE_TYPE_LIVE_NOW" } == true ||
                findFirst(renderer.at("thumbnailOverlays"), "thumbnailOverlayTimeStatusRenderer").at("style").string() == "LIVE"
        return YtVideo(
            id = id,
            title = title,
            thumbnail = bestImage(renderer.at("thumbnail")),
            channelName = text(byline),
            channelId = browseId(byline),
            channelAvatar =
                bestImage(renderer.at("channelThumbnailSupportedRenderers", "channelThumbnailWithLinkRenderer", "thumbnail"))
                    ?: bestImage(renderer.at("channelThumbnail")),
            // a playlist row (Liked videos, a playlist) keeps "1.2M views • 3 years ago" in videoInfo
            viewsText =
                text(renderer.at("shortViewCountText"))
                    .ifEmpty { text(renderer.at("viewCountText")) }
                    .ifEmpty { text(renderer.at("videoInfo")) },
            ageText = text(renderer.at("publishedTimeText")),
            durationText = duration,
            durationSeconds = seconds(duration),
            isLive = live,
            watched = watchedShare(renderer.at("thumbnailOverlays")),
        )
    }

    private fun fromLockup(lockup: JsonElement): YtVideo? {
        if (lockup.at("contentType").string()?.endsWith("VIDEO") != true) return null
        val id = lockup.at("contentId").string() ?: return null
        val meta = lockup.at("metadata", "lockupMetadataViewModel")
        val title = meta.at("title", "content").string().orEmpty()
        if (title.isEmpty()) return null
        val image = lockup.at("contentImage")
        var duration = ""
        var live = false
        walk(image ?: JsonObject(emptyMap())) { key, value ->
            if (key == "thumbnailBadgeViewModel") {
                val badge = value.at("text").string().orEmpty()
                if (durationPattern.matches(badge)) duration = badge
                if (badge.equals("LIVE", ignoreCase = true)) live = true
                true
            } else {
                false
            }
        }
        // metadata rows: on the watch page [channel][views, age]; on a channel page only [views, age]
        val rows =
            (meta.at("metadata", "contentMetadataViewModel", "metadataRows") as? JsonArray)
                ?.map { row ->
                    (row.at("metadataParts") as? JsonArray)
                        ?.mapNotNull { part -> part.at("text", "content").string()?.let { countWord(it, part.at("accessibilityLabel").string()) } }
                        .orEmpty()
                }?.filter { it.isNotEmpty() }
                .orEmpty()
        val statRow = rows.lastOrNull { row -> row.size >= 2 } ?: rows.getOrNull(if (rows.size > 1) 1 else 0).orEmpty()
        val channelRow = if (rows.size > 1 && rows.first() !== statRow) rows.first() else emptyList()
        val avatar = meta.at("image", "decoratedAvatarViewModel")
        return YtVideo(
            id = id,
            title = title,
            thumbnail = bestImage(image.at("thumbnailViewModel", "image")),
            channelName = channelRow.firstOrNull().orEmpty(),
            channelId = browseId(avatar),
            channelAvatar = bestImage(avatar.at("avatar", "avatarViewModel", "image")),
            viewsText = statRow.getOrNull(0).orEmpty(),
            ageText = statRow.getOrNull(1).orEmpty(),
            durationText = duration,
            durationSeconds = seconds(duration),
            isLive = live,
            watched = watchedShare(image),
        )
    }

    /** How much of it was seen before: the red line YouTube draws under a watched video. */
    private fun watchedShare(overlays: JsonElement?): Float {
        val percent =
            findFirst(overlays, "thumbnailOverlayResumePlaybackRenderer").at("percentDurationWatched")
                ?: findFirst(overlays, "thumbnailOverlayProgressBarViewModel").at("startPercent")
        return ((percent as? JsonPrimitive)?.content?.toFloatOrNull() ?: 0f).coerceIn(0f, 100f) / 100f
    }

    /** The newer list writes "30K" with a play icon; the label says what it counts ("30 thousand views"). */
    private fun countWord(
        text: String,
        label: String?,
    ): String =
        when {
            label == null -> text
            label.endsWith("views") && !text.contains("view") -> "$text views"
            label.endsWith("watching") && !text.contains("watching") -> "$text watching"
            else -> text
        }

    private fun likeText(primary: JsonElement?): String {
        var result = ""
        walk(primary ?: return "") { _, value ->
            if (result.isEmpty() && value.at("iconName").string() == "LIKE") {
                result = value.at("title").string().orEmpty()
            }
            result.isNotEmpty()
        }
        return result
    }

    private fun continuationToken(item: JsonElement): String? =
        item.at("continuationEndpoint", "continuationCommand", "token").string()
            ?: findFirst(item, "continuationCommand").at("token").string()

    // ------------------------------------------------------------------------------------------------------------------
    // small readers

    /** `{"simpleText": "x"}`, `{"runs": [{"text": "a"}, ...]}`, `{"content": "x"}` or a plain string. */
    fun text(element: JsonElement?): String {
        if (element == null) return ""
        element.string()?.let { return it }
        element.at("simpleText").string()?.let { return it }
        element.at("content").string()?.let { return it }
        val runs = element.at("runs") as? JsonArray ?: return ""
        return runs.joinToString("") { it.at("text").string().orEmpty() }
    }

    /** The widest 16:9 picture of a `thumbnails` or `sources` list (falls back to widest overall if none are 16:9). */
    fun bestImage(element: JsonElement?): String? {
        val list = (element.at("thumbnails") ?: element.at("sources")) as? JsonArray ?: return null
        val wide = list.filter(::isWideThumbnail)
        val pool = wide.ifEmpty { list }
        val url =
            pool
                .maxByOrNull { (it.at("width") as? JsonPrimitive)?.content?.toIntOrNull() ?: 0 }
                .at("url")
                .string()
                ?: return null
        return if (url.startsWith("//")) "https:$url" else url
    }

    private val wideThumbFile = Regex("""/(hq720|maxresdefault|mqdefault)\.(jpg|webp)$""", RegexOption.IGNORE_CASE)

    private fun isWideThumbnail(item: JsonElement): Boolean {
        val width = (item.at("width") as? JsonPrimitive)?.content?.toIntOrNull()
        val height = (item.at("height") as? JsonPrimitive)?.content?.toIntOrNull()
        if (width != null && height != null && width > 0 && height > 0) {
            return kotlin.math.abs(width.toDouble() / height.toDouble() - 16.0 / 9.0) <= 0.12
        }
        val path = item.at("url").string()?.substringBefore('?')?.substringBefore('#').orEmpty()
        return wideThumbFile.containsMatchIn(path)
    }

    fun seconds(duration: String): Long? {
        if (!durationPattern.matches(duration)) return null
        return duration.split(":").fold(0L) { total, part -> total * 60 + part.toLong() }
    }

    /** First `browseEndpoint.browseId` under [element] (a channel link). */
    private fun browseId(element: JsonElement?): String? = findFirst(element, "browseEndpoint").at("browseId").string()

    private fun JsonElement?.at(vararg path: String): JsonElement? {
        var current: JsonElement? = this
        for (key in path) current = (current as? JsonObject)?.get(key)
        return current
    }

    private fun JsonElement?.string(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.content

    private fun findFirst(
        element: JsonElement?,
        key: String,
    ): JsonElement? {
        var found: JsonElement? = null
        walk(element ?: return null) { k, value ->
            if (found == null && k == key) found = value
            found != null
        }
        return found
    }

    /** Depth-first, in document order. [visit] returns true when it has dealt with the value (do not look inside). */
    private fun walk(
        element: JsonElement,
        visit: (String, JsonElement) -> Boolean,
    ) {
        when (element) {
            is JsonObject ->
                for ((key, value) in element) {
                    if (!visit(key, value)) walk(value, visit)
                }

            is JsonArray -> for (value in element) walk(value, visit)

            else -> Unit
        }
    }
}
