package com.example.player

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import android.support.v4.media.MediaMetadataCompat
import android.support.v4.media.session.MediaSessionCompat
import android.support.v4.media.session.PlaybackStateCompat
import android.util.Log
import android.util.LruCache
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import coil.request.ImageRequest
import com.example.MainActivity
import com.example.R
import com.example.data.model.Track
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Crash-proof Foreground Service for background audio playback with synchronized media notification.
 * - Immediately clears Android 11-14 SystemUI MediaSession carousel notification when app is closed & cleared from Recents.
 * - Eliminates 2-second NotificationManager.notify() binder spam on slow phones by letting MediaSessionCompat's
 *   hardware PlaybackStateCompat drive the progress bar smoothly with minimal CPU usage.
 */
class MediaPlaybackService : Service() {

    private val exceptionHandler = CoroutineExceptionHandler { _, throwable ->
        Log.e(TAG, "Uncaught coroutine exception in MediaPlaybackService: ${throwable.message}", throwable)
    }
    private val serviceScope = CoroutineScope(Dispatchers.Main + SupervisorJob() + exceptionHandler)
    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null
    private var lockReleaseJob: Job? = null
    private var artLoadJob: Job? = null
    private var watchdogJob: Job? = null
    private var mediaSession: MediaSessionCompat? = null
    private val artBitmapCache = LruCache<String, Bitmap>(6)
    private var currentArtBitmap: Bitmap? = null
    private var fallbackLogoBitmap: Bitmap? = null
    private var currentTrackIdForArt: String? = null
    private var lastLoadedArtUrl: String? = null
    @Volatile private var isTerminating = false
    @Volatile private var isInForeground = false

    companion object {
        private const val TAG = "MediaPlaybackService"
        const val CHANNEL_ID = "seitharol_playback_channel"
        const val NOTIFICATION_ID = 1001
        const val SLEEP_TIMER_NOTIF_ID = 2002

        const val ACTION_PLAY_PAUSE = "com.example.ACTION_PLAY_PAUSE"
        const val ACTION_PREV = "com.example.ACTION_PREV"
        const val ACTION_NEXT = "com.example.ACTION_NEXT"
        const val ACTION_STOP = "com.example.ACTION_STOP"
        const val ACTION_SLEEP_TIMER_TOGGLE = "com.example.ACTION_SLEEP_TIMER_TOGGLE"
        const val ACTION_SLEEP_TIMER_CANCEL = "com.example.ACTION_SLEEP_TIMER_CANCEL"

        var playerManager: AudioPlayerManager? = null
        @Volatile var isRunning: Boolean = false
        @Volatile var isAppClosing: Boolean = false
        @Volatile private var activeInstance: MediaPlaybackService? = null

        fun trimMemory() {
            runCatching {
                activeInstance?.artBitmapCache?.evictAll()
            }
        }

        fun startService(context: Context) {
            if (isAppClosing || isRunning) return
            val appCtx = context.applicationContext
            val intent = Intent(appCtx, MediaPlaybackService::class.java)
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    appCtx.startForegroundService(intent)
                } else {
                    appCtx.startService(intent)
                }
            } catch (e: Throwable) {
                Log.w(TAG, "Unable to start MediaPlaybackService from background: ${e.message}")
            }
        }

        fun stopService(context: Context, fromAppCleared: Boolean = false) {
            if (fromAppCleared) {
                isAppClosing = true
            }
            isRunning = false
            val appCtx = context.applicationContext
            runCatching {
                activeInstance?.isTerminating = true
                activeInstance?.serviceScope?.cancel()
                activeInstance?.stopAndRemoveNotification()
            }
            try {
                val nm = appCtx.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
                nm?.cancel(NOTIFICATION_ID)
                nm?.cancelAll()
                appCtx.stopService(Intent(appCtx, MediaPlaybackService::class.java))
            } catch (_: Throwable) {
            }
        }
    }

    private fun resolveConsistentSmallIcon(): Int {
        return R.drawable.ic_stat_music_note
    }

    private fun getOrDecodeAppLogoBitmap(): Bitmap? {
        fallbackLogoBitmap?.let { return it }
        return runCatching {
            val opts = BitmapFactory.Options().apply {
                inPreferredConfig = Bitmap.Config.RGB_565
            }
            BitmapFactory.decodeResource(resources, R.drawable.ic_splash_logo, opts) ?: run {
                val drawable = ContextCompat.getDrawable(this, R.drawable.ic_splash_logo) ?: return@run null
                val bmp = Bitmap.createBitmap(128, 128, Bitmap.Config.RGB_565)
                val canvas = Canvas(bmp)
                drawable.setBounds(0, 0, canvas.width, canvas.height)
                drawable.draw(canvas)
                bmp
            }
        }.getOrNull()?.also { fallbackLogoBitmap = it }
    }

    private fun acquireWakeAndWifiLocks() {
        lockReleaseJob?.cancel()
        try {
            if (wakeLock?.isHeld != true) {
                wakeLock?.acquire(6 * 60 * 60 * 1000L)
            }
            if (wifiLock?.isHeld != true) {
                wifiLock?.acquire()
            }
        } catch (_: Throwable) {}
    }

    override fun onCreate() {
        super.onCreate()
        if (isAppClosing) {
            stopAndRemoveNotification()
            return
        }
        activeInstance = this
        isRunning = true
        isTerminating = false
        createNotificationChannel()
        ensureMediaSessionInitialized()

        if (playerManager == null) {
            playerManager = (application as? com.example.CascadeApplication)?.audioPlayerManager
        }

        val powerManager = getSystemService(Context.POWER_SERVICE) as? PowerManager
        wakeLock = try {
            powerManager?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Seitharol::PlaybackWakeLock")?.apply {
                setReferenceCounted(false)
            }
        } catch (t: Throwable) {
            null
        }

        val wifiManager = applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
        wifiLock = try {
            val lockMode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                WifiManager.WIFI_MODE_FULL_LOW_LATENCY
            } else {
                @Suppress("DEPRECATION")
                WifiManager.WIFI_MODE_FULL_HIGH_PERF
            }
            wifiManager?.createWifiLock(lockMode, "Seitharol::PlaybackWifiLock")?.apply {
                setReferenceCounted(false)
            }
        } catch (t: Throwable) {
            null
        }

        startForegroundSynchronously()

        serviceScope.launch {
            val manager = playerManager ?: (application as? com.example.CascadeApplication)?.audioPlayerManager
            var lastNotifiedTrackId: String? = null
            var lastNotifiedPlaying: Boolean? = null
            var lastNotifiedBuffering: Boolean? = null
            var lastNotifiedDurationBucket: Long = -1L
            var lastExpectedPositionSec: Long = -1L
            var lastStateTimestampMs: Long = 0L

            manager?.state
                ?.collect { state ->
                    if (isTerminating || isAppClosing) return@collect
                    val track = state.currentTrack
                    val activePlayback = state.isPlaying || state.isBuffering
                    if (track != null) {
                        if (activePlayback) {
                            acquireWakeAndWifiLocks()
                        } else {
                            lockReleaseJob?.cancel()
                            lockReleaseJob = serviceScope.launch {
                                delay(90_000L)
                                val stillPaused = !(playerManager?.state?.value?.let { it.isPlaying || it.isBuffering } ?: false)
                                if (stillPaused) {
                                    releaseWakeAndWifiLocks()
                                }
                            }
                        }
                        val nowMs = SystemClock.elapsedRealtime()
                        val durBucket = (state.durationMs.takeIf { it > 0L } ?: track.durationMs) / 1000L
                        val posSec = state.currentPositionMs.coerceAtLeast(0L) / 1000L
                        val elapsedSec = if (lastStateTimestampMs > 0L) ((nowMs - lastStateTimestampMs) / 1000L).coerceAtLeast(0L) else 0L
                        val predictedSec = if (lastNotifiedPlaying == true) lastExpectedPositionSec + elapsedSec else lastExpectedPositionSec
                        // Only treat as a seek jump if the position jumped by >= 5 seconds away from natural playback progression!
                        val userSeekJumped = lastExpectedPositionSec >= 0L && kotlin.math.abs(posSec - predictedSec) >= 5L

                        val stateChanged = lastNotifiedTrackId != track.id ||
                            lastNotifiedPlaying != state.isPlaying ||
                            lastNotifiedBuffering != state.isBuffering ||
                            lastNotifiedDurationBucket != durBucket ||
                            userSeekJumped

                        if (stateChanged) {
                            lastNotifiedTrackId = track.id
                            lastNotifiedPlaying = state.isPlaying
                            lastNotifiedBuffering = state.isBuffering
                            lastNotifiedDurationBucket = durBucket
                            lastExpectedPositionSec = posSec
                            lastStateTimestampMs = nowMs
                            syncMediaSessionState(track, state.isPlaying, state.isBuffering)
                            loadArtAndNotify(track, state.isPlaying, state.isBuffering)
                            runCatching { com.seitharol.widgets.SeitharolWidgetUpdater.requestAllWidgetsUpdate(this@MediaPlaybackService, state) }
                        }
                        syncSleepTimerNotification(state.sleepTimerRemainingMs, state.sleepTimerPaused)
                    } else {
                        syncSleepTimerNotification(0L, false)
                        runCatching { com.seitharol.widgets.SeitharolWidgetUpdater.requestAllWidgetsUpdate(this@MediaPlaybackService, state) }
                        lockReleaseJob?.cancel()
                        stopAndRemoveNotification()
                    }
                }
        }

        // Background watchdog: keeps notification state 100% synchronized with ExoPlayer hardware state
        // and recovers from slow-phone background network/decoder stalls
        watchdogJob = serviceScope.launch {
            while (isActive && !isTerminating && !isAppClosing) {
                delay(2500L)
                if (isTerminating || isAppClosing) break
                val mgr = playerManager ?: (application as? com.example.CascadeApplication)?.audioPlayerManager
                mgr?.verifyAndSyncBackgroundPlayback()
            }
        }
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        runCatching { artBitmapCache.evictAll() }
    }

    override fun onLowMemory() {
        super.onLowMemory()
        runCatching { artBitmapCache.evictAll() }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (isTerminating || isAppClosing || intent?.action == ACTION_STOP) {
            if (intent?.action == ACTION_STOP) {
                playerManager?.pause()
            }
            stopAndRemoveNotification()
            return START_NOT_STICKY
        }
        isRunning = true
        isTerminating = false
        createNotificationChannel()
        if (playerManager == null) {
            playerManager = (application as? com.example.CascadeApplication)?.audioPlayerManager
        }
        playerManager?.ensurePlayerInitialized()

        when (intent?.action) {
            ACTION_PLAY_PAUSE -> {
                acquireWakeAndWifiLocks()
                playerManager?.togglePlayPause()
            }
            ACTION_PREV -> {
                acquireWakeAndWifiLocks()
                playerManager?.previous()
            }
            ACTION_NEXT -> {
                acquireWakeAndWifiLocks()
                playerManager?.next()
            }
            ACTION_SLEEP_TIMER_TOGGLE -> {
                playerManager?.toggleSleepTimerPause()
            }
            ACTION_SLEEP_TIMER_CANCEL -> {
                playerManager?.cancelSleepTimer()
            }
            else -> {
                startForegroundSynchronously()
            }
        }

        if (!isInForeground && !isTerminating && !isAppClosing) {
            startForegroundSynchronously()
        }
        return START_NOT_STICKY
    }

    private fun promoteOrNotifySafely(notification: Notification) {
        if (isTerminating || isAppClosing) return
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                ServiceCompat.startForeground(
                    this,
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
                )
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
            isInForeground = true
            return
        } catch (_: Throwable) {
            try {
                startForeground(NOTIFICATION_ID, notification)
                isInForeground = true
                return
            } catch (e2: Throwable) {
                Log.w(TAG, "Foreground promotion fallback to notify: ${e2.message}")
            }
        }
        if (!isTerminating && !isAppClosing) {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            runCatching {
                nm?.notify(NOTIFICATION_ID, notification)
            }
        }
    }

    private fun startForegroundSynchronously() {
        if (isTerminating || isAppClosing) return
        try {
            val currentTrack = playerManager?.state?.value?.currentTrack
            val isPlaying = playerManager?.state?.value?.isPlaying ?: false
            val isBuffering = playerManager?.state?.value?.isBuffering ?: false

            if (currentTrack != null) {
                val notification = buildMediaNotification(currentTrack, isPlaying, isBuffering)
                promoteOrNotifySafely(notification)
                return
            }

            val openAppIntent = Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
                putExtra("FROM_NOTIFICATION", true)
            }
            val openPendingIntent = PendingIntent.getActivity(
                this, 0, openAppIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            val notification = NotificationCompat.Builder(this, CHANNEL_ID)
                .setSmallIcon(resolveConsistentSmallIcon())
                .setContentTitle("Seitharol")
                .setContentText(if (isBuffering) "Loading track..." else "Ready to play")
                .setLargeIcon(getOrDecodeAppLogoBitmap())
                .setContentIntent(openPendingIntent)
                .setOnlyAlertOnce(true)
                .setSilent(true)
                .setOngoing(isPlaying)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .build()

            promoteOrNotifySafely(notification)
        } catch (t: Throwable) {
            Log.e(TAG, "Failed startForegroundSynchronously: ${t.message}", t)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private suspend fun fetchTrackArtBitmap(artUrl: String): Bitmap? = withContext(Dispatchers.IO) {
        try {
            val loader = coil.Coil.imageLoader(this@MediaPlaybackService)
            val request = ImageRequest.Builder(this@MediaPlaybackService)
                .data(artUrl)
                .size(128, 128)
                .allowHardware(false)
                .allowRgb565(true)
                .bitmapConfig(Bitmap.Config.RGB_565)
                .build()
            val result = loader.execute(request).drawable
            (result as? BitmapDrawable)?.bitmap
        } catch (_: Throwable) {
            null
        }
    }

    private fun loadArtAndNotify(track: Track, isPlaying: Boolean, isBuffering: Boolean) {
        if (isTerminating || isAppClosing) return

        val cached = (if (track.id.isNotBlank()) artBitmapCache.get(track.id) else null)
            ?: (if (track.artUrl.isNotBlank()) artBitmapCache.get(track.artUrl) else null)
            ?: (if (currentTrackIdForArt == track.id) currentArtBitmap else null)

        if (cached != null) {
            if (track.id.isNotBlank()) artBitmapCache.put(track.id, cached)
            if (track.artUrl.isNotBlank()) artBitmapCache.put(track.artUrl, cached)
            currentArtBitmap = cached
            currentTrackIdForArt = track.id
            lastLoadedArtUrl = track.artUrl
            updateNotification(track, isPlaying, isBuffering)
            return
        }

        if (currentTrackIdForArt != track.id) {
            currentArtBitmap = null
            currentTrackIdForArt = track.id
            lastLoadedArtUrl = null
        }

        if (track.artUrl.isBlank()) {
            updateNotification(track, isPlaying, isBuffering)
            return
        }

        lastLoadedArtUrl = track.artUrl
        artLoadJob?.cancel()
        artLoadJob = serviceScope.launch {
            if (isTerminating || isAppClosing) return@launch
            val fastBitmap = withTimeoutOrNull(320L) {
                fetchTrackArtBitmap(track.artUrl)
            }
            if (fastBitmap != null) {
                if (track.id.isNotBlank()) artBitmapCache.put(track.id, fastBitmap)
                if (track.artUrl.isNotBlank()) artBitmapCache.put(track.artUrl, fastBitmap)
                val latest = playerManager?.state?.value
                val latestTrack = latest?.currentTrack ?: track
                if (!isTerminating && !isAppClosing && latestTrack.id == track.id) {
                    currentArtBitmap = fastBitmap
                    currentTrackIdForArt = track.id
                    updateNotification(latestTrack, latest?.isPlaying ?: isPlaying, latest?.isBuffering ?: isBuffering)
                }
                return@launch
            }

            updateNotification(track, isPlaying, isBuffering)
            val slowBitmap = fetchTrackArtBitmap(track.artUrl)
            if (slowBitmap != null) {
                if (track.id.isNotBlank()) artBitmapCache.put(track.id, slowBitmap)
                if (track.artUrl.isNotBlank()) artBitmapCache.put(track.artUrl, slowBitmap)
                val latest = playerManager?.state?.value
                val latestTrack = latest?.currentTrack ?: track
                if (!isTerminating && !isAppClosing && latestTrack.id == track.id) {
                    currentArtBitmap = slowBitmap
                    currentTrackIdForArt = track.id
                    updateNotification(latestTrack, latest?.isPlaying ?: isPlaying, latest?.isBuffering ?: isBuffering)
                }
            }
        }
    }

    private fun buildMediaNotification(track: Track, isPlaying: Boolean, isBuffering: Boolean): Notification {
        val openAppIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra("FROM_NOTIFICATION", true)
        }
        val openPendingIntent = PendingIntent.getActivity(
            this, 0, openAppIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val prevIntent = Intent(this, MediaPlaybackService::class.java).apply { action = ACTION_PREV }
        val prevPending = PendingIntent.getService(
            this, 1, prevIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val playPauseIntent = Intent(this, MediaPlaybackService::class.java).apply { action = ACTION_PLAY_PAUSE }
        val playPausePending = PendingIntent.getService(
            this, 2, playPauseIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val nextIntent = Intent(this, MediaPlaybackService::class.java).apply { action = ACTION_NEXT }
        val nextPending = PendingIntent.getService(
            this, 3, nextIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val stopIntent = Intent(this, MediaPlaybackService::class.java).apply { action = ACTION_STOP }
        val stopPending = PendingIntent.getService(
            this, 4, stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val playPauseIcon = if (isPlaying) R.drawable.ic_pause else R.drawable.ic_play
        val playPauseTitle = if (isPlaying) "Pause" else "Play"

        val art = (if (track.id.isNotBlank()) artBitmapCache.get(track.id) else null)
            ?: (if (track.artUrl.isNotBlank()) artBitmapCache.get(track.artUrl) else null)
            ?: (if (currentTrackIdForArt == track.id) currentArtBitmap else null)
            ?: getOrDecodeAppLogoBitmap()

        ensureMediaSessionInitialized()
        syncMediaSessionState(track, isPlaying, isBuffering, art)

        val mediaStyle = androidx.media.app.NotificationCompat.MediaStyle()
            .setShowActionsInCompactView(0, 1, 2)
        mediaSession?.sessionToken?.let { token ->
            mediaStyle.setMediaSession(token)
        }

        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(resolveConsistentSmallIcon())
            .setContentTitle(track.title)
            .setContentText(track.artist)
            .setSubText(
                when {
                    isPlaying && track.isDownloaded -> "Offline • Playing"
                    isPlaying -> "Playing"
                    isBuffering -> "Loading..."
                    track.isDownloaded -> "Offline • Paused"
                    else -> "Paused"
                }
            )
            .setColor(0xFF850101.toInt())
            .setColorized(true)
            .setContentIntent(openPendingIntent)
            .setDeleteIntent(stopPending)
            .setOngoing(isPlaying)
            .setAutoCancel(!isPlaying)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setShowWhen(false)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .addAction(R.drawable.ic_skip_previous, "Previous", prevPending)
            .addAction(playPauseIcon, playPauseTitle, playPausePending)
            .addAction(R.drawable.ic_skip_next, "Next", nextPending)
            .setStyle(mediaStyle)

        if (art != null) {
            builder.setLargeIcon(art)
        }

        return builder.build()
    }

    private fun updateNotification(track: Track, isPlaying: Boolean, isBuffering: Boolean) {
        if (isTerminating || isAppClosing) return
        try {
            val notification = buildMediaNotification(track, isPlaying, isBuffering)
            promoteOrNotifySafely(notification)
        } catch (e: Throwable) {
            Log.e(TAG, "updateNotification failed: ${e.message}", e)
        }
    }

    private fun formatSleepCountdown(remainingMs: Long): String {
        val totalSec = ((remainingMs.coerceAtLeast(0L) + 999L) / 1000L)
        val h = totalSec / 3600L
        val m = (totalSec % 3600L) / 60L
        val s = totalSec % 60L
        return if (h > 0L) String.format(java.util.Locale.US, "%d:%02d:%02d", h, m, s)
        else String.format(java.util.Locale.US, "%02d:%02d", m, s)
    }

    private fun syncSleepTimerNotification(remainingMs: Long, isPaused: Boolean) {
        if (isTerminating || isAppClosing) return
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        if (remainingMs <= 0L) {
            nm.cancel(SLEEP_TIMER_NOTIF_ID)
            return
        }
        val toggleIntent = Intent(this, MediaPlaybackService::class.java).apply { action = ACTION_SLEEP_TIMER_TOGGLE }
        val togglePending = PendingIntent.getService(
            this, 10, toggleIntent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val cancelIntent = Intent(this, MediaPlaybackService::class.java).apply { action = ACTION_SLEEP_TIMER_CANCEL }
        val cancelPending = PendingIntent.getService(
            this, 11, cancelIntent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val openPending = PendingIntent.getActivity(
            this, 12, openIntent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val timeText = formatSleepCountdown(remainingMs)
        val notif = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(resolveConsistentSmallIcon())
            .setContentTitle(if (isPaused) "Sleep timer paused ($timeText)" else "Sleep timer • $timeText")
            .setContentText(if (isPaused) "Tap Resume to continue countdown" else "Playback stops automatically in $timeText")
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setShowWhen(!isPaused)
            .setUsesChronometer(!isPaused)
            .setChronometerCountDown(!isPaused)
            .setWhen(System.currentTimeMillis() + remainingMs)
            .setContentIntent(openPending)
            .addAction(
                if (isPaused) R.drawable.ic_play else R.drawable.ic_pause,
                if (isPaused) "Resume" else "Pause",
                togglePending
            )
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Cancel", cancelPending)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
        runCatching { nm.notify(SLEEP_TIMER_NOTIF_ID, notif) }
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Seitharol Playback",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Controls and information for currently playing audio"
                setShowBadge(false)
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            }
            val manager = getSystemService(NotificationManager::class.java)
            manager?.createNotificationChannel(channel)
        }
    }

    private fun ensureMediaSessionInitialized() {
        if (mediaSession != null || isTerminating || isAppClosing) return
        runCatching {
            val openAppIntent = Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
                putExtra("FROM_NOTIFICATION", true)
            }
            val sessionActivityPending = PendingIntent.getActivity(
                this, 0, openAppIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            mediaSession = MediaSessionCompat(this, "SeitharolMediaSession").apply {
                setSessionActivity(sessionActivityPending)
                setCallback(object : MediaSessionCompat.Callback() {
                    override fun onPlay() {
                        acquireWakeAndWifiLocks()
                        val mgr = playerManager ?: (application as? com.example.CascadeApplication)?.audioPlayerManager
                        if (mgr?.state?.value?.isPlaying != true) {
                            mgr?.togglePlayPause()
                        }
                    }

                    override fun onPause() {
                        val mgr = playerManager ?: (application as? com.example.CascadeApplication)?.audioPlayerManager
                        mgr?.pause()
                    }

                    override fun onSkipToNext() {
                        acquireWakeAndWifiLocks()
                        val mgr = playerManager ?: (application as? com.example.CascadeApplication)?.audioPlayerManager
                        mgr?.next()
                    }

                    override fun onSkipToPrevious() {
                        acquireWakeAndWifiLocks()
                        val mgr = playerManager ?: (application as? com.example.CascadeApplication)?.audioPlayerManager
                        mgr?.previous()
                    }

                    override fun onSeekTo(pos: Long) {
                        val mgr = playerManager ?: (application as? com.example.CascadeApplication)?.audioPlayerManager
                        val targetMs = pos.coerceAtLeast(0L)
                        mgr?.seekTo(targetMs)
                        val latestState = mgr?.state?.value
                        val latestTrack = latestState?.currentTrack
                        if (latestTrack != null) {
                            syncMediaSessionState(
                                track = latestTrack,
                                isPlaying = latestState.isPlaying,
                                isBuffering = false,
                                overridePositionMs = targetMs
                            )
                            updateNotification(latestTrack, latestState.isPlaying, false)
                        }
                    }

                    override fun onStop() {
                        val mgr = playerManager ?: (application as? com.example.CascadeApplication)?.audioPlayerManager
                        mgr?.pause()
                        stopAndRemoveNotification()
                    }
                })
                isActive = true
            }
        }.onFailure { e ->
            Log.w(TAG, "Failed to initialize MediaSessionCompat: ${e.message}")
        }
    }

    private fun syncMediaSessionState(
        track: Track,
        isPlaying: Boolean,
        isBuffering: Boolean,
        artBitmap: Bitmap? = null,
        overridePositionMs: Long? = null
    ) {
        if (isTerminating || isAppClosing) return
        val session = mediaSession ?: return
        runCatching {
            val pState = playerManager?.state?.value
            val durationMs = (pState?.durationMs?.takeIf { it > 0L } ?: track.durationMs.takeIf { it > 0L } ?: 210_000L).coerceAtLeast(1000L)
            val positionMs = (overridePositionMs ?: pState?.currentPositionMs ?: 0L).coerceIn(0L, durationMs)
            val speed = if (isPlaying && !isBuffering) (pState?.playbackSpeed ?: 1f).coerceIn(0.25f, 3f) else 0f

            val art = artBitmap
                ?: (if (track.id.isNotBlank()) artBitmapCache.get(track.id) else null)
                ?: (if (track.artUrl.isNotBlank()) artBitmapCache.get(track.artUrl) else null)
                ?: (if (currentTrackIdForArt == track.id) currentArtBitmap else null)
                ?: getOrDecodeAppLogoBitmap()

            val metaBuilder = MediaMetadataCompat.Builder()
                .putString(MediaMetadataCompat.METADATA_KEY_MEDIA_ID, track.id)
                .putString(MediaMetadataCompat.METADATA_KEY_TITLE, track.title)
                .putString(MediaMetadataCompat.METADATA_KEY_ARTIST, track.artist)
                .putString(MediaMetadataCompat.METADATA_KEY_ALBUM, track.album.ifBlank { "Seitharol" })
                .putLong(MediaMetadataCompat.METADATA_KEY_DURATION, durationMs)
            if (art != null) {
                metaBuilder.putBitmap(MediaMetadataCompat.METADATA_KEY_ALBUM_ART, art)
                metaBuilder.putBitmap(MediaMetadataCompat.METADATA_KEY_DISPLAY_ICON, art)
            }
            session.setMetadata(metaBuilder.build())

            val pbStateCode = when {
                isBuffering && !isPlaying -> PlaybackStateCompat.STATE_BUFFERING
                isPlaying -> PlaybackStateCompat.STATE_PLAYING
                else -> PlaybackStateCompat.STATE_PAUSED
            }
            val actions = PlaybackStateCompat.ACTION_PLAY or
                PlaybackStateCompat.ACTION_PAUSE or
                PlaybackStateCompat.ACTION_PLAY_PAUSE or
                PlaybackStateCompat.ACTION_SKIP_TO_PREVIOUS or
                PlaybackStateCompat.ACTION_SKIP_TO_NEXT or
                PlaybackStateCompat.ACTION_SEEK_TO or
                PlaybackStateCompat.ACTION_STOP

            val playbackState = PlaybackStateCompat.Builder()
                .setActions(actions)
                .setState(pbStateCode, positionMs, speed, SystemClock.elapsedRealtime())
                .build()
            session.setPlaybackState(playbackState)
            if (!session.isActive) {
                session.isActive = true
            }
        }.onFailure { e ->
            Log.w(TAG, "syncMediaSessionState error: ${e.message}")
        }
    }

    private fun releaseWakeAndWifiLocks() {
        runCatching {
            if (wakeLock?.isHeld == true) wakeLock?.release()
        }
        runCatching {
            if (wifiLock?.isHeld == true) wifiLock?.release()
        }
    }

    private fun stopAndRemoveNotification() {
        isTerminating = true
        isRunning = false
        isInForeground = false
        lockReleaseJob?.cancel()
        artLoadJob?.cancel()
        watchdogJob?.cancel()
        releaseWakeAndWifiLocks()
        // CRITICAL FOR ANDROID 11-14 MEDIA CAROUSEL:
        // Explicitly set STATE_NONE with 0 actions and null metadata BEFORE releasing MediaSessionCompat,
        // otherwise Android SystemUI retains a sticky media notification card after the app is swiped away!
        runCatching {
            mediaSession?.let { session ->
                val clearedState = PlaybackStateCompat.Builder()
                    .setActions(0L)
                    .setState(PlaybackStateCompat.STATE_NONE, 0L, 0f, SystemClock.elapsedRealtime())
                    .build()
                session.setPlaybackState(clearedState)
                session.setMetadata(null)
                session.isActive = false
                session.release()
            }
            mediaSession = null
        }
        runCatching {
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        }
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                stopForeground(STOP_FOREGROUND_REMOVE)
            } else {
                @Suppress("DEPRECATION")
                stopForeground(true)
            }
        }
        runCatching {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            nm?.cancel(NOTIFICATION_ID)
            nm?.cancelAll()
        }
        runCatching {
            stopSelf()
        }
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        isAppClosing = true
        isTerminating = true
        isRunning = false
        lockReleaseJob?.cancel()
        artLoadJob?.cancel()
        watchdogJob?.cancel()
        serviceScope.cancel()
        stopAndRemoveNotification()
        runCatching {
            val mgr = playerManager ?: (application as? com.example.CascadeApplication)?.audioPlayerManager
            mgr?.onAppClearedFromRecents()
            com.seitharol.player.AudioPlayerManager.stopActivePreviewIfAny()
        }
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        isTerminating = true
        isRunning = false
        if (activeInstance === this) activeInstance = null
        lockReleaseJob?.cancel()
        artLoadJob?.cancel()
        watchdogJob?.cancel()
        serviceScope.cancel()
        stopAndRemoveNotification()
        super.onDestroy()
    }
}
