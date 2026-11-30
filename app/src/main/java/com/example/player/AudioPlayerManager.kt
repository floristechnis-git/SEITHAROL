package com.example.player

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.audiofx.Equalizer
import android.media.audiofx.LoudnessEnhancer
import android.net.Uri
import android.os.Build
import android.telephony.TelephonyManager
import android.util.Log
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.MergingMediaSource
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import com.example.data.local.CascadeDatabase
import com.example.data.model.LyricsLine
import com.example.data.model.SponsorSegment
import com.example.data.model.Track
import com.example.data.repository.MusicRepository
import com.example.resolver.ResolvedStream
import com.example.resolver.ResolverEngine
import com.seitharol.data.preferences.AppSettingsManager
import com.seitharol.data.resolver.InnerTubeStreamExtractor
import com.seitharol.data.resolver.TrackMetadata
import com.seitharol.player.QueueRecommendationEngine
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.firstOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

enum class RepeatMode {
    OFF,
    ALL,
    ONE
}

data class EqualizerPreset(
    val name: String,
    val bandLevels: List<Float> // 5 bands in dB (-12 to +12)
)

data class PlayerState(
    val currentTrack: Track? = null,
    val isPlaying: Boolean = false,
    val isBuffering: Boolean = false,
    val currentPositionMs: Long = 0L,
    val durationMs: Long = 0L,
    val queue: List<Track> = emptyList(),
    val currentIndex: Int = 0,
    val repeatMode: RepeatMode = RepeatMode.OFF,
    val isShuffle: Boolean = false,
    val activeStream: ResolvedStream? = null,
    val activeLyricIndex: Int = -1,
    val lyricLines: List<LyricsLine> = emptyList(),
    val isLyricsLoading: Boolean = false,
    val lyricOffsetMs: Long = 0L,
    val bassBoostPercent: Float = 25f,
    val loudnessGainDb: Float = 0f,
    val currentPresetName: String = "Flat",
    val sleepTimerMinutesLeft: Int = 0,
    val sleepTimerRemainingMs: Long = 0L,
    val sleepTimerPaused: Boolean = false,
    val isSingleTrackPlayback: Boolean = false,
    val isPartOfPlaylist: Boolean = false,
    val isVideoMode: Boolean = false,
    val isVideoFrameRendered: Boolean = false,
    val videoAspectRatio: Float = 16f / 9f,
    val isMuted: Boolean = false,
    val isPausedWhileLoading: Boolean = false,
    val playbackSpeed: Float = 1.0f,
    val bufferedPositionMs: Long = 0L,
    val bufferedFraction: Float = 0f,
    val isStreamCachedOnDisk: Boolean = false,
    val isEnded: Boolean = false,
    val isCaptionsEnabled: Boolean = false,
    val activeCaptionText: String = "",
    val hasEmbeddedCaptions: Boolean = false,
    val volumeHudTriggerTick: Long = 0L
)

/**
 * Modern AudioPlayerManager powered by AndroidX Media3 ExoPlayer.
 * Uses OuterTuneResolvingDataSource with client-matched User-Agents, continuous full-song buffering,
 * capped stall recovery with JioSaavn CDN failover, non-stalling progress seek, and persistent checkpointing.
 */
class AudioPlayerManager(
    private val context: Context,
    private val resolverEngine: ResolverEngine,
    private val musicRepository: MusicRepository
) {
    private val TAG = "AudioPlayerManager"
    // Lookahead lead time (ms) so lyrics highlight & scroll right on the vocal beat without animation lag
    private val LYRIC_SYNC_LEAD_MS = 120L
    @Volatile
    private var isAppInForeground: Boolean = true
    @Volatile
    private var activeMovieRawStream: com.seitharol.data.resolver.VidLinkRawMovieStreamer.RawMovieStream? = null
    private val movieStreamsByUrl = java.util.concurrent.ConcurrentHashMap<String, com.seitharol.data.resolver.VidLinkRawMovieStreamer.RawMovieStream>()
    private var playbackLoadGeneration = 0L
    private var shortClipRecoveryTrackId: String? = null
    private var shortClipRecoveryCount = 0
    private var lastLyricsFetchDurationSec: Long = 0L

    fun setAppInForeground(inForeground: Boolean) {
        isAppInForeground = inForeground
    }

    private fun isLowMemoryDevice(): Boolean {
        return try {
            com.example.CascadeApplication.isLowRamPhone(context)
        } catch (_: Throwable) {
            false
        }
    }
    private var exoPlayer: ExoPlayer? = null
    private var videoExoPlayer: ExoPlayer? = null
    private var exoMediaSourceFactory: DefaultMediaSourceFactory? = null
    private var videoRetryCount: Int = 0
    private var equalizer: Equalizer? = null
    private var loudnessEnhancer: LoudnessEnhancer? = null
    private var boundAudioSessionId: Int = -1
    private val exceptionHandler = CoroutineExceptionHandler { _, throwable ->
        Log.e(TAG, "Uncaught coroutine exception in AudioPlayerManager: ${throwable.message}", throwable)
    }
    private val coroutineScope = CoroutineScope(Dispatchers.Main + SupervisorJob() + exceptionHandler)

    private val playbackPrefs = context.applicationContext.getSharedPreferences("seitharol_playback_state", Context.MODE_PRIVATE)
    private var lastCheckpointSaveMs: Long = 0L

    private val _state = MutableStateFlow(PlayerState())
    val state: StateFlow<PlayerState> = _state.asStateFlow()

    private val _skipEvent = MutableSharedFlow<String>()
    val skipEvent: SharedFlow<String> = _skipEvent.asSharedFlow()

    private var activeSponsorSegments: List<SponsorSegment> = emptyList()
    private var positionJob: Job? = null
    private var sleepTimerJob: Job? = null
    private var duckRestoreJob: Job? = null
    private var transientResumeJob: Job? = null
    @Volatile
    private var pausedByFocusLoss: Boolean = false
    @Volatile
    private var lastWatchdogPosMs: Long = -1L
    @Volatile
    private var stagnantPlayingTicks: Int = 0
    @Volatile
    private var sleepTimerRemMs: Long = 0L
    @Volatile
    private var sleepTimerPausedFlag: Boolean = false
    private var loadTrackJob: Job? = null
    private var retryJob: Job? = null
    private var bufferingWatchdogJob: Job? = null
    private var seekRecoveryJob: Job? = null
    private var seekBufferingDebounceJob: Job? = null
    @Volatile
    private var pendingSeekPositionMs: Long? = null
    @Volatile
    private var bufferingStartedAtMs: Long = 0L
    @Volatile
    private var lastLoadStartedAtMs: Long = 0L
    private var prefetchedTrackId: String? = null
    private var trackRetryCount = 0
    private var stallRecoveryCount = 0
    private var lastFailedTrackId: String? = null
    private val sessionPlayedIds = java.util.Collections.synchronizedSet(LinkedHashSet<String>())
    private val sessionPlayedSignatures = java.util.Collections.synchronizedSet(LinkedHashSet<String>())

    private fun computeVideoAspectRatio(videoSize: androidx.media3.common.VideoSize): Float? {
        if (videoSize.width <= 0 || videoSize.height <= 0) return null
        val par = if (videoSize.pixelWidthHeightRatio > 0f && !videoSize.pixelWidthHeightRatio.isNaN()) {
            videoSize.pixelWidthHeightRatio
        } else {
            1f
        }
        val rawRatio = (videoSize.width.toFloat() * par) / videoSize.height.toFloat()
        return if (!rawRatio.isNaN() && !rawRatio.isInfinite() && rawRatio in 0.25f..4.0f) {
            rawRatio
        } else {
            null
        }
    }

    private fun extractLocalVideoAspectRatio(localPathOrUri: String?): Float? {
        if (localPathOrUri.isNullOrBlank()) return null
        val retriever = android.media.MediaMetadataRetriever()
        return try {
            when {
                localPathOrUri.startsWith("content://") -> {
                    retriever.setDataSource(context, Uri.parse(localPathOrUri))
                }
                localPathOrUri.startsWith("file://") -> {
                    val path = Uri.parse(localPathOrUri).path ?: localPathOrUri.removePrefix("file://")
                    retriever.setDataSource(path)
                }
                localPathOrUri.startsWith("/") -> {
                    retriever.setDataSource(localPathOrUri)
                }
                else -> return null
            }
            val w = retriever.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toFloatOrNull() ?: return null
            val h = retriever.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toFloatOrNull() ?: return null
            val rot = retriever.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
            if (w <= 0f || h <= 0f) return null
            val ratio = if (rot == 90 || rot == 270) h / w else w / h
            ratio.takeIf { !it.isNaN() && !it.isInfinite() && it in 0.25f..4.0f }
        } catch (_: Throwable) {
            null
        } finally {
            runCatching { retriever.release() }
        }
    }

    private fun recordSessionPlayed(track: Track) {
        if (track.id.isNotBlank()) sessionPlayedIds.add(track.id)
        val cleanTitle = track.title.lowercase().replace(Regex("\\(.*?\\)|\\[.*?]"), "").trim()
        val cleanArtist = track.artist.lowercase().trim()
        if (cleanTitle.isNotBlank()) {
            sessionPlayedSignatures.add("$cleanTitle|$cleanArtist")
        }
    }
    @Volatile
    private var isRetryingOrLoading: Boolean = false
    @Volatile
    private var userRequestedPlay: Boolean = false
    @Volatile
    private var hasUserInitiatedPlaybackThisSession: Boolean = false

    private val appPreferences = com.example.data.AppPreferences(context)
    private val settingsManager = AppSettingsManager.getInstance(context)
    private var lastUserSeekTimestamp: Long = 0L

    private var audioFocusRequest: AudioFocusRequest? = null
    private var wasPlayingBeforeCall: Boolean = false
    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager

    private fun isAlwaysPlayEnabled(): Boolean {
        return runCatching {
            settingsManager.state.value.alwaysPlay || appPreferences.settings.value.alwaysPlay
        }.getOrDefault(false)
    }

    private fun pauseForInterruption(resumeWhenEnded: Boolean) {
        if (exoPlayer?.isPlaying == true || _state.value.isPlaying || _state.value.isBuffering) {
            wasPlayingBeforeCall = resumeWhenEnded
            pausedByFocusLoss = resumeWhenEnded
            userRequestedPlay = false
            runCatching {
                exoPlayer?.playWhenReady = false
                exoPlayer?.pause()
                videoExoPlayer?.playWhenReady = false
                videoExoPlayer?.pause()
            }
            _state.value = _state.value.copy(isPlaying = false, isBuffering = false)
            persistCurrentPlaybackState()
        } else if (!resumeWhenEnded) {
            wasPlayingBeforeCall = false
            pausedByFocusLoss = false
        }
    }

    private fun restoreNormalPlayerVolume() {
        runCatching {
            exoPlayer?.volume = if (_state.value.isMuted) 0f else 1.0f
        }
    }

    private val telephonyReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val state = intent?.getStringExtra(TelephonyManager.EXTRA_STATE)
            if (state == TelephonyManager.EXTRA_STATE_RINGING || state == TelephonyManager.EXTRA_STATE_OFFHOOK) {
                if (!isAlwaysPlayEnabled()) {
                    pauseForInterruption(resumeWhenEnded = true)
                }
            } else if (state == TelephonyManager.EXTRA_STATE_IDLE) {
                if (wasPlayingBeforeCall && !isPhoneCallActive()) {
                    wasPlayingBeforeCall = false
                    pausedByFocusLoss = false
                    userRequestedPlay = true
                    requestAudioFocus()
                    exoPlayer?.playWhenReady = true
                    exoPlayer?.play()
                }
            }
        }
    }

    private val audioFocusChangeListener = AudioManager.OnAudioFocusChangeListener { focusChange ->
        val alwaysPlay = isAlwaysPlayEnabled()
        when (focusChange) {
            AudioManager.AUDIOFOCUS_GAIN -> {
                duckRestoreJob?.cancel()
                transientResumeJob?.cancel()
                restoreNormalPlayerVolume()
                if ((wasPlayingBeforeCall || pausedByFocusLoss) && !isPhoneCallActive()) {
                    wasPlayingBeforeCall = false
                    pausedByFocusLoss = false
                    userRequestedPlay = true
                    exoPlayer?.playWhenReady = true
                    exoPlayer?.play()
                }
            }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                duckRestoreJob?.cancel()
                if (alwaysPlay) {
                    restoreNormalPlayerVolume()
                } else if (isPhoneCallActive()) {
                    pauseForInterruption(resumeWhenEnded = true)
                } else {
                    // Brief transient notification/app-switch grab (e.g. WhatsApp ping or camera chime):
                    // Pause smoothly and auto-recover once transient audio stops if OEM drops AUDIOFOCUS_GAIN.
                    pauseForInterruption(resumeWhenEnded = true)
                    transientResumeJob?.cancel()
                    transientResumeJob = coroutineScope.launch {
                        delay(1100L)
                        var checks = 0
                        while (isActive && pausedByFocusLoss && checks < 5) {
                            val busyWithOtherAudio = runCatching {
                                isPhoneCallActive() || (audioManager?.isMusicActive == true && exoPlayer?.isPlaying != true)
                            }.getOrDefault(false)
                            if (!busyWithOtherAudio) {
                                wasPlayingBeforeCall = false
                                pausedByFocusLoss = false
                                userRequestedPlay = true
                                requestAudioFocus()
                                restoreNormalPlayerVolume()
                                exoPlayer?.playWhenReady = true
                                exoPlayer?.play()
                                break
                            }
                            checks++
                            delay(900L)
                        }
                    }
                }
            }
            AudioManager.AUDIOFOCUS_LOSS -> {
                duckRestoreJob?.cancel()
                val inCall = isPhoneCallActive()
                val otherMediaActuallyPlaying = runCatching {
                    audioManager?.isMusicActive == true && exoPlayer?.isPlaying != true
                }.getOrDefault(false)
                if (!alwaysPlay) {
                    if (inCall || otherMediaActuallyPlaying) {
                        pauseForInterruption(resumeWhenEnded = inCall)
                    } else {
                        // Guard against background OEM/messaging apps briefly grabbing focus without playing audio:
                        // Hold gently and re-check in 450ms before shutting down playback.
                        transientResumeJob?.cancel()
                        transientResumeJob = coroutineScope.launch {
                            delay(450L)
                            val stillActiveOther = runCatching {
                                isPhoneCallActive() || (audioManager?.isMusicActive == true && exoPlayer?.isPlaying != true)
                            }.getOrDefault(false)
                            if (stillActiveOther) {
                                pauseForInterruption(resumeWhenEnded = isPhoneCallActive())
                            } else if (userRequestedPlay && !isPhoneCallActive()) {
                                requestAudioFocus()
                                restoreNormalPlayerVolume()
                                if (exoPlayer?.isPlaying != true && exoPlayer?.playbackState == Player.STATE_READY) {
                                    exoPlayer?.playWhenReady = true
                                    exoPlayer?.play()
                                }
                            }
                        }
                    }
                } else if (!inCall && otherMediaActuallyPlaying) {
                    pauseForInterruption(resumeWhenEnded = false)
                } else {
                    restoreNormalPlayerVolume()
                }
            }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
                if (!alwaysPlay && isPhoneCallActive()) {
                    pauseForInterruption(resumeWhenEnded = true)
                } else if (alwaysPlay) {
                    restoreNormalPlayerVolume()
                } else {
                    exoPlayer?.volume = if (_state.value.isMuted) 0f else 0.35f
                    // Many OEM ROMs fail to fire AUDIOFOCUS_GAIN after WhatsApp notification chimes finish;
                    // automatically restore full volume cleanly after 1.4s so volume never gets stuck ducked.
                    duckRestoreJob?.cancel()
                    duckRestoreJob = coroutineScope.launch {
                        delay(1400L)
                        if (!isPhoneCallActive() && userRequestedPlay) {
                            restoreNormalPlayerVolume()
                        }
                    }
                }
            }
        }
    }

    private fun isPhoneCallActive(): Boolean {
        return runCatching {
            val am = audioManager ?: return false
            val mode = am.mode
            mode == AudioManager.MODE_IN_CALL ||
                mode == AudioManager.MODE_IN_COMMUNICATION ||
                mode == AudioManager.MODE_RINGTONE ||
                (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && mode == AudioManager.MODE_CALL_SCREENING) ||
                (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && mode == AudioManager.MODE_CALL_REDIRECT)
        }.getOrDefault(false)
    }

    private fun requestAudioFocus(): Boolean {
        val am = audioManager ?: return true
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                // Reuse the exact same AudioFocusRequest instance so AudioManager never revokes focus from our own listener
                val request = audioFocusRequest ?: AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                    .setAudioAttributes(
                        android.media.AudioAttributes.Builder()
                            .setUsage(android.media.AudioAttributes.USAGE_MEDIA)
                            .setContentType(android.media.AudioAttributes.CONTENT_TYPE_MUSIC)
                            .build()
                    )
                    .setAcceptsDelayedFocusGain(true)
                    .setOnAudioFocusChangeListener(audioFocusChangeListener)
                    .build()
                    .also { audioFocusRequest = it }
                am.requestAudioFocus(request) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
            } else {
                @Suppress("DEPRECATION")
                am.requestAudioFocus(
                    audioFocusChangeListener,
                    AudioManager.STREAM_MUSIC,
                    AudioManager.AUDIOFOCUS_GAIN
                ) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
            }
        } catch (_: Throwable) {
            true
        }
    }

    private fun abandonAudioFocus() {
        val am = audioManager ?: return
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                audioFocusRequest?.let { am.abandonAudioFocusRequest(it) }
                audioFocusRequest = null
            } else {
                @Suppress("DEPRECATION")
                am.abandonAudioFocus(audioFocusChangeListener)
            }
        } catch (_: Throwable) {}
    }

    private fun registerTelephonyReceiver() {
        try {
            val filter = IntentFilter(TelephonyManager.ACTION_PHONE_STATE_CHANGED)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.registerReceiver(telephonyReceiver, filter, Context.RECEIVER_EXPORTED)
            } else {
                context.registerReceiver(telephonyReceiver, filter)
            }
        } catch (t: Throwable) {
            Log.w(TAG, "Telephony receiver registration skipped: ${t.message}")
        }
    }

    val playerInstance: ExoPlayer?
        get() = exoPlayer

    fun ensurePlayerInitialized() {
        if (exoPlayer == null) {
            initExoPlayer()
            startPositionTracker()
        }
        if (_state.value.currentTrack == null) {
            restorePersistedPlaybackStateSync()
        }
    }

    var isAutoplayEnabled: Boolean = true
    var autoplayFallbackSuggestionsProvider: ((Track) -> List<Track>)? = null
    private var isFetchingAutoplay = false
    private var pendingAutoplayAdvanceTrackId: String? = null
    @Volatile
    private var pendingInitialVideoZeroAlignTrackId: String? = null

    private val _activePreviewTrackId = MutableStateFlow<String?>(null)
    val activePreviewTrackId: StateFlow<String?> = _activePreviewTrackId.asStateFlow()

    private val _isPreviewPlaying = MutableStateFlow(false)
    val isPreviewPlaying: StateFlow<Boolean> = _isPreviewPlaying.asStateFlow()

    val presets = listOf(
        EqualizerPreset("Flat", listOf(0f, 0f, 0f, 0f, 0f)),
        EqualizerPreset("Bass Boost", listOf(8f, 5f, 0f, -1f, -2f)),
        EqualizerPreset("Vocal Clarity", listOf(-2f, 2f, 6f, 4f, 1f)),
        EqualizerPreset("Acoustic Warmth", listOf(4f, 2f, 1f, 3f, 4f)),
        EqualizerPreset("Electronic / EDM", listOf(7f, 3f, -1f, 3f, 6f)),
        EqualizerPreset("Rock Anthem", listOf(5f, 2f, -1f, 4f, 6f))
    )

    init {
        MediaPlaybackService.playerManager = this
        initExoPlayer()
        restorePersistedPlaybackStateSync()
        restoreCheckpointFromDatabaseAsync()
        startPositionTracker()
        observeAudioSettings()
        registerTelephonyReceiver()
    }

    /**
     * Saves the current track, queue, and playback position to SharedPreferences & Room DB
     * so that if the user pauses playback or the OS reclaims the app in the background,
     * reopening the app restores the exact song and position in sync with the notification.
     */
    fun persistCurrentPlaybackState() {
        val s = _state.value
        val current = s.currentTrack ?: run {
            playbackPrefs.edit().remove("saved_session_json").apply()
            return
        }
        val livePos = (exoPlayer?.currentPosition?.takeIf { it > 0L } ?: s.currentPositionMs).coerceAtLeast(0L)
        val queueSnapshot = s.queue.take(20)

        coroutineScope.launch(Dispatchers.IO) {
            runCatching {
                val root = JSONObject().apply {
                    put("currentIndex", s.currentIndex)
                    put("positionMs", livePos)
                    put("durationMs", s.durationMs.coerceAtLeast(current.durationMs))
                    put("repeatMode", s.repeatMode.name)
                    put("isShuffle", s.isShuffle)
                    put("isSingleTrackPlayback", s.isSingleTrackPlayback)
                    put("isPartOfPlaylist", s.isPartOfPlaylist)
                    put("currentTrack", trackToJson(current, includeLyrics = false))
                    val qArr = JSONArray()
                    queueSnapshot.forEach { t -> qArr.put(trackToJson(t, includeLyrics = false)) }
                    put("queue", qArr)
                }
                playbackPrefs.edit().putString("saved_session_json", root.toString()).apply()

                musicRepository.saveCheckpoint(
                    trackId = current.id,
                    index = s.currentIndex,
                    posMs = livePos,
                    queueIds = s.queue.map { it.id },
                    shuffle = s.isShuffle,
                    repeat = s.repeatMode.ordinal
                )
            }
        }
    }

    private fun trackToJson(t: Track, includeLyrics: Boolean = false): JSONObject = JSONObject().apply {
        put("id", t.id)
        put("title", t.title)
        put("artist", t.artist)
        put("album", t.album)
        put("durationMs", t.durationMs)
        put("artUrl", t.artUrl)
        put("isDownloaded", t.isDownloaded)
        put("localPath", t.localPath.orEmpty())
        put("isLiked", t.isLiked)
        if (includeLyrics && t.lyrics.isNotBlank()) {
            put("lyrics", t.lyrics)
        }
        put("genre", t.genre)
        put("preferredAudioLanguage", t.preferredAudioLanguage)
    }

    private fun jsonToTrack(o: JSONObject): Track = Track(
        id = o.optString("id"),
        title = o.optString("title"),
        artist = o.optString("artist"),
        album = o.optString("album"),
        durationMs = o.optLong("durationMs", 210_000L),
        artUrl = o.optString("artUrl"),
        isDownloaded = o.optBoolean("isDownloaded", false),
        localPath = o.optString("localPath").takeIf { it.isNotBlank() },
        isLiked = o.optBoolean("isLiked", false),
        lyrics = o.optString("lyrics"),
        genre = o.optString("genre", "Music"),
        audioUrl = o.optString("audioUrl"),
        preferredAudioLanguage = o.optString("preferredAudioLanguage")
    )

    private fun restorePersistedPlaybackStateSync() {
        runCatching {
            if (_state.value.currentTrack != null) return
            val raw = playbackPrefs.getString("saved_session_json", null) ?: return
            val root = JSONObject(raw)
            val currentObj = root.optJSONObject("currentTrack") ?: return
            val restoredTrack = jsonToTrack(currentObj)
            if (restoredTrack.id.isBlank()) return

            val qArr = root.optJSONArray("queue")
            val restoredQueue = mutableListOf<Track>()
            if (qArr != null) {
                for (i in 0 until qArr.length()) {
                    qArr.optJSONObject(i)?.let { restoredQueue.add(jsonToTrack(it)) }
                }
            }
            if (restoredQueue.isEmpty()) {
                restoredQueue.add(restoredTrack)
            }

            val savedIdx = root.optInt("currentIndex", 0).coerceIn(0, restoredQueue.lastIndex)
            val savedPos = root.optLong("positionMs", 0L).coerceAtLeast(0L)
            val savedDur = root.optLong("durationMs", restoredTrack.durationMs.takeIf { it > 0L } ?: 210_000L)
            val savedRepeat = runCatching { RepeatMode.valueOf(root.optString("repeatMode", RepeatMode.OFF.name)) }
                .getOrDefault(RepeatMode.OFF)
            val savedShuffle = root.optBoolean("isShuffle", false)
            val savedOffset = com.seitharol.data.local.OfflineLyricsStore.getSavedOffsetMs(context, restoredTrack.id)
            val offlineLrc = restoredTrack.lyrics.ifBlank {
                com.seitharol.data.local.OfflineLyricsStore.loadLyrics(context, restoredTrack.id).orEmpty()
            }
            val localLyrics = parseLrc(offlineLrc)
            val activeIdx = localLyrics.indexOfLast { it.timestampMs <= savedPos + savedOffset + LYRIC_SYNC_LEAD_MS }

            _state.value = _state.value.copy(
                currentTrack = if (offlineLrc.isNotBlank() && restoredTrack.lyrics.isBlank()) restoredTrack.copy(lyrics = offlineLrc) else restoredTrack,
                queue = restoredQueue,
                currentIndex = savedIdx,
                currentPositionMs = savedPos,
                durationMs = savedDur,
                repeatMode = savedRepeat,
                isShuffle = savedShuffle,
                isPlaying = false,
                isBuffering = false,
                isPausedWhileLoading = false,
                lyricOffsetMs = savedOffset,
                lyricLines = if (restoredTrack.isVideoTrack) emptyList() else localLyrics,
                activeLyricIndex = if (restoredTrack.isVideoTrack) -1 else activeIdx,
                isSingleTrackPlayback = root.optBoolean("isSingleTrackPlayback", false),
                isPartOfPlaylist = root.optBoolean("isPartOfPlaylist", true),
                isVideoMode = restoredTrack.isVideoTrack
            )
            if (!restoredTrack.isVideoTrack && localLyrics.isEmpty()) {
                ensureLyricsLoaded(forceRetry = false)
            }
        }
    }

    private fun restoreCheckpointFromDatabaseAsync() {
        coroutineScope.launch(Dispatchers.IO) {
            runCatching {
                // Seed sessionPlayedIds from recent history so Autoplay never repeats recently played songs
                musicRepository.getActiveHistory().firstOrNull()?.take(30)?.forEach { histTrack ->
                    recordSessionPlayed(histTrack)
                }
                _state.value.currentTrack?.let { recordSessionPlayed(it) }
                if (_state.value.currentTrack != null) return@launch
                val checkpoint = musicRepository.getCheckpoint() ?: return@launch
                val trackId = checkpoint.currentTrackId ?: return@launch
                val track = musicRepository.getTrackById(trackId) ?: return@launch
                val queueIds = checkpoint.queueIdsJson.split(",").map { it.trim() }.filter { it.isNotBlank() }
                val queueTracks = queueIds.mapNotNull { id -> musicRepository.getTrackById(id) }.ifEmpty { listOf(track) }
                val validIdx = checkpoint.currentIndex.coerceIn(0, queueTracks.lastIndex)
                val posMs = checkpoint.positionMs.coerceAtLeast(0L)
                val repeat = RepeatMode.entries.getOrElse(checkpoint.repeatMode) { RepeatMode.OFF }

                withContext(Dispatchers.Main) {
                    if (_state.value.currentTrack == null) {
                        _state.value = _state.value.copy(
                            currentTrack = track,
                            queue = queueTracks,
                            currentIndex = validIdx,
                            currentPositionMs = posMs,
                            durationMs = track.durationMs.takeIf { it > 0L } ?: 210_000L,
                            isShuffle = checkpoint.shuffleMode,
                            repeatMode = repeat,
                            isPlaying = false,
                            isBuffering = false
                        )
                        ensureLyricsLoaded(forceRetry = false)
                    }
                }
            }
        }
    }

    private fun observeAudioSettings() {
        coroutineScope.launch {
            settingsManager.state.collect { persisted ->
                if (boundAudioSessionId > 0 && boundAudioSessionId != C.AUDIO_SESSION_ID_UNSET) {
                    if (persisted.eqEnabled && equalizer == null) {
                        initEqualizer(boundAudioSessionId)
                    } else {
                        applyPersistedEqualizerAndEffects(persisted.eqEnabled, persisted.eqBandsDb, persisted.audioNormalization)
                    }
                }
            }
        }
    }

    private fun applyPersistedEqualizerAndEffects(
        eqEnabled: Boolean,
        bandsDb: List<Float>,
        normalizeVolume: Boolean
    ) {
        equalizer?.let { eq ->
            try {
                eq.enabled = eqEnabled
                if (eqEnabled) {
                    val numBands = eq.numberOfBands.toInt()
                    val range = eq.bandLevelRange
                    if (range != null && range.size >= 2) {
                        val minLevel = range[0].toInt()
                        val maxLevel = range[1].toInt()
                        for (i in 0 until numBands) {
                            val db = bandsDb.getOrNull(i) ?: 0f
                            val targetMilliBels = (db * 100f).toInt().coerceIn(minLevel, maxLevel)
                            eq.setBandLevel(i.toShort(), targetMilliBels.toShort())
                        }
                    }
                }
            } catch (t: Throwable) {
                Log.w(TAG, "Failed applying persisted EQ: ${t.message}")
            }
        }

        loudnessEnhancer?.let { enhancer ->
            try {
                val shouldEnable = _state.value.loudnessGainDb != 0f
                enhancer.enabled = shouldEnable
                if (shouldEnable) {
                    val targetGainMb = (_state.value.loudnessGainDb * 100f).toInt()
                    enhancer.setTargetGain(targetGainMb)
                }
            } catch (t: Throwable) {
                Log.w(TAG, "LoudnessEnhancer update failed: ${t.message}")
            }
        }
    }

    private suspend fun resolveStreamForTrack(
        track: Track,
        isVideo: Boolean,
        preferredQuality: com.seitharol.data.resolver.AudioQuality,
        forceRefresh: Boolean,
        preferNonYoutubeFallback: Boolean = false
    ): ResolvedStream {
        if (!com.seitharol.data.resolver.VidLinkRawMovieStreamer.isMovieTrack(track) &&
            !forceRefresh && !preferNonYoutubeFallback
        ) {
            val cachedDiskFile = com.seitharol.player.OuterTuneResolvingDataSource.getCompletedCacheFile(context, track.id, isVideo)
            if (cachedDiskFile != null && cachedDiskFile.exists() && cachedDiskFile.length() > 24_576L) {
                return ResolvedStream(
                    videoId = track.id,
                    streamUrl = Uri.fromFile(cachedDiskFile).toString(),
                    itag = if (isVideo) 18 else 251,
                    codec = if (isVideo) "MP4" else "Opus",
                    bitrate = if (isVideo) "Cached Video" else "Cached Audio",
                    expiresAtMs = Long.MAX_VALUE,
                    isLocal = true,
                    resolvedBy = "Active Disk Cache",
                    latencyMs = 1
                )
            }
        }
        if (com.seitharol.data.resolver.VidLinkRawMovieStreamer.isMovieTrack(track) && !track.isDownloaded && track.localPath.isNullOrBlank()) {
            val movieQualityCap = AppSettingsManager.getInstance(context).state.value.movieStreamQuality.maxHeight
            val movieStream = com.seitharol.data.resolver.VidLinkRawMovieStreamer.resolveRawMovieStream(
                track = track,
                forceRefresh = forceRefresh,
                maxHeight = movieQualityCap
            )
            if (movieStream == null) {
                throw IllegalStateException(
                    if (track.preferredAudioLanguage.isBlank()) {
                        "No direct playable stream found for '${track.title}'."
                    } else {
                        val language = com.seitharol.data.resolver.VidLinkRawMovieStreamer
                            .audioLanguageLabel(track.preferredAudioLanguage)
                        "No playable $language audio source was found for '${track.title}'."
                    }
                )
            }
            movieStreamsByUrl[movieStream.streamUrl] = movieStream
            return ResolvedStream(
                videoId = track.id,
                streamUrl = movieStream.streamUrl,
                itag = 18,
                codec = if (movieStream.isHls) "HLS" else "MP4",
                bitrate = movieStream.qualityLabel,
                expiresAtMs = System.currentTimeMillis() + 6 * 60 * 60 * 1000L,
                isLocal = false,
                resolvedBy = "VidLink Raw Movie",
                latencyMs = 0
            )
        }
        if (isVideo && !track.isDownloaded && track.localPath.isNullOrBlank()) {
            var ytId = InnerTubeStreamExtractor.extractVideoId(track.id)
            if (ytId.isNullOrBlank() && track.title.isNotBlank()) {
                val searched = runCatching {
                    InnerTubeStreamExtractor.searchAllYoutubeVideos("${track.title} ${track.artist}".trim(), limit = 2)
                }.getOrDefault(emptyList())
                ytId = searched.firstOrNull()?.videoId
            }
            val targetVid = ytId ?: track.id.trim()
            if (forceRefresh) {
                InnerTubeStreamExtractor.invalidateVideoStreamCache(targetVid)
            }
            var videoUrl = InnerTubeStreamExtractor.resolveRawVideoStreamById(
                videoId = targetVid,
                forceRefresh = forceRefresh,
                allowHlsFallback = true
            ).getOrNull()

            if (videoUrl.isNullOrBlank() && !forceRefresh) {
                videoUrl = InnerTubeStreamExtractor.resolveRawVideoStreamById(
                    videoId = targetVid,
                    forceRefresh = true,
                    allowHlsFallback = true
                ).getOrNull()
            }

            if (videoUrl.isNullOrBlank() && track.title.isNotBlank()) {
                val searched = runCatching {
                    InnerTubeStreamExtractor.searchAllYoutubeVideos("${track.title} ${track.artist}".trim(), limit = 3)
                }.getOrDefault(emptyList())
                for (cand in searched) {
                    if (cand.videoId.isNotBlank() && cand.videoId != targetVid) {
                        val altUrl = InnerTubeStreamExtractor.resolveRawVideoStreamById(
                            videoId = cand.videoId,
                            forceRefresh = false,
                            allowHlsFallback = true
                        ).getOrNull()
                        if (!altUrl.isNullOrBlank()) {
                            videoUrl = altUrl
                            break
                        }
                    }
                }
            }

            if (!videoUrl.isNullOrBlank()) {
                val isHls = videoUrl.contains(".m3u8", ignoreCase = true)
                return ResolvedStream(
                    videoId = targetVid,
                    streamUrl = videoUrl,
                    itag = 18,
                    codec = if (isHls) "HLS Video" else "MP4",
                    bitrate = "720p / 480p / 360p",
                    expiresAtMs = System.currentTimeMillis() + 6 * 3600 * 1000L,
                    isLocal = false,
                    resolvedBy = "Direct Video Stream",
                    latencyMs = 10
                )
            }
            throw IllegalStateException("Unable to resolve playable video stream for '${track.title}'")
        }
        return resolverEngine.resolveTrack(
            track = if (forceRefresh || preferNonYoutubeFallback) track.copy(audioUrl = "") else track,
            preferredQuality = preferredQuality,
            forceRefresh = forceRefresh,
            preferNonYoutubeFallback = preferNonYoutubeFallback
        )
    }

    private fun rejectShortMovieClip(track: Track, measuredDurationMs: Long) {
        if (!userRequestedPlay) return
        if (shortClipRecoveryTrackId != track.id) {
            shortClipRecoveryTrackId = track.id
            shortClipRecoveryCount = 0
        }
        if (shortClipRecoveryCount >= 6) {
            userRequestedPlay = false
            isRetryingOrLoading = false
            runCatching { exoPlayer?.stop() }
            _state.value = _state.value.copy(isPlaying = false, isBuffering = false)
            coroutineScope.launch {
                _skipEvent.emit("No verified full-length source is available for '${track.title}'.")
            }
            return
        }
        shortClipRecoveryCount++
        Log.w(
            TAG,
            "Rejected short movie clip (${measuredDurationMs}ms, expected ${track.durationMs}ms) " +
                "for '${track.title}' (${activeMovieRawStream?.qualityLabel.orEmpty()})"
        )
        com.seitharol.data.resolver.VidLinkRawMovieStreamer.markStreamFailed(
            trackId = track.id,
            failedUrl = activeMovieRawStream?.streamUrl ?: _state.value.activeStream?.streamUrl
        )
        isRetryingOrLoading = true
        _state.value = _state.value.copy(isPlaying = false, isBuffering = true)
        retryJob?.cancel()
        retryJob = coroutineScope.launch {
            runCatching {
                exoPlayer?.playWhenReady = false
                exoPlayer?.stop()
                exoPlayer?.clearMediaItems()
            }
            val result = runCatching {
                withContext(Dispatchers.IO) {
                    resolveStreamForTrack(
                        track = track.copy(audioUrl = ""),
                        isVideo = true,
                        preferredQuality = com.seitharol.data.resolver.AudioQuality.LOW,
                        forceRefresh = true
                    )
                }
            }
            if (!isActive || !userRequestedPlay || _state.value.currentTrack?.id != track.id) return@launch
            val replacement = result.getOrNull()
            if (replacement != null) {
                _state.value = _state.value.copy(activeStream = replacement, isBuffering = true)
                // A trailer/clips position is meaningless in the full-length replacement.
                setupAndPlaySource(replacement.streamUrl, track, startPositionMs = 0L)
            } else {
                isRetryingOrLoading = false
                userRequestedPlay = false
                runCatching { exoPlayer?.stop() }
                _state.value = _state.value.copy(isPlaying = false, isBuffering = false)
                val language = track.preferredAudioLanguage.takeIf { it.isNotBlank() }?.let {
                    com.seitharol.data.resolver.VidLinkRawMovieStreamer.audioLanguageLabel(it) + " "
                }.orEmpty()
                _skipEvent.emit(
                    result.exceptionOrNull()?.message
                        ?: "No full-length ${language}source is available for '${track.title}'."
                )
                persistCurrentPlaybackState()
            }
        }
    }

    private fun startBufferingWatchdog(expectedTrackId: String) {
        bufferingWatchdogJob?.cancel()
        // Movie/episode provider discovery and large video buffers have no app-level loading deadline.
        // Actual HTTP failures still use the provider failover path in onPlayerError().
        if (com.seitharol.data.resolver.VidLinkRawMovieStreamer.isMovieTrack(_state.value.currentTrack)) return
        val player = exoPlayer
        if (player != null && player.isPlaying) {
            return
        }

        bufferingWatchdogJob = coroutineScope.launch {
            val cur = _state.value.currentTrack
            val isMovie = com.seitharol.data.resolver.VidLinkRawMovieStreamer.isMovieTrack(cur)
            val isVid = isMovie || _state.value.isVideoMode || cur?.isVideoTrack == true
            delay(if (isMovie) 15_000L else if (isVid) 12_000L else 8_000L)
            if (!isActive || !userRequestedPlay) return@launch
            val current = _state.value.currentTrack ?: return@launch
            val p = exoPlayer ?: return@launch
            val alreadyRenderingVideo = isVid && (_state.value.isVideoFrameRendered || p.playbackState == Player.STATE_READY || p.currentPosition > 100L)
            if (current.id == expectedTrackId && (_state.value.isBuffering || isRetryingOrLoading || p.playbackState == Player.STATE_BUFFERING) && !p.isPlaying && !alreadyRenderingVideo) {
                val resumePos = (p.currentPosition.takeIf { it > 0L } ?: _state.value.currentPositionMs).coerceAtLeast(0L)
                val isVideo = current.isVideoTrack || _state.value.isVideoMode

                if (stallRecoveryCount >= 3) {
                    // Capped recovery: never loop infinitely for hours!
                    Log.w(TAG, "Watchdog recovery cap reached for '${current.title}', stopping infinite buffering.")
                    isRetryingOrLoading = false
                    stallRecoveryCount = 0
                    val hasNextTrack = !_state.value.isSingleTrackPlayback && _state.value.currentIndex < _state.value.queue.lastIndex
                    if (hasNextTrack && com.example.util.ErrorFormatter.isOnline(context)) {
                        next()
                    } else {
                        userRequestedPlay = false
                        runCatching { p.stop() }
                        _state.value = _state.value.copy(isBuffering = false, isPlaying = false)
                        persistCurrentPlaybackState()
                    }
                    return@launch
                }

                stallRecoveryCount++
                val useFallback = stallRecoveryCount >= 2 && !isVideo
                Log.w(TAG, "Buffering watchdog attempt $stallRecoveryCount (fallback=$useFallback) for '${current.title}' at ${resumePos}ms")
                resolverEngine.invalidateTrack(current.id)
                InnerTubeStreamExtractor.invalidateVideoStreamCache(current.id)
                if (com.seitharol.data.resolver.VidLinkRawMovieStreamer.isMovieTrack(current)) {
                    com.seitharol.data.resolver.VidLinkRawMovieStreamer.markStreamFailed(
                        trackId = current.id,
                        failedUrl = activeMovieRawStream?.streamUrl ?: _state.value.activeStream?.streamUrl
                    )
                }
                try {
                    val freshStream = withContext(Dispatchers.IO) {
                        withTimeoutOrNull(12_000L) {
                            val localFirst = resolveLocalTrackIfAvailable(current)
                            resolveStreamForTrack(
                                track = localFirst,
                                isVideo = isVideo,
                                preferredQuality = com.seitharol.data.resolver.AudioQuality.LOW,
                                forceRefresh = true,
                                preferNonYoutubeFallback = useFallback
                            )
                        }
                    }
                    if (freshStream != null && isActive && userRequestedPlay && _state.value.currentTrack?.id == expectedTrackId) {
                        _state.value = _state.value.copy(activeStream = freshStream, isBuffering = true)
                        setupAndPlaySource(freshStream.streamUrl, current, startPositionMs = resumePos)
                    } else if (freshStream == null) {
                        isRetryingOrLoading = false
                        _state.value = _state.value.copy(isBuffering = false, isPlaying = false)
                    }
                } catch (e: Exception) {
                    isRetryingOrLoading = false
                    _state.value = _state.value.copy(isBuffering = false, isPlaying = false)
                }
            }
        }
    }

    private fun initExoPlayer() {
        try {
            exoPlayer?.release()

            val resolvingFactory = com.seitharol.player.OuterTuneResolvingDataSource.createFactory {
                getPreferredAudioQuality()
            }
            val dataSourceFactory = DefaultDataSource.Factory(context, resolvingFactory)
            val mediaSourceFactory = DefaultMediaSourceFactory(dataSourceFactory)
                .setLoadErrorHandlingPolicy(DefaultLoadErrorHandlingPolicy(/* minimumLoadableRetryCount = */ 6))
            exoMediaSourceFactory = mediaSourceFactory

            // Standard streaming buffer window (20s-60s ahead, 60s back-buffer) for responsive HTTP Range
            // streaming and instant seeking without forcing an upfront full-song download.
            val lowRam = isLowMemoryDevice()
            val loadControl = DefaultLoadControl.Builder()
                .setBufferDurationsMs(
                    /* minBufferMs = */ if (lowRam) 10_000 else 14_000,
                    /* maxBufferMs = */ if (lowRam) 22_000 else 30_000,
                    /* bufferForPlaybackMs = */ 400,
                    /* bufferForPlaybackAfterRebufferMs = */ 1200
                )
                .setTargetBufferBytes(if (lowRam) 6 * 1024 * 1024 else 10 * 1024 * 1024)
                .setPrioritizeTimeOverSizeThresholds(false)
                .setBackBuffer(/* backBufferDurationMs = */ if (lowRam) 8_000 else 15_000, /* retainBackBufferFromKeyframe = */ true)
                .build()

            val builder = ExoPlayer.Builder(context)
                .setMediaSourceFactory(mediaSourceFactory)
                .setLoadControl(loadControl)
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                        .setUsage(C.USAGE_MEDIA)
                        .setAllowedCapturePolicy(C.ALLOW_CAPTURE_BY_ALL)
                        .build(),
                    /* handleAudioFocus = */ false
                )
                .setHandleAudioBecomingNoisy(true)

            try {
                builder.setWakeMode(C.WAKE_MODE_NETWORK)
            } catch (t: Throwable) {
                // Ignore wake mode error if restricted in environment
            }

            exoPlayer = builder.build().apply {
                addListener(object : Player.Listener {
                    override fun onPlaybackStateChanged(playbackState: Int) {
                        when (playbackState) {
                            Player.STATE_BUFFERING -> {
                                if (bufferingStartedAtMs == 0L) {
                                    bufferingStartedAtMs = System.currentTimeMillis()
                                }
                                if (userRequestedPlay) {
                                    val sinceSeekMs = System.currentTimeMillis() - lastUserSeekTimestamp
                                    if (sinceSeekMs < 650L) {
                                        // Debounce buffering indicator after a user seek so fast in-memory or Range seeks
                                        // never flash or stick on a loading spinner
                                        seekBufferingDebounceJob?.cancel()
                                        seekBufferingDebounceJob = coroutineScope.launch {
                                            delay(420L)
                                            val p = exoPlayer ?: return@launch
                                            if (userRequestedPlay && p.playbackState == Player.STATE_BUFFERING && !p.isPlaying) {
                                                _state.value = _state.value.copy(isBuffering = true)
                                            }
                                        }
                                    } else {
                                        _state.value = _state.value.copy(isBuffering = true)
                                    }
                                    _state.value.currentTrack?.id?.let { startBufferingWatchdog(it) }
                                } else if (_state.value.isPausedWhileLoading || loadTrackJob?.isActive == true) {
                                    seekBufferingDebounceJob?.cancel()
                                    _state.value = _state.value.copy(isBuffering = true, isPlaying = false)
                                } else {
                                    seekBufferingDebounceJob?.cancel()
                                    _state.value = _state.value.copy(isBuffering = false, isPlaying = false)
                                }
                            }
                            Player.STATE_READY -> {
                                val expectedId = _state.value.currentTrack?.id
                                val loadedId = currentMediaItem?.mediaId
                                if (loadTrackJob?.isActive == true || (!expectedId.isNullOrBlank() && loadedId != expectedId)) {
                                    return
                                }
                                val readyTrack = _state.value.currentTrack
                                val measuredDuration = duration
                                if (readyTrack != null &&
                                    com.seitharol.data.resolver.VidLinkRawMovieStreamer.isMovieTrack(readyTrack) &&
                                    measuredDuration > 0L && measuredDuration != C.TIME_UNSET &&
                                    com.seitharol.data.resolver.VidLinkRawMovieStreamer.isLikelyShortClip(
                                        actualDurationMs = measuredDuration,
                                        expectedDurationMs = readyTrack.durationMs
                                    )
                                ) {
                                    rejectShortMovieClip(readyTrack, measuredDuration)
                                    return
                                }
                                shortClipRecoveryTrackId = null
                                shortClipRecoveryCount = 0
                                bufferingStartedAtMs = 0L
                                seekBufferingDebounceJob?.cancel()
                                bufferingWatchdogJob?.cancel()
                                seekRecoveryJob?.cancel()
                                isRetryingOrLoading = false
                                val dur = duration.coerceAtLeast(0L)
                                val safeDur = if (dur > 0L && dur != C.TIME_UNSET) dur else _state.value.durationMs
                                if (userRequestedPlay && !playWhenReady) {
                                    playWhenReady = true
                                    play()
                                } else if (!userRequestedPlay && playWhenReady) {
                                    playWhenReady = false
                                    pause()
                                }
                                val activelyPlaying = userRequestedPlay && playWhenReady
                                val detectedRatio = computeVideoAspectRatio(videoSize)
                                val pos = currentPosition.coerceAtLeast(0L)
                                val rawBufPos = bufferedPosition.coerceAtLeast(pos)
                                val isLocalOrDiskCached = _state.value.activeStream?.isLocal == true ||
                                    _state.value.currentTrack?.isLocalOnlyTrack == true ||
                                    _state.value.isStreamCachedOnDisk
                                val inlineFrac = _state.value.currentTrack?.let {
                                    com.seitharol.player.OuterTuneResolvingDataSource.getInlineBufferedFraction(it.id, it.isVideoTrack || _state.value.isVideoMode)
                                } ?: 0f
                                val exoFrac = if (safeDur > 0L) (rawBufPos.toFloat() / safeDur.toFloat()).coerceIn(0f, 1f) else 0f
                                val realBufFrac = if (isLocalOrDiskCached) 1f else maxOf(exoFrac, inlineFrac).coerceIn(0f, 1f)
                                val realBufPos = if (isLocalOrDiskCached) safeDur else maxOf(rawBufPos, (realBufFrac * safeDur).toLong())
                                _state.value = _state.value.copy(
                                    isBuffering = false,
                                    isPlaying = activelyPlaying,
                                    isPausedWhileLoading = false,
                                    isEnded = false,
                                    durationMs = safeDur,
                                    bufferedPositionMs = realBufPos,
                                    bufferedFraction = realBufFrac,
                                    videoAspectRatio = detectedRatio ?: _state.value.videoAspectRatio
                                )
                                trackRetryCount = 0
                                stallRecoveryCount = 0
                                lastFailedTrackId = null
                                initEqualizer(audioSessionId)
                                persistCurrentPlaybackState()
                                val exactDurSec = (safeDur / 1000L).takeIf { it > 15L && it != 210L } ?: 0L
                                val needsDurationRefresh = exactDurSec > 0L &&
                                    lastLyricsFetchDurationSec > 0L &&
                                    kotlin.math.abs(exactDurSec - lastLyricsFetchDurationSec) > 8L
                                if (_state.value.lyricLines.isEmpty() || (exactDurSec > 0L && lastLyricsFetchDurationSec == 0L) || needsDurationRefresh) {
                                    ensureLyricsLoaded(forceRetry = needsDurationRefresh || lastLyricsFetchDurationSec == 0L)
                                }
                                if (activelyPlaying) {
                                    startPositionTracker()
                                }
                            }
                            Player.STATE_ENDED -> {
                                seekBufferingDebounceJob?.cancel()
                                bufferingWatchdogJob?.cancel()
                                seekRecoveryJob?.cancel()
                                val curTrack = _state.value.currentTrack
                                val actualPos = currentPosition.coerceAtLeast(_state.value.currentPositionMs)
                                val expectedDur = _state.value.durationMs.coerceAtLeast(curTrack?.durationMs ?: 0L)
                                val isVideo = curTrack?.isVideoTrack == true || _state.value.isVideoMode
                                if (userRequestedPlay &&
                                    curTrack != null &&
                                    !curTrack.isLocalOnlyTrack &&
                                    expectedDur > 95_000L &&
                                    actualPos in 15_000L..(expectedDur - 25_000L) &&
                                    stallRecoveryCount < 3
                                ) {
                                    stallRecoveryCount++
                                    val useFallback = stallRecoveryCount >= 2 && !isVideo
                                    Log.w(TAG, "Premature STATE_ENDED at ${actualPos}ms / ${expectedDur}ms for '${curTrack.title}'; seamlessly resuming (attempt $stallRecoveryCount)")
                                    resolverEngine.invalidateTrack(curTrack.id)
                                    loadAndPlayCurrent(
                                        resumePositionMs = actualPos,
                                        forceRefresh = true,
                                        preferNonYoutubeFallback = useFallback
                                    )
                                } else {
                                    isRetryingOrLoading = false
                                    onTrackCompleted()
                                }
                            }
                            Player.STATE_IDLE -> {
                                val loadingActive = userRequestedPlay && (isRetryingOrLoading || loadTrackJob?.isActive == true || retryJob?.isActive == true)
                                if (!loadingActive) {
                                    seekBufferingDebounceJob?.cancel()
                                    bufferingWatchdogJob?.cancel()
                                    _state.value = _state.value.copy(isBuffering = false, isPlaying = false)
                                }
                            }
                        }
                    }

                    override fun onRenderedFirstFrame() {
                        val isVid = _state.value.isVideoMode || _state.value.currentTrack?.isVideoTrack == true
                        if (!isVid) return
                        val detectedRatio = computeVideoAspectRatio(videoSize)
                        _state.value = _state.value.copy(
                            isVideoFrameRendered = true,
                            videoAspectRatio = detectedRatio ?: _state.value.videoAspectRatio
                        )
                    }

                    override fun onVideoSizeChanged(videoSize: androidx.media3.common.VideoSize) {
                        val isVid = _state.value.isVideoMode || _state.value.currentTrack?.isVideoTrack == true
                        if (!isVid) return
                        val detectedRatio = computeVideoAspectRatio(videoSize)
                        if (detectedRatio != null) {
                            _state.value = _state.value.copy(videoAspectRatio = detectedRatio)
                        }
                    }

                    override fun onCues(cueGroup: androidx.media3.common.text.CueGroup) {
                        val captionLine = cueGroup.cues
                            .mapNotNull { it.text?.toString()?.trim() }
                            .filter { it.isNotBlank() }
                            .joinToString("\n")
                        if (_state.value.activeCaptionText != captionLine) {
                            _state.value = _state.value.copy(
                                activeCaptionText = if (_state.value.isCaptionsEnabled) captionLine else ""
                            )
                        }
                    }

                    override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                        super.onMediaItemTransition(mediaItem, reason)
                    }

                    override fun onIsPlayingChanged(isPlaying: Boolean) {
                        if (isPlaying) {
                            val expectedId = _state.value.currentTrack?.id
                            val loadedId = currentMediaItem?.mediaId
                            if (loadTrackJob?.isActive == true || (!expectedId.isNullOrBlank() && loadedId != expectedId)) {
                                return
                            }
                            seekBufferingDebounceJob?.cancel()
                            bufferingWatchdogJob?.cancel()
                            seekRecoveryJob?.cancel()
                            isRetryingOrLoading = false
                            stallRecoveryCount = 0
                            if (_state.value.isVideoMode || _state.value.currentTrack?.isVideoTrack == true) {
                                videoExoPlayer?.let { vp ->
                                    val audioPos = exoPlayer?.currentPosition?.coerceAtLeast(0L) ?: 0L
                                    if (vp.playbackState == Player.STATE_READY && kotlin.math.abs(vp.currentPosition - audioPos) > 450L) {
                                        vp.seekTo(audioPos)
                                    }
                                    vp.playWhenReady = true
                                    vp.play()
                                }
                            }
                            val detectedRatio = computeVideoAspectRatio(videoSize)
                                ?: videoExoPlayer?.let { computeVideoAspectRatio(it.videoSize) }
                            val hasVideoSize = detectedRatio != null
                            _state.value = _state.value.copy(
                                isPlaying = true,
                                isBuffering = false,
                                isVideoFrameRendered = _state.value.isVideoFrameRendered || hasVideoSize,
                                videoAspectRatio = detectedRatio ?: _state.value.videoAspectRatio
                            )
                            persistCurrentPlaybackState()
                            startPositionTracker()
                            try {
                                MediaPlaybackService.startService(context)
                            } catch (_: Throwable) {}
                            return
                        }

                        if (!userRequestedPlay) {
                            seekBufferingDebounceJob?.cancel()
                            bufferingWatchdogJob?.cancel()
                            isRetryingOrLoading = false
                            runCatching {
                                videoExoPlayer?.playWhenReady = false
                                videoExoPlayer?.pause()
                            }
                            _state.value = _state.value.copy(isPlaying = false, isBuffering = false)
                            persistCurrentPlaybackState()
                            return
                        }

                        val sinceSeekMs = System.currentTimeMillis() - lastUserSeekTimestamp
                        if (playbackState == Player.STATE_BUFFERING && sinceSeekMs < 650L) {
                            // Keep isPlaying = true during short post-seek rebuffer grace window so UI never flashes paused
                            _state.value = _state.value.copy(isPlaying = true)
                        } else {
                            val stillLoading = loadTrackJob?.isActive == true || retryJob?.isActive == true || playbackState == Player.STATE_BUFFERING
                            _state.value = _state.value.copy(
                                isPlaying = false,
                                isBuffering = stillLoading
                            )
                        }
                        persistCurrentPlaybackState()
                    }

                    override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
                        Log.e(TAG, "ExoPlayer error: ${error.errorCodeName} - ${error.message}", error)
                        if (!userRequestedPlay) {
                            isRetryingOrLoading = false
                            _state.value = _state.value.copy(isPlaying = false, isBuffering = false)
                            return
                        }
                        val resumePositionMs = (exoPlayer?.currentPosition?.takeIf { it > 0L } ?: _state.value.currentPositionMs).coerceAtLeast(0L)
                        isRetryingOrLoading = true
                        _state.value = _state.value.copy(isPlaying = false, isBuffering = true)
                        val current = _state.value.currentTrack
                        val currentId = current?.id ?: run {
                            isRetryingOrLoading = false
                            _state.value = _state.value.copy(isBuffering = false)
                            return
                        }
                        resolverEngine.invalidateTrack(currentId)

                        retryJob?.cancel()
                        retryJob = coroutineScope.launch {
                            val title = current.title.trim().trim('"', '\'').ifBlank { current.artist.ifBlank { "Track" } }
                            // Never auto-skip if user was resuming playback or track had already started playing!
                            val isResumingOrAlreadyPlaying = resumePositionMs > 1000L || hasUserInitiatedPlaybackThisSession
                            val hasNextTrack = !isResumingOrAlreadyPlaying && !_state.value.isSingleTrackPlayback && _state.value.currentIndex < _state.value.queue.lastIndex

                            if (lastFailedTrackId != current.id) {
                                lastFailedTrackId = current.id
                                trackRetryCount = 0
                            }

                            // First check if a local downloaded copy exists on device
                            val localResolved = withContext(Dispatchers.IO) { resolveLocalTrackIfAvailable(current) }
                            if (localResolved.isDownloaded && !localResolved.localPath.isNullOrBlank()) {
                                val localStreamUrl = if (localResolved.localPath.startsWith("content://")) {
                                    localResolved.localPath
                                } else {
                                    Uri.fromFile(File(localResolved.localPath.removePrefix("file://"))).toString()
                                }
                                setupAndPlaySource(localStreamUrl, localResolved, startPositionMs = resumePositionMs)
                                return@launch
                            }

                            if (resolverEngine.isOfflineMode.value || !com.example.util.ErrorFormatter.isOnline(context)) {
                                bufferingWatchdogJob?.cancel()
                                isRetryingOrLoading = false
                                userRequestedPlay = false
                                if (hasUserInitiatedPlaybackThisSession) {
                                    val msg = if (resolverEngine.isOfflineMode.value) {
                                        "Track not available offline. Connect to internet or download first."
                                    } else {
                                        "No internet connection. Please check your network."
                                    }
                                    _skipEvent.emit(msg)
                                }
                                trackRetryCount = 0
                                lastFailedTrackId = null
                                _state.value = _state.value.copy(isPlaying = false, isBuffering = false)
                                persistCurrentPlaybackState()
                                return@launch
                            }

                            val isRawMovie = com.seitharol.data.resolver.VidLinkRawMovieStreamer.isMovieTrack(current)
                            val maxRetryAttempts = if (isRawMovie) 6 else 3
                            if (trackRetryCount >= maxRetryAttempts) {
                                bufferingWatchdogJob?.cancel()
                                isRetryingOrLoading = false
                                Log.w(TAG, "Retry attempts exhausted for '$title'.")
                                if (hasUserInitiatedPlaybackThisSession) {
                                    val friendlyMsg = com.example.util.ErrorFormatter.toUserFriendlyMessage(error, context, title, hasNextTrack)
                                    _skipEvent.emit(friendlyMsg)
                                }
                                trackRetryCount = 0
                                lastFailedTrackId = null
                                if (hasNextTrack) {
                                    next()
                                } else {
                                    userRequestedPlay = false
                                    try {
                                        exoPlayer?.stop()
                                    } catch (_: Throwable) {}
                                    _state.value = _state.value.copy(isPlaying = false, isBuffering = false)
                                    persistCurrentPlaybackState()
                                }
                                return@launch
                            }

                            val isVideo = current.isVideoTrack || _state.value.isVideoMode
                            InnerTubeStreamExtractor.invalidateVideoStreamCache(current.id)
                            if (isRawMovie) {
                                com.seitharol.data.resolver.VidLinkRawMovieStreamer.markStreamFailed(
                                    trackId = current.id,
                                    failedUrl = activeMovieRawStream?.streamUrl ?: _state.value.activeStream?.streamUrl
                                )
                            }
                            trackRetryCount++
                            delay(40L)
                            if (!isActive || !userRequestedPlay || _state.value.currentTrack?.id != current.id) return@launch
                            try {
                                val useNonYtFallback = trackRetryCount >= 2 && !isVideo
                                val freshStream = if (isRawMovie) {
                                    resolveStreamForTrack(
                                        track = current.copy(audioUrl = ""),
                                        isVideo = isVideo,
                                        preferredQuality = getPreferredAudioQuality(),
                                        forceRefresh = true,
                                        preferNonYoutubeFallback = false
                                    )
                                } else {
                                    withTimeoutOrNull(10_000L) {
                                        resolveStreamForTrack(
                                            track = current.copy(audioUrl = ""),
                                            isVideo = isVideo,
                                            preferredQuality = getPreferredAudioQuality(),
                                            forceRefresh = true,
                                            preferNonYoutubeFallback = useNonYtFallback
                                        )
                                    } ?: throw IllegalStateException("Stream resolution timed out")
                                }
                                if (!isActive || !userRequestedPlay || _state.value.currentTrack?.id != current.id) return@launch
                                _state.value = _state.value.copy(activeStream = freshStream, isBuffering = true)
                                setupAndPlaySource(freshStream.streamUrl, current, startPositionMs = resumePositionMs)
                            } catch (e: Exception) {
                                if (!isActive || !userRequestedPlay || _state.value.currentTrack?.id != current.id) return@launch
                                Log.e(TAG, "Retry attempt $trackRetryCount failed: ${e.message}", e)
                                if (trackRetryCount < maxRetryAttempts) {
                                    trackRetryCount++
                                    val secondStream = runCatching {
                                        if (isRawMovie) {
                                            resolveStreamForTrack(
                                                track = current.copy(audioUrl = ""),
                                                isVideo = isVideo,
                                                preferredQuality = com.seitharol.data.resolver.AudioQuality.LOW,
                                                forceRefresh = true,
                                                preferNonYoutubeFallback = false
                                            )
                                        } else {
                                            withTimeoutOrNull(12_000L) {
                                                resolveStreamForTrack(
                                                    track = current.copy(audioUrl = ""),
                                                    isVideo = isVideo,
                                                    preferredQuality = com.seitharol.data.resolver.AudioQuality.LOW,
                                                    forceRefresh = true,
                                                    preferNonYoutubeFallback = !isVideo
                                                )
                                            }
                                        }
                                    }.getOrNull()
                                    if (secondStream != null && isActive && userRequestedPlay && _state.value.currentTrack?.id == current.id) {
                                        _state.value = _state.value.copy(activeStream = secondStream, isBuffering = true)
                                        setupAndPlaySource(secondStream.streamUrl, current, startPositionMs = resumePositionMs)
                                        return@launch
                                    }
                                }
                                bufferingWatchdogJob?.cancel()
                                isRetryingOrLoading = false
                                if (hasUserInitiatedPlaybackThisSession) {
                                    val friendlyMsg = com.example.util.ErrorFormatter.toUserFriendlyMessage(e, context, title, hasNextTrack)
                                    _skipEvent.emit(friendlyMsg)
                                }
                                trackRetryCount = 0
                                lastFailedTrackId = null
                                if (hasNextTrack) {
                                    next()
                                } else {
                                    userRequestedPlay = false
                                    try {
                                        exoPlayer?.stop()
                                    } catch (_: Throwable) {}
                                    _state.value = _state.value.copy(isPlaying = false, isBuffering = false)
                                    persistCurrentPlaybackState()
                                }
                            }
                        }
                    }
                })
                runCatching {
                    trackSelectionParameters = trackSelectionParameters
                        .buildUpon()
                        .setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, false)
                        .clearVideoSizeConstraints()
                        .build()
                }
            }
        } catch (e: Throwable) {
            Log.e(TAG, "Failed to initialize ExoPlayer", e)
        }
    }

    private fun ensureVideoPlayerInitialized(): ExoPlayer? {
        if (videoExoPlayer != null) return videoExoPlayer
        return try {
            val resolvingFactory = com.seitharol.player.OuterTuneResolvingDataSource.createFactory {
                getPreferredAudioQuality()
            }
            val dataSourceFactory = DefaultDataSource.Factory(context, resolvingFactory)
            val mediaSourceFactory = DefaultMediaSourceFactory(dataSourceFactory)
                .setLoadErrorHandlingPolicy(DefaultLoadErrorHandlingPolicy(/* minimumLoadableRetryCount = */ 1))

            val lowRam = isLowMemoryDevice()
            val videoLoadControl = DefaultLoadControl.Builder()
                .setBufferDurationsMs(
                    /* minBufferMs = */ if (lowRam) 8_000 else 14_000,
                    /* maxBufferMs = */ if (lowRam) 20_000 else 40_000,
                    /* bufferForPlaybackMs = */ 350,
                    /* bufferForPlaybackAfterRebufferMs = */ 800
                )
                .setTargetBufferBytes(if (lowRam) 6 * 1024 * 1024 else 14 * 1024 * 1024)
                .setPrioritizeTimeOverSizeThresholds(false)
                .setBackBuffer(if (lowRam) 6_000 else 15_000, true)
                .build()

            videoExoPlayer = ExoPlayer.Builder(context)
                .setMediaSourceFactory(mediaSourceFactory)
                .setLoadControl(videoLoadControl)
                .build()
                .apply {
                    volume = 0f
                    runCatching {
                        trackSelectionParameters = trackSelectionParameters
                            .buildUpon()
                            .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, true)
                            .build()
                    }
                    addListener(object : Player.Listener {
                        override fun onRenderedFirstFrame() {
                            if (!_state.value.isVideoFrameRendered) {
                                _state.value = _state.value.copy(isVideoFrameRendered = true)
                            }
                        }

                        override fun onVideoSizeChanged(videoSize: androidx.media3.common.VideoSize) {
                            // Video dimensions do not confirm that this surface rendered a frame.
                        }

                        override fun onPlaybackStateChanged(playbackState: Int) {
                            if (playbackState == Player.STATE_READY) {
                                videoRetryCount = 0
                                val audioP = exoPlayer
                                if (userRequestedPlay && audioP != null) {
                                    val targetPos = audioP.currentPosition.coerceAtLeast(0L)
                                    if (kotlin.math.abs(currentPosition - targetPos) > 450L) {
                                        seekTo(targetPos)
                                    }
                                    if (audioP.isPlaying || audioP.playWhenReady) {
                                        playWhenReady = true
                                        play()
                                    }
                                }
                            }
                        }

                        override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
                            Log.w(TAG, "videoExoPlayer error: ${error.errorCodeName} - ${error.message}")
                            val current = _state.value.currentTrack ?: return
                            if (!userRequestedPlay || (!_state.value.isVideoMode && !current.isVideoTrack)) return
                            if (videoRetryCount >= 2) return
                            videoRetryCount++
                            coroutineScope.launch {
                                val ytId = InnerTubeStreamExtractor.extractVideoId(current.id) ?: current.id
                                InnerTubeStreamExtractor.invalidateVideoStreamCache(ytId)
                                val altRaw = withContext(Dispatchers.IO) {
                                    InnerTubeStreamExtractor.resolveRawVideoStreamById(
                                        videoId = ytId,
                                        forceRefresh = true,
                                        allowHlsFallback = true
                                    ).getOrNull()
                                }
                                if (!altRaw.isNullOrBlank() && isActive && _state.value.currentTrack?.id == current.id) {
                                    val vidUrl = if (altRaw.startsWith("merged_av::")) {
                                        altRaw.removePrefix("merged_av::").substringBefore("|||")
                                    } else altRaw
                                    val vp = videoExoPlayer ?: return@launch
                                    val syncPos = (exoPlayer?.currentPosition ?: _state.value.currentPositionMs).coerceAtLeast(0L)
                                    val item = current.toMediaItem(Uri.parse(vidUrl))
                                    if (syncPos > 0L) vp.setMediaItem(item, syncPos) else vp.setMediaItem(item)
                                    vp.playWhenReady = userRequestedPlay
                                    vp.prepare()
                                    if (userRequestedPlay) vp.play()
                                }
                            }
                        }
                    })
                    attachedTextureView?.let { tv ->
                        runCatching {
                            setVideoTextureView(tv)
                            attachedTexturePlayer = this
                        }
                    }
                }
            videoExoPlayer
        } catch (t: Throwable) {
            Log.e(TAG, "Failed to initialize videoExoPlayer: ${t.message}", t)
            null
        }
    }

    private fun stopVideoPlayer() {
        runCatching {
            attachedTextureView?.let { tv ->
                runCatching { videoExoPlayer?.clearVideoTextureView(tv) }
            }
            videoExoPlayer?.clearVideoSurface()
            videoExoPlayer?.playWhenReady = false
            videoExoPlayer?.pause()
            videoExoPlayer?.stop()
            videoExoPlayer?.clearMediaItems()
            videoExoPlayer?.release()
        }
        videoExoPlayer = null
        if (attachedTexturePlayer !== exoPlayer) {
            attachedTexturePlayer = null
        }
    }

    private fun setupAndPlaySource(sourceUrl: String, track: Track, startPositionMs: Long = 0L) {
        try {
            if (!userRequestedPlay) {
                isRetryingOrLoading = false
                _state.value = _state.value.copy(isPlaying = false, isBuffering = false)
                return
            }
            ensurePlayerInitialized()
            val player = exoPlayer ?: return
            isRetryingOrLoading = true
            bufferingStartedAtMs = System.currentTimeMillis()
            startBufferingWatchdog(track.id)
            // Keep ExoPlayer native repeatMode at REPEAT_MODE_OFF because ExoPlayer holds a single MediaItem at a time;
            // queue-level RepeatMode (OFF / ALL / ONE) is handled deterministically in onTrackCompleted() when STATE_ENDED fires.
            player.repeatMode = Player.REPEAT_MODE_OFF
            videoExoPlayer?.repeatMode = Player.REPEAT_MODE_OFF
            com.seitharol.player.AudioPlayerManager.stopActivePreviewIfAny()
            _activePreviewTrackId.value = null
            _isPreviewPlaying.value = false

            // Consume any pending user seek that occurred while the stream was still resolving
            val effectiveStartPos = pendingSeekPositionMs?.also { pendingSeekPositionMs = null } ?: startPositionMs
            val isVideoTrackOrMode = track.isVideoTrack || _state.value.isVideoMode
            pendingInitialVideoZeroAlignTrackId = if (isVideoTrackOrMode && effectiveStartPos <= 0L) track.id else null

            _state.value = _state.value.copy(
                currentTrack = track,
                currentPositionMs = effectiveStartPos.coerceAtLeast(0L),
                isBuffering = true,
                isEnded = false
            )

            requestAudioFocus()
            player.volume = if (_state.value.isMuted) 0f else 1.0f

            val isVideo = track.isVideoTrack || _state.value.isVideoMode
            val isMergedAv = isVideo && sourceUrl.startsWith("merged_av::")
            activeVideoUsesSplitPlayer = false
            stopVideoPlayer()

            // Notify DataSource of the active track so it caches chunks inline as ExoPlayer reads them
            // and never opens a competing parallel connection on the same signed googlevideo URL!
            com.seitharol.player.OuterTuneResolvingDataSource.notifyActivePlaybackTrack(track.id)

            fun parseSourceUri(raw: String): Uri = when {
                raw.startsWith("content://") -> Uri.parse(raw)
                raw.startsWith("file://") -> {
                    val rawPath = Uri.parse(raw).path ?: raw.removePrefix("file://")
                    val f = File(rawPath)
                    if (f.exists()) Uri.fromFile(f) else Uri.fromFile(File(raw.removePrefix("file://")))
                }
                raw.startsWith("/") -> Uri.fromFile(File(raw))
                else -> Uri.parse(raw)
            }

            val isMuxedMp4Audio = !isVideo && (
                sourceUrl.contains("itag=18", ignoreCase = true) ||
                    sourceUrl.contains("itag=22", ignoreCase = true) ||
                    (!sourceUrl.contains("gir=yes", ignoreCase = true) && sourceUrl.contains("googlevideo.com", ignoreCase = true))
                )

            if (!isVideo) {
                // Detach any visible TextureView when playing an audio song
                attachedTextureView?.let { tv ->
                    runCatching { player.clearVideoTextureView(tv) }
                }
                attachedTextureView = null
                attachedTexturePlayer = null
                ensureDummyAudioSurface()?.let { ds ->
                    runCatching { player.setVideoSurface(ds) }
                }
            }

            // Enable video track draining for both video mode AND muxed itag=18 audio streams.
            // The same height cap is applied to adaptive HLS so a 240p default cannot silently
            // ramp up to 1080p after playback starts.
            runCatching {
                val shouldDisable = !isVideo && !isMuxedMp4Audio
                val movieQualityCap = AppSettingsManager.getInstance(context)
                    .state.value.movieStreamQuality.maxHeight
                    .takeIf {
                        com.seitharol.data.resolver.VidLinkRawMovieStreamer.isMovieTrack(track) &&
                            it != Int.MAX_VALUE
                    }
                val preferredAudioLanguage = track.preferredAudioLanguage.takeIf {
                    it.isNotBlank() && com.seitharol.data.resolver.VidLinkRawMovieStreamer.isMovieTrack(track)
                }
                val selectionBuilder = player.trackSelectionParameters
                    .buildUpon()
                    .setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, shouldDisable)
                    .setPreferredAudioLanguage(preferredAudioLanguage)
                player.trackSelectionParameters = if (movieQualityCap != null) {
                    selectionBuilder.setMaxVideoSize(Int.MAX_VALUE, movieQualityCap).build()
                } else {
                    selectionBuilder.clearVideoSizeConstraints().build()
                }
            }

            if (isVideo) {
                attachedTextureView?.let { tv ->
                    if (attachedTexturePlayer !== player) {
                        runCatching {
                            player.setVideoTextureView(tv)
                            attachedTexturePlayer = player
                        }
                    }
                }
            }

            if (player.playerError != null) {
                runCatching {
                    player.stop()
                    player.clearMediaItems()
                }
            }

            val factory = exoMediaSourceFactory
            if (isMergedAv && factory != null) {
                val parts = sourceUrl.removePrefix("merged_av::").split("|||")
                val videoRawUrl = parts[0]
                val audioRawUrl = parts.getOrElse(1) { parts[0] }
                val videoMediaItem = track.toMediaItem(parseSourceUri(videoRawUrl))
                val audioMediaItem = track.toMediaItem(parseSourceUri(audioRawUrl))
                val videoSource = factory.createMediaSource(videoMediaItem)
                val audioSource = factory.createMediaSource(audioMediaItem)
                val mergedSource = MergingMediaSource(
                    /* adjustPeriodTimeOffsets = */ true,
                    /* clipDurations = */ true,
                    videoSource,
                    audioSource
                )
                if (effectiveStartPos > 0L) {
                    player.setMediaSource(mergedSource, effectiveStartPos)
                } else {
                    player.setMediaSource(mergedSource)
                }
            } else {
                val singleUrl = if (sourceUrl.startsWith("merged_av::")) {
                    sourceUrl.removePrefix("merged_av::").substringBefore("|||")
                } else {
                    sourceUrl
                }
                val parsedUri = parseSourceUri(singleUrl)
                val movieMeta = movieStreamsByUrl[singleUrl].takeIf {
                    com.seitharol.data.resolver.VidLinkRawMovieStreamer.isMovieTrack(track)
                }
                // Metadata is accepted only for the exact resolved URL, never from a cancelled load.
                activeMovieRawStream = movieMeta
                val baseMediaItem = track.toMediaItem(parsedUri)
                val mediaItem = if (movieMeta != null) {
                    val builder = baseMediaItem.buildUpon()
                    if (movieMeta.isHls || singleUrl.contains(".m3u8", ignoreCase = true)) {
                        builder.setMimeType(androidx.media3.common.MimeTypes.APPLICATION_M3U8)
                    } else {
                        // Leave mimeType null for progressive MP4/MKV/WebM so Media3 DefaultExtractorsFactory auto-sniffs container headers natively
                        builder.setMimeType(null)
                    }
                    builder.build()
                } else {
                    baseMediaItem
                }
                activeVideoCaptions = emptyList()
                _state.value = _state.value.copy(
                    hasEmbeddedCaptions = movieMeta?.captionVttUrl != null || isVideo,
                    activeCaptionText = ""
                )
                if (isVideo) {
                    ensureVideoCaptionsLoaded(track, movieMeta?.captionVttUrl)
                }
                runCatching {
                    val paramsBuilder = player.trackSelectionParameters
                        .buildUpon()
                        .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, !_state.value.isCaptionsEnabled)
                    if (movieMeta != null) {
                        val capHeight = AppSettingsManager.getInstance(context).state.value.movieStreamQuality.maxHeight
                        if (capHeight != Int.MAX_VALUE) {
                            paramsBuilder
                                .setMaxVideoSize(Int.MAX_VALUE, capHeight)
                                .setMaxVideoBitrate(
                                    when {
                                        capHeight <= 240 -> 550_000
                                        capHeight <= 360 -> 950_000
                                        capHeight <= 480 -> 1_600_000
                                        capHeight <= 720 -> 3_200_000
                                        else -> 6_500_000
                                    }
                                )
                                .setForceLowestBitrate(capHeight <= 360)
                        } else {
                            paramsBuilder
                                .clearVideoSizeConstraints()
                                .setMaxVideoBitrate(Int.MAX_VALUE)
                                .setForceLowestBitrate(false)
                        }
                    } else if (isVideo) {
                        paramsBuilder
                            .clearVideoSizeConstraints()
                            .setMaxVideoBitrate(Int.MAX_VALUE)
                            .setForceLowestBitrate(false)
                    }
                    player.trackSelectionParameters = paramsBuilder.build()
                }
                if (movieMeta != null) {
                    val headers = mutableMapOf<String, String>()
                    movieMeta.referer?.let { headers["Referer"] = it }
                    movieMeta.origin?.let { headers["Origin"] = it }
                    val movieHttpFactory = androidx.media3.datasource.DefaultHttpDataSource.Factory()
                        .setUserAgent("Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/137.0.0.0 Safari/537.36")
                        // Bound dead-provider stalls; these are per-connection/read deadlines,
                        // not limits on the movie's total playback duration.
                        .setConnectTimeoutMs(12_000)
                        .setReadTimeoutMs(20_000)
                        .setAllowCrossProtocolRedirects(true)
                        .setDefaultRequestProperties(headers)
                    val upstreamMovieFactory: androidx.media3.datasource.DataSource.Factory =
                        getOrCreateMovieLookaheadCache(context)?.let { diskCache ->
                            androidx.media3.datasource.cache.CacheDataSource.Factory()
                                .setCache(diskCache)
                                .setUpstreamDataSourceFactory(movieHttpFactory)
                                .setCacheWriteDataSinkFactory(
                                    androidx.media3.datasource.cache.CacheDataSink.Factory()
                                        .setCache(diskCache)
                                        .setFragmentSize(512L * 1024L)
                                )
                                .setFlags(androidx.media3.datasource.cache.CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
                        } ?: movieHttpFactory
                    val movieSourceFactory = DefaultMediaSourceFactory(upstreamMovieFactory)
                    val movieSource = if (movieMeta.isHls || singleUrl.contains(".m3u8", ignoreCase = true)) {
                        androidx.media3.exoplayer.hls.HlsMediaSource.Factory(upstreamMovieFactory)
                            .setAllowChunklessPreparation(true)
                            .createMediaSource(mediaItem)
                    } else {
                        movieSourceFactory.createMediaSource(mediaItem)
                    }
                    runCatching {
                        player.setSeekParameters(androidx.media3.exoplayer.SeekParameters.CLOSEST_SYNC)
                    }
                    // Always pass explicit start position (including 0L) so HLS playlists without VOD ENDLIST
                    // start cleanly from 0:00 instead of jumping into a mid-stream window.
                    player.setMediaSource(movieSource, effectiveStartPos.coerceAtLeast(0L))
                } else {
                    runCatching {
                        player.setSeekParameters(
                            if (isVideo) androidx.media3.exoplayer.SeekParameters.CLOSEST_SYNC
                            else androidx.media3.exoplayer.SeekParameters.DEFAULT
                        )
                    }
                    if (effectiveStartPos > 0L) {
                        player.setMediaItem(mediaItem, effectiveStartPos)
                    } else {
                        player.setMediaItem(mediaItem, 0L)
                    }
                }
            }
            player.playWhenReady = userRequestedPlay
            player.prepare()
            if (userRequestedPlay) {
                player.play()
            }

            startPositionTracker()
            try {
                MediaPlaybackService.startService(context)
            } catch (_: Throwable) {
            }
        } catch (e: Throwable) {
            bufferingWatchdogJob?.cancel()
            isRetryingOrLoading = false
            Log.e(TAG, "setupAndPlaySource failed", e)
            _state.value = _state.value.copy(isPlaying = false, isBuffering = false)
        }
    }

    private fun findActiveLyricIndexFast(lines: List<LyricsLine>, targetTimestampMs: Long): Int {
        if (lines.isEmpty()) return -1
        var low = 0
        var high = lines.lastIndex
        var result = -1
        while (low <= high) {
            val mid = (low + high) ushr 1
            if (lines[mid].timestampMs <= targetTimestampMs) {
                result = mid
                low = mid + 1
            } else {
                high = mid - 1
            }
        }
        return result
    }

    private fun startPositionTracker() {
        positionJob?.cancel()
        positionJob = coroutineScope.launch {
            val lowRam = isLowMemoryDevice()
            val minPositionEmitIntervalMs = if (lowRam) 320L else 220L
            var lastPositionStateEmitMs = 0L
            var lastHeavyCheckMs = 0L
            var cachedDiskStatus = false

            while (isActive) {
                val player = exoPlayer ?: break
                val nowMs = System.currentTimeMillis()
                if (nowMs - lastHeavyCheckMs >= 1500L) {
                    lastHeavyCheckMs = nowMs
                    if (!isAlwaysPlayEnabled() && isPhoneCallActive() && (player.isPlaying || _state.value.isPlaying)) {
                        pauseForInterruption(resumeWhenEnded = true)
                        break
                    }
                    val curTrack = _state.value.currentTrack
                    cachedDiskStatus = _state.value.activeStream?.isLocal == true ||
                        curTrack?.isLocalOnlyTrack == true ||
                        curTrack?.isDownloaded == true ||
                        _state.value.isStreamCachedOnDisk ||
                        (curTrack != null && com.seitharol.player.OuterTuneResolvingDataSource.getCompletedCacheFile(context, curTrack.id, curTrack.isVideoTrack || _state.value.isVideoMode) != null)
                }

                val isSeekingOrBuffering = userRequestedPlay && (player.playbackState == Player.STATE_BUFFERING || (nowMs - lastUserSeekTimestamp) < 2500L)
                if (!player.isPlaying && !_state.value.isPlaying && !isSeekingOrBuffering) {
                    break
                }
                val isPastGracePeriod = (nowMs - lastUserSeekTimestamp) > 180L
                val loadedMediaId = player.currentMediaItem?.mediaId
                val matchesActiveTrack = loadTrackJob?.isActive != true &&
                    !loadedMediaId.isNullOrBlank() &&
                    loadedMediaId == _state.value.currentTrack?.id
                if (player.isPlaying && isPastGracePeriod && matchesActiveTrack) {
                    val pos = player.currentPosition.coerceAtLeast(0L)
                    val dur = player.duration
                    val safeDur = if (dur > 0L && dur != C.TIME_UNSET) dur else _state.value.durationMs

                    if (pos > 2000L && stallRecoveryCount != 0) {
                        stallRecoveryCount = 0
                    }

                    checkSponsorSkip(pos)

                    val currentLyrics = _state.value.lyricLines
                    val adjustedPos = pos + _state.value.lyricOffsetMs + LYRIC_SYNC_LEAD_MS
                    val activeIdx = findActiveLyricIndexFast(currentLyrics, adjustedPos)

                    val vp = videoExoPlayer
                    val detectedRatio = computeVideoAspectRatio(player.videoSize)
                        ?: vp?.let { computeVideoAspectRatio(it.videoSize) }
                    val hasVideoSize = detectedRatio != null
                    if (vp != null && (_state.value.isVideoMode || _state.value.currentTrack?.isVideoTrack == true)) {
                        if (vp.playbackState == Player.STATE_READY) {
                            if (!vp.isPlaying && player.isPlaying) {
                                vp.playWhenReady = true
                                vp.play()
                            }
                            if (kotlin.math.abs(vp.currentPosition - pos) > 550L) {
                                vp.seekTo(pos)
                            }
                        }
                    }

                    val lyricChanged = activeIdx != _state.value.activeLyricIndex
                    val videoFrameChanged = !_state.value.isVideoFrameRendered && hasVideoSize
                    val shouldEmitPosition = (nowMs - lastPositionStateEmitMs) >= minPositionEmitIntervalMs

                    if (lyricChanged || videoFrameChanged || shouldEmitPosition) {
                        if (shouldEmitPosition) {
                            lastPositionStateEmitMs = nowMs
                        }
                        val effectiveDur = if (safeDur > 0L) safeDur else _state.value.durationMs
                        val rawBufPos = player.bufferedPosition.coerceAtLeast(pos)
                        val curTrack = _state.value.currentTrack
                        val isLocalOrCached = cachedDiskStatus ||
                            _state.value.activeStream?.isLocal == true ||
                            curTrack?.isLocalOnlyTrack == true ||
                            curTrack?.isDownloaded == true ||
                            _state.value.isStreamCachedOnDisk
                        val inlineFrac = curTrack?.let {
                            com.seitharol.player.OuterTuneResolvingDataSource.getInlineBufferedFraction(it.id, it.isVideoTrack || _state.value.isVideoMode)
                        } ?: 0f
                        val exoFrac = if (effectiveDur > 0L) (rawBufPos.toFloat() / effectiveDur.toFloat()).coerceIn(0f, 1f) else 0f
                        val realBufFrac = if (isLocalOrCached) 1f else maxOf(exoFrac, inlineFrac).coerceIn(0f, 1f)
                        val realBufPos = if (isLocalOrCached) effectiveDur else maxOf(rawBufPos, (realBufFrac * effectiveDur).toLong())

                        val syncedCaptionText = if (_state.value.isCaptionsEnabled && (_state.value.isVideoMode || curTrack?.isVideoTrack == true)) {
                            val fromCues = resolveActiveVideoCaptionText(pos)
                            fromCues.ifBlank { _state.value.activeCaptionText.takeIf { activeVideoCaptions.isEmpty() && _state.value.lyricLines.isEmpty() }.orEmpty() }
                        } else if (!_state.value.isCaptionsEnabled) {
                            ""
                        } else {
                            _state.value.activeCaptionText
                        }
                        _state.value = _state.value.copy(
                            currentPositionMs = if (shouldEmitPosition) pos else _state.value.currentPositionMs,
                            durationMs = effectiveDur,
                            bufferedPositionMs = realBufPos,
                            bufferedFraction = realBufFrac,
                            isStreamCachedOnDisk = isLocalOrCached,
                            activeLyricIndex = activeIdx,
                            activeCaptionText = syncedCaptionText,
                            isVideoFrameRendered = _state.value.isVideoFrameRendered || hasVideoSize,
                            videoAspectRatio = detectedRatio ?: _state.value.videoAspectRatio
                        )
                    }

                    if (nowMs - lastCheckpointSaveMs > 60_000L) {
                        lastCheckpointSaveMs = nowMs
                        persistCurrentPlaybackState()
                    }

                    val remainingMs = safeDur - pos
                    if (safeDur >= 20_000L && remainingMs in 1L..14_000L && _state.value.repeatMode != RepeatMode.ONE) {
                        if (_state.value.currentIndex >= _state.value.queue.lastIndex && isAutoplayEnabled) {
                            prefetchAutoplayRecommendation()
                        }
                        prefetchNextTrack()
                    }
                }
                delay(if (isAppInForeground) 150L else 850L)
            }
        }
    }

    private fun prefetchNextTrack() {
        if (resolverEngine.isOfflineMode.value || _state.value.repeatMode == RepeatMode.ONE) return
        // Resolving another episode here would overwrite the active movie's stream metadata.
        if (_state.value.queue.any { com.seitharol.data.resolver.VidLinkRawMovieStreamer.isMovieTrack(it) }) return
        val q = _state.value.queue
        val nextIndex = _state.value.currentIndex + 1
        if (nextIndex in q.indices) {
            val nextTrack = q[nextIndex]
            if (prefetchedTrackId != nextTrack.id) {
                prefetchedTrackId = nextTrack.id
                coroutineScope.launch(Dispatchers.IO) {
                    try {
                        val resolvedLocal = resolveLocalTrackIfAvailable(nextTrack)
                        val nextStream = resolveStreamForTrack(
                            track = resolvedLocal,
                            isVideo = resolvedLocal.isVideoTrack,
                            preferredQuality = getPreferredAudioQuality(),
                            forceRefresh = false
                        )
                        if (!resolvedLocal.isLocalOnlyTrack && nextStream.streamUrl.startsWith("http")) {
                            com.seitharol.player.OuterTuneResolvingDataSource.warmStreamCacheAsync(
                                context = context,
                                trackId = resolvedLocal.id,
                                streamUrl = nextStream.streamUrl,
                                isVideo = resolvedLocal.isVideoTrack
                            )
                        }
                    } catch (e: Exception) {
                        Log.w(TAG, "Prefetch failed for ${nextTrack.id}: ${e.message}")
                    }
                }
            }
        }
    }

    private fun checkSponsorSkip(currentPos: Long) {
        val segmentToSkip = activeSponsorSegments.firstOrNull { seg ->
            seg.autoSkip && currentPos >= seg.startMs && currentPos < seg.endMs - 300
        }
        if (segmentToSkip != null) {
            exoPlayer?.seekTo(segmentToSkip.endMs)
            coroutineScope.launch {
                _skipEvent.emit("SponsorBlock: Skipped ${segmentToSkip.category.displayName}")
            }
        }
    }

    fun playQueue(tracks: List<Track>, startIndex: Int = 0, isPlaylist: Boolean = true) {
        if (tracks.isEmpty()) return
        hasUserInitiatedPlaybackThisSession = true
        userRequestedPlay = true
        trackRetryCount = 0
        stallRecoveryCount = 0
        lastFailedTrackId = null
        pendingSeekPositionMs = null
        loadTrackJob?.cancel()
        retryJob?.cancel()
        bufferingWatchdogJob?.cancel()
        val validIndex = startIndex.coerceIn(0, tracks.lastIndex)
        val targetTrack = tracks[validIndex]
        com.seitharol.player.AudioPlayerManager.stopActivePreviewIfAny()
        if (exoPlayer?.currentMediaItem?.mediaId != targetTrack.id) {
            positionJob?.cancel()
            runCatching {
                exoPlayer?.playWhenReady = false
                exoPlayer?.pause()
                exoPlayer?.stop()
                exoPlayer?.clearMediaItems()
                stopVideoPlayer()
            }
        }
        _state.value = _state.value.copy(
            queue = tracks,
            currentIndex = validIndex,
            currentTrack = targetTrack,
            currentPositionMs = 0L,
            bufferedPositionMs = 0L,
            bufferedFraction = 0f,
            activeStream = null,
            isPlaying = false,
            isBuffering = true,
            isShuffle = false,
            isSingleTrackPlayback = !isPlaylist,
            isPartOfPlaylist = isPlaylist,
            isVideoMode = targetTrack.isVideoTrack,
            isVideoFrameRendered = false,
            isEnded = false
        )
        loadAndPlayCurrent(resumePositionMs = 0L)
    }

    fun playTrack(track: Track) {
        val current = _state.value.currentTrack
        val p = exoPlayer
        // If tapping the exact song that is already healthy and ready, resume instead of restarting from 0:00.
        // If it was stalled/buffering in background or had an error, force a fresh reload at the current position!
        if (current != null && current.id == track.id &&
            current.preferredAudioLanguage == track.preferredAudioLanguage &&
            p != null && p.currentMediaItem?.mediaId == track.id
        ) {
            if (p.playbackState == Player.STATE_READY && p.playerError == null && !_state.value.isBuffering && !isRetryingOrLoading) {
                if (!_state.value.isPlaying || !p.isPlaying) {
                    togglePlayPause()
                }
                return
            } else if (!_state.value.isPlaying || !p.isPlaying) {
                val resumePos = _state.value.currentPositionMs.coerceAtLeast(0L)
                loadAndPlayCurrent(resumePositionMs = resumePos, forceRefresh = true)
                return
            }
        }

        hasUserInitiatedPlaybackThisSession = true
        userRequestedPlay = true
        trackRetryCount = 0
        stallRecoveryCount = 0
        lastFailedTrackId = null
        pendingSeekPositionMs = null
        loadTrackJob?.cancel()
        retryJob?.cancel()
        bufferingWatchdogJob?.cancel()
        com.seitharol.player.AudioPlayerManager.stopActivePreviewIfAny()
        if (p?.currentMediaItem?.mediaId != track.id) {
            positionJob?.cancel()
            runCatching {
                p?.playWhenReady = false
                p?.pause()
                p?.stop()
                p?.clearMediaItems()
                stopVideoPlayer()
            }
        }
        recordSessionPlayed(track)
        _state.value = _state.value.copy(
            queue = listOf(track),
            currentIndex = 0,
            currentTrack = track,
            currentPositionMs = 0L,
            bufferedPositionMs = 0L,
            bufferedFraction = 0f,
            activeStream = null,
            isPlaying = false,
            isBuffering = true,
            isSingleTrackPlayback = true,
            isPartOfPlaylist = false,
            isVideoMode = track.isVideoTrack,
            isVideoFrameRendered = false,
            isEnded = false
        )
        loadAndPlayCurrent(resumePositionMs = 0L)
    }

    fun playQueueIndex(index: Int) {
        val q = _state.value.queue
        if (index in q.indices) {
            val target = q[index]
            val p = exoPlayer
            // If tapping the currently active queue item, resume if ready, or force reload if stalled in background
            if (index == _state.value.currentIndex && _state.value.currentTrack?.id == target.id &&
                _state.value.currentTrack?.preferredAudioLanguage == target.preferredAudioLanguage &&
                p != null && p.currentMediaItem?.mediaId == target.id
            ) {
                if (p.playbackState == Player.STATE_READY && p.playerError == null && !_state.value.isBuffering && !isRetryingOrLoading) {
                    if (!_state.value.isPlaying || !p.isPlaying) {
                        togglePlayPause()
                    }
                    return
                } else if (!_state.value.isPlaying || !p.isPlaying) {
                    val resumePos = _state.value.currentPositionMs.coerceAtLeast(0L)
                    loadAndPlayCurrent(resumePositionMs = resumePos, forceRefresh = true)
                    return
                }
            }

            hasUserInitiatedPlaybackThisSession = true
            userRequestedPlay = true
            trackRetryCount = 0
            stallRecoveryCount = 0
            lastFailedTrackId = null
            pendingSeekPositionMs = null
            loadTrackJob?.cancel()
            retryJob?.cancel()
            bufferingWatchdogJob?.cancel()
            com.seitharol.player.AudioPlayerManager.stopActivePreviewIfAny()
            if (p?.currentMediaItem?.mediaId != target.id) {
                positionJob?.cancel()
                runCatching {
                    p?.playWhenReady = false
                    p?.pause()
                    p?.stop()
                    p?.clearMediaItems()
                    stopVideoPlayer()
                }
            }
            recordSessionPlayed(target)
            _state.value = _state.value.copy(
                currentIndex = index,
                currentTrack = target,
                currentPositionMs = 0L,
                bufferedPositionMs = 0L,
                bufferedFraction = 0f,
                activeStream = null,
                isPlaying = false,
                isBuffering = true,
                isVideoMode = target.isVideoTrack,
                isVideoFrameRendered = false,
                isEnded = false
            )
            loadAndPlayCurrent(resumePositionMs = 0L)
        }
    }

    fun updateQueuePreservingPlayback(newQueue: List<Track>) {
        if (newQueue.isEmpty()) return
        val current = _state.value.currentTrack
        if (current == null) {
            playQueue(newQueue, 0, isPlaylist = false)
            return
        }
        val currentIdx = newQueue.indexOfFirst { it.id == current.id }
        if (currentIdx >= 0) {
            _state.value = _state.value.copy(
                queue = newQueue,
                currentIndex = currentIdx
            )
        } else {
            val merged = listOf(current) + newQueue.filter { it.id != current.id }
            _state.value = _state.value.copy(
                queue = merged,
                currentIndex = 0
            )
        }
        persistCurrentPlaybackState()
    }

    fun removeFromQueue(index: Int) {
        val q = _state.value.queue.toMutableList()
        if (index in q.indices) {
            val wasCurrent = index == _state.value.currentIndex
            q.removeAt(index)
            val newIndex = when {
                q.isEmpty() -> 0
                index < _state.value.currentIndex -> _state.value.currentIndex - 1
                index == _state.value.currentIndex -> index.coerceAtMost(q.lastIndex)
                else -> _state.value.currentIndex
            }
            _state.value = _state.value.copy(queue = q, currentIndex = newIndex)
            persistCurrentPlaybackState()
            if (wasCurrent && q.isNotEmpty()) {
                loadAndPlayCurrent(resumePositionMs = 0L)
            }
        }
    }

    fun moveTrack(fromIndex: Int, toIndex: Int) {
        val q = _state.value.queue.toMutableList()
        if (fromIndex !in q.indices || toIndex !in q.indices || fromIndex == toIndex) return
        val currentIdx = _state.value.currentIndex
        val movedTrack = q.removeAt(fromIndex)
        q.add(toIndex, movedTrack)
        val newCurrentIndex = when {
            currentIdx == fromIndex -> toIndex
            fromIndex < currentIdx && toIndex >= currentIdx -> currentIdx - 1
            fromIndex > currentIdx && toIndex <= currentIdx -> currentIdx + 1
            else -> currentIdx
        }
        _state.value = _state.value.copy(queue = q, currentIndex = newCurrentIndex)
        persistCurrentPlaybackState()
        try {
            exoPlayer?.let { player ->
                if (fromIndex in 0 until player.mediaItemCount && toIndex in 0 until player.mediaItemCount) {
                    player.moveMediaItem(fromIndex, toIndex)
                }
            }
        } catch (_: Throwable) {}
    }

    fun clearQueue() {
        val current = _state.value.currentTrack
        if (current != null) {
            _state.value = _state.value.copy(queue = listOf(current), currentIndex = 0)
        } else {
            _state.value = _state.value.copy(queue = emptyList(), currentIndex = 0)
        }
        persistCurrentPlaybackState()
    }

    fun stopPlayback() {
        userRequestedPlay = false
        seekBufferingDebounceJob?.cancel()
        bufferingWatchdogJob?.cancel()
        seekRecoveryJob?.cancel()
        sleepTimerJob?.cancel()
        sleepTimerRemMs = 0L
        sleepTimerPausedFlag = false
        isRetryingOrLoading = false
        positionJob?.cancel()
        loadTrackJob?.cancel()
        retryJob?.cancel()
        abandonAudioFocus()
        try {
            exoPlayer?.playWhenReady = false
            exoPlayer?.stop()
            exoPlayer?.clearMediaItems()
            stopVideoPlayer()
        } catch (_: Throwable) {}
        _state.value = _state.value.copy(
            isPlaying = false,
            isBuffering = false,
            isPausedWhileLoading = false,
            currentPositionMs = 0L,
            currentTrack = null,
            queue = emptyList(),
            currentIndex = 0,
            lyricLines = emptyList(),
            activeLyricIndex = -1,
            sleepTimerMinutesLeft = 0,
            sleepTimerRemainingMs = 0L,
            sleepTimerPaused = false
        )
        playbackPrefs.edit().remove("saved_session_json").apply()
        try {
            MediaPlaybackService.stopService(context)
        } catch (_: Throwable) {}
    }

    /**
     * Called when the user swipes/clears the app from Recents.
     * Saves the current checkpoint, stops audio playback cleanly, and clears active playing/buffering state.
     */
    fun onAppClearedFromRecents() {
        MediaPlaybackService.isAppClosing = true
        persistCurrentPlaybackState()
        userRequestedPlay = false
        hasUserInitiatedPlaybackThisSession = false
        isRetryingOrLoading = false
        seekBufferingDebounceJob?.cancel()
        bufferingWatchdogJob?.cancel()
        seekRecoveryJob?.cancel()
        positionJob?.cancel()
        loadTrackJob?.cancel()
        retryJob?.cancel()
        abandonAudioFocus()
        runCatching { com.seitharol.player.AudioPlayerManager.stopActivePreviewIfAny() }
        try {
            exoPlayer?.let { player ->
                player.playWhenReady = false
                player.pause()
                player.stop()
                player.clearMediaItems()
                player.release()
            }
            exoPlayer = null
            stopVideoPlayer()
        } catch (_: Throwable) {}
        _state.value = _state.value.copy(
            isPlaying = false,
            isBuffering = false
        )
        try {
            MediaPlaybackService.stopService(context, fromAppCleared = true)
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? android.app.NotificationManager
            nm?.cancel(MediaPlaybackService.NOTIFICATION_ID)
            nm?.cancelAll()
        } catch (_: Throwable) {}
    }

    /**
     * Plays [track] immediately while keeping the rest of the existing Up Next queue intact
     * (used when selecting a track from the YouTube Music-style "Related" sheet).
     */
    fun playTrackPreservingQueue(track: Track) {
        val currentQueue = _state.value.queue.toMutableList()
        if (currentQueue.size <= 1) {
            playTrack(track)
            return
        }
        val existingIdx = currentQueue.indexOfFirst { it.id == track.id }
        if (existingIdx >= 0) {
            playQueueIndex(existingIdx)
            return
        }
        val insertIdx = _state.value.currentIndex.coerceIn(0, currentQueue.size)
        currentQueue.add(insertIdx, track)
        hasUserInitiatedPlaybackThisSession = true
        userRequestedPlay = true
        trackRetryCount = 0
        stallRecoveryCount = 0
        lastFailedTrackId = null
        pendingSeekPositionMs = null
        loadTrackJob?.cancel()
        retryJob?.cancel()
        bufferingWatchdogJob?.cancel()
        com.seitharol.player.AudioPlayerManager.stopActivePreviewIfAny()
        val p = exoPlayer
        if (p?.currentMediaItem?.mediaId != track.id) {
            positionJob?.cancel()
            runCatching {
                p?.playWhenReady = false
                p?.pause()
                p?.stop()
                p?.clearMediaItems()
                stopVideoPlayer()
            }
        }
        recordSessionPlayed(track)
        _state.value = _state.value.copy(
            queue = currentQueue,
            currentIndex = insertIdx,
            currentTrack = track,
            currentPositionMs = 0L,
            bufferedPositionMs = 0L,
            bufferedFraction = 0f,
            activeStream = null,
            isPlaying = false,
            isBuffering = true,
            isVideoMode = track.isVideoTrack,
            isVideoFrameRendered = false,
            isEnded = false
        )
        loadAndPlayCurrent(resumePositionMs = 0L)
    }

    fun addToQueue(track: Track) {
        val q = _state.value.queue.toMutableList()
        q.add(track)
        _state.value = _state.value.copy(queue = q)
        persistCurrentPlaybackState()
    }

    fun playNext(track: Track) {
        val q = _state.value.queue.toMutableList()
        val insertIndex = (_state.value.currentIndex + 1).coerceAtMost(q.size)
        q.add(insertIndex, track)
        _state.value = _state.value.copy(queue = q)
        persistCurrentPlaybackState()
    }

    private fun clearAppClosingFlag() {
        MediaPlaybackService.isAppClosing = false
    }

    private fun loadAndPlayCurrent(
        resumePositionMs: Long = 0L,
        forceRefresh: Boolean = false,
        preferNonYoutubeFallback: Boolean = false
    ) {
        val current = _state.value.queue.getOrNull(_state.value.currentIndex) ?: _state.value.currentTrack ?: return
        val loadGeneration = ++playbackLoadGeneration
        pendingAutoplayAdvanceTrackId = null
        prefetchedTrackId = null
        activeMovieRawStream = null
        movieStreamsByUrl.clear()
        clearAppClosingFlag()
        userRequestedPlay = true
        lastLoadStartedAtMs = System.currentTimeMillis()
        bufferingStartedAtMs = 0L
        seekBufferingDebounceJob?.cancel()
        loadTrackJob?.cancel()
        retryJob?.cancel()
        bufferingWatchdogJob?.cancel()
        seekRecoveryJob?.cancel()
        isRetryingOrLoading = true

        com.seitharol.player.AudioPlayerManager.stopActivePreviewIfAny()
        val loadedMediaId = exoPlayer?.currentMediaItem?.mediaId
        val isSameTrack = !loadedMediaId.isNullOrBlank() && loadedMediaId == current.id
        if (!isSameTrack) {
            stallRecoveryCount = 0
            positionJob?.cancel()
            try {
                // Always stop and clear the previous track's MediaItem immediately when switching tracks
                // so a previous JioSaavn song never continues playing in the background while resolving!
                exoPlayer?.playWhenReady = false
                exoPlayer?.pause()
                exoPlayer?.stop()
                exoPlayer?.clearMediaItems()
                stopVideoPlayer()
            } catch (_: Throwable) {}
            _state.value = _state.value.copy(
                isPlaying = false,
                isBuffering = true,
                currentPositionMs = resumePositionMs.coerceAtLeast(0L),
                bufferedPositionMs = 0L,
                bufferedFraction = 0f,
                activeStream = null
            )
        } else {
            if (forceRefresh) {
                try {
                    exoPlayer?.stop()
                } catch (_: Throwable) {}
            }
            _state.value = _state.value.copy(isBuffering = true)
        }

        try {
            MediaPlaybackService.startService(context)
        } catch (_: Throwable) {}

        loadTrackJob = coroutineScope.launch {
            try {
                val savedTrackOffset = com.seitharol.data.local.OfflineLyricsStore.getSavedOffsetMs(context, current.id)
                val cachedOfflineLrc = current.lyrics.ifBlank {
                    com.seitharol.data.local.OfflineLyricsStore.loadLyrics(context, current.id).orEmpty()
                }
                val workingTrack = if (cachedOfflineLrc.isNotBlank() && current.lyrics.isBlank()) {
                    current.copy(lyrics = cachedOfflineLrc)
                } else current
                val localLyrics = parseLrc(cachedOfflineLrc)
                val expectedDuration = if (workingTrack.durationMs > 0L) workingTrack.durationMs else 210000L
                val initialPos = resumePositionMs.coerceAtLeast(0L)
                val initialLyricIdx = localLyrics.indexOfLast { it.timestampMs <= initialPos + savedTrackOffset + LYRIC_SYNC_LEAD_MS }
                val isVideoTrack = workingTrack.isVideoTrack

                recordSessionPlayed(workingTrack)
                _state.value = _state.value.copy(
                    currentTrack = workingTrack,
                    isBuffering = true,
                    isPausedWhileLoading = false,
                    durationMs = expectedDuration,
                    currentPositionMs = initialPos,
                    lyricOffsetMs = savedTrackOffset,
                    lyricLines = if (isVideoTrack) emptyList() else localLyrics,
                    isLyricsLoading = !isVideoTrack && localLyrics.isEmpty() && !resolverEngine.isOfflineMode.value,
                    activeLyricIndex = if (isVideoTrack) -1 else initialLyricIdx,
                    isVideoMode = isVideoTrack,
                    isVideoFrameRendered = if (isSameTrack) _state.value.isVideoFrameRendered else false
                )

                if (!isVideoTrack && localLyrics.isEmpty()) {
                    ensureLyricsLoaded(forceRetry = true)
                }

                // Instant Fast-Path for On-Device & Downloaded Songs/Videos with an already known localPath:
                // Starts ExoPlayer immediately without waiting for database/network calls!
                val directLocalPath = current.localPath?.trim().orEmpty()
                val isDirectLocalReady = when {
                    directLocalPath.isBlank() -> false
                    directLocalPath.startsWith("content://") -> true
                    else -> {
                        val rawP = if (directLocalPath.startsWith("file://")) {
                            Uri.parse(directLocalPath).path ?: directLocalPath.removePrefix("file://")
                        } else directLocalPath
                        val f = File(rawP)
                        f.exists() && f.length() > 0L
                    }
                }
                if (isDirectLocalReady && !forceRefresh) {
                    val fastStreamUrl = when {
                        directLocalPath.startsWith("content://") || directLocalPath.startsWith("file://") -> directLocalPath
                        else -> Uri.fromFile(File(directLocalPath)).toString()
                    }
                    val fastStream = ResolvedStream(
                        videoId = current.id.ifBlank { "local_track" },
                        streamUrl = fastStreamUrl,
                        itag = current.itag,
                        codec = current.codec,
                        bitrate = "Local Direct",
                        expiresAtMs = Long.MAX_VALUE,
                        isLocal = true,
                        resolvedBy = "Instant Local Storage",
                        latencyMs = 0
                    )
                    val readyTrack = current.copy(isDownloaded = true, localPath = directLocalPath)
                    _state.value = _state.value.copy(
                        currentTrack = readyTrack,
                        activeStream = fastStream,
                        isStreamCachedOnDisk = true,
                        bufferedFraction = 1f,
                        isBuffering = false
                    )
                    setupAndPlaySource(fastStreamUrl, readyTrack, startPositionMs = initialPos)
                    coroutineScope.launch(Dispatchers.IO) {
                        runCatching {
                            musicRepository.saveCheckpoint(
                                trackId = readyTrack.id,
                                index = _state.value.currentIndex,
                                posMs = initialPos,
                                queueIds = _state.value.queue.map { it.id },
                                shuffle = _state.value.isShuffle,
                                repeat = _state.value.repeatMode.ordinal
                            )
                            if (!readyTrack.isLocalOnlyTrack) {
                                musicRepository.recordPlayHistory(readyTrack)
                            }
                        }
                    }
                    return@launch
                }

                val preferredQuality = getPreferredAudioQuality()
                val (safeTrack, stream, initialLocalAspectRatio) = withContext(Dispatchers.IO) {
                    val resolvedLocalTrack = resolveLocalTrackIfAvailable(current)
                    val localRatio: Float? = null

                    // Launch DB checkpoint & history recording on independent scope so withContext returns immediately!
                    coroutineScope.launch(Dispatchers.IO) {
                        runCatching {
                            musicRepository.saveCheckpoint(
                                trackId = resolvedLocalTrack.id,
                                index = _state.value.currentIndex,
                                posMs = initialPos,
                                queueIds = _state.value.queue.map { it.id },
                                shuffle = _state.value.isShuffle,
                                repeat = _state.value.repeatMode.ordinal
                            )
                            activeSponsorSegments = if (com.seitharol.data.resolver.VidLinkRawMovieStreamer.isMovieTrack(resolvedLocalTrack)) {
                                emptyList()
                            } else {
                                musicRepository.getSponsorSegments(resolvedLocalTrack.id)
                            }
                            musicRepository.recordPlayHistory(resolvedLocalTrack)
                        }
                    }

                    val isRawMovie = com.seitharol.data.resolver.VidLinkRawMovieStreamer.isMovieTrack(resolvedLocalTrack)
                    val firstTry = runCatching {
                        if (isRawMovie) {
                            resolveStreamForTrack(
                                track = resolvedLocalTrack,
                                isVideo = isVideoTrack,
                                preferredQuality = preferredQuality,
                                forceRefresh = forceRefresh,
                                preferNonYoutubeFallback = preferNonYoutubeFallback
                            )
                        } else {
                            withTimeoutOrNull(8_000L) {
                                resolveStreamForTrack(
                                    track = resolvedLocalTrack,
                                    isVideo = isVideoTrack,
                                    preferredQuality = preferredQuality,
                                    forceRefresh = forceRefresh,
                                    preferNonYoutubeFallback = preferNonYoutubeFallback
                                )
                            }
                        }
                    }.getOrNull()

                    val resolvedStream = firstTry ?: run {
                        if (isRawMovie) {
                            resolveStreamForTrack(
                                track = resolvedLocalTrack,
                                isVideo = true,
                                preferredQuality = com.seitharol.data.resolver.AudioQuality.LOW,
                                forceRefresh = true
                            )
                        } else {
                            // Fast failover with rotated InnerTube client first
                            withTimeoutOrNull(10_000L) {
                                if (!isVideoTrack) {
                                    resolverEngine.resolveTrack(
                                        track = resolvedLocalTrack.copy(audioUrl = ""),
                                        preferredQuality = preferredQuality,
                                        forceRefresh = true,
                                        preferNonYoutubeFallback = false
                                    )
                                } else {
                                    resolveStreamForTrack(
                                        track = resolvedLocalTrack,
                                        isVideo = true,
                                        preferredQuality = com.seitharol.data.resolver.AudioQuality.LOW,
                                        forceRefresh = true
                                    )
                                }
                            }
                        } ?: throw IllegalStateException("Unable to resolve playable stream for '${resolvedLocalTrack.title}'")
                    }
                    Triple(resolvedLocalTrack, resolvedStream, localRatio)
                }

                val activeTrack = _state.value.currentTrack
                val keepLoadingPaused = !userRequestedPlay && _state.value.isPausedWhileLoading
                if (!isActive || (!userRequestedPlay && !keepLoadingPaused) || playbackLoadGeneration != loadGeneration ||
                    activeTrack?.id != current.id || activeTrack.preferredAudioLanguage != current.preferredAudioLanguage
                ) {
                    if (!userRequestedPlay) {
                        isRetryingOrLoading = false
                        _state.value = _state.value.copy(isBuffering = false, isPlaying = false, isPausedWhileLoading = false)
                    }
                    return@launch
                }

                val isDiskCached = stream.isLocal || safeTrack.isDownloaded || safeTrack.isLocalOnlyTrack
                _state.value = _state.value.copy(
                    currentTrack = safeTrack,
                    activeStream = stream,
                    isStreamCachedOnDisk = isDiskCached,
                    bufferedFraction = if (isDiskCached) 1f else 0f,
                    videoAspectRatio = initialLocalAspectRatio ?: _state.value.videoAspectRatio,
                    isBuffering = true
                )
                persistCurrentPlaybackState()
                setupAndPlaySource(stream.streamUrl, safeTrack, startPositionMs = initialPos)
            } catch (e: CancellationException) {
                if (!userRequestedPlay) {
                    isRetryingOrLoading = false
                    _state.value = _state.value.copy(isBuffering = false, isPlaying = false)
                }
                throw e
            } catch (e: Exception) {
                val activeTrack = _state.value.currentTrack
                if (!isActive || !userRequestedPlay || playbackLoadGeneration != loadGeneration ||
                    activeTrack?.id != current.id || activeTrack.preferredAudioLanguage != current.preferredAudioLanguage
                ) return@launch
                bufferingWatchdogJob?.cancel()
                isRetryingOrLoading = false
                userRequestedPlay = false
                Log.e(TAG, "Error loading track: ${e.message}", e)
                try {
                    exoPlayer?.stop()
                    exoPlayer?.clearMediaItems()
                } catch (_: Throwable) {}
                _state.value = _state.value.copy(isBuffering = false, isPlaying = false)
                persistCurrentPlaybackState()
                val hasNextTrack = !_state.value.isSingleTrackPlayback && _state.value.currentIndex < _state.value.queue.lastIndex
                if (hasUserInitiatedPlaybackThisSession) {
                    val friendlyMessage = com.example.util.ErrorFormatter.toUserFriendlyMessage(e, context, current.title, hasNextTrack)
                    _skipEvent.emit(friendlyMessage)
                }
                if (hasNextTrack) {
                    next()
                }
            }
        }
    }

    private suspend fun resolveLocalTrackIfAvailable(current: Track): Track {
        // Download and disk-cache identities do not include a movie's audio rendition.
        // An explicit language request must resolve its matching online source instead.
        if (com.seitharol.data.resolver.VidLinkRawMovieStreamer.isMovieTrack(current) &&
            current.preferredAudioLanguage.isNotBlank() && current.localPath.isNullOrBlank()
        ) {
            return current
        }
        val downloadDir = File(context.filesDir, "downloads")
        val safeId = current.id.replace(Regex("[^A-Za-z0-9_]"), "_")
        val cleanYtId = InnerTubeStreamExtractor.extractVideoId(current.id)
        val dlService = runCatching {
            com.seitharol.data.download.DownloadPreferencesAndService.getInstance(context)
        }.getOrNull()
        val canonicalId = dlService?.canonicalTrackId(current.id) ?: (cleanYtId ?: current.id)

        fun isContentUriReadable(uriStr: String?): Boolean {
            if (uriStr.isNullOrBlank() || !uriStr.startsWith("content://")) return false
            return runCatching {
                context.contentResolver.openAssetFileDescriptor(Uri.parse(uriStr), "r")?.use { true } ?: false
            }.getOrDefault(false)
        }

        if (isContentUriReadable(current.localPath)) {
            return current.copy(isDownloaded = true, localPath = current.localPath)
        }

        val dbTrack = runCatching {
            musicRepository.getTrackById(current.id)
                ?: (if (canonicalId != current.id) musicRepository.getTrackById(canonicalId) else null)
                ?: (if (cleanYtId != null && cleanYtId != current.id) musicRepository.getTrackById(cleanYtId) else null)
        }.getOrNull()
        val dbPath = dbTrack?.localPath

        val downloadEntityPath = runCatching {
            val downloadDao = CascadeDatabase.getInstance(context).downloadDao()
            (downloadDao.getDownload(current.id)
                ?: downloadDao.getDownload(canonicalId)
                ?: cleanYtId?.let { downloadDao.getDownload(it) })?.localPath
        }.getOrNull()

        val discoverDownloadPath = runCatching {
            dlService?.completedDownloads?.value?.firstOrNull {
                it.sourceId == current.id ||
                    dlService.canonicalTrackId(it.sourceId) == canonicalId ||
                    (cleanYtId != null && InnerTubeStreamExtractor.extractVideoId(it.sourceId) == cleanYtId) ||
                    (it.title.equals(current.title, ignoreCase = true) &&
                        (current.artist.isBlank() || it.artists.any { a -> current.artist.contains(a, ignoreCase = true) || a.contains(current.artist, ignoreCase = true) }))
            }?.localPath
        }.getOrNull()

        listOfNotNull(dbPath, downloadEntityPath, discoverDownloadPath).forEach { candidateUri ->
            if (isContentUriReadable(candidateUri)) {
                return current.copy(isDownloaded = true, localPath = candidateUri)
            }
        }

        val discoverDir = File(
            android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_MUSIC),
            "Seitharol"
        )
        val moviesDir = File(
            android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_MOVIES),
            "Seitharol"
        )

        val localCandidates = mutableListOf<File>()
        listOfNotNull(current.localPath, dbPath, downloadEntityPath, discoverDownloadPath)
            .filter { !it.startsWith("content://") && it.isNotBlank() }
            .forEach { path ->
                val rawPath = if (path.startsWith("file://")) {
                    Uri.parse(path).path ?: path.removePrefix("file://")
                } else path
                localCandidates.add(File(rawPath))
            }

        val hasAnyDownloadRecord = current.isDownloaded ||
            dbTrack?.isDownloaded == true ||
            !downloadEntityPath.isNullOrBlank() ||
            !discoverDownloadPath.isNullOrBlank()

        if (hasAnyDownloadRecord && downloadDir.exists()) {
            for (idCandidate in listOfNotNull(current.id, canonicalId, cleanYtId, safeId).distinct()) {
                localCandidates.add(File(downloadDir, "${idCandidate}_standard.m4a"))
                localCandidates.add(File(downloadDir, "${idCandidate}_high.m4a"))
                localCandidates.add(File(downloadDir, "${idCandidate}_discover.m4a"))
                localCandidates.add(File(downloadDir, "${idCandidate}_data_saver.m4a"))
                localCandidates.add(File(downloadDir, "${idCandidate}_original.m4a"))
                localCandidates.add(File(downloadDir, "${idCandidate}_video_mp4.mp4"))
                localCandidates.add(File(downloadDir, "${idCandidate}_discover.mp4"))
                localCandidates.add(File(downloadDir, "$idCandidate.mp4"))
                localCandidates.add(File(downloadDir, "$idCandidate.audio"))
                localCandidates.add(File(downloadDir, "${idCandidate}_high.opus"))
                localCandidates.add(File(downloadDir, "${idCandidate}_original.opus"))
                localCandidates.add(File(downloadDir, "${idCandidate}_standard.opus"))
                localCandidates.add(File(downloadDir, "${idCandidate}_data_saver.opus"))
                localCandidates.add(File(downloadDir, "${idCandidate}_discover.flac"))
                localCandidates.add(File(downloadDir, "${idCandidate}_discover.opus"))
            }
        }

        val requireVideoFile = (current.isVideoTrack || _state.value.isVideoMode) &&
            !resolverEngine.isOfflineMode.value &&
            com.example.util.ErrorFormatter.isOnline(context)
        fun isAcceptableLocalFile(f: File): Boolean {
            if (!f.exists() || f.length() <= 10_240L) return false
            if (!requireVideoFile) return true
            val lower = f.name.lowercase()
            return lower.endsWith(".mp4") || lower.endsWith(".mkv") || lower.endsWith(".webm")
        }

        val directHit = localCandidates.firstOrNull { isAcceptableLocalFile(it) }
        if (directHit != null) {
            return current.copy(isDownloaded = true, localPath = directHit.absolutePath)
        }
        // Only perform expensive directory listFiles() scans if the track was marked downloaded
        if (!current.isDownloaded && dbTrack?.isDownloaded != true && downloadEntityPath.isNullOrBlank() && discoverDownloadPath.isNullOrBlank()) {
            return current.copy(isDownloaded = false, localPath = null)
        }

        if (downloadDir.exists() && downloadDir.isDirectory) {
            downloadDir.listFiles()?.forEach { f ->
                if (f.isFile && f.length() > 10_240L && !f.name.endsWith(".tmp")) {
                    if (f.name.startsWith("${current.id}_") ||
                        f.name.startsWith("${canonicalId}_") ||
                        (cleanYtId != null && f.name.startsWith("${cleanYtId}_"))
                    ) {
                        localCandidates.add(f)
                    }
                }
            }
        }

        if (discoverDir.exists() && discoverDir.isDirectory) {
            discoverDir.listFiles()?.forEach { f ->
                if (f.isFile && f.length() > 10_240L && !f.name.endsWith(".tmp")) {
                    if ((cleanYtId != null && f.name.contains(cleanYtId)) ||
                        f.name.contains(canonicalId, ignoreCase = true) ||
                        (current.title.isNotBlank() && f.nameWithoutExtension.contains(current.title, ignoreCase = true))
                    ) {
                        localCandidates.add(f)
                    }
                }
            }
        }

        if (moviesDir.exists() && moviesDir.isDirectory) {
            moviesDir.listFiles()?.forEach { f ->
                if (f.isFile && f.length() > 10_240L && !f.name.endsWith(".tmp")) {
                    if ((cleanYtId != null && f.name.contains(cleanYtId)) ||
                        f.name.contains(canonicalId, ignoreCase = true) ||
                        (current.title.isNotBlank() && f.nameWithoutExtension.contains(current.title, ignoreCase = true))
                    ) {
                        localCandidates.add(f)
                    }
                }
            }
        }

        val foundLocal = localCandidates.firstOrNull { isAcceptableLocalFile(it) }
        return if (foundLocal != null) {
            current.copy(isDownloaded = true, localPath = foundLocal.absolutePath)
        } else {
            current.copy(isDownloaded = false, localPath = null)
        }
    }

    private fun initEqualizer(audioSessionId: Int) {
        if (audioSessionId <= 0 || audioSessionId == C.AUDIO_SESSION_ID_UNSET) return
        boundAudioSessionId = audioSessionId
        val persisted = settingsManager.state.value
        // Only attach hardware Equalizer/LoudnessEnhancer when explicitly enabled by the user
        // to avoid native AudioEffect HAL crashes on devices with restricted DSP sessions.
        if (!persisted.eqEnabled && _state.value.loudnessGainDb == 0f) {
            return
        }
        try {
            if (equalizer == null && persisted.eqEnabled) {
                equalizer = Equalizer(0, audioSessionId).apply {
                    enabled = persisted.eqEnabled
                }
            }
            if (loudnessEnhancer == null && _state.value.loudnessGainDb != 0f) {
                loudnessEnhancer = runCatching { LoudnessEnhancer(audioSessionId) }.getOrNull()
            }
            applyPersistedEqualizerAndEffects(
                eqEnabled = persisted.eqEnabled,
                bandsDb = persisted.eqBandsDb,
                normalizeVolume = persisted.audioNormalization
            )
        } catch (t: Throwable) {
            Log.w(TAG, "Equalizer not supported on this session: ${t.message}")
        }
    }

    fun playPreview(trackId: String, previewUrl: String) {
        val player = exoPlayer ?: return
        if (_activePreviewTrackId.value == trackId && player.isPlaying) return

        _activePreviewTrackId.value = trackId
        player.repeatMode = Player.REPEAT_MODE_ONE
        val mediaItem = MediaItem.Builder()
            .setMediaId("preview_$trackId")
            .setUri(Uri.parse(previewUrl))
            .build()
        player.setMediaItem(mediaItem)
        player.prepare()
        player.playWhenReady = true
        _isPreviewPlaying.value = true
    }

    fun pausePreview() {
        exoPlayer?.let { player ->
            if (_activePreviewTrackId.value != null) {
                player.playWhenReady = false
                player.pause()
                player.repeatMode = Player.REPEAT_MODE_OFF
                _isPreviewPlaying.value = false
            }
        }
    }

    fun stopPreviewAndClear() {
        exoPlayer?.let { player ->
            if (_activePreviewTrackId.value != null) {
                player.stop()
                player.repeatMode = Player.REPEAT_MODE_OFF
                _activePreviewTrackId.value = null
                _isPreviewPlaying.value = false
            }
        }
    }

    fun pause() {
        userRequestedPlay = false
        pausedByFocusLoss = false
        wasPlayingBeforeCall = false
        transientResumeJob?.cancel()
        duckRestoreJob?.cancel()
        seekBufferingDebounceJob?.cancel()
        bufferingWatchdogJob?.cancel()
        isRetryingOrLoading = false
        loadTrackJob?.cancel()
        retryJob?.cancel()
        val player = exoPlayer
        val currentPos = player?.currentPosition?.takeIf { it > 0L } ?: _state.value.currentPositionMs
        try {
            player?.playWhenReady = false
            player?.pause()
            videoExoPlayer?.playWhenReady = false
            videoExoPlayer?.pause()
        } catch (_: Throwable) {}
        _state.value = _state.value.copy(
            isPlaying = false,
            isBuffering = false,
            isPausedWhileLoading = false,
            currentPositionMs = currentPos.coerceAtLeast(0L)
        )
        persistCurrentPlaybackState()
    }

    /**
     * Pauses playback intent while keeping active network loading/buffering running in the background.
     * When loading completes, ExoPlayer remains paused until the user explicitly unpauses.
     */
    fun pauseWhilePreservingLoad() {
        userRequestedPlay = false
        seekBufferingDebounceJob?.cancel()
        bufferingWatchdogJob?.cancel()
        val player = exoPlayer
        val currentPos = player?.currentPosition?.takeIf { it > 0L } ?: _state.value.currentPositionMs
        val isLoadingInProgress = loadTrackJob?.isActive == true ||
            _state.value.isBuffering ||
            player?.playbackState == Player.STATE_BUFFERING
        try {
            player?.playWhenReady = false
            player?.pause()
            videoExoPlayer?.playWhenReady = false
            videoExoPlayer?.pause()
        } catch (_: Throwable) {}
        _state.value = _state.value.copy(
            isPlaying = false,
            isBuffering = isLoadingInProgress,
            isPausedWhileLoading = isLoadingInProgress,
            currentPositionMs = currentPos.coerceAtLeast(0L)
        )
        persistCurrentPlaybackState()
    }

    fun togglePlayPause() {
        hasUserInitiatedPlaybackThisSession = true
        ensurePlayerInitialized()
        val player = exoPlayer ?: return
        val currentlyPlaying = _state.value.isPlaying && player.isPlaying
        val currentlyLoadingWithPlayIntent = userRequestedPlay &&
            !_state.value.isPausedWhileLoading &&
            (_state.value.isBuffering || loadTrackJob?.isActive == true || player.playbackState == Player.STATE_BUFFERING)

        if (currentlyPlaying) {
            pause()
        } else if (currentlyLoadingWithPlayIntent) {
            pauseWhilePreservingLoad()
        } else {
            userRequestedPlay = true
            val current = _state.value.currentTrack
            val totalDur = _state.value.durationMs.coerceAtLeast(current?.durationMs ?: 0L)
            val rawPos = (player.currentPosition.takeIf { it > 0L } ?: _state.value.currentPositionMs).coerceAtLeast(0L)
            val wasEnded = _state.value.isEnded ||
                player.playbackState == Player.STATE_ENDED ||
                (totalDur > 0L && rawPos >= totalDur - 1500L)
            val savedResumePos = if (wasEnded) 0L else rawPos

            _state.value = _state.value.copy(
                isEnded = false,
                isPausedWhileLoading = false,
                currentPositionMs = savedResumePos
            )

            if (current != null) {
                val now = System.currentTimeMillis()
                val sameMediaBuffering = player.currentMediaItem?.mediaId == current.id &&
                    player.playerError == null &&
                    player.playbackState == Player.STATE_BUFFERING
                val activelyResolving = loadTrackJob?.isActive == true &&
                    (_state.value.isPausedWhileLoading || (now - lastLoadStartedAtMs) < 12_000L)
                val activelySeekingOrBuffering = sameMediaBuffering &&
                    (_state.value.isPausedWhileLoading ||
                        (now - lastLoadStartedAtMs) < 12_000L ||
                        (now - lastUserSeekTimestamp) < 12_000L ||
                        (bufferingStartedAtMs > 0L && (now - bufferingStartedAtMs) < 12_000L))

                if (activelyResolving || activelySeekingOrBuffering) {
                    requestAudioFocus()
                    player.playWhenReady = true
                    if (player.playbackState == Player.STATE_READY) {
                        player.play()
                    }
                    _state.value = _state.value.copy(
                        isBuffering = loadTrackJob?.isActive == true || player.playbackState == Player.STATE_BUFFERING,
                        isPlaying = player.playbackState == Player.STATE_READY,
                        isPausedWhileLoading = false,
                        isEnded = false
                    )
                    MediaPlaybackService.startService(context)
                    return
                }

                // If track ended and media item is still loaded without error, seek directly to 0 and play immediately!
                if (wasEnded && player.currentMediaItem != null && player.playerError == null && player.playbackState != Player.STATE_IDLE) {
                    requestAudioFocus()
                    player.seekTo(0L)
                    player.playWhenReady = true
                    player.play()
                    if (_state.value.isVideoMode || current.isVideoTrack) {
                        videoExoPlayer?.let { vp ->
                            vp.seekTo(0L)
                            vp.playWhenReady = true
                            vp.play()
                        }
                    }
                    _state.value = _state.value.copy(
                        isPlaying = true,
                        isBuffering = false,
                        isPausedWhileLoading = false,
                        isEnded = false,
                        currentPositionMs = 0L
                    )
                    startPositionTracker()
                    persistCurrentPlaybackState()
                    MediaPlaybackService.startService(context)

                    seekRecoveryJob?.cancel()
                    seekRecoveryJob = coroutineScope.launch {
                        delay(4_500L)
                        val p = exoPlayer ?: return@launch
                        if (userRequestedPlay && _state.value.currentTrack?.id == current.id && !p.isPlaying &&
                            (p.playerError != null || p.playbackState == Player.STATE_IDLE || p.playbackState == Player.STATE_ENDED)
                        ) {
                            loadAndPlayCurrent(resumePositionMs = 0L, forceRefresh = p.playerError != null)
                        }
                    }
                    return
                }

                // If player was stalled in STATE_BUFFERING (>12s), STATE_IDLE, STATE_ENDED, or had an error
                // (e.g. after background auto-pause or socket drop), reload cleanly at savedResumePos!
                val isPlayerStalledOrNeedsReload = player.playbackState == Player.STATE_IDLE ||
                    player.playbackState == Player.STATE_ENDED ||
                    player.playbackState == Player.STATE_BUFFERING ||
                    player.playerError != null ||
                    player.mediaItemCount == 0 ||
                    player.currentMediaItem == null

                if (isPlayerStalledOrNeedsReload) {
                    val needsFreshStream = player.playbackState == Player.STATE_BUFFERING || player.playerError != null
                    loadAndPlayCurrent(resumePositionMs = savedResumePos, forceRefresh = needsFreshStream)
                } else {
                    requestAudioFocus()
                    if (savedResumePos > 0L && kotlin.math.abs(player.currentPosition - savedResumePos) > 1500L) {
                        player.seekTo(savedResumePos)
                    } else if (savedResumePos == 0L && player.currentPosition > 1000L) {
                        player.seekTo(0L)
                    }
                    player.playWhenReady = true
                    player.play()
                    if (_state.value.isVideoMode || current.isVideoTrack) {
                        videoExoPlayer?.let { vp ->
                            vp.seekTo(player.currentPosition.coerceAtLeast(0L))
                            vp.playWhenReady = true
                            vp.play()
                        }
                    }
                    _state.value = _state.value.copy(isPlaying = true, isBuffering = false, isPausedWhileLoading = false, isEnded = false)
                    startPositionTracker()
                    persistCurrentPlaybackState()
                    MediaPlaybackService.startService(context)

                    // Verify hardware playback actually resumed within 3.5s; if background socket expired, reload seamlessly
                    seekRecoveryJob?.cancel()
                    seekRecoveryJob = coroutineScope.launch {
                        delay(3_500L)
                        val p = exoPlayer ?: return@launch
                        if (userRequestedPlay && _state.value.currentTrack?.id == current.id && !p.isPlaying) {
                            val pos = (p.currentPosition.takeIf { it > 0L } ?: savedResumePos).coerceAtLeast(0L)
                            loadAndPlayCurrent(resumePositionMs = pos, forceRefresh = true)
                        }
                    }
                }
            } else if (_state.value.queue.isNotEmpty()) {
                loadAndPlayCurrent(resumePositionMs = savedResumePos)
            }
        }
    }

    fun seekTo(positionMs: Long) {
        val player = exoPlayer
        val current = _state.value.currentTrack
        val knownDur = (player?.duration?.takeIf { it > 0L && it != C.TIME_UNSET } ?: _state.value.durationMs)
            .coerceAtLeast(current?.durationMs ?: 0L)
        val clamped = if (knownDur > 1500L) {
            positionMs.coerceIn(0L, (knownDur - 600L).coerceAtLeast(0L))
        } else {
            positionMs.coerceAtLeast(0L)
        }

        lastUserSeekTimestamp = System.currentTimeMillis()
        val wasEnded = _state.value.isEnded || player?.playbackState == Player.STATE_ENDED

        // If the user seeks after the track ended, automatically resume playback from the seeked point
        if (wasEnded) {
            hasUserInitiatedPlaybackThisSession = true
            userRequestedPlay = true
        }

        val activeIdx = _state.value.lyricLines.indexOfLast { it.timestampMs <= clamped + _state.value.lyricOffsetMs + LYRIC_SYNC_LEAD_MS }
        _state.value = _state.value.copy(
            currentPositionMs = clamped,
            activeLyricIndex = activeIdx,
            isEnded = false
        )
        persistCurrentPlaybackState()

        // If a track load is currently in flight, record the seek target so setupAndPlaySource starts directly at clamped
        // instead of cancelling and restarting the stream resolution from scratch!
        if (loadTrackJob?.isActive == true) {
            pendingSeekPositionMs = clamped
            return
        }

        if (player == null || player.playbackState == Player.STATE_IDLE || player.currentMediaItem == null || player.playerError != null) {
            if (current != null && (userRequestedPlay || _state.value.isPlaying || wasEnded)) {
                userRequestedPlay = true
                loadAndPlayCurrent(resumePositionMs = clamped, forceRefresh = player?.playerError != null)
            }
            return
        }

        // Clear any stale buffering spinner immediately on seek; if network rebuffering takes >420ms,
        // onPlaybackStateChanged(STATE_BUFFERING) will show it cleanly.
        seekBufferingDebounceJob?.cancel()
        if (_state.value.isBuffering && player.playbackState == Player.STATE_READY) {
            _state.value = _state.value.copy(isBuffering = false)
        }

        player.seekTo(clamped)
        runCatching { videoExoPlayer?.seekTo(clamped) }
        if (userRequestedPlay) {
            requestAudioFocus()
            player.playWhenReady = true
            player.play()
            if (_state.value.isVideoMode || current?.isVideoTrack == true) {
                videoExoPlayer?.let { vp ->
                    vp.seekTo(clamped)
                    vp.playWhenReady = true
                    vp.play()
                }
            }
            startPositionTracker()
        }

        // Recover if ExoPlayer encountered an error, fell back to STATE_IDLE, or stalled in STATE_BUFFERING after seeking
        seekRecoveryJob?.cancel()
        if (userRequestedPlay && current != null) {
            val expectedId = current.id
            val isMovieOrVideo = com.seitharol.data.resolver.VidLinkRawMovieStreamer.isMovieTrack(current) || current.isVideoTrack
            seekRecoveryJob = coroutineScope.launch {
                delay(if (isMovieOrVideo) 10_000L else 8_000L)
                val p = exoPlayer ?: return@launch
                val stuckBuffering = isMovieOrVideo &&
                    p.playbackState == Player.STATE_BUFFERING &&
                    p.bufferedPosition <= clamped + 2_000L
                if (isActive && userRequestedPlay && _state.value.currentTrack?.id == expectedId && !p.isPlaying &&
                    (p.playerError != null || p.playbackState == Player.STATE_IDLE || stuckBuffering)
                ) {
                    if (com.seitharol.data.resolver.VidLinkRawMovieStreamer.isMovieTrack(current)) {
                        com.seitharol.data.resolver.VidLinkRawMovieStreamer.markStreamFailed(
                            trackId = current.id,
                            failedUrl = activeMovieRawStream?.streamUrl ?: _state.value.activeStream?.streamUrl
                        )
                    }
                    loadAndPlayCurrent(
                        resumePositionMs = clamped,
                        forceRefresh = true,
                        preferNonYoutubeFallback = false
                    )
                }
            }
        }
    }

    fun next() {
        pendingAutoplayAdvanceTrackId = null
        val queue = _state.value.queue
        if (queue.isEmpty()) return
        hasUserInitiatedPlaybackThisSession = true
        userRequestedPlay = true
        stallRecoveryCount = 0
        pendingSeekPositionMs = null

        val isLast = _state.value.currentIndex >= queue.lastIndex
        val current = _state.value.currentTrack
        val isLocalSingleOrOffline = resolverEngine.isOfflineMode.value ||
            (current?.isLocalOnlyTrack == true && queue.all { it.isLocalOnlyTrack })

        if (isLast && !_state.value.isShuffle && _state.value.repeatMode != RepeatMode.ALL) {
            if (isAutoplayEnabled && !isLocalSingleOrOffline) {
                triggerAutoplayNext()
                return
            } else if (_state.value.repeatMode == RepeatMode.ONE) {
                seekTo(0L)
                exoPlayer?.playWhenReady = true
                exoPlayer?.play()
                _state.value = _state.value.copy(isPlaying = true, isEnded = false)
                return
            } else {
                // RepeatMode.OFF at the end of the queue: stop cleanly and mark ended for replay
                markTrackEndedForReplay()
                return
            }
        }

        val nextIndex = if (_state.value.isShuffle && queue.size > 1) {
            (0 until queue.size).filter { it != _state.value.currentIndex }.randomOrNull() ?: 0
        } else {
            (_state.value.currentIndex + 1) % queue.size
        }
        if (nextIndex == _state.value.currentIndex && queue.size == 1) {
            seekTo(0L)
            exoPlayer?.playWhenReady = true
            exoPlayer?.play()
            _state.value = _state.value.copy(isPlaying = true, isEnded = false, isBuffering = false)
            startPositionTracker()
            return
        }
        val nextTrack = queue[nextIndex]
        if (exoPlayer?.currentMediaItem?.mediaId != nextTrack.id) {
            positionJob?.cancel()
            runCatching {
                exoPlayer?.playWhenReady = false
                exoPlayer?.pause()
                exoPlayer?.stop()
                exoPlayer?.clearMediaItems()
                stopVideoPlayer()
            }
        }
        _state.value = _state.value.copy(
            currentIndex = nextIndex,
            currentTrack = nextTrack,
            currentPositionMs = 0L,
            bufferedPositionMs = 0L,
            bufferedFraction = 0L.toFloat(),
            activeStream = null,
            isPlaying = false,
            isBuffering = true
        )
        loadAndPlayCurrent(resumePositionMs = 0L)
    }

    fun previous() {
        val queue = _state.value.queue
        if (queue.isEmpty()) return
        hasUserInitiatedPlaybackThisSession = true
        userRequestedPlay = true
        stallRecoveryCount = 0
        pendingSeekPositionMs = null

        if (_state.value.currentPositionMs > 4000) {
            seekTo(0)
            return
        }

        val prevIndex = if (_state.value.currentIndex > 0) {
            _state.value.currentIndex - 1
        } else {
            if (_state.value.repeatMode == RepeatMode.ALL) queue.lastIndex else 0
        }
        val prevTrack = queue[prevIndex]
        if (exoPlayer?.currentMediaItem?.mediaId != prevTrack.id) {
            positionJob?.cancel()
            runCatching {
                exoPlayer?.playWhenReady = false
                exoPlayer?.pause()
                exoPlayer?.stop()
                exoPlayer?.clearMediaItems()
                stopVideoPlayer()
            }
        }
        _state.value = _state.value.copy(
            currentIndex = prevIndex,
            currentTrack = prevTrack,
            currentPositionMs = 0L,
            bufferedPositionMs = 0L,
            bufferedFraction = 0L.toFloat(),
            activeStream = null,
            isPlaying = false,
            isBuffering = true
        )
        loadAndPlayCurrent(resumePositionMs = 0L)
    }

    fun setRepeatMode(mode: RepeatMode) {
        _state.value = _state.value.copy(repeatMode = mode)
        // Always keep ExoPlayer repeatMode at REPEAT_MODE_OFF so Player.STATE_ENDED triggers onTrackCompleted()
        exoPlayer?.repeatMode = Player.REPEAT_MODE_OFF
        videoExoPlayer?.repeatMode = Player.REPEAT_MODE_OFF
        persistCurrentPlaybackState()
    }

    fun cycleRepeatMode() {
        val next = when (_state.value.repeatMode) {
            RepeatMode.OFF -> RepeatMode.ALL
            RepeatMode.ALL -> RepeatMode.ONE
            RepeatMode.ONE -> RepeatMode.OFF
        }
        setRepeatMode(next)
    }

    fun toggleShuffle() {
        _state.value = _state.value.copy(isShuffle = !_state.value.isShuffle)
        persistCurrentPlaybackState()
    }

    fun adjustLyricOffset(deltaMs: Long) {
        val current = _state.value.currentTrack
        val newOffset = (_state.value.lyricOffsetMs + deltaMs).coerceIn(-15_000L, 15_000L)
        if (current != null) {
            com.seitharol.data.local.OfflineLyricsStore.saveOffsetMs(context, current.id, newOffset)
        }
        val pos = (exoPlayer?.currentPosition?.takeIf { it > 0L } ?: _state.value.currentPositionMs).coerceAtLeast(0L)
        val updatedIdx = _state.value.lyricLines.indexOfLast {
            it.timestampMs <= pos + newOffset + LYRIC_SYNC_LEAD_MS
        }
        _state.value = _state.value.copy(
            lyricOffsetMs = newOffset,
            activeLyricIndex = updatedIdx
        )
    }

    fun setSleepTimer(minutes: Int) {
        sleepTimerJob?.cancel()
        if (minutes <= 0) {
            sleepTimerRemMs = 0L
            sleepTimerPausedFlag = false
            _state.value = _state.value.copy(
                sleepTimerMinutesLeft = 0,
                sleepTimerRemainingMs = 0L,
                sleepTimerPaused = false
            )
            return
        }

        sleepTimerRemMs = minutes * 60_000L
        sleepTimerPausedFlag = false
        _state.value = _state.value.copy(
            sleepTimerMinutesLeft = minutes,
            sleepTimerRemainingMs = sleepTimerRemMs,
            sleepTimerPaused = false
        )
        startSleepTimerLoop()
    }

    fun pauseSleepTimer() {
        if (sleepTimerRemMs <= 0L) return
        sleepTimerPausedFlag = true
        _state.value = _state.value.copy(sleepTimerPaused = true)
    }

    fun resumeSleepTimer() {
        if (sleepTimerRemMs <= 0L) return
        sleepTimerPausedFlag = false
        _state.value = _state.value.copy(sleepTimerPaused = false)
        if (sleepTimerJob?.isActive != true) {
            startSleepTimerLoop()
        }
    }

    fun toggleSleepTimerPause() {
        if (sleepTimerPausedFlag) resumeSleepTimer() else pauseSleepTimer()
    }

    fun cancelSleepTimer() {
        setSleepTimer(0)
    }

    private fun startSleepTimerLoop() {
        sleepTimerJob?.cancel()
        sleepTimerJob = coroutineScope.launch {
            while (sleepTimerRemMs > 0L && isActive) {
                delay(1_000L)
                if (!sleepTimerPausedFlag) {
                    sleepTimerRemMs = (sleepTimerRemMs - 1_000L).coerceAtLeast(0L)
                    val minsLeft = if (sleepTimerRemMs <= 0L) 0 else ((sleepTimerRemMs + 59_999L) / 60_000L).toInt()
                    _state.value = _state.value.copy(
                        sleepTimerMinutesLeft = minsLeft,
                        sleepTimerRemainingMs = sleepTimerRemMs,
                        sleepTimerPaused = false
                    )
                }
            }
            if (sleepTimerRemMs <= 0L && isActive) {
                pause()
                sleepTimerPausedFlag = false
                _state.value = _state.value.copy(
                    isPlaying = false,
                    sleepTimerMinutesLeft = 0,
                    sleepTimerRemainingMs = 0L,
                    sleepTimerPaused = false
                )
                _skipEvent.emit("Sleep timer finished. Playback paused.")
            }
        }
    }

    fun setPreset(preset: EqualizerPreset) {
        _state.value = _state.value.copy(currentPresetName = preset.name)
        settingsManager.setEqEnabled(true)
        preset.bandLevels.forEachIndexed { idx, db ->
            settingsManager.setEqBand(idx, db)
        }
        if (equalizer == null && boundAudioSessionId > 0) {
            initEqualizer(boundAudioSessionId)
        }
        equalizer?.let { eq ->
            try {
                eq.enabled = true
                val numBands = eq.numberOfBands.toInt()
                val range = eq.bandLevelRange
                if (range != null && range.size >= 2) {
                    val minLevel = range[0].toInt()
                    val maxLevel = range[1].toInt()
                    for (i in 0 until numBands) {
                        val db = preset.bandLevels.getOrNull(i) ?: 0f
                        val targetMilliBels = (db * 100).toInt().coerceIn(minLevel, maxLevel)
                        eq.setBandLevel(i.toShort(), targetMilliBels.toShort())
                    }
                }
            } catch (t: Throwable) {
                Log.w(TAG, "Failed setting preset: ${t.message}")
            }
        }
    }

    fun setBassBoost(percent: Float) {
        val clamped = percent.coerceIn(0f, 100f)
        _state.value = _state.value.copy(bassBoostPercent = clamped)
        equalizer?.let { eq ->
            try {
                if (eq.numberOfBands > 0) {
                    val level = ((clamped / 100f) * 1000).toInt().toShort()
                    eq.setBandLevel(0, level)
                }
            } catch (_: Throwable) {}
        }
    }

    fun setEqualizerPreset(preset: EqualizerPreset) = setPreset(preset)

    fun notifyVolumeAdjusted() {
        _state.value = _state.value.copy(volumeHudTriggerTick = System.currentTimeMillis())
    }

    fun setLoudnessGain(gainDb: Float) {
        val clampedGain = gainDb.coerceIn(0f, 24f)
        _state.value = _state.value.copy(
            loudnessGainDb = clampedGain,
            volumeHudTriggerTick = System.currentTimeMillis()
        )
        val sessionId = boundAudioSessionId.takeIf { it > 0 && it != C.AUDIO_SESSION_ID_UNSET }
            ?: exoPlayer?.audioSessionId?.takeIf { it > 0 && it != C.AUDIO_SESSION_ID_UNSET }
            ?: 0
        if (sessionId > 0) {
            boundAudioSessionId = sessionId
            if (loudnessEnhancer == null && clampedGain > 0f) {
                loudnessEnhancer = runCatching { LoudnessEnhancer(sessionId) }.getOrNull()
            }
        }
        val persisted = settingsManager.state.value
        applyPersistedEqualizerAndEffects(persisted.eqEnabled, persisted.eqBandsDb, persisted.audioNormalization)
    }

    private fun markTrackEndedForReplay() {
        pendingAutoplayAdvanceTrackId = null
        userRequestedPlay = false
        isRetryingOrLoading = false
        seekBufferingDebounceJob?.cancel()
        bufferingWatchdogJob?.cancel()
        seekRecoveryJob?.cancel()
        positionJob?.cancel()
        runCatching {
            exoPlayer?.playWhenReady = false
            exoPlayer?.pause()
            videoExoPlayer?.playWhenReady = false
            videoExoPlayer?.pause()
        }
        val endDur = _state.value.durationMs.coerceAtLeast(_state.value.currentTrack?.durationMs ?: 0L)
        _state.value = _state.value.copy(
            isPlaying = false,
            isBuffering = false,
            isEnded = true,
            currentPositionMs = endDur
        )
        persistCurrentPlaybackState()
    }

    private fun restartCurrentTrackFromBeginning() {
        val current = _state.value.currentTrack ?: return
        val player = exoPlayer
        userRequestedPlay = true
        hasUserInitiatedPlaybackThisSession = true
        val activeIdx = _state.value.lyricLines.indexOfLast {
            it.timestampMs <= _state.value.lyricOffsetMs + LYRIC_SYNC_LEAD_MS
        }
        _state.value = _state.value.copy(
            isEnded = false,
            isBuffering = false,
            isPlaying = true,
            currentPositionMs = 0L,
            activeLyricIndex = activeIdx
        )
        if (player != null && player.currentMediaItem != null && player.playerError == null && player.playbackState != Player.STATE_IDLE) {
            requestAudioFocus()
            player.seekTo(0L)
            player.playWhenReady = true
            player.play()
            if (_state.value.isVideoMode || current.isVideoTrack) {
                videoExoPlayer?.let { vp ->
                    vp.seekTo(0L)
                    vp.playWhenReady = true
                    vp.play()
                }
            }
            startPositionTracker()
            persistCurrentPlaybackState()
        } else {
            loadAndPlayCurrent(resumePositionMs = 0L, forceRefresh = false)
        }
    }

    private fun onTrackCompleted() {
        runCatching {
            when (_state.value.repeatMode) {
                RepeatMode.ONE -> {
                    restartCurrentTrackFromBeginning()
                }
                RepeatMode.ALL -> {
                    if (_state.value.queue.size <= 1) {
                        restartCurrentTrackFromBeginning()
                    } else {
                        val nextIdx = if (_state.value.isShuffle) {
                            (0 until _state.value.queue.size).filter { it != _state.value.currentIndex }.randomOrNull() ?: 0
                        } else {
                            (_state.value.currentIndex + 1) % _state.value.queue.size
                        }
                        playQueueIndex(nextIdx)
                    }
                }
                RepeatMode.OFF -> {
                    val isLast = _state.value.currentIndex >= _state.value.queue.lastIndex
                    val current = _state.value.currentTrack
                    val isLocalSingleOrOffline = resolverEngine.isOfflineMode.value ||
                        (current?.isLocalOnlyTrack == true && _state.value.queue.all { it.isLocalOnlyTrack })
                    // Autoplay controls recommendations at queue end, not advancement through
                    // tracks that are already queued.
                    if (isLast && !_state.value.isShuffle) {
                        if (isAutoplayEnabled && !isLocalSingleOrOffline) {
                            triggerAutoplayNext()
                        } else {
                            markTrackEndedForReplay()
                        }
                    } else {
                        next()
                    }
                }
            }
        }.onFailure { e ->
            Log.e(TAG, "Error in onTrackCompleted", e)
        }
    }

    private suspend fun resolveFallbackRecommendationTrack(seedOnline: Track, isCurrentVideo: Boolean): Track? {
        val cachedCandidates = autoplayFallbackSuggestionsProvider?.invoke(seedOnline)
            .orEmpty()
            .filter { cand ->
                cand.id != seedOnline.id &&
                    !cand.isLocalOnlyTrack &&
                    _state.value.queue.none { it.id == cand.id } &&
                    cand.id !in sessionPlayedIds
            }
        val preferredCached = cachedCandidates.firstOrNull { cand ->
            if (isCurrentVideo) cand.isVideoTrack else !cand.isVideoTrack
        } ?: cachedCandidates.firstOrNull()
        if (preferredCached != null) return preferredCached

        return runCatching {
            if (com.seitharol.data.resolver.VidLinkRawMovieStreamer.isMovieTrack(seedOnline)) {
                com.seitharol.data.resolver.VidLinkRawMovieStreamer.fetchTrendingMovieSuggestions(limit = 8)
                    .firstOrNull { cand ->
                        cand.id != seedOnline.id &&
                            _state.value.queue.none { it.id == cand.id } &&
                            cand.id !in sessionPlayedIds
                    }
            } else {
                val query = "${seedOnline.title} ${seedOnline.artist}".trim().ifBlank { "trending music" }
                val searched = InnerTubeStreamExtractor.searchAllYoutubeVideos(query, limit = 8)
                searched.firstOrNull { item ->
                    item.videoId.length == 11 &&
                        item.videoId != seedOnline.id &&
                        _state.value.queue.none { it.id == item.videoId } &&
                        item.videoId !in sessionPlayedIds
                }?.let { item ->
                    Track(
                        id = item.videoId,
                        title = item.title,
                        artist = item.channelName.ifBlank { seedOnline.artist },
                        album = if (isCurrentVideo) "YouTube Video" else "YouTube Music",
                        durationMs = item.durationSeconds * 1000L,
                        artUrl = item.thumbnailUrl,
                        genre = if (isCurrentVideo) "YouTube Video" else "Music",
                        itag = if (isCurrentVideo) 18 else 251,
                        codec = if (isCurrentVideo) "MP4" else "Opus"
                    )
                }
            }
        }.getOrNull()
    }

    private fun prefetchAutoplayRecommendation() {
        if (isFetchingAutoplay || resolverEngine.isOfflineMode.value || !isAutoplayEnabled || _state.value.repeatMode == RepeatMode.ONE) return
        val current = _state.value.currentTrack ?: return
        val isLocalSingle = current.isLocalOnlyTrack && _state.value.queue.all { it.isLocalOnlyTrack }
        if (isLocalSingle) return
        // Always anchor autoplay recommendations on the FIRST online song of the queue, never the last playing song!
        val seedOnline = _state.value.queue.firstOrNull { !it.isLocalOnlyTrack }
            ?: current.takeIf { !it.isLocalOnlyTrack }
            ?: return
        isFetchingAutoplay = true
        coroutineScope.launch(Dispatchers.IO) {
            try {
                val isCurrentVideo = _state.value.isVideoMode || seedOnline.isVideoTrack || (_state.value.queue.isNotEmpty() && _state.value.queue.all { it.isVideoTrack })
                val queueMeta = _state.value.queue.filterNot { it.isLocalOnlyTrack }.map {
                    TrackMetadata(
                        id = it.id,
                        title = it.title,
                        artist = it.artist,
                        album = if (it.isVideoTrack) "YouTube Video" else it.album,
                        durationSeconds = (it.durationMs / 1000).toInt(),
                        thumbnailUrl = it.artUrl,
                        source = if (it.isVideoTrack) "YOUTUBE_VIDEO" else "YOUTUBE"
                    )
                }
                val seedMeta = TrackMetadata(
                    id = seedOnline.id,
                    title = seedOnline.title,
                    artist = seedOnline.artist,
                    album = if (isCurrentVideo) "YouTube Video" else seedOnline.album.takeUnless {
                        it.equals("YouTube Video", ignoreCase = true) || it.equals("YouTube Videos", ignoreCase = true)
                    }.orEmpty(),
                    durationSeconds = (seedOnline.durationMs / 1000).toInt(),
                    thumbnailUrl = seedOnline.artUrl,
                    source = if (isCurrentVideo) "YOUTUBE_VIDEO" else "YOUTUBE"
                )
                val recommendations = QueueRecommendationEngine.fetchRelevantRecommendations(
                    currentTrack = seedMeta,
                    queueTracks = queueMeta,
                    limit = 8,
                    additionalExcludedIds = sessionPlayedIds.toSet(),
                    additionalExcludedSignatures = sessionPlayedSignatures.toSet()
                )
                val nextRec = recommendations.firstOrNull { rec ->
                    val recIsVideo = rec.source.equals("YOUTUBE_VIDEO", ignoreCase = true) ||
                        rec.album.equals("YouTube Video", ignoreCase = true) ||
                        rec.album.equals("Raw Movie", ignoreCase = true) ||
                        rec.album.equals("Raw Series", ignoreCase = true)
                    _state.value.queue.none { it.id == rec.id } &&
                        (if (isCurrentVideo) recIsVideo else !recIsVideo)
                } ?: recommendations.firstOrNull { rec ->
                    _state.value.queue.none { it.id == rec.id }
                }
                val newTrack = if (nextRec != null) {
                    Track(
                        id = nextRec.id,
                        title = nextRec.title,
                        artist = nextRec.artist,
                        album = if (isCurrentVideo) "YouTube Video" else nextRec.album.takeUnless {
                            it.equals("YouTube Video", ignoreCase = true) || it.equals("YouTube Videos", ignoreCase = true)
                        }.orEmpty(),
                        durationMs = nextRec.durationSeconds * 1000L,
                        artUrl = nextRec.thumbnailUrl,
                        genre = if (isCurrentVideo) "YouTube Video" else "Music",
                        itag = if (isCurrentVideo) 18 else 251,
                        codec = if (isCurrentVideo) "MP4" else "Opus"
                    )
                } else {
                    resolveFallbackRecommendationTrack(seedOnline, isCurrentVideo)
                }
                if (newTrack != null && isAutoplayEnabled) {
                    if (!com.seitharol.data.resolver.VidLinkRawMovieStreamer.isMovieTrack(newTrack)) {
                        musicRepository.insertTrack(newTrack)
                    }
                    withContext(Dispatchers.Main) {
                        if (isAutoplayEnabled && _state.value.repeatMode != RepeatMode.ONE) {
                            addToQueue(newTrack)
                        }
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, "Prefetch autoplay failed: ${e.message}")
            } finally {
                withContext(Dispatchers.Main) {
                    isFetchingAutoplay = false
                    val pendingTrackId = pendingAutoplayAdvanceTrackId
                    pendingAutoplayAdvanceTrackId = null
                    if (pendingTrackId != null && _state.value.currentTrack?.id == pendingTrackId) {
                        if (_state.value.currentIndex < _state.value.queue.lastIndex || _state.value.isShuffle) {
                            next()
                        } else {
                            markTrackEndedForReplay()
                        }
                    }
                }
            }
        }
    }

    fun triggerAutoplayNext() {
        val requestingTrackId = _state.value.currentTrack?.id
        if (isFetchingAutoplay) {
            pendingAutoplayAdvanceTrackId = requestingTrackId
            return
        }
        if (resolverEngine.isOfflineMode.value) {
            markTrackEndedForReplay()
            return
        }
        val current = _state.value.currentTrack ?: _state.value.queue.lastOrNull()
        if (current == null) {
            markTrackEndedForReplay()
            return
        }
        val isLocalSingle = current.isLocalOnlyTrack && _state.value.queue.all { it.isLocalOnlyTrack }
        if (isLocalSingle || !isAutoplayEnabled) {
            markTrackEndedForReplay()
            return
        }
        // Always anchor autoplay recommendations on the FIRST online song of the queue, never the last playing song!
        val seedOnline = _state.value.queue.firstOrNull { !it.isLocalOnlyTrack }
            ?: current.takeIf { !it.isLocalOnlyTrack }
        if (seedOnline == null) {
            markTrackEndedForReplay()
            return
        }
        isFetchingAutoplay = true
        _state.value = _state.value.copy(isBuffering = true, isEnded = false)
        coroutineScope.launch(Dispatchers.IO) {
            try {
                val isCurrentVideo = _state.value.isVideoMode || seedOnline.isVideoTrack || (_state.value.queue.isNotEmpty() && _state.value.queue.all { it.isVideoTrack })
                val queueMeta = _state.value.queue.filterNot { it.isLocalOnlyTrack }.map {
                    TrackMetadata(
                        id = it.id,
                        title = it.title,
                        artist = it.artist,
                        album = if (it.isVideoTrack) "YouTube Video" else it.album,
                        durationSeconds = (it.durationMs / 1000).toInt(),
                        thumbnailUrl = it.artUrl,
                        source = if (it.isVideoTrack) "YOUTUBE_VIDEO" else "YOUTUBE"
                    )
                }
                val seedMeta = TrackMetadata(
                    id = seedOnline.id,
                    title = seedOnline.title,
                    artist = seedOnline.artist,
                    album = if (isCurrentVideo) "YouTube Video" else seedOnline.album.takeUnless {
                        it.equals("YouTube Video", ignoreCase = true) || it.equals("YouTube Videos", ignoreCase = true)
                    }.orEmpty(),
                    durationSeconds = (seedOnline.durationMs / 1000).toInt(),
                    thumbnailUrl = seedOnline.artUrl,
                    source = if (isCurrentVideo) "YOUTUBE_VIDEO" else "YOUTUBE"
                )
                val recommendations = runCatching {
                    QueueRecommendationEngine.fetchRelevantRecommendations(
                        currentTrack = seedMeta,
                        queueTracks = queueMeta,
                        limit = 8,
                        additionalExcludedIds = sessionPlayedIds.toSet(),
                        additionalExcludedSignatures = sessionPlayedSignatures.toSet()
                    )
                }.getOrDefault(emptyList())
                val nextRec = recommendations.firstOrNull { rec ->
                    val recIsVideo = rec.source.equals("YOUTUBE_VIDEO", ignoreCase = true) ||
                        rec.album.equals("YouTube Video", ignoreCase = true) ||
                        rec.album.equals("Raw Movie", ignoreCase = true) ||
                        rec.album.equals("Raw Series", ignoreCase = true)
                    _state.value.queue.none { it.id == rec.id } &&
                        (if (isCurrentVideo) recIsVideo else !recIsVideo)
                } ?: recommendations.firstOrNull { rec ->
                    _state.value.queue.none { it.id == rec.id }
                }
                val newTrack = if (nextRec != null) {
                    Track(
                        id = nextRec.id,
                        title = nextRec.title,
                        artist = nextRec.artist,
                        album = if (isCurrentVideo) "YouTube Video" else nextRec.album.takeUnless {
                            it.equals("YouTube Video", ignoreCase = true) || it.equals("YouTube Videos", ignoreCase = true)
                        }.orEmpty(),
                        durationMs = nextRec.durationSeconds * 1000L,
                        artUrl = nextRec.thumbnailUrl,
                        genre = if (isCurrentVideo) "YouTube Video" else "Music",
                        itag = if (isCurrentVideo) 18 else 251,
                        codec = if (isCurrentVideo) "MP4" else "Opus"
                    )
                } else {
                    resolveFallbackRecommendationTrack(seedOnline, isCurrentVideo)
                }
                if (newTrack != null && isAutoplayEnabled) {
                    if (!com.seitharol.data.resolver.VidLinkRawMovieStreamer.isMovieTrack(newTrack)) {
                        runCatching { musicRepository.insertTrack(newTrack) }
                    }
                    withContext(Dispatchers.Main) {
                        if (isAutoplayEnabled) {
                            addToQueue(newTrack)
                            next()
                        } else {
                            markTrackEndedForReplay()
                        }
                    }
                } else {
                    withContext(Dispatchers.Main) {
                        markTrackEndedForReplay()
                    }
                }
            } catch (e: Exception) {
                Log.e(TAG, "Autoplay recommendation fetch failed: ${e.message}", e)
                withContext(Dispatchers.Main) {
                    markTrackEndedForReplay()
                }
            } finally {
                isFetchingAutoplay = false
            }
        }
    }

    private var lyricsFetchJob: Job? = null
    private var lastLyricsFetchTrackId: String? = null
    @Volatile
    private var activeVideoCaptions: List<LyricsLine> = emptyList()
    private var captionsFetchJob: Job? = null

    private fun resolveActiveVideoCaptionText(positionMs: Long): String {
        if (!_state.value.isCaptionsEnabled) return ""
        val cues = activeVideoCaptions.ifEmpty { _state.value.lyricLines }
        if (cues.isEmpty()) return ""
        val idx = findActiveLyricIndexFast(cues, positionMs + 150L)
        if (idx !in cues.indices) return ""
        val cue = cues[idx]
        if (cue.isInstrumental || cue.text.isBlank()) return ""
        val nextStart = cues.getOrNull(idx + 1)?.timestampMs ?: (cue.timestampMs + 6_500L)
        val maxEnd = minOf(nextStart, cue.timestampMs + 8_000L)
        return if (positionMs <= maxEnd) cue.text else ""
    }

    fun ensureVideoCaptionsLoaded(track: Track? = _state.value.currentTrack, externalVttUrl: String? = activeMovieRawStream?.captionVttUrl) {
        val target = track ?: return
        captionsFetchJob?.cancel()
        captionsFetchJob = coroutineScope.launch(Dispatchers.IO) {
            val cues = runCatching {
                com.example.network.NetworkClients.fetchVideoCaptions(
                    videoId = target.id,
                    title = target.title,
                    artist = target.artist,
                    externalVttUrl = externalVttUrl
                )
            }.getOrDefault(emptyList())
            if (_state.value.currentTrack?.id == target.id) {
                activeVideoCaptions = cues
                val pos = withContext(Dispatchers.Main) {
                    (exoPlayer?.currentPosition?.takeIf { it > 0L } ?: _state.value.currentPositionMs).coerceAtLeast(0L)
                }
                val currentText = if (_state.value.isCaptionsEnabled) resolveActiveVideoCaptionText(pos) else _state.value.activeCaptionText
                _state.value = _state.value.copy(
                    hasEmbeddedCaptions = cues.isNotEmpty() || !externalVttUrl.isNullOrBlank(),
                    activeCaptionText = currentText
                )
            }
        }
    }

    fun ensureLyricsLoaded(forceRetry: Boolean = false) {
        val track = _state.value.currentTrack ?: return
        if (track.isVideoTrack || _state.value.isVideoMode) {
            lyricsFetchJob?.cancel()
            _state.value = _state.value.copy(
                lyricLines = emptyList(),
                activeLyricIndex = -1,
                isLyricsLoading = false
            )
            return
        }
        if (!forceRetry && _state.value.lyricLines.isNotEmpty()) return
        if (!forceRetry && lyricsFetchJob?.isActive == true && lastLyricsFetchTrackId == track.id) return

        val offlineStored = com.seitharol.data.local.OfflineLyricsStore.loadLyrics(context, track.id).orEmpty()
        val lrcSource = track.lyrics.ifBlank { offlineStored }
        val localLyrics = parseLrc(lrcSource)
        if (localLyrics.isNotEmpty()) {
            val savedOff = com.seitharol.data.local.OfflineLyricsStore.getSavedOffsetMs(context, track.id)
            val livePos = (exoPlayer?.currentPosition?.takeIf { it > 0L } ?: _state.value.currentPositionMs).coerceAtLeast(0L)
            val idx = localLyrics.indexOfLast { it.timestampMs <= livePos + savedOff + LYRIC_SYNC_LEAD_MS }
            _state.value = _state.value.copy(
                lyricLines = localLyrics,
                lyricOffsetMs = savedOff,
                activeLyricIndex = idx,
                isLyricsLoading = false
            )
            return
        }

        if (resolverEngine.isOfflineMode.value) {
            _state.value = _state.value.copy(isLyricsLoading = false)
            return
        }

        lyricsFetchJob?.cancel()
        lastLyricsFetchTrackId = track.id
        _state.value = _state.value.copy(isLyricsLoading = true)
        lyricsFetchJob = coroutineScope.launch(Dispatchers.IO) {
            try {
                val livePlayerDurMs = withContext(Dispatchers.Main) {
                    exoPlayer?.duration?.takeIf { it > 15_000L && it != C.TIME_UNSET }
                }
                val durMs = livePlayerDurMs
                    ?: _state.value.durationMs.takeIf { it > 0L && it != 210_000L }
                    ?: track.durationMs.takeIf { it > 0L && it != 210_000L }
                    ?: 0L
                val realDurSec = durMs / 1000L
                lastLyricsFetchDurationSec = realDurSec
                val fetchedLines = com.example.network.NetworkClients.fetchLrclibLyrics(
                    artist = track.artist,
                    title = track.title,
                    durationSec = realDurSec,
                    videoId = track.id,
                    forceRefresh = forceRetry
                )
                if (fetchedLines.isNotEmpty()) {
                    val serializedLrc = com.seitharol.data.local.OfflineLyricsStore.saveLines(context, track.id, fetchedLines)
                    if (serializedLrc.isNotBlank()) {
                        runCatching { musicRepository.updateTrackLyrics(track, serializedLrc) }
                    }
                }
                withContext(Dispatchers.Main) {
                    val activeTrack = _state.value.currentTrack
                    if (activeTrack?.id == track.id && !activeTrack.isVideoTrack && !_state.value.isVideoMode) {
                        if (fetchedLines.isNotEmpty()) {
                            val savedOff = com.seitharol.data.local.OfflineLyricsStore.getSavedOffsetMs(context, track.id)
                            val livePos = (exoPlayer?.currentPosition?.takeIf { it > 0L } ?: _state.value.currentPositionMs).coerceAtLeast(0L)
                            val updatedIdx = fetchedLines.indexOfLast {
                                it.timestampMs <= livePos + savedOff + LYRIC_SYNC_LEAD_MS
                            }
                            _state.value = _state.value.copy(
                                lyricLines = fetchedLines,
                                lyricOffsetMs = savedOff,
                                activeLyricIndex = updatedIdx,
                                isLyricsLoading = false
                            )
                        } else {
                            _state.value = _state.value.copy(isLyricsLoading = false)
                        }
                    }
                }
            } catch (_: Throwable) {
                withContext(Dispatchers.Main) {
                    if (_state.value.currentTrack?.id == track.id) {
                        _state.value = _state.value.copy(isLyricsLoading = false)
                    }
                }
            }
        }
    }

    fun updateTrackInfoAndLyrics(
        targetTrack: Track,
        newTitle: String,
        newArtist: String,
        newAlbum: String,
        newArtUrl: String,
        newLyricsText: String
    ) {
        coroutineScope.launch(Dispatchers.IO) {
            val cleanTitle = newTitle.trim().ifBlank { targetTrack.title }
            val cleanArtist = newArtist.trim().ifBlank { targetTrack.artist }
            val cleanAlbum = newAlbum.trim()
            val cleanArt = newArtUrl.trim().ifBlank { targetTrack.artUrl }
            val cleanLyrics = newLyricsText.trim()

            com.seitharol.data.local.OfflineLyricsStore.saveLyrics(context, targetTrack.id, cleanLyrics)
            runCatching {
                musicRepository.updateTrackInfoAndLyrics(
                    track = targetTrack,
                    title = cleanTitle,
                    artist = cleanArtist,
                    album = cleanAlbum,
                    artUrl = cleanArt,
                    lyrics = cleanLyrics
                )
            }
            val parsedUpdatedLyrics = if (cleanLyrics.isBlank()) emptyList() else parseLrc(cleanLyrics)
            withContext(Dispatchers.Main) {
                val updatedQueue = _state.value.queue.map { q ->
                    if (q.id == targetTrack.id) {
                        q.copy(
                            title = cleanTitle,
                            artist = cleanArtist,
                            album = cleanAlbum,
                            artUrl = cleanArt,
                            lyrics = cleanLyrics
                        )
                    } else q
                }
                val current = _state.value.currentTrack
                if (current?.id == targetTrack.id) {
                    val livePos = (exoPlayer?.currentPosition?.takeIf { it > 0L } ?: _state.value.currentPositionMs).coerceAtLeast(0L)
                    val savedOff = _state.value.lyricOffsetMs
                    val updatedIdx = parsedUpdatedLyrics.indexOfLast {
                        it.timestampMs <= livePos + savedOff + LYRIC_SYNC_LEAD_MS
                    }
                    _state.value = _state.value.copy(
                        currentTrack = current.copy(
                            title = cleanTitle,
                            artist = cleanArtist,
                            album = cleanAlbum,
                            artUrl = cleanArt,
                            lyrics = cleanLyrics
                        ),
                        queue = updatedQueue,
                        lyricLines = if (current.isVideoTrack || _state.value.isVideoMode) emptyList() else parsedUpdatedLyrics,
                        activeLyricIndex = if (current.isVideoTrack || _state.value.isVideoMode) -1 else updatedIdx,
                        isLyricsLoading = false
                    )
                } else {
                    _state.value = _state.value.copy(queue = updatedQueue)
                }
                persistCurrentPlaybackState()
            }
        }
    }

    private fun parseLrc(lrcText: String): List<LyricsLine> {
        if (lrcText.isBlank()) return emptyList()
        val synced = com.example.network.NetworkClients.parseLrc(lrcText)
        if (synced.isNotEmpty()) return synced
        val durSec = (_state.value.durationMs / 1000L).takeIf { it > 0L } ?: 210L
        return com.example.network.NetworkClients.buildProportionalLyrics(lrcText, durSec)
    }

    private fun parseLrcLegacyUnused(lrcText: String): List<LyricsLine> {
        if (lrcText.isBlank()) return emptyList()
        val rawEntries = mutableListOf<Triple<Long, String, String?>>()
        val regex = Regex("""\[(\d{1,2}):(\d{2})(?:\.(\d{1,3}))?](.*)""")

        for (line in lrcText.lines()) {
            val match = regex.find(line.trim())
            if (match != null) {
                val min = match.groupValues[1].toLongOrNull() ?: 0L
                val sec = match.groupValues[2].toLongOrNull() ?: 0L
                val fracStr = match.groupValues[3].padEnd(3, '0').take(3)
                val ms = fracStr.toLongOrNull() ?: 0L
                val timeMs = (min * 60_000L) + (sec * 1_000L) + ms
                val (primary, translation) = cleanCaretTranslation(match.groupValues[4])
                rawEntries.add(Triple(timeMs, primary, translation))
            }
        }

        if (rawEntries.isEmpty()) return emptyList()
        rawEntries.sortBy { it.first }

        val output = mutableListOf<LyricsLine>()
        val firstVocalTime = rawEntries.first().first
        if (firstVocalTime >= 4500L) {
            output.add(LyricsLine(timestampMs = 0L, text = "", isInstrumental = true))
        }

        for (i in rawEntries.indices) {
            val (startMs, primary, translation) = rawEntries[i]
            val nextStartMs = if (i + 1 < rawEntries.size) rawEntries[i + 1].first else startMs + 5000L
            if (primary.isBlank()) {
                output.add(LyricsLine(timestampMs = startMs, text = "", isInstrumental = true))
            } else {
                val vocalDuration = nextStartMs - startMs
                if (vocalDuration > 8000L) {
                    val vocalEnd = startMs + 4500L
                    output.add(LyricsLine(timestampMs = startMs, text = primary, translation = translation, isInstrumental = false))
                    output.add(LyricsLine(timestampMs = vocalEnd, text = "", isInstrumental = true))
                } else {
                    output.add(LyricsLine(timestampMs = startMs, text = primary, translation = translation, isInstrumental = false))
                }
            }
        }
        return output
    }

    private fun cleanCaretTranslation(rawText: String): Pair<String, String?> {
        val sanitized = rawText.replace("{", "").replace("}", "").trim()
        if (!sanitized.contains("^")) {
            return sanitized to null
        }
        val parts = sanitized.split("^")
        val primary = parts[0].trim()
        val secondary = parts.getOrNull(1)?.trim()
            ?.takeIf { it.isNotEmpty() && !it.equals(primary, ignoreCase = true) }
        return primary to secondary
    }


    @Volatile
    private var activeVideoUsesSplitPlayer: Boolean = false
    private var attachedTextureView: android.view.TextureView? = null
    private var attachedTexturePlayer: ExoPlayer? = null
    private var dummyAudioSurfaceTexture: android.graphics.SurfaceTexture? = null
    private var dummyAudioSurface: android.view.Surface? = null

    private fun ensureDummyAudioSurface(): android.view.Surface? {
        if (dummyAudioSurface != null && dummyAudioSurface?.isValid == true) {
            return dummyAudioSurface
        }
        return runCatching {
            dummyAudioSurface?.release()
            dummyAudioSurfaceTexture?.release()
            val st = android.graphics.SurfaceTexture(0)
            st.setDefaultBufferSize(16, 16)
            dummyAudioSurfaceTexture = st
            android.view.Surface(st).also { dummyAudioSurface = it }
        }.getOrNull()
    }

    fun attachVideoTextureView(textureView: android.view.TextureView?, forceRebind: Boolean = false) {
        try {
            ensurePlayerInitialized()
            if (textureView == null) {
                attachedTextureView?.let { oldTv ->
                    runCatching { exoPlayer?.clearVideoTextureView(oldTv) }
                    runCatching { videoExoPlayer?.clearVideoTextureView(oldTv) }
                }
                attachedTextureView = null
                attachedTexturePlayer = null
                val isCurrentVideo = _state.value.isVideoMode || _state.value.currentTrack?.isVideoTrack == true
                if (!isCurrentVideo) {
                    ensureDummyAudioSurface()?.let { ds ->
                        runCatching { exoPlayer?.setVideoSurface(ds) }
                    }
                }
                return
            }

            // Never attach a visible video surface if the current track is an audio track; keep dummyAudioSurface attached!
            val isCurrentVideo = _state.value.isVideoMode || _state.value.currentTrack?.isVideoTrack == true
            if (!isCurrentVideo) {
                runCatching { exoPlayer?.clearVideoTextureView(textureView) }
                ensureDummyAudioSurface()?.let { ds ->
                    runCatching { exoPlayer?.setVideoSurface(ds) }
                }
                return
            }

            val targetPlayer = if (activeVideoUsesSplitPlayer && videoExoPlayer != null) {
                videoExoPlayer!!
            } else {
                exoPlayer ?: return
            }
            runCatching {
                if (targetPlayer.trackSelectionParameters.disabledTrackTypes.contains(C.TRACK_TYPE_VIDEO)) {
                    targetPlayer.trackSelectionParameters = targetPlayer.trackSelectionParameters
                        .buildUpon()
                        .setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, false)
                        .clearVideoSizeConstraints()
                        .build()
                }
            }

            // CRITICAL: Do NOT call setVideoTextureView again if the exact same TextureView is already attached!
            // ExoPlayerImpl.setVideoTextureView() unconditionally calls removeSurfaceCallbacks() and creates
            // a new Surface(surfaceTexture), which tears down MediaCodec's output surface on every recomposition!
            if (attachedTextureView === textureView && attachedTexturePlayer === targetPlayer) {
                if (!forceRebind || (textureView.isAvailable && _state.value.isVideoFrameRendered)) {
                    val detectedRatio = computeVideoAspectRatio(targetPlayer.videoSize)
                    if (detectedRatio != null && _state.value.videoAspectRatio != detectedRatio) {
                        _state.value = _state.value.copy(videoAspectRatio = detectedRatio)
                    }
                    return
                }
            }

            if (attachedTexturePlayer != null && attachedTextureView != null && attachedTextureView !== textureView) {
                runCatching { attachedTexturePlayer?.clearVideoTextureView(attachedTextureView) }
            }
            attachedTextureView = textureView
            attachedTexturePlayer = targetPlayer
            _state.value = _state.value.copy(isVideoFrameRendered = false)
            targetPlayer.setVideoTextureView(textureView)

            // If this is the initial surface attachment right as playback starts from 0:00, rewind up to 5s
            // so slow navigation/decoder warmup never cuts off the opening scene.
            val currentId = _state.value.currentTrack?.id
            if (currentId != null &&
                pendingInitialVideoZeroAlignTrackId == currentId &&
                textureView.isAvailable
            ) {
                pendingInitialVideoZeroAlignTrackId = null
                val audioPos = exoPlayer?.currentPosition ?: 0L
                val vidPos = targetPlayer.currentPosition
                if (audioPos in 1L..6_000L || vidPos in 1L..6_000L) {
                    runCatching { exoPlayer?.seekTo(0L) }
                    if (activeVideoUsesSplitPlayer) {
                        runCatching { targetPlayer.seekTo(0L) }
                    }
                }
            }

            // Nudge decoder when attaching a new TextureView in STATE_READY so paused/switching video never shows a black screen
            runCatching {
                if (targetPlayer.playbackState == Player.STATE_READY && !targetPlayer.isPlaying) {
                    targetPlayer.seekTo(targetPlayer.currentPosition.coerceAtLeast(0L))
                }
            }
            val detectedRatio = computeVideoAspectRatio(targetPlayer.videoSize)
            if (detectedRatio != null) {
                _state.value = _state.value.copy(videoAspectRatio = detectedRatio)
            }
        } catch (t: Throwable) {
            Log.w(TAG, "attachVideoTextureView error: ${t.message}")
        }
    }

    fun toggleCaptions() {
        val nextEnabled = !_state.value.isCaptionsEnabled
        val pos = (exoPlayer?.currentPosition?.takeIf { it > 0L } ?: _state.value.currentPositionMs).coerceAtLeast(0L)
        if (nextEnabled && activeVideoCaptions.isEmpty()) {
            ensureVideoCaptionsLoaded(_state.value.currentTrack, activeMovieRawStream?.captionVttUrl)
        }
        val immediateText = if (nextEnabled) {
            val cues = activeVideoCaptions.ifEmpty { _state.value.lyricLines }
            val idx = findActiveLyricIndexFast(cues, pos + 150L)
            cues.getOrNull(idx)?.takeIf { !it.isInstrumental }?.text.orEmpty()
        } else ""
        _state.value = _state.value.copy(
            isCaptionsEnabled = nextEnabled,
            hasEmbeddedCaptions = true,
            activeCaptionText = immediateText
        )
        runCatching {
            exoPlayer?.let { player ->
                player.trackSelectionParameters = player.trackSelectionParameters
                    .buildUpon()
                    .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, !nextEnabled)
                    .build()
            }
        }
    }

    fun clearPlaybackAndResetCheckpoint() {
        stopPlayback()
        activeVideoCaptions = emptyList()
        sessionPlayedIds.clear()
        sessionPlayedSignatures.clear()
        temporaryTrackQuality = null
        _state.value = PlayerState()
        runCatching {
            playbackPrefs.edit().clear().apply()
        }
    }

    fun detachVideoTextureView(textureView: android.view.TextureView?) {
        if (textureView == null) return
        if (attachedTextureView === textureView) {
            attachVideoTextureView(null)
        }
    }

    /**
     * Periodically invoked by MediaPlaybackService to ensure background playback never mid-stops
     * while the notification claims it is playing, and automatically recovers from background stalls
     * with a strict retry cap so it never loops infinitely for hours.
     */
    fun verifyAndSyncBackgroundPlayback() {
        try {
            val player = exoPlayer ?: return
            val s = _state.value
            val current = s.currentTrack ?: return

            if (userRequestedPlay && !isPhoneCallActive()) {
                if (loadTrackJob?.isActive == true || retryJob?.isActive == true) {
                    return
                }
                val loadedMediaId = player.currentMediaItem?.mediaId
                val now = System.currentTimeMillis()
                val livePos = (player.currentPosition.takeIf { it > 0L } ?: s.currentPositionMs).coerceAtLeast(0L)
                if (player.playbackState == Player.STATE_READY && player.isPlaying && loadedMediaId == current.id) {
                    if (livePos > 500L && livePos == lastWatchdogPosMs) {
                        stagnantPlayingTicks++
                        if (stagnantPlayingTicks >= 3 && !current.isLocalOnlyTrack && stallRecoveryCount < 4) {
                            stagnantPlayingTicks = 0
                            stallRecoveryCount++
                            val useFallback = stallRecoveryCount >= 2 && !(s.isVideoMode || current.isVideoTrack)
                            Log.w(TAG, "Watchdog detected mid-play background freeze at ${livePos}ms for '${current.title}', recovering (attempt $stallRecoveryCount)")
                            resolverEngine.invalidateTrack(current.id)
                            loadAndPlayCurrent(
                                resumePositionMs = livePos,
                                forceRefresh = true,
                                preferNonYoutubeFallback = useFallback
                            )
                        }
                    } else {
                        stagnantPlayingTicks = 0
                        lastWatchdogPosMs = livePos
                    }
                } else if (player.playbackState == Player.STATE_READY && !player.isPlaying && loadedMediaId == current.id) {
                    stagnantPlayingTicks = 0
                    requestAudioFocus()
                    player.playWhenReady = true
                    player.play()
                    _state.value = s.copy(isPlaying = true, isBuffering = false)
                    startPositionTracker()
                } else if (player.playbackState == Player.STATE_IDLE &&
                    loadTrackJob?.isActive != true &&
                    retryJob?.isActive != true
                ) {
                    stagnantPlayingTicks = 0
                    if (stallRecoveryCount >= 4) {
                        userRequestedPlay = false
                        stallRecoveryCount = 0
                        _state.value = s.copy(isPlaying = false, isBuffering = false)
                        persistCurrentPlaybackState()
                    } else {
                        val useFallback = stallRecoveryCount >= 2 && !(s.isVideoMode || current.isVideoTrack)
                        stallRecoveryCount++
                        loadAndPlayCurrent(
                            resumePositionMs = livePos,
                            forceRefresh = true,
                            preferNonYoutubeFallback = useFallback
                        )
                    }
                } else if ((player.playbackState == Player.STATE_BUFFERING || s.isBuffering) &&
                    !player.isPlaying &&
                    !com.seitharol.data.resolver.VidLinkRawMovieStreamer.isMovieTrack(current) &&
                    loadTrackJob?.isActive != true &&
                    retryJob?.isActive != true &&
                    bufferingWatchdogJob?.isActive != true
                ) {
                    stagnantPlayingTicks = 0
                    val isVid = s.isVideoMode || current.isVideoTrack
                    val stallLimitMs = if (isVid) 14_000L else 8_000L
                    if (bufferingStartedAtMs == 0L) {
                        bufferingStartedAtMs = now
                    } else if (now - bufferingStartedAtMs > stallLimitMs && (!isVid || !s.isVideoFrameRendered)) {
                        bufferingStartedAtMs = now
                        if (stallRecoveryCount >= 4) {
                            stallRecoveryCount = 0
                            val hasNextTrack = !s.isSingleTrackPlayback && s.currentIndex < s.queue.lastIndex
                            if (hasNextTrack && com.example.util.ErrorFormatter.isOnline(context)) {
                                next()
                            } else {
                                userRequestedPlay = false
                                runCatching { player.stop() }
                                _state.value = s.copy(isPlaying = false, isBuffering = false)
                                persistCurrentPlaybackState()
                            }
                        } else {
                            val useFallback = stallRecoveryCount >= 1 && !isVid
                            stallRecoveryCount++
                            loadAndPlayCurrent(
                                resumePositionMs = livePos,
                                forceRefresh = true,
                                preferNonYoutubeFallback = useFallback
                            )
                        }
                    }
                } else {
                    stagnantPlayingTicks = 0
                }
            } else {
                stagnantPlayingTicks = 0
                if (s.isPlaying || s.isBuffering) {
                    _state.value = s.copy(isPlaying = false, isBuffering = false)
                }
            }
        } catch (_: Throwable) {}
    }

    fun toggleMute() {
        setMuted(!_state.value.isMuted)
    }

    fun setMuted(muted: Boolean) {
        _state.value = _state.value.copy(isMuted = muted)
        try {
            exoPlayer?.volume = if (muted) 0f else 1.0f
        } catch (_: Throwable) {}
    }

    fun setPlaybackSpeed(speed: Float) {
        val clamped = speed.coerceIn(0.5f, 3.0f)
        _state.value = _state.value.copy(playbackSpeed = clamped)
        try {
            exoPlayer?.setPlaybackSpeed(clamped)
            videoExoPlayer?.setPlaybackSpeed(clamped)
        } catch (_: Throwable) {}
    }

    fun setVideoMode(enabled: Boolean) {
        if (_state.value.isVideoMode == enabled) return
        val current = _state.value.currentTrack ?: run {
            _state.value = _state.value.copy(isVideoMode = enabled)
            return
        }
        val currentPos = (exoPlayer?.currentPosition?.takeIf { it > 0L } ?: _state.value.currentPositionMs).coerceAtLeast(0L)
        _state.value = _state.value.copy(isVideoMode = enabled, isBuffering = true)
        userRequestedPlay = true
        hasUserInitiatedPlaybackThisSession = true

        loadTrackJob?.cancel()
        loadTrackJob = coroutineScope.launch {
            try {
                if (enabled) {
                    val rawStreamUrl = withContext(Dispatchers.IO) {
                        var ytId = InnerTubeStreamExtractor.extractVideoId(current.id)
                        if (ytId.isNullOrBlank()) {
                            val searched = InnerTubeStreamExtractor.searchAllYoutubeVideos("${current.title} ${current.artist}".trim(), limit = 1)
                            ytId = searched.firstOrNull()?.videoId
                        }
                        if (!ytId.isNullOrBlank()) {
                            InnerTubeStreamExtractor.resolveRawVideoStreamById(ytId, forceRefresh = false, allowHlsFallback = true).getOrNull()
                                ?: InnerTubeStreamExtractor.resolveRawVideoStreamById(ytId, forceRefresh = true, allowHlsFallback = true).getOrNull()
                        } else null
                    }
                    if (!rawStreamUrl.isNullOrBlank() && isActive && _state.value.currentTrack?.id == current.id) {
                        setupAndPlaySource(rawStreamUrl, current, startPositionMs = currentPos)
                    } else {
                        _state.value = _state.value.copy(isBuffering = false)
                    }
                } else {
                    val preferredQuality = getPreferredAudioQuality()
                    val (safeTrack, stream) = withContext(Dispatchers.IO) {
                        val localTrack = resolveLocalTrackIfAvailable(current)
                        localTrack to resolverEngine.resolveTrack(localTrack, preferredQuality)
                    }
                    if (isActive && _state.value.currentTrack?.id == current.id) {
                        _state.value = _state.value.copy(currentTrack = safeTrack, activeStream = stream)
                        setupAndPlaySource(stream.streamUrl, safeTrack, startPositionMs = currentPos)
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, "setVideoMode switch error: ${e.message}")
                _state.value = _state.value.copy(isBuffering = false)
            }
        }
    }

    private var temporaryTrackQuality: com.seitharol.data.resolver.AudioQuality? = null

    fun getTemporaryTrackQuality(): com.seitharol.data.resolver.AudioQuality? = temporaryTrackQuality

    fun setTemporaryTrackQuality(quality: com.seitharol.data.resolver.AudioQuality) {
        temporaryTrackQuality = quality
        val current = _state.value.currentTrack ?: return
        val currentPos = exoPlayer?.currentPosition ?: _state.value.currentPositionMs
        coroutineScope.launch {
            try {
                userRequestedPlay = true
                isRetryingOrLoading = true
                _state.value = _state.value.copy(isBuffering = true)
                val stream = resolverEngine.resolveTrack(current.copy(audioUrl = ""), quality, forceRefresh = true)
                _state.value = _state.value.copy(activeStream = stream)
                setupAndPlaySource(stream.streamUrl, current, startPositionMs = currentPos)
            } catch (e: Exception) {
                isRetryingOrLoading = false
                Log.w(TAG, "Failed to apply temporary track quality: ${e.message}")
                _state.value = _state.value.copy(isBuffering = false)
            }
        }
    }

    private fun getPreferredAudioQuality(): com.seitharol.data.resolver.AudioQuality {
        return temporaryTrackQuality ?: runCatching {
            settingsManager.state.value.streamingQuality
        }.getOrDefault(com.seitharol.data.resolver.AudioQuality.NORMAL)
    }

    fun release() {
        persistCurrentPlaybackState()
        userRequestedPlay = false
        seekBufferingDebounceJob?.cancel()
        bufferingWatchdogJob?.cancel()
        positionJob?.cancel()
        sleepTimerJob?.cancel()
        runCatching { loudnessEnhancer?.release() }
        loudnessEnhancer = null
        runCatching { equalizer?.release() }
        equalizer = null
        boundAudioSessionId = -1
        try {
            context.unregisterReceiver(telephonyReceiver)
        } catch (_: Throwable) {}
        abandonAudioFocus()
        runCatching { videoExoPlayer?.release() }
        videoExoPlayer = null
        runCatching { exoPlayer?.release() }
        exoPlayer = null
        coroutineScope.cancel()
    }

    companion object {
        @Volatile
        private var movieLookaheadCache: androidx.media3.datasource.cache.SimpleCache? = null

        @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
        private fun getOrCreateMovieLookaheadCache(appContext: Context): androidx.media3.datasource.cache.SimpleCache? {
            movieLookaheadCache?.let { return it }
            return synchronized(AudioPlayerManager::class.java) {
                movieLookaheadCache ?: runCatching {
                    val cacheDir = File(appContext.cacheDir, "movie_lookahead_cache").apply { mkdirs() }
                    val evictor = androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor(140L * 1024L * 1024L)
                    val dbProvider = androidx.media3.database.StandaloneDatabaseProvider(appContext.applicationContext)
                    androidx.media3.datasource.cache.SimpleCache(cacheDir, evictor, dbProvider)
                }.getOrNull()?.also { movieLookaheadCache = it }
            }
        }
    }
}
