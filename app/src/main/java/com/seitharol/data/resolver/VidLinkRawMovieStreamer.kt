package com.seitharol.data.resolver

import android.annotation.SuppressLint
import android.os.Looper
import android.util.Log
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import com.example.CascadeApplication
import com.example.data.model.Track
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Collections
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.resume

/**
 * Raw Movie & TV Series Streamer:
 * - Resolves VidLink, Videasy, VidZee, and VidSrc Addon in parallel, with Progressive MP4 and
 *   Adaptive HLS support. Candidates are cached so playback errors can fail over to another provider.
 * - Defaults to 240p and honours the user's maximum-quality setting for both direct streams and HLS.
 * - Fixes the 4 root causes that previously broke movie playback:
 *   1. Reliable IMDb -> TMDB ID resolution (`FlixDB` + `Cinemeta` + `Wikidata` with compliant User-Agent) so IMDb search results always resolve their TMDB ID.
 *   2. Automatic `Referer`/`Origin` stripping for `NO_REFERER_HOSTS` (`hakunaymatata.com`, `aoneroom.com`, `inmoviebox.com`, `moviebox.ph`, `moviebox.ac`) + automatic no-Referer retry on HTTP 403/429 (from `original.zip/app/api/proxy/route.ts`).
 *   3. Accurate HLS (`#EXTM3U`) vs Progressive MP4 detection so ExoPlayer always mounts `HlsMediaSource` for Master HLS and native extractors for MP4.
 *   4. Non-blocking in-app captions (`VidLink` captions + `OpenSubtitles v3` fallback) without wrapping ExoPlayer in a fragile `MergingMediaSource`.
 */
object VidLinkRawMovieStreamer {
    private const val TAG = "VidLinkRawMovie"
    const val MOVIE_ID_PREFIX = "movie_vidlink_"

    private const val BROWSER_UA =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/137.0.0.0 Safari/537.36"

    private const val WIKIDATA_UA =
        "MamiStreaming/2.0 (https://github.com/mami-stream; contact@mami.local) NodeFetch/1.0"

    // CDNs used by VidLink that throttle with HTTP 429 or 403 if Referer / Origin headers are attached (from original.zip/app/api/proxy/route.ts)
    private val NO_REFERER_HOSTS = listOf(
        "hakunaymatata.com",
        "aoneroom.com",
        "inmoviebox.com",
        "moviebox.ph",
        "moviebox.ac"
    )

    data class MovieAudioLanguage(
        val code: String,
        val label: String
    )

    data class RawMovieStream(
        val streamUrl: String,
        val fallbackUrl: String? = null,
        val referer: String?,
        val origin: String?,
        val isHls: Boolean,
        val qualityLabel: String,
        val captionVttUrl: String? = null,
        val qualityScore: Int = 1080,
        /** Language explicitly attached to this entire source by its provider. */
        val audioLanguage: MovieAudioLanguage? = null,
        /** Alternate audio renditions advertised by an HLS master playlist. */
        val availableAudioLanguages: List<MovieAudioLanguage> = emptyList(),
        /** True when the upstream provider explicitly returned custom headers (e.g. filmboom.top). */
        val keepExplicitHeaders: Boolean = false
    )

    data class EpisodeItem(
        val season: Int,
        val number: Int,
        val title: String,
        val overview: String,
        val thumbnail: String,
        val runtime: String,
        val released: String
    )

    data class SeasonItem(
        val number: Int,
        val name: String,
        val episodes: List<EpisodeItem>
    )

    data class TitlePreview(
        val imdbId: String,
        val tmdbId: String,
        val isSeries: Boolean,
        val title: String,
        val year: String,
        val rating: String,
        val runtime: String,
        val poster: String,
        val backdrop: String,
        val description: String,
        val genres: List<String>,
        val cast: List<String>,
        val seasons: List<SeasonItem>
    )

    data class ParsedTrackMeta(
        val imdbId: String,
        val tmdbId: String?,
        val isSeries: Boolean,
        val season: Int,
        val episode: Int
    )

    private val imdbToTmdbCache = ConcurrentHashMap<String, String>(
        mapOf(
            "tt4574334" to "66732",    // Stranger Things
            "tt13443470" to "119051",  // Wednesday
            "tt5753856" to "70523",    // Dark
            "tt4786824" to "65494",    // The Crown
            "tt2085059" to "42009",    // Black Mirror
            "tt10919420" to "93405",   // Squid Game
            "tt13918776" to "129552",  // The Night Agent
            "tt6468322" to "71446",    // Money Heist
            "tt17491088" to "202250",  // The Diplomat
            "tt10048342" to "87739",   // The Queen's Gambit
            "tt5071412" to "69740",    // Ozark
            "tt2531336" to "96677",    // Lupin
            "tt5180504" to "71912",    // The Witcher
            "tt1649418" to "725201",   // The Gray Man
            "tt9253866" to "83880",    // Our Planet
            "tt1196946" to "5920",     // The Mentalist
            "tt0903747" to "1396",     // Breaking Bad
            "tt0944947" to "1399",     // Game of Thrones
            "tt0111161" to "278",      // The Shawshank Redemption
            "tt1375666" to "27205",    // Inception
            "tt0468569" to "155",      // The Dark Knight
            "tt0816692" to "157336",   // Interstellar
            "tt4633694" to "324857",   // Spider-Man: Into the Spider-Verse
            "tt9362722" to "569094",   // Spider-Man: Across the Spider-Verse
            "tt10872600" to "634649",  // Spider-Man: No Way Home
            "tt6320628" to "429617",   // Spider-Man: Far From Home
            "tt2250912" to "315635",   // Spider-Man: Homecoming
            "tt15398776" to "872585",  // Oppenheimer
            "tt15239678" to "693134",  // Dune: Part Two
            "tt1160419" to "438631",   // Dune
            "tt1877830" to "414906",   // The Batman
            "tt6751668" to "496243",   // Parasite
            "tt8178634" to "579974",   // RRR
            "tt12735488" to "804150",  // Kalki 2898 AD
            "tt15354916" to "781732",  // Jawan
            "tt0388629" to "37854",    // One Piece
            "tt0988824" to "31910",    // Naruto Shippuden
            "tt2560140" to "1429",     // Attack on Titan
            "tt9335498" to "85937",    // Demon Slayer
            "tt12343534" to "95479"    // Jujutsu Kaisen
        )
    )

    private val streamCache = ConcurrentHashMap<String, Pair<Long, RawMovieStream>>()
    private val candidateListCache = ConcurrentHashMap<String, Pair<Long, List<RawMovieStream>>>()
    private val failedUrlsByTrackId = ConcurrentHashMap<String, MutableSet<String>>()
    private val streamHeadersByUrl = ConcurrentHashMap<String, Map<String, String>>()
    private val audioLanguagesByPlaylistUrl = ConcurrentHashMap<String, List<MovieAudioLanguage>>()
    private val previewCache = ConcurrentHashMap<String, TitlePreview>()
    private val preferredProviderByTrackId = ConcurrentHashMap<String, String>()
    private const val STREAM_CACHE_TTL_MS = 10 * 60 * 1000L

    data class MovieDetailDiscovery(
        val languages: List<MovieAudioLanguage>,
        val providers: List<String>
    )

    fun setPreferredProviderForTrack(trackId: String, providerName: String?) {
        val clean = providerName?.trim().orEmpty()
        if (clean.isBlank()) preferredProviderByTrackId.remove(trackId)
        else preferredProviderByTrackId[trackId] = clean
    }

    fun getPreferredProviderForTrack(trackId: String): String? = preferredProviderByTrackId[trackId]

    private fun extractProviderTag(qualityLabel: String): String {
        val low = qualityLabel.lowercase(Locale.ROOT)
        return when {
            low.contains("vidlink") || low.contains("direct") -> "VidLink"
            low.contains("videasy") -> "Videasy"
            low.contains("vidzee") -> "VidZee"
            low.contains("vixsrc") -> "VixSrc"
            low.contains("hexa") -> "Hexa"
            low.contains("yflix") -> "YFlix"
            low.contains("dahmer") -> "Dahmer"
            low.contains("vidsrc") || low.contains("torrentio") || low.contains("nuvio") || low.contains("mediafusion") || low.contains("comet") -> "Stremio"
            low.contains("archive") -> "Archive.org"
            low.contains("youtube") -> "YouTube"
            low.contains("embed") -> "Embed"
            else -> "Direct"
        }
    }

    fun clearCaches() {
        streamCache.clear()
        candidateListCache.clear()
        failedUrlsByTrackId.clear()
        streamHeadersByUrl.clear()
        audioLanguagesByPlaylistUrl.clear()
        previewCache.clear()
        preferredProviderByTrackId.clear()
    }

    /** Lightweight memory trim for 2GB RAM phones: clears large preview & language caches while keeping active stream headers. */
    fun trimCaches() {
        if (previewCache.size > 16) previewCache.clear()
        if (candidateListCache.size > 12) candidateListCache.clear()
        if (audioLanguagesByPlaylistUrl.size > 24) audioLanguagesByPlaylistUrl.clear()
        if (streamCache.size > 16) streamCache.clear()
    }

    /** Fetches curated trending movie & TV series suggestions for empty Movies search and movie recommendations. */
    suspend fun fetchTrendingMovieSuggestions(limit: Int = 14): List<Track> = withContext(Dispatchers.IO) {
        val queries = listOf("Inception", "Interstellar", "Breaking Bad", "Stranger Things")
        val merged = coroutineScope {
            queries.map { q ->
                async(Dispatchers.IO) {
                    withTimeoutOrNull(4_000L) {
                        runCatching { searchMovies(q, limit = 5) }.getOrDefault(emptyList())
                    }.orEmpty()
                }
            }.awaitAll().flatten()
        }
        merged.distinctBy { it.id }.take(limit)
    }

    fun markStreamFailed(trackId: String, failedUrl: String?) {
        streamCache.keys.forEach { key ->
            if (key == trackId || key.startsWith("$trackId#")) streamCache.remove(key)
        }
        if (!failedUrl.isNullOrBlank()) {
            val set = failedUrlsByTrackId.getOrPut(trackId) {
                Collections.synchronizedSet(HashSet())
            }
            set.add(failedUrl.trim())
        }
    }

    fun getHeadersForStreamUrl(url: String): Map<String, String>? {
        val clean = url.trim()
        streamHeadersByUrl[clean]?.let { return it }
        val host = runCatching { URL(clean).host.lowercase() }.getOrDefault("")
        if (host.isBlank() || host.contains("googlevideo.com") || host.contains("saavncdn.com")) {
            return null
        }
        if (shouldStripReferer(host)) {
            return mapOf("User-Agent" to BROWSER_UA, "Accept" to "*/*")
        }
        return null
    }

    fun getRecordedStreamHeaders(url: String): Map<String, String> = streamHeadersByUrl[url].orEmpty()

    private fun recordStreamHeaders(stream: RawMovieStream) {
        val map = LinkedHashMap<String, String>()
        map["User-Agent"] = BROWSER_UA
        map["Accept"] = "*/*"
        val strip = !stream.keepExplicitHeaders && shouldStripReferer(stream.streamUrl)
        if (!stream.referer.isNullOrBlank() && !strip) {
            map["Referer"] = stream.referer
        }
        if (!stream.origin.isNullOrBlank() && !strip) {
            map["Origin"] = stream.origin
        }
        streamHeadersByUrl[stream.streamUrl] = map
    }

    internal fun isNoRefererHost(urlOrHost: String): Boolean = shouldStripReferer(urlOrHost)

    private fun shouldStripReferer(urlOrHost: String): Boolean {
        val lower = urlOrHost.lowercase()
        return NO_REFERER_HOSTS.any { d -> lower == d || lower.endsWith(".$d") || lower.contains(d) }
    }

    /**
     * Scales raw multi-megabyte IMDb/Amazon poster URLs (`._V1_.jpg`) down to fast 480px/720px JPEG thumbnails
     * so movie & series thumbnails render almost instantaneously instead of stalling on 15 MB studio posters.
     */
    fun optimizePosterUrl(rawUrl: String?, imdbId: String = "", isBackdrop: Boolean = false): String {
        val trimmed = rawUrl?.trim().orEmpty()
        if (trimmed.isBlank()) {
            return if (imdbId.startsWith("tt")) {
                if (isBackdrop) "https://images.metahub.space/background/medium/$imdbId/img"
                else "https://images.metahub.space/poster/small/$imdbId/img"
            } else ""
        }
        if (trimmed.contains("m.media-amazon.com/images/", ignoreCase = true) ||
            trimmed.contains("ia.media-imdb.com/images/", ignoreCase = true)
        ) {
            val targetWidth = if (isBackdrop) "UX720" else "UX480"
            if (trimmed.contains("._V1_")) {
                val prefix = trimmed.substringBefore("._V1_")
                val ext = trimmed.substringAfterLast('.', "jpg")
                return "${prefix}._V1_QL75_${targetWidth}_.$ext"
            }
        }
        if (!isBackdrop && trimmed.contains("images.metahub.space/poster/medium/", ignoreCase = true)) {
            return trimmed.replace("/poster/medium/", "/poster/small/")
        }
        return trimmed
    }

    fun isMovieTrack(track: Track?): Boolean {
        if (track == null) return false
        return track.id.startsWith(MOVIE_ID_PREFIX, ignoreCase = true) ||
            track.genre.equals("Raw Movie", ignoreCase = true) ||
            track.genre.equals("Raw Series", ignoreCase = true) ||
            track.album.equals("Raw Movie", ignoreCase = true) ||
            track.album.equals("Raw Series", ignoreCase = true)
    }

    fun isSeriesTrack(track: Track?): Boolean {
        if (track == null) return false
        return track.genre.equals("Raw Series", ignoreCase = true) ||
            track.id.startsWith("${MOVIE_ID_PREFIX}s_") ||
            track.id.startsWith("${MOVIE_ID_PREFIX}e_")
    }

    fun buildMoviePlayableTrack(preview: TitlePreview, preferredAudioLanguage: String = ""): Track {
        return Track(
            id = encodeTrackId(preview.imdbId, preview.tmdbId.ifBlank { null }, isSeries = false),
            title = preview.title,
            artist = buildString {
                append("Movie")
                if (preview.year.isNotBlank()) append(" • ${preview.year}")
                if (preview.rating.isNotBlank()) append(" • IMDb ${preview.rating}")
            },
            album = "Raw Movie",
            durationMs = parseRuntimeMs(preview.runtime, defaultMins = 120L),
            artUrl = preview.backdrop.ifBlank { preview.poster },
            genre = "Raw Movie",
            itag = 18,
            codec = "MP4",
            isOfficial = true,
            preferredAudioLanguage = preferredAudioLanguage
        )
    }

    fun buildEpisodePlayableTrack(
        preview: TitlePreview,
        episode: EpisodeItem,
        preferredAudioLanguage: String = ""
    ): Track {
        return Track(
            id = encodeTrackId(
                imdbId = preview.imdbId,
                tmdbId = preview.tmdbId.ifBlank { null },
                isSeries = true,
                season = episode.season,
                episode = episode.number
            ),
            title = "${preview.title} • S${episode.season} E${episode.number}: ${episode.title}",
            artist = "${preview.title} • Season ${episode.season}",
            album = "Raw Series",
            durationMs = parseRuntimeMs(episode.runtime, defaultMins = 45L),
            artUrl = episode.thumbnail.ifBlank { preview.backdrop.ifBlank { preview.poster } },
            genre = "Raw Series",
            itag = 18,
            codec = "MP4",
            isOfficial = true,
            preferredAudioLanguage = preferredAudioLanguage
        )
    }

    /**
     * Searches BOTH Movies and TV Series via keyless Cinemeta + IMDb Suggestion CDN in parallel.
     */
    suspend fun searchMovies(query: String, limit: Int = 24): List<Track> = withContext(Dispatchers.IO) {
        val clean = query.trim()
        if (clean.length < 2) return@withContext emptyList()

        val enc = URLEncoder.encode(clean, "UTF-8").replace("+", "%20")

        coroutineScope {
            val imdbDeferred = async {
                runCatching {
                    val list = mutableListOf<Pair<String, Track>>()
                    val first = clean.lowercase().firstOrNull { it.isLetterOrDigit() } ?: 'a'
                    val encLow = URLEncoder.encode(clean.lowercase(), "UTF-8").replace("+", "%20")
                    val body = httpGet("https://v3.sg.media-imdb.com/suggestion/$first/$encLow.json", timeoutMs = 2500)
                    if (!body.isNullOrBlank()) {
                        val arr = JSONObject(body).optJSONArray("d") ?: JSONArray()
                        for (i in 0 until arr.length()) {
                            val item = arr.optJSONObject(i) ?: continue
                            val imdb = item.optString("id")
                            val qid = item.optString("qid").lowercase()
                            if (!imdb.startsWith("tt")) continue
                            val isSeries = qid.contains("series") || qid == "tv" || qid == "tvminiseries" || qid.contains("mini")
                            val isMovie = !isSeries && (qid == "movie" || qid == "tvmovie" || qid.contains("feature") || qid.contains("film") || qid.isBlank())
                            if (!isSeries && !isMovie) continue
                            val title = item.optString("l").trim()
                            if (title.isBlank()) continue
                            val year = item.optInt("y", 0).takeIf { it > 1900 }?.toString().orEmpty()
                            val rawPoster = item.optJSONObject("i")?.optString("imageUrl").orEmpty()
                            val poster = optimizePosterUrl(rawPoster, imdb, isBackdrop = false)
                            val typeLabel = if (isSeries) "TV Series" else "Movie"
                            list.add(
                                imdb to Track(
                                    id = encodeTrackId(imdb, imdbToTmdbCache[imdb], isSeries = isSeries),
                                    title = title,
                                    artist = if (year.isNotBlank()) "$typeLabel • $year" else typeLabel,
                                    album = if (isSeries) "Raw Series" else "Raw Movie",
                                    durationMs = if (isSeries) 45 * 60_000L else 120 * 60_000L,
                                    artUrl = poster,
                                    genre = if (isSeries) "Raw Series" else "Raw Movie",
                                    itag = 18,
                                    codec = "MP4",
                                    isOfficial = true
                                )
                            )
                        }
                    }
                    list
                }.getOrDefault(emptyList())
            }

            val cinemetaJobs = listOf("movie", "series").map { kind ->
                async {
                    val isSeries = kind == "series"
                    runCatching {
                        val list = mutableListOf<Pair<String, Track>>()
                        val url = "https://v3-cinemeta.strem.io/catalog/$kind/top/search=$enc.json"
                        val body = httpGet(url, timeoutMs = 2800)
                        if (!body.isNullOrBlank()) {
                            val metas = JSONObject(body).optJSONArray("metas") ?: JSONArray()
                            for (i in 0 until metas.length()) {
                                val item = metas.optJSONObject(i) ?: continue
                                val imdb = item.optString("imdb_id").ifBlank { item.optString("id") }
                                if (!imdb.startsWith("tt")) continue
                                val title = item.optString("name").trim()
                                if (title.isBlank()) continue
                                val year = item.optString("releaseInfo").ifBlank { item.optString("year") }.take(4)
                                val moviedbId = item.optString("moviedb_id").takeIf { it.isNotBlank() && it != "null" && it.all(Char::isDigit) }
                                if (!moviedbId.isNullOrBlank()) imdbToTmdbCache[imdb] = moviedbId
                                val poster = optimizePosterUrl(item.optString("poster"), imdb, isBackdrop = false)
                                val runtimeStr = item.optString("runtime")
                                val rating = item.optString("imdbRating")
                                val typeLabel = if (isSeries) "TV Series" else "Movie"
                                val subtitle = buildString {
                                    append(typeLabel)
                                    if (year.isNotBlank()) append(" • $year")
                                    if (rating.isNotBlank()) append(" • IMDb $rating")
                                }
                                list.add(
                                    imdb to Track(
                                        id = encodeTrackId(imdb, moviedbId ?: imdbToTmdbCache[imdb], isSeries = isSeries),
                                        title = title,
                                        artist = subtitle,
                                        album = if (isSeries) "Raw Series" else "Raw Movie",
                                        durationMs = parseRuntimeMs(runtimeStr, defaultMins = if (isSeries) 45L else 120L),
                                        artUrl = poster,
                                        genre = if (isSeries) "Raw Series" else "Raw Movie",
                                        itag = 18,
                                        codec = "MP4",
                                        isOfficial = true
                                    )
                                )
                            }
                        }
                        list
                    }.getOrDefault(emptyList())
                }
            }

            val imdbList = imdbDeferred.await()
            val cinemetaLists = cinemetaJobs.map { it.await() }
            val merged = LinkedHashMap<String, Track>()
            for ((imdb, tr) in imdbList) {
                if (merged.size >= limit) break
                merged[imdb] = tr
            }
            for (cList in cinemetaLists) {
                for ((imdb, tr) in cList) {
                    val existing = merged[imdb]
                    if (existing == null) {
                        if (merged.size < limit) merged[imdb] = tr
                    } else {
                        val fastArt = if (existing.artUrl.contains("media-amazon.com")) existing.artUrl else tr.artUrl
                        merged[imdb] = tr.copy(artUrl = fastArt)
                    }
                }
            }
            merged.values.take(limit)
        }
    }

    /**
     * Fetches full Netflix/Prime-style preview info (backdrop, synopsis, rating, genres, cast,
     * and full Seasons + Episodes via Cinemeta + TVMaze fallback) and pre-warms TMDB ID for instant playback.
     */
    suspend fun fetchTitlePreview(track: Track): TitlePreview = withContext(Dispatchers.IO) {
        val parsed = parseTrackId(track.id)
        val cacheKey = "${parsed.imdbId}_${parsed.isSeries}"
        previewCache[cacheKey]?.let { return@withContext it }

        val kind = if (parsed.isSeries) "series" else "movie"
        var title = track.title
        var year = Regex("\\b(19|20)\\d{2}\\b").find(track.artist)?.value.orEmpty()
        var rating = ""
        var runtime = if (parsed.isSeries) "45 min" else "120 min"
        var poster = optimizePosterUrl(track.artUrl, parsed.imdbId, isBackdrop = false)
        var backdrop = optimizePosterUrl("", parsed.imdbId, isBackdrop = true)
        var description = ""
        var genres = emptyList<String>()
        var cast = emptyList<String>()
        var tmdbId = parsed.tmdbId ?: imdbToTmdbCache[parsed.imdbId].orEmpty()
        var seasons = emptyList<SeasonItem>()

        for (host in listOf("https://v3-cinemeta.strem.io", "https://cinemeta-live.strem.io")) {
            val body = httpGet("$host/meta/$kind/${parsed.imdbId}.json", timeoutMs = 4200)
            if (body.isNullOrBlank()) continue
            val meta = runCatching { JSONObject(body).optJSONObject("meta") }.getOrNull() ?: continue
            title = meta.optString("name").ifBlank { title }
            year = meta.optString("releaseInfo").ifBlank { meta.optString("year") }.take(9).ifBlank { year }
            rating = meta.optString("imdbRating").ifBlank { rating }
            runtime = meta.optString("runtime").ifBlank { runtime }
            poster = optimizePosterUrl(meta.optString("poster").ifBlank { poster }, parsed.imdbId, isBackdrop = false)
            backdrop = optimizePosterUrl(meta.optString("background").ifBlank { backdrop }, parsed.imdbId, isBackdrop = true)
            description = meta.optString("description").ifBlank { description }
            val mId = meta.optString("moviedb_id").takeIf { it.isNotBlank() && it != "null" && it.all(Char::isDigit) }
            if (!mId.isNullOrBlank()) {
                tmdbId = mId
                imdbToTmdbCache[parsed.imdbId] = mId
            }

            val genresArr = meta.optJSONArray("genres") ?: meta.optJSONArray("genre")
            if (genresArr != null) {
                genres = (0 until genresArr.length()).mapNotNull { genresArr.optString(it).takeIf { g -> g.isNotBlank() } }.take(5)
            }
            val castArr = meta.optJSONArray("cast")
            if (castArr != null) {
                cast = (0 until castArr.length()).mapNotNull { castArr.optString(it).takeIf { c -> c.isNotBlank() } }.take(8)
            }

            if (parsed.isSeries) {
                val videos = meta.optJSONArray("videos")
                if (videos != null && videos.length() > 0) {
                    val seasonMap = LinkedHashMap<Int, MutableList<EpisodeItem>>()
                    for (i in 0 until videos.length()) {
                        val v = videos.optJSONObject(i) ?: continue
                        val s = v.optInt("season", 0)
                        val e = v.optInt("episode", v.optInt("number", 0))
                        if (s <= 0 || e <= 0) continue
                        val epTitle = v.optString("name").ifBlank { v.optString("title") }.ifBlank { "Episode $e" }
                        val epOverview = v.optString("overview").ifBlank { v.optString("description") }
                        val epThumb = optimizePosterUrl(v.optString("thumbnail").ifBlank { backdrop }, parsed.imdbId, isBackdrop = true)
                        val epReleased = v.optString("released").take(10)
                        seasonMap.getOrPut(s) { mutableListOf() }.add(
                            EpisodeItem(
                                season = s,
                                number = e,
                                title = epTitle,
                                overview = epOverview,
                                thumbnail = epThumb,
                                runtime = runtime,
                                released = epReleased
                            )
                        )
                    }
                    seasons = seasonMap.entries
                        .sortedBy { it.key }
                        .map { (sNum, eps) ->
                            SeasonItem(
                                number = sNum,
                                name = "Season $sNum",
                                episodes = eps.sortedBy { it.number }
                            )
                        }
                }
            }
            break
        }

        if (parsed.isSeries && seasons.isEmpty() && parsed.imdbId.startsWith("tt")) {
            seasons = fetchTvMazeSeasons(parsed.imdbId, backdrop, runtime)
        }

        if (tmdbId.isBlank() && parsed.imdbId.isNotBlank()) {
            tmdbId = resolveTmdbIdFromImdb(parsed.imdbId, parsed.isSeries).orEmpty()
        }

        val preview = TitlePreview(
            imdbId = parsed.imdbId,
            tmdbId = tmdbId,
            isSeries = parsed.isSeries,
            title = title,
            year = year,
            rating = rating,
            runtime = runtime,
            poster = poster,
            backdrop = backdrop,
            description = description,
            genres = genres,
            cast = cast,
            seasons = seasons
        )
        previewCache[cacheKey] = preview
        preview
    }

    private fun fetchTvMazeSeasons(imdbId: String, defaultBackdrop: String, defaultRuntime: String): List<SeasonItem> {
        return runCatching {
            val lookupBody = httpGet(
                "https://api.tvmaze.com/lookup/shows?imdb=${URLEncoder.encode(imdbId, "UTF-8")}",
                timeoutMs = 3800
            ) ?: return emptyList()
            val showId = JSONObject(lookupBody).optInt("id", 0)
            if (showId <= 0) return emptyList()
            val epsBody = httpGet("https://api.tvmaze.com/shows/$showId/episodes", timeoutMs = 4200)
                ?: return emptyList()
            val epsArr = JSONArray(epsBody)
            val seasonMap = LinkedHashMap<Int, MutableList<EpisodeItem>>()
            for (i in 0 until epsArr.length()) {
                val ep = epsArr.optJSONObject(i) ?: continue
                val s = ep.optInt("season", 0)
                val e = ep.optInt("number", 0)
                if (s <= 0 || e <= 0) continue
                val epTitle = ep.optString("name").ifBlank { "Episode $e" }
                val rawSummary = ep.optString("summary").replace(Regex("<[^>]+>"), "").trim()
                val epThumb = ep.optJSONObject("image")?.optString("medium").orEmpty().ifBlank { defaultBackdrop }
                val epRuntime = ep.optInt("runtime", 0).takeIf { it > 0 }?.let { "$it min" } ?: defaultRuntime
                val airdate = ep.optString("airdate").take(10)
                seasonMap.getOrPut(s) { mutableListOf() }.add(
                    EpisodeItem(
                        season = s,
                        number = e,
                        title = epTitle,
                        overview = rawSummary,
                        thumbnail = epThumb,
                        runtime = epRuntime,
                        released = airdate
                    )
                )
            }
            seasonMap.entries.sortedBy { it.key }.map { (sNum, eps) ->
                SeasonItem(
                    number = sNum,
                    name = "Season $sNum",
                    episodes = eps.sortedBy { it.number }
                )
            }
        }.getOrDefault(emptyList())
    }

    /**
     * Fetches the best OpenSubtitles v3 (.srt) subtitle URL for a Movie or TV Episode
     * when VidLink's stream response does not bundle an inline VTT file.
     */
    fun fetchOpenSubtitlesUrl(trackId: String): String? {
        val parsed = parseTrackId(trackId)
        val imdb = parsed.imdbId
        if (!imdb.startsWith("tt")) return null
        val type = if (parsed.isSeries) "series" else "movie"
        val subQueryId = if (parsed.isSeries) "$imdb:${parsed.season}:${parsed.episode}" else imdb
        return runCatching {
            val encId = URLEncoder.encode(subQueryId, "UTF-8")
            val body = httpGet(
                url = "https://opensubtitles-v3.strem.io/subtitles/$type/$encId.json",
                timeoutMs = 4000
            ) ?: return null
            val subs = JSONObject(body).optJSONArray("subtitles") ?: return null
            var bestEn: String? = null
            var bestAny: String? = null
            for (i in 0 until subs.length()) {
                val s = subs.optJSONObject(i) ?: continue
                val url = s.optString("url").trim()
                if (!url.startsWith("http")) continue
                val lang = s.optString("lang").lowercase()
                if (lang == "eng" || lang == "en") {
                    bestEn = url
                    break
                }
                if (bestAny == null) bestAny = url
            }
            bestEn ?: bestAny
        }.getOrNull()
    }

    /**
     * Resolves a direct raw playable video stream (Progressive MP4 or Master HLS) for a Movie or TV Episode.
     * Runs VidLink, Videasy, VidZee, and VidSrc Addon in PARALLEL. Defaults to lowest-quality-first
     * (unless [maxHeight] is set to a higher cap) to minimise buffering stalls.
     *
     * @param maxHeight Maximum video height in pixels (e.g. 240, 360, 480, 720, 1080, Int.MAX_VALUE).
     *                  Matches the [MovieStreamQuality.maxHeight] setting.
     */
    suspend fun resolveRawMovieStream(
        track: Track,
        forceRefresh: Boolean = false,
        maxHeight: Int = 240
    ): RawMovieStream? =
        withContext(Dispatchers.IO) {
            val now = System.currentTimeMillis()
            val failedSet = failedUrlsByTrackId[track.id].orEmpty()
            val requestedLanguage = normalizeAudioLanguage(track.preferredAudioLanguage)?.code
                ?: track.preferredAudioLanguage.trim().lowercase(Locale.ROOT).takeIf { it.isNotBlank() }
            val requestedProvider = getPreferredProviderForTrack(track.id)?.lowercase(Locale.ROOT).orEmpty()
            val streamCacheKey = "${track.id}#${requestedLanguage.orEmpty()}#$requestedProvider#$maxHeight"

            if (!forceRefresh) {
                streamCache[streamCacheKey]?.let { (ts, cached) ->
                    if (now - ts < STREAM_CACHE_TTL_MS && cached.streamUrl !in failedSet) {
                        return@withContext cached
                    }
                }
            }

            var candidates = loadMovieCandidates(track, forceRefresh = forceRefresh)
            if (!requestedLanguage.isNullOrBlank()) {
                candidates = enrichAudioLanguageMetadata(candidates)
                if (candidates.isNotEmpty()) candidateListCache[track.id] = now to candidates
            }
            val langFiltered = candidates.filter { candidate ->
                candidate.streamUrl !in failedSet &&
                    (requestedLanguage == null || candidate.supportsAudioLanguage(requestedLanguage))
            }.ifEmpty {
                candidates.filter { it.streamUrl !in failedSet }
            }
            if (langFiltered.isEmpty()) return@withContext null

            val providerFiltered = if (requestedProvider.isNotBlank()) {
                langFiltered.filter { extractProviderTag(it.qualityLabel).equals(requestedProvider, ignoreCase = true) }
                    .ifEmpty { langFiltered }
            } else {
                langFiltered
            }

            val preferred = pickByHeight(providerFiltered, maxHeight) ?: return@withContext null
            val hostAlternatives = providerFiltered
                .filter { it.streamUrl != preferred.streamUrl }
                .sortedWith(
                    compareBy<RawMovieStream> {
                        val h = qualityHeight(it.qualityLabel) ?: it.qualityScore
                        if (h <= maxHeight || maxHeight == Int.MAX_VALUE) 0 else 1
                    }.thenBy { it.qualityScore }
                        .thenBy { if (it.qualityLabel.contains("HEVC", ignoreCase = true)) 1 else 0 }
                )
                .distinctBy { runCatching { URL(it.streamUrl).host.lowercase(Locale.ROOT) }.getOrDefault(it.streamUrl) }
                .take(5)
            val probeTargets = listOf(preferred) + hostAlternatives
            val verified = coroutineScope {
                probeTargets.map { candidate ->
                    async(Dispatchers.IO) { candidate to probeAndNormalizeCandidate(candidate) }
                }.awaitAll()
            }
            val chosen = verified.firstOrNull { (cand, res) -> cand.streamUrl == preferred.streamUrl && res != null }?.second
                ?: verified.firstNotNullOfOrNull { it.second }
                ?: run {
                    val unprobed = langFiltered.filter { cand -> probeTargets.none { it.streamUrl == cand.streamUrl } }.take(4)
                    if (unprobed.isNotEmpty()) {
                        coroutineScope {
                            unprobed.map { c -> async(Dispatchers.IO) { probeAndNormalizeCandidate(c) } }.awaitAll()
                        }.firstOrNull { it != null }
                    } else null
                }
                ?: preferred

            val finalStream = chosen
            Log.i(
                TAG,
                "Resolved ${providerFiltered.size} candidates for '${track.title}'; " +
                    "language=${requestedLanguage ?: "auto"}, provider=${requestedProvider.ifBlank { "auto" }}, cap=${maxHeight}p, selected=${chosen.qualityLabel}"
            )
            recordStreamHeaders(finalStream)
            streamCache[streamCacheKey] = now to finalStream
            finalStream
        }

    /** Discovers supported audio languages AND available streaming providers cleanly in parallel. */
    suspend fun fetchAvailableLanguagesAndProviders(track: Track): MovieDetailDiscovery = withContext(Dispatchers.IO) {
        val rawCandidates = withTimeoutOrNull(18_000L) {
            loadMovieCandidates(track)
        }.orEmpty()
        if (rawCandidates.isEmpty()) {
            return@withContext MovieDetailDiscovery(emptyList(), emptyList())
        }
        val hlsFirstOrder = rawCandidates.sortedBy { c ->
            if (c.isHls || !c.streamUrl.contains(".mp4", ignoreCase = true)) 0 else 1
        }
        val candidates = withTimeoutOrNull(7_000L) {
            enrichAudioLanguageMetadata(hlsFirstOrder)
        } ?: hlsFirstOrder
        if (candidates.isNotEmpty()) {
            candidateListCache[track.id] = System.currentTimeMillis() to candidates.sortedBy { it.qualityScore }
        }
        val langs = candidates.flatMap { candidate ->
            buildList {
                candidate.audioLanguage?.let(::add)
                addAll(candidate.availableAudioLanguages)
            }
        }.distinctBy { it.code }.sortedBy { it.label }
        val providers = candidates.map { extractProviderTag(it.qualityLabel) }.distinct()
        MovieDetailDiscovery(languages = langs, providers = providers)
    }

    /** Returns only languages explicitly reported by providers or advertised in HLS audio renditions. */
    suspend fun fetchAvailableAudioLanguages(track: Track): List<MovieAudioLanguage> =
        fetchAvailableLanguagesAndProviders(track).languages

    private suspend fun loadMovieCandidates(track: Track, forceRefresh: Boolean = false): List<RawMovieStream> {
        val now = System.currentTimeMillis()
        val failedSet = failedUrlsByTrackId[track.id].orEmpty()
        if (!forceRefresh) {
            candidateListCache[track.id]?.let { (ts, list) ->
                if (now - ts < STREAM_CACHE_TTL_MS) {
                    return list.filter { it.streamUrl !in failedSet }
                }
            }
        }

        val parsed = parseTrackId(track.id)
        val tmdbId = parsed.tmdbId?.takeIf { it.isNotBlank() }
            ?: resolveTmdbIdFromImdb(parsed.imdbId, parsed.isSeries)
        val hlsAllowed = InnerTubeStreamExtractor.isHlsSupported
        val cleanTitle = track.title.substringBefore(" • ").trim()
        val trackYear = Regex("""\b(19|20)\d{2}\b""").find(track.artist)?.value.orEmpty()

        val allCandidates: List<RawMovieStream> = coroutineScope {
            val vidlinkJob = async(Dispatchers.IO) {
                if (tmdbId != null) {
                    withTimeoutOrNull(14_000L) {
                        runCatching { extractVidlinkCandidates(tmdbId, parsed) }.getOrDefault(emptyList())
                    }.orEmpty()
                } else emptyList()
            }
            val videasyJob = async(Dispatchers.IO) {
                if (tmdbId != null) {
                    withTimeoutOrNull(14_000L) {
                        runCatching { extractVideasyCandidates(tmdbId, parsed.imdbId, parsed, cleanTitle, trackYear) }.getOrDefault(emptyList())
                    }.orEmpty()
                } else emptyList()
            }
            val vidzeeJob = async(Dispatchers.IO) {
                if (tmdbId != null) {
                    withTimeoutOrNull(12_000L) {
                        runCatching { extractVidzeeCandidates(tmdbId, parsed) }.getOrDefault(emptyList())
                    }.orEmpty()
                } else emptyList()
            }
            val vixsrcJob = async(Dispatchers.IO) {
                if (tmdbId != null && hlsAllowed) {
                    withTimeoutOrNull(12_000L) {
                        runCatching { extractVixsrcCandidates(tmdbId, parsed) }.getOrDefault(emptyList())
                    }.orEmpty()
                } else emptyList()
            }
            val hexaJob = async(Dispatchers.IO) {
                if (tmdbId != null) {
                    withTimeoutOrNull(12_000L) {
                        runCatching { extractHexaCandidates(tmdbId, parsed) }.getOrDefault(emptyList())
                    }.orEmpty()
                } else emptyList()
            }
            val yflixJob = async(Dispatchers.IO) {
                if (tmdbId != null || parsed.imdbId.startsWith("tt")) {
                    withTimeoutOrNull(14_000L) {
                        runCatching { extractYflixCandidates(tmdbId.orEmpty(), parsed.imdbId, parsed) }.getOrDefault(emptyList())
                    }.orEmpty()
                } else emptyList()
            }
            val dahmerJob = async(Dispatchers.IO) {
                if (cleanTitle.isNotBlank()) {
                    withTimeoutOrNull(12_000L) {
                        runCatching { extractDahmerCandidates(cleanTitle, trackYear, parsed) }.getOrDefault(emptyList())
                    }.orEmpty()
                } else emptyList()
            }
            val vidsrcJob = async(Dispatchers.IO) {
                if (parsed.imdbId.startsWith("tt")) {
                    withTimeoutOrNull(10_000L) {
                        runCatching { extractVidSrcAddonCandidates(parsed.imdbId, parsed) }.getOrDefault(emptyList())
                    }.orEmpty()
                } else emptyList()
            }
            val extraAddonJob = async(Dispatchers.IO) {
                if (parsed.imdbId.startsWith("tt")) {
                    withTimeoutOrNull(9_000L) {
                        runCatching { extractAdditionalStremioCandidates(parsed.imdbId, parsed) }.getOrDefault(emptyList())
                    }.orEmpty()
                } else emptyList()
            }
            val archiveJob = async(Dispatchers.IO) {
                if (!parsed.isSeries && cleanTitle.isNotBlank()) {
                    withTimeoutOrNull(7_000L) {
                        runCatching { extractArchiveOrgCandidates(cleanTitle, trackYear) }.getOrDefault(emptyList())
                    }.orEmpty()
                } else emptyList()
            }
            vidlinkJob.await() +
                videasyJob.await() +
                vidzeeJob.await() +
                vixsrcJob.await() +
                hexaJob.await() +
                yflixJob.await() +
                dahmerJob.await() +
                vidsrcJob.await() +
                extraAddonJob.await() +
                archiveJob.await()
        }

        val initialCandidates = if (allCandidates.isNotEmpty()) {
            allCandidates
        } else {
            val sniffed = extractWebViewEmbedSniffedCandidates(tmdbId, parsed)
            sniffed.ifEmpty {
                extractYoutubeFullFeatureCandidates(cleanTitle, trackYear, parsed, track.durationMs)
            }
        }

        val sorted = initialCandidates
            .filter { it.streamUrl.startsWith("http") && (!it.isHls || hlsAllowed) && it.streamUrl !in failedSet }
            .distinctBy { "${it.streamUrl}|${it.audioLanguage?.code.orEmpty()}" }
            .sortedWith(
                compareBy<RawMovieStream> { it.qualityScore }
                    .thenBy { if (it.qualityLabel.contains("HEVC", ignoreCase = true) || it.qualityLabel.contains("MKV", ignoreCase = true)) 1 else 0 }
                    .thenBy { it.qualityLabel }
            )
        sorted.forEach { recordStreamHeaders(it) }
        // Empty provider responses are often transient and must be retried on the next attempt.
        if (sorted.isNotEmpty()) candidateListCache[track.id] = now to sorted
        return sorted
    }

    /**
     * Full-feature YouTube fallback for obscure/rare indie movies that are missing from direct movie CDNs.
     * Strictly requires feature-length uploads matching title tokens so trailers/short clips never match.
     */
    private suspend fun extractYoutubeFullFeatureCandidates(
        title: String,
        year: String,
        parsed: ParsedTrackMeta,
        expectedDurationMs: Long
    ): List<RawMovieStream> {
        val clean = title.replace(Regex("[^A-Za-z0-9\\s]"), " ").replace(Regex("\\s+"), " ").trim()
        if (clean.length < 3) return emptyList()
        val expectedTokens = clean.lowercase(Locale.ROOT).split(' ').filter { it.length >= 3 }.toSet()
        val minDurationSec = when {
            parsed.isSeries -> 8 * 60
            expectedDurationMs >= 30 * 60_000L -> 20 * 60
            else -> 10 * 60
        }
        val query = if (parsed.isSeries) {
            "$clean season ${parsed.season} episode ${parsed.episode}".trim()
        } else {
            listOf(clean, year, "full movie").filter { it.isNotBlank() }.joinToString(" ")
        }
        val hits = runCatching { InnerTubeStreamExtractor.searchAllYoutubeVideos(query, limit = 8) }
            .getOrDefault(emptyList())
        val matching = hits.filter { cand ->
            val candTokens = cand.title.lowercase(Locale.ROOT)
                .replace(Regex("[^a-z0-9\\s]"), " ")
                .split(' ')
                .filter { it.length >= 3 }
                .toSet()
            val matchCount = expectedTokens.count { it in candTokens }
            val minMatch = if (expectedTokens.size <= 2) expectedTokens.size else ((expectedTokens.size * 2 + 2) / 3)
            cand.durationSeconds >= minDurationSec &&
                cand.videoId.isNotBlank() &&
                (expectedTokens.isEmpty() || matchCount >= minMatch)
        }.take(2)
        val out = mutableListOf<RawMovieStream>()
        for (item in matching) {
            val streamUrl = runCatching {
                InnerTubeStreamExtractor.resolveRawVideoStreamById(
                    videoId = item.videoId,
                    forceRefresh = false,
                    allowHlsFallback = true
                ).getOrNull()
            }.getOrNull()
            if (!streamUrl.isNullOrBlank()) {
                val isHls = streamUrl.contains(".m3u8", ignoreCase = true)
                out.add(
                    RawMovieStream(
                        streamUrl = streamUrl,
                        referer = "https://www.youtube.com/",
                        origin = "https://www.youtube.com",
                        isHls = isHls,
                        qualityLabel = if (isHls) "YouTube HLS" else "YouTube Full",
                        qualityScore = 720,
                        keepExplicitHeaders = false
                    )
                )
            }
        }
        return out
    }

    private suspend fun enrichAudioLanguageMetadata(
        candidates: List<RawMovieStream>
    ): List<RawMovieStream> = coroutineScope {
        val enriched = candidates.map { candidate ->
            async(Dispatchers.IO) {
                val mayContainHls = candidate.isHls ||
                    candidate.streamUrl.contains(".m3u8", ignoreCase = true) ||
                    candidate.streamUrl.contains("playlist", ignoreCase = true)
                if (!mayContainHls || candidate.availableAudioLanguages.isNotEmpty()) {
                    return@async candidate
                }
                val cachedLanguages = audioLanguagesByPlaylistUrl[candidate.streamUrl]
                if (cachedLanguages != null) {
                    return@async if (cachedLanguages.isEmpty()) candidate
                    else candidate.copy(availableAudioLanguages = cachedLanguages)
                }
                val stripHeaders = !candidate.keepExplicitHeaders && shouldStripReferer(candidate.streamUrl)
                val headers = buildMap {
                    put("Accept", "application/vnd.apple.mpegurl, application/x-mpegURL, text/plain, */*")
                    if (!stripHeaders) {
                        candidate.referer?.let { put("Referer", it) }
                        candidate.origin?.let { put("Origin", it) }
                    }
                }
                val playlist = httpGet(candidate.streamUrl, timeoutMs = 6_000, extraHeaders = headers)
                val languages = playlist?.let(::parseHlsAudioLanguages).orEmpty()
                // Cache only a successfully fetched playlist; timeouts and HTTP errors stay retryable.
                if (playlist != null) audioLanguagesByPlaylistUrl[candidate.streamUrl] = languages
                if (languages.isEmpty()) candidate else candidate.copy(availableAudioLanguages = languages)
            }
        }.awaitAll()
        return@coroutineScope enriched
    }

    internal fun RawMovieStream.supportsAudioLanguage(languageCode: String): Boolean {
        val requested = normalizeAudioLanguage(languageCode)?.code ?: languageCode.trim().lowercase(Locale.ROOT)
        return audioLanguage?.code == requested || availableAudioLanguages.any { it.code == requested }
    }

    private val audioLanguageNames = mapOf(
        "ar" to "Arabic", "bn" to "Bengali", "zh" to "Chinese", "de" to "German",
        "en" to "English", "es" to "Spanish", "fr" to "French", "gu" to "Gujarati",
        "hi" to "Hindi", "id" to "Indonesian", "it" to "Italian", "ja" to "Japanese",
        "kn" to "Kannada", "ko" to "Korean", "ml" to "Malayalam", "mr" to "Marathi",
        "pa" to "Punjabi", "pt" to "Portuguese", "ru" to "Russian", "ta" to "Tamil",
        "te" to "Telugu", "th" to "Thai", "tr" to "Turkish", "ur" to "Urdu",
        "vi" to "Vietnamese"
    )

    private val audioLanguageAliases = buildMap {
        audioLanguageNames.forEach { (code, name) ->
            put(code, code)
            put(name.lowercase(Locale.ROOT), code)
        }
        mapOf(
            "ara" to "ar", "ben" to "bn", "chi" to "zh", "zho" to "zh",
            "deu" to "de", "ger" to "de", "eng" to "en", "spa" to "es",
            "fra" to "fr", "fre" to "fr", "guj" to "gu", "hin" to "hi",
            "ind" to "id", "ita" to "it", "jpn" to "ja", "kan" to "kn",
            "kor" to "ko", "mal" to "ml", "mar" to "mr", "pan" to "pa",
            "por" to "pt", "rus" to "ru", "tam" to "ta", "tel" to "te",
            "tha" to "th", "tur" to "tr", "urd" to "ur", "vie" to "vi"
        ).forEach { (iso3, code) -> put(iso3, code) }
    }

    internal fun normalizeAudioLanguage(rawValue: String?): MovieAudioLanguage? {
        val raw = rawValue?.trim().orEmpty()
        if (raw.isBlank() || raw.equals("auto", true) || raw.equals("default", true) ||
            raw.equals("original", true) || raw.equals("unknown", true) || raw.equals("und", true) ||
            raw.equals("null", true) || raw.equals("n/a", true)
        ) return null

        val cleaned = raw.lowercase(Locale.ROOT).replace('_', '-').trim()
        val aliasCode = audioLanguageAliases[cleaned]
            ?: audioLanguageAliases[cleaned.substringBefore('-')]
            ?: audioLanguageNames.entries.firstOrNull { (_, name) ->
                Regex("\\b${Regex.escape(name.lowercase(Locale.ROOT))}\\b").containsMatchIn(cleaned)
            }?.key
        val code = aliasCode ?: cleaned.substringBefore('-').takeIf { it.matches(Regex("[a-z]{2,3}")) }
            ?: return null
        // Known ISO-639-2 aliases were mapped above. Keep unfamiliar three-letter codes intact;
        // truncating them could turn one language into an unrelated two-letter language.
        val canonicalCode = code
        val label = audioLanguageNames[canonicalCode]
            ?: Locale(canonicalCode).getDisplayLanguage(Locale.ENGLISH).takeIf { it.isNotBlank() }
                ?.replaceFirstChar { it.uppercase(Locale.ROOT) }
            ?: raw
        return MovieAudioLanguage(canonicalCode, label)
    }

    /** Free-form labels such as "HD" or "Dub" are not explicit language declarations. */
    private fun normalizeKnownAudioLanguage(rawValue: String?): MovieAudioLanguage? {
        val cleaned = rawValue?.trim()?.lowercase(Locale.ROOT)?.replace('_', '-').orEmpty()
        if (cleaned.isBlank()) return null
        val code = audioLanguageAliases[cleaned]
            ?: audioLanguageAliases[cleaned.substringBefore('-')]
            ?: audioLanguageNames.entries.firstOrNull { (_, name) ->
                Regex("\\b${Regex.escape(name.lowercase(Locale.ROOT))}\\b").containsMatchIn(cleaned)
            }?.key
        return code?.let(::normalizeAudioLanguage)
    }

    fun audioLanguageLabel(code: String): String = normalizeAudioLanguage(code)?.label ?: code

    internal fun parseHlsAudioLanguages(playlist: String): List<MovieAudioLanguage> {
        if (!playlist.lineSequence().any { it.trim().startsWith("#EXTM3U") }) return emptyList()
        return playlist.lineSequence()
            .map { it.trim() }
            .filter { it.startsWith("#EXT-X-MEDIA:") }
            .mapNotNull { line ->
                val attributes = Regex("([A-Z0-9-]+)=(\"[^\"]*\"|[^,]*)")
                    .findAll(line.substringAfter(':'))
                    .associate { match ->
                        match.groupValues[1] to match.groupValues[2].removeSurrounding("\"")
                    }
                if (!attributes["TYPE"].equals("AUDIO", ignoreCase = true)) return@mapNotNull null
                normalizeAudioLanguage(attributes["LANGUAGE"])
                    ?: normalizeKnownAudioLanguage(attributes["NAME"])
            }
            .distinctBy { it.code }
            .toList()
    }

    internal fun isLikelyShortClip(actualDurationMs: Long, expectedDurationMs: Long): Boolean {
        if (actualDurationMs <= 0L || expectedDurationMs < 45 * 60_000L) return false
        return actualDurationMs < 4 * 60_000L
    }

    /**
     * Selects the best stream whose label-parsed pixel height is ≤ [maxHeight].
     * Falls back to the lowest available if nothing fits under the cap.
     */
    private fun pickByHeight(candidates: List<RawMovieStream>, maxHeight: Int): RawMovieStream? {
        if (candidates.isEmpty()) return null
        val sorted = candidates.sortedWith(
            compareBy<RawMovieStream> { it.qualityScore }
                .thenByDescending { if (it.qualityLabel.contains("HEVC", ignoreCase = true) || it.qualityLabel.contains("MKV", ignoreCase = true)) 1 else 0 }
                .thenBy { it.qualityLabel }
        )
        return if (maxHeight == Int.MAX_VALUE) {
            sorted.last() // Best available (AVC/H.264 wins same-height ties over HEVC/MKV)
        } else {
            // Pick up to maxHeight (default 240p -> lowest available first); fall back to lowest AVC-preferred stream
            val fitting = sorted.filter { (qualityHeight(it.qualityLabel) ?: it.qualityScore) <= maxHeight }
            fitting.lastOrNull()
                ?: candidates.minWithOrNull(
                    compareBy<RawMovieStream> { it.qualityScore }
                        .thenBy { if (it.qualityLabel.contains("HEVC", ignoreCase = true) || it.qualityLabel.contains("MKV", ignoreCase = true)) 1 else 0 }
                )
        }
    }

    internal fun qualityHeight(label: String): Int? {
        if (label.contains("4k", ignoreCase = true)) return 2160
        return Regex("(?i)(?<![\\d.])(240|360|480|720|1080|1440|2160)\\s*p?")
            .find(label)
            ?.groupValues
            ?.getOrNull(1)
            ?.toIntOrNull()
    }

    /**
     * Resolves direct downloadable progressive MP4 URLs (non-HLS) across all active movie providers,
     * honoring user language & provider selection and falling back cleanly to YouTube full-feature uploads.
     */
    suspend fun resolveDownloadableMovieMp4Candidates(track: Track): List<String> =
        withContext(Dispatchers.IO) {
            val allCandidates = loadMovieCandidates(track)
            val requestedLang = normalizeAudioLanguage(track.preferredAudioLanguage)?.code
                ?: track.preferredAudioLanguage.trim().lowercase(Locale.ROOT).takeIf { it.isNotBlank() }
            val requestedProvider = getPreferredProviderForTrack(track.id)?.lowercase(Locale.ROOT).orEmpty()

            val directMp4s = allCandidates
                .filter { !it.isHls && !it.streamUrl.contains(".m3u8", ignoreCase = true) }
                .sortedWith(
                    compareByDescending<RawMovieStream> {
                        if (requestedProvider.isNotBlank() && extractProviderTag(it.qualityLabel).equals(requestedProvider, ignoreCase = true)) 1 else 0
                    }.thenByDescending {
                        if (!requestedLang.isNullOrBlank() && it.supportsAudioLanguage(requestedLang)) 1 else 0
                    }.thenByDescending { it.qualityScore }
                )

            directMp4s.forEach { recordStreamHeaders(it) }
            val verifiedUrls = mutableListOf<String>()
            for (cand in directMp4s.take(8)) {
                val probed = probeAndNormalizeCandidate(cand)
                if (probed != null && !probed.isHls && !probed.streamUrl.contains(".m3u8", ignoreCase = true)) {
                    recordStreamHeaders(probed)
                    verifiedUrls.add(probed.streamUrl)
                }
            }
            if (verifiedUrls.isNotEmpty()) return@withContext verifiedUrls.distinct()
            if (directMp4s.isNotEmpty()) return@withContext directMp4s.map { it.streamUrl }.distinct()

            // Last resort if all direct CDNs only served HLS: look for progressive full-feature MP4 on YouTube
            val parsed = parseTrackId(track.id)
            val cleanTitle = track.title.substringBefore(" • ").trim()
            val trackYear = Regex("""\b(19|20)\d{2}\b""").find(track.artist)?.value.orEmpty()
            val ytFallback = extractYoutubeFullFeatureCandidates(cleanTitle, trackYear, parsed, track.durationMs)
                .filter { !it.isHls && !it.streamUrl.contains(".m3u8", ignoreCase = true) }
                .map { it.streamUrl }
            ytFallback.distinct()
        }

    private fun readSourceAudioLanguage(source: JSONObject, fallbackText: String = ""): MovieAudioLanguage? {
        val keys = listOf("language", "lang", "audioLanguage", "audio_lang", "languageCode", "audio")
        for (key in keys) {
            val value = source.opt(key)
            val raw = when (value) {
                is String -> value
                is JSONObject -> value.optString("language").ifBlank { value.optString("lang") }
                    .ifBlank { value.optString("code") }.ifBlank { value.optString("label") }
                else -> ""
            }
            normalizeAudioLanguage(raw)?.let { return it }
        }
        return normalizeKnownAudioLanguage(fallbackText)
    }

    /**
     * Extracts streams from Videasy provider across 8 geo-distributed servers in parallel.
     * API: api.wecollege.net/{server}/sources → decode via enc-dec.app/api/dec-videasy
     */
    private suspend fun extractVideasyCandidates(
        tmdbId: String,
        imdbId: String,
        parsed: ParsedTrackMeta,
        title: String = "",
        year: String = ""
    ): List<RawMovieStream> = coroutineScope {
        val servers = listOf(
            Triple("miami", "", ""),
            Triple("boise", "", ""),
            Triple("vegas", "", ""),
            Triple("austin", "English", "en"),
            Triple("delhi", "Hindi", "hi"),
            Triple("mumbai", "Hindi / Indian", "hi"),
            Triple("tokyo", "Japanese", "ja"),
            Triple("seoul", "Korean", "ko")
        )
        val mediaType = if (parsed.isSeries) "tv" else "movie"
        val encTitle = URLEncoder.encode(title.substringBefore(" • ").trim().ifBlank { "Movie" }, "UTF-8")
        val encYear = URLEncoder.encode(year.ifBlank { "2024" }, "UTF-8")
        val jobs = servers.map { (server, defaultLangLabel, defaultLangCode) ->
            async(Dispatchers.IO) {
                withTimeoutOrNull(8_000L) {
                runCatching {
                    val url = buildString {
                        append("https://api.wecollege.net/$server/sources?")
                        append("title=$encTitle&mediaType=$mediaType&year=$encYear")
                        if (parsed.isSeries) {
                            append("&episodeId=${parsed.episode}&seasonId=${parsed.season}")
                        }
                        append("&tmdbId=${URLEncoder.encode(tmdbId, "UTF-8")}")
                        append("&imdbId=${URLEncoder.encode(imdbId, "UTF-8")}")
                    }
                    val body = httpGet(
                        url = url,
                        timeoutMs = 7000,
                        extraHeaders = mapOf(
                            "Referer" to "https://player.videasy.net/",
                            "Origin" to "https://player.videasy.net"
                        )
                    ) ?: return@runCatching emptyList<RawMovieStream>()
                    val decoded = httpPost(
                        url = "https://enc-dec.app/api/dec-videasy",
                        jsonBody = """{"text":${JSONObject.quote(body)},"id":${JSONObject.quote(tmdbId)}}""",
                        timeoutMs = 7000
                    ) ?: body
                    val root = runCatching { JSONObject(decoded) }.getOrNull()
                        ?: runCatching { JSONObject(body) }.getOrNull()
                        ?: return@runCatching emptyList<RawMovieStream>()
                    val result = root.optJSONObject("result") ?: root
                    val sources = result.optJSONArray("sources") ?: return@runCatching emptyList<RawMovieStream>()
                    val captionVtt = run {
                        val subs = result.optJSONArray("subtitles") ?: result.optJSONArray("tracks")
                        var en: String? = null
                        var any: String? = null
                        if (subs != null) for (i in 0 until subs.length()) {
                            val s = subs.optJSONObject(i) ?: continue
                            val u = s.optString("url").ifBlank { s.optString("file") }.trim().takeIf { it.startsWith("http") } ?: continue
                            val lang = s.optString("lang").ifBlank { s.optString("language") }.lowercase()
                            if (lang.contains("en")) { en = u; break }
                            if (any == null) any = u
                        }
                        en ?: any
                    }
                    val out = mutableListOf<RawMovieStream>()
                    for (i in 0 until sources.length()) {
                        val src = sources.optJSONObject(i) ?: continue
                        val srcUrl = src.optString("url").ifBlank { src.optString("file") }.trim().takeIf { it.startsWith("http") } ?: continue
                        val quality = src.optString("quality").ifBlank { src.optString("label").ifBlank { "unknown" } }
                        val isHls = srcUrl.contains(".m3u8", ignoreCase = true)
                        val score = qualityHeight(quality) ?: Int.MAX_VALUE
                        val explicitLang = readSourceAudioLanguage(src)
                            ?: defaultLangCode.takeIf { it.isNotBlank() }?.let { MovieAudioLanguage(it, defaultLangLabel) }
                        out.add(RawMovieStream(
                            streamUrl = srcUrl,
                            referer = "https://player.videasy.net/",
                            origin = "https://player.videasy.net",
                            isHls = isHls,
                            qualityLabel = "${quality} Videasy[$server]",
                            captionVttUrl = captionVtt,
                            qualityScore = score,
                            audioLanguage = explicitLang
                        ))
                    }
                    out
                }.getOrDefault(emptyList())
                }.orEmpty()
            }
        }
        jobs.awaitAll().flatten()
    }

    /**
     * Extracts streams from VidZee provider across multiple servers.
     * API: core.vidzee.wtf/streams/{movie|tv}/{tmdbId}?s={server}&e=0
     */
    private suspend fun extractVidzeeCandidates(
        tmdbId: String,
        parsed: ParsedTrackMeta
    ): List<RawMovieStream> = coroutineScope {
        val type = if (parsed.isSeries) "tv" else "movie"
        val servers = listOf("dcloud", "tik", "ipcloud", "v6:Hindi", "v6")
        servers.map { server ->
            async(Dispatchers.IO) {
                runCatching {
                    val out = mutableListOf<RawMovieStream>()
                    val encServer = URLEncoder.encode(server, "UTF-8")
                    val url = buildString {
                        append("https://core.vidzee.wtf/streams/$type/$tmdbId?s=$encServer&e=0")
                        if (parsed.isSeries) append("&season=${parsed.season}&episode=${parsed.episode}")
                    }
                    val body = httpGet(
                        url = url,
                        timeoutMs = 7000,
                        extraHeaders = mapOf(
                            "Referer" to "https://player.vidzee.wtf/",
                            "Origin" to "https://player.vidzee.wtf"
                        )
                    ) ?: return@runCatching emptyList<RawMovieStream>()
                    val root = runCatching { JSONObject(body) }.getOrNull()
                        ?: return@runCatching emptyList<RawMovieStream>()
                    val d = root.optJSONObject("d") ?: root
                    val defaultServerLang = if (server.contains("Hindi", ignoreCase = true)) MovieAudioLanguage("hi", "Hindi") else null
                    val directUrl = d.optString("url").trim().takeIf { it.startsWith("http") }
                    if (directUrl != null) {
                        val isHls = directUrl.contains(".m3u8", ignoreCase = true)
                        out.add(RawMovieStream(
                            streamUrl = directUrl,
                            referer = "https://player.vidzee.wtf/",
                            origin = "https://player.vidzee.wtf",
                            isHls = isHls,
                            qualityLabel = "Auto VidZee[$server]",
                            qualityScore = Int.MAX_VALUE,
                            audioLanguage = readSourceAudioLanguage(d) ?: defaultServerLang
                        ))
                    }
                    val sources = d.optJSONArray("sources") ?: root.optJSONArray("sources")
                    if (sources != null) {
                        for (i in 0 until sources.length()) {
                            val s = sources.optJSONObject(i) ?: continue
                            val srcUrl = s.optString("url").trim().takeIf { it.startsWith("http") } ?: continue
                            val isHls = srcUrl.contains(".m3u8", ignoreCase = true)
                            val quality = s.optString("quality").ifBlank { s.optString("label").ifBlank { "" } }
                            out.add(RawMovieStream(
                                streamUrl = srcUrl,
                                referer = "https://player.vidzee.wtf/",
                                origin = "https://player.vidzee.wtf",
                                isHls = isHls,
                                qualityLabel = "${quality.ifBlank { "Auto" }} VidZee[$server]",
                                qualityScore = qualityHeight(quality) ?: Int.MAX_VALUE,
                                audioLanguage = readSourceAudioLanguage(s) ?: defaultServerLang
                            ))
                        }
                    }
                    out
                }.getOrDefault(emptyList())
            }
        }.awaitAll().flatten()
    }

    /**
     * VixSrc Direct Master HLS Extractor (`vixsrc.to`).
     */
    private fun extractVixsrcCandidates(tmdbId: String, parsed: ParsedTrackMeta): List<RawMovieStream> {
        val pageUrl = if (parsed.isSeries) {
            "https://vixsrc.to/tv/$tmdbId/${parsed.season}/${parsed.episode}"
        } else {
            "https://vixsrc.to/movie/$tmdbId"
        }
        val html = httpGet(
            url = pageUrl,
            timeoutMs = 7000,
            extraHeaders = mapOf("Referer" to "https://vixsrc.to/")
        ) ?: return emptyList()
        val urlMatch = Regex("""url\s*:\s*['"](https://[^'"]+playlist[^'"]*)['"]""", RegexOption.IGNORE_CASE).find(html)
            ?: return emptyList()
        val baseUrl = urlMatch.groupValues[1]
        val token = Regex("""['"]?token['"]?\s*:\s*['"]([^'"]+)['"]""", RegexOption.IGNORE_CASE).find(html)?.groupValues?.getOrNull(1)
        val expires = Regex("""['"]?expires['"]?\s*:\s*['"]([^'"]+)['"]""", RegexOption.IGNORE_CASE).find(html)?.groupValues?.getOrNull(1)
        val sep = if (baseUrl.contains("?")) "&" else "?"
        val qs = buildList {
            add("h=1")
            if (!token.isNullOrBlank()) add("token=${URLEncoder.encode(token, "UTF-8")}")
            if (!expires.isNullOrBlank()) add("expires=${URLEncoder.encode(expires, "UTF-8")}")
        }.joinToString("&")
        return listOf(
            RawMovieStream(
                streamUrl = "$baseUrl$sep$qs",
                referer = "https://vixsrc.to/",
                origin = "https://vixsrc.to",
                isHls = true,
                qualityLabel = "VixSrc Master HLS",
                qualityScore = Int.MAX_VALUE,
                keepExplicitHeaders = true
            )
        )
    }

    /**
     * Hexa / Flixer Dual-Domain Extractor (`flixer.sh` + `hexa.su`).
     */
    private fun extractHexaCandidates(tmdbId: String, parsed: ParsedTrackMeta): List<RawMovieStream> {
        val encBody = httpGet("https://enc-dec.app/api/enc-hexa", timeoutMs = 5000) ?: return emptyList()
        val encRoot = runCatching { JSONObject(encBody) }.getOrNull() ?: return emptyList()
        val resVal = encRoot.opt("result")
        val token = (resVal as? JSONObject)?.optString("token")?.ifBlank { null }
            ?: (resVal as? String)?.ifBlank { null }
            ?: return emptyList()
        val key = (resVal as? JSONObject)?.optString("key").orEmpty()
        val hosts = listOf("https://theemoviedb.flixer.sh" to "https://flixer.su/", "https://theemoviedb.hexa.su" to "https://hexa.su/")
        var encText: String? = null
        var usedRef = "https://flixer.su/"
        for ((api, ref) in hosts) {
            val apiUrl = if (parsed.isSeries) {
                "$api/api/tmdb/tv/$tmdbId/season/${parsed.season}/episode/${parsed.episode}/images"
            } else {
                "$api/api/tmdb/movie/$tmdbId/images"
            }
            val txt = httpGet(apiUrl, timeoutMs = 5500, extraHeaders = mapOf("X-Api-Key" to token, "Referer" to ref))
            if (!txt.isNullOrBlank() && txt.length > 10) {
                encText = txt
                usedRef = ref
                break
            }
        }
        val payload = encText ?: return emptyList()
        val decBody = httpPost(
            url = "https://enc-dec.app/api/dec-hexa",
            jsonBody = """{"text":${JSONObject.quote(payload)},"key":${JSONObject.quote(key)}}""",
            timeoutMs = 6000
        ) ?: return emptyList()
        val decRoot = runCatching { JSONObject(decBody) }.getOrNull() ?: return emptyList()
        val sources = decRoot.optJSONObject("result")?.optJSONArray("sources")
            ?: decRoot.optJSONArray("sources")
            ?: return emptyList()
        val out = mutableListOf<RawMovieStream>()
        for (i in 0 until sources.length()) {
            val s = sources.optJSONObject(i) ?: continue
            val rawUrl = s.optString("url").ifBlank { s.optString("file") }.trim().takeIf { it.startsWith("http") } ?: continue
            val qLabel = s.optString("quality").ifBlank { s.optString("server").ifBlank { "1080p" } }
            val isHls = rawUrl.contains(".m3u8", ignoreCase = true)
            out.add(
                RawMovieStream(
                    streamUrl = rawUrl,
                    referer = usedRef,
                    origin = usedRef.removeSuffix("/"),
                    isHls = isHls,
                    qualityLabel = "$qLabel Hexa",
                    qualityScore = qualityHeight(qLabel) ?: Int.MAX_VALUE,
                    audioLanguage = readSourceAudioLanguage(s, s.optString("server")),
                    keepExplicitHeaders = !shouldStripReferer(rawUrl)
                )
            )
        }
        return out
    }

    /**
     * yFlix / 1Movies Deep-Catalog Extractor (`enc-dec.app/db/flix`).
     */
    private fun extractYflixCandidates(tmdbId: String, imdbId: String, parsed: ParsedTrackMeta): List<RawMovieStream> {
        val idParam = if (tmdbId.isNotBlank()) "tmdb_id=${URLEncoder.encode(tmdbId, "UTF-8")}"
            else "imdb_id=${URLEncoder.encode(imdbId, "UTF-8")}"
        val type = if (parsed.isSeries) "tv" else "movie"
        val dbBody = httpGet("https://enc-dec.app/db/flix/find?$idParam&type=$type", timeoutMs = 6000) ?: return emptyList()
        val entry = runCatching {
            val trimmed = dbBody.trim()
            if (trimmed.startsWith("[")) org.json.JSONArray(trimmed).optJSONObject(0)
            else {
                val obj = JSONObject(trimmed)
                val res = obj.opt("result")
                (res as? org.json.JSONArray)?.optJSONObject(0) ?: (res as? JSONObject) ?: obj
            }
        }.getOrNull() ?: return emptyList()
        val episodesObj = entry.optJSONObject("episodes") ?: return emptyList()
        val eid = run {
            val seasonKey = if (parsed.isSeries) parsed.season.toString() else "1"
            val epKey = if (parsed.isSeries) parsed.episode.toString() else "1"
            val sObj = episodesObj.optJSONObject(seasonKey)
                ?: episodesObj.keys().asSequence().firstOrNull()?.let { episodesObj.optJSONObject(it) }
                ?: return@run ""
            val eRaw = sObj.opt(epKey)
                ?: sObj.keys().asSequence().firstOrNull()?.let { sObj.opt(it) }
            when (eRaw) {
                is String -> eRaw
                is JSONObject -> eRaw.optString("eid").ifBlank { eRaw.optString("id") }
                else -> ""
            }
        }.trim()
        if (eid.isBlank()) return emptyList()
        val encEidBody = httpGet("https://enc-dec.app/api/enc-movies-flix?text=${URLEncoder.encode(eid, "UTF-8")}", timeoutMs = 4500)
            ?: return emptyList()
        val encEid = runCatching { JSONObject(encEidBody).optString("result") }.getOrNull()?.takeIf { it.isNotBlank() }
            ?: return emptyList()
        val linksJsonStr = httpGet(
            url = "https://yflix.to/ajax/links/list?eid=${URLEncoder.encode(eid, "UTF-8")}&_=${URLEncoder.encode(encEid, "UTF-8")}",
            timeoutMs = 5500,
            extraHeaders = mapOf("Referer" to "https://yflix.to/")
        ) ?: return emptyList()
        val linksHtml = runCatching { JSONObject(linksJsonStr).optString("result") }.getOrNull().orEmpty()
        val lids = Regex("""data-lid="([^"]+)"""").findAll(linksHtml).map { it.groupValues[1] }.take(2).toList()
        val out = mutableListOf<RawMovieStream>()
        for (lid in lids) {
            val encLidBody = httpGet("https://enc-dec.app/api/enc-movies-flix?text=${URLEncoder.encode(lid, "UTF-8")}", timeoutMs = 4500) ?: continue
            val encLid = runCatching { JSONObject(encLidBody).optString("result") }.getOrNull()?.takeIf { it.isNotBlank() } ?: continue
            val viewBody = httpGet(
                url = "https://yflix.to/ajax/links/view?id=${URLEncoder.encode(lid, "UTF-8")}&_=${URLEncoder.encode(encLid, "UTF-8")}",
                timeoutMs = 5500,
                extraHeaders = mapOf("Referer" to "https://yflix.to/")
            ) ?: continue
            val encEmbed = runCatching { JSONObject(viewBody).optString("result") }.getOrNull()?.takeIf { it.isNotBlank() } ?: continue
            val decBody = httpPost("https://enc-dec.app/api/dec-movies-flix", """{"text":${JSONObject.quote(encEmbed)}}""", timeoutMs = 5500) ?: continue
            val decRes = runCatching { JSONObject(decBody).optJSONObject("result") }.getOrNull() ?: continue
            val streamUrl = decRes.optString("url").ifBlank {
                decRes.optJSONArray("sources")?.optJSONObject(0)?.let { it.optString("url").ifBlank { it.optString("file") } }.orEmpty()
            }.trim()
            if (streamUrl.startsWith("http")) {
                val isHls = streamUrl.contains(".m3u8", ignoreCase = true)
                val isMp4 = streamUrl.contains(".mp4", ignoreCase = true)
                if (isHls || isMp4) {
                    out.add(
                        RawMovieStream(
                            streamUrl = streamUrl,
                            referer = "https://yflix.to/",
                            origin = "https://yflix.to",
                            isHls = isHls,
                            qualityLabel = "1080p yFlix",
                            qualityScore = 1080,
                            keepExplicitHeaders = true
                        )
                    )
                }
            }
        }
        return out
    }

    /**
     * DahmerMovies Open-Directory Raw MP4/MKV Index (`a.111477.xyz`).
     */
    private fun extractDahmerCandidates(
        title: String,
        year: String,
        parsed: ParsedTrackMeta
    ): List<RawMovieStream> {
        val cleanTitle = title.replace(":", "").trim()
        if (cleanTitle.isBlank()) return emptyList()
        val folderUrls = if (parsed.isSeries) {
            listOf(
                "https://a.111477.xyz/tvs/${URLEncoder.encode(cleanTitle, "UTF-8").replace("+", "%20")}/Season%20${parsed.season}/"
            )
        } else {
            buildList {
                if (year.isNotBlank()) {
                    add("https://a.111477.xyz/movies/${URLEncoder.encode("$cleanTitle ($year)", "UTF-8").replace("+", "%20")}/")
                }
                add("https://a.111477.xyz/movies/${URLEncoder.encode(cleanTitle, "UTF-8").replace("+", "%20")}/")
            }
        }
        val epRegex = if (parsed.isSeries) {
            Regex("""(?i)s0*${parsed.season}e0*${parsed.episode}\b|${parsed.season}x0*${parsed.episode}\b""")
        } else null
        val hrefRegex = Regex("""href="([^"]+\.(?:mp4|mkv|webm))"""", RegexOption.IGNORE_CASE)
        val out = mutableListOf<RawMovieStream>()
        for (folderUrl in folderUrls) {
            val html = httpGet(folderUrl, timeoutMs = 6500) ?: continue
            for (match in hrefRegex.findAll(html)) {
                val href = match.groupValues[1]
                val decodedName = runCatching {
                    java.net.URLDecoder.decode(href.substringAfterLast('/'), "UTF-8")
                }.getOrDefault(href.substringAfterLast('/'))
                if (epRegex != null && !epRegex.containsMatchIn(decodedName)) continue
                val absUrl = runCatching { URL(URL(folderUrl), href).toString() }.getOrNull() ?: continue
                val score = qualityHeight(decodedName) ?: 1080
                val isMkv = decodedName.endsWith(".mkv", ignoreCase = true)
                val isHevc = Regex("""(?i)\b(h265|x265|hevc)\b""").containsMatchIn(decodedName)
                val label = buildString {
                    append("${score}p")
                    if (isHevc) append(" HEVC")
                    if (isMkv) append(" MKV")
                    append(" Dahmer")
                }
                out.add(
                    RawMovieStream(
                        streamUrl = absUrl,
                        referer = "https://a.111477.xyz/",
                        origin = "https://a.111477.xyz",
                        isHls = false,
                        qualityLabel = label,
                        qualityScore = score,
                        audioLanguage = normalizeKnownAudioLanguage(decodedName),
                        keepExplicitHeaders = true
                    )
                )
            }
            if (out.isNotEmpty()) break
        }
        return out
    }

    private fun parseStremioAddonJson(body: String, addonTag: String): List<RawMovieStream> {
        val streams = runCatching { JSONObject(body).optJSONArray("streams") }.getOrNull()
            ?: return emptyList()
        val out = mutableListOf<RawMovieStream>()
        for (i in 0 until streams.length()) {
            val s = streams.optJSONObject(i) ?: continue
            val url = s.optString("url").trim().takeIf { it.startsWith("http") } ?: continue
            val lowUrl = url.lowercase(Locale.ROOT)
            if (lowUrl.contains("notice.mp4") || lowUrl.endsWith(".torrent")) continue
            val name = s.optString("name").ifBlank { s.optString("title").ifBlank { addonTag } }
            val reqHeaders = s.optJSONObject("behaviorHints")
                ?.optJSONObject("proxyHeaders")
                ?.optJSONObject("request")
            val ref = reqHeaders?.optString("Referer")?.ifBlank { reqHeaders.optString("referer") }
                ?.trim()?.takeIf { it.startsWith("http") }
            val orig = reqHeaders?.optString("Origin")?.ifBlank { reqHeaders.optString("origin") }
                ?.trim()?.takeIf { it.startsWith("http") }
            val isHls = lowUrl.contains(".m3u8")
            val score = qualityHeight("$name $url") ?: Int.MAX_VALUE
            out.add(
                RawMovieStream(
                    streamUrl = url,
                    referer = ref,
                    origin = orig,
                    isHls = isHls,
                    qualityLabel = "$name $addonTag".trim(),
                    qualityScore = score,
                    audioLanguage = readSourceAudioLanguage(s, name),
                    keepExplicitHeaders = ref != null || orig != null
                )
            )
        }
        return out
    }

    /**
     * Queries additional HTTP-only Stremio addons so obscure/older titles that miss primary CDNs
     * still find direct MP4 or HLS sources without touching torrents.
     */
    private suspend fun extractAdditionalStremioCandidates(
        imdbId: String,
        parsed: ParsedTrackMeta
    ): List<RawMovieStream> = coroutineScope {
        val type = if (parsed.isSeries) "series" else "movie"
        val id = if (parsed.isSeries) "$imdbId:${parsed.season}:${parsed.episode}" else imdbId
        val encId = URLEncoder.encode(id, "UTF-8")
        val addons = listOf(
            "WebStreamr" to "https://webstreamr.hayd.uk/stream/$type/$encId.json",
            "Nuvio" to "https://nuviostreams.hayd.uk/stream/$type/$encId.json",
            "Stremify" to "https://stremify.hayd.uk/stream/$type/$encId.json"
        )
        addons.map { (tag, endpoint) ->
            async(Dispatchers.IO) {
                val body = httpGet(
                    url = endpoint,
                    timeoutMs = 7000,
                    extraHeaders = mapOf("Accept" to "application/json")
                ) ?: return@async emptyList()
                parseStremioAddonJson(body, tag)
            }
        }.awaitAll().flatten()
    }

    /**
     * Searches Internet Archive public-domain / open film index for classic, indie, and family
     * titles when commercial embed CDNs have no cached mirror.
     */
    private fun extractArchiveOrgCandidates(title: String, year: String?): List<RawMovieStream> {
        val clean = title.replace(Regex("[^A-Za-z0-9\\s]"), " ").replace(Regex("\\s+"), " ").trim()
        if (clean.length < 3) return emptyList()
        val expectedTokens = clean.lowercase(Locale.ROOT).split(' ').filter { it.length >= 3 }.toSet()
        val queryCandidates = buildList {
            add("title:(\"$clean\") AND mediatype:movies")
            if (expectedTokens.size >= 2) {
                add("title:(${expectedTokens.joinToString(" AND ")}) AND mediatype:movies")
            }
        }
        val out = mutableListOf<RawMovieStream>()
        for (query in queryCandidates) {
            if (out.isNotEmpty()) break
            val encQuery = URLEncoder.encode(query, "UTF-8")
            val searchUrl =
                "https://archive.org/advancedsearch.php?q=$encQuery&fl[]=identifier,title,year&sort[]=downloads+desc&rows=5&output=json"
            val searchBody = httpGet(
                url = searchUrl,
                timeoutMs = 5500,
                extraHeaders = mapOf("Accept" to "application/json")
            ) ?: continue
            val docs = runCatching {
                JSONObject(searchBody).optJSONObject("response")?.optJSONArray("docs")
            }.getOrNull() ?: continue

            for (i in 0 until docs.length()) {
                val doc = docs.optJSONObject(i) ?: continue
                val docId = doc.optString("identifier").trim().takeIf { it.isNotBlank() } ?: continue
                val docTitle = doc.optString("title").trim()
                val docYear = doc.optString("year").trim()
                val parsedExpectedYear = year?.toIntOrNull()
                val parsedDocYear = docYear.toIntOrNull()
                if (parsedExpectedYear != null && parsedDocYear != null && kotlin.math.abs(parsedDocYear - parsedExpectedYear) > 2) continue
                val docTokens = docTitle.lowercase(Locale.ROOT)
                    .replace(Regex("[^a-z0-9\\s]"), " ")
                    .split(' ')
                    .filter { it.length >= 3 }
                    .toSet()
                val matchCount = expectedTokens.count { it in docTokens }
                val minRequired = if (expectedTokens.size <= 2) expectedTokens.size else ((expectedTokens.size * 2 + 2) / 3)
                if (expectedTokens.isNotEmpty() && matchCount < minRequired) continue

                val metaBody = httpGet(
                    url = "https://archive.org/metadata/$docId",
                    timeoutMs = 6000,
                    extraHeaders = mapOf("Accept" to "application/json")
                ) ?: continue
                val files = runCatching { JSONObject(metaBody).optJSONArray("files") }.getOrNull() ?: continue
                for (f in 0 until files.length()) {
                    val fileObj = files.optJSONObject(f) ?: continue
                    val name = fileObj.optString("name").trim()
                    val lowName = name.lowercase(Locale.ROOT)
                    if (!lowName.endsWith(".mp4") && !lowName.endsWith(".m4v")) continue
                    if (lowName.contains("_thumbs") || lowName.contains(".thumbs")) continue
                    val format = fileObj.optString("format").lowercase(Locale.ROOT)
                    val height = qualityHeight("$name ${fileObj.optString("height")}") ?: if (format.contains("512kb")) 360 else 480
                    val encodedPath = name.split('/').joinToString("/") { URLEncoder.encode(it, "UTF-8").replace("+", "%20") }
                    out.add(
                        RawMovieStream(
                            streamUrl = "https://archive.org/download/$docId/$encodedPath",
                            referer = "https://archive.org/",
                            origin = "https://archive.org",
                            isHls = false,
                            qualityLabel = "${height}p Archive",
                            qualityScore = height,
                            audioLanguage = null
                        )
                    )
                }
                if (out.isNotEmpty()) break
            }
        }
        return out
    }

    /**
     * Off-screen ad-blocked WebView sniffer used when direct JSON APIs miss rare/indie titles.
     * Captures `.m3u8` / `.mp4` network requests triggered inside embed players on main thread.
     */
    @SuppressLint("SetJavaScriptEnabled")
    private suspend fun extractWebViewEmbedSniffedCandidates(
        tmdbId: String?,
        parsed: ParsedTrackMeta
    ): List<RawMovieStream> {
        if (Looper.getMainLooper() == null) return emptyList()
        val appContext = runCatching { CascadeApplication.instance.applicationContext }.getOrNull()
            ?: return emptyList()

        val idForEmbed = tmdbId?.takeIf { it.isNotBlank() }
            ?: parsed.imdbId.takeIf { it.startsWith("tt") }
            ?: return emptyList()
        val embedUrls = buildList {
            if (parsed.isSeries) {
                add("https://vidsrc.xyz/embed/tv/$idForEmbed/${parsed.season}-${parsed.episode}")
                add("https://vidsrc.su/embed/tv/$idForEmbed/${parsed.season}/${parsed.episode}")
                add("https://player.autoembed.co/embed/tv/$idForEmbed/${parsed.season}/${parsed.episode}")
                if (!tmdbId.isNullOrBlank()) {
                    add("https://vidlink.pro/tv/$tmdbId/${parsed.season}/${parsed.episode}")
                }
            } else {
                add("https://vidsrc.xyz/embed/movie/$idForEmbed")
                add("https://vidsrc.su/embed/movie/$idForEmbed")
                add("https://player.autoembed.co/embed/movie/$idForEmbed")
                if (!tmdbId.isNullOrBlank()) {
                    add("https://vidlink.pro/movie/$tmdbId")
                }
            }
        }
        val adHosts = listOf(
            "doubleclick", "googlesyndication", "google-analytics", "adsterra",
            "popads", "popcash", "propeller", "exoclick", "juicyads", "yandex", "mc.yandex",
            "histats", "whos.amung"
        )

        val sniffed = Collections.synchronizedList(mutableListOf<RawMovieStream>())
        withTimeoutOrNull(14_000L) {
            for (embedUrl in embedUrls) {
                if (sniffed.isNotEmpty()) break
                val originUri = runCatching {
                    val u = URL(embedUrl)
                    "${u.protocol}://${u.host}"
                }.getOrNull()
                withContext(Dispatchers.Main) {
                    withTimeoutOrNull(4_800L) {
                        suspendCancellableCoroutine<Unit> { cont ->
                            val webView = runCatching { WebView(appContext) }.getOrNull()
                            if (webView == null) {
                                if (cont.isActive) cont.resume(Unit)
                                return@suspendCancellableCoroutine
                            }
                            fun cleanup() {
                                runCatching {
                                    webView.stopLoading()
                                    webView.loadUrl("about:blank")
                                    webView.destroy()
                                }
                            }
                            cont.invokeOnCancellation { cleanup() }
                            val settings = webView.settings
                            settings.javaScriptEnabled = true
                            settings.domStorageEnabled = true
                            settings.mediaPlaybackRequiresUserGesture = false
                            settings.mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                            settings.userAgentString = BROWSER_UA

                            webView.webViewClient = object : WebViewClient() {
                                override fun shouldOverrideUrlLoading(
                                    view: WebView?,
                                    request: WebResourceRequest?
                                ): Boolean {
                                    val url = request?.url?.toString()?.lowercase(Locale.ROOT).orEmpty()
                                    // Block ad-popup redirects while allowing legitimate player iframe redirects
                                    return adHosts.any { url.contains(it) } ||
                                        (!url.startsWith("http://") && !url.startsWith("https://"))
                                }

                                override fun shouldInterceptRequest(
                                    view: WebView?,
                                    request: WebResourceRequest?
                                ): WebResourceResponse? {
                                    val reqUrl = request?.url?.toString().orEmpty()
                                    val low = reqUrl.lowercase(Locale.ROOT)
                                    if (adHosts.any { low.contains(it) }) {
                                        return WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0)))
                                    }
                                    val isVideo = (low.contains(".m3u8") || low.contains(".mp4") ||
                                        low.contains("master.txt") || low.contains("index.m3u8") ||
                                        low.contains("/playlist") || low.contains("hakunaymatata")) &&
                                        !low.contains("notice.mp4") && !low.contains(".jpg") &&
                                        !low.contains(".png") && !low.contains(".webp") && !low.contains(".vtt")
                                    if (isVideo && reqUrl.startsWith("http")) {
                                        val headers = request?.requestHeaders.orEmpty()
                                        val ref = headers["Referer"] ?: headers["referer"] ?: embedUrl
                                        val orig = headers["Origin"] ?: headers["origin"] ?: originUri
                                        sniffed.add(
                                            RawMovieStream(
                                                streamUrl = reqUrl,
                                                referer = ref,
                                                origin = orig,
                                                isHls = low.contains(".m3u8") || low.contains("/playlist") || low.contains("master.txt"),
                                                qualityLabel = "Embed Sniffed",
                                                qualityScore = qualityHeight(reqUrl) ?: 720,
                                                keepExplicitHeaders = true
                                            )
                                        )
                                        if (cont.isActive) {
                                            cleanup()
                                            cont.resume(Unit)
                                        }
                                    }
                                    return super.shouldInterceptRequest(view, request)
                                }
                            }
                            webView.loadUrl(embedUrl)
                        }
                    }
                }
            }
        }
        return sniffed.toList()
    }

    /**
     * Extracts streams from VidSrc Addon (Stremio-compatible addon format).
     * GET https://vidsrc-addon.vercel.app/stream/{movie|series}/{id}.json
     */
    private fun extractVidSrcAddonCandidates(
        imdbId: String,
        parsed: ParsedTrackMeta
    ): List<RawMovieStream> {
        val type = if (parsed.isSeries) "series" else "movie"
        val id = if (parsed.isSeries) "$imdbId:${parsed.season}:${parsed.episode}" else imdbId
        val encId = URLEncoder.encode(id, "UTF-8")
        val body = httpGet(
            url = "https://vidsrc-addon.vercel.app/stream/$type/$encId.json",
            timeoutMs = 8000,
            extraHeaders = mapOf("Accept" to "application/json")
        ) ?: return emptyList()
        return parseStremioAddonJson(body, "VidSrcAddon")
    }

    /**
     * Extracts VidLink Direct Raw streams (1080p / 720p / 480p / 360p MP4 + Master HLS) via enc-dec.app -> vidlink.pro.
     */
    private fun extractVidlinkCandidates(
        tmdbId: String,
        parsed: ParsedTrackMeta
    ): List<RawMovieStream> {
        val encBody = httpGet(
            url = "https://enc-dec.app/api/enc-vidlink?text=${URLEncoder.encode(tmdbId, "UTF-8")}",
            timeoutMs = 4500
        ) ?: return emptyList()
        val encId = runCatching { JSONObject(encBody).optString("result") }.getOrNull()
            ?.takeIf { it.isNotBlank() } ?: return emptyList()

        val apiUrl = if (parsed.isSeries) {
            "https://vidlink.pro/api/b/tv/$encId/${parsed.season}/${parsed.episode}"
        } else {
            "https://vidlink.pro/api/b/movie/$encId"
        }
        val streamBody = httpGet(
            url = apiUrl,
            timeoutMs = 5500,
            extraHeaders = mapOf(
                "Referer" to "https://vidlink.pro/",
                "Origin" to "https://vidlink.pro",
                "Accept" to "application/json"
            )
        ) ?: return emptyList()

        val root = runCatching { JSONObject(streamBody) }.getOrNull() ?: return emptyList()
        val streamObj = root.optJSONObject("stream") ?: root
        val declaredType = streamObj.optString("type").lowercase()

        var captionVtt: String? = null
        val captionsArr = streamObj.optJSONArray("captions") ?: streamObj.optJSONArray("subtitles")
        if (captionsArr != null) {
            for (i in 0 until captionsArr.length()) {
                val cap = captionsArr.optJSONObject(i) ?: continue
                val capUrl = cap.optString("url").trim()
                if (!capUrl.startsWith("http")) continue
                val lang = cap.optString("language").ifBlank { cap.optString("label") }.lowercase()
                if (captionVtt == null || lang.contains("eng") || lang == "en") {
                    captionVtt = capUrl
                    if (lang.contains("eng") || lang == "en") break
                }
            }
        }

        val out = mutableListOf<RawMovieStream>()
        val audioLanguage = readSourceAudioLanguage(streamObj)

        val topHeadersObj = streamObj.optJSONObject("headers")
        val topReferer = topHeadersObj?.optString("referer")?.ifBlank { topHeadersObj.optString("Referer") }?.trim()
            ?.takeIf { it.startsWith("http") }
        val topOrigin = topHeadersObj?.optString("origin")?.ifBlank { topHeadersObj.optString("Origin") }?.trim()
            ?.takeIf { it.startsWith("http") }

        val qualities = streamObj.optJSONObject("qualities")
        if (qualities != null) {
            val keys = qualities.keys()
            while (keys.hasNext()) {
                val qKey = keys.next()
                val qVal = qualities.opt(qKey)
                val qObj = qVal as? JSONObject
                val rawUrl = when (qVal) {
                    is String -> qVal
                    is JSONObject -> qVal.optString("url")
                    else -> ""
                }.trim()
                if (!rawUrl.startsWith("http")) continue
                if (rawUrl.contains("b164fbfb4347792950bdfbfb563d39d9") || rawUrl.contains("/notice.mp4")) continue
                val isM3u8 = rawUrl.contains(".m3u8", ignoreCase = true)
                val baseScore = qualityHeight(qKey) ?: Int.MAX_VALUE
                val qHeaders = qObj?.optJSONObject("headers")
                val qRef = qHeaders?.optString("referer")?.ifBlank { qHeaders.optString("Referer") }?.trim()
                    ?.takeIf { it.startsWith("http") } ?: topReferer
                val qOrig = qHeaders?.optString("origin")?.ifBlank { qHeaders.optString("Origin") }?.trim()
                    ?.takeIf { it.startsWith("http") } ?: topOrigin
                val hasExplicit = !qRef.isNullOrBlank() || !qOrig.isNullOrBlank()
                val noRef = !hasExplicit && shouldStripReferer(rawUrl)
                val codecTag = qObj?.optString("codecName")?.takeIf { it.equals("hevc", true) || it.equals("h265", true) }
                val baseLabel = if (qKey.contains("p", ignoreCase = true)) "$qKey Raw" else "${qKey}p Raw"
                val label = if (codecTag != null) "$baseLabel (HEVC)" else baseLabel
                out.add(
                    RawMovieStream(
                        streamUrl = rawUrl,
                        referer = if (hasExplicit) qRef else if (noRef) null else "https://vidlink.pro/",
                        origin = if (hasExplicit) qOrig else if (noRef) null else "https://vidlink.pro",
                        isHls = isM3u8,
                        qualityLabel = label,
                        captionVttUrl = captionVtt,
                        qualityScore = baseScore,
                        audioLanguage = qObj?.let { readSourceAudioLanguage(it) } ?: audioLanguage,
                        keepExplicitHeaders = hasExplicit
                    )
                )
            }
        }

        val playlistUrl = streamObj.optString("playlist").trim().takeIf { it.startsWith("http") }
        if (!playlistUrl.isNullOrBlank()) {
            val hasExplicit = !topReferer.isNullOrBlank() || !topOrigin.isNullOrBlank()
            val noRef = !hasExplicit && shouldStripReferer(playlistUrl)
            val isHls = playlistUrl.contains(".m3u8", ignoreCase = true) ||
                declaredType == "hls" ||
                !playlistUrl.contains(".mp4", ignoreCase = true)
            out.add(
                RawMovieStream(
                    streamUrl = playlistUrl,
                    referer = if (hasExplicit) topReferer else if (noRef) null else "https://vidlink.pro/",
                    origin = if (hasExplicit) topOrigin else if (noRef) null else "https://vidlink.pro",
                    isHls = isHls,
                    qualityLabel = "Auto Master HLS",
                    captionVttUrl = captionVtt,
                    qualityScore = Int.MAX_VALUE,
                    audioLanguage = audioLanguage,
                    keepExplicitHeaders = hasExplicit
                )
            )
        }

        return out
    }

    /**
     * Verifies candidate stream reachability (HTTP 200/206), automatically retries without Referer/Origin
     * on HTTP 403/429 (from original.zip/app/api/proxy/route.ts), and detects #EXTM3U HLS vs progressive MP4.
     */
    private fun probeAndNormalizeCandidate(candidate: RawMovieStream): RawMovieStream? {
        val stripRef = !candidate.keepExplicitHeaders && shouldStripReferer(candidate.streamUrl)
        val initialRef = if (stripRef) null else candidate.referer
        val initialOrig = if (stripRef) null else candidate.origin

        val firstTry = executeStreamProbeRequest(candidate.streamUrl, initialRef, initialOrig)
        if (firstTry != null && firstTry.first in 200..299) {
            return candidate.copy(
                referer = initialRef,
                origin = initialOrig,
                isHls = firstTry.second || candidate.isHls
            )
        }

        if (initialRef != null && !candidate.keepExplicitHeaders && (firstTry == null || firstTry.first == 403 || firstTry.first == 429)) {
            val secondTry = executeStreamProbeRequest(candidate.streamUrl, referer = null, origin = null)
            if (secondTry != null && secondTry.first in 200..299) {
                return candidate.copy(
                    referer = null,
                    origin = null,
                    isHls = secondTry.second || candidate.isHls
                )
            }
        }
        return null
    }

    private fun executeStreamProbeRequest(
        url: String,
        referer: String?,
        origin: String?
    ): Pair<Int, Boolean>? {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(url).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 3000
                readTimeout = 3000
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", BROWSER_UA)
                setRequestProperty("Accept", "*/*")
                if (!url.contains(".m3u8", ignoreCase = true) && !url.contains("playlist", ignoreCase = true)) {
                    setRequestProperty("Range", "bytes=0-1023")
                }
                if (!referer.isNullOrBlank()) setRequestProperty("Referer", referer)
                if (!origin.isNullOrBlank()) setRequestProperty("Origin", origin)
            }
            val code = conn.responseCode
            if (code !in 200..299) return code to false
            val ct = conn.contentType?.lowercase().orEmpty()
            if (ct.contains("text/html")) return null

            val buf = ByteArray(256)
            val read = conn.inputStream.use { it.read(buf) }
            if (read <= 0) return null
            val prefix = String(buf, 0, read, Charsets.UTF_8).trimStart()
            if (prefix.startsWith("<!DOCTYPE", ignoreCase = true) ||
                prefix.startsWith("<html", ignoreCase = true) ||
                prefix.startsWith("<head", ignoreCase = true)
            ) {
                return null
            }
            val isHls = prefix.startsWith("#EXTM3U") ||
                ct.contains("mpegurl") ||
                url.contains(".m3u8", ignoreCase = true)
            code to isHls
        } catch (_: Throwable) {
            null
        } finally {
            conn?.disconnect()
        }
    }

    // ── Fast Parallel IMDb -> TMDB ID Resolver (from original.zip/lib/tmdb.ts) ──

    private suspend fun resolveTmdbIdFromImdb(imdbId: String, isSeries: Boolean): String? = coroutineScope {
        if (imdbId.isBlank()) return@coroutineScope null
        imdbToTmdbCache[imdbId]?.let { return@coroutineScope it }

        val kind = if (isSeries) "series" else "movie"
        val flixType = if (isSeries) "tv" else "movie"

        val cinemetaJob = async(Dispatchers.IO) {
            runCatching {
                val body = httpGet("https://v3-cinemeta.strem.io/meta/$kind/$imdbId.json", timeoutMs = 2800)
                if (!body.isNullOrBlank()) {
                    JSONObject(body).optJSONObject("meta")?.optString("moviedb_id")
                        ?.takeIf { it.isNotBlank() && it != "null" && it.all(Char::isDigit) }
                } else null
            }.getOrNull()
        }

        val flixDbJob = async(Dispatchers.IO) {
            runCatching {
                val body = httpGet(
                    "https://enc-dec.app/db/flix/find?imdb_id=${URLEncoder.encode(imdbId, "UTF-8")}&type=$flixType",
                    timeoutMs = 2600
                )
                if (!body.isNullOrBlank()) {
                    val d = JSONObject(body)
                    val item = d.optJSONArray("result")?.optJSONObject(0)
                        ?: d.optJSONObject("result")
                    val rawTmdb = item?.optString("tmdb_id")?.takeIf { it.isNotBlank() && it != "null" }
                        ?: item?.optJSONObject("info")?.optString("tmdb_id")?.takeIf { it.isNotBlank() && it != "null" }
                    rawTmdb?.takeIf { it.all(Char::isDigit) }
                } else null
            }.getOrNull()
        }

        val wikidataJob = async(Dispatchers.IO) {
            runCatching {
                val sparql = "SELECT ?movie ?tv WHERE { ?item wdt:P345 \"$imdbId\". OPTIONAL { ?item wdt:P4947 ?movie. } OPTIONAL { ?item wdt:P4983 ?tv. } } LIMIT 1"
                val enc = URLEncoder.encode(sparql, "UTF-8")
                val body = httpGet(
                    url = "https://query.wikidata.org/sparql?format=json&query=$enc",
                    timeoutMs = 3200,
                    extraHeaders = mapOf(
                        "User-Agent" to WIKIDATA_UA,
                        "Accept" to "application/sparql-results+json"
                    )
                )
                if (!body.isNullOrBlank()) {
                    val row = JSONObject(body).optJSONObject("results")?.optJSONArray("bindings")?.optJSONObject(0)
                    val movieVal = row?.optJSONObject("movie")?.optString("value")?.takeIf { it.all(Char::isDigit) }
                    val tvVal = row?.optJSONObject("tv")?.optString("value")?.takeIf { it.all(Char::isDigit) }
                    if (isSeries) (tvVal ?: movieVal) else (movieVal ?: tvVal)
                } else null
            }.getOrNull()
        }

        val resolved = listOf(flixDbJob, cinemetaJob, wikidataJob).awaitAll().firstNotNullOfOrNull { it }
        if (!resolved.isNullOrBlank()) {
            imdbToTmdbCache[imdbId] = resolved
        }
        resolved
    }

    private fun encodeTrackId(
        imdbId: String,
        tmdbId: String?,
        isSeries: Boolean,
        season: Int = 1,
        episode: Int = 1
    ): String {
        val safeTmdb = tmdbId?.takeIf { it.isNotBlank() && it.all(Char::isDigit) }.orEmpty()
        return when {
            isSeries && season > 0 && episode > 0 -> "${MOVIE_ID_PREFIX}e_${imdbId}_${safeTmdb}_${season}_${episode}"
            isSeries -> "${MOVIE_ID_PREFIX}s_${imdbId}_${safeTmdb}"
            else -> "${MOVIE_ID_PREFIX}m_${imdbId}_${safeTmdb}"
        }
    }

    fun parseTrackId(trackId: String): ParsedTrackMeta {
        val raw = trackId.removePrefix(MOVIE_ID_PREFIX)
        val parts = raw.split("_")
        return when (parts.firstOrNull()) {
            "e" -> ParsedTrackMeta(
                imdbId = parts.getOrNull(1).orEmpty(),
                tmdbId = parts.getOrNull(2)?.takeIf { it.isNotBlank() && it.all(Char::isDigit) },
                isSeries = true,
                season = parts.getOrNull(3)?.toIntOrNull()?.coerceAtLeast(1) ?: 1,
                episode = parts.getOrNull(4)?.toIntOrNull()?.coerceAtLeast(1) ?: 1
            )
            "s" -> ParsedTrackMeta(
                imdbId = parts.getOrNull(1).orEmpty(),
                tmdbId = parts.getOrNull(2)?.takeIf { it.isNotBlank() && it.all(Char::isDigit) },
                isSeries = true,
                season = 1,
                episode = 1
            )
            "m" -> ParsedTrackMeta(
                imdbId = parts.getOrNull(1).orEmpty(),
                tmdbId = parts.getOrNull(2)?.takeIf { it.isNotBlank() && it.all(Char::isDigit) },
                isSeries = false,
                season = 1,
                episode = 1
            )
            else -> ParsedTrackMeta(
                imdbId = parts.getOrNull(0).orEmpty(),
                tmdbId = parts.getOrNull(1)?.takeIf { it.isNotBlank() && it.all(Char::isDigit) },
                isSeries = false,
                season = 1,
                episode = 1
            )
        }
    }

    internal fun parseRuntimeMs(runtime: String, defaultMins: Long = 120L): Long {
        val hours = Regex("(?i)(\\d+(?:\\.\\d+)?)\\s*(?:h|hr|hrs|hour|hours)\\b")
            .find(runtime)?.groupValues?.getOrNull(1)?.toDoubleOrNull()
        val minutes = Regex("(?i)(\\d+)\\s*(?:m|min|mins|minute|minutes)\\b")
            .find(runtime)?.groupValues?.getOrNull(1)?.toLongOrNull()
        val mins = when {
            hours != null -> (hours * 60).toLong() + (minutes ?: 0L)
            minutes != null -> minutes
            else -> Regex("^\\s*(\\d+)\\s*$").find(runtime)?.groupValues?.getOrNull(1)?.toLongOrNull()
                ?: defaultMins
        }
        return mins.coerceIn(10L, 360L) * 60_000L
    }

    private fun httpGet(
        url: String,
        timeoutMs: Int = 5000,
        extraHeaders: Map<String, String> = emptyMap()
    ): String? {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(url).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = timeoutMs
                readTimeout = timeoutMs
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", BROWSER_UA)
                setRequestProperty("Accept", "application/json, text/plain, */*")
                extraHeaders.forEach { (k, v) -> setRequestProperty(k, v) }
            }
            val code = conn.responseCode
            if (code !in 200..299) return null
            conn.inputStream.bufferedReader().use { it.readText() }
        } catch (t: Throwable) {
            Log.w(TAG, "httpGet failed for $url: ${t.message}")
            null
        } finally {
            conn?.disconnect()
        }
    }

    private fun httpPost(url: String, jsonBody: String, timeoutMs: Int = 5000): String? {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(url).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = timeoutMs
                readTimeout = timeoutMs
                instanceFollowRedirects = true
                doOutput = true
                setFixedLengthStreamingMode(jsonBody.toByteArray(Charsets.UTF_8).size)
                setRequestProperty("User-Agent", BROWSER_UA)
                setRequestProperty("Accept", "application/json, text/plain, */*")
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
            }
            conn.outputStream.bufferedWriter(Charsets.UTF_8).use { it.write(jsonBody) }
            val code = conn.responseCode
            if (code !in 200..299) return null
            conn.inputStream.bufferedReader().use { it.readText() }
        } catch (t: Throwable) {
            Log.w(TAG, "httpPost failed for $url: ${t.message}")
            null
        } finally {
            conn?.disconnect()
        }
    }
}
