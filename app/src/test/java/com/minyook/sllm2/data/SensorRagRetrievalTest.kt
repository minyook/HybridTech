package com.minyook.sllm2.data

import com.minyook.sllm2.gas.GasRiskPolicy
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.File

/** Real pinned EmbeddingGemma vectors exercise the production coordinator and corpus.
 * Regeneration is explicit and local; this test never downloads a model. */
class SensorRagRetrievalTest {
    @Test fun productionSearchFindsEveryGasCriterionAndEvacuationWithRealOnnxEmbeddings() {
        val app = File(".").canonicalFile
        val root = app.parentFile
        val fixture = File(app, "src/test/resources/sensor-query-vectors.json")
        if (System.getenv("FIELDGUARD_REBUILD_SENSOR_VECTORS") == "1") {
            val out = File(root, "tmp/sensor-rag-retrieval").apply { mkdirs() }
            val tokenizer = SemanticTokenizer(File(app, "src/main/assets/semantic-model/tokenizer.json").readText())
            val queries = SensorRagEvidence.queries.flatMap { q -> listOf(q, QuestionUnderstanding.normalize(q)) +
                QuestionSearchCoordinator.parts(q).map(QuestionUnderstanding::normalize) }.distinct()
            File(out, "tokenized-queries.json").writeText(JSONArray(queries.map { q ->
                JSONObject().put("question", q).put("ids", JSONArray(tokenizer.encode("task: search result | query: $q").toList()))
            }).toString())
            File(out, "progress.json").writeText("{}")
            val process = ProcessBuilder("node", File(root, "tools/embed-android-evaluation.mjs").absolutePath, out.absolutePath)
                .directory(root).redirectErrorStream(true).start()
            val log = process.inputStream.bufferedReader().use { it.readText() }
            File(out, "embedding.log").writeText(log)
            assertEquals(log, 0, process.waitFor())
            File(out, "query-vectors.json").copyTo(fixture, overwrite = true)
        }
        assertTrue("Regenerate with FIELDGUARD_REBUILD_SENSOR_VECTORS=1", fixture.exists())
        val encoded = JSONObject(fixture.readText())
        assertEquals("5090578d9565bb06545b4552f76e6bc2c93e4a66", encoded.getJSONObject("metadata").getString("modelRevision"))
        val rows = encoded.getJSONArray("queries")
        val vectors = List(rows.length()) { rows.getJSONObject(it) }.associate { row ->
            val v = row.getJSONArray("vector")
            row.getString("question") to FloatArray(v.length()) { v.getDouble(it).toFloat() }
        }
        val raw = File(app, "src/main/assets/knowledge/seed_chunks_v1.json").readText()
        val array = JSONObject(raw).getJSONArray("chunks")
        val chunks = List(array.length()) { i -> array.getJSONObject(i).let { c -> KnowledgeChunk(id = i + 1L,
            documentId = c.getString("documentId"), documentTitle = c.getString("documentTitle"), sourceKind = c.getString("sourceKind"),
            pageNumber = c.getInt("pageNumber"), chunkIndex = c.getInt("chunkIndex"), heading = c.getString("heading"), body = c.getString("body")) } }
        val index = HybridRetrieval(chunks, File(app, "src/main/assets/knowledge/semantic-index-v1.json").readText())
        var encodeCalls = 0
        val coordinator = QuestionSearchCoordinator(index) { query ->
            encodeCalls++
            requireNotNull(vectors[query]) { "Missing real query embedding: $query" }
        }
        val resolutions = SensorRagEvidence.queries.map(coordinator::search)
        val policy = GasRiskPolicy.fromDocuments(raw, File(app, "src/main/assets/knowledge/gas-monitoring-policy-v1.json").readText())
        val evidence = SensorRagEvidence.select(SensorTrialInput().assess(policy, 1000), resolutions)
        val report = JSONObject().put("queries", JSONArray(resolutions.map { r ->
            JSONObject().put("question", r.question).put("status", r.status).put("method", r.method)
                .put("sources", JSONArray(r.sources.map { "${it.chunk.documentId}:${it.chunk.pageNumber}" }))
        })).put("missing", JSONArray(evidence.missing)).put("encodeCalls", encodeCalls)
        File(app, "build/reports/fieldguard/sensor-rag").apply { mkdirs() }.resolve("retrieval.json").writeText(report.toString(2))
        assertTrue(report.toString(2), evidence.missing.isEmpty())
        assertTrue("Actual semantic encoder query path must be exercised", encodeCalls > 0)
    }
}
