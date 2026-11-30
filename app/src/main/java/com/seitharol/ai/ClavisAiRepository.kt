package com.seitharol.ai

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Base64
import android.util.Log
import com.example.data.model.Track
import com.seitharol.data.resolver.CandidateStream
import com.seitharol.data.resolver.InnerTubeStreamExtractor
import com.seitharol.data.resolver.VidLinkRawMovieStreamer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.util.UUID
import java.util.concurrent.TimeUnit

/**
 * Clavis AI Repository:
 * - Connects directly to Kilo AI Gateway free tier (`nvidia/nemotron-3.5-super-vl:free`) with vision + fallback.
 * - Searches Seitharol's live Song, YouTube Video, Movie/TV Series, and Artist extractors to produce
 *   verified one-tap Open/Play action cards alongside transparent Thinking & Searching timeline steps.
 * - Persists chat threads (Pin / Unpin / Delete / Resume) in compact local JSON storage.
 */
object ClavisAiRepository {
    private const val TAG = "ClavisAI"
    private const val PREFS_NAME = "clavis_ai_history"
    private const val KEY_THREADS = "threads_json_v1"

    private const val KILO_GATEWAY_URL = "https://api.kilo.ai/api/gateway/chat/completions"
    private const val PRIMARY_MODEL = "nvidia/nemotron-3.5-super-vl:free"
    private const val FALLBACK_MODEL = "kilo-auto/free"

    private val httpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(16, TimeUnit.SECONDS)
            .readTimeout(42, TimeUnit.SECONDS)
            .writeTimeout(20, TimeUnit.SECONDS)
            .build()
    }

    enum class ActionTargetType {
        SONG, VIDEO, MOVIE, ARTIST, SEARCH
    }

    data class ClavisActionItem(
        val id: String,
        val type: ActionTargetType,
        val title: String,
        val subtitle: String,
        val artUrl: String = "",
        val track: Track? = null,
        val artistName: String? = null,
        val isChannel: Boolean = false,
        val searchQuery: String? = null
    )

    data class ClavisThinkingStep(
        val title: String,
        val description: String = "",
        val queries: List<String> = emptyList()
    )

    data class ClavisMessage(
        val id: String = UUID.randomUUID().toString(),
        val isUser: Boolean,
        val text: String,
        val imageBase64Preview: String? = null,
        val thinkingSteps: List<ClavisThinkingStep> = emptyList(),
        val thinkingElapsedMs: Long = 0L,
        val actions: List<ClavisActionItem> = emptyList(),
        val timestampMs: Long = System.currentTimeMillis()
    )

    data class ClavisChatThread(
        val id: String = UUID.randomUUID().toString(),
        val title: String = "New chat",
        val updatedAtMs: Long = System.currentTimeMillis(),
        val isPinned: Boolean = false,
        val messages: List<ClavisMessage> = emptyList()
    )

    private val _threads = MutableStateFlow<List<ClavisChatThread>>(emptyList())
    val threads: StateFlow<List<ClavisChatThread>> = _threads.asStateFlow()

    @Volatile
    private var loadedFromPrefs = false

    fun ensureLoaded(context: Context) {
        if (loadedFromPrefs) return
        loadedFromPrefs = true
        val raw = runCatching {
            context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getString(KEY_THREADS, null)
        }.getOrNull()
        if (!raw.isNullOrBlank()) {
            _threads.value = deserializeThreads(raw)
        }
    }

    private fun saveThreads(context: Context, list: List<ClavisChatThread>) {
        _threads.value = list
        runCatching {
            val trimmed = list.take(24)
            context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_THREADS, serializeThreads(trimmed))
                .apply()
        }
    }

    fun upsertThread(context: Context, thread: ClavisChatThread) {
        val current = _threads.value.toMutableList()
        val idx = current.indexOfFirst { it.id == thread.id }
        if (idx >= 0) current[idx] = thread else current.add(0, thread)
        saveThreads(context, current.sortedWith(compareByDescending<ClavisChatThread> { it.isPinned }.thenByDescending { it.updatedAtMs }))
    }

    fun togglePin(context: Context, threadId: String) {
        val updated = _threads.value.map {
            if (it.id == threadId) it.copy(isPinned = !it.isPinned) else it
        }.sortedWith(compareByDescending<ClavisChatThread> { it.isPinned }.thenByDescending { it.updatedAtMs })
        saveThreads(context, updated)
    }

    fun deleteThread(context: Context, threadId: String) {
        saveThreads(context, _threads.value.filterNot { it.id == threadId })
    }

    /**
     * Downscales and JPEG-compresses a gallery Uri or camera bitmap safely on 2GB RAM devices.
     */
    suspend fun encodeImageToBase64(context: Context, uri: Uri? = null, cameraBitmap: Bitmap? = null): String? =
        withContext(Dispatchers.IO) {
            runCatching {
                val decoded: Bitmap? = when {
                    cameraBitmap != null -> scaleDownBitmap(cameraBitmap, maxSide = 896)
                    uri != null -> decodeSampledUriBitmap(context.applicationContext, uri, maxSide = 896)
                    else -> null
                }
                if (decoded == null) return@withContext null
                val baos = ByteArrayOutputStream()
                decoded.compress(Bitmap.CompressFormat.JPEG, 76, baos)
                if (cameraBitmap == null) decoded.recycle()
                Base64.encodeToString(baos.toByteArray(), Base64.NO_WRAP)
            }.getOrNull()
        }

    private fun decodeSampledUriBitmap(context: Context, uri: Uri, maxSide: Int): Bitmap? {
        val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, boundsOpts) }
        val w = boundsOpts.outWidth
        val h = boundsOpts.outHeight
        if (w <= 0 || h <= 0) return null
        var sampleSize = 1
        while ((w / sampleSize) > maxSide * 2 || (h / sampleSize) > maxSide * 2) {
            sampleSize *= 2
        }
        val decodeOpts = BitmapFactory.Options().apply {
            inSampleSize = sampleSize
            inPreferredConfig = Bitmap.Config.RGB_565
        }
        val raw = context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, decodeOpts) }
            ?: return null
        return scaleDownBitmap(raw, maxSide).also { scaled ->
            if (scaled !== raw) raw.recycle()
        }
    }

    private fun scaleDownBitmap(src: Bitmap, maxSide: Int): Bitmap {
        val maxDim = maxOf(src.width, src.height)
        if (maxDim <= maxSide) return src
        val ratio = maxSide.toFloat() / maxDim.toFloat()
        val dstW = (src.width * ratio).toInt().coerceAtLeast(1)
        val dstH = (src.height * ratio).toInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(src, dstW, dstH, true)
    }

    data class ClavisResponseResult(
        val replyText: String,
        val actions: List<ClavisActionItem>,
        val steps: List<ClavisThinkingStep>,
        val elapsedMs: Long
    )

    /**
     * Executes a full Clavis turn:
     * 1) Pre-searches Seitharol catalog if prompt implies music/video/movie/artist discovery.
     * 2) Sends multimodal conversation context to Kilo Free Tier (`nvidia/nemotron-3.5-super-vl:free`).
     * 3) Parses structured `[[SONG|VIDEO|MOVIE|ARTIST: query]]` action tags + resolves live clickable items.
     */
    suspend fun askClavis(
        userPrompt: String,
        historyMessages: List<ClavisMessage>,
        imageBase64: String? = null,
        isVisionMode: Boolean = true,
        userName: String = "Listener",
        recentMediaSummary: String = "",
        onStepUpdate: ((ClavisThinkingStep) -> Unit)? = null
    ): ClavisResponseResult = withContext(Dispatchers.IO) {
        val startedMs = System.currentTimeMillis()
        val timeline = mutableListOf<ClavisThinkingStep>()
        fun recordStep(title: String, desc: String = "", queries: List<String> = emptyList()) {
            val step = ClavisThinkingStep(title, desc, queries)
            timeline.add(step)
            onStepUpdate?.invoke(step)
        }

        recordStep(
            title = "Understanding request",
            desc = if (imageBase64 != null) "Inspecting visual context & query intent for $userName."
            else "Parsing your request and checking whether live media lookup is needed."
        )

        // Heuristic fast query extraction so Clavis can ground suggestions in live real titles
        val cleanQuery = extractSearchSeed(userPrompt)
        val wantsCatalogSearch = imageBase64 == null && looksLikeMediaDiscovery(userPrompt)
        var preloadedCatalogContext = ""
        val discoveredActions = mutableListOf<ClavisActionItem>()

        if (wantsCatalogSearch && cleanQuery.length >= 2) {
            recordStep(
                title = "Searching Seitharol catalog",
                queries = listOf(cleanQuery)
            )
            val preResults = withTimeoutOrNull(7_000L) {
                resolveMediaActionsForQueries(
                    songQueries = if (mentionsVideoOrMovieOnly(userPrompt)) emptyList() else listOf(cleanQuery),
                    videoQueries = if (mentionsMovieOnly(userPrompt)) emptyList() else listOf(cleanQuery),
                    movieQueries = if (mentionsMovieOrShow(userPrompt) || isGeneralMediaRequest(userPrompt)) listOf(cleanQuery) else emptyList(),
                    artistQueries = if (mentionsArtist(userPrompt)) listOf(cleanQuery) else emptyList()
                )
            }.orEmpty()
            discoveredActions.addAll(preResults)
            if (preResults.isNotEmpty()) {
                preloadedCatalogContext = preResults.joinToString("\n") {
                    "- [${it.type.name}] ${it.title} (${it.subtitle})"
                }
            }
        }

        recordStep(
            title = if (imageBase64 != null) "Analyzing image with Nemotron VL" else "Thinking with Clavis AI",
            desc = if (isVisionMode) "Running $PRIMARY_MODEL via Kilo Free Tier." else "Running fast response mode via Kilo Free Tier."
        )

        val systemPrompt = buildSystemPrompt(userName, recentMediaSummary, preloadedCatalogContext)
        val rawModelText = callKiloGateway(
            systemPrompt = systemPrompt,
            historyMessages = historyMessages.takeLast(8),
            userPrompt = userPrompt,
            imageBase64 = imageBase64
        )

        val parsed = parseStructuredModelResponse(
            rawText = rawModelText,
            fallbackUserPrompt = userPrompt
        )

        if (parsed.songQueries.isNotEmpty() || parsed.videoQueries.isNotEmpty() ||
            parsed.movieQueries.isNotEmpty() || parsed.artistQueries.isNotEmpty()
        ) {
            val allTagQueries = (parsed.songQueries + parsed.videoQueries + parsed.movieQueries + parsed.artistQueries).distinct().take(4)
            recordStep(
                title = "Matching playable tracks & pages",
                desc = "Verifying direct links across Songs, Videos, Movies, and Artists.",
                queries = allTagQueries
            )
            val resolvedFromTags = withTimeoutOrNull(9_000L) {
                resolveMediaActionsForQueries(
                    songQueries = parsed.songQueries,
                    videoQueries = parsed.videoQueries,
                    movieQueries = parsed.movieQueries,
                    artistQueries = parsed.artistQueries
                )
            }.orEmpty()
            discoveredActions.addAll(0, resolvedFromTags)
        }

        // Always provide a direct search shortcut if media was mentioned or actions exist cleanly
        val dedupedActions = discoveredActions
            .distinctBy { "${it.type.name}|${it.title.lowercase()}|${it.track?.id ?: it.artistName}" }
            .take(6)
            .toMutableList()
        if (dedupedActions.isEmpty() && cleanQuery.length >= 2 && looksLikeMediaDiscovery(userPrompt)) {
            dedupedActions.add(
                ClavisActionItem(
                    id = "search_${cleanQuery.hashCode()}",
                    type = ActionTargetType.SEARCH,
                    title = "Search \"$cleanQuery\" in Seitharol",
                    subtitle = "Songs, Videos & Movies",
                    searchQuery = cleanQuery
                )
            )
        }

        recordStep(
            title = "Composing answer",
            desc = if (dedupedActions.isNotEmpty()) "Attached ${dedupedActions.size} direct open link(s) ready for one-tap playback."
            else "Finished crafting a concise reply."
        )

        val replyText = parsed.cleanProse.ifBlank {
            if (dedupedActions.isNotEmpty()) {
                "Here are top matches I found across Seitharol for you — tap Open on any card below to jump straight in."
            } else {
                "I couldn't reach the Kilo AI gateway right now. Check your internet connection or try again in a moment."
            }
        }
        val elapsedMs = (System.currentTimeMillis() - startedMs).coerceAtLeast(350L)
        ClavisResponseResult(
            replyText = replyText,
            actions = dedupedActions,
            steps = timeline.toList(),
            elapsedMs = elapsedMs
        )
    }

    private fun buildSystemPrompt(
        userName: String,
        recentMediaSummary: String,
        preloadedCatalogContext: String
    ): String = buildString {
        appendLine("You are Clavis, the intelligent built-in assistant inside Seitharol (a unified music, YouTube video, movie/TV series, and local media app).")
        appendLine("User name: $userName.")
        if (recentMediaSummary.isNotBlank()) {
            appendLine("User taste & recent context: $recentMediaSummary")
        }
        appendLine("Be concise, warm, accurate, and insightful. If an image is attached, analyze what's in the image (movie poster, album art, artist photo, screenshot, object, text) accurately.")
        appendLine("Whenever recommending or identifying specific songs, music artists, YouTube videos, movies, or TV series, append up to 4 structured lookup tags on separate lines at the VERY END of your response using ONLY these exact formats:")
        appendLine("[[SONG: Track Name Artist]]")
        appendLine("[[VIDEO: Video Title Creator]]")
        appendLine("[[MOVIE: Movie or Series Title]]")
        appendLine("[[ARTIST: Artist or Channel Name]]")
        appendLine("Only include tags for specific titles or artists the user should open or play. Never explain these bracket tags.")
        if (preloadedCatalogContext.isNotBlank()) {
            appendLine("\nLive Seitharol catalog results for reference:")
            appendLine(preloadedCatalogContext)
        }
    }

    private fun callKiloGateway(
        systemPrompt: String,
        historyMessages: List<ClavisMessage>,
        userPrompt: String,
        imageBase64: String?
    ): String {
        val messagesArray = JSONArray().apply {
            put(JSONObject().apply {
                put("role", "system")
                put("content", systemPrompt)
            })
            historyMessages.forEach { msg ->
                if (msg.text.isNotBlank()) {
                    put(JSONObject().apply {
                        put("role", if (msg.isUser) "user" else "assistant")
                        put("content", msg.text.take(1500))
                    })
                }
            }
            put(JSONObject().apply {
                put("role", "user")
                if (!imageBase64.isNullOrBlank()) {
                    put("content", JSONArray().apply {
                        put(JSONObject().apply {
                            put("type", "text")
                            put("text", userPrompt.ifBlank { "What is this image showing? If it relates to a song, artist, video, or movie, identify it." })
                        })
                        put(JSONObject().apply {
                            put("type", "image_url")
                            put("image_url", JSONObject().apply {
                                put("url", "data:image/jpeg;base64,$imageBase64")
                            })
                        })
                    })
                } else {
                    put("content", userPrompt)
                }
            })
        }

        for (modelId in listOf(PRIMARY_MODEL, FALLBACK_MODEL)) {
            val payload = JSONObject().apply {
                put("model", modelId)
                put("messages", messagesArray)
                put("temperature", 0.65)
                put("max_tokens", 750)
                put("stream", false)
            }
            val request = Request.Builder()
                .url(KILO_GATEWAY_URL)
                .header("Authorization", "Bearer anonymous")
                .header("Content-Type", "application/json")
                .header("HTTP-Referer", "https://seitharol.app")
                .header("X-Title", "Seitharol Clavis AI")
                .post(payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
                .build()

            val responseText = runCatching {
                httpClient.newCall(request).execute().use { resp ->
                    val bodyStr = resp.body?.string().orEmpty()
                    if (!resp.isSuccessful) {
                        Log.w(TAG, "Kilo gateway HTTP ${resp.code} for $modelId: ${bodyStr.take(240)}")
                        return@use null
                    }
                    extractCompletionText(bodyStr)
                }
            }.getOrNull()

            if (!responseText.isNullOrBlank()) return responseText
        }
        return ""
    }

    private fun extractCompletionText(rawJson: String): String {
        val root = runCatching { JSONObject(rawJson) }.getOrNull() ?: return ""
        val choice = root.optJSONArray("choices")?.optJSONObject(0) ?: return ""
        val message = choice.optJSONObject("message") ?: return ""
        val content = message.opt("content")
        return when (content) {
            is String -> content.trim()
            is JSONArray -> buildString {
                for (i in 0 until content.length()) {
                    val part = content.optJSONObject(i) ?: continue
                    val txt = part.optString("text")
                    if (txt.isNotBlank()) append(txt)
                }
            }.trim()
            else -> ""
        }
    }

    private data class ParsedModelOutput(
        val cleanProse: String,
        val songQueries: List<String>,
        val videoQueries: List<String>,
        val movieQueries: List<String>,
        val artistQueries: List<String>
    )

    private fun parseStructuredModelResponse(rawText: String, fallbackUserPrompt: String): ParsedModelOutput {
        if (rawText.isBlank()) {
            val seed = extractSearchSeed(fallbackUserPrompt)
            val fallbackMovies = if (seed.length >= 2 && mentionsMovieOrShow(fallbackUserPrompt)) listOf(seed) else emptyList()
            val fallbackSongs = if (seed.length >= 2 && !mentionsMovieOnly(fallbackUserPrompt)) listOf(seed) else emptyList()
            return ParsedModelOutput("", fallbackSongs, emptyList(), fallbackMovies, emptyList())
        }
        val tagRegex = Regex("""\[\[(SONG|VIDEO|MOVIE|ARTIST):\s*([^\]]+)]]""", RegexOption.IGNORE_CASE)
        val songs = mutableListOf<String>()
        val videos = mutableListOf<String>()
        val movies = mutableListOf<String>()
        val artists = mutableListOf<String>()
        for (m in tagRegex.findAll(rawText)) {
            val kind = m.groupValues[1].uppercase()
            val q = m.groupValues[2].trim()
            if (q.isBlank()) continue
            when (kind) {
                "SONG" -> songs.add(q)
                "VIDEO" -> videos.add(q)
                "MOVIE" -> movies.add(q)
                "ARTIST" -> artists.add(q)
            }
        }
        val cleaned = rawText.replace(tagRegex, "").replace(Regex("""\n{3,}"""), "\n\n").trim()
        return ParsedModelOutput(cleaned, songs.distinct().take(2), videos.distinct().take(2), movies.distinct().take(2), artists.distinct().take(2))
    }

    private suspend fun resolveMediaActionsForQueries(
        songQueries: List<String>,
        videoQueries: List<String>,
        movieQueries: List<String>,
        artistQueries: List<String>
    ): List<ClavisActionItem> = coroutineScope {
        val songJobs = songQueries.take(2).map { q ->
            async(Dispatchers.IO) {
                runCatching {
                    val items = InnerTubeStreamExtractor.searchOfficialYtmSongs(q, limit = 3)
                    items.take(2).map { cand ->
                        val track = candidateToTrack(cand, forceVideo = false)
                        ClavisActionItem(
                            id = "song_${track.id}",
                            type = ActionTargetType.SONG,
                            title = track.title,
                            subtitle = "Song • ${track.artist}",
                            artUrl = track.artUrl,
                            track = track
                        )
                    }
                }.getOrDefault(emptyList())
            }
        }
        val videoJobs = videoQueries.take(2).map { q ->
            async(Dispatchers.IO) {
                runCatching {
                    val items = InnerTubeStreamExtractor.searchAllYoutubeVideos(q, limit = 3)
                    items.take(1).map { cand ->
                        val track = candidateToTrack(cand, forceVideo = true)
                        ClavisActionItem(
                            id = "vid_${track.id}",
                            type = ActionTargetType.VIDEO,
                            title = track.title,
                            subtitle = "Video • ${track.artist}",
                            artUrl = track.artUrl,
                            track = track
                        )
                    }
                }.getOrDefault(emptyList())
            }
        }
        val movieJobs = movieQueries.take(2).map { q ->
            async(Dispatchers.IO) {
                runCatching {
                    val movies = VidLinkRawMovieStreamer.searchMovies(q, limit = 3)
                    movies.take(2).map { tr ->
                        ClavisActionItem(
                            id = "mov_${tr.id}",
                            type = ActionTargetType.MOVIE,
                            title = tr.title,
                            subtitle = tr.artist.ifBlank { "Movie / Series" },
                            artUrl = tr.artUrl,
                            track = tr
                        )
                    }
                }.getOrDefault(emptyList())
            }
        }
        val artistJobs = artistQueries.take(2).map { q ->
            async(Dispatchers.IO) {
                runCatching {
                    val resolved = InnerTubeStreamExtractor.resolveOfficialArtistBrowseId(q)
                    val displayName = resolved.second.ifBlank { q }
                    listOf(
                        ClavisActionItem(
                            id = "art_${displayName.lowercase()}",
                            type = ActionTargetType.ARTIST,
                            title = displayName,
                            subtitle = "Artist & Discography",
                            artistName = displayName,
                            isChannel = false
                        )
                    )
                }.getOrDefault(emptyList())
            }
        }
        (songJobs + videoJobs + movieJobs + artistJobs).awaitAll().flatten()
    }

    private fun candidateToTrack(cand: CandidateStream, forceVideo: Boolean): Track {
        val isVideo = forceVideo ||
            cand.videoType == "MUSIC_VIDEO_TYPE_UGC" ||
            cand.videoType == "MUSIC_VIDEO_TYPE_OMV" ||
            cand.albumName.equals("YouTube Video", ignoreCase = true)
        return Track(
            id = cand.videoId,
            title = cand.title,
            artist = cand.artist,
            album = if (isVideo) "YouTube Video" else cand.albumName.orEmpty(),
            durationMs = cand.durationSeconds * 1000L,
            artUrl = cand.thumbnailUrl,
            genre = if (isVideo) "YouTube Video" else "Music",
            itag = if (isVideo) 18 else 251,
            codec = if (isVideo) "MP4" else "Opus",
            viewCount = cand.viewCount,
            isOfficial = cand.isVerifiedArtist || cand.videoType == "MUSIC_VIDEO_TYPE_ATV"
        )
    }

    private fun looksLikeMediaDiscovery(text: String): Boolean {
        val low = text.lowercase()
        val keywords = listOf(
            "song", "music", "track", "album", "playlist", "listen", "singer", "artist", "band",
            "movie", "film", "series", "show", "watch", "trailer", "episode", "cinema", "video",
            "youtube", "play", "open", "recommend", "suggest", "similar", "like ", "best "
        )
        return keywords.any { low.contains(it) }
    }

    private fun mentionsMovieOrShow(text: String): Boolean {
        val low = text.lowercase()
        return listOf("movie", "film", "series", "show", "cinema", "watch", "tv ", "drama", "anime").any { low.contains(it) }
    }

    private fun mentionsMovieOnly(text: String): Boolean {
        val low = text.lowercase()
        return (low.contains("movie") || low.contains("film") || low.contains("series")) &&
            !low.contains("song") && !low.contains("music") && !low.contains("soundtrack")
    }

    private fun mentionsVideoOrMovieOnly(text: String): Boolean {
        val low = text.lowercase()
        return (low.contains("youtube") || low.contains("video") || low.contains("movie")) &&
            !low.contains("song") && !low.contains("music")
    }

    private fun mentionsArtist(text: String): Boolean {
        val low = text.lowercase()
        return low.contains("artist") || low.contains("singer") || low.contains("band") || low.contains("composer")
    }

    private fun isGeneralMediaRequest(text: String): Boolean {
        val low = text.lowercase()
        return low.contains("recommend") || low.contains("suggest") || low.contains("find") || low.contains("search")
    }

    private fun extractSearchSeed(prompt: String): String {
        val stripped = prompt
            .replace(Regex("(?i)\\b(please|can you|could you|recommend|suggest|find|search|play|open|show me|tell me about|some|good|best|a|an|the|movies?|films?|songs?|music|videos?|artists?|youtube|trending|like)\\b"), " ")
            .replace(Regex("[^A-Za-z0-9\\s'-]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
        return if (stripped.length >= 2) stripped.take(44) else prompt.replace(Regex("[?.!]+$"), "").trim().take(36)
    }

    private fun serializeThreads(threads: List<ClavisChatThread>): String {
        val arr = JSONArray()
        threads.forEach { t ->
            arr.put(JSONObject().apply {
                put("id", t.id)
                put("title", t.title)
                put("updatedAtMs", t.updatedAtMs)
                put("isPinned", t.isPinned)
                put("messages", JSONArray().apply {
                    t.messages.takeLast(30).forEach { m ->
                        put(JSONObject().apply {
                            put("id", m.id)
                            put("isUser", m.isUser)
                            put("text", m.text)
                            put("thinkingElapsedMs", m.thinkingElapsedMs)
                            put("timestampMs", m.timestampMs)
                            put("steps", JSONArray().apply {
                                m.thinkingSteps.forEach { s ->
                                    put(JSONObject().apply {
                                        put("title", s.title)
                                        put("desc", s.description)
                                        put("queries", JSONArray(s.queries))
                                    })
                                }
                            })
                            put("actions", JSONArray().apply {
                                m.actions.forEach { a ->
                                    put(JSONObject().apply {
                                        put("id", a.id)
                                        put("type", a.type.name)
                                        put("title", a.title)
                                        put("subtitle", a.subtitle)
                                        put("artUrl", a.artUrl)
                                        put("artistName", a.artistName ?: "")
                                        put("isChannel", a.isChannel)
                                        put("searchQuery", a.searchQuery ?: "")
                                        a.track?.let { tr ->
                                            put("track", JSONObject().apply {
                                                put("id", tr.id)
                                                put("title", tr.title)
                                                put("artist", tr.artist)
                                                put("album", tr.album)
                                                put("durationMs", tr.durationMs)
                                                put("artUrl", tr.artUrl)
                                                put("genre", tr.genre)
                                                put("itag", tr.itag)
                                                put("codec", tr.codec)
                                            })
                                        }
                                    })
                                }
                            })
                        })
                    }
                })
            })
        }
        return arr.toString()
    }

    private fun deserializeThreads(raw: String): List<ClavisChatThread> {
        return runCatching {
            val arr = JSONArray(raw)
            (0 until arr.length()).mapNotNull { i ->
                val obj = arr.optJSONObject(i) ?: return@mapNotNull null
                val msgsArr = obj.optJSONArray("messages") ?: JSONArray()
                val msgs = (0 until msgsArr.length()).mapNotNull { mIdx ->
                    val mObj = msgsArr.optJSONObject(mIdx) ?: return@mapNotNull null
                    val stepsArr = mObj.optJSONArray("steps") ?: JSONArray()
                    val steps = (0 until stepsArr.length()).mapNotNull { sIdx ->
                        val sObj = stepsArr.optJSONObject(sIdx) ?: return@mapNotNull null
                        val qArr = sObj.optJSONArray("queries") ?: JSONArray()
                        ClavisThinkingStep(
                            title = sObj.optString("title"),
                            description = sObj.optString("desc"),
                            queries = (0 until qArr.length()).map { qArr.optString(it) }
                        )
                    }
                    val actArr = mObj.optJSONArray("actions") ?: JSONArray()
                    val actions = (0 until actArr.length()).mapNotNull { aIdx ->
                        val aObj = actArr.optJSONObject(aIdx) ?: return@mapNotNull null
                        val type = runCatching { ActionTargetType.valueOf(aObj.optString("type")) }
                            .getOrDefault(ActionTargetType.SEARCH)
                        val trObj = aObj.optJSONObject("track")
                        val track = trObj?.let {
                            Track(
                                id = it.optString("id"),
                                title = it.optString("title"),
                                artist = it.optString("artist"),
                                album = it.optString("album"),
                                durationMs = it.optLong("durationMs"),
                                artUrl = it.optString("artUrl"),
                                genre = it.optString("genre", "Music"),
                                itag = it.optInt("itag", 251),
                                codec = it.optString("codec", "Opus")
                            )
                        }
                        ClavisActionItem(
                            id = aObj.optString("id"),
                            type = type,
                            title = aObj.optString("title"),
                            subtitle = aObj.optString("subtitle"),
                            artUrl = aObj.optString("artUrl"),
                            track = track,
                            artistName = aObj.optString("artistName").takeIf { it.isNotBlank() },
                            isChannel = aObj.optBoolean("isChannel", false),
                            searchQuery = aObj.optString("searchQuery").takeIf { it.isNotBlank() }
                        )
                    }
                    ClavisMessage(
                        id = mObj.optString("id"),
                        isUser = mObj.optBoolean("isUser"),
                        text = mObj.optString("text"),
                        thinkingSteps = steps,
                        thinkingElapsedMs = mObj.optLong("thinkingElapsedMs"),
                        actions = actions,
                        timestampMs = mObj.optLong("timestampMs")
                    )
                }
                ClavisChatThread(
                    id = obj.optString("id"),
                    title = obj.optString("title", "New chat"),
                    updatedAtMs = obj.optLong("updatedAtMs"),
                    isPinned = obj.optBoolean("isPinned", false),
                    messages = msgs
                )
            }
        }.getOrDefault(emptyList())
    }
}
