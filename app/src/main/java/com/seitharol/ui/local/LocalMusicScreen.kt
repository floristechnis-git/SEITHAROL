package com.seitharol.ui.local

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.example.data.model.Track
import com.example.ui.theme.OutfitFontFamily
import com.example.ui.theme.SeitharolRedHeart
import com.example.ui.theme.SyneFontFamily
import com.seitharol.data.local.LocalMediaScanner
import com.seitharol.data.resolver.CandidateStream
import com.seitharol.domain.model.NormalizedTrack
import com.seitharol.ui.components.UniversalMediaThumbnail

@Composable
fun LocalMusicScreen(
    appDownloadedTracks: List<NormalizedTrack> = emptyList(),
    availablePlaylists: List<Pair<String, String>> = emptyList(),
    likedTrackIds: Set<String> = emptySet(),
    onPlayLocalTrack: (CandidateStream) -> Unit,
    onPlayLocalQueue: ((List<CandidateStream>, Int) -> Unit)? = null,
    onPlayNextLocalTrack: (CandidateStream) -> Unit = {},
    onAddLocalTrackToQueue: (CandidateStream) -> Unit = {},
    onToggleLikeLocalTrack: (CandidateStream) -> Unit = {},
    onAddLocalTrackToPlaylist: (playlistId: String, track: CandidateStream) -> Unit = { _, _ -> },
    onBack: () -> Unit = {}
) {
    BackHandler(onBack = onBack)
    val context = LocalContext.current

    val requiredPermissions = remember {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            arrayOf(
                Manifest.permission.READ_MEDIA_AUDIO,
                Manifest.permission.READ_MEDIA_VIDEO
            )
        } else {
            arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
        }
    }

    fun checkAnyMediaPermissionGranted(ctx: Context): Boolean {
        val permsToCheck = buildList {
            add(Manifest.permission.READ_EXTERNAL_STORAGE)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                add(Manifest.permission.READ_MEDIA_AUDIO)
                add(Manifest.permission.READ_MEDIA_VIDEO)
            }
        }
        return permsToCheck.any {
            ContextCompat.checkSelfPermission(ctx, it) == PackageManager.PERMISSION_GRANTED
        }
    }

    var hasStoragePermission by remember {
        mutableStateOf(checkAnyMediaPermissionGranted(context))
    }
    var scannedDeviceTracks by remember { mutableStateOf<List<CandidateStream>>(emptyList()) }
    var isScanningDevice by remember { mutableStateOf(true) }
    var scanTriggerCount by remember { mutableIntStateOf(0) }
    var trackPendingPlaylistAdd by remember { mutableStateOf<CandidateStream?>(null) }
    var selectedFilter by remember { mutableStateOf("All") }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { grantMap ->
        hasStoragePermission = grantMap.values.any { it } || checkAnyMediaPermissionGranted(context)
        scanTriggerCount++
    }

    LaunchedEffect(Unit) {
        if (!hasStoragePermission) {
            permissionLauncher.launch(requiredPermissions)
        }
    }

    // Always scan MediaStore & device folders on entry and whenever permission or rescan is triggered
    LaunchedEffect(hasStoragePermission, scanTriggerCount) {
        isScanningDevice = true
        scannedDeviceTracks = LocalMediaScanner.scanDeviceMediaCandidates(context)
        isScanningDevice = false
    }

    val defaultAppDownloads = remember(appDownloadedTracks) {
        appDownloadedTracks.map { t ->
            val pathOrId = (t.localPath ?: t.sourceId).lowercase()
            val isMp4Video = pathOrId.endsWith(".mp4") ||
                pathOrId.endsWith(".mkv") ||
                pathOrId.endsWith(".webm") ||
                pathOrId.contains("/video/") ||
                pathOrId.contains("_video_mp4") ||
                t.album?.contains("Video", ignoreCase = true) == true
            CandidateStream(
                videoId = t.localPath ?: t.sourceId,
                title = t.title,
                artist = t.artists.joinToString(", ").ifBlank { if (isMp4Video) "Local Video" else "Unknown Artist" },
                channelName = if (isMp4Video) "Downloaded Video" else "Downloaded in Seitharol",
                albumName = if (isMp4Video) "MP4 Video" else t.album,
                durationSeconds = (t.durationMs / 1000L).toInt(),
                videoType = if (isMp4Video) "MUSIC_VIDEO_TYPE_OMV" else "LOCAL_AUDIO",
                thumbnailUrl = t.artUrl.ifBlank { if (isMp4Video) (t.localPath ?: "") else "" },
                isVerifiedArtist = false
            )
        }
    }

    val mergedLocalTracks = remember(defaultAppDownloads, scannedDeviceTracks) {
        fun normalizeSongName(raw: String): String {
            return raw.lowercase()
                .substringBeforeLast(".mp4")
                .substringBeforeLast(".m4a")
                .substringBeforeLast(".mp3")
                .substringBeforeLast(".opus")
                .substringBeforeLast(".flac")
                .substringBeforeLast(".webm")
                .substringBeforeLast(".mkv")
                .map { ch -> if (ch.isLetterOrDigit()) ch else ' ' }
                .joinToString("")
                .split(" ").filter { it.isNotBlank() }.joinToString(" ")
                .trim()
        }

        val appExactTitles = HashSet<String>()
        val appNormalizedTitles = HashSet<String>()
        val appLocalPaths = HashSet<String>()

        defaultAppDownloads.forEach { appItem ->
            val rawLower = appItem.title.lowercase().trim()
            val normTitle = normalizeSongName(appItem.title)
            val normWithArtist = normalizeSongName("${appItem.artist} - ${appItem.title}")
            if (rawLower.isNotBlank()) appExactTitles.add(rawLower)
            if (normTitle.isNotBlank()) appNormalizedTitles.add(normTitle)
            if (normWithArtist.isNotBlank()) appNormalizedTitles.add(normWithArtist)
            if (appItem.videoId.isNotBlank()) appLocalPaths.add(appItem.videoId.lowercase().trim())
        }

        val filteredDeviceTracks = scannedDeviceTracks.filterNot { dev ->
            val devRawTitle = dev.title.lowercase().trim()
            val devNormTitle = normalizeSongName(dev.title)
            val devAfterDash = if (dev.title.contains(" - ")) dev.title.substringAfter(" - ").trim() else ""
            val devNormAfterDash = if (devAfterDash.isNotBlank()) normalizeSongName(devAfterDash) else ""
            val devWithArtistNorm = normalizeSongName("${dev.artist} - ${dev.title}")

            appLocalPaths.contains(dev.videoId.lowercase().trim()) ||
                appExactTitles.contains(devRawTitle) ||
                (devAfterDash.isNotBlank() && appExactTitles.contains(devAfterDash.lowercase())) ||
                appNormalizedTitles.contains(devNormTitle) ||
                (devNormAfterDash.isNotBlank() && appNormalizedTitles.contains(devNormAfterDash)) ||
                appNormalizedTitles.contains(devWithArtistNorm) ||
                defaultAppDownloads.any { appItem ->
                    val appT = appItem.title.lowercase().trim()
                    appT.isNotBlank() && (
                        devRawTitle == appT ||
                            devRawTitle == "${appItem.artist.lowercase().trim()} - $appT" ||
                            devRawTitle.endsWith(" - $appT")
                        )
                }
        }

        val combined = ArrayList<CandidateStream>(defaultAppDownloads.size + filteredDeviceTracks.size)
        val seenNames = HashSet<String>()
        for (item in defaultAppDownloads) {
            val key = normalizeSongName(item.title).ifBlank { item.videoId }
            if (seenNames.add(key)) {
                combined.add(item)
            }
        }
        for (item in filteredDeviceTracks) {
            val key = normalizeSongName(item.title).ifBlank { item.videoId }
            if (seenNames.add(key)) {
                combined.add(item)
            }
        }
        combined
    }

    val displayedTracks = remember(mergedLocalTracks, selectedFilter) {
        when (selectedFilter) {
            "Audio" -> mergedLocalTracks.filter { it.videoType != "MUSIC_VIDEO_TYPE_OMV" }
            "MP4 Videos" -> mergedLocalTracks.filter { it.videoType == "MUSIC_VIDEO_TYPE_OMV" }
            "Download Folder" -> mergedLocalTracks.filter {
                it.albumName?.contains("Download", ignoreCase = true) == true ||
                    it.channelName.contains("Download", ignoreCase = true)
            }
            else -> mergedLocalTracks
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .statusBarsPadding()
            .padding(top = 8.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .padding(bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = "Back",
                    tint = MaterialTheme.colorScheme.onBackground
                )
            }
            Spacer(modifier = Modifier.width(4.dp))
            Column {
                Text(
                    text = "Local Music & Videos",
                    style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.ExtraBold),
                    color = MaterialTheme.colorScheme.onBackground
                )
                val shownAudioCount = displayedTracks.count { it.videoType != "MUSIC_VIDEO_TYPE_OMV" }
                val shownVideoCount = displayedTracks.count { it.videoType == "MUSIC_VIDEO_TYPE_OMV" }
                Text(
                    text = buildString {
                        if (shownAudioCount > 0 && shownVideoCount > 0) {
                            append("$shownAudioCount audio • $shownVideoCount MP4 video${if (shownVideoCount > 1) "s" else ""}")
                        } else if (shownVideoCount > 0) {
                            append("$shownVideoCount MP4 video${if (shownVideoCount > 1) "s" else ""}")
                        } else {
                            append("$shownAudioCount audio")
                        }
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            contentPadding = PaddingValues(horizontal = 16.dp),
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 10.dp)
        ) {
            items(listOf("All", "Audio", "MP4 Videos", "Download Folder")) { tab ->
                val isSelected = selectedFilter == tab
                FilterChip(
                    selected = isSelected,
                    onClick = { selectedFilter = tab },
                    label = {
                        Text(
                            text = tab,
                            color = if (isSelected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface
                        )
                    },
                    colors = FilterChipDefaults.filterChipColors(
                        containerColor = MaterialTheme.colorScheme.surfaceVariant,
                        labelColor = MaterialTheme.colorScheme.onSurface,
                        selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                        selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer
                    ),
                    shape = RoundedCornerShape(16.dp)
                )
            }
        }

        if (!hasStoragePermission) {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surfaceVariant,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .padding(bottom = 12.dp)
            ) {
                Row(
                    modifier = Modifier.padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .padding(end = 10.dp)
                    ) {
                        Text(
                            text = "Scan Device Folders",
                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "Grant media permission to scan audio and MP4 video files in Download and Music folders.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Button(
                        onClick = { permissionLauncher.launch(requiredPermissions) },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.primary,
                            contentColor = Color.White
                        )
                    ) {
                        Text("Allow", color = Color.White, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }

        val orderedDisplayedTracks = remember(displayedTracks) {
            displayedTracks.distinctBy { it.videoId }
        }

        if (isScanningDevice && orderedDisplayedTracks.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 48.dp),
                contentAlignment = Alignment.Center
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(28.dp),
                        strokeWidth = 2.5.dp,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Text(
                        text = "Scanning device storage for music, audio & videos...",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        } else if (orderedDisplayedTracks.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 48.dp),
                contentAlignment = Alignment.Center
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = "No media found in this category",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    OutlinedButton(onClick = { scanTriggerCount++ }) {
                        Text("Rescan Device Storage")
                    }
                }
            }
        }

        val videoCols = com.seitharol.ui.components.adaptiveGridColumnCount(isVideo = true)
        val localCols = if (orderedDisplayedTracks.any {
                it.videoType == "MUSIC_VIDEO_TYPE_OMV" ||
                    it.videoId.lowercase().endsWith(".mp4") ||
                    it.videoId.lowercase().contains("/video/")
            }
        ) {
            videoCols
        } else if (com.seitharol.ui.components.isTabletWindow()) {
            2
        } else {
            1
        }
        val tabletPad = com.seitharol.ui.components.adaptiveContentHorizontalPadding()

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(bottom = 215.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            if (localCols > 1) {
                val indexedChunked = orderedDisplayedTracks.mapIndexed { idx, trk -> idx to trk }.chunked(localCols)
                itemsIndexed(indexedChunked, key = { rowIdx, row -> "local_row_${row.first().second.videoId}_$rowIdx" }) { _, rowPairs ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = tabletPad),
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        rowPairs.forEach { (index, track) ->
                            LocalMediaItemCard(
                                index = index,
                                track = track,
                                orderedDisplayedTracks = orderedDisplayedTracks,
                                likedTrackIds = likedTrackIds,
                                isGridCell = true,
                                onPlayLocalTrack = onPlayLocalTrack,
                                onPlayLocalQueue = onPlayLocalQueue,
                                onPlayNextLocalTrack = onPlayNextLocalTrack,
                                onAddLocalTrackToQueue = onAddLocalTrackToQueue,
                                onToggleLikeLocalTrack = onToggleLikeLocalTrack,
                                onRequestAddToPlaylist = { trackPendingPlaylistAdd = it },
                                modifier = Modifier.weight(1f)
                            )
                        }
                        repeat(localCols - rowPairs.size) {
                            Spacer(modifier = Modifier.weight(1f))
                        }
                    }
                }
            } else {
                itemsIndexed(orderedDisplayedTracks, key = { idx, track -> "local_${track.videoId}_$idx" }) { index, track ->
                    LocalMediaItemCard(
                        index = index,
                        track = track,
                        orderedDisplayedTracks = orderedDisplayedTracks,
                        likedTrackIds = likedTrackIds,
                        isGridCell = false,
                        onPlayLocalTrack = onPlayLocalTrack,
                        onPlayLocalQueue = onPlayLocalQueue,
                        onPlayNextLocalTrack = onPlayNextLocalTrack,
                        onAddLocalTrackToQueue = onAddLocalTrackToQueue,
                        onToggleLikeLocalTrack = onToggleLikeLocalTrack,
                        onRequestAddToPlaylist = { trackPendingPlaylistAdd = it },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        }
    }

    trackPendingPlaylistAdd?.let { selectedTrack ->
        AlertDialog(
            onDismissRequest = { trackPendingPlaylistAdd = null },
            containerColor = MaterialTheme.colorScheme.surface,
            titleContentColor = MaterialTheme.colorScheme.onSurface,
            textContentColor = MaterialTheme.colorScheme.onSurface,
            title = { Text("Add to Playlist", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface) },
            text = {
                Column {
                    availablePlaylists.forEach { (playlistId, title) ->
                        TextButton(
                            onClick = {
                                onAddLocalTrackToPlaylist(playlistId, selectedTrack)
                                trackPendingPlaylistAdd = null
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(title, color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.fillMaxWidth())
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { trackPendingPlaylistAdd = null }) {
                    Text("Close", color = MaterialTheme.colorScheme.primary)
                }
            }
        )
    }
}

private fun formatLocalDuration(seconds: Int): String {
    val safeSec = seconds.coerceAtLeast(0)
    val mins = safeSec / 60
    val secs = safeSec % 60
    return "%d:%02d".format(mins, secs)
}

@Composable
private fun LocalMediaItemCard(
    index: Int,
    track: CandidateStream,
    orderedDisplayedTracks: List<CandidateStream>,
    likedTrackIds: Set<String>,
    isGridCell: Boolean,
    onPlayLocalTrack: (CandidateStream) -> Unit,
    onPlayLocalQueue: ((List<CandidateStream>, Int) -> Unit)?,
    onPlayNextLocalTrack: (CandidateStream) -> Unit,
    onAddLocalTrackToQueue: (CandidateStream) -> Unit,
    onToggleLikeLocalTrack: (CandidateStream) -> Unit,
    onRequestAddToPlaylist: (CandidateStream) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val isVideoItem = track.videoType == "MUSIC_VIDEO_TYPE_OMV" ||
        track.videoId.lowercase().endsWith(".mp4") ||
        track.videoId.lowercase().contains("/video/")
    val mappedId = if (isVideoItem) "vidfile_${track.videoId.hashCode()}" else "local_${track.videoId.hashCode()}"
    val isLiked = mappedId in likedTrackIds
    val durFormatted = formatLocalDuration(track.durationSeconds)
    var showLocalMenu by remember { mutableStateOf(false) }
    val folderSuffix = track.albumName?.takeIf {
        it.isNotBlank() && !it.equals("MP4 Video", true)
    }?.let { " • $it" }.orEmpty()

    val itemShape = if (isVideoItem) RoundedCornerShape(0.dp) else RoundedCornerShape(14.dp)
    val shareThisTrack = {
        val domainTrack = Track(
            id = track.videoId,
            title = track.title,
            artist = track.artist,
            album = track.albumName.orEmpty(),
            durationMs = track.durationSeconds * 1000L,
            artUrl = track.thumbnailUrl,
            localPath = track.videoId,
            genre = if (isVideoItem) "Local Video" else "Local Audio",
            codec = if (isVideoItem) "MP4" else "Local"
        )
        com.seitharol.util.ShareMediaHelper.shareTrack(context, domainTrack)
    }

    Surface(
        shape = itemShape,
        color = MaterialTheme.colorScheme.surface,
        modifier = modifier
            .then(if (!isVideoItem && !isGridCell) Modifier.padding(horizontal = 16.dp) else Modifier)
            .clip(itemShape)
            .clickable {
                if (onPlayLocalQueue != null) {
                    onPlayLocalQueue(orderedDisplayedTracks, index)
                } else {
                    onPlayLocalTrack(track)
                }
            }
    ) {
        if (isVideoItem) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 6.dp)
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(16f / 9f)
                        .clip(RoundedCornerShape(0.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant),
                    contentAlignment = Alignment.Center
                ) {
                    UniversalMediaThumbnail(
                        artUrl = track.thumbnailUrl,
                        localPath = track.videoId,
                        isVideo = true,
                        contentDescription = track.title,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                    Surface(
                        shape = CircleShape,
                        color = Color.Black.copy(alpha = 0.52f),
                        modifier = Modifier.size(42.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Default.PlayArrow,
                                contentDescription = "Play Video",
                                tint = Color.White,
                                modifier = Modifier.size(24.dp)
                            )
                        }
                    }
                    Surface(
                        shape = RoundedCornerShape(5.dp),
                        color = Color.Black.copy(alpha = 0.80f),
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(8.dp)
                    ) {
                        Text(
                            text = durFormatted,
                            color = Color.White,
                            fontSize = 10.sp,
                            fontFamily = OutfitFontFamily,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp)
                        )
                    }
                }
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 10.dp)
                ) {
                    Text(
                        text = track.title,
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "${track.artist}$folderSuffix • $durFormatted",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Box {
                            IconButton(
                                onClick = { showLocalMenu = true },
                                modifier = Modifier.size(30.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.MoreVert,
                                    contentDescription = "More Options",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                            LocalTrackDropdownMenu(
                                expanded = showLocalMenu,
                                onDismiss = { showLocalMenu = false },
                                track = track,
                                durFormatted = durFormatted,
                                isLiked = isLiked,
                                showHeader = false,
                                onPlayNow = {
                                    if (onPlayLocalQueue != null) onPlayLocalQueue(orderedDisplayedTracks, index)
                                    else onPlayLocalTrack(track)
                                },
                                onPlayNext = { onPlayNextLocalTrack(track) },
                                onAddToQueue = { onAddLocalTrackToQueue(track) },
                                onToggleLike = { onToggleLikeLocalTrack(track) },
                                onAddToPlaylist = { onRequestAddToPlaylist(track) },
                                onShare = shareThisTrack
                            )
                        }
                    }
                }
            }
        } else {
            Row(
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(50.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant),
                    contentAlignment = Alignment.Center
                ) {
                    UniversalMediaThumbnail(
                        artUrl = track.thumbnailUrl,
                        localPath = track.videoId,
                        isVideo = false,
                        contentDescription = track.title,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                }

                Spacer(modifier = Modifier.width(12.dp))

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = track.title,
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = "${track.artist}$folderSuffix • $durFormatted",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Spacer(modifier = Modifier.width(6.dp))

                Surface(
                    onClick = { onToggleLikeLocalTrack(track) },
                    shape = RoundedCornerShape(topStart = 10.dp, bottomStart = 10.dp, topEnd = 0.dp, bottomEnd = 0.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                    modifier = Modifier.size(34.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = if (isLiked) Icons.Default.Favorite else Icons.Outlined.FavoriteBorder,
                            contentDescription = if (isLiked) "Unlike" else "Like",
                            tint = if (isLiked) SeitharolRedHeart else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }

                Box(
                    modifier = Modifier
                        .width(1.dp)
                        .height(20.dp)
                        .background(MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                )

                Box {
                    Surface(
                        onClick = { showLocalMenu = true },
                        shape = RoundedCornerShape(topStart = 0.dp, bottomStart = 0.dp, topEnd = 10.dp, bottomEnd = 10.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                        modifier = Modifier.size(34.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Default.MoreVert,
                                contentDescription = "More Options",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(19.dp)
                            )
                        }
                    }
                    LocalTrackDropdownMenu(
                        expanded = showLocalMenu,
                        onDismiss = { showLocalMenu = false },
                        track = track,
                        durFormatted = durFormatted,
                        isLiked = isLiked,
                        showHeader = true,
                        onPlayNow = {
                            if (onPlayLocalQueue != null) onPlayLocalQueue(orderedDisplayedTracks, index)
                            else onPlayLocalTrack(track)
                        },
                        onPlayNext = { onPlayNextLocalTrack(track) },
                        onAddToQueue = { onAddLocalTrackToQueue(track) },
                        onToggleLike = { onToggleLikeLocalTrack(track) },
                        onAddToPlaylist = { onRequestAddToPlaylist(track) },
                        onShare = shareThisTrack
                    )
                }
            }
        }
    }
}

@Composable
private fun LocalTrackDropdownMenu(
    expanded: Boolean,
    onDismiss: () -> Unit,
    track: CandidateStream,
    durFormatted: String,
    isLiked: Boolean,
    showHeader: Boolean,
    onPlayNow: () -> Unit,
    onPlayNext: () -> Unit,
    onAddToQueue: () -> Unit,
    onToggleLike: () -> Unit,
    onAddToPlaylist: () -> Unit,
    onShare: () -> Unit
) {
    DropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismiss,
        modifier = Modifier
            .widthIn(min = 240.dp, max = 295.dp)
            .background(MaterialTheme.colorScheme.surface)
    ) {
        if (showHeader) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 8.dp)
            ) {
                Text(
                    text = track.title,
                    color = MaterialTheme.colorScheme.onSurface,
                    fontFamily = SyneFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 13.5.sp,
                    lineHeight = 18.sp,
                    maxLines = 4,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = "${track.artist} • $durFormatted",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontFamily = OutfitFontFamily,
                    fontSize = 11.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
        }
        DropdownMenuItem(
            text = { Text("Play Now", color = MaterialTheme.colorScheme.onSurface) },
            leadingIcon = { Icon(Icons.Default.PlayArrow, null, tint = MaterialTheme.colorScheme.primary) },
            onClick = { onDismiss(); onPlayNow() }
        )
        DropdownMenuItem(
            text = { Text("Play Next", color = MaterialTheme.colorScheme.onSurface) },
            leadingIcon = { Icon(Icons.Default.PlaylistPlay, null, tint = MaterialTheme.colorScheme.onSurfaceVariant) },
            onClick = { onDismiss(); onPlayNext() }
        )
        DropdownMenuItem(
            text = { Text("Add to Queue", color = MaterialTheme.colorScheme.onSurface) },
            leadingIcon = { Icon(Icons.Default.QueueMusic, null, tint = MaterialTheme.colorScheme.onSurfaceVariant) },
            onClick = { onDismiss(); onAddToQueue() }
        )
        DropdownMenuItem(
            text = { Text(if (isLiked) "Remove from Favorites" else "Save to Favorites", color = MaterialTheme.colorScheme.onSurface) },
            leadingIcon = {
                Icon(
                    if (isLiked) Icons.Default.Favorite else Icons.Outlined.FavoriteBorder,
                    null,
                    tint = if (isLiked) SeitharolRedHeart else MaterialTheme.colorScheme.onSurfaceVariant
                )
            },
            onClick = { onDismiss(); onToggleLike() }
        )
        DropdownMenuItem(
            text = { Text("Add to Playlist", color = MaterialTheme.colorScheme.onSurface) },
            leadingIcon = { Icon(Icons.Default.PlaylistAdd, null, tint = MaterialTheme.colorScheme.onSurfaceVariant) },
            onClick = { onDismiss(); onAddToPlaylist() }
        )
        DropdownMenuItem(
            text = { Text("Share File", color = MaterialTheme.colorScheme.onSurface) },
            leadingIcon = { Icon(Icons.Default.Share, null, tint = MaterialTheme.colorScheme.onSurfaceVariant) },
            onClick = { onDismiss(); onShare() }
        )
    }
}

