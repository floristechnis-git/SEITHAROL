package com.seitharol.data.local

import android.content.Context
import com.example.data.model.LyricsLine
import java.io.File
import java.util.Locale

/**
 * Persistent offline storage for synchronized `.lrc` lyrics and per-track timing offsets.
 * Stores serialized LRC files under `filesDir/offline_lyrics/` so once lyrics are fetched or
 * manually imported/edited, synced lyrics remain available in Airplane/Offline mode forever.
 */
object OfflineLyricsStore {

    private const val DIR_NAME = "offline_lyrics"
    private const val OFFSET_PREFS = "seitharol_lyrics_offsets"

    private fun safeFileName(trackId: String): String {
        val clean = trackId.trim().ifBlank { "unknown" }
        return clean.replace(Regex("[^a-zA-Z0-9._-]"), "_").take(96) + ".lrc"
    }

    private fun lyricsFile(context: Context, trackId: String): File {
        val dir = File(context.applicationContext.filesDir, DIR_NAME).apply {
            if (!exists()) mkdirs()
        }
        return File(dir, safeFileName(trackId))
    }

    fun loadLyrics(context: Context, trackId: String): String? {
        if (trackId.isBlank()) return null
        return runCatching {
            val f = lyricsFile(context, trackId)
            if (f.exists() && f.isFile && f.length() > 0L) {
                f.readText(Charsets.UTF_8).takeIf { it.isNotBlank() }
            } else null
        }.getOrNull()
    }

    fun saveLyrics(context: Context, trackId: String, lrcText: String) {
        if (trackId.isBlank()) return
        runCatching {
            val f = lyricsFile(context, trackId)
            if (lrcText.isBlank()) {
                if (f.exists()) f.delete()
            } else {
                f.writeText(lrcText, Charsets.UTF_8)
            }
        }
    }

    fun saveLines(context: Context, trackId: String, lines: List<LyricsLine>): String {
        val serialized = serializeToLrc(lines)
        if (serialized.isNotBlank()) {
            saveLyrics(context, trackId, serialized)
        }
        return serialized
    }

    fun serializeToLrc(lines: List<LyricsLine>): String {
        val vocalOrGap = lines.filter { !it.isInstrumental && it.text.isNotBlank() }
        if (vocalOrGap.isEmpty()) return ""
        return buildString {
            for (line in lines) {
                if (line.isInstrumental && line.text.isBlank()) continue
                val ts = line.timestampMs.coerceAtLeast(0L)
                val totalSec = ts / 1000L
                val min = totalSec / 60L
                val sec = totalSec % 60L
                val centi = (ts % 1000L) / 10L
                append(String.format(Locale.US, "[%02d:%02d.%02d]%s", min, sec, centi, line.text))
                if (!line.translation.isNullOrBlank()) {
                    append('\n')
                    append(String.format(Locale.US, "[%02d:%02d.%02d]%s", min, sec, centi, line.translation))
                }
                append('\n')
            }
        }.trim()
    }

    fun getSavedOffsetMs(context: Context, trackId: String): Long {
        if (trackId.isBlank()) return 0L
        return runCatching {
            context.applicationContext
                .getSharedPreferences(OFFSET_PREFS, Context.MODE_PRIVATE)
                .getLong("off_${trackId.trim()}", 0L)
        }.getOrDefault(0L)
    }

    fun saveOffsetMs(context: Context, trackId: String, offsetMs: Long) {
        if (trackId.isBlank()) return
        runCatching {
            context.applicationContext
                .getSharedPreferences(OFFSET_PREFS, Context.MODE_PRIVATE)
                .edit()
                .putLong("off_${trackId.trim()}", offsetMs.coerceIn(-15_000L, 15_000L))
                .apply()
        }
    }
}
