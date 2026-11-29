package com.seitharol.ui.widgets

import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.StarBorder
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.example.R
import com.example.player.PlayerState
import com.example.ui.theme.OutfitFontFamily
import com.example.ui.theme.SyneFontFamily
import com.seitharol.widgets.CapsulePlayerWidgetProvider
import com.seitharol.widgets.DailyRecommendationWidgetProvider
import com.seitharol.widgets.LargePlayerWidgetProvider
import com.seitharol.widgets.MediumPlayerWidgetProvider
import com.seitharol.widgets.RecommendedPlayerWidgetProvider
import com.seitharol.widgets.SearchPlayWidgetProvider
import com.seitharol.widgets.SeitharolWidgetType
import com.seitharol.widgets.SeitharolWidgetUpdater

/**
 * Interactive Home Screen Widget gallery & launcher-pin page showcasing all 6 widget styles
 * (Search and play, Recommendations, Capsule player, Recommended player, Medium player, Large player)
 * synchronized with live media state across Music, Videos & Movies.
 */
@Composable
fun WidgetsGalleryScreen(
    playerState: PlayerState,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val track = playerState.currentTrack
    val title = track?.title?.takeIf { it.isNotBlank() } ?: "Seitharol"
    val subtitle = when {
        track == null -> "Tap to play music, videos or movies"
        track.isVideoTrack -> "${track.artist} • Video"
        else -> track.artist.ifBlank { "Tap to play" }
    }
    val artModel: Any = track?.artUrl?.takeIf { it.isNotBlank() } ?: R.drawable.ic_splash_logo
    val appLogoPainter = painterResource(id = R.drawable.ic_splash_logo)

    val warmGlassBrush = Brush.linearGradient(
        listOf(Color(0xFF562820), Color(0xFF351C19), Color(0xFF1B1314))
    )

    var showManualPinHint by remember { mutableStateOf<String?>(null) }

    fun pinWidget(type: SeitharolWidgetType, providerCls: Class<out android.appwidget.AppWidgetProvider>) {
        val launched = SeitharolWidgetUpdater.requestPinWidget(context, providerCls)
        if (launched) {
            Toast.makeText(context, "Adding ${type.title} to home screen...", Toast.LENGTH_SHORT).show()
        } else {
            showManualPinHint = type.title
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .statusBarsPadding()
    ) {
        // Top Header
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = "Back",
                    tint = MaterialTheme.colorScheme.onBackground
                )
            }
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = "Home screen widgets",
                fontFamily = SyneFontFamily,
                fontWeight = FontWeight.Bold,
                fontSize = 20.sp,
                color = MaterialTheme.colorScheme.onBackground
            )
        }

        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp),
            verticalArrangement = Arrangement.spacedBy(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Spacer(modifier = Modifier.height(4.dp))

            // 1. Search and Play Widget
            WidgetShowcaseBlock(
                type = SeitharolWidgetType.SEARCH_PLAY,
                onAddClick = { pinWidget(SeitharolWidgetType.SEARCH_PLAY, SearchPlayWidgetProvider::class.java) }
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(24.dp))
                        .background(warmGlassBrush)
                        .border(1.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(24.dp))
                        .padding(14.dp)
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            AsyncImage(
                                model = artModel,
                                contentDescription = null,
                                placeholder = appLogoPainter,
                                error = appLogoPainter,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier
                                    .size(48.dp)
                                    .clip(RoundedCornerShape(12.dp))
                            )
                            Spacer(modifier = Modifier.width(10.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(title, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(subtitle, color = Color.White.copy(alpha = 0.72f), fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            Icon(Icons.Default.SkipPrevious, null, tint = Color.White, modifier = Modifier.size(22.dp))
                            Spacer(modifier = Modifier.width(10.dp))
                            Icon(if (playerState.isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow, null, tint = Color.White, modifier = Modifier.size(28.dp))
                            Spacer(modifier = Modifier.width(10.dp))
                            Icon(Icons.Default.SkipNext, null, tint = Color.White, modifier = Modifier.size(22.dp))
                        }
                        Surface(
                            shape = RoundedCornerShape(50),
                            color = Color.White.copy(alpha = 0.14f),
                            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.16f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(Icons.Default.Search, null, tint = Color.White.copy(alpha = 0.85f), modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = "Search music, videos & movies",
                                    color = Color.White.copy(alpha = 0.8f),
                                    fontSize = 12.sp,
                                    fontFamily = OutfitFontFamily
                                )
                            }
                        }
                    }
                }
            }

            // 2. Side-by-side Recommendations (2x2) + Capsule (4x1) matching screenshot
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                verticalAlignment = Alignment.Top
            ) {
                WidgetShowcaseBlock(
                    type = SeitharolWidgetType.DAILY_RECOMMENDATION,
                    modifier = Modifier.weight(1f),
                    onAddClick = { pinWidget(SeitharolWidgetType.DAILY_RECOMMENDATION, DailyRecommendationWidgetProvider::class.java) }
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .aspectRatio(1f)
                            .clip(RoundedCornerShape(24.dp))
                            .background(Color(0xFF1D1E22))
                            .border(1.dp, Color.White.copy(alpha = 0.12f), RoundedCornerShape(24.dp))
                    ) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .padding(10.dp)
                                .size(92.dp)
                                .clip(CircleShape)
                                .background(
                                    Brush.radialGradient(
                                        listOf(Color(0xFFE64A19), Color(0xFF28282E), Color(0xFF111215))
                                    )
                                ),
                            contentAlignment = Alignment.Center
                        ) {
                            AsyncImage(
                                model = artModel,
                                contentDescription = null,
                                placeholder = appLogoPainter,
                                error = appLogoPainter,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier
                                    .size(40.dp)
                                    .clip(CircleShape)
                            )
                        }
                        Box(
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(topStart = 14.dp, topEnd = 24.dp, bottomStart = 22.dp, bottomEnd = 22.dp))
                                .background(Color(0xE625262B))
                                .padding(12.dp)
                        ) {
                            Column {
                                Icon(Icons.Default.MusicNote, null, tint = Color.White, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.height(4.dp))
                                Text(
                                    text = "Daily\nRecommendation",
                                    color = Color.White,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 13.sp,
                                    lineHeight = 16.sp
                                )
                            }
                        }
                    }
                }

                WidgetShowcaseBlock(
                    type = SeitharolWidgetType.CAPSULE,
                    modifier = Modifier.weight(1.1f),
                    onAddClick = { pinWidget(SeitharolWidgetType.CAPSULE, CapsulePlayerWidgetProvider::class.java) }
                ) {
                    Surface(
                        shape = RoundedCornerShape(50),
                        color = Color.Transparent,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 32.dp)
                    ) {
                        Row(
                            modifier = Modifier
                                .clip(RoundedCornerShape(50))
                                .background(warmGlassBrush)
                                .border(1.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(50))
                                .padding(horizontal = 10.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            AsyncImage(
                                model = artModel,
                                contentDescription = null,
                                placeholder = appLogoPainter,
                                error = appLogoPainter,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier
                                    .size(40.dp)
                                    .clip(CircleShape)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(title, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 12.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Icon(if (playerState.isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow, null, tint = Color.White, modifier = Modifier.size(16.dp))
                                    Icon(Icons.Default.SkipNext, null, tint = Color.White, modifier = Modifier.size(16.dp))
                                }
                            }
                        }
                    }
                }
            }

            // 3. Recommended Player Widget (Player + 2x2 shortcut tiles)
            WidgetShowcaseBlock(
                type = SeitharolWidgetType.RECOMMENDED_PLAYER,
                onAddClick = { pinWidget(SeitharolWidgetType.RECOMMENDED_PLAYER, RecommendedPlayerWidgetProvider::class.java) }
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(24.dp))
                        .background(warmGlassBrush)
                        .border(1.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(24.dp))
                        .padding(14.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                AsyncImage(
                                    model = artModel,
                                    contentDescription = null,
                                    placeholder = appLogoPainter,
                                    error = appLogoPainter,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier
                                        .size(48.dp)
                                        .clip(RoundedCornerShape(12.dp))
                                )
                                Spacer(modifier = Modifier.width(10.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(title, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(subtitle, color = Color.White.copy(alpha = 0.72f), fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceEvenly,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(Icons.Default.SkipPrevious, null, tint = Color.White, modifier = Modifier.size(22.dp))
                                Icon(if (playerState.isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow, null, tint = Color.White, modifier = Modifier.size(28.dp))
                                Icon(Icons.Default.SkipNext, null, tint = Color.White, modifier = Modifier.size(22.dp))
                            }
                        }

                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                WidgetPreviewTileIcon(Icons.Default.LibraryMusic)
                                WidgetPreviewTileIcon(Icons.Default.VideoLibrary)
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                WidgetPreviewTileIcon(Icons.Default.History)
                                WidgetPreviewTileIcon(Icons.Default.Star)
                            }
                        }
                    }
                }
            }

            // 4. Medium Player Widget
            WidgetShowcaseBlock(
                type = SeitharolWidgetType.MEDIUM,
                onAddClick = { pinWidget(SeitharolWidgetType.MEDIUM, MediumPlayerWidgetProvider::class.java) }
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(24.dp))
                        .background(warmGlassBrush)
                        .border(1.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(24.dp))
                        .padding(14.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        AsyncImage(
                            model = artModel,
                            contentDescription = null,
                            placeholder = appLogoPainter,
                            error = appLogoPainter,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .size(92.dp)
                                .clip(RoundedCornerShape(16.dp))
                        )
                        Spacer(modifier = Modifier.width(14.dp))
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(title, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(subtitle, color = Color.White.copy(alpha = 0.72f), fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Spacer(modifier = Modifier.height(14.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(Icons.Default.Repeat, null, tint = Color.White.copy(alpha = 0.85f), modifier = Modifier.size(18.dp))
                                Icon(Icons.Default.SkipPrevious, null, tint = Color.White, modifier = Modifier.size(22.dp))
                                Icon(if (playerState.isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow, null, tint = Color.White, modifier = Modifier.size(28.dp))
                                Icon(Icons.Default.SkipNext, null, tint = Color.White, modifier = Modifier.size(22.dp))
                                Icon(Icons.Outlined.StarBorder, null, tint = Color.White.copy(alpha = 0.85f), modifier = Modifier.size(18.dp))
                            }
                        }
                    }
                }
            }

            // 5. Large Player Widget
            WidgetShowcaseBlock(
                type = SeitharolWidgetType.LARGE_PLAYER,
                onAddClick = { pinWidget(SeitharolWidgetType.LARGE_PLAYER, LargePlayerWidgetProvider::class.java) }
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(26.dp))
                        .background(warmGlassBrush)
                        .border(1.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(26.dp))
                        .padding(16.dp)
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        AsyncImage(
                            model = artModel,
                            contentDescription = null,
                            placeholder = appLogoPainter,
                            error = appLogoPainter,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .fillMaxWidth()
                                .aspectRatio(1f)
                                .clip(RoundedCornerShape(18.dp))
                        )
                        Text(title, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 18.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(subtitle, color = Color.White.copy(alpha = 0.74f), fontSize = 12.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(Icons.Default.Repeat, null, tint = Color.White.copy(alpha = 0.85f), modifier = Modifier.size(20.dp))
                            Icon(Icons.Default.SkipPrevious, null, tint = Color.White, modifier = Modifier.size(26.dp))
                            Icon(if (playerState.isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow, null, tint = Color.White, modifier = Modifier.size(34.dp))
                            Icon(Icons.Default.SkipNext, null, tint = Color.White, modifier = Modifier.size(26.dp))
                            Icon(Icons.Outlined.StarBorder, null, tint = Color.White.copy(alpha = 0.85f), modifier = Modifier.size(20.dp))
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(140.dp))
        }
    }

    showManualPinHint?.let { widgetName ->
        AlertDialog(
            onDismissRequest = { showManualPinHint = null },
            title = { Text("Add $widgetName", fontFamily = SyneFontFamily, fontWeight = FontWeight.Bold) },
            text = {
                Text(
                    "Your launcher blocks one-tap pinning. Long-press an empty space on your phone's Home Screen, tap Widgets, then drag \"Seitharol — $widgetName\" onto your screen.",
                    fontFamily = OutfitFontFamily
                )
            },
            confirmButton = {
                TextButton(onClick = { showManualPinHint = null }) {
                    Text("Got it")
                }
            }
        )
    }
}

@Composable
private fun WidgetShowcaseBlock(
    type: SeitharolWidgetType,
    onAddClick: () -> Unit,
    modifier: Modifier = Modifier,
    previewCard: @Composable () -> Unit
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        previewCard()
        Spacer(modifier = Modifier.height(10.dp))
        Text(
            text = type.title,
            fontFamily = SyneFontFamily,
            fontWeight = FontWeight.SemiBold,
            fontSize = 15.sp,
            color = MaterialTheme.colorScheme.onBackground,
            textAlign = TextAlign.Center
        )
        Spacer(modifier = Modifier.height(2.dp))
        Text(
            text = type.subtitle,
            fontFamily = OutfitFontFamily,
            fontSize = 12.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center
        )
        Spacer(modifier = Modifier.height(8.dp))
        FilledTonalButton(
            onClick = onAddClick,
            shape = RoundedCornerShape(14.dp),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
            modifier = Modifier.height(34.dp)
        ) {
            Icon(Icons.Default.AddToHomeScreen, contentDescription = null, modifier = Modifier.size(15.dp))
            Spacer(modifier = Modifier.width(6.dp))
            Text("Add to Home", fontFamily = OutfitFontFamily, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
        }
    }
}

@Composable
private fun WidgetPreviewTileIcon(icon: androidx.compose.ui.graphics.vector.ImageVector) {
    Box(
        modifier = Modifier
            .size(40.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(Color.White.copy(alpha = 0.16f)),
        contentAlignment = Alignment.Center
    ) {
        Icon(icon, null, tint = Color.White, modifier = Modifier.size(18.dp))
    }
}
