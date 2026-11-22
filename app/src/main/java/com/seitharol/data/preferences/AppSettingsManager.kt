package com.seitharol.data.preferences

import android.content.Context
import android.content.SharedPreferences
import com.seitharol.data.resolver.AudioQuality
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class ThemeMode(val label: String) {
    SYSTEM("System Default"),
    DARK("Dark Theme"),
    LIGHT("Light Theme")
}

enum class ThumbnailQuality(val label: String, val description: String) {
    AUTO("Auto (Data Saver on Mobile)", "Adjusts resolution based on Wi-Fi vs Mobile Data"),
    LOW("Low (Data Saver)", "Compact thumbnails — saves up to 75% data"),
    MEDIUM("Balanced (Standard)", "Crisp 320px/500px artwork"),
    HIGH("High Resolution", "Studio HD artwork on all screens")
}

enum class MovieStreamQuality(val label: String, val maxHeight: Int) {
    LOWEST("240p (Lowest • Fastest • Saves Data)", 240),
    LOW("360p (Low)", 360),
    SD("480p SD (Balanced)", 480),
    HD("720p HD", 720),
    FHD("1080p FHD", 1080),
    BEST("Best Available (No Limit)", Int.MAX_VALUE)
}

data class PersistedSettingsState(
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val streamingQuality: AudioQuality = AudioQuality.LOW,
    val downloadQuality: AudioQuality = AudioQuality.LOW,
    val downloadVideoFormat: Boolean = false,
    val thumbnailQuality: ThumbnailQuality = ThumbnailQuality.MEDIUM,
    val eqBandsDb: List<Float> = listOf(0f, 0f, 0f, 0f, 0f),
    val eqEnabled: Boolean = false,
    val sleepTimerMinutes: Int = 0,
    val gaplessPlayback: Boolean = true,
    val audioNormalization: Boolean = false,
    val stopImmediatelyOnNewTrack: Boolean = true,
    val alwaysOnScreenVideo: Boolean = true,
    val alwaysOnScreenMusic: Boolean = false,
    val alwaysPlay: Boolean = false,
    val movieStreamQuality: MovieStreamQuality = MovieStreamQuality.LOWEST
)

class AppSettingsManager(context: Context) {
    private val appContext: Context = context.applicationContext
    private val prefs: SharedPreferences =
        appContext.getSharedPreferences("seitharol_prefs", Context.MODE_PRIVATE)

    private val _state = MutableStateFlow(loadFromPrefs())
    val state: StateFlow<PersistedSettingsState> = _state.asStateFlow()

    // Reactive listener ensures all screens and MainActivity update immediately when any setting changes
    private val preferenceChangeListener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
        _state.value = loadFromPrefs()
    }

    init {
        prefs.registerOnSharedPreferenceChangeListener(preferenceChangeListener)
    }

    private fun loadFromPrefs(): PersistedSettingsState {
        val themeName = prefs.getString(KEY_THEME_MODE, ThemeMode.SYSTEM.name) ?: ThemeMode.SYSTEM.name
        val streamName = prefs.getString(KEY_STREAM_QUALITY, AudioQuality.LOW.name) ?: AudioQuality.LOW.name
        val downloadName = prefs.getString(KEY_DOWNLOAD_QUALITY, AudioQuality.LOW.name) ?: AudioQuality.LOW.name
        val thumbName = prefs.getString(KEY_THUMBNAIL_QUALITY, ThumbnailQuality.MEDIUM.name) ?: ThumbnailQuality.MEDIUM.name
        val bands = (0 until 5).map { idx ->
            prefs.getFloat("${KEY_EQ_BAND_PREFIX}$idx", 0f)
        }
        return PersistedSettingsState(
            themeMode = runCatching { ThemeMode.valueOf(themeName) }.getOrDefault(ThemeMode.SYSTEM),
            streamingQuality = runCatching { AudioQuality.valueOf(streamName) }.getOrDefault(AudioQuality.LOW),
            downloadQuality = runCatching { AudioQuality.valueOf(downloadName) }.getOrDefault(AudioQuality.LOW),
            downloadVideoFormat = prefs.getBoolean(KEY_DOWNLOAD_VIDEO_FORMAT, false),
            thumbnailQuality = runCatching { ThumbnailQuality.valueOf(thumbName) }.getOrDefault(ThumbnailQuality.MEDIUM),
            eqBandsDb = bands,
            eqEnabled = prefs.getBoolean(KEY_EQ_ENABLED, false),
            sleepTimerMinutes = prefs.getInt(KEY_SLEEP_TIMER, 0),
            gaplessPlayback = prefs.getBoolean(KEY_GAPLESS, true),
            audioNormalization = prefs.getBoolean(KEY_NORMALIZATION, false),
            stopImmediatelyOnNewTrack = prefs.getBoolean(KEY_STOP_IMMEDIATELY, true),
            alwaysOnScreenVideo = prefs.getBoolean(KEY_ALWAYS_ON_VIDEO, true),
            alwaysOnScreenMusic = prefs.getBoolean(KEY_ALWAYS_ON_MUSIC, false),
            alwaysPlay = prefs.getBoolean(KEY_ALWAYS_PLAY, false),
            movieStreamQuality = runCatching {
                MovieStreamQuality.valueOf(prefs.getString(KEY_MOVIE_STREAM_QUALITY, MovieStreamQuality.LOWEST.name) ?: MovieStreamQuality.LOWEST.name)
            }.getOrDefault(MovieStreamQuality.LOWEST)
        )
    }

    fun setStopImmediatelyOnNewTrack(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_STOP_IMMEDIATELY, enabled).apply()
        _state.value = _state.value.copy(stopImmediatelyOnNewTrack = enabled)
    }

    fun setAlwaysOnScreenVideo(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_ALWAYS_ON_VIDEO, enabled).apply()
        _state.value = _state.value.copy(alwaysOnScreenVideo = enabled)
    }

    fun setAlwaysOnScreenMusic(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_ALWAYS_ON_MUSIC, enabled).apply()
        _state.value = _state.value.copy(alwaysOnScreenMusic = enabled)
    }

    fun setAlwaysPlay(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_ALWAYS_PLAY, enabled).apply()
        _state.value = _state.value.copy(alwaysPlay = enabled)
    }

    fun setMovieStreamQuality(quality: MovieStreamQuality) {
        prefs.edit().putString(KEY_MOVIE_STREAM_QUALITY, quality.name).apply()
        _state.value = _state.value.copy(movieStreamQuality = quality)
    }

    fun setThemeMode(mode: ThemeMode) {
        prefs.edit().putString(KEY_THEME_MODE, mode.name).apply()
        _state.value = _state.value.copy(themeMode = mode)
        runCatching {
            com.example.data.AppPreferences.getInstance(appContext).setThemeModeDirect(mode.name)
        }
    }

    internal fun setThemeModeFromExternal(mode: ThemeMode) {
        prefs.edit().putString(KEY_THEME_MODE, mode.name).apply()
        _state.value = _state.value.copy(themeMode = mode)
    }

    fun setStreamingQuality(quality: AudioQuality) {
        prefs.edit().putString(KEY_STREAM_QUALITY, quality.name).apply()
        _state.value = _state.value.copy(streamingQuality = quality)
    }

    fun setDownloadQuality(quality: AudioQuality) {
        prefs.edit().putString(KEY_DOWNLOAD_QUALITY, quality.name).apply()
        _state.value = _state.value.copy(downloadQuality = quality)
    }

    fun setDownloadVideoFormat(isVideo: Boolean) {
        prefs.edit().putBoolean(KEY_DOWNLOAD_VIDEO_FORMAT, isVideo).apply()
        _state.value = _state.value.copy(downloadVideoFormat = isVideo)
    }

    fun setThumbnailQuality(quality: ThumbnailQuality) {
        prefs.edit().putString(KEY_THUMBNAIL_QUALITY, quality.name).apply()
        _state.value = _state.value.copy(thumbnailQuality = quality)
    }

    fun setEqBand(bandIndex: Int, gainDb: Float) {
        val clamped = gainDb.coerceIn(-12f, 12f)
        prefs.edit().putFloat("${KEY_EQ_BAND_PREFIX}$bandIndex", clamped).apply()
        val updated = _state.value.eqBandsDb.toMutableList().apply {
            if (bandIndex in indices) this[bandIndex] = clamped
        }
        _state.value = _state.value.copy(eqBandsDb = updated)
    }

    fun resetEqualizer() {
        val editor = prefs.edit()
        for (i in 0 until 5) {
            editor.putFloat("${KEY_EQ_BAND_PREFIX}$i", 0f)
        }
        editor.apply()
        _state.value = _state.value.copy(eqBandsDb = listOf(0f, 0f, 0f, 0f, 0f))
    }

    fun setEqEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_EQ_ENABLED, enabled).apply()
        _state.value = _state.value.copy(eqEnabled = enabled)
    }

    fun setSleepTimer(minutes: Int) {
        prefs.edit().putInt(KEY_SLEEP_TIMER, minutes).apply()
        _state.value = _state.value.copy(sleepTimerMinutes = minutes)
    }

    fun setGaplessPlayback(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_GAPLESS, enabled).apply()
        _state.value = _state.value.copy(gaplessPlayback = enabled)
    }

    fun setAudioNormalization(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_NORMALIZATION, enabled).apply()
        _state.value = _state.value.copy(audioNormalization = enabled)
    }

    companion object {
        private const val KEY_THEME_MODE = "theme_mode"
        private const val KEY_STREAM_QUALITY = "streaming_quality"
        private const val KEY_DOWNLOAD_QUALITY = "download_quality"
        private const val KEY_DOWNLOAD_VIDEO_FORMAT = "download_video_format"
        private const val KEY_THUMBNAIL_QUALITY = "thumbnail_quality"
        private const val KEY_EQ_BAND_PREFIX = "eq_band_"
        private const val KEY_EQ_ENABLED = "eq_enabled"
        private const val KEY_SLEEP_TIMER = "sleep_timer_min"
        private const val KEY_GAPLESS = "gapless_playback"
        private const val KEY_NORMALIZATION = "audio_normalization"
        private const val KEY_STOP_IMMEDIATELY = "stop_immediately_on_new_track"
        private const val KEY_ALWAYS_ON_VIDEO = "always_on_screen_video"
        private const val KEY_ALWAYS_ON_MUSIC = "always_on_screen_music"
        private const val KEY_ALWAYS_PLAY = "always_play_mode"
        private const val KEY_MOVIE_STREAM_QUALITY = "movie_stream_quality"

        @Volatile
        private var INSTANCE: AppSettingsManager? = null

        fun getInstance(context: Context): AppSettingsManager {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: AppSettingsManager(context.applicationContext).also { INSTANCE = it }
            }
        }
    }
}
