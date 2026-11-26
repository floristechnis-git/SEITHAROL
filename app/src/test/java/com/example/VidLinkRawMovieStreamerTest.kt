package com.example

import com.seitharol.data.resolver.VidLinkRawMovieStreamer
import com.seitharol.data.resolver.VidLinkRawMovieStreamer.supportsAudioLanguage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VidLinkRawMovieStreamerTest {
    @Test
    fun languageAliasesNormalizeWithoutGuessingUnknownSources() {
        assertEquals("hi", VidLinkRawMovieStreamer.normalizeAudioLanguage("Hindi")?.code)
        assertEquals("hi", VidLinkRawMovieStreamer.normalizeAudioLanguage("hin")?.code)
        assertEquals("hi", VidLinkRawMovieStreamer.normalizeAudioLanguage("hi-IN")?.code)
        assertEquals("ta", VidLinkRawMovieStreamer.normalizeAudioLanguage("Tamil 5.1")?.code)
        assertEquals("Hindi", VidLinkRawMovieStreamer.normalizeAudioLanguage("hin")?.label)
        assertNull(VidLinkRawMovieStreamer.normalizeAudioLanguage("original"))
        assertNull(VidLinkRawMovieStreamer.normalizeAudioLanguage("1080p"))
        assertEquals("xyz", VidLinkRawMovieStreamer.normalizeAudioLanguage("xyz")?.code)
    }

    @Test
    fun hlsParserReadsOnlyAudioRenditions() {
        val playlist = """
            #EXTM3U
            #EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID="audio",LANGUAGE="eng",NAME="English",DEFAULT=YES,URI="en.m3u8"
            #EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID="audio",LANGUAGE="hin",NAME="Hindi, AAC",URI="hi.m3u8"
            #EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID="audio",NAME="Tamil"
            #EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID="audio",LANGUAGE="und",NAME="Unknown",URI="unknown.m3u8"
            #EXT-X-SUBTITLES:TYPE=SUBTITLES,LANGUAGE="mar",NAME="Marathi",URI="marathi.vtt"
            #EXT-X-STREAM-INF:BANDWIDTH=1000000,AUDIO="audio"
            video.m3u8
        """.trimIndent()

        val languages = VidLinkRawMovieStreamer.parseHlsAudioLanguages(playlist)

        assertEquals(listOf("en", "hi", "ta"), languages.map { it.code })
        assertEquals(listOf("English", "Hindi", "Tamil"), languages.map { it.label })
    }

    @Test
    fun hlsParserDoesNotTreatQualityOrDubLabelsAsLanguages() {
        val playlist = """
            #EXTM3U
            #EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID="audio",NAME="HD",URI="hd.m3u8"
            #EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID="audio",NAME="Dub",URI="dub.m3u8"
            #EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID="audio",LANGUAGE="xyz",NAME="Custom",URI="custom.m3u8"
        """.trimIndent()

        assertEquals(
            listOf("xyz"),
            VidLinkRawMovieStreamer.parseHlsAudioLanguages(playlist).map { it.code }
        )
    }

    @Test
    fun languageCompatibilityIsScopedToEachCandidate() {
        val hindi = VidLinkRawMovieStreamer.RawMovieStream(
            streamUrl = "https://example.com/hindi.m3u8",
            referer = null,
            origin = null,
            isHls = true,
            qualityLabel = "720p",
            availableAudioLanguages = listOf(
                VidLinkRawMovieStreamer.MovieAudioLanguage("hi", "Hindi"),
                VidLinkRawMovieStreamer.MovieAudioLanguage("en", "English")
            )
        )
        val tamil = hindi.copy(
            streamUrl = "https://example.com/tamil.mp4",
            isHls = false,
            audioLanguage = VidLinkRawMovieStreamer.MovieAudioLanguage("ta", "Tamil"),
            availableAudioLanguages = emptyList()
        )

        assertTrue(hindi.supportsAudioLanguage("hin"))
        assertFalse(tamil.supportsAudioLanguage("hi"))
        assertTrue(tamil.supportsAudioLanguage("tam"))
    }

    @Test
    fun shortClipCheckRejectsTrailersButNotFullMovies() {
        assertTrue(VidLinkRawMovieStreamer.isLikelyShortClip(10 * 60_000L, 120 * 60_000L))
        assertTrue(VidLinkRawMovieStreamer.isLikelyShortClip(2 * 60_000L, 45 * 60_000L))
        assertFalse(VidLinkRawMovieStreamer.isLikelyShortClip(118 * 60_000L, 120 * 60_000L))
        assertFalse(VidLinkRawMovieStreamer.isLikelyShortClip(8 * 60_000L, 8 * 60_000L))
        assertFalse(VidLinkRawMovieStreamer.isLikelyShortClip(0L, 120 * 60_000L))
    }

    @Test
    fun runtimeParserHandlesHoursAndMinutes() {
        assertEquals(105 * 60_000L, VidLinkRawMovieStreamer.parseRuntimeMs("1 h 45 min"))
        assertEquals(45 * 60_000L, VidLinkRawMovieStreamer.parseRuntimeMs("45 min"))
        assertEquals(120 * 60_000L, VidLinkRawMovieStreamer.parseRuntimeMs("120"))
    }
}
