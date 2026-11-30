package com.seitharol.ui.ask

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Base64
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AddComment
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.PlayCircleOutline
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.example.data.AppPreferences
import com.example.data.model.Track
import com.example.ui.theme.OutfitFontFamily
import com.example.ui.theme.SyneFontFamily
import com.seitharol.ai.ClavisAiRepository
import com.seitharol.ui.components.UniversalMediaThumbnail
import com.seitharol.util.ThumbnailTargetSize
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

/**
 * Clavis AI ("Ask") Screen:
 * Interactive prototype-inspired conversational & visual AI engine powered by
 * `nvidia/nemotron-3.5-super-vl:free` on Kilo Free Tier, fully themed to SEITHAROL
 * with clickable Artist / Video / Movie / Song Open cards, Thinking & Searching timeline sheet,
 * Vision image attachment (Photos & Camera), and slide-out Chat History drawer.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ClavisAskScreen(
    recentMediaSummary: String,
    bottomPadding: Dp,
    onPlayTrack: (Track) -> Unit,
    onOpenMovieDetail: (Track) -> Unit,
    onOpenArtist: (String, Boolean) -> Unit,
    onSearchInApp: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current
    val coroutineScope = rememberCoroutineScope()

    val userPrefs by remember { AppPreferences.getInstance(context) }.settings.collectAsState()
    val userName = userPrefs.userName.takeIf { it.isNotBlank() } ?: "Listener"
    val allThreads by ClavisAiRepository.threads.collectAsState()

    LaunchedEffect(Unit) {
        ClavisAiRepository.ensureLoaded(context)
    }

    var activeThreadId by remember { mutableStateOf(UUID.randomUUID().toString()) }
    var messages by remember { mutableStateOf<List<ClavisAiRepository.ClavisMessage>>(emptyList()) }
    var promptText by remember { mutableStateOf("") }
    var isVisionMode by remember { mutableStateOf(true) }
    var isThinking by remember { mutableStateOf(false) }
    var liveSteps by remember { mutableStateOf<List<ClavisAiRepository.ClavisThinkingStep>>(emptyList()) }

    var pendingImageBase64 by remember { mutableStateOf<String?>(null) }
    var showAttachDialog by remember { mutableStateOf(false) }
    var showHistoryDrawer by remember { mutableStateOf(false) }
    var sheetStepsData by remember { mutableStateOf<Pair<List<ClavisAiRepository.ClavisThinkingStep>, Long>?>(null) }
    var feedbackToast by remember { mutableStateOf<String?>(null) }

    val listState = rememberLazyListState()

    LaunchedEffect(feedbackToast) {
        if (feedbackToast != null) {
            kotlinx.coroutines.delay(1800L)
            feedbackToast = null
        }
    }

    LaunchedEffect(messages.size, isThinking) {
        if (messages.isNotEmpty()) {
            runCatching { listState.animateScrollToItem((messages.size - 1).coerceAtLeast(0)) }
        }
    }

    val photoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent()
    ) { uri ->
        if (uri != null) {
            coroutineScope.launch {
                val b64 = ClavisAiRepository.encodeImageToBase64(context, uri = uri)
                if (b64 != null) {
                    pendingImageBase64 = b64
                    isVisionMode = true
                } else {
                    feedbackToast = "Unable to read selected image"
                }
            }
        }
    }

    val cameraLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.TakePicturePreview()
    ) { bmp: Bitmap? ->
        if (bmp != null) {
            coroutineScope.launch {
                val b64 = ClavisAiRepository.encodeImageToBase64(context, cameraBitmap = bmp)
                if (b64 != null) {
                    pendingImageBase64 = b64
                    isVisionMode = true
                }
            }
        }
    }

    fun startNewChat() {
        activeThreadId = UUID.randomUUID().toString()
        messages = emptyList()
        liveSteps = emptyList()
        pendingImageBase64 = null
        showHistoryDrawer = false
    }

    fun submitPrompt(overrideText: String? = null) {
        val rawInput = (overrideText ?: promptText).trim()
        val attachedImg = pendingImageBase64
        if ((rawInput.isBlank() && attachedImg == null) || isThinking) return

        val finalPrompt = rawInput.ifBlank { "Identify what is shown in this image and match related songs, artists, videos, or movies." }
        val userMsg = ClavisAiRepository.ClavisMessage(
            isUser = true,
            text = finalPrompt,
            imageBase64Preview = attachedImg
        )
        val priorHistory = messages
        val nextThreadMsgs = priorHistory + userMsg
        messages = nextThreadMsgs
        if (overrideText == null) promptText = ""
        pendingImageBase64 = null
        keyboardController?.hide()
        focusManager.clearFocus()

        isThinking = true
        liveSteps = listOf(
            ClavisAiRepository.ClavisThinkingStep(
                title = "Parsing request",
                description = "Reading context & preparing Clavis pipeline."
            )
        )

        val threadIdAtSend = activeThreadId
        val threadTitle = priorHistory.firstOrNull { it.isUser }?.text?.take(42) ?: finalPrompt.take(42)

        coroutineScope.launch {
            val result = ClavisAiRepository.askClavis(
                userPrompt = finalPrompt,
                historyMessages = priorHistory,
                imageBase64 = attachedImg,
                isVisionMode = isVisionMode,
                userName = userName,
                recentMediaSummary = recentMediaSummary,
                onStepUpdate = { step ->
                    liveSteps = (liveSteps + step).distinctBy { it.title }
                }
            )
            val assistantMsg = ClavisAiRepository.ClavisMessage(
                isUser = false,
                text = result.replyText,
                thinkingSteps = result.steps,
                thinkingElapsedMs = result.elapsedMs,
                actions = result.actions
            )
            if (activeThreadId == threadIdAtSend) {
                val updatedMsgs = nextThreadMsgs + assistantMsg
                messages = updatedMsgs
                ClavisAiRepository.upsertThread(
                    context = context,
                    thread = ClavisAiRepository.ClavisChatThread(
                        id = threadIdAtSend,
                        title = threadTitle,
                        updatedAtMs = System.currentTimeMillis(),
                        isPinned = allThreads.firstOrNull { it.id == threadIdAtSend }?.isPinned == true,
                        messages = updatedMsgs
                    )
                )
            }
            isThinking = false
        }
    }

    val bgColor = MaterialTheme.colorScheme.background
    val surfaceColor = MaterialTheme.colorScheme.surface
    val surfaceVariant = MaterialTheme.colorScheme.surfaceVariant
    val primaryColor = MaterialTheme.colorScheme.primary
    val onPrimaryColor = MaterialTheme.colorScheme.onPrimary
    val onBgColor = MaterialTheme.colorScheme.onBackground
    val secondaryText = MaterialTheme.colorScheme.onSurfaceVariant

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    listOf(
                        bgColor,
                        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.14f),
                        bgColor
                    )
                )
            )
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
        ) {
            // Top Bar: Brand Header + History + New Chat (matching prototype top controls)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Surface(
                        shape = CircleShape,
                        color = primaryColor.copy(alpha = 0.16f),
                        border = BorderStroke(1.dp, primaryColor.copy(alpha = 0.35f)),
                        modifier = Modifier.size(38.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Default.AutoAwesome,
                                contentDescription = "Clavis AI",
                                tint = primaryColor,
                                modifier = Modifier.size(19.dp)
                            )
                        }
                    }
                    Column {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = "Clavis",
                                fontFamily = SyneFontFamily,
                                fontWeight = FontWeight.Bold,
                                fontSize = 18.sp,
                                color = onBgColor
                            )
                            Surface(
                                shape = RoundedCornerShape(6.dp),
                                color = surfaceVariant
                            ) {
                                Text(
                                    text = "VL",
                                    fontFamily = OutfitFontFamily,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 10.sp,
                                    color = primaryColor,
                                    modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                                )
                            }
                        }
                        Text(
                            text = "Nemotron 3.5 • Music, Videos & Movies",
                            fontFamily = OutfitFontFamily,
                            fontSize = 11.sp,
                            color = secondaryText,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Surface(
                        onClick = { showHistoryDrawer = true },
                        shape = CircleShape,
                        color = surfaceVariant.copy(alpha = 0.85f),
                        modifier = Modifier.size(38.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Default.History,
                                contentDescription = "Chat history",
                                tint = onBgColor,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                    Surface(
                        onClick = { startNewChat() },
                        shape = CircleShape,
                        color = surfaceVariant.copy(alpha = 0.85f),
                        modifier = Modifier.size(38.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Default.AddComment,
                                contentDescription = "New chat",
                                tint = onBgColor,
                                modifier = Modifier.size(17.dp)
                            )
                        }
                    }
                }
            }

            // Center Mode Toggle Pill (adapted from prototype .toggle-pill)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 2.dp, bottom = 6.dp),
                contentAlignment = Alignment.Center
            ) {
                Surface(
                    shape = CircleShape,
                    color = surfaceVariant,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                ) {
                    Row(
                        modifier = Modifier.padding(4.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        ModeToggleChip(
                            label = "Fast",
                            badge = null,
                            selected = !isVisionMode,
                            onClick = { isVisionMode = false }
                        )
                        ModeToggleChip(
                            label = "Nemotron 3.5",
                            badge = "VL",
                            selected = isVisionMode,
                            onClick = { isVisionMode = true }
                        )
                    }
                }
            }

            // Main Body: Either Greeting + 2x2 Starter Cards OR Active Conversation Thread
            if (messages.isEmpty()) {
                LazyColumn(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    contentPadding = PaddingValues(horizontal = 18.dp, vertical = 14.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    item {
                        Text(
                            text = "Hello, $userName!",
                            fontFamily = OutfitFontFamily,
                            fontSize = 13.5.sp,
                            fontWeight = FontWeight.Medium,
                            color = secondaryText,
                            textAlign = TextAlign.Center
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = "What are we going\nto explore today?",
                            fontFamily = SyneFontFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 23.sp,
                            lineHeight = 29.sp,
                            color = onBgColor,
                            textAlign = TextAlign.Center
                        )
                        Spacer(modifier = Modifier.height(22.dp))
                    }

                    item {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                ClavisStarterTopicCard(
                                    title = "Music Discovery",
                                    subtitle = "Suggest timeless songs or indie gems to play now...",
                                    icon = Icons.Default.MusicNote,
                                    accentColor = Color(0xFF4E7BF6),
                                    modifier = Modifier.weight(1f),
                                    onClick = {
                                        submitPrompt("Recommend 3 atmospheric indie & lo-fi songs and the artists behind them")
                                    }
                                )
                                ClavisStarterTopicCard(
                                    title = "Movies & Shows",
                                    subtitle = "Find gripping films or hidden gems ready to watch...",
                                    icon = Icons.Default.Movie,
                                    accentColor = Color(0xFFF0A93C),
                                    modifier = Modifier.weight(1f),
                                    onClick = {
                                        submitPrompt("Suggest 3 underrated adventure or mystery movies I can open right now")
                                    }
                                )
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                ClavisStarterTopicCard(
                                    title = "YouTube Videos",
                                    subtitle = "Locate full documentaries, live sessions & breakdowns...",
                                    icon = Icons.Default.PlayCircleOutline,
                                    accentColor = Color(0xFF35B36A),
                                    modifier = Modifier.weight(1f),
                                    onClick = {
                                        submitPrompt("Find a great live acoustic concert video on YouTube to watch")
                                    }
                                )
                                ClavisStarterTopicCard(
                                    title = "Visual Search",
                                    subtitle = "Upload a movie poster, cover or frame for Clavis VL...",
                                    icon = Icons.Default.Image,
                                    accentColor = Color(0xFFEF4A5B),
                                    modifier = Modifier.weight(1f),
                                    onClick = { showAttachDialog = true }
                                )
                            }
                        }
                    }
                }
            } else {
                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    items(messages, key = { it.id }) { msg ->
                        if (msg.isUser) {
                            ClavisUserBubble(
                                message = msg,
                                onEdit = {
                                    promptText = msg.text
                                    messages = messages.filterNot { it.id == msg.id }
                                    feedbackToast = "Moved message back to input"
                                },
                                onCopy = {
                                    clipboard.setText(AnnotatedString(msg.text))
                                    feedbackToast = "Copied to clipboard"
                                }
                            )
                        } else {
                            ClavisAssistantTurn(
                                message = msg,
                                onOpenThinkingSheet = {
                                    if (msg.thinkingSteps.isNotEmpty()) {
                                        sheetStepsData = msg.thinkingSteps to msg.thinkingElapsedMs
                                    }
                                },
                                onCopy = {
                                    clipboard.setText(AnnotatedString(msg.text))
                                    feedbackToast = "Copied to clipboard"
                                },
                                onShare = {
                                    runCatching {
                                        val sendIntent = Intent(Intent.ACTION_SEND).apply {
                                            putExtra(Intent.EXTRA_TEXT, msg.text)
                                            type = "text/plain"
                                        }
                                        context.startActivity(Intent.createChooser(sendIntent, "Share Clavis answer"))
                                    }
                                },
                                onTriggerAction = { action ->
                                    when (action.type) {
                                        ClavisAiRepository.ActionTargetType.SONG,
                                        ClavisAiRepository.ActionTargetType.VIDEO -> {
                                            action.track?.let { onPlayTrack(it) }
                                        }
                                        ClavisAiRepository.ActionTargetType.MOVIE -> {
                                            action.track?.let { onOpenMovieDetail(it) }
                                        }
                                        ClavisAiRepository.ActionTargetType.ARTIST -> {
                                            action.artistName?.let { onOpenArtist(it, action.isChannel) }
                                        }
                                        ClavisAiRepository.ActionTargetType.SEARCH -> {
                                            action.searchQuery?.let { onSearchInApp(it) }
                                        }
                                    }
                                }
                            )
                        }
                    }

                    if (isThinking) {
                        item(key = "active_thinking_pill") {
                            ThinkingStatusPill(
                                isComplete = false,
                                elapsedMs = 0L,
                                onClick = {
                                    if (liveSteps.isNotEmpty()) {
                                        sheetStepsData = liveSteps to 0L
                                    }
                                }
                            )
                        }
                    }
                }
            }

            // Attached Image Chip (for Vision queries)
            if (pendingImageBase64 != null) {
                val decodedPreview = remember(pendingImageBase64) {
                    decodePreviewBitmap(pendingImageBase64)
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = surfaceVariant,
                        border = BorderStroke(1.dp, primaryColor.copy(alpha = 0.4f))
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            if (decodedPreview != null) {
                                Image(
                                    bitmap = decodedPreview,
                                    contentDescription = "Attached image",
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier
                                        .size(38.dp)
                                        .clip(RoundedCornerShape(8.dp))
                                )
                            }
                            Text(
                                text = "Image ready for Clavis VL",
                                fontFamily = OutfitFontFamily,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                                color = onBgColor,
                                maxLines = 1
                            )
                            IconButton(
                                onClick = { pendingImageBase64 = null },
                                modifier = Modifier.size(24.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Close,
                                    contentDescription = "Remove image",
                                    tint = secondaryText,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        }
                    }
                }
            }

            // Bottom Prompt Bar (matches HTML .input-bar + rides cleanly above IME or MiniPlayer/Floating Nav)
            val imeBottom = WindowInsets.ime.asPaddingValues().calculateBottomPadding()
            val navBarBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
            val effectiveBottomPadding = maxOf(imeBottom + 8.dp, bottomPadding + navBarBottom)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 16.dp, end = 16.dp, top = 6.dp, bottom = effectiveBottomPadding),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Surface(
                    onClick = { showAttachDialog = true },
                    shape = CircleShape,
                    color = surfaceColor,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)),
                    shadowElevation = 2.dp,
                    modifier = Modifier.size(44.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Default.Add,
                            contentDescription = "Attach photo for Vision",
                            tint = onBgColor,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }

                Surface(
                    shape = CircleShape,
                    color = surfaceColor,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)),
                    shadowElevation = 2.dp,
                    modifier = Modifier.weight(1f)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 16.dp, end = 6.dp, top = 5.dp, bottom = 5.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(modifier = Modifier.weight(1f)) {
                            if (promptText.isEmpty()) {
                                Text(
                                    text = "Ask Clavis about songs, movies...",
                                    fontFamily = OutfitFontFamily,
                                    fontSize = 14.sp,
                                    color = secondaryText,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            BasicTextField(
                                value = promptText,
                                onValueChange = { promptText = it },
                                textStyle = TextStyle(
                                    fontFamily = OutfitFontFamily,
                                    fontSize = 14.sp,
                                    color = onBgColor
                                ),
                                cursorBrush = SolidColor(primaryColor),
                                maxLines = 3,
                                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                                keyboardActions = KeyboardActions(onSend = { submitPrompt() }),
                                modifier = Modifier.fillMaxWidth()
                            )
                        }

                        Spacer(modifier = Modifier.width(6.dp))

                        val canSend = (promptText.isNotBlank() || pendingImageBase64 != null) && !isThinking
                        Surface(
                            onClick = { submitPrompt() },
                            enabled = canSend,
                            shape = CircleShape,
                            color = if (canSend) primaryColor else surfaceVariant,
                            modifier = Modifier.size(34.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                if (isThinking) {
                                    CircularProgressIndicator(
                                        strokeWidth = 2.dp,
                                        color = primaryColor,
                                        modifier = Modifier.size(16.dp)
                                    )
                                } else {
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Filled.Send,
                                        contentDescription = "Send prompt",
                                        tint = if (canSend) onPrimaryColor else secondaryText,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // Transient pill feedback toast
        AnimatedVisibility(
            visible = feedbackToast != null,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = bottomPadding + 62.dp)
                .zIndex(20f)
        ) {
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.inverseSurface,
                shadowElevation = 6.dp
            ) {
                Text(
                    text = feedbackToast.orEmpty(),
                    fontFamily = OutfitFontFamily,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.inverseOnSurface,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp)
                )
            }
        }

        // Slide-out Left Chat History Panel (matching prototype .history-panel with Pin & Delete)
        AnimatedVisibility(
            visible = showHistoryDrawer,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .fillMaxSize()
                .zIndex(30f)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.42f))
                    .clickable { showHistoryDrawer = false }
            )
        }
        AnimatedVisibility(
            visible = showHistoryDrawer,
            enter = slideInHorizontally(initialOffsetX = { -it }),
            exit = slideOutHorizontally(targetOffsetX = { -it }),
            modifier = Modifier
                .fillMaxHeight()
                .fillMaxWidth(0.78f)
                .widthIn(max = 310.dp)
                .zIndex(31f)
        ) {
            Surface(
                color = surfaceColor,
                shadowElevation = 16.dp,
                modifier = Modifier.fillMaxSize()
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .statusBarsPadding()
                        .navigationBarsPadding()
                        .padding(16.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Chat History",
                            fontFamily = SyneFontFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 19.sp,
                            color = onBgColor
                        )
                        IconButton(onClick = { showHistoryDrawer = false }) {
                            Icon(Icons.Default.Close, contentDescription = "Close history", tint = onBgColor)
                        }
                    }

                    Spacer(modifier = Modifier.height(10.dp))

                    Button(
                        onClick = { startNewChat() },
                        shape = CircleShape,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = primaryColor.copy(alpha = 0.14f),
                            contentColor = primaryColor
                        ),
                        elevation = null,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "New chat",
                            fontFamily = OutfitFontFamily,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 14.sp
                        )
                    }

                    Spacer(modifier = Modifier.height(14.dp))

                    if (allThreads.isEmpty()) {
                        Box(
                            modifier = Modifier.weight(1f).fillMaxWidth(),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = "Your conversations with Clavis appear here.",
                                fontFamily = OutfitFontFamily,
                                fontSize = 13.sp,
                                color = secondaryText,
                                textAlign = TextAlign.Center
                            )
                        }
                    } else {
                        LazyColumn(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            items(allThreads, key = { it.id }) { thread ->
                                var menuOpen by remember { mutableStateOf(false) }
                                Surface(
                                    onClick = {
                                        activeThreadId = thread.id
                                        messages = thread.messages
                                        showHistoryDrawer = false
                                    },
                                    shape = RoundedCornerShape(14.dp),
                                    color = if (thread.id == activeThreadId) primaryColor.copy(alpha = 0.12f) else surfaceVariant.copy(alpha = 0.55f)
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 12.dp, vertical = 10.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(5.dp)
                                            ) {
                                                if (thread.isPinned) {
                                                    Icon(
                                                        imageVector = Icons.Default.PushPin,
                                                        contentDescription = "Pinned",
                                                        tint = primaryColor,
                                                        modifier = Modifier.size(13.dp)
                                                    )
                                                }
                                                Text(
                                                    text = thread.title.ifBlank { "Clavis chat" },
                                                    fontFamily = OutfitFontFamily,
                                                    fontWeight = FontWeight.SemiBold,
                                                    fontSize = 13.5.sp,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                    color = onBgColor
                                                )
                                            }
                                            Text(
                                                text = "${formatRelativeDate(thread.updatedAtMs)} • ${thread.messages.size} msgs",
                                                fontFamily = OutfitFontFamily,
                                                fontSize = 11.sp,
                                                color = secondaryText
                                            )
                                        }

                                        Box {
                                            IconButton(
                                                onClick = { menuOpen = true },
                                                modifier = Modifier.size(28.dp)
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Default.MoreVert,
                                                    contentDescription = "Chat options",
                                                    tint = secondaryText,
                                                    modifier = Modifier.size(17.dp)
                                                )
                                            }
                                            DropdownMenu(
                                                expanded = menuOpen,
                                                onDismissRequest = { menuOpen = false }
                                            ) {
                                                DropdownMenuItem(
                                                    text = { Text(if (thread.isPinned) "Unpin" else "Pin", fontFamily = OutfitFontFamily) },
                                                    leadingIcon = { Icon(Icons.Default.PushPin, null, modifier = Modifier.size(16.dp)) },
                                                    onClick = {
                                                        menuOpen = false
                                                        ClavisAiRepository.togglePin(context, thread.id)
                                                    }
                                                )
                                                DropdownMenuItem(
                                                    text = { Text("Delete", fontFamily = OutfitFontFamily, color = MaterialTheme.colorScheme.error) },
                                                    leadingIcon = { Icon(Icons.Default.DeleteOutline, null, tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(16.dp)) },
                                                    onClick = {
                                                        menuOpen = false
                                                        ClavisAiRepository.deleteThread(context, thread.id)
                                                        if (thread.id == activeThreadId) startNewChat()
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

    // Vision Image Picker Sheet (Photos / Camera + format notice matching prototype)
    if (showAttachDialog) {
        ModalBottomSheet(
            onDismissRequest = { showAttachDialog = false },
            containerColor = surfaceColor,
            shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 10.dp)
                    .navigationBarsPadding(),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = "Attach image for Clavis Vision",
                    fontFamily = SyneFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 17.sp,
                    color = onBgColor
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Surface(
                        onClick = {
                            showAttachDialog = false
                            photoPickerLauncher.launch("image/*")
                        },
                        shape = RoundedCornerShape(16.dp),
                        color = surfaceVariant,
                        modifier = Modifier.weight(1f)
                    ) {
                        Row(
                            modifier = Modifier.padding(vertical = 14.dp, horizontal = 14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(Icons.Default.Image, null, tint = primaryColor, modifier = Modifier.size(20.dp))
                            Text("Photos", fontFamily = OutfitFontFamily, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, color = onBgColor)
                        }
                    }

                    Surface(
                        onClick = {
                            showAttachDialog = false
                            cameraLauncher.launch(null)
                        },
                        shape = RoundedCornerShape(16.dp),
                        color = surfaceVariant,
                        modifier = Modifier.weight(1f)
                    ) {
                        Row(
                            modifier = Modifier.padding(vertical = 14.dp, horizontal = 14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(Icons.Default.CameraAlt, null, tint = primaryColor, modifier = Modifier.size(20.dp))
                            Text("Camera", fontFamily = OutfitFontFamily, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, color = onBgColor)
                        }
                    }
                }
                Text(
                    text = "Only image files can be attached — .txt and other document formats aren't supported.",
                    fontFamily = OutfitFontFamily,
                    fontSize = 11.5.sp,
                    color = secondaryText,
                    lineHeight = 16.sp
                )
                Spacer(modifier = Modifier.height(6.dp))
            }
        }
    }

    // "Thinking & searching" Step Timeline Modal Sheet
    sheetStepsData?.let { (steps, elapsedMs) ->
        ModalBottomSheet(
            onDismissRequest = { sheetStepsData = null },
            containerColor = surfaceColor,
            shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 10.dp)
                    .navigationBarsPadding()
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Surface(
                        shape = CircleShape,
                        color = primaryColor.copy(alpha = 0.14f),
                        modifier = Modifier.size(34.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(Icons.Default.AutoAwesome, null, tint = primaryColor, modifier = Modifier.size(17.dp))
                        }
                    }
                    Column {
                        Text(
                            text = "Thinking & searching",
                            fontFamily = SyneFontFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 17.sp,
                            color = onBgColor
                        )
                        if (elapsedMs > 0L) {
                            Text(
                                text = "Took ${"%.1f".format(elapsedMs / 1000f)}s",
                                fontFamily = OutfitFontFamily,
                                fontSize = 12.sp,
                                color = secondaryText
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(16.dp))

                steps.forEachIndexed { idx, step ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = if (idx == steps.lastIndex) 8.dp else 14.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Box(
                                modifier = Modifier
                                    .padding(top = 4.dp)
                                    .size(9.dp)
                                    .clip(CircleShape)
                                    .background(Color(0xFF35B36A))
                            )
                            if (idx != steps.lastIndex) {
                                Box(
                                    modifier = Modifier
                                        .width(1.5.dp)
                                        .height(26.dp)
                                        .background(MaterialTheme.colorScheme.outlineVariant)
                                )
                            }
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = step.title,
                                fontFamily = OutfitFontFamily,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 13.5.sp,
                                color = onBgColor
                            )
                            if (step.description.isNotBlank()) {
                                Text(
                                    text = step.description,
                                    fontFamily = OutfitFontFamily,
                                    fontSize = 12.sp,
                                    color = secondaryText,
                                    lineHeight = 16.5.sp
                                )
                            }
                            if (step.queries.isNotEmpty()) {
                                Spacer(modifier = Modifier.height(6.dp))
                                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    items(step.queries) { q ->
                                        Surface(
                                            shape = CircleShape,
                                            color = surfaceVariant
                                        ) {
                                            Row(
                                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                                            ) {
                                                Icon(Icons.Default.Search, null, tint = secondaryText, modifier = Modifier.size(12.dp))
                                                Text(
                                                    text = q,
                                                    fontFamily = OutfitFontFamily,
                                                    fontSize = 11.5.sp,
                                                    color = onBgColor,
                                                    maxLines = 1
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                Spacer(modifier = Modifier.height(10.dp))
            }
        }
    }
}

@Composable
private fun ModeToggleChip(
    label: String,
    badge: String?,
    selected: Boolean,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = if (selected) MaterialTheme.colorScheme.surface else Color.Transparent,
        shadowElevation = if (selected) 2.dp else 0.dp
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Text(
                text = label,
                fontFamily = OutfitFontFamily,
                fontWeight = FontWeight.SemiBold,
                fontSize = 12.5.sp,
                maxLines = 1,
                softWrap = false,
                color = if (selected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (badge != null) {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.primary
                ) {
                    Text(
                        text = badge,
                        fontFamily = OutfitFontFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 9.5.sp,
                        maxLines = 1,
                        softWrap = false,
                        color = MaterialTheme.colorScheme.onPrimary,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun ClavisStarterTopicCard(
    title: String,
    subtitle: String,
    icon: ImageVector,
    accentColor: Color,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
        shadowElevation = 2.dp,
        modifier = modifier.heightIn(min = 128.dp)
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Surface(
                shape = CircleShape,
                color = accentColor.copy(alpha = 0.14f),
                modifier = Modifier.size(36.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = accentColor,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
            Text(
                text = title,
                fontFamily = OutfitFontFamily,
                fontWeight = FontWeight.Bold,
                fontSize = 14.sp,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = subtitle,
                fontFamily = OutfitFontFamily,
                fontSize = 11.5.sp,
                lineHeight = 15.5.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun ClavisUserBubble(
    message: ClavisAiRepository.ClavisMessage,
    onEdit: () -> Unit,
    onCopy: () -> Unit
) {
    val imgBitmap = remember(message.imageBase64Preview) { decodePreviewBitmap(message.imageBase64Preview) }
    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.End
    ) {
        Surface(
            shape = RoundedCornerShape(topStart = 18.dp, topEnd = 4.dp, bottomStart = 18.dp, bottomEnd = 18.dp),
            color = MaterialTheme.colorScheme.primaryContainer,
            modifier = Modifier.widthIn(max = 290.dp)
        ) {
            Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
                if (imgBitmap != null) {
                    Image(
                        bitmap = imgBitmap,
                        contentDescription = "Uploaded reference",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(132.dp)
                            .clip(RoundedCornerShape(10.dp))
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                }
                Text(
                    text = message.text,
                    fontFamily = OutfitFontFamily,
                    fontSize = 13.5.sp,
                    lineHeight = 19.sp,
                    color = MaterialTheme.colorScheme.onPrimaryContainer
                )
            }
        }
        Spacer(modifier = Modifier.height(4.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            TinyActionChip(icon = Icons.Default.Edit, label = "Edit", onClick = onEdit)
            TinyActionChip(icon = Icons.Default.ContentCopy, label = "Copy", onClick = onCopy)
        }
    }
}

@Composable
private fun ClavisAssistantTurn(
    message: ClavisAiRepository.ClavisMessage,
    onOpenThinkingSheet: () -> Unit,
    onCopy: () -> Unit,
    onShare: () -> Unit,
    onTriggerAction: (ClavisAiRepository.ClavisActionItem) -> Unit
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        if (message.thinkingSteps.isNotEmpty()) {
            ThinkingStatusPill(
                isComplete = true,
                elapsedMs = message.thinkingElapsedMs,
                onClick = onOpenThinkingSheet
            )
        }

        Surface(
            shape = RoundedCornerShape(topStart = 4.dp, topEnd = 18.dp, bottomStart = 18.dp, bottomEnd = 18.dp),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = formatMarkdownBold(message.text),
                    fontFamily = OutfitFontFamily,
                    fontSize = 13.5.sp,
                    lineHeight = 20.sp,
                    color = MaterialTheme.colorScheme.onSurface
                )

                if (message.actions.isNotEmpty()) {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        message.actions.forEach { action ->
                            ClavisDirectOpenCard(
                                action = action,
                                onClick = { onTriggerAction(action) }
                            )
                        }
                    }
                }
            }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            TinyActionChip(icon = Icons.Default.ContentCopy, label = "Copy", onClick = onCopy)
            TinyActionChip(icon = Icons.Default.Share, label = "Share", onClick = onShare)
        }
    }
}

@Composable
private fun ThinkingStatusPill(
    isComplete: Boolean,
    elapsedMs: Long,
    onClick: () -> Unit
) {
    val spinTransition = rememberInfiniteTransition(label = "clavis_think")
    val spinAngle by spinTransition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(1400, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "clavis_spin"
    )
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 11.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (isComplete) {
                Icon(
                    imageVector = Icons.Default.CheckCircle,
                    contentDescription = null,
                    tint = Color(0xFF35B36A),
                    modifier = Modifier.size(16.dp)
                )
            } else {
                Icon(
                    imageVector = Icons.Default.AutoAwesome,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier
                        .size(15.dp)
                        .rotate(spinAngle)
                )
            }
            Column {
                Text(
                    text = "Thinking & searching",
                    fontFamily = OutfitFontFamily,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 12.5.sp,
                    color = MaterialTheme.colorScheme.onSurface
                )
                if (isComplete && elapsedMs > 0L) {
                    Text(
                        text = "Took ${"%.1f".format(elapsedMs / 1000f)}s • tap to view",
                        fontFamily = OutfitFontFamily,
                        fontSize = 10.5.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            Icon(
                imageVector = Icons.Default.ExpandMore,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(16.dp)
            )
        }
    }
}

@Composable
private fun ClavisDirectOpenCard(
    action: ClavisAiRepository.ClavisActionItem,
    onClick: () -> Unit
) {
    val isWideMedia = action.type == ClavisAiRepository.ActionTargetType.VIDEO ||
        action.type == ClavisAiRepository.ActionTargetType.MOVIE
    val badgeLabel = when (action.type) {
        ClavisAiRepository.ActionTargetType.SONG -> "SONG"
        ClavisAiRepository.ActionTargetType.VIDEO -> "VIDEO"
        ClavisAiRepository.ActionTargetType.MOVIE -> "MOVIE"
        ClavisAiRepository.ActionTargetType.ARTIST -> "ARTIST"
        ClavisAiRepository.ActionTargetType.SEARCH -> "SEARCH"
    }
    val ctaLabel = when (action.type) {
        ClavisAiRepository.ActionTargetType.SONG,
        ClavisAiRepository.ActionTargetType.VIDEO -> "Play"
        else -> "Open"
    }
    val ctaIcon = when (action.type) {
        ClavisAiRepository.ActionTargetType.SONG,
        ClavisAiRepository.ActionTargetType.VIDEO -> Icons.Default.PlayArrow
        else -> Icons.AutoMirrored.Filled.OpenInNew
    }

    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.72f),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            if (action.artUrl.isNotBlank()) {
                Box(
                    modifier = Modifier
                        .width(if (isWideMedia) 72.dp else 44.dp)
                        .height(if (isWideMedia) 42.dp else 44.dp)
                        .clip(if (isWideMedia) RoundedCornerShape(0.dp) else RoundedCornerShape(8.dp))
                ) {
                    UniversalMediaThumbnail(
                        artUrl = action.artUrl,
                        isVideo = isWideMedia,
                        preventPortraitCrop = isWideMedia,
                        contentDescription = action.title,
                        contentScale = ContentScale.Crop,
                        targetSize = ThumbnailTargetSize.LIST_THUMB,
                        modifier = Modifier.fillMaxSize()
                    )
                }
            } else {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f),
                    modifier = Modifier.size(42.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = when (action.type) {
                                ClavisAiRepository.ActionTargetType.ARTIST -> Icons.Default.Person
                                ClavisAiRepository.ActionTargetType.MOVIE -> Icons.Default.Movie
                                else -> Icons.Default.Search
                            },
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(19.dp)
                        )
                    }
                }
            }

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = badgeLabel,
                    fontFamily = OutfitFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 9.5.sp,
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 1
                )
                Text(
                    text = action.title,
                    fontFamily = OutfitFontFamily,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 13.sp,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = action.subtitle,
                    fontFamily = OutfitFontFamily,
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.clip(CircleShape)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    Icon(
                        imageVector = ctaIcon,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onPrimary,
                        modifier = Modifier.size(13.dp)
                    )
                    Text(
                        text = ctaLabel,
                        fontFamily = OutfitFontFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 11.5.sp,
                        maxLines = 1,
                        softWrap = false,
                        color = MaterialTheme.colorScheme.onPrimary
                    )
                }
            }
        }
    }
}

@Composable
private fun TinyActionChip(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Icon(icon, null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(12.dp))
            Text(
                text = label,
                fontFamily = OutfitFontFamily,
                fontWeight = FontWeight.Medium,
                fontSize = 11.sp,
                maxLines = 1,
                softWrap = false,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

private fun decodePreviewBitmap(base64: String?): androidx.compose.ui.graphics.ImageBitmap? {
    if (base64.isNullOrBlank()) return null
    return runCatching {
        val bytes = Base64.decode(base64, Base64.DEFAULT)
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
    }.getOrNull()
}

private fun formatMarkdownBold(raw: String): AnnotatedString {
    val boldRegex = Regex("""\*\*(.+?)\*\*""")
    return buildAnnotatedString {
        var idx = 0
        for (match in boldRegex.findAll(raw)) {
            if (match.range.first > idx) {
                append(raw.substring(idx, match.range.first))
            }
            withStyle(SpanStyle(fontWeight = FontWeight.Bold)) {
                append(match.groupValues[1])
            }
            idx = match.range.last + 1
        }
        if (idx < raw.length) {
            append(raw.substring(idx))
        }
    }
}

private fun formatRelativeDate(timestampMs: Long): String {
    if (timestampMs <= 0L) return "Recent"
    val diffHours = (System.currentTimeMillis() - timestampMs) / 3_600_000L
    return when {
        diffHours < 1L -> "Just now"
        diffHours < 24L -> "${diffHours}h ago"
        diffHours < 48L -> "Yesterday"
        else -> SimpleDateFormat("MMM d", Locale.getDefault()).format(Date(timestampMs))
    }
}
