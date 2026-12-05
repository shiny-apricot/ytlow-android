package com.ytlow.app

import org.json.JSONArray
import org.json.JSONObject
import java.net.URI
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import java.util.Locale

enum class QualityPreset(val label: String) {
    LOWEST("En Düşük (Min Veri)"),
    P240("240p"),
    P360("360p"),
    P480("480p"),
    P720("720p"),
    BEST("En Yüksek"),
}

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

    fun selectFormat(
        audioOnly: Boolean,
        preferMp4: Boolean,
        quality: QualityPreset = QualityPreset.LOWEST,
    ): String {
        if (audioOnly) {
            val highAudio = quality == QualityPreset.P480 ||
                quality == QualityPreset.P720 ||
                quality == QualityPreset.BEST
            return if (highAudio) {
                if (preferMp4) "bestaudio[ext=m4a]/bestaudio/best" else "bestaudio/best"
            } else {
                if (preferMp4) "worstaudio[ext=m4a]/worstaudio/worst" else "worstaudio/worst"
            }
        }
        return when (quality) {
            QualityPreset.LOWEST -> if (preferMp4) {
                "worstvideo[ext=mp4]+worstaudio[ext=m4a]/worstvideo+worstaudio/worst"
            } else {
                "worstvideo+worstaudio/worst"
            }
            QualityPreset.P240 -> heightFormatSelector(240, preferMp4, lowAudio = true)
            QualityPreset.P360 -> heightFormatSelector(360, preferMp4, lowAudio = true)
            QualityPreset.P480 -> heightFormatSelector(480, preferMp4, lowAudio = false)
            QualityPreset.P720 -> heightFormatSelector(720, preferMp4, lowAudio = false)
            QualityPreset.BEST -> if (preferMp4) {
                "bestvideo[ext=mp4]+bestaudio[ext=m4a]/bestvideo+bestaudio/best"
            } else {
                "bestvideo+bestaudio/best"
            }
        }
    }

    private fun heightFormatSelector(maxHeight: Int, preferMp4: Boolean, lowAudio: Boolean): String {
        val audioTag = if (lowAudio) "worstaudio" else "bestaudio"
        val fallback = if (lowAudio) "worst" else "best"
        return if (preferMp4) {
            "bestvideo[height<=$maxHeight][ext=mp4]+$audioTag[ext=m4a]/" +
                "bestvideo[height<=$maxHeight]+$audioTag/best[height<=$maxHeight]/$fallback"
        } else {
            "bestvideo[height<=$maxHeight]+$audioTag/best[height<=$maxHeight]/$fallback"
        }
    }

    fun shouldRetryWithEngineUpdate(errorText: String): Boolean {
        val lower = errorText.lowercase(Locale.ROOT)
        return "403" in lower ||
            "forbidden" in lower ||
            "older than 90 days" in lower ||
            "sabr" in lower
    }

    fun parseSemVer(raw: String): List<Int> {
        val cleaned = raw.trim().removePrefix("v").removePrefix("V")
        val core = cleaned.substringBefore('-').substringBefore('+')
        if (core.isEmpty()) return listOf(0)
        return core.split('.').map { part ->
            part.takeWhile { it.isDigit() }.toIntOrNull() ?: 0
        }
    }

    fun isNewerVersion(remoteTag: String, currentVersion: String): Boolean {
        val remote = parseSemVer(remoteTag)
        val current = parseSemVer(currentVersion)
        val len = maxOf(remote.size, current.size)
        for (i in 0 until len) {
            val r = remote.getOrElse(i) { 0 }
            val c = current.getOrElse(i) { 0 }
            if (r != c) return r > c
        }
        return false
    }

    fun selectReleaseApkAsset(
        releaseOrAssetsJson: String,
        supportedAbis: List<String>,
    ): Pair<String, String>? {
        val trimmed = releaseOrAssetsJson.trim()
        val assets: JSONArray = try {
            if (trimmed.startsWith("[")) {
                JSONArray(trimmed)
            } else {
                JSONObject(trimmed).optJSONArray("assets") ?: return null
            }
        } catch (_: Exception) {
            return null
        }

        val apkCandidates = mutableListOf<Pair<String, String>>()
        for (i in 0 until assets.length()) {
            val obj = assets.optJSONObject(i) ?: continue
            val name = obj.optString("name", "").trim()
            val url = obj.optString("browser_download_url", "").trim()
            if (name.endsWith(".apk", ignoreCase = true) && url.startsWith("https://")) {
                apkCandidates.add(name to url)
            }
        }
        if (apkCandidates.isEmpty()) return null

        for (abi in supportedAbis) {
            val match = apkCandidates.firstOrNull { (name, _) ->
                name.contains(abi, ignoreCase = true)
            }
            if (match != null) return match
        }
        return apkCandidates.firstOrNull { (name, _) ->
            name.contains("universal", ignoreCase = true)
        } ?: apkCandidates.first()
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
