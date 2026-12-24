package com.example

import com.example.engine.WebSearchLogic
import com.example.engine.WebSearchResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WebSearchLogicTest {

    @Test
    fun needsWebSearch_detectsFreshAndExplicitQueries() {
        assertTrue(WebSearchLogic.needsWebSearch("¿A cuánto está el dólar hoy?"))
        assertTrue(WebSearchLogic.needsWebSearch("Últimas noticias de tecnología"))
        assertTrue(WebSearchLogic.needsWebSearch("Busca en internet qué es Kotlin"))
        assertTrue(WebSearchLogic.needsWebSearch("Current weather in Havana"))
        assertTrue(WebSearchLogic.needsWebSearch("Who won the game in 2026?"))
    }

    @Test
    fun needsWebSearch_skipsGreetingsCodeAndDeviceCommands() {
        assertFalse(WebSearchLogic.needsWebSearch("Hola"))
        assertFalse(WebSearchLogic.needsWebSearch("Gracias"))
        assertFalse(WebSearchLogic.needsWebSearch("Escribe una función en kotlin para ordenar una lista"))
        assertFalse(WebSearchLogic.needsWebSearch("Enciende la linterna"))
    }

    @Test
    fun parseDuckDuckGoHtml_extractsTitleSnippetAndUnwrapsUrl() {
        val html = """
            <div class="result">
              <a class="result__a" href="//duckduckgo.com/l/?uddg=https%3A%2F%2Fexample.com%2Farticle%3Fa%3D1&amp;rut=abc">
                T&iacute;tulo &amp; Demo
              </a>
              <a class="result__snippet">Resumen con <b>negrita</b> &quot;cita&quot; y &#39;texto&#39;.</a>
            </div>
        """.trimIndent()

        val results = WebSearchLogic.parseDuckDuckGoHtml(html, maxResults = 4)
        assertEquals(1, results.size)
        assertEquals("https://example.com/article?a=1", results[0].url)
        assertTrue(results[0].title.contains("& Demo"))
        assertEquals("Resumen con negrita \"cita\" y 'texto'.", results[0].snippet)
    }

    @Test
    fun parseDuckDuckGoInstantJson_extractsAbstractAndRelatedTopics() {
        val json = """
            {
              "Heading": "Kotlin",
              "AbstractText": "Kotlin es un lenguaje de programación moderno.",
              "AbstractURL": "https://kotlinlang.org",
              "RelatedTopics": [
                {
                  "Text": "Android - Sistema operativo móvil",
                  "FirstURL": "https://www.android.com"
                }
              ]
            }
        """.trimIndent()

        val results = WebSearchLogic.parseDuckDuckGoInstantJson(json, maxResults = 3)
        assertEquals(2, results.size)
        assertEquals("Kotlin", results[0].title)
        assertEquals("https://kotlinlang.org", results[0].url)
        assertEquals("Android", results[1].title)
        assertEquals("https://www.android.com", results[1].url)
    }

    @Test
    fun parseWikipediaSearchJson_extractsLocalizedUrlAndStripsHtml() {
        val json = """
            {
              "query": {
                "search": [
                  {
                    "title": "La Habana",
                    "snippet": "Capital de <span class=\"searchmatch\">Cuba</span> y principal puerto."
                  }
                ]
              }
            }
        """.trimIndent()

        val results = WebSearchLogic.parseWikipediaSearchJson(json, lang = "es", maxResults = 3)
        assertEquals(1, results.size)
        assertEquals("La Habana", results[0].title)
        assertEquals("Capital de Cuba y principal puerto.", results[0].snippet)
        assertEquals("https://es.wikipedia.org/wiki/La_Habana", results[0].url)
    }

    @Test
    fun formatResultsForPrompt_includesMetadataUrlsAndCapsLength() {
        val longSnippet = "Texto informativo muy extenso ".repeat(20)
        val results = (1..5).map { idx ->
            WebSearchResult(
                title = "Resultado $idx",
                snippet = longSnippet,
                url = "https://example.com/$idx"
            )
        }

        val formatted = WebSearchLogic.formatResultsForPrompt(
            query = "noticias de hoy",
            results = results,
            todayIso = "2026-12-24"
        )
        assertTrue(formatted.contains("2026-12-24"))
        assertTrue(formatted.contains("noticias de hoy"))
        assertTrue(formatted.contains("1. Resultado 1"))
        assertTrue(formatted.contains("https://example.com/1"))
        assertTrue(formatted.length <= 1500)
    }

    @Test
    fun formatResultsForPrompt_returnsEmptyWhenNoResults() {
        assertEquals(
            "",
            WebSearchLogic.formatResultsForPrompt("hola", emptyList(), "2026-12-24")
        )
    }
}
