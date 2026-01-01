package com.metrolist.shared.ytsite

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.font.FontFamily
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

/** Writes a validated .ttf/.otf font file into local storage (Documents/fonts on iOS). */
internal expect suspend fun ytCacheFontBytes(fileName: String, bytes: ByteArray): String?

/** Loads a cached .ttf/.otf font file path (or null if absent). */
internal expect fun ytCachedFontPath(fileName: String): String?

/** Reads cached font filenames already stored offline. */
internal expect fun ytCachedFontNames(): Set<String>

/** Builds a Compose FontFamily from a cached font file path using Skia FontMgr. */
internal expect fun ytBuildFontFamily(fileName: String, bold: Boolean = true): FontFamily?

/**
 * Offline font cache manager for the 18 PC .ttf/.otf subtitle fonts (Documents/fonts/ on iOS).
 * Downloads manifest + fonts once on first sync; zero network calls afterward.
 */
@Stable
internal class YtFontStore(
    private val source: YtColourSource?,
) {
    private val lock = Mutex()
    private val cache = HashMap<String, FontFamily>()
    var manifest by mutableStateOf<List<YtColourStyle.FontFamilyEntry>>(emptyList())
        private set
    var cachedFiles by mutableStateOf<Set<String>>(runCatching { ytCachedFontNames() }.getOrDefault(emptySet()))
        private set
    var syncing by mutableStateOf(false)
        private set
    var syncProgress by mutableStateOf("")
        private set
    var version by mutableIntStateOf(0)
        private set
    private var syncedOnce = false

    fun fontFamily(familyName: String): FontFamily? {
        val clean = YtColourStyle.sanitizeFont(familyName)
        if (clean == "default") return null
        val key = clean.lowercase()
        cache[key]?.let { return it }
        val entry = manifest.firstOrNull { it.family.equals(clean, ignoreCase = true) }
        val fileName = entry?.boldFile()?.file ?: entry?.regularFile()?.file ?: return null
        if (fileName !in cachedFiles) return null
        val built = ytBuildFontFamily(fileName, bold = true) ?: return null
        cache[key] = built
        return built
    }

    fun uiFontFamily(bold: Boolean): FontFamily? {
        val key = if (bold) "__ui_bvp_bold" else "__ui_bvp_reg"
        cache[key]?.let { return it }
        val entry = manifest.firstOrNull { it.family.equals("Be Vietnam Pro", ignoreCase = true) }
        val fileName = (if (bold) entry?.boldFile()?.file else entry?.regularFile()?.file) ?: return null
        if (fileName !in cachedFiles) return null
        val built = ytBuildFontFamily(fileName, bold = bold) ?: return null
        cache[key] = built
        return built
    }

    fun isFamilyCached(familyName: String): Boolean {
        if (familyName == "default") return true
        val entry = manifest.firstOrNull { it.family.equals(familyName, ignoreCase = true) } ?: return false
        return entry.files.any { it.file in cachedFiles }
    }

    suspend fun ensureSynced(force: Boolean = false) {
        val from = source ?: return
        lock.withLock {
            if (syncing) return
            if (syncedOnce && !force) return
            syncing = true
            syncProgress = "Loading font list..."
        }
        try {
            val loaded = withContext(Dispatchers.Default) { from.fontsManifest() }
            if (loaded != null) {
                manifest = loaded.fonts
                val allEntries = loaded.fonts.flatMap { it.files }.distinctBy { it.file }
                val existing = ytCachedFontNames()
                cachedFiles = existing
                val missing = allEntries.filter { it.file !in existing }
                if (missing.isEmpty()) {
                    syncProgress = "${loaded.fonts.size} fonts ready offline"
                    syncedOnce = true
                    version += 1
                    return
                }
                val gate = Semaphore(2)
                var done = 0
                val updated = existing.toMutableSet()
                coroutineScope {
                    missing
                        .map { fe ->
                            async {
                                gate.withPermit {
                                    val data = runCatching { from.fontBytes(fe.file) }.getOrNull()
                                    if (data != null && YtColourStyle.isValidFontMagic(data)) {
                                        val saved = ytCacheFontBytes(fe.file, data)
                                        if (saved != null) {
                                            lock.withLock {
                                                updated += fe.file
                                                done += 1
                                                syncProgress = "Fonts: $done/${missing.size}"
                                            }
                                        }
                                    }
                                }
                            }
                        }.awaitAll()
                }
                cachedFiles = updated
                cache.clear()
                version += 1
                syncedOnce = true
                syncProgress = "${loaded.fonts.size} fonts ready offline"
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            syncProgress = "Could not load fonts from PC"
        } finally {
            syncing = false
        }
    }
}
