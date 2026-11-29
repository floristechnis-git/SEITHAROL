package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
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
import androidx.compose.animation.scaleIn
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material.icons.filled.Widgets
import androidx.compose.material.icons.outlined.Cake
import androidx.compose.material.icons.outlined.CloudDownload
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.outlined.Subtitles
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
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.ui.theme.OutfitFontFamily
import com.example.ui.theme.SyneFontFamily
import com.seitharol.ui.components.ThemedDateOfBirthDialog
import kotlinx.coroutines.delay

/**
 * 3-Step Animated Studio Onboarding Experience:
 * - Ambient floating mesh aura + interactive multi-media capability stage (Music, Videos, Movies, Offline, Widgets).
 * - Step 2: Personalized Profile setup using the themed 5.dp rounded Material 3 DOB calendar modal.
 * - Step 3: Creator's Personal Note featuring the 129-day journey and smooth 5-second transition gate.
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

    val bgColor = MaterialTheme.colorScheme.background
    val surfaceColor = MaterialTheme.colorScheme.surfaceVariant
    val borderColor = MaterialTheme.colorScheme.outlineVariant
    val primaryText = MaterialTheme.colorScheme.onBackground
    val secondaryText = MaterialTheme.colorScheme.onSurfaceVariant
    val primaryColor = MaterialTheme.colorScheme.primary
    val onPrimaryColor = MaterialTheme.colorScheme.onPrimary

    val completeOnboarding = {
        onContinue(
            name.trim().ifBlank { "Friend" },
            birthdateIso,
            calculatedAge.ifBlank { "18" }
        )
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

    // Living ambient gradient motion behind onboarding
    val ambientTransition = rememberInfiniteTransition(label = "onboarding_aura")
    val orbShift by ambientTransition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 6800, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "orb_shift"
    )
    val logoFloatY by ambientTransition.animateFloat(
        initialValue = -4f,
        targetValue = 4f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 2600, easing = FastOutSlowInEasing),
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
        // Subtle animated atmospheric glow Canvas
        Canvas(modifier = Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(primaryColor.copy(alpha = 0.22f), Color.Transparent),
                    center = Offset(w * (0.2f + 0.55f * orbShift), h * 0.14f),
                    radius = w * 0.72f
                ),
                center = Offset(w * (0.2f + 0.55f * orbShift), h * 0.14f),
                radius = w * 0.72f
            )
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(Color(0xFF4C8DFF).copy(alpha = 0.14f), Color.Transparent),
                    center = Offset(w * (0.85f - 0.45f * orbShift), h * 0.82f),
                    radius = w * 0.68f
                ),
                center = Offset(w * (0.85f - 0.45f * orbShift), h * 0.82f),
                radius = w * 0.68f
            )
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 580.dp)
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = 24.dp, vertical = 16.dp)
        ) {
            // Animated Segmented Progress Header
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 14.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    (1..3).forEach { step ->
                        val pillWidth by animateDpAsState(
                            targetValue = if (currentStep == step) 36.dp else 10.dp,
                            animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
                            label = "onb_step_pill_$step"
                        )
                        Box(
                            modifier = Modifier
                                .height(7.dp)
                                .width(pillWidth)
                                .clip(CircleShape)
                                .background(
                                    if (step <= currentStep) primaryColor
                                    else secondaryText.copy(alpha = 0.24f)
                                )
                        )
                    }
                }

                Surface(
                    shape = RoundedCornerShape(50),
                    color = surfaceColor.copy(alpha = 0.6f),
                    border = BorderStroke(1.dp, borderColor.copy(alpha = 0.35f))
                ) {
                    Text(
                        text = "STEP $currentStep OF 3",
                        color = secondaryText,
                        fontSize = 11.sp,
                        letterSpacing = 0.8.sp,
                        fontFamily = OutfitFontFamily,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                    )
                }
            }

            AnimatedContent(
                targetState = currentStep,
                transitionSpec = {
                    val dir = if (targetState > initialState) 1 else -1
                    (fadeIn(tween(340)) + slideInHorizontally(tween(340)) { it / 5 * dir })
                        .togetherWith(fadeOut(tween(220)) + slideOutHorizontally(tween(220)) { -it / 6 * dir })
                },
                label = "onboarding_steps",
                modifier = Modifier.weight(1f)
            ) { step ->
                when (step) {
                    1 -> {
                        var activeHighlightIndex by remember { mutableIntStateOf(0) }
                        val pillars = remember {
                            listOf(
                                Triple("Movies & TV Series", "Raw 240p–1080p stream + subtitles", Icons.Default.Movie),
                                Triple("Music & Videos", "Lossless audio + sharp 16:9 video HUD", Icons.Default.PlayCircle),
                                Triple("Offline & Local", "Unified downloads + device MP3/MP4", Icons.Outlined.CloudDownload),
                                Triple("Live Synced Lyrics", "Offline .lrc editor & drift-free timing", Icons.Outlined.Subtitles),
                                Triple("100% Client-Side", "Zero tracking • full local privacy", Icons.Outlined.Shield)
                            )
                        }
                        LaunchedEffect(Unit) {
                            while (true) {
                                delay(2200L)
                                activeHighlightIndex = (activeHighlightIndex + 1) % pillars.size
                            }
                        }

                        var cardsVisible by remember { mutableStateOf(false) }
                        LaunchedEffect(Unit) { cardsVisible = true }

                        Column(
                            modifier = Modifier.fillMaxSize(),
                            verticalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .verticalScroll(rememberScrollState())
                            ) {
                                // Interactive Studio Identity Hero Card
                                Surface(
                                    shape = RoundedCornerShape(26.dp),
                                    color = Color.Transparent,
                                    border = BorderStroke(1.dp, primaryColor.copy(alpha = 0.28f)),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .background(
                                                Brush.linearGradient(
                                                    listOf(
                                                        primaryColor.copy(alpha = 0.20f),
                                                        surfaceColor.copy(alpha = 0.72f),
                                                        bgColor.copy(alpha = 0.88f)
                                                    )
                                                )
                                            )
                                            .padding(18.dp)
                                    ) {
                                        Column {
                                            Row(verticalAlignment = Alignment.CenterVertically) {
                                                Surface(
                                                    shape = RoundedCornerShape(18.dp),
                                                    color = surfaceColor,
                                                    border = BorderStroke(1.dp, borderColor.copy(alpha = 0.5f)),
                                                    modifier = Modifier
                                                        .size(58.dp)
                                                        .graphicsLayer { translationY = logoFloatY }
                                                ) {
                                                    Image(
                                                        painter = painterResource(id = R.drawable.ic_splash_logo),
                                                        contentDescription = "Seitharol Logo",
                                                        contentScale = ContentScale.Crop,
                                                        modifier = Modifier.fillMaxSize()
                                                    )
                                                }
                                                Spacer(modifier = Modifier.width(14.dp))
                                                Column {
                                                    Text(
                                                        text = "SEITHAROL",
                                                        fontFamily = SyneFontFamily,
                                                        fontWeight = FontWeight.ExtraBold,
                                                        fontSize = 23.sp,
                                                        color = primaryText
                                                    )
                                                    Text(
                                                        text = "All-in-One Media Companion",
                                                        fontFamily = OutfitFontFamily,
                                                        fontWeight = FontWeight.SemiBold,
                                                        fontSize = 12.5.sp,
                                                        color = primaryColor
                                                    )
                                                }
                                            }

                                            Spacer(modifier = Modifier.height(14.dp))

                                            // Multi-media capability pills
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                                            ) {
                                                StudioPillarBadge(Icons.Default.MusicNote, "Music", primaryColor, modifier = Modifier.weight(1f))
                                                StudioPillarBadge(Icons.Default.PlayCircle, "Videos", primaryColor, modifier = Modifier.weight(1f))
                                                StudioPillarBadge(Icons.Default.Movie, "Movies", primaryColor, modifier = Modifier.weight(1f))
                                                StudioPillarBadge(Icons.Default.Widgets, "Widgets", primaryColor, modifier = Modifier.weight(1f))
                                            }
                                        }
                                    }
                                }

                                Spacer(modifier = Modifier.height(18.dp))

                                Text(
                                    text = "Music, Videos, Movies & More — Yours Everywhere",
                                    fontFamily = SyneFontFamily,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 21.sp,
                                    lineHeight = 27.sp,
                                    color = primaryText
                                )
                                Spacer(modifier = Modifier.height(6.dp))
                                Text(
                                    text = "Ad-free streaming, offline vault downloads, synchronized lyrics, and local device media crafted with private client-side intelligence.",
                                    color = secondaryText,
                                    fontSize = 13.5.sp,
                                    lineHeight = 20.sp,
                                    fontFamily = OutfitFontFamily
                                )

                                Spacer(modifier = Modifier.height(16.dp))

                                AnimatedVisibility(
                                    visible = cardsVisible,
                                    enter = fadeIn(tween(420)) + scaleIn(tween(420), initialScale = 0.96f)
                                ) {
                                    Column(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        pillars.forEachIndexed { idx, (title, body, icon) ->
                                            val active = idx == activeHighlightIndex
                                            Surface(
                                                shape = RoundedCornerShape(18.dp),
                                                color = if (active) primaryColor.copy(alpha = 0.14f) else surfaceColor.copy(alpha = 0.42f),
                                                border = BorderStroke(
                                                    width = if (active) 1.3.dp else 1.dp,
                                                    color = if (active) primaryColor.copy(alpha = 0.65f) else borderColor.copy(alpha = 0.4f)
                                                ),
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .clip(RoundedCornerShape(18.dp))
                                                    .clickable { activeHighlightIndex = idx }
                                            ) {
                                                Row(
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .padding(horizontal = 14.dp, vertical = 12.dp),
                                                    verticalAlignment = Alignment.CenterVertically
                                                ) {
                                                    Box(
                                                        modifier = Modifier
                                                            .size(38.dp)
                                                            .clip(RoundedCornerShape(11.dp))
                                                            .background(
                                                                if (active) primaryColor else primaryColor.copy(alpha = 0.14f)
                                                            ),
                                                        contentAlignment = Alignment.Center
                                                    ) {
                                                        Icon(
                                                            imageVector = icon,
                                                            contentDescription = null,
                                                            tint = if (active) onPrimaryColor else primaryColor,
                                                            modifier = Modifier.size(19.dp)
                                                        )
                                                    }
                                                    Spacer(modifier = Modifier.width(12.dp))
                                                    Column(modifier = Modifier.weight(1f)) {
                                                        Text(
                                                            text = title,
                                                            color = primaryText,
                                                            fontSize = 14.5.sp,
                                                            fontFamily = OutfitFontFamily,
                                                            fontWeight = FontWeight.Bold
                                                        )
                                                        Text(
                                                            text = body,
                                                            color = secondaryText,
                                                            fontSize = 12.sp,
                                                            fontFamily = OutfitFontFamily
                                                        )
                                                    }
                                                    if (active) {
                                                        Icon(
                                                            imageVector = Icons.Default.CheckCircle,
                                                            contentDescription = null,
                                                            tint = primaryColor,
                                                            modifier = Modifier.size(17.dp)
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }

                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(top = 14.dp)
                            ) {
                                Button(
                                    onClick = { currentStep = 2 },
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = primaryColor,
                                        contentColor = onPrimaryColor
                                    ),
                                    elevation = ButtonDefaults.buttonElevation(0.dp, 0.dp),
                                    shape = RoundedCornerShape(18.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(54.dp)
                                ) {
                                    Text(
                                        text = "Continue to Setup",
                                        color = onPrimaryColor,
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
                    }

                    2 -> {
                        BackHandler { currentStep = 1 }
                        Column(
                            modifier = Modifier.fillMaxSize(),
                            verticalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .verticalScroll(rememberScrollState())
                            ) {
                                Spacer(modifier = Modifier.height(6.dp))

                                Text(
                                    text = "Personalize your studio",
                                    fontFamily = SyneFontFamily,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 26.sp,
                                    color = primaryText
                                )
                                Spacer(modifier = Modifier.height(6.dp))
                                Text(
                                    text = "Stored 100% locally on your device for greetings and your birthday theme — never uploaded anywhere.",
                                    color = secondaryText,
                                    fontSize = 14.sp,
                                    lineHeight = 20.sp,
                                    fontFamily = OutfitFontFamily
                                )

                                Spacer(modifier = Modifier.height(22.dp))

                                Surface(
                                    shape = RoundedCornerShape(24.dp),
                                    color = surfaceColor.copy(alpha = 0.48f),
                                    border = BorderStroke(1.dp, borderColor.copy(alpha = 0.45f)),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Column(
                                        modifier = Modifier.padding(18.dp),
                                        verticalArrangement = Arrangement.spacedBy(16.dp)
                                    ) {
                                        OutlinedTextField(
                                            value = name,
                                            onValueChange = { name = it },
                                            label = { Text("Your Display Name", color = secondaryText) },
                                            placeholder = { Text("e.g. Alex", color = secondaryText.copy(alpha = 0.55f)) },
                                            leadingIcon = {
                                                Icon(Icons.Outlined.Person, contentDescription = null, tint = primaryColor)
                                            },
                                            singleLine = true,
                                            shape = RoundedCornerShape(16.dp),
                                            colors = OutlinedTextFieldDefaults.colors(
                                                focusedBorderColor = primaryColor,
                                                unfocusedBorderColor = borderColor,
                                                focusedContainerColor = bgColor.copy(alpha = 0.6f),
                                                unfocusedContainerColor = bgColor.copy(alpha = 0.45f),
                                                focusedTextColor = primaryText,
                                                unfocusedTextColor = primaryText
                                            ),
                                            modifier = Modifier.fillMaxWidth()
                                        )

                                        Box(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clip(RoundedCornerShape(16.dp))
                                                .clickable { showDobModal = true }
                                        ) {
                                            OutlinedTextField(
                                                value = birthdateDisplay,
                                                onValueChange = {},
                                                readOnly = true,
                                                enabled = false,
                                                label = { Text("Date of Birth", color = secondaryText) },
                                                placeholder = { Text("Tap to pick birthday", color = secondaryText.copy(alpha = 0.55f)) },
                                                leadingIcon = {
                                                    Icon(Icons.Outlined.Cake, contentDescription = null, tint = primaryColor)
                                                },
                                                singleLine = true,
                                                shape = RoundedCornerShape(16.dp),
                                                colors = OutlinedTextFieldDefaults.colors(
                                                    disabledTextColor = primaryText,
                                                    disabledBorderColor = borderColor,
                                                    disabledContainerColor = bgColor.copy(alpha = 0.45f),
                                                    disabledLabelColor = secondaryText,
                                                    disabledPlaceholderColor = secondaryText.copy(alpha = 0.55f),
                                                    disabledLeadingIconColor = primaryColor
                                                ),
                                                modifier = Modifier.fillMaxWidth()
                                            )
                                        }

                                        if (calculatedAge.isNotBlank()) {
                                            Surface(
                                                shape = RoundedCornerShape(12.dp),
                                                color = primaryColor.copy(alpha = 0.12f),
                                                modifier = Modifier.fillMaxWidth()
                                            ) {
                                                Row(
                                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                                                    verticalAlignment = Alignment.CenterVertically
                                                ) {
                                                    Icon(Icons.Outlined.Shield, null, tint = primaryColor, modifier = Modifier.size(16.dp))
                                                    Spacer(modifier = Modifier.width(8.dp))
                                                    Text(
                                                        text = "Age automatically derived ($calculatedAge years) • Stays private on device",
                                                        fontFamily = OutfitFontFamily,
                                                        fontSize = 12.sp,
                                                        color = primaryText
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }

                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(top = 14.dp)
                            ) {
                                Button(
                                    onClick = { currentStep = 3 },
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = primaryColor,
                                        contentColor = onPrimaryColor
                                    ),
                                    elevation = ButtonDefaults.buttonElevation(0.dp, 0.dp),
                                    shape = RoundedCornerShape(18.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(54.dp)
                                ) {
                                    Text(
                                        text = "Continue",
                                        color = onPrimaryColor,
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
                    }

                    else -> {
                        val loadProgress = remember { Animatable(0f) }
                        LaunchedEffect(Unit) {
                            loadProgress.animateTo(
                                targetValue = 1f,
                                animationSpec = tween(durationMillis = 5000, easing = LinearEasing)
                            )
                        }
                        val canProceed = loadProgress.value >= 0.999f
                        val displayName = name.trim().ifBlank { "Friend" }

                        BackHandler(enabled = true) {
                            if (canProceed) completeOnboarding()
                        }

                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.fillMaxWidth()) {
                                Spacer(modifier = Modifier.height(6.dp))

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(14.dp)
                                    ) {
                                        Surface(
                                            shape = RoundedCornerShape(16.dp),
                                            color = surfaceColor,
                                            border = BorderStroke(1.dp, borderColor.copy(alpha = 0.5f)),
                                            modifier = Modifier
                                                .size(54.dp)
                                                .graphicsLayer { translationY = logoFloatY }
                                        ) {
                                            Image(
                                                painter = painterResource(id = R.drawable.ic_splash_logo),
                                                contentDescription = "Seitharol Logo",
                                                contentScale = ContentScale.Crop,
                                                modifier = Modifier.fillMaxSize()
                                            )
                                        }
                                        Column {
                                            Text(
                                                text = "SEITHAROL",
                                                fontFamily = SyneFontFamily,
                                                fontWeight = FontWeight.ExtraBold,
                                                fontSize = 15.sp,
                                                letterSpacing = 1.2.sp,
                                                color = primaryText
                                            )
                                            Text(
                                                text = "A Note From the Creator",
                                                fontFamily = OutfitFontFamily,
                                                fontWeight = FontWeight.Medium,
                                                fontSize = 12.5.sp,
                                                color = secondaryText
                                            )
                                        }
                                    }

                                    Surface(
                                        shape = CircleShape,
                                        color = surfaceColor.copy(alpha = 0.8f),
                                        modifier = Modifier
                                            .size(40.dp)
                                            .clip(CircleShape)
                                            .then(if (canProceed) Modifier.clickable { completeOnboarding() } else Modifier)
                                    ) {
                                        Box(contentAlignment = Alignment.Center) {
                                            if (canProceed) {
                                                Icon(
                                                    imageVector = Icons.Default.Close,
                                                    contentDescription = "Enter Seitharol",
                                                    tint = primaryText,
                                                    modifier = Modifier.size(18.dp)
                                                )
                                            } else {
                                                CircularProgressIndicator(
                                                    progress = { loadProgress.value.coerceIn(0f, 1f) },
                                                    modifier = Modifier.size(22.dp),
                                                    color = primaryColor,
                                                    trackColor = secondaryText.copy(alpha = 0.2f),
                                                    strokeWidth = 2.4.dp
                                                )
                                            }
                                        }
                                    }
                                }

                                Spacer(modifier = Modifier.height(22.dp))

                                // Celebratory Milestone Badge: 129 Days
                                Surface(
                                    shape = RoundedCornerShape(18.dp),
                                    color = primaryColor.copy(alpha = 0.14f),
                                    border = BorderStroke(1.dp, primaryColor.copy(alpha = 0.35f))
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = "129",
                                            fontFamily = SyneFontFamily,
                                            fontWeight = FontWeight.ExtraBold,
                                            fontSize = 24.sp,
                                            color = primaryColor
                                        )
                                        Spacer(modifier = Modifier.width(10.dp))
                                        Text(
                                            text = "days of building an ad-free, 100% client-side home for music, videos, movies & local media",
                                            fontFamily = OutfitFontFamily,
                                            fontSize = 12.5.sp,
                                            color = primaryText,
                                            lineHeight = 17.sp
                                        )
                                    }
                                }

                                Spacer(modifier = Modifier.height(16.dp))

                                Surface(
                                    shape = RoundedCornerShape(24.dp),
                                    color = surfaceColor.copy(alpha = 0.45f),
                                    border = BorderStroke(1.dp, borderColor.copy(alpha = 0.42f)),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text(
                                        text = "Welcome $displayName, I'm Yumkhaibam Johnson Singh. I dedicated 129 days to building this multi-media studio for you. My hope is to deliver an ad-free, private, limitless space across music, videos, movies, TV series, and your personal files — serving as a calm companion for deep work and everyday moments.",
                                        fontFamily = OutfitFontFamily,
                                        fontWeight = FontWeight.Normal,
                                        fontSize = 15.sp,
                                        lineHeight = 23.5.sp,
                                        color = primaryText,
                                        modifier = Modifier.padding(20.dp)
                                    )
                                }
                            }

                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(top = 18.dp)
                            ) {
                                Button(
                                    onClick = { if (canProceed) completeOnboarding() },
                                    enabled = canProceed,
                                    shape = RoundedCornerShape(18.dp),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = primaryColor,
                                        contentColor = onPrimaryColor,
                                        disabledContainerColor = surfaceColor,
                                        disabledContentColor = secondaryText.copy(alpha = 0.45f)
                                    ),
                                    elevation = ButtonDefaults.buttonElevation(0.dp, 0.dp, 0.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(54.dp)
                                ) {
                                    Text(
                                        text = if (canProceed) "Get Started" else "Preparing your studio...",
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
}

@Composable
private fun StudioPillarBadge(
    icon: ImageVector,
    label: String,
    accentColor: Color,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.background.copy(alpha = 0.55f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
        modifier = modifier
    ) {
        Column(
            modifier = Modifier.padding(vertical = 8.dp, horizontal = 4.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            Icon(icon, contentDescription = label, tint = accentColor, modifier = Modifier.size(16.dp))
            Text(
                text = label,
                fontFamily = OutfitFontFamily,
                fontWeight = FontWeight.SemiBold,
                fontSize = 10.5.sp,
                color = MaterialTheme.colorScheme.onBackground,
                maxLines = 1
            )
        }
    }
}
