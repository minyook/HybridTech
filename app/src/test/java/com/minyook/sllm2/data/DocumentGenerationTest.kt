package com.minyook.sllm2.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DocumentGenerationTest {
    @Test fun anIntroductorySentenceCannotReplaceTheDocumentedProcedure() {
        val body = "이상 징후를 발견하면 담당 부서에 연락하십시오.\n표시등 상태를 확인할 수 없거나 보호장비가 없다면 외부에서 기다리십시오."
        val plan = DocumentAnswerPlan(
            "설비 이상 시 조치 절차", body,
            listOf(PlannedPassage("e1-0", 1L, body, "설비 이상 시 조치 절차")), emptyList(),
        )
        assertNull(DocumentGeneration.accept("설비 이상 시 조치 절차를 엄격히 준수해야 합니다.", plan, false))
        assertEquals(body, DocumentGeneration.accept(body, plan, false))
    }

    @Test fun aQualificationListCannotOmitTheMandatoryPracticalCompetence() {
        val body = "장비 조작과 결과의 올바른 해석을 할 수 있는 사람이 반드시 수행하여야 합니다.\n① 현장 담당자\n② 지정 시험 기관"
        val source = RetrievedChunk(KnowledgeChunk(id = 1, body = body), 1.0)
        val plan = DocumentAnswerPlan.create("측정 담당자의 자격을 자세히 설명해줘", listOf(source))
        assertNull(DocumentGeneration.accept("현장 담당자와 지정 시험 기관입니다.", plan, false))
    }

    @Test fun streamingPublishesCompletedSourceBackedStatementsBeforeTheWholeAnswerIsReady() {
        val first = "전원을 연결한 뒤 표시등을 확인합니다."
        val second = "이상 소음이 계속되면 시험을 중단합니다."
        val plan = DocumentAnswerPlan(
            "표시등 확인 순서와 이상 소음이 있을 때의 조치를 설명해줘.", "",
            listOf(
                PlannedPassage("e1-0", 1L, "전원을 연결한 뒤 표시등을 확인", "전원 점검"),
                PlannedPassage("e1-1", 1L, second, "이상 소음"),
            ), emptyList(),
        )
        val preview = DocumentGeneration.StreamingPreview(plan)
        assertNull(preview.next(first.dropLast(1)))
        assertEquals(first, preview.next("$first 이상 소음이 계속되면"))
        assertNull(preview.next("$first 이상 소음이 계속되면 시험을"))
        assertNull(preview.next("$first 시험을 중단합니다."))
        assertEquals("$first $second", preview.next("$first $second 다음"))
    }

    @Test fun numberedStreamingPreservesQuantitiesConditionsAndOrder() {
        val first = "1. 표시등이 꺼져 있으면 점검을 중단합니다."
        val second = "2. 시험 장비의 대기 시간은 10분 이상입니다."
        val plan = DocumentAnswerPlan(
            "점검 항목 2개를 각 항목 한 문장으로 써줘", "$first\n$second",
            listOf(PlannedPassage("e1-0", 1L, first, "점검"), PlannedPassage("e1-1", 1L, second, "점검")),
            emptyList(), directAnswer = true,
        )
        val preview = DocumentGeneration.StreamingPreview(plan)
        assertNull(preview.next(first.replace("꺼져 있으면", "켜져 있으면")))
        assertEquals(first, preview.next(first))
        assertNull(preview.next("$first\n${second.replace("이상", "이하")}"))
        assertNull(preview.next("$first\n${second.replace("2.", "3.")}"))
        assertEquals("$first\n$second", preview.next("$first\n$second"))
        assertNull(preview.next("$first\n$second"))
        val spacedSource = plan.copy(evidence = plan.evidence.map { it.copy(text = it.text.replace("10분", "10 분")) })
        assertEquals("$first\n$second", DocumentGeneration.StreamingPreview(spacedSource).next("$first\n$second"))
        assertNull(DocumentGeneration.StreamingPreview(spacedSource).next("$first\n${second.replace("이상", "이하")}"))
    }

    @Test fun anIncompleteAuthoritativeListFallsBackToTheSource() {
        val list = "① 현장 담당자\n② 지정 시험 기관\n③ 지정 검사 기관"
        val source = RetrievedChunk(KnowledgeChunk(id = 1, body = list), 1.0)
        val question = "담당자 자격을 자세히 설명해줘"
        val result = SearchResolution(question, listOf(source), status = "answered", requirements = listOf(
            DocumentRequirement("담당자 자격", listOf(source), null, direct = true),
        ))
        val plan = DocumentAnswerPlan.create(question, result)
        assertNull(DocumentGeneration.accept("현장 담당자와 지정 시험 기관입니다.", plan, limitReached = false))
        val complete = "현장 담당자, 지정 시험 기관, 지정 검사 기관입니다."
        assertEquals(complete, DocumentGeneration.accept(complete, plan, limitReached = false))
    }

    @Test fun missingSupportedRequirementIsRestoredFromItsOwnSource() {
        val wait = "장비를 켠 뒤 전원 표시등을 먼저 확인합니다."
        val noise = "이상 소음이 계속되면 장비 사용을 중단합니다."
        val first = RetrievedChunk(KnowledgeChunk(id = 1, body = wait), 1.0)
        val second = RetrievedChunk(KnowledgeChunk(id = 2, body = noise), 1.0)
        val question = "전원 점검 순서 그리고 이상 소음 발생 시 조치"
        val result = SearchResolution(question, listOf(first, second), status = "answered", requirements = listOf(
            DocumentRequirement("전원 점검 순서", listOf(first), null),
            DocumentRequirement("이상 소음 발생 시 조치", listOf(second), null),
        ))
        val plan = DocumentAnswerPlan.create(question, result)
        assertTrue(plan.generationContext().contains("이상 소음 발생 시 조치 → 근거 2"))
        val repaired = DocumentGeneration.accept(wait, plan, limitReached = false).orEmpty()
        assertTrue(repaired.startsWith(wait))
        assertTrue(repaired.contains("**이상 소음 발생 시 조치**"))
        assertTrue(repaired.contains(noise))
        assertEquals("$wait\n$noise", DocumentGeneration.accept("$wait\n$noise", plan, limitReached = false))
    }

    @Test fun numberedAnswerMustBeCompleteAndPreserveReviewedConditions() {
        val body = """
            1. 공기 상태가 확인되지 않으면 작업 재개를 보류합니다.
            2. 환기설비가 정상 작동하는지 확인합니다.
        """.trimIndent()
        val plan = DocumentAnswerPlan(
            "점검 항목 2개를 각 항목 한 문장으로 써줘",
            body, listOf(PlannedPassage("e1", 1, body, "점검")), emptyList(), directAnswer = true,
        )
        assertEquals(body, DocumentGeneration.accept(body, plan, limitReached = false))
        assertNull(DocumentGeneration.accept(body, plan, limitReached = true))
        assertNull(DocumentGeneration.accept(body.substringBefore('\n'), plan, limitReached = false))
        assertNull(DocumentGeneration.accept(body.replace("2.", "1."), plan, limitReached = false))
        assertNull(DocumentGeneration.accept(body.replace("정상 작동하는지 확인합니다.", "정상입니다. 계속 확인합니다."), plan, limitReached = false))
        assertNull(DocumentGeneration.accept(body.replace("않으면 작업 재개를 보류합니다.", "않아도 작업 재개가 가능합니다."), plan, limitReached = false))
    }

    @Test fun numericClaimsMustMatchTheDocumentIncludingTheirQualifier() {
        val body = "시험 장비의 대기 시간은 10분 이상입니다."
        val plan = DocumentAnswerPlan(
            "시험 장비의 대기 시간은?",
            body, listOf(PlannedPassage("e1", 1, body, "대기 시간")), emptyList(),
        )
        assertEquals(body, DocumentGeneration.accept(body, plan, limitReached = false))
        for (unsupported in listOf("12분 이상", "10분 이하", "10분")) {
            assertNull(DocumentGeneration.accept(body.replace("10분 이상", unsupported), plan, limitReached = false))
        }
        val timingPlan = plan.copy(question = "작업 재개 전에 확인하나요?", body = "$body 작업 재개 전에 확인해야 합니다.",
            evidence = listOf(PlannedPassage("e1", 1, "$body 작업 재개 전에 확인해야 합니다.", "점검")))
        assertEquals("작업 재개 전에 확인해야 합니다.",
            DocumentGeneration.accept("작업 재개 전에 확인해야 합니다.", timingPlan, limitReached = false))
        assertNull(DocumentGeneration.accept("작업 재개 전에 확인해야 합니다. 작업 전·중·후에 확인합니다.",
            timingPlan, limitReached = false))
        assertNull(DocumentGeneration.accept("작업 재개 전에 확인해야 합니다. [e1-0]", timingPlan, limitReached = false))
        assertNull(DocumentGeneration.accept("문서 근거\n측정 시기 작업을 일시 중단했다가 다시 시작하기 전",
            timingPlan, limitReached = false))
        assertNull(DocumentGeneration.accept("작업 재개 전에 허가서 갱신 여부를 확인해야 합니다.",
            timingPlan, limitReached = false))
    }
}
