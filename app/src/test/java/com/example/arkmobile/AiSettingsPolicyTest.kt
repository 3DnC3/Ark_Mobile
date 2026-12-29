package com.example.arkmobile

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AiSettingsPolicyTest {

    @Test
    fun outputLimitUsesPresetButStaysInsideContext() {
        assertEquals(384, AiSettingsPolicy.outputTokenLimit(AiAnswerLength.CONCISE, 4096))
        assertEquals(1024, AiSettingsPolicy.outputTokenLimit(AiAnswerLength.BALANCED, 4096))
        assertEquals(1536, AiSettingsPolicy.outputTokenLimit(AiAnswerLength.DETAILED, 8192))
        assertEquals(128, AiSettingsPolicy.outputTokenLimit(AiAnswerLength.DETAILED, 200))
    }

    @Test
    fun strictAndCreativeStylesChangeInstructions() {
        val strict = AiSettingsPolicy.systemInstruction(AiAnswerStyle.STRICT, safetyCaution = false)
        val creative = AiSettingsPolicy.systemInstruction(AiAnswerStyle.CREATIVE, safetyCaution = false)
        assertTrue(strict.contains("strictly factual"))
        assertFalse(strict.contains("creative ideas"))
        assertTrue(creative.contains("creative ideas"))
        assertFalse(creative.contains("medical, first-aid"))
    }

    @Test
    fun safetyCautionAddsMedicalGuidance() {
        val on = AiSettingsPolicy.systemInstruction(AiAnswerStyle.STRICT, safetyCaution = true)
        val off = AiSettingsPolicy.systemInstruction(AiAnswerStyle.STRICT, safetyCaution = false)
        assertTrue(on.contains("medical, first-aid"))
        assertTrue(on.contains("professional care"))
        assertFalse(off.contains("professional care"))
    }

    @Test
    fun arkCoreIdentityAndInstructionsPresent() {
        val instruction = AiSettingsPolicy.systemInstruction(AiAnswerStyle.STRICT, safetyCaution = false)
        assertTrue(instruction.contains(AiSettingsPolicy.CORE_IDENTITY))
        assertTrue(instruction.contains(AiSettingsPolicy.SURVIVAL_BEHAVIOR))
        assertTrue(instruction.contains(AiSettingsPolicy.SAFETY_INSTRUCTIONS))
        assertTrue(instruction.contains(AiSettingsPolicy.KNOWLEDGE_LIBRARY_INSTRUCTIONS))
    }

    @Test
    fun universalModelCompatibilityAcrossModelFamilies() {
        // Test switching between different model families (Qwen and Gemma)
        val qwenInstruction = AiSettingsPolicy.systemInstructionForModel("Qwen3-0.6B.litertlm", AiAnswerStyle.STRICT, safetyCaution = false)
        val gemmaInstruction = AiSettingsPolicy.systemInstructionForModel("gemma-4-E2B-it.litertlm", AiAnswerStyle.STRICT, safetyCaution = false)
        val unknownInstruction = AiSettingsPolicy.systemInstructionForModel("unknown_model.litertlm", AiAnswerStyle.STRICT, safetyCaution = false)

        assertTrue(qwenInstruction.contains(AiSettingsPolicy.CORE_IDENTITY))
        assertTrue(gemmaInstruction.contains(AiSettingsPolicy.CORE_IDENTITY))
        assertTrue(unknownInstruction.contains(AiSettingsPolicy.CORE_IDENTITY))

        assertTrue(qwenInstruction.contains(AiSettingsPolicy.SURVIVAL_BEHAVIOR))
        assertTrue(gemmaInstruction.contains(AiSettingsPolicy.SURVIVAL_BEHAVIOR))
        assertTrue(unknownInstruction.contains(AiSettingsPolicy.SURVIVAL_BEHAVIOR))
    }
}
