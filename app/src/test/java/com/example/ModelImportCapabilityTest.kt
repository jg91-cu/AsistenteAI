package com.example

import com.example.data.local.ModelCapability
import com.example.engine.ModelDownloadManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ModelImportCapabilityTest {

    @Test
    fun detectCapability_recognizesVoiceAndIgnoresRemovedLocalImageAndVision() {
        assertEquals(ModelCapability.VOICE, ModelDownloadManager.detectCapability("sherpa-onnx-whisper-base.tar.bz2"))
        assertNull(ModelDownloadManager.detectCapability("stable-diffusion-v1-5-pruned-emaonly-Q4_0.gguf"))
        assertNull(ModelDownloadManager.detectCapability("sd_turbo_q4_0.gguf"))
        assertNull(ModelDownloadManager.detectCapability("Qwen2.5-VL-3B-Instruct-Q4_K_M.gguf"))
        assertNull(ModelDownloadManager.detectCapability("mmproj-SmolVLM-f16.gguf"))
        assertNull(ModelDownloadManager.detectCapability("Llama-3.2-1B-Instruct-Q4_K_M.gguf"))
        assertNull(ModelDownloadManager.detectCapability("Qwen2.5-3B-Instruct-Q4_K_M.gguf"))
    }
}
