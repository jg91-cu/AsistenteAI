package com.example.engine

import android.content.Context
import java.io.ByteArrayOutputStream
import java.io.File
import java.text.Normalizer
import java.util.Locale
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

enum class ExportFormat(
    val extension: String,
    val mimeType: String,
    val label: String
) {
    TXT("txt", "text/plain", "TXT"),
    CSV("csv", "text/csv", "CSV"),
    XLSX("xlsx", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", "XLSX"),
    DOCX("docx", "application/vnd.openxmlformats-officedocument.wordprocessingml.document", "DOCX"),
    PPTX("pptx", "application/vnd.openxmlformats-officedocument.presentationml.presentation", "PPTX"),
    HTML_SLIDES("html", "text/html", "HTML"),
    HTML_PAGE("html", "text/html", "HTML")
}

data class DocumentExportRequest(
    val format: ExportFormat,
    val suggestedBaseName: String,
    val title: String,
    val systemInstruction: String
)

data class GeneratedDocumentFile(
    val file: File,
    val fileName: String,
    val mimeType: String,
    val format: ExportFormat,
    val sizeBytes: Long
)

data class SlideContent(
    val title: String,
    val subtitle: String = "",
    val bullets: List<String> = emptyList()
)

sealed class DocBlock {
    data class Heading1(val text: String) : DocBlock()
    data class Heading2(val text: String) : DocBlock()
    data class Bullet(val text: String) : DocBlock()
    data class Paragraph(val text: String) : DocBlock()
    data class Table(val rows: List<List<String>>) : DocBlock()
}

object DocumentExportHelper {
    private val multiSpaceRegex = Regex("""\s+""")
    private val codeFenceRegex = Regex("""^```(?:html|htm|markdown|md|csv|txt)?\s*\n([\s\S]*?)\n?```$""", RegexOption.IGNORE_CASE)
    private val numberedItemRegex = Regex("""^\d+[.)]\s+""")
    private val bulletItemRegex = Regex("""^[-*•]\s+""")
    private val numericRegex = Regex("""^-?\d+(?:\.\d+)?$""")
    private val markdownSeparatorRegex = Regex("""^\|?[\s:\-]+\|[\s:\-|]*$""")
    private val boldRunRegex = Regex("""\*\*(.+?)\*\*""")

    private val creationVerbs = listOf(
        "crea ", "creame ", "crear ", "genera ", "generame ", "generar ",
        "haz ", "hazme ", "hacer ", "elabora ", "elaborame ", "exporta ", "exportame ",
        "prepara ", "preparame ", "redacta ", "redactame ", "arma ", "armame ",
        "disena ", "disename ", "construye ", "construyeme ", "guarda ", "guardame ",
        "descarga ", "dame ", "convierte ", "conviertelo ", "pasalo ", "pasa esto ",
        "create ", "generate ", "make ", "build ", "export ", "prepare ", "write ",
        "draft ", "design ", "save ", "give me ", "convert "
    )

    private val readOnlyExclusions = listOf(
        "que es ", "para que sirve", "como funciona", "como crear", "como se crea",
        "como hacer", "explica ", "explicame ", "dime si puedes", "puedes crear",
        "puedes generar", "se puede crear", "se puede generar", "que diferencia",
        "analiza ", "resume ", "lee ", "what is ", "how to create", "can you create"
    )

    fun mimeTypeForFileName(fileName: String): String {
        val ext = fileName.substringAfterLast('.', "").lowercase(Locale.ROOT)
        return when (ext) {
            "xlsx" -> ExportFormat.XLSX.mimeType
            "docx" -> ExportFormat.DOCX.mimeType
            "pptx" -> ExportFormat.PPTX.mimeType
            "csv" -> ExportFormat.CSV.mimeType
            "html", "htm" -> ExportFormat.HTML_PAGE.mimeType
            "txt" -> ExportFormat.TXT.mimeType
            "pdf" -> "application/pdf"
            else -> "application/octet-stream"
        }
    }

    fun formatLabelForFileName(fileName: String): String {
        val ext = fileName.substringAfterLast('.', "").uppercase(Locale.ROOT)
        return ext.ifBlank { "FILE" }
    }

    fun formatSize(bytes: Long): String {
        return when {
            bytes < 1024L -> "$bytes B"
            bytes < 1024L * 1024L -> String.format(Locale.US, "%.1f KB", bytes / 1024.0)
            else -> String.format(Locale.US, "%.2f MB", bytes / (1024.0 * 1024.0))
        }
    }

    fun detectRequest(rawPrompt: String, hasAttachedDocument: Boolean = false): DocumentExportRequest? {
        val trimmed = rawPrompt.trim()
        if (trimmed.isBlank()) return null

        val norm = normalize(trimmed)
        val asksConvert = listOf(
            "convierte", "conviertelo", "exporta", "exportame", "pasalo a", "genera un",
            "crea un", "creame un", "hazme un", "convert to", "export to", "export as"
        ).any { it in norm }

        if (hasAttachedDocument && !asksConvert) return null
        if (readOnlyExclusions.any { norm.startsWith(it) || (" $it" in norm && !asksConvert) }) {
            // Allow polite requests like "¿puedes crear un excel...?" only if not asking "dime si puedes"
            val politeCanCreate = norm.startsWith("puedes crear") || norm.startsWith("puedes generar") ||
                norm.startsWith("can you create")
            if (!politeCanCreate) return null
        }

        val hasActionVerb = creationVerbs.any { norm.startsWith(it) || " $it" in norm } ||
            norm.startsWith("un excel") || norm.startsWith("un word") ||
            norm.startsWith("un powerpoint") || norm.startsWith("una presentacion") ||
            norm.startsWith("una pagina web") || norm.startsWith("un archivo ") ||
            norm.startsWith("en excel") || norm.startsWith("en word") ||
            norm.startsWith("en powerpoint") || norm.startsWith("en html")

        if (!hasActionVerb) return null

        val format = detectFormat(norm) ?: return null
        val title = inferTitle(trimmed, format)
        val baseName = sanitizeFileName(title, format)
        return DocumentExportRequest(
            format = format,
            suggestedBaseName = baseName,
            title = title,
            systemInstruction = buildSystemInstruction(format, title)
        )
    }

    private fun detectFormat(norm: String): ExportFormat? {
        // Check explicit extensions / unambiguous product names first
        return when {
            ".xlsx" in norm || "xlsx" in norm || "excel" in norm || "axel" in norm ||
                "hoja de calculo" in norm || "spreadsheet" in norm || "planilla de calculo" in norm -> ExportFormat.XLSX
            ".csv" in norm || " csv" in norm || norm.endsWith("csv") -> ExportFormat.CSV
            ".pptx" in norm || "pptx" in norm || "powerpoint" in norm || "power point" in norm -> ExportFormat.PPTX
            ("presentacion" in norm || "diapositiva" in norm || "slides" in norm || "presentation" in norm) &&
                ("web" in norm || "html" in norm || "navegador" in norm || "interactiva" in norm) -> ExportFormat.HTML_SLIDES
            "presentacion" in norm || "diapositivas" in norm || "diapositiva" in norm ||
                "presentation" in norm || "slides" in norm -> ExportFormat.PPTX
            ".html" in norm || " html" in norm || norm.endsWith("html") ||
                "pagina web" in norm || "sitio web" in norm || "web page" in norm ||
                "landing page" in norm || "webpage" in norm -> ExportFormat.HTML_PAGE
            ".docx" in norm || "docx" in norm || "word" in norm ||
                "documento de texto" in norm || "informe en word" in norm ||
                "carta en word" in norm || "curriculum en word" in norm -> ExportFormat.DOCX
            ".txt" in norm || " txt" in norm || norm.endsWith("txt") ||
                "archivo de texto" in norm || "archivo txt" in norm || "bloc de notas" in norm ||
                "plain text" in norm || "text file" in norm -> ExportFormat.TXT
            "archivo" in norm && ("documento" in norm || "notas" in norm || "resumen" in norm || "lista" in norm) -> ExportFormat.DOCX
            else -> null
        }
    }

    private fun buildSystemInstruction(format: ExportFormat, title: String): String {
        return when (format) {
            ExportFormat.XLSX, ExportFormat.CSV -> """
                [EXPORT_FORMAT: ${format.label}]
                El usuario pidió un archivo descargable ${format.label} que la app generará automáticamente a partir de tu respuesta.
                Devuelve los datos en una tabla Markdown limpia y bien estructurada usando `|` como separador (fila de encabezados + fila `| --- |` + filas de datos reales y útiles).
                Usa números simples sin texto innecesario dentro de las celdas numéricas para que sean operables en Excel.
                NO digas que no puedes crear archivos ni inventes enlaces de descarga; la app convertirá tu tabla en un archivo ${format.extension} real.
                Título sugerido: "$title".
            """.trimIndent()

            ExportFormat.DOCX -> """
                [EXPORT_FORMAT: DOCX]
                El usuario pidió un documento descargable Word (.docx) que la app generará automáticamente a partir de tu respuesta.
                Redacta el documento completo usando Markdown limpio: `# Título`, `## Sección`, párrafos bien escritos, listas con `- `, `**negritas**` y tablas Markdown si aportan valor.
                NO digas que no puedes crear archivos ni inventes enlaces de descarga; la app convertirá tu contenido en un archivo .docx real.
                Título sugerido: "$title".
            """.trimIndent()

            ExportFormat.TXT -> """
                [EXPORT_FORMAT: TXT]
                El usuario pidió un archivo descargable de texto plano (.txt) que la app generará automáticamente a partir de tu respuesta.
                Entrega directamente el contenido claro, ordenado y listo para guardar (sin rodeos ni excusas).
                NO digas que no puedes crear archivos ni inventes enlaces de descarga.
            """.trimIndent()

            ExportFormat.PPTX -> """
                [EXPORT_FORMAT: PPTX]
                El usuario pidió una presentación descargable PowerPoint (.pptx) que la app generará automáticamente a partir de tu respuesta.
                Estructura la presentación separando cada diapositiva con una línea que contenga exactamente `---`.
                Primera diapositiva:
                # Título principal
                Subtítulo breve
                Cada diapositiva siguiente:
                ## Título de la diapositiva
                - Punto clave conciso (máximo 1-2 líneas)
                - Punto clave conciso
                Incluye entre 5 y 8 diapositivas bien organizadas. NO digas que no puedes crear archivos ni inventes enlaces.
            """.trimIndent()

            ExportFormat.HTML_SLIDES -> """
                [EXPORT_FORMAT: HTML_SLIDES]
                El usuario pidió una presentación web interactiva (.html) que la app generará automáticamente a partir de tu respuesta.
                Estructura el contenido separando cada diapositiva con una línea que contenga exactamente `---`.
                Primera diapositiva: `# Título` y una línea de subtítulo.
                Cada diapositiva siguiente: `## Título de la diapositiva` y entre 3 y 5 viñetas `- ` claras y concisas.
                NO digas que no puedes crear archivos ni inventes enlaces.
            """.trimIndent()

            ExportFormat.HTML_PAGE -> """
                [EXPORT_FORMAT: HTML_PAGE]
                El usuario pidió una página web descargable (.html) autocontenida y offline que la app guardará directamente como archivo .html.
                Responde con un documento HTML5 completo (`<!DOCTYPE html>...</html>`) con `<style>` moderno y responsivo dentro de `<head>`, sin depender de librerías o CDN externos.
                NO digas que no puedes crear archivos ni inventes enlaces de descarga.
            """.trimIndent()
        }
    }

    fun inferTitle(rawPrompt: String, format: ExportFormat): String {
        val cleaned = rawPrompt.trim()
            .replace(Regex("""^[¿?¡!\s]+"""), "")
            .replace(Regex("""(?i)^(por favor|porfa|please|puedes|podr[ií]as|me puedes|quiero que)\s+"""), "")
            .replace(
                Regex(
                    """(?i)^(crea|cr[eé]ame|crear|genera|gen[eé]rame|generar|haz|hazme|hacer|elabora|elab[oó]rame|prepara|prep[aá]rame|redacta|red[aá]ctame|arma|armame|dise[nñ]a|dis[eé][nñ]ame|exporta|exp[oó]rtame|dame|create|generate|make|build|prepare|write|draft|export)\s+"""
                ),
                ""
            )
            .replace(
                Regex(
                    """(?i)^(un|una|el|la|en|a|an)\s+(archivo\s+|documento\s+|hoja\s+de\s+c[aá]lculo\s+|presentaci[oó]n\s+|p[aá]gina\s+|sitio\s+|tabla\s+)?"""
                ),
                ""
            )
            .replace(
                Regex(
                    """(?i)\b(en\s+|de\s+|tipo\s+|formato\s+|como\s+)?(excel|axel|xlsx|\.xlsx|csv|\.csv|word|docx|\.docx|powerpoint|power\s+point|pptx|\.pptx|html|\.html|txt|\.txt|diapositivas|web|interactiva|texto\s+plano)\b"""
                ),
                ""
            )
            .replace(Regex("""(?i)^(de|sobre|acerca\s+de|para|con|of|about|for)\s+"""), "")
            .replace(multiSpaceRegex, " ")
            .trim(' ', ',', '.', ':', '-', '?', '!')

        return if (cleaned.length >= 3) {
            cleaned.take(64).replaceFirstChar { it.titlecase(Locale.getDefault()) }
        } else {
            when (format) {
                ExportFormat.XLSX -> "Hoja de calculo"
                ExportFormat.CSV -> "Datos CSV"
                ExportFormat.DOCX -> "Documento"
                ExportFormat.TXT -> "Notas"
                ExportFormat.PPTX -> "Presentacion"
                ExportFormat.HTML_SLIDES -> "Presentacion web"
                ExportFormat.HTML_PAGE -> "Pagina web"
            }
        }
    }

    fun sanitizeFileName(title: String, format: ExportFormat): String {
        val decomposed = Normalizer.normalize(title, Normalizer.Form.NFD)
        val ascii = decomposed.replace(Regex("\\p{InCombiningDiacriticalMarks}+"), "")
        val slug = ascii.lowercase(Locale.ROOT)
            .replace(Regex("[^a-z0-9]+"), "_")
            .trim('_')
            .take(40)
            .ifBlank { format.name.lowercase(Locale.ROOT) }
        return slug
    }

    fun buildOutputBytes(request: DocumentExportRequest, modelText: String): ByteArray {
        val cleaned = unwrapCodeFence(modelText.trim())
        return when (request.format) {
            ExportFormat.TXT -> buildTxtBytes(stripLightMarkdown(cleaned))
            ExportFormat.CSV -> {
                val rows = parseMarkdownTable(cleaned)
                val finalRows = if (rows.isNotEmpty()) rows else cleaned.lines().filter { it.isNotBlank() }.map { listOf(it) }
                buildCsvBytes(finalRows)
            }
            ExportFormat.XLSX -> {
                val rows = parseMarkdownTable(cleaned)
                val finalRows = if (rows.isNotEmpty()) {
                    rows
                } else {
                    listOf(listOf(request.title)) + cleaned.lines().filter { it.isNotBlank() }.map { listOf(it.trim()) }
                }
                buildXlsxBytes(request.title, finalRows)
            }
            ExportFormat.DOCX -> {
                val blocks = parseDocBlocks(cleaned)
                buildDocxBytes(request.title, blocks)
            }
            ExportFormat.PPTX -> {
                val slides = parseSlides(cleaned, request.title)
                buildPptxBytes(request.title, slides)
            }
            ExportFormat.HTML_SLIDES -> {
                val slides = parseSlides(cleaned, request.title)
                buildHtmlSlides(request.title, slides).toByteArray(Charsets.UTF_8)
            }
            ExportFormat.HTML_PAGE -> {
                buildHtmlPage(cleaned, request.title).toByteArray(Charsets.UTF_8)
            }
        }
    }

    fun buildSummaryReply(request: DocumentExportRequest, fileName: String, modelText: String): String {
        val cleanPreview = unwrapCodeFence(modelText.trim())
        val baseMsg = when (request.format) {
            ExportFormat.XLSX -> "Listo, generé el archivo Excel **`$fileName`**. Puedes abrirlo, guardarlo en tu teléfono o compartirlo desde la tarjeta de abajo."
            ExportFormat.CSV -> "Listo, generé la tabla CSV **`$fileName`**. Puedes abrirla, guardarla o compartirla desde la tarjeta de abajo."
            ExportFormat.DOCX -> "Listo, generé el documento Word **`$fileName`**. Puedes abrirlo, guardarlo o compartirlo desde la tarjeta de abajo."
            ExportFormat.TXT -> "Listo, generé el archivo de texto **`$fileName`**. Puedes abrirlo, guardarlo o compartirlo desde la tarjeta de abajo."
            ExportFormat.PPTX -> "Listo, generé la presentación PowerPoint **`$fileName`**. Puedes abrirla, guardarla o compartirla desde la tarjeta de abajo."
            ExportFormat.HTML_SLIDES -> "Listo, generé la presentación web interactiva **`$fileName`**. Ábrela en tu navegador para navegar por las diapositivas offline."
            ExportFormat.HTML_PAGE -> "Listo, generé la página web **`$fileName`**. Ábrela en tu navegador, guárdala o compártela desde la tarjeta de abajo."
        }
        return if (request.format == ExportFormat.HTML_PAGE && cleanPreview.contains("<html", ignoreCase = true)) {
            baseMsg
        } else {
            val preview = cleanPreview.lines()
                .map { it.trim() }
                .filter { it.isNotBlank() && it != "---" }
                .take(4)
                .joinToString("\n")
                .take(360)
            if (preview.isNotBlank()) "$baseMsg\n\n$preview" else baseMsg
        }
    }

    fun parseMarkdownTable(text: String): List<List<String>> {
        val lines = text.lines().map { it.trim() }.filter { it.isNotBlank() }
        val pipeLines = lines.filter { it.contains('|') }
        if (pipeLines.size >= 2) {
            val rows = mutableListOf<List<String>>()
            for (line in pipeLines) {
                if (markdownSeparatorRegex.matches(line)) continue
                val stripped = line.removePrefix("|").removeSuffix("|")
                val cells = stripped.split('|').map { cleanInlineCell(it) }
                if (cells.any { it.isNotBlank() }) {
                    rows.add(cells)
                }
            }
            if (rows.isNotEmpty()) {
                val maxCols = rows.maxOf { it.size }.coerceAtLeast(1)
                return rows.map { row ->
                    if (row.size < maxCols) row + List(maxCols - row.size) { "" } else row
                }
            }
        }

        // Fallback: tab / semicolon / CSV separated rows
        val delim = when {
            lines.count { it.contains('\t') } >= 2 -> '\t'
            lines.count { it.contains(';') } >= 2 -> ';'
            lines.count { it.contains(',') } >= 2 -> ','
            else -> return emptyList()
        }
        val parsed = lines
            .filter { it.contains(delim) }
            .map { splitDelimitedLine(it, delim).map { cell -> cleanInlineCell(cell) } }
        val maxCols = parsed.maxOfOrNull { it.size } ?: 0
        return if (maxCols >= 2) {
            parsed.map { row -> if (row.size < maxCols) row + List(maxCols - row.size) { "" } else row }
        } else {
            emptyList()
        }
    }

    fun parseSlides(text: String, fallbackTitle: String): List<SlideContent> {
        val normalized = text.replace("\r\n", "\n").trim()
        val rawChunks = normalized
            .split(Regex("""(?m)^\s*---+\s*$"""))
            .map { it.trim() }
            .filter { it.isNotBlank() }

        val sections = if (rawChunks.size >= 2) {
            rawChunks
        } else {
            // Try splitting by # / ## headings
            val byHeading = normalized
                .split(Regex("""(?m)(?=^#{1,2}\s+)"""))
                .map { it.trim() }
                .filter { it.isNotBlank() }
            if (byHeading.size >= 2) byHeading else listOf(normalized)
        }

        val slides = mutableListOf<SlideContent>()
        sections.forEachIndexed { idx, chunk ->
            val lines = chunk.lines().map { it.trim() }.filter { it.isNotBlank() }
            if (lines.isEmpty()) return@forEachIndexed
            val titleRaw = lines.first()
                .removePrefix("###")
                .removePrefix("##")
                .removePrefix("#")
                .replace(Regex("""^(?i)(diapositiva|slide)\s+\d+\s*[:.\-–]?\s*"""), "")
                .replace("**", "")
                .trim()
                .ifBlank { if (idx == 0) fallbackTitle else "Diapositiva ${idx + 1}" }

            val rest = lines.drop(1).map {
                it.replace(bulletItemRegex, "")
                    .replace(numberedItemRegex, "")
                    .replace("**", "")
                    .trim()
            }.filter { it.isNotBlank() }

            if (idx == 0 && rest.size <= 2) {
                slides.add(
                    SlideContent(
                        title = titleRaw,
                        subtitle = rest.joinToString(" • "),
                        bullets = emptyList()
                    )
                )
            } else {
                slides.add(
                    SlideContent(
                        title = titleRaw,
                        subtitle = "",
                        bullets = rest.take(8)
                    )
                )
            }
        }

        return slides.ifEmpty {
            listOf(SlideContent(title = fallbackTitle, subtitle = "Presentación generada por AsistenteAI"))
        }
    }

    fun parseDocBlocks(text: String): List<DocBlock> {
        val blocks = mutableListOf<DocBlock>()
        val lines = text.replace("\r\n", "\n").lines()
        var i = 0
        while (i < lines.size) {
            val raw = lines[i]
            val trimmed = raw.trim()
            if (trimmed.isBlank()) {
                i++
                continue
            }
            if (trimmed.contains('|') && i + 1 < lines.size && lines[i + 1].contains('|')) {
                val tableLines = mutableListOf<String>()
                while (i < lines.size && lines[i].trim().contains('|')) {
                    tableLines.add(lines[i].trim())
                    i++
                }
                val rows = parseMarkdownTable(tableLines.joinToString("\n"))
                if (rows.isNotEmpty()) {
                    blocks.add(DocBlock.Table(rows))
                    continue
                }
            }
            when {
                trimmed.startsWith("# ") -> blocks.add(DocBlock.Heading1(trimmed.removePrefix("# ").trim().replace("**", "")))
                trimmed.startsWith("## ") -> blocks.add(DocBlock.Heading2(trimmed.removePrefix("## ").trim().replace("**", "")))
                trimmed.startsWith("### ") -> blocks.add(DocBlock.Heading2(trimmed.removePrefix("### ").trim().replace("**", "")))
                bulletItemRegex.containsMatchIn(trimmed) -> blocks.add(DocBlock.Bullet(bulletItemRegex.replaceFirst(trimmed, "").trim()))
                numberedItemRegex.containsMatchIn(trimmed) -> blocks.add(DocBlock.Bullet(trimmed))
                trimmed == "---" -> { /* visual divider skipped */ }
                else -> blocks.add(DocBlock.Paragraph(trimmed))
            }
            i++
        }
        return blocks
    }

    fun buildTxtBytes(content: String): ByteArray = content.toByteArray(Charsets.UTF_8)

    fun buildCsvBytes(rows: List<List<String>>): ByteArray {
        val sb = StringBuilder()
        // UTF-8 BOM so Excel opens Spanish accents cleanly
        sb.append('\uFEFF')
        for (row in rows) {
            sb.append(
                row.joinToString(",") { cell ->
                    val needsQuote = cell.contains(',') || cell.contains('"') || cell.contains('\n') || cell.contains('\r')
                    if (needsQuote) "\"${cell.replace("\"", "\"\"")}\"" else cell
                }
            )
            sb.append("\r\n")
        }
        return sb.toString().toByteArray(Charsets.UTF_8)
    }

    fun buildXlsxBytes(sheetTitle: String, rows: List<List<String>>): ByteArray {
        val safeSheetName = sheetTitle
            .replace(Regex("""[\\/*?:\[\]]"""), " ")
            .trim()
            .take(31)
            .ifBlank { "Datos" }

        val colCount = rows.maxOfOrNull { it.size }?.coerceAtLeast(1) ?: 1
        val colWidths = IntArray(colCount) { 12 }
        for (row in rows) {
            row.forEachIndexed { colIdx, value ->
                if (colIdx < colWidths.size) {
                    val width = (value.length + 4).coerceIn(10, 48)
                    if (width > colWidths[colIdx]) colWidths[colIdx] = width
                }
            }
        }

        val colsXml = buildString {
            append("<cols>")
            colWidths.forEachIndexed { idx, w ->
                val n = idx + 1
                append("""<col min="$n" max="$n" width="$w" customWidth="1"/>""")
            }
            append("</cols>")
        }

        val sheetDataXml = buildString {
            append("<sheetData>")
            rows.forEachIndexed { rowIdx, row ->
                val excelRow = rowIdx + 1
                val isHeader = rowIdx == 0
                append("""<row r="$excelRow"${if (isHeader) """ ht="22" customHeight="1"""" else ""}>""")
                row.forEachIndexed { colIdx, rawValue ->
                    val ref = "${excelColLetter(colIdx)}$excelRow"
                    val trimmed = rawValue.trim()
                    val styleIdx = if (isHeader) 1 else 0
                    val numericClean = trimmed.replace(",", "")
                    val isNumeric = !isHeader &&
                        trimmed.isNotEmpty() &&
                        numericRegex.matches(numericClean) &&
                        !(numericClean.startsWith("0") && numericClean.length > 1 && !numericClean.startsWith("0."))
                    if (isNumeric) {
                        append("""<c r="$ref" s="$styleIdx"><v>${xmlEscape(numericClean)}</v></c>""")
                    } else {
                        append("""<c r="$ref" s="$styleIdx" t="inlineStr"><is><t xml:space="preserve">${xmlEscape(trimmed)}</t></is></c>""")
                    }
                }
                append("</row>")
            }
            append("</sheetData>")
        }

        val contentTypes = """
            <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">
              <Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>
              <Default Extension="xml" ContentType="application/xml"/>
              <Override PartName="/xl/workbook.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml"/>
              <Override PartName="/xl/worksheets/sheet1.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml"/>
              <Override PartName="/xl/styles.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.styles+xml"/>
            </Types>
        """.trimIndent()

        val rootRels = """
            <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
              <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="xl/workbook.xml"/>
            </Relationships>
        """.trimIndent()

        val workbook = """
            <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"
                      xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">
              <sheets>
                <sheet name="${xmlEscape(safeSheetName)}" sheetId="1" r:id="rId1"/>
              </sheets>
            </workbook>
        """.trimIndent()

        val workbookRels = """
            <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
              <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="worksheets/sheet1.xml"/>
              <Relationship Id="rId2" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles" Target="styles.xml"/>
            </Relationships>
        """.trimIndent()

        val styles = """
            <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <styleSheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
              <fonts count="2">
                <font><sz val="11"/><color rgb="FF1F2937"/><name val="Calibri"/></font>
                <font><b/><sz val="11"/><color rgb="FFFFFFFF"/><name val="Calibri"/></font>
              </fonts>
              <fills count="3">
                <fill><patternFill patternType="none"/></fill>
                <fill><patternFill patternType="gray125"/></fill>
                <fill><patternFill patternType="solid"><fgColor rgb="FF1E3A8A"/><bgColor indexed="64"/></patternFill></fill>
              </fills>
              <borders count="2">
                <border><left/><right/><top/><bottom/><diagonal/></border>
                <border>
                  <left style="thin"><color rgb="FFD1D5DB"/></left>
                  <right style="thin"><color rgb="FFD1D5DB"/></right>
                  <top style="thin"><color rgb="FFD1D5DB"/></top>
                  <bottom style="thin"><color rgb="FFD1D5DB"/></bottom>
                  <diagonal/>
                </border>
              </borders>
              <cellStyleXfs count="1"><xf numFmtId="0" fontId="0" fillId="0" borderId="0"/></cellStyleXfs>
              <cellXfs count="2">
                <xf numFmtId="0" fontId="0" fillId="0" borderId="1" xfId="0" applyBorder="1" applyAlignment="1"><alignment vertical="center" wrapText="1"/></xf>
                <xf numFmtId="0" fontId="1" fillId="2" borderId="1" xfId="0" applyFont="1" applyFill="1" applyBorder="1" applyAlignment="1"><alignment horizontal="left" vertical="center" wrapText="1"/></xf>
              </cellXfs>
            </styleSheet>
        """.trimIndent()

        val sheet1 = """
            <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
              $colsXml
              $sheetDataXml
            </worksheet>
        """.trimIndent()

        return zipEntries(
            mapOf(
                "[Content_Types].xml" to contentTypes,
                "_rels/.rels" to rootRels,
                "xl/workbook.xml" to workbook,
                "xl/_rels/workbook.xml.rels" to workbookRels,
                "xl/styles.xml" to styles,
                "xl/worksheets/sheet1.xml" to sheet1
            )
        )
    }

    fun buildDocxBytes(title: String, blocks: List<DocBlock>): ByteArray {
        val bodyContent = buildString {
            val hasHeading1 = blocks.any { it is DocBlock.Heading1 }
            if (!hasHeading1 && title.isNotBlank()) {
                append(docxParagraphXml(title, styleId = "Heading1"))
            }
            for (block in blocks) {
                when (block) {
                    is DocBlock.Heading1 -> append(docxParagraphXml(block.text, styleId = "Heading1"))
                    is DocBlock.Heading2 -> append(docxParagraphXml(block.text, styleId = "Heading2"))
                    is DocBlock.Bullet -> append(docxParagraphXml("• ${block.text}", indentLeft = 420))
                    is DocBlock.Paragraph -> append(docxParagraphXml(block.text))
                    is DocBlock.Table -> append(docxTableXml(block.rows))
                }
            }
        }

        val contentTypes = """
            <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">
              <Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>
              <Default Extension="xml" ContentType="application/xml"/>
              <Override PartName="/word/document.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml"/>
              <Override PartName="/word/styles.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.styles+xml"/>
            </Types>
        """.trimIndent()

        val rootRels = """
            <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
              <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="word/document.xml"/>
            </Relationships>
        """.trimIndent()

        val documentRels = """
            <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
              <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles" Target="styles.xml"/>
            </Relationships>
        """.trimIndent()

        val styles = """
            <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <w:styles xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">
              <w:style w:type="paragraph" w:default="1" w:styleId="Normal">
                <w:name w:val="Normal"/>
                <w:rPr><w:rFonts w:ascii="Calibri" w:hAnsi="Calibri"/><w:color w:val="1F2937"/><w:sz w:val="22"/></w:rPr>
                <w:pPr><w:spacing w:after="120" w:line="276" w:lineRule="auto"/></w:pPr>
              </w:style>
              <w:style w:type="paragraph" w:styleId="Heading1">
                <w:name w:val="heading 1"/>
                <w:basedOn w:val="Normal"/>
                <w:rPr><w:b/><w:color w:val="1E3A8A"/><w:sz w:val="34"/></w:rPr>
                <w:pPr><w:spacing w:before="200" w:after="140"/></w:pPr>
              </w:style>
              <w:style w:type="paragraph" w:styleId="Heading2">
                <w:name w:val="heading 2"/>
                <w:basedOn w:val="Normal"/>
                <w:rPr><w:b/><w:color w:val="1D4ED8"/><w:sz w:val="26"/></w:rPr>
                <w:pPr><w:spacing w:before="160" w:after="80"/></w:pPr>
              </w:style>
            </w:styles>
        """.trimIndent()

        val document = """
            <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">
              <w:body>
                $bodyContent
                <w:sectPr>
                  <w:pgSz w:w="12240" w:h="15840"/>
                  <w:pgMar w:top="1080" w:right="1080" w:bottom="1080" w:left="1080"/>
                </w:sectPr>
              </w:body>
            </w:document>
        """.trimIndent()

        return zipEntries(
            mapOf(
                "[Content_Types].xml" to contentTypes,
                "_rels/.rels" to rootRels,
                "word/_rels/document.xml.rels" to documentRels,
                "word/styles.xml" to styles,
                "word/document.xml" to document
            )
        )
    }

    fun buildPptxBytes(title: String, slides: List<SlideContent>): ByteArray {
        val safeSlides = slides.ifEmpty {
            listOf(SlideContent(title = title, subtitle = "Presentación generada por AsistenteAI"))
        }

        val entries = linkedMapOf<String, String>()

        val slideContentTypeOverrides = safeSlides.indices.joinToString("\n") { idx ->
            """  <Override PartName="/ppt/slides/slide${idx + 1}.xml" ContentType="application/vnd.openxmlformats-officedocument.presentationml.slide+xml"/>"""
        }

        entries["[Content_Types].xml"] = """
            <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">
              <Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>
              <Default Extension="xml" ContentType="application/xml"/>
              <Override PartName="/ppt/presentation.xml" ContentType="application/vnd.openxmlformats-officedocument.presentationml.presentation.main+xml"/>
              <Override PartName="/ppt/slideMasters/slideMaster1.xml" ContentType="application/vnd.openxmlformats-officedocument.presentationml.slideMaster+xml"/>
              <Override PartName="/ppt/slideLayouts/slideLayout1.xml" ContentType="application/vnd.openxmlformats-officedocument.presentationml.slideLayout+xml"/>
              <Override PartName="/ppt/theme/theme1.xml" ContentType="application/vnd.openxmlformats-officedocument.theme+xml"/>
            $slideContentTypeOverrides
            </Types>
        """.trimIndent()

        entries["_rels/.rels"] = """
            <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
              <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="ppt/presentation.xml"/>
            </Relationships>
        """.trimIndent()

        val sldIdXml = safeSlides.indices.joinToString("\n") { idx ->
            """    <p:sldId id="${256 + idx}" r:id="rId${idx + 2}"/>"""
        }
        entries["ppt/presentation.xml"] = """
            <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <p:presentation xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main"
                            xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships"
                            xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main"
                            saveSubsetFonts="1">
              <p:sldMasterIdLst>
                <p:sldMasterId id="2147483648" r:id="rId1"/>
              </p:sldMasterIdLst>
              <p:sldIdLst>
            $sldIdXml
              </p:sldIdLst>
              <p:sldSz cx="12192000" cy="6858000" type="screen16x9"/>
              <p:notesSz cx="6858000" cy="9144000"/>
            </p:presentation>
        """.trimIndent()

        val slideRelsXml = safeSlides.indices.joinToString("\n") { idx ->
            """  <Relationship Id="rId${idx + 2}" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/slide" Target="slides/slide${idx + 1}.xml"/>"""
        }
        entries["ppt/_rels/presentation.xml.rels"] = """
            <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
              <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/slideMaster" Target="slideMasters/slideMaster1.xml"/>
            $slideRelsXml
              <Relationship Id="rId${safeSlides.size + 2}" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/theme" Target="theme/theme1.xml"/>
            </Relationships>
        """.trimIndent()

        entries["ppt/theme/theme1.xml"] = """
            <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <a:theme xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main" name="AsistenteAI">
              <a:themeElements>
                <a:clrScheme name="AsistenteAI">
                  <a:dk1><a:srgbClr val="0F172A"/></a:dk1>
                  <a:lt1><a:srgbClr val="FFFFFF"/></a:lt1>
                  <a:dk2><a:srgbClr val="1E3A8A"/></a:dk2>
                  <a:lt2><a:srgbClr val="F1F5F9"/></a:lt2>
                  <a:accent1><a:srgbClr val="2563EB"/></a:accent1>
                  <a:accent2><a:srgbClr val="0EA5E9"/></a:accent2>
                  <a:accent3><a:srgbClr val="10B981"/></a:accent3>
                  <a:accent4><a:srgbClr val="F59E0B"/></a:accent4>
                  <a:accent5><a:srgbClr val="8B5CF6"/></a:accent5>
                  <a:accent6><a:srgbClr val="EC4899"/></a:accent6>
                  <a:hlink><a:srgbClr val="2563EB"/></a:hlink>
                  <a:folHlink><a:srgbClr val="7C3AED"/></a:folHlink>
                </a:clrScheme>
                <a:fontScheme name="AsistenteAI">
                  <a:majorFont><a:latin typeface="Calibri"/><a:ea typeface=""/><a:cs typeface=""/></a:majorFont>
                  <a:minorFont><a:latin typeface="Calibri"/><a:ea typeface=""/><a:cs typeface=""/></a:minorFont>
                </a:fontScheme>
                <a:fmtScheme name="AsistenteAI">
                  <a:fillStyleLst><a:solidFill><a:schemeClr val="phClr"/></a:solidFill><a:solidFill><a:schemeClr val="phClr"/></a:solidFill><a:solidFill><a:schemeClr val="phClr"/></a:solidFill></a:fillStyleLst>
                  <a:lnStyleLst><a:ln w="9525"><a:solidFill><a:schemeClr val="phClr"/></a:solidFill></a:ln><a:ln w="25400"><a:solidFill><a:schemeClr val="phClr"/></a:solidFill></a:ln><a:ln w="38100"><a:solidFill><a:schemeClr val="phClr"/></a:solidFill></a:ln></a:lnStyleLst>
                  <a:effectStyleLst><a:effectStyle><a:effectLst/></a:effectStyle><a:effectStyle><a:effectLst/></a:effectStyle><a:effectStyle><a:effectLst/></a:effectStyle></a:effectStyleLst>
                  <a:bgFillStyleLst><a:solidFill><a:schemeClr val="phClr"/></a:solidFill><a:solidFill><a:schemeClr val="phClr"/></a:solidFill><a:solidFill><a:schemeClr val="phClr"/></a:solidFill></a:bgFillStyleLst>
                </a:fmtScheme>
              </a:themeElements>
            </a:theme>
        """.trimIndent()

        entries["ppt/slideMasters/slideMaster1.xml"] = """
            <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <p:sldMaster xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main"
                         xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships"
                         xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main">
              <p:cSld><p:spTree>
                <p:nvGrpSpPr><p:cNvPr id="1" name=""/><p:cNvGrpSpPr/><p:nvPr/></p:nvGrpSpPr>
                <p:grpSpPr><a:xfrm><a:off x="0" y="0"/><a:ext cx="0" cy="0"/><a:chOff x="0" y="0"/><a:chExt cx="0" cy="0"/></a:xfrm></p:grpSpPr>
              </p:spTree></p:cSld>
              <p:clrMap bg1="lt1" tx1="dk1" bg2="lt2" tx2="dk2" accent1="accent1" accent2="accent2" accent3="accent3" accent4="accent4" accent5="accent5" accent6="accent6" hlink="hlink" folHlink="folHlink"/>
              <p:sldLayoutIdLst><p:sldLayoutId id="2147483649" r:id="rId1"/></p:sldLayoutIdLst>
            </p:sldMaster>
        """.trimIndent()

        entries["ppt/slideMasters/_rels/slideMaster1.xml.rels"] = """
            <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
              <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/slideLayout" Target="../slideLayouts/slideLayout1.xml"/>
              <Relationship Id="rId2" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/theme" Target="../theme/theme1.xml"/>
            </Relationships>
        """.trimIndent()

        entries["ppt/slideLayouts/slideLayout1.xml"] = """
            <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <p:sldLayout xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main"
                         xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships"
                         xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main" type="blank" preserve="1">
              <p:cSld name="Blank"><p:spTree>
                <p:nvGrpSpPr><p:cNvPr id="1" name=""/><p:cNvGrpSpPr/><p:nvPr/></p:nvGrpSpPr>
                <p:grpSpPr><a:xfrm><a:off x="0" y="0"/><a:ext cx="0" cy="0"/><a:chOff x="0" y="0"/><a:chExt cx="0" cy="0"/></a:xfrm></p:grpSpPr>
              </p:spTree></p:cSld>
              <p:clrMapOvr><a:masterClrMapping/></p:clrMapOvr>
            </p:sldLayout>
        """.trimIndent()

        entries["ppt/slideLayouts/_rels/slideLayout1.xml.rels"] = """
            <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
              <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/slideMaster" Target="../slideMasters/slideMaster1.xml"/>
            </Relationships>
        """.trimIndent()

        safeSlides.forEachIndexed { idx, slide ->
            val slideNum = idx + 1
            entries["ppt/slides/slide$slideNum.xml"] = buildPptxSlideXml(slide, slideNum, safeSlides.size)
            entries["ppt/slides/_rels/slide$slideNum.xml.rels"] = """
                <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
                <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
                  <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/slideLayout" Target="../slideLayouts/slideLayout1.xml"/>
                </Relationships>
            """.trimIndent()
        }

        return zipEntries(entries)
    }

    private fun buildPptxSlideXml(slide: SlideContent, slideNum: Int, totalSlides: Int): String {
        val isCover = slideNum == 1
        return if (isCover) {
            val subtitleXml = if (slide.subtitle.isNotBlank()) {
                pptxTextBoxXml(
                    id = 4,
                    name = "Subtitle",
                    x = 900000,
                    y = 3950000,
                    cx = 10392000,
                    cy = 1200000,
                    paragraphs = listOf(slide.subtitle),
                    fontSizeHundredths = 2200,
                    colorHex = "CBD5E1",
                    bold = false,
                    align = "l"
                )
            } else ""
            """
                <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
                <p:sld xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main"
                       xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships"
                       xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main">
                  <p:cSld>
                    <p:bg><p:bgPr><a:solidFill><a:srgbClr val="0F172A"/></a:solidFill><a:effectLst/></p:bgPr></p:bg>
                    <p:spTree>
                      <p:nvGrpSpPr><p:cNvPr id="1" name=""/><p:cNvGrpSpPr/><p:nvPr/></p:nvGrpSpPr>
                      <p:grpSpPr><a:xfrm><a:off x="0" y="0"/><a:ext cx="0" cy="0"/><a:chOff x="0" y="0"/><a:chExt cx="0" cy="0"/></a:xfrm></p:grpSpPr>
                      ${pptxRectXml(id = 2, name = "AccentBar", x = 900000, y = 1850000, cx = 1400000, cy = 95000, colorHex = "38BDF8")}
                      ${pptxTextBoxXml(id = 3, name = "Title", x = 900000, y = 2150000, cx = 10392000, cy = 1650000, paragraphs = listOf(slide.title), fontSizeHundredths = 4200, colorHex = "FFFFFF", bold = true, align = "l")}
                      $subtitleXml
                    </p:spTree>
                  </p:cSld>
                  <p:clrMapOvr><a:masterClrMapping/></p:clrMapOvr>
                </p:sld>
            """.trimIndent()
        } else {
            val bulletLines = if (slide.bullets.isNotEmpty()) {
                slide.bullets.map { "•  $it" }
            } else if (slide.subtitle.isNotBlank()) {
                listOf(slide.subtitle)
            } else {
                listOf(" ")
            }
            """
                <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
                <p:sld xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main"
                       xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships"
                       xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main">
                  <p:cSld>
                    <p:bg><p:bgPr><a:solidFill><a:srgbClr val="F8FAFC"/></a:solidFill><a:effectLst/></p:bgPr></p:bg>
                    <p:spTree>
                      <p:nvGrpSpPr><p:cNvPr id="1" name=""/><p:cNvGrpSpPr/><p:nvPr/></p:nvGrpSpPr>
                      <p:grpSpPr><a:xfrm><a:off x="0" y="0"/><a:ext cx="0" cy="0"/><a:chOff x="0" y="0"/><a:chExt cx="0" cy="0"/></a:xfrm></p:grpSpPr>
                      ${pptxRectXml(id = 2, name = "TopBar", x = 0, y = 0, cx = 12192000, cy = 120000, colorHex = "1E3A8A")}
                      ${pptxTextBoxXml(id = 3, name = "SlideTitle", x = 760000, y = 420000, cx = 10672000, cy = 920000, paragraphs = listOf(slide.title), fontSizeHundredths = 3000, colorHex = "0F172A", bold = true, align = "l")}
                      ${pptxRectXml(id = 4, name = "TitleLine", x = 760000, y = 1360000, cx = 1100000, cy = 55000, colorHex = "2563EB")}
                      ${pptxTextBoxXml(id = 5, name = "Body", x = 760000, y = 1650000, cx = 10672000, cy = 4450000, paragraphs = bulletLines, fontSizeHundredths = 2000, colorHex = "1E293B", bold = false, align = "l", spaceAfter = 1400)}
                      ${pptxTextBoxXml(id = 6, name = "Footer", x = 9800000, y = 6300000, cx = 1700000, cy = 350000, paragraphs = listOf("$slideNum / $totalSlides"), fontSizeHundredths = 1200, colorHex = "64748B", bold = false, align = "r")}
                    </p:spTree>
                  </p:cSld>
                  <p:clrMapOvr><a:masterClrMapping/></p:clrMapOvr>
                </p:sld>
            """.trimIndent()
        }
    }

    private fun pptxRectXml(id: Int, name: String, x: Int, y: Int, cx: Int, cy: Int, colorHex: String): String {
        return """
            <p:sp>
              <p:nvSpPr><p:cNvPr id="$id" name="$name"/><p:cNvSpPr/><p:nvPr/></p:nvSpPr>
              <p:spPr>
                <a:xfrm><a:off x="$x" y="$y"/><a:ext cx="$cx" cy="$cy"/></a:xfrm>
                <a:prstGeom prst="rect"><a:avLst/></a:prstGeom>
                <a:solidFill><a:srgbClr val="$colorHex"/></a:solidFill>
                <a:ln><a:noFill/></a:ln>
              </p:spPr>
            </p:sp>
        """.trimIndent()
    }

    private fun pptxTextBoxXml(
        id: Int,
        name: String,
        x: Int,
        y: Int,
        cx: Int,
        cy: Int,
        paragraphs: List<String>,
        fontSizeHundredths: Int,
        colorHex: String,
        bold: Boolean,
        align: String,
        spaceAfter: Int = 600
    ): String {
        val boldAttr = if (bold) """ b="1"""" else ""
        val pXml = paragraphs.joinToString("") { text ->
            """<a:p><a:pPr algn="$align"><a:spcAft><a:spcPts val="$spaceAfter"/></a:spcAft></a:pPr><a:r><a:rPr lang="es-ES" sz="$fontSizeHundredths"$boldAttr dirty="0"><a:solidFill><a:srgbClr val="$colorHex"/></a:solidFill><a:latin typeface="Calibri"/></a:rPr><a:t>${xmlEscape(text)}</a:t></a:r></a:p>"""
        }
        return """
            <p:sp>
              <p:nvSpPr><p:cNvPr id="$id" name="$name"/><p:cNvSpPr txBox="1"/><p:nvPr/></p:nvSpPr>
              <p:spPr>
                <a:xfrm><a:off x="$x" y="$y"/><a:ext cx="$cx" cy="$cy"/></a:xfrm>
                <a:prstGeom prst="rect"><a:avLst/></a:prstGeom>
                <a:noFill/>
              </p:spPr>
              <p:txBody>
                <a:bodyPr wrap="square" lIns="91440" tIns="45720" rIns="91440" bIns="45720"/>
                <a:lstStyle/>
                $pXml
              </p:txBody>
            </p:sp>
        """.trimIndent()
    }

    fun buildHtmlSlides(title: String, slides: List<SlideContent>): String {
        val safeSlides = slides.ifEmpty { listOf(SlideContent(title = title)) }
        val slidesMarkup = safeSlides.mapIndexed { idx, slide ->
            val activeClass = if (idx == 0) " active" else ""
            if (idx == 0) {
                """
                <section class="slide cover$activeClass" aria-label="Diapositiva ${idx + 1}">
                  <div class="accent-bar"></div>
                  <h1>${htmlEscape(slide.title)}</h1>
                  ${if (slide.subtitle.isNotBlank()) """<p class="subtitle">${htmlEscape(slide.subtitle)}</p>""" else ""}
                </section>
                """.trimIndent()
            } else {
                val bulletsHtml = if (slide.bullets.isNotEmpty()) {
                    "<ul>" + slide.bullets.joinToString("") { "<li>${htmlEscape(it)}</li>" } + "</ul>"
                } else if (slide.subtitle.isNotBlank()) {
                    """<p class="subtitle">${htmlEscape(slide.subtitle)}</p>"""
                } else ""
                """
                <section class="slide$activeClass" aria-label="Diapositiva ${idx + 1}">
                  <div class="eyebrow">Diapositiva ${idx + 1}</div>
                  <h2>${htmlEscape(slide.title)}</h2>
                  $bulletsHtml
                </section>
                """.trimIndent()
            }
        }.joinToString("\n")

        return """
            <!DOCTYPE html>
            <html lang="es">
            <head>
              <meta charset="UTF-8" />
              <meta name="viewport" content="width=device-width, initial-scale=1.0" />
              <title>${htmlEscape(title)}</title>
              <style>
                :root { color-scheme: dark; }
                * { box-sizing: border-box; margin: 0; padding: 0; }
                body {
                  font-family: -apple-system, BlinkMacSystemFont, "Segoe UI", Roboto, sans-serif;
                  background: radial-gradient(circle at top right, #1e3a8a, #0f172a 55%, #020617);
                  color: #f8fafc;
                  min-height: 100vh;
                  display: flex;
                  flex-direction: column;
                  overflow: hidden;
                }
                .progress { height: 4px; background: rgba(255,255,255,0.12); width: 100%; }
                .progress-fill { height: 100%; background: linear-gradient(90deg, #38bdf8, #818cf8); width: 0%; transition: width 0.3s ease; }
                .deck { flex: 1; display: grid; place-items: center; padding: 24px; }
                .slide {
                  display: none;
                  width: min(980px, 100%);
                  min-height: min(560px, 72vh);
                  padding: clamp(28px, 6vw, 64px);
                  border-radius: 28px;
                  background: rgba(15, 23, 42, 0.78);
                  border: 1px solid rgba(148, 163, 184, 0.22);
                  box-shadow: 0 24px 60px rgba(0,0,0,0.45);
                  backdrop-filter: blur(12px);
                  flex-direction: column;
                  justify-content: center;
                  gap: 20px;
                  animation: fadeIn 0.28s ease;
                }
                .slide.active { display: flex; }
                .cover h1 { font-size: clamp(2rem, 5vw, 3.6rem); line-height: 1.12; letter-spacing: -0.02em; }
                .accent-bar { width: 88px; height: 6px; border-radius: 999px; background: linear-gradient(90deg, #38bdf8, #818cf8); }
                .eyebrow { font-size: 0.85rem; text-transform: uppercase; letter-spacing: 0.14em; color: #38bdf8; font-weight: 700; }
                h2 { font-size: clamp(1.5rem, 3.6vw, 2.5rem); line-height: 1.2; color: #ffffff; }
                .subtitle { font-size: clamp(1.05rem, 2.2vw, 1.4rem); color: #cbd5e1; line-height: 1.5; max-width: 68ch; }
                ul { list-style: none; display: grid; gap: 14px; margin-top: 8px; }
                li {
                  font-size: clamp(1rem, 2.1vw, 1.28rem);
                  line-height: 1.45;
                  color: #e2e8f0;
                  padding: 14px 18px;
                  border-radius: 14px;
                  background: rgba(30, 41, 59, 0.68);
                  border-left: 4px solid #38bdf8;
                }
                .controls {
                  display: flex;
                  align-items: center;
                  justify-content: center;
                  gap: 16px;
                  padding: 18px 24px 26px;
                }
                button {
                  min-height: 44px;
                  padding: 0 20px;
                  border-radius: 999px;
                  border: 1px solid rgba(148,163,184,0.35);
                  background: rgba(30, 41, 59, 0.85);
                  color: #f8fafc;
                  font-weight: 600;
                  font-size: 0.95rem;
                  cursor: pointer;
                }
                button:hover:not(:disabled) { background: #2563eb; border-color: #60a5fa; }
                button:disabled { opacity: 0.4; cursor: not-allowed; }
                .counter { min-width: 72px; text-align: center; color: #cbd5e1; font-variant-numeric: tabular-nums; font-weight: 600; }
                @keyframes fadeIn { from { opacity: 0; transform: translateY(10px); } to { opacity: 1; transform: translateY(0); } }
              </style>
            </head>
            <body>
              <div class="progress"><div class="progress-fill" id="progress"></div></div>
              <main class="deck">
                $slidesMarkup
              </main>
              <nav class="controls" aria-label="Navegación de diapositivas">
                <button id="prevBtn" type="button">← Anterior</button>
                <span class="counter" id="counter">1 / ${safeSlides.size}</span>
                <button id="nextBtn" type="button">Siguiente →</button>
              </nav>
              <script>
                (function() {
                  const slides = Array.from(document.querySelectorAll('.slide'));
                  const prevBtn = document.getElementById('prevBtn');
                  const nextBtn = document.getElementById('nextBtn');
                  const counter = document.getElementById('counter');
                  const progress = document.getElementById('progress');
                  let idx = 0;
                  function render() {
                    slides.forEach((s, i) => s.classList.toggle('active', i === idx));
                    counter.textContent = (idx + 1) + ' / ' + slides.length;
                    progress.style.width = (((idx + 1) / slides.length) * 100) + '%';
                    prevBtn.disabled = idx === 0;
                    nextBtn.disabled = idx === slides.length - 1;
                  }
                  function move(delta) {
                    const next = Math.max(0, Math.min(slides.length - 1, idx + delta));
                    if (next !== idx) { idx = next; render(); }
                  }
                  prevBtn.addEventListener('click', () => move(-1));
                  nextBtn.addEventListener('click', () => move(1));
                  document.addEventListener('keydown', (e) => {
                    if (e.key === 'ArrowRight' || e.key === ' ') move(1);
                    if (e.key === 'ArrowLeft') move(-1);
                  });
                  let startX = null;
                  document.addEventListener('touchstart', (e) => { startX = e.touches[0].clientX; });
                  document.addEventListener('touchend', (e) => {
                    if (startX === null) return;
                    const dx = e.changedTouches[0].clientX - startX;
                    if (dx < -45) move(1);
                    if (dx > 45) move(-1);
                    startX = null;
                  });
                  render();
                })();
              </script>
            </body>
            </html>
        """.trimIndent()
    }

    fun buildHtmlPage(rawText: String, title: String): String {
        val trimmed = rawText.trim()
        if (trimmed.contains("<!doctype html", ignoreCase = true) || trimmed.contains("<html", ignoreCase = true)) {
            return trimmed
        }
        val blocks = parseDocBlocks(trimmed)
        val bodyHtml = buildString {
            val hasH1 = blocks.any { it is DocBlock.Heading1 }
            if (!hasH1) append("<h1>${htmlEscape(title)}</h1>\n")
            var inList = false
            for (block in blocks) {
                if (block is DocBlock.Bullet) {
                    if (!inList) { append("<ul>\n"); inList = true }
                    append("  <li>${htmlEscape(block.text.replace("**", ""))}</li>\n")
                } else {
                    if (inList) { append("</ul>\n"); inList = false }
                    when (block) {
                        is DocBlock.Heading1 -> append("<h1>${htmlEscape(block.text)}</h1>\n")
                        is DocBlock.Heading2 -> append("<h2>${htmlEscape(block.text)}</h2>\n")
                        is DocBlock.Paragraph -> append("<p>${htmlEscape(block.text.replace("**", ""))}</p>\n")
                        is DocBlock.Table -> {
                            append("<table><thead><tr>")
                            block.rows.firstOrNull()?.forEach { append("<th>${htmlEscape(it)}</th>") }
                            append("</tr></thead><tbody>")
                            block.rows.drop(1).forEach { r ->
                                append("<tr>")
                                r.forEach { append("<td>${htmlEscape(it)}</td>") }
                                append("</tr>")
                            }
                            append("</tbody></table>\n")
                        }
                        is DocBlock.Bullet -> Unit
                    }
                }
            }
            if (inList) append("</ul>\n")
        }
        return """
            <!DOCTYPE html>
            <html lang="es">
            <head>
              <meta charset="UTF-8" />
              <meta name="viewport" content="width=device-width, initial-scale=1.0" />
              <title>${htmlEscape(title)}</title>
              <style>
                body { font-family: -apple-system, BlinkMacSystemFont, "Segoe UI", Roboto, sans-serif; background: #f8fafc; color: #0f172a; margin: 0; padding: 24px; line-height: 1.65; }
                main { max-width: 860px; margin: 0 auto; background: #ffffff; padding: clamp(24px, 5vw, 48px); border-radius: 20px; box-shadow: 0 12px 32px rgba(15,23,42,0.08); }
                h1 { color: #1e3a8a; font-size: clamp(1.8rem, 4vw, 2.5rem); margin-top: 0; }
                h2 { color: #1d4ed8; margin-top: 28px; }
                ul { padding-left: 22px; }
                li { margin-bottom: 8px; }
                table { width: 100%; border-collapse: collapse; margin: 18px 0; overflow: hidden; border-radius: 10px; }
                th { background: #1e3a8a; color: #ffffff; text-align: left; padding: 10px 12px; }
                td { border-bottom: 1px solid #e2e8f0; padding: 10px 12px; }
                tr:nth-child(even) td { background: #f8fafc; }
              </style>
            </head>
            <body>
              <main>
                $bodyHtml
              </main>
            </body>
            </html>
        """.trimIndent()
    }

    private fun docxParagraphXml(text: String, styleId: String? = null, indentLeft: Int = 0): String {
        val pPr = buildString {
            if (styleId != null || indentLeft > 0) {
                append("<w:pPr>")
                if (styleId != null) append("""<w:pStyle w:val="$styleId"/>""")
                if (indentLeft > 0) append("""<w:ind w:left="$indentLeft" w:hanging="220"/>""")
                append("</w:pPr>")
            }
        }
        val runs = buildDocxRuns(text)
        return "<w:p>$pPr$runs</w:p>"
    }

    private fun buildDocxRuns(text: String): String {
        val matches = boldRunRegex.findAll(text).toList()
        if (matches.isEmpty()) {
            return """<w:r><w:t xml:space="preserve">${xmlEscape(text)}</w:t></w:r>"""
        }
        val sb = StringBuilder()
        var cursor = 0
        for (match in matches) {
            if (match.range.first > cursor) {
                val plain = text.substring(cursor, match.range.first)
                sb.append("""<w:r><w:t xml:space="preserve">${xmlEscape(plain)}</w:t></w:r>""")
            }
            val bold = match.groupValues[1]
            sb.append("""<w:r><w:rPr><w:b/></w:rPr><w:t xml:space="preserve">${xmlEscape(bold)}</w:t></w:r>""")
            cursor = match.range.last + 1
        }
        if (cursor < text.length) {
            val tail = text.substring(cursor)
            sb.append("""<w:r><w:t xml:space="preserve">${xmlEscape(tail)}</w:t></w:r>""")
        }
        return sb.toString()
    }

    private fun docxTableXml(rows: List<List<String>>): String {
        return buildString {
            append("<w:tbl>")
            append(
                """
                <w:tblPr>
                  <w:tblW w:w="5000" w:type="pct"/>
                  <w:tblBorders>
                    <w:top w:val="single" w:sz="4" w:color="CBD5E1"/>
                    <w:left w:val="single" w:sz="4" w:color="CBD5E1"/>
                    <w:bottom w:val="single" w:sz="4" w:color="CBD5E1"/>
                    <w:right w:val="single" w:sz="4" w:color="CBD5E1"/>
                    <w:insideH w:val="single" w:sz="4" w:color="E2E8F0"/>
                    <w:insideV w:val="single" w:sz="4" w:color="E2E8F0"/>
                  </w:tblBorders>
                </w:tblPr>
                """.trimIndent()
            )
            rows.forEachIndexed { rIdx, row ->
                append("<w:tr>")
                row.forEach { cell ->
                    val shading = if (rIdx == 0) """<w:shd w:val="clear" w:color="auto" w:fill="1E3A8A"/>""" else ""
                    val rPr = if (rIdx == 0) """<w:rPr><w:b/><w:color w:val="FFFFFF"/></w:rPr>""" else ""
                    append("<w:tc><w:tcPr>$shading</w:tcPr><w:p><w:r>$rPr<w:t xml:space=\"preserve\">${xmlEscape(cell)}</w:t></w:r></w:p></w:tc>")
                }
                append("</w:tr>")
            }
            append("</w:tbl>")
        }
    }

    private fun zipEntries(entries: Map<String, String>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zos ->
            for ((path, content) in entries) {
                zos.putNextEntry(ZipEntry(path))
                zos.write(content.toByteArray(Charsets.UTF_8))
                zos.closeEntry()
            }
        }
        return out.toByteArray()
    }

    private fun excelColLetter(index: Int): String {
        var n = index
        val sb = StringBuilder()
        while (n >= 0) {
            sb.append(('A'.code + (n % 26)).toChar())
            n = (n / 26) - 1
        }
        return sb.reverse().toString()
    }

    private fun splitDelimitedLine(line: String, delimiter: Char): List<String> {
        val result = mutableListOf<String>()
        val cur = StringBuilder()
        var inQuotes = false
        var i = 0
        while (i < line.length) {
            val ch = line[i]
            when {
                ch == '"' -> {
                    if (inQuotes && i + 1 < line.length && line[i + 1] == '"') {
                        cur.append('"')
                        i++
                    } else {
                        inQuotes = !inQuotes
                    }
                }
                ch == delimiter && !inQuotes -> {
                    result.add(cur.toString())
                    cur.setLength(0)
                }
                else -> cur.append(ch)
            }
            i++
        }
        result.add(cur.toString())
        return result
    }

    private fun unwrapCodeFence(text: String): String {
        val match = codeFenceRegex.find(text.trim())
        return match?.groupValues?.getOrNull(1)?.trim() ?: text
    }

    private fun cleanInlineCell(cell: String): String {
        return cell.trim().replace("**", "").replace("`", "")
    }

    private fun stripLightMarkdown(text: String): String {
        return text.replace("**", "").replace("`", "")
    }

    private fun xmlEscape(text: String): String {
        return buildString(text.length) {
            for (ch in text) {
                when (ch) {
                    '&' -> append("&amp;")
                    '<' -> append("&lt;")
                    '>' -> append("&gt;")
                    '"' -> append("&quot;")
                    '\'' -> append("&apos;")
                    else -> {
                        if (ch == '\t' || ch == '\n' || ch == '\r' || ch.code >= 0x20) {
                            append(ch)
                        }
                    }
                }
            }
        }
    }

    private fun htmlEscape(text: String): String {
        return text
            .replace("&", "&amp;")
            .replace("<", "&lt;")
            .replace(">", "&gt;")
            .replace("\"", "&quot;")
    }

    private fun normalize(text: String): String {
        val decomposed = Normalizer.normalize(text, Normalizer.Form.NFD)
        return multiSpaceRegex.replace(
            decomposed.replace(Regex("\\p{InCombiningDiacriticalMarks}+"), "").lowercase(Locale.ROOT),
            " "
        ).trim()
    }
}

class DocumentExportGenerator(private val context: Context) {
    fun generate(request: DocumentExportRequest, modelText: String): GeneratedDocumentFile {
        val dir = File(context.filesDir, "generated_docs").apply { mkdirs() }
        val shortId = UUID.randomUUID().toString().take(6)
        val fileName = "${request.suggestedBaseName}_$shortId.${request.format.extension}"
        val file = File(dir, fileName)
        val bytes = DocumentExportHelper.buildOutputBytes(request, modelText)
        file.writeBytes(bytes)
        return GeneratedDocumentFile(
            file = file,
            fileName = fileName,
            mimeType = request.format.mimeType,
            format = request.format,
            sizeBytes = file.length()
        )
    }
}
