package com.example.engine

import com.example.data.local.ChatMessageEntity
import com.example.data.local.MessageRole
import java.text.Normalizer

data class ResolvedImageRequest(
    val finalPrompt: String,
    val isRefinement: Boolean,
    val usedPreviousContext: Boolean
)

object ImagePromptHelper {
    private val multiSpaceRegex = Regex("""\s+""")
    private val boldPromptRegex = Regex("""\*\*(.+?)\*\*""")

    private val creationVerbsEs = listOf(
        "creame", "crea ", "crear ", "generame", "genera ", "generar ",
        "hazme", "haz ", "dibujame", "dibuja ", "dibujar ",
        "pintame", "pinta ", "pintar ", "ilustrame", "ilustra ", "ilustrar ",
        "disename", "disena ", "renderizame", "renderiza ",
        "produce ", "fabricame", "saca "
    )

    private val imageNouns = listOf(
        "imagen", "foto", "fotografia", "dibujo", "ilustracion", "retrato",
        "paisaje", "logo", "icono", "poster", "wallpaper", "fondo de pantalla",
        "escena", "cuadro", "arte", "caricatura", "boceto", "avatar", "banner",
        "image", "picture", "photo", "drawing", "illustration", "artwork",
        "sketch", "painting", "portrait"
    )

    private val directDrawVerbs = listOf(
        "dibujame ", "dibuja ", "pintame ", "pinta ", "ilustrame ", "ilustra ",
        "draw me ", "draw a ", "draw an ", "draw ", "paint me ", "paint a ", "paint an "
    )

    private val englishCreationPatterns = listOf(
        "generate an image", "generate a image", "generate image", "generate a photo",
        "generate a picture", "create an image", "create a image", "create image",
        "create a photo", "create a picture", "make an image", "make a photo",
        "make a picture", "render an image", "create another image", "generate another image"
    )

    private val questionOrSearchExclusions = listOf(
        "como crear", "como se crea", "como generar", "como se genera",
        "que es una imagen", "para que sirve", "explica ", "dime si puedes",
        "puedes decirme", "donde esta", "en donde esta", "por que ",
        "busca una imagen", "busca una foto", "buscar imagen", "buscar foto",
        "encuentra una imagen", "encuentra una foto", "en mi galeria",
        "en mis archivos", "en la carpeta", "en internet", "descarga una imagen",
        "borra la imagen", "elimina la imagen", "elimina la foto", "abre la imagen",
        "how to create", "how to generate", "what is an image", "where is ",
        "search for an image", "find a photo", "delete the image"
    )

    private val nonImageFollowUpExclusions = listOf(
        "hola", "buenos dias", "buenas tardes", "buenas noches",
        "gracias", "muchas gracias", "ok", "okay", "vale", "genial", "perfecto",
        "bien", "mal", "excelente", "listo", "adios", "chao",
        "hello", "hi", "thanks", "thank you", "cool", "great", "nice", "good",
        "donde esta", "en donde", "por que", "porque", "que es", "quien es",
        "como se", "como hago", "cuando ", "cuanto ", "where is", "why ", "what is",
        "enciende", "apaga", "llama ", "llamar ", "abre ", "abrir ", "envia ", "manda ",
        "busca en internet", "kotlin", "python", "javascript", "typescript",
        "sql", "regex", "compile", "etecsa", "banca", "transferencia", "saldo"
    )

    private val newImageMarkers = listOf(
        "otra imagen", "otra foto", "otro dibujo", "otra ilustracion",
        "otra pintura", "otra escena", "otro retrato",
        "nueva imagen", "nueva foto", "nuevo dibujo", "imagen nueva",
        "foto nueva", "imagen diferente", "foto diferente", "empezar de nuevo",
        "another image", "another photo", "another picture", "another drawing",
        "new image", "new photo", "different image", "start over"
    )

    private val previousReferenceMarkers = listOf(
        "de la anterior", "a la anterior", "la anterior", "el anterior",
        "de la misma", "la misma", "el mismo", "los mismos", "las mismas",
        "esa imagen", "esa foto", "ese dibujo", "esta imagen", "esta foto",
        "imagen anterior", "foto anterior", "dibujo anterior",
        "igual pero", "parecida", "similar", "basada en", "basado en",
        "manteniendo", "conservando", "agregale", "anadele", "ponle",
        "cambiale", "modificale", "quitalo", "quitale",
        "previous image", "last image", "same as", "based on", "keep the",
        "similar to", "from the previous"
    )

    private val refinementStarts = listOf(
        "con ", "sin ", "en ", "de noche", "de dia", "al atardecer", "al amanecer",
        "mas ", "menos ", "agrega", "anade", "ponle", "pon ", "cambia", "cambiale",
        "hazla", "hazlo", "ahora ", "estilo ", "color ", "colores ", "fondo ",
        "misma ", "mismo ", "pero ", "quiero que", "que tenga", "que este",
        "que sea", "que se vea", "un poco mas", "mucho mas", "muy ", "realista",
        "hiperrealista", "anime", "cartoon", "caricatura", "acuerela", "acuarela",
        "with ", "without ", "more ", "less ", "add ", "change ", "make it ",
        "style ", "realistic", "at night", "darker", "brighter", "closer"
    )

    private val stripPrefixRegex = Regex(
        """^(?:por favor\s+|porfa\s+|please\s+|puedes\s+|podr[ií]as\s+|quiero que\s+|me puedes\s+|me podr[ií]as\s+)?""" +
            """(?:me\s+)?(?:cr[eé]ame|crea|crear|gen[eé]rame|genera|generar|hazme|haz|hacer|dib[uú]jame|dibuja|dibujar|p[ií]ntame|pinta|pintar|il[uú]strame|ilustra|dis[eé][nñ]ame|dise[nñ]a|render[ií]zame|renderiza|create|generate|make|draw|paint|illustrate|render)(?:\s+me)?\s+""" +
            """(?:(?:una|un|la|el|otra|otro|nueva|nuevo)\s+)?""" +
            """(?:(?:im[aá]gen|foto|fotograf[ií]a|dibujo|ilustraci[oó]n|retrato|escena|pintura|cuadro|image|photo|picture|drawing|illustration)\s+)?""" +
            """(?:(?:nueva|nuevo|diferente|otro|otra)\s+)?""" +
            """(?:(?:de|sobre|acerca de|con|of|about|showing)\s+)?""",
        RegexOption.IGNORE_CASE
    )

    private val leadingQuestionWrapperRegex = Regex(
        """^[¿?¡!\s]+"""
    )

    fun extractLastImagePrompt(history: List<ChatMessageEntity>): String? {
        val lastImgMsg = history.lastOrNull {
            it.role == MessageRole.ASSISTANT.name && !it.generatedImagePath.isNullOrBlank()
        } ?: return null
        val match = boldPromptRegex.find(lastImgMsg.content)
        val extracted = match?.groupValues?.getOrNull(1)?.trim()
        return extracted?.takeIf { it.isNotBlank() }
    }

    fun isExplicitImageRequest(rawPrompt: String): Boolean {
        val trimmed = rawPrompt.trim()
        if (trimmed.isBlank()) return false
        if (trimmed.startsWith("/imagine ", ignoreCase = true)) return true

        val norm = normalize(trimmed)
        if (questionOrSearchExclusions.any { it in norm }) return false
        if (englishCreationPatterns.any { it in norm }) return true
        if (directDrawVerbs.any { norm.startsWith(it) || " $it" in norm }) return true

        val hasCreationVerb = creationVerbsEs.any { it in norm }
        val hasImageNoun = imageNouns.any { it in norm }
        if (hasCreationVerb && hasImageNoun) return true

        // Handle "creame otra de un barco" right after context only via resolve(),
        // while keeping "creame otra imagen" / "otra foto" always explicit here.
        return newImageMarkers.any { it in norm } &&
            (hasCreationVerb || norm.startsWith("otra ") || norm.startsWith("nueva ") || norm.startsWith("another ") || norm.startsWith("new "))
    }

    fun resolve(
        rawPrompt: String,
        explicitModeToggle: Boolean,
        lastImagePrompt: String?,
        lastAssistantWasImage: Boolean
    ): ResolvedImageRequest? {
        val trimmed = rawPrompt.trim()
        if (trimmed.isBlank()) return null

        val norm = normalize(trimmed)
        val explicit = explicitModeToggle || isExplicitImageRequest(trimmed)
        val isNewImage = newImageMarkers.any { it in norm }
        val refsPrevious = previousReferenceMarkers.any { it in norm }

        if (explicit) {
            val cleaned = cleanImageSubject(trimmed)
            val usePrevious = lastImagePrompt != null && (
                refsPrevious || (cleaned.isBlank() && !isNewImage)
                )
            val finalPrompt = when {
                isNewImage && !refsPrevious -> cleaned.ifBlank { trimmed }
                usePrevious -> {
                    val prev = lastImagePrompt!!
                    if (cleaned.isBlank()) prev else "$prev, $cleaned"
                }
                else -> cleaned.ifBlank { trimmed }
            }
            return ResolvedImageRequest(
                finalPrompt = finalPrompt,
                isRefinement = usePrevious,
                usedPreviousContext = usePrevious
            )
        }

        // Non-explicit follow-up: only refine when the immediately previous assistant reply was a generated image
        if (lastAssistantWasImage && !lastImagePrompt.isNullOrBlank() && isImageRefinementFollowUp(norm, trimmed)) {
            val cleanedDetail = cleanRefinementDetail(trimmed)
            return ResolvedImageRequest(
                finalPrompt = "$lastImagePrompt, $cleanedDetail",
                isRefinement = true,
                usedPreviousContext = true
            )
        }

        return null
    }

    private fun isImageRefinementFollowUp(norm: String, raw: String): Boolean {
        if (norm.length < 3 || norm.length > 180) return false
        if (norm in nonImageFollowUpExclusions) return false
        if (nonImageFollowUpExclusions.any { norm.startsWith("$it ") || norm == it }) return false
        if (questionOrSearchExclusions.any { it in norm }) return false

        val isQuestion = raw.contains('?') || raw.contains('¿')
        if (isQuestion) {
            // Allow polite edit questions like "¿puedes hacerla de noche?" or "¿la haces más realista?"
            val isEditQuestion = refsOrRefinementQuestion(norm)
            if (!isEditQuestion) return false
        }

        if (previousReferenceMarkers.any { it in norm }) return true
        if (refinementStarts.any { norm.startsWith(it) || norm.contains(it) }) return true

        // Short descriptive continuation right after an image (e.g., "en la nieve, estilo óleo")
        val words = norm.split(' ').filter { it.isNotBlank() }
        return !isQuestion && words.size in 1..14
    }

    private fun refsOrRefinementQuestion(norm: String): Boolean {
        return norm.contains("puedes hacerla") || norm.contains("puedes hacerlo") ||
            norm.contains("puedes poner") || norm.contains("puedes agregar") ||
            norm.contains("puedes cambiar") || norm.contains("can you make it") ||
            norm.contains("can you add") || norm.contains("can you change")
    }

    private fun cleanImageSubject(raw: String): String {
        val withoutCmd = raw.trim()
            .removePrefix("/imagine ")
            .removePrefix("/IMAGINE ")
            .trim()
            .replace(leadingQuestionWrapperRegex, "")
            .trimEnd('?', '!')
        val stripped = stripPrefixRegex.replaceFirst(withoutCmd, "").trim()
        // Avoid over-stripping if regex consumed the whole meaningful prompt
        val candidate = if (stripped.length >= 2) stripped else withoutCmd
        return multiSpaceRegex.replace(candidate, " ").trim(' ', ',', '.', ':')
    }

    private fun cleanRefinementDetail(raw: String): String {
        val cleaned = raw.trim()
            .replace(leadingQuestionWrapperRegex, "")
            .trimEnd('?', '!')
        return multiSpaceRegex.replace(cleaned, " ").trim(' ', ',', '.', ':')
    }

    private val imageEditVerbs = listOf(
        "modifica", "modificala", "modificalo", "edita", "editala", "editalo",
        "cambia ", "cambiale", "cambialo", "cambiame", "cambia el", "cambia la",
        "ponle", "pon ", "agregale", "agrega ", "anadele", "anade ",
        "quitale", "quita ", "borrale", "elimina el", "elimina la",
        "hazla", "hazlo", "convierte", "conviertela", "conviertelo",
        "transforma", "transformala", "transformalo", "recrea", "recreala", "recrealo",
        "mejora la", "mejora esta", "colorea", "retoca", "pasa esta", "pasala",
        "estilo ", "version ", "en modo ", "de noche", "de dia", "al atardecer",
        "edit ", "modify ", "change ", "replace ", "add ", "remove ", "make it ",
        "turn it ", "transform ", "recreate ", "restyle ", "convert "
    )

    private val pureAnalysisExclusions = listOf(
        "que ves", "que hay", "que dice", "que es ", "describe ", "describeme",
        "analiza ", "explica ", "lee ", "transcribe ", "traduce ", "resumen",
        "identifica ", "cuantos ", "cuantas ", "donde fue", "quien es",
        "what do you see", "what is in", "describe this", "read the text",
        "analyze this", "explain this", "translate this", "ocr"
    )

    fun isImageModificationRequest(rawPrompt: String): Boolean {
        val trimmed = rawPrompt.trim()
        if (trimmed.isBlank()) return false
        val norm = normalize(trimmed)
        if (pureAnalysisExclusions.any { it in norm } &&
            imageEditVerbs.none { it in norm }
        ) {
            return false
        }
        return imageEditVerbs.any { it in norm }
    }

    fun buildVisionEditPrompt(userInstruction: String): String {
        return """
            Describe this image concisely in English as a single rich visual generation prompt (subject, clothing/features, pose, objects, composition, lighting) AND seamlessly apply the user's requested modification: "$userInstruction".
            Return ONLY the final image generation prompt (1-3 vivid sentences, no explanations, no questions, no markdown).
        """.trimIndent()
    }

    private fun normalize(text: String): String {
        val decomposed = Normalizer.normalize(text, Normalizer.Form.NFD)
        return multiSpaceRegex.replace(
            decomposed.replace(Regex("\\p{InCombiningDiacriticalMarks}+"), "").lowercase(),
            " "
        ).trim()
    }
}
