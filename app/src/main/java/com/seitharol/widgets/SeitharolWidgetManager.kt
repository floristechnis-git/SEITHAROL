package com.seitharol.widgets

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.BitmapDrawable
import android.os.Build
import android.view.View
import android.widget.RemoteViews
import coil.Coil
import coil.request.ImageRequest
import coil.request.SuccessResult
import com.example.CascadeApplication
import com.example.MainActivity
import com.example.R
import com.example.data.model.Track
import com.example.player.MediaPlaybackService
import com.example.player.PlayerState
import com.example.player.RepeatMode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap

enum class SeitharolWidgetType(
    val layoutResId: Int,
    val title: String,
    val subtitle: String
) {
    CAPSULE(R.layout.widget_capsule_player, "Capsule player widget", "Quick controls for instant play and pause"),
    MEDIUM(R.layout.widget_medium_player, "Medium player widget", "Use essential controls and tap to play instantly"),
    SEARCH_PLAY(R.layout.widget_search_play, "Search and play", "Search music, videos & movies and start playback"),
    DAILY_RECOMMENDATION(R.layout.widget_daily_recommendation, "Recommendations", "Daily curated picks ready for you"),
    RECOMMENDED_PLAYER(R.layout.widget_recommended_player, "Recommended player widget", "Quick media shortcuts & curated picks"),
    LARGE_PLAYER(R.layout.widget_large_player, "Large player widget", "Full size with live lyrics & cover art for immersive viewing")
}

object SeitharolWidgetUpdater {

    const val EXTRA_WIDGET_NAV = "WIDGET_NAV"
    const val NAV_SEARCH = "SEARCH"
    const val NAV_LIBRARY = "LIBRARY"
    const val NAV_VIDEOS = "VIDEOS"
    const val NAV_HISTORY = "HISTORY"
    const val NAV_LIKED = "LIKED"
    const val NAV_PLAYER = "PLAYER"

    const val ACTION_WIDGET_TOGGLE_LIKE = "com.seitharol.widget.ACTION_TOGGLE_LIKE"
    const val ACTION_WIDGET_CYCLE_REPEAT = "com.seitharol.widget.ACTION_CYCLE_REPEAT"
    const val ACTION_WIDGET_DAILY_PLAY = "com.seitharol.widget.ACTION_DAILY_PLAY"

    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val bitmapCache = ConcurrentHashMap<String, Bitmap>()

    fun requestPinWidget(context: Context, providerClass: Class<out AppWidgetProvider>): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return false
        val mgr = AppWidgetManager.getInstance(context)
        if (!mgr.isRequestPinAppWidgetSupported) return false
        return runCatching {
            val provider = ComponentName(context, providerClass)
            mgr.requestPinAppWidget(provider, null, null)
        }.getOrDefault(false)
    }

    fun requestAllWidgetsUpdate(context: Context, playerState: PlayerState? = null) {
        val appCtx = context.applicationContext
        val mgr = AppWidgetManager.getInstance(appCtx)
        val snapshot = playerState ?: readFallbackSnapshot(appCtx)

        val providers = listOf(
            SeitharolWidgetType.CAPSULE to CapsulePlayerWidgetProvider::class.java,
            SeitharolWidgetType.MEDIUM to MediumPlayerWidgetProvider::class.java,
            SeitharolWidgetType.SEARCH_PLAY to SearchPlayWidgetProvider::class.java,
            SeitharolWidgetType.DAILY_RECOMMENDATION to DailyRecommendationWidgetProvider::class.java,
            SeitharolWidgetType.RECOMMENDED_PLAYER to RecommendedPlayerWidgetProvider::class.java,
            SeitharolWidgetType.LARGE_PLAYER to LargePlayerWidgetProvider::class.java
        )

        val activeTargets = providers.mapNotNull { (type, cls) ->
            val ids = runCatching { mgr.getAppWidgetIds(ComponentName(appCtx, cls)) }.getOrNull() ?: IntArray(0)
            if (ids.isNotEmpty()) Triple(type, cls, ids) else null
        }
        if (activeTargets.isEmpty()) return

        scope.launch {
            val artUrl = snapshot.currentTrack?.artUrl.orEmpty()
            val artBitmap = if (artUrl.isNotBlank()) loadScaledBitmap(appCtx, artUrl) else null
            activeTargets.forEach { (type, _, ids) ->
                val views = buildRemoteViews(appCtx, type, snapshot, artBitmap)
                runCatching { mgr.updateAppWidget(ids, views) }
            }
        }
    }

    fun updateSingleProviderIds(
        context: Context,
        manager: AppWidgetManager,
        widgetIds: IntArray,
        type: SeitharolWidgetType
    ) {
        if (widgetIds.isEmpty()) return
        val appCtx = context.applicationContext
        val playerState = (appCtx as? CascadeApplication)?.audioPlayerManager?.state?.value
            ?: readFallbackSnapshot(appCtx)
        // Push immediate fast update first, then refine art async
        val fastViews = buildRemoteViews(appCtx, type, playerState, bitmapCache[playerState.currentTrack?.artUrl.orEmpty()])
        runCatching { manager.updateAppWidget(widgetIds, fastViews) }

        val artUrl = playerState.currentTrack?.artUrl.orEmpty()
        if (artUrl.isNotBlank() && !bitmapCache.containsKey(artUrl)) {
            scope.launch {
                val bmp = loadScaledBitmap(appCtx, artUrl)
                if (bmp != null) {
                    val refinedViews = buildRemoteViews(appCtx, type, playerState, bmp)
                    runCatching { manager.updateAppWidget(widgetIds, refinedViews) }
                }
            }
        }
    }

    private fun buildRemoteViews(
        context: Context,
        type: SeitharolWidgetType,
        state: PlayerState,
        rawArt: Bitmap?
    ): RemoteViews {
        val views = RemoteViews(context.packageName, type.layoutResId)
        val track = state.currentTrack
        val displayTitle = track?.title?.takeIf { it.isNotBlank() } ?: "Seitharol"
        val displaySubtitle = when {
            track == null -> "Tap to play music, videos or movies"
            track.isVideoTrack -> "${track.artist} • Video"
            else -> track.artist.ifBlank { "Seitharol Media" }
        }

        val isLiked = track?.isLiked == true
        val playIcon = if (state.isPlaying) R.drawable.ic_pause else R.drawable.ic_play
        val likeIcon = if (isLiked) R.drawable.ic_widget_star_filled else R.drawable.ic_widget_star_outline

        if (type == SeitharolWidgetType.CAPSULE || type == SeitharolWidgetType.DAILY_RECOMMENDATION) {
            rawArt?.let { views.setImageViewBitmap(R.id.widget_art, clipBitmapCircular(it)) }
                ?: views.setImageViewResource(R.id.widget_art, R.drawable.ic_splash_logo)
        } else {
            val radiusPx = if (track?.isVideoTrack == true) 0f else 28f
            rawArt?.let { views.setImageViewBitmap(R.id.widget_art, clipBitmapRounded(it, radiusPx)) }
                ?: views.setImageViewResource(R.id.widget_art, R.drawable.ic_splash_logo)
        }

        if (type != SeitharolWidgetType.DAILY_RECOMMENDATION) {
            views.setTextViewText(R.id.widget_title, displayTitle)
            views.setTextViewText(R.id.widget_subtitle, displaySubtitle)
            views.setImageViewResource(R.id.widget_play_pause, playIcon)
            views.setOnClickPendingIntent(R.id.widget_play_pause, servicePendingIntent(context, MediaPlaybackService.ACTION_PLAY_PAUSE, 101))
            views.setOnClickPendingIntent(R.id.widget_next, servicePendingIntent(context, MediaPlaybackService.ACTION_NEXT, 102))
            views.setOnClickPendingIntent(R.id.widget_root, activityPendingIntent(context, NAV_PLAYER, 200))
        } else {
            views.setTextViewText(R.id.widget_title, "Daily\nRecommendation")
            views.setOnClickPendingIntent(R.id.widget_root, broadcastPendingIntent(context, ACTION_WIDGET_DAILY_PLAY, 150))
        }

        when (type) {
            SeitharolWidgetType.MEDIUM, SeitharolWidgetType.LARGE_PLAYER -> {
                views.setOnClickPendingIntent(R.id.widget_prev, servicePendingIntent(context, MediaPlaybackService.ACTION_PREV, 103))
                views.setOnClickPendingIntent(R.id.widget_repeat, broadcastPendingIntent(context, ACTION_WIDGET_CYCLE_REPEAT, 104))
                views.setImageViewResource(R.id.widget_like, likeIcon)
                views.setOnClickPendingIntent(R.id.widget_like, broadcastPendingIntent(context, ACTION_WIDGET_TOGGLE_LIKE, 105))
                if (state.repeatMode != RepeatMode.OFF) {
                    views.setInt(R.id.widget_repeat, "setColorFilter", 0xFFFF8A65.toInt())
                } else {
                    views.setInt(R.id.widget_repeat, "setColorFilter", 0xCCFFFFFF.toInt())
                }
                if (type == SeitharolWidgetType.LARGE_PLAYER) {
                    val activeLyric = state.lyricLines.getOrNull(state.activeLyricIndex)?.text?.takeIf { it.isNotBlank() }
                    if (activeLyric != null) {
                        views.setViewVisibility(R.id.widget_lyric_line, View.VISIBLE)
                        views.setTextViewText(R.id.widget_lyric_line, activeLyric)
                    } else {
                        views.setViewVisibility(R.id.widget_lyric_line, View.GONE)
                    }
                }
            }
            SeitharolWidgetType.SEARCH_PLAY -> {
                views.setOnClickPendingIntent(R.id.widget_prev, servicePendingIntent(context, MediaPlaybackService.ACTION_PREV, 106))
                views.setOnClickPendingIntent(R.id.widget_search_pill, activityPendingIntent(context, NAV_SEARCH, 201))
            }
            SeitharolWidgetType.RECOMMENDED_PLAYER -> {
                views.setOnClickPendingIntent(R.id.widget_prev, servicePendingIntent(context, MediaPlaybackService.ACTION_PREV, 107))
                views.setOnClickPendingIntent(R.id.widget_tile_library, activityPendingIntent(context, NAV_LIBRARY, 202))
                views.setOnClickPendingIntent(R.id.widget_tile_videos, activityPendingIntent(context, NAV_VIDEOS, 203))
                views.setOnClickPendingIntent(R.id.widget_tile_history, activityPendingIntent(context, NAV_HISTORY, 204))
                views.setOnClickPendingIntent(R.id.widget_tile_liked, activityPendingIntent(context, NAV_LIKED, 205))
            }
            else -> Unit
        }
        return views
    }

    private fun readFallbackSnapshot(context: Context): PlayerState {
        return runCatching {
            val prefs = context.getSharedPreferences("seitharol_playback_state", Context.MODE_PRIVATE)
            val json = prefs.getString("saved_session_json", null) ?: return PlayerState()
            val cur = JSONObject(json).optJSONObject("currentTrack") ?: return PlayerState()
            val t = Track(
                id = cur.optString("id"),
                title = cur.optString("title"),
                artist = cur.optString("artist"),
                album = cur.optString("album"),
                durationMs = cur.optLong("durationMs", 0L),
                artUrl = cur.optString("artUrl"),
                genre = cur.optString("genre"),
                codec = cur.optString("codec"),
                localPath = cur.optString("localPath").ifBlank { null },
                isLiked = cur.optBoolean("isLiked", false),
                isDownloaded = cur.optBoolean("isDownloaded", false)
            )
            PlayerState(currentTrack = t, isPlaying = false)
        }.getOrDefault(PlayerState())
    }

    private suspend fun loadScaledBitmap(context: Context, url: String): Bitmap? {
        bitmapCache[url]?.let { if (!it.isRecycled) return it }
        return runCatching {
            val req = ImageRequest.Builder(context)
                .data(url)
                .size(220, 220)
                .allowHardware(false)
                .build()
            val result = Coil.imageLoader(context).execute(req)
            val bmp = (result as? SuccessResult)?.drawable?.let { (it as? BitmapDrawable)?.bitmap }
            if (bmp != null) {
                if (bitmapCache.size > 12) bitmapCache.clear()
                bitmapCache[url] = bmp
            }
            bmp
        }.getOrNull()
    }

    private fun clipBitmapCircular(source: Bitmap): Bitmap {
        val size = minOf(source.width, source.height).coerceIn(64, 220)
        val out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        val scaled = Bitmap.createScaledBitmap(source, size, size, true)
        paint.shader = BitmapShader(scaled, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
        val r = size / 2f
        canvas.drawCircle(r, r, r, paint)
        return out
    }

    private fun clipBitmapRounded(source: Bitmap, cornerPx: Float): Bitmap {
        val w = source.width.coerceIn(64, 220)
        val h = source.height.coerceIn(64, 220)
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        val scaled = Bitmap.createScaledBitmap(source, w, h, true)
        paint.shader = BitmapShader(scaled, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
        canvas.drawRoundRect(RectF(0f, 0f, w.toFloat(), h.toFloat()), cornerPx, cornerPx, paint)
        return out
    }

    private fun servicePendingIntent(context: Context, actionName: String, requestCode: Int): PendingIntent {
        val intent = Intent(context, MediaPlaybackService::class.java).apply { action = actionName }
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            PendingIntent.getForegroundService(
                context, requestCode, intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        } else {
            PendingIntent.getService(
                context, requestCode, intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }
    }

    private fun broadcastPendingIntent(context: Context, actionName: String, requestCode: Int): PendingIntent {
        val intent = Intent(context, SeitharolWidgetActionReceiver::class.java).apply { action = actionName }
        return PendingIntent.getBroadcast(
            context, requestCode, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun activityPendingIntent(context: Context, navDestination: String, requestCode: Int): PendingIntent {
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_NEW_TASK
            putExtra(EXTRA_WIDGET_NAV, navDestination)
        }
        return PendingIntent.getActivity(
            context, requestCode, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }
}

abstract class BaseSeitharolWidgetProvider(private val type: SeitharolWidgetType) : AppWidgetProvider() {
    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        SeitharolWidgetUpdater.updateSingleProviderIds(context, appWidgetManager, appWidgetIds, type)
    }
}

class CapsulePlayerWidgetProvider : BaseSeitharolWidgetProvider(SeitharolWidgetType.CAPSULE)
class MediumPlayerWidgetProvider : BaseSeitharolWidgetProvider(SeitharolWidgetType.MEDIUM)
class SearchPlayWidgetProvider : BaseSeitharolWidgetProvider(SeitharolWidgetType.SEARCH_PLAY)
class DailyRecommendationWidgetProvider : BaseSeitharolWidgetProvider(SeitharolWidgetType.DAILY_RECOMMENDATION)
class RecommendedPlayerWidgetProvider : BaseSeitharolWidgetProvider(SeitharolWidgetType.RECOMMENDED_PLAYER)
class LargePlayerWidgetProvider : BaseSeitharolWidgetProvider(SeitharolWidgetType.LARGE_PLAYER)

class SeitharolWidgetActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context?, intent: Intent?) {
        val ctx = context?.applicationContext ?: return
        val app = ctx as? CascadeApplication ?: return
        val pm = app.audioPlayerManager
        when (intent?.action) {
            SeitharolWidgetUpdater.ACTION_WIDGET_CYCLE_REPEAT -> {
                pm.cycleRepeatMode()
                SeitharolWidgetUpdater.requestAllWidgetsUpdate(ctx, pm.state.value)
            }
            SeitharolWidgetUpdater.ACTION_WIDGET_TOGGLE_LIKE -> {
                val track = pm.state.value.currentTrack ?: return
                CoroutineScope(Dispatchers.IO).launch {
                    runCatching { app.musicRepository.toggleLike(track) }
                    SeitharolWidgetUpdater.requestAllWidgetsUpdate(ctx, pm.state.value.copy(
                        currentTrack = track.copy(isLiked = !track.isLiked)
                    ))
                }
            }
            SeitharolWidgetUpdater.ACTION_WIDGET_DAILY_PLAY -> {
                val launch = Intent(ctx, MainActivity::class.java).apply {
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
                    putExtra(SeitharolWidgetUpdater.EXTRA_WIDGET_NAV, "DAILY_RECOMMENDATION")
                }
                ctx.startActivity(launch)
            }
        }
    }
}
