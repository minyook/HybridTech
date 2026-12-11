/* 소스 안내
 * 고정 EmbeddingGemma tokenizer.json의 BPE 병합·특수 토큰·UTF-8 fallback을 재현한다. SemanticEncoder의 ONNX 입력 토큰을 만든다.
 */
package com.minyook.sllm2.data

import com.google.gson.stream.JsonReader
import java.io.Reader
import java.io.StringReader

/** Exact BPE for the pinned EmbeddingGemma tokenizer. No Korean stemming or
 * approximation is used here. Parity is checked against Transformers.js. */
internal class SemanticTokenizer private constructor(tables: Tables) {
    constructor(json: String) : this(StringReader(json))
    constructor(input: Reader) : this(readTables(input))

    private val vocab = tables.vocab
    private val ranks = tables.ranks
    private val specials = tables.specials
    private val specialPattern = Regex(specials.keys.sortedByDescending{it.length}.joinToString("|"){Regex.escape(it)})
    fun encode(text: String): LongArray {
        require(text.length <= 2000) { "질문이 너무 길어요. 확인할 조건별로 나누어 주세요." }
        val ids = mutableListOf(2L)
        fun ordinary(text:String) {
            val word = text.replace(' ', '▁')
            val pieces = word.codePoints().toArray().map { String(Character.toChars(it)) }.toMutableList()
            while(pieces.size > 1) {
                var best = -1; var rank = Int.MAX_VALUE
                for(i in 0 until pieces.lastIndex) { val candidate = ranks[pieces[i] + "\u0000" + pieces[i+1]] ?: continue; if(candidate < rank) { best=i; rank=candidate } }
                if(best < 0) break
                pieces[best] = pieces[best] + pieces[best+1]; pieces.removeAt(best+1)
            }
            pieces.forEach { piece ->
                val id=vocab[piece]
                if(id!=null)ids.add(id.toLong())
                else piece.toByteArray(Charsets.UTF_8).forEach{byte->ids.add(requireNotNull(vocab["<0x%02X>".format(byte.toInt() and 255)]).toLong())}
            }
        }
        var offset=0
        for(match in specialPattern.findAll(text)) {ordinary(text.substring(offset,match.range.first));ids.add(specials.getValue(match.value).toLong());offset=match.range.last+1}
        ordinary(text.substring(offset));ids.add(1L)
        require(ids.size <= 256) { "질문이 길어 의미 검색을 생략했어요. 확인할 내용을 나누어 주세요." }
        return ids.toLongArray()
    }

    private class Tables(
        val vocab: Map<String, Int>,
        val ranks: Map<String, Int>,
        val specials: Map<String, Int>,
    )

    private companion object {
        fun readTables(input: Reader): Tables {
            val reader = JsonReader(input)
            val vocab = HashMap<String, Int>()
            val ranks = HashMap<String, Int>()
            val specials = HashMap<String, Int>()
            reader.beginObject()
            while (reader.hasNext()) {
                when (reader.nextName()) {
                    "model" -> {
                        reader.beginObject()
                        while (reader.hasNext()) {
                            when (reader.nextName()) {
                                "vocab" -> {
                                    reader.beginObject()
                                    while (reader.hasNext()) vocab[reader.nextName()] = reader.nextInt()
                                    reader.endObject()
                                }
                                "merges" -> {
                                    reader.beginArray()
                                    var rank = 0
                                    while (reader.hasNext()) {
                                        reader.beginArray()
                                        val first = reader.nextString()
                                        val second = reader.nextString()
                                        reader.endArray()
                                        ranks["$first\u0000$second"] = rank++
                                    }
                                    reader.endArray()
                                }
                                else -> reader.skipValue()
                            }
                        }
                        reader.endObject()
                    }
                    "added_tokens" -> {
                        reader.beginArray()
                        while (reader.hasNext()) {
                            var token: String? = null
                            var id: Int? = null
                            reader.beginObject()
                            while (reader.hasNext()) {
                                when (reader.nextName()) {
                                    "content" -> token = reader.nextString()
                                    "id" -> id = reader.nextInt()
                                    else -> reader.skipValue()
                                }
                            }
                            reader.endObject()
                            specials[requireNotNull(token)] = requireNotNull(id)
                        }
                        reader.endArray()
                    }
                    else -> reader.skipValue()
                }
            }
            reader.endObject()
            require(vocab.isNotEmpty() && ranks.isNotEmpty() && specials.isNotEmpty()) { "Incomplete EmbeddingGemma tokenizer tables" }
            return Tables(vocab, ranks, specials)
        }
    }
}
