package com.example.engine

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.Uri
import android.provider.OpenableColumns
import com.example.data.local.LocalModelEntity
import com.example.data.local.ModelCapability
import com.example.data.local.ModelDao
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.util.UUID
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

data class DownloadProgressState(
    val modelId: String,
    val modelName: String = "",
    val bytesDownloaded: Long,
    val totalBytes: Long,
    val speedMbPerSec: Float,
    val statusLabel: String,
    val isQueued: Boolean = false,
    val isExtracting: Boolean = false
) {
    val progress: Float
        get() = if (totalBytes > 0L) (bytesDownloaded.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f) else 0f
}

@Serializable
private data class ExportedModelManifest(
    val id: String,
    val name: String,
    val family: String,
    val capability: String,
    val runtimeEngine: String,
    val quantization: String,
    val parameterBillions: Float,
    val contextLimit: Int,
    val description: String = "",
    val recommendedMinRamGb: Int = 4,
    val mainFileName: String = "",
    val mmprojFileName: String = ""
)

class ModelDownloadManager(
    private val context: Context,
    private val okHttpClient: OkHttpClient,
    private val modelDao: ModelDao,
    private val scope: CoroutineScope
) {
    private val modelsDir: File by lazy {
        File(context.filesDir, "models").apply { mkdirs() }
    }

    private val json = Json { ignoreUnknownKeys = true; prettyPrint = true }

    private val queueLock = Any()
    private val downloadQueue = ArrayDeque<LocalModelEntity>()
    private var currentDownloadingId: String? = null
    private var currentModelJob: Job? = null
    private var queueRunnerJob: Job? = null
    private val extractionJobs = mutableMapOf<String, Job>()
    private val extractionSemaphore = Semaphore(1)

    private val _downloads = MutableStateFlow<Map<String, DownloadProgressState>>(emptyMap())
    val downloads: StateFlow<Map<String, DownloadProgressState>> = _downloads.asStateFlow()

    private val _exportingModelId = MutableStateFlow<String?>(null)
    val exportingModelId: StateFlow<String?> = _exportingModelId.asStateFlow()

    fun startDownload(model: LocalModelEntity) {
        if (model.downloadUrl.isBlank()) return
        var enqueued = false
        synchronized(queueLock) {
            if (currentDownloadingId == model.id ||
                downloadQueue.any { it.id == model.id } ||
                extractionJobs[model.id]?.isActive == true
            ) {
                return
            }
            downloadQueue.addLast(model)
            enqueued = true
        }
        if (enqueued) {
            val mainFileName = "${model.id}_${model.downloadUrl.substringAfterLast('/')}"
            val partialBytes = File(modelsDir, "$mainFileName.part").takeIf { it.exists() }?.length() ?: 0L
            updateProgress(
                model.id,
                DownloadProgressState(
                    modelId = model.id,
                    modelName = model.name,
                    bytesDownloaded = partialBytes,
                    totalBytes = model.sizeBytes,
                    speedMbPerSec = 0f,
                    statusLabel = if (partialBytes > 0L) {
                        "En cola (${formatMb(partialBytes)} / ${formatMb(model.sizeBytes)})"
                    } else {
                        "En cola..."
                    },
                    isQueued = true
                )
            )
            ModelDownloadService.start(context)
            ensureQueueRunnerStarted()
        }
    }

    private fun ensureQueueRunnerStarted() {
        synchronized(queueLock) {
            if (queueRunnerJob?.isActive == true) return
            queueRunnerJob = scope.launch(Dispatchers.IO) {
                try {
                    while (true) {
                        val nextModel: LocalModelEntity? = synchronized(queueLock) {
                            if (downloadQueue.isEmpty()) {
                                currentDownloadingId = null
                                null
                            } else {
                                val next = downloadQueue.removeFirst()
                                currentDownloadingId = next.id
                                next
                            }
                        }
                        if (nextModel == null) break

                        val job = scope.launch(Dispatchers.IO) {
                            executeNetworkDownloadPhase(nextModel)
                        }
                        synchronized(queueLock) {
                            currentModelJob = job
                        }
                        job.join()
                        synchronized(queueLock) {
                            if (currentDownloadingId == nextModel.id) {
                                currentDownloadingId = null
                            }
                            currentModelJob = null
                        }
                    }
                } finally {
                    synchronized(queueLock) {
                        currentDownloadingId = null
                        currentModelJob = null
                    }
                    stopServiceIfIdle()
                }
            }
        }
    }

    private suspend fun executeNetworkDownloadPhase(model: LocalModelEntity) {
        try {
            val isTarBz2 = model.downloadUrl.endsWith(".tar.bz2", ignoreCase = true)
            val mainFileName = "${model.id}_${model.downloadUrl.substringAfterLast('/')}"
            val targetFile = File(modelsDir, mainFileName)
            val targetDoneMarker = File(modelsDir, "$mainFileName.done")
            val extractDir = File(modelsDir, model.id)

            updateProgress(
                model.id,
                DownloadProgressState(
                    modelId = model.id,
                    modelName = model.name,
                    bytesDownloaded = File(modelsDir, "$mainFileName.part").takeIf { it.exists() }?.length() ?: 0L,
                    totalBytes = model.sizeBytes,
                    speedMbPerSec = 0f,
                    statusLabel = "Conectando...",
                    isQueued = false
                )
            )

            if (isTarBz2) {
                val alreadyExtracted = targetDoneMarker.exists() &&
                    extractDir.exists() &&
                    extractDir.walkTopDown().any { it.isFile && it.name.endsWith(".onnx", ignoreCase = true) }

                if (!alreadyExtracted) {
                    if (!targetFile.exists() || targetFile.length() == 0L) {
                        downloadSingleFileResumable(
                            modelId = model.id,
                            modelName = model.name,
                            url = model.downloadUrl,
                            destFile = targetFile,
                            fallbackTotal = model.sizeBytes,
                            labelPrefix = "Descargando"
                        )
                    }
                }

                // Download shared Silero VAD during the network phase so background extraction is 100% local
                // and the next queued model can start downloading immediately right after this.
                if (model.runtimeEngine == "sherpa-onnx") {
                    ensureSharedSileroVad(model.id, model.name)
                }

                launchExtractionPhase(
                    model = model,
                    targetFile = targetFile,
                    targetDoneMarker = targetDoneMarker,
                    extractDir = extractDir,
                    alreadyExtracted = alreadyExtracted
                )
                return
            }

            if (!(targetDoneMarker.exists() && targetFile.exists() && targetFile.length() > 0L)) {
                downloadSingleFileResumable(
                    modelId = model.id,
                    modelName = model.name,
                    url = model.downloadUrl,
                    destFile = targetFile,
                    fallbackTotal = model.sizeBytes,
                    labelPrefix = "Descargando"
                )
                targetDoneMarker.writeText("ok")
            }
            val finalPath = targetFile.absolutePath
            val finalSize = targetFile.length()

            var mmprojLocalPath = ""
            if (model.mmprojUrl.isNotBlank()) {
                val mmprojFile = File(modelsDir, "${model.id}_mmproj.gguf")
                val mmprojDone = File(modelsDir, "${model.id}_mmproj.gguf.done")
                if (!(mmprojDone.exists() && mmprojFile.exists() && mmprojFile.length() > 0L)) {
                    downloadSingleFileResumable(
                        modelId = model.id,
                        modelName = model.name,
                        url = model.mmprojUrl,
                        destFile = mmprojFile,
                        fallbackTotal = 120_000_000L,
                        labelPrefix = "Descargando proyector visual"
                    )
                    mmprojDone.writeText("ok")
                }
                mmprojLocalPath = mmprojFile.absolutePath
                mmprojDone.delete()
            }

            targetDoneMarker.delete()
            modelDao.upsertModel(
                model.copy(
                    filePath = finalPath,
                    mmprojPath = mmprojLocalPath,
                    sizeBytes = finalSize,
                    isDownloaded = true
                )
            )
            removeProgress(model.id)
        } catch (ce: CancellationException) {
            removeProgress(model.id)
            throw ce
        } catch (e: Exception) {
            updateProgress(
                model.id,
                DownloadProgressState(
                    modelId = model.id,
                    modelName = model.name,
                    bytesDownloaded = 0L,
                    totalBytes = model.sizeBytes,
                    speedMbPerSec = 0f,
                    statusLabel = "Error: ${e.message ?: "Download failed"}",
                    isQueued = false
                )
            )
        }
    }

    private fun launchExtractionPhase(
        model: LocalModelEntity,
        targetFile: File,
        targetDoneMarker: File,
        extractDir: File,
        alreadyExtracted: Boolean
    ) {
        val archiveSize = targetFile.takeIf { it.exists() }?.length()?.coerceAtLeast(1L) ?: model.sizeBytes
        updateProgress(
            model.id,
            DownloadProgressState(
                modelId = model.id,
                modelName = model.name,
                bytesDownloaded = 0L,
                totalBytes = archiveSize,
                speedMbPerSec = 0f,
                statusLabel = "Extrayendo modelo de voz...",
                isQueued = false,
                isExtracting = true
            )
        )

        val job = scope.launch(Dispatchers.IO) {
            try {
                extractionSemaphore.withPermit {
                    if (!currentCoroutineContext().isActive) {
                        throw CancellationException("Extraction cancelled")
                    }
                    if (!alreadyExtracted) {
                        if (extractDir.exists()) extractDir.deleteRecursively()
                        extractDir.mkdirs()

                        val preferInt8Only = model.runtimeEngine == "sherpa-onnx" &&
                            model.quantization.contains("INT8", ignoreCase = true)

                        extractTarBz2(
                            archiveFile = targetFile,
                            destDir = extractDir,
                            skipFp32WhisperWeights = preferInt8Only,
                            onProgress = { readBytes, totalBytes, mbPerSec ->
                                val pct = if (totalBytes > 0L) {
                                    ((readBytes.toFloat() / totalBytes.toFloat()) * 100f).toInt().coerceIn(0, 100)
                                } else 0
                                updateProgress(
                                    model.id,
                                    DownloadProgressState(
                                        modelId = model.id,
                                        modelName = model.name,
                                        bytesDownloaded = readBytes,
                                        totalBytes = totalBytes,
                                        speedMbPerSec = mbPerSec,
                                        statusLabel = "Extrayendo ($pct% • ${formatMb(readBytes)} / ${formatMb(totalBytes)})",
                                        isQueued = false,
                                        isExtracting = true
                                    )
                                )
                            }
                        )

                        // Safety fallback: if a custom tar.bz2 lacked .int8.onnx weights, re-extract including FP32
                        if (preferInt8Only) {
                            val extracted = extractDir.walkTopDown().filter { it.isFile }.toList()
                            val hasInt8Encoder = extracted.any {
                                "encoder" in it.name.lowercase() && it.name.endsWith(".int8.onnx", ignoreCase = true)
                            }
                            val hasInt8Decoder = extracted.any {
                                "decoder" in it.name.lowercase() && it.name.endsWith(".int8.onnx", ignoreCase = true)
                            }
                            if (!hasInt8Encoder || !hasInt8Decoder) {
                                extractDir.deleteRecursively()
                                extractDir.mkdirs()
                                extractTarBz2(
                                    archiveFile = targetFile,
                                    destDir = extractDir,
                                    skipFp32WhisperWeights = false
                                )
                            }
                        }

                        if (model.runtimeEngine == "sherpa-onnx") {
                            pruneDuplicateFp32Weights(extractDir)
                        }
                        targetFile.delete()
                        targetDoneMarker.writeText("ok")
                    }

                    val finalSize = extractDir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
                    targetDoneMarker.delete()
                    modelDao.upsertModel(
                        model.copy(
                            filePath = extractDir.absolutePath,
                            mmprojPath = "",
                            sizeBytes = finalSize,
                            isDownloaded = true
                        )
                    )
                    removeProgress(model.id)
                }
            } catch (ce: CancellationException) {
                removeProgress(model.id)
                if (!targetDoneMarker.exists()) {
                    runCatching { extractDir.deleteRecursively() }
                }
                throw ce
            } catch (e: Exception) {
                if (!targetDoneMarker.exists()) {
                    runCatching { extractDir.deleteRecursively() }
                }
                val msg = e.message.orEmpty()
                val looksCorruptArchive = e is IOException &&
                    !msg.contains("space", ignoreCase = true) &&
                    !msg.contains("ENOSPC", ignoreCase = true)
                if (looksCorruptArchive) {
                    runCatching { targetFile.delete() }
                }
                updateProgress(
                    model.id,
                    DownloadProgressState(
                        modelId = model.id,
                        modelName = model.name,
                        bytesDownloaded = 0L,
                        totalBytes = model.sizeBytes,
                        speedMbPerSec = 0f,
                        statusLabel = "Error: ${e.message ?: "Error al extraer modelo"}",
                        isQueued = false,
                        isExtracting = false
                    )
                )
            } finally {
                synchronized(queueLock) {
                    extractionJobs.remove(model.id)
                }
                stopServiceIfIdle()
            }
        }
        synchronized(queueLock) {
            extractionJobs[model.id] = job
        }
    }

    private fun stopServiceIfIdle() {
        val hasActiveWork = synchronized(queueLock) {
            downloadQueue.isNotEmpty() ||
                currentDownloadingId != null ||
                extractionJobs.values.any { it.isActive }
        }
        if (!hasActiveWork) {
            ModelDownloadService.stop(context)
        }
    }

    fun cancelDownload(modelId: String) {
        var cancelCurrentJob: Job? = null
        var cancelExtractJob: Job? = null
        synchronized(queueLock) {
            downloadQueue.removeAll { it.id == modelId }
            if (currentDownloadingId == modelId) {
                cancelCurrentJob = currentModelJob
            }
            cancelExtractJob = extractionJobs.remove(modelId)
        }
        cancelCurrentJob?.cancel()
        cancelExtractJob?.cancel()
        removeProgress(modelId)
        scope.launch(Dispatchers.IO) {
            cleanupPartialFilesForModel(modelId)
            val incompleteDir = File(modelsDir, modelId)
            if (cancelExtractJob != null && incompleteDir.exists()) {
                runCatching { incompleteDir.deleteRecursively() }
            }
        }
        stopServiceIfIdle()
    }

    fun cancelAllDownloads() {
        val jobToCancel: Job?
        val extractJobsToCancel: List<Job>
        val idsToCleanup: List<String>
        synchronized(queueLock) {
            idsToCleanup = downloadQueue.map { it.id } +
                listOfNotNull(currentDownloadingId) +
                extractionJobs.keys
            downloadQueue.clear()
            jobToCancel = currentModelJob
            currentDownloadingId = null
            extractJobsToCancel = extractionJobs.values.toList()
            extractionJobs.clear()
        }
        jobToCancel?.cancel()
        extractJobsToCancel.forEach { it.cancel() }
        _downloads.value = emptyMap()
        scope.launch(Dispatchers.IO) {
            idsToCleanup.distinct().forEach { cleanupPartialFilesForModel(it) }
        }
        ModelDownloadService.stop(context)
    }

    private fun cleanupPartialFilesForModel(modelId: String) {
        modelsDir.listFiles()?.forEach { file ->
            if (file.name.startsWith("${modelId}_") &&
                (file.name.endsWith(".part") || file.name.endsWith(".done"))
            ) {
                runCatching { file.delete() }
            }
        }
    }

    suspend fun exportModelToUri(model: LocalModelEntity, destUri: Uri): Result<String> =
        withContext(Dispatchers.IO) {
            _exportingModelId.value = model.id
            try {
                runCatching {
                    val isBundle = model.runtimeEngine == "sherpa-onnx" || model.mmprojPath.isNotBlank()
                    val outStream = context.contentResolver.openOutputStream(destUri)
                        ?: error("No se pudo abrir el destino para guardar el modelo.")
                    outStream.use { rawOut ->
                        if (isBundle) {
                            ZipOutputStream(BufferedOutputStream(rawOut, 64 * 1024)).use { zipOut ->
                                zipOut.setLevel(Deflater.NO_COMPRESSION)
                                val manifest: ExportedModelManifest
                                if (model.runtimeEngine == "sherpa-onnx") {
                                    val srcDir = File(model.filePath)
                                    if (!srcDir.exists() || !srcDir.isDirectory) {
                                        error("Archivos de voz no encontrados.")
                                    }
                                    srcDir.walkTopDown().filter { it.isFile }.forEach { f ->
                                        val rel = f.relativeTo(srcDir).path.replace('\\', '/')
                                        writeZipFileEntry(zipOut, rel, f)
                                    }
                                    val localHasVad = srcDir.walkTopDown().any {
                                        it.isFile && it.name.equals("silero_vad.onnx", ignoreCase = true) && it.length() > 100_000L
                                    }
                                    if (!localHasVad) {
                                        val vadFile = File(modelsDir, "silero_vad.onnx")
                                            .takeIf { it.exists() && it.length() > 100_000L }
                                            ?: modelsDir.walkTopDown().firstOrNull {
                                                it.isFile && it.name.equals("silero_vad.onnx", ignoreCase = true) && it.length() > 100_000L
                                            }
                                        if (vadFile != null) {
                                            writeZipFileEntry(zipOut, "silero_vad.onnx", vadFile)
                                        }
                                    }
                                    manifest = ExportedModelManifest(
                                        id = model.id,
                                        name = model.name,
                                        family = model.family,
                                        capability = model.capability,
                                        runtimeEngine = model.runtimeEngine,
                                        quantization = model.quantization,
                                        parameterBillions = model.parameterBillions,
                                        contextLimit = model.contextLimit,
                                        description = model.description,
                                        recommendedMinRamGb = model.recommendedMinRamGb
                                    )
                                } else {
                                    val mainFile = File(model.filePath)
                                    if (!mainFile.exists()) error("Archivo principal del modelo no encontrado.")
                                    writeZipFileEntry(zipOut, mainFile.name, mainFile)
                                    var mmprojName = ""
                                    if (model.mmprojPath.isNotBlank()) {
                                        val mmFile = File(model.mmprojPath)
                                        if (mmFile.exists()) {
                                            mmprojName = mmFile.name
                                            writeZipFileEntry(zipOut, mmFile.name, mmFile)
                                        }
                                    }
                                    manifest = ExportedModelManifest(
                                        id = model.id,
                                        name = model.name,
                                        family = model.family,
                                        capability = model.capability,
                                        runtimeEngine = model.runtimeEngine,
                                        quantization = model.quantization,
                                        parameterBillions = model.parameterBillions,
                                        contextLimit = model.contextLimit,
                                        description = model.description,
                                        recommendedMinRamGb = model.recommendedMinRamGb,
                                        mainFileName = mainFile.name,
                                        mmprojFileName = mmprojName
                                    )
                                }
                                val manifestBytes = json.encodeToString(manifest).toByteArray(Charsets.UTF_8)
                                zipOut.putNextEntry(ZipEntry(MANIFEST_ENTRY))
                                zipOut.write(manifestBytes)
                                zipOut.closeEntry()
                            }
                        } else {
                            val srcFile = File(model.filePath)
                            if (!srcFile.exists() || !srcFile.isFile) {
                                error("Archivo del modelo no encontrado.")
                            }
                            BufferedInputStream(FileInputStream(srcFile), 64 * 1024).use { input ->
                                val buffer = ByteArray(64 * 1024)
                                while (true) {
                                    val read = input.read(buffer)
                                    if (read == -1) break
                                    rawOut.write(buffer, 0, read)
                                }
                            }
                        }
                    }
                    model.name
                }
            } finally {
                _exportingModelId.value = null
            }
        }

    private fun writeZipFileEntry(zipOut: ZipOutputStream, entryName: String, file: File) {
        zipOut.putNextEntry(ZipEntry(entryName))
        BufferedInputStream(FileInputStream(file), 64 * 1024).use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read == -1) break
                zipOut.write(buffer, 0, read)
            }
        }
        zipOut.closeEntry()
    }

    fun recommendedExportFileName(model: LocalModelEntity): Pair<String, String> {
        val safeBase = model.name
            .trim()
            .replace(Regex("[^a-zA-Z0-9._-]+"), "_")
            .trim('_')
            .ifBlank { model.id }
        val isBundle = model.runtimeEngine == "sherpa-onnx" || model.mmprojPath.isNotBlank()
        return if (isBundle) {
            "$safeBase.zip" to "application/zip"
        } else {
            val ext = File(model.filePath).extension.takeIf { it.isNotBlank() } ?: "gguf"
            "$safeBase.$ext" to "application/octet-stream"
        }
    }

    fun isArchiveImportCandidate(uri: Uri): Boolean {
        val name = resolveFileName(uri).lowercase()
        return name.endsWith(".zip") || name.endsWith(".tar.bz2") || name.endsWith(".tbz2")
    }

    suspend fun importLocalModel(uri: Uri, capability: ModelCapability?): Result<LocalModelEntity> =
        withContext(Dispatchers.IO) {
            runCatching {
                val originalName = resolveFileName(uri)
                val lowerName = originalName.lowercase()
                val isZip = lowerName.endsWith(".zip")
                val isTarBz2 = lowerName.endsWith(".tar.bz2") || lowerName.endsWith(".tbz2")

                if (isZip || isTarBz2) {
                    val tempId = "import_${UUID.randomUUID().toString().take(8)}"
                    val tempDir = File(modelsDir, tempId).apply { mkdirs() }
                    if (isZip) {
                        extractZipFromUri(uri, tempDir)
                    } else {
                        val tempArchive = File(modelsDir, "${tempId}_archive.tar.bz2")
                        context.contentResolver.openInputStream(uri)?.use { input ->
                            FileOutputStream(tempArchive).use { out -> input.copyTo(out, bufferSize = 64 * 1024) }
                        } ?: error("No se pudo leer el archivo seleccionado.")
                        extractTarBz2(tempArchive, tempDir)
                        tempArchive.delete()
                    }

                    val manifestFile = tempDir.walkTopDown()
                        .firstOrNull { it.isFile && it.name.equals(MANIFEST_ENTRY, ignoreCase = true) }
                    val manifest = manifestFile?.let {
                        runCatching { json.decodeFromString<ExportedModelManifest>(it.readText()) }.getOrNull()
                    }
                    manifestFile?.delete()

                    val targetId = manifest?.id?.takeIf { it.isNotBlank() } ?: "custom_${UUID.randomUUID().toString().take(8)}"
                    val finalDir = File(modelsDir, targetId)
                    if (finalDir.absolutePath != tempDir.absolutePath) {
                        if (finalDir.exists()) finalDir.deleteRecursively()
                        if (!tempDir.renameTo(finalDir)) {
                            tempDir.copyRecursively(finalDir, overwrite = true)
                            tempDir.deleteRecursively()
                        }
                    }

                    val extractedFiles = finalDir.walkTopDown().filter { it.isFile }.toList()
                    val hasSherpaOnnx = manifest?.runtimeEngine == "sherpa-onnx" ||
                        (extractedFiles.any { "encoder" in it.name.lowercase() && it.name.endsWith(".onnx", true) } &&
                            extractedFiles.any { "decoder" in it.name.lowercase() && it.name.endsWith(".onnx", true) } &&
                            extractedFiles.any { it.name.endsWith("tokens.txt", true) })

                    if (hasSherpaOnnx) {
                        pruneDuplicateFp32Weights(finalDir)
                        val vadInDir = extractedFiles.firstOrNull {
                            it.name.equals("silero_vad.onnx", ignoreCase = true) && it.length() > 100_000L
                        }
                        val sharedVad = File(modelsDir, "silero_vad.onnx")
                        if (vadInDir != null && !sharedVad.exists()) {
                            vadInDir.copyTo(sharedVad, overwrite = true)
                        }
                        val totalSize = finalDir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
                        val existingCatalog = modelDao.getModelById(targetId)
                        val entity = LocalModelEntity(
                            id = targetId,
                            name = manifest?.name ?: existingCatalog?.name ?: originalName.substringBeforeLast('.'),
                            family = manifest?.family ?: "Sherpa-ONNX",
                            capability = manifest?.capability ?: ModelCapability.VOICE.name,
                            runtimeEngine = "sherpa-onnx",
                            filePath = finalDir.absolutePath,
                            sizeBytes = totalSize,
                            quantization = manifest?.quantization ?: "INT8 + VAD",
                            parameterBillions = manifest?.parameterBillions ?: existingCatalog?.parameterBillions ?: 0.1f,
                            contextLimit = manifest?.contextLimit ?: 1024,
                            downloadUrl = existingCatalog?.downloadUrl.orEmpty(),
                            isDownloaded = true,
                            isCustomImport = existingCatalog == null,
                            isRecommended = existingCatalog?.isRecommended ?: false,
                            recommendedMinRamGb = manifest?.recommendedMinRamGb ?: existingCatalog?.recommendedMinRamGb ?: 2,
                            description = manifest?.description?.takeIf { it.isNotBlank() }
                                ?: existingCatalog?.description
                                ?: "Modelo de voz offline importado ($originalName)"
                        )
                        modelDao.upsertModel(entity)
                        return@runCatching entity
                    }

                    val mmprojFile = manifest?.mmprojFileName?.takeIf { it.isNotBlank() }?.let { File(finalDir, it) }
                        ?.takeIf { it.exists() }
                        ?: extractedFiles.firstOrNull { "mmproj" in it.name.lowercase() && it.name.endsWith(".gguf", true) }
                    val mainFile = manifest?.mainFileName?.takeIf { it.isNotBlank() }?.let { File(finalDir, it) }
                        ?.takeIf { it.exists() }
                        ?: extractedFiles.firstOrNull { it != mmprojFile && it.name.endsWith(".gguf", true) }
                        ?: extractedFiles.maxByOrNull { it.length() }
                        ?: error("El archivo comprimido no contiene un modelo válido.")

                    val rawCap = manifest?.capability
                        ?: (capability ?: detectCapability(originalName) ?: detectCapability(mainFile.name) ?: ModelCapability.CHAT).name
                    val resolvedCap = if (rawCap == ModelCapability.IMAGE.name || rawCap == ModelCapability.VISION.name) {
                        ModelCapability.CHAT.name
                    } else {
                        rawCap
                    }
                    val resolvedEngine = manifest?.runtimeEngine?.takeUnless {
                        it.contains("stable-diffusion", ignoreCase = true) || it.contains("VLM", ignoreCase = true)
                    } ?: when (ModelCapability.valueOf(resolvedCap)) {
                        ModelCapability.AUDIO, ModelCapability.VOICE -> "sherpa-onnx"
                        else -> "llama.cpp"
                    }
                    val existingCatalog = modelDao.getModelById(targetId)
                    val entity = LocalModelEntity(
                        id = targetId,
                        name = manifest?.name ?: existingCatalog?.name ?: originalName.substringBeforeLast('.'),
                        family = manifest?.family ?: detectFamily(originalName),
                        capability = resolvedCap,
                        runtimeEngine = resolvedEngine,
                        filePath = mainFile.absolutePath,
                        mmprojPath = mmprojFile?.absolutePath.orEmpty(),
                        sizeBytes = finalDir.walkTopDown().filter { it.isFile }.sumOf { it.length() },
                        quantization = manifest?.quantization ?: detectQuantization(mainFile.name),
                        parameterBillions = manifest?.parameterBillions ?: estimateParams(mainFile.length()),
                        contextLimit = manifest?.contextLimit ?: 4096,
                        downloadUrl = existingCatalog?.downloadUrl.orEmpty(),
                        mmprojUrl = existingCatalog?.mmprojUrl.orEmpty(),
                        isDownloaded = true,
                        isCustomImport = existingCatalog == null,
                        isRecommended = existingCatalog?.isRecommended ?: false,
                        recommendedMinRamGb = manifest?.recommendedMinRamGb ?: existingCatalog?.recommendedMinRamGb ?: 4,
                        description = manifest?.description?.takeIf { it.isNotBlank() }
                            ?: existingCatalog?.description
                            ?: "Imported local model ($originalName)"
                    )
                    modelDao.upsertModel(entity)
                    return@runCatching entity
                }

                val safeName = originalName.replace(Regex("[^a-zA-Z0-9._-]"), "_")
                val id = "custom_${UUID.randomUUID().toString().take(8)}"
                val destFile = File(modelsDir, "${id}_$safeName")

                context.contentResolver.openInputStream(uri)?.use { input ->
                    FileOutputStream(destFile).use { output ->
                        input.copyTo(output, bufferSize = 64 * 1024)
                    }
                } ?: error("Could not read selected model file.")

                val rawResolvedCap = capability ?: detectCapability(originalName) ?: ModelCapability.CHAT
                val resolvedCap = if (rawResolvedCap == ModelCapability.IMAGE || rawResolvedCap == ModelCapability.VISION) {
                    ModelCapability.CHAT
                } else {
                    rawResolvedCap
                }
                val family = detectFamily(originalName)
                val quant = detectQuantization(originalName)
                val engine = when (resolvedCap) {
                    ModelCapability.AUDIO, ModelCapability.VOICE -> "sherpa-onnx"
                    else -> "llama.cpp"
                }

                val entity = LocalModelEntity(
                    id = id,
                    name = originalName.substringBeforeLast('.'),
                    family = family,
                    capability = resolvedCap.name,
                    runtimeEngine = engine,
                    filePath = destFile.absolutePath,
                    sizeBytes = destFile.length(),
                    quantization = quant,
                    parameterBillions = estimateParams(destFile.length()),
                    contextLimit = 4096,
                    isDownloaded = true,
                    isCustomImport = true,
                    description = "Imported local model ($originalName)"
                )
                modelDao.upsertModel(entity)
                entity
            }
        }

    suspend fun deleteDownloadedFiles(model: LocalModelEntity) = withContext(Dispatchers.IO) {
        if (model.filePath.isNotBlank()) {
            val f = File(model.filePath)
            if (f.isDirectory) f.deleteRecursively() else f.delete()
        }
        if (model.mmprojPath.isNotBlank()) {
            File(model.mmprojPath).delete()
        }
        cleanupPartialFilesForModel(model.id)
        if (model.isCustomImport) {
            modelDao.deleteModel(model.id)
        } else {
            modelDao.upsertModel(
                model.copy(
                    filePath = "",
                    mmprojPath = "",
                    isDownloaded = false
                )
            )
        }
    }

    private suspend fun ensureSharedSileroVad(modelId: String, modelName: String) {
        val sharedVad = File(modelsDir, "silero_vad.onnx")
        if (sharedVad.exists() && sharedVad.length() > 100_000L) {
            return
        }
        val existingVad = modelsDir.walkTopDown()
            .firstOrNull { it.isFile && it.name.equals("silero_vad.onnx", ignoreCase = true) && it.length() > 100_000L }
        if (existingVad != null) {
            existingVad.copyTo(sharedVad, overwrite = true)
            return
        }
        downloadSingleFileResumable(
            modelId = modelId,
            modelName = modelName,
            url = SILERO_VAD_URL,
            destFile = sharedVad,
            fallbackTotal = 2_300_000L,
            labelPrefix = "Descargando Silero VAD"
        )
    }

    private fun pruneDuplicateFp32Weights(extractDir: File) {
        val files = extractDir.walkTopDown().filter { it.isFile }.toList()
        val hasInt8Encoder = files.any {
            "encoder" in it.name.lowercase() && it.name.endsWith(".int8.onnx", ignoreCase = true) && it.length() > 1_000_000L
        }
        val hasInt8Decoder = files.any {
            "decoder" in it.name.lowercase() && it.name.endsWith(".int8.onnx", ignoreCase = true) && it.length() > 1_000_000L
        }
        if (hasInt8Encoder && hasInt8Decoder) {
            files.forEach { f ->
                val lower = f.name.lowercase()
                val isFp32WhisperWeight = (lower.endsWith(".onnx") && !lower.endsWith(".int8.onnx")) &&
                    ("encoder" in lower || "decoder" in lower)
                if (isFp32WhisperWeight) {
                    runCatching { f.delete() }
                }
            }
        }
    }

    private fun extractZipFromUri(uri: Uri, destDir: File) {
        val canonicalDest = destDir.canonicalPath
        val inputStream = context.contentResolver.openInputStream(uri)
            ?: error("No se pudo abrir el archivo ZIP seleccionado.")
        ZipInputStream(BufferedInputStream(inputStream, 64 * 1024)).use { zipIn ->
            var entry = zipIn.nextEntry
            while (entry != null) {
                val outFile = File(destDir, entry.name)
                if (!outFile.canonicalPath.startsWith(canonicalDest + File.separator) &&
                    outFile.canonicalPath != canonicalDest
                ) {
                    error("Unsafe zip entry: ${entry.name}")
                }
                if (entry.isDirectory) {
                    outFile.mkdirs()
                } else {
                    outFile.parentFile?.mkdirs()
                    FileOutputStream(outFile).use { out ->
                        zipIn.copyTo(out, bufferSize = 64 * 1024)
                    }
                }
                zipIn.closeEntry()
                entry = zipIn.nextEntry
            }
        }
    }

    private suspend fun extractTarBz2(
        archiveFile: File,
        destDir: File,
        skipFp32WhisperWeights: Boolean = false,
        onProgress: ((Long, Long, Float) -> Unit)? = null
    ) {
        val canonicalDest = destDir.canonicalPath
        val archiveSize = archiveFile.length().coerceAtLeast(1L)
        var lastReportTime = System.currentTimeMillis()
        var lastReportBytes = 0L

        val countingIn = CountingInputStream(FileInputStream(archiveFile)) { totalRead ->
            if (onProgress != null) {
                val now = System.currentTimeMillis()
                val elapsedMs = now - lastReportTime
                if (elapsedMs >= 250L) {
                    val deltaBytes = totalRead - lastReportBytes
                    val mbPerSec = (deltaBytes / (1024f * 1024f)) / (elapsedMs / 1000f)
                    onProgress(totalRead.coerceAtMost(archiveSize), archiveSize, mbPerSec)
                    lastReportTime = now
                    lastReportBytes = totalRead
                }
            }
        }

        BufferedInputStream(countingIn, 256 * 1024).use { rawIn ->
            BZip2CompressorInputStream(rawIn, true).use { bzIn ->
                TarArchiveInputStream(bzIn).use { tarIn ->
                    val copyBuffer = ByteArray(256 * 1024)
                    var entry = tarIn.nextEntry
                    while (entry != null) {
                        if (!currentCoroutineContext().isActive) {
                            throw CancellationException("Extraction cancelled")
                        }
                        val outFile = File(destDir, entry.name)
                        if (!outFile.canonicalPath.startsWith(canonicalDest + File.separator) &&
                            outFile.canonicalPath != canonicalDest
                        ) {
                            error("Unsafe tar entry: ${entry.name}")
                        }
                        if (entry.isDirectory) {
                            outFile.mkdirs()
                        } else if (entry.isFile && tarIn.canReadEntryData(entry)) {
                            val lowerName = outFile.name.lowercase()
                            val isDuplicateFp32Weight = skipFp32WhisperWeights &&
                                lowerName.endsWith(".onnx") &&
                                !lowerName.endsWith(".int8.onnx") &&
                                lowerName != "silero_vad.onnx" &&
                                ("encoder" in lowerName || "decoder" in lowerName || "joiner" in lowerName)
                            if (isDuplicateFp32Weight) {
                                while (true) {
                                    if (!currentCoroutineContext().isActive) {
                                        throw CancellationException("Extraction cancelled")
                                    }
                                    if (tarIn.read(copyBuffer) == -1) break
                                }
                            } else {
                                outFile.parentFile?.mkdirs()
                                BufferedOutputStream(FileOutputStream(outFile), 256 * 1024).use { out ->
                                    while (true) {
                                        if (!currentCoroutineContext().isActive) {
                                            throw CancellationException("Extraction cancelled")
                                        }
                                        val read = tarIn.read(copyBuffer)
                                        if (read == -1) break
                                        out.write(copyBuffer, 0, read)
                                    }
                                }
                            }
                        }
                        entry = tarIn.nextEntry
                    }
                    onProgress?.invoke(archiveSize, archiveSize, 0f)
                }
            }
        }
    }

    private class CountingInputStream(
        private val delegate: InputStream,
        private val onBytesRead: (Long) -> Unit
    ) : InputStream() {
        private var totalRead = 0L

        override fun read(): Int {
            val b = delegate.read()
            if (b != -1) {
                totalRead++
                onBytesRead(totalRead)
            }
            return b
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            val n = delegate.read(b, off, len)
            if (n > 0) {
                totalRead += n
                onBytesRead(totalRead)
            }
            return n
        }

        override fun close() = delegate.close()
    }

    private suspend fun downloadSingleFileResumable(
        modelId: String,
        modelName: String,
        url: String,
        destFile: File,
        fallbackTotal: Long,
        labelPrefix: String
    ) {
        val tempFile = File(destFile.parentFile, "${destFile.name}.part")
        var attempt = 0
        var lastKnownTotal = fallbackTotal

        while (currentCoroutineContext().isActive) {
            val existingBytes = if (tempFile.exists()) tempFile.length() else 0L
            try {
                val requestBuilder = Request.Builder().url(url)
                if (existingBytes > 0L) {
                    requestBuilder.header("Range", "bytes=$existingBytes-")
                }

                var completed = false
                val call = okHttpClient.newCall(requestBuilder.build())
                val cancelHandle = currentCoroutineContext()[Job]?.invokeOnCompletion { cause ->
                    if (cause != null) {
                        call.cancel()
                    }
                }
                try {
                    call.execute().use { response ->
                        if (response.code == 416) {
                            val totalFromRange = parseTotalFromContentRange(response.header("Content-Range"))
                            if (totalFromRange != null && totalFromRange > 0L && existingBytes >= totalFromRange) {
                                completed = true
                                return@use
                            } else {
                                tempFile.delete()
                                throw IOException("Range mismatch, restarting download")
                            }
                        }

                        if (response.code in listOf(429, 500, 502, 503, 504)) {
                            throw IOException("HTTP ${response.code}: ${response.message}")
                        }
                        if (!response.isSuccessful) {
                            error("HTTP ${response.code}: ${response.message}")
                        }

                        val isPartial = response.code == 206
                        val body = response.body ?: throw IOException("Empty response body")
                        val contentLength = body.contentLength()
                        val totalFromRange = parseTotalFromContentRange(response.header("Content-Range"))
                        val totalBytes = when {
                            totalFromRange != null && totalFromRange > 0L -> totalFromRange
                            isPartial && contentLength > 0L -> existingBytes + contentLength
                            contentLength > 0L -> contentLength
                            else -> lastKnownTotal
                        }
                        lastKnownTotal = totalBytes

                        val startOffset = if (isPartial) existingBytes else 0L
                        var totalRead = startOffset

                        body.byteStream().use { input ->
                            FileOutputStream(tempFile, isPartial).use { output ->
                                val buffer = ByteArray(64 * 1024)
                                var lastReportTime = System.currentTimeMillis()
                                var lastReportBytes = totalRead

                                while (currentCoroutineContext().isActive) {
                                    val read = input.read(buffer)
                                    if (read == -1) break
                                    output.write(buffer, 0, read)
                                    totalRead += read

                                    val now = System.currentTimeMillis()
                                    val elapsedMs = now - lastReportTime
                                    if (elapsedMs >= 250L) {
                                        val bytesDelta = totalRead - lastReportBytes
                                        val mbPerSec = (bytesDelta / (1024f * 1024f)) / (elapsedMs / 1000f)
                                        updateProgress(
                                            modelId,
                                            DownloadProgressState(
                                                modelId = modelId,
                                                modelName = modelName,
                                                bytesDownloaded = totalRead,
                                                totalBytes = totalBytes,
                                                speedMbPerSec = mbPerSec,
                                                statusLabel = "$labelPrefix (${formatMb(totalRead)} / ${formatMb(totalBytes)})",
                                                isQueued = false
                                            )
                                        )
                                        lastReportTime = now
                                        lastReportBytes = totalRead
                                    }
                                }
                                output.flush()
                            }
                        }

                        if (!currentCoroutineContext().isActive) {
                            throw CancellationException("Download cancelled")
                        }

                        // Verify full payload received when Content-Length was provided
                        val expectedEnd = if (contentLength > 0L) startOffset + contentLength else -1L
                        if (expectedEnd > 0L && totalRead < expectedEnd) {
                            throw IOException("Conexión interrumpida (${formatMb(totalRead)} / ${formatMb(totalBytes)})")
                        }
                        completed = true
                    }
                } finally {
                    cancelHandle?.dispose()
                }

                if (completed) {
                    if (destFile.exists()) destFile.delete()
                    if (!tempFile.renameTo(destFile)) {
                        tempFile.copyTo(destFile, overwrite = true)
                        tempFile.delete()
                    }
                    return
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (ioe: IOException) {
                attempt++
                val partialNow = if (tempFile.exists()) tempFile.length() else existingBytes
                val pct = if (lastKnownTotal > 0L) ((partialNow.toFloat() / lastKnownTotal.toFloat()) * 100f).toInt().coerceIn(0, 99) else 0
                val online = isNetworkAvailable()
                val label = if (!online) {
                    "Sin conexión • Esperando red ($pct%)"
                } else {
                    "Reintentando conexión ($pct%)..."
                }
                updateProgress(
                    modelId,
                    DownloadProgressState(
                        modelId = modelId,
                        modelName = modelName,
                        bytesDownloaded = partialNow,
                        totalBytes = lastKnownTotal,
                        speedMbPerSec = 0f,
                        statusLabel = label,
                        isQueued = false
                    )
                )

                if (!online) {
                    awaitNetworkAvailable()
                }
                val backoffMs = when {
                    attempt <= 1 -> 2_000L
                    attempt == 2 -> 4_000L
                    attempt == 3 -> 7_000L
                    attempt == 4 -> 10_000L
                    else -> 15_000L
                }
                delay(backoffMs)
            }
        }
    }

    private fun parseTotalFromContentRange(header: String?): Long? {
        if (header.isNullOrBlank()) return null
        val totalPart = header.substringAfterLast('/', "").trim()
        return totalPart.toLongOrNull()
    }

    private fun isNetworkAvailable(): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return true
        val active = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(active) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    private suspend fun awaitNetworkAvailable() {
        if (isNetworkAvailable()) return
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        if (cm == null) {
            delay(4_000L)
            return
        }
        val connected = CompletableDeferred<Unit>()
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                connected.complete(Unit)
            }

            override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
                if (networkCapabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) {
                    connected.complete(Unit)
                }
            }
        }
        val registered = runCatching { cm.registerDefaultNetworkCallback(callback) }.isSuccess
        try {
            if (!isNetworkAvailable()) {
                if (registered) {
                    withTimeoutOrNull(45_000L) { connected.await() }
                } else {
                    delay(4_000L)
                }
            }
        } finally {
            if (registered) {
                runCatching { cm.unregisterNetworkCallback(callback) }
            }
        }
    }

    private fun updateProgress(modelId: String, state: DownloadProgressState) {
        _downloads.update { it + (modelId to state) }
    }

    private fun removeProgress(modelId: String) {
        _downloads.update { it - modelId }
    }

    fun peekFileName(uri: Uri): String = resolveFileName(uri)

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
        return result ?: uri.lastPathSegment?.substringAfterLast('/') ?: "model.gguf"
    }

    private fun detectFamily(name: String): String {
        val lower = name.lowercase()
        return when {
            detectCapability(name) == ModelCapability.IMAGE -> "Image"
            "llama" in lower -> "Llama"
            "qwen" in lower -> "Qwen"
            "gemma" in lower -> "Gemma"
            "phi" in lower -> "Phi"
            "smol" in lower -> "SmolLM"
            "lfm" in lower -> "LFM"
            "kimi" in lower || "moonlight" in lower -> "Kimi"
            "deepseek" in lower -> "DeepSeek"
            "whisper" in lower || "sherpa" in lower || "reconocimiento" in lower -> "Sherpa-ONNX"
            else -> "Llama"
        }
    }

    private fun detectQuantization(name: String): String {
        val upper = name.uppercase()
        val known = listOf("Q4_K_M", "Q4_K_S", "Q5_K_M", "Q8_0", "Q4_0", "Q3_K_M", "Q3_K_S", "IQ2_M", "Q2_K", "F16")
        return known.firstOrNull { upper.contains(it) } ?: "GGUF"
    }

    private fun estimateParams(bytes: Long): Float {
        val gb = bytes / (1024f * 1024f * 1024f)
        return (gb * 1.4f).coerceAtLeast(0.25f)
    }

    private fun formatMb(bytes: Long): String {
        val mb = bytes / (1024f * 1024f)
        return String.format("%.1f MB", mb)
    }

    companion object {
        private const val MANIFEST_ENTRY = "privateai_manifest.json"
        private const val SILERO_VAD_URL =
            "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/silero_vad.onnx"

        private val imageModelRegex = Regex(
            """(?i)(stable[\s._-]*diff?usion|sd[\s._-]*turbo|sdxl|sd[\s._-]*v?1[\s._-]*5|sd[\s._-]*v?2|sd[\s._-]*3|flux[\s._-]|dreamshaper|realistic[\s._-]*vision|juggernaut|pony[\s._-]*diffusion|txt2img|text2img|inpaint)"""
        )
        private val visionModelRegex = Regex(
            """(?i)(mmproj|llava|smolvlm|moondream|minicpm[\s._-]*v|qwen\d*(?:\.\d+)?[\s._-]*vl|pixtral|internvl)"""
        )
        private val voiceModelRegex = Regex(
            """(?i)(whisper|sherpa|zipformer|paraformer|silero[\s._-]*vad)"""
        )

        fun detectCapability(fileName: String): ModelCapability? {
            val clean = java.text.Normalizer.normalize(fileName, java.text.Normalizer.Form.NFD)
                .replace(Regex("\\p{InCombiningDiacriticalMarks}+"), "")
                .lowercase()
            return when {
                voiceModelRegex.containsMatchIn(clean) -> ModelCapability.VOICE
                else -> null
            }
        }
    }
}
