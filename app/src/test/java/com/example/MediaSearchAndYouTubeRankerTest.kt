package com.example

import com.example.data.prefs.AppSettings
import com.example.data.prefs.SearchFolderEntry
import com.example.engine.MediaFileMatch
import com.example.engine.MediaSearchHelper
import com.example.engine.ToolTagSanitizer
import com.example.engine.TorchCommand
import com.example.engine.YouTubeCandidate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaSearchAndYouTubeRankerTest {

    @Test
    fun accentInsensitiveAndPartialMatchingFindsGavilan() {
        assertTrue(MediaSearchHelper.matchesMediaQuery("El Gavilán.mp3", "gavilan"))
        assertTrue(MediaSearchHelper.matchesMediaQuery("mi_gavilán_en_vivo.mp4", "gavilan"))
        assertTrue(MediaSearchHelper.matchesMediaQuery("Gavilán - Version Oficial.m4a", "gavilan"))
        assertTrue(MediaSearchHelper.matchesMediaQuery("gabylan_remix.mp3", "gavilan"))
        assertFalse(MediaSearchHelper.matchesMediaQuery("camila_cancion.mp3", "gavilan"))
        assertFalse(MediaSearchHelper.matchesMediaQuery("verano_azul.mp4", "gavilan"))
    }

    @Test
    fun mediaScoreRanksExactMatchHigherThanPartial() {
        val exact = MediaSearchHelper.mediaMatchScore("Gavilán.mp3", "gavilan")
        val contained = MediaSearchHelper.mediaMatchScore("Concierto El Gavilán Live.mp4", "gavilan")
        val fuzzy = MediaSearchHelper.mediaMatchScore("Gabylan.mp3", "gavilan")
        assertTrue(exact > contained)
        assertTrue(contained > fuzzy)
        assertTrue(fuzzy > 0)
    }

    @Test
    fun effectiveSearchFoldersFallsBackToLegacyAndDeduplicates() {
        val legacyOnly = AppSettings(
            superPermSearchFolderUri = "content://tree/1",
            superPermSearchFolderLabel = "Música"
        )
        assertEquals(
            listOf(SearchFolderEntry("content://tree/1", "Música")),
            legacyOnly.effectiveSearchFolders()
        )

        val multi = AppSettings(
            superPermSearchFolders = listOf(
                SearchFolderEntry("content://tree/1", "Música"),
                SearchFolderEntry("content://tree/2", "Videos"),
                SearchFolderEntry("content://tree/1", "Música duplicada")
            )
        )
        assertEquals(2, multi.effectiveSearchFolders().size)
        assertEquals("Videos", multi.effectiveSearchFolders()[1].label)
    }

    @Test
    fun parseAffirmativeAndNegativeReplies() {
        assertTrue(MediaSearchHelper.isAffirmativeReply("sí"))
        assertTrue(MediaSearchHelper.isAffirmativeReply("si"))
        assertTrue(MediaSearchHelper.isAffirmativeReply("Claro"))
        assertTrue(MediaSearchHelper.isAffirmativeReply("dale, búscalo"))
        assertTrue(MediaSearchHelper.isAffirmativeReply("yes please"))
        assertFalse(MediaSearchHelper.isAffirmativeReply("¿qué tiempo hace hoy en Madrid?"))
        assertTrue(MediaSearchHelper.isNegativeReply("no gracias"))
        assertTrue(MediaSearchHelper.isNegativeReply("cancelar"))
    }

    @Test
    fun parseMediaSelectionByIndexOrName() {
        val matches = listOf(
            MediaFileMatch("1", "El Gavilán.mp3", "content://a", "audio/mpeg", false, "Música"),
            MediaFileMatch("2", "Gavilán Live.mp4", "content://b", "video/mp4", true, "Videos"),
            MediaFileMatch("3", "Gavilán Acústico.m4a", "content://c", "audio/mp4", false, "Música/Live")
        )
        assertEquals(0, MediaSearchHelper.parseSelectionIndex("1", matches.size))
        assertEquals(0, MediaSearchHelper.parseSelectionIndex("el primero", matches.size))
        assertEquals(1, MediaSearchHelper.parseSelectionIndex("la 2", matches.size))
        assertEquals(2, MediaSearchHelper.parseSelectionIndex("tercero", matches.size))
        assertNull(MediaSearchHelper.parseSelectionIndex("9", matches.size))

        assertEquals(
            "2",
            MediaSearchHelper.findSelectedMediaMatch("reproduce el live", matches)?.id
        )
        assertEquals(
            "3",
            MediaSearchHelper.findSelectedMediaMatch("el 3", matches)?.id
        )
    }

    @Test
    fun parseYouTubeViewCountsEnglishAndSpanish() {
        assertEquals(1_234_567L, MediaSearchHelper.parseYouTubeViewCount("1,234,567 views"))
        assertEquals(1_234_567L, MediaSearchHelper.parseYouTubeViewCount("1.234.567 visualizaciones"))
        assertEquals(2_400_000L, MediaSearchHelper.parseYouTubeViewCount("2,4 M de visualizaciones"))
        assertEquals(850_000L, MediaSearchHelper.parseYouTubeViewCount("850 mil vistas"))
        assertEquals(450_000L, MediaSearchHelper.parseYouTubeViewCount("450K views"))
        assertEquals(1_500_000_000L, MediaSearchHelper.parseYouTubeViewCount("1.5B views"))
    }

    @Test
    fun rankYouTubeCandidatesPicksBestMatchingTitleWithMostViews() {
        val candidates = listOf(
            YouTubeCandidate("lowView1234", "El Gavilán - Cover acústico", 1_200L),
            YouTubeCandidate("karaoke9999", "El Gavilán Karaoke", 5_000_000L),
            YouTubeCandidate("official777", "El Gavilán (Video Oficial)", 18_500_000L),
            YouTubeCandidate("unrelated88", "Top 10 Cooking Recipes", 99_000_000L)
        )
        val best = MediaSearchHelper.rankYouTubeCandidates(candidates, "El Gavilán")
        assertNotNull(best)
        assertEquals("official777", best?.videoId)
    }

    @Test
    fun parseAndRankYouTubeCandidatesFromYtInitialDataHtml() {
        val sampleHtml = """
            <html><body><script>
            var ytInitialData = {"contents":{"twoColumnSearchResultsRenderer":{"primaryContents":{"sectionListRenderer":{"contents":[{"itemSectionRenderer":{"contents":[
                {"videoRenderer":{"videoId":"abc12345678","title":{"runs":[{"text":"El Gavilán - Pequeño cover"}]},"viewCountText":{"simpleText":"950 visualizaciones"}}},
                {"videoRenderer":{"videoId":"xyz98765432","title":{"runs":[{"text":"El Gavilán (Video Oficial)"}]},"viewCountText":{"simpleText":"12,4 M de visualizaciones"}}},
                {"videoRenderer":{"videoId":"zzz11122233","title":{"runs":[{"text":"Noticias de hoy"}]},"viewCountText":{"simpleText":"80 M de visualizaciones"}}}
            ]}}]}}}}};
            </script></body></html>
        """.trimIndent()
        val winner = MediaSearchHelper.parseAndRankYouTubeCandidates(sampleHtml, "el gavilan")
        assertEquals("xyz98765432", winner)
    }

    @Test
    fun parseTorchCommandsHandlesInfinitivesAndAvoidsQuestions() {
        assertEquals(TorchCommand.ON, MediaSearchHelper.parseTorchCommand("encender linterna"))
        assertEquals(TorchCommand.ON, MediaSearchHelper.parseTorchCommand("Encender la linterna"))
        assertEquals(TorchCommand.ON, MediaSearchHelper.parseTorchCommand("prende el flash"))
        assertEquals(TorchCommand.ON, MediaSearchHelper.parseTorchCommand("activar la luz del celular"))
        assertEquals(TorchCommand.ON, MediaSearchHelper.parseTorchCommand("turn on flashlight"))
        assertEquals(TorchCommand.OFF, MediaSearchHelper.parseTorchCommand("apagar linterna"))
        assertEquals(TorchCommand.OFF, MediaSearchHelper.parseTorchCommand("apágame la linterna"))
        assertEquals(TorchCommand.OFF, MediaSearchHelper.parseTorchCommand("disable torch"))
        assertEquals(TorchCommand.TOGGLE, MediaSearchHelper.parseTorchCommand("linterna"))
        assertNull(MediaSearchHelper.parseTorchCommand("¿Qué es una linterna?"))
        assertNull(MediaSearchHelper.parseTorchCommand("crea flashcards de biología"))
    }

    @Test
    fun toolTagSanitizerStripsLowercaseAndDoubleBracketTorchTags() {
        assertEquals("", ToolTagSanitizer.strip("[[tool:TORCH|on]]"))
        assertEquals("Listo.", ToolTagSanitizer.strip("Listo. [[tool:TORCH|on]]"))
        assertEquals("", ToolTagSanitizer.strip("[tool:torch|off]"))
    }
}
