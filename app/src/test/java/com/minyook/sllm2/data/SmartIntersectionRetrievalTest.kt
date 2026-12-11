package com.minyook.sllm2.data

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.security.MessageDigest

class SmartIntersectionRetrievalTest {
    private val assets = File("src/main/assets").takeIf { it.exists() } ?: File("app/src/main/assets")
    private val root = JSONObject(File(assets,"knowledge/seed_chunks_v1.json").readText())
    private val chunks = root.getJSONArray("chunks").let { rows -> List(rows.length()) { i ->
        val c = rows.getJSONObject(i)
        KnowledgeChunk(id=i+1L, documentId=c.getString("documentId"), documentTitle=c.getString("documentTitle"),
            sourceKind=c.getString("sourceKind"), pageNumber=c.getInt("pageNumber"),chunkIndex=c.getInt("chunkIndex"),
            heading=c.getString("heading"),body=c.getString("body"))
    } }

    @Test fun realEmbeddingsFindSisEvidenceWithoutReplacingTheSafetyDocuments() {
        assertEquals(87,chunks.count { it.documentId != SmartIntersectionDocument.ID })
        assertEquals(9,chunks.count { it.documentId == SmartIntersectionDocument.ID })
        val json = File(assets,"knowledge/semantic-index-v1.json").readText()
        val index = HybridRetrieval(chunks,json)
        val vectors = JSONObject(requireNotNull(javaClass.classLoader!!.getResource("sis-query-vectors.json")).readText()).getJSONArray("queries")
        val pages = listOf(1,6,6,7,5,8,9,2,2)
        val required = listOf(
            listOf("교통량","차종","대기행렬"), listOf("4.5m"), listOf("3일"),
            listOf("2년","25%","4년"), listOf("최상급","95%","80%"),
            listOf("1시간","통과하지 못한"), listOf("1초","시간동기화"),
            listOf("미검지","과검지"), listOf("필수","선택"),
        )
        val results = mutableListOf<String>()
        for(i in 0 until vectors.length()) {
            val row=vectors.getJSONObject(i)
            val vector=row.getJSONArray("vector").let { v -> FloatArray(v.length()) { v.getDouble(it).toFloat() } }
            val result=QuestionSearchCoordinator(index) { vector }.search(row.getString("question"))
            results += "${row.getString("question")}: ${result.status} / ${result.sources.map { it.chunk.documentId to it.chunk.pageNumber }}"
            if (i==9) {
                assertEquals(results.joinToString("\n"),"no-evidence",result.status)
                assertTrue(result.sources.isEmpty())
            } else {
                assertEquals(results.joinToString("\n"),"answered",result.status)
                assertTrue(results.joinToString("\n"),result.sources.any { it.chunk.documentId==SmartIntersectionDocument.ID && it.chunk.pageNumber==pages[i] })
                val body = EvidenceLanguage.compact(DocumentAnswerPlan.create(row.getString("question"), result).body)
                for(term in required[i]) assertTrue("${row.getString("question")}: missing $term; answer=$body",EvidenceLanguage.compact(term) in body)
                if (i==1) {
                    assertFalse("Camera height must not include unrelated evaluation sample sizes",body.contains("600대"))
                    assertFalse(result.sources.any { it.chunk.documentId==SmartIntersectionDocument.ID && it.chunk.pageNumber==7 })
                }
            }
        }
    }

    @Test fun sourcePagesAndEvidenceAreBoundToTheConvertedPdfEdition() {
        val source=requireNotNull(SourcePdfCatalog.find(SmartIntersectionDocument.ID))
        val digest=MessageDigest.getInstance("SHA-256").digest(File(assets,"source-pdfs/${source.fileName}").readBytes())
            .joinToString("") { "%02x".format(it) }
        assertEquals(digest,source.sha256)
        assertEquals(8,source.pageIndex(9))
        assertNull(source.pageIndex(10))
        for(chunk in chunks.filter { it.documentId==SmartIntersectionDocument.ID }) {
            assertFalse(FocusedEvidence.units(chunk).isEmpty())
            assertNull(SmartIntersectionDocument.units(chunk.copy(body=chunk.body+"changed")))
        }
    }

    @Test fun percentagesInTrafficQuestionsDoNotBecomeGasConcentrationQueries() {
        val question=EvidenceLanguage.aliases("스마트교차로 정확도는 몇 퍼센트인가요?")
        assertFalse(question.contains("농도"))
        assertEquals(EvidenceLanguage.aliases("SIS 기준"),EvidenceLanguage.aliases("스마트교차로 시스템 기준"))
    }
}
