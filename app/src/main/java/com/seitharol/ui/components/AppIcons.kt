package com.seitharol.ui.components

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.util.LruCache
import android.util.Size
import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size as ComposeSize
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.compose.AsyncImagePainter
import coil.compose.rememberAsyncImagePainter
import coil.request.ImageRequest
import com.example.R
import com.seitharol.data.preferences.AppSettingsManager
import com.seitharol.util.ThumbnailTargetSize
import com.seitharol.util.ThumbnailUrlOptimizer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Exact requested Home Nav SVG:
 * <svg width="20" height="20" viewBox="0 0 24 24" fill="none" stroke="#ffffff" stroke-width="1.8" stroke-linejoin="round"><path d="M4 11l8-7 8 7v9H4z"/></svg>
 */
@Composable
fun HomeNavSvgIcon(
    tint: Color = Color(0xFFFFFFFF),
    modifier: Modifier = Modifier.size(20.dp)
) {
    Canvas(modifier = modifier) {
        val sx = size.width / 24f
        val sy = size.height / 24f
        val path = Path().apply {
            moveTo(4f * sx, 11f * sy)
            lineTo(12f * sx, 4f * sy)
            lineTo(20f * sx, 11f * sy)
            lineTo(20f * sx, 20f * sy)
            lineTo(4f * sx, 20f * sy)
            close()
        }
        drawPath(
            path = path,
            color = tint,
            style = Stroke(width = 1.8f * sx, join = StrokeJoin.Round, cap = StrokeCap.Round)
        )
    }
}

/**
 * Crisp Vector SVG Chevron Right (`>`) replacement so no ASCII '>' is ever rendered in UI text.
 */
@Composable
fun ChevronRightSvgIcon(
    tint: Color = MaterialTheme.colorScheme.onSurface,
    modifier: Modifier = Modifier.size(16.dp)
) {
    Canvas(modifier = modifier) {
        val sx = size.width / 24f
        val sy = size.height / 24f
        val path = Path().apply {
            moveTo(9f * sx, 6f * sy)
            lineTo(15f * sx, 12f * sy)
            lineTo(9f * sx, 18f * sy)
        }
        drawPath(
            path = path,
            color = tint,
            style = Stroke(width = 2.2f * sx, cap = StrokeCap.Round, join = StrokeJoin.Round)
        )
    }
}

/**
 * Profile SVG Icon used for Suggested Artists & Artist Avatars before loading or when no avatar exists
 * (replaces the old single-letter initial fallback across every page).
 */
@Composable
fun ArtistProfileSvgIcon(
    tint: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    modifier: Modifier = Modifier.size(38.dp)
) {
    Canvas(modifier = modifier) {
        val sx = size.width / 24f
        val sy = size.height / 24f
        val stroke = Stroke(width = 1.85f * sx, cap = StrokeCap.Round, join = StrokeJoin.Round)

        // Head circle
        drawCircle(
            color = tint,
            radius = 4.4f * sx,
            center = Offset(12f * sx, 7.5f * sy),
            style = stroke
        )

        // Shoulders arc
        val bodyPath = Path().apply {
            moveTo(4.2f * sx, 20.4f * sy)
            cubicTo(
                4.2f * sx, 16.4f * sy,
                7.7f * sx, 13.8f * sy,
                12.0f * sx, 13.8f * sy
            )
            cubicTo(
                16.3f * sx, 13.8f * sy,
                19.8f * sx, 16.4f * sy,
                19.8f * sx, 20.4f * sy
            )
        }
        drawPath(path = bodyPath, color = tint, style = stroke)
    }
}

/**
 * Memory-cached Local Video Frame Preface / Thumbnail Extractor.
 * Extracts a real frame from local MP4/MKV/WebM/MOV files or MediaStore video URIs so local videos
 * always display their actual video thumbnail preface instead of a blank or generic icon.
 */
object LocalVideoFrameCache {
    private val bitmapCache = LruCache<String, ImageBitmap>(36)

    fun getCached(key: String): ImageBitmap? {
        if (key.isBlank()) return null
        return bitmapCache.get(key)
    }

    fun isLocalVideoSource(urlOrPath: String?): Boolean {
        if (urlOrPath.isNullOrBlank()) return false
        val lower = urlOrPath.lowercase().trim()
        return lower.startsWith("content://media/external/video") ||
            lower.startsWith("content://media/internal/video") ||
            lower.endsWith(".mp4") ||
            lower.endsWith(".mkv") ||
            lower.endsWith(".webm") ||
            lower.endsWith(".mov") ||
            lower.endsWith(".m4v") ||
            lower.contains("_video_mp4")
    }

    suspend fun loadVideoFrameThumbnail(context: Context, sourceUriOrPath: String): ImageBitmap? =
        withContext(Dispatchers.IO) {
            if (sourceUriOrPath.isBlank()) return@withContext null
            bitmapCache.get(sourceUriOrPath)?.let { return@withContext it }

            val extracted: Bitmap? = runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && sourceUriOrPath.startsWith("content://")) {
                    val uri = Uri.parse(sourceUriOrPath)
                    context.contentResolver.loadThumbnail(uri, Size(320, 200), null)
                } else null
            }.getOrNull() ?: runCatching {
                val retriever = MediaMetadataRetriever()
                try {
                    val decoded = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q &&
                        sourceUriOrPath.startsWith("content://")
                    ) {
                        runCatching {
                            context.contentResolver.loadThumbnail(
                                Uri.parse(sourceUriOrPath),
                                android.util.Size(320, 180),
                                null
                            )
                        }.getOrNull()
                    } else null
                    if (decoded != null) {
                        decoded
                    } else {
                        when {
                            sourceUriOrPath.startsWith("content://") -> {
                                retriever.setDataSource(context, Uri.parse(sourceUriOrPath))
                            }
                            sourceUriOrPath.startsWith("file://") -> {
                                val rawPath = Uri.parse(sourceUriOrPath).path ?: sourceUriOrPath.removePrefix("file://")
                                retriever.setDataSource(rawPath)
                            }
                            sourceUriOrPath.startsWith("/") -> {
                                retriever.setDataSource(sourceUriOrPath)
                            }
                            else -> return@runCatching null
                        }
                        retriever.getFrameAtTime(1_000_000L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                            ?: retriever.getFrameAtTime(0L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                            ?: retriever.frameAtTime
                    }
                } finally {
                    runCatching { retriever.release() }
                }
            }.getOrNull()

            if (extracted != null) {
                val scaled = runCatching {
                    val targetW = 320
                    val ratio = extracted.height.toFloat() / extracted.width.coerceAtLeast(1).toFloat()
                    val targetH = (targetW * ratio).toInt().coerceIn(90, 320)
                    if (extracted.width > targetW * 1.3f) {
                        Bitmap.createScaledBitmap(extracted, targetW, targetH, true)
                    } else {
                        extracted
                    }
                }.getOrDefault(extracted)
                val imgBitmap = scaled.asImageBitmap()
                bitmapCache.put(sourceUriOrPath, imgBitmap)
                imgBitmap
            } else {
                null
            }
        }
}

/**
 * Universal Media Thumbnail Composable that seamlessly supports both remote HTTP artwork AND
 * local video frame extraction (`content://media/external/video/...`, `.mp4`, `.mkv`, `.webm`).
 */
@Composable
fun UniversalMediaThumbnail(
    artUrl: String,
    localPath: String? = null,
    isVideo: Boolean = false,
    contentDescription: String? = null,
    contentScale: ContentScale = ContentScale.Crop,
    targetSize: ThumbnailTargetSize = ThumbnailTargetSize.LIST_THUMB,
    preventPortraitCrop: Boolean = isVideo,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val thumbnailSettings by remember { AppSettingsManager.getInstance(context) }.state.collectAsState()
    val optimizedArtUrl = remember(artUrl, thumbnailSettings.thumbnailQuality, targetSize) {
        ThumbnailUrlOptimizer.optimize(artUrl, thumbnailSettings.thumbnailQuality, targetSize, context)
    }
    val appLogoPainter = painterResource(id = R.drawable.ic_splash_logo)
    val videoCandidateSource = remember(artUrl, localPath, isVideo) {
        when {
            LocalVideoFrameCache.isLocalVideoSource(artUrl) -> artUrl
            LocalVideoFrameCache.isLocalVideoSource(localPath) -> localPath.orEmpty()
            isVideo && !localPath.isNullOrBlank() && (localPath.startsWith("/") || localPath.startsWith("file://") || localPath.startsWith("content://")) -> localPath
            else -> ""
        }
    }

    val isHttpArt = artUrl.startsWith("http://", ignoreCase = true) || artUrl.startsWith("https://", ignoreCase = true)
    var videoFrame by remember(videoCandidateSource) {
        mutableStateOf(LocalVideoFrameCache.getCached(videoCandidateSource))
    }

    LaunchedEffect(videoCandidateSource, isHttpArt) {
        if (!isHttpArt && videoCandidateSource.isNotBlank() && videoFrame == null) {
            videoFrame = LocalVideoFrameCache.loadVideoFrameThumbnail(context, videoCandidateSource)
        }
    }

    when {
        videoFrame != null -> {
            val frame = videoFrame!!
            val isPortraitFrame = preventPortraitCrop && frame.height > (frame.width * 1.05f)
            if (isPortraitFrame) {
                Box(modifier = modifier.background(Color(0xFF101114)), contentAlignment = Alignment.Center) {
                    Image(
                        bitmap = frame,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize().alpha(0.32f)
                    )
                    Image(
                        bitmap = frame,
                        contentDescription = contentDescription,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.fillMaxSize()
                    )
                }
            } else {
                Image(
                    bitmap = frame,
                    contentDescription = contentDescription,
                    contentScale = contentScale,
                    modifier = modifier
                )
            }
        }
        artUrl.isNotBlank() && !LocalVideoFrameCache.isLocalVideoSource(artUrl) -> {
            if (preventPortraitCrop && contentScale == ContentScale.Crop) {
                val request = remember(optimizedArtUrl, context) {
                    ImageRequest.Builder(context)
                        .data(optimizedArtUrl)
                        .crossfade(false)
                        .build()
                }
                val painter = rememberAsyncImagePainter(
                    model = request,
                    placeholder = appLogoPainter,
                    error = appLogoPainter,
                    fallback = appLogoPainter
                )
                val intrinsic = painter.intrinsicSize
                val isPortraitArt = painter.state is AsyncImagePainter.State.Success &&
                    intrinsic.width > 0f &&
                    intrinsic.height > intrinsic.width * 1.05f
                if (isPortraitArt) {
                    Box(modifier = modifier.background(Color(0xFF101114)), contentAlignment = Alignment.Center) {
                        Image(
                            painter = painter,
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize().alpha(0.30f)
                        )
                        Image(
                            painter = painter,
                            contentDescription = contentDescription,
                            contentScale = ContentScale.Fit,
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                } else {
                    Image(
                        painter = painter,
                        contentDescription = contentDescription,
                        contentScale = contentScale,
                        modifier = modifier
                    )
                }
            } else {
                AsyncImage(
                    model = optimizedArtUrl,
                    contentDescription = contentDescription,
                    placeholder = appLogoPainter,
                    error = appLogoPainter,
                    fallback = appLogoPainter,
                    contentScale = contentScale,
                    modifier = modifier
                )
            }
        }
        else -> {
            Image(
                painter = appLogoPainter,
                contentDescription = contentDescription,
                contentScale = contentScale,
                modifier = modifier
            )
        }
    }
}

/**
 * Studio Headphone SVG Icon for "Fresh New Music" cards on HomeScreen.
 */
@Composable
fun HeadphoneSvgIcon(
    tint: Color = Color.White,
    modifier: Modifier = Modifier.size(20.dp)
) {
    Canvas(modifier = modifier) {
        val sx = size.width / 24f
        val sy = size.height / 24f
        val strokeWidth = 2.0f * sx

        // Headband arch
        val bandPath = Path().apply {
            moveTo(4f * sx, 14f * sy)
            lineTo(4f * sx, 11.5f * sy)
            cubicTo(
                4f * sx, 6.5f * sy,
                20f * sx, 6.5f * sy,
                20f * sx, 11.5f * sy
            )
            lineTo(20f * sx, 14f * sy)
        }
        drawPath(
            path = bandPath,
            color = tint,
            style = Stroke(width = strokeWidth, cap = StrokeCap.Round, join = StrokeJoin.Round)
        )

        // Left ear cup
        drawRoundRect(
            color = tint,
            topLeft = Offset(3f * sx, 13f * sy),
            size = ComposeSize(4.2f * sx, 6.5f * sy),
            cornerRadius = CornerRadius(1.8f * sx, 1.8f * sy),
            style = Fill
        )

        // Right ear cup
        drawRoundRect(
            color = tint,
            topLeft = Offset(16.8f * sx, 13f * sy),
            size = ComposeSize(4.2f * sx, 6.5f * sy),
            cornerRadius = CornerRadius(1.8f * sx, 1.8f * sy),
            style = Fill
        )
    }
}

/**
 * Notification Bell SVG Icon with integrated Alert UI (ringing waves + live unread alert dot).
 * PERFORMANCE FIX: Only allocates an InfiniteTransition when [hasUnreadAlert] is true, eliminating
 * 60fps idle recomposition overhead on HomeScreen!
 */
@Composable
fun NotificationBellAlertSvgIcon(
    tint: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    hasUnreadAlert: Boolean = false,
    alertDotColor: Color = Color(0xFFFFB74D),
    modifier: Modifier = Modifier.size(22.dp)
) {
    val pulseScale = if (hasUnreadAlert) {
        val infiniteTransition = rememberInfiniteTransition(label = "notif_alert_pulse")
        val animated by infiniteTransition.animateFloat(
            initialValue = 0.90f,
            targetValue = 1.22f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 850, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse
            ),
            label = "notif_dot_scale"
        )
        animated
    } else {
        1.0f
    }

    Box(modifier = modifier, contentAlignment = Alignment.Center) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val sx = size.width / 24f
            val sy = size.height / 24f
            val stroke = Stroke(width = 1.9f * sx, cap = StrokeCap.Round, join = StrokeJoin.Round)

            // Bell body
            val bellPath = Path().apply {
                moveTo(18f * sx, 8.5f * sy)
                cubicTo(
                    18f * sx, 5.0f * sy,
                    15.3f * sx, 2.8f * sy,
                    12f * sx, 2.8f * sy
                )
                cubicTo(
                    8.7f * sx, 2.8f * sy,
                    6f * sx, 5.0f * sy,
                    6f * sx, 8.5f * sy
                )
                cubicTo(
                    6f * sx, 13.5f * sy,
                    4.0f * sx, 15.2f * sy,
                    4.0f * sx, 16.5f * sy
                )
                lineTo(20.0f * sx, 16.5f * sy)
                cubicTo(
                    20.0f * sx, 15.2f * sy,
                    18f * sx, 13.5f * sy,
                    18f * sx, 8.5f * sy
                )
                close()
            }
            drawPath(path = bellPath, color = tint, style = stroke)

            // Bell clapper
            val clapperPath = Path().apply {
                moveTo(10.0f * sx, 19.2f * sy)
                cubicTo(
                    10.6f * sx, 20.6f * sy,
                    13.4f * sx, 20.6f * sy,
                    14.0f * sx, 19.2f * sy
                )
            }
            drawPath(path = clapperPath, color = tint, style = stroke)

            if (hasUnreadAlert) {
                // Subtle acoustic alert arc on top-left of bell
                val wavePath = Path().apply {
                    moveTo(4.2f * sx, 4.5f * sy)
                    cubicTo(2.6f * sx, 6.0f * sy, 2.3f * sx, 8.2f * sy, 3.2f * sx, 10.0f * sy)
                }
                drawPath(
                    path = wavePath,
                    color = alertDotColor,
                    style = Stroke(width = 1.6f * sx, cap = StrokeCap.Round)
                )

                // Outer glow halo for unread alert badge
                drawCircle(
                    color = alertDotColor.copy(alpha = 0.32f),
                    radius = 4.2f * sx * pulseScale,
                    center = Offset(18.2f * sx, 5.5f * sy)
                )
                // Crisp inner alert dot
                drawCircle(
                    color = alertDotColor,
                    radius = 3.0f * sx,
                    center = Offset(18.2f * sx, 5.5f * sy)
                )
            }
        }
    }
}

/**
 * Upgraded Sleek 4-Corner Outward Expand SVG icon for Fullscreen Lyrics.
 */
@Composable
fun FullscreenExpandSvgIcon(
    tint: Color = Color.White,
    modifier: Modifier = Modifier.size(20.dp)
) {
    Canvas(modifier = modifier) {
        val sx = size.width / 24f
        val sy = size.height / 24f
        val stroke = Stroke(width = 2.1f * sx, cap = StrokeCap.Round, join = StrokeJoin.Round)
        val path = Path().apply {
            // Top-Left corner bracket + diagonal ray
            moveTo(3.5f * sx, 9f * sy)
            lineTo(3.5f * sx, 3.5f * sy)
            lineTo(9f * sx, 3.5f * sy)
            moveTo(3.5f * sx, 3.5f * sy)
            lineTo(9.5f * sx, 9.5f * sy)

            // Top-Right corner bracket + diagonal ray
            moveTo(15f * sx, 3.5f * sy)
            lineTo(20.5f * sx, 3.5f * sy)
            lineTo(20.5f * sx, 9f * sy)
            moveTo(20.5f * sx, 3.5f * sy)
            lineTo(14.5f * sx, 9.5f * sy)

            // Bottom-Left corner bracket + diagonal ray
            moveTo(3.5f * sx, 15f * sy)
            lineTo(3.5f * sx, 20.5f * sy)
            lineTo(9f * sx, 20.5f * sy)
            moveTo(3.5f * sx, 20.5f * sy)
            lineTo(9.5f * sx, 14.5f * sy)

            // Bottom-Right corner bracket + diagonal ray
            moveTo(15f * sx, 20.5f * sy)
            lineTo(20.5f * sx, 20.5f * sy)
            lineTo(20.5f * sx, 15f * sy)
            moveTo(20.5f * sx, 20.5f * sy)
            lineTo(14.5f * sx, 14.5f * sy)
        }
        drawPath(path = path, color = tint, style = stroke)
    }
}

/**
 * Upgraded Sleek 4-Corner Inward Minimize / Collapse Fullscreen SVG icon.
 */
@Composable
fun FullscreenMinimizeSvgIcon(
    tint: Color = Color.White,
    modifier: Modifier = Modifier.size(20.dp)
) {
    Canvas(modifier = modifier) {
        val sx = size.width / 24f
        val sy = size.height / 24f
        val stroke = Stroke(width = 2.1f * sx, cap = StrokeCap.Round, join = StrokeJoin.Round)
        val path = Path().apply {
            // Top-Left inward arrow
            moveTo(4f * sx, 9.5f * sy)
            lineTo(9.5f * sx, 9.5f * sy)
            lineTo(9.5f * sx, 4f * sy)
            moveTo(3.5f * sx, 3.5f * sy)
            lineTo(9.5f * sx, 9.5f * sy)

            // Top-Right inward arrow
            moveTo(14.5f * sx, 4f * sy)
            lineTo(14.5f * sx, 9.5f * sy)
            lineTo(20f * sx, 9.5f * sy)
            moveTo(20.5f * sx, 3.5f * sy)
            lineTo(14.5f * sx, 9.5f * sy)

            // Bottom-Left inward arrow
            moveTo(4f * sx, 14.5f * sy)
            lineTo(9.5f * sx, 14.5f * sy)
            lineTo(9.5f * sx, 20f * sy)
            moveTo(3.5f * sx, 20.5f * sy)
            lineTo(9.5f * sx, 14.5f * sy)

            // Bottom-Right inward arrow
            moveTo(20f * sx, 14.5f * sy)
            lineTo(14.5f * sx, 14.5f * sy)
            lineTo(14.5f * sx, 20f * sy)
            moveTo(20.5f * sx, 20.5f * sy)
            lineTo(14.5f * sx, 14.5f * sy)
        }
        drawPath(path = path, color = tint, style = stroke)
    }
}

/**
 * Animated Music Note SVG indicator for instrumental intros, outros, and vocal gaps >= 4.5s.
 */
@Composable
fun InstrumentalGapMusicNoteIndicator(
    tint: Color = Color.White,
    isActive: Boolean = true,
    modifier: Modifier = Modifier
) {
    val scale = if (isActive) {
        val infiniteTransition = rememberInfiniteTransition(label = "instrumental_pulse")
        val pulse by infiniteTransition.animateFloat(
            initialValue = 0.88f,
            targetValue = 1.18f,
            animationSpec = infiniteRepeatable(
                animation = tween(680, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse
            ),
            label = "note_scale"
        )
        pulse
    } else {
        0.92f
    }

    Row(
        modifier = modifier.padding(vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Canvas(modifier = Modifier.size(28.dp).scale(scale)) {
            val sx = size.width / 24f
            val sy = size.height / 24f
            val path = Path().apply {
                moveTo(9f * sx, 18f * sy)
                lineTo(9f * sx, 5f * sy)
                lineTo(21f * sx, 3f * sy)
                lineTo(21f * sx, 16f * sy)
            }
            drawPath(path, color = tint, style = Stroke(width = 2f * sx, cap = StrokeCap.Round, join = StrokeJoin.Round))
            drawCircle(color = tint, radius = 3f * sx, center = Offset(6f * sx, 18f * sy))
            drawCircle(color = tint, radius = 3f * sx, center = Offset(18f * sx, 16f * sy))
        }
    }
}

/**
 * Playlist / Album Thumbnail with First Video Thumbnail + Floating Playlist SVG at Bottom-Right.
 * In Library: if empty, renders a Donut-shaped placeholder with the Playlist SVG at Bottom-Right.
 */
@Composable
fun PlaylistThumbnailWithBadge(
    firstTrackThumbnailUrl: String?,
    size: Dp = 140.dp,
    cornerRadius: Dp = 12.dp
) {
    Box(
        modifier = Modifier
            .size(size)
            .clip(RoundedCornerShape(cornerRadius))
            .background(MaterialTheme.colorScheme.surfaceVariant),
        contentAlignment = Alignment.Center
    ) {
        if (!firstTrackThumbnailUrl.isNullOrBlank()) {
            UniversalMediaThumbnail(
                artUrl = firstTrackThumbnailUrl,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        } else {
            // Donut shape placeholder for empty playlists in Library
            Canvas(modifier = Modifier.size(size * 0.55f)) {
                val outerRadius = this.size.minDimension / 2f
                val strokeWidth = outerRadius * 0.42f
                drawCircle(
                    color = Color.Gray.copy(alpha = 0.38f),
                    radius = outerRadius - strokeWidth / 2f,
                    style = Stroke(width = strokeWidth)
                )
            }
        }

        // Floating Playlist SVG Badge at bottom-right (Square with border radius)
        Box(
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(6.dp)
                .size(26.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(Color.Black.copy(alpha = 0.75f)),
            contentAlignment = Alignment.Center
        ) {
            Canvas(modifier = Modifier.size(14.dp)) {
                val sx = this.size.width / 24f
                val sy = this.size.height / 24f
                val stroke = Stroke(width = 2f * sx, cap = StrokeCap.Round)
                drawLine(Color.White, Offset(3f * sx, 6f * sy), Offset(15f * sx, 6f * sy), strokeWidth = stroke.width)
                drawLine(Color.White, Offset(3f * sx, 12f * sy), Offset(15f * sx, 12f * sy), strokeWidth = stroke.width)
                drawLine(Color.White, Offset(3f * sx, 18f * sy), Offset(11f * sx, 18f * sy), strokeWidth = stroke.width)
                val playPath = Path().apply {
                    moveTo(16f * sx, 13f * sy)
                    lineTo(22f * sx, 17f * sy)
                    lineTo(16f * sx, 21f * sy)
                    close()
                }
                drawPath(playPath, color = Color.White)
            }
        }
    }
}
