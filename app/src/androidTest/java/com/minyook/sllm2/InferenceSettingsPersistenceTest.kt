package com.minyook.sllm2

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.minyook.sllm2.model.ContextTokenPolicy
import com.minyook.sllm2.model.InferenceBackend
import com.minyook.sllm2.model.InferenceSettings
import com.minyook.sllm2.model.InferenceSettingsPreferences
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class InferenceSettingsPersistenceTest {
    @Test
    fun inferenceSettingsSurvivePreferenceRecreation() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val preferences = InferenceSettingsPreferences(context)
        val original = preferences.load()
        val changed = InferenceSettings(
            backend = InferenceBackend.CPU,
            contextTokens = ContextTokenPolicy.MIN_CONTEXT_TOKENS,
            responseTokens = 256,
        )
        try {
            preferences.save(changed)
            assertEquals(changed, InferenceSettingsPreferences(context).load())
        } finally {
            preferences.save(original)
        }
    }
}
