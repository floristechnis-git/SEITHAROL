package com.seitharol.ui.components

import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.HelpOutline
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil.compose.AsyncImage
import com.example.data.model.LyricsLine
import com.example.data.model.Track
import com.example.ui.theme.OutfitFontFamily
import com.example.ui.theme.SyneFontFamily
import com.seitharol.data.local.OfflineLyricsStore
import java.io.File

/**
 * Full-screen dialog for editing a track's title, artist, album, cover art, and `.lrc` / plain
 * lyrics (stored offline in both Room and `OfflineLyricsStore`), plus the 4-step guide for searching
 * and saving lyrics.
 */
@Composable
fun MediaInfoAndLyricsEditorDialog(
    track: Track,
    currentLyricsLines: List<LyricsLine>,
    onDismiss: () -> Unit,
    onSave: (title: String, artist: String, album: String, artUrl: String, lyricsText: String) -> Unit
) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current

    val initialLrc = remember(track.id, track.lyrics, currentLyricsLines) {
        track.lyrics.ifBlank {
            OfflineLyricsStore.loadLyrics(context, track.id).orEmpty().ifBlank {
                OfflineLyricsStore.serializeToLrc(currentLyricsLines)
            }
        }
    }

    var title by remember(track.id) { mutableStateOf(track.title) }
    var artist by remember(track.id) { mutableStateOf(track.artist) }
    var album by remember(track.id) { mutableStateOf(track.album) }
    var artUrl by remember(track.id) { mutableStateOf(track.artUrl) }
    var lyricsText by remember(track.id) { mutableStateOf(initialLrc) }
    var showHowToGuide by remember { mutableStateOf(false) }

    val imagePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent()
    ) { uri: Uri? ->
        if (uri != null) {
            val savedPath = runCatching {
                val coverDir = File(context.filesDir, "custom_covers").apply { if (!exists()) mkdirs() }
                val safeName = track.id.replace(Regex("[^a-zA-Z0-9._-]"), "_").take(80)
                val dest = File(coverDir, "${safeName}_cover.jpg")
                context.contentResolver.openInputStream(uri)?.use { input ->
                    dest.outputStream().use { output -> input.copyTo(output) }
                }
                if (dest.exists() && dest.length() > 0L) Uri.fromFile(dest).toString() else uri.toString()
            }.getOrElse { uri.toString() }
            artUrl = savedPath
        }
    }

    val lrcPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            runCatching {
                context.contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { reader ->
                    val content = reader.readText()
                    if (content.isNotBlank()) {
                        lyricsText = content
                        Toast.makeText(context, "Imported lyrics file", Toast.LENGTH_SHORT).show()
                    }
                }
            }.onFailure {
                Toast.makeText(context, "Could not read selected file", Toast.LENGTH_SHORT).show()
            }
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = MaterialTheme.colorScheme.background
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .navigationBarsPadding()
            ) {
                // Header bar matching reference: Back, "Edit media info", Checkmark save
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    IconButton(onClick = onDismiss) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Back",
                            tint = MaterialTheme.colorScheme.onBackground
                        )
                    }
                    Text(
                        text = "Edit media info",
                        fontFamily = SyneFontFamily,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 18.sp,
                        color = MaterialTheme.colorScheme.onBackground
                    )
                    IconButton(
                        onClick = {
                            onSave(title, artist, album, artUrl, lyricsText)
                            Toast.makeText(context, "Saved offline metadata & lyrics", Toast.LENGTH_SHORT).show()
                            onDismiss()
                        }
                    ) {
                        Icon(
                            imageVector = Icons.Default.Check,
                            contentDescription = "Save",
                            tint = MaterialTheme.colorScheme.primary
                        )
                    }
                }

                Column(
                    modifier = Modifier
                        .weight(1f)
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 20.dp, vertical = 6.dp)
                ) {
                    // Cover Art header + Camera trigger
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = if (track.isVideoTrack) "Thumbnail cover" else "Artwork cover",
                            fontFamily = SyneFontFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 16.sp,
                            color = MaterialTheme.colorScheme.onBackground
                        )
                        IconButton(onClick = { imagePicker.launch("image/*") }) {
                            Icon(
                                imageVector = Icons.Default.CameraAlt,
                                contentDescription = "Select local cover",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .then(
                                if (track.isVideoTrack) Modifier.aspectRatio(16f / 9f)
                                else Modifier.aspectRatio(1f)
                            )
                            .clip(RoundedCornerShape(if (track.isVideoTrack) 0.dp else 10.dp))
                            .background(MaterialTheme.colorScheme.surfaceVariant)
                            .clickable { imagePicker.launch("image/*") },
                        contentAlignment = Alignment.Center
                    ) {
                        if (artUrl.isNotBlank()) {
                            AsyncImage(
                                model = artUrl,
                                contentDescription = title,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize()
                            )
                        }
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(Color.Black.copy(alpha = 0.35f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = "SELECT LOCAL COVER",
                                color = Color.White.copy(alpha = 0.88f),
                                fontFamily = OutfitFontFamily,
                                fontWeight = FontWeight.Bold,
                                fontSize = 13.sp,
                                letterSpacing = 0.8.sp
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(16.dp))

                    EditableMetadataRow(
                        label = "Title",
                        value = title,
                        onValueChange = { title = it }
                    )
                    EditableMetadataRow(
                        label = "Artist",
                        value = artist,
                        onValueChange = { artist = it }
                    )
                    EditableMetadataRow(
                        label = "Album",
                        value = album,
                        onValueChange = { album = it }
                    )

                    Spacer(modifier = Modifier.height(18.dp))

                    // Lyrics Section Header + Guide icon
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Lyrics (.lrc or plain)",
                            fontFamily = SyneFontFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 16.sp,
                            color = MaterialTheme.colorScheme.onBackground
                        )
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            TextButton(onClick = { showHowToGuide = true }) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Filled.HelpOutline,
                                    contentDescription = "How to search and save lyrics",
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("How to guide", fontSize = 12.sp, fontFamily = OutfitFontFamily)
                            }
                            IconButton(
                                onClick = {
                                    lrcPicker.launch(arrayOf("text/*", "application/octet-stream", "*/*"))
                                }
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Description,
                                    contentDescription = "Select local lyrics file",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(8.dp))

                    // Quick file / paste bar
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = { lrcPicker.launch(arrayOf("text/*", "application/octet-stream", "*/*")) },
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Default.FolderOpen, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Load .lrc File", fontSize = 12.sp, fontFamily = OutfitFontFamily)
                        }
                        OutlinedButton(
                            onClick = {
                                val pasted = clipboard.getText()?.text.orEmpty()
                                if (pasted.isNotBlank()) {
                                    lyricsText = pasted
                                    Toast.makeText(context, "Pasted lyrics from clipboard", Toast.LENGTH_SHORT).show()
                                } else {
                                    Toast.makeText(context, "Clipboard is empty", Toast.LENGTH_SHORT).show()
                                }
                            },
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Default.ContentPaste, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Paste Lyrics", fontSize = 12.sp, fontFamily = OutfitFontFamily)
                        }
                    }

                    Spacer(modifier = Modifier.height(10.dp))

                    OutlinedTextField(
                        value = lyricsText,
                        onValueChange = { lyricsText = it },
                        placeholder = {
                            Text(
                                text = "Select a local .lrc file or paste synced timestamps ([00:12.40]Line text) or plain lyrics here...",
                                fontFamily = OutfitFontFamily,
                                fontSize = 13.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f)
                            )
                        },
                        textStyle = TextStyle(
                            fontFamily = OutfitFontFamily,
                            fontSize = 13.sp,
                            color = MaterialTheme.colorScheme.onSurface,
                            lineHeight = 20.sp
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 210.dp, max = 380.dp),
                        shape = RoundedCornerShape(10.dp)
                    )

                    Spacer(modifier = Modifier.height(24.dp))
                }
            }
        }
    }

    if (showHowToGuide) {
        HowToSearchSaveLyricsDialog(
            onDismiss = { showHowToGuide = false },
            onTryItOut = { showHowToGuide = false }
        )
    }
}

@Composable
private fun EditableMetadataRow(
    label: String,
    value: String,
    onValueChange: (String) -> Unit
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = label,
                fontFamily = OutfitFontFamily,
                fontSize = 14.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.width(64.dp)
            )
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                singleLine = true,
                textStyle = TextStyle(
                    fontFamily = OutfitFontFamily,
                    fontSize = 15.sp,
                    color = MaterialTheme.colorScheme.onBackground
                ),
                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                modifier = Modifier.weight(1f)
            )
            Icon(
                imageVector = Icons.Default.Edit,
                contentDescription = "Edit $label",
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(18.dp)
            )
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f))
    }
}

/**
 * 4-step illustrated modal matching the reference guide for searching, copying, editing,
 * and viewing saved offline lyrics.
 */
@Composable
fun HowToSearchSaveLyricsDialog(
    onDismiss: () -> Unit,
    onTryItOut: () -> Unit
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = Color(0xFF0A0A0D),
            contentColor = Color.White
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .navigationBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 10.dp)
            ) {
                IconButton(onClick = onDismiss) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = "Back",
                        tint = Color.White
                    )
                }

                Spacer(modifier = Modifier.height(6.dp))

                Text(
                    text = "How to search and save lyrics",
                    fontFamily = SyneFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 22.sp,
                    color = Color.White,
                    modifier = Modifier.padding(horizontal = 4.dp)
                )

                Spacer(modifier = Modifier.height(16.dp))

                Column(
                    modifier = Modifier
                        .weight(1f)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(18.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        LyricsStepGuideCard(
                            stepLabel = "STEP1",
                            caption = "Tap a search result to select it",
                            modifier = Modifier.weight(1f)
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .background(Color.White)
                                    .padding(10.dp),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Spacer(modifier = Modifier.height(14.dp))
                                Text("Search Web", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Color(0xFF4285F4))
                                Spacer(modifier = Modifier.height(4.dp))
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(Color(0xFFF1F3F4))
                                        .padding(horizontal = 6.dp, vertical = 4.dp)
                                ) {
                                    Text("lyrics Young Girls...", fontSize = 8.sp, color = Color.DarkGray, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                                Spacer(modifier = Modifier.height(8.dp))
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .weight(1f)
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(Color(0xFFF3E5F5))
                                        .padding(6.dp)
                                ) {
                                    Text(
                                        text = "I spent all my money...\nAll these roads steer me\nAll you young wild girls",
                                        fontSize = 7.5.sp,
                                        lineHeight = 10.sp,
                                        color = Color(0xFF2B2B2B)
                                    )
                                }
                            }
                        }

                        LyricsStepGuideCard(
                            stepLabel = "STEP2",
                            caption = "Select the lyrics you want and copy them",
                            modifier = Modifier.weight(1f)
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .background(Color.White)
                                    .padding(10.dp),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Spacer(modifier = Modifier.height(16.dp))
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = Color(0xFF2B2B2F)
                                ) {
                                    Text(
                                        text = "Copy   Select All   ⋮",
                                        color = Color.White,
                                        fontSize = 8.5.sp,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                                    )
                                }
                                Spacer(modifier = Modifier.height(8.dp))
                                repeat(4) {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(vertical = 2.dp)
                                            .clip(RoundedCornerShape(3.dp))
                                            .background(Color(0xFFD1B3FF))
                                            .padding(horizontal = 4.dp, vertical = 1.dp)
                                    ) {
                                        Text("Matched lyric line cue", fontSize = 8.sp, color = Color(0xFF1A1A1A))
                                    }
                                }
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        LyricsStepGuideCard(
                            stepLabel = "STEP3",
                            caption = "Edit and save the lyrics",
                            modifier = Modifier.weight(1f)
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .background(Color.White)
                                    .padding(10.dp),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.End
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Check,
                                        contentDescription = null,
                                        tint = Color(0xFF7B2CBF),
                                        modifier = Modifier.size(14.dp)
                                    )
                                }
                                Spacer(modifier = Modifier.height(6.dp))
                                Text("Edit lyrics", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = Color.Black)
                                Spacer(modifier = Modifier.height(8.dp))
                                Text(
                                    text = "[00:12.40] Verse line 1\n[00:16.80] Verse line 2\n[00:21.10] Chorus cue\n[00:25.50] Chorus cue",
                                    fontSize = 8.sp,
                                    lineHeight = 12.sp,
                                    color = Color(0xFF555555),
                                    textAlign = TextAlign.Center
                                )
                            }
                        }

                        LyricsStepGuideCard(
                            stepLabel = "STEP4",
                            caption = "Return to the lyrics page to view",
                            modifier = Modifier.weight(1f)
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .background(Color(0xFF3A3A2E))
                                    .padding(10.dp),
                                verticalArrangement = Arrangement.SpaceBetween,
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Spacer(modifier = Modifier.height(10.dp))
                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    Text("Faded intro line", fontSize = 7.5.sp, color = Color.White.copy(alpha = 0.45f))
                                    Text("Active synced line", fontSize = 9.5.sp, fontWeight = FontWeight.Bold, color = Color.White)
                                    Text("Next upcoming line", fontSize = 7.5.sp, color = Color.White.copy(alpha = 0.55f))
                                }
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(3.dp)
                                        .clip(RoundedCornerShape(2.dp))
                                        .background(Color.White.copy(alpha = 0.25f))
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth(0.45f)
                                            .fillMaxHeight()
                                            .background(Color.White)
                                    )
                                }
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))

                Button(
                    onClick = onTryItOut,
                    shape = RoundedCornerShape(28.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Color(0xFF6B00E8),
                        contentColor = Color.White
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(52.dp)
                ) {
                    Text(
                        text = "Try it out",
                        fontFamily = OutfitFontFamily,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 15.sp
                    )
                }
            }
        }
    }
}

@Composable
private fun LyricsStepGuideCard(
    stepLabel: String,
    caption: String,
    modifier: Modifier = Modifier,
    previewContent: @Composable BoxScope.() -> Unit
) {
    Column(modifier = modifier) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(185.dp)
                .clip(RoundedCornerShape(14.dp))
                .border(1.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(14.dp))
        ) {
            previewContent()

            // Purple chevron banner badge in top-left matching reference
            Box(
                modifier = Modifier
                    .padding(top = 8.dp)
                    .background(
                        color = Color(0xFF7C1FFF),
                        shape = RoundedCornerShape(topEnd = 10.dp, bottomEnd = 10.dp)
                    )
                    .padding(horizontal = 10.dp, vertical = 4.dp)
            ) {
                Text(
                    text = stepLabel,
                    color = Color.White,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.ExtraBold,
                    fontFamily = OutfitFontFamily
                )
            }
        }
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = caption,
            color = Color.White.copy(alpha = 0.9f),
            fontSize = 13.sp,
            fontFamily = OutfitFontFamily,
            lineHeight = 17.sp,
            maxLines = 2
        )
    }
}
