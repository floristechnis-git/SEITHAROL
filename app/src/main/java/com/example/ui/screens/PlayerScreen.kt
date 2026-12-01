package com.example.ui.screens

import android.app.Activity
import android.view.TextureView
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.*
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import com.example.data.model.formatDurationMs
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.zIndex
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil.compose.AsyncImage
import com.example.MainActivity
import com.example.R
import com.example.data.remote.InnerTubeResolver
import com.example.player.PlayerState
import com.example.player.RepeatMode
import com.example.ui.CascadeViewModel
import com.example.ui.components.PlaybackQueueModal
import com.example.ui.theme.*
import com.seitharol.data.preferences.AppSettingsManager
import com.seitharol.data.resolver.InnerTubeStreamExtractor
import com.seitharol.data.resolver.VideoDescriptionMetadata
import com.seitharol.ui.components.FullscreenExpandSvgIcon
import com.seitharol.ui.components.FullscreenMinimizeSvgIcon
import com.seitharol.ui.components.InstrumentalGapMusicNoteIndicator
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
fun SvgChevronIcon(
    isExpanded: Boolean,
    modifier: Modifier = Modifier.size(26.dp),
    color: Color = MaterialTheme.colorScheme.onBackground
) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val path = Path().apply {
            if (isExpanded) {
                moveTo(w * 0.22f, h * 0.36f)
                lineTo(w * 0.50f, h * 0.64f)
                lineTo(w * 0.78f, h * 0.36f)
            } else {
                moveTo(w * 0.22f, h * 0.64f)
                lineTo(w * 0.50f, h * 0.36f)
                lineTo(w * 0.78f, h * 0.64f)
            }
        }
        drawPath(
            path = path,
            color = color,
            style = Stroke(width = 2.6.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
        )
    }
}

/**
 * YouTube-Style Cumulative Multi-Tap Seek Arc & Badge (`10 seconds`, `20 seconds`, `30 seconds`...):
 * Supports double-tap (10s), triple-tap (20s), quadruple-tap (30s), etc.
 */
@Composable
fun SeitharolSkip10sBadgeOverlay(
    isForward: Boolean,
    skipSeconds: Int = 10,
    modifier: Modifier = Modifier
) {
    val infiniteTransition = rememberInfiniteTransition(label = "yt_skip_arrows")
    val pulseAlpha by infiniteTransition.animateFloat(
        initialValue = 0.55f,
        targetValue = 1.0f,
        animationSpec = infiniteRepeatable(
            animation = tween(340, easing = FastOutSlowInEasing),
            repeatMode = androidx.compose.animation.core.RepeatMode.Reverse
        ),
        label = "yt_skip_pulse"
    )

    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(22.dp),
        color = Color(0xE81E2024),
        tonalElevation = 6.dp,
        shadowElevation = 8.dp
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (!isForward) {
                Icon(
                    imageVector = Icons.Default.FastRewind,
                    contentDescription = null,
                    tint = Color.White.copy(alpha = pulseAlpha),
                    modifier = Modifier.size(22.dp)
                )
            }
            Text(
                text = if (isForward) "+${skipSeconds}s" else "-${skipSeconds}s",
                color = Color.White,
                fontFamily = OutfitFontFamily,
                fontWeight = FontWeight.Bold,
                fontSize = 14.sp,
                letterSpacing = 0.2.sp
            )
            if (isForward) {
                Icon(
                    imageVector = Icons.Default.FastForward,
                    contentDescription = null,
                    tint = Color.White.copy(alpha = pulseAlpha),
                    modifier = Modifier.size(22.dp)
                )
            }
        }
    }
}

/**
 * Ultimate Studio Wave Progress Scrubber Bar for PlayerScreen & Fullscreen Video:
 * - Animated sinusoidal wave on the played segment when actively playing (and not paused),
 *   flattening smoothly into a straight line when paused or scrubbing.
 * - Straight unplayed & buffered track ahead of the circular thumb.
 * - Smoothly expands track height and thumb radius on touch/drag with floating time-preview pill.
 */
@Composable
fun SeitharolProProgressBar(
    progress: Float,
    bufferedFraction: Float = 0f,
    displayPositionMs: Long,
    totalDurationMs: Long,
    isDragging: Boolean,
    onValueChange: (Float) -> Unit,
    onValueChangeFinished: () -> Unit,
    modifier: Modifier = Modifier,
    isFullscreenDark: Boolean = false,
    isPlaying: Boolean = false
) {
    val activeColor = MaterialTheme.colorScheme.primary
    val inactiveColor = if (isFullscreenDark) {
        Color.White.copy(alpha = 0.24f)
    } else {
        MaterialTheme.colorScheme.surfaceVariant
    }
    val bufferedColor = if (isFullscreenDark) {
        Color.White.copy(alpha = 0.42f)
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.26f)
    }
    val timeTextColor = if (isFullscreenDark) {
        Color.White.copy(alpha = 0.88f)
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant
    }

    val safeProgress = progress.coerceIn(0f, 1f)
    val safeBuffered = if (bufferedFraction.isNaN() || bufferedFraction.isInfinite()) 0f else bufferedFraction.coerceIn(0f, 1f)
    val bufferedProgress = safeBuffered.coerceIn(safeProgress, 1f)

    val trackHeightDp by animateDpAsState(
        targetValue = if (isDragging) 6.dp else 4.2.dp,
        animationSpec = tween(150),
        label = "scrubber_track_height"
    )
    val thumbRadiusDp by animateDpAsState(
        targetValue = if (isDragging) 9.5.dp else 7.dp,
        animationSpec = tween(150),
        label = "scrubber_thumb_radius"
    )

    // Smoothly animate wave amplitude when actively playing vs paused/dragging
    val waveAmplitudeDp by animateDpAsState(
        targetValue = if (isPlaying && !isDragging) 4.2.dp else 0.dp,
        animationSpec = tween(durationMillis = 190, easing = FastOutSlowInEasing),
        label = "scrubber_wave_amplitude"
    )

    // Continuous travelling sine-wave phase while song is actively playing
    val infiniteTransition = rememberInfiniteTransition(label = "wave_scrubber_transition")
    val wavePhase by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = (2.0 * Math.PI).toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1050, easing = LinearEasing),
            repeatMode = androidx.compose.animation.core.RepeatMode.Restart
        ),
        label = "scrubber_wave_phase"
    )

    Column(modifier = modifier.fillMaxWidth()) {
        AnimatedVisibility(
            visible = isDragging,
            enter = fadeIn(tween(120)),
            exit = fadeOut(tween(120)),
            modifier = Modifier.align(Alignment.CenterHorizontally)
        ) {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = Color(0xEE1D1F21),
                modifier = Modifier
                    .padding(bottom = 4.dp)
                    .border(1.dp, activeColor.copy(alpha = 0.45f), RoundedCornerShape(14.dp))
            ) {
                Text(
                    text = "${formatMs(displayPositionMs)} / ${formatMs(totalDurationMs)}",
                    color = Color.White,
                    fontFamily = OutfitFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 11.sp,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp)
                )
            }
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(32.dp)
                .pointerInput(totalDurationMs) {
                    detectTapGestures { offset ->
                        val frac = (offset.x / size.width.toFloat().coerceAtLeast(1f)).coerceIn(0f, 1f)
                        onValueChange(frac)
                        onValueChangeFinished()
                    }
                }
                .pointerInput(totalDurationMs) {
                    detectHorizontalDragGestures(
                        onDragStart = { offset ->
                            val frac = (offset.x / size.width.toFloat().coerceAtLeast(1f)).coerceIn(0f, 1f)
                            onValueChange(frac)
                        },
                        onDragEnd = {
                            onValueChangeFinished()
                        },
                        onDragCancel = {
                            onValueChangeFinished()
                        },
                        onHorizontalDrag = { change, _ ->
                            change.consume()
                            val frac = (change.position.x / size.width.toFloat().coerceAtLeast(1f)).coerceIn(0f, 1f)
                            onValueChange(frac)
                        }
                    )
                },
            contentAlignment = Alignment.Center
        ) {
            Canvas(modifier = Modifier.fillMaxWidth().height(26.dp)) {
                val trackH = trackHeightDp.toPx()
                val cy = size.height / 2f
                val thumbR = thumbRadiusDp.toPx()
                val startX = trackH / 2f
                val endX = (size.width - trackH / 2f).coerceAtLeast(startX)
                val activeW = size.width * safeProgress
                val thumbX = activeW.coerceIn(thumbR, (size.width - thumbR).coerceAtLeast(thumbR))
                val bufferedX = (size.width * bufferedProgress).coerceIn(thumbX, endX)

                // 1. Straight unplayed background track to the right of the thumb
                if (endX > thumbX) {
                    drawLine(
                        color = inactiveColor,
                        start = Offset(thumbX, cy),
                        end = Offset(endX, cy),
                        strokeWidth = trackH,
                        cap = StrokeCap.Round
                    )
                }

                // 2. Straight buffered-ahead segment to the right of the thumb
                if (bufferedX > thumbX + 1f) {
                    drawLine(
                        color = bufferedColor,
                        start = Offset(thumbX, cy),
                        end = Offset(bufferedX, cy),
                        strokeWidth = trackH,
                        cap = StrokeCap.Round
                    )
                }

                // 3. Played track on the left of the thumb: sinusoidal wave when actively playing, flat line when paused
                val ampPx = waveAmplitudeDp.toPx()
                val wavelengthPx = 24.dp.toPx().coerceAtLeast(12f)
                if (thumbX > startX) {
                    if (ampPx > 0.25f && (thumbX - startX) > 4f) {
                        val wavePath = Path()
                        val stepPx = 1.5f
                        var x = startX
                        var isFirst = true
                        val twoPi = (2.0 * Math.PI).toFloat()
                        while (x <= thumbX) {
                            // Smoothly taper amplitude near start cap and into the circular thumb center
                            val distFromStart = (x - startX).coerceAtLeast(0f)
                            val distFromThumb = (thumbX - x).coerceAtLeast(0f)
                            val taperZone = 6.dp.toPx()
                            val startEdgeFactor = (distFromStart / taperZone).coerceIn(0.15f, 1f)
                            val thumbEdgeFactor = (distFromThumb / taperZone).coerceIn(0f, 1f)
                            val localAmp = ampPx * startEdgeFactor * thumbEdgeFactor
                            val angle = (x / wavelengthPx) * twoPi - wavePhase
                            val y = cy + localAmp * kotlin.math.sin(angle)
                            if (isFirst) {
                                wavePath.moveTo(x, y)
                                isFirst = false
                            } else {
                                wavePath.lineTo(x, y)
                            }
                            x += stepPx
                        }
                        wavePath.lineTo(thumbX, cy)
                        drawPath(
                            path = wavePath,
                            color = activeColor,
                            style = Stroke(
                                width = trackH,
                                cap = StrokeCap.Round,
                                join = StrokeJoin.Round
                            )
                        )
                    } else {
                        drawLine(
                            color = activeColor,
                            start = Offset(startX, cy),
                            end = Offset(thumbX, cy),
                            strokeWidth = trackH,
                            cap = StrokeCap.Round
                        )
                    }
                }

                // 4. Outer thumb halo when dragging
                if (isDragging) {
                    drawCircle(
                        color = activeColor.copy(alpha = 0.28f),
                        radius = thumbR * 1.75f,
                        center = Offset(thumbX, cy)
                    )
                }

                // 5. Solid circular scrubber thumb matching the wave stroke color
                drawCircle(
                    color = activeColor,
                    radius = thumbR,
                    center = Offset(thumbX, cy)
                )
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 2.dp),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = formatMs(displayPositionMs),
                color = timeTextColor,
                fontSize = 12.sp,
                fontFamily = OutfitFontFamily,
                fontWeight = FontWeight.Medium
            )
            Text(
                text = formatMs(totalDurationMs),
                color = timeTextColor,
                fontSize = 12.sp,
                fontFamily = OutfitFontFamily,
                fontWeight = FontWeight.Medium
            )
        }
    }
}

/**
 * Slide-up Modal Bottom Sheet displaying the full untruncated video title, creator/channel,
 * duration/format details, and video description when the user clicks on the video name.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VideoDetailsDescriptionSheet(
    track: com.example.data.model.Track,
    onVisitChannel: (() -> Unit)? = null,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val isMovieTrack = com.seitharol.data.resolver.VidLinkRawMovieStreamer.isMovieTrack(track)

    // For movie/series tracks: fetch TitlePreview (uses cached data) for the real synopsis.
    // For regular YouTube videos: fetch InnerTube video description.
    var moviePreview by remember(track.id) {
        mutableStateOf<com.seitharol.data.resolver.VidLinkRawMovieStreamer.TitlePreview?>(null)
    }
    var details by remember(track.id) { mutableStateOf<VideoDescriptionMetadata?>(null) }
    var isLoading by remember(track.id) { mutableStateOf(true) }

    LaunchedEffect(track.id) {
        isLoading = true
        if (isMovieTrack) {
            moviePreview = runCatching {
                com.seitharol.data.resolver.VidLinkRawMovieStreamer.fetchTitlePreview(track)
            }.getOrNull()
        } else if (!track.isLocalOnlyTrack) {
            details = InnerTubeStreamExtractor.fetchVideoDetailsDescription(
                videoId = track.id,
                fallbackTitle = track.title,
                fallbackArtist = track.artist
            )
        }
        isLoading = false
    }

    // Resolved description: movie synopsis first, then YT description, then nothing
    val resolvedTitle = moviePreview?.title?.takeIf { it.isNotBlank() }
        ?: details?.title?.takeIf { it.isNotBlank() }
        ?: track.title
    val resolvedSubtitle = if (isMovieTrack) {
        buildString {
            val p = moviePreview
            if (p != null) {
                val parts = listOfNotNull(
                    if (p.isSeries) "TV Series" else "Movie",
                    p.year.takeIf { it.isNotBlank() },
                    p.rating.takeIf { it.isNotBlank() }?.let { "IMDb $it" },
                    p.runtime.takeIf { it.isNotBlank() }
                )
                append(parts.joinToString(" • "))
            } else {
                append(track.artist)
            }
        }
    } else {
        details?.author?.takeIf { it.isNotBlank() } ?: track.artist
    }
    val resolvedDesc = if (isMovieTrack) {
        moviePreview?.description?.trim().orEmpty()
    } else {
        details?.description?.trim().orEmpty()
    }
    val sheetTitle = if (isMovieTrack) "Movie Details" else "Video Details"

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surface,
        contentColor = MaterialTheme.colorScheme.onSurface,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 560.dp)
                .padding(horizontal = 22.dp, vertical = 8.dp)
                .navigationBarsPadding()
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = sheetTitle,
                    fontFamily = SyneFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 18.sp,
                    color = MaterialTheme.colorScheme.onSurface
                )
                IconButton(onClick = onDismiss, modifier = Modifier.size(32.dp)) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = "Close",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            // Full title
            Text(
                text = resolvedTitle,
                fontFamily = SyneFontFamily,
                fontWeight = FontWeight.Bold,
                fontSize = 17.sp,
                lineHeight = 23.sp,
                color = MaterialTheme.colorScheme.onSurface
            )

            Spacer(modifier = Modifier.height(8.dp))

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = resolvedSubtitle,
                    fontFamily = OutfitFontFamily,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 13.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = if (!isMovieTrack && onVisitChannel != null && track.isNavigableArtist) {
                        Modifier.clickable { onVisitChannel() }
                    } else Modifier
                )

                if (!isMovieTrack) {
                    Text(
                        text = "• ${track.durationFormatted}",
                        fontFamily = OutfitFontFamily,
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f)
                    )
                }
            }

            // For movies: show genre chips; for YT: view count
            if (isMovieTrack && moviePreview != null) {
                val genres = moviePreview!!.genres
                if (genres.isNotEmpty()) {
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = genres.joinToString(" · "),
                        fontFamily = OutfitFontFamily,
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            } else {
                val viewCount = details?.viewCountText?.takeIf { it.isNotBlank() }
                if (viewCount != null) {
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "$viewCount views",
                        fontFamily = OutfitFontFamily,
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }

            Spacer(modifier = Modifier.height(14.dp))
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Spacer(modifier = Modifier.height(12.dp))

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false)
                    .verticalScroll(rememberScrollState())
            ) {
                when {
                    isLoading -> {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier.padding(vertical = 12.dp)
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.primary
                            )
                            Text(
                                text = if (isMovieTrack) "Loading synopsis..." else "Loading video description...",
                                fontFamily = OutfitFontFamily,
                                fontSize = 13.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    resolvedDesc.isNotBlank() -> {
                        Text(
                            text = resolvedDesc,
                            fontFamily = OutfitFontFamily,
                            fontSize = 13.sp,
                            lineHeight = 19.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    track.isLocalOnlyTrack -> {
                        Text(
                            text = "Playing directly from on-device local video storage (${track.album.ifBlank { "MP4 Video" }}).",
                            fontFamily = OutfitFontFamily,
                            fontSize = 13.sp,
                            lineHeight = 19.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    else -> {
                        Text(
                            text = if (isMovieTrack) "No synopsis available for this title." else "No additional description provided for this video.",
                            fontFamily = OutfitFontFamily,
                            fontSize = 13.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                Spacer(modifier = Modifier.height(20.dp))
            }
        }
    }
}

tailrec fun android.content.Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is android.content.ContextWrapper -> baseContext.findActivity()
    else -> null
}

@Composable
fun PlayerScreen(
    viewModel: CascadeViewModel,
    playerState: PlayerState,
    onDismiss: () -> Unit,
    onDragProgressChanged: (Float) -> Unit = {},
    onOpenEqualizer: () -> Unit = {},
    onOpenSleepTimer: () -> Unit = {},
    onShareTrack: (String) -> Unit = {},
    onAddToPlaylist: (com.example.data.model.Track) -> Unit = {},
    onNavigateToPlaylist: (String) -> Unit = {},
    modifier: Modifier = Modifier
) {
    val track = playerState.currentTrack ?: return
    val context = LocalContext.current
    val appLogoPainter = painterResource(id = R.drawable.ic_splash_logo)
    var isUserDraggingSlider by remember { mutableStateOf(false) }
    var userSeekingPosition by remember { mutableStateOf<Float?>(null) }
    var showLyrics by remember { mutableStateOf(false) }
    var showExpandedLyrics by remember { mutableStateOf(false) }
    var showQueue by remember { mutableStateOf(false) }
    var showRelated by remember { mutableStateOf(false) }
    var showAudioAdjustSheet by remember { mutableStateOf(false) }
    var showDownloadOptionsSheet by remember { mutableStateOf(false) }
    var showVideoDescriptionSheet by remember { mutableStateOf(false) }
    var showPlayerMoreSheet by remember { mutableStateOf(false) }
    var showMediaInfoEditor by remember { mutableStateOf(false) }
    val showFullscreenVideo by viewModel.isFullscreenVideo.collectAsState()
    val isMovieTrack = com.seitharol.data.resolver.VidLinkRawMovieStreamer.isMovieTrack(track)
    var isVideoZoomCrop by remember { mutableStateOf(false) }
    var playerSkipFeedbackIsForward by remember { mutableStateOf<Boolean?>(null) }
    var playerSkipAccumulatedSec by remember { mutableIntStateOf(10) }
    var playerSkipLastTapMs by remember { mutableLongStateOf(0L) }
    var isTitleExpanded by remember(track.id) { mutableStateOf(false) }
    var isTitleOverflowing by remember(track.id, track.title) { mutableStateOf(false) }

    LaunchedEffect(playerSkipFeedbackIsForward, playerSkipAccumulatedSec) {
        if (playerSkipFeedbackIsForward != null) {
            delay(750L)
            playerSkipFeedbackIsForward = null
            playerSkipAccumulatedSec = 10
        }
    }

    val isVideoTrack = playerState.isVideoMode ||
        track.isVideoTrack ||
        track.genre.equals("YouTube Video", ignoreCase = true) ||
        track.genre.equals("Local Video", ignoreCase = true) ||
        track.album.equals("YouTube Video", ignoreCase = true) ||
        track.album.equals("MP4 Video", ignoreCase = true)

    var hasClickedQueueButton by remember(track.id, playerState.isPartOfPlaylist) {
        mutableStateOf(playerState.isPartOfPlaylist && !playerState.isSingleTrackPlayback)
    }
    var isUpNextVisible by remember(track.id, playerState.isPartOfPlaylist) {
        mutableStateOf(playerState.isPartOfPlaylist && !playerState.isSingleTrackPlayback)
    }

    val inlineLyricListState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val sheetDragOffsetY = remember(track.id) { Animatable(0f) }
    var lastVerticalDragDelta by remember(track.id) { mutableFloatStateOf(0f) }

    // Pre-warm Related data in background without affecting Up Next queue
    LaunchedEffect(track.id, isVideoTrack) {
        viewModel.loadRelatedForTrack(track)
        if (isVideoTrack) {
            showLyrics = false
            showExpandedLyrics = false
        } else if (playerState.lyricLines.isEmpty()) {
            viewModel.ensureLyricsLoaded(forceRetry = false)
        }
    }

    LaunchedEffect(showLyrics, showExpandedLyrics, isVideoTrack) {
        if (!isVideoTrack && (showLyrics || showExpandedLyrics) && playerState.lyricLines.isEmpty()) {
            viewModel.ensureLyricsLoaded(forceRetry = true)
        }
    }

    var lastUserInlineTouchMs by remember { mutableLongStateOf(0L) }

    LaunchedEffect(showLyrics) {
        if (showLyrics && playerState.activeLyricIndex in 0 until playerState.lyricLines.size) {
            runCatching {
                inlineLyricListState.scrollToItem(index = playerState.activeLyricIndex, scrollOffset = 0)
            }
        }
    }

    LaunchedEffect(playerState.activeLyricIndex, showLyrics, playerState.lyricLines.size) {
        runCatching {
            if (!showLyrics || playerState.activeLyricIndex !in 0 until playerState.lyricLines.size) return@LaunchedEffect
            if (inlineLyricListState.isScrollInProgress) {
                lastUserInlineTouchMs = System.currentTimeMillis()
                return@LaunchedEffect
            }
            val now = System.currentTimeMillis()
            if (now - lastUserInlineTouchMs < 2200L) {
                delay((2200L - (now - lastUserInlineTouchMs)).coerceAtLeast(100L))
            }
            val activeIdx = playerState.activeLyricIndex
            val layoutInfo = inlineLyricListState.layoutInfo
            var visibleItem = layoutInfo.visibleItemsInfo.firstOrNull { it.index == activeIdx }
            if (visibleItem == null) {
                inlineLyricListState.scrollToItem(index = (activeIdx - 1).coerceAtLeast(0), scrollOffset = 0)
                visibleItem = inlineLyricListState.layoutInfo.visibleItemsInfo.firstOrNull { it.index == activeIdx }
            }
            if (visibleItem != null) {
                val info = inlineLyricListState.layoutInfo
                val itemCenter = visibleItem.offset + (visibleItem.size / 2f)
                val viewportCenter = (info.viewportStartOffset + info.viewportEndOffset) / 2f
                val delta = itemCenter - viewportCenter
                if (kotlin.math.abs(delta) > 1.5f) {
                    inlineLyricListState.animateScrollBy(
                        value = delta,
                        animationSpec = tween(durationMillis = 400, easing = FastOutSlowInEasing)
                    )
                }
            } else {
                inlineLyricListState.animateScrollToItem(index = activeIdx, scrollOffset = 0)
            }
        }
    }

    val displayPosition = (if (isUserDraggingSlider) userSeekingPosition?.toLong() else null)
        ?: playerState.currentPositionMs.coerceAtLeast(0L)
    val totalDuration = (if (playerState.durationMs > 0L) playerState.durationMs else (track.durationMs.takeIf { it > 0 } ?: 210000L)).coerceAtLeast(1000L)
    val rawSliderProgress = displayPosition.toFloat() / totalDuration.toFloat()
    val sliderProgress = if (rawSliderProgress.isNaN() || rawSliderProgress.isInfinite()) 0f else rawSliderProgress.coerceIn(0f, 1f)

    val likedTrackIds by viewModel.likedTrackIds.collectAsState()
    val isOfflineMode by viewModel.isOfflineMode.collectAsState()
    val isLiked = track.id in likedTrackIds || track.isLiked
    val downloads by viewModel.activeDownloads.collectAsState()
    val trackDownload = downloads.firstOrNull {
        it.trackId == track.id || (it.title.equals(track.title, ignoreCase = true) && it.artist.equals(track.artist, ignoreCase = true))
    }
    val isDownloaded = track.isDownloaded || trackDownload?.state == com.example.data.model.DownloadState.COMPLETED
    val isDownloading = trackDownload?.state == com.example.data.model.DownloadState.DOWNLOADING || trackDownload?.state == com.example.data.model.DownloadState.FINALIZING
    val rawDownloadProgress = trackDownload?.progress ?: 0f
    val downloadProgress = if (rawDownloadProgress.isNaN() || rawDownloadProgress.isInfinite()) 0f else rawDownloadProgress.coerceIn(0f, 1f)

    val dismissPlayerSmoothly: () -> Unit = {
        onDismiss()
        scope.launch {
            sheetDragOffsetY.snapTo(0f)
            onDragProgressChanged(0f)
        }
    }

    LaunchedEffect(sheetDragOffsetY.value) {
        onDragProgressChanged((sheetDragOffsetY.value / 850f).coerceIn(0f, 1f))
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .pointerInput(track.id, showLyrics, isUserDraggingSlider) {
                if (!showLyrics && !isUserDraggingSlider) {
                    detectVerticalDragGestures(
                        onDragStart = {
                            lastVerticalDragDelta = 0f
                        },
                        onDragEnd = {
                            val currentOffset = sheetDragOffsetY.value
                            val shouldDismiss = currentOffset > 150f || (currentOffset > 45f && lastVerticalDragDelta > 12f)
                            if (shouldDismiss) {
                                dismissPlayerSmoothly()
                            } else {
                                scope.launch {
                                    sheetDragOffsetY.animateTo(
                                        targetValue = 0f,
                                        animationSpec = spring(
                                            dampingRatio = Spring.DampingRatioNoBouncy,
                                            stiffness = Spring.StiffnessMediumLow
                                        )
                                    )
                                }
                            }
                        },
                        onDragCancel = {
                            scope.launch {
                                sheetDragOffsetY.animateTo(
                                    targetValue = 0f,
                                    animationSpec = spring(
                                        dampingRatio = Spring.DampingRatioNoBouncy,
                                        stiffness = Spring.StiffnessMediumLow
                                    )
                                )
                            }
                        },
                        onVerticalDrag = { change: PointerInputChange, dragAmount: Float ->
                            val nextVal = (sheetDragOffsetY.value + dragAmount).coerceIn(0f, 2000f)
                            if (nextVal > 0f || dragAmount > 0f) {
                                change.consume()
                                lastVerticalDragDelta = dragAmount
                                scope.launch {
                                    sheetDragOffsetY.snapTo(nextVal)
                                }
                            }
                        }
                    )
                }
            }
            .statusBarsPadding()
            .navigationBarsPadding()
            .testTag("full_player_screen")
    ) {
        Spacer(modifier = Modifier.height(6.dp))

        // ────────────────────────────────────────────────────────────
        // Top Header with Collapse, Centered Status/Album Header, and Connected Like + 3-Dot Split Pill
        // ────────────────────────────────────────────────────────────
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 6.dp)
                .pointerInput(track.id) {
                    detectVerticalDragGestures(
                        onDragStart = { lastVerticalDragDelta = 0f },
                        onDragEnd = {
                            val currentOffset = sheetDragOffsetY.value
                            if (currentOffset > 130f || (currentOffset > 40f && lastVerticalDragDelta > 10f)) {
                                dismissPlayerSmoothly()
                            } else {
                                scope.launch {
                                    sheetDragOffsetY.animateTo(
                                        targetValue = 0f,
                                        animationSpec = spring(
                                            dampingRatio = Spring.DampingRatioNoBouncy,
                                            stiffness = Spring.StiffnessMediumLow
                                        )
                                    )
                                }
                            }
                        },
                        onDragCancel = {
                            scope.launch {
                                sheetDragOffsetY.animateTo(0f, spring(stiffness = Spring.StiffnessMediumLow))
                            }
                        },
                        onVerticalDrag = { change: PointerInputChange, dragAmount: Float ->
                            change.consume()
                            lastVerticalDragDelta = dragAmount
                            scope.launch {
                                sheetDragOffsetY.snapTo((sheetDragOffsetY.value + dragAmount).coerceIn(0f, 2000f))
                            }
                        }
                    )
                },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                IconButton(
                    onClick = { dismissPlayerSmoothly() },
                    modifier = Modifier
                        .size(42.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant)
                        .testTag("player_collapse_btn")
                ) {
                    SvgChevronIcon(isExpanded = true, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }

                IconButton(
                    onClick = {
                        viewModel.stopPlayback()
                        dismissPlayerSmoothly()
                    },
                    modifier = Modifier
                        .size(42.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant)
                        .testTag("player_close_media_btn")
                ) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = "Close media",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.weight(1f))

            // Top-Right Action Cluster: Like + 3-Dot More + Share (enabled for offline & online)
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(0.dp)
            ) {
                Surface(
                    onClick = { viewModel.toggleLike(track) },
                    shape = RoundedCornerShape(topStart = 14.dp, bottomStart = 14.dp, topEnd = 0.dp, bottomEnd = 0.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    modifier = Modifier
                        .size(40.dp)
                        .testTag("player_like_btn")
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = if (isLiked) Icons.Default.Favorite else Icons.Outlined.FavoriteBorder,
                            contentDescription = "Like",
                            tint = if (isLiked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(19.dp)
                        )
                    }
                }

                Box(
                    modifier = Modifier
                        .width(1.dp)
                        .height(22.dp)
                        .background(MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
                )

                Surface(
                    onClick = { showPlayerMoreSheet = true },
                    shape = RoundedCornerShape(0.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    modifier = Modifier
                        .size(40.dp)
                        .testTag("player_more_btn")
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

                Box(
                    modifier = Modifier
                        .width(1.dp)
                        .height(22.dp)
                        .background(MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
                )

                Surface(
                    onClick = { onShareTrack(track.title) },
                    shape = RoundedCornerShape(topStart = 0.dp, bottomStart = 0.dp, topEnd = 14.dp, bottomEnd = 14.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    modifier = Modifier
                        .size(40.dp)
                        .testTag("player_top_share_btn")
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Outlined.Share,
                            contentDescription = "Share",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }
        }

        // ────────────────────────────────────────────────────────────
        // Minimal borderless/backgroundless status text centered directly above the thumbnail/frame.
        // Fixed 18.dp slot with alpha transition so pausing NEVER shifts or shrinks the video/artwork frame!
        // ────────────────────────────────────────────────────────────
        val showPausedStatusWord = !showLyrics && !playerState.isPlaying && !playerState.isBuffering
        val minimalStatusWord = when {
            isOfflineMode -> "Offline"
            track.isLocalOnlyTrack -> "Local"
            isDownloaded -> "Downloaded"
            playerState.isStreamCachedOnDisk -> "Cached"
            else -> "Online"
        }
        val pausedWordAlpha by animateFloatAsState(
            targetValue = if (showPausedStatusWord) 1f else 0f,
            animationSpec = tween(durationMillis = 160),
            label = "paused_status_alpha"
        )
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .fillMaxWidth()
                .height(18.dp)
                .graphicsLayer { alpha = pausedWordAlpha }
        ) {
            if (!showLyrics) {
                Text(
                    text = minimalStatusWord,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 11.5.sp,
                    fontFamily = OutfitFontFamily,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1
                )
            }
        }

        // ────────────────────────────────────────────────────────────
        // Middle Area & Controls (Adaptive 2-Pane on Expanded Landscape Tablets)
        // ────────────────────────────────────────────────────────────
        val lyricsContentPane: @Composable (Modifier) -> Unit = { paneModifier ->
            Column(modifier = paneModifier) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        modifier = Modifier
                            .clip(RoundedCornerShape(16.dp))
                            .clickable { showLyrics = false }
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Image,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(15.dp)
                            )
                            Text(
                                text = if (isVideoTrack) "Video" else "Artwork",
                                fontFamily = SyneFontFamily,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 12.5.sp,
                                maxLines = 1,
                                softWrap = false,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant,
                            modifier = Modifier
                                .clip(RoundedCornerShape(16.dp))
                                .clickable { showMediaInfoEditor = true }
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Edit,
                                    contentDescription = "Edit Lyrics",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(14.dp)
                                )
                                Text(
                                    text = "Edit",
                                    fontFamily = SyneFontFamily,
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 12.5.sp,
                                    maxLines = 1,
                                    softWrap = false,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }

                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant,
                            modifier = Modifier
                                .clip(RoundedCornerShape(16.dp))
                                .clickable { showExpandedLyrics = true }
                                .testTag("maximize_lyrics_btn")
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp),
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                            ) {
                                FullscreenExpandSvgIcon(
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(14.dp)
                                )
                                Text(
                                    text = "Expand",
                                    fontFamily = SyneFontFamily,
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 12.5.sp,
                                    maxLines = 1,
                                    softWrap = false,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }

                // Compact Lyrics Syncer controls (-0.5s / offset reset / +0.5s)
                if (playerState.lyricLines.isNotEmpty()) {
                    LyricsSyncControlBar(
                        lyricOffsetMs = playerState.lyricOffsetMs,
                        onAdjustOffset = { delta -> viewModel.adjustLyricOffset(delta) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 8.dp)
                    )
                }

                if (playerState.lyricLines.isEmpty()) {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        if (playerState.isLyricsLoading) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(26.dp),
                                    strokeWidth = 2.5.dp,
                                    color = MaterialTheme.colorScheme.primary
                                )
                                Text(
                                    text = "Loading lyrics...",
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    fontFamily = OutfitFontFamily,
                                    fontSize = 14.sp
                                )
                            }
                        } else {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Text(
                                    text = "No lyrics available for this track",
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    fontFamily = OutfitFontFamily,
                                    fontSize = 15.sp
                                )
                                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    Surface(
                                        shape = RoundedCornerShape(14.dp),
                                        color = MaterialTheme.colorScheme.surfaceVariant,
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(14.dp))
                                            .clickable { viewModel.ensureLyricsLoaded(forceRetry = true) }
                                    ) {
                                        Text(
                                            text = "Retry",
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            fontFamily = OutfitFontFamily,
                                            fontWeight = FontWeight.SemiBold,
                                            fontSize = 13.sp,
                                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp)
                                        )
                                    }
                                    Surface(
                                        shape = RoundedCornerShape(14.dp),
                                        color = MaterialTheme.colorScheme.primaryContainer,
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(14.dp))
                                            .clickable { showMediaInfoEditor = true }
                                    ) {
                                        Text(
                                            text = "Add / Edit Lyrics",
                                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                                            fontFamily = OutfitFontFamily,
                                            fontWeight = FontWeight.SemiBold,
                                            fontSize = 13.sp,
                                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                } else {
                    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
                        val verticalPad = (maxHeight / 2 - 24.dp).coerceAtLeast(80.dp)
                        SmoothSyncedLyricsList(
                            lyricLines = playerState.lyricLines,
                            activeLyricIndex = playerState.activeLyricIndex,
                            listState = inlineLyricListState,
                            verticalPad = verticalPad,
                            isExpanded = false,
                            onUserTouch = { lastUserInlineTouchMs = System.currentTimeMillis() },
                            onSeekTo = { ts -> viewModel.seekTo(ts) }
                        )

                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(44.dp)
                                .align(Alignment.TopCenter)
                                .background(
                                    Brush.verticalGradient(
                                        listOf(
                                            MaterialTheme.colorScheme.background,
                                            MaterialTheme.colorScheme.background.copy(alpha = 0.8f),
                                            MaterialTheme.colorScheme.background.copy(alpha = 0.25f),
                                            Color.Transparent
                                        )
                                    )
                                )
                        )

                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(56.dp)
                                .align(Alignment.BottomCenter)
                                .background(
                                    Brush.verticalGradient(
                                        listOf(
                                            Color.Transparent,
                                            MaterialTheme.colorScheme.background.copy(alpha = 0.25f),
                                            MaterialTheme.colorScheme.background.copy(alpha = 0.8f),
                                            MaterialTheme.colorScheme.background
                                        )
                                    )
                                )
                        )
                    }
                }
            }
        }

        val stageMediaPane: @Composable (Modifier) -> Unit = { paneModifier ->
            if (isVideoTrack && !showFullscreenVideo) {
                Box(
                    modifier = paneModifier,
                    contentAlignment = Alignment.Center
                ) {
                    SeitharolRawVideoSurface(
                        viewModel = viewModel,
                        playerState = playerState,
                        isZoomCrop = isVideoZoomCrop,
                        onToggleZoomCrop = { isVideoZoomCrop = !isVideoZoomCrop },
                        onMinimizePlayer = onDismiss,
                        onEnterFullscreen = { viewModel.setFullscreenVideo(true) },
                        onEnterPiP = {
                            (context.findActivity() as? MainActivity)?.enterPiPMode()
                        }
                    )
                }
            } else {
                BoxWithConstraints(
                    modifier = paneModifier.padding(horizontal = 20.dp, vertical = 10.dp),
                    contentAlignment = Alignment.Center
                ) {
                var artworkAspectRatio by remember(track.id, track.artUrl) { mutableStateOf<Float?>(null) }
                val scale by animateFloatAsState(
                    targetValue = if (playerState.isPlaying) 1f else 0.94f,
                    animationSpec = tween(durationMillis = 240, easing = FastOutSlowInEasing),
                    label = "artwork_scale"
                )

                val artworkElevation by animateDpAsState(
                    targetValue = if (playerState.isPlaying) 18.dp else 8.dp,
                    animationSpec = tween(durationMillis = 240, easing = FastOutSlowInEasing),
                    label = "artwork_elevation"
                )
                val artworkCorner by animateDpAsState(
                    targetValue = if (playerState.isPlaying) 20.dp else 22.dp,
                    animationSpec = tween(durationMillis = 240, easing = FastOutSlowInEasing),
                    label = "artwork_corner"
                )
                // Audio cover artwork always locks cleanly to 1:1 square (crop removes 4:3/16:9 YouTube letterbox bars)
                val resolvedRatio = 1f
                val containerRatio = if (maxHeight > 0.dp) maxWidth / maxHeight else 1f
                val matchHeightFirst = containerRatio > resolvedRatio

                val aspectModifier = if (matchHeightFirst) {
                    Modifier
                        .fillMaxHeight()
                        .aspectRatio(resolvedRatio, matchHeightConstraintsFirst = true)
                } else {
                    Modifier
                        .fillMaxWidth()
                        .aspectRatio(resolvedRatio, matchHeightConstraintsFirst = false)
                }

                Surface(
                    modifier = aspectModifier
                        .graphicsLayer {
                            scaleX = scale
                            scaleY = scale
                        }
                        .shadow(
                            elevation = artworkElevation,
                            shape = RoundedCornerShape(artworkCorner),
                            ambientColor = Color(0x55000000),
                            spotColor = Color(0x88000000)
                        )
                        .clip(RoundedCornerShape(artworkCorner))
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null
                        ) {
                            viewModel.togglePlayPause()
                        }
                        .testTag("player_artwork_thumbnail"),
                    shape = RoundedCornerShape(artworkCorner),
                    color = MaterialTheme.colorScheme.surfaceVariant
                ) {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        val upgradedArt = InnerTubeResolver.upgradeThumbnailUrl(track.artUrl)
                        if (upgradedArt.isBlank()) {
                            Image(
                                painter = appLogoPainter,
                                contentDescription = track.title,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize()
                            )
                        } else {
                            AsyncImage(
                                model = upgradedArt,
                                contentDescription = track.title,
                                placeholder = appLogoPainter,
                                error = appLogoPainter,
                                fallback = appLogoPainter,
                                contentScale = ContentScale.Crop,
                                onSuccess = { state ->
                                    val d = state.result.drawable
                                    if (d.intrinsicWidth > 0 && d.intrinsicHeight > 0) {
                                        artworkAspectRatio = d.intrinsicWidth.toFloat() / d.intrinsicHeight.toFloat()
                                    }
                                },
                                modifier = Modifier.fillMaxSize()
                            )
                        }
                    }
                }

                androidx.compose.animation.AnimatedVisibility(
                    visible = playerSkipFeedbackIsForward != null,
                    enter = fadeIn(tween(120)),
                    exit = fadeOut(tween(150))
                ) {
                    playerSkipFeedbackIsForward?.let { isFwd ->
                        SeitharolSkip10sBadgeOverlay(isForward = isFwd, skipSeconds = playerSkipAccumulatedSec)
                    }
                }
            }
            }
        }

        val trackDetailsAndControlsPane: @Composable (Modifier) -> Unit = { paneModifier ->
            Column(modifier = paneModifier) {
                // ────────────────────────────────────────────────────────────
                // Track Title & Artist Details (Auto-scrolling Marquee + Tap to Expand Full Name)
                // ────────────────────────────────────────────────────────────
                @OptIn(ExperimentalFoundationApi::class)
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 24.dp, vertical = 8.dp)
                ) {
            val canExpandTitle = isVideoTrack || isTitleOverflowing || isTitleExpanded
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .then(
                        if (canExpandTitle) {
                            Modifier.clickable {
                                if (isVideoTrack) {
                                    showVideoDescriptionSheet = true
                                } else {
                                    isTitleExpanded = !isTitleExpanded
                                }
                            }
                        } else Modifier
                    )
            ) {
                Text(
                    text = track.title,
                    color = MaterialTheme.colorScheme.onBackground,
                    fontFamily = SyneFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = if (isTitleExpanded) 19.sp else 21.sp,
                    lineHeight = 25.sp,
                    maxLines = if (isTitleExpanded) 3 else 1,
                    overflow = TextOverflow.Ellipsis,
                    onTextLayout = { layoutResult ->
                        if (!isTitleExpanded) {
                            isTitleOverflowing = layoutResult.hasVisualOverflow
                        }
                    },
                    modifier = Modifier
                        .weight(1f)
                        .testTag("player_song_title")
                )
                if (canExpandTitle) {
                    Spacer(modifier = Modifier.width(4.dp))
                    Icon(
                        imageVector = if (isVideoTrack) Icons.Default.KeyboardArrowUp
                        else if (isTitleExpanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                        contentDescription = "View full title",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
            Spacer(modifier = Modifier.height(6.dp))
            @OptIn(ExperimentalMaterial3Api::class)
            CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides 0.dp) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    val canNavigateArtist = track.isNavigableArtist
                    Text(
                        text = track.artist,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontFamily = OutfitFontFamily,
                        fontSize = 14.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .then(
                                if (canNavigateArtist) {
                                    Modifier.clickable(
                                        interactionSource = remember { MutableInteractionSource() },
                                        indication = null
                                    ) {
                                        onDismiss()
                                        viewModel.navigateToArtist(track.artist, isChannel = isVideoTrack)
                                    }
                                } else {
                                    Modifier
                                }
                            )
                            .padding(vertical = 2.dp, horizontal = 2.dp)
                            .testTag("player_artist_name")
                    )
                    if (!isVideoTrack && track.album.isNotBlank() && track.album != track.title && track.album != "Single" && !track.album.equals("YouTube Video", ignoreCase = true)) {
                        Text(
                            text = "• ${track.album}",
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                            fontFamily = OutfitFontFamily,
                            fontSize = 14.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }

        // ────────────────────────────────────────────────────────────
        // Secondary Actions Row (EQ, Timer, Download / Cancel, Share, Add to Playlist, Lyrics, Queue)
        // ────────────────────────────────────────────────────────────

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = { showAudioAdjustSheet = true }) {
                Icon(Icons.Default.Tune, contentDescription = "Equalizer", tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            IconButton(onClick = onOpenSleepTimer) {
                Icon(Icons.Outlined.Timer, contentDescription = "Sleep Timer", tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }

            IconButton(
                onClick = {
                    if (isDownloading) {
                        viewModel.cancelDownload(trackDownload?.trackId ?: track.id)
                    } else if (!isDownloaded && !track.isLocalOnlyTrack) {
                        showDownloadOptionsSheet = true
                    }
                },
                modifier = Modifier.size(40.dp)
            ) {
                when {
                    isDownloaded -> {
                        Icon(
                            imageVector = Icons.Default.CheckCircle,
                            contentDescription = "Downloaded",
                            tint = Color(0xFF00C853),
                            modifier = Modifier.size(22.dp)
                        )
                    }
                    isDownloading -> {
                        Box(contentAlignment = Alignment.Center) {
                            CircularProgressIndicator(
                                progress = { downloadProgress },
                                modifier = Modifier.size(24.dp),
                                strokeWidth = 2.5.dp,
                                color = MaterialTheme.colorScheme.primary,
                                trackColor = MaterialTheme.colorScheme.surfaceVariant
                            )
                            Icon(
                                imageVector = Icons.Default.Close,
                                contentDescription = "Cancel download",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(12.dp)
                            )
                        }
                    }
                    else -> {
                        Icon(
                            imageVector = Icons.Default.Download,
                            contentDescription = "Download track",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                }
            }

            if (!isMovieTrack) {
                val isRelatedAvailable = !isOfflineMode && !track.isLocalOnlyTrack
                IconButton(
                    onClick = {
                        if (isRelatedAvailable) {
                            showRelated = true
                        }
                    },
                    enabled = isRelatedAvailable,
                    modifier = Modifier.testTag("player_related_btn")
                ) {
                    Icon(
                        imageVector = Icons.Default.Explore,
                        contentDescription = "Related",
                        tint = when {
                            !isRelatedAvailable -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.32f)
                            showRelated -> MaterialTheme.colorScheme.primary
                            else -> MaterialTheme.colorScheme.onSurfaceVariant
                        }
                    )
                }
            }
            IconButton(onClick = { onAddToPlaylist(track) }) {
                Icon(
                    imageVector = Icons.Default.PlaylistAdd,
                    contentDescription = "Add to Playlist",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (!isVideoTrack) {
                IconButton(
                    onClick = { showLyrics = !showLyrics },
                    modifier = Modifier.testTag("player_inline_lyrics_btn")
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Subtitles,
                        contentDescription = "Lyrics",
                        tint = if (showLyrics || showExpandedLyrics) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            IconButton(
                onClick = {
                    hasClickedQueueButton = true
                    isUpNextVisible = true
                    showQueue = true
                },
                modifier = Modifier.testTag("player_queue_button")
            ) {
                Icon(
                    imageVector = Icons.Default.QueueMusic,
                    contentDescription = "Playback Queue (Up Next)",
                    tint = if (showQueue) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        // ────────────────────────────────────────────────────────────
        // Ultimate Pro Scrubber Progress Bar
        // ────────────────────────────────────────────────────────────
        SeitharolProProgressBar(
            progress = sliderProgress,
            bufferedFraction = playerState.bufferedFraction,
            displayPositionMs = displayPosition,
            totalDurationMs = totalDuration,
            isDragging = isUserDraggingSlider,
            isPlaying = playerState.isPlaying && !playerState.isBuffering,
            onValueChange = { frac ->
                isUserDraggingSlider = true
                userSeekingPosition = frac * totalDuration
            },
            onValueChangeFinished = {
                userSeekingPosition?.let { pos ->
                    viewModel.seekTo(pos.toLong())
                }
                userSeekingPosition = null
                isUserDraggingSlider = false
            },
            modifier = Modifier
                .padding(horizontal = 22.dp)
                .testTag("player_scrubber")
        )

        // ────────────────────────────────────────────────────────────
        // Playback Controls Row: Shuffle, Prev, -10s, Big Play (White Synced Loader), +10s, Next, Repeat
        // ────────────────────────────────────────────────────────────
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceEvenly
        ) {
            IconButton(
                onClick = { viewModel.toggleShuffle() },
                modifier = Modifier.size(38.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.Shuffle,
                    contentDescription = "Shuffle",
                    tint = if (playerState.isShuffle) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
                    modifier = Modifier.size(20.dp)
                )
            }

            IconButton(
                onClick = { viewModel.previous() },
                modifier = Modifier.size(42.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.SkipPrevious,
                    contentDescription = "Previous",
                    tint = MaterialTheme.colorScheme.onBackground,
                    modifier = Modifier.size(28.dp)
                )
            }

            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surfaceVariant,
                modifier = Modifier
                    .size(42.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .clickable {
                        val now = System.currentTimeMillis()
                        if (playerSkipFeedbackIsForward == false && (now - playerSkipLastTapMs) < 900L) {
                            playerSkipAccumulatedSec += 10
                        } else {
                            playerSkipAccumulatedSec = 10
                        }
                        playerSkipLastTapMs = now
                        playerSkipFeedbackIsForward = false
                        val target = (displayPosition - 10_000L).coerceAtLeast(0L)
                        viewModel.seekTo(target)
                    }
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Default.Replay10,
                        contentDescription = "Skip back 10 seconds",
                        tint = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.size(22.dp)
                    )
                }
            }

            Surface(
                modifier = Modifier
                    .size(64.dp)
                    .clip(RoundedCornerShape(18.dp))
                    .clickable { viewModel.togglePlayPause() }
                    .testTag("player_main_play_btn"),
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.primary,
                shadowElevation = 8.dp
            ) {
                Box(contentAlignment = Alignment.Center) {
                    if (playerState.isBuffering) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(44.dp),
                            color = Color.White.copy(alpha = if (playerState.isPausedWhileLoading) 0.55f else 0.92f),
                            strokeWidth = 2.6.dp
                        )
                    }
                    Icon(
                        imageVector = when {
                            playerState.isPlaying || (playerState.isBuffering && !playerState.isPausedWhileLoading) -> Icons.Default.Pause
                            playerState.isEnded -> Icons.Default.Replay
                            else -> Icons.Default.PlayArrow
                        },
                        contentDescription = when {
                            playerState.isEnded -> "Replay"
                            playerState.isBuffering && !playerState.isPausedWhileLoading -> "Pause while loading"
                            playerState.isPausedWhileLoading -> "Resume playback"
                            else -> "Play/Pause"
                        },
                        tint = Color.White,
                        modifier = Modifier.size(32.dp)
                    )
                }
            }

            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surfaceVariant,
                modifier = Modifier
                    .size(42.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .clickable {
                        val now = System.currentTimeMillis()
                        if (playerSkipFeedbackIsForward == true && (now - playerSkipLastTapMs) < 900L) {
                            playerSkipAccumulatedSec += 10
                        } else {
                            playerSkipAccumulatedSec = 10
                        }
                        playerSkipLastTapMs = now
                        playerSkipFeedbackIsForward = true
                        val target = (displayPosition + 10_000L).coerceAtMost(totalDuration)
                        viewModel.seekTo(target)
                    }
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Default.Forward10,
                        contentDescription = "Skip forward 10 seconds",
                        tint = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.size(22.dp)
                    )
                }
            }

            IconButton(
                onClick = { viewModel.next() },
                modifier = Modifier.size(42.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.SkipNext,
                    contentDescription = "Next",
                    tint = MaterialTheme.colorScheme.onBackground,
                    modifier = Modifier.size(28.dp)
                )
            }

            IconButton(
                onClick = { viewModel.cycleRepeatMode() },
                modifier = Modifier.size(38.dp)
            ) {
                val icon = when (playerState.repeatMode) {
                    RepeatMode.ONE -> Icons.Default.RepeatOne
                    else -> Icons.Default.Repeat
                }
                Icon(
                    imageVector = icon,
                    contentDescription = "Repeat",
                    tint = if (playerState.repeatMode != RepeatMode.OFF) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
                    modifier = Modifier.size(20.dp)
                )
            }
        }

        Spacer(modifier = Modifier.height(8.dp))
            }
        }

        val isTabletDevice = com.seitharol.ui.components.isTabletWindow()
        val isWideLandscapePlayer = com.seitharol.ui.components.isExpandedLandscapeTablet()
        if (isWideLandscapePlayer) {
            Row(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(horizontal = 28.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(28.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (showLyrics && !isVideoTrack) {
                    lyricsContentPane(
                        Modifier
                            .weight(1.05f)
                            .fillMaxHeight()
                    )
                } else {
                    stageMediaPane(
                        Modifier
                            .weight(1.05f)
                            .fillMaxHeight()
                    )
                }
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight(),
                    contentAlignment = Alignment.Center
                ) {
                    trackDetailsAndControlsPane(
                        Modifier
                            .widthIn(max = 540.dp)
                            .fillMaxWidth()
                    )
                }
            }
        } else {
            if (showLyrics && !isVideoTrack) {
                lyricsContentPane(
                    Modifier
                        .weight(1f)
                        .align(Alignment.CenterHorizontally)
                        .then(
                            if (isTabletDevice) Modifier.widthIn(max = 680.dp).fillMaxWidth()
                            else Modifier.fillMaxWidth()
                        )
                        .padding(horizontal = 24.dp)
                )
            } else {
                stageMediaPane(
                    Modifier
                        .weight(1f)
                        .align(Alignment.CenterHorizontally)
                        .then(
                            if (isTabletDevice) Modifier.widthIn(max = 680.dp).fillMaxWidth()
                            else Modifier.fillMaxWidth()
                        )
                )
            }
            trackDetailsAndControlsPane(
                Modifier
                    .align(Alignment.CenterHorizontally)
                    .then(
                        if (isTabletDevice) Modifier.widthIn(max = 600.dp).fillMaxWidth()
                        else Modifier.fillMaxWidth()
                    )
            )
        }
    }

    if (showQueue) {
        PlaybackQueueModal(
            viewModel = viewModel,
            playerState = playerState,
            onDismiss = { showQueue = false }
        )
    }

    if (showRelated) {
        PlayerRelatedModalSheet(
            viewModel = viewModel,
            currentTrack = track,
            playerState = playerState,
            onAddToPlaylist = onAddToPlaylist,
            onNavigateToPlaylist = { browseId ->
                showRelated = false
                onDismiss()
                onNavigateToPlaylist(browseId)
            },
            onNavigateToArtist = { artistName, isChannel ->
                showRelated = false
                onDismiss()
                viewModel.navigateToArtist(artistName, isChannel = isChannel)
            },
            onDismiss = { showRelated = false }
        )
    }

    if (showAudioAdjustSheet) {
        val settingsManager = remember(context) { AppSettingsManager.getInstance(context) }
        PlayerAudioAdjustmentSheet(
            settingsManager = settingsManager,
            currentTrackQuality = viewModel.getTemporaryTrackQuality(),
            onSetTrackQuality = { quality ->
                viewModel.setTemporaryTrackQuality(quality)
            },
            playbackSpeed = playerState.playbackSpeed,
            onSelectSpeed = { spd -> viewModel.setPlaybackSpeed(spd) },
            loudnessGainDb = playerState.loudnessGainDb,
            isMuted = playerState.isMuted,
            onToggleMute = { viewModel.toggleMute() },
            onSelectLoudnessGain = { gainDb -> viewModel.setLoudnessGain(gainDb) },
            onDismiss = { showAudioAdjustSheet = false }
        )
    }

    if (showDownloadOptionsSheet) {
        com.example.ui.components.TrackDownloadFormatQualitySheet(
            track = track,
            onDismiss = { showDownloadOptionsSheet = false },
            onConfirmDownload = { chosenTier ->
                viewModel.startDownload(track, chosenTier)
                showDownloadOptionsSheet = false
            }
        )
    }

    if (showVideoDescriptionSheet) {
        VideoDetailsDescriptionSheet(
            track = track,
            onVisitChannel = if (track.isNavigableArtist && !track.isLocalOnlyTrack) {
                {
                    showVideoDescriptionSheet = false
                    viewModel.setFullscreenVideo(false)
                    onDismiss()
                    viewModel.navigateToArtist(track.artist, isChannel = true)
                }
            } else null,
            onDismiss = { showVideoDescriptionSheet = false }
        )
    }

    if (showExpandedLyrics && !isVideoTrack) {
        ExpandedLyricsModal(
            viewModel = viewModel,
            playerState = playerState,
            onEditLyrics = { showMediaInfoEditor = true },
            onDismiss = { showExpandedLyrics = false }
        )
    }

    if (showMediaInfoEditor) {
        com.seitharol.ui.components.MediaInfoAndLyricsEditorDialog(
            track = track,
            currentLyricsLines = playerState.lyricLines,
            onDismiss = { showMediaInfoEditor = false },
            onSave = { newTitle, newArtist, newAlbum, newArtUrl, newLyricsText ->
                viewModel.updateTrackInfoAndLyrics(
                    track = track,
                    newTitle = newTitle,
                    newArtist = newArtist,
                    newAlbum = newAlbum,
                    newArtUrl = newArtUrl,
                    newLyricsText = newLyricsText
                )
            }
        )
    }

    if (showPlayerMoreSheet) {
        PlayerTrackOptionsSheet(
            track = track,
            playerState = playerState,
            isLiked = isLiked,
            isDownloaded = isDownloaded,
            onToggleLike = { viewModel.toggleLike(track) },
            onAddToPlaylist = {
                showPlayerMoreSheet = false
                onAddToPlaylist(track)
            },
            onCycleRepeatMode = { viewModel.cycleRepeatMode() },
            onOpenQueue = {
                showPlayerMoreSheet = false
                hasClickedQueueButton = true
                isUpNextVisible = true
                showQueue = true
            },
            onOpenRelated = {
                showPlayerMoreSheet = false
                viewModel.loadRelatedForTrack(track)
                showRelated = true
            },
            onOpenAudioAdjust = {
                showPlayerMoreSheet = false
                showAudioAdjustSheet = true
            },
            onOpenSleepTimer = {
                showPlayerMoreSheet = false
                onOpenSleepTimer()
            },
            onOpenDownloadOptions = {
                showPlayerMoreSheet = false
                if (!isDownloaded && !track.isLocalOnlyTrack) {
                    showDownloadOptionsSheet = true
                }
            },
            onOpenDetails = {
                showPlayerMoreSheet = false
                showVideoDescriptionSheet = true
            },
            onEditInfoAndLyrics = {
                showPlayerMoreSheet = false
                showMediaInfoEditor = true
            },
            onNavigateArtist = if (track.isNavigableArtist && !track.isLocalOnlyTrack) {
                {
                    showPlayerMoreSheet = false
                    onDismiss()
                    viewModel.navigateToArtist(track.artist, isChannel = isVideoTrack)
                }
            } else null,
            onShare = {
                showPlayerMoreSheet = false
                onShareTrack(track.title)
            },
            onDismiss = { showPlayerMoreSheet = false }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlayerTrackOptionsSheet(
    track: com.example.data.model.Track,
    playerState: PlayerState,
    isLiked: Boolean,
    isDownloaded: Boolean,
    onToggleLike: () -> Unit,
    onAddToPlaylist: () -> Unit,
    onCycleRepeatMode: () -> Unit,
    onOpenQueue: () -> Unit,
    onOpenRelated: () -> Unit = {},
    onOpenAudioAdjust: () -> Unit,
    onOpenSleepTimer: () -> Unit,
    onOpenDownloadOptions: () -> Unit,
    onOpenDetails: () -> Unit,
    onEditInfoAndLyrics: (() -> Unit)? = null,
    onNavigateArtist: (() -> Unit)?,
    onShare: (() -> Unit)?,
    onDismiss: () -> Unit
) {
    val appLogoPainter = painterResource(id = R.drawable.ic_splash_logo)
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surface,
        contentColor = MaterialTheme.colorScheme.onSurface,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 8.dp)
                .navigationBarsPadding()
        ) {
            // Track Header Card (Google Pixel M3 Tonal Card)
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    AsyncImage(
                        model = InnerTubeResolver.upgradeThumbnailUrl(track.artUrl).ifBlank { R.drawable.ic_splash_logo },
                        contentDescription = track.title,
                        placeholder = appLogoPainter,
                        error = appLogoPainter,
                        fallback = appLogoPainter,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .size(52.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(MaterialTheme.colorScheme.surfaceVariant)
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = track.title,
                            fontFamily = SyneFontFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 15.sp,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = "${track.artist} • ${track.durationFormatted}",
                            fontFamily = OutfitFontFamily,
                            fontSize = 12.5.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Surface(
                        onClick = onToggleLike,
                        shape = RoundedCornerShape(12.dp),
                        color = if (isLiked) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant,
                        modifier = Modifier.size(40.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = if (isLiked) Icons.Default.Favorite else Icons.Outlined.FavoriteBorder,
                                contentDescription = "Like",
                                tint = if (isLiked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            @Composable
            fun PixelSheetOptionRow(
                icon: androidx.compose.ui.graphics.vector.ImageVector,
                title: String,
                subtitle: String? = null,
                accentTint: Boolean = false,
                onClick: () -> Unit
            ) {
                Surface(
                    onClick = onClick,
                    shape = RoundedCornerShape(16.dp),
                    color = Color.Transparent,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 8.dp, vertical = 11.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = if (accentTint) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh,
                            modifier = Modifier.size(40.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = icon,
                                    contentDescription = title,
                                    tint = if (accentTint) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = title,
                                fontFamily = OutfitFontFamily,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 14.5.sp,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            if (!subtitle.isNullOrBlank()) {
                                Text(
                                    text = subtitle,
                                    fontFamily = OutfitFontFamily,
                                    fontSize = 12.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }

            PixelSheetOptionRow(
                icon = Icons.Default.PlaylistAdd,
                title = "Add to Playlist",
                subtitle = "Save this track to one of your playlists",
                onClick = onAddToPlaylist
            )

            val repeatLabel = when (playerState.repeatMode) {
                RepeatMode.OFF -> "Repeat: Off"
                RepeatMode.ALL -> "Repeat: All Queue Tracks"
                RepeatMode.ONE -> "Repeat: Loop Current Media (Repeat 1)"
            }
            PixelSheetOptionRow(
                icon = if (playerState.repeatMode == RepeatMode.ONE) Icons.Default.RepeatOne else Icons.Default.Repeat,
                title = repeatLabel,
                subtitle = "Tap to cycle repeat mode (Off → All → Repeat 1)",
                accentTint = playerState.repeatMode != RepeatMode.OFF,
                onClick = onCycleRepeatMode
            )

            PixelSheetOptionRow(
                icon = Icons.Default.QueueMusic,
                title = "Up Next Queue (${playerState.queue.size})",
                subtitle = "View upcoming tracks and recommendations",
                onClick = onOpenQueue
            )

            if (!com.seitharol.data.resolver.VidLinkRawMovieStreamer.isMovieTrack(track)) {
                PixelSheetOptionRow(
                    icon = Icons.Default.Explore,
                    title = "Related Media, Mixes & Artists",
                    subtitle = "Explore similar videos, tracks, playlists & creators",
                    onClick = onOpenRelated
                )
            }

            if (onEditInfoAndLyrics != null) {
                PixelSheetOptionRow(
                    icon = Icons.Default.Edit,
                    title = "Edit Info & Lyrics",
                    subtitle = "Edit title, artist, cover or import offline .lrc lyrics",
                    onClick = onEditInfoAndLyrics
                )
            }

            if (onNavigateArtist != null) {
                val isVid = playerState.isVideoMode || track.isVideoTrack
                PixelSheetOptionRow(
                    icon = if (isVid) Icons.Default.Tv else Icons.Default.Person,
                    title = if (isVid) "Visit Channel (${track.artist})" else "Go to Artist (${track.artist})",
                    subtitle = "Explore videos, tracks, albums & mixes",
                    onClick = onNavigateArtist
                )
            }

            PixelSheetOptionRow(
                icon = Icons.Default.Tune,
                title = "Equalizer & Audio Adjustments",
                subtitle = "5-band studio EQ, normalization & streaming quality",
                onClick = onOpenAudioAdjust
            )

            PixelSheetOptionRow(
                icon = Icons.Outlined.Timer,
                title = if (playerState.sleepTimerMinutesLeft > 0) "Sleep Timer (${playerState.sleepTimerMinutesLeft}m left)" else "Sleep Timer",
                subtitle = "Automatically pause playback after a set duration",
                accentTint = playerState.sleepTimerMinutesLeft > 0,
                onClick = onOpenSleepTimer
            )

            if (!track.isLocalOnlyTrack) {
                PixelSheetOptionRow(
                    icon = if (isDownloaded) Icons.Default.CheckCircle else Icons.Default.Download,
                    title = if (isDownloaded) "Downloaded for Offline Playback" else "Download Track / Video",
                    subtitle = if (isDownloaded) "Saved on device storage" else "Save audio or MP4 video for offline listening",
                    accentTint = isDownloaded,
                    onClick = onOpenDownloadOptions
                )
            }

            PixelSheetOptionRow(
                icon = Icons.Outlined.Info,
                title = "Track & Video Details",
                subtitle = "View full title, metadata, and description",
                onClick = onOpenDetails
            )

            if (onShare != null) {
                PixelSheetOptionRow(
                    icon = Icons.Outlined.Share,
                    title = "Share",
                    subtitle = "Share link with friends",
                    onClick = onShare
                )
            }

            Spacer(modifier = Modifier.height(14.dp))
        }
    }
}

/**
 * Authentic Google Pixel (Material 3 / Android 15 Media Control) Next-Track Countdown Card:
 * - Uses adaptive Material You tonal container (surfaceContainerHigh) or Pixel dark glass in fullscreen.
 * - Features an unobstructed rounded-square (12.dp) thumbnail on the left, a clean Pixel tonal status chip
 *   ("Up next in Xs"), 1-line title & artist, a rounded-square "Play now" tonal button, and a subtle bottom progress bar.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun SeitharolNextTrackCountdownBanner(
    nextTrack: com.example.data.model.Track,
    countdownSeconds: Int,
    countdownProgress: Float,
    onPlayNow: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    isDarkOverlay: Boolean = false,
    isCountingDown: Boolean = true,
    onOpenQueue: (() -> Unit)? = null
) {
    val appLogoPainter = painterResource(id = R.drawable.ic_splash_logo)
    val accentColor = MaterialTheme.colorScheme.primary
    val containerBg = if (isDarkOverlay) Color(0xF21E2024) else MaterialTheme.colorScheme.surfaceContainerHigh
    val borderColor = if (isDarkOverlay) Color.White.copy(alpha = 0.14f) else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f)
    val primaryTextColor = if (isDarkOverlay) Color.White else MaterialTheme.colorScheme.onSurface
    val secondaryTextColor = if (isDarkOverlay) Color.White.copy(alpha = 0.72f) else MaterialTheme.colorScheme.onSurfaceVariant
    val chipBgColor = if (isDarkOverlay) accentColor.copy(alpha = 0.22f) else MaterialTheme.colorScheme.primaryContainer
    val chipTextColor = if (isDarkOverlay) Color(0xFFFFB4AB) else MaterialTheme.colorScheme.onPrimaryContainer

    val animatedCountdownProgress by animateFloatAsState(
        targetValue = if (isCountingDown) countdownProgress.coerceIn(0f, 1f) else 0f,
        animationSpec = tween(durationMillis = 260, easing = LinearEasing),
        label = "countdown_banner_progress"
    )

    Surface(
        modifier = modifier
            .clip(RoundedCornerShape(22.dp))
            .clickable { onOpenQueue?.invoke() ?: onPlayNow() }
            .testTag("next_track_countdown_banner"),
        shape = RoundedCornerShape(22.dp),
        color = containerBg,
        border = androidx.compose.foundation.BorderStroke(1.dp, borderColor),
        tonalElevation = 4.dp,
        shadowElevation = 6.dp
    ) {
        Box(modifier = Modifier.fillMaxWidth()) {
            // Animated 10s sweep fill across the Up Next card (pure animation, zero numbers)
            if (isCountingDown && animatedCountdownProgress > 0f) {
                Box(
                    modifier = Modifier
                        .matchParentSize()
                        .fillMaxWidth(animatedCountdownProgress)
                        .background(accentColor.copy(alpha = if (isDarkOverlay) 0.18f else 0.12f))
                )
            }

            Column(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 12.dp, end = 10.dp, top = 9.dp, bottom = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    // Crisp Unobstructed Rounded-Square Thumbnail
                    Box(
                        modifier = Modifier
                            .size(44.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(if (isDarkOverlay) Color(0xFF2C2E33) else MaterialTheme.colorScheme.surfaceVariant),
                        contentAlignment = Alignment.Center
                    ) {
                        AsyncImage(
                            model = InnerTubeResolver.upgradeThumbnailUrl(nextTrack.artUrl).ifBlank { R.drawable.ic_splash_logo },
                            contentDescription = nextTrack.title,
                            placeholder = appLogoPainter,
                            error = appLogoPainter,
                            fallback = appLogoPainter,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize()
                        )
                    }

                    // Typography Stack (No countdown numbers — animation only)
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Surface(
                                shape = RoundedCornerShape(6.dp),
                                color = chipBgColor
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(5.dp)
                                            .clip(RoundedCornerShape(2.5.dp))
                                            .background(accentColor)
                                    )
                                    Text(
                                        text = "UP NEXT",
                                        color = chipTextColor,
                                        fontFamily = OutfitFontFamily,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 10.sp,
                                        letterSpacing = 0.6.sp,
                                        maxLines = 1,
                                        softWrap = false
                                    )
                                }
                            }
                        }

                        Text(
                            text = nextTrack.title,
                            color = primaryTextColor,
                            fontFamily = OutfitFontFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 13.5.sp,
                            lineHeight = 16.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )

                        Text(
                            text = nextTrack.artist,
                            color = secondaryTextColor,
                            fontFamily = OutfitFontFamily,
                            fontWeight = FontWeight.Medium,
                            fontSize = 11.5.sp,
                            lineHeight = 14.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    // Right Action Cluster: Play Next Now + Queue / Dismiss
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Surface(
                            onClick = onPlayNow,
                            shape = RoundedCornerShape(12.dp),
                            color = accentColor,
                            modifier = Modifier.height(34.dp)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 11.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.SkipNext,
                                    contentDescription = "Play Next Now",
                                    tint = MaterialTheme.colorScheme.onPrimary,
                                    modifier = Modifier.size(16.dp)
                                )
                                Text(
                                    text = "Next",
                                    color = MaterialTheme.colorScheme.onPrimary,
                                    fontFamily = OutfitFontFamily,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 12.sp,
                                    maxLines = 1,
                                    softWrap = false
                                )
                            }
                        }

                        if (onOpenQueue != null && !isCountingDown) {
                            Surface(
                                onClick = onOpenQueue,
                                shape = RoundedCornerShape(10.dp),
                                color = if (isDarkOverlay) Color.White.copy(alpha = 0.10f) else MaterialTheme.colorScheme.surfaceVariant,
                                modifier = Modifier.size(32.dp)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        imageVector = Icons.Default.QueueMusic,
                                        contentDescription = "Open Queue",
                                        tint = secondaryTextColor,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            }
                        } else if (isCountingDown) {
                            Surface(
                                onClick = onDismiss,
                                shape = RoundedCornerShape(10.dp),
                                color = if (isDarkOverlay) Color.White.copy(alpha = 0.10f) else MaterialTheme.colorScheme.surfaceVariant,
                                modifier = Modifier.size(32.dp)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        imageVector = Icons.Default.Close,
                                        contentDescription = "Dismiss countdown",
                                        tint = secondaryTextColor,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            }
                        }
                    }
                }

                // Animated 10s Countdown Bar at bottom edge (no numbers)
                if (isCountingDown) {
                    LinearProgressIndicator(
                        progress = { animatedCountdownProgress },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(3.dp),
                        color = accentColor,
                        trackColor = if (isDarkOverlay) Color.White.copy(alpha = 0.10f) else MaterialTheme.colorScheme.surfaceVariant
                    )
                }
            }
        }
    }
}

private fun openSystemLiveCaptionSettings(context: android.content.Context) {
    runCatching {
        val intent = android.content.Intent(android.provider.Settings.ACTION_CAPTIONING_SETTINGS).apply {
            addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    }
}

/**
 * Exact YouTube Wireframe Edge-to-Edge Video Scrubber Bar:
 * - Crisp 3dp flat played/buffered/unplayed bar at the bottom of the video player
 * - Smoothly expands to 5dp with circular thumb & floating time badge on drag
 */
@Composable
private fun SeitharolYouTubeVideoScrubber(
    progress: Float,
    bufferedFraction: Float,
    displayPositionMs: Long,
    totalDurationMs: Long,
    isDragging: Boolean,
    onValueChange: (Float) -> Unit,
    onValueChangeFinished: () -> Unit,
    modifier: Modifier = Modifier
) {
    val activeColor = Color(0xFFFF0033) // Exact YouTube wireframe scrubber red
    val safeProgress = progress.coerceIn(0f, 1f)
    val safeBuffered = if (bufferedFraction.isNaN() || bufferedFraction.isInfinite()) 0f else bufferedFraction.coerceIn(safeProgress, 1f)
    val trackHeightDp by animateDpAsState(
        targetValue = if (isDragging) 5.dp else 3.dp,
        animationSpec = tween(140),
        label = "yt_scrubber_height"
    )
    val thumbRadiusDp by animateDpAsState(
        targetValue = if (isDragging) 8.5.dp else 5.5.dp,
        animationSpec = tween(140),
        label = "yt_scrubber_thumb"
    )

    Column(modifier = modifier.fillMaxWidth()) {
        AnimatedVisibility(
            visible = isDragging,
            enter = fadeIn(tween(100)),
            exit = fadeOut(tween(120)),
            modifier = Modifier.align(Alignment.CenterHorizontally)
        ) {
            Surface(
                shape = RoundedCornerShape(8.dp),
                color = Color(0xE6101216),
                border = androidx.compose.foundation.BorderStroke(1.dp, Color.White.copy(alpha = 0.16f)),
                modifier = Modifier.padding(bottom = 6.dp)
            ) {
                Text(
                    text = "${formatMs(displayPositionMs)} / ${formatMs(totalDurationMs)}",
                    color = Color.White,
                    fontFamily = OutfitFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 11.5.sp,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                )
            }
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(24.dp)
                .pointerInput(totalDurationMs) {
                    detectTapGestures { offset ->
                        val frac = (offset.x / size.width.toFloat().coerceAtLeast(1f)).coerceIn(0f, 1f)
                        onValueChange(frac)
                        onValueChangeFinished()
                    }
                }
                .pointerInput(totalDurationMs) {
                    detectHorizontalDragGestures(
                        onDragStart = { offset ->
                            val frac = (offset.x / size.width.toFloat().coerceAtLeast(1f)).coerceIn(0f, 1f)
                            onValueChange(frac)
                        },
                        onDragEnd = { onValueChangeFinished() },
                        onDragCancel = { onValueChangeFinished() },
                        onHorizontalDrag = { change, _ ->
                            change.consume()
                            val frac = (change.position.x / size.width.toFloat().coerceAtLeast(1f)).coerceIn(0f, 1f)
                            onValueChange(frac)
                        }
                    )
                },
            contentAlignment = Alignment.Center
        ) {
            Canvas(modifier = Modifier.fillMaxWidth().height(18.dp)) {
                val trackH = trackHeightDp.toPx()
                val cy = size.height / 2f
                val thumbR = thumbRadiusDp.toPx()
                val w = size.width
                val thumbX = (w * safeProgress).coerceIn(thumbR, (w - thumbR).coerceAtLeast(thumbR))
                val bufferedX = (w * safeBuffered).coerceIn(thumbX, w)

                // Unplayed track
                drawLine(
                    color = Color.White.copy(alpha = 0.28f),
                    start = Offset(0f, cy),
                    end = Offset(w, cy),
                    strokeWidth = trackH,
                    cap = StrokeCap.Round
                )
                // Buffered segment
                if (bufferedX > 0f) {
                    drawLine(
                        color = Color.White.copy(alpha = 0.52f),
                        start = Offset(0f, cy),
                        end = Offset(bufferedX, cy),
                        strokeWidth = trackH,
                        cap = StrokeCap.Round
                    )
                }
                // Played segment
                if (thumbX > 0f) {
                    drawLine(
                        color = activeColor,
                        start = Offset(0f, cy),
                        end = Offset(thumbX, cy),
                        strokeWidth = trackH,
                        cap = StrokeCap.Round
                    )
                }
                // Circular YouTube thumb dot
                drawCircle(
                    color = activeColor,
                    radius = thumbR,
                    center = Offset(thumbX, cy)
                )
            }
        }
    }
}

@Composable
private fun SeitharolCaptionOverlay(
    captionText: String,
    modifier: Modifier = Modifier
) {
    AnimatedVisibility(
        visible = captionText.isNotBlank(),
        enter = fadeIn(tween(120)),
        exit = fadeOut(tween(140)),
        modifier = modifier
    ) {
        Surface(
            shape = RoundedCornerShape(6.dp),
            color = Color.Black.copy(alpha = 0.78f),
            modifier = Modifier.padding(horizontal = 24.dp)
        ) {
            Text(
                text = captionText,
                color = Color.White,
                fontFamily = OutfitFontFamily,
                fontWeight = FontWeight.Medium,
                fontSize = 13.5.sp,
                lineHeight = 18.sp,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp)
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun SeitharolRawVideoSurface(
    viewModel: CascadeViewModel,
    playerState: PlayerState,
    isZoomCrop: Boolean,
    onToggleZoomCrop: () -> Unit,
    onMinimizePlayer: () -> Unit = {},
    onEnterFullscreen: () -> Unit,
    onEnterPiP: () -> Unit,
    modifier: Modifier = Modifier
) {
    val track = playerState.currentTrack
    var showOverlayControls by remember(track?.id) { mutableStateOf(false) }
    var skipFeedbackIsForward by remember { mutableStateOf<Boolean?>(null) }
    var skipAccumulatedSeconds by remember { mutableIntStateOf(10) }
    var lastTapTimeMs by remember { mutableLongStateOf(0L) }
    var lastTapSideLeft by remember { mutableStateOf<Boolean?>(null) }
    var singleTapJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    val scope = rememberCoroutineScope()
    val latestState by rememberUpdatedState(playerState)
    val isAutoplayEnabled by viewModel.isAutoSuggestEnabled.collectAsState()

    LaunchedEffect(playerState.isPlaying) {
        if (playerState.isPlaying) {
            showOverlayControls = false
        }
    }

    LaunchedEffect(showOverlayControls, playerState.isPlaying) {
        if (showOverlayControls && playerState.isPlaying) {
            delay(2600L)
            showOverlayControls = false
        }
    }

    LaunchedEffect(skipFeedbackIsForward, skipAccumulatedSeconds) {
        if (skipFeedbackIsForward != null) {
            delay(750L)
            skipFeedbackIsForward = null
            skipAccumulatedSeconds = 10
            lastTapSideLeft = null
        }
    }

    var attachedInlineView by remember { mutableStateOf<TextureView?>(null) }
    val isFullscreen by viewModel.isFullscreenVideo.collectAsState()

    LaunchedEffect(track?.id, attachedInlineView, isFullscreen) {
        if (!isFullscreen) {
            attachedInlineView?.let { tv ->
                viewModel.attachVideoTextureView(tv, forceRebind = true)
            }
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            if (!viewModel.isFullscreenVideo.value) {
                viewModel.detachVideoTextureView(attachedInlineView)
            }
        }
    }

    val videoRatio = playerState.videoAspectRatio.takeIf { !it.isNaN() && !it.isInfinite() && it in 0.25f..4.0f } ?: (16f / 9f)
    val frameCornerShape = RoundedCornerShape(0.dp)

    val showThumbnailPlaceholder = track != null &&
        !playerState.isVideoFrameRendered &&
        !(playerState.isPlaying && playerState.currentPositionMs > 150L)

    BoxWithConstraints(
        modifier = modifier
            .fillMaxWidth()
            .fillMaxHeight()
            .padding(vertical = 4.dp),
        contentAlignment = Alignment.Center
    ) {
        val containerRatio = if (maxHeight > 0.dp) maxWidth / maxHeight else (16f / 9f)
        val matchHeightFirst = containerRatio > videoRatio
        // Hug the actual video aspect ratio cleanly so portrait PlayerScreen never pads a 16:9 video with black top/bottom bars
        val surfaceFitModifier = when {
            isZoomCrop -> Modifier.fillMaxSize()
            matchHeightFirst -> Modifier
                .fillMaxHeight()
                .aspectRatio(videoRatio, matchHeightConstraintsFirst = true)
            else -> Modifier
                .fillMaxWidth()
                .aspectRatio(videoRatio, matchHeightConstraintsFirst = false)
        }

        Surface(
            modifier = surfaceFitModifier.clip(frameCornerShape),
            shape = frameCornerShape,
            color = MaterialTheme.colorScheme.surfaceVariant
        ) {
            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxSize()
                    .clip(frameCornerShape)
                    .pointerInput(Unit) {
                        detectTapGestures(
                            onTap = { offset ->
                                val now = System.currentTimeMillis()
                                val isLeftHalf = offset.x < size.width / 2f
                                if ((now - lastTapTimeMs) < 420L && lastTapSideLeft == isLeftHalf) {
                                    singleTapJob?.cancel()
                                    if (skipFeedbackIsForward != null) {
                                        skipAccumulatedSeconds += 10
                                    } else {
                                        skipAccumulatedSeconds = 10
                                    }
                                    lastTapTimeMs = now
                                    skipFeedbackIsForward = !isLeftHalf
                                    val delta = if (isLeftHalf) -10_000L else 10_000L
                                    val target = (latestState.currentPositionMs + delta).coerceIn(
                                        0L,
                                        latestState.durationMs.coerceAtLeast(1000L)
                                    )
                                    viewModel.seekTo(target)
                                } else {
                                    lastTapTimeMs = now
                                    lastTapSideLeft = isLeftHalf
                                    singleTapJob?.cancel()
                                    singleTapJob = scope.launch {
                                        delay(220L)
                                        showOverlayControls = !showOverlayControls
                                    }
                                }
                            }
                        )
                    },
                contentAlignment = Alignment.Center
            ) {
                val innerRatio = if (maxHeight > 0.dp) maxWidth / maxHeight else videoRatio
                val slightlyDifferentAspect = kotlin.math.abs(innerRatio - videoRatio) / videoRatio <= 0.16f
                val exactAspectModifier = if (isZoomCrop || slightlyDifferentAspect) {
                    Modifier.fillMaxSize()
                } else if (innerRatio > videoRatio) {
                    Modifier
                        .fillMaxHeight()
                        .aspectRatio(videoRatio, matchHeightConstraintsFirst = true)
                } else {
                    Modifier
                        .fillMaxWidth()
                        .aspectRatio(videoRatio, matchHeightConstraintsFirst = false)
                }

                // Never compose/bind the inline TextureView while Fullscreen Video Modal is active,
                // otherwise orientation/layout updates behind fullscreen steal the ExoPlayer surface and freeze fullscreen video.
                if (!isFullscreen) {
                    AndroidView(
                        factory = { ctx ->
                            TextureView(ctx).apply {
                                attachedInlineView = this
                                surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                                    override fun onSurfaceTextureAvailable(st: android.graphics.SurfaceTexture, w: Int, h: Int) {
                                        if (!viewModel.isFullscreenVideo.value) {
                                            viewModel.attachVideoTextureView(this@apply, forceRebind = true)
                                        }
                                    }
                                    override fun onSurfaceTextureSizeChanged(st: android.graphics.SurfaceTexture, w: Int, h: Int) {
                                        if (!viewModel.isFullscreenVideo.value) {
                                            viewModel.attachVideoTextureView(this@apply, forceRebind = false)
                                        }
                                    }
                                    override fun onSurfaceTextureDestroyed(st: android.graphics.SurfaceTexture): Boolean {
                                        if (!viewModel.isFullscreenVideo.value) {
                                            viewModel.detachVideoTextureView(this@apply)
                                        }
                                        return true
                                    }
                                    override fun onSurfaceTextureUpdated(st: android.graphics.SurfaceTexture) {}
                                }
                                if (isAvailable) {
                                    viewModel.attachVideoTextureView(this)
                                }
                                addOnLayoutChangeListener { v, _, _, _, _, _, _, _, _ ->
                                    val loc = IntArray(2)
                                    v.getLocationOnScreen(loc)
                                    val rect = android.graphics.Rect(loc[0], loc[1], loc[0] + v.width, loc[1] + v.height)
                                    (ctx.findActivity() as? MainActivity)?.updateVideoSourceRect(rect)
                                }
                            }
                        },
                        update = { tv ->
                            if (attachedInlineView !== tv) {
                                attachedInlineView = tv
                            }
                            if (tv.isAvailable) {
                                viewModel.attachVideoTextureView(tv)
                            }
                        },
                        modifier = exactAspectModifier
                    )
                }

                AnimatedVisibility(
                    visible = showThumbnailPlaceholder,
                    enter = fadeIn(tween(100)),
                    exit = fadeOut(tween(180)),
                    modifier = Modifier.fillMaxSize()
                ) {
                    if (track != null) {
                        val upgradedArt = InnerTubeResolver.upgradeThumbnailUrl(track.artUrl)
                        com.seitharol.ui.components.UniversalMediaThumbnail(
                            artUrl = upgradedArt,
                            localPath = track.localPath,
                            isVideo = true,
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                }

            // Captions overlay (renders embedded/timedtext/VTT captions in-app when CC is ON)
            SeitharolCaptionOverlay(
                captionText = playerState.activeCaptionText,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = if (showOverlayControls) 42.dp else 14.dp)
            )

            // Double-Tap Left / Right Ripple Arc Overlay for 10s Seek
            AnimatedVisibility(
                visible = skipFeedbackIsForward != null,
                enter = fadeIn(tween(100)),
                exit = fadeOut(tween(160)),
                modifier = Modifier.fillMaxSize()
            ) {
                val isFwd = skipFeedbackIsForward ?: true
                Box(modifier = Modifier.fillMaxSize()) {
                    Box(
                        modifier = Modifier
                            .fillMaxHeight()
                            .fillMaxWidth(0.44f)
                            .align(if (isFwd) Alignment.CenterEnd else Alignment.CenterStart)
                            .clip(
                                if (isFwd) RoundedCornerShape(topStart = 120.dp, bottomStart = 120.dp)
                                else RoundedCornerShape(topEnd = 120.dp, bottomEnd = 120.dp)
                            )
                            .background(Color.White.copy(alpha = 0.16f)),
                        contentAlignment = Alignment.Center
                    ) {
                        SeitharolSkip10sBadgeOverlay(
                            isForward = isFwd,
                            skipSeconds = skipAccumulatedSeconds
                        )
                    }
                }
            }

            // Non-fullscreen inline video frame overlay:
            // No duplicate progress bar, no duplicate center play/pause/skip buttons, and no lock button
            // (since main PlayerScreen renders the progress bar and playback controls right below the video).
            AnimatedVisibility(
                visible = showOverlayControls || playerState.isBuffering,
                enter = fadeIn(animationSpec = tween(150)),
                exit = fadeOut(animationSpec = tween(200)),
                modifier = Modifier.fillMaxSize()
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            Brush.verticalGradient(
                                colorStops = arrayOf(
                                    0.0f to Color.Black.copy(alpha = if (showOverlayControls) 0.50f else 0.10f),
                                    0.5f to Color.Transparent,
                                    1.0f to Color.Black.copy(alpha = if (showOverlayControls) 0.50f else 0.10f)
                                )
                            )
                        )
                ) {
                    if (playerState.isBuffering) {
                        CircularProgressIndicator(
                            modifier = Modifier
                                .align(Alignment.Center)
                                .size(30.dp),
                            color = Color.White,
                            strokeWidth = 2.6.dp
                        )
                    }

                    if (showOverlayControls) {
                        // Top-Right Quick Actions: Autoplay, In-App CC, Mute, PiP (no Lock control in non-fullscreen frame)
                        Row(
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .padding(horizontal = 8.dp, vertical = 6.dp),
                            horizontalArrangement = Arrangement.spacedBy(2.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            IconButton(
                                onClick = { viewModel.toggleAutoSuggest() },
                                modifier = Modifier.size(36.dp)
                            ) {
                                Icon(
                                    imageVector = if (isAutoplayEnabled) Icons.Default.PlayCircleFilled else Icons.Default.PauseCircleOutline,
                                    contentDescription = if (isAutoplayEnabled) "Autoplay ON" else "Autoplay OFF",
                                    tint = if (isAutoplayEnabled) Color.White else Color.White.copy(alpha = 0.55f),
                                    modifier = Modifier.size(21.dp)
                                )
                            }

                            IconButton(
                                onClick = { viewModel.toggleCaptions() },
                                modifier = Modifier.size(36.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.ClosedCaption,
                                    contentDescription = "Captions",
                                    tint = if (playerState.isCaptionsEnabled) Color(0xFFFF0033) else Color.White,
                                    modifier = Modifier.size(21.dp)
                                )
                            }

                            IconButton(
                                onClick = { viewModel.toggleMute() },
                                modifier = Modifier.size(36.dp)
                            ) {
                                Icon(
                                    imageVector = if (playerState.isMuted) Icons.Default.VolumeOff else Icons.Default.VolumeUp,
                                    contentDescription = if (playerState.isMuted) "Unmute" else "Mute",
                                    tint = if (playerState.isMuted) Color(0xFFFF0033) else Color.White,
                                    modifier = Modifier.size(20.dp)
                                )
                            }

                            IconButton(
                                onClick = onEnterPiP,
                                modifier = Modifier.size(36.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.PictureInPictureAlt,
                                    contentDescription = "Picture in Picture",
                                    tint = Color.White,
                                    modifier = Modifier.size(19.dp)
                                )
                            }
                        }

                        // Bottom-Right Fullscreen button (without duplicate progress bar or timestamps)
                        IconButton(
                            onClick = onEnterFullscreen,
                            modifier = Modifier
                                .align(Alignment.BottomEnd)
                                .padding(8.dp)
                                .size(36.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Fullscreen,
                                contentDescription = "Fullscreen Video",
                                tint = Color.White,
                                modifier = Modifier.size(23.dp)
                            )
                        }
                    }
                }
            }
        }
    }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun SeitharolFullscreenVideoModal(
    viewModel: CascadeViewModel,
    playerState: PlayerState,
    isZoomCrop: Boolean,
    onToggleZoomCrop: () -> Unit,
    nextTrack: com.example.data.model.Track? = null,
    showNextCountdown: Boolean = false,
    countdownSeconds: Int = 10,
    countdownProgress: Float = 1f,
    onDismissCountdown: () -> Unit = {},
    onOpenVideoDescription: () -> Unit = {},
    onEnterPiP: () -> Unit,
    onDismiss: () -> Unit
) {
    val track = playerState.currentTrack ?: return
    val queueSuggestions by viewModel.queueVideoSuggestions.collectAsState()
    var showControls by remember { mutableStateOf(true) }
    var isControlsLocked by remember(track.id) { mutableStateOf(false) }
    var isDraggingSlider by remember { mutableStateOf(false) }
    var seekingPosition by remember { mutableStateOf<Float?>(null) }
    var skipFeedbackIsForward by remember { mutableStateOf<Boolean?>(null) }
    var skipAccumulatedSeconds by remember { mutableIntStateOf(10) }
    var lastTapTimeMs by remember { mutableLongStateOf(0L) }
    var lastTapSideLeft by remember { mutableStateOf<Boolean?>(null) }
    var singleTapJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    val scope = rememberCoroutineScope()
    val latestState by rememberUpdatedState(playerState)
    val appLogoPainter = painterResource(id = R.drawable.ic_splash_logo)
    val context = LocalContext.current
    val density = LocalDensity.current
    val isAutoplayEnabled by viewModel.isAutoSuggestEnabled.collectAsState()

    // Smooth finger-tracked 60fps Animatable for the Related Videos shelf (0f = closed, 1f = open)
    val drawerProgress = remember(track.id) { Animatable(0f) }
    val dismissOffsetPx = remember(track.id) { Animatable(0f) }
    val isDrawerOpen = drawerProgress.value > 0.04f

    fun animateDrawerTo(open: Boolean) {
        scope.launch {
            drawerProgress.animateTo(
                targetValue = if (open) 1f else 0f,
                animationSpec = spring(
                    dampingRatio = Spring.DampingRatioNoBouncy,
                    stiffness = Spring.StiffnessMediumLow
                )
            )
        }
    }

    val displayPosition = (if (isDraggingSlider) seekingPosition?.toLong() else null)
        ?: playerState.currentPositionMs.coerceAtLeast(0L)
    val totalDuration = playerState.durationMs.coerceAtLeast(1000L)
    val progress = (displayPosition.toFloat() / totalDuration.toFloat()).coerceIn(0f, 1f)

    LaunchedEffect(track.id) {
        if (queueSuggestions.isEmpty() && !track.isLocalOnlyTrack) {
            viewModel.refreshQueueSuggestions(track)
        }
    }

    val relatedSuggestions = remember(queueSuggestions, playerState.queue, playerState.currentIndex, track.id) {
        val upcomingQueue = if (playerState.currentIndex + 1 < playerState.queue.size) {
            playerState.queue.subList(playerState.currentIndex + 1, playerState.queue.size)
        } else emptyList()
        (upcomingQueue + queueSuggestions)
            .filter { it.id != track.id }
            .distinctBy { it.id }
            .take(18)
    }

    LaunchedEffect(showControls, playerState.isPlaying, isDraggingSlider, isDrawerOpen, isControlsLocked) {
        if (showControls && playerState.isPlaying && !isDraggingSlider && !isDrawerOpen) {
            delay(if (isControlsLocked) 2200L else 3000L)
            showControls = false
        }
    }

    LaunchedEffect(skipFeedbackIsForward, skipAccumulatedSeconds) {
        if (skipFeedbackIsForward != null) {
            delay(750L)
            skipFeedbackIsForward = null
            skipAccumulatedSeconds = 10
            lastTapSideLeft = null
        }
    }

    var attachedFullscreenView by remember { mutableStateOf<TextureView?>(null) }
    var showFullscreenDescriptionSheet by remember { mutableStateOf(false) }
    val videoRatio = playerState.videoAspectRatio.takeIf { !it.isNaN() && !it.isInfinite() && it in 0.25f..4.0f } ?: (16f / 9f)
    val isPortraitVideo = videoRatio < 1.0f
    var pinchZoomScale by remember(track.id) { mutableFloatStateOf(1f) }
    var pinchPanX by remember(track.id) { mutableFloatStateOf(0f) }
    var pinchPanY by remember(track.id) { mutableFloatStateOf(0f) }
    LaunchedEffect(isZoomCrop) {
        if (!isZoomCrop && pinchZoomScale > 1.02f) {
            pinchZoomScale = 1f
            pinchPanX = 0f
            pinchPanY = 0f
        }
    }

    // Only re-ensure TextureView binding when track changes (avoid tearing down surface mid-rotation)
    LaunchedEffect(track.id) {
        attachedFullscreenView?.let { tv ->
            viewModel.attachVideoTextureView(tv, forceRebind = false)
        }
    }

    val showThumbnailPlaceholder = !playerState.isVideoFrameRendered &&
        !(playerState.isPlaying && playerState.currentPositionMs > 150L)

    androidx.activity.compose.BackHandler {
        when {
            drawerProgress.value > 0.1f -> animateDrawerTo(false)
            isControlsLocked -> showControls = true
            else -> onDismiss()
        }
    }

    DisposableEffect(isPortraitVideo) {
        val activity = context.findActivity()
        activity?.requestedOrientation = if (isPortraitVideo) {
            android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        } else {
            android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        }
        val window = activity?.window
        val insetsController = if (window != null) {
            androidx.core.view.WindowCompat.getInsetsController(window, window.decorView)
        } else null
        insetsController?.let { controller ->
            controller.hide(androidx.core.view.WindowInsetsCompat.Type.systemBars())
            controller.systemBarsBehavior = androidx.core.view.WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
        onDispose {
            val isTabletDevice = (activity?.resources?.configuration?.smallestScreenWidthDp ?: 0) >= 600
            activity?.requestedOrientation = if (isTabletDevice) {
                android.content.pm.ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            } else {
                android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
            }
            insetsController?.show(androidx.core.view.WindowInsetsCompat.Type.systemBars())
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            viewModel.detachVideoTextureView(attachedFullscreenView)
        }
    }

    val drawerHeightPx: Float = with(density) { 330.dp.toPx() }
    val dismissThresholdPx: Float = with(density) { 120.dp.toPx() }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .graphicsLayer {
                translationY = dismissOffsetPx.value.coerceAtLeast(0f)
                val dismissScale = (1f - (dismissOffsetPx.value / 1400f)).coerceIn(0.88f, 1f)
                scaleX = dismissScale
                scaleY = dismissScale
            }
    ) {
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = Color.Black
        ) {
            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(isControlsLocked) {
                        detectTapGestures(
                            onTap = { offset ->
                                if (drawerProgress.value > 0.15f) {
                                    animateDrawerTo(false)
                                    return@detectTapGestures
                                }
                                if (isControlsLocked) {
                                    showControls = !showControls
                                    return@detectTapGestures
                                }
                                val now = System.currentTimeMillis()
                                val isLeft = offset.x < size.width / 2f
                                if ((now - lastTapTimeMs) < 420L && lastTapSideLeft == isLeft) {
                                    singleTapJob?.cancel()
                                    skipAccumulatedSeconds = if (skipFeedbackIsForward != null) skipAccumulatedSeconds + 10 else 10
                                    lastTapTimeMs = now
                                    skipFeedbackIsForward = !isLeft
                                    val delta = if (isLeft) -10_000L else 10_000L
                                    val dur = latestState.durationMs.coerceAtLeast(1000L)
                                    viewModel.seekTo((latestState.currentPositionMs + delta).coerceIn(0L, dur))
                                } else {
                                    lastTapTimeMs = now
                                    lastTapSideLeft = isLeft
                                    singleTapJob?.cancel()
                                    singleTapJob = scope.launch {
                                        delay(220L)
                                        showControls = !showControls
                                    }
                                }
                            }
                        )
                    }
                    .pointerInput(isControlsLocked, drawerHeightPx) {
                        var isDraggingDrawerMode = false
                        var isDismissingMode = false
                        detectVerticalDragGestures(
                            onDragStart = {
                                isDraggingDrawerMode = drawerProgress.value > 0.05f
                                isDismissingMode = false
                            },
                            onVerticalDrag = { change, dragAmount ->
                                if (isControlsLocked) return@detectVerticalDragGestures
                                change.consume()
                                // Determine drag intent smoothly on first movement
                                if (!isDraggingDrawerMode && !isDismissingMode) {
                                    if (dragAmount < 0f) {
                                        isDraggingDrawerMode = true
                                    } else if (dragAmount > 0f) {
                                        isDismissingMode = true
                                    }
                                }
                                if (isDraggingDrawerMode) {
                                    val deltaFrac = -dragAmount / drawerHeightPx
                                    scope.launch {
                                        drawerProgress.snapTo((drawerProgress.value + deltaFrac).coerceIn(0f, 1f))
                                    }
                                } else if (isDismissingMode) {
                                    scope.launch {
                                        dismissOffsetPx.snapTo((dismissOffsetPx.value + dragAmount).coerceAtLeast(0f))
                                    }
                                }
                            },
                            onDragEnd = {
                                if (isDraggingDrawerMode) {
                                    animateDrawerTo(drawerProgress.value > 0.28f)
                                } else if (isDismissingMode) {
                                    if (dismissOffsetPx.value > dismissThresholdPx) {
                                        onDismiss()
                                    } else {
                                        scope.launch {
                                            dismissOffsetPx.animateTo(
                                                0f,
                                                spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMedium)
                                            )
                                        }
                                    }
                                }
                                isDraggingDrawerMode = false
                                isDismissingMode = false
                            },
                            onDragCancel = {
                                animateDrawerTo(drawerProgress.value > 0.35f)
                                scope.launch { dismissOffsetPx.animateTo(0f, spring()) }
                                isDraggingDrawerMode = false
                                isDismissingMode = false
                            }
                        )
                    }
                    .pointerInput(isControlsLocked) {
                        awaitEachGesture {
                            while (true) {
                                val event = awaitPointerEvent()
                                if (isControlsLocked) break
                                val pressedCount = event.changes.count { it.pressed }
                                if (pressedCount >= 2 || pinchZoomScale > 1.02f) {
                                    val zoomChange = event.calculateZoom()
                                    val panChange = event.calculatePan()
                                    if (zoomChange != 1f || (pinchZoomScale > 1.02f && panChange != Offset.Zero)) {
                                        val newScale = (pinchZoomScale * zoomChange).coerceIn(1f, 3.5f)
                                        pinchZoomScale = newScale
                                        if (newScale <= 1.02f) {
                                            pinchPanX = 0f
                                            pinchPanY = 0f
                                        } else {
                                            val maxX = size.width * (newScale - 1f) * 0.5f
                                            val maxY = size.height * (newScale - 1f) * 0.5f
                                            pinchPanX = (pinchPanX + panChange.x).coerceIn(-maxX, maxX)
                                            pinchPanY = (pinchPanY + panChange.y).coerceIn(-maxY, maxY)
                                        }
                                        if (pressedCount >= 2) {
                                            event.changes.forEach { if (it.pressed) it.consume() }
                                        }
                                    }
                                }
                                if (pressedCount == 0) break
                            }
                        }
                    },
                contentAlignment = Alignment.Center
            ) {
                val containerRatio = if (maxHeight > 0.dp) maxWidth / maxHeight else (16f / 9f)
                val matchHeightFirst = containerRatio > videoRatio
                val fillCoverScale = maxOf(containerRatio / videoRatio, videoRatio / containerRatio).coerceIn(1f, 3.0f)
                val slightlyDifferentFullscreenAspect = kotlin.math.abs(containerRatio - videoRatio) / videoRatio <= 0.16f
                val exactFullscreenAspectModifier = if (matchHeightFirst) {
                    Modifier
                        .fillMaxHeight()
                        .aspectRatio(videoRatio, matchHeightConstraintsFirst = true)
                } else {
                    Modifier
                        .fillMaxWidth()
                        .aspectRatio(videoRatio, matchHeightConstraintsFirst = false)
                }

                // Subtle cinematic scale-back without hardware blur on TextureView
                // (Modifier.blur on TextureView freezes SurfaceTexture buffers on Android GPUs).
                val videoShelfScale = 1f - (0.04f * drawerProgress.value)
                val effectiveBaseScale = if (pinchZoomScale > 1.02f) pinchZoomScale else if (isZoomCrop || slightlyDifferentFullscreenAspect) fillCoverScale else 1f
                val combinedScale = effectiveBaseScale * videoShelfScale
                Box(
                    modifier = exactFullscreenAspectModifier
                        .graphicsLayer {
                            scaleX = combinedScale
                            scaleY = combinedScale
                            translationX = pinchPanX
                            translationY = pinchPanY
                        },
                    contentAlignment = Alignment.Center
                ) {
                    AndroidView(
                        factory = { ctx ->
                            TextureView(ctx).apply {
                                attachedFullscreenView = this
                                surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                                    override fun onSurfaceTextureAvailable(st: android.graphics.SurfaceTexture, w: Int, h: Int) {
                                        viewModel.attachVideoTextureView(this@apply, forceRebind = true)
                                    }
                                    override fun onSurfaceTextureSizeChanged(st: android.graphics.SurfaceTexture, w: Int, h: Int) {
                                        viewModel.attachVideoTextureView(this@apply, forceRebind = false)
                                    }
                                    override fun onSurfaceTextureDestroyed(st: android.graphics.SurfaceTexture): Boolean {
                                        viewModel.detachVideoTextureView(this@apply)
                                        return true
                                    }
                                    override fun onSurfaceTextureUpdated(st: android.graphics.SurfaceTexture) {}
                                }
                                if (isAvailable) {
                                    viewModel.attachVideoTextureView(this, forceRebind = true)
                                }
                                addOnLayoutChangeListener { v, _, _, _, _, _, _, _, _ ->
                                    val loc = IntArray(2)
                                    v.getLocationOnScreen(loc)
                                    val rect = android.graphics.Rect(loc[0], loc[1], loc[0] + v.width, loc[1] + v.height)
                                    (ctx.findActivity() as? MainActivity)?.updateVideoSourceRect(rect)
                                }
                            }
                        },
                        update = { tv ->
                            if (attachedFullscreenView !== tv) {
                                attachedFullscreenView = tv
                            }
                            if (tv.isAvailable) {
                                viewModel.attachVideoTextureView(tv)
                            }
                        },
                        modifier = Modifier.fillMaxSize()
                    )

                    // Thumbnail fades out cleanly once ExoPlayer renders its first live frame (never sticks!)
                    AnimatedVisibility(
                        visible = showThumbnailPlaceholder,
                        enter = fadeIn(tween(100)),
                        exit = fadeOut(tween(180)),
                        modifier = Modifier.fillMaxSize()
                    ) {
                        val upgradedArt = InnerTubeResolver.upgradeThumbnailUrl(track.artUrl)
                        com.seitharol.ui.components.UniversalMediaThumbnail(
                            artUrl = upgradedArt,
                            localPath = track.localPath,
                            isVideo = true,
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                }

                // Captions Overlay (embedded/VTT)
                SeitharolCaptionOverlay(
                    captionText = playerState.activeCaptionText,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .navigationBarsPadding()
                        .padding(bottom = if (showControls || isDrawerOpen) 92.dp else 24.dp)
                )

                // Cumulative 10s/20s/30s Ripple Arc Overlay
                AnimatedVisibility(
                    visible = skipFeedbackIsForward != null,
                    enter = fadeIn(tween(100)),
                    exit = fadeOut(tween(160)),
                    modifier = Modifier.fillMaxSize()
                ) {
                    val isFwd = skipFeedbackIsForward ?: true
                    Box(modifier = Modifier.fillMaxSize()) {
                        Box(
                            modifier = Modifier
                                .fillMaxHeight()
                                .fillMaxWidth(0.40f)
                                .align(if (isFwd) Alignment.CenterEnd else Alignment.CenterStart)
                                .clip(
                                    if (isFwd) RoundedCornerShape(topStart = 160.dp, bottomStart = 160.dp)
                                    else RoundedCornerShape(topEnd = 160.dp, bottomEnd = 160.dp)
                                )
                                .background(Color.White.copy(alpha = 0.16f)),
                            contentAlignment = Alignment.Center
                        ) {
                            SeitharolSkip10sBadgeOverlay(
                                isForward = isFwd,
                                skipSeconds = skipAccumulatedSeconds
                            )
                        }
                    }
                }

                // Smooth finger-tracked scrim for Related Videos shelf
                if (drawerProgress.value > 0.005f) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(Color.Black.copy(alpha = 0.68f * drawerProgress.value))
                    )
                }

                // Exact YouTube Wireframe Fullscreen Controls
                val controlsAlpha = (1f - drawerProgress.value * 2.2f).coerceIn(0f, 1f)
                AnimatedVisibility(
                    visible = (showControls || playerState.isBuffering || playerState.isEnded) && controlsAlpha > 0.02f,
                    enter = fadeIn(animationSpec = tween(150)),
                    exit = fadeOut(animationSpec = tween(200)),
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer { alpha = controlsAlpha }
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(
                                Brush.verticalGradient(
                                    colorStops = arrayOf(
                                        0.0f to Color.Black.copy(alpha = 0.68f),
                                        0.30f to Color.Black.copy(alpha = 0.16f),
                                        0.68f to Color.Black.copy(alpha = 0.18f),
                                        1.0f to Color.Black.copy(alpha = 0.78f)
                                    )
                                )
                            )
                            .statusBarsPadding()
                            .navigationBarsPadding()
                    ) {
                        if (isControlsLocked) {
                            Surface(
                                onClick = { isControlsLocked = false },
                                shape = RoundedCornerShape(22.dp),
                                color = Color.Black.copy(alpha = 0.82f),
                                border = androidx.compose.foundation.BorderStroke(1.dp, Color.White.copy(alpha = 0.40f)),
                                modifier = Modifier
                                    .align(Alignment.BottomCenter)
                                    .padding(bottom = 26.dp)
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.LockOpen,
                                        contentDescription = "Unlock Screen",
                                        tint = Color.White,
                                        modifier = Modifier.size(19.dp)
                                    )
                                    Text(
                                        text = "Screen locked • Tap to unlock",
                                        color = Color.White,
                                        fontFamily = OutfitFontFamily,
                                        fontWeight = FontWeight.SemiBold,
                                        fontSize = 13.5.sp
                                    )
                                }
                            }
                        } else {
                            // Top Bar: Exact YouTube Wireframe (Minimize + Title Left; Autoplay, CC/Live Caption, Lock, Mute, PiP Right)
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .align(Alignment.TopCenter)
                                    .padding(horizontal = 16.dp, vertical = 10.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.weight(1f)
                                ) {
                                    IconButton(
                                        onClick = onDismiss,
                                        modifier = Modifier.size(40.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.KeyboardArrowDown,
                                            contentDescription = "Minimize Fullscreen",
                                            tint = Color.White,
                                            modifier = Modifier.size(28.dp)
                                        )
                                    }
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Column(
                                        modifier = Modifier
                                            .weight(1f)
                                            .clip(RoundedCornerShape(8.dp))
                                            .clickable {
                                                showFullscreenDescriptionSheet = true
                                                onOpenVideoDescription()
                                            }
                                            .padding(horizontal = 4.dp, vertical = 2.dp)
                                    ) {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Text(
                                                text = track.title,
                                                color = Color.White,
                                                fontFamily = SyneFontFamily,
                                                fontWeight = FontWeight.Bold,
                                                fontSize = 15.5.sp,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.weight(1f, fill = false)
                                            )
                                            Spacer(modifier = Modifier.width(4.dp))
                                            Icon(
                                                imageVector = Icons.Default.ChevronRight,
                                                contentDescription = "Video Details",
                                                tint = Color.White.copy(alpha = 0.8f),
                                                modifier = Modifier.size(18.dp)
                                            )
                                        }
                                        Text(
                                            text = "${track.artist} • ${track.durationFormatted}",
                                            color = Color.White.copy(alpha = 0.72f),
                                            fontFamily = OutfitFontFamily,
                                            fontSize = 12.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }

                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    IconButton(
                                        onClick = { viewModel.toggleAutoSuggest() },
                                        modifier = Modifier.size(38.dp)
                                    ) {
                                        Icon(
                                            imageVector = if (isAutoplayEnabled) Icons.Default.PlayCircleFilled else Icons.Default.PauseCircleOutline,
                                            contentDescription = if (isAutoplayEnabled) "Autoplay ON" else "Autoplay OFF",
                                            tint = if (isAutoplayEnabled) Color.White else Color.White.copy(alpha = 0.55f),
                                            modifier = Modifier.size(22.dp)
                                        )
                                    }

                                    IconButton(
                                        onClick = { viewModel.toggleCaptions() },
                                        modifier = Modifier.size(38.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.ClosedCaption,
                                            contentDescription = "Captions / Live Caption",
                                            tint = if (playerState.isCaptionsEnabled) Color(0xFFFF0033) else Color.White,
                                            modifier = Modifier.size(22.dp)
                                        )
                                    }

                                    IconButton(
                                        onClick = {
                                            animateDrawerTo(false)
                                            isControlsLocked = true
                                        },
                                        modifier = Modifier.size(38.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Lock,
                                            contentDescription = "Lock Controls",
                                            tint = Color.White,
                                            modifier = Modifier.size(20.dp)
                                        )
                                    }

                                    IconButton(
                                        onClick = { viewModel.toggleMute() },
                                        modifier = Modifier.size(38.dp)
                                    ) {
                                        Icon(
                                            imageVector = if (playerState.isMuted) Icons.Default.VolumeOff else Icons.Default.VolumeUp,
                                            contentDescription = if (playerState.isMuted) "Unmute" else "Mute",
                                            tint = if (playerState.isMuted) Color(0xFFFF0033) else Color.White,
                                            modifier = Modifier.size(21.dp)
                                        )
                                    }

                                    IconButton(
                                        onClick = onEnterPiP,
                                        modifier = Modifier.size(38.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.PictureInPictureAlt,
                                            contentDescription = "Picture in Picture",
                                            tint = Color.White,
                                            modifier = Modifier.size(20.dp)
                                        )
                                    }
                                }
                            }

                            // Dynamic slide-down Volume + Boost HUD mounts globally in CascadeApp

                            // Center Transport Controls: Exact YouTube Circular Buttons
                            Row(
                                modifier = Modifier.align(Alignment.Center),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(26.dp)
                            ) {
                                IconButton(onClick = { viewModel.previous() }) {
                                    Icon(
                                        imageVector = Icons.Default.SkipPrevious,
                                        contentDescription = "Previous",
                                        tint = Color.White,
                                        modifier = Modifier.size(32.dp)
                                    )
                                }

                                Surface(
                                    onClick = {
                                        val now = System.currentTimeMillis()
                                        skipAccumulatedSeconds = if (skipFeedbackIsForward == false && (now - lastTapTimeMs) < 900L) skipAccumulatedSeconds + 10 else 10
                                        lastTapTimeMs = now
                                        skipFeedbackIsForward = false
                                        viewModel.seekTo((latestState.currentPositionMs - 10_000L).coerceAtLeast(0L))
                                    },
                                    shape = CircleShape,
                                    color = Color.Black.copy(alpha = 0.45f),
                                    modifier = Modifier.size(46.dp)
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Icon(
                                            imageVector = Icons.Default.Replay10,
                                            contentDescription = "Rewind 10s",
                                            tint = Color.White,
                                            modifier = Modifier.size(26.dp)
                                        )
                                    }
                                }

                                Surface(
                                    onClick = { viewModel.togglePlayPause() },
                                    shape = CircleShape,
                                    color = Color.Black.copy(alpha = 0.56f),
                                    modifier = Modifier.size(64.dp)
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        if (playerState.isBuffering) {
                                            CircularProgressIndicator(
                                                modifier = Modifier.size(44.dp),
                                                color = Color.White.copy(alpha = if (playerState.isPausedWhileLoading) 0.55f else 0.92f),
                                                strokeWidth = 2.6.dp
                                            )
                                        }
                                        Icon(
                                            imageVector = when {
                                                playerState.isPlaying || (playerState.isBuffering && !playerState.isPausedWhileLoading) -> Icons.Default.Pause
                                                playerState.isEnded -> Icons.Default.Replay
                                                else -> Icons.Default.PlayArrow
                                            },
                                            contentDescription = "Play/Pause",
                                            tint = Color.White,
                                            modifier = Modifier.size(34.dp)
                                        )
                                    }
                                }

                                Surface(
                                    onClick = {
                                        val now = System.currentTimeMillis()
                                        skipAccumulatedSeconds = if (skipFeedbackIsForward == true && (now - lastTapTimeMs) < 900L) skipAccumulatedSeconds + 10 else 10
                                        lastTapTimeMs = now
                                        skipFeedbackIsForward = true
                                        val dur = latestState.durationMs.coerceAtLeast(1000L)
                                        viewModel.seekTo((latestState.currentPositionMs + 10_000L).coerceAtMost(dur))
                                    },
                                    shape = CircleShape,
                                    color = Color.Black.copy(alpha = 0.45f),
                                    modifier = Modifier.size(46.dp)
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Icon(
                                            imageVector = Icons.Default.Forward10,
                                            contentDescription = "Forward 10s",
                                            tint = Color.White,
                                            modifier = Modifier.size(26.dp)
                                        )
                                    }
                                }

                                IconButton(onClick = { viewModel.next() }) {
                                    Icon(
                                        imageVector = Icons.Default.SkipNext,
                                        contentDescription = "Next",
                                        tint = Color.White,
                                        modifier = Modifier.size(32.dp)
                                    )
                                }
                            }

                            // Bottom Controls Area: Exact YouTube Wireframe
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .align(Alignment.BottomCenter)
                                    .padding(horizontal = 18.dp, vertical = 8.dp)
                            ) {
                                if (showNextCountdown && isAutoplayEnabled && nextTrack != null) {
                                    SeitharolNextTrackCountdownBanner(
                                        nextTrack = nextTrack,
                                        countdownSeconds = countdownSeconds,
                                        countdownProgress = countdownProgress,
                                        onPlayNow = { viewModel.next() },
                                        onDismiss = onDismissCountdown,
                                        isDarkOverlay = true,
                                        isCountingDown = true,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(bottom = 8.dp)
                                    )
                                }

                                // Row 1: Time Left + Fit/Zoom & Exit Fullscreen Right (above scrubber, exact YT wireframe)
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = "${formatMs(displayPosition)} / ${formatMs(totalDuration)}",
                                        color = Color.White,
                                        fontFamily = OutfitFontFamily,
                                        fontWeight = FontWeight.Medium,
                                        fontSize = 12.sp
                                    )

                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Surface(
                                            onClick = {
                                                if (pinchZoomScale > 1.02f) {
                                                    pinchZoomScale = 1f
                                                    pinchPanX = 0f
                                                    pinchPanY = 0f
                                                } else {
                                                    onToggleZoomCrop()
                                                }
                                            },
                                            shape = RoundedCornerShape(8.dp),
                                            color = Color.White.copy(alpha = 0.14f)
                                        ) {
                                            Row(
                                                modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Default.AspectRatio,
                                                    contentDescription = "Zoom / Fit",
                                                    tint = Color.White,
                                                    modifier = Modifier.size(15.dp)
                                                )
                                                Text(
                                                    text = when {
                                                        pinchZoomScale > 1.02f -> "${String.format(java.util.Locale.US, "%.1f", pinchZoomScale)}x"
                                                        isZoomCrop -> "Fill"
                                                        else -> "Fit"
                                                    },
                                                    color = Color.White,
                                                    fontSize = 11.sp,
                                                    fontFamily = OutfitFontFamily,
                                                    fontWeight = FontWeight.SemiBold
                                                )
                                            }
                                        }

                                        IconButton(
                                            onClick = onDismiss,
                                            modifier = Modifier.size(36.dp)
                                        ) {
                                            Icon(
                                                imageVector = Icons.Default.FullscreenExit,
                                                contentDescription = "Exit Fullscreen",
                                                tint = Color.White,
                                                modifier = Modifier.size(24.dp)
                                            )
                                        }
                                    }
                                }

                                // Row 2: Crisp YouTube Wireframe Edge-to-Edge Video Scrubber
                                SeitharolYouTubeVideoScrubber(
                                    progress = progress,
                                    bufferedFraction = playerState.bufferedFraction,
                                    displayPositionMs = displayPosition,
                                    totalDurationMs = totalDuration,
                                    isDragging = isDraggingSlider,
                                    onValueChange = { frac ->
                                        isDraggingSlider = true
                                        seekingPosition = frac * totalDuration
                                    },
                                    onValueChangeFinished = {
                                        seekingPosition?.let { viewModel.seekTo(it.toLong()) }
                                        seekingPosition = null
                                        isDraggingSlider = false
                                    },
                                    modifier = Modifier.fillMaxWidth()
                                )

                                // Row 3: Subtle YouTube-style "More videos" swipe-up cue
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(top = 2.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(10.dp))
                                            .clickable { animateDrawerTo(true) }
                                            .padding(horizontal = 6.dp, vertical = 4.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.KeyboardArrowUp,
                                            contentDescription = "More Videos",
                                            tint = Color.White.copy(alpha = 0.85f),
                                            modifier = Modifier.size(18.dp)
                                        )
                                        Text(
                                            text = "More videos",
                                            color = Color.White.copy(alpha = 0.88f),
                                            fontFamily = OutfitFontFamily,
                                            fontWeight = FontWeight.SemiBold,
                                            fontSize = 12.sp
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                // YouTube-Style Containerless Fullscreen Slide-Up over Darkened Blurry RGB Scrim
                if (drawerProgress.value > 0.005f) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .zIndex(28f)
                            .graphicsLayer { alpha = (drawerProgress.value * 1.35f).coerceIn(0f, 1f) }
                            .background(
                                Brush.verticalGradient(
                                    colors = listOf(
                                        Color(0x88000000),
                                        Color(0xB8000000),
                                        Color(0xD9000000)
                                    )
                                )
                            )
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null
                            ) {
                                animateDrawerTo(false)
                            }
                    )

                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .zIndex(30f)
                            .graphicsLayer {
                                translationY = drawerHeightPx * (1f - drawerProgress.value)
                                alpha = (drawerProgress.value * 1.4f).coerceIn(0f, 1f)
                            }
                            .pointerInput(drawerHeightPx) {
                                detectVerticalDragGestures(
                                    onVerticalDrag = { change, dragAmount ->
                                        change.consume()
                                        val deltaFrac = -dragAmount / drawerHeightPx
                                        scope.launch {
                                            drawerProgress.snapTo((drawerProgress.value + deltaFrac).coerceIn(0f, 1f))
                                        }
                                    },
                                    onDragEnd = { animateDrawerTo(drawerProgress.value > 0.55f) },
                                    onDragCancel = { animateDrawerTo(drawerProgress.value > 0.55f) }
                                )
                            }
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .navigationBarsPadding()
                                .padding(top = 8.dp, bottom = 12.dp)
                        ) {
                            // Centered pill drag handle
                            Box(
                                modifier = Modifier
                                    .align(Alignment.CenterHorizontally)
                                    .padding(bottom = 8.dp)
                                    .width(36.dp)
                                    .height(4.dp)
                                    .clip(CircleShape)
                                    .background(Color.White.copy(alpha = 0.35f))
                            )

                            // YouTube-style Header: "More videos" title, Autoplay, and prominent Close Cross "✕"
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 18.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "More videos",
                                    color = Color.White,
                                    fontFamily = SyneFontFamily,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 16.sp
                                )

                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Surface(
                                        onClick = { viewModel.toggleAutoSuggest() },
                                        shape = RoundedCornerShape(14.dp),
                                        color = if (isAutoplayEnabled) Color(0xFFFF0033) else Color.White.copy(alpha = 0.12f)
                                    ) {
                                        Text(
                                            text = if (isAutoplayEnabled) "Autoplay ON" else "Autoplay OFF",
                                            color = Color.White,
                                            fontSize = 11.sp,
                                            fontFamily = OutfitFontFamily,
                                            fontWeight = FontWeight.SemiBold,
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                                        )
                                    }

                                    // Prominent Close Cross button
                                    IconButton(
                                        onClick = { animateDrawerTo(false) },
                                        modifier = Modifier.size(34.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Close,
                                            contentDescription = "Close More Videos",
                                            tint = Color.White,
                                            modifier = Modifier.size(22.dp)
                                        )
                                    }
                                }
                            }

                            // YouTube-style Horizontal Filter Tags (Chips)
                            var selectedDrawerTag by remember { mutableStateOf("All") }
                            val isMovieContent = com.seitharol.data.resolver.VidLinkRawMovieStreamer.isMovieTrack(track)
                            val drawerTags = remember(track.genre, track.artist) {
                                listOfNotNull(
                                    "All",
                                    if (isMovieContent) "Movies & Series" else "From your search",
                                    "Related",
                                    if (track.artist.isNotBlank()) "From ${track.artist.take(16)}" else null,
                                    "Recommended"
                                ).distinct()
                            }

                            val filteredDrawerSuggestions = remember(relatedSuggestions, selectedDrawerTag, track.artist) {
                                when {
                                    selectedDrawerTag == "All" -> relatedSuggestions
                                    selectedDrawerTag.startsWith("From ") && track.artist.isNotBlank() -> {
                                        val primary = track.artist.split(",", "&").first().trim()
                                        relatedSuggestions.filter {
                                            it.artist.contains(primary, ignoreCase = true)
                                        }.ifEmpty { relatedSuggestions }
                                    }
                                    selectedDrawerTag == "Movies & Series" -> {
                                        relatedSuggestions.filter {
                                            com.seitharol.data.resolver.VidLinkRawMovieStreamer.isMovieTrack(it)
                                        }.ifEmpty { relatedSuggestions }
                                    }
                                    else -> relatedSuggestions
                                }
                            }

                            LazyRow(
                                contentPadding = PaddingValues(horizontal = 18.dp),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(top = 10.dp, bottom = 12.dp)
                            ) {
                                items(drawerTags) { tag ->
                                    val isSelected = tag == selectedDrawerTag
                                    Surface(
                                        onClick = { selectedDrawerTag = tag },
                                        shape = RoundedCornerShape(10.dp),
                                        color = if (isSelected) Color(0xFFF5F5F5) else Color(0x33FFFFFF),
                                        contentColor = if (isSelected) Color(0xFF0F0F0F) else Color.White
                                    ) {
                                        Text(
                                            text = tag,
                                            color = if (isSelected) Color(0xFF0F0F0F) else Color.White,
                                            fontSize = 12.sp,
                                            fontFamily = OutfitFontFamily,
                                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                                        )
                                    }
                                }
                            }

                            if (filteredDrawerSuggestions.isEmpty()) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(140.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        CircularProgressIndicator(
                                            color = Color.White,
                                            strokeWidth = 2.dp,
                                            modifier = Modifier.size(18.dp)
                                        )
                                        Text(
                                            text = "Loading related videos...",
                                            color = Color.White.copy(alpha = 0.72f),
                                            fontSize = 12.5.sp,
                                            fontFamily = OutfitFontFamily
                                        )
                                    }
                                }
                            } else {
                                LazyRow(
                                    contentPadding = PaddingValues(horizontal = 18.dp),
                                    horizontalArrangement = Arrangement.spacedBy(14.dp)
                                ) {
                                    items(filteredDrawerSuggestions, key = { "fs_sug_${it.id}" }) { sugTrack ->
                                        Column(
                                            modifier = Modifier
                                                .width(235.dp)
                                                .clip(RoundedCornerShape(12.dp))
                                                .clickable {
                                                    animateDrawerTo(false)
                                                    val videoQueue = relatedSuggestions.map {
                                                        it.copy(genre = "YouTube Video", album = "YouTube Video", itag = 18, codec = "MP4")
                                                    }
                                                    val targetIdx = videoQueue.indexOfFirst { it.id == sugTrack.id }.coerceAtLeast(0)
                                                    viewModel.playQueue(videoQueue, targetIdx, isPlaylist = true)
                                                }
                                        ) {
                                            // Big 16:9 Thumbnail with Rounded Corners & Duration badge
                                            Box(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .aspectRatio(16f / 9f)
                                                    .clip(RoundedCornerShape(12.dp))
                                                    .background(Color(0xFF1F2229))
                                            ) {
                                                AsyncImage(
                                                    model = InnerTubeResolver.upgradeThumbnailUrl(sugTrack.artUrl),
                                                    contentDescription = sugTrack.title,
                                                    placeholder = appLogoPainter,
                                                    error = appLogoPainter,
                                                    fallback = appLogoPainter,
                                                    contentScale = ContentScale.Crop,
                                                    modifier = Modifier.fillMaxSize()
                                                )
                                                if (sugTrack.durationMs > 0L) {
                                                    Surface(
                                                        shape = RoundedCornerShape(4.dp),
                                                        color = Color.Black.copy(alpha = 0.85f),
                                                        modifier = Modifier
                                                            .align(Alignment.BottomEnd)
                                                            .padding(6.dp)
                                                    ) {
                                                        Text(
                                                            text = sugTrack.durationFormatted,
                                                            color = Color.White,
                                                            fontSize = 10.5.sp,
                                                            fontWeight = FontWeight.Bold,
                                                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                                        )
                                                    }
                                                }
                                            }
                                            Spacer(modifier = Modifier.height(8.dp))
                                            // Clean 2-line title & metadata without TV icon
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                verticalAlignment = Alignment.Top
                                            ) {
                                                Column(modifier = Modifier.weight(1f)) {
                                                    Text(
                                                        text = sugTrack.title,
                                                        color = Color.White,
                                                        fontFamily = OutfitFontFamily,
                                                        fontWeight = FontWeight.SemiBold,
                                                        fontSize = 13.sp,
                                                        lineHeight = 16.5.sp,
                                                        maxLines = 2,
                                                        overflow = TextOverflow.Ellipsis
                                                    )
                                                    Spacer(modifier = Modifier.height(2.dp))
                                                    Text(
                                                        text = sugTrack.artist,
                                                        color = Color.White.copy(alpha = 0.68f),
                                                        fontFamily = OutfitFontFamily,
                                                        fontSize = 11.5.sp,
                                                        maxLines = 1,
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
                }
            }
        }

        if (showFullscreenDescriptionSheet) {
            VideoDetailsDescriptionSheet(
                track = track,
                onVisitChannel = if (track.isNavigableArtist && !track.isLocalOnlyTrack) {
                    {
                        showFullscreenDescriptionSheet = false
                        onDismiss()
                        viewModel.navigateToArtist(track.artist, isChannel = true)
                    }
                } else null,
                onDismiss = { showFullscreenDescriptionSheet = false }
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ExpandedLyricsModal(
    viewModel: CascadeViewModel,
    playerState: PlayerState,
    onEditLyrics: () -> Unit = {},
    onDismiss: () -> Unit
) {
    val track = playerState.currentTrack ?: return
    val appLogoPainter = painterResource(id = R.drawable.ic_splash_logo)
    val lyricListState = rememberLazyListState()
    var userSeekingPosition by remember { mutableStateOf<Float?>(null) }
    var isUserDraggingSlider by remember { mutableStateOf(false) }

    val displayPosition = (userSeekingPosition?.toLong() ?: playerState.currentPositionMs).coerceAtLeast(0L)
    val totalDuration = playerState.durationMs.coerceAtLeast(1000L)
    val rawSliderProgress = displayPosition.toFloat() / totalDuration.toFloat()
    val sliderProgress = if (rawSliderProgress.isNaN() || rawSliderProgress.isInfinite()) 0f else rawSliderProgress.coerceIn(0f, 1f)

    var lastUserExpandedTouchMs by remember { mutableLongStateOf(0L) }

    // Immediately position at the active lyric line when Expanded Display opens so it never jumps from index 0
    LaunchedEffect(Unit) {
        if (playerState.activeLyricIndex in 0 until playerState.lyricLines.size) {
            runCatching {
                lyricListState.scrollToItem(index = playerState.activeLyricIndex, scrollOffset = 0)
            }
        }
    }

    LaunchedEffect(playerState.activeLyricIndex, playerState.lyricLines.size) {
        runCatching {
            if (playerState.activeLyricIndex !in 0 until playerState.lyricLines.size) return@LaunchedEffect
            if (lyricListState.isScrollInProgress) {
                lastUserExpandedTouchMs = System.currentTimeMillis()
                return@LaunchedEffect
            }
            val now = System.currentTimeMillis()
            if (now - lastUserExpandedTouchMs < 2200L) {
                delay((2200L - (now - lastUserExpandedTouchMs)).coerceAtLeast(100L))
            }
            val activeIdx = playerState.activeLyricIndex
            var visibleItem = lyricListState.layoutInfo.visibleItemsInfo.firstOrNull { it.index == activeIdx }
            if (visibleItem == null) {
                // Bring the neighborhood into layout first, then smoothly center onto the exact pixel midpoint
                lyricListState.scrollToItem(index = (activeIdx - 1).coerceAtLeast(0), scrollOffset = 0)
                visibleItem = lyricListState.layoutInfo.visibleItemsInfo.firstOrNull { it.index == activeIdx }
            }
            if (visibleItem != null) {
                val info = lyricListState.layoutInfo
                val itemCenter = visibleItem.offset + (visibleItem.size / 2f)
                val viewportCenter = (info.viewportStartOffset + info.viewportEndOffset) / 2f
                val delta = itemCenter - viewportCenter
                if (kotlin.math.abs(delta) > 1.5f) {
                    lyricListState.animateScrollBy(
                        value = delta,
                        animationSpec = tween(durationMillis = 420, easing = FastOutSlowInEasing)
                    )
                }
            } else {
                lyricListState.animateScrollToItem(index = activeIdx, scrollOffset = 0)
            }
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false
        )
    ) {
        Surface(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background),
            color = MaterialTheme.colorScheme.background
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .navigationBarsPadding()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 18.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(44.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .background(MaterialTheme.colorScheme.surfaceVariant)
                                .clickable { viewModel.togglePlayPause() }
                        ) {
                            AsyncImage(
                                model = InnerTubeResolver.upgradeThumbnailUrl(track.artUrl).ifBlank { R.drawable.ic_splash_logo },
                                contentDescription = track.title,
                                placeholder = appLogoPainter,
                                error = appLogoPainter,
                                fallback = appLogoPainter,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize()
                            )
                        }

                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = track.title,
                                color = MaterialTheme.colorScheme.onBackground,
                                fontFamily = SyneFontFamily,
                                fontWeight = FontWeight.Bold,
                                fontSize = 16.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = track.artist,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                fontFamily = OutfitFontFamily,
                                fontSize = 12.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant,
                            modifier = Modifier
                                .clip(RoundedCornerShape(16.dp))
                                .clickable(onClick = onEditLyrics)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Edit,
                                    contentDescription = "Edit Lyrics",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(14.dp)
                                )
                                Text(
                                    text = "Edit",
                                    fontFamily = SyneFontFamily,
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 12.5.sp,
                                    maxLines = 1,
                                    softWrap = false,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }

                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant,
                            modifier = Modifier
                                .clip(RoundedCornerShape(16.dp))
                                .clickable(onClick = onDismiss)
                                .testTag("minimize_lyrics_btn")
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp),
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp)
                            ) {
                                FullscreenMinimizeSvgIcon(
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(15.dp)
                                )
                                Text(
                                    text = "Minimize",
                                    fontFamily = SyneFontFamily,
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 12.5.sp,
                                    maxLines = 1,
                                    softWrap = false,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }



                if (playerState.lyricLines.isNotEmpty()) {
                    LyricsSyncControlBar(
                        lyricOffsetMs = playerState.lyricOffsetMs,
                        onAdjustOffset = { delta -> viewModel.adjustLyricOffset(delta) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 24.dp, vertical = 4.dp)
                    )
                }

                BoxWithConstraints(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(horizontal = 24.dp)
                ) {
                    val verticalPad = (maxHeight / 2 - 32.dp).coerceAtLeast(110.dp)
                    if (playerState.lyricLines.isEmpty()) {
                        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            if (playerState.isLyricsLoading) {
                                Column(
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(30.dp),
                                        strokeWidth = 2.5.dp,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                    Text(
                                        text = "Loading lyrics...",
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        fontFamily = OutfitFontFamily,
                                        fontSize = 15.sp
                                    )
                                }
                            } else {
                                Column(
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                                    Text(
                                        text = "No lyrics found for this track.",
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        fontFamily = OutfitFontFamily,
                                        fontSize = 16.sp
                                    )
                                    Surface(
                                        shape = RoundedCornerShape(16.dp),
                                        color = MaterialTheme.colorScheme.surfaceVariant,
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(16.dp))
                                            .clickable { viewModel.ensureLyricsLoaded(forceRetry = true) }
                                    ) {
                                        Text(
                                            text = "Retry",
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            fontFamily = OutfitFontFamily,
                                            fontWeight = FontWeight.SemiBold,
                                            fontSize = 14.sp,
                                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 7.dp)
                                        )
                                    }
                                }
                            }
                        }
                    } else {
                        SmoothSyncedLyricsList(
                            lyricLines = playerState.lyricLines,
                            activeLyricIndex = playerState.activeLyricIndex,
                            listState = lyricListState,
                            verticalPad = verticalPad,
                            isExpanded = true,
                            onUserTouch = { lastUserExpandedTouchMs = System.currentTimeMillis() },
                            onSeekTo = { ts -> viewModel.seekTo(ts) }
                        )

                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(56.dp)
                                .align(Alignment.TopCenter)
                                .background(
                                    Brush.verticalGradient(
                                        listOf(
                                            MaterialTheme.colorScheme.background,
                                            MaterialTheme.colorScheme.background.copy(alpha = 0.8f),
                                            MaterialTheme.colorScheme.background.copy(alpha = 0.25f),
                                            Color.Transparent
                                        )
                                    )
                                )
                        )

                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(68.dp)
                                .align(Alignment.BottomCenter)
                                .background(
                                    Brush.verticalGradient(
                                        listOf(
                                            Color.Transparent,
                                            MaterialTheme.colorScheme.background.copy(alpha = 0.25f),
                                            MaterialTheme.colorScheme.background.copy(alpha = 0.8f),
                                            MaterialTheme.colorScheme.background
                                        )
                                    )
                                )
                        )
                    }
                }

                Surface(
                    shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    tonalElevation = 8.dp,
                    shadowElevation = 24.dp,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp))
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp, vertical = 14.dp)
                            .navigationBarsPadding()
                    ) {
                        SeitharolProProgressBar(
                            progress = sliderProgress,
                            bufferedFraction = playerState.bufferedFraction,
                            displayPositionMs = displayPosition,
                            totalDurationMs = totalDuration,
                            isDragging = isUserDraggingSlider,
                            isPlaying = playerState.isPlaying && !playerState.isBuffering,
                            onValueChange = { frac ->
                                isUserDraggingSlider = true
                                userSeekingPosition = frac * totalDuration
                            },
                            onValueChangeFinished = {
                                userSeekingPosition?.let { pos ->
                                    viewModel.seekTo(pos.toLong())
                                }
                                userSeekingPosition = null
                                isUserDraggingSlider = false
                            }
                        )

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 8.dp),
                            horizontalArrangement = Arrangement.SpaceEvenly,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            IconButton(
                                onClick = { viewModel.previous() },
                                modifier = Modifier.size(48.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.SkipPrevious,
                                    contentDescription = "Previous",
                                    tint = MaterialTheme.colorScheme.onBackground,
                                    modifier = Modifier.size(32.dp)
                                )
                            }

                            Surface(
                                modifier = Modifier
                                    .size(56.dp)
                                    .clip(RoundedCornerShape(16.dp))
                                    .clickable { viewModel.togglePlayPause() },
                                shape = RoundedCornerShape(16.dp),
                                color = MaterialTheme.colorScheme.primary
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    if (playerState.isBuffering) {
                                        CircularProgressIndicator(
                                            modifier = Modifier.size(38.dp),
                                            color = Color.White.copy(alpha = if (playerState.isPausedWhileLoading) 0.55f else 0.92f),
                                            strokeWidth = 2.4.dp
                                        )
                                    }
                                    Icon(
                                        imageVector = when {
                                            playerState.isPlaying || (playerState.isBuffering && !playerState.isPausedWhileLoading) -> Icons.Default.Pause
                                            playerState.isEnded -> Icons.Default.Replay
                                            else -> Icons.Default.PlayArrow
                                        },
                                        contentDescription = if (playerState.isEnded) "Replay" else "Play/Pause",
                                        tint = Color.White,
                                        modifier = Modifier.size(28.dp)
                                    )
                                }
                            }

                            IconButton(
                                onClick = { viewModel.next() },
                                modifier = Modifier.size(48.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.SkipNext,
                                    contentDescription = "Next",
                                    tint = MaterialTheme.colorScheme.onBackground,
                                    modifier = Modifier.size(32.dp)
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun formatMs(ms: Long): String = formatDurationMs(ms)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlayerAudioAdjustmentSheet(
    settingsManager: AppSettingsManager,
    currentTrackQuality: com.seitharol.data.resolver.AudioQuality? = null,
    onSetTrackQuality: (com.seitharol.data.resolver.AudioQuality) -> Unit = {},
    playbackSpeed: Float = 1.0f,
    onSelectSpeed: (Float) -> Unit = {},
    loudnessGainDb: Float = 0f,
    isMuted: Boolean = false,
    onToggleMute: () -> Unit = {},
    onSelectLoudnessGain: (Float) -> Unit = {},
    onDismiss: () -> Unit
) {
    val state by settingsManager.state.collectAsState()
    val eqFrequencies = listOf("60Hz", "230Hz", "910Hz", "3.6kHz", "14kHz")

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface,
        contentColor = MaterialTheme.colorScheme.onSurface,
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 12.dp)
                .navigationBarsPadding()
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Audio Adjustments",
                    style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.onSurface
                )
                TextButton(onClick = { settingsManager.resetEqualizer() }) {
                    Text("Reset Flat", color = MaterialTheme.colorScheme.primary)
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            val switchColors = SwitchDefaults.colors(
                checkedThumbColor = MaterialTheme.colorScheme.onPrimary,
                checkedTrackColor = MaterialTheme.colorScheme.primary,
                checkedBorderColor = MaterialTheme.colorScheme.primary,
                uncheckedThumbColor = MaterialTheme.colorScheme.onSurfaceVariant,
                uncheckedTrackColor = MaterialTheme.colorScheme.surfaceVariant,
                uncheckedBorderColor = MaterialTheme.colorScheme.outline
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("5-Band Studio Equalizer", fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface)
                Switch(
                    checked = state.eqEnabled,
                    onCheckedChange = { settingsManager.setEqEnabled(it) },
                    colors = switchColors
                )
            }

            eqFrequencies.forEachIndexed { idx, freq ->
                val gain = state.eqBandsDb.getOrElse(idx) { 0f }
                Column(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(freq, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurface)
                        Text("${"%.1f".format(gain)} dB", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Slider(
                        value = gain.coerceIn(-12f, 12f),
                        onValueChange = { settingsManager.setEqBand(idx, it) },
                        valueRange = -12f..12f,
                        enabled = state.eqEnabled
                    )
                }
            }

            HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Normalize Volume", fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.onSurface)
                Switch(
                    checked = state.audioNormalization,
                    onCheckedChange = { settingsManager.setAudioNormalization(it) },
                    colors = switchColors
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Gapless Playback", fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.onSurface)
                Switch(
                    checked = state.gaplessPlayback,
                    onCheckedChange = { settingsManager.setGaplessPlayback(it) },
                    colors = switchColors
                )
            }

            HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))

            // Always On Screen toggles in Adjust sheet (Video default ON, Music default OFF)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                    Text("Always On Screen: Video", fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.onSurface)
                    Text(
                        text = "Keep screen awake during video playback (Default: On)",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = state.alwaysOnScreenVideo,
                    onCheckedChange = { settingsManager.setAlwaysOnScreenVideo(it) },
                    colors = switchColors
                )
            }
            Spacer(modifier = Modifier.height(6.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                    Text("Always On Screen: Music", fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.onSurface)
                    Text(
                        text = "Keep screen awake during music playback (Default: Off)",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = state.alwaysOnScreenMusic,
                    onCheckedChange = { settingsManager.setAlwaysOnScreenMusic(it) },
                    colors = switchColors
                )
            }

            HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))

            Text(
                text = "Volume & Audio Boost",
                fontWeight = FontWeight.SemiBold,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface
            )
            Spacer(modifier = Modifier.height(6.dp))
            com.seitharol.ui.components.SeitharolVolumeBoostSelectorRow(
                loudnessGainDb = loudnessGainDb,
                isMuted = isMuted,
                onToggleMute = onToggleMute,
                onSelectBoostGainDb = onSelectLoudnessGain
            )

            HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))

            Text(
                text = "Playback Speed",
                fontWeight = FontWeight.SemiBold,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface
            )
            Spacer(modifier = Modifier.height(6.dp))
            com.seitharol.ui.components.SeitharolSpeedSelectorRow(
                playbackSpeed = playbackSpeed,
                onSelectSpeed = onSelectSpeed
            )
            HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))

            Text(
                text = "Track Quality (Current Media)",
                fontWeight = FontWeight.SemiBold,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = "Temporary override for currently playing track",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(bottom = 8.dp)
            )

            val activeQuality = currentTrackQuality ?: state.streamingQuality
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                com.seitharol.data.resolver.AudioQuality.values().forEach { quality ->
                    val isSelected = quality == activeQuality
                    Surface(
                        onClick = { onSetTrackQuality(quality) },
                        shape = RoundedCornerShape(12.dp),
                        color = if (isSelected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant,
                        border = if (isSelected) BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.6f)) else null,
                        modifier = Modifier.weight(1f)
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 6.dp, vertical = 10.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = when (quality) {
                                    com.seitharol.data.resolver.AudioQuality.LOW -> "Saver"
                                    com.seitharol.data.resolver.AudioQuality.NORMAL -> "Normal"
                                    com.seitharol.data.resolver.AudioQuality.HIGH -> "High (HQ)"
                                },
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                maxLines = 1,
                                softWrap = false,
                                color = if (isSelected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                }
            }
            Spacer(modifier = Modifier.height(16.dp))
        }
    }
}


/**
 * YouTube Music-Style "Related" Bottom Sheet in Google Pixel Material 3 Design:
 * Shows Similar Songs/Videos ("You might also like"), Recommended Playlists & Mixes,
 * More from <Artist> (Albums & Singles), Similar Artists ("Fans might also like"),
 * and About <Artist> — all WITHOUT modifying or affecting the active Up Next queue!
 * Uses ModalBottomSheet(skipPartiallyExpanded = true) for silky-smooth slide-down physics
 * identical to the Audio Adjustments sheet.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun PlayerRelatedModalSheet(
    viewModel: CascadeViewModel,
    currentTrack: com.example.data.model.Track,
    playerState: PlayerState,
    onAddToPlaylist: (com.example.data.model.Track) -> Unit,
    onNavigateToPlaylist: (String) -> Unit,
    onNavigateToArtist: (String, Boolean) -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val relatedData by viewModel.playerRelatedData.collectAsState()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val appLogoPainter = painterResource(id = R.drawable.ic_splash_logo)
    var trackForDownload by remember { mutableStateOf<com.example.data.model.Track?>(null) }

    LaunchedEffect(currentTrack.id) {
        viewModel.loadRelatedForTrack(currentTrack)
    }

    val relatedScope = rememberCoroutineScope()
    val relatedDragOffsetY = remember { Animatable(0f) }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false
        )
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            // Darkened background behind the related sheet (YouTube style)
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.70f))
                    .clickable(
                        indication = null,
                        interactionSource = remember { MutableInteractionSource() }
                    ) { onDismiss() }
            )

            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .fillMaxHeight(0.88f)
                    .align(Alignment.BottomCenter)
                    .graphicsLayer { translationY = relatedDragOffsetY.value },
                shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
                color = MaterialTheme.colorScheme.surface,
                contentColor = MaterialTheme.colorScheme.onSurface,
                shadowElevation = 24.dp
            ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .navigationBarsPadding()
                    .padding(top = 8.dp)
                    .testTag("player_related_modal")
            ) {
            // Top Sheet Header with vertical slide-down gesture to dismiss
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .pointerInput(Unit) {
                        detectVerticalDragGestures(
                            onDragEnd = {
                                relatedScope.launch {
                                    if (relatedDragOffsetY.value > 140f) {
                                        onDismiss()
                                    } else {
                                        relatedDragOffsetY.animateTo(
                                            0f,
                                            spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessMediumLow)
                                        )
                                    }
                                }
                            },
                            onDragCancel = {
                                relatedScope.launch { relatedDragOffsetY.animateTo(0f) }
                            },
                            onVerticalDrag = { change, dragAmount ->
                                change.consume()
                                val next = (relatedDragOffsetY.value + dragAmount).coerceAtLeast(0f)
                                relatedScope.launch { relatedDragOffsetY.snapTo(next) }
                            }
                        )
                    },
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Box(
                    modifier = Modifier
                        .padding(top = 2.dp, bottom = 6.dp)
                        .width(40.dp)
                        .height(4.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f))
                )

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Related to ${currentTrack.title}",
                            fontFamily = SyneFontFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 18.sp,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Surface(
                            onClick = { viewModel.loadRelatedForTrack(currentTrack, forceReload = true) },
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant,
                            modifier = Modifier.size(38.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = Icons.Default.Refresh,
                                    contentDescription = "Refresh Related",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(19.dp)
                                )
                            }
                        }

                        Surface(
                            onClick = onDismiss,
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant,
                            modifier = Modifier.size(38.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = Icons.Default.Close,
                                    contentDescription = "Close Related",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                    }
                }
            }

            HorizontalDivider(
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp)
            )

            if (relatedData.isLoading && relatedData.relatedTracks.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        CircularProgressIndicator(
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(32.dp),
                            strokeWidth = 2.6.dp
                        )
                        Text(
                            text = "Loading related songs, playlists & artists...",
                            fontFamily = OutfitFontFamily,
                            fontSize = 13.5.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    contentPadding = PaddingValues(top = 10.dp, bottom = 36.dp),
                    verticalArrangement = Arrangement.spacedBy(22.dp)
                ) {
                    // ────────────────────────────────────────────────────────────
                    // 1. "You might also like" — YouTube Music 4-Row Horizontal Snap Grid
                    // ────────────────────────────────────────────────────────────
                    if (relatedData.relatedTracks.isNotEmpty()) {
                        item(key = "rel_you_might_also_like") {
                            val columns = remember(relatedData.relatedTracks) {
                                relatedData.relatedTracks.chunked(4)
                            }
                            Column(modifier = Modifier.fillMaxWidth()) {
                                Column(modifier = Modifier.padding(horizontal = 20.dp)) {
                                    Text(
                                        text = if (currentTrack.isVideoTrack) "Up Next & Related" else "Related tracks",
                                        fontFamily = SyneFontFamily,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 18.sp,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                    Text(
                                        text = "Tap to play without clearing Up Next",
                                        fontFamily = OutfitFontFamily,
                                        fontSize = 12.sp,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Spacer(modifier = Modifier.height(10.dp))

                                LazyRow(
                                    contentPadding = PaddingValues(horizontal = 20.dp),
                                    horizontalArrangement = Arrangement.spacedBy(14.dp)
                                ) {
                                    itemsIndexed(columns) { colIdx, colTracks ->
                                        Column(
                                            modifier = Modifier.width(305.dp),
                                            verticalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            colTracks.forEach { relTrack ->
                                                var showItemMenu by remember { mutableStateOf(false) }
                                                val isThisPlaying = playerState.currentTrack?.id == relTrack.id
                                                Surface(
                                                    onClick = {
                                                        viewModel.playRelatedTrackPreservingQueue(relTrack)
                                                    },
                                                    shape = RoundedCornerShape(14.dp),
                                                    color = if (isThisPlaying) {
                                                        MaterialTheme.colorScheme.primaryContainer
                                                    } else {
                                                        MaterialTheme.colorScheme.surfaceContainerHigh
                                                    },
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .height(62.dp)
                                                ) {
                                                    Row(
                                                        modifier = Modifier
                                                            .fillMaxSize()
                                                            .padding(horizontal = 8.dp),
                                                        verticalAlignment = Alignment.CenterVertically
                                                    ) {
                                                        AsyncImage(
                                                            model = InnerTubeResolver.upgradeThumbnailUrl(relTrack.artUrl).ifBlank { R.drawable.ic_splash_logo },
                                                            contentDescription = relTrack.title,
                                                            placeholder = appLogoPainter,
                                                            error = appLogoPainter,
                                                            fallback = appLogoPainter,
                                                            contentScale = ContentScale.Crop,
                                                            modifier = Modifier
                                                                .size(48.dp)
                                                                .clip(RoundedCornerShape(10.dp))
                                                                .background(MaterialTheme.colorScheme.surfaceVariant)
                                                        )
                                                        Spacer(modifier = Modifier.width(10.dp))
                                                        Column(
                                                            modifier = Modifier
                                                                .weight(1f)
                                                                .padding(end = 6.dp)
                                                        ) {
                                                            Text(
                                                                text = relTrack.title,
                                                                fontFamily = OutfitFontFamily,
                                                                fontWeight = FontWeight.SemiBold,
                                                                fontSize = 13.5.sp,
                                                                color = if (isThisPlaying) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface,
                                                                maxLines = 1,
                                                                overflow = TextOverflow.Ellipsis
                                                            )
                                                            Text(
                                                                text = "${relTrack.artist} • ${relTrack.durationFormatted}",
                                                                fontFamily = OutfitFontFamily,
                                                                fontSize = 11.5.sp,
                                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                                maxLines = 1,
                                                                overflow = TextOverflow.Ellipsis
                                                            )
                                                        }

                                                        // Connected Google Pixel Split-Action Pill (Play Next + 3-dot with 0.dp center radius)
                                                        Row(
                                                            verticalAlignment = Alignment.CenterVertically,
                                                            horizontalArrangement = Arrangement.spacedBy(0.dp)
                                                        ) {
                                                            Surface(
                                                                onClick = { viewModel.playNext(relTrack) },
                                                                shape = RoundedCornerShape(topStart = 10.dp, bottomStart = 10.dp, topEnd = 0.dp, bottomEnd = 0.dp),
                                                                color = MaterialTheme.colorScheme.surface,
                                                                modifier = Modifier.size(32.dp)
                                                            ) {
                                                                Box(contentAlignment = Alignment.Center) {
                                                                    Icon(
                                                                        imageVector = Icons.Default.PlaylistPlay,
                                                                        contentDescription = "Play Next",
                                                                        tint = MaterialTheme.colorScheme.primary,
                                                                        modifier = Modifier.size(18.dp)
                                                                    )
                                                                }
                                                            }
                                                            Box(
                                                                modifier = Modifier
                                                                    .width(1.dp)
                                                                    .height(18.dp)
                                                                    .background(MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f))
                                                            )
                                                            Box {
                                                                Surface(
                                                                    onClick = { showItemMenu = true },
                                                                    shape = RoundedCornerShape(topStart = 0.dp, bottomStart = 0.dp, topEnd = 10.dp, bottomEnd = 10.dp),
                                                                    color = MaterialTheme.colorScheme.surface,
                                                                    modifier = Modifier.size(32.dp)
                                                                ) {
                                                                    Box(contentAlignment = Alignment.Center) {
                                                                        Icon(
                                                                            imageVector = Icons.Default.MoreVert,
                                                                            contentDescription = "More Options",
                                                                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                                                            modifier = Modifier.size(17.dp)
                                                                        )
                                                                    }
                                                                }

                                                                DropdownMenu(
                                                                    expanded = showItemMenu,
                                                                    onDismissRequest = { showItemMenu = false },
                                                                    modifier = Modifier
                                                                        .widthIn(min = 220.dp, max = 280.dp)
                                                                        .background(MaterialTheme.colorScheme.surface)
                                                                ) {
                                                                    DropdownMenuItem(
                                                                        text = { Text("Play Now (Keep Queue)", color = MaterialTheme.colorScheme.onSurface) },
                                                                        leadingIcon = { Icon(Icons.Default.PlayArrow, null, tint = MaterialTheme.colorScheme.primary) },
                                                                        onClick = {
                                                                            showItemMenu = false
                                                                            viewModel.playRelatedTrackPreservingQueue(relTrack)
                                                                        }
                                                                    )
                                                                    DropdownMenuItem(
                                                                        text = { Text("Play Next", color = MaterialTheme.colorScheme.onSurface) },
                                                                        leadingIcon = { Icon(Icons.Default.PlaylistPlay, null, tint = MaterialTheme.colorScheme.onSurfaceVariant) },
                                                                        onClick = {
                                                                            showItemMenu = false
                                                                            viewModel.playNext(relTrack)
                                                                        }
                                                                    )
                                                                    DropdownMenuItem(
                                                                        text = { Text("Add to Queue", color = MaterialTheme.colorScheme.onSurface) },
                                                                        leadingIcon = { Icon(Icons.Default.QueueMusic, null, tint = MaterialTheme.colorScheme.onSurfaceVariant) },
                                                                        onClick = {
                                                                            showItemMenu = false
                                                                            viewModel.addToQueue(relTrack)
                                                                        }
                                                                    )
                                                                    DropdownMenuItem(
                                                                        text = { Text("Add to Playlist", color = MaterialTheme.colorScheme.onSurface) },
                                                                        leadingIcon = { Icon(Icons.Default.PlaylistAdd, null, tint = MaterialTheme.colorScheme.onSurfaceVariant) },
                                                                        onClick = {
                                                                            showItemMenu = false
                                                                            onAddToPlaylist(relTrack)
                                                                        }
                                                                    )
                                                                    if (relTrack.isNavigableArtist) {
                                                                        DropdownMenuItem(
                                                                            text = { Text("Go to Artist", color = MaterialTheme.colorScheme.onSurface) },
                                                                            leadingIcon = { Icon(Icons.Default.Person, null, tint = MaterialTheme.colorScheme.onSurfaceVariant) },
                                                                            onClick = {
                                                                                showItemMenu = false
                                                                                onNavigateToArtist(relTrack.artist, relTrack.isVideoTrack)
                                                                            }
                                                                        )
                                                                    }
                                                                    DropdownMenuItem(
                                                                        text = {
                                                                            Text(
                                                                                if (relTrack.isLiked) "Remove from Liked Songs" else "Save to Liked Songs",
                                                                                color = MaterialTheme.colorScheme.onSurface
                                                                            )
                                                                        },
                                                                        leadingIcon = {
                                                                            Icon(
                                                                                if (relTrack.isLiked) Icons.Default.Favorite else Icons.Outlined.FavoriteBorder,
                                                                                null,
                                                                                tint = if (relTrack.isLiked) SeitharolRedHeart else MaterialTheme.colorScheme.onSurfaceVariant
                                                                            )
                                                                        },
                                                                        onClick = {
                                                                            showItemMenu = false
                                                                            viewModel.toggleLike(relTrack)
                                                                        }
                                                                    )
                                                                    DropdownMenuItem(
                                                                        text = { Text("Download (Format & Quality)", color = MaterialTheme.colorScheme.onSurface) },
                                                                        leadingIcon = { Icon(Icons.Default.CloudDownload, null, tint = MaterialTheme.colorScheme.primary) },
                                                                        onClick = {
                                                                            showItemMenu = false
                                                                            trackForDownload = relTrack
                                                                        }
                                                                    )
                                                                    DropdownMenuItem(
                                                                        text = { Text("Share", color = MaterialTheme.colorScheme.onSurface) },
                                                                        leadingIcon = { Icon(Icons.Default.Share, null, tint = MaterialTheme.colorScheme.onSurfaceVariant) },
                                                                        onClick = {
                                                                            showItemMenu = false
                                                                            runCatching {
                                                                                val shareMsg = com.example.ui.components.SeitharolDeepLinkHelper.buildTrackShareMessage(relTrack)
                                                                                val sendIntent = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                                                                                    type = "text/plain"
                                                                                    putExtra(android.content.Intent.EXTRA_TEXT, shareMsg)
                                                                                }
                                                                                context.startActivity(android.content.Intent.createChooser(sendIntent, "Share Track"))
                                                                            }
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
                                }
                            }
                        }
                    }

                    // ────────────────────────────────────────────────────────────
                    // 2. "Recommended playlists & mixes" — YouTube Music Carousel
                    // ────────────────────────────────────────────────────────────
                    if (relatedData.relatedPlaylistsAndMixes.isNotEmpty()) {
                        item(key = "rel_playlists_mixes") {
                            Column(modifier = Modifier.fillMaxWidth()) {
                                Column(modifier = Modifier.padding(horizontal = 20.dp)) {
                                    Text(
                                        text = "Recommended playlists & mixes",
                                        fontFamily = SyneFontFamily,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 18.sp,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                    Text(
                                        text = "Curated stations and playlists matching this track",
                                        fontFamily = OutfitFontFamily,
                                        fontSize = 12.sp,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Spacer(modifier = Modifier.height(10.dp))

                                LazyRow(
                                    contentPadding = PaddingValues(horizontal = 20.dp),
                                    horizontalArrangement = Arrangement.spacedBy(14.dp)
                                ) {
                                    items(relatedData.relatedPlaylistsAndMixes, key = { "rel_pl_${it.browseId}" }) { col ->
                                        val targetId = col.browseId.ifBlank { col.playlistId.orEmpty() }
                                        val isMix = col.type.equals("MIX", true) || targetId.startsWith("RD") || col.title.contains("Mix", true)
                                        Column(
                                            modifier = Modifier
                                                .width(152.dp)
                                                .clip(RoundedCornerShape(14.dp))
                                                .clickable {
                                                    if (isMix) {
                                                        viewModel.playPlaylistOrMix(targetId)
                                                        onDismiss()
                                                    } else {
                                                        onNavigateToPlaylist(targetId)
                                                    }
                                                }
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .size(152.dp)
                                                    .clip(RoundedCornerShape(14.dp))
                                                    .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                                            ) {
                                                AsyncImage(
                                                    model = InnerTubeResolver.upgradeThumbnailUrl(col.thumbnailUrl).ifBlank { R.drawable.ic_splash_logo },
                                                    contentDescription = col.title,
                                                    placeholder = appLogoPainter,
                                                    error = appLogoPainter,
                                                    fallback = appLogoPainter,
                                                    contentScale = ContentScale.Crop,
                                                    modifier = Modifier.fillMaxSize()
                                                )
                                                Surface(
                                                    shape = RoundedCornerShape(6.dp),
                                                    color = Color(0xD9181A1E),
                                                    modifier = Modifier
                                                        .align(Alignment.BottomStart)
                                                        .padding(8.dp)
                                                ) {
                                                    Text(
                                                        text = if (isMix) "MIX" else "PLAYLIST",
                                                        color = Color.White,
                                                        fontSize = 9.5.sp,
                                                        fontWeight = FontWeight.ExtraBold,
                                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                                    )
                                                }
                                                Surface(
                                                    onClick = {
                                                        viewModel.playPlaylistOrMix(targetId)
                                                        onDismiss()
                                                    },
                                                    shape = RoundedCornerShape(10.dp),
                                                    color = MaterialTheme.colorScheme.primary,
                                                    modifier = Modifier
                                                        .align(Alignment.BottomEnd)
                                                        .padding(8.dp)
                                                        .size(32.dp)
                                                ) {
                                                    Box(contentAlignment = Alignment.Center) {
                                                        Icon(
                                                            imageVector = Icons.Default.PlayArrow,
                                                            contentDescription = "Play",
                                                            tint = MaterialTheme.colorScheme.onPrimary,
                                                            modifier = Modifier.size(18.dp)
                                                        )
                                                    }
                                                }
                                            }
                                            Spacer(modifier = Modifier.height(6.dp))
                                            Text(
                                                text = col.title,
                                                fontFamily = SyneFontFamily,
                                                fontWeight = FontWeight.SemiBold,
                                                fontSize = 13.5.sp,
                                                color = MaterialTheme.colorScheme.onSurface,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.padding(horizontal = 6.dp)
                                            )
                                            Text(
                                                text = col.subtitle,
                                                fontFamily = OutfitFontFamily,
                                                fontSize = 11.5.sp,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // ────────────────────────────────────────────────────────────
                    // 3. "More from <Artist>" — Albums & Singles Carousel
                    // ────────────────────────────────────────────────────────────
                    if (relatedData.artistAlbumsAndSingles.isNotEmpty()) {
                        item(key = "rel_more_from_artist") {
                            Column(modifier = Modifier.fillMaxWidth()) {
                                Column(modifier = Modifier.padding(horizontal = 20.dp)) {
                                    Text(
                                        text = "More from ${relatedData.artistName.ifBlank { currentTrack.artist }}",
                                        fontFamily = SyneFontFamily,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 18.sp,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                    Text(
                                        text = "Official albums, singles & EPs",
                                        fontFamily = OutfitFontFamily,
                                        fontSize = 12.sp,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Spacer(modifier = Modifier.height(10.dp))

                                LazyRow(
                                    contentPadding = PaddingValues(horizontal = 20.dp),
                                    horizontalArrangement = Arrangement.spacedBy(14.dp)
                                ) {
                                    items(relatedData.artistAlbumsAndSingles, key = { "rel_alb_${it.browseId}" }) { rel ->
                                        val isEp = rel.type.equals("EP", true) || Regex("\bEP\b", RegexOption.IGNORE_CASE).containsMatchIn(rel.subtitle)
                                        val isSingle = !isEp && (rel.type.equals("SINGLE", true) || rel.subtitle.contains("Single", true))
                                        val badgeLabel = when {
                                            isEp -> "EP"
                                            isSingle -> "SINGLE"
                                            else -> "ALBUM"
                                        }
                                        Column(
                                            modifier = Modifier
                                                .width(146.dp)
                                                .clip(RoundedCornerShape(14.dp))
                                                .clickable {
                                                    if (isSingle) {
                                                        viewModel.playSingleRelease(rel, relatedData.artistName.ifBlank { currentTrack.artist })
                                                    } else {
                                                        onNavigateToPlaylist(rel.browseId)
                                                    }
                                                }
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .size(146.dp)
                                                    .clip(RoundedCornerShape(14.dp))
                                                    .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                                            ) {
                                                AsyncImage(
                                                    model = InnerTubeResolver.upgradeThumbnailUrl(rel.thumbnailUrl).ifBlank { R.drawable.ic_splash_logo },
                                                    contentDescription = rel.title,
                                                    placeholder = appLogoPainter,
                                                    error = appLogoPainter,
                                                    fallback = appLogoPainter,
                                                    contentScale = ContentScale.Crop,
                                                    modifier = Modifier.fillMaxSize()
                                                )
                                                Surface(
                                                    shape = RoundedCornerShape(6.dp),
                                                    color = Color(0xD9181A1E),
                                                    modifier = Modifier
                                                        .align(Alignment.BottomStart)
                                                        .padding(8.dp)
                                                ) {
                                                    Text(
                                                        text = badgeLabel,
                                                        color = Color.White,
                                                        fontSize = 9.5.sp,
                                                        fontWeight = FontWeight.ExtraBold,
                                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                                    )
                                                }
                                            }
                                            Spacer(modifier = Modifier.height(6.dp))
                                            Text(
                                                text = rel.title,
                                                fontFamily = SyneFontFamily,
                                                fontWeight = FontWeight.SemiBold,
                                                fontSize = 13.5.sp,
                                                color = MaterialTheme.colorScheme.onSurface,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.padding(horizontal = 6.dp)
                                            )
                                            Text(
                                                text = rel.subtitle.ifBlank { if (isEp) "EP" else if (isSingle) "Single" else "Album" },
                                                fontFamily = OutfitFontFamily,
                                                fontSize = 11.5.sp,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // ────────────────────────────────────────────────────────────
                    // 4. "Similar artists" ("Fans might also like")
                    // ────────────────────────────────────────────────────────────
                    if (relatedData.similarArtists.isNotEmpty()) {
                        item(key = "rel_similar_artists") {
                            Column(modifier = Modifier.fillMaxWidth()) {
                                Column(modifier = Modifier.padding(horizontal = 20.dp)) {
                                    Text(
                                        text = "Similar artists",
                                        fontFamily = SyneFontFamily,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 18.sp,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                    Text(
                                        text = "Fans might also like",
                                        fontFamily = OutfitFontFamily,
                                        fontSize = 12.sp,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Spacer(modifier = Modifier.height(12.dp))

                                LazyRow(
                                    contentPadding = PaddingValues(horizontal = 20.dp),
                                    horizontalArrangement = Arrangement.spacedBy(16.dp)
                                ) {
                                    items(relatedData.similarArtists, key = { "rel_sim_${it.browseId}" }) { sim ->
                                        Column(
                                            horizontalAlignment = Alignment.CenterHorizontally,
                                            modifier = Modifier
                                                .width(100.dp)
                                                .clip(RoundedCornerShape(14.dp))
                                                .clickable {
                                                    onNavigateToArtist(sim.name, false)
                                                }
                                                .padding(vertical = 4.dp)
                                        ) {
                                            val profileSvgPainter = painterResource(id = R.drawable.ic_artist_profile_svg)
                                            AsyncImage(
                                                model = InnerTubeResolver.upgradeThumbnailUrl(sim.avatarUrl).ifBlank { R.drawable.ic_artist_profile_svg },
                                                contentDescription = sim.name,
                                                placeholder = profileSvgPainter,
                                                error = profileSvgPainter,
                                                fallback = profileSvgPainter,
                                                contentScale = ContentScale.Crop,
                                                modifier = Modifier
                                                    .size(84.dp)
                                                    .clip(CircleShape)
                                                    .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                                            )
                                            Spacer(modifier = Modifier.height(6.dp))
                                            Text(
                                                text = sim.name,
                                                fontFamily = OutfitFontFamily,
                                                fontWeight = FontWeight.SemiBold,
                                                fontSize = 13.sp,
                                                color = MaterialTheme.colorScheme.onSurface,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                textAlign = androidx.compose.ui.text.style.TextAlign.Center
                                            )
                                            if (sim.subscribers.isNotBlank()) {
                                                Text(
                                                    text = sim.subscribers,
                                                    fontFamily = OutfitFontFamily,
                                                    fontSize = 11.sp,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                    textAlign = androidx.compose.ui.text.style.TextAlign.Center
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // ────────────────────────────────────────────────────────────
                    // 5. "About the artist" — Google Pixel Tonal Bio Card
                    // ────────────────────────────────────────────────────────────
                    if (currentTrack.isNavigableArtist && !currentTrack.isLocalOnlyTrack) {
                        item(key = "rel_about_artist") {
                            Surface(
                                shape = RoundedCornerShape(22.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                border = androidx.compose.foundation.BorderStroke(
                                    1.dp,
                                    MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)
                                ),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 20.dp)
                                    .clickable {
                                        onNavigateToArtist(
                                            relatedData.artistName.ifBlank { currentTrack.artist },
                                            playerState.isVideoMode || currentTrack.isVideoTrack
                                        )
                                    }
                            ) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(18.dp),
                                    verticalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                                    ) {
                                        AsyncImage(
                                            model = InnerTubeResolver.upgradeThumbnailUrl(relatedData.artistAvatarUrl).ifBlank { R.drawable.ic_splash_logo },
                                            contentDescription = relatedData.artistName,
                                            placeholder = appLogoPainter,
                                            error = appLogoPainter,
                                            fallback = appLogoPainter,
                                            contentScale = ContentScale.Crop,
                                            modifier = Modifier
                                                .size(56.dp)
                                                .clip(RoundedCornerShape(14.dp))
                                                .background(MaterialTheme.colorScheme.surfaceVariant)
                                        )
                                        Column(modifier = Modifier.weight(1f)) {

                                            Text(
                                                text = relatedData.artistName.ifBlank { currentTrack.artist },
                                                fontFamily = SyneFontFamily,
                                                fontWeight = FontWeight.Bold,
                                                fontSize = 17.sp,
                                                color = MaterialTheme.colorScheme.onSurface,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            if (relatedData.artistSubscribers.isNotBlank()) {
                                                Text(
                                                    text = relatedData.artistSubscribers,
                                                    fontFamily = OutfitFontFamily,
                                                    fontSize = 12.sp,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                            }
                                        }
                                        Surface(
                                            shape = RoundedCornerShape(12.dp),
                                            color = MaterialTheme.colorScheme.primaryContainer
                                        ) {
                                            Text(
                                                text = "View",
                                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                                fontFamily = OutfitFontFamily,
                                                fontWeight = FontWeight.Bold,
                                                fontSize = 12.sp,
                                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                                            )
                                        }
                                    }

                                    if (relatedData.artistDescription.isNotBlank()) {
                                        Text(
                                            text = relatedData.artistDescription,
                                            fontFamily = OutfitFontFamily,
                                            fontSize = 12.5.sp,
                                            lineHeight = 18.sp,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 4,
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
        }
        }
    }

    trackForDownload?.let { dlTrack ->
        com.example.ui.components.TrackDownloadFormatQualitySheet(
            track = dlTrack,
            onDismiss = { trackForDownload = null },
            onConfirmDownload = { chosenTier ->
                viewModel.startDownload(dlTrack, chosenTier)
                trackForDownload = null
            }
        )
    }
}


/**
 * Recomposition-isolated, low-RAM optimized synchronized lyrics list:
 * - Skips recomposition on slider progress ticks because it only observes [lyricLines] and [activeLyricIndex].
 * - Uses stable item keys and contentTypes so Compose recycles item compositions without reallocating.
 * - Keeps text fontSize and lineHeight constant across active/inactive transitions to eliminate expensive
 *   main-thread StaticLayout text re-measurement and vertical layout jumps during scroll; applies active
 *   line emphasis purely via GPU-accelerated graphicsLayer (scaleX, scaleY, alpha).
 */
@Composable
private fun LyricsSyncControlBar(
    lyricOffsetMs: Long,
    onAdjustOffset: (Long) -> Unit,
    modifier: Modifier = Modifier
) {
    val offsetSec = lyricOffsetMs / 1000.0
    val offsetLabel = if (lyricOffsetMs == 0L) "Sync 0.0s"
    else String.format(java.util.Locale.US, "%+.1fs", offsetSec)

    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.72f),
            modifier = Modifier
                .clip(RoundedCornerShape(12.dp))
                .clickable { onAdjustOffset(-500L) }
        ) {
            Text(
                text = "-0.5s",
                fontFamily = OutfitFontFamily,
                fontWeight = FontWeight.SemiBold,
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp)
            )
        }
        Spacer(modifier = Modifier.width(8.dp))
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = if (lyricOffsetMs != 0L) {
                MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)
            } else {
                MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.50f)
            },
            modifier = Modifier
                .clip(RoundedCornerShape(12.dp))
                .clickable { if (lyricOffsetMs != 0L) onAdjustOffset(-lyricOffsetMs) }
        ) {
            Text(
                text = offsetLabel,
                fontFamily = OutfitFontFamily,
                fontWeight = FontWeight.Bold,
                fontSize = 12.sp,
                color = if (lyricOffsetMs != 0L) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp)
            )
        }
        Spacer(modifier = Modifier.width(8.dp))
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.72f),
            modifier = Modifier
                .clip(RoundedCornerShape(12.dp))
                .clickable { onAdjustOffset(500L) }
        ) {
            Text(
                text = "+0.5s",
                fontFamily = OutfitFontFamily,
                fontWeight = FontWeight.SemiBold,
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp)
            )
        }
    }
}

@Composable
private fun SmoothSyncedLyricsList(
    lyricLines: List<com.example.data.model.LyricsLine>,
    activeLyricIndex: Int,
    listState: androidx.compose.foundation.lazy.LazyListState,
    verticalPad: androidx.compose.ui.unit.Dp,
    isExpanded: Boolean,
    onUserTouch: () -> Unit,
    onSeekTo: (Long) -> Unit
) {
    LaunchedEffect(listState.isScrollInProgress) {
        if (listState.isScrollInProgress) {
            onUserTouch()
        }
    }

    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(top = verticalPad, bottom = verticalPad)
    ) {
        itemsIndexed(
            items = lyricLines,
            key = { index, line -> "${index}_${line.timestampMs}" },
            contentType = { _, line -> if (line.isInstrumental) 0 else 1 }
        ) { index, line ->
            val isCurrent = index == activeLyricIndex
            val lineScale by animateFloatAsState(
                targetValue = if (isCurrent) (if (isExpanded) 1.07f else 1.05f) else 0.94f,
                animationSpec = tween(durationMillis = 180, easing = LinearOutSlowInEasing),
                label = "smooth_lyric_scale"
            )
            val lineAlpha by animateFloatAsState(
                targetValue = if (isCurrent) 1f else 0.44f,
                animationSpec = tween(durationMillis = 180, easing = LinearOutSlowInEasing),
                label = "smooth_lyric_alpha"
            )

            if (line.isInstrumental) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .graphicsLayer {
                            scaleX = lineScale
                            scaleY = lineScale
                            alpha = lineAlpha
                        }
                        .padding(vertical = if (isExpanded) 14.dp else 10.dp),
                    contentAlignment = Alignment.Center
                ) {
                    InstrumentalGapMusicNoteIndicator(
                        tint = if (isCurrent) Color.White else Color.White.copy(alpha = 0.55f),
                        isActive = isCurrent,
                        modifier = Modifier
                    )
                }
            } else {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier
                        .fillMaxWidth()
                        .graphicsLayer {
                            scaleX = lineScale
                            scaleY = lineScale
                            alpha = lineAlpha
                        }
                        .padding(vertical = if (isExpanded) 12.dp else 9.dp, horizontal = 12.dp)
                        .clickable { onSeekTo(line.timestampMs) }
                ) {
                    Text(
                        text = line.text,
                        color = if (isCurrent) MaterialTheme.colorScheme.onBackground else MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = if (isExpanded) 21.sp else 18.sp,
                        lineHeight = if (isExpanded) 29.sp else 25.sp,
                        fontFamily = if (isExpanded) SyneFontFamily else OutfitFontFamily,
                        fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.Medium,
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                        modifier = Modifier.fillMaxWidth()
                    )
                    if (!line.translation.isNullOrBlank()) {
                        Text(
                            text = line.translation,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontSize = if (isExpanded) 14.5.sp else 13.sp,
                            lineHeight = if (isExpanded) 20.sp else 18.sp,
                            fontFamily = OutfitFontFamily,
                            fontWeight = FontWeight.Normal,
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 3.dp)
                        )
                    }
                }
            }
        }
    }
}
