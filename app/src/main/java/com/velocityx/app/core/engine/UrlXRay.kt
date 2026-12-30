package com.velocityx.app.core.engine

import com.velocityx.app.core.security.SecurityUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

data class UrlXRayReport(
    val originalUrl: String,
    val finalUrl: String,
    val redirectCount: Int,
    val statusCode: Int,
    val totalBytes: Long,
    val mimeType: String,
    val suggestedFileName: String,
    val acceptsRanges: Boolean,
    val eTag: String?,
    val lastModified: String?,
    val warning: String? = null,
    val estimatedSeconds: Long = -1L
)

/**
 * Pre-Flight URL X-Ray: inspects a remote URL with HEAD (and Range: bytes=0-0 fallback)
 * before downloading the body, catching fake HTML error pages and missing Range support early.
 */
object UrlXRay {

    suspend fun inspect(
        url: String,
        client: OkHttpClient,
        userAgent: String = "VelocityX/3.2 (Android)",
        referenceSpeedBps: Long = 0L
    ): Result<UrlXRayReport> = withContext(Dispatchers.IO) {
        runCatching {
            val valid = SecurityUtils.validateDownloadUrl(url).getOrThrow()
            val probeClient = client.newBuilder()
                .connectTimeout(12, TimeUnit.SECONDS)
                .readTimeout(15, TimeUnit.SECONDS)
                .followRedirects(true)
                .followSslRedirects(true)
                .build()

            var statusCode = 0
            var finalUrl = valid
            var contentType = "application/octet-stream"
            var totalBytes = -1L
            var acceptsRanges = false
            var eTag: String? = null
            var lastModified: String? = null
            var disposition: String? = null
            var redirects = 0

            val headReq = Request.Builder()
                .url(valid)
                .head()
                .header("User-Agent", userAgent)
                .build()

            runCatching {
                probeClient.newCall(headReq).execute().use { resp ->
                    statusCode = resp.code
                    finalUrl = resp.request.url.toString()
                    redirects = countPriorResponses(resp)
                    contentType = resp.header("Content-Type")?.substringBefore(';')?.trim().orEmpty()
                        .ifBlank { "application/octet-stream" }
                    totalBytes = resp.header("Content-Length")?.toLongOrNull() ?: -1L
                    acceptsRanges = resp.header("Accept-Ranges")?.contains("bytes", ignoreCase = true) == true
                    eTag = resp.header("ETag")
                    lastModified = resp.header("Last-Modified")
                    disposition = resp.header("Content-Disposition")
                }
            }

            // Fallback to GET Range: bytes=0-0 when server rejects HEAD or omits size/range info
            if (statusCode == 0 || statusCode == 405 || statusCode == 403 || totalBytes <= 0L || !acceptsRanges) {
                val rangeReq = Request.Builder()
                    .url(finalUrl)
                    .get()
                    .header("User-Agent", userAgent)
                    .header("Range", "bytes=0-0")
                    .build()
                probeClient.newCall(rangeReq).execute().use { resp ->
                    statusCode = resp.code
                    finalUrl = resp.request.url.toString()
                    redirects = maxOf(redirects, countPriorResponses(resp))
                    contentType = resp.header("Content-Type")?.substringBefore(';')?.trim().orEmpty()
                        .ifBlank { contentType }
                    eTag = resp.header("ETag") ?: eTag
                    lastModified = resp.header("Last-Modified") ?: lastModified
                    disposition = resp.header("Content-Disposition") ?: disposition

                    if (resp.code == 206) {
                        acceptsRanges = true
                        val cr = resp.header("Content-Range")
                        val parsedTotal = cr?.substringAfter('/', "")?.trim()?.toLongOrNull()
                        if (parsedTotal != null && parsedTotal > 0L) totalBytes = parsedTotal
                    } else if (totalBytes <= 0L) {
                        totalBytes = resp.header("Content-Length")?.toLongOrNull() ?: -1L
                    }
                }
            }

            val suggested = SecurityUtils.parseContentDispositionFilename(disposition)
                ?: SecurityUtils.inferFileNameFromUrl(finalUrl, contentType)

            val warning = when {
                statusCode >= 400 -> "Server returned HTTP $statusCode — link may be expired or blocked."
                contentType.equals("text/html", ignoreCase = true) &&
                    !suggested.endsWith(".html", true) && !suggested.endsWith(".htm", true) ->
                    "Server returned an HTML webpage instead of a direct file!"
                !acceptsRanges -> "Server does not support HTTP Range (single-stream only, no resume)."
                else -> null
            }

            val eta = if (totalBytes > 0L && referenceSpeedBps > 0L) {
                (totalBytes / referenceSpeedBps).coerceAtLeast(1L)
            } else -1L

            UrlXRayReport(
                originalUrl = valid,
                finalUrl = finalUrl,
                redirectCount = redirects,
                statusCode = statusCode,
                totalBytes = totalBytes,
                mimeType = contentType,
                suggestedFileName = suggested,
                acceptsRanges = acceptsRanges,
                eTag = eTag,
                lastModified = lastModified,
                warning = warning,
                estimatedSeconds = eta
            )
        }
    }

    private fun countPriorResponses(resp: okhttp3.Response): Int {
        var count = 0
        var p = resp.priorResponse
        while (p != null) {
            count++
            p = p.priorResponse
        }
        return count
    }
}
