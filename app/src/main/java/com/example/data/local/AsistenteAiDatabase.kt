package com.example.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

@Database(
    entities = [
        ChatSessionEntity::class,
        ChatMessageEntity::class,
        LocalModelEntity::class,
        CloudProviderEntity::class,
        TaskWorkflowEntity::class,
        SupportedLanguageEntity::class
    ],
    version = 5,
    exportSchema = false
)
abstract class AsistenteAiDatabase : RoomDatabase() {
    abstract fun chatDao(): ChatDao
    abstract fun modelDao(): ModelDao
    abstract fun cloudProviderDao(): CloudProviderDao
    abstract fun workflowDao(): WorkflowDao
    abstract fun languageDao(): LanguageDao

    companion object {
        @Volatile
        private var INSTANCE: AsistenteAiDatabase? = null

        private val seedMutex = Mutex()

        @Volatile
        private var catalogSeededOnce = false

        private val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "ALTER TABLE chat_sessions ADD COLUMN topicSummary TEXT NOT NULL DEFAULT ''"
                )
            }
        }

        private val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "ALTER TABLE local_models ADD COLUMN secondaryCapabilities TEXT NOT NULL DEFAULT ''"
                )
            }
        }

        fun getInstance(context: Context): AsistenteAiDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: buildDatabase(context.applicationContext).also { INSTANCE = it }
            }
        }

        private fun buildDatabase(context: Context): AsistenteAiDatabase {
            lateinit var db: AsistenteAiDatabase
            db = Room.databaseBuilder(
                context,
                AsistenteAiDatabase::class.java,
                "asistenteai_local.db"
            )
                .addMigrations(MIGRATION_3_4, MIGRATION_4_5)
                .fallbackToDestructiveMigration(dropAllTables = true)
                .addCallback(object : Callback() {
                    override fun onCreate(sqliteDb: SupportSQLiteDatabase) {
                        super.onCreate(sqliteDb)
                        CoroutineScope(Dispatchers.IO).launch {
                            seedCatalogAndPresets(db)
                        }
                    }

                    override fun onOpen(sqliteDb: SupportSQLiteDatabase) {
                        super.onOpen(sqliteDb)
                        sqliteDb.execSQL(
                            "DELETE FROM local_models WHERE runtimeEngine = 'whisper.cpp' " +
                                "OR id IN ('sherpa_zipformer_es', 'whisper_tiny_en', 'whisper_tiny')"
                        )
                        sqliteDb.execSQL(
                            "UPDATE local_models SET capability = 'VOICE', name = 'Reconocimiento de voz Base Offline', " +
                                "quantization = 'INT8 + VAD' WHERE id = 'sherpa_whisper_base'"
                        )
                        sqliteDb.execSQL(
                            "UPDATE local_models SET capability = 'VOICE', name = 'Reconocimiento de Voz Small Offline', " +
                                "quantization = 'INT8 + VAD' WHERE id = 'sherpa_whisper_small'"
                        )
                        sqliteDb.execSQL(
                            "UPDATE local_models SET downloadUrl = 'https://huggingface.co/FraserB-dev/sdxl-turbo-gguf/resolve/main/sdxl_turbo-q4_0.gguf' " +
                                "WHERE id = 'sdxl_turbo_q4' AND downloadUrl LIKE '%sdxl_turbo-f16-q4_0.gguf%'"
                        )
                        sqliteDb.execSQL(
                            "UPDATE local_models SET downloadUrl = 'https://huggingface.co/samoudi/sd-turbo-gguf/resolve/main/sd_turbo_q4_0.gguf', " +
                                "sizeBytes = 1850000000 " +
                                "WHERE id = 'sd_turbo_q4' AND downloadUrl LIKE '%leejet/SD-Turbo-gguf%'"
                        )
                        sqliteDb.execSQL(
                            "UPDATE local_models SET capability = 'IMAGE', family = 'Image', " +
                                "runtimeEngine = 'stable-diffusion.cpp' " +
                                "WHERE isCustomImport = 1 AND capability != 'IMAGE' AND (" +
                                "LOWER(name) LIKE '%stable%diffusion%' OR LOWER(name) LIKE '%stable%difusion%' OR " +
                                "LOWER(filePath) LIKE '%stable%diffusion%' OR LOWER(filePath) LIKE '%stable%difusion%' OR " +
                                "LOWER(name) LIKE '%sd_turbo%' OR LOWER(name) LIKE '%sd-turbo%' OR " +
                                "LOWER(filePath) LIKE '%sd_turbo%' OR LOWER(filePath) LIKE '%sd-turbo%' OR " +
                                "LOWER(name) LIKE '%sdxl%' OR LOWER(filePath) LIKE '%sdxl%' OR " +
                                "LOWER(name) LIKE '%sd-v1%' OR LOWER(name) LIKE '%sd_v1%' OR " +
                                "LOWER(filePath) LIKE '%sd-v1%' OR LOWER(filePath) LIKE '%sd_v1%' OR " +
                                "LOWER(name) LIKE '%diffusion%' OR LOWER(filePath) LIKE '%diffusion%' OR " +
                                "LOWER(name) LIKE '%flux%' OR LOWER(filePath) LIKE '%flux%')"
                        )
                    }
                })
                .build()
            return db
        }

        suspend fun seedCatalogAndPresets(db: AsistenteAiDatabase) {
            if (catalogSeededOnce) return
            seedMutex.withLock {
                if (catalogSeededOnce) return
                val modelDao = db.modelDao()
                modelDao.deleteObsoleteSttModels(
                    listOf("sherpa_zipformer_es", "whisper_tiny_en", "whisper_tiny")
                )
                modelDao.insertAllIgnore(CatalogDefaults.localModels)
                CatalogDefaults.localModels.forEach { item ->
                    modelDao.refreshCatalogMetadata(
                        id = item.id,
                        name = item.name,
                        family = item.family,
                        capability = item.capability,
                        secondaryCapabilities = item.secondaryCapabilities,
                        quant = item.quantization,
                        desc = item.description,
                        sizeBytes = item.sizeBytes,
                        minRamGb = item.recommendedMinRamGb,
                        isRecommended = item.isRecommended
                    )
                }
                db.cloudProviderDao().insertAllIgnore(CatalogDefaults.cloudProviders)
                db.workflowDao().insertAllIgnore(CatalogDefaults.workflows)
                db.languageDao().insertAllIgnore(CatalogDefaults.languages)
                catalogSeededOnce = true
            }
        }
    }
}

object CatalogDefaults {
    val localModels = listOf(
        // CHAT
        LocalModelEntity(
            id = "smollm2_360m_q8",
            name = "SmolLM2 360M Instruct",
            family = "SmolLM",
            capability = ModelCapability.CHAT.name,
            runtimeEngine = "llama.cpp",
            sizeBytes = 386_000_000L,
            quantization = "Q8_0",
            parameterBillions = 0.36f,
            contextLimit = 4096,
            downloadUrl = "https://huggingface.co/bartowski/SmolLM2-360M-Instruct-GGUF/resolve/main/SmolLM2-360M-Instruct-Q8_0.gguf",
            description = "Ultra-fast lightweight assistant ideal for 2GB–4GB RAM devices and instant offline replies.",
            recommendedMinRamGb = 2,
            isRecommended = true
        ),
        LocalModelEntity(
            id = "qwen3_0_6b_q4km",
            name = "Qwen 3 0.6B",
            family = "Qwen",
            capability = ModelCapability.CHAT.name,
            runtimeEngine = "llama.cpp",
            sizeBytes = 484_000_000L,
            quantization = "Q4_K_M",
            parameterBillions = 0.6f,
            contextLimit = 8192,
            downloadUrl = "https://huggingface.co/unsloth/Qwen3-0.6B-GGUF/resolve/main/Qwen3-0.6B-Q4_K_M.gguf",
            description = "Next-gen Qwen 3 ultra-lightweight 0.6B model ideal for instant offline replies.",
            recommendedMinRamGb = 3,
            isRecommended = true
        ),
        LocalModelEntity(
            id = "lfm25_1_2b_q4_0",
            name = "LFM2.5 1.2B",
            family = "LFM",
            capability = ModelCapability.CHAT.name,
            runtimeEngine = "llama.cpp",
            sizeBytes = 697_000_000L,
            quantization = "Q4_0",
            parameterBillions = 1.2f,
            contextLimit = 32768,
            downloadUrl = "https://huggingface.co/LiquidAI/LFM2.5-1.2B-Instruct-GGUF/resolve/main/LFM2.5-1.2B-Instruct-Q4_0.gguf",
            description = "Liquid AI 1.2B hybrid architecture tuned for ultra-fast on-device chat and multilingual tasks.",
            recommendedMinRamGb = 3,
            isRecommended = true
        ),
        LocalModelEntity(
            id = "gemma3_1b_q4_0",
            name = "Gemma 3 1B",
            family = "Gemma",
            capability = ModelCapability.CHAT.name,
            runtimeEngine = "llama.cpp",
            sizeBytes = 720_000_000L,
            quantization = "Q4_0",
            parameterBillions = 1.0f,
            contextLimit = 8192,
            downloadUrl = "https://huggingface.co/bartowski/google_gemma-3-1b-it-GGUF/resolve/main/google_gemma-3-1b-it-Q4_0.gguf",
            description = "Google Gemma 3 1B compact instruction-tuned model for fast private conversations.",
            recommendedMinRamGb = 4,
            isRecommended = true
        ),
        LocalModelEntity(
            id = "llama32_1b_q4km",
            name = "Llama-3.2-1B",
            family = "Llama",
            capability = ModelCapability.CHAT.name,
            runtimeEngine = "llama.cpp",
            sizeBytes = 808_000_000L,
            quantization = "Q4_K_M",
            parameterBillions = 1.0f,
            contextLimit = 8192,
            downloadUrl = "https://huggingface.co/bartowski/Llama-3.2-1B-Instruct-GGUF/resolve/main/Llama-3.2-1B-Instruct-Q4_K_M.gguf",
            description = "Meta's compact 1B edge model optimized for summarization and general chat.",
            recommendedMinRamGb = 4,
            isRecommended = true
        ),
        LocalModelEntity(
            id = "qwen25_1_5b_q4km",
            name = "Qwen 2.5 1.5B",
            family = "Qwen",
            capability = ModelCapability.CHAT.name,
            runtimeEngine = "llama.cpp",
            sizeBytes = 1_120_000_000L,
            quantization = "Q4_K_M",
            parameterBillions = 1.5f,
            contextLimit = 8192,
            downloadUrl = "https://huggingface.co/Qwen/Qwen2.5-1.5B-Instruct-GGUF/resolve/main/qwen2.5-1.5b-instruct-q4_k_m.gguf",
            description = "Balanced reasoning, coding, and multilingual fluency tuned for mobile devices.",
            recommendedMinRamGb = 4,
            isRecommended = true
        ),
        LocalModelEntity(
            id = "qwen25_coder_1_5b_q4km",
            name = "Qwen 2.5 Coder 1.5B",
            family = "Qwen",
            capability = ModelCapability.CHAT.name,
            runtimeEngine = "llama.cpp",
            sizeBytes = 1_120_000_000L,
            quantization = "Q4_K_M",
            parameterBillions = 1.5f,
            contextLimit = 32768,
            downloadUrl = "https://huggingface.co/Qwen/Qwen2.5-Coder-1.5B-Instruct-GGUF/resolve/main/qwen2.5-coder-1.5b-instruct-q4_k_m.gguf",
            description = "Specialized lightweight coding, SQL, JSON, and debugging model for 4GB+ RAM devices.",
            recommendedMinRamGb = 4,
            isRecommended = true
        ),
        LocalModelEntity(
            id = "deepseek_r1_1_5b_q4km",
            name = "DeepSeek R1 Distill Qwen 1.5B",
            family = "DeepSeek",
            capability = ModelCapability.CHAT.name,
            runtimeEngine = "llama.cpp",
            sizeBytes = 1_120_000_000L,
            quantization = "Q4_K_M",
            parameterBillions = 1.5f,
            contextLimit = 8192,
            downloadUrl = "https://huggingface.co/bartowski/DeepSeek-R1-Distill-Qwen-1.5B-GGUF/resolve/main/DeepSeek-R1-Distill-Qwen-1.5B-Q4_K_M.gguf",
            description = "Compact step-by-step reasoning and math model distilled from DeepSeek R1.",
            recommendedMinRamGb = 4,
            isRecommended = true
        ),
        LocalModelEntity(
            id = "gemma2_2b_q4km",
            name = "Gemma 2 2B Instruct",
            family = "Gemma",
            capability = ModelCapability.CHAT.name,
            runtimeEngine = "llama.cpp",
            sizeBytes = 1_630_000_000L,
            quantization = "Q4_K_M",
            parameterBillions = 2.0f,
            contextLimit = 8192,
            downloadUrl = "https://huggingface.co/bartowski/gemma-2-2b-it-GGUF/resolve/main/gemma-2-2b-it-Q4_K_M.gguf",
            description = "Google Gemma 2 2B quantized for clean instruction following and writing.",
            recommendedMinRamGb = 6,
            isRecommended = false
        ),
        LocalModelEntity(
            id = "llama32_3b_q4km",
            name = "Llama 3.2 3B Instruct",
            family = "Llama",
            capability = ModelCapability.CHAT.name,
            runtimeEngine = "llama.cpp",
            sizeBytes = 2_020_000_000L,
            quantization = "Q4_K_M",
            parameterBillions = 3.0f,
            contextLimit = 8192,
            downloadUrl = "https://huggingface.co/bartowski/Llama-3.2-3B-Instruct-GGUF/resolve/main/Llama-3.2-3B-Instruct-Q4_K_M.gguf",
            description = "High-quality 3B flagship mobile model for 6GB+ RAM Android phones.",
            recommendedMinRamGb = 6,
            isRecommended = false
        ),
        LocalModelEntity(
            id = "qwen25_3b_q4km",
            name = "Qwen2.5-3B",
            family = "Qwen",
            capability = ModelCapability.CHAT.name,
            runtimeEngine = "llama.cpp",
            sizeBytes = 2_100_000_000L,
            quantization = "Q4_K_M",
            parameterBillions = 3.0f,
            contextLimit = 8192,
            downloadUrl = "https://huggingface.co/Qwen/Qwen2.5-3B-Instruct-GGUF/resolve/main/qwen2.5-3b-instruct-q4_k_m.gguf",
            description = "Strong math, code, and structured JSON output for 6GB–8GB RAM devices.",
            recommendedMinRamGb = 6,
            isRecommended = false
        ),
        LocalModelEntity(
            id = "qwen25_coder_3b_q4km",
            name = "Qwen 2.5 Coder 3B",
            family = "Qwen",
            capability = ModelCapability.CHAT.name,
            runtimeEngine = "llama.cpp",
            sizeBytes = 2_100_000_000L,
            quantization = "Q4_K_M",
            parameterBillions = 3.0f,
            contextLimit = 32768,
            downloadUrl = "https://huggingface.co/Qwen/Qwen2.5-Coder-3B-Instruct-GGUF/resolve/main/qwen2.5-coder-3b-instruct-q4_k_m.gguf",
            description = "High-accuracy 3B offline coding and reasoning specialist with 32K context.",
            recommendedMinRamGb = 6,
            isRecommended = false
        ),
        LocalModelEntity(
            id = "phi35_mini_q4km",
            name = "Phi-3.5 Mini",
            family = "Phi",
            capability = ModelCapability.CHAT.name,
            runtimeEngine = "llama.cpp",
            sizeBytes = 2_390_000_000L,
            quantization = "Q4_K_M",
            parameterBillions = 3.8f,
            contextLimit = 8192,
            downloadUrl = "https://huggingface.co/bartowski/Phi-3.5-mini-instruct-GGUF/resolve/main/Phi-3.5-mini-instruct-Q4_K_M.gguf",
            description = "Microsoft Phi-3.5 Mini Instruct with strong logic, coding, and multilingual reasoning.",
            recommendedMinRamGb = 6,
            isRecommended = false
        ),
        LocalModelEntity(
            id = "qwen25_7b_q4km",
            name = "Qwen 2.5 7B Instruct",
            family = "Qwen",
            capability = ModelCapability.CHAT.name,
            runtimeEngine = "llama.cpp",
            sizeBytes = 4_680_000_000L,
            quantization = "Q4_K_M",
            parameterBillions = 7.6f,
            contextLimit = 32768,
            downloadUrl = "https://huggingface.co/bartowski/Qwen2.5-7B-Instruct-GGUF/resolve/main/Qwen2.5-7B-Instruct-Q4_K_M.gguf",
            description = "High-capacity 7B multilingual reasoning & coding flagship for 8GB+ RAM phones.",
            recommendedMinRamGb = 8,
            isRecommended = false
        ),
        LocalModelEntity(
            id = "llama31_8b_q4km",
            name = "Llama 3.1 8B Instruct",
            family = "Llama",
            capability = ModelCapability.CHAT.name,
            runtimeEngine = "llama.cpp",
            sizeBytes = 4_920_000_000L,
            quantization = "Q4_K_M",
            parameterBillions = 8.0f,
            contextLimit = 16384,
            downloadUrl = "https://huggingface.co/bartowski/Meta-Llama-3.1-8B-Instruct-GGUF/resolve/main/Meta-Llama-3.1-8B-Instruct-Q4_K_M.gguf",
            description = "Meta Llama 3.1 8B flagship chat & analysis model for 8GB+ RAM devices.",
            recommendedMinRamGb = 8,
            isRecommended = false
        ),
        LocalModelEntity(
            id = "kimi_moonlight_16b_a3b_q3ks",
            name = "Kimi Moonlight 16B-A3B",
            family = "Kimi",
            capability = ModelCapability.CHAT.name,
            runtimeEngine = "llama.cpp",
            sizeBytes = 7_640_000_000L,
            quantization = "Q3_K_S",
            parameterBillions = 16.0f,
            contextLimit = 8192,
            downloadUrl = "https://huggingface.co/mradermacher/Moonlight-16B-A3B-Instruct-bruno-i1-GGUF/resolve/main/Moonlight-16B-A3B-Instruct-bruno.i1-Q3_K_S.gguf",
            description = "Moonshot AI 16B MoE (3B active per token) for 10GB+ RAM flagship phones.",
            recommendedMinRamGb = 10,
            isRecommended = false
        ),
        LocalModelEntity(
            id = "gemma4_26b_a4b_iq2m",
            name = "Gemma 4 26B-A4B",
            family = "Gemma",
            capability = ModelCapability.CHAT.name,
            runtimeEngine = "llama.cpp",
            sizeBytes = 10_700_000_000L,
            quantization = "IQ2_M",
            parameterBillions = 26.0f,
            contextLimit = 8192,
            downloadUrl = "https://huggingface.co/bartowski/google_gemma-4-26B-A4B-it-GGUF/resolve/main/google_gemma-4-26B-A4B-it-IQ2_M.gguf",
            description = "Google Gemma 4 26B MoE (4B active parameters) compressed for 12GB+ RAM devices.",
            recommendedMinRamGb = 12,
            isRecommended = false
        ),
        LocalModelEntity(
            id = "qwen25_14b_q4km",
            name = "Qwen 2.5 14B Instruct",
            family = "Qwen",
            capability = ModelCapability.CHAT.name,
            runtimeEngine = "llama.cpp",
            sizeBytes = 8_990_000_000L,
            quantization = "Q4_K_M",
            parameterBillions = 14.8f,
            contextLimit = 32768,
            downloadUrl = "https://huggingface.co/bartowski/Qwen2.5-14B-Instruct-GGUF/resolve/main/Qwen2.5-14B-Instruct-Q4_K_M.gguf",
            description = "Dense 14B desktop-grade model built exclusively for 16GB+ RAM super-flagship phones.",
            recommendedMinRamGb = 16,
            isRecommended = false
        ),

        // VISION (also supports text CHAT)
        LocalModelEntity(
            id = "smolvlm_256m_vision",
            name = "SmolVLM 256M Vision",
            family = "SmolLM",
            capability = ModelCapability.VISION.name,
            secondaryCapabilities = ModelCapability.CHAT.name,
            runtimeEngine = "llama.cpp (VLM)",
            sizeBytes = 285_000_000L,
            quantization = "Q8_0",
            parameterBillions = 0.25f,
            contextLimit = 4096,
            downloadUrl = "https://huggingface.co/ggml-org/SmolVLM-256M-Instruct-GGUF/resolve/main/SmolVLM-256M-Instruct-Q8_0.gguf",
            mmprojUrl = "https://huggingface.co/ggml-org/SmolVLM-256M-Instruct-GGUF/resolve/main/mmproj-SmolVLM-256M-Instruct-Q8_0.gguf",
            description = "Compact multimodal vision-language model (includes mmproj) for low-end 3GB+ RAM photo & chat.",
            recommendedMinRamGb = 3,
            isRecommended = true
        ),
        LocalModelEntity(
            id = "smolvlm_500m_vision",
            name = "SmolVLM 500M Vision",
            family = "SmolLM",
            capability = ModelCapability.VISION.name,
            secondaryCapabilities = ModelCapability.CHAT.name,
            runtimeEngine = "llama.cpp (VLM)",
            sizeBytes = 530_000_000L,
            quantization = "Q8_0",
            parameterBillions = 0.5f,
            contextLimit = 4096,
            downloadUrl = "https://huggingface.co/ggml-org/SmolVLM-500M-Instruct-GGUF/resolve/main/SmolVLM-500M-Instruct-Q8_0.gguf",
            mmprojUrl = "https://huggingface.co/ggml-org/SmolVLM-500M-Instruct-GGUF/resolve/main/mmproj-SmolVLM-500M-Instruct-Q8_0.gguf",
            description = "Balanced 500M vision-language model (includes mmproj) for OCR, image QA & text chat.",
            recommendedMinRamGb = 4,
            isRecommended = true
        ),
        LocalModelEntity(
            id = "smolvlm2_2_2b_vision",
            name = "SmolVLM2 2.2B Vision",
            family = "SmolLM",
            capability = ModelCapability.VISION.name,
            secondaryCapabilities = ModelCapability.CHAT.name,
            runtimeEngine = "llama.cpp (VLM)",
            sizeBytes = 1_450_000_000L,
            quantization = "Q4_K_M",
            parameterBillions = 2.2f,
            contextLimit = 4096,
            downloadUrl = "https://huggingface.co/ggml-org/SmolVLM2-2.2B-Instruct-GGUF/resolve/main/SmolVLM2-2.2B-Instruct-Q4_K_M.gguf",
            mmprojUrl = "https://huggingface.co/ggml-org/SmolVLM2-2.2B-Instruct-GGUF/resolve/main/mmproj-SmolVLM2-2.2B-Instruct-Q8_0.gguf",
            description = "High-detail 2.2B vision-language model (includes mmproj) for 6GB+ RAM mid-range phones.",
            recommendedMinRamGb = 6,
            isRecommended = false
        ),
        LocalModelEntity(
            id = "qwen25_vl_3b_vision",
            name = "Qwen 2.5 VL 3B Vision",
            family = "Qwen",
            capability = ModelCapability.VISION.name,
            secondaryCapabilities = ModelCapability.CHAT.name,
            runtimeEngine = "llama.cpp (VLM)",
            sizeBytes = 2_150_000_000L,
            quantization = "Q4_K_M",
            parameterBillions = 3.0f,
            contextLimit = 8192,
            downloadUrl = "https://huggingface.co/ggml-org/Qwen2.5-VL-3B-Instruct-GGUF/resolve/main/Qwen2.5-VL-3B-Instruct-Q4_K_M.gguf",
            mmprojUrl = "https://huggingface.co/ggml-org/Qwen2.5-VL-3B-Instruct-GGUF/resolve/main/mmproj-Qwen2.5-VL-3B-Instruct-Q8_0.gguf",
            description = "Multimodal 3B OCR, charts, and visual reasoning model (includes mmproj).",
            recommendedMinRamGb = 6,
            isRecommended = false
        ),
        LocalModelEntity(
            id = "qwen25_vl_7b_vision",
            name = "Qwen 2.5 VL 7B Vision",
            family = "Qwen",
            capability = ModelCapability.VISION.name,
            secondaryCapabilities = ModelCapability.CHAT.name,
            runtimeEngine = "llama.cpp (VLM)",
            sizeBytes = 4_680_000_000L,
            quantization = "Q4_K_M",
            parameterBillions = 7.6f,
            contextLimit = 8192,
            downloadUrl = "https://huggingface.co/ggml-org/Qwen2.5-VL-7B-Instruct-GGUF/resolve/main/Qwen2.5-VL-7B-Instruct-Q4_K_M.gguf",
            mmprojUrl = "https://huggingface.co/ggml-org/Qwen2.5-VL-7B-Instruct-GGUF/resolve/main/mmproj-Qwen2.5-VL-7B-Instruct-Q8_0.gguf",
            description = "Flagship 7B multimodal vision + chat model for 8GB–12GB+ RAM high-end phones.",
            recommendedMinRamGb = 8,
            isRecommended = false
        ),

        // IMAGE
        LocalModelEntity(
            id = "sd_turbo_q4",
            name = "SD-Turbo (Local Image Gen)",
            family = "Image",
            capability = ModelCapability.IMAGE.name,
            runtimeEngine = "stable-diffusion.cpp",
            sizeBytes = 1_850_000_000L,
            quantization = "Q4_0",
            parameterBillions = 1.0f,
            contextLimit = 512,
            downloadUrl = "https://huggingface.co/samoudi/sd-turbo-gguf/resolve/main/sd_turbo_q4_0.gguf",
            description = "Fast on-device text-to-image generation in 1-4 steps via stable-diffusion.cpp.",
            recommendedMinRamGb = 4,
            isRecommended = true
        ),
        LocalModelEntity(
            id = "sd_v15_q4",
            name = "Stable Diffusion 1.5 (Q4)",
            family = "Image",
            capability = ModelCapability.IMAGE.name,
            runtimeEngine = "stable-diffusion.cpp",
            sizeBytes = 1_570_000_000L,
            quantization = "Q4_0",
            parameterBillions = 1.0f,
            contextLimit = 512,
            downloadUrl = "https://huggingface.co/second-state/stable-diffusion-v1-5-GGUF/resolve/main/stable-diffusion-v1-5-pruned-emaonly-Q4_0.gguf",
            description = "Classic Stable Diffusion 1.5 Q4 quantized offline generator for illustrations & photos.",
            recommendedMinRamGb = 4,
            isRecommended = false
        ),
        LocalModelEntity(
            id = "sd_v15_q8",
            name = "Stable Diffusion 1.5 (Q8)",
            family = "Image",
            capability = ModelCapability.IMAGE.name,
            runtimeEngine = "stable-diffusion.cpp",
            sizeBytes = 1_760_000_000L,
            quantization = "Q8_0",
            parameterBillions = 1.0f,
            contextLimit = 512,
            downloadUrl = "https://huggingface.co/second-state/stable-diffusion-v1-5-GGUF/resolve/main/stable-diffusion-v1-5-pruned-emaonly-Q8_0.gguf",
            description = "Higher-precision Q8 Stable Diffusion 1.5 model for 6GB+ RAM devices.",
            recommendedMinRamGb = 6,
            isRecommended = false
        ),
        LocalModelEntity(
            id = "sdxl_turbo_q4",
            name = "SDXL-Turbo (Local Image Gen)",
            family = "Image",
            capability = ModelCapability.IMAGE.name,
            runtimeEngine = "stable-diffusion.cpp",
            sizeBytes = 2_700_000_000L,
            quantization = "Q4_0",
            parameterBillions = 2.6f,
            contextLimit = 512,
            downloadUrl = "https://huggingface.co/FraserB-dev/sdxl-turbo-gguf/resolve/main/sdxl_turbo-q4_0.gguf",
            description = "High-resolution SDXL-Turbo offline image generator for 8GB+ RAM phones.",
            recommendedMinRamGb = 8,
            isRecommended = false
        ),
        LocalModelEntity(
            id = "flux1_schnell_q4",
            name = "FLUX.1 Schnell (Q4)",
            family = "Image",
            capability = ModelCapability.IMAGE.name,
            runtimeEngine = "stable-diffusion.cpp",
            sizeBytes = 6_900_000_000L,
            quantization = "Q4_K_S",
            parameterBillions = 12.0f,
            contextLimit = 512,
            downloadUrl = "https://huggingface.co/city96/FLUX.1-schnell-gguf/resolve/main/flux1-schnell-Q4_K_S.gguf",
            description = "Super-flagship 12B FLUX.1 Schnell local image generator for 12GB+ RAM devices.",
            recommendedMinRamGb = 12,
            isRecommended = false
        ),

        // VOICE
        LocalModelEntity(
            id = "sherpa_whisper_tiny",
            name = "Reconocimiento de voz Tiny Offline",
            family = "Sherpa-ONNX",
            capability = ModelCapability.VOICE.name,
            runtimeEngine = "sherpa-onnx",
            sizeBytes = 110_000_000L,
            quantization = "INT8 + VAD",
            parameterBillions = 0.04f,
            contextLimit = 1024,
            downloadUrl = "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/sherpa-onnx-whisper-tiny.tar.bz2",
            description = "Whisper Tiny + Silero VAD compartido. Ultra ligero para gama baja (2GB+ RAM).",
            recommendedMinRamGb = 2,
            isRecommended = true
        ),
        LocalModelEntity(
            id = "sherpa_whisper_base",
            name = "Reconocimiento de voz Base Offline",
            family = "Sherpa-ONNX",
            capability = ModelCapability.VOICE.name,
            runtimeEngine = "sherpa-onnx",
            sizeBytes = 152_000_000L,
            quantization = "INT8 + VAD",
            parameterBillions = 0.07f,
            contextLimit = 1024,
            downloadUrl = "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/sherpa-onnx-whisper-base.tar.bz2",
            description = "Whisper Base + Silero VAD compartido. Rápido, ligero y 100% offline para dictado.",
            recommendedMinRamGb = 2,
            isRecommended = true
        ),
        LocalModelEntity(
            id = "sherpa_whisper_small",
            name = "Reconocimiento de Voz Small Offline",
            family = "Sherpa-ONNX",
            capability = ModelCapability.VOICE.name,
            runtimeEngine = "sherpa-onnx",
            sizeBytes = 460_000_000L,
            quantization = "INT8 + VAD",
            parameterBillions = 0.24f,
            contextLimit = 1024,
            downloadUrl = "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/sherpa-onnx-whisper-small.tar.bz2",
            description = "Whisper Small + Silero VAD compartido. Mayor precisión en español y acentos (4GB+ RAM).",
            recommendedMinRamGb = 4,
            isRecommended = false
        ),
        LocalModelEntity(
            id = "sherpa_whisper_medium",
            name = "Reconocimiento de Voz Medium Offline",
            family = "Sherpa-ONNX",
            capability = ModelCapability.VOICE.name,
            runtimeEngine = "sherpa-onnx",
            sizeBytes = 800_000_000L,
            quantization = "INT8 + VAD",
            parameterBillions = 0.77f,
            contextLimit = 1024,
            downloadUrl = "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/sherpa-onnx-whisper-medium.tar.bz2",
            description = "Whisper Medium + Silero VAD compartido. Alta precisión multilingüe para gama media-alta (6GB+ RAM).",
            recommendedMinRamGb = 6,
            isRecommended = false
        ),
        LocalModelEntity(
            id = "sherpa_whisper_large_v3_turbo",
            name = "Reconocimiento de Voz Turbo Offline",
            family = "Sherpa-ONNX",
            capability = ModelCapability.VOICE.name,
            runtimeEngine = "sherpa-onnx",
            sizeBytes = 1_050_000_000L,
            quantization = "INT8 + VAD",
            parameterBillions = 0.81f,
            contextLimit = 1024,
            downloadUrl = "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/sherpa-onnx-whisper-turbo.tar.bz2",
            description = "Whisper Large v3 Turbo + Silero VAD. Máxima fidelidad multilingüe para gama alta / top (8GB+ RAM).",
            recommendedMinRamGb = 8,
            isRecommended = false
        )
    )

    val cloudProviders = listOf(
        CloudProviderEntity(
            id = "provider_openai",
            type = CloudProviderType.OPENAI.name,
            displayName = "OpenAI",
            baseUrl = "https://api.openai.com/v1",
            selectedModel = "gpt-4o-mini",
            availableModelsCsv = "gpt-4o-mini,gpt-4o,o3-mini,gpt-4.1-mini"
        ),
        CloudProviderEntity(
            id = "provider_anthropic",
            type = CloudProviderType.ANTHROPIC.name,
            displayName = "Anthropic Claude",
            baseUrl = "https://api.anthropic.com/v1",
            selectedModel = "claude-3-5-sonnet-latest",
            availableModelsCsv = "claude-3-5-sonnet-latest,claude-3-5-haiku-latest,claude-3-7-sonnet-latest"
        ),
        CloudProviderEntity(
            id = "provider_gemini",
            type = CloudProviderType.GEMINI.name,
            displayName = "Google Gemini",
            baseUrl = "https://generativelanguage.googleapis.com/v1beta",
            selectedModel = "gemini-2.5-flash",
            availableModelsCsv = "gemini-2.5-flash,gemini-2.5-pro,gemini-2.0-flash"
        ),
        CloudProviderEntity(
            id = "provider_deepseek",
            type = CloudProviderType.DEEPSEEK.name,
            displayName = "DeepSeek",
            baseUrl = "https://api.deepseek.com/v1",
            selectedModel = "deepseek-chat",
            availableModelsCsv = "deepseek-chat,deepseek-reasoner"
        ),
        CloudProviderEntity(
            id = "provider_kimi",
            type = CloudProviderType.KIMI.name,
            displayName = "Kimi (Moonshot AI)",
            baseUrl = "https://api.moonshot.cn/v1",
            selectedModel = "moonshot-v1-8k",
            availableModelsCsv = "moonshot-v1-8k,moonshot-v1-32k,moonshot-v1-128k"
        ),
        CloudProviderEntity(
            id = "provider_openrouter",
            type = CloudProviderType.OPENROUTER.name,
            displayName = "OpenRouter",
            baseUrl = "https://openrouter.ai/api/v1",
            selectedModel = "meta-llama/llama-3.3-70b-instruct",
            availableModelsCsv = "meta-llama/llama-3.3-70b-instruct,qwen/qwen-2.5-72b-instruct,anthropic/claude-3.5-sonnet"
        ),
        CloudProviderEntity(
            id = "provider_ollama",
            type = CloudProviderType.OLLAMA.name,
            displayName = "Ollama (Local Wi-Fi)",
            baseUrl = "http://192.168.1.100:11434/v1",
            apiKey = "ollama",
            selectedModel = "llama3.2",
            availableModelsCsv = "llama3.2,qwen2.5:7b,gemma2,deepseek-r1:8b"
        ),
        CloudProviderEntity(
            id = "provider_lmstudio",
            type = CloudProviderType.LM_STUDIO.name,
            displayName = "LM Studio (LAN)",
            baseUrl = "http://192.168.1.100:1234/v1",
            apiKey = "lm-studio",
            selectedModel = "local-model",
            availableModelsCsv = "local-model"
        )
    )

    val workflows = listOf(
        TaskWorkflowEntity(
            id = "wf_doc_summary",
            title = "Document Brief",
            description = "Extract key insights, action items, and risks from an attached PDF or DOCX.",
            systemPrompt = "You are a precise document analyst. Summarize strictly from the provided text with clear bullet points and key takeaways.",
            promptTemplate = "Analyze the attached document and produce: 1) Executive Summary, 2) Key Findings, 3) Action Items.",
            category = "Documents"
        ),
        TaskWorkflowEntity(
            id = "wf_code_audit",
            title = "Code Audit",
            description = "Find bugs, performance bottlenecks, and edge cases in pasted code.",
            systemPrompt = "You are a senior systems engineer. Inspect the code for correctness, memory leaks, concurrency issues, and security bugs.",
            promptTemplate = "Review this code and highlight concrete bugs and clean refactored fixes:\n\n",
            category = "Engineering"
        ),
        TaskWorkflowEntity(
            id = "wf_json_struct",
            title = "JSON Extractor",
            description = "Convert unstructured notes or text into clean, valid JSON.",
            systemPrompt = "Return ONLY valid minified or formatted JSON with no extra prose.",
            promptTemplate = "Extract entities, dates, and structured fields as JSON from:\n\n",
            category = "Structured"
        ),
        TaskWorkflowEntity(
            id = "wf_vision_inspect",
            title = "Vision Inspector",
            description = "Describe objects, read text/OCR, or debug diagrams from an attached image.",
            systemPrompt = "You are a sharp multimodal vision assistant. Be concrete about visible details, text, and layout.",
            promptTemplate = "Inspect the attached image carefully and list every detail and readable text.",
            category = "Vision"
        ),
        TaskWorkflowEntity(
            id = "wf_translate_pro",
            title = "Private Translator",
            description = "Translate confidential text offline without sending it to external servers.",
            systemPrompt = "You are a faithful translator. Preserve tone, formatting, and technical terms.",
            promptTemplate = "Translate the following text into natural target language:\n\n",
            category = "Writing"
        )
    )

    val languages = listOf(
        SupportedLanguageEntity(code = "en", nativeName = "English", englishName = "English", isDefaultFallback = true),
        SupportedLanguageEntity(code = "es", nativeName = "Español", englishName = "Spanish"),
        SupportedLanguageEntity(code = "fr", nativeName = "Français", englishName = "French"),
        SupportedLanguageEntity(code = "de", nativeName = "Deutsch", englishName = "German"),
        SupportedLanguageEntity(code = "pt", nativeName = "Português", englishName = "Portuguese"),
        SupportedLanguageEntity(code = "it", nativeName = "Italiano", englishName = "Italian"),
        SupportedLanguageEntity(code = "zh", nativeName = "中文", englishName = "Chinese"),
        SupportedLanguageEntity(code = "ja", nativeName = "日本語", englishName = "Japanese")
    )
}
