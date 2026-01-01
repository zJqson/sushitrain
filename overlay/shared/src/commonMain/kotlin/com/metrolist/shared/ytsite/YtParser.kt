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
        var continuation: String? = null
        walk(root) { key, value ->
            when {
                key in rendererKeys -> {
                    fromRenderer(value)?.let { videos.getOrPut(it.id) { it } }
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

                // Shorts are not wanted.
                key == "reelShelfRenderer" || key == "shortsLockupViewModel" || key == "reelItemRenderer" -> true

                else -> false
            }
        }
        return YtPage(videos.values.toList(), continuation)
    }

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
        var next: String? = null
        (root.at("onResponseReceivedEndpoints") as? JsonArray)?.forEach { endpoint ->
            val command = endpoint.at("reloadContinuationItemsCommand") ?: endpoint.at("appendContinuationItemsAction")
            (command.at("continuationItems") as? JsonArray)?.forEach { item ->
                val thread = item.at("commentThreadRenderer")
                if (thread != null) {
                    findFirst(thread.at("commentViewModel"), "commentKey")?.string()?.let { order.add(it) }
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
                )
            }
        return YtComments(comments, next)
    }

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

    /** The widest picture of a `thumbnails` or `sources` list. */
    fun bestImage(element: JsonElement?): String? {
        val list = (element.at("thumbnails") ?: element.at("sources")) as? JsonArray ?: return null
        val url =
            list
                .maxByOrNull { (it.at("width") as? JsonPrimitive)?.content?.toIntOrNull() ?: 0 }
                .at("url")
                .string()
                ?: return null
        return if (url.startsWith("//")) "https:$url" else url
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
