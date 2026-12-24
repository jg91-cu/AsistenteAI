package com.example

import com.example.engine.DocumentExportHelper
import com.example.engine.ExportFormat
import com.example.engine.ImagePromptHelper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.util.zip.ZipInputStream

class DocumentExportAndImageEditTest {

    private fun readZipEntries(bytes: ByteArray): Map<String, String> {
        val entries = mutableMapOf<String, String>()
        ZipInputStream(ByteArrayInputStream(bytes)).use { zis ->
            while (true) {
                val entry = zis.nextEntry ?: break
                entries[entry.name] = zis.readBytes().toString(Charsets.UTF_8)
                zis.closeEntry()
            }
        }
        return entries
    }

    @Test
    fun detectRequest_recognizesOfficeAndWebFormats() {
        assertEquals(ExportFormat.XLSX, DocumentExportHelper.detectRequest("Créame un excel de gastos mensuales")?.format)
        assertEquals(ExportFormat.XLSX, DocumentExportHelper.detectRequest("Genera un documento axel con precios")?.format)
        assertEquals(ExportFormat.CSV, DocumentExportHelper.detectRequest("Exporta una tabla CSV de clientes")?.format)
        assertEquals(ExportFormat.DOCX, DocumentExportHelper.detectRequest("Hazme un documento en Word sobre energía solar")?.format)
        assertEquals(ExportFormat.TXT, DocumentExportHelper.detectRequest("Crea un archivo de texto con la lista de compras")?.format)
        assertEquals(ExportFormat.PPTX, DocumentExportHelper.detectRequest("Genera una presentación PowerPoint de inteligencia artificial")?.format)
        assertEquals(ExportFormat.PPTX, DocumentExportHelper.detectRequest("Hazme 5 diapositivas sobre historia de Cuba")?.format)
        assertEquals(ExportFormat.HTML_SLIDES, DocumentExportHelper.detectRequest("Crea una presentación web interactiva sobre ciberseguridad")?.format)
        assertEquals(ExportFormat.HTML_PAGE, DocumentExportHelper.detectRequest("Genera una página web HTML para un café")?.format)
    }

    @Test
    fun detectRequest_ignoresQuestionsNormalChatAndAttachedDocAnalysis() {
        assertNull(DocumentExportHelper.detectRequest("¿Qué es Excel?"))
        assertNull(DocumentExportHelper.detectRequest("Hola, ¿cómo estás?"))
        assertNull(DocumentExportHelper.detectRequest("Resume este documento Word", hasAttachedDocument = true))
        assertNotNull(DocumentExportHelper.detectRequest("Convierte este documento a Excel", hasAttachedDocument = true))
    }

    @Test
    fun buildXlsxBytes_producesValidOoxmlWorkbookWithNumericAndStringCells() {
        val req = DocumentExportHelper.detectRequest("Crea un excel de ventas")!!
        val md = """
            | Producto | Cantidad | Precio |
            | --- | --- | --- |
            | Café | 10 | 4.5 |
            | Té & Miel | 3 | 2.0 |
        """.trimIndent()
        val entries = readZipEntries(DocumentExportHelper.buildOutputBytes(req, md))

        assertTrue(entries.containsKey("[Content_Types].xml"))
        assertTrue(entries.containsKey("_rels/.rels"))
        assertTrue(entries.containsKey("xl/workbook.xml"))
        assertTrue(entries.containsKey("xl/_rels/workbook.xml.rels"))
        assertTrue(entries.containsKey("xl/styles.xml"))
        assertTrue(entries.containsKey("xl/worksheets/sheet1.xml"))

        val sheet = entries.getValue("xl/worksheets/sheet1.xml")
        assertTrue(sheet.contains("Café"))
        assertTrue(sheet.contains("Té &amp; Miel"))
        assertTrue(sheet.contains("<v>10</v>"))
        assertTrue(sheet.contains("<v>4.5</v>"))
    }

    @Test
    fun buildDocxBytes_producesValidOoxmlDocumentWithHeadingsBulletsAndTable() {
        val req = DocumentExportHelper.detectRequest("Genera un documento Word de informe")!!
        val md = """
            # Informe Mensual
            Resumen ejecutivo con **resultados clave**.

            ## Objetivos
            - Aumentar ventas
            - Reducir costos

            | Mes | Ingreso |
            | --- | --- |
            | Enero | 1500 |
        """.trimIndent()
        val entries = readZipEntries(DocumentExportHelper.buildOutputBytes(req, md))

        assertTrue(entries.containsKey("[Content_Types].xml"))
        assertTrue(entries.containsKey("_rels/.rels"))
        assertTrue(entries.containsKey("word/_rels/document.xml.rels"))
        assertTrue(entries.containsKey("word/styles.xml"))
        assertTrue(entries.containsKey("word/document.xml"))

        val doc = entries.getValue("word/document.xml")
        assertTrue(doc.contains("Informe Mensual"))
        assertTrue(doc.contains("<w:b/>"))
        assertTrue(doc.contains("Aumentar ventas"))
        assertTrue(doc.contains("<w:tbl>"))
    }

    @Test
    fun buildPptxBytes_producesValid16x9PresentationWithAllSlides() {
        val req = DocumentExportHelper.detectRequest("Crea una presentación PowerPoint sobre espacio")!!
        val md = """
            # Exploración Espacial
            Un viaje hacia las estrellas
            ---
            ## Planetas
            - Marte
            - Júpiter
            ---
            ## Futuro
            - Misiones lunares
        """.trimIndent()
        val entries = readZipEntries(DocumentExportHelper.buildOutputBytes(req, md))

        assertTrue(entries.containsKey("[Content_Types].xml"))
        assertTrue(entries.containsKey("ppt/presentation.xml"))
        assertTrue(entries.containsKey("ppt/_rels/presentation.xml.rels"))
        assertTrue(entries.containsKey("ppt/theme/theme1.xml"))
        assertTrue(entries.containsKey("ppt/slideMasters/slideMaster1.xml"))
        assertTrue(entries.containsKey("ppt/slideLayouts/slideLayout1.xml"))
        assertTrue(entries.containsKey("ppt/slides/slide1.xml"))
        assertTrue(entries.containsKey("ppt/slides/slide2.xml"))
        assertTrue(entries.containsKey("ppt/slides/slide3.xml"))
        assertTrue(entries.getValue("ppt/presentation.xml").contains("screen16x9"))
        assertTrue(entries.getValue("ppt/slides/slide2.xml").contains("Marte"))
    }

    @Test
    fun buildHtmlSlides_containsOfflineNavigationAndContent() {
        val req = DocumentExportHelper.detectRequest("Crea una presentación web sobre IA")!!
        val md = """
            # Inteligencia Artificial
            Introducción práctica
            ---
            ## Aplicaciones
            - Salud
            - Educación
        """.trimIndent()
        val html = DocumentExportHelper.buildOutputBytes(req, md).toString(Charsets.UTF_8)

        assertTrue(html.contains("<!DOCTYPE html>"))
        assertTrue(html.contains("Inteligencia Artificial"))
        assertTrue(html.contains("Aplicaciones"))
        assertTrue(html.contains("prevBtn"))
        assertTrue(html.contains("nextBtn"))
        assertTrue(html.contains("ArrowRight"))
    }

    @Test
    fun isImageModificationRequest_detectsEditsAndIgnoresDescriptions() {
        assertTrue(ImagePromptHelper.isImageModificationRequest("Cámbiale el fondo a la playa"))
        assertTrue(ImagePromptHelper.isImageModificationRequest("Hazla estilo anime de noche"))
        assertTrue(ImagePromptHelper.isImageModificationRequest("Modifica esta foto para que tenga nieve"))
        assertTrue(ImagePromptHelper.isImageModificationRequest("Edit this photo and add a sunset"))

        assertFalse(ImagePromptHelper.isImageModificationRequest("¿Qué ves en esta imagen?"))
        assertFalse(ImagePromptHelper.isImageModificationRequest("Describe esta foto en detalle"))
        assertFalse(ImagePromptHelper.isImageModificationRequest("Lee el texto de este cartel"))
    }
}
