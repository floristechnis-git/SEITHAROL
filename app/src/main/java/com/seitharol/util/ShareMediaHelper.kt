package com.seitharol.util

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import androidx.core.content.FileProvider
import com.example.data.model.Track
import com.example.ui.components.SeitharolDeepLinkHelper
import com.seitharol.player.OuterTuneResolvingDataSource
import java.io.File
import java.util.Locale

/**
 * Shares local, downloaded, cached, or online media via the Android system share sheet.
 * Local/offline files are wrapped with `FileProvider` (`ACTION_SEND` + `FLAG_GRANT_READ_URI_PERMISSION`)
 * and labeled `"Send to (X MB)"`.
 */
object ShareMediaHelper {

    fun hasOfflineShareableFile(context: Context, track: Track): Boolean {
        return resolveOfflineUriAndSize(context, track) != null
    }

    fun shareTrack(context: Context, track: Track) {
        val offlineResolved = resolveOfflineUriAndSize(context, track)
        if (offlineResolved != null) {
            val (uri, mimeType, sizeBytes) = offlineResolved
            val sizeLabel = formatShareSize(sizeBytes)
            val chooserTitle = if (sizeLabel.isNotBlank()) "Send to ($sizeLabel)" else "Send to"
            val sendIntent = Intent(Intent.ACTION_SEND).apply {
                type = mimeType
                putExtra(Intent.EXTRA_STREAM, uri)
                putExtra(Intent.EXTRA_SUBJECT, track.title)
                putExtra(Intent.EXTRA_TITLE, track.title)
                clipData = ClipData.newRawUri(track.title, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            val chooser = Intent.createChooser(sendIntent, chooserTitle).apply {
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            runCatching { context.startActivity(chooser) }
            return
        }

        val shareMsg = SeitharolDeepLinkHelper.buildTrackShareMessage(track)
        val sendIntent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, shareMsg)
        }
        val chooser = Intent.createChooser(sendIntent, "Share ${track.title}").apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { context.startActivity(chooser) }
    }

    private fun resolveOfflineUriAndSize(context: Context, track: Track): Triple<Uri, String, Long>? {
        val candidates = listOfNotNull(
            track.localPath?.takeIf { it.isNotBlank() },
            track.audioUrl.takeIf { it.startsWith("content://") || it.startsWith("file://") || it.startsWith("/") },
            track.id.takeIf { it.startsWith("content://") || it.startsWith("file://") || it.startsWith("/") },
            OuterTuneResolvingDataSource.getCompletedCacheFile(context, track.id, track.isVideoTrack)?.absolutePath
        )
        for (raw in candidates) {
            when {
                raw.startsWith("content://") -> {
                    val uri = Uri.parse(raw)
                    val mime = context.contentResolver.getType(uri)
                        ?: if (track.isVideoTrack) "video/mp4" else "audio/*"
                    val size = queryContentSize(context, uri)
                    return Triple(uri, mime, size)
                }
                else -> {
                    val path = if (raw.startsWith("file://")) Uri.parse(raw).path ?: raw.removePrefix("file://") else raw
                    val f = File(path)
                    if (f.exists() && f.isFile && f.length() > 0L) {
                        val contentUri = runCatching {
                            FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", f)
                        }.getOrNull() ?: continue
                        val ext = f.extension.lowercase(Locale.ROOT)
                        val mime = when {
                            ext in setOf("mp4", "mkv", "webm", "mov", "m4v") || track.isVideoTrack -> "video/mp4"
                            ext == "mp3" -> "audio/mpeg"
                            ext == "flac" -> "audio/flac"
                            ext == "opus" || ext == "ogg" -> "audio/ogg"
                            else -> "audio/*"
                        }
                        return Triple(contentUri, mime, f.length())
                    }
                }
            }
        }
        return null
    }

    private fun queryContentSize(context: Context, uri: Uri): Long {
        return runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getLong(0) else 0L
            } ?: 0L
        }.getOrDefault(0L)
    }

    private fun formatShareSize(bytes: Long): String {
        if (bytes <= 0L) return ""
        val kb = bytes / 1024.0
        val mb = kb / 1024.0
        val gb = mb / 1024.0
        return when {
            gb >= 1.0 -> String.format(Locale.US, "%.2f GB", gb)
            mb >= 1.0 -> String.format(Locale.US, "%.1f MB", mb)
            else -> String.format(Locale.US, "%.0f KB", kb.coerceAtLeast(1.0))
        }
    }
}
