package com.velocityx.app.core.movies

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.net.URLEncoder
import java.time.LocalDate
import java.util.concurrent.TimeUnit

class TmdbClient(
    private val baseUrl: String = "https://api.themoviedb.org/3",
    private val client: OkHttpClient = defaultClient()
) {

    suspend fun discoverNewOnOtt(
        apiKey: String,
        language: MovieLanguage = MovieLanguage.ALL,
        region: String = "IN",
        page: Int = 1,
        todayIso: String = LocalDate.now().toString()
    ): Result<List<MovieItem>> = withContext(Dispatchers.IO) {
        runCatching {
            val cleanKey = apiKey.trim()
            require(cleanKey.isNotEmpty()) { "Add your free TMDB API key in Settings to load live OTT releases." }
            val langParam = if (language != MovieLanguage.ALL && language.tmdbCode.isNotBlank()) {
                "&with_original_language=${URLEncoder.encode(language.tmdbCode, "UTF-8")}"
            } else ""
            val url = "${baseUrl.trimEnd('/')}/discover/movie" +
                "?api_key=${URLEncoder.encode(cleanKey, "UTF-8")}" +
                "&watch_region=${URLEncoder.encode(region, "UTF-8")}" +
                "&with_watch_monetization_types=${URLEncoder.encode("flatrate|free", "UTF-8")}" +
                "&sort_by=primary_release_date.desc" +
                "&primary_release_date.lte=$todayIso" +
                "&include_adult=false" +
                "&page=$page" +
                langParam
            fetchMovieList(url)
        }
    }

    suspend fun discoverNewReleases(
        apiKey: String,
        language: MovieLanguage = MovieLanguage.ALL,
        region: String = "IN",
        page: Int = 1,
        todayIso: String = LocalDate.now().toString()
    ): Result<List<MovieItem>> = withContext(Dispatchers.IO) {
        runCatching {
            val cleanKey = apiKey.trim()
            require(cleanKey.isNotEmpty()) { "Add your free TMDB API key in Settings to browse new releases." }
            val langParam = if (language != MovieLanguage.ALL && language.tmdbCode.isNotBlank()) {
                "&with_original_language=${URLEncoder.encode(language.tmdbCode, "UTF-8")}"
            } else ""
            val url = "${baseUrl.trimEnd('/')}/discover/movie" +
                "?api_key=${URLEncoder.encode(cleanKey, "UTF-8")}" +
                "&region=${URLEncoder.encode(region, "UTF-8")}" +
                "&sort_by=primary_release_date.desc" +
                "&primary_release_date.lte=$todayIso" +
                "&include_adult=false" +
                "&vote_count.gte=1" +
                "&page=$page" +
                langParam
            fetchMovieList(url)
        }
    }

    suspend fun searchMovies(
        apiKey: String,
        query: String,
        language: MovieLanguage = MovieLanguage.ALL,
        page: Int = 1
    ): Result<List<MovieItem>> = withContext(Dispatchers.IO) {
        runCatching {
            val cleanKey = apiKey.trim()
            require(cleanKey.isNotEmpty()) { "Add your free TMDB API key in Settings to search all movies." }
            val q = query.trim()
            if (q.isEmpty()) return@runCatching emptyList()
            val url = "${baseUrl.trimEnd('/')}/search/movie" +
                "?api_key=${URLEncoder.encode(cleanKey, "UTF-8")}" +
                "&query=${URLEncoder.encode(q, "UTF-8")}" +
                "&include_adult=false" +
                "&page=$page"
            val list = fetchMovieList(url)
            if (language != MovieLanguage.ALL && language.tmdbCode.isNotBlank()) {
                list.filter { it.languageCode.equals(language.tmdbCode, ignoreCase = true) }
            } else list
        }
    }

    suspend fun fetchOttProviders(
        apiKey: String,
        tmdbMovieId: Int,
        region: String = "IN"
    ): Result<Pair<String?, List<OttProvider>>> = withContext(Dispatchers.IO) {
        runCatching {
            val cleanKey = apiKey.trim()
            require(cleanKey.isNotEmpty()) { "Missing TMDB API key" }
            val url = "${baseUrl.trimEnd('/')}/movie/$tmdbMovieId/watch/providers" +
                "?api_key=${URLEncoder.encode(cleanKey, "UTF-8")}"
            val request = Request.Builder()
                .url(url)
                .header("User-Agent", USER_AGENT)
                .get()
                .build()
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    error(httpErrorMessage(response.code))
                }
                val body = response.body?.string().orEmpty()
                parseWatchProviders(body, region)
            }
        }
    }

    private fun fetchMovieList(url: String): List<MovieItem> {
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", USER_AGENT)
            .get()
            .build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                error(httpErrorMessage(response.code))
            }
            val body = response.body?.string().orEmpty()
            return parseMovieList(body)
        }
    }

    private fun httpErrorMessage(code: Int): String = when (code) {
        401 -> "Invalid TMDB API key. Check your key in Settings."
        429 -> "TMDB rate limit hit. Try again in a moment."
        else -> "TMDB request failed (HTTP $code)"
    }

    companion object {
        private const val USER_AGENT = "VelocityX/2.8.0 (Android)"
        private const val IMAGE_BASE = "https://image.tmdb.org/t/p"

        private fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .build()

        internal fun parseMovieList(json: String): List<MovieItem> {
            val root = JSONObject(json)
            val arr = root.optJSONArray("results") ?: return emptyList()
            val out = ArrayList<MovieItem>(arr.length())
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val tmdbId = obj.optInt("id", 0)
                val title = obj.optString("title").ifBlank { obj.optString("original_title") }.trim()
                if (tmdbId <= 0 || title.isEmpty()) continue
                val posterPath = obj.optString("poster_path").takeIf { it.isNotBlank() && it != "null" }
                val posterUrl = posterPath?.let { "$IMAGE_BASE/w342$it" }
                out.add(
                    MovieItem(
                        id = "tmdb_$tmdbId",
                        source = MovieSource.TMDB_OTT,
                        title = title,
                        overview = obj.optString("overview").trim(),
                        languageCode = obj.optString("original_language").trim(),
                        releaseDate = obj.optString("release_date").trim(),
                        rating = obj.optDouble("vote_average", 0.0),
                        posterUrl = posterUrl,
                        externalPageUrl = "https://www.themoviedb.org/movie/$tmdbId"
                    )
                )
            }
            return out
        }

        internal fun parseWatchProviders(
            json: String,
            region: String = "IN"
        ): Pair<String?, List<OttProvider>> {
            val root = JSONObject(json)
            val regional = root.optJSONObject("results")?.optJSONObject(region.uppercase())
                ?: return Pair(null, emptyList())
            val link = regional.optString("link").takeIf { it.isNotBlank() && it != "null" }
            val providers = mutableListOf<OttProvider>()
            val seenIds = mutableSetOf<Int>()

            fun addGroup(groupKey: String, kindLabel: String) {
                val arr = regional.optJSONArray(groupKey) ?: return
                for (i in 0 until arr.length()) {
                    val p = arr.optJSONObject(i) ?: continue
                    val id = p.optInt("provider_id", 0)
                    val name = p.optString("provider_name").trim()
                    if (id <= 0 || name.isEmpty() || !seenIds.add(id)) continue
                    val logoPath = p.optString("logo_path").takeIf { it.isNotBlank() && it != "null" }
                    providers.add(
                        OttProvider(
                            id = id,
                            name = name,
                            logoUrl = logoPath?.let { "$IMAGE_BASE/w92$it" },
                            kind = kindLabel
                        )
                    )
                }
            }

            addGroup("flatrate", "Stream")
            addGroup("free", "Free")
            addGroup("ads", "Free")
            addGroup("rent", "Rent")
            addGroup("buy", "Buy")

            return Pair(link, providers)
        }
    }
}
