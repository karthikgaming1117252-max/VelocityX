package com.velocityx.app.core.engine

import java.net.URI
import java.util.Locale

enum class UrlKind {
    DIRECT_FILE,
    HLS_STREAM,
    SOCIAL_PLATFORM_PAGE,
    INVALID
}

data class UrlInspectionResult(
    val kind: UrlKind,
    val platformName: String? = null,
    val message: String? = null
)

/**
 * Inspects user-pasted or shared URLs so Velocity X handles direct media files,
 * non-DRM HLS (.m3u8) playlists, and webpage links cleanly instead of saving broken HTML.
 */
object MediaUrlInspector {

    private val SOCIAL_HOSTS = mapOf(
        "youtube.com" to "YouTube",
        "youtu.be" to "YouTube",
        "m.youtube.com" to "YouTube",
        "music.youtube.com" to "YouTube",
        "instagram.com" to "Instagram",
        "instagr.am" to "Instagram",
        "facebook.com" to "Facebook",
        "fb.watch" to "Facebook",
        "fb.com" to "Facebook",
        "m.facebook.com" to "Facebook",
        "tiktok.com" to "TikTok",
        "vm.tiktok.com" to "TikTok",
        "vt.tiktok.com" to "TikTok"
    )

    private val DIRECT_MEDIA_EXTENSIONS = setOf(
        "mp4", "mkv", "webm", "mov", "m4v", "avi", "flv", "wmv", "ts", "3gp",
        "mp3", "m4a", "aac", "flac", "ogg", "opus", "wav"
    )

    fun inspect(rawUrl: String): UrlInspectionResult {
        val trimmed = rawUrl.trim()
        if (trimmed.isEmpty()) return UrlInspectionResult(UrlKind.INVALID, message = "URL cannot be empty")

        val uri = runCatching { URI(trimmed) }.getOrNull()
            ?: return UrlInspectionResult(UrlKind.INVALID, message = "Invalid URL format")

        val scheme = uri.scheme?.lowercase(Locale.ROOT)
        if (scheme != "http" && scheme != "https") {
            return UrlInspectionResult(UrlKind.INVALID, message = "Only HTTP and HTTPS URLs are supported")
        }

        val host = uri.host?.lowercase(Locale.ROOT)?.removePrefix("www.") ?: ""
        val path = (uri.rawPath ?: "").lowercase(Locale.ROOT)

        // Check HLS playlist (.m3u8)
        if (path.endsWith(".m3u8") || trimmed.lowercase(Locale.ROOT).contains(".m3u8?")) {
            return UrlInspectionResult(UrlKind.HLS_STREAM)
        }

        // Check direct media file extension
        val ext = path.substringAfterLast('/', "").substringAfterLast('.', "")
        if (ext in DIRECT_MEDIA_EXTENSIONS) {
            return UrlInspectionResult(UrlKind.DIRECT_FILE)
        }

        // Detect known social/video webpage links that do not expose direct file URLs
        val matchedPlatform = SOCIAL_HOSTS.entries.firstOrNull { (domain, _) ->
            host == domain || host.endsWith(".$domain")
        }?.value

        if (matchedPlatform != null) {
            return UrlInspectionResult(
                kind = UrlKind.SOCIAL_PLATFORM_PAGE,
                platformName = matchedPlatform,
                message = "$matchedPlatform links are protected webpage streams, not direct video files. " +
                    "Open in Browser to view, or paste a direct .mp4 / non-DRM .m3u8 media URL."
            )
        }

        return UrlInspectionResult(UrlKind.DIRECT_FILE)
    }

    fun isDirectMediaUrl(url: String): Boolean {
        val lower = url.substringBefore('?').substringBefore('#').lowercase(Locale.ROOT)
        if (lower.endsWith(".m3u8")) return true
        val ext = lower.substringAfterLast('/', "").substringAfterLast('.', "")
        return ext in DIRECT_MEDIA_EXTENSIONS
    }
}
