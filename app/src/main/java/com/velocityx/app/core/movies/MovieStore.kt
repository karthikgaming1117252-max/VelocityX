package com.velocityx.app.core.movies

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

class MovieStore(context: Context) {

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val _config = MutableStateFlow(loadConfig())
    val config: StateFlow<MoviesConfig> = _config.asStateFlow()

    private val _watchlist = MutableStateFlow(loadWatchlist())
    val watchlist: StateFlow<List<MovieItem>> = _watchlist.asStateFlow()

    private val _ottUpdateCount = MutableStateFlow(_watchlist.value.count { it.newlyOnOtt })
    val ottUpdateCount: StateFlow<Int> = _ottUpdateCount.asStateFlow()

    fun updateConfig(transform: (MoviesConfig) -> MoviesConfig) {
        val next = transform(_config.value)
        _config.value = next
        prefs.edit()
            .putString(KEY_TMDB_API_KEY, next.tmdbApiKey.trim())
            .putString(KEY_DEFAULT_LANG, next.defaultLanguage.tmdbCode)
            .putBoolean(KEY_AUTO_CHECK_OTT, next.autoCheckOttUpdates)
            .putLong(KEY_LAST_OTT_CHECK, next.lastOttCheckEpochMs)
            .putString(KEY_REGION, next.region.ifBlank { "IN" })
            .apply()
    }

    fun toggleWatchlist(item: MovieItem): Boolean {
        val current = _watchlist.value
        val exists = current.any { it.id == item.id }
        val next = if (exists) {
            current.filterNot { it.id == item.id }
        } else {
            listOf(item.copy(newlyOnOtt = false)) + current
        }
        saveWatchlist(next)
        return !exists
    }

    fun updateWatchlistItem(updated: MovieItem) {
        val next = _watchlist.value.map { if (it.id == updated.id) updated else it }
        saveWatchlist(next)
    }

    fun replaceWatchlist(items: List<MovieItem>) {
        saveWatchlist(items)
    }

    fun markOttUpdatesSeen() {
        val current = _watchlist.value
        if (current.none { it.newlyOnOtt }) return
        saveWatchlist(current.map { it.copy(newlyOnOtt = false) })
    }

    private fun saveWatchlist(items: List<MovieItem>) {
        _watchlist.value = items
        _ottUpdateCount.value = items.count { it.newlyOnOtt }
        val arr = JSONArray()
        items.forEach { arr.put(it.toJson()) }
        prefs.edit().putString(KEY_WATCHLIST, arr.toString()).apply()
    }

    private fun loadConfig(): MoviesConfig {
        return MoviesConfig(
            tmdbApiKey = prefs.getString(KEY_TMDB_API_KEY, "").orEmpty().trim(),
            defaultLanguage = MovieLanguage.fromCode(prefs.getString(KEY_DEFAULT_LANG, "")),
            autoCheckOttUpdates = prefs.getBoolean(KEY_AUTO_CHECK_OTT, true),
            lastOttCheckEpochMs = prefs.getLong(KEY_LAST_OTT_CHECK, 0L),
            region = prefs.getString(KEY_REGION, "IN").orEmpty().ifBlank { "IN" }
        )
    }

    private fun loadWatchlist(): List<MovieItem> {
        val raw = prefs.getString(KEY_WATCHLIST, null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    add(obj.toMovieItem())
                }
            }
        }.getOrDefault(emptyList())
    }

    private fun MovieItem.toJson(): JSONObject {
        val providersArr = JSONArray()
        ottProviders.forEach { p ->
            providersArr.put(
                JSONObject()
                    .put("id", p.id)
                    .put("name", p.name)
                    .put("logoUrl", p.logoUrl ?: JSONObject.NULL)
                    .put("kind", p.kind)
            )
        }
        return JSONObject()
            .put("id", id)
            .put("source", source.name)
            .put("title", title)
            .put("overview", overview)
            .put("languageCode", languageCode)
            .put("releaseDate", releaseDate)
            .put("rating", rating)
            .put("posterUrl", posterUrl ?: JSONObject.NULL)
            .put("directDownloadUrl", directDownloadUrl ?: JSONObject.NULL)
            .put("fileSizeBytes", fileSizeBytes)
            .put("externalPageUrl", externalPageUrl)
            .put("ottLink", ottLink ?: JSONObject.NULL)
            .put("newlyOnOtt", newlyOnOtt)
            .put("ottProviders", providersArr)
    }

    private fun JSONObject.toMovieItem(): MovieItem {
        val providers = buildList {
            val arr = optJSONArray("ottProviders")
            if (arr != null) {
                for (i in 0 until arr.length()) {
                    val p = arr.optJSONObject(i) ?: continue
                    add(
                        OttProvider(
                            id = p.optInt("id"),
                            name = p.optString("name"),
                            logoUrl = p.optString("logoUrl").takeIf { it.isNotBlank() && it != "null" },
                            kind = p.optString("kind", "Stream")
                        )
                    )
                }
            }
        }
        val source = runCatching {
            MovieSource.valueOf(optString("source", MovieSource.TMDB_OTT.name))
        }.getOrDefault(MovieSource.TMDB_OTT)
        return MovieItem(
            id = optString("id"),
            source = source,
            title = optString("title"),
            overview = optString("overview"),
            languageCode = optString("languageCode"),
            releaseDate = optString("releaseDate"),
            rating = optDouble("rating", 0.0),
            posterUrl = optString("posterUrl").takeIf { it.isNotBlank() && it != "null" },
            directDownloadUrl = optString("directDownloadUrl").takeIf { it.isNotBlank() && it != "null" },
            fileSizeBytes = optLong("fileSizeBytes", 0L),
            externalPageUrl = optString("externalPageUrl"),
            ottProviders = providers,
            ottLink = optString("ottLink").takeIf { it.isNotBlank() && it != "null" },
            newlyOnOtt = optBoolean("newlyOnOtt", false)
        )
    }

    companion object {
        private const val PREFS_NAME = "velocityx_movies_prefs"
        private const val KEY_TMDB_API_KEY = "tmdb_api_key"
        private const val KEY_DEFAULT_LANG = "default_lang"
        private const val KEY_AUTO_CHECK_OTT = "auto_check_ott"
        private const val KEY_LAST_OTT_CHECK = "last_ott_check"
        private const val KEY_REGION = "region"
        private const val KEY_WATCHLIST = "watchlist_json"
    }
}
