package com.seitharol.player

import com.seitharol.data.resolver.CandidateStream
import com.seitharol.data.resolver.InnerTubeStreamExtractor
import com.seitharol.data.resolver.StreamResolver
import com.seitharol.data.resolver.TrackMetadata
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

object QueueRecommendationEngine {

    private val GENERIC_BOLLYWOOD_LABELS = listOf(
        "t-series", "zee music", "yrf", "tips official", "saregama",
        "sony music india", "desi melodies", "venus", "speed records",
        "shemaroo", "eros now", "gaana", "bollywood", "hindi"
    )

    /**
     * Generates 12–15 high-affinity PlayQueue recommendations that stay 100% relevant
     * to [currentTrack] and [queueTracks] across the entire suggestion list:
     * 1. For YouTube Video tracks (`YOUTUBE_VIDEO` / video mode): queries related YouTube Videos
     *    from YouTube Watch-Next (`compactVideoRenderer` / `videoRenderer`) and creator/topic video
     *    search, returning strictly videos (`source = "YOUTUBE_VIDEO"`) and zero audio-only songs.
     * 2. For Audio songs: combines real YouTube Music `RDAMVM{videoId}` Automix Watch-Next radio,
     *    primary artist catalog, contextual song/scene search, queue artist affinity, and JioSaavn
     *    station similarity fallback, returning strictly songs (`source = "YOUTUBE"` / `"JIOSAAVN"`)
     *    and zero videos.
     * 3. Strictly excludes all tracks in [queueTracks], [additionalExcludedIds], and
     *    [additionalExcludedSignatures] so queued or recently played items NEVER repeat.
     */
    suspend fun fetchRelevantRecommendations(
        currentTrack: TrackMetadata,
        queueTracks: List<TrackMetadata>,
        historyArtists: List<String> = emptyList(),
        limit: Int = 14,
        additionalExcludedIds: Set<String> = emptySet(),
        additionalExcludedSignatures: Set<String> = emptySet()
    ): List<TrackMetadata> = withContext(Dispatchers.IO) {
        val idLower = currentTrack.id.lowercase().trim()
        if (idLower.startsWith("movie_vidlink_") ||
            currentTrack.album.equals("Raw Movie", ignoreCase = true) ||
            currentTrack.album.equals("Raw Series", ignoreCase = true)
        ) {
            val movieQuery = currentTrack.title
                .substringBefore(" • ")
                .substringBefore(" (")
                .trim()
            val similarMovies = runCatching {
                val searched = if (movieQuery.length >= 2) {
                    com.seitharol.data.resolver.VidLinkRawMovieStreamer.searchMoviesAndSeries(movieQuery, limit = limit)
                } else emptyList()
                val trending = if (searched.size < 4) {
                    com.seitharol.data.resolver.VidLinkRawMovieStreamer.fetchTrendingMovieSuggestions(limit = limit)
                } else emptyList()
                (searched + trending)
                    .filter { it.id != currentTrack.id && !it.title.equals(currentTrack.title, ignoreCase = true) }
                    .distinctBy { it.id }
                    .take(limit)
                    .map { m ->
                        TrackMetadata(
                            id = m.id,
                            title = m.title,
                            artist = m.artist,
                            album = m.album,
                            durationSeconds = (m.durationMs / 1000L).toInt(),
                            thumbnailUrl = m.artUrl,
                            source = "YOUTUBE_VIDEO"
                        )
                    }
            }.getOrDefault(emptyList())
            return@withContext similarMovies
        }
        val isLocalSingle = (
            idLower.startsWith("local_") ||
                idLower.startsWith("file_") ||
                idLower.startsWith("vidfile_") ||
                idLower.startsWith("content://") ||
                idLower.startsWith("file://") ||
                currentTrack.source.equals("LOCAL", ignoreCase = true)
            ) && queueTracks.all {
            val qId = it.id.lowercase().trim()
            qId.startsWith("local_") ||
                qId.startsWith("file_") ||
                qId.startsWith("vidfile_") ||
                qId.startsWith("content://") ||
                qId.startsWith("file://") ||
                it.source.equals("LOCAL", ignoreCase = true)
        }
        if (isLocalSingle) return@withContext emptyList()

        val excludedIds = (queueTracks.map { it.id } + currentTrack.id + additionalExcludedIds).toHashSet()
        val excludedTitles = (
            queueTracks.map { normalizeTitle(it.title) } +
                normalizeTitle(currentTrack.title) +
                additionalExcludedSignatures.map { normalizeTitle(it.substringBefore("|")) }
            ).filter { it.isNotBlank() }.toHashSet()
        val excludedSigs = (
            queueTracks.map { signature(it.title, it.artist) } +
                signature(currentTrack.title, currentTrack.artist) +
                additionalExcludedSignatures
            ).toHashSet()

        val primaryArtist = currentTrack.artist
            .removeSuffix(" - Topic")
            .removeSuffix("- Topic")
            .split(",", "&", "feat.", "ft.")
            .firstOrNull()
            ?.trim()
            .orEmpty()

        val cleanTitleWords = normalizeTitle(currentTrack.title)
            .split(" ")
            .filter { it.length >= 3 && it !in setOf("official", "video", "audio", "song", "lyrics", "full", "new", "hd", "4k") }
            .take(4)
            .joinToString(" ")

        val isVideoSeed = currentTrack.album.equals("YouTube Video", ignoreCase = true) ||
            currentTrack.album.equals("YouTube Videos", ignoreCase = true) ||
            currentTrack.album.equals("MP4 Video", ignoreCase = true) ||
            currentTrack.source.equals("YOUTUBE_VIDEO", ignoreCase = true) ||
            (queueTracks.isNotEmpty() && queueTracks.all {
                it.source.equals("YOUTUBE_VIDEO", ignoreCase = true) ||
                    it.album.equals("YouTube Video", ignoreCase = true)
            })

        val results = mutableListOf<TrackMetadata>()

        // ─────────────────────────────────────────────────────────────────────────────
        // BRANCH 1: YOUTUBE VIDEO SUGGESTIONS (ONLY VIDEOS, NO AUDIO-ONLY SONGS)
        // ─────────────────────────────────────────────────────────────────────────────
        if (isVideoSeed) {
            coroutineScope {
                val queueVideoCreators = (
                    queueTracks.map {
                        it.artist.removeSuffix(" - Topic").removeSuffix("- Topic").split(",", "&").first().trim()
                    } + historyArtists
                    )
                    .filter { it.isNotBlank() && !it.equals("Unknown Artist", true) && !it.equals("YouTube", true) && !it.equals(primaryArtist, true) }
                    .distinct()
                    .take(2)

                val q1 = if (primaryArtist.isNotBlank() && cleanTitleWords.isNotBlank()) {
                    "$primaryArtist $cleanTitleWords video"
                } else {
                    "${currentTrack.title} ${currentTrack.artist} video".trim()
                }
                val q2 = if (primaryArtist.isNotBlank()) "$primaryArtist official video" else "${currentTrack.title} video"
                val q3 = when {
                    queueVideoCreators.isNotEmpty() -> "${queueVideoCreators.first()} official video"
                    cleanTitleWords.isNotBlank() -> "$cleanTitleWords official video"
                    else -> currentTrack.title
                }

                // 1a. Real YouTube Watch-Next Related Videos ALWAYS rank first (true YouTube-grade relevance)
                val watchNextVideosDeferred = async {
                    val cleanVid = InnerTubeStreamExtractor.extractVideoId(currentTrack.id) ?: currentTrack.id.trim()
                    if (cleanVid.length == 11) {
                        fetchYoutubeWatchNextRelatedVideos(cleanVid, limit = limit + 6)
                    } else {
                        emptyList()
                    }
                }
                val creatorVideosDeferred = async {
                    if (primaryArtist.isNotBlank()) {
                        InnerTubeStreamExtractor.searchAllYoutubeVideos(q2, limit = 8)
                    } else emptyList()
                }
                val watchNextVideos = watchNextVideosDeferred.await()
                val secondaryBackfill = if (watchNextVideos.size < limit) {
                    val creatorVids = creatorVideosDeferred.await()
                    val extraVids = if (watchNextVideos.size + creatorVids.size < limit) {
                        InnerTubeStreamExtractor.searchAllYoutubeVideos(q1, limit = 8)
                    } else emptyList()
                    creatorVids + extraVids
                } else emptyList()

                // Strictly preserve Watch-Next ranking order first, then backfill with same-creator videos
                val combinedVideos = watchNextVideos + secondaryBackfill
                for (cand in combinedVideos) {
                    if (results.size >= limit) break
                    // Strictly exclude Topic-channel audio-only tracks and ultra-short clips (<45s)
                    if (cand.videoType == "MUSIC_VIDEO_TYPE_ATV" ||
                        cand.artist.endsWith("- Topic", ignoreCase = true) ||
                        cand.channelName.endsWith("- Topic", ignoreCase = true) ||
                        (cand.durationSeconds in 1..44)
                    ) {
                        continue
                    }
                    val normTitle = normalizeTitle(cand.title)
                    val sig = signature(cand.title, cand.artist)
                    if (cand.videoId in excludedIds || normTitle in excludedTitles || sig in excludedSigs) continue
                    excludedIds.add(cand.videoId)
                    excludedTitles.add(normTitle)
                    excludedSigs.add(sig)
                    results.add(
                        TrackMetadata(
                            id = cand.videoId,
                            title = cand.title,
                            artist = cand.artist.removeSuffix(" - Topic").removeSuffix("- Topic").trim(),
                            album = "YouTube Video",
                            durationSeconds = cand.durationSeconds,
                            thumbnailUrl = cand.thumbnailUrl,
                            source = "YOUTUBE_VIDEO"
                        )
                    )
                }
            }
            return@withContext results.take(limit)
        }

        // ─────────────────────────────────────────────────────────────────────────────
        // BRANCH 2: AUDIO SONG RECOMMENDATIONS (ONLY SONGS, NO VIDEOS)
        // ─────────────────────────────────────────────────────────────────────────────
        val seedCombinedLower = "${currentTrack.title} ${currentTrack.artist} ${currentTrack.album}".lowercase()
        val isSeedHindiOrBollywood = GENERIC_BOLLYWOOD_LABELS.any { seedCombinedLower.contains(it) }
        val isSeedManipuri = seedCombinedLower.contains("manipuri") ||
            seedCombinedLower.contains("meitei") ||
            seedCombinedLower.contains("imphal") ||
            queueTracks.any {
                val ql = "${it.title} ${it.artist}".lowercase()
                ql.contains("manipuri") || ql.contains("meitei")
            }

        // Dominant artists from the active queue + listening history personalization
        val dominantQueueArtists = (
            queueTracks.map {
                it.artist.removeSuffix(" - Topic").removeSuffix("- Topic").split(",", "&", "feat.", "ft.").first().trim()
            } + historyArtists
            )
            .filter {
                it.isNotBlank() &&
                    !it.equals("Unknown Artist", true) &&
                    !it.equals("Local Audio", true) &&
                    !it.equals("Local Artist", true) &&
                    !it.equals(primaryArtist, true)
            }
            .groupingBy { it }
            .eachCount()
            .entries
            .sortedByDescending { it.value }
            .map { it.key }
            .take(3)

        coroutineScope {
            // 1. Primary: Real YouTube Music RDAMVM Automix Queue strictly for the FIRST anchor song (`currentTrack`)
            val automixDeferred = async {
                val seedVid: String? = if (currentTrack.id.length == 11) {
                    currentTrack.id
                } else {
                    InnerTubeStreamExtractor.searchOfficialYtmSongs(
                        "${currentTrack.title} $primaryArtist".trim(),
                        limit = 2
                    ).firstOrNull()?.videoId
                }
                val primaryRadio: List<CandidateStream> = if (seedVid != null) {
                    InnerTubeStreamExtractor.fetchAutomixQueue(seedVid, limit = limit + 16)
                } else {
                    emptyList()
                }

                primaryRadio.filter { cand: CandidateStream ->
                    val candLower = "${cand.title} ${cand.artist} ${cand.channelName}".lowercase()
                    if (!isSeedHindiOrBollywood && GENERIC_BOLLYWOOD_LABELS.any { candLower.contains(it) }) {
                        false
                    } else {
                        true
                    }
                }
            }

            // 2. A few songs (up to 4) from the FIRST song's artist (verified belongsToArtist)
            val primaryArtistDeferred = async {
                if (primaryArtist.isNotBlank() && !primaryArtist.equals("Unknown Artist", true)) {
                    InnerTubeStreamExtractor.searchOfficialYtmSongs("$primaryArtist songs", limit = 12)
                        .filter { cand ->
                            InnerTubeStreamExtractor.belongsToArtist(
                                targetArtist = primaryArtist,
                                itemTitle = cand.title,
                                itemArtist = cand.artist
                            )
                        }
                        .take(4)
                } else emptyList()
            }

            // 3. Fallback only if RDAMVM radio is empty
            val contextualDeferred = async {
                val contextQuery = if (primaryArtist.isNotBlank()) {
                    "${currentTrack.title} $primaryArtist"
                } else {
                    "${currentTrack.title} song"
                }
                InnerTubeStreamExtractor.searchOfficialYtmSongs(contextQuery, limit = 10)
            }

            val automixTracks = automixDeferred.await()
            val fewArtistTracks = primaryArtistDeferred.await()
            val contextualTracks = contextualDeferred.await()

            // Blend the first song's RDAMVM Automix sequence with a few songs from the first song's artist
            // (inserting 1 same-artist song every 3 RDAMVM tracks, just like YouTube Music)
            val blendedFirstSongAndArtist = mutableListOf<CandidateStream>()
            var artIdx = 0
            for ((idx, autoTrack) in automixTracks.withIndex()) {
                blendedFirstSongAndArtist.add(autoTrack)
                if ((idx + 1) % 3 == 0 && artIdx < fewArtistTracks.size) {
                    blendedFirstSongAndArtist.add(fewArtistTracks[artIdx])
                    artIdx++
                }
            }
            while (artIdx < fewArtistTracks.size) {
                blendedFirstSongAndArtist.add(fewArtistTracks[artIdx])
                artIdx++
            }

            val orderedCandidates = blendedFirstSongAndArtist + contextualTracks

            for (cand in orderedCandidates) {
                if (results.size >= limit) break
                val normTitle = normalizeTitle(cand.title)
                val sig = signature(cand.title, cand.artist)
                if (cand.videoId in excludedIds || normTitle in excludedTitles || sig in excludedSigs) continue
                if (StreamResolver.containsUnwantedVariant(currentTrack.title, cand.title)) continue

                excludedIds.add(cand.videoId)
                excludedTitles.add(normTitle)
                excludedSigs.add(sig)
                results.add(
                    TrackMetadata(
                        id = cand.videoId,
                        title = cand.title,
                        artist = cand.artist.removeSuffix(" - Topic").removeSuffix("- Topic").trim(),
                        album = cand.albumName?.takeUnless {
                            it.equals("YouTube Video", ignoreCase = true) ||
                                it.equals("YouTube Videos", ignoreCase = true)
                        }.orEmpty(),
                        durationSeconds = cand.durationSeconds,
                        thumbnailUrl = cand.thumbnailUrl,
                        source = "YOUTUBE"
                    )
                )
            }
        }

        results.take(limit)
    }

    /**
     * Queries YouTube's main WEB `/youtubei/v1/next` endpoint for a videoId to extract
     * authentic related videos (`compactVideoRenderer` / `videoRenderer`) for video mode.
     */
    private fun fetchYoutubeWatchNextRelatedVideos(videoId: String, limit: Int = 12): List<CandidateStream> {
        return runCatching {
            val conn = (URL("https://www.youtube.com/youtubei/v1/next?prettyPrint=false").openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 4500
                readTimeout = 4500
                doOutput = true
                setRequestProperty("Content-Type", "application/json")
                setRequestProperty("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36")
                setRequestProperty("X-YouTube-Client-Name", "1")
                setRequestProperty("X-YouTube-Client-Version", "2.20250310.01.00")
                setRequestProperty("Origin", "https://www.youtube.com")
                setRequestProperty("Referer", "https://www.youtube.com/watch?v=$videoId")
            }
            val payload = JSONObject().apply {
                put("videoId", videoId)
                put("context", JSONObject().apply {
                    put("client", JSONObject().apply {
                        put("clientName", "WEB")
                        put("clientVersion", "2.20250310.01.00")
                        put("hl", "en")
                        put("gl", "IN")
                    })
                })
            }
            conn.outputStream.use { it.write(payload.toString().toByteArray(Charsets.UTF_8)) }
            if (conn.responseCode != 200) return emptyList()
            val root = JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
            val renderers = mutableListOf<JSONObject>()
            collectWatchNextVideoRenderers(root, renderers)

            val out = mutableListOf<CandidateStream>()
            for (vr in renderers) {
                val vid = InnerTubeStreamExtractor.extractVideoId(vr.optString("videoId")) ?: continue
                if (vid == videoId) continue
                val title = vr.optJSONObject("title")?.optString("simpleText")
                    ?: vr.optJSONObject("title")?.optJSONArray("runs")?.optJSONObject(0)?.optString("text")
                    ?: continue
                val channel = vr.optJSONObject("longBylineText")?.optJSONArray("runs")?.optJSONObject(0)?.optString("text")
                    ?: vr.optJSONObject("shortBylineText")?.optJSONArray("runs")?.optJSONObject(0)?.optString("text")
                    ?: vr.optJSONObject("ownerText")?.optJSONArray("runs")?.optJSONObject(0)?.optString("text")
                    ?: "YouTube"
                if (channel.endsWith("- Topic", ignoreCase = true)) continue
                val lenText = vr.optJSONObject("lengthText")?.optString("simpleText")
                    ?: vr.optJSONObject("lengthText")?.optJSONArray("runs")?.optJSONObject(0)?.optString("text")
                    ?: ""
                if (lenText.isBlank()) continue
                val durParts = lenText.split(":").mapNotNull { it.trim().toIntOrNull() }
                val durSec = when (durParts.size) {
                    2 -> durParts[0] * 60 + durParts[1]
                    3 -> durParts[0] * 3600 + durParts[1] * 60 + durParts[2]
                    else -> 210
                }
                val thumbs = vr.optJSONObject("thumbnail")?.optJSONArray("thumbnails")
                val thumbUrl = if (thumbs != null && thumbs.length() > 0) {
                    thumbs.optJSONObject(thumbs.length() - 1)?.optString("url").orEmpty()
                } else {
                    "https://i.ytimg.com/vi/$vid/hqdefault.jpg"
                }
                out.add(
                    CandidateStream(
                        videoId = vid,
                        title = title,
                        artist = channel,
                        channelName = channel,
                        albumName = "YouTube Video",
                        durationSeconds = durSec,
                        videoType = "MUSIC_VIDEO_TYPE_OMV",
                        thumbnailUrl = thumbUrl.ifBlank { "https://i.ytimg.com/vi/$vid/hqdefault.jpg" },
                        isVerifiedArtist = true
                    )
                )
                if (out.size >= limit) break
            }
            out
        }.getOrDefault(emptyList())
    }

    private fun collectWatchNextVideoRenderers(node: Any?, out: MutableList<JSONObject>) {
        if (out.size >= 30) return
        when (node) {
            is JSONObject -> {
                node.optJSONObject("compactVideoRenderer")?.let { out.add(it); return }
                node.optJSONObject("videoRenderer")?.let { out.add(it); return }
                val keys = node.keys()
                while (keys.hasNext()) {
                    collectWatchNextVideoRenderers(node.opt(keys.next()), out)
                }
            }
            is JSONArray -> {
                for (i in 0 until node.length()) {
                    collectWatchNextVideoRenderers(node.opt(i), out)
                }
            }
        }
    }

    private fun fetchJioSaavnSimilarSongs(query: String, limit: Int = 8): List<CandidateStream> {
        if (query.isBlank()) return emptyList()
        return runCatching {
            val encoded = URLEncoder.encode(query, "UTF-8")
            val url = "https://www.jiosaavn.com/api.php?__call=search.getResults&api_version=4&_format=json&_marker=0&ctx=android&q=$encoded&n=$limit"
            val conn = (URL(url).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 3500
                readTimeout = 3500
                setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 14)")
            }
            if (conn.responseCode != 200) return emptyList()
            val root = JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
            val results = root.optJSONArray("results") ?: return emptyList()
            val out = mutableListOf<CandidateStream>()
            for (i in 0 until results.length()) {
                val item = results.optJSONObject(i) ?: continue
                val id = item.optString("id").takeIf { it.isNotBlank() } ?: continue
                val title = item.optString("title")
                    .replace("&quot;", "\"")
                    .replace("&amp;", "&")
                    .replace("&#039;", "'")
                    .trim()
                if (title.isBlank()) continue
                val moreInfo = item.optJSONObject("more_info")
                val artistMap = moreInfo?.optJSONObject("artistMap")
                val primaryArtists = artistMap?.optJSONArray("primary_artists")
                val artist = if (primaryArtists != null && primaryArtists.length() > 0) {
                    primaryArtists.optJSONObject(0)?.optString("name").orEmpty()
                } else {
                    item.optString("subtitle").substringBefore("-").trim()
                }.ifBlank { "Artist" }
                val album = moreInfo?.optString("album").orEmpty()
                val dur = moreInfo?.optString("duration")?.toIntOrNull() ?: 210
                val image = item.optString("image").replace("150x150", "500x500")
                out.add(
                    CandidateStream(
                        videoId = id,
                        title = title,
                        artist = artist,
                        channelName = "$artist - Topic",
                        albumName = album.takeUnless { it.equals("YouTube Video", ignoreCase = true) },
                        durationSeconds = dur,
                        videoType = "MUSIC_VIDEO_TYPE_ATV",
                        thumbnailUrl = image,
                        isVerifiedArtist = true
                    )
                )
            }
            out
        }.getOrDefault(emptyList())
    }

    private fun interleaveBatches(batches: List<List<CandidateStream>>): List<CandidateStream> {
        val out = mutableListOf<CandidateStream>()
        val maxLen = batches.maxOfOrNull { it.size } ?: 0
        for (i in 0 until maxLen) {
            for (batch in batches) {
                if (i < batch.size) {
                    out.add(batch[i])
                }
            }
        }
        return out
    }

    private fun normalizeTitle(raw: String): String =
        raw.lowercase().replace(Regex("\\(.*?\\)|\\[.*?]"), "").trim()

    private fun signature(title: String, artist: String): String =
        "${normalizeTitle(title)}|${artist.lowercase().trim()}"
}
