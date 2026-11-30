package com.seitharol.ui.components

import android.content.Context
import android.media.AudioManager
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.VolumeOff
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.theme.OutfitFontFamily
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

/**
 * Floating translucent slide-down Custom Volume + 1x / 2x / 3x Audio Volume Boost HUD.
 * Appears ONLY briefly (for ~2.8s) when the user adjusts hardware volume or audio boost —
 * never permanently pinned over video/movie playback frames.
 */
@Composable
fun SeitharolDynamicVolumeBoostHud(
    triggerTick: Long,
    loudnessGainDb: Float,
    isMuted: Boolean,
    onToggleMute: () -> Unit,
    onSelectBoostGainDb: (Float) -> Unit,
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
    var isVisible by remember { mutableStateOf(false) }
    var interactionNonce by remember { mutableIntStateOf(0) }

    LaunchedEffect(triggerTick) {
        if (triggerTick > 0L) {
            if (audioManager != null) {
                currentVolFraction = if (isMuted) 0f
                else (audioManager.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat() / maxVol.toFloat()).coerceIn(0f, 1f)
            }
            isVisible = true
            interactionNonce++
        }
    }

    LaunchedEffect(isVisible, interactionNonce) {
        if (isVisible) {
            delay(2800L)
            isVisible = false
        }
    }

    val volPercent = (currentVolFraction * 100f).roundToInt().coerceIn(0, 100)
    val boostMultiplierLabel = when {
        loudnessGainDb >= 15f -> "3x"
        loudnessGainDb >= 6f -> "2x"
        else -> "1x"
    }

    AnimatedVisibility(
        visible = isVisible,
        enter = slideInVertically(initialOffsetY = { -it }) + fadeIn(),
        exit = slideOutVertically(targetOffsetY = { -it }) + fadeOut(),
        modifier = modifier
    ) {
        Surface(
            shape = RoundedCornerShape(18.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.96f),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)),
            shadowElevation = 12.dp,
            modifier = Modifier
                .widthIn(min = 240.dp, max = 380.dp)
                .fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = if (isMuted || volPercent == 0) Icons.Default.VolumeOff else Icons.Default.VolumeUp,
                            contentDescription = "Volume",
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier
                                .size(19.dp)
                                .clickable {
                                    interactionNonce++
                                    onToggleMute()
                                }
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = if (isMuted) "Muted" else "Volume $volPercent%",
                            color = MaterialTheme.colorScheme.onSurface,
                            fontSize = 12.5.sp,
                            fontFamily = OutfitFontFamily,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            softWrap = false
                        )
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.GraphicEq,
                            contentDescription = "Audio Volume Boost",
                            tint = if (loudnessGainDb > 0f) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(14.dp)
                        )
                        listOf(0f to "1x", 9f to "2x", 18f to "3x").forEach { (gainDb, label) ->
                            val isSelected = boostMultiplierLabel == label
                            Surface(
                                shape = CircleShape,
                                color = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant,
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .clickable {
                                        interactionNonce++
                                        onSelectBoostGainDb(gainDb)
                                    }
                            ) {
                                Text(
                                    text = label,
                                    color = if (isSelected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                                    fontSize = 11.sp,
                                    fontFamily = OutfitFontFamily,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    softWrap = false,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                )
                            }
                        }
                    }
                }

                Slider(
                    value = currentVolFraction,
                    onValueChange = { nextFrac ->
                        interactionNonce++
                        currentVolFraction = nextFrac.coerceIn(0f, 1f)
                        if (nextFrac > 0.02f && isMuted) {
                            onToggleMute()
                        }
                        val targetStep = (nextFrac.coerceIn(0f, 1f) * maxVol).roundToInt().coerceIn(0, maxVol)
                        runCatching {
                            audioManager?.setStreamVolume(AudioManager.STREAM_MUSIC, targetStep, 0)
                        }
                    },
                    colors = SliderDefaults.colors(
                        thumbColor = MaterialTheme.colorScheme.primary,
                        activeTrackColor = MaterialTheme.colorScheme.primary,
                        inactiveTrackColor = MaterialTheme.colorScheme.surfaceVariant
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(24.dp)
                )
            }
        }
    }
}

@Composable
fun SeitharolVolumeBoostSelectorRow(
    loudnessGainDb: Float,
    isMuted: Boolean,
    onToggleMute: () -> Unit,
    onSelectBoostGainDb: (Float) -> Unit,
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
    val volPercent = (currentVolFraction * 100f).roundToInt().coerceIn(0, 100)
    val activeTag = when {
        loudnessGainDb >= 15f -> "3x"
        loudnessGainDb >= 6f -> "2x"
        else -> "1x"
    }
    val options = listOf(
        Triple(0f, "1x", "Normal"),
        Triple(9f, "2x", "+9 dB Boost"),
        Triple(18f, "3x", "+18 dB Max")
    )

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            IconButton(
                onClick = onToggleMute,
                modifier = Modifier.size(34.dp)
            ) {
                Icon(
                    imageVector = if (isMuted || volPercent == 0) Icons.Default.VolumeOff else Icons.Default.VolumeUp,
                    contentDescription = "Mute",
                    tint = if (isMuted) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp)
                )
            }
            Slider(
                value = currentVolFraction,
                onValueChange = { nextFrac ->
                    currentVolFraction = nextFrac.coerceIn(0f, 1f)
                    if (nextFrac > 0.02f && isMuted) onToggleMute()
                    val targetStep = (nextFrac.coerceIn(0f, 1f) * maxVol).roundToInt().coerceIn(0, maxVol)
                    runCatching { audioManager?.setStreamVolume(AudioManager.STREAM_MUSIC, targetStep, 0) }
                },
                modifier = Modifier.weight(1f)
            )
            Text(
                text = if (isMuted) "Mute" else "$volPercent%",
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                softWrap = false
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            options.forEach { (gainDb, tag, desc) ->
                val selected = activeTag == tag
                Surface(
                    onClick = { onSelectBoostGainDb(gainDb) },
                    shape = RoundedCornerShape(12.dp),
                    color = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant,
                    border = if (selected) BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.6f)) else null,
                    modifier = Modifier.weight(1f)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 6.dp, vertical = 9.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            text = tag,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            softWrap = false
                        )
                        Text(
                            text = desc,
                            style = MaterialTheme.typography.labelSmall,
                            fontSize = 10.sp,
                            color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.85f) else MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            softWrap = false
                        )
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
    val presets = listOf(0.75f to "0.75x", 1.0f to "1x", 1.25f to "1.25x", 1.5f to "1.5x", 2.0f to "2x")
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        presets.forEach { (spd, label) ->
            val selected = kotlin.math.abs(playbackSpeed - spd) < 0.05f
            Surface(
                onClick = { onSelectSpeed(spd) },
                shape = RoundedCornerShape(11.dp),
                color = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant,
                border = if (selected) BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.55f)) else null,
                modifier = Modifier.weight(1f)
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 2.dp, vertical = 9.dp)
                ) {
                    Text(
                        text = label,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                        color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        softWrap = false
                    )
                }
            }
        }
    }
}
