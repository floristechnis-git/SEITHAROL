package com.example.ui.components

import android.content.Intent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import coil.compose.AsyncImage
import com.example.R
import com.example.data.model.DownloadTier
import com.example.data.model.Track
import com.example.ui.theme.*
import com.seitharol.ui.components.ArtistProfileSvgIcon
import com.seitharol.ui.components.UniversalMediaThumbnail
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Universal Swipe-Down Pull-to-Refresh container for Home, Search, and Library pages.
 * Uses standard Compose NestedScrollConnection for 100% compatibility across all Compose versions.
 */
@Composable
fun SeitharolPullToRefreshBox(
    isRefreshing: Boolean,
    onRefresh: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit
) {
    val density = LocalDensity.current
    val triggerThresholdPx = with(density) { 76.dp.toPx() }
    val maxPullPx = with(density) { 128.dp.toPx() }
    var pullDistancePx by remember { mutableFloatStateOf(0f) }
    var localRefreshing by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(isRefreshing) {
        if (!isRefreshing && localRefreshing) {
            delay(350L)
            localRefreshing = false
            pullDistancePx = 0f
        }
    }

    val effectiveRefreshing = isRefreshing || localRefreshing

    val nestedScrollConnection = remember(effectiveRefreshing, triggerThresholdPx, maxPullPx) {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (source == NestedScrollSource.Drag && available.y < 0f && pullDistancePx > 0f) {
                    val consumedY = available.y.coerceAtLeast(-pullDistancePx)
                    pullDistancePx = (pullDistancePx + consumedY).coerceAtLeast(0f)
                    return Offset(0f, consumedY)
                }
                return Offset.Zero
            }

            override fun onPostScroll(
                consumed: Offset,
                available: Offset,
                source: NestedScrollSource
            ): Offset {
                if (!effectiveRefreshing && source == NestedScrollSource.Drag && available.y > 0f && consumed.y == 0f) {
                    pullDistancePx = (pullDistancePx + available.y * 0.52f).coerceIn(0f, maxPullPx)
                    return Offset(0f, available.y)
                }
                return Offset.Zero
            }

            override suspend fun onPreFling(available: Velocity): Velocity {
                if (!effectiveRefreshing && pullDistancePx >= triggerThresholdPx) {
                    localRefreshing = true
                    pullDistancePx = triggerThresholdPx * 0.75f
                    onRefresh()
                    scope.launch {
                        delay(1200L)
                        if (!isRefreshing) {
                            localRefreshing = false
                            pullDistancePx = 0f
                        }
                    }
                } else if (!effectiveRefreshing) {
                    pullDistancePx = 0f
                }
                return Velocity.Zero
            }
        }
    }

    val animatedOffsetPx by animateFloatAsState(
        targetValue = if (effectiveRefreshing) triggerThresholdPx * 0.65f else pullDistancePx,
        animationSpec = spring(),
        label = "pull_refresh_offset"
    )

    Box(
        modifier = modifier.nestedScroll(nestedScrollConnection)
    ) {
        content()

        // Top-center floating circular loader removed so screens use their single horizontal cross-loader cleanly.
    }
}

/**
 * Standard Track Row from SEITHAROL design:
 * - Full song/video title visibility (2-line support + full untruncated header in 3-dot menu).
 * - Unified 3-dot options menu across all pages (Play Now, Play Next, Add to Queue,
 *   Save/Remove Liked Songs, Add to Playlist, Go to Artist/Channel, Download/Remove Offline, Share).
 * - Automatically clears search focus and dismisses soft keyboard on any action.
 * - Supports local video frame thumbnail extraction and preface badges.
 */
@Composable
fun TrackCard(
    track: Track,
    isPlaying: Boolean,
    onTrackClick: () -> Unit,
    onLikeClick: () -> Unit,
    onDownloadClick: (DownloadTier) -> Unit,
    modifier: Modifier = Modifier,
    rankNumber: Int? = null,
    subtitleText: String? = null,
    isHighlightedOfficial: Boolean = false,
    onOptionsClick: (() -> Unit)? = null,
    onPlayNextClick: (() -> Unit)? = null,
    onAddToQueueClick: (() -> Unit)? = null,
    onAddToPlaylistClick: (() -> Unit)? = null,
    onGoToArtistClick: ((String) -> Unit)? = null,
    onStartRadioClick: (() -> Unit)? = null,
    onShareClick: (() -> Unit)? = null,
    onRemoveFromPlaylistClick: (() -> Unit)? = null,
    onRemoveFromHistoryClick: (() -> Unit)? = null,
    onRemoveDownloadClick: (() -> Unit)? = null,
    forceCompactRow: Boolean = false
) {
    var showMenu by remember { mutableStateOf(false) }
    var showDownloadFormatSheet by remember { mutableStateOf(false) }
    var hasRequestedDownload by remember(track.id, track.isDownloaded) { mutableStateOf(false) }
    val context = LocalContext.current
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current

    val dismissKeyboardIfOpen: () -> Unit = {
        runCatching {
            focusManager.clearFocus(force = true)
            keyboardController?.hide()
        }
    }

    val cardColor = when {
        isPlaying -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
        isHighlightedOfficial -> MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.62f)
        else -> Color.Transparent
    }
    val cardBorder: BorderStroke? = null

    val isVideoCard = track.isVideoTrack && !forceCompactRow

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .then(
                if (isVideoCard) {
                    Modifier.padding(vertical = 4.dp)
                } else {
                    Modifier
                }
            )
            .clip(if (isVideoCard) RoundedCornerShape(0.dp) else RoundedCornerShape(16.dp))
            .clickable {
                dismissKeyboardIfOpen()
                onTrackClick()
            }
            .testTag("track_card_${track.id}"),
        color = cardColor,
        border = cardBorder,
        shape = if (isVideoCard) RoundedCornerShape(0.dp) else RoundedCornerShape(16.dp)
    ) {
        if (isVideoCard) {
            // ── STACKED CARD for 16:9 content (Movies / YouTube): 100% edge-to-edge width ──
            Column(
                modifier = Modifier
                    .fillMaxWidth()
            ) {
                // Full-width edge-to-edge 16:9 thumbnail (zero side padding / zero outer corner rounding)
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(16f / 9f)
                        .background(MaterialTheme.colorScheme.surfaceVariant),
                    contentAlignment = Alignment.Center
                ) {
                    val upgradedArt = com.example.data.remote.InnerTubeResolver.upgradeThumbnailUrl(track.artUrl)
                    UniversalMediaThumbnail(
                        artUrl = upgradedArt,
                        localPath = track.localPath,
                        isVideo = true,
                        contentDescription = "Cover for ${track.title}",
                        contentScale = ContentScale.Crop,
                        targetSize = com.seitharol.util.ThumbnailTargetSize.CARD_MEDIUM,
                        modifier = Modifier.fillMaxSize()
                    )
                    if (isPlaying) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(Color(0x99000000)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Default.GraphicEq,
                                contentDescription = "Now playing",
                                tint = Color.White,
                                modifier = Modifier.size(28.dp)
                            )
                        }
                    } else {
                        // Center play badge
                        Surface(
                            shape = CircleShape,
                            color = Color.Black.copy(alpha = 0.52f),
                            modifier = Modifier.size(44.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = Icons.Default.PlayArrow,
                                    contentDescription = "Play Video",
                                    tint = Color.White,
                                    modifier = Modifier.size(26.dp)
                                )
                            }
                        }
                    }
                    // Duration pill — bottom right
                    if (track.durationMs > 0L) {
                        Surface(
                            shape = RoundedCornerShape(5.dp),
                            color = Color.Black.copy(alpha = 0.80f),
                            modifier = Modifier
                                .align(Alignment.BottomEnd)
                                .padding(8.dp)
                        ) {
                            Text(
                                text = track.durationFormatted,
                                color = Color.White,
                                fontSize = 10.sp,
                                fontFamily = OutfitFontFamily,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp)
                            )
                        }
                    }
                }

                // Text area below thumbnail — title full width, metadata + actions on right
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 10.dp)
                ) {
                    // Title — full width, wraps up to 2 lines
                    Text(
                        text = track.title,
                        color = SeitharolTextPrimary,
                        fontSize = 15.sp,
                        lineHeight = 20.sp,
                        fontFamily = OutfitFontFamily,
                        fontWeight = if (isPlaying || isHighlightedOfficial) FontWeight.Bold else FontWeight.SemiBold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(end = 4.dp)
                    )
                    Spacer(modifier = Modifier.height(3.dp))
                    // Metadata row + Like + More in same line (relocated beside metadata)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (track.isDownloaded) {
                            Icon(
                                imageVector = Icons.Default.CheckCircle,
                                contentDescription = "Downloaded",
                                tint = Color(0xFF00C853),
                                modifier = Modifier
                                    .size(13.dp)
                                    .padding(end = 3.dp)
                            )
                        }
                        Text(
                            text = subtitleText ?: "${track.artist} • ${track.durationFormatted}",
                            color = SeitharolTextSecondary,
                            fontSize = 12.5.sp,
                            fontFamily = OutfitFontFamily,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        Spacer(modifier = Modifier.width(6.dp))

                        // Like icon button
                        IconButton(
                            onClick = {
                                dismissKeyboardIfOpen()
                                onLikeClick()
                            },
                            modifier = Modifier
                                .size(30.dp)
                                .testTag("track_like_btn_${track.id}")
                        ) {
                            Icon(
                                imageVector = if (track.isLiked) Icons.Default.Favorite else Icons.Outlined.FavoriteBorder,
                                contentDescription = if (track.isLiked) "Unlike" else "Like",
                                tint = if (track.isLiked) SeitharolRedHeart else SeitharolTextSecondary,
                                modifier = Modifier.size(18.dp)
                            )
                        }

                        // 3-dot overflow icon button
                        Box {
                            IconButton(
                                onClick = {
                                    dismissKeyboardIfOpen()
                                    if (onOptionsClick != null) onOptionsClick() else showMenu = true
                                },
                                modifier = Modifier.size(30.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.MoreVert,
                                    contentDescription = "More actions",
                                    tint = SeitharolTextSecondary,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                            // Reuse the same dropdown menu (defined below in Row-layout path)
                            VideoStackedDropdownMenu(
                                track = track,
                                showMenu = showMenu,
                                onDismiss = { showMenu = false },
                                dismissKeyboardIfOpen = dismissKeyboardIfOpen,
                                onTrackClick = onTrackClick,
                                onLikeClick = onLikeClick,
                                onPlayNextClick = onPlayNextClick,
                                onAddToQueueClick = onAddToQueueClick,
                                onAddToPlaylistClick = onAddToPlaylistClick,
                                onGoToArtistClick = onGoToArtistClick,
                                onStartRadioClick = onStartRadioClick,
                                onShareClick = onShareClick,
                                onRemoveFromPlaylistClick = onRemoveFromPlaylistClick,
                                onRemoveFromHistoryClick = onRemoveFromHistoryClick,
                                onRemoveDownloadClick = onRemoveDownloadClick,
                                showDownloadFormatSheet = showDownloadFormatSheet,
                                onShowDownloadFormatSheet = { showDownloadFormatSheet = true },
                                hasRequestedDownload = hasRequestedDownload,
                                onSetHasRequestedDownload = { hasRequestedDownload = it },
                                onDownloadClick = onDownloadClick,
                                isVideoCard = true
                            )
                        }
                    }
                }
            }
        } else if (track.isVideoTrack) {
            // ── COMPACT HORIZONTAL VIDEO ROW (History / Playlist / Queue): left 16:9 thumb + 2-line title + overflow ──
            Row(
                modifier = Modifier
                    .padding(horizontal = 12.dp, vertical = 7.dp)
                    .fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .width(126.dp)
                        .aspectRatio(16f / 9f)
                        .clip(RoundedCornerShape(10.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant),
                    contentAlignment = Alignment.Center
                ) {
                    val upgradedArt = com.example.data.remote.InnerTubeResolver.upgradeThumbnailUrl(track.artUrl)
                    val videoPathFallback = track.localPath?.takeIf { it.isNotBlank() }
                        ?: track.audioUrl.takeIf { com.seitharol.ui.components.LocalVideoFrameCache.isLocalVideoSource(it) }
                    UniversalMediaThumbnail(
                        artUrl = upgradedArt,
                        localPath = videoPathFallback,
                        isVideo = true,
                        contentDescription = "Cover for ${track.title}",
                        contentScale = ContentScale.Crop,
                        targetSize = com.seitharol.util.ThumbnailTargetSize.CARD_MEDIUM,
                        modifier = Modifier.fillMaxSize()
                    )
                    if (isPlaying) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(Color(0x99000000)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Default.GraphicEq,
                                contentDescription = "Now playing",
                                tint = Color.White,
                                modifier = Modifier.size(22.dp)
                            )
                        }
                    }
                    if (track.durationMs > 0L) {
                        Surface(
                            shape = RoundedCornerShape(4.dp),
                            color = Color.Black.copy(alpha = 0.82f),
                            modifier = Modifier
                                .align(Alignment.BottomEnd)
                                .padding(4.dp)
                        ) {
                            Text(
                                text = track.durationFormatted,
                                color = Color.White,
                                fontSize = 10.sp,
                                fontFamily = OutfitFontFamily,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.5.dp)
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.width(12.dp))

                Column(
                    modifier = Modifier.weight(1f)
                ) {
                    Text(
                        text = track.title,
                        color = SeitharolTextPrimary,
                        fontSize = 14.sp,
                        lineHeight = 18.sp,
                        fontFamily = OutfitFontFamily,
                        fontWeight = if (isPlaying || isHighlightedOfficial) FontWeight.Bold else FontWeight.SemiBold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(modifier = Modifier.height(3.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (track.isDownloaded) {
                            Icon(
                                imageVector = Icons.Default.CheckCircle,
                                contentDescription = "Downloaded",
                                tint = Color(0xFF00C853),
                                modifier = Modifier
                                    .size(13.dp)
                                    .padding(end = 3.dp)
                            )
                        }
                        Text(
                            text = subtitleText ?: track.artist,
                            color = SeitharolTextSecondary,
                            fontSize = 12.sp,
                            fontFamily = OutfitFontFamily,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                IconButton(
                    onClick = {
                        dismissKeyboardIfOpen()
                        onLikeClick()
                    },
                    modifier = Modifier
                        .size(30.dp)
                        .testTag("track_like_btn_${track.id}")
                ) {
                    Icon(
                        imageVector = if (track.isLiked) Icons.Default.Favorite else Icons.Outlined.FavoriteBorder,
                        contentDescription = if (track.isLiked) "Unlike" else "Like",
                        tint = if (track.isLiked) SeitharolRedHeart else SeitharolTextSecondary,
                        modifier = Modifier.size(17.dp)
                    )
                }

                Box {
                    IconButton(
                        onClick = {
                            dismissKeyboardIfOpen()
                            if (onOptionsClick != null) onOptionsClick() else showMenu = true
                        },
                        modifier = Modifier.size(30.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.MoreVert,
                            contentDescription = "More actions",
                            tint = SeitharolTextSecondary,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    VideoStackedDropdownMenu(
                        track = track,
                        showMenu = showMenu,
                        onDismiss = { showMenu = false },
                        dismissKeyboardIfOpen = dismissKeyboardIfOpen,
                        onTrackClick = onTrackClick,
                        onLikeClick = onLikeClick,
                        onPlayNextClick = onPlayNextClick,
                        onAddToQueueClick = onAddToQueueClick,
                        onAddToPlaylistClick = onAddToPlaylistClick,
                        onGoToArtistClick = onGoToArtistClick,
                        onStartRadioClick = onStartRadioClick,
                        onShareClick = onShareClick,
                        onRemoveFromPlaylistClick = onRemoveFromPlaylistClick,
                        onRemoveFromHistoryClick = onRemoveFromHistoryClick,
                        onRemoveDownloadClick = onRemoveDownloadClick,
                        showDownloadFormatSheet = showDownloadFormatSheet,
                        onShowDownloadFormatSheet = { showDownloadFormatSheet = true },
                        hasRequestedDownload = hasRequestedDownload,
                        onSetHasRequestedDownload = { hasRequestedDownload = it },
                        onDownloadClick = onDownloadClick,
                        isVideoCard = true
                    )
                }
            }
        } else {
            // ── STANDARD ROW for music (unchanged) ───────────────────────────
        Row(
            modifier = Modifier
                .padding(horizontal = 12.dp, vertical = 7.dp)
                .fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (rankNumber != null) {
                Text(
                    text = rankNumber.toString(),
                    color = SeitharolTextSecondary,
                    fontSize = 13.sp,
                    fontFamily = OutfitFontFamily,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.width(22.dp)
                )
            }

            Box(
                modifier = Modifier
                        .size(50.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant),
                contentAlignment = Alignment.Center
            ) {
                val upgradedArt = com.example.data.remote.InnerTubeResolver.upgradeThumbnailUrl(track.artUrl)
                UniversalMediaThumbnail(
                    artUrl = upgradedArt,
                    localPath = track.localPath,
                    isVideo = false,
                    contentDescription = "Cover for ${track.title}",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
                if (isPlaying) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(Color(0x99000000)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.GraphicEq,
                            contentDescription = "Now playing",
                            tint = Color.White,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.width(12.dp))

            Column(
                modifier = Modifier.weight(1f)
            ) {
                Text(
                    text = track.title,
                    color = SeitharolTextPrimary,
                    fontSize = 14.5.sp,
                    lineHeight = 18.sp,
                    fontFamily = OutfitFontFamily,
                    fontWeight = if (isPlaying || isHighlightedOfficial) FontWeight.Bold else FontWeight.Medium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(modifier = Modifier.height(2.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (track.isDownloaded) {
                        Icon(
                            imageVector = Icons.Default.CheckCircle,
                            contentDescription = "Downloaded",
                            tint = Color(0xFF00C853),
                            modifier = Modifier
                                .size(13.dp)
                                .padding(end = 3.dp)
                        )
                    }
                    Text(
                        text = subtitleText ?: "${track.artist} • ${track.durationFormatted}",
                        color = SeitharolTextSecondary,
                        fontSize = 12.sp,
                        fontFamily = OutfitFontFamily,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            // Connected Google Pixel Split-Action Pill (Like + 3-Dot Options with 0.dp center border-radius)
            Surface(
                onClick = {
                    dismissKeyboardIfOpen()
                    onLikeClick()
                },
                shape = RoundedCornerShape(topStart = 10.dp, bottomStart = 10.dp, topEnd = 0.dp, bottomEnd = 0.dp),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                modifier = Modifier
                    .size(34.dp)
                    .testTag("track_like_btn_${track.id}")
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = if (track.isLiked) Icons.Default.Favorite else Icons.Outlined.FavoriteBorder,
                        contentDescription = if (track.isLiked) "Unlike" else "Like",
                        tint = if (track.isLiked) SeitharolRedHeart else SeitharolTextSecondary,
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

            // Complete Unified 3-Dot Options Menu
            Box {
                Surface(
                    onClick = {
                        dismissKeyboardIfOpen()
                        if (onOptionsClick != null) onOptionsClick() else showMenu = true
                    },
                    shape = RoundedCornerShape(topStart = 0.dp, bottomStart = 0.dp, topEnd = 10.dp, bottomEnd = 10.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                    modifier = Modifier.size(34.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Default.MoreVert,
                            contentDescription = "More actions",
                            tint = SeitharolTextSecondary,
                            modifier = Modifier.size(19.dp)
                        )
                    }
                }

                VideoStackedDropdownMenu(
                    track = track,
                    showMenu = showMenu,
                    onDismiss = { showMenu = false },
                    dismissKeyboardIfOpen = dismissKeyboardIfOpen,
                    onTrackClick = onTrackClick,
                    onLikeClick = onLikeClick,
                    onPlayNextClick = onPlayNextClick,
                    onAddToQueueClick = onAddToQueueClick,
                    onAddToPlaylistClick = onAddToPlaylistClick,
                    onGoToArtistClick = onGoToArtistClick,
                    onStartRadioClick = onStartRadioClick,
                    onShareClick = onShareClick,
                    onRemoveFromPlaylistClick = onRemoveFromPlaylistClick,
                    onRemoveFromHistoryClick = onRemoveFromHistoryClick,
                    onRemoveDownloadClick = onRemoveDownloadClick,
                    showDownloadFormatSheet = showDownloadFormatSheet,
                    onShowDownloadFormatSheet = { showDownloadFormatSheet = true },
                    hasRequestedDownload = hasRequestedDownload,
                    onSetHasRequestedDownload = { hasRequestedDownload = it },
                    onDownloadClick = onDownloadClick,
                    isVideoCard = false
                )
            }
        }
        } // end else (music row)
    }

    if (showDownloadFormatSheet) {
        TrackDownloadFormatQualitySheet(
            track = track,
            onDismiss = { showDownloadFormatSheet = false },
            onConfirmDownload = { chosenTier ->
                hasRequestedDownload = true
                onDownloadClick(chosenTier)
            }
        )
    }
}

@Composable
private fun VideoStackedDropdownMenu(
    track: Track,
    showMenu: Boolean,
    onDismiss: () -> Unit,
    dismissKeyboardIfOpen: () -> Unit,
    onTrackClick: () -> Unit,
    onLikeClick: () -> Unit,
    onPlayNextClick: (() -> Unit)?,
    onAddToQueueClick: (() -> Unit)?,
    onAddToPlaylistClick: (() -> Unit)?,
    onGoToArtistClick: ((String) -> Unit)?,
    onStartRadioClick: (() -> Unit)?,
    onShareClick: (() -> Unit)?,
    onRemoveFromPlaylistClick: (() -> Unit)?,
    onRemoveFromHistoryClick: (() -> Unit)?,
    onRemoveDownloadClick: (() -> Unit)?,
    showDownloadFormatSheet: Boolean,
    onShowDownloadFormatSheet: () -> Unit,
    hasRequestedDownload: Boolean,
    onSetHasRequestedDownload: (Boolean) -> Unit,
    onDownloadClick: (DownloadTier) -> Unit,
    isVideoCard: Boolean
) {
    val context = LocalContext.current
    DropdownMenu(
        expanded = showMenu,
        onDismissRequest = onDismiss,
        modifier = Modifier
            .widthIn(min = 240.dp, max = 295.dp)
            .background(MaterialTheme.colorScheme.surface)
    ) {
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
                text = "${track.artist} • ${track.durationFormatted}",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontFamily = OutfitFontFamily,
                fontSize = 11.5.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))

        DropdownMenuItem(
            text = { Text("Play Now", color = MaterialTheme.colorScheme.onSurface) },
            leadingIcon = { Icon(Icons.Default.PlayArrow, null, tint = MaterialTheme.colorScheme.primary) },
            onClick = { onDismiss(); dismissKeyboardIfOpen(); onTrackClick() }
        )
        if (onPlayNextClick != null) {
            DropdownMenuItem(
                text = { Text("Play Next", color = MaterialTheme.colorScheme.onSurface) },
                leadingIcon = { Icon(Icons.Default.PlaylistPlay, null, tint = MaterialTheme.colorScheme.onSurfaceVariant) },
                onClick = { onDismiss(); dismissKeyboardIfOpen(); onPlayNextClick() }
            )
        }
        if (onAddToQueueClick != null) {
            DropdownMenuItem(
                text = { Text("Add to Queue", color = MaterialTheme.colorScheme.onSurface) },
                leadingIcon = { Icon(Icons.Default.QueueMusic, null, tint = MaterialTheme.colorScheme.onSurfaceVariant) },
                onClick = { onDismiss(); dismissKeyboardIfOpen(); onAddToQueueClick() }
            )
        }
        DropdownMenuItem(
            text = { Text(if (track.isLiked) "Remove from Liked Songs" else "Save to Liked Songs", color = MaterialTheme.colorScheme.onSurface) },
            leadingIcon = {
                Icon(
                    imageVector = if (track.isLiked) Icons.Default.Favorite else Icons.Outlined.FavoriteBorder,
                    contentDescription = null,
                    tint = if (track.isLiked) SeitharolRedHeart else MaterialTheme.colorScheme.onSurfaceVariant
                )
            },
            onClick = { onDismiss(); dismissKeyboardIfOpen(); onLikeClick() }
        )
        if (onAddToPlaylistClick != null) {
            DropdownMenuItem(
                text = { Text("Add to Playlist", color = MaterialTheme.colorScheme.onSurface) },
                leadingIcon = { Icon(Icons.Default.PlaylistAdd, null, tint = MaterialTheme.colorScheme.onSurfaceVariant) },
                onClick = { onDismiss(); dismissKeyboardIfOpen(); onAddToPlaylistClick() }
            )
        }
        if (onGoToArtistClick != null && track.isNavigableArtist) {
            DropdownMenuItem(
                text = { Text(if (isVideoCard) "Visit Channel" else "Go to Artist", color = MaterialTheme.colorScheme.onSurface) },
                leadingIcon = { Icon(if (isVideoCard) Icons.Default.Tv else Icons.Default.Person, null, tint = MaterialTheme.colorScheme.onSurfaceVariant) },
                onClick = { onDismiss(); dismissKeyboardIfOpen(); onGoToArtistClick(track.artist) }
            )
        }
        if (track.isDownloaded) {
            if (onRemoveDownloadClick != null) {
                DropdownMenuItem(
                    text = { Text("Remove Offline Copy", color = SeitharolRedHeart) },
                    leadingIcon = { Icon(Icons.Default.DeleteOutline, null, tint = SeitharolRedHeart) },
                    onClick = { onDismiss(); dismissKeyboardIfOpen(); onRemoveDownloadClick() }
                )
            }
        } else if (!track.isLocalOnlyTrack) {
            DropdownMenuItem(
                text = { Text("Download (Format & Quality)", color = MaterialTheme.colorScheme.onSurface) },
                leadingIcon = { Icon(Icons.Default.CloudDownload, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp)) },
                onClick = { onDismiss(); dismissKeyboardIfOpen(); onShowDownloadFormatSheet() }
            )
            if (isVideoCard) {
                DropdownMenuItem(
                    text = { Text("Quick Download Video (MP4)", color = MaterialTheme.colorScheme.onSurface) },
                    leadingIcon = { Icon(Icons.Default.Videocam, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp)) },
                    onClick = { onDismiss(); dismissKeyboardIfOpen(); onSetHasRequestedDownload(true); onDownloadClick(DownloadTier.VIDEO_MP4) }
                )
            }
        }
        if (!track.isLocalOnlyTrack) {
            DropdownMenuItem(
                text = { Text("Share", color = MaterialTheme.colorScheme.onSurface) },
                leadingIcon = { Icon(Icons.Default.Share, null, tint = MaterialTheme.colorScheme.onSurfaceVariant) },
                onClick = {
                    onDismiss(); dismissKeyboardIfOpen()
                    if (onShareClick != null) {
                        onShareClick()
                    } else {
                        runCatching {
                            val shareMsg = SeitharolDeepLinkHelper.buildTrackShareMessage(track)
                            val sendIntent = Intent(Intent.ACTION_SEND).apply {
                                type = "text/plain"
                                putExtra(Intent.EXTRA_TEXT, shareMsg)
                            }
                            context.startActivity(Intent.createChooser(sendIntent, "Share Track"))
                        }
                    }
                }
            )
        }
        if (onRemoveFromPlaylistClick != null) {
            DropdownMenuItem(
                text = { Text("Remove from Playlist", color = SeitharolRedHeart) },
                leadingIcon = { Icon(Icons.Default.RemoveCircleOutline, null, tint = SeitharolRedHeart) },
                onClick = { onDismiss(); dismissKeyboardIfOpen(); onRemoveFromPlaylistClick() }
            )
        }
        if (onRemoveFromHistoryClick != null) {
            DropdownMenuItem(
                text = { Text("Remove from History", color = SeitharolRedHeart) },
                leadingIcon = { Icon(Icons.Default.HistoryToggleOff, null, tint = SeitharolRedHeart) },
                onClick = { onDismiss(); dismissKeyboardIfOpen(); onRemoveFromHistoryClick() }
            )
        }
    }
}

@Composable
fun HitCard(
    track: Track,
    isPlaying: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier
            .width(136.dp)
            .clip(RoundedCornerShape(20.dp))
            .clickable(onClick = onClick)
            .testTag("hit_card_${track.id}"),
        color = SeitharolWhite,
        shape = RoundedCornerShape(20.dp)
    ) {
        Column(modifier = Modifier.padding(8.dp)) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(120.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant),
                contentAlignment = Alignment.Center
            ) {
                val upgradedArt = com.example.data.remote.InnerTubeResolver.upgradeThumbnailUrl(track.artUrl)
                UniversalMediaThumbnail(
                    artUrl = upgradedArt,
                    localPath = track.localPath,
                    isVideo = track.isVideoTrack,
                    contentDescription = track.title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )

                if (isPlaying) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(Color(0x99000000)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.GraphicEq,
                            contentDescription = "Playing",
                            tint = Color.White,
                            modifier = Modifier.size(28.dp)
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            Text(
                text = track.title,
                color = SeitharolTextPrimary,
                fontSize = 14.sp,
                fontFamily = OutfitFontFamily,
                fontWeight = FontWeight.Medium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 4.dp)
            )

            Text(
                text = track.artist,
                color = SeitharolTextSecondary,
                fontSize = 12.sp,
                fontFamily = OutfitFontFamily,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp)
            )
        }
    }
}

@Composable
fun FreshNewMusicCard(
    track: Track,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val appLogoPainter = painterResource(id = R.drawable.ic_splash_logo)
    Column(
        modifier = modifier
            .width(160.dp)
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
    ) {
        val upgradedArt = com.example.data.remote.InnerTubeResolver.upgradeThumbnailUrl(track.artUrl)
        if (upgradedArt.isBlank()) {
            Image(
                painter = appLogoPainter,
                contentDescription = track.title,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .size(160.dp)
                    .clip(RoundedCornerShape(12.dp))
            )
        } else {
            AsyncImage(
                model = upgradedArt,
                contentDescription = track.title,
                placeholder = appLogoPainter,
                error = appLogoPainter,
                fallback = appLogoPainter,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .size(160.dp)
                    .clip(RoundedCornerShape(12.dp))
            )
        }
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = track.title,
            style = MaterialTheme.typography.bodyMedium,
            fontFamily = SyneFontFamily,
            fontWeight = FontWeight.Medium,
            color = SeitharolDark,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
        Text(
            text = track.artist,
            style = MaterialTheme.typography.bodySmall,
            fontFamily = OutfitFontFamily,
            color = SeitharolTextSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
fun FreshMusicCard(
    title: String,
    subtitle: String,
    gradientColors: List<Color>,
    imageUrl: String?,
    onPlayClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val appLogoPainter = painterResource(id = R.drawable.ic_splash_logo)
    Box(
        modifier = modifier
            .width(280.dp)
            .height(160.dp)
            .clip(RoundedCornerShape(22.dp))
            .clickable(onClick = onPlayClick)
            .background(Brush.linearGradient(gradientColors))
    ) {
        if (!imageUrl.isNullOrBlank()) {
            AsyncImage(
                model = com.example.data.remote.InnerTubeResolver.upgradeThumbnailUrl(imageUrl),
                contentDescription = title,
                placeholder = appLogoPainter,
                error = appLogoPainter,
                fallback = appLogoPainter,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            listOf(Color.Transparent, Color(0xCC0D0D0D))
                        )
                    )
            )
        }

        Column(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .padding(16.dp)
        ) {
            Text(
                text = title,
                color = SeitharolTextLight,
                fontSize = 18.sp,
                fontFamily = SyneFontFamily,
                fontWeight = FontWeight.Medium
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = subtitle,
                color = SeitharolTextLightMuted,
                fontSize = 12.sp,
                fontFamily = OutfitFontFamily
            )
        }

        Surface(
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(14.dp)
                .size(36.dp),
            shape = RoundedCornerShape(10.dp),
            color = Color(0xEEFFFFFF),
            onClick = onPlayClick
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = Icons.Default.PlayArrow,
                    contentDescription = "Play $title",
                    tint = Color(0xFF121212),
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }
}

object ArtistAvatarCache {
    private val cache = java.util.concurrent.ConcurrentHashMap<String, String>()
    fun get(name: String): String? = cache[name.lowercase().trim()]
    fun put(name: String, url: String) {
        if (url.isNotBlank()) cache[name.lowercase().trim()] = url
    }
}

/**
 * Suggested Artist Item across Home and discovery shelves:
 * Always displays the crisp Profile SVG (`ArtistProfileSvgIcon` / `ic_artist_profile_svg`)
 * before loading or when no avatar URL is available — never the first letter of the artist name!
 */
@Composable
fun SuggestedArtistItem(
    name: String,
    imageUrl: String = "",
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val profileSvgPainter = painterResource(id = R.drawable.ic_artist_profile_svg)
    var resolvedAvatar by remember(name, imageUrl) {
        mutableStateOf(imageUrl.ifBlank { ArtistAvatarCache.get(name).orEmpty() })
    }

    LaunchedEffect(name) {
        if (resolvedAvatar.isBlank() && name.isNotBlank()) {
            val cached = ArtistAvatarCache.get(name)
            if (!cached.isNullOrBlank()) {
                resolvedAvatar = cached
            } else {
                runCatching {
                    val (_, avatar) = com.seitharol.data.resolver.InnerTubeStreamExtractor.resolveOfficialArtistBrowseId(name)
                    if (avatar.isNotBlank()) {
                        ArtistAvatarCache.put(name, avatar)
                        resolvedAvatar = avatar
                    }
                }
            }
        }
    }

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = modifier
            .width(104.dp)
            .clickable(onClick = onClick)
    ) {
        Box(
            modifier = Modifier
                .size(104.dp)
                .clip(CircleShape)
                .background(
                    androidx.compose.ui.graphics.Brush.linearGradient(
                        colors = listOf(
                            MaterialTheme.colorScheme.surfaceContainerHigh,
                            MaterialTheme.colorScheme.surfaceVariant
                        )
                    )
                ),
            contentAlignment = Alignment.Center
        ) {
            // Profile SVG always sits as the base layer before image loads or when blank
            ArtistProfileSvgIcon(
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(70.dp)
            )
            if (resolvedAvatar.isNotBlank()) {
                AsyncImage(
                    model = com.example.data.remote.InnerTubeResolver.upgradeThumbnailUrl(resolvedAvatar),
                    contentDescription = name,
                    placeholder = profileSvgPainter,
                    error = profileSvgPainter,
                    fallback = profileSvgPainter,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            }
        }

        Spacer(modifier = Modifier.height(6.dp))

        Text(
            text = name,
            color = MaterialTheme.colorScheme.onBackground,
            fontSize = 12.sp,
            fontFamily = OutfitFontFamily,
            textAlign = TextAlign.Center,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}
