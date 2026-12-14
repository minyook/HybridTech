package com.minyook.sllm2

import androidx.test.platform.app.InstrumentationRegistry
import com.minyook.sllm2.data.SensorExplanation
import com.minyook.sllm2.data.*
import com.minyook.sllm2.gas.*
import com.minyook.sllm2.model.LocalModelRuntime
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.json.JSONArray
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/** Opt-in prompt diagnostic. Captures synthetic source/answer in private test files, never real questions. */
class SensorExplanationProbeTest {
    @Test fun inspectSyntheticRagDecisions() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("runDecisionProbe") == "1")
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        KnowledgeSeeder(context).seedIfNeeded()
        val policy = GasRiskPolicy.fromDocuments(context.assets.open("knowledge/seed_chunks_v1.json").bufferedReader().use { it.readText() },
            context.assets.open("knowledge/gas-monitoring-policy-v1.json").bufferedReader().use { it.readText() })
        val repository = KnowledgeRepository()
        val encoder = SemanticEncoder(context)
        val runtime = LocalModelRuntime(context, maximizeOutput = true)
        val index = context.assets.open("knowledge/semantic-index-v1.json").bufferedReader().use { it.readText() }
        val rows = JSONArray()
        try {
            val pipeline = SensorAnswerPipeline(
                search = { q -> repository.searchQuestion(q, index, encoder::encode) },
                generate = { request ->
                    val raw = runtime.generate(request.question, request.evidence, onPartialAnswer = request.onPartial, onMetrics = request.onMetrics, sensorDecision = true, sensorDecisionDetail = request.detailed)
                    rows.getJSONObject(rows.length() - 1).put("raw", raw)
                    raw
                })
            for ((name, input) in SensorTrialInput.presets) {
                val row = JSONObject().put("preset", name)
                rows.put(row)
                val result = runBlocking { pipeline.answer(input.assess(policy, System.currentTimeMillis()), modelReady = true) }
                row.put("origin", result.origin).put("metrics", result.metrics.toString())
                File(context.filesDir, "sensor-decision-probe.json").writeText(JSONObject().put("simulated", true).put("cases", rows).toString(2))
            }
        } finally { encoder.release(); runtime.release() }
    }

    @Test fun inspectSyntheticDangerExplanation() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("runSensorProbe") == "1")
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val policy = GasRiskPolicy.fromDocuments(context.assets.open("knowledge/seed_chunks_v1.json").bufferedReader().use { it.readText() },
            context.assets.open("knowledge/gas-monitoring-policy-v1.json").bufferedReader().use { it.readText() })
        val a = policy.evaluate(WifiMeterView("synthetic-probe", "합성 설명 검사", true, 1000, MeterLink.RECEIVING,
            MeterSample(1, 0, 17.5, 12.0, 35.0, 12.0, true, "none", 1.6), System.currentTimeMillis()))
        val runtime = LocalModelRuntime(context, maximizeOutput = true)
        try {
            val report = JSONObject().put("simulated", true)
            val body = runBlocking { runtime.generate(SensorExplanation.question(a), a.evidenceText() + "\n" + a.action,
                sensorExplanation = true, onMetrics = { report.put("metrics", it.toString()) }) }
            report.put("body", body).put("rejected", SensorExplanation.rejectionReason(body, a))
            File(context.filesDir, "sensor-explanation-probe.json").writeText(report.toString(2))
        } finally { runtime.release() }
    }
}
