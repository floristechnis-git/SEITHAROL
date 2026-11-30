package com.example.ui.screens

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForwardIos
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.example.R
import com.example.data.model.DownloadTier
import com.example.data.model.Playlist
import com.example.data.model.Track
import com.example.player.PlayerState
import com.example.ui.CascadeViewModel
import com.example.ui.components.AddToPlaylistModal
import com.example.ui.components.CreatePlaylistModal
import com.example.ui.components.SeitharolPullToRefreshBox
import com.example.ui.components.TrackCard
import com.example.ui.theme.*
import com.seitharol.data.resolver.CanonicalAudioResolver
import com.seitharol.data.resolver.YtmArtistPreview
import com.seitharol.data.resolver.YtmCollectionSummary

enum class SearchTab(val label: String) {
    TOP("Songs"),
    SONGS("Songs"),
    ARTISTS("Artists"),
    PLAYLISTS("Playlists"),
    ALBUMS("Albums")
}

private enum class SearchCategorySection {
    SONGS,
    ARTISTS,
    ALBUMS,
    PLAYLISTS
}

private fun rankDomainTracksByQueryRelevance(query: String, tracks: List<Track>): List<Track> {
    val cleanQuery = CanonicalAudioResolver.normalizeText(query)
    if (cleanQuery.isBlank()) return tracks.distinctBy { it.id }
    val rawLower = query.lowercase().trim()
    val queryTokens = cleanQuery.split(" ").filter { it.isNotBlank() }

    return tracks
        .distinctBy { it.id }
        .mapIndexed { originalIndex, track ->
            var relevance = (30 - originalIndex * 2).coerceAtLeast(0)
            val normTitle = CanonicalAudioResolver.normalizeText(track.title)
            val normArtist = CanonicalAudioResolver.normalizeText(track.artist)
            val combined = "$normTitle $normArtist".trim()
            val combinedRev = "$normArtist $normTitle".trim()

            if (normTitle == cleanQuery) relevance += 130
            else if (normTitle.startsWith(cleanQuery)) relevance += 90
            else if (normTitle.contains(cleanQuery)) relevance += 60

            if (normArtist == cleanQuery) relevance += 85
            else if (normArtist.startsWith(cleanQuery)) relevance += 55

            if (combined == cleanQuery || combinedRev == cleanQuery) relevance += 150

            if (queryTokens.isNotEmpty()) {
                val matched = queryTokens.count { token -> combined.contains(token) }
                relevance += (matched * 65) / queryTokens.size
                if (matched == 0) relevance -= 120
            }

            if (track.isOfficial && !track.isLocalOnlyTrack) {
                relevance += 35
            }

            if (CanonicalAudioResolver.containsBannedModifier(rawLower, track.title)) {
                relevance -= 150
            }

            track to relevance
        }
        .sortedByDescending { it.second }
        .map { it.first }
}

private fun computeOrderedSectionsForAllTab(
    query: String,
    shouldShowArtists: Boolean,
    verifiedArtists: List<YtmArtistPreview>,
    displayedTracks: List<Track>,
    activeAlbums: List<YtmCollectionSummary>,
    filteredLocalPlaylists: List<Playlist>,
    onlinePlaylists: List<YtmCollectionSummary>
): List<SearchCategorySection> {
    val normQ = CanonicalAudioResolver.normalizeText(query)
    if (normQ.isBlank()) {
        return listOf(
            SearchCategorySection.SONGS,
            SearchCategorySection.PLAYLISTS,
            SearchCategorySection.ALBUMS,
            SearchCategorySection.ARTISTS
        )
    }

    val rawLower = query.lowercase().trim()
    val queryTokens = normQ.split(" ").filter { it.isNotBlank() }

    val hasPlaylistKeyword = rawLower.contains("playlist") || rawLower.contains("mix") || rawLower.contains("radio")
    val hasAlbumKeyword = rawLower.contains("album") || rawLower.contains("ep") || rawLower.contains("ost") || rawLower.contains("soundtrack")
    val hasArtistKeyword = rawLower.contains("artist") || rawLower.contains("singer")
    val hasSongKeyword = rawLower.contains("song") || rawLower.contains("track") || rawLower.contains("lyrics") || rawLower.contains("audio")

    val topSong = displayedTracks.firstOrNull()
    val topSongNormTitle = topSong?.let { CanonicalAudioResolver.normalizeText(it.title) }.orEmpty()
    val topSongNormArtist = topSong?.let { CanonicalAudioResolver.normalizeText(it.artist) }.orEmpty()
    val topSongCombined = "$topSongNormTitle $topSongNormArtist".trim()
    val topSongCombinedRev = "$topSongNormArtist $topSongNormTitle".trim()

    // 1. Song section fit score
    val songScore = if (topSong == null) 0 else {
        var s = when {
            topSongCombined == normQ || topSongCombinedRev == normQ -> 1160
            topSongNormTitle == normQ -> 1060
            topSongNormTitle.startsWith(normQ) -> 870
            queryTokens.size >= 2 && queryTokens.all { topSongCombined.contains(it) } &&
                queryTokens.any { topSongNormTitle.contains(it) } &&
                queryTokens.any { topSongNormArtist.contains(it) } -> 1080
            topSongNormTitle.contains(normQ) -> 760
            else -> 690
        }
        if (hasSongKeyword) s += 300
        s
    }

    // 2. Artist section fit score
    val topArtist = verifiedArtists.firstOrNull()
    val artistScore = if (!shouldShowArtists || topArtist == null) -1 else {
        val normArt = CanonicalAudioResolver.normalizeText(topArtist.name)
        var s = when {
            normArt == normQ -> {
                if (topSongNormTitle == normQ && topSongNormArtist != normQ && !hasArtistKeyword) 980 else 1120
            }
            normArt.startsWith(normQ) && normQ.length >= 3 -> {
                if (topSongNormTitle == normQ || (topSongNormTitle.startsWith(normQ) && !topSongNormArtist.startsWith(normQ))) 790 else 930
            }
            normArt.contains(normQ) -> 600
            else -> 250
        }
        if (hasArtistKeyword) s += 300
        s
    }

    // 3. Album section fit score
    val topAlbum = activeAlbums.firstOrNull()
    val albumScore = if (topAlbum == null) 0 else {
        val normAlb = CanonicalAudioResolver.normalizeText(topAlbum.title)
        val normAlbSub = CanonicalAudioResolver.normalizeText(topAlbum.subtitle)
        val albCombined = "$normAlb $normAlbSub".trim()
        var s = when {
            normAlb == normQ -> {
                if (topSongNormTitle == normQ && !hasAlbumKeyword) 910 else 1090
            }
            albCombined == normQ || (queryTokens.size >= 2 && queryTokens.all { albCombined.contains(it) } && hasAlbumKeyword) -> 1140
            normAlb.startsWith(normQ) -> 740
            normAlb.contains(normQ) -> 560
            else -> 320
        }
        if (hasAlbumKeyword) s += 350
        s
    }

    // 4. Playlist section fit score
    val topPlTitle = filteredLocalPlaylists.firstOrNull()?.title ?: onlinePlaylists.firstOrNull()?.title.orEmpty()
    val playlistScore = if (topPlTitle.isBlank()) 0 else {
        val normPl = CanonicalAudioResolver.normalizeText(topPlTitle)
        var s = when {
            normPl == normQ -> 1070
            normPl.startsWith(normQ) -> 750
            normPl.contains(normQ) -> 530
            else -> 280
        }
        if (hasPlaylistKeyword) s += 420
        s
    }

    return listOf(
        SearchCategorySection.SONGS to songScore,
        SearchCategorySection.ARTISTS to artistScore,
        SearchCategorySection.ALBUMS to albumScore,
        SearchCategorySection.PLAYLISTS to playlistScore
    )
        .sortedByDescending { it.second }
        .map { it.first }
}

@Composable
fun SearchScreen(
    viewModel: CascadeViewModel,
    playerState: PlayerState,
    onNavigateToPlaylist: (String) -> Unit,
    onNavigateToArtist: (String) -> Unit,
    onNavigateToHome: () -> Unit = {},
    onOpenDiscover: () -> Unit = {},
    onOpenDownloads: () -> Unit = {},
    onOpenMovieDetail: (Track) -> Unit = {},
    onPlayTrackAndMaximize: (Track) -> Unit = { viewModel.playTrack(it) },
    modifier: Modifier = Modifier
) {
    val query by viewModel.searchQuery.collectAsState()
    val searchResults by viewModel.searchResults.collectAsState()
    val isSearchingOnline by viewModel.isSearchingOnline.collectAsState()
    val hasCompletedOnlineSearch by viewModel.hasCompletedOnlineSearch.collectAsState()
    val searchSuggestions by viewModel.searchSuggestions.collectAsState()
    val trendingSearches by viewModel.trendingSearches.collectAsState()
    val playlists by viewModel.playlists.collectAsState()
    val currentProvider by viewModel.selectedProviderFilter.collectAsState()
    val verifiedSearchArtists by viewModel.searchedVerifiedArtists.collectAsState()
    val searchedOnlinePlaylists by viewModel.searchedOnlinePlaylists.collectAsState()
    val searchedOnlineAlbums by viewModel.searchedOnlineAlbums.collectAsState()
    val suggestedYoutubePlaylists by viewModel.suggestedYoutubePlaylists.collectAsState()
    val personalizedTracks by viewModel.personalizedTracks.collectAsState()
    val trendingHits by viewModel.trendingHits.collectAsState()

    var selectedTab by remember { mutableStateOf(SearchTab.TOP) }
    var trackToAddToPlaylist by remember { mutableStateOf<Track?>(null) }
    var showCreatePlaylistDialog by remember { mutableStateOf(false) }

    var textFieldValue by remember {
        mutableStateOf(androidx.compose.ui.text.input.TextFieldValue(query, androidx.compose.ui.text.TextRange(query.length)))
    }
    var forceCursorToEndForText by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {
        if (trendingSearches.isEmpty()) {
            viewModel.loadTrendingSearches()
        }
    }

    LaunchedEffect(query) {
        if (query != textFieldValue.text) {
            textFieldValue = androidx.compose.ui.text.input.TextFieldValue(query, androidx.compose.ui.text.TextRange(query.length))
        }
    }

    androidx.activity.compose.BackHandler(onBack = onNavigateToHome)
    val downloadedTracks by viewModel.downloadedTracks.collectAsState()
    val allTracksList by viewModel.allTracks.collectAsState()
    val historyTracks by viewModel.activeHistory.collectAsState()
    val context = androidx.compose.ui.platform.LocalContext.current
    val appPreferences = remember { com.example.data.AppPreferences(context) }
    val recentSearches by appPreferences.recentSearches.collectAsState()

    var showInAppVoiceDialog by remember { mutableStateOf(false) }

    val recordAudioPermLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        contract = androidx.activity.result.contract.ActivityResultContracts.RequestPermission()
    ) { granted ->
        com.example.MainActivity.suppressNextPiPOnLeave = false
        if (granted) {
            showInAppVoiceDialog = true
        } else {
            android.widget.Toast.makeText(
                context,
                "Allow microphone permission to use voice search",
                android.widget.Toast.LENGTH_SHORT
            ).show()
        }
    }

    // Preserve natural provider search order without manual song reordering
    val displayedTracks = remember(searchResults, query, currentProvider, personalizedTracks, trendingHits, historyTracks, downloadedTracks) {
        when {
            currentProvider == com.example.ui.ProviderFilter.LOCAL -> searchResults.distinctBy { it.id }
            currentProvider == com.example.ui.ProviderFilter.YOUTUBE -> searchResults.distinctBy { it.id }
            currentProvider == com.example.ui.ProviderFilter.MOVIES -> searchResults.distinctBy { it.id }
            query.isNotBlank() -> searchResults.filterNot { it.isVideoTrack || it.isLocalOnlyTrack }.distinctBy { it.id }
            else -> {
                (personalizedTracks + trendingHits + historyTracks)
                    .filterNot {
                        it.isVideoTrack ||
                            it.isLocalOnlyTrack ||
                            it.id.startsWith("vidfile_") ||
                            it.id.startsWith("local_") ||
                            it.id.startsWith("file_") ||
                            it.id.startsWith("RD") ||
                            it.id.startsWith("VL") ||
                            it.id.startsWith("PL")
                    }
                    .distinctBy { it.id }
                    .take(10)
            }
        }
    }

    // Always highlight the very top item (first item) in the Songs section so the #1 song card gets the subtle highlight color
    val mostViewedOfficialTrackId = remember(displayedTracks) {
        displayedTracks.firstOrNull()?.id
    }

    val filteredPlaylists = remember(query, playlists) {
        if (query.isBlank()) playlists
        else playlists.filter {
            it.title.contains(query, ignoreCase = true) ||
                it.description.contains(query, ignoreCase = true)
        }
    }

    val shouldShowArtists = if (currentProvider == com.example.ui.ProviderFilter.LOCAL || currentProvider == com.example.ui.ProviderFilter.YOUTUBE || currentProvider == com.example.ui.ProviderFilter.MOVIES) {
        false
    } else {
        query.trim().length >= 2 &&
            (selectedTab == SearchTab.TOP || selectedTab == SearchTab.ARTISTS) &&
            verifiedSearchArtists.isNotEmpty()
    }

    val activeOnlinePlaylists = remember(currentProvider, query, searchedOnlinePlaylists, suggestedYoutubePlaylists) {
        if (currentProvider == com.example.ui.ProviderFilter.LOCAL || currentProvider == com.example.ui.ProviderFilter.MOVIES) {
            emptyList()
        } else if (query.trim().length >= 2) {
            searchedOnlinePlaylists
        } else {
            suggestedYoutubePlaylists.filter { it.type == "PLAYLIST" || it.type == "MIX" }
        }
    }
    val displayedOnlinePlaylists = remember(selectedTab, activeOnlinePlaylists) {
        if (selectedTab == SearchTab.TOP) activeOnlinePlaylists.take(4) else activeOnlinePlaylists
    }

    val activeAlbums = remember(currentProvider, query, selectedTab, searchedOnlineAlbums, suggestedYoutubePlaylists) {
        if (currentProvider == com.example.ui.ProviderFilter.LOCAL || currentProvider == com.example.ui.ProviderFilter.MOVIES) {
            emptyList()
        } else if (query.trim().length >= 2) {
            if (selectedTab == SearchTab.TOP) searchedOnlineAlbums.take(3) else searchedOnlineAlbums
        } else {
            suggestedYoutubePlaylists.filter { it.type == "ALBUM" }.take(4)
        }
    }

    // Dynamically order sections in "All" (TOP) category based on which section best fits the search query
    val orderedSections = remember(
        selectedTab,
        query,
        shouldShowArtists,
        verifiedSearchArtists,
        displayedTracks,
        activeAlbums,
        filteredPlaylists,
        displayedOnlinePlaylists
    ) {
        when (selectedTab) {
            SearchTab.TOP -> computeOrderedSectionsForAllTab(
                query = query,
                shouldShowArtists = shouldShowArtists,
                verifiedArtists = verifiedSearchArtists,
                displayedTracks = displayedTracks,
                activeAlbums = activeAlbums,
                filteredLocalPlaylists = filteredPlaylists,
                onlinePlaylists = displayedOnlinePlaylists
            )
            SearchTab.SONGS -> listOf(SearchCategorySection.SONGS)
            SearchTab.ARTISTS -> listOf(SearchCategorySection.ARTISTS)
            SearchTab.PLAYLISTS -> listOf(SearchCategorySection.PLAYLISTS)
            SearchTab.ALBUMS -> listOf(SearchCategorySection.ALBUMS, SearchCategorySection.SONGS)
        }
    }

    val focusRequester = remember { FocusRequester() }
    val keyboardController = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current
    val listState = rememberLazyListState()
    val rootView = androidx.compose.ui.platform.LocalView.current

    val dismissSearchKeyboard = {
        focusManager.clearFocus(force = true)
        keyboardController?.hide()
        runCatching {
            androidx.core.view.ViewCompat.getWindowInsetsController(rootView)
                ?.hide(androidx.core.view.WindowInsetsCompat.Type.ime())
        }
        runCatching {
            val imm = context.getSystemService(android.content.Context.INPUT_METHOD_SERVICE) as? android.view.inputmethod.InputMethodManager
            val token = rootView.windowToken
                ?: (context as? android.app.Activity)?.currentFocus?.windowToken
                ?: (context as? android.app.Activity)?.window?.decorView?.windowToken
            if (token != null) {
                imm?.hideSoftInputFromWindow(token, 0)
            }
        }
    }

    val scrollDismissImeConnection = remember {
        object : androidx.compose.ui.input.nestedscroll.NestedScrollConnection {
            override fun onPreScroll(
                available: androidx.compose.ui.geometry.Offset,
                source: androidx.compose.ui.input.nestedscroll.NestedScrollSource
            ): androidx.compose.ui.geometry.Offset {
                if (kotlin.math.abs(available.y) > 2f) {
                    dismissSearchKeyboard()
                }
                return androidx.compose.ui.geometry.Offset.Zero
            }
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            dismissSearchKeyboard()
        }
    }

    LaunchedEffect(currentProvider, selectedTab) {
        dismissSearchKeyboard()
    }

    LaunchedEffect(listState.isScrollInProgress) {
        if (listState.isScrollInProgress) {
            dismissSearchKeyboard()
        }
    }

    SeitharolPullToRefreshBox(
        isRefreshing = isSearchingOnline,
        onRefresh = { viewModel.refreshSearchAndTrending() },
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .statusBarsPadding()
            .testTag("search_screen")
    ) {
        val videoGridCols = com.seitharol.ui.components.adaptiveGridColumnCount(isVideo = true)
        val isTabletScreen = com.seitharol.ui.components.isTabletWindow()
        val tabletHorizPad = com.seitharol.ui.components.adaptiveContentHorizontalPadding()
        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxSize()
                .nestedScroll(scrollDismissImeConnection),
            contentPadding = PaddingValues(bottom = 200.dp)
        ) {
            // Full-Width Search Bar
            item {
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 10.dp)
                        .height(48.dp),
                    shape = RoundedCornerShape(24.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconButton(
                            onClick = {
                                focusManager.clearFocus()
                                keyboardController?.hide()
                                viewModel.searchQuery.value = ""
                                onNavigateToHome()
                            },
                            modifier = Modifier
                                .size(44.dp)
                                .testTag("search_back_button")
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                contentDescription = "Back",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(24.dp)
                            )
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        BasicTextField(
                            value = textFieldValue,
                            onValueChange = { incoming ->
                                if (forceCursorToEndForText != null && incoming.text == forceCursorToEndForText) {
                                    textFieldValue = incoming.copy(selection = androidx.compose.ui.text.TextRange(incoming.text.length))
                                } else {
                                    forceCursorToEndForText = null
                                    textFieldValue = incoming
                                }
                                viewModel.searchQuery.value = incoming.text
                            },
                            modifier = Modifier
                                .weight(1f)
                                .focusRequester(focusRequester)
                                .testTag("search_input_field"),
                            singleLine = true,
                            keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                                imeAction = androidx.compose.ui.text.input.ImeAction.Search
                            ),
                            keyboardActions = androidx.compose.foundation.text.KeyboardActions(
                                onSearch = {
                                    if (query.isNotBlank() && currentProvider != com.example.ui.ProviderFilter.MOVIES) {
                                        appPreferences.addRecentSearch(query.trim())
                                    }
                                    focusManager.clearFocus()
                                    keyboardController?.hide()
                                    viewModel.setQueryImmediately(query)
                                }
                            ),
                            textStyle = TextStyle(
                                color = MaterialTheme.colorScheme.onSurface,
                                fontSize = 15.sp,
                                fontFamily = OutfitFontFamily,
                                fontWeight = FontWeight.Normal
                            ),
                            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                            decorationBox = { innerTextField ->
                                if (query.isEmpty()) {
                                    Text(
                                        text = when (currentProvider) {
                                            com.example.ui.ProviderFilter.YOUTUBE -> "Search YouTube videos, live sets, music..."
                                            com.example.ui.ProviderFilter.MOVIES -> "Search movies to stream raw..."
                                            com.example.ui.ProviderFilter.MUSIC -> "Search YouTube Music songs, artists..."
                                            else -> "Search songs, videos, artists, movies..."
                                        },
                                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
                                        fontSize = 15.sp,
                                        fontFamily = OutfitFontFamily,
                                        maxLines = 1,
                                        softWrap = false,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                innerTextField()
                            }
                        )
                        if (query.isNotEmpty()) {
                            IconButton(
                                onClick = {
                                    forceCursorToEndForText = null
                                    textFieldValue = androidx.compose.ui.text.input.TextFieldValue("", androidx.compose.ui.text.TextRange.Zero)
                                    viewModel.searchQuery.value = ""
                                    focusRequester.requestFocus()
                                },
                                modifier = Modifier.size(24.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Close,
                                    contentDescription = "Clear search",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                            Spacer(modifier = Modifier.width(4.dp))
                        }
                        if (isSearchingOnline) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.primary
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                        }
                        IconButton(
                            onClick = {
                                dismissSearchKeyboard()
                                val hasMicPerm = androidx.core.content.ContextCompat.checkSelfPermission(
                                    context,
                                    android.Manifest.permission.RECORD_AUDIO
                                ) == android.content.pm.PackageManager.PERMISSION_GRANTED
                                if (hasMicPerm) {
                                    showInAppVoiceDialog = true
                                } else {
                                    com.example.MainActivity.suppressNextPiPOnLeave = true
                                    recordAudioPermLauncher.launch(android.Manifest.permission.RECORD_AUDIO)
                                }
                            },
                            modifier = Modifier
                                .size(32.dp)
                                .testTag("search_mic_btn")
                        ) {
                            Icon(
                                imageVector = Icons.Default.Mic,
                                contentDescription = "Voice search",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                }
            }

            // Multi-Source Provider Filter Chips: All, Music (YTM API), JioSaavn, YouTube (All Videos/Audio), Downloaded
            item {
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 20.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.padding(bottom = 12.dp)
                ) {
                    val orderedProviders = listOf(
                        com.example.ui.ProviderFilter.ALL,
                        com.example.ui.ProviderFilter.MUSIC,
                        com.example.ui.ProviderFilter.JIOSAAVN,
                        com.example.ui.ProviderFilter.YOUTUBE,
                        com.example.ui.ProviderFilter.MOVIES,
                        com.example.ui.ProviderFilter.LOCAL
                    )
                    items(orderedProviders) { provider ->
                        val isSelected = currentProvider == provider
                        FilterChip(
                            selected = isSelected,
                            onClick = { dismissSearchKeyboard(); viewModel.selectProviderFilter(provider) },
                            modifier = Modifier.height(34.dp),
                            shape = RoundedCornerShape(17.dp),
                            border = null,
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = MaterialTheme.colorScheme.primary,
                                selectedLabelColor = MaterialTheme.colorScheme.onPrimary,
                                containerColor = MaterialTheme.colorScheme.surfaceVariant,
                                labelColor = MaterialTheme.colorScheme.onSurfaceVariant
                            ),
                            leadingIcon = {
                                when (provider) {
                                    com.example.ui.ProviderFilter.ALL -> {
                                        Icon(
                                            imageVector = Icons.Default.Public,
                                            contentDescription = "All Sources",
                                            tint = if (isSelected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.size(16.dp)
                                        )
                                    }
                                    com.example.ui.ProviderFilter.MUSIC -> {
                                        Image(
                                            painter = painterResource(id = R.drawable.ic_youtube_music),
                                            contentDescription = "YouTube Music",
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                    com.example.ui.ProviderFilter.JIOSAAVN -> {
                                        Image(
                                            painter = painterResource(id = R.drawable.ic_jiosaavn_icon),
                                            contentDescription = "JioSaavn",
                                            modifier = Modifier.size(16.dp)
                                        )
                                    }
                                    com.example.ui.ProviderFilter.YOUTUBE -> {
                                        Image(
                                            painter = painterResource(id = R.drawable.ic_youtube),
                                            contentDescription = "YouTube",
                                            modifier = Modifier.size(20.dp, 14.dp)
                                        )
                                    }
                                    com.example.ui.ProviderFilter.MOVIES -> {
                                        Icon(
                                            imageVector = Icons.Default.Movie,
                                            contentDescription = "Movies",
                                            tint = if (isSelected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.size(16.dp)
                                        )
                                    }
                                    com.example.ui.ProviderFilter.LOCAL -> {
                                        Icon(
                                            imageVector = Icons.Default.CloudDownload,
                                            contentDescription = "Downloaded",
                                            tint = if (isSelected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.size(16.dp)
                                        )
                                    }
                                }
                            },
                            label = {
                                Text(
                                    text = if (provider == com.example.ui.ProviderFilter.ALL) "Songs" else provider.label,
                                    fontSize = 13.sp,
                                    fontFamily = OutfitFontFamily,
                                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                                    color = if (isSelected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    softWrap = false
                                )
                            }
                        )
                    }
                }
            }

            // Recent Searches
            if (recentSearches.isNotEmpty() && query.isBlank() && currentProvider != com.example.ui.ProviderFilter.LOCAL && currentProvider != com.example.ui.ProviderFilter.MOVIES) {
                item {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.Default.History,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "Recent Searches",
                                fontFamily = SyneFontFamily,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 15.sp,
                                color = MaterialTheme.colorScheme.onBackground
                            )
                        }
                        Text(
                            text = "Clear all",
                            color = MaterialTheme.colorScheme.primary,
                            fontSize = 12.sp,
                            fontFamily = OutfitFontFamily,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier
                                .clickable { appPreferences.clearRecentSearches() }
                                .padding(4.dp)
                        )
                    }

                    LazyRow(
                        contentPadding = PaddingValues(horizontal = 20.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.padding(bottom = 12.dp)
                    ) {
                        items(recentSearches.take(4)) { recentQuery ->
                            Surface(
                                modifier = Modifier
                                    .height(34.dp)
                                    .clip(RoundedCornerShape(17.dp))
                                    .clickable {
                                        val newText = recentQuery
                                        forceCursorToEndForText = newText
                                        textFieldValue = androidx.compose.ui.text.input.TextFieldValue(newText, androidx.compose.ui.text.TextRange(newText.length))
                                        viewModel.setQueryImmediately(newText)
                                        appPreferences.addRecentSearch(newText)
                                        dismissSearchKeyboard()
                                    },
                                shape = RoundedCornerShape(17.dp),
                                color = MaterialTheme.colorScheme.surfaceVariant
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxHeight()
                                        .padding(start = 12.dp, end = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Text(
                                        text = recentQuery,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        fontSize = 13.sp,
                                        fontFamily = OutfitFontFamily
                                    )
                                    IconButton(
                                        onClick = { appPreferences.removeRecentSearch(recentQuery) },
                                        modifier = Modifier.size(20.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Close,
                                            contentDescription = "Remove search",
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
                                            modifier = Modifier.size(14.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Real Dynamic Trending Searches from YouTube
            if (query.isBlank() && currentProvider != com.example.ui.ProviderFilter.LOCAL && currentProvider != com.example.ui.ProviderFilter.MOVIES && trendingSearches.isNotEmpty()) {
                item {
                    Text(
                        text = "Trending Searches",
                        fontFamily = SyneFontFamily,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 15.sp,
                        color = MaterialTheme.colorScheme.onBackground,
                        modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp)
                    )

                    LazyRow(
                        contentPadding = PaddingValues(horizontal = 20.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.padding(bottom = 12.dp)
                    ) {
                        items(trendingSearches) { trendingQuery ->
                            Surface(
                                modifier = Modifier
                                    .height(34.dp)
                                    .clip(RoundedCornerShape(17.dp))
                                    .clickable {
                                        val newText = trendingQuery
                                        forceCursorToEndForText = newText
                                        textFieldValue = androidx.compose.ui.text.input.TextFieldValue(newText, androidx.compose.ui.text.TextRange(newText.length))
                                        viewModel.setQueryImmediately(newText)
                                        appPreferences.addRecentSearch(newText)
                                        dismissSearchKeyboard()
                                    },
                                shape = RoundedCornerShape(17.dp),
                                color = MaterialTheme.colorScheme.surfaceVariant
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxHeight()
                                        .padding(horizontal = 14.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.TrendingUp,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(14.dp)
                                    )
                                    Text(
                                        text = trendingQuery,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        fontSize = 13.sp,
                                        fontFamily = OutfitFontFamily
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // Typeahead suggestions
            if (query.isNotBlank() && searchSuggestions.isNotEmpty() && currentProvider != com.example.ui.ProviderFilter.LOCAL && currentProvider != com.example.ui.ProviderFilter.MOVIES) {
                item {
                    LazyRow(
                        contentPadding = PaddingValues(horizontal = 20.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.padding(bottom = 10.dp)
                    ) {
                        items(searchSuggestions) { suggestion ->
                            Surface(
                                modifier = Modifier
                                    .height(32.dp)
                                    .clip(RoundedCornerShape(16.dp))
                                    .clickable {
                                        val newText = suggestion
                                        forceCursorToEndForText = newText
                                        textFieldValue = androidx.compose.ui.text.input.TextFieldValue(newText, androidx.compose.ui.text.TextRange(newText.length))
                                        viewModel.setQueryImmediately(newText)
                                        appPreferences.addRecentSearch(newText)
                                        dismissSearchKeyboard()
                                    },
                                shape = RoundedCornerShape(16.dp),
                                color = MaterialTheme.colorScheme.surfaceVariant
                            ) {
                                Box(
                                    contentAlignment = Alignment.Center,
                                    modifier = Modifier.padding(horizontal = 12.dp)
                                ) {
                                    Text(
                                        text = suggestion,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        fontSize = 12.sp,
                                        fontFamily = OutfitFontFamily
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // Category Pills: "Songs", "Artists", "Playlists", "Albums"
            item {
                val visibleTabs = remember { listOf(SearchTab.TOP, SearchTab.ARTISTS, SearchTab.PLAYLISTS, SearchTab.ALBUMS) }
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 20.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.padding(bottom = 12.dp)
                ) {
                    items(visibleTabs) { tab ->
                        val isSelected = selectedTab == tab
                        Surface(
                            modifier = Modifier
                                .height(36.dp)
                                .clip(RoundedCornerShape(18.dp))
                                .clickable { dismissSearchKeyboard(); selectedTab = tab },
                            shape = RoundedCornerShape(18.dp),
                            color = if (isSelected) SeitharolPillBg else MaterialTheme.colorScheme.surfaceVariant
                        ) {
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier.padding(horizontal = 16.dp)
                            ) {
                                Text(
                                    text = tab.label,
                                    color = if (isSelected) SeitharolPillText else SeitharolDark,
                                    fontSize = 14.sp,
                                    fontFamily = OutfitFontFamily,
                                    fontWeight = if (isSelected) FontWeight.Medium else FontWeight.Normal
                                )
                            }
                        }
                    }
                }
            }

            // Discover & Downloads Quick Cards (visible before any search, hidden during search results)
            if (query.isBlank() && currentProvider != com.example.ui.ProviderFilter.LOCAL && currentProvider != com.example.ui.ProviderFilter.MOVIES) {
                item {
                    com.seitharol.ui.search.DiscoverEntryCard(
                        onOpenDiscover = {
                            dismissSearchKeyboard()
                            onOpenDiscover()
                        }
                    )
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 4.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .clickable {
                                dismissSearchKeyboard()
                                onOpenDownloads()
                            }
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(44.dp)
                                    .clip(CircleShape)
                                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Default.CloudDownload,
                                    contentDescription = "Downloads",
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(22.dp)
                                )
                            }
                            Spacer(modifier = Modifier.width(14.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Downloads & Offline",
                                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = "Saved offline audio & MP4 videos",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.ArrowForwardIos,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                }
            }

            // Render dynamically ordered sections based on query fit
            for (section in orderedSections) {
                when (section) {
                    SearchCategorySection.ARTISTS -> {
                        if (shouldShowArtists) {
                            item(key = "header_artists") {
                                Text(
                                    text = "Artists",
                                    fontFamily = SyneFontFamily,
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 16.sp,
                                    color = MaterialTheme.colorScheme.onBackground,
                                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp)
                                )
                            }

                            items(verifiedSearchArtists, key = { "ver_art_${it.browseId}" }) { artistPreview ->
                                Surface(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 14.dp, vertical = 2.dp)
                                        .clip(RoundedCornerShape(16.dp))
                                        .clickable {
                                            dismissSearchKeyboard()
                                            viewModel.navigateToArtist(artistPreview.name, isChannel = false)
                                        },
                                    color = Color.Transparent
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 8.dp, vertical = 8.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        AsyncImage(
                                            model = artistPreview.avatarUrl.ifBlank { R.drawable.ic_artist_profile_svg },
                                            contentDescription = artistPreview.name,
                                            placeholder = painterResource(id = R.drawable.ic_artist_profile_svg),
                                            error = painterResource(id = R.drawable.ic_artist_profile_svg),
                                            fallback = painterResource(id = R.drawable.ic_artist_profile_svg),
                                            contentScale = ContentScale.Crop,
                                            modifier = Modifier
                                                .size(46.dp)
                                                .clip(CircleShape)
                                                .background(MaterialTheme.colorScheme.surfaceVariant)
                                        )

                                        Spacer(modifier = Modifier.width(12.dp))

                                        Column(
                                            modifier = Modifier
                                                .weight(1f)
                                                .padding(horizontal = 4.dp)
                                        ) {
                                            Text(
                                                text = artistPreview.name,
                                                color = MaterialTheme.colorScheme.onBackground,
                                                fontSize = 15.sp,
                                                fontFamily = OutfitFontFamily,
                                                fontWeight = FontWeight.Medium,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            Text(
                                                text = artistPreview.subscribers.ifBlank { "Verified Artist" },
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                fontSize = 12.sp,
                                                fontFamily = OutfitFontFamily,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }

                                        Icon(
                                            imageVector = Icons.AutoMirrored.Filled.ArrowForwardIos,
                                            contentDescription = "View Artist",
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.size(16.dp)
                                        )
                                    }
                                }
                            }
                        } else if (selectedTab == SearchTab.ARTISTS && !isSearchingOnline && hasCompletedOnlineSearch) {
                            item(key = "empty_artists") {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 24.dp, vertical = 40.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = "No verified artists found for \"$query\"",
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        fontSize = 14.sp,
                                        fontFamily = OutfitFontFamily
                                    )
                                }
                            }
                        }
                    }

                    SearchCategorySection.PLAYLISTS -> {
                        if (selectedTab == SearchTab.TOP || selectedTab == SearchTab.PLAYLISTS) {
                            if (filteredPlaylists.isNotEmpty() || displayedOnlinePlaylists.isNotEmpty()) {
                                item(key = "header_playlists") {
                                    Spacer(modifier = Modifier.height(10.dp))
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 20.dp, vertical = 8.dp),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = "Playlists & Mixes",
                                            fontFamily = SyneFontFamily,
                                            fontWeight = FontWeight.SemiBold,
                                            fontSize = 16.sp,
                                            color = MaterialTheme.colorScheme.onBackground
                                        )
                                        Text(
                                            text = "${filteredPlaylists.size + displayedOnlinePlaylists.size} playlists",
                                            fontFamily = OutfitFontFamily,
                                            fontSize = 12.sp,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }

                                items(filteredPlaylists, key = { "loc_pl_${it.id}" }) { pl ->
                                    Surface(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 14.dp, vertical = 2.dp)
                                            .clip(RoundedCornerShape(16.dp))
                                            .clickable {
                                                dismissSearchKeyboard()
                                                onNavigateToPlaylist(pl.id)
                                            },
                                        color = Color.Transparent
                                    ) {
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(horizontal = 8.dp, vertical = 8.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .size(54.dp)
                                                    .clip(RoundedCornerShape(12.dp))
                                                    .background(MaterialTheme.colorScheme.surfaceVariant),
                                                contentAlignment = Alignment.Center
                                            ) {
                                                AsyncImage(
                                                    model = pl.coverUrl,
                                                    contentDescription = pl.title,
                                                    contentScale = ContentScale.Crop,
                                                    modifier = Modifier.fillMaxSize()
                                                )
                                            }

                                            Spacer(modifier = Modifier.width(12.dp))

                                            Column(
                                                modifier = Modifier
                                                    .weight(1f)
                                                    .padding(horizontal = 4.dp)
                                            ) {
                                                Text(
                                                    text = pl.title,
                                                    color = MaterialTheme.colorScheme.onBackground,
                                                    fontSize = 15.sp,
                                                    fontFamily = OutfitFontFamily,
                                                    fontWeight = FontWeight.SemiBold,
                                                    maxLines = 2,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                                Text(
                                                    text = "${pl.trackCount} tracks • ${pl.description}",
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                    fontSize = 12.sp,
                                                    fontFamily = OutfitFontFamily,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            }

                                            Surface(
                                                onClick = {
                                                    dismissSearchKeyboard()
                                                    viewModel.playPlaylistOrMix(pl.id)
                                                },
                                                shape = RoundedCornerShape(10.dp),
                                                color = MaterialTheme.colorScheme.primaryContainer,
                                                modifier = Modifier.size(34.dp)
                                            ) {
                                                Box(contentAlignment = Alignment.Center) {
                                                    Icon(
                                                        imageVector = Icons.Default.PlayArrow,
                                                        contentDescription = "Play Playlist",
                                                        tint = MaterialTheme.colorScheme.primary,
                                                        modifier = Modifier.size(18.dp)
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }

                                items(displayedOnlinePlaylists, key = { "ytm_pl_${it.browseId}" }) { onlinePl ->
                                    val plTargetId = onlinePl.browseId.ifBlank { onlinePl.playlistId.orEmpty() }
                                    Surface(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 14.dp, vertical = 2.dp)
                                            .clip(RoundedCornerShape(16.dp))
                                            .clickable {
                                                dismissSearchKeyboard()
                                                onNavigateToPlaylist(plTargetId)
                                            },
                                        color = Color.Transparent
                                    ) {
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(horizontal = 8.dp, vertical = 8.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .size(56.dp)
                                                    .clip(RoundedCornerShape(12.dp))
                                                    .background(MaterialTheme.colorScheme.surfaceVariant),
                                                contentAlignment = Alignment.Center
                                            ) {
                                                AsyncImage(
                                                    model = onlinePl.thumbnailUrl,
                                                    contentDescription = onlinePl.title,
                                                    contentScale = ContentScale.Crop,
                                                    modifier = Modifier.fillMaxSize()
                                                )
                                            }

                                            Spacer(modifier = Modifier.width(12.dp))

                                            Column(
                                                modifier = Modifier
                                                    .weight(1f)
                                                    .padding(horizontal = 4.dp)
                                            ) {
                                                Text(
                                                    text = onlinePl.title,
                                                    color = MaterialTheme.colorScheme.onBackground,
                                                    fontSize = 15.sp,
                                                    fontFamily = OutfitFontFamily,
                                                    fontWeight = FontWeight.SemiBold,
                                                    maxLines = 2,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                                Text(
                                                    text = onlinePl.subtitle.ifBlank { "YouTube Playlist" },
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                    fontSize = 12.sp,
                                                    fontFamily = OutfitFontFamily,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            }

                                            Surface(
                                                onClick = {
                                                    dismissSearchKeyboard()
                                                    viewModel.playPlaylistOrMix(plTargetId)
                                                },
                                                shape = RoundedCornerShape(10.dp),
                                                color = MaterialTheme.colorScheme.primaryContainer,
                                                modifier = Modifier.size(34.dp)
                                            ) {
                                                Box(contentAlignment = Alignment.Center) {
                                                    Icon(
                                                        imageVector = Icons.Default.PlayArrow,
                                                        contentDescription = "Play Playlist",
                                                        tint = MaterialTheme.colorScheme.primary,
                                                        modifier = Modifier.size(18.dp)
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            } else if (selectedTab == SearchTab.PLAYLISTS && !isSearchingOnline && hasCompletedOnlineSearch) {
                                item(key = "empty_playlists") {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 24.dp, vertical = 40.dp),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(
                                            text = "No playlists found for \"$query\"",
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            fontSize = 14.sp,
                                            fontFamily = OutfitFontFamily
                                        )
                                    }
                                }
                            }
                        }
                    }

                    SearchCategorySection.ALBUMS -> {
                        if (selectedTab == SearchTab.TOP || selectedTab == SearchTab.ALBUMS) {
                            if (activeAlbums.isNotEmpty()) {
                                item(key = "header_albums") {
                                    Spacer(modifier = Modifier.height(10.dp))
                                    Text(
                                        text = "Albums",
                                        fontFamily = SyneFontFamily,
                                        fontWeight = FontWeight.SemiBold,
                                        fontSize = 16.sp,
                                        color = MaterialTheme.colorScheme.onBackground,
                                        modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp)
                                    )
                                }
                                items(activeAlbums, key = { "ytm_alb_${it.browseId}" }) { alb ->
                                    val albTargetId = alb.browseId.ifBlank { alb.playlistId.orEmpty() }
                                    Surface(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 14.dp, vertical = 2.dp)
                                            .clip(RoundedCornerShape(16.dp))
                                            .clickable {
                                                dismissSearchKeyboard()
                                                onNavigateToPlaylist(albTargetId)
                                            },
                                        color = Color.Transparent
                                    ) {
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(horizontal = 8.dp, vertical = 8.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .size(56.dp)
                                                    .clip(RoundedCornerShape(12.dp))
                                                    .background(MaterialTheme.colorScheme.surfaceVariant),
                                                contentAlignment = Alignment.Center
                                            ) {
                                                AsyncImage(
                                                    model = alb.thumbnailUrl,
                                                    contentDescription = alb.title,
                                                    contentScale = ContentScale.Crop,
                                                    modifier = Modifier.fillMaxSize()
                                                )
                                            }
                                            Spacer(modifier = Modifier.width(12.dp))
                                            Column(
                                                modifier = Modifier
                                                    .weight(1f)
                                                    .padding(horizontal = 4.dp)
                                            ) {
                                                Text(
                                                    text = alb.title,
                                                    color = MaterialTheme.colorScheme.onBackground,
                                                    fontSize = 15.sp,
                                                    fontFamily = OutfitFontFamily,
                                                    fontWeight = FontWeight.SemiBold,
                                                    maxLines = 2,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                                Text(
                                                    text = alb.subtitle.ifBlank { "Album" },
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                    fontSize = 12.sp,
                                                    fontFamily = OutfitFontFamily,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            }
                                            Surface(
                                                onClick = {
                                                    dismissSearchKeyboard()
                                                    viewModel.playPlaylistOrMix(albTargetId)
                                                },
                                                shape = RoundedCornerShape(10.dp),
                                                color = MaterialTheme.colorScheme.primaryContainer,
                                                modifier = Modifier.size(34.dp)
                                            ) {
                                                Box(contentAlignment = Alignment.Center) {
                                                    Icon(
                                                        imageVector = Icons.Default.PlayArrow,
                                                        contentDescription = "Play Album",
                                                        tint = MaterialTheme.colorScheme.primary,
                                                        modifier = Modifier.size(18.dp)
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    SearchCategorySection.SONGS -> {
                        if (selectedTab == SearchTab.TOP || selectedTab == SearchTab.SONGS || selectedTab == SearchTab.ALBUMS) {
                            val hasActiveSearchQuery = query.trim().length >= 2
                            val showHeader = displayedTracks.isNotEmpty() || (hasActiveSearchQuery && hasCompletedOnlineSearch)
                            val trackGridCols = if (displayedTracks.any { it.isVideoTrack }) {
                                videoGridCols
                            } else if (isTabletScreen) {
                                2
                            } else {
                                1
                            }
                            val dismissAndOpenTrack: (Track) -> Unit = { selectedTrack ->
                                dismissSearchKeyboard()
                                if (com.seitharol.data.resolver.VidLinkRawMovieStreamer.isMovieTrack(selectedTrack)) {
                                    onOpenMovieDetail(selectedTrack)
                                } else {
                                    onPlayTrackAndMaximize(selectedTrack)
                                }
                            }
                            if (showHeader) {
                                item(key = "header_songs") {
                                    Spacer(modifier = Modifier.height(10.dp))
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = tabletHorizPad, vertical = 8.dp),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = when {
                                                currentProvider == com.example.ui.ProviderFilter.MOVIES -> "Movies & TV Series"
                                                query.isBlank() -> "Recommended Picks"
                                                currentProvider == com.example.ui.ProviderFilter.YOUTUBE -> "YouTube Videos & Audio"
                                                else -> "Songs"
                                            },
                                            fontFamily = SyneFontFamily,
                                            fontWeight = FontWeight.SemiBold,
                                            fontSize = 16.sp,
                                            color = SeitharolDark
                                        )
                                        if (displayedTracks.isNotEmpty()) {
                                            Text(
                                                text = "${displayedTracks.size} results",
                                                fontFamily = OutfitFontFamily,
                                                fontSize = 12.sp,
                                                color = SeitharolTextSecondary
                                            )
                                        }
                                    }
                                }
                            }

                            if (displayedTracks.isEmpty() && currentProvider == com.example.ui.ProviderFilter.MOVIES && !hasActiveSearchQuery && !isSearchingOnline) {
                                item(key = "movies_suggestions_section") {
                                    var suggestedMovies by remember { mutableStateOf<List<com.example.data.model.Track>>(emptyList()) }
                                    var isLoadingMovieSug by remember { mutableStateOf(true) }
                                    LaunchedEffect(Unit) {
                                        isLoadingMovieSug = true
                                        suggestedMovies = runCatching {
                                            com.seitharol.data.resolver.VidLinkRawMovieStreamer.fetchTrendingMovieSuggestions(limit = 12)
                                        }.getOrDefault(emptyList())
                                        isLoadingMovieSug = false
                                    }
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(vertical = 6.dp),
                                        verticalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        Text(
                                            text = "Suggested Movies & Series",
                                            fontFamily = SyneFontFamily,
                                            fontWeight = FontWeight.Bold,
                                            fontSize = 16.sp,
                                            color = SeitharolDark,
                                            modifier = Modifier.padding(horizontal = tabletHorizPad, vertical = 4.dp)
                                        )
                                        if (isLoadingMovieSug && suggestedMovies.isEmpty()) {
                                            LinearProgressIndicator(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .padding(horizontal = tabletHorizPad)
                                                    .height(2.dp)
                                                    .clip(RoundedCornerShape(1.dp)),
                                                color = MaterialTheme.colorScheme.primary,
                                                trackColor = MaterialTheme.colorScheme.surfaceVariant
                                            )
                                        } else {
                                            suggestedMovies.chunked(videoGridCols).forEach { rowMovies ->
                                                Row(
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .then(
                                                            if (videoGridCols > 1) Modifier.padding(horizontal = tabletHorizPad)
                                                            else Modifier
                                                        ),
                                                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                                                ) {
                                                    rowMovies.forEach { movieTrack ->
                                                        SearchResultTrackCard(
                                                            track = movieTrack,
                                                            isPlaying = playerState.currentTrack?.id == movieTrack.id,
                                                            isHighlightedOfficial = false,
                                                            onTrackClick = { dismissAndOpenTrack(movieTrack) },
                                                            onLikeClick = { dismissSearchKeyboard(); viewModel.toggleLike(movieTrack) },
                                                            onDownloadClick = { tier -> dismissSearchKeyboard(); viewModel.startDownload(movieTrack, tier) },
                                                            onPlayNextClick = { dismissSearchKeyboard(); viewModel.playNext(movieTrack) },
                                                            onAddToQueueClick = { dismissSearchKeyboard(); viewModel.addToQueue(movieTrack) },
                                                            onStartRadioClick = { dismissSearchKeyboard(); viewModel.startRadioMix(movieTrack) },
                                                            onAddToPlaylistClick = { dismissSearchKeyboard(); trackToAddToPlaylist = movieTrack },
                                                            onGoToArtistClick = { creatorName ->
                                                                dismissSearchKeyboard()
                                                                viewModel.navigateToArtist(creatorName, isChannel = movieTrack.isVideoTrack)
                                                            },
                                                            onRemoveDownloadClick = { viewModel.removeDownload(movieTrack.id) },
                                                            modifier = if (videoGridCols > 1) Modifier.weight(1f) else Modifier.fillMaxWidth()
                                                        )
                                                    }
                                                    if (videoGridCols > 1) {
                                                        repeat(videoGridCols - rowMovies.size) {
                                                            Spacer(modifier = Modifier.weight(1f))
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            } else if (displayedTracks.isEmpty() && ((!isSearchingOnline && hasCompletedOnlineSearch && hasActiveSearchQuery) || currentProvider == com.example.ui.ProviderFilter.LOCAL)) {
                                if (hasActiveSearchQuery || currentProvider == com.example.ui.ProviderFilter.LOCAL) {
                                    item(key = "empty_songs") {
                                        Box(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(horizontal = 24.dp, vertical = 40.dp),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Text(
                                                text = if (currentProvider == com.example.ui.ProviderFilter.LOCAL) {
                                                    if (query.isBlank()) "No offline media on this device yet."
                                                    else "No offline media matches \"$query\""
                                                } else {
                                                    "No results found for \"$query\""
                                                },
                                                color = SeitharolTextSecondary,
                                                fontSize = 14.sp,
                                                fontFamily = OutfitFontFamily
                                            )
                                        }
                                    }
                                }
                            }

                            if (trackGridCols > 1) {
                                items(displayedTracks.chunked(trackGridCols), key = { row -> "search_row_${row.first().id}" }) { rowTracks ->
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = tabletHorizPad, vertical = 3.dp),
                                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                                    ) {
                                        rowTracks.forEach { track ->
                                            val isMostViewedOfficial = query.isNotBlank() && track.id == mostViewedOfficialTrackId
                                            SearchResultTrackCard(
                                                track = track,
                                                isPlaying = playerState.currentTrack?.id == track.id,
                                                isHighlightedOfficial = isMostViewedOfficial,
                                                onTrackClick = { dismissAndOpenTrack(track) },
                                                onLikeClick = { dismissSearchKeyboard(); viewModel.toggleLike(track) },
                                                onDownloadClick = { tier -> dismissSearchKeyboard(); viewModel.startDownload(track, tier) },
                                                onPlayNextClick = { dismissSearchKeyboard(); viewModel.playNext(track) },
                                                onAddToQueueClick = { dismissSearchKeyboard(); viewModel.addToQueue(track) },
                                                onStartRadioClick = { dismissSearchKeyboard(); viewModel.startRadioMix(track) },
                                                onAddToPlaylistClick = { dismissSearchKeyboard(); trackToAddToPlaylist = track },
                                                onGoToArtistClick = { creatorName ->
                                                    dismissSearchKeyboard()
                                                    viewModel.navigateToArtist(creatorName, isChannel = track.isVideoTrack)
                                                },
                                                onRemoveDownloadClick = { viewModel.removeDownload(track.id) },
                                                modifier = Modifier.weight(1f)
                                            )
                                        }
                                        repeat(trackGridCols - rowTracks.size) {
                                            Spacer(modifier = Modifier.weight(1f))
                                        }
                                    }
                                }
                            } else {
                                items(displayedTracks, key = { "search_item_${it.id}" }) { track ->
                                    val isMostViewedOfficial = query.isNotBlank() && track.id == mostViewedOfficialTrackId
                                    SearchResultTrackCard(
                                        track = track,
                                        isPlaying = playerState.currentTrack?.id == track.id,
                                        isHighlightedOfficial = isMostViewedOfficial,
                                        onTrackClick = { dismissAndOpenTrack(track) },
                                        onLikeClick = { dismissSearchKeyboard(); viewModel.toggleLike(track) },
                                        onDownloadClick = { tier -> dismissSearchKeyboard(); viewModel.startDownload(track, tier) },
                                        onPlayNextClick = { dismissSearchKeyboard(); viewModel.playNext(track) },
                                        onAddToQueueClick = { dismissSearchKeyboard(); viewModel.addToQueue(track) },
                                        onStartRadioClick = { dismissSearchKeyboard(); viewModel.startRadioMix(track) },
                                        onAddToPlaylistClick = { dismissSearchKeyboard(); trackToAddToPlaylist = track },
                                        onGoToArtistClick = { creatorName ->
                                            dismissSearchKeyboard()
                                            viewModel.navigateToArtist(creatorName, isChannel = track.isVideoTrack)
                                        },
                                        onRemoveDownloadClick = { viewModel.removeDownload(track.id) },
                                        modifier = if (track.isVideoTrack) {
                                            Modifier.fillMaxWidth().padding(vertical = 2.dp)
                                        } else {
                                            Modifier.padding(horizontal = 14.dp, vertical = 2.dp)
                                        }
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    trackToAddToPlaylist?.let { track ->
        AddToPlaylistModal(
            track = track,
            playlists = playlists,
            onSelectPlaylist = { pId ->
                viewModel.addTrackToPlaylist(pId, track)
                trackToAddToPlaylist = null
            },
            onCreateNewPlaylist = {
                showCreatePlaylistDialog = true
            },
            onDismiss = {
                trackToAddToPlaylist = null
            }
        )
    }

    if (showInAppVoiceDialog) {
        SeitharolInAppVoiceSearchDialog(
            onDismiss = { showInAppVoiceDialog = false },
            onResult = { spoken ->
                showInAppVoiceDialog = false
                if (spoken.isNotBlank()) {
                    textFieldValue = androidx.compose.ui.text.input.TextFieldValue(
                        spoken,
                        androidx.compose.ui.text.TextRange(spoken.length)
                    )
                    viewModel.setQueryImmediately(spoken)
                    if (currentProvider != com.example.ui.ProviderFilter.MOVIES) {
                        appPreferences.addRecentSearch(spoken)
                    }
                }
            }
        )
    }

    if (showCreatePlaylistDialog) {
        CreatePlaylistModal(
            onConfirm = { name ->
                viewModel.createPlaylist(name, "User created playlist", trackToAddToPlaylist)
                trackToAddToPlaylist = null
                showCreatePlaylistDialog = false
            },
            onDismiss = {
                showCreatePlaylistDialog = false
            }
        )
    }
}

@Composable
fun SearchArtistAvatar(
    name: String,
    modifier: Modifier = Modifier
) {
    var avatarUrl by remember(name) {
        mutableStateOf(com.example.ui.components.ArtistAvatarCache.get(name).orEmpty())
    }

    LaunchedEffect(name) {
        if (avatarUrl.isBlank() && name.isNotBlank()) {
            val cached = com.example.ui.components.ArtistAvatarCache.get(name)
            if (!cached.isNullOrBlank()) {
                avatarUrl = cached
            } else {
                runCatching {
                    val (_, avatar) = com.seitharol.data.resolver.InnerTubeStreamExtractor.resolveOfficialArtistBrowseId(name)
                    if (avatar.isNotBlank()) {
                        com.example.ui.components.ArtistAvatarCache.put(name, avatar)
                        avatarUrl = avatar
                    }
                }
            }
        }
    }

    Box(
        modifier = modifier
            .clip(CircleShape)
            .background(
                androidx.compose.ui.graphics.Brush.linearGradient(
                    colors = listOf(
                        MaterialTheme.colorScheme.primaryContainer,
                        MaterialTheme.colorScheme.surfaceVariant
                    )
                )
            ),
        contentAlignment = Alignment.Center
    ) {
        val profileSvgPainter = painterResource(id = R.drawable.ic_artist_profile_svg)
        com.seitharol.ui.components.ArtistProfileSvgIcon(
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.fillMaxSize(0.65f)
        )
        if (avatarUrl.isNotBlank()) {
            AsyncImage(
                model = avatarUrl,
                contentDescription = name,
                placeholder = profileSvgPainter,
                error = profileSvgPainter,
                fallback = profileSvgPainter,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        }
    }
}

@Composable
private fun SearchResultTrackCard(
    track: Track,
    isPlaying: Boolean,
    isHighlightedOfficial: Boolean,
    onTrackClick: () -> Unit,
    onLikeClick: () -> Unit,
    onDownloadClick: (DownloadTier) -> Unit,
    onPlayNextClick: () -> Unit,
    onAddToQueueClick: () -> Unit,
    onStartRadioClick: () -> Unit,
    onAddToPlaylistClick: () -> Unit,
    onGoToArtistClick: (String) -> Unit,
    onRemoveDownloadClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val isVideo = track.isVideoTrack
    TrackCard(
        track = track,
        isPlaying = isPlaying,
        isHighlightedOfficial = isHighlightedOfficial,
        subtitleText = when {
            com.seitharol.data.resolver.VidLinkRawMovieStreamer.isMovieTrack(track) -> track.artist
            isVideo -> "${track.artist} • ${track.durationFormatted}"
            else -> null
        },
        onTrackClick = onTrackClick,
        onLikeClick = onLikeClick,
        onDownloadClick = onDownloadClick,
        onPlayNextClick = onPlayNextClick,
        onAddToQueueClick = onAddToQueueClick,
        onStartRadioClick = onStartRadioClick,
        onAddToPlaylistClick = onAddToPlaylistClick,
        onGoToArtistClick = onGoToArtistClick,
        onRemoveDownloadClick = onRemoveDownloadClick,
        modifier = modifier
    )
}

@Composable
private fun SeitharolInAppVoiceSearchDialog(
    onDismiss: () -> Unit,
    onResult: (String) -> Unit
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val isAvailable = remember { android.speech.SpeechRecognizer.isRecognitionAvailable(context) }
    var partialText by remember { mutableStateOf("Listening… Speak song, video, or movie") }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var rmsLevel by remember { mutableFloatStateOf(0f) }
    var listenAttempt by remember { mutableIntStateOf(0) }

    if (isAvailable) {
        DisposableEffect(listenAttempt) {
            val recognizer = runCatching { android.speech.SpeechRecognizer.createSpeechRecognizer(context) }.getOrNull()
            if (recognizer == null) {
                errorMessage = "Speech service unavailable right now."
                onDispose {}
            } else {
                val intent = android.content.Intent(android.speech.RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                    putExtra(
                        android.speech.RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                        android.speech.RecognizerIntent.LANGUAGE_MODEL_FREE_FORM
                    )
                    putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE, java.util.Locale.getDefault())
                    putExtra(android.speech.RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                    putExtra(android.speech.RecognizerIntent.EXTRA_MAX_RESULTS, 1)
                }
                recognizer.setRecognitionListener(object : android.speech.RecognitionListener {
                    override fun onReadyForSpeech(params: android.os.Bundle?) {
                        errorMessage = null
                        partialText = "Listening… Speak now"
                    }
                    override fun onBeginningOfSpeech() {}
                    override fun onRmsChanged(rmsdB: Float) {
                        rmsLevel = ((rmsdB + 2f) / 12f).coerceIn(0f, 1f)
                    }
                    override fun onBufferReceived(buffer: ByteArray?) {}
                    override fun onEndOfSpeech() {
                        partialText = "Processing speech…"
                    }
                    override fun onError(error: Int) {
                        errorMessage = when (error) {
                            android.speech.SpeechRecognizer.ERROR_NO_MATCH,
                            android.speech.SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "Didn't catch that. Tap retry to speak again."
                            android.speech.SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Microphone permission required."
                            else -> "Voice input interrupted. Tap retry."
                        }
                    }
                    override fun onResults(results: android.os.Bundle?) {
                        val spoken = results
                            ?.getStringArrayList(android.speech.SpeechRecognizer.RESULTS_RECOGNITION)
                            ?.firstOrNull()
                            ?.trim()
                            .orEmpty()
                        if (spoken.isNotBlank()) {
                            onResult(spoken)
                        } else {
                            errorMessage = "No words recognized. Tap retry."
                        }
                    }
                    override fun onPartialResults(partialResults: android.os.Bundle?) {
                        val partial = partialResults
                            ?.getStringArrayList(android.speech.SpeechRecognizer.RESULTS_RECOGNITION)
                            ?.firstOrNull()
                            ?.trim()
                            .orEmpty()
                        if (partial.isNotBlank()) {
                            partialText = partial
                        }
                    }
                    override fun onEvent(eventType: Int, params: android.os.Bundle?) {}
                })
                runCatching { recognizer.startListening(intent) }.onFailure {
                    errorMessage = "Unable to start microphone listener."
                }
                onDispose {
                    runCatching {
                        recognizer.stopListening()
                        recognizer.destroy()
                    }
                }
            }
        }
    } else {
        LaunchedEffect(Unit) {
            errorMessage = "On-device or system voice recognition is unavailable."
        }
    }

    androidx.compose.ui.window.Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 6.dp,
            border = androidx.compose.foundation.BorderStroke(
                1.dp,
                MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
            ),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 22.dp, vertical = 22.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier.size(86.dp)
                ) {
                    val scaleSize = 60.dp + (22.dp * rmsLevel)
                    if (errorMessage == null) {
                        Box(
                            modifier = Modifier
                                .size(scaleSize)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.22f))
                        )
                    }
                    Surface(
                        shape = CircleShape,
                        color = if (errorMessage != null) MaterialTheme.colorScheme.surfaceVariant else MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(56.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Default.Mic,
                                contentDescription = "Voice search",
                                tint = if (errorMessage != null) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onPrimary,
                                modifier = Modifier.size(26.dp)
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(14.dp))

                Text(
                    text = if (errorMessage != null) "Voice Search" else "Listening",
                    fontFamily = SyneFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 18.sp,
                    color = MaterialTheme.colorScheme.onSurface
                )

                Spacer(modifier = Modifier.height(6.dp))

                Text(
                    text = errorMessage ?: partialText,
                    fontFamily = OutfitFontFamily,
                    fontSize = 14.sp,
                    color = if (errorMessage != null) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.primary,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center
                )

                Spacer(modifier = Modifier.height(18.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedButton(
                        onClick = onDismiss,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Cancel", maxLines = 1, softWrap = false)
                    }
                    if (errorMessage != null && isAvailable) {
                        Button(
                            onClick = {
                                errorMessage = null
                                partialText = "Listening… Speak now"
                                listenAttempt++
                            },
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("Retry", maxLines = 1, softWrap = false)
                        }
                    }
                }
            }
        }
    }
}
