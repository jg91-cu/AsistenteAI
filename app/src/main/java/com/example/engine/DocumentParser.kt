package com.example.engine

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import java.io.InputStream
import java.util.zip.ZipInputStream

data class ParsedDocument(
    val fileName: String,
    val mimeType: String,
    val extractedText: String,
    val charCount: Int,
    val wasTruncated: Boolean
)

class DocumentParser(private val context: Context) {

    suspend fun parseUri(uri: Uri, maxChars: Int = 24_000): Result<ParsedDocument> =
        withContext(Dispatchers.IO) {
            runCatching {
                val fileName = resolveFileName(uri)
                val mimeType = context.contentResolver.getType(uri).orEmpty()
                val lowerName = fileName.lowercase()

                val rawText = context.contentResolver.openInputStream(uri)?.use { stream ->
                    when {
                        lowerName.endsWith(".pdf") || mimeType == "application/pdf" ->
                            extractPdfText(stream)
                        lowerName.endsWith(".docx") ||
                            mimeType == "application/vnd.openxmlformats-officedocument.wordprocessingml.document" ->
                            extractDocxText(stream)
                        else -> stream.bufferedReader(Charsets.UTF_8).readText()
                    }
                } ?: error("Unable to open selected document.")

                val cleaned = rawText.trim()
                val truncated = cleaned.length > maxChars
                val finalContent = if (truncated) cleaned.take(maxChars) else cleaned
                ParsedDocument(
                    fileName = fileName,
                    mimeType = mimeType,
                    extractedText = finalContent,
                    charCount = cleaned.length,
                    wasTruncated = truncated
                )
            }
        }

    private fun extractPdfText(inputStream: InputStream): String {
        PDDocument.load(inputStream).use { document ->
            val stripper = PDFTextStripper()
            return stripper.getText(document)
        }
    }

    private fun extractDocxText(inputStream: InputStream): String {
        val builder = StringBuilder()
        ZipInputStream(inputStream).use { zip ->
            var entry = zip.nextEntry
            while (entry != null) {
                if (entry.name == "word/document.xml") {
                    val factory = XmlPullParserFactory.newInstance()
                    factory.isNamespaceAware = true
                    val parser = factory.newPullParser()
                    parser.setInput(zip, "UTF-8")
                    var eventType = parser.eventType
                    while (eventType != XmlPullParser.END_DOCUMENT) {
                        when (eventType) {
                            XmlPullParser.TEXT -> builder.append(parser.text)
                            XmlPullParser.END_TAG -> {
                                if (parser.name == "p") {
                                    builder.append('\n')
                                }
                            }
                        }
                        eventType = parser.next()
                    }
                    break
                }
                zip.closeEntry()
                entry = zip.nextEntry
            }
        }
        return builder.toString()
    }

    private fun resolveFileName(uri: Uri): String {
        var result: String? = null
        if (uri.scheme == "content") {
            context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) result = cursor.getString(idx)
                }
            }
        }
        return result ?: uri.lastPathSegment?.substringAfterLast('/') ?: "document.txt"
    }
}
