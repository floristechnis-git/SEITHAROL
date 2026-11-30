package com.example.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.example.data.model.Track
import com.example.ui.theme.OutfitFontFamily
import com.example.ui.theme.SyneFontFamily
import com.example.R
import com.seitharol.data.resolver.VidLinkRawMovieStreamer
import com.seitharol.data.preferences.AppSettingsManager
import com.seitharol.ui.components.UniversalMediaThumbnail
import com.seitharol.util.ThumbnailTargetSize
import com.seitharol.util.ThumbnailUrlOptimizer
import kotlinx.coroutines.CancellationException

/**
 * Movie & TV Series Preview Screen styled with SEITHAROL's adaptive MaterialTheme.
 */
@Composable
fun MovieDetailScreen(
    seedTrack: Track,
    onBack: () -> Unit,
    onPlayMovie: (Track) -> Unit,
    onPlayEpisodeQueue: (List<Track>, Int) -> Unit,
    onDownloadMovie: (Track) -> Unit = {},
    modifier: Modifier = Modifier
) {
    val bgColor = MaterialTheme.colorScheme.background
    val surfaceColor = MaterialTheme.colorScheme.surfaceVariant
    val primaryColor = MaterialTheme.colorScheme.primary
    val onPrimaryColor = MaterialTheme.colorScheme.onPrimary
    val onBgColor = MaterialTheme.colorScheme.onBackground
    val secondaryText = MaterialTheme.colorScheme.onSurfaceVariant
    val appLogoPainter = painterResource(id = R.drawable.ic_splash_logo)
    val context = LocalContext.current
    val thumbnailSettings by remember { AppSettingsManager.getInstance(context) }.state.collectAsState()

    var preview by remember(seedTrack.id) { mutableStateOf<VidLinkRawMovieStreamer.TitlePreview?>(null) }
    var isLoading by remember(seedTrack.id) { mutableStateOf(true) }
    var selectedSeasonNumber by remember(seedTrack.id) { mutableIntStateOf(1) }
    var isSynopsisExpanded by remember(seedTrack.id) { mutableStateOf(false) }
    var availableLanguages by remember(seedTrack.id) {
        mutableStateOf<List<VidLinkRawMovieStreamer.MovieAudioLanguage>>(emptyList())
    }
    var availableProviders by remember(seedTrack.id) { mutableStateOf<List<String>>(emptyList()) }
    var selectedAudioLanguage by rememberSaveable(seedTrack.id) { mutableStateOf("") }
    var selectedProvider by rememberSaveable(seedTrack.id) { mutableStateOf("") }
    var isDiscoveryLoading by remember(seedTrack.id) { mutableStateOf(false) }
    var isLanguageMenuExpanded by remember(seedTrack.id) { mutableStateOf(false) }
    var isProviderMenuExpanded by remember(seedTrack.id) { mutableStateOf(false) }
    var discoveryByTrackId by remember(seedTrack.id) {
        mutableStateOf<Map<String, VidLinkRawMovieStreamer.MovieDetailDiscovery>>(emptyMap())
    }

    LaunchedEffect(seedTrack.id) {
        isLoading = true
        val loaded = runCatching { VidLinkRawMovieStreamer.fetchTitlePreview(seedTrack) }.getOrNull()
        preview = loaded
        if (loaded != null && loaded.seasons.isNotEmpty()) {
            selectedSeasonNumber = loaded.seasons.first().number
        }
        isLoading = false
    }

    val activeSeason = remember(preview, selectedSeasonNumber) {
        preview?.seasons?.firstOrNull { it.number == selectedSeasonNumber }
            ?: preview?.seasons?.firstOrNull()
    }

    val loadedPreview = preview
    val languageTrack = when {
        loadedPreview == null -> seedTrack
        loadedPreview.isSeries -> {
            val episode = activeSeason?.episodes?.firstOrNull()
                ?: VidLinkRawMovieStreamer.EpisodeItem(1, 1, "Episode 1", "", loadedPreview.backdrop, loadedPreview.runtime, "")
            VidLinkRawMovieStreamer.buildEpisodePlayableTrack(loadedPreview, episode)
        }
        else -> VidLinkRawMovieStreamer.buildMoviePlayableTrack(loadedPreview)
    }

    LaunchedEffect(isLoading, languageTrack.id) {
        if (isLoading) return@LaunchedEffect
        val cached = discoveryByTrackId[languageTrack.id]
        if (cached != null) {
            availableLanguages = cached.languages
            availableProviders = cached.providers
            if (selectedAudioLanguage.isNotBlank() && cached.languages.none { it.code == selectedAudioLanguage }) {
                selectedAudioLanguage = ""
            }
            if (selectedProvider.isNotBlank() && selectedProvider !in cached.providers) {
                selectedProvider = ""
            }
            return@LaunchedEffect
        }
        isDiscoveryLoading = true
        availableLanguages = emptyList()
        availableProviders = emptyList()
        try {
            val discovery = VidLinkRawMovieStreamer.fetchAvailableLanguagesAndProviders(languageTrack)
            discoveryByTrackId = discoveryByTrackId + (languageTrack.id to discovery)
            availableLanguages = discovery.languages
            availableProviders = discovery.providers
            if (selectedAudioLanguage.isNotBlank() && discovery.languages.none { it.code == selectedAudioLanguage }) {
                selectedAudioLanguage = ""
            }
            if (selectedProvider.isNotBlank() && selectedProvider !in discovery.providers) {
                selectedProvider = ""
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            availableLanguages = emptyList()
            availableProviders = emptyList()
        } finally {
            isDiscoveryLoading = false
        }
    }

    fun buildTargetPlayableTrack(): Track {
        val loaded = preview
        val target = when {
            loaded == null -> seedTrack.copy(preferredAudioLanguage = selectedAudioLanguage)
            loaded.isSeries -> {
                val seasonEps = activeSeason?.episodes.orEmpty()
                val firstEp = seasonEps.firstOrNull()
                    ?: VidLinkRawMovieStreamer.EpisodeItem(1, 1, "Episode 1", "", loaded.backdrop, loaded.runtime, "")
                VidLinkRawMovieStreamer.buildEpisodePlayableTrack(loaded, firstEp, selectedAudioLanguage)
            }
            else -> VidLinkRawMovieStreamer.buildMoviePlayableTrack(loaded, selectedAudioLanguage)
        }
        VidLinkRawMovieStreamer.setPreferredProviderForTrack(target.id, selectedProvider.ifBlank { null })
        return target
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(bgColor)
    ) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(bottom = 140.dp)
        ) {
            // 1. Hero Backdrop Banner (uncropped 16:9 / portrait-safe framing) blending smoothly into SEITHAROL theme background
            item(key = "hero_banner") {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(16f / 9f)
                        .heightIn(min = 220.dp, max = 300.dp)
                ) {
                    UniversalMediaThumbnail(
                        artUrl = preview?.backdrop?.ifBlank { preview?.poster } ?: seedTrack.artUrl,
                        isVideo = true,
                        preventPortraitCrop = true,
                        contentDescription = preview?.title ?: seedTrack.title,
                        contentScale = ContentScale.Crop,
                        targetSize = ThumbnailTargetSize.HERO_LARGE,
                        modifier = Modifier.fillMaxSize()
                    )

                    // Top subtle scrim for back button legibility
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(92.dp)
                            .align(Alignment.TopCenter)
                            .background(
                                Brush.verticalGradient(
                                    listOf(Color.Black.copy(alpha = 0.52f), Color.Transparent)
                                )
                            )
                    )

                    // Smooth bottom gradient dissolving seamlessly into SEITHAROL's theme background
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(165.dp)
                            .align(Alignment.BottomCenter)
                            .background(
                                Brush.verticalGradient(
                                    colorStops = arrayOf(
                                        0.0f to Color.Transparent,
                                        0.55f to bgColor.copy(alpha = 0.76f),
                                        1.0f to bgColor
                                    )
                                )
                            )
                    )

                    // Floating Back Button
                    Surface(
                        onClick = onBack,
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.86f),
                        shadowElevation = 4.dp,
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .statusBarsPadding()
                            .padding(horizontal = 16.dp, vertical = 12.dp)
                            .size(40.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Default.ArrowBack,
                                contentDescription = "Back",
                                tint = onBgColor,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }

                    // Bottom-Aligned Poster + Title & Key Metadata (without genre/format badge tag)
                    Row(
                        modifier = Modifier
                            .align(Alignment.BottomStart)
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.Bottom,
                        horizontalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            shadowElevation = 8.dp,
                            color = surfaceColor,
                            modifier = Modifier
                                .width(88.dp)
                                .height(132.dp)
                        ) {
                            AsyncImage(
                                model = ThumbnailUrlOptimizer.optimize(
                                    preview?.poster?.ifBlank { seedTrack.artUrl } ?: seedTrack.artUrl,
                                    thumbnailSettings.thumbnailQuality,
                                    ThumbnailTargetSize.CARD_MEDIUM,
                                    context
                                ),
                                contentDescription = preview?.title ?: seedTrack.title,
                                placeholder = appLogoPainter,
                                error = appLogoPainter,
                                fallback = appLogoPainter,
                                contentScale = ContentScale.Fit,
                                modifier = Modifier.fillMaxSize()
                            )
                        }

                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .padding(bottom = 4.dp)
                        ) {
                            Text(
                                text = preview?.title ?: seedTrack.title,
                                color = onBgColor,
                                fontFamily = SyneFontFamily,
                                fontWeight = FontWeight.Bold,
                                fontSize = 21.sp,
                                lineHeight = 25.sp,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )

                            Spacer(modifier = Modifier.height(6.dp))

                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                val rating = preview?.rating.orEmpty()
                                if (rating.isNotBlank()) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(3.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Star,
                                            contentDescription = null,
                                            tint = primaryColor,
                                            modifier = Modifier.size(14.dp)
                                        )
                                        Text(
                                            text = rating,
                                            color = onBgColor,
                                            fontFamily = OutfitFontFamily,
                                            fontWeight = FontWeight.Bold,
                                            fontSize = 12.5.sp
                                        )
                                    }
                                }
                                val year = preview?.year.orEmpty()
                                val runtime = preview?.runtime.orEmpty()
                                val metaLine = listOf(year, runtime).filter { it.isNotBlank() }.joinToString(" • ")
                                if (metaLine.isNotBlank()) {
                                    Text(
                                        text = metaLine,
                                        color = secondaryText,
                                        fontFamily = OutfitFontFamily,
                                        fontSize = 12.5.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // 2. Primary Play + Download CTA Row & Language + Source Provider Controls
            item(key = "play_cta") {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 14.dp)
                ) {
                    val isSeries = preview?.isSeries == true || VidLinkRawMovieStreamer.isSeriesTrack(seedTrack)
                    val firstEp = activeSeason?.episodes?.firstOrNull()
                    val ctaLabel = when {
                        isLoading -> "Loading details..."
                        isSeries && firstEp != null -> "Play S${firstEp.season} · E${firstEp.number}"
                        isSeries -> "Play S1 · E1"
                        else -> "Play Movie"
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Button(
                            onClick = {
                                val loaded = preview
                                if (loaded != null && loaded.isSeries) {
                                    val seasonEps = activeSeason?.episodes.orEmpty()
                                    if (seasonEps.isNotEmpty()) {
                                        val queue = seasonEps.map { ep ->
                                            VidLinkRawMovieStreamer.buildEpisodePlayableTrack(loaded, ep, selectedAudioLanguage).also { t ->
                                                VidLinkRawMovieStreamer.setPreferredProviderForTrack(t.id, selectedProvider.ifBlank { null })
                                            }
                                        }
                                        onPlayEpisodeQueue(queue, 0)
                                    } else {
                                        onPlayMovie(buildTargetPlayableTrack())
                                    }
                                } else {
                                    onPlayMovie(buildTargetPlayableTrack())
                                }
                            },
                            enabled = !isLoading,
                            shape = RoundedCornerShape(16.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = primaryColor,
                                contentColor = onPrimaryColor
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                        ) {
                            if (isLoading) {
                                CircularProgressIndicator(
                                    color = onPrimaryColor,
                                    strokeWidth = 2.dp,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                            } else {
                                Icon(
                                    imageVector = Icons.Default.PlayArrow,
                                    contentDescription = null,
                                    modifier = Modifier.size(21.dp)
                                )
                                Spacer(modifier = Modifier.width(5.dp))
                            }
                            Text(
                                text = ctaLabel,
                                fontFamily = SyneFontFamily,
                                fontWeight = FontWeight.Bold,
                                fontSize = 14.5.sp,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis
                            )
                        }

                        OutlinedButton(
                            onClick = { onDownloadMovie(buildTargetPlayableTrack()) },
                            enabled = !isLoading,
                            shape = RoundedCornerShape(16.dp),
                            contentPadding = PaddingValues(horizontal = 14.dp),
                            modifier = Modifier.height(48.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Download,
                                contentDescription = "Download",
                                modifier = Modifier.size(19.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "Save",
                                fontFamily = OutfitFontFamily,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 13.5.sp,
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(10.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(modifier = Modifier.weight(1f)) {
                            OutlinedButton(
                                onClick = { isLanguageMenuExpanded = true },
                                shape = RoundedCornerShape(13.dp),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Language,
                                    contentDescription = null,
                                    modifier = Modifier.size(15.dp)
                                )
                                Spacer(modifier = Modifier.width(5.dp))
                                Text(
                                    text = when {
                                        isDiscoveryLoading && availableLanguages.isEmpty() -> "Audio..."
                                        selectedAudioLanguage.isBlank() -> "Audio: Auto"
                                        else -> availableLanguages.firstOrNull { it.code == selectedAudioLanguage }?.label
                                            ?: VidLinkRawMovieStreamer.audioLanguageLabel(selectedAudioLanguage)
                                    },
                                    fontFamily = OutfitFontFamily,
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 12.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                Icon(
                                    imageVector = Icons.Default.ArrowDropDown,
                                    contentDescription = "Select audio language",
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                            DropdownMenu(
                                expanded = isLanguageMenuExpanded,
                                onDismissRequest = { isLanguageMenuExpanded = false }
                            ) {
                                DropdownMenuItem(
                                    text = { Text("Auto (Best available)", fontFamily = OutfitFontFamily) },
                                    onClick = {
                                        selectedAudioLanguage = ""
                                        isLanguageMenuExpanded = false
                                    }
                                )
                                availableLanguages.forEach { language ->
                                    DropdownMenuItem(
                                        text = { Text(language.label, fontFamily = OutfitFontFamily) },
                                        onClick = {
                                            selectedAudioLanguage = language.code
                                            isLanguageMenuExpanded = false
                                        }
                                    )
                                }
                            }
                        }

                        Box(modifier = Modifier.weight(1f)) {
                            OutlinedButton(
                                onClick = { isProviderMenuExpanded = true },
                                shape = RoundedCornerShape(13.dp),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Public,
                                    contentDescription = null,
                                    modifier = Modifier.size(15.dp)
                                )
                                Spacer(modifier = Modifier.width(5.dp))
                                Text(
                                    text = if (selectedProvider.isBlank()) "Source: Auto" else selectedProvider,
                                    fontFamily = OutfitFontFamily,
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 12.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                Icon(
                                    imageVector = Icons.Default.ArrowDropDown,
                                    contentDescription = "Select stream provider",
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                            DropdownMenu(
                                expanded = isProviderMenuExpanded,
                                onDismissRequest = { isProviderMenuExpanded = false }
                            ) {
                                DropdownMenuItem(
                                    text = { Text("Auto (Fastest server)", fontFamily = OutfitFontFamily) },
                                    onClick = {
                                        selectedProvider = ""
                                        isProviderMenuExpanded = false
                                    }
                                )
                                val providerChoices = availableProviders.ifEmpty {
                                    listOf("VidLink", "Videasy", "VidZee", "VixSrc", "Dahmer", "Stremio", "Archive.org", "YouTube")
                                }
                                providerChoices.forEach { providerName ->
                                    DropdownMenuItem(
                                        text = { Text(providerName, fontFamily = OutfitFontFamily) },
                                        onClick = {
                                            selectedProvider = providerName
                                            isProviderMenuExpanded = false
                                        }
                                    )
                                }
                            }
                        }
                    }

                    val genres = preview?.genres.orEmpty()
                    if (genres.isNotEmpty()) {
                        Spacer(modifier = Modifier.height(12.dp))
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(genres) { genre ->
                                Surface(
                                    shape = RoundedCornerShape(20.dp),
                                    color = surfaceColor
                                ) {
                                    Text(
                                        text = genre,
                                        color = secondaryText,
                                        fontFamily = OutfitFontFamily,
                                        fontWeight = FontWeight.Medium,
                                        fontSize = 12.sp,
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // 3. Synopsis & Cast
            val synopsis = preview?.description.orEmpty()
            if (synopsis.isNotBlank()) {
                item(key = "synopsis") {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .clickable { isSynopsisExpanded = !isSynopsisExpanded }
                            .padding(vertical = 4.dp)
                    ) {
                        Text(
                            text = synopsis,
                            color = onBgColor.copy(alpha = 0.86f),
                            fontFamily = OutfitFontFamily,
                            fontSize = 13.5.sp,
                            lineHeight = 20.sp,
                            maxLines = if (isSynopsisExpanded) 12 else 3,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (synopsis.length > 130) {
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = if (isSynopsisExpanded) "Show less" else "Read more",
                                color = primaryColor,
                                fontFamily = OutfitFontFamily,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 12.sp
                            )
                        }
                    }
                }
            }

            val cast = preview?.cast.orEmpty()
            if (cast.isNotEmpty()) {
                item(key = "cast") {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 14.dp)
                    ) {
                        Text(
                            text = "Cast",
                            color = onBgColor,
                            fontFamily = SyneFontFamily,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 15.sp,
                            modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp)
                        )
                        LazyRow(
                            contentPadding = PaddingValues(horizontal = 20.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            items(cast) { actor ->
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = surfaceColor
                                ) {
                                    Text(
                                        text = actor,
                                        color = onBgColor,
                                        fontFamily = OutfitFontFamily,
                                        fontSize = 12.sp,
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // 4. Seasons & Episodes Section (Netflix / Prime Style for Series like The Mentalist)
            val seasons = preview?.seasons.orEmpty()
            if (seasons.isNotEmpty()) {
                item(key = "seasons_header") {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 20.dp)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 20.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Episodes",
                                color = onBgColor,
                                fontFamily = SyneFontFamily,
                                fontWeight = FontWeight.Bold,
                                fontSize = 17.sp
                            )
                            Text(
                                text = "${activeSeason?.episodes?.size ?: 0} episodes",
                                color = secondaryText,
                                fontFamily = OutfitFontFamily,
                                fontSize = 12.sp
                            )
                        }

                        Spacer(modifier = Modifier.height(10.dp))

                        LazyRow(
                            contentPadding = PaddingValues(horizontal = 20.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            items(seasons, key = { "season_${it.number}" }) { season ->
                                val selected = season.number == (activeSeason?.number ?: 1)
                                Surface(
                                    onClick = { selectedSeasonNumber = season.number },
                                    shape = RoundedCornerShape(20.dp),
                                    color = if (selected) primaryColor else surfaceColor
                                ) {
                                    Text(
                                        text = season.name,
                                        color = if (selected) onPrimaryColor else secondaryText,
                                        fontFamily = OutfitFontFamily,
                                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                        fontSize = 13.sp,
                                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                                    )
                                }
                            }
                        }
                        Spacer(modifier = Modifier.height(10.dp))
                    }
                }

                val epList = activeSeason?.episodes.orEmpty()
                items(epList.indices.toList(), key = { idx -> "ep_${activeSeason?.number}_${epList[idx].number}" }) { idx ->
                    val ep = epList[idx]
                    Surface(
                        onClick = {
                            val loaded = preview ?: return@Surface
                            val queue = epList.map { VidLinkRawMovieStreamer.buildEpisodePlayableTrack(loaded, it, selectedAudioLanguage) }
                            onPlayEpisodeQueue(queue, idx)
                        },
                        shape = RoundedCornerShape(16.dp),
                        color = surfaceColor.copy(alpha = 0.65f),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp, vertical = 5.dp)
                    ) {
                        Column(modifier = Modifier.padding(10.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .width(124.dp)
                                        .aspectRatio(16f / 9f)
                                        .clip(RoundedCornerShape(0.dp))
                                        .background(MaterialTheme.colorScheme.surface)
                                ) {
                                    AsyncImage(
                                        model = ThumbnailUrlOptimizer.optimize(
                                            ep.thumbnail,
                                            thumbnailSettings.thumbnailQuality,
                                            ThumbnailTargetSize.CARD_MEDIUM,
                                            context
                                        ),
                                        contentDescription = ep.title,
                                        placeholder = appLogoPainter,
                                        error = appLogoPainter,
                                        fallback = appLogoPainter,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier.fillMaxSize()
                                    )
                                    Surface(
                                        shape = CircleShape,
                                        color = Color.Black.copy(alpha = 0.58f),
                                        modifier = Modifier
                                            .align(Alignment.Center)
                                            .size(30.dp)
                                    ) {
                                        Box(contentAlignment = Alignment.Center) {
                                            Icon(
                                                imageVector = Icons.Default.PlayArrow,
                                                contentDescription = "Play Episode",
                                                tint = Color.White,
                                                modifier = Modifier.size(18.dp)
                                            )
                                        }
                                    }
                                    Surface(
                                        shape = RoundedCornerShape(5.dp),
                                        color = Color.Black.copy(alpha = 0.78f),
                                        modifier = Modifier
                                            .align(Alignment.BottomStart)
                                            .padding(5.dp)
                                    ) {
                                        Text(
                                            text = "E${ep.number}",
                                            color = Color.White,
                                            fontFamily = OutfitFontFamily,
                                            fontWeight = FontWeight.Bold,
                                            fontSize = 10.sp,
                                            modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                                        )
                                    }
                                }

                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "${ep.number}. ${ep.title}",
                                        color = onBgColor,
                                        fontFamily = OutfitFontFamily,
                                        fontWeight = FontWeight.SemiBold,
                                        fontSize = 14.sp,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    val epMeta = listOf(ep.runtime, ep.released).filter { it.isNotBlank() }.joinToString(" • ")
                                    if (epMeta.isNotBlank()) {
                                        Spacer(modifier = Modifier.height(3.dp))
                                        Text(
                                            text = epMeta,
                                            color = secondaryText,
                                            fontFamily = OutfitFontFamily,
                                            fontSize = 11.5.sp
                                        )
                                    }
                                }
                            }

                            if (ep.overview.isNotBlank()) {
                                Spacer(modifier = Modifier.height(8.dp))
                                Text(
                                    text = ep.overview,
                                    color = secondaryText,
                                    fontFamily = OutfitFontFamily,
                                    fontSize = 12.sp,
                                    lineHeight = 16.5.sp,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
