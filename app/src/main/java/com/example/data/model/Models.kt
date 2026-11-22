package com.example.data.model

fun formatDurationMs(ms: Long): String {
    if (ms <= 0L) return "0:00"
    val totalSeconds = (ms / 1000L).coerceAtLeast(0L)
    val hours = totalSeconds / 3600L
    val minutes = (totalSeconds % 3600L) / 60L
    val seconds = totalSeconds % 60L
    return if (hours > 0L) {
        "%d:%02d:%02d".format(hours, minutes, seconds)
    } else {
        "%d:%02d".format(minutes, seconds)
    }
}

fun formatDurationSeconds(secondsInput: Int): String {
    return formatDurationMs(secondsInput.coerceAtLeast(0).toLong() * 1000L)
}

data class Track(
    val id: String, // YouTube videoId or local ID
    val title: String,
    val artist: String,
    val album: String = "",
    val durationMs: Long = 0L,
    val artUrl: String = "",
    val isDownloaded: Boolean = false,
    val localPath: String? = null,
    val isLiked: Boolean = false,
    val lyrics: String = "",
    val genre: String = "Pop",
    val moodX: Float = 0.5f, // Energy: 0.0 (calm) to 1.0 (energetic)
    val moodY: Float = 0.5f, // Valence: 0.0 (sad/melancholic) to 1.0 (happy/positive)
    val loudnessGainDb: Float = 0f,
    val audioUrl: String = "",
    val itag: Int = 251, // Default 251 = Opus 160kbps
    val codec: String = "Opus",
    val viewCount: Long = 0L,
    val isOfficial: Boolean = true,
    /** ISO 639 audio language requested for a movie/episode; blank uses the provider default. */
    val preferredAudioLanguage: String = ""
) {
    val durationFormatted: String
        get() = formatDurationMs(durationMs)

    val isVideoTrack: Boolean
        get() {
            val lowerPath = localPath?.lowercase().orEmpty()
            val lowerAudioUrl = audioUrl.lowercase()
            return genre.equals("YouTube Video", ignoreCase = true) ||
                genre.equals("Raw Movie", ignoreCase = true) ||
                genre.equals("Raw Series", ignoreCase = true) ||
                genre.equals("Local Video", ignoreCase = true) ||
                genre.equals("MP4 Video", ignoreCase = true) ||
                album.equals("YouTube Video", ignoreCase = true) ||
                album.equals("Raw Movie", ignoreCase = true) ||
                album.equals("Raw Series", ignoreCase = true) ||
                album.equals("Local Video", ignoreCase = true) ||
                album.equals("MP4 Video", ignoreCase = true) ||
                codec.equals("MP4", ignoreCase = true) ||
                id.startsWith("vidfile_", ignoreCase = true) ||
                id.startsWith("movie_vidlink_", ignoreCase = true) ||
                lowerPath.endsWith(".mp4") ||
                lowerPath.endsWith(".mkv") ||
                lowerPath.endsWith(".webm") ||
                lowerPath.endsWith(".mov") ||
                lowerPath.endsWith(".m4v") ||
                lowerPath.contains("/video/") ||
                (!lowerAudioUrl.contains("saavncdn.com") && lowerAudioUrl.endsWith(".mp4")) ||
                lowerAudioUrl.contains("/video/")
        }

    /**
     * True if this track originates from local device storage (Audio or Video) rather than an
     * online YouTube / YouTube Music catalog stream.
     */
    val isLocalOnlyTrack: Boolean
        get() {
            val cleanId = id.trim()
            if (cleanId.startsWith("local_", ignoreCase = true) ||
                cleanId.startsWith("file_", ignoreCase = true) ||
                cleanId.startsWith("vidfile_", ignoreCase = true) ||
                cleanId.startsWith("content://", ignoreCase = true) ||
                cleanId.startsWith("file://", ignoreCase = true)
            ) {
                return true
            }
            if (genre.equals("Local Audio", ignoreCase = true) ||
                genre.equals("Local Video", ignoreCase = true) ||
                genre.equals("MP4 Video", ignoreCase = true) ||
                album.equals("Local Audio", ignoreCase = true) ||
                album.equals("Local Video", ignoreCase = true) ||
                album.equals("Device Storage", ignoreCase = true) ||
                album.equals("Local Storage", ignoreCase = true) ||
                artist.equals("Local Audio", ignoreCase = true) ||
                artist.equals("Local Video", ignoreCase = true) ||
                artist.equals("Unknown Artist", ignoreCase = true) ||
                artist.equals("<unknown>", ignoreCase = true)
            ) {
                return true
            }
            val validYtId = cleanId.length == 11 && cleanId.all { it.isLetterOrDigit() || it == '_' || it == '-' }
            if (!validYtId && (!localPath.isNullOrBlank() || audioUrl.startsWith("content://") || audioUrl.startsWith("/"))) {
                return true
            }
            return false
        }

    val isNavigableArtist: Boolean
        get() {
            if (isLocalOnlyTrack) return false
            val trimmed = artist.trim()
            if (trimmed.isBlank()) return false
            val blocked = setOf(
                "unknown artist",
                "<unknown>",
                "unknown",
                "local audio",
                "local video",
                "local artist",
                "device storage",
                "downloaded music",
                "local storage",
                "various artists"
            )
            return trimmed.lowercase() !in blocked
        }
}

data class LyricsLine(
    val timestampMs: Long,
    val text: String,
    val translation: String? = null,
    val isInstrumental: Boolean = false
)

enum class DownloadTier(val label: String, val bitrate: String, val codec: String) {
    DATA_SAVER("Data Saver", "64 kbps", "Opus"),
    STANDARD("Standard", "128 kbps", "AAC"),
    HIGH("High", "160 kbps", "Opus"),
    ORIGINAL("Original", "256 kbps", "AAC"),
    VIDEO_MP4("MP4 Video", "720p / 360p", "MP4")
}

enum class DownloadState {
    IDLE,
    QUEUED,
    DOWNLOADING,
    FINALIZING,
    COMPLETED,
    ERROR
}

data class DownloadItem(
    val trackId: String,
    val title: String,
    val artist: String,
    val artUrl: String,
    val tier: DownloadTier = DownloadTier.STANDARD,
    val progress: Float = 0f,
    val downloadedBytes: Long = 0L,
    val totalBytes: Long = 0L,
    val state: DownloadState = DownloadState.IDLE,
    val localFilePath: String? = null,
    val errorMessage: String? = null
)

data class Playlist(
    val id: String,
    val title: String,
    val description: String,
    val isLocal: Boolean = true,
    val trackCount: Int = 0,
    val coverUrl: String? = null,
    val isLiked: Boolean = false
)

enum class SegmentCategory(val displayName: String, val colorHex: Long) {
    SPONSOR("Sponsor Segment", 0xFFFFB300),
    SELF_PROMO("Self Promotion", 0xFFFF5E62),
    INTERACTION("Interaction Reminder", 0xFF2979FF),
    INTRO("Intro / Off-topic", 0xFF00E676),
    OUTRO("Endcard / Outro", 0xFFAB47BC)
}

data class SponsorSegment(
    val id: Long = 0,
    val videoId: String,
    val category: SegmentCategory,
    val startMs: Long,
    val endMs: Long,
    val autoSkip: Boolean = true
)

enum class TrustZone {
    ZONE_1_DEVICE,
    ZONE_2_OWN_RESOLVER,
    ZONE_3_COMMUNITY_RESOLVER
}

data class ResolverNode(
    val id: String,
    val name: String,
    val url: String,
    val trustZone: TrustZone,
    val pingMs: Int,
    val isOnline: Boolean,
    val isSelected: Boolean = false,
    val successRate: Float = 0.99f
)

data class Artist(
    val id: String,
    val name: String,
    val avatarUrl: String = "",
    val thumbnailUrl: String = avatarUrl,
    val subscriberCount: String = "",
    val bannerUrl: String? = null,
    val bio: String? = null,
    val tracks: List<Track> = emptyList(),
    val albums: List<com.example.domain.Album> = emptyList()
)

data class StreamInfo(
    val videoId: String,
    val streamUrl: String,
    val itag: Int = 251,
    val codec: String = "Opus",
    val bitrate: String = "160 kbps",
    val expiresAtMs: Long = 0L,
    val isLocal: Boolean = false,
    val latencyMs: Long = 0L
)
