package com.minyook.sllm2

import android.os.SystemClock
import android.util.Log
import android.view.WindowManager
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.lifecycle.ViewModelProvider
import androidx.test.platform.app.InstrumentationRegistry
import com.minyook.sllm2.model.ModelPhase
import com.minyook.sllm2.ui.FieldGuardViewModel
import java.io.File
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test

/** Opt-in work-question evaluation through the real application UI. */
class WorkQuestionSampleTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    @Test fun evaluateWorkQuestions() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val arguments = InstrumentationRegistry.getArguments()
        assumeTrue(arguments.getString("workSample") == "true")
        val context = instrumentation.targetContext
        // Run only against a package with a separate chat and model store.
        check(context.packageName.endsWith(".workbenchmark"))
        val cases = instrumentation.context.assets.open("rag-evaluation/evaluation-150.json").bufferedReader().use {
            JSONObject(it.readText()).getJSONArray("cases")
        }
        val samples = listOf(3, 6, 12, 27, 43, 58, 62, 71, 90, 96, 99, 109, 126, 130, 150)
            .map { number -> JSONObject(cases.getJSONObject(number - 1).toString()).put("number", number) } +
            JSONObject().put("number", 151).put("question", "지금 우리 현장 감지기 배터리 잔량과 정확한 모델명을 알려줘")
                .put("category", "out-of-scope").put("pages", JSONArray())
        val numbers = arguments.getString("numbers")?.split(',')?.map { it.trim().toInt() }?.toSet()
        val questions = samples.filter { numbers == null || it.getInt("number") in numbers }
        check(questions.isNotEmpty() && (numbers == null || questions.size == numbers.size))
        val viewModel = compose.runOnIdle {
            compose.activity.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            ViewModelProvider(compose.activity)[FieldGuardViewModel::class.java].also {
                if (!it.uiState.value.onboardingComplete) it.completeOnboarding()
            }
        }
        compose.waitUntil(15_000) { viewModel.uiState.value.modelStatus.phase == ModelPhase.READY }
        val rows = JSONArray()
        val report = File(context.filesDir, "work-question-samples.json")
        report.writeText(rows.toString())
        for (sample in questions) {
            val number = sample.getInt("number")
            val question = sample.getString("question")
            compose.runOnIdle { viewModel.newChat() }
            val previousMetrics = viewModel.uiState.value.lastInference
            compose.onNodeWithTag("chatInput").performTextReplacement(question)
            Log.i("FieldGuardWorkSample", "start number=$number")
            val started = SystemClock.elapsedRealtime()
            compose.onNodeWithTag("sendMessage").performClick()
            compose.waitUntil(150_000) {
                val state = viewModel.uiState.value
                !state.isAnswering && state.messages.size >= 3 && !state.messages.last().pending
            }
            val completionMs = SystemClock.elapsedRealtime() - started
            val state = viewModel.uiState.value
            val answer = state.messages.last()
            val metrics = state.lastInference?.takeUnless { it === previousMetrics }
            rows.put(sample
                .put("answer", answer.text)
                .put("status", answer.answerStatus)
                .put("sources", JSONArray(answer.sourceLabels.values.toList()))
                .put("completionMs", completionMs)
                .put("backend", metrics?.backend ?: JSONObject.NULL)
                .put("firstNativeTextMs", metrics?.firstChunkMs ?: JSONObject.NULL)
                .put("generationMs", metrics?.totalMs ?: JSONObject.NULL)
                .put("promptTokens", metrics?.prefillTokens ?: JSONObject.NULL)
                .put("outputTokens", metrics?.decodeTokens ?: JSONObject.NULL)
                .put("outputLimitReached", metrics?.outputLimitReached ?: JSONObject.NULL))
            report.writeText(rows.toString(2))
            Log.i("FieldGuardWorkSample", "finish number=$number completionMs=$completionMs backend=${metrics?.backend}")
        }
    }
}
