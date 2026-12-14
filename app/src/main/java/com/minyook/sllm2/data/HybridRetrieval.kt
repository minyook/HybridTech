/* 소스 안내
 * 직접 응답 선택기와 어휘/768차원 의미 순위를 결합한다. 주제 선택 메뉴 없이 출처·검색 상태·일반 설명 주제를 반환한다.
 */
package com.minyook.sllm2.data

import org.json.JSONObject
import kotlin.math.ln
import kotlin.math.sqrt

/** 이전 대화 기록의 선택 메타데이터 읽기 호환용. 새 답변에는 주제 선택지를 생성하지 않는다. */
data class SearchSuggestion(val label: String, val question: String)
data class SearchResolution(val question: String, val sources: List<RetrievedChunk> = emptyList(), val status: String = "unconfirmed", val message: String = "질문에 직접 답할 근거를 아직 확인하지 못했어요. 궁금한 대상과 알고 싶은 내용을 함께 알려 주세요.", val suggestions: List<SearchSuggestion> = emptyList(), val semantic: Boolean = false, val method: String = "", val searchComplete: Boolean = false, val generalQuestion: String? = null, val answerBody: String? = null, val requirements: List<DocumentRequirement> = emptyList())
data class DocumentRequirement(val question: String, val sources: List<RetrievedChunk>, val answerBody: String?, val direct: Boolean = false)

internal fun SearchResolution.hasCompleteDirectEvidence(): Boolean =
    status == "answered" && generalQuestion == null && sources.isNotEmpty() &&
        (method in setOf("heading", "title-semantic") || (searchComplete && !answerBody.isNullOrBlank()))
private data class SemanticPassage(
    val chunk: KnowledgeChunk,
    val section: String,
    val text: String,
    val units: List<EvidencePassage>,
    val searchText: String,
    val vector: FloatArray,
) {
    val documentId get() = chunk.documentId
    val page get() = chunk.pageNumber
    val chunkIndex get() = chunk.chunkIndex
}
/**
 * 원문 문단의 어휘 점수와 사전 계산된 768차원 의미 벡터의 순위를 결합하는 검색 엔진.
 * Coordinator가 질문 벡터를 공급하며 이 클래스는 모델을 직접 실행하지 않는다.
 * 명시한 단일 가스·장비·정확한 절 제목은 전용 선택기로 처리하고, 일반 후보는 dense/sparse 순위를
 * 결합해 재검토한다. 인덱스의 문서 본문이 현재 ObjectBox 원문과 일치하는 항목만 출처로 허용한다.
 * 선택한 문단과 결과 상태를 SearchResolution으로 반환한다. 후보가 비슷해도 주제 선택 메뉴를 만들지 않으며
 * 직접 근거를 확정하지 못한 구체적인 질문은 일반 설명 경로에 원문 그대로 전달한다.
 */
internal class HybridRetrieval(
    private val chunks: List<KnowledgeChunk>,
    json: String,
    private val lexical: FocusedRetriever = FocusedRetriever(chunks),
) {
    private val passageCount: Int
    private val passages: List<SemanticPassage>

    init {
        val root = JSONObject(json)
        require(root.getInt("dimensions") == 768 && root.getString("modelRevision") == "5090578d9565bb06545b4552f76e6bc2c93e4a66")
        val rows = root.getJSONArray("passages")
        passageCount = rows.length()
        val chunksByAddress = chunks.groupBy { Triple(it.documentId, it.pageNumber, it.chunkIndex) }
        passages = (0 until passageCount).mapNotNull { index ->
            val row = rows.getJSONObject(index)
            val address = Triple(row.getString("documentId"), row.getInt("page"), row.getInt("chunkIndex"))
            val sourceBody = row.getString("sourceBody")
            val chunk = chunksByAddress[address]?.firstOrNull { it.body == sourceBody } ?: return@mapNotNull null
            val vector = row.getJSONArray("vector")
            val units = row.getJSONArray("units")
            SemanticPassage(
                chunk = chunk,
                section = row.getString("section"),
                text = row.getString("text"),
                units = List(units.length()) { position ->
                    val unit = units.getJSONObject(position)
                    EvidencePassage(unit.getString("text"), unit.getString("section"), 10000 + unit.getInt("order"), unit.optInt("group", position))
                },
                searchText = row.getString("searchText"),
                vector = FloatArray(vector.length()) { vector.getDouble(it).toFloat() },
            )
        }
    }
    private val equipment = EquipmentOverview(chunks)
    private val equipmentDetail = EquipmentDetailAnswer(chunks)
    private val gasDescription by lazy { GasDescriptionAnswer(chunks) }
    private val measurementTiming by lazy { MeasurementTimingAnswer(chunks) }
    private val passageTexts = passages.map{EvidenceLanguage.aliases(it.searchText)}
    private val pageUnits = chunks.associate{it.id to FocusedEvidence.units(it)}
    private val pageTexts = chunks.associate{it.id to EvidenceLanguage.aliases(it.body)}
    private val pageTitles = chunks.associate{it.id to EvidenceLanguage.aliases(FocusedEvidence.pageBody(it).substringBefore('▶').substringBefore('•').substringBefore("산업안전보건기준").take(160))}
    private val sectionKeys=passages.map{it.section}.plus(pageUnits.values.flatten().map{it.section}).distinct().associateWith{EvidenceLanguage.compact(it)}
    private val caseText=passages.map{Regex("사망\\s*\\d+명|\\[답변|┃사례").containsMatchIn(it.text)}
    private val caseBody=passages.map{Regex("┃사례|확인\\s*부탁|문의드립니다|\\[답변").containsMatchIn(it.chunk.body)}
    private val prefaces=passages.map{it.units.size<=2&&Regex("다음.*조치.*하여야").containsMatchIn(it.text)&&!Regex("유지할|착용|지급|설치할|측정하고").containsMatchIn(it.text)}
    private val coverForms = passages.map { FocusedEvidence.isCoverForm(it.chunk) }
    private val tokenFrequency = java.util.concurrent.ConcurrentHashMap<String,Int>()
    private val specification = Regex("방수|IP\\s*등급|배터리|전압|볼트|가격|구매|무게|제조사|모델명|충전|유효기간|유효\\s*기간",RegexOption.IGNORE_CASE)
    private val documentNames = chunks.groupBy { it.documentId }.mapValues { (_, pages) ->
        val first = pages.first()
        listOf(first.documentTitle, first.sourceKind, first.documentTitle.substringAfterLast(' '))
            .filter { it.length >= 3 }.distinct()
    }
    private data class Candidate(val p:SemanticPassage,val dense:Double,val lex:Double,var fused:Double=0.0)
    private fun completeScope(p:SemanticPassage,chunk:KnowledgeChunk):List<EvidencePassage>{
        val units=pageUnits.getValue(chunk.id);val first=units.indexOfFirst{it.section==p.section};val previous=units.getOrNull(first-1)
        val topic=previous?.text?.let{Regex("^\\(([^)]+)\\)").find(it)?.groupValues?.get(1)}
        return if(previous!=null&&topic!=null&&EvidenceLanguage.compact(topic) in EvidenceLanguage.compact(p.section))listOf(previous.copy(section=p.section))+p.units else p.units
    }
    fun resolve(question:String,vector:FloatArray?,review:Boolean=false,fastOnly:Boolean=false):SearchResolution {
        val result = resolveInternal(question, vector, review, fastOnly)
        return result.copy(sources = SmartIntersectionEvidence.select(question, result.sources, chunks))
    }

    private fun resolveInternal(question:String,vector:FloatArray?,review:Boolean=false,fastOnly:Boolean=false):SearchResolution {
        var result=SearchResolution(question,semantic=vector!=null)
        val compactQuestion = EvidenceLanguage.compact(question)
        val requestedDocuments = documentNames.filterValues { names -> names.any { EvidenceLanguage.compact(it) in compactQuestion } }.keys.takeIf { it.isNotEmpty() }
        val contentQuestion = requestedDocuments?.flatMap { documentNames.getValue(it) }?.sortedByDescending(String::length)
            ?.fold(question) { text, name ->
                text.replace(Regex(Regex.escape(name) + """\s*(?:에서|에|의)?\s*(?:나와\s*있는|있는|나온)?"""), " ")
            }?.trim()?.takeIf(String::isNotBlank) ?: question
        fun inScope(chunk: KnowledgeChunk) = requestedDocuments == null || chunk.documentId in requestedDocuments
        if(Regex("(?:우리|현재|지금).*(?:승인|허가).*(?:됐|되었|받았|완료|상태)").containsMatchIn(question))return result.copy(status="live-state",message="현재 현장의 승인 상태는 문서로 확인할 수 없어요. 작업 전 점검 화면에서 요청과 감독관 승인 상태를 확인해 주세요.")
        val parts=FocusedRetriever.aspects(question).take(8)
        val sharedGas=parts.size>1&&parts.dropLast(1).all{Regex("^(산소|유해가스|일산화탄소|이산화탄소|황화수소)$").matches(EvidenceLanguage.compact(it))}&&EvidenceLanguage.terms(parts.last()).any{it in setOf("측정","농도","기준")}
        if(!review&&!fastOnly&&parts.size>1&&!sharedGas){
            val each=parts.map{resolve(it,null)};val found=each.filter{it.status=="answered"};val missing=each.filter{it.status!="answered"}
            if(found.isNotEmpty()&&missing.isNotEmpty())return result.copy(status="partial",sources=found.flatMap{it.sources}.groupBy{it.chunk.id}.values.map{group->group.first().copy(evidence=group.flatMap{FocusedEvidence.selected(it)}.distinctBy{it.text})},message="질문 중 ‘${missing.joinToString(" / "){it.question}}’ 부분은 아직 직접 근거를 확인하지 못했어요. 이 부분에서 궁금한 대상이나 조건을 더 알려 주세요.")
        }
        val tokenQuestion=if(review)contentQuestion.replace(Regex("(?<=[가-힣])(?:과|와)\\s+")," ") else contentQuestion
        val tokens=EvidenceLanguage.terms(tokenQuestion).filterNot{Regex("^(그거|그건|그것|그러면|그럼|후속|질문)").containsMatchIn(it)}
        val checklistOverview = requestedDocuments != null &&
            requestedDocuments.all { id -> chunks.first { it.documentId == id }.sourceKind.contains("점검표") } &&
            Regex("확인사항|준수사항|점검사항|항목|내용|목록").containsMatchIn(contentQuestion) &&
            tokens.all { it in EvidenceLanguage.generic || it in setOf("항목", "내용", "목록", "준수사항", "점검사항") }
        if (checklistOverview) {
            val contents = chunks.filter { inScope(it) && !FocusedEvidence.isCoverForm(it) }
                .sortedWith(compareBy(KnowledgeChunk::documentId, KnowledgeChunk::pageNumber, KnowledgeChunk::chunkIndex))
                .map { RetrievedChunk(it, 1.0, pageUnits.getValue(it.id)) }
            if (contents.isNotEmpty()) return result.copy(
                sources = contents, status = "answered", message = "", method = "document-contents",
                searchComplete = true, answerBody = FocusedEvidence.format(contents),
            )
        }
        measurementTiming.resolve(question)?.let { return it }
        gasDescription.resolve(question)?.let { return it }
        equipmentDetail.resolve(question)?.let { return it }
        equipment.resolve(question)?.let { return it }
        val sources=if(fastOnly)emptyList() else lexical.retrieve(contentQuestion,splitQuestion=!review,documentIds=requestedDocuments)
        val unknown=specification.findAll(question).map{it.value}.distinct().filter{s->chunks.none{inScope(it) && EvidenceLanguage.compact(s) in EvidenceLanguage.compact(it.body)}}.toList()
        val vague=tokens.size<=1&&tokens.none{it !in EvidenceLanguage.generic}
        val heading=EvidenceLanguage.compact(question.replace(Regex("(?:에\\s*대해|관련|내용|알려줘|알려주세요|설명해줘|설명해주세요|정리해줘|주세요|좀|\\?)"),""))
        val exact=passages.filter{inScope(it.chunk)&&heading.isNotBlank()&&sectionKeys.getValue(it.section)==heading}
        if(unknown.isEmpty()&&exact.isNotEmpty()&&exact.map{it.documentId to it.page}.distinct().size<=2){
            val selected = exact.groupBy { Triple(it.documentId, it.page, it.chunkIndex) }.values.map { matches ->
                val chunk = matches.first().chunk
                val evidence = matches.flatMap { completeScope(it, chunk) }.distinctBy { it.section to it.text }
                RetrievedChunk(chunk, 1.0, evidence)
            }
            return result.copy(status = "answered", message = "", semantic = false, method = "heading", sources = selected)
        }
        if(vector==null||vector.size!=768||vector.any{!it.isFinite()}){
            if(sources.isNotEmpty()&&unknown.isEmpty()&&!vague)return result.copy(sources=sources,status="answered",message="",semantic=false,method="lexical")
            return result.copy(status=if(vague)"clarify" else "unconfirmed",message=if(vague)"어떤 대상의 방법이나 조건이 궁금한가요? 대상과 궁금한 점을 함께 알려 주세요." else result.message,semantic=false)
        }
        val texts=passageTexts
        val frequencies=tokens.associateWith{t->tokenFrequency.computeIfAbsent(t){texts.count{t in it}}}
        val wantsCase=Regex("사례|사고사례|질의|해석").containsMatchIn(question)
        val wantsCaseBody=wantsCase||Regex("해당\\s*여부").containsMatchIn(question)
        val wantsForm = FocusedEvidence.asksForForm(question)
        val candidates=passages.mapIndexedNotNull{index,p->
            if (!inScope(p.chunk) || (coverForms[index] && !wantsForm)) return@mapIndexedNotNull null
            var dense=p.vector.indices.sumOf{i->p.vector[i].toDouble()*vector[i]}
            if(caseText[index]&&!wantsCase)dense-=.035
            if(p.text.length<40)dense-=.025
            if(review&&!wantsCaseBody){
                if(caseBody[index])dense-=.13
                // A repeated introductory sentence is not the requested procedure.
                if(prefaces[index])dense-=.18
            }
            val text=texts[index]
            val lex=tokens.sumOf{t->if(t in text)ln(1+passages.size.toDouble()/(1+frequencies.getValue(t)))*(if(t in EvidenceLanguage.generic).2 else 1.0) else 0.0}/sqrt(1+p.text.length/500.0)
            Candidate(p,dense,lex)
        }
        val dense=candidates.sortedByDescending{it.dense};val sparse=candidates.filter{it.lex>0}.sortedByDescending{it.lex}
        dense.take(30).forEachIndexed{i,c->c.fused+=1.0/(21+i)};sparse.take(30).forEachIndexed{i,c->c.fused+=1.0/(21+i)}
        val fused=candidates.filter{it.dense>=(dense.firstOrNull()?.dense?:0.0)-.075}.sortedByDescending{it.fused}
        val lead=dense.firstOrNull();val gap=if(lead!=null)lead.dense-(dense.firstOrNull{it.p.page!=lead.p.page||it.p.documentId!=lead.p.documentId}?.dense?:lead.dense) else 0.0
        val top=if(lead!=null&&lead.dense>=.40&&gap>=(if(lead.dense>=.5).04 else .06))lead else fused.firstOrNull()
        val semanticClear=top!=null&&top.dense>=.40&&dense.indexOf(top)<5&&top.dense-(dense.firstOrNull{it.p.page!=top.p.page||it.p.documentId!=top.p.documentId}?.dense?:top.dense)>=(if(top.dense>=.5).04 else .06)
        if(review){
            result=result.copy(searchComplete=true,method="reviewed-semantic")
            if(passages.isEmpty()||passages.size!=passageCount)return result.copy(status="search-error",searchComplete=false,message="현재 문서와 검색 인덱스를 함께 확인하지 못했어요. 문서를 준비한 뒤 다시 질문해 주세요.",suggestions=emptyList())
            if(vague)return result.copy(status="clarify",message="궁금한 대상과 내용을 알려 주세요.")
            if(unknown.isNotEmpty() || (sources.isEmpty()&&(lead?.dense?:0.0)<.40))return result.copy(status="no-evidence",message="제공 문서 전체 검색에서 질문에 직접 답할 근거를 확인하지 못했어요.",suggestions=emptyList(),generalQuestion=question)
            val attributes=tokens.filter{it in setOf("방법","시기","자격","직무","절차")}
            val titled=if(attributes.isEmpty()||tokens.count{it !in EvidenceLanguage.generic}<1)emptyList() else chunks.filter{c->
                val title=pageTitles.getValue(c.id)
                inScope(c)&&attributes.all{it in title}&&tokens.all{it in title}&&candidates.any{it.p.documentId==c.documentId&&it.p.page==c.pageNumber&&it.dense>=.35}
            }
            if(titled.size==1)return result.copy(status="answered",sources=completeSafety(titled.map{RetrievedChunk(it,1.0,pageUnits.getValue(it.id))},question),message="",suggestions=emptyList(),method="title-semantic")
            // Rare source anchors can disambiguate a specialist term that the
            // embedding model underweights. Require source coverage plus an
            // independently computed semantic score; never accept token overlap alone.
            val relationWords=setOf("역할","요건","기능","조건","배치","대상","준비","설치","사용","관리","원리","설명","목적")
            val anchors=tokens.filter{it !in EvidenceLanguage.generic&&it !in relationWords&&pageTexts.values.count{text->it in text} in 1..4}
            val anchorCandidates=if(anchors.isEmpty())emptyList() else chunks.filter{c->
                val text=pageTexts.getValue(c.id)
                val covered=anchors.count{it in text}
                inScope(c)&&covered>=minOf(2,anchors.size)&&covered.toDouble()/anchors.size>=.75&&tokens.count{it in text}>=minOf(3,tokens.size)&&candidates.any{it.p.documentId==c.documentId&&it.p.page==c.pageNumber&&it.dense>=.30}
            }
            val anchored=sources.isNotEmpty()&&anchors.isNotEmpty()&&sources.any{s->
                val text=EvidenceLanguage.aliases(s.chunk.body)
                val covered=anchors.count{it in text}
                val support=candidates.filter{it.p.documentId==s.chunk.documentId&&it.p.page==s.chunk.pageNumber}.maxOfOrNull{it.dense}?:0.0
                covered>=minOf(2,anchors.size)&&covered.toDouble()/anchors.size>=.75&&support>=.30
            }
            if(!semanticClear){
                if(anchorCandidates.size==1)return result.copy(status="answered",sources=completeSafety(anchorCandidates.map{RetrievedChunk(it,1.0,pageUnits.getValue(it.id))},question),message="",suggestions=emptyList(),method="unique-source-anchor-semantic")
                val agreement=sources.isNotEmpty()&&dense.take(5).any{c->c.dense>=.40&&sources.any{it.chunk.documentId==c.p.documentId&&it.chunk.pageNumber==c.p.page}}
                if((agreement||anchored)&&!vague)return result.copy(status="answered",sources=completeSafety(sources,question),message="",suggestions=emptyList(),method=if(anchored)"source-anchor-semantic" else "lexical-semantic-agreement")
                // 후보가 비슷하다는 이유로 주제 선택을 요구하지 않는다. 근거 선택 기준은 유지하고,
                // 문서로 확정하지 못한 원래 질문을 일반 설명 경로에 그대로 전달한다.
                return result.copy(status="no-evidence",message="질문에 직접 답할 문서 근거를 확정하지 못했어요.",generalQuestion=question)
            }
        }else{
            if(vague)return result.copy(status="clarify",message="궁금한 대상과 내용을 알려 주세요.")
            if(unknown.isNotEmpty())return result.copy(message="관련 주제는 찾았지만 요청한 ‘${unknown.joinToString("·")}’ 정보는 현재 문서 근거로 확인하지 못했어요.")
        }
        if(sources.isEmpty()&&!semanticClear)return result.copy(status="clarify",message="궁금한 대상과 내용을 알려 주세요.")
        if(sources.isNotEmpty()&&!review)return result.copy(sources=sources,status="answered",message="",suggestions=emptyList())
        if(top==null)return result
        val p=top.p;val chunk=p.chunk
        val units=pageUnits.getValue(chunk.id)
        val selected=completeScope(p,chunk)
        val context=units.filter{(it.section==p.section||Regex("반드시|금지|없다면").containsMatchIn(it.text))&&EvidenceLanguage.compact(it.text) !in EvidenceLanguage.compact(p.text)}
        val evidence=listOf(RetrievedChunk(chunk,top.fused,selected+context))
        return result.copy(sources=if(review)completeSafety(evidence,question) else evidence,status="answered",message="",suggestions=emptyList())
    }

    /** Additional evidence is searched in the same topic and kept with its complete safety scope. */
    fun additional(question: String, vector: FloatArray, seenAnswers: List<String>): List<RetrievedChunk> {
        val seen = seenAnswers.joinToString(" ") { EvidenceLanguage.compact(it) }
        val terms = EvidenceLanguage.terms(question)
        val anchors = terms.filter { it !in EvidenceLanguage.generic }
        val attributes = terms.filter { it in setOf("시기", "자격", "직무", "주의사항") }
        if (anchors.isEmpty()) return emptyList() // An unscoped 'more' must not pull unrelated safety procedures.
        val ranked = passages.mapIndexedNotNull { position, p ->
            val text = EvidenceLanguage.aliases(p.section + " " + p.text)
            val pageTitle = pageTitles[p.chunk.id].orEmpty()
            if (attributes.any { it !in text && it !in pageTitle }) return@mapIndexedNotNull null
            if (anchors.none { it in text } || caseBody[position] || prefaces[position]) return@mapIndexedNotNull null
            val score = vector.indices.sumOf { vector[it].toDouble() * p.vector[it] }
            if (score < .40) null else p to score
        }.sortedByDescending { it.second }
        val best = ranked.firstOrNull()?.second ?: return emptyList()
        val candidates = ranked.filter { it.second >= best - .06 }.mapNotNull { (p, score) ->
            val chunk = p.chunk
            val source = completeSafety(listOf(RetrievedChunk(chunk, score, completeScope(p, chunk))), question)
            if (source.flatMap { FocusedEvidence.selected(it) }.none { EvidenceLanguage.compact(it.text).let { key -> key.isNotBlank() && key !in seen } }) null else source
        }.take(2).flatten()
        return candidates.groupBy { it.chunk.id }.values.map { group -> group.first().copy(evidence = group.flatMap { FocusedEvidence.selected(it) }.distinctBy { it.text }) }
    }

    private fun completeSafety(sources:List<RetrievedChunk>,question:String):List<RetrievedChunk> {
        fun procedure(c:KnowledgeChunk)=Regex("^순\\s*서\\s*실\\s*시\\s*방\\s*법").containsMatchIn(FocusedEvidence.pageBody(c))
        val complete=sources.toMutableList()
        for(source in sources.filter{procedure(it.chunk)}){
            val topic=EvidenceLanguage.vocabulary.filter{it !in EvidenceLanguage.generic&&it.length>=3&&it in EvidenceLanguage.aliases(source.chunk.body)}
            val adjacent=chunks.filter{it.documentId==source.chunk.documentId&&kotlin.math.abs(it.pageNumber-source.chunk.pageNumber)==1&&procedure(it)&&topic.any{t->t in EvidenceLanguage.aliases(it.body)}}
            for(chunk in adjacent)if(complete.none{it.chunk.id==chunk.id})complete.add(RetrievedChunk(chunk,source.score,pageUnits.getValue(chunk.id)))
        }
        return complete.map{source->
        val units=pageUnits.getValue(source.chunk.id)
        if(Regex("^순\\s*서\\s*실\\s*시\\s*방\\s*법").containsMatchIn(FocusedEvidence.pageBody(source.chunk)))source.copy(evidence=units)
        else {
            val initial=FocusedEvidence.selected(source)
            // "방법" can refer to a check/preparation as well as the measured
            // procedure; it is not a sufficiently specific section constraint.
            val attributes=EvidenceLanguage.terms(question).filter{it in setOf("시기","자격","직무","주의사항")}
            val requestedScopes=units.filter{unit->attributes.any{it in EvidenceLanguage.compact(unit.section)}}
            val scopeCovered=initial.any{unit->attributes.any{it in EvidenceLanguage.compact(unit.section)}}
            val selected=if(requestedScopes.isNotEmpty()&&!scopeCovered)requestedScopes+initial.filter{Regex("반드시|금지|없다면").containsMatchIn(it.text)} else initial
            val text=selected.joinToString(" "){it.section+" "+it.text}
            val normalizedText=EvidenceLanguage.aliases(text)
            val entities=EvidenceLanguage.vocabulary.filter{it.length>=3&&it !in EvidenceLanguage.generic&&it in normalizedText}
            val guards=units.filter{Regex("^다만|^이 경우|^그 밖|^또한|^그러나").containsMatchIn(it.text)&&entities.any{e->e in EvidenceLanguage.aliases(it.text)}}
            val groups=guards.map{it.group}.toSet()
            // A queried condition must not disappear just because another
            // section scored higher. Add its original local action/condition.
            val missing=EvidenceLanguage.terms(question).filter{it !in EvidenceLanguage.generic&&pageTexts.values.count{body->it in body} in 1..4&&it in pageTexts.getValue(source.chunk.id)&&it !in normalizedText}
            val requested=units.filter{unit->missing.any{it in EvidenceLanguage.aliases(unit.text)}}
            val requestedGroups=requested.map{it.group}.toSet()
            source.copy(evidence=(selected+units.filter{it.group in groups||it.group in requestedGroups}).distinctBy{EvidenceLanguage.compact(it.text)}.sortedBy { it.order })
        }
    }
    }
    companion object {
        fun contextualQuestion(question:String,previous:String=""):String {
            val value=question.trim()
            if(previous.isBlank()||previous.length>500||!Regex("^(?:그거|그건|그것|그러면|그럼|이 경우|그 경우)").containsMatchIn(value))return value
            val subjects=EvidenceLanguage.terms(value).filter{it !in EvidenceLanguage.generic&&!Regex("^(그거|그건|그것|그러면|그럼|경우)").containsMatchIn(it)}
            return if(subjects.size>1)value else "$previous\n후속 질문: $value"
        }
    }
}
