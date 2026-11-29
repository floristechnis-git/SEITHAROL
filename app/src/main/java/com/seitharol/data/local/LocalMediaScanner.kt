package com.seitharol.data.local

import android.content.ContentUris
import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import com.example.data.model.Track
import com.seitharol.data.resolver.CandidateStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Shared scanner for local device audio & MP4 video files across Music, Downloads, Movies, and MediaStore.
 * Local files ALWAYS map with `isDownloaded = false` (`local_...` / `vidfile_...`) so liking a local
 * video or song never pollutes app Downloads or online Recommended feeds, while remaining available in
 * Airplane / Offline mode alongside downloaded content.
 */
object LocalMediaScanner {

    fun candidateToTrack(
        candidate: CandidateStream,
        likedTrackIds: Set<String> = emptySet()
    ): Track {
        val isVideo = candidate.videoType == "MUSIC_VIDEO_TYPE_OMV" ||
            candidate.videoId.lowercase().endsWith(".mp4") ||
            candidate.videoId.lowercase().endsWith(".mkv") ||
            candidate.videoId.lowercase().endsWith(".webm") ||
            candidate.videoId.lowercase().endsWith(".mov") ||
            candidate.videoId.lowercase().endsWith(".m4v") ||
            candidate.videoId.lowercase().contains("/video/")
        val cleanAlbum = candidate.albumName?.takeUnless {
            it.equals("YouTube Video", ignoreCase = true) ||
                it.equals("Local Storage", ignoreCase = true) ||
                it.equals("MP4 Video", ignoreCase = true)
        }.orEmpty()
        val id = if (isVideo) "vidfile_${candidate.videoId.hashCode()}" else "local_${candidate.videoId.hashCode()}"
        return Track(
            id = id,
            title = candidate.title,
            artist = candidate.artist.ifBlank { if (isVideo) "Local Video" else "Unknown Artist" },
            album = if (isVideo) "MP4 Video" else cleanAlbum.ifBlank { "Local Audio" },
            durationMs = (candidate.durationSeconds.coerceAtLeast(1) * 1000L),
            artUrl = candidate.thumbnailUrl,
            genre = if (isVideo) "Local Video" else "Local Audio",
            isDownloaded = false,
            isLiked = id in likedTrackIds,
            localPath = candidate.videoId,
            itag = if (isVideo) 18 else 251,
            codec = if (isVideo) "MP4" else "Opus"
        )
    }

    suspend fun scanDeviceMediaTracks(
        context: Context,
        likedTrackIds: Set<String> = emptySet()
    ): List<Track> = scanDeviceMediaCandidates(context).map { candidateToTrack(it, likedTrackIds) }

    suspend fun scanDeviceMediaCandidates(context: Context): List<CandidateStream> =
        withContext(Dispatchers.IO) {
            val list = mutableListOf<CandidateStream>()
            val seenUrisOrPaths = HashSet<String>()
            val seenTitleKeys = HashSet<String>()

            fun addCandidateIfUnique(candidate: CandidateStream, filePathHint: String = "") {
                val uriKey = candidate.videoId.lowercase().trim()
                val pathKey = filePathHint.lowercase().trim()
                if (uriKey.isNotBlank() && !seenUrisOrPaths.add(uriKey)) return
                if (pathKey.isNotBlank() && !seenUrisOrPaths.add(pathKey)) return
                val normTitle = candidate.title.lowercase().trim()
                if (normTitle.isNotBlank()) {
                    seenTitleKeys.add(normTitle)
                }
                list.add(candidate)
            }

            // 1. Query MediaStore.Audio.Media
            runCatching {
                val projection = arrayOf(
                    MediaStore.Audio.Media._ID,
                    MediaStore.Audio.Media.TITLE,
                    MediaStore.Audio.Media.ARTIST,
                    MediaStore.Audio.Media.ALBUM,
                    MediaStore.Audio.Media.ALBUM_ID,
                    MediaStore.Audio.Media.DURATION,
                    MediaStore.Audio.Media.DISPLAY_NAME,
                    MediaStore.Audio.Media.MIME_TYPE,
                    MediaStore.Audio.Media.DATA
                )
                context.contentResolver.query(
                    MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                    projection,
                    null,
                    null,
                    "${MediaStore.Audio.Media.DATE_ADDED} DESC"
                )?.use { cursor ->
                    val idCol = cursor.getColumnIndex(MediaStore.Audio.Media._ID)
                    val titleCol = cursor.getColumnIndex(MediaStore.Audio.Media.TITLE)
                    val artistCol = cursor.getColumnIndex(MediaStore.Audio.Media.ARTIST)
                    val albumCol = cursor.getColumnIndex(MediaStore.Audio.Media.ALBUM)
                    val albumIdCol = cursor.getColumnIndex(MediaStore.Audio.Media.ALBUM_ID)
                    val durCol = cursor.getColumnIndex(MediaStore.Audio.Media.DURATION)
                    val nameCol = cursor.getColumnIndex(MediaStore.Audio.Media.DISPLAY_NAME)
                    val mimeCol = cursor.getColumnIndex(MediaStore.Audio.Media.MIME_TYPE)
                    val dataCol = cursor.getColumnIndex(MediaStore.Audio.Media.DATA)

                    while (cursor.moveToNext()) {
                        if (idCol < 0) continue
                        val id = cursor.getLong(idCol)
                        val durMs = if (durCol >= 0) cursor.getLong(durCol) else 0L
                        if (durMs in 1L..2999L) continue

                        val displayName = if (nameCol >= 0) cursor.getString(nameCol).orEmpty() else ""
                        val filePath = if (dataCol >= 0) cursor.getString(dataCol).orEmpty() else ""
                        val mimeType = if (mimeCol >= 0) cursor.getString(mimeCol).orEmpty().lowercase() else ""
                        val rawTitle = if (titleCol >= 0) cursor.getString(titleCol).orEmpty() else ""
                        val title = rawTitle
                            .ifBlank { displayName.substringBeforeLast('.') }
                            .ifBlank { filePath.substringAfterLast('/').substringBeforeLast('.') }
                            .ifBlank { "Track $id" }

                        val lowerName = displayName.ifBlank { filePath }.lowercase()
                        val isMp4OrVideo = mimeType.startsWith("video/") ||
                            lowerName.endsWith(".mp4") ||
                            lowerName.endsWith(".mkv") ||
                            lowerName.endsWith(".webm") ||
                            lowerName.endsWith(".mov") ||
                            lowerName.endsWith(".m4v")

                        val contentUri = ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, id).toString()
                        val rawArtist = if (artistCol >= 0) cursor.getString(artistCol).orEmpty() else ""
                        val artist = rawArtist
                            .replace("<unknown>", "", ignoreCase = true)
                            .trim()
                            .ifBlank { if (isMp4OrVideo) "Local Video" else "Unknown Artist" }
                        val rawAlbum = if (albumCol >= 0) cursor.getString(albumCol).orEmpty() else ""
                        val cleanAlbum = when {
                            isMp4OrVideo && (rawAlbum.equals("Download", true) || rawAlbum.equals("Downloads", true) || filePath.contains("/Download", true)) ->
                                "Download • MP4 Video"
                            isMp4OrVideo -> "MP4 Video"
                            rawAlbum.equals("Download", true) || rawAlbum.equals("Downloads", true) || filePath.contains("/Download", true) ->
                                "Download Folder"
                            else -> rawAlbum
                        }
                        val albumId = if (albumIdCol >= 0) cursor.getLong(albumIdCol) else -1L
                        val albumArtUri = when {
                            isMp4OrVideo -> filePath.ifBlank { contentUri }
                            albumId > 0L -> "content://media/external/audio/albumart/$albumId"
                            else -> ""
                        }
                        val durationSec = if (durMs > 0L) (durMs / 1000L).toInt().coerceAtLeast(1) else 210

                        addCandidateIfUnique(
                            CandidateStream(
                                videoId = contentUri,
                                title = title,
                                artist = artist,
                                channelName = if (isMp4OrVideo) "Device Video Storage" else "Device Storage",
                                albumName = cleanAlbum,
                                durationSeconds = durationSec,
                                videoType = if (isMp4OrVideo) "MUSIC_VIDEO_TYPE_OMV" else "LOCAL_AUDIO",
                                thumbnailUrl = albumArtUri,
                                isVerifiedArtist = false
                            ),
                            filePathHint = filePath
                        )
                    }
                }
            }

            // 2. Query MediaStore.Video.Media
            runCatching {
                val videoProjection = arrayOf(
                    MediaStore.Video.Media._ID,
                    MediaStore.Video.Media.TITLE,
                    MediaStore.Video.Media.ARTIST,
                    MediaStore.Video.Media.DURATION,
                    MediaStore.Video.Media.DISPLAY_NAME,
                    MediaStore.Video.Media.DATA
                )
                context.contentResolver.query(
                    MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
                    videoProjection,
                    null,
                    null,
                    "${MediaStore.Video.Media.DATE_ADDED} DESC"
                )?.use { cursor ->
                    val idCol = cursor.getColumnIndex(MediaStore.Video.Media._ID)
                    val titleCol = cursor.getColumnIndex(MediaStore.Video.Media.TITLE)
                    val artistCol = cursor.getColumnIndex(MediaStore.Video.Media.ARTIST)
                    val durCol = cursor.getColumnIndex(MediaStore.Video.Media.DURATION)
                    val nameCol = cursor.getColumnIndex(MediaStore.Video.Media.DISPLAY_NAME)
                    val dataCol = cursor.getColumnIndex(MediaStore.Video.Media.DATA)

                    while (cursor.moveToNext()) {
                        if (idCol < 0) continue
                        val id = cursor.getLong(idCol)
                        val durMs = if (durCol >= 0) cursor.getLong(durCol) else 0L
                        if (durMs in 1L..2999L) continue

                        val contentUri = ContentUris.withAppendedId(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, id).toString()
                        val displayName = if (nameCol >= 0) cursor.getString(nameCol).orEmpty() else ""
                        val filePath = if (dataCol >= 0) cursor.getString(dataCol).orEmpty() else ""
                        val rawTitle = (if (titleCol >= 0) cursor.getString(titleCol).orEmpty() else "")
                            .ifBlank { displayName.substringBeforeLast('.') }
                            .ifBlank { filePath.substringAfterLast('/').substringBeforeLast('.') }
                            .ifBlank { "Local MP4 Video" }
                        val rawArtist = (if (artistCol >= 0) cursor.getString(artistCol).orEmpty() else "")
                            .replace("<unknown>", "", ignoreCase = true)
                            .trim()
                            .ifBlank { "Local Video" }
                        val durationSec = if (durMs > 0L) (durMs / 1000L).toInt().coerceAtLeast(1) else 210
                        val isDownloadFolder = filePath.contains("/Download", ignoreCase = true)

                        addCandidateIfUnique(
                            CandidateStream(
                                videoId = contentUri,
                                title = rawTitle,
                                artist = rawArtist,
                                channelName = if (isDownloadFolder) "Download Folder" else "Device Video Storage",
                                albumName = if (isDownloadFolder) "Download • MP4 Video" else "MP4 Video",
                                durationSeconds = durationSec,
                                videoType = "MUSIC_VIDEO_TYPE_OMV",
                                thumbnailUrl = contentUri,
                                isVerifiedArtist = false
                            ),
                            filePathHint = filePath
                        )
                    }
                }
            }

            // 3. Direct File System Fallback Scan across Music, Download, Movies, Podcasts & root storage folders
            runCatching {
                val rootDirs = listOfNotNull(
                    Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MUSIC),
                    Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                    Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MOVIES),
                    Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PODCASTS),
                    runCatching { Environment.getExternalStorageDirectory() }.getOrNull()
                ).distinctBy { it.absolutePath }

                val audioExts = setOf("mp3", "m4a", "aac", "flac", "wav", "ogg", "opus", "amr", "wma")
                val videoExts = setOf("mp4", "mkv", "webm", "mov", "m4v")

                fun scanDirectoryBounded(dir: File, depth: Int) {
                    if (depth > 2 || !dir.exists() || !dir.isDirectory) return
                    val dirNameLower = dir.name.lowercase()
                    if (dirNameLower.startsWith(".") || dirNameLower == "android") return
                    val isDownloadDir = dir.absolutePath.contains("Download", ignoreCase = true)

                    val children = dir.listFiles() ?: return
                    for (file in children) {
                        if (file.isDirectory) {
                            if (depth < 2) scanDirectoryBounded(file, depth + 1)
                            continue
                        }
                        if (!file.isFile || file.length() <= 8_192L || file.name.startsWith(".")) continue
                        val ext = file.extension.lowercase()
                        val isVid = ext in videoExts
                        val isAud = ext in audioExts
                        if (!isVid && !isAud) continue

                        val cleanTitle = file.nameWithoutExtension.trim().ifBlank { file.name }
                        if (seenTitleKeys.contains(cleanTitle.lowercase())) continue
                        val fileUri = Uri.fromFile(file).toString()

                        var parsedDurSec = 210
                        var parsedArtist = if (isVid) "Local Video" else "Unknown Artist"
                        if (isVid) {
                            runCatching {
                                val retriever = MediaMetadataRetriever()
                                try {
                                    retriever.setDataSource(file.absolutePath)
                                    val durMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
                                    if (durMs > 0L) parsedDurSec = (durMs / 1000L).toInt().coerceAtLeast(1)
                                    val metaArtist = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST)?.trim().orEmpty()
                                    if (metaArtist.isNotBlank() && !metaArtist.equals("<unknown>", true)) {
                                        parsedArtist = metaArtist
                                    }
                                } finally {
                                    runCatching { retriever.release() }
                                }
                            }
                        }

                        addCandidateIfUnique(
                            CandidateStream(
                                videoId = fileUri,
                                title = cleanTitle,
                                artist = parsedArtist,
                                channelName = if (isDownloadDir) "Download Folder" else dir.name,
                                albumName = when {
                                    isVid && isDownloadDir -> "Download • MP4 Video"
                                    isVid -> "MP4 Video"
                                    isDownloadDir -> "Download Folder"
                                    else -> "Local Audio"
                                },
                                durationSeconds = parsedDurSec,
                                videoType = if (isVid) "MUSIC_VIDEO_TYPE_OMV" else "LOCAL_AUDIO",
                                thumbnailUrl = if (isVid) fileUri else "",
                                isVerifiedArtist = false
                            ),
                            filePathHint = file.absolutePath
                        )
                    }
                }

                for (rootDir in rootDirs) {
                    scanDirectoryBounded(rootDir, 0)
                }
            }

            list
        }
}
