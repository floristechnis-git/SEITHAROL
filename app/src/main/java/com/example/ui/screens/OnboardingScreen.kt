package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material.icons.outlined.Cake
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.ui.theme.OutfitFontFamily
import com.example.ui.theme.SyneFontFamily
import com.seitharol.ui.components.ThemedDateOfBirthDialog

/**
 * Minimal, distraction-free 2-step Seitharol Onboarding:
 * - Step 1: Calm brand welcome highlighting Music, Videos, Movies & Clavis AI.
 * - Step 2: Optional name + birthday personalization (themed 5.dp calendar modal) & concise 129-day craftsmanship note.
 */
@Composable
fun OnboardingScreen(
    onContinue: (name: String, birthday: String, age: String) -> Unit
) {
    var currentStep by remember { mutableIntStateOf(1) }
    var name by remember { mutableStateOf("") }
    var birthdateIso by remember { mutableStateOf("") }
    var birthdateDisplay by remember { mutableStateOf("") }
    var calculatedAge by remember { mutableStateOf("") }
    var showDobModal by remember { mutableStateOf(false) }

    val focusManager = LocalFocusManager.current
    val bgColor = MaterialTheme.colorScheme.background
    val surfaceColor = MaterialTheme.colorScheme.surfaceVariant
    val primaryColor = MaterialTheme.colorScheme.primary
    val onPrimaryColor = MaterialTheme.colorScheme.onPrimary
    val onBgColor = MaterialTheme.colorScheme.onBackground
    val secondaryText = MaterialTheme.colorScheme.onSurfaceVariant

    val completeOnboarding = {
        onContinue(
            name.trim().ifBlank { "Friend" },
            birthdateIso,
            calculatedAge.ifBlank { "18" }
        )
    }

    BackHandler(enabled = currentStep > 1) {
        currentStep = 1
    }

    if (showDobModal) {
        ThemedDateOfBirthDialog(
            initialBirthdateIso = birthdateIso,
            fallbackAgeYears = calculatedAge.toIntOrNull() ?: 20,
            onDismiss = { showDobModal = false },
            onDateSelected = { isoDate, displayDate, calcAge ->
                birthdateIso = isoDate
                birthdateDisplay = displayDate
                calculatedAge = calcAge.toString()
            }
        )
    }

    val auraTransition = rememberInfiniteTransition(label = "onboarding_aura")
    val logoFloatY by auraTransition.animateFloat(
        initialValue = -3f,
        targetValue = 3f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 3200, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "logo_float"
    )

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(bgColor),
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(primaryColor.copy(alpha = 0.16f), Color.Transparent),
                    center = Offset(size.width * 0.5f, size.height * 0.18f),
                    radius = size.width * 0.78f
                ),
                center = Offset(size.width * 0.5f, size.height * 0.18f),
                radius = size.width * 0.78f
            )
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 520.dp)
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = 24.dp, vertical = 18.dp)
        ) {
            // Minimal Header: Back button (Step 2) / Progress pills / Skip
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (currentStep > 1) {
                        IconButton(
                            onClick = { currentStep = 1 },
                            modifier = Modifier.size(34.dp)
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                contentDescription = "Back",
                                tint = onBgColor,
                                modifier = Modifier.size(19.dp)
                            )
                        }
                    }
                    (1..2).forEach { step ->
                        val widthDp by animateDpAsState(
                            targetValue = if (currentStep == step) 28.dp else 8.dp,
                            animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
                            label = "step_indicator_$step"
                        )
                        Box(
                            modifier = Modifier
                                .height(6.dp)
                                .width(widthDp)
                                .clip(CircleShape)
                                .background(
                                    if (step <= currentStep) primaryColor
                                    else secondaryText.copy(alpha = 0.25f)
                                )
                        )
                    }
                }

                TextButton(
                    onClick = completeOnboarding,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                ) {
                    Text(
                        text = "Skip",
                        fontFamily = OutfitFontFamily,
                        fontWeight = FontWeight.Medium,
                        fontSize = 13.5.sp,
                        color = secondaryText
                    )
                }
            }

            AnimatedContent(
                targetState = currentStep,
                transitionSpec = {
                    val dir = if (targetState > initialState) 1 else -1
                    (fadeIn(tween(260)) + slideInHorizontally(tween(260)) { it / 6 * dir })
                        .togetherWith(fadeOut(tween(180)) + slideOutHorizontally(tween(180)) { -it / 6 * dir })
                },
                label = "onboarding_step_content",
                modifier = Modifier.weight(1f)
            ) { step ->
                when (step) {
                    1 -> {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .verticalScroll(rememberScrollState()),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.SpaceBetween
                        ) {
                            Spacer(modifier = Modifier.height(12.dp))

                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Surface(
                                    shape = RoundedCornerShape(28.dp),
                                    color = surfaceColor.copy(alpha = 0.72f),
                                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
                                    shadowElevation = 6.dp,
                                    modifier = Modifier
                                        .size(96.dp)
                                        .graphicsLayer { translationY = logoFloatY.dp.toPx() }
                                ) {
                                    Image(
                                        painter = painterResource(id = R.drawable.ic_splash_logo),
                                        contentDescription = "Seitharol Logo",
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier.fillMaxSize()
                                    )
                                }

                                Spacer(modifier = Modifier.height(26.dp))

                                Text(
                                    text = "Seitharol",
                                    fontFamily = SyneFontFamily,
                                    fontWeight = FontWeight.ExtraBold,
                                    fontSize = 32.sp,
                                    color = onBgColor,
                                    textAlign = TextAlign.Center
                                )

                                Spacer(modifier = Modifier.height(10.dp))

                                Text(
                                    text = "Music, videos, movies & personal media — crafted into one fast, private space.",
                                    fontFamily = OutfitFontFamily,
                                    fontSize = 15.sp,
                                    lineHeight = 22.sp,
                                    color = secondaryText,
                                    textAlign = TextAlign.Center,
                                    modifier = Modifier.padding(horizontal = 12.dp)
                                )

                                Spacer(modifier = Modifier.height(28.dp))

                                // Compact 2x2 capability pills
                                Column(
                                    verticalArrangement = Arrangement.spacedBy(10.dp),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        MinimalMediaChip(
                                            icon = Icons.Default.MusicNote,
                                            label = "Music & Lyrics",
                                            accent = primaryColor,
                                            modifier = Modifier.weight(1f)
                                        )
                                        MinimalMediaChip(
                                            icon = Icons.Default.PlayCircle,
                                            label = "HD Videos",
                                            accent = primaryColor,
                                            modifier = Modifier.weight(1f)
                                        )
                                    }
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        MinimalMediaChip(
                                            icon = Icons.Default.Movie,
                                            label = "Movies & Shows",
                                            accent = primaryColor,
                                            modifier = Modifier.weight(1f)
                                        )
                                        MinimalMediaChip(
                                            icon = Icons.Default.AutoAwesome,
                                            label = "Clavis AI",
                                            accent = primaryColor,
                                            modifier = Modifier.weight(1f)
                                        )
                                    }
                                }
                            }

                            Button(
                                onClick = { currentStep = 2 },
                                shape = RoundedCornerShape(16.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = primaryColor,
                                    contentColor = onPrimaryColor
                                ),
                                elevation = ButtonDefaults.buttonElevation(0.dp, 0.dp, 0.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(top = 24.dp, bottom = 6.dp)
                                    .height(52.dp)
                            ) {
                                Text(
                                    text = "Continue",
                                    fontFamily = SyneFontFamily,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 15.sp
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Icon(
                                    imageVector = Icons.AutoMirrored.Filled.ArrowForward,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }

                    else -> {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(top = 12.dp)
                            ) {
                                Text(
                                    text = "Personalize your space",
                                    fontFamily = SyneFontFamily,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 25.sp,
                                    color = onBgColor
                                )
                                Spacer(modifier = Modifier.height(6.dp))
                                Text(
                                    text = "Optional — stays stored strictly on your device.",
                                    fontFamily = OutfitFontFamily,
                                    fontSize = 13.5.sp,
                                    color = secondaryText
                                )

                                Spacer(modifier = Modifier.height(24.dp))

                                OutlinedTextField(
                                    value = name,
                                    onValueChange = { name = it },
                                    label = { Text("Your name", fontFamily = OutfitFontFamily) },
                                    placeholder = { Text("e.g. Alex", fontFamily = OutfitFontFamily) },
                                    leadingIcon = {
                                        Icon(Icons.Outlined.Person, contentDescription = null, tint = primaryColor)
                                    },
                                    singleLine = true,
                                    shape = RoundedCornerShape(14.dp),
                                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                                    keyboardActions = KeyboardActions(onDone = { focusManager.clearFocus() }),
                                    modifier = Modifier.fillMaxWidth()
                                )

                                Spacer(modifier = Modifier.height(14.dp))

                                Surface(
                                    onClick = { showDobModal = true },
                                    shape = RoundedCornerShape(14.dp),
                                    color = surfaceColor.copy(alpha = 0.55f),
                                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 15.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Outlined.Cake,
                                            contentDescription = null,
                                            tint = primaryColor,
                                            modifier = Modifier.size(20.dp)
                                        )
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = if (birthdateDisplay.isNotBlank()) birthdateDisplay else "Birthday (optional)",
                                                fontFamily = OutfitFontFamily,
                                                fontWeight = FontWeight.Medium,
                                                fontSize = 14.sp,
                                                color = if (birthdateDisplay.isNotBlank()) onBgColor else secondaryText
                                            )
                                            if (calculatedAge.isNotBlank()) {
                                                Text(
                                                    text = "Age $calculatedAge",
                                                    fontFamily = OutfitFontFamily,
                                                    fontSize = 11.5.sp,
                                                    color = secondaryText
                                                )
                                            }
                                        }
                                        Text(
                                            text = if (birthdateDisplay.isNotBlank()) "Change" else "Select",
                                            fontFamily = OutfitFontFamily,
                                            fontWeight = FontWeight.SemiBold,
                                            fontSize = 12.5.sp,
                                            color = primaryColor
                                        )
                                    }
                                }

                                Spacer(modifier = Modifier.height(22.dp))

                                // Concise 129-day craftsmanship dedication card
                                Surface(
                                    shape = RoundedCornerShape(16.dp),
                                    color = primaryColor.copy(alpha = 0.08f),
                                    border = BorderStroke(1.dp, primaryColor.copy(alpha = 0.2f)),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(14.dp)
                                    ) {
                                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                            Text(
                                                text = "129",
                                                fontFamily = SyneFontFamily,
                                                fontWeight = FontWeight.ExtraBold,
                                                fontSize = 24.sp,
                                                color = primaryColor
                                            )
                                            Text(
                                                text = "DAYS",
                                                fontFamily = OutfitFontFamily,
                                                fontWeight = FontWeight.Bold,
                                                fontSize = 9.5.sp,
                                                letterSpacing = 0.8.sp,
                                                color = primaryColor
                                            )
                                        }
                                        Text(
                                            text = "Crafted over 129 days by Yumkhaibam Johnson Singh to deliver an ad-free, private home for everything you listen to and watch.",
                                            fontFamily = OutfitFontFamily,
                                            fontSize = 12.5.sp,
                                            lineHeight = 18.sp,
                                            color = onBgColor.copy(alpha = 0.86f),
                                            modifier = Modifier.weight(1f)
                                        )
                                    }
                                }
                            }

                            Button(
                                onClick = completeOnboarding,
                                shape = RoundedCornerShape(16.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = primaryColor,
                                    contentColor = onPrimaryColor
                                ),
                                elevation = ButtonDefaults.buttonElevation(0.dp, 0.dp, 0.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(top = 24.dp, bottom = 6.dp)
                                    .height(52.dp)
                            ) {
                                Text(
                                    text = "Start Listening",
                                    fontFamily = SyneFontFamily,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 15.sp
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MinimalMediaChip(
    icon: ImageVector,
    label: String,
    accent: Color,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
        modifier = modifier
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = accent,
                modifier = Modifier.size(18.dp)
            )
            Text(
                text = label,
                fontFamily = OutfitFontFamily,
                fontWeight = FontWeight.SemiBold,
                fontSize = 13.sp,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}
