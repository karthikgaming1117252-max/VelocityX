package com.velocityx.app.core.movies

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

class ArchiveOrgClient(
    private val baseUrl: String = "https://archive.org",
    private val client: OkHttpClient = defaultClient()
) {

    suspend fun searchMovies(
        query: String = "",
        language: MovieLanguage = MovieLanguage.ALL,
        limit: Int = 24
    ): Result<List<MovieItem>> = withContext(Dispatchers.IO) {
        runCatching {
            val parts = mutableListOf(
                "mediatype:(movies)",
                "format:(\"MPEG4\")"
            )
            val trimmed = query.trim()
            if (trimmed.isNotEmpty()) {
                val safeQ = trimmed.replace("\"", " ").trim()
                parts.add("(title:($safeQ) OR description:($safeQ) OR subject:($safeQ))")
            } else {
                // Curated classic/feature-film bias when browsing without a query
                parts.add("(collection:(feature_films) OR collection:(moviesandfilms) OR subject:(movie) OR subject:(film))")
            }
            if (language != MovieLanguage.ALL && language.archiveQueryName.isNotBlank()) {
                val lang = language.archiveQueryName
                parts.add("(language:($lang) OR subject:($lang) OR title:($lang))")
            }
            val fullQuery = parts.joinToString(" AND ")
            val encodedQ = URLEncoder.encode(fullQuery, "UTF-8")
            val sort = if (trimmed.isNotEmpty()) "downloads+desc" else "downloads+desc"
            val url = "${baseUrl.trimEnd('/')}/advancedsearch.php?q=$encodedQ" +
                "&fl[]=identifier&fl[]=title&fl[]=description&fl[]=year&fl[]=language&fl[]=downloads" +
                "&sort[]=$sort&rows=$limit&page=1&output=json"

            val request = Request.Builder()
                .url(url)
                .header("User-Agent", USER_AGENT)
                .get()
                .build()

            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    error("Internet Archive search failed (HTTP ${response.code})")
                }
                val body = response.body?.string().orEmpty()
                parseSearchResponse(body, baseUrl.trimEnd('/'), language)
            }
        }
    }

    suspend fun resolveBestMp4(identifier: String): Result<ArchiveFileInfo?> = withContext(Dispatchers.IO) {
        runCatching {
            val cleanId = identifier.trim()
            require(cleanId.isNotEmpty()) { "Missing Archive.org identifier" }
            val url = "${baseUrl.trimEnd('/')}/metadata/${encodePathSegment(cleanId)}"
            val request = Request.Builder()
                .url(url)
                .header("User-Agent", USER_AGENT)
                .get()
                .build()

            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    error("Failed to fetch movie files (HTTP ${response.code})")
                }
                val body = response.body?.string().orEmpty()
                parseMetadataForBestMp4(cleanId, body, baseUrl.trimEnd('/'))
            }
        }
    }

    companion object {
        private const val USER_AGENT = "VelocityX/2.8.0 (Android)"

        private fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .followRedirects(true)
            .build()

        internal fun encodePathSegment(segment: String): String {
            return URLEncoder.encode(segment, "UTF-8").replace("+", "%20")
        }

        internal fun parseSearchResponse(
            json: String,
            rootUrl: String,
            selectedLanguage: MovieLanguage = MovieLanguage.ALL
        ): List<MovieItem> {
            val root = JSONObject(json)
            val docs = root.optJSONObject("response")?.optJSONArray("docs") ?: return emptyList()
            val results = ArrayList<MovieItem>(docs.length())
            for (i in 0 until docs.length()) {
                val doc = docs.optJSONObject(i) ?: continue
                val id = doc.optString("identifier").trim()
                val title = doc.optString("title").trim()
                if (id.isEmpty() || title.isEmpty()) continue
                val desc = extractStringOrFirst(doc, "description")
                    .replace(Regex("<[^>]+>"), " ")
                    .replace(Regex("\\s+"), " ")
                    .trim()
                val year = extractStringOrFirst(doc, "year").trim()
                val rawLang = extractStringOrFirst(doc, "language").trim()
                val langCode = mapArchiveLanguageToCode(rawLang).ifBlank { selectedLanguage.tmdbCode }

                results.add(
                    MovieItem(
                        id = "ia_$id",
                        source = MovieSource.ARCHIVE_ORG,
                        title = title,
                        overview = desc,
                        languageCode = langCode,
                        releaseDate = year,
                        rating = 0.0,
                        posterUrl = "$rootUrl/services/img/${encodePathSegment(id)}",
                        externalPageUrl = "$rootUrl/details/${encodePathSegment(id)}"
                    )
                )
            }
            return results
        }

        internal fun parseMetadataForBestMp4(
            identifier: String,
            json: String,
            rootUrl: String
        ): ArchiveFileInfo? {
            val root = JSONObject(json)
            val files = root.optJSONArray("files") ?: return null
            var best: ArchiveFileInfo? = null
            var bestScore = -1

            for (i in 0 until files.length()) {
                val f = files.optJSONObject(i) ?: continue
                val name = f.optString("name").trim()
                if (name.isEmpty() || !name.endsWith(".mp4", ignoreCase = true)) continue
                val size = f.optString("size").toLongOrNull() ?: f.optLong("size", 0L)
                if (size <= 0L) continue
                val format = f.optString("format").lowercase()
                val lowerName = name.lowercase()

                // Prefer full-quality MPEG4/h.264 over low-res 512kb preview encodes
                var score = 0
                if (format.contains("mpeg4") || format.contains("h.264")) score += 40
                if (!lowerName.contains("512kb") && !lowerName.contains("sample") && !lowerName.contains("trailer")) {
                    score += 30
                }
                if (size in (10L * 1024 * 1024)..(4L * 1024 * 1024 * 1024)) score += 20
                else if (size > 2L * 1024 * 1024) score += 10
                if (name.count { it == '/' } == 0) score += 5

                if (score > bestScore || (score == bestScore && size > (best?.sizeBytes ?: 0L))) {
                    bestScore = score
                    val encodedParts = name.split("/").joinToString("/") { encodePathSegment(it) }
                    val dlUrl = "$rootUrl/download/${encodePathSegment(identifier)}/$encodedParts"
                    best = ArchiveFileInfo(
                        fileName = name.substringAfterLast('/'),
                        downloadUrl = dlUrl,
                        sizeBytes = size
                    )
                }
            }
            return best
        }

        private fun extractStringOrFirst(obj: JSONObject, key: String): String {
            val arr = obj.optJSONArray(key)
            if (arr != null && arr.length() > 0) {
                return arr.optString(0, "")
            }
            return obj.optString(key, "")
        }

        private fun mapArchiveLanguageToCode(raw: String): String {
            val lower = raw.lowercase()
            return when {
                lower.contains("malayalam") || lower == "mal" || lower == "ml" -> "ml"
                lower.contains("telugu") || lower == "tel" || lower == "te" -> "te"
                lower.contains("tamil") || lower == "tam" || lower == "ta" -> "ta"
                lower.contains("hindi") || lower == "hin" || lower == "hi" -> "hi"
                lower.contains("kannada") || lower == "kan" || lower == "kn" -> "kn"
                lower.contains("english") || lower == "eng" || lower == "en" -> "en"
                lower.contains("korean") || lower == "kor" || lower == "ko" -> "ko"
                lower.contains("japanese") || lower == "jpn" || lower == "ja" -> "ja"
                else -> ""
            }
        }
    }
}
