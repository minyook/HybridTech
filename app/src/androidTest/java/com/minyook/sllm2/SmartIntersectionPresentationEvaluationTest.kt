package com.minyook.sllm2

import android.content.Context
import android.graphics.Bitmap
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.os.Bundle
import android.os.Debug
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.semantics.SemanticsActions
import androidx.lifecycle.ViewModelProvider
import androidx.test.platform.app.InstrumentationRegistry
import com.minyook.sllm2.data.KnowledgeRepository
import com.minyook.sllm2.model.GenerationMetrics
import com.minyook.sllm2.ui.AppDestination
import com.minyook.sllm2.ui.ChatMessageUi
import com.minyook.sllm2.ui.FieldGuardViewModel
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.security.MessageDigest
import java.text.Normalizer
import java.time.Instant

/** Opt-in measurement of the installed app's real Compose chat. Never changes answer behavior. */
class SmartIntersectionPresentationEvaluationTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val app get() = instrumentation.targetContext
    private val rows = JSONArray()
    private lateinit var report: JSONObject
    private lateinit var output: File
    private lateinit var vm: FieldGuardViewModel
    private lateinit var repository: KnowledgeRepository
    private lateinit var runLabel: String

    @Test fun measureInstalledChatAndSourcePages() {
        val args = InstrumentationRegistry.getArguments()
        assumeTrue(args.getString("runPresentationEvaluation") == "true")
        runLabel = args.getString("runLabel") ?: "sis-20261207"
        require(runLabel.matches(Regex("[a-zA-Z0-9_-]+")))
        val repeatCount = (args.getString("repeats") ?: "3").toInt().coerceIn(1, 5)
        val selected = args.getString("ids")?.split(',')?.toSet()
        val fixtureName = args.getString("fixture") ?: "presentation-sis-20261207.json"
        require(fixtureName.matches(Regex("[a-zA-Z0-9_-]+\\.json")))
        val raw = instrumentation.context.assets.open(fixtureName).use { it.readBytes() }
        val fixture = JSONObject(String(raw))
        val documentIds = fixture.optJSONArray("documentIds")?.let { ids ->
            (0 until ids.length()).mapTo(mutableSetOf()) { ids.getString(it) }
        } ?: setOf("its_sis_performance_2023")
        val all = fixture.getJSONArray("cases")
        val cases = (0 until all.length()).map(all::getJSONObject).filter { selected == null || it.getString("id") in selected }
        require(cases.isNotEmpty())
        output = File(app.filesDir, "presentation-evaluation/$runLabel").apply { mkdirs() }
        compose.runOnIdle { compose.activity.window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
        vm = compose.runOnIdle { ViewModelProvider(compose.activity)[FieldGuardViewModel::class.java] }
        compose.waitUntil(30_000) { vm.uiState.value.documents.map { it.id }.containsAll(documentIds) }
        repository = KnowledgeRepository()
        val history = app.getSharedPreferences("local_chat_history", Context.MODE_PRIVATE)
        val originalSessions = history.getString("sessions", null)
        val originalSettings = vm.uiState.value.settings
        report = JSONObject().put("runLabel", runLabel).put("startedAt", Instant.now().toString())
            .put("phase", "running").put("device", "${Build.MANUFACTURER} ${Build.MODEL}")
            .put("android", Build.VERSION.RELEASE).put("firmware", Build.DISPLAY)
            .put("scope", "Real installed Compose chat, production search/generation/verification and clicked PDF; no code-path override. State timing, not screen-frame timing. Author-written functional rubric, not independent generated-answer accuracy.")
            .put("timingDefinition", "appCompletionMs: submit-to-final app state. observedFirstBodyMs: first nonempty answer state observed by instrumentation. nativeFirstTextMs starts at model call; do not subtract these different clocks.")
            .put("repeatProtocol", "Each question starts a new chat; its identical question is repeated immediately in three separate chats. Follow-up case runs its setup anew. Default embedding cache and engine reuse remain enabled. No answer-quality fixes during collection.")
            .put("questionCount", cases.size).put("repeats", repeatCount).put("results", rows)
            .put("fixture", fixtureName).put("documentIds", JSONArray(documentIds.toList()))
            .put("fixtureSha256", sha(raw)).put("corpusSha256", sha(app.assets.open("knowledge/seed_chunks_v1.json").use { it.readBytes() }))
            .put("settings", JSONObject().put("contextTokens", originalSettings.contextTokens)
                .put("responseTokens", originalSettings.responseTokens).put("automaticAnswerLength", originalSettings.automaticAnswerLength))
            .put("validatedNetworksAtStart", validatedNetworks())
            .put("networkDefinition", "Validated networks with NET_CAPABILITY_INTERNET; IMS-only networks are excluded.")
            .put("networksAtStart", networkDetails())
        publish()
        try {
            for (case in cases) for (repeat in 1..repeatCount) {
                report.put("activeCase", case.getString("id")).put("activeRepeat", repeat)
                publish()
                compose.runOnIdle { vm.newChat() }
                if (case.has("setup")) ask(case.getString("setup"), "${case.getString("id")}-setup", repeat, warmup = true)
                val row = ask(case.getString("question"), case.getString("id"), repeat)
                row.put("category", case.getString("category"))
                val sources = row.getJSONArray("sources")
                val pages = (0 until sources.length()).map(sources::getJSONObject)
                    .filter { it.getString("documentId") in documentIds }.map { it.getInt("page") }
                val expected = case.getJSONArray("pages")
                val noEvidence = case.optBoolean("noEvidence")
                val allowedSources = (0 until sources.length()).all { sources.getJSONObject(it).getString("documentId") in documentIds }
                val pagePass = if (noEvidence) sources.length() == 0 && row.optString("status") == "no-evidence" else allowedSources &&
                    (0 until expected.length()).all { i -> expected.getJSONArray(i).let { alternatives ->
                        (0 until alternatives.length()).any { alternatives.getInt(it) in pages }
                    } }
                val text = norm(row.getString("answer"))
                val missing = JSONArray()
                val required = case.getJSONArray("required")
                for (i in 0 until required.length()) {
                    val options = required.getJSONArray(i)
                    if ((0 until options.length()).none { norm(options.getString(it)) in text }) missing.put(options)
                }
                val forbidden = case.optJSONArray("forbidden") ?: JSONArray()
                val presentForbidden = (0 until forbidden.length()).map { forbidden.getString(it) }.filter { norm(it) in text }
                row.put("expectedPageGroups", expected).put("requiredGroups", required).put("pagePass", pagePass)
                    .put("noEvidence", noEvidence).put("presentForbidden", JSONArray(presentForbidden))
                    .put("missingRequiredGroups", missing).put("contentPass", missing.length() == 0)
                    .put("rubricPass", pagePass && missing.length() == 0 && presentForbidden.isEmpty())
                rows.put(row)
                publish()
                if (repeat == 1 && case.optBoolean("capture")) capture("${case.getString("id")}-answer.png", case.getString("question"))
                if (repeat == 1 && case.optBoolean("openPdf") && vm.uiState.value.messages.last().sourceIds.isNotEmpty()) {
                    row.put("pdfCheck", openPdf(case.getString("id")))
                    publish()
                }
                progress("${case.getString("id")} repeat=$repeat completed=${rows.length()}/${cases.size * repeatCount} rubric=${row.getBoolean("rubricPass")} appMs=${row.optLong("appCompletionMs")}")
            }
            report.put("phase", "complete")
        } catch (failure: Throwable) {
            report.put("phase", "aborted").put("error", "${failure.javaClass.simpleName}: ${failure.message}")
            capture("${report.optString("activeCase")}-timeout.png")
            throw failure
        } finally {
            history.edit().let { editor -> if (originalSessions == null) editor.remove("sessions") else editor.putString("sessions", originalSessions) }.commit()
            report.put("historyRestored", history.getString("sessions", null) == originalSessions)
                .put("settingsUnchanged", originalSettings == vm.uiState.value.settings)
                .put("finishedAt", Instant.now().toString()).put("validatedNetworksAtEnd", validatedNetworks())
            publish()
        }
        assertEquals(cases.size * repeatCount, rows.length())
        assertEquals(true, report.getBoolean("historyRestored"))
    }

    private fun ask(question: String, id: String, repeat: Int, warmup: Boolean = false): JSONObject {
        val before = vm.uiState.value
        val oldId = before.messages.last().id
        val oldMetrics = before.lastInference
        val pssBefore = Debug.getPss()
        val start = SystemClock.elapsedRealtime()
        Log.i("SisPresentationEval", "START run=$runLabel id=$id repeat=$repeat warmup=$warmup")
        compose.onNodeWithTag("chatInput").performTextReplacement(question)
        compose.waitUntil(5_000) { vm.uiState.value.input == question }
        compose.waitForIdle()
        compose.onNodeWithTag("sendMessage").performSemanticsAction(SemanticsActions.OnClick) { it() }
        compose.waitUntil(5_000) { vm.uiState.value.messages.last().id != oldId }
        var firstBody: Long? = null
        var previousBody = ""
        val bodyUpdates = JSONArray()
        var answer: ChatMessageUi? = null
        compose.waitUntil(120_000) {
            val state = vm.uiState.value
            val message = state.messages.lastOrNull()
            if (message != null && message.id != oldId && !message.fromWorker) {
                if (firstBody == null && message.text.isNotBlank()) firstBody = SystemClock.elapsedRealtime() - message.startedAtElapsedRealtime
                if (message.text.isNotBlank() && message.text != previousBody) {
                    bodyUpdates.put(JSONObject().put("ms", SystemClock.elapsedRealtime() - message.startedAtElapsedRealtime)
                        .put("characters", message.text.length).put("pending", message.pending))
                    previousBody = message.text
                }
                if (!state.isAnswering && !message.pending) { answer = message; true } else false
            } else false
        }
        val completed = requireNotNull(answer)
        val state = vm.uiState.value
        val metrics = state.lastInference.takeIf { it !== oldMetrics }
        val sources = completed.sourceIds.mapNotNull { sourceId -> repository.chunk(sourceId)?.let { c ->
            JSONObject().put("documentId", c.documentId).put("page", c.pageNumber).put("label", completed.sourceLabels[sourceId])
        } }
        val row = JSONObject().put("id", id).put("repeat", repeat).put("question", question)
            .put("observedAt", Instant.now().toString()).put("appCompletionMs", completed.completedInMillis)
            .put("observedFirstBodyMs", firstBody).put("driverElapsedMs", SystemClock.elapsedRealtime() - start)
            .put("bodyUpdates", bodyUpdates)
            .put("answer", completed.text).put("status", completed.answerStatus).put("sources", JSONArray(sources))
            .put("resolvedQuestion", state.messages.lastOrNull { it.fromWorker }?.resolvedQuestion)
            .put("validatedNetworks", validatedNetworks()).put("modelReadyPhase", state.modelStatus.phase.name)
            .put("networks", networkDetails())
            .put("generationCalled", metrics != null).put("nativeMetrics", metrics?.let(::metricsJson) ?: JSONObject.NULL)
            .put("processPssBeforeKb", pssBefore).put("processPssAfterKb", Debug.getPss())
            .put("thermalStatus", (app.getSystemService(Context.POWER_SERVICE) as PowerManager).currentThermalStatus)
        Log.i("SisPresentationEval", "END run=$runLabel id=$id repeat=$repeat warmup=$warmup appMs=${completed.completedInMillis} native=${metrics?.backend}")
        return row
    }

    private fun openPdf(id: String): JSONObject {
        val result = JSONObject()
        try {
            val answer = vm.uiState.value.messages.last()
            val label = answer.sourceLabels.values.firstOrNull { it.contains("스마트교차로") } ?: answer.sourceLabels.values.first()
            val started = SystemClock.elapsedRealtime()
            compose.onNodeWithTag("conversationList").performScrollToNode(hasText(label))
            compose.onNodeWithText(label).performSemanticsAction(SemanticsActions.OnClick) { it() }
            compose.waitUntil(15_000) {
                val source = vm.uiState.value.selectedSource
                source != null && vm.uiState.value.destination == AppDestination.SOURCE &&
                    compose.onAllNodes(hasContentDescription("${source.documentTitle} ${source.pageNumber}쪽 PDF 원본")).fetchSemanticsNodes().isNotEmpty()
            }
            val source = requireNotNull(vm.uiState.value.selectedSource)
            result.put("opened", true).put("documentId", source.documentId).put("page", source.pageNumber)
                .put("driverOpenMs", SystemClock.elapsedRealtime() - started)
            capture("$id-pdf.png")
        } catch (e: Throwable) {
            result.put("opened", false).put("error", "${e.javaClass.simpleName}: ${e.message}")
            result.put("selectedDocumentId", vm.uiState.value.selectedSource?.documentId)
                .put("selectedPage", vm.uiState.value.selectedSource?.pageNumber)
            capture("$id-pdf-error.png")
        } finally { compose.runOnIdle { vm.navigate(AppDestination.CHAT) } }
        return result
    }

    private fun capture(name: String, question: String? = null) {
        if (question != null) runCatching {
            compose.onNodeWithTag("conversationList").performScrollToNode(hasText(question))
        }.onFailure { Log.w("SisPresentationEval", "Scroll for $name: ${it.message}") }
        runCatching {
            compose.waitForIdle()
            File(output, name).outputStream().use { compose.onRoot().captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it) }
        }.onFailure { Log.w("SisPresentationEval", "Capture $name: ${it.message}") }
    }

    private fun validatedNetworks(): Int {
        val manager = app.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        return manager.allNetworks.count { network -> manager.getNetworkCapabilities(network)?.let {
            it.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) && it.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        } == true }
    }
    private fun networkDetails(): JSONArray {
        val manager = app.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        return JSONArray(manager.allNetworks.mapNotNull { network -> manager.getNetworkCapabilities(network)?.let { caps ->
            JSONObject().put("internet", caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET))
                .put("validated", caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED))
                .put("active", network == manager.activeNetwork)
                .put("wifi", caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI))
                .put("cellular", caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR))
                .put("ethernet", caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET))
                .put("vpn", caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN))
        } })
    }
    private fun metricsJson(m: GenerationMetrics) = JSONObject().put("backend", m.backend)
        .put("initializationMs", m.initializationMs).put("nativeFirstTextMs", m.firstChunkMs)
        .put("generationMs", m.totalMs).put("inputTokens", m.prefillTokens).put("outputTokens", m.decodeTokens)
        .put("contextTokens", m.effectiveContextTokens).put("modelId", m.modelId)
        .put("reusedEngine", m.reusedEngine).put("fallbackReason", m.fallbackReason).put("outputLimitReached", m.outputLimitReached)
    private fun publish() { File(output, "results.json").writeText(report.put("completed", rows.length()).toString(2)) }
    private fun progress(text: String) { instrumentation.sendStatus(1, Bundle().apply { putString("evaluationProgress", text) }) }
    private fun norm(text: String) = Normalizer.normalize(text, Normalizer.Form.NFKC).lowercase().replace(Regex("[\\s*_`#]"), "")
    private fun sha(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
}
