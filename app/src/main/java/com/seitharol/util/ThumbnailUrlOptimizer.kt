package com.seitharol.util

import android.content.Context
import android.net.ConnectivityManager
import com.seitharol.data.preferences.ThumbnailQuality

enum class ThumbnailTargetSize(val lowPx: Int, val mediumPx: Int, val highPx: Int) {
    LIST_THUMB(lowPx = 96, mediumPx = 160, highPx = 240),
    CARD_MEDIUM(lowPx = 180, mediumPx = 320, highPx = 500),
    HERO_LARGE(lowPx = 320, mediumPx = 544, highPx = 1000)
}

object ThumbnailUrlOptimizer {

    fun optimize(
        rawUrl: String?,
        quality: ThumbnailQuality = ThumbnailQuality.AUTO,
        targetSize: ThumbnailTargetSize = ThumbnailTargetSize.LIST_THUMB,
        context: Context? = null
    ): String {
        if (rawUrl.isNullOrBlank()) return ""
        val effectiveQuality = when (quality) {
            ThumbnailQuality.AUTO -> if (isMeteredConnection(context)) ThumbnailQuality.LOW else ThumbnailQuality.MEDIUM
            else -> quality
        }

        val targetPx = when (effectiveQuality) {
            ThumbnailQuality.LOW -> targetSize.lowPx
            ThumbnailQuality.MEDIUM -> targetSize.mediumPx
            ThumbnailQuality.HIGH, ThumbnailQuality.AUTO -> targetSize.highPx
        }

        val url = rawUrl.trim().replace("http://", "https://")

        // 1. Google / YouTube Music lh3.googleusercontent.com sizing (=wXXX-hXXX)
        if (url.contains("googleusercontent.com") || url.contains("ggpht.com")) {
            val base = url.substringBefore("=w").substringBefore("=s")
            return "$base=w$targetPx-h$targetPx-l90-rj"
        }

        // 2. YouTube i.ytimg.com video thumbnails (always prefer true 16:9 mqdefault/maxresdefault to avoid 4:3 hqdefault black bars)
        if (url.contains("ytimg.com/vi/")) {
            val targetVariant = when (effectiveQuality) {
                ThumbnailQuality.LOW -> "mqdefault.jpg"     // 320x180 true 16:9, lightweight & no black bars
                ThumbnailQuality.MEDIUM -> "mqdefault.jpg"  // 320x180 true 16:9
                ThumbnailQuality.HIGH, ThumbnailQuality.AUTO -> "mqdefault.jpg"
            }
            return url.replace(Regex("(maxresdefault|sddefault|hqdefault|mqdefault|default)\\.jpg"), targetVariant)
        }

        // 2b. TMDB movie/TV posters & backdrops (never fetch multi-MB /original/ on mobile)
        if (url.contains("image.tmdb.org/t/p/")) {
            val tmdbSize = when (targetSize) {
                ThumbnailTargetSize.LIST_THUMB -> when (effectiveQuality) {
                    ThumbnailQuality.LOW -> "w185"
                    ThumbnailQuality.MEDIUM -> "w342"
                    ThumbnailQuality.HIGH, ThumbnailQuality.AUTO -> "w500"
                }
                ThumbnailTargetSize.CARD_MEDIUM -> when (effectiveQuality) {
                    ThumbnailQuality.LOW -> "w300"
                    ThumbnailQuality.MEDIUM -> "w500"
                    ThumbnailQuality.HIGH, ThumbnailQuality.AUTO -> "w780"
                }
                ThumbnailTargetSize.HERO_LARGE -> when (effectiveQuality) {
                    ThumbnailQuality.LOW -> "w300"
                    ThumbnailQuality.MEDIUM -> "w780"
                    ThumbnailQuality.HIGH, ThumbnailQuality.AUTO -> "w1280"
                }
            }
            return url.replace(Regex("image\\.tmdb\\.org/t/p/(original|w\\d+)/"), "image.tmdb.org/t/p/$tmdbSize/")
        }

        // 3. JioSaavn CDN thumbnails (50x50, 150x150, 500x500)
        if (url.contains("saavncdn.com")) {
            val saavnDim = when {
                targetPx <= 160 -> "150x150"
                else -> "500x500"
            }
            return url.replace(Regex("\\d+x\\d+"), saavnDim)
        }

        // 4. IMDb / Amazon studio posters and backdrops: request only the needed bitmap size.
        if (url.contains("m.media-amazon.com/images/") || url.contains("ia.media-imdb.com/images/")) {
            if (url.contains("._V1_")) {
                val prefix = url.substringBefore("._V1_")
                val extension = url.substringAfterLast('.', "jpg")
                val jpegQuality = when (effectiveQuality) {
                    ThumbnailQuality.LOW -> 60
                    ThumbnailQuality.MEDIUM -> 75
                    ThumbnailQuality.HIGH, ThumbnailQuality.AUTO -> 85
                }
                return "${prefix}._V1_QL${jpegQuality}_UX${targetPx}_.$extension"
            }
        }

        // 5. Spotify scdn.co image hashes (ab67616d00001e02 = 300x300, ab67616d00004851 = 64x64, ab67616d0000b273 = 640x640)
        if (url.contains("i.scdn.co/image/")) {
            return when {
                effectiveQuality == ThumbnailQuality.LOW && targetSize == ThumbnailTargetSize.LIST_THUMB ->
                    url.replace("ab67616d0000b273", "ab67616d00001e02")
                targetSize != ThumbnailTargetSize.HERO_LARGE ->
                    url.replace("ab67616d0000b273", "ab67616d00001e02")
                else -> url
            }
        }

        return url
    }

    private fun isMeteredConnection(context: Context?): Boolean {
        if (context == null) return false
        return runCatching {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            cm?.isActiveNetworkMetered ?: false
        }.getOrDefault(false)
    }
}
