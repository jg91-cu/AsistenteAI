package com.example

import com.example.data.local.ModelCapability
import com.example.engine.ModelDownloadManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ModelImportCapabilityTest {

    @Test
    fun detectCapability_recognizesImageDiffusionModels() {
        assertEquals(ModelCapability.IMAGE, ModelDownloadManager.detectCapability("stable-diffusion-v1-5-pruned-emaonly-Q4_0.gguf"))
        assertEquals(ModelCapability.IMAGE, ModelDownloadManager.detectCapability("Stable Difusión Q4.gguf"))
        assertEquals(ModelCapability.IMAGE, ModelDownloadManager.detectCapability("sd_turbo_q4_0.gguf"))
        assertEquals(ModelCapability.IMAGE, ModelDownloadManager.detectCapability("sdxl_turbo-q4_0.gguf"))
        assertEquals(ModelCapability.IMAGE, ModelDownloadManager.detectCapability("flux-schnell-q4_0.gguf"))
        assertEquals(ModelCapability.IMAGE, ModelDownloadManager.detectCapability("dreamshaper_8_q4.gguf"))
    }

    @Test
    fun detectCapability_recognizesVisionVoiceAndLeavesChatNull() {
        assertEquals(ModelCapability.VISION, ModelDownloadManager.detectCapability("Qwen2.5-VL-3B-Instruct-Q4_K_M.gguf"))
        assertEquals(ModelCapability.VISION, ModelDownloadManager.detectCapability("mmproj-SmolVLM-f16.gguf"))
        assertEquals(ModelCapability.VOICE, ModelDownloadManager.detectCapability("sherpa-onnx-whisper-base.tar.bz2"))
        assertNull(ModelDownloadManager.detectCapability("Llama-3.2-1B-Instruct-Q4_K_M.gguf"))
        assertNull(ModelDownloadManager.detectCapability("Qwen2.5-3B-Instruct-Q4_K_M.gguf"))
    }
}
