package com.velocityx.app.core.security

import java.io.File
import java.io.FileInputStream
import java.net.URI
import java.net.URLDecoder
import java.security.MessageDigest
import java.util.Locale

object SecurityUtils {

    private val FORBIDDEN_CHARS = Regex("[\\\\/:*?\"<>|\\x00-\\x1F\\x7F]")
    private val RESERVED_NAMES = setOf(
        "CON", "PRN", "AUX", "NUL",
        "COM1", "COM2", "COM3", "COM4", "COM5", "COM6", "COM7", "COM8", "COM9",
        "LPT1", "LPT2", "LPT3", "LPT4", "LPT5", "LPT6", "LPT7", "LPT8", "LPT9"
    )
    private val SENSITIVE_QUERY_KEYS = setOf(
        "token", "access_token", "auth", "authorization", "key", "api_key",
        "apikey", "sig", "signature", "password", "secret", "x-amz-signature",
        "x-amz-credential", "x-amz-security-token", "policy", "expires", "session"
    )
    private val SHA256_REGEX = Regex("^[a-fA-F0-9]{64}$")

    /**
     * Validates that a download URL uses http or https and has a non-blank host.
     * Rejects file://, content://, javascript://, data://, and malformed URLs.
     */
    fun validateDownloadUrl(rawUrl: String): Result<String> {
        val trimmed = rawUrl.trim()
        if (trimmed.isEmpty()) {
            return Result.failure(IllegalArgumentException("URL cannot be empty"))
        }
        if (trimmed.any { it == '\n' || it == '\r' || it == '\u0000' }) {
            return Result.failure(IllegalArgumentException("URL contains invalid control characters"))
        }
        return try {
            val uri = URI(trimmed)
            val scheme = uri.scheme?.lowercase(Locale.ROOT)
            if (scheme != "http" && scheme != "https") {
                return Result.failure(IllegalArgumentException("Only HTTP and HTTPS URLs are supported"))
            }
            val host = uri.host
            if (host.isNullOrBlank()) {
                return Result.failure(IllegalArgumentException("URL is missing a valid host"))
            }
            Result.success(uri.toASCIIString())
        } catch (e: Exception) {
            Result.failure(IllegalArgumentException("Invalid URL syntax: ${e.message}"))
        }
    }

    /**
     * Sanitizes any user-supplied or server-supplied filename to prevent path traversal,
     * hidden dotfiles, control characters, OS reserved names, and excessive length.
     */
    fun sanitizeFileName(rawName: String?, fallback: String = "download.bin"): String {
        if (rawName.isNullOrBlank()) return sanitizeFileNameInternal(fallback)
        // Strip URL path segments and backslashes before regex filtering
        val base = rawName
            .replace('\\', '/')
            .substringAfterLast('/')
            .substringBefore('?')
            .substringBefore('#')
            .trim()
        return sanitizeFileNameInternal(base.ifBlank { fallback })
    }

    private fun sanitizeFileNameInternal(name: String): String {
        var cleaned = name
            .replace("..", "_")
            .replace(FORBIDDEN_CHARS, "_")
            .trim()
            .trimStart('.')
            .trimEnd('.', ' ')

        if (cleaned.isEmpty()) {
            cleaned = "download.bin"
        }

        val dotIndex = cleaned.lastIndexOf('.')
        val stem = if (dotIndex > 0) cleaned.substring(0, dotIndex) else cleaned
        val ext = if (dotIndex > 0) cleaned.substring(dotIndex) else ""

        val safeStem = if (stem.uppercase(Locale.ROOT) in RESERVED_NAMES) {
            "${stem}_file"
        } else {
            stem
        }

        val maxStemLength = (180 - ext.length).coerceAtLeast(16)
        val truncatedStem = safeStem.take(maxStemLength).ifBlank { "download" }
        val safeExt = ext.take(24)
        return "$truncatedStem$safeExt"
    }

    /**
     * Resolves a child file strictly within [baseDir] and verifies canonical containment
     * to block path traversal attacks (even via crafted symlinks or relative segments).
     */
    fun resolveSafeFile(baseDir: File, fileName: String): File {
        val safeName = sanitizeFileName(fileName)
        val canonicalBase = baseDir.canonicalFile
        val target = File(canonicalBase, safeName).canonicalFile
        val basePath = canonicalBase.path
        val targetPath = target.path
        val separator = File.separator
        if (targetPath != basePath && !targetPath.startsWith(basePath + separator)) {
            throw SecurityException("Path traversal blocked for filename: $safeName")
        }
        return target
    }

    /**
     * Returns a non-colliding safe File inside [baseDir].
     */
    fun resolveUniqueSafeFile(baseDir: File, fileName: String): File {
        val safeName = sanitizeFileName(fileName)
        var candidate = resolveSafeFile(baseDir, safeName)
        if (!candidate.exists()) return candidate

        val dot = safeName.lastIndexOf('.')
        val stem = if (dot > 0) safeName.substring(0, dot) else safeName
        val ext = if (dot > 0) safeName.substring(dot) else ""

        for (i in 1..9999) {
            candidate = resolveSafeFile(baseDir, "$stem ($i)$ext")
            if (!candidate.exists()) return candidate
        }
        return resolveSafeFile(baseDir, "${stem}_${System.currentTimeMillis()}$ext")
    }

    /**
     * Parses RFC 6266 Content-Disposition headers safely (`filename*=` preferred over `filename=`).
     */
    fun parseContentDispositionFilename(header: String?): String? {
        if (header.isNullOrBlank()) return null

        // Check RFC 5987 filename*=UTF-8''...
        val starMatch = Regex("""filename\*\s*=\s*(?:[A-Za-z0-9_-]+'[^']*')?([^;\r\n]+)""", RegexOption.IGNORE_CASE)
            .find(header)
        if (starMatch != null) {
            val encoded = starMatch.groupValues[1].trim().trim('"')
            val decoded = try {
                URLDecoder.decode(encoded, "UTF-8")
            } catch (_: Exception) {
                encoded
            }
            if (decoded.isNotBlank()) return sanitizeFileName(decoded)
        }

        // Standard filename="..."
        val plainMatch = Regex("""filename\s*=\s*(?:"([^"]*)"|([^;\r\n]+))""", RegexOption.IGNORE_CASE)
            .find(header)
        if (plainMatch != null) {
            val raw = plainMatch.groupValues[1].ifEmpty { plainMatch.groupValues[2] }.trim()
            if (raw.isNotBlank()) {
                val decoded = if (raw.contains('%') || raw.contains('+')) {
                    try {
                        URLDecoder.decode(raw, "UTF-8")
                    } catch (_: Exception) {
                        raw
                    }
                } else {
                    raw
                }
                return sanitizeFileName(decoded)
            }
        }
        return null
    }

    /**
     * Infers a clean filename from a URL path when Content-Disposition is absent.
     */
    fun inferFileNameFromUrl(url: String, mimeType: String? = null): String {
        val rawPath = try {
            URI(url).rawPath ?: ""
        } catch (_: Exception) {
            url.substringBefore('?').substringBefore('#')
        }
        val lastSegment = rawPath.substringAfterLast('/')
        val decoded = try {
            URLDecoder.decode(lastSegment, "UTF-8")
        } catch (_: Exception) {
            lastSegment
        }
        if (decoded.isNotBlank() && decoded != "/") {
            return sanitizeFileName(decoded)
        }
        val ext = guessExtensionFromMime(mimeType)
        return sanitizeFileName("download_${System.currentTimeMillis()}$ext")
    }

    fun guessExtensionFromMime(mimeType: String?): String {
        val clean = mimeType?.substringBefore(';')?.trim()?.lowercase(Locale.ROOT) ?: return ".bin"
        return when (clean) {
            "application/pdf" -> ".pdf"
            "application/zip", "application/x-zip-compressed" -> ".zip"
            "application/x-tar" -> ".tar"
            "application/gzip" -> ".gz"
            "application/vnd.android.package-archive" -> ".apk"
            "video/mp4" -> ".mp4"
            "video/x-matroska" -> ".mkv"
            "video/webm" -> ".webm"
            "audio/mpeg" -> ".mp3"
            "audio/ogg" -> ".ogg"
            "audio/flac" -> ".flac"
            "image/jpeg" -> ".jpg"
            "image/png" -> ".png"
            "image/webp" -> ".webp"
            "text/plain" -> ".txt"
            "application/json" -> ".json"
            else -> ".bin"
        }
    }

    /**
     * Redacts userInfo and sensitive query parameters so private URLs/tokens never leak into logs.
     */
    fun redactUrlForLog(rawUrl: String): String {
        return try {
            val uri = URI(rawUrl)
            val query = uri.rawQuery
            val safeQuery = if (query.isNullOrBlank()) {
                null
            } else {
                query.split('&').joinToString("&") { part ->
                    val eq = part.indexOf('=')
                    if (eq <= 0) {
                        part
                    } else {
                        val key = part.substring(0, eq)
                        if (key.lowercase(Locale.ROOT) in SENSITIVE_QUERY_KEYS) {
                            "$key=[REDACTED]"
                        } else {
                            part
                        }
                    }
                }
            }
            val userPart = if (!uri.userInfo.isNullOrEmpty()) "[REDACTED]@" else ""
            val portPart = if (uri.port != -1) ":${uri.port}" else ""
            val queryPart = if (safeQuery != null) "?$safeQuery" else ""
            "${uri.scheme}://$userPart${uri.host ?: ""}$portPart${uri.rawPath ?: ""}$queryPart"
        } catch (_: Exception) {
            "[INVALID_URL]"
        }
    }

    fun isValidSha256(hash: String?): Boolean {
        return !hash.isNullOrBlank() && SHA256_REGEX.matches(hash.trim())
    }

    /**
     * Streams file contents to compute SHA-256 hex digest without loading the file into RAM.
     */
    fun computeSha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(128 * 1024)
        FileInputStream(file).use { input ->
            while (true) {
                val read = input.read(buffer)
                if (read <= 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    fun verifySha256(file: File, expectedHash: String): Pair<String, Boolean> {
        val actual = computeSha256(file)
        val expected = expectedHash.trim().lowercase(Locale.ROOT)
        return actual to (actual == expected)
    }

    /**
     * Returns true when a file's extension or MIME type is playable audio/video.
     */
    fun isPlayableMedia(fileName: String, mimeType: String? = null): Boolean {
        val cleanMime = mimeType?.substringBefore(';')?.trim()?.lowercase(Locale.ROOT)
        if (cleanMime != null && (cleanMime.startsWith("video/") || cleanMime.startsWith("audio/"))) {
            return true
        }
        val ext = fileName.substringAfterLast('.', "").lowercase(Locale.ROOT)
        return ext in setOf("mp4", "mkv", "webm", "mov", "m4v", "3gp", "ts", "mp3", "m4a", "wav", "ogg", "flac", "aac")
    }

    /**
     * Extracts the first valid HTTP/HTTPS URL from shared plain text.
     */
    fun extractUrlFromText(text: String?): String? {
        if (text.isNullOrBlank()) return null
        val match = Regex("""https?://[^\s<>"{}|\\^`]+""", RegexOption.IGNORE_CASE).find(text)
        return match?.value?.trimEnd('.', ',', ';', ')')
    }
}
