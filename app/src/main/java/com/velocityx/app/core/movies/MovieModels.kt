package com.velocityx.app.core.movies

enum class MovieLanguage(
    val displayName: String,
    val tmdbCode: String,
    val archiveQueryName: String
) {
    ALL("All", "", ""),
    MALAYALAM("Malayalam", "ml", "Malayalam"),
    TELUGU("Telugu", "te", "Telugu"),
    TAMIL("Tamil", "ta", "Tamil"),
    HINDI("Hindi", "hi", "Hindi"),
    ENGLISH("English", "en", "English"),
    KANNADA("Kannada", "kn", "Kannada"),
    KOREAN("Korean", "ko", "Korean"),
    JAPANESE("Japanese", "ja", "Japanese");

    companion object {
        fun fromCode(code: String?): MovieLanguage {
            if (code.isNullOrBlank()) return ALL
            return entries.firstOrNull { it.tmdbCode.equals(code, ignoreCase = true) } ?: ALL
        }
    }
}

enum class MovieSource {
    ARCHIVE_ORG,
    TMDB_OTT
}

enum class MovieFeedTab(val label: String) {
    FREE_DOWNLOADS("Free Downloads"),
    NEW_ON_OTT("New on OTT"),
    NEW_RELEASES("New Releases"),
    WATCHLIST("Watchlist")
}

data class OttProvider(
    val id: Int,
    val name: String,
    val logoUrl: String? = null,
    val kind: String = "Stream"
)

data class MovieItem(
    val id: String,
    val source: MovieSource,
    val title: String,
    val overview: String = "",
    val languageCode: String = "",
    val releaseDate: String = "",
    val rating: Double = 0.0,
    val posterUrl: String? = null,
    val directDownloadUrl: String? = null,
    val fileSizeBytes: Long = 0L,
    val externalPageUrl: String = "",
    val ottProviders: List<OttProvider> = emptyList(),
    val ottLink: String? = null,
    val newlyOnOtt: Boolean = false
) {
    val languageLabel: String
        get() = MovieLanguage.fromCode(languageCode).takeIf { it != MovieLanguage.ALL }?.displayName
            ?: languageCode.uppercase()

    val hasStreamingOtt: Boolean
        get() = ottProviders.any { it.kind == "Stream" || it.kind == "Free" }

    val tmdbNumericId: Int?
        get() = if (source == MovieSource.TMDB_OTT) id.removePrefix("tmdb_").toIntOrNull() else null

    val archiveIdentifier: String?
        get() = if (source == MovieSource.ARCHIVE_ORG) id.removePrefix("ia_") else null
}

data class ArchiveFileInfo(
    val fileName: String,
    val downloadUrl: String,
    val sizeBytes: Long
)

data class MoviesConfig(
    val tmdbApiKey: String = "",
    val defaultLanguage: MovieLanguage = MovieLanguage.ALL,
    val autoCheckOttUpdates: Boolean = true,
    val lastOttCheckEpochMs: Long = 0L,
    val region: String = "IN"
) {
    val isTmdbConfigured: Boolean
        get() = tmdbApiKey.isNotBlank()
}
