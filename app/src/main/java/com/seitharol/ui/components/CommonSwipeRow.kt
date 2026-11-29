package com.seitharol.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * Shared slide-left-to-reveal red action row (matching History / Downloads / Playlist rows) so lists
 * can remove or delete items without consuming horizontal title width with leading bin buttons.
 */
@Composable
fun ClampedSwipeToRevealDeleteRow(
    onDelete: () -> Unit,
    actionLabel: String = "Delete",
    cornerRadius: Dp = 14.dp,
    containerColor: Color = Color.Transparent,
    enabled: Boolean = true,
    content: @Composable () -> Unit
) {
    val currentOnDelete by rememberUpdatedState(onDelete)
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val maxRevealPx = with(density) { -96.dp.toPx() }
    val fullSwipeTriggerPx = with(density) { -200.dp.toPx() }
    val offsetX = remember { Animatable(0f) }

    Box(modifier = Modifier.fillMaxWidth()) {
        val isSwiping = offsetX.value < -4f
        if (isSwiping) {
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .clip(RoundedCornerShape(cornerRadius))
                    .background(Color(0xFF850101))
                    .clickable {
                        scope.launch {
                            offsetX.snapTo(0f)
                            currentOnDelete()
                        }
                    }
                    .padding(end = 14.dp),
                contentAlignment = Alignment.CenterEnd
            ) {
                TextButton(
                    onClick = {
                        scope.launch {
                            offsetX.snapTo(0f)
                            currentOnDelete()
                        }
                    }
                ) {
                    Text(
                        text = actionLabel,
                        color = Color.White,
                        fontWeight = FontWeight.Bold,
                        fontSize = 13.sp
                    )
                }
            }
        }

        Surface(
            modifier = Modifier
                .offset { IntOffset(offsetX.value.roundToInt(), 0) }
                .fillMaxWidth()
                .clip(RoundedCornerShape(cornerRadius))
                .then(
                    if (enabled) {
                        Modifier.pointerInput(Unit) {
                            detectHorizontalDragGestures(
                                onDragEnd = {
                                    scope.launch {
                                        if (offsetX.value <= fullSwipeTriggerPx * 0.9f) {
                                            offsetX.snapTo(0f)
                                            currentOnDelete()
                                        } else {
                                            val target = if (offsetX.value < maxRevealPx * 0.40f) maxRevealPx else 0f
                                            offsetX.animateTo(target)
                                        }
                                    }
                                },
                                onDragCancel = {
                                    scope.launch { offsetX.animateTo(0f) }
                                },
                                onHorizontalDrag = { change, dragAmount ->
                                    if (offsetX.value < -1f || dragAmount < -1f) {
                                        change.consume()
                                        val clamped = (offsetX.value + dragAmount).coerceIn(fullSwipeTriggerPx, 0f)
                                        scope.launch { offsetX.snapTo(clamped) }
                                    }
                                }
                            )
                        }
                    } else Modifier
                ),
            shape = RoundedCornerShape(cornerRadius),
            color = containerColor
        ) {
            content()
        }
    }
}
