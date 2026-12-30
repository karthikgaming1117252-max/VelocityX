package com.velocityx.app.core.engine

import com.velocityx.app.core.model.DownloadItem
import com.velocityx.app.core.security.SecurityUtils
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException

data class ServerCapabilities(
    val totalBytes: Long,
    val acceptsRanges: Boolean,
    val mimeType: String,
    val suggestedFileName: String?,
    val eTag: String?,
    val lastModified: String?,
    val statusCode: Int,
    val finalUrl: String,
    val requiresAuth: Boolean = false,
    val wasRedirected: Boolean = false
)

data class ResumeValidationResult(
    val canResume: Boolean,
    val reason: String? = null
)

/**
 * Analyses remote server capabilities in a minimal number of requests (HEAD, with single
 * GET Range: bytes=0-0 fallback only when needed). Never logs cookies or auth tokens.
 */
class ServerCapabilityAnalyser(private val client: OkHttpClient) {

    fun analyse(
        url: String,
        userAgent: String,
        referer: String? = null,
        cookieHeader: String? = null
    ): ServerCapabilities {
        val safeUrl = SecurityUtils.validateDownloadUrl(url).getOrThrow()

        val headReq = Request.Builder()
            .url(safeUrl)
            .head()
            .header("User-Agent", userAgent)
            .apply {
                if (!referer.isNullOrBlank()) header("Referer", referer)
                if (!cookieHeader.isNullOrBlank()) header("Cookie", cookieHeader)
            }
            .build()

        var headBytes = -1L
        var headAcceptsRanges = false
        var headMime = "application/octet-stream"
        var headFileName: String? = null
        var headETag: String? = null
        var headLastMod: String? = null
        var headCode = 0
        var finalUrl = safeUrl

        runCatching {
            client.newCall(headReq).execute().use { resp ->
                headCode = resp.code
                finalUrl = resp.request.url.toString()
                if (resp.code == 401 || resp.code == 407) {
                    return ServerCapabilities(
                        totalBytes = -1L,
                        acceptsRanges = false,
                        mimeType = headMime,
                        suggestedFileName = null,
                        eTag = null,
                        lastModified = null,
                        statusCode = resp.code,
                        finalUrl = finalUrl,
                        requiresAuth = true,
                        wasRedirected = finalUrl != safeUrl
                    )
                }
                if (resp.isSuccessful) {
                    headBytes = DownloadEngine.parseSafeContentLength(resp.header("Content-Length"))
                    headAcceptsRanges = resp.header("Accept-Ranges")
                        ?.equals("bytes", ignoreCase = true) == true
                    headMime = resp.header("Content-Type")?.substringBefore(';')?.trim()
                        ?.ifBlank { "application/octet-stream" } ?: "application/octet-stream"
                    headFileName = SecurityUtils.parseContentDispositionFilename(resp.header("Content-Disposition"))
                    headETag = resp.header("ETag")
                    headLastMod = resp.header("Last-Modified")
                }
            }
        }

        // Fast path: HEAD already confirmed byte ranges and valid Content-Length (no extra probe!)
        if (headCode in 200..299 && headAcceptsRanges && headBytes > 0L) {
            return ServerCapabilities(
                totalBytes = headBytes,
                acceptsRanges = true,
                mimeType = headMime,
                suggestedFileName = headFileName,
                eTag = headETag,
                lastModified = headLastMod,
                statusCode = headCode,
                finalUrl = finalUrl,
                wasRedirected = finalUrl != safeUrl
            )
        }

        // Single fallback probe with GET Range: bytes=0-0
        val rangeReq = Request.Builder()
            .url(finalUrl)
            .get()
            .header("User-Agent", userAgent)
            .header("Range", "bytes=0-0")
            .apply {
                if (!referer.isNullOrBlank()) header("Referer", referer)
                if (!cookieHeader.isNullOrBlank()) header("Cookie", cookieHeader)
            }
            .build()

        client.newCall(rangeReq).execute().use { resp ->
            val code = resp.code
            val resolvedUrl = resp.request.url.toString()
            if (code == 401 || code == 407) {
                return ServerCapabilities(
                    totalBytes = -1L,
                    acceptsRanges = false,
                    mimeType = headMime,
                    suggestedFileName = headFileName,
                    eTag = headETag,
                    lastModified = headLastMod,
                    statusCode = code,
                    finalUrl = resolvedUrl,
                    requiresAuth = true,
                    wasRedirected = resolvedUrl != safeUrl
                )
            }

            val mime = resp.header("Content-Type")?.substringBefore(';')?.trim()
                ?.ifBlank { headMime } ?: headMime
            val cdName = SecurityUtils.parseContentDispositionFilename(resp.header("Content-Disposition"))
                ?: headFileName
            val eTag = resp.header("ETag") ?: headETag
            val lastMod = resp.header("Last-Modified") ?: headLastMod

            if (code == 206) {
                val totalFromRange = DownloadEngine.parseTotalBytesFromContentRange(resp.header("Content-Range"))
                val total = if (totalFromRange > 0L) totalFromRange else headBytes
                if (total > 0L) {
                    return ServerCapabilities(
                        totalBytes = total,
                        acceptsRanges = true,
                        mimeType = mime,
                        suggestedFileName = cdName,
                        eTag = eTag,
                        lastModified = lastMod,
                        statusCode = code,
                        finalUrl = resolvedUrl,
                        wasRedirected = resolvedUrl != safeUrl
                    )
                }
            }

            if (code in 200..299) {
                val len = DownloadEngine.parseSafeContentLength(resp.header("Content-Length"))
                val resolvedLen = if (len > 0L) len else headBytes
                return ServerCapabilities(
                    totalBytes = resolvedLen,
                    acceptsRanges = false,
                    mimeType = mime,
                    suggestedFileName = cdName,
                    eTag = eTag,
                    lastModified = lastMod,
                    statusCode = code,
                    finalUrl = resolvedUrl,
                    wasRedirected = resolvedUrl != safeUrl
                )
            }

            if (headCode in 200..299) {
                return ServerCapabilities(
                    totalBytes = headBytes,
                    acceptsRanges = false,
                    mimeType = headMime,
                    suggestedFileName = headFileName,
                    eTag = headETag,
                    lastModified = headLastMod,
                    statusCode = headCode,
                    finalUrl = finalUrl,
                    wasRedirected = finalUrl != safeUrl
                )
            }

            if (code == 410 || code == 404) {
                throw IOException("Download link expired or not found (HTTP $code)")
            }
            throw IOException("Server returned HTTP $code")
        }
    }

    /**
     * Validates that a remote file has not changed before resuming partial chunks.
     * Prevents silently merging chunks from two different versions of a file.
     */
    fun validateResume(existing: DownloadItem, current: ServerCapabilities): ResumeValidationResult {
        if (current.requiresAuth) {
            return ResumeValidationResult(false, "Server requires authentication (HTTP ${current.statusCode})")
        }
        if (existing.totalBytes > 0L && current.totalBytes > 0L && existing.totalBytes != current.totalBytes) {
            return ResumeValidationResult(
                false,
                "Remote file size changed (${existing.totalBytes} -> ${current.totalBytes} bytes)"
            )
        }
        if (!existing.eTag.isNullOrBlank() && !current.eTag.isNullOrBlank() && existing.eTag != current.eTag) {
            return ResumeValidationResult(false, "Remote file ETag changed — restart required")
        }
        if (!existing.lastModified.isNullOrBlank() && !current.lastModified.isNullOrBlank() &&
            existing.lastModified != current.lastModified &&
            (existing.eTag.isNullOrBlank() || current.eTag.isNullOrBlank())
        ) {
            return ResumeValidationResult(false, "Remote file Last-Modified changed — restart required")
        }
        if (!current.acceptsRanges && existing.downloadedBytes > 0L) {
            return ResumeValidationResult(false, "Server no longer accepts range requests")
        }
        return ResumeValidationResult(true)
    }
}
