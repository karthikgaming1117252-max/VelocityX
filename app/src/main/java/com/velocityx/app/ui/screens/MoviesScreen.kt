package com.velocityx.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bookmark
import androidx.compose.material.icons.rounded.BookmarkBorder
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.OpenInNew
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.velocityx.app.core.movies.ArchiveOrgClient
import com.velocityx.app.core.movies.MovieFeedTab
import com.velocityx.app.core.movies.MovieItem
import com.velocityx.app.core.movies.MovieLanguage
import com.velocityx.app.core.movies.MovieSource
import com.velocityx.app.core.movies.MoviesConfig
import com.velocityx.app.core.movies.OttProvider
import com.velocityx.app.core.movies.TmdbClient
import com.velocityx.app.core.util.FormatUtils
import com.velocityx.app.ui.components.GlassCard
import com.velocityx.app.ui.theme.VelocityColors
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun MoviesScreen(
    config: MoviesConfig,
    watchlist: List<MovieItem>,
    archiveClient: ArchiveOrgClient,
    tmdbClient: TmdbClient,
    onDownloadDirect: (url: String, fileName: String) -> Unit,
    onWatchDirect: (url: String, fileName: String) -> Unit,
    onOpenExternal: (url: String) -> Unit,
    onToggleWatchlist: (MovieItem) -> Unit,
    onCheckWatchlistOttNow: () -> Unit,
    onMarkOttSeen: () -> Unit,
    onOpenSettings: () -> Unit
) {
    val scope = rememberCoroutineScope()
    var selectedFeed by remember {
        mutableStateOf(
            if (config.isTmdbConfigured) MovieFeedTab.NEW_ON_OTT else MovieFeedTab.FREE_DOWNLOADS
        )
    }
    var selectedLanguage by remember(config.defaultLanguage) {
        mutableStateOf(config.defaultLanguage)
    }
    var searchQuery by remember { mutableStateOf("") }
    var isLoading by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var statusMessage by remember { mutableStateOf<String?>(null) }
    var feedItems by remember { mutableStateOf<List<MovieItem>>(emptyList()) }
    var busyMovieId by remember { mutableStateOf<String?>(null) }
    val providerCache = remember { mutableStateMapOf<Int, Pair<String?, List<OttProvider>>>() }
    val loadingProviderIds = remember { mutableStateMapOf<Int, Boolean>() }

    val watchlistIds = remember(watchlist) { watchlist.map { it.id }.toSet() }
    val ottUpdateCount = remember(watchlist) { watchlist.count { it.newlyOnOtt } }

    fun loadFeed() {
        if (selectedFeed == MovieFeedTab.WATCHLIST) {
            onMarkOttSeen()
            errorMessage = null
            statusMessage = null
            return
        }
        if ((selectedFeed == MovieFeedTab.NEW_ON_OTT || selectedFeed == MovieFeedTab.NEW_RELEASES) &&
            !config.isTmdbConfigured
        ) {
            feedItems = emptyList()
            errorMessage = null
            return
        }
        scope.launch {
            isLoading = true
            errorMessage = null
            statusMessage = null
            val q = searchQuery.trim()
            val result = when (selectedFeed) {
                MovieFeedTab.FREE_DOWNLOADS -> archiveClient.searchMovies(
                    query = q,
                    language = selectedLanguage
                )
                MovieFeedTab.NEW_ON_OTT -> {
                    if (q.isNotEmpty()) {
                        tmdbClient.searchMovies(config.tmdbApiKey, q, selectedLanguage)
                    } else {
                        tmdbClient.discoverNewOnOtt(config.tmdbApiKey, selectedLanguage, config.region)
                    }
                }
                MovieFeedTab.NEW_RELEASES -> {
                    if (q.isNotEmpty()) {
                        tmdbClient.searchMovies(config.tmdbApiKey, q, selectedLanguage)
                    } else {
                        tmdbClient.discoverNewReleases(config.tmdbApiKey, selectedLanguage, config.region)
                    }
                }
                MovieFeedTab.WATCHLIST -> Result.success(watchlist)
            }
            result.onSuccess { list ->
                feedItems = list
                statusMessage = when {
                    list.isEmpty() -> "No movies found for ${selectedLanguage.displayName}. Try another language or keyword."
                    selectedFeed == MovieFeedTab.FREE_DOWNLOADS ->
                        "Showing ${list.size} free, ad-free public movies (direct MP4)."
                    else ->
                        "Live TMDB list • ${list.size} movies (${config.region} OTT)"
                }
            }.onFailure { err ->
                errorMessage = err.message ?: "Unable to load movies"
            }
            isLoading = false
        }
    }

    LaunchedEffect(selectedFeed, selectedLanguage, config.tmdbApiKey) {
        loadFeed()
    }

    fun fetchProvidersIfNeeded(movie: MovieItem) {
        val tmdbId = movie.tmdbNumericId ?: return
        if (!config.isTmdbConfigured) return
        if (providerCache.containsKey(tmdbId) || loadingProviderIds[tmdbId] == true) return
        loadingProviderIds[tmdbId] = true
        scope.launch {
            tmdbClient.fetchOttProviders(config.tmdbApiKey, tmdbId, config.region)
                .onSuccess { pair ->
                    providerCache[tmdbId] = pair
                }
            loadingProviderIds[tmdbId] = false
        }
    }

    fun resolveArchiveAndRun(movie: MovieItem, watchWhileDownloading: Boolean) {
        val iaId = movie.archiveIdentifier ?: return
        busyMovieId = movie.id
        scope.launch {
            archiveClient.resolveBestMp4(iaId)
                .onSuccess { fileInfo ->
                    if (fileInfo == null) {
                        errorMessage = "No direct MP4 stream found for \"${movie.title}\"."
                    } else {
                        if (watchWhileDownloading) {
                            onWatchDirect(fileInfo.downloadUrl, fileInfo.fileName)
                        } else {
                            onDownloadDirect(fileInfo.downloadUrl, fileInfo.fileName)
                        }
                    }
                }
                .onFailure { err ->
                    errorMessage = err.message ?: "Failed to resolve movie link"
                }
            busyMovieId = null
        }
    }

    val fieldColors = OutlinedTextFieldDefaults.colors(
        focusedBorderColor = VelocityColors.ElectricBlue,
        unfocusedBorderColor = VelocityColors.GlassBorder,
        focusedTextColor = VelocityColors.TextPrimary,
        unfocusedTextColor = VelocityColors.TextPrimary,
        focusedLabelColor = VelocityColors.ElectricBlueLight,
        unfocusedLabelColor = VelocityColors.TextSecondary,
        cursorColor = VelocityColors.ElectricBlue
    )

    val displayedItems = if (selectedFeed == MovieFeedTab.WATCHLIST) {
        if (selectedLanguage == MovieLanguage.ALL) watchlist
        else watchlist.filter { it.languageCode.equals(selectedLanguage.tmdbCode, ignoreCase = true) }
    } else {
        feedItems
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(VelocityColors.Background)
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Spacer(Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Rounded.Movie,
                            contentDescription = null,
                            tint = VelocityColors.ElectricBlue,
                            modifier = Modifier.size(22.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text("Movies", style = MaterialTheme.typography.headlineMedium)
                    }
                    Text(
                        text = "100% Free & Ad-Free • All Languages • Live OTT Updates",
                        style = MaterialTheme.typography.bodySmall,
                        color = VelocityColors.TextSecondary
                    )
                }
                IconButton(
                    onClick = {
                        if (selectedFeed == MovieFeedTab.WATCHLIST) {
                            onCheckWatchlistOttNow()
                        } else {
                            loadFeed()
                        }
                    }
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Refresh,
                        contentDescription = "Refresh movies",
                        tint = VelocityColors.ElectricBlueLight
                    )
                }
            }
        }

        // Feed tabs
        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                MovieFeedTab.entries.forEach { tab ->
                    val selected = selectedFeed == tab
                    val label = if (tab == MovieFeedTab.WATCHLIST && ottUpdateCount > 0) {
                        "${tab.label} ($ottUpdateCount)"
                    } else tab.label
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(20.dp))
                            .background(
                                if (selected) VelocityColors.ElectricBlue
                                else VelocityColors.SurfaceElevated
                            )
                            .clickable { selectedFeed = tab }
                            .padding(horizontal = 14.dp, vertical = 8.dp)
                    ) {
                        Text(
                            text = label,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            color = if (selected) Color(0xFF031326) else VelocityColors.TextPrimary
                        )
                    }
                }
            }
        }

        // Language filter chips
        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                MovieLanguage.entries.forEach { lang ->
                    val selected = selectedLanguage == lang
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(16.dp))
                            .background(
                                if (selected) VelocityColors.ElectricBlueDim
                                else VelocityColors.Surface
                            )
                            .clickable { selectedLanguage = lang }
                            .padding(horizontal = 12.dp, vertical = 6.dp)
                    ) {
                        Text(
                            text = lang.displayName,
                            fontSize = 11.sp,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                            color = if (selected) VelocityColors.ElectricBlueLight else VelocityColors.TextSecondary
                        )
                    }
                }
            }
        }

        // Search bar
        if (selectedFeed != MovieFeedTab.WATCHLIST) {
            item {
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    placeholder = {
                        Text(
                            text = if (selectedFeed == MovieFeedTab.FREE_DOWNLOADS) {
                                "Search free classic / open movies..."
                            } else {
                                "Search any movie (Malayalam, Tamil, Telugu, English...)"
                            },
                            fontSize = 13.sp,
                            color = VelocityColors.TextMuted
                        )
                    },
                    singleLine = true,
                    colors = fieldColors,
                    leadingIcon = {
                        Icon(Icons.Rounded.Search, contentDescription = null, tint = VelocityColors.TextMuted)
                    },
                    trailingIcon = {
                        IconButton(onClick = { loadFeed() }) {
                            Icon(
                                Icons.Rounded.PlayArrow,
                                contentDescription = "Search",
                                tint = VelocityColors.ElectricBlueLight
                            )
                        }
                    },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { loadFeed() }),
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }

        // TMDB setup prompt when on OTT / New Releases tab without API key
        if ((selectedFeed == MovieFeedTab.NEW_ON_OTT || selectedFeed == MovieFeedTab.NEW_RELEASES) &&
            !config.isTmdbConfigured
        ) {
            item {
                GlassCard(
                    modifier = Modifier.fillMaxWidth(),
                    borderColor = VelocityColors.ElectricBlue.copy(alpha = 0.4f)
                ) {
                    Text(
                        text = "Enable Live All-Language & OTT Releases",
                        style = MaterialTheme.typography.titleMedium,
                        color = VelocityColors.ElectricBlueLight
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = "To fetch new Malayalam, Telugu, Tamil, Hindi, English & worldwide movies and auto-update when they land on OTT in India (ad-free & free), paste a free TMDB API key in Settings.",
                        style = MaterialTheme.typography.bodySmall,
                        color = VelocityColors.TextSecondary
                    )
                    Spacer(Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = onOpenSettings,
                            colors = ButtonDefaults.buttonColors(containerColor = VelocityColors.ElectricBlue)
                        ) {
                            Text("Add TMDB Key", color = Color(0xFF031326), fontWeight = FontWeight.Bold, fontSize = 12.sp)
                        }
                        Button(
                            onClick = { onOpenExternal("https://www.themoviedb.org/settings/api") },
                            colors = ButtonDefaults.buttonColors(containerColor = VelocityColors.SurfaceElevated)
                        ) {
                            Text("Get Free Key", color = VelocityColors.TextPrimary, fontSize = 12.sp)
                        }
                    }
                }
            }
        }

        // Watchlist last-checked info
        if (selectedFeed == MovieFeedTab.WATCHLIST) {
            item {
                val lastCheckedText = if (config.lastOttCheckEpochMs > 0L) {
                    val fmt = SimpleDateFormat("dd MMM, hh:mm a", Locale.getDefault())
                    "Last OTT check: ${fmt.format(Date(config.lastOttCheckEpochMs))}"
                } else {
                    "Save any movie from New Releases to get notified when it lands on OTT."
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = lastCheckedText,
                        fontSize = 11.sp,
                        color = VelocityColors.TextMuted,
                        modifier = Modifier.weight(1f)
                    )
                    if (config.isTmdbConfigured && watchlist.any { it.source == MovieSource.TMDB_OTT }) {
                        Text(
                            text = "Check Now",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            color = VelocityColors.ElectricBlueLight,
                            modifier = Modifier
                                .clickable { onCheckWatchlistOttNow() }
                                .padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    }
                }
            }
        }

        if (isLoading) {
            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 24.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    CircularProgressIndicator(
                        color = VelocityColors.ElectricBlue,
                        modifier = Modifier.size(22.dp),
                        strokeWidth = 2.dp
                    )
                    Spacer(Modifier.width(10.dp))
                    Text("Loading movies...", fontSize = 13.sp, color = VelocityColors.TextSecondary)
                }
            }
        } else if (!errorMessage.isNullOrBlank()) {
            item {
                GlassCard(
                    modifier = Modifier.fillMaxWidth(),
                    borderColor = VelocityColors.Danger.copy(alpha = 0.5f)
                ) {
                    Text(errorMessage.orEmpty(), fontSize = 12.sp, color = VelocityColors.Danger)
                }
            }
        } else if (!statusMessage.isNullOrBlank() && selectedFeed != MovieFeedTab.WATCHLIST) {
            item {
                Text(
                    text = statusMessage.orEmpty(),
                    fontSize = 11.sp,
                    color = VelocityColors.TextMuted
                )
            }
        }

        if (!isLoading && displayedItems.isEmpty() && selectedFeed == MovieFeedTab.WATCHLIST) {
            item {
                GlassCard(modifier = Modifier.fillMaxWidth()) {
                    Text(
                        text = "Your Watchlist is empty. Tap the bookmark icon on any movie to track when it releases on OTT in India.",
                        style = MaterialTheme.typography.bodySmall,
                        color = VelocityColors.TextSecondary
                    )
                }
            }
        }

        items(displayedItems, key = { "${selectedFeed.name}_${it.id}" }) { movie ->
            val tmdbId = movie.tmdbNumericId
            val cached = tmdbId?.let { providerCache[it] }
            val displayProviders = cached?.second ?: movie.ottProviders
            val displayOttLink = cached?.first ?: movie.ottLink ?: movie.externalPageUrl

            if (tmdbId != null && config.isTmdbConfigured && selectedFeed != MovieFeedTab.WATCHLIST) {
                LaunchedEffect(tmdbId) {
                    fetchProvidersIfNeeded(movie)
                }
            }

            MovieCard(
                movie = movie,
                ottProviders = displayProviders,
                ottLink = displayOttLink,
                isBookmarked = movie.id in watchlistIds,
                isBusy = busyMovieId == movie.id,
                onDownloadDirect = { resolveArchiveAndRun(movie, watchWhileDownloading = false) },
                onWatchDirect = { resolveArchiveAndRun(movie, watchWhileDownloading = true) },
                onOpenExternal = { url -> onOpenExternal(url) },
                onToggleWatchlist = {
                    onToggleWatchlist(
                        movie.copy(
                            ottProviders = displayProviders,
                            ottLink = displayOttLink
                        )
                    )
                }
            )
        }

        item { Spacer(Modifier.height(16.dp)) }
    }
}

@Composable
private fun MovieCard(
    movie: MovieItem,
    ottProviders: List<OttProvider>,
    ottLink: String,
    isBookmarked: Boolean,
    isBusy: Boolean,
    onDownloadDirect: () -> Unit,
    onWatchDirect: () -> Unit,
    onOpenExternal: (String) -> Unit,
    onToggleWatchlist: () -> Unit
) {
    GlassCard(
        modifier = Modifier.fillMaxWidth(),
        borderColor = if (movie.newlyOnOtt) VelocityColors.Success.copy(alpha = 0.55f) else VelocityColors.GlassBorder
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.Top
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = movie.title,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(4.dp))
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (movie.releaseDate.isNotBlank()) {
                        InfoPill(movie.releaseDate.take(10), VelocityColors.SurfaceElevated, VelocityColors.TextSecondary)
                    }
                    if (movie.languageLabel.isNotBlank()) {
                        InfoPill(movie.languageLabel, VelocityColors.ElectricBlueDim, VelocityColors.ElectricBlueLight)
                    }
                    if (movie.rating > 0.0) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                Icons.Rounded.Star,
                                contentDescription = null,
                                tint = VelocityColors.Warning,
                                modifier = Modifier.size(13.dp)
                            )
                            Spacer(Modifier.width(2.dp))
                            Text(
                                text = String.format(Locale.US, "%.1f", movie.rating),
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                color = VelocityColors.TextPrimary
                            )
                        }
                    }
                    if (movie.newlyOnOtt) {
                        InfoPill("NEW ON OTT", VelocityColors.Success.copy(alpha = 0.18f), VelocityColors.Success)
                    }
                }
            }
            IconButton(onClick = onToggleWatchlist) {
                Icon(
                    imageVector = if (isBookmarked) Icons.Rounded.Bookmark else Icons.Rounded.BookmarkBorder,
                    contentDescription = "Watchlist",
                    tint = if (isBookmarked) VelocityColors.ElectricBlueLight else VelocityColors.TextMuted
                )
            }
        }

        if (movie.overview.isNotBlank()) {
            Spacer(Modifier.height(6.dp))
            Text(
                text = movie.overview,
                fontSize = 12.sp,
                color = VelocityColors.TextSecondary,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis
            )
        }

        if (movie.source == MovieSource.TMDB_OTT && ottProviders.isNotEmpty()) {
            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                ottProviders.take(6).forEach { p ->
                    val bg = if (p.kind == "Stream" || p.kind == "Free") {
                        VelocityColors.Success.copy(alpha = 0.16f)
                    } else {
                        VelocityColors.SurfaceElevated
                    }
                    val fg = if (p.kind == "Stream" || p.kind == "Free") {
                        VelocityColors.Success
                    } else {
                        VelocityColors.TextSecondary
                    }
                    InfoPill("${p.name} (${p.kind})", bg, fg)
                }
            }
        }

        Spacer(Modifier.height(10.dp))
        if (movie.source == MovieSource.ARCHIVE_ORG) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    onClick = onDownloadDirect,
                    enabled = !isBusy,
                    modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.buttonColors(containerColor = VelocityColors.ElectricBlue)
                ) {
                    if (isBusy) {
                        CircularProgressIndicator(
                            color = Color(0xFF031326),
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp
                        )
                    } else {
                        Icon(
                            Icons.Rounded.Download,
                            contentDescription = null,
                            tint = Color(0xFF031326),
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(
                            text = if (movie.fileSizeBytes > 0L) {
                                "TURBO ${FormatUtils.formatBytes(movie.fileSizeBytes)}"
                            } else "TURBO",
                            color = Color(0xFF031326),
                            fontWeight = FontWeight.Bold,
                            fontSize = 12.sp
                        )
                    }
                }
                Button(
                    onClick = onWatchDirect,
                    enabled = !isBusy,
                    modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.buttonColors(containerColor = VelocityColors.SurfaceElevated)
                ) {
                    Icon(
                        Icons.Rounded.PlayArrow,
                        contentDescription = null,
                        tint = VelocityColors.ElectricBlueLight,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(4.dp))
                    Text("Watch Live", color = VelocityColors.TextPrimary, fontSize = 12.sp)
                }
            }
        } else {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    onClick = { onOpenExternal(ottLink.ifBlank { movie.externalPageUrl }) },
                    modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.buttonColors(containerColor = VelocityColors.ElectricBlue)
                ) {
                    Icon(
                        Icons.Rounded.OpenInNew,
                        contentDescription = null,
                        tint = Color(0xFF031326),
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = if (ottProviders.isNotEmpty()) "Open OTT Page" else "View Details",
                        color = Color(0xFF031326),
                        fontWeight = FontWeight.Bold,
                        fontSize = 12.sp
                    )
                }
            }
        }
    }
}

@Composable
private fun InfoPill(text: String, bg: Color, fg: Color) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .background(bg)
            .padding(horizontal = 8.dp, vertical = 3.dp)
    ) {
        Text(text = text, fontSize = 10.sp, fontWeight = FontWeight.Bold, color = fg)
    }
}
