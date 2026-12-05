package com.ytlow.app

import org.json.JSONObject
import java.net.URI
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import java.util.Locale

data class SearchItem(
    val videoId: String,
    val title: String,
    val channel: String,
    val durationSec: Long?,
    val url: String,
)

object YtLowCore {
    private val barePrefixes = listOf(
        "youtube.com/",
        "www.youtube.com/",
        "m.youtube.com/",
        "music.youtube.com/",
        "youtu.be/",
    )

    private val urlRegex = Regex("""https?://\S+""", RegexOption.IGNORE_CASE)

    fun isUrl(text: String): Boolean {
        val trimmed = text.trim()
        if (trimmed.isEmpty() || trimmed.any { it.isWhitespace() }) {
            return false
        }
        val lower = trimmed.lowercase(Locale.ROOT)
        if (lower.startsWith("http://") || lower.startsWith("https://")) {
            val host = parseUriOrNull(trimmed)?.host
            return !host.isNullOrBlank()
        }
        return barePrefixes.any { lower.startsWith(it) }
    }

    fun normalizeUrl(text: String): String {
        val trimmed = text.trim()
        val lower = trimmed.lowercase(Locale.ROOT)
        return if (lower.startsWith("http://") || lower.startsWith("https://")) {
            trimmed
        } else {
            "https://$trimmed"
        }
    }

    fun extractFirstUrl(sharedText: String): String? {
        val match = urlRegex.find(sharedText)
        if (match != null) {
            return match.value.trimEnd('.', ',', ')', ']', '"', '\'')
        }
        val trimmed = sharedText.trim()
        return if (isUrl(trimmed)) normalizeUrl(trimmed) else null
    }

    fun isDedicatedPlaylistUrl(url: String): Boolean {
        val uri = parseUriOrNull(normalizeUrl(url)) ?: return false
        val path = (uri.path ?: "").trimEnd('/')
        if (path.endsWith("/playlist")) {
            return true
        }
        val listParam = queryParam(uri, "list")
        return !listParam.isNullOrBlank() && !hasVideoReference(uri)
    }

    fun hasAmbiguousListParam(url: String): Boolean {
        val uri = parseUriOrNull(normalizeUrl(url)) ?: return false
        val listParam = queryParam(uri, "list")
        return !listParam.isNullOrBlank() && hasVideoReference(uri)
    }

    fun shouldDownloadPlaylist(url: String, forcePlaylist: Boolean): Boolean {
        return forcePlaylist || isDedicatedPlaylistUrl(url)
    }

    fun selectFormat(audioOnly: Boolean, preferMp4: Boolean): String {
        if (audioOnly) {
            return if (preferMp4) {
                "worstaudio[ext=m4a]/worstaudio/worst"
            } else {
                "worstaudio/worst"
            }
        }
        return if (preferMp4) {
            "worstvideo[ext=mp4]+worstaudio[ext=m4a]/worstvideo+worstaudio/worst"
        } else {
            "worstvideo+worstaudio/worst"
        }
    }

    fun formatDuration(seconds: Long?): String {
        if (seconds == null || seconds < 0) {
            return "?:??"
        }
        val hours = seconds / 3600
        val mins = (seconds % 3600) / 60
        val secs = seconds % 60
        return if (hours > 0) {
            String.format(Locale.US, "%d:%02d:%02d", hours, mins, secs)
        } else {
            String.format(Locale.US, "%02d:%02d", mins, secs)
        }
    }

    fun parseSearchJsonLines(stdout: String): List<SearchItem> {
        val items = mutableListOf<SearchItem>()
        for (rawLine in stdout.lineSequence()) {
            val line = rawLine.trim()
            if (line.isEmpty()) continue
            val obj = try {
                JSONObject(line)
            } catch (_: Exception) {
                continue
            }
            val id = obj.optString("id", "").trim()
            val rawUrl = obj.optString("webpage_url", "").ifBlank { obj.optString("url", "") }.trim()
            val url = when {
                rawUrl.startsWith("http://") || rawUrl.startsWith("https://") -> rawUrl
                id.isNotEmpty() -> "https://www.youtube.com/watch?v=$id"
                rawUrl.isNotEmpty() -> "https://www.youtube.com/watch?v=$rawUrl"
                else -> ""
            }
            if (url.isEmpty()) continue

            val title = obj.optString("title", "").trim().ifEmpty { "(başlıksız)" }
            val channel = obj.optString("channel", "")
                .ifBlank { obj.optString("uploader", "") }
                .ifBlank { "bilinmeyen" }
                .trim()
            val duration = if (obj.has("duration") && !obj.isNull("duration")) {
                val rawDur = obj.opt("duration")
                if (rawDur is Number) rawDur.toLong().takeIf { it >= 0 } else null
            } else {
                null
            }
            items.add(
                SearchItem(
                    videoId = id.ifEmpty { url },
                    title = title,
                    channel = channel,
                    durationSec = duration,
                    url = url,
                )
            )
        }
        return items
    }

    private fun parseUriOrNull(raw: String): URI? {
        return try {
            URI(raw)
        } catch (_: Exception) {
            null
        }
    }

    private fun hasVideoReference(uri: URI): Boolean {
        if (!queryParam(uri, "v").isNullOrBlank()) {
            return true
        }
        val host = (uri.host ?: "").lowercase(Locale.ROOT)
        val path = (uri.path ?: "").trim('/')
        if (host == "youtu.be" && path.isNotEmpty()) {
            return true
        }
        val segments = path.split('/').filter { it.isNotEmpty() }
        if (segments.size >= 2 && segments[0] in setOf("shorts", "live", "embed", "v")) {
            return true
        }
        return false
    }

    private fun queryParam(uri: URI, key: String): String? {
        val rawQuery = uri.rawQuery ?: return null
        for (pair in rawQuery.split('&')) {
            if (pair.isEmpty()) continue
            val idx = pair.indexOf('=')
            val rawName = if (idx >= 0) pair.substring(0, idx) else pair
            val name = URLDecoder.decode(rawName, StandardCharsets.UTF_8.name())
            if (name == key) {
                val rawVal = if (idx >= 0) pair.substring(idx + 1) else ""
                return URLDecoder.decode(rawVal, StandardCharsets.UTF_8.name())
            }
        }
        return null
    }
}
