package com.seitharol.ui.components

import android.content.Context
import android.media.AudioManager
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccessTime
import androidx.compose.material.icons.filled.VolumeOff
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.theme.OutfitFontFamily
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

/**
 * Custom translucent top-bar Volume HUD + 1x / 2x / 3x playback speed strip matching the
 * reference media overlay design. Syncs bidirectionally with `AudioManager.STREAM_MUSIC`.
 */
@Composable
fun SeitharolVideoVolumeAndSpeedHud(
    playbackSpeed: Float,
    isMuted: Boolean,
    onToggleMute: () -> Unit,
    onSelectSpeed: (Float) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val audioManager = remember(context) {
        context.applicationContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    }
    val maxVol = remember(audioManager) {
        audioManager?.getStreamMaxVolume(AudioManager.STREAM_MUSIC)?.coerceAtLeast(1) ?: 15
    }
    var currentVolFraction by remember {
        mutableFloatStateOf(
            if (isMuted) 0f
            else (audioManager?.getStreamVolume(AudioManager.STREAM_MUSIC)?.toFloat() ?: 7f) / maxVol.toFloat()
        )
    }
    var isDraggingSlider by remember { mutableStateOf(false) }

    LaunchedEffect(audioManager, isMuted) {
        while (true) {
            if (!isDraggingSlider && audioManager != null) {
                val sysFrac = (audioManager.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat() / maxVol.toFloat())
                    .coerceIn(0f, 1f)
                currentVolFraction = if (isMuted) 0f else sysFrac
            }
            delay(280L)
        }
    }

    val volPercent = (currentVolFraction * 100f).roundToInt().coerceIn(0, 100)

    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(16.dp),
        color = Color(0xCC181A20),
        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.14f))
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = if (isMuted || volPercent == 0) Icons.Default.VolumeOff else Icons.Default.VolumeUp,
                    contentDescription = "Volume",
                    tint = Color.White,
                    modifier = Modifier
                        .size(18.dp)
                        .clickable { onToggleMute() }
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = "$volPercent%",
                    color = Color.White,
                    fontSize = 13.sp,
                    fontFamily = OutfitFontFamily,
                    fontWeight = FontWeight.Bold
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Slider(
                    value = currentVolFraction,
                    onValueChange = { nextFrac ->
                        isDraggingSlider = true
                        currentVolFraction = nextFrac.coerceIn(0f, 1f)
                        if (nextFrac > 0.02f && isMuted) {
                            onToggleMute()
                        }
                        val targetStep = (nextFrac.coerceIn(0f, 1f) * maxVol).roundToInt().coerceIn(0, maxVol)
                        runCatching {
                            audioManager?.setStreamVolume(AudioManager.STREAM_MUSIC, targetStep, 0)
                        }
                    },
                    onValueChangeFinished = { isDraggingSlider = false },
                    colors = SliderDefaults.colors(
                        thumbColor = Color.White,
                        activeTrackColor = Color(0xFF4C8DFF),
                        inactiveTrackColor = Color.White.copy(alpha = 0.24f)
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .height(26.dp)
                )

                // Speed selector strip: [clock] 1x  2x  3x
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.AccessTime,
                        contentDescription = "Playback Speed",
                        tint = Color.White.copy(alpha = 0.78f),
                        modifier = Modifier.size(14.dp)
                    )
                    listOf(1f to "1x", 2f to "2x", 3f to "3x").forEach { (speedVal, label) ->
                        val isSelected = kotlin.math.abs(playbackSpeed - speedVal) < 0.08f
                        Box(
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(
                                    if (isSelected) Color.White.copy(alpha = 0.24f)
                                    else Color.Transparent
                                )
                                .clickable { onSelectSpeed(speedVal) }
                                .padding(horizontal = 7.dp, vertical = 3.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = label,
                                color = if (isSelected) Color.White else Color.White.copy(alpha = 0.72f),
                                fontSize = 11.5.sp,
                                fontFamily = OutfitFontFamily,
                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun SeitharolSpeedSelectorRow(
    playbackSpeed: Float,
    onSelectSpeed: (Float) -> Unit,
    modifier: Modifier = Modifier
) {
    val presets = listOf(0.75f to "0.75x", 1.0f to "1x", 1.5f to "1.5x", 2.0f to "2x", 3.0f to "3x")
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        presets.forEach { (spd, label) ->
            val selected = kotlin.math.abs(playbackSpeed - spd) < 0.05f
            FilterChip(
                selected = selected,
                onClick = { onSelectSpeed(spd) },
                label = {
                    Text(
                        text = label,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                        color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface
                    )
                },
                colors = FilterChipDefaults.filterChipColors(
                    containerColor = MaterialTheme.colorScheme.surfaceVariant,
                    labelColor = MaterialTheme.colorScheme.onSurface,
                    selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                    selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer
                ),
                modifier = Modifier.weight(1f)
            )
        }
    }
}
