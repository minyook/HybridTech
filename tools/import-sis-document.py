"""Import the supplied SIS annex and its Hancom-exported PDF, without sending text to a server.

Dependencies: pypdf, tokenizers. Then run node tools/embed-sis-document.mjs.
The original PDF is bundled unchanged. Extracted formulas are transcribed from
the source equations; example tables remain complete fixed-width source blocks.
"""
import argparse
import hashlib
import json
import pathlib
import re
import shutil
import sys

ROOT = pathlib.Path(__file__).resolve().parents[1]
DEPS = ROOT / 'tmp/sis-ingest/python-deps'
if DEPS.exists():
    sys.path.insert(0, str(DEPS))
from pypdf import PdfReader
from tokenizers import Tokenizer

parser = argparse.ArgumentParser(description=__doc__)
parser.add_argument('--hwp', type=pathlib.Path, required=True)
parser.add_argument('--pdf', type=pathlib.Path, required=True)
args = parser.parse_args()
DOC = 'its_sis_performance_2023'
TITLE = '[별표 9] 스마트교차로 시스템(SIS) 성능평가 기준'
ASSETS = ROOT / 'app/src/main/assets'
WORK = ROOT / 'tmp/sis-ingest'
WORK.mkdir(parents=True, exist_ok=True)
sha = lambda b: hashlib.sha256(b).hexdigest()
j = lambda v: json.dumps(v, ensure_ascii=False)
kt = lambda v: j(v).replace('$', '\\$')
pdf_bytes = args.pdf.read_bytes()
reader = PdfReader(args.pdf)
assert len(reader.pages) == 9, 'Review a different edition before importing it.'
pdf_hash = sha(pdf_bytes)
tokenizer = Tokenizer.from_file(str(ASSETS / 'semantic-model/tokenizer.json'))
tokenizer.enable_truncation(max_length=384)

def clean_page(text):
    lines = []
    for line in text.splitlines():
        if re.search('[\ue000-\uf8ff]', line):
            if 'APE' in line:
                lines.append('APE(%) = |Y - X| / Y × 100 (식 20)')
            elif 'PE' in line:
                lines.append('PE(%) = X / Y × 100 (식 22)')
            elif re.fullmatch(r'[\sY\ue000-\uf8ff]+', line):
                continue
            else:
                raise ValueError('Review an untranscribed formula: ' + repr(line))
        else:
            lines.append(line.rstrip())
    return '\n'.join(lines).strip()

page_titles = [
    '개요: 대상장비와 용어정의', '용어정의와 성능평가 항목',
    '평가항목과 평가척도 분석방법', '오차백분율과 평가 결과 표기',
    '성능등급과 합격기준', '평가 준비와 기본성능평가 방법',
    '준공평가·변경/이설평가·정기평가 방법', '평가자료와 기준자료 수집',
    '평가자료 수집과 시간 동기화',
]
pages, chunks, passages = [], [], []
for number, page in enumerate(reader.pages, 1):
    body = clean_page(page.extract_text(extraction_mode='layout'))
    # A table is one evidence unit; never detach a threshold from its row/header.
    blocks = re.split(r'\n\s*\n', body)
    units = []
    section = page_titles[number - 1]
    table_parts = []
    def flush_table():
        if table_parts:
            units.append({'text': '\n'.join(table_parts), 'section': section, 'order': len(units), 'group': len(units)})
            table_parts.clear()
    for block in blocks:
        block = block.strip()
        if not block:
            continue
        if re.match(r'<표\s*\d*\s*>', block):
            flush_table()
            table_parts.append(block)
            continue
        if table_parts and not re.match(r'(?:[○-]|[가-하]\.\s*|\d+[).])', block):
            table_parts.append(block)
            continue
        flush_table()
        text = re.sub(r'\s+', ' ', block).strip()
        # Keep headings as section metadata, while preserving the literal page body.
        if len(text) < 75 and re.match(r'(?:[가-하]\.\s*|\d+[).])', text) and '○' not in text:
            section = text
            continue
        for paragraph in re.split(r'(?=○)', text):
            if paragraph.strip():
                units.append({'text': paragraph.strip(), 'section': section, 'order': len(units), 'group': len(units)})
    flush_table()
    chunk = dict(documentId=DOC, documentTitle=TITLE, sourceKind='스마트교차로 성능평가 기준',
                 pageNumber=number, chunkIndex=0, heading=page_titles[number - 1], body=body)
    chunks.append(chunk)
    pages.append({'page': number, 'bodySha256': sha(body.encode()), 'units': units})
    for unit in units:
        text = unit['text']
        row = dict(id=f'{DOC}:{number}:0/{unit["order"]}', documentId=DOC, page=number,
                   chunkIndex=0, section=unit['section'], text=text, orders=[unit['order']],
                   searchText=TITLE + '\n' + unit['section'] + '\n' + text,
                   sourceBody=body, units=[unit])
        ids = tokenizer.encode(f'title: {unit["section"]} | text: {text}').ids
        passages.append({'passage': row, 'ids': ids})

seed_path = ASSETS / 'knowledge/seed_chunks_v1.json'
seed = json.loads(seed_path.read_text(encoding='utf8'))
updated = [x for x in seed['chunks'] if x['documentId'] != DOC] + chunks
if updated != seed['chunks']:
    seed['version'] += 1
seed['chunks'] = updated
seed_path.write_text(json.dumps(seed, ensure_ascii=False, indent=2) + '\n', encoding='utf8')
shutil.copyfile(args.pdf, ASSETS / 'source-pdfs/sis-performance-2023.pdf')
metadata = dict(documentId=DOC, title=TITLE, pdfFile='sis-performance-2023.pdf', pages=9,
                pdfSha256=pdf_hash, hwpSha256=sha(args.hwp.read_bytes()),
                provenance='User-supplied HWP exported to PDF using Hancom; physical PDF pages 1–9.',
                originalUrl='https://www.law.go.kr/LSW/flDownload.do?flSeq=124574829',
                corpusSha256=sha(seed_path.read_bytes()))
(ASSETS / 'knowledge/sis-source-manifest.json').write_text(j(metadata) + '\n', encoding='utf8')
(WORK / 'sis-passages.json').write_text(j({'metadata': metadata, 'items': passages}), encoding='utf8')

source = ['// Generated by tools/import-sis-document.py from the supplied PDF. Do not hand-edit.',
          'package com.minyook.sllm2.data', '', 'import java.security.MessageDigest', '',
          'internal object SmartIntersectionDocument {', f'    const val ID = {kt(DOC)}',
          f'    const val PDF_SHA256 = {kt(pdf_hash)}',
          '    private val pages: Map<Int, Pair<String, List<EvidencePassage>>> = mapOf(']
for p in pages:
    source.append(f'        {p["page"]} to ({kt(p["bodySha256"])} to listOf(')
    for u in p['units']:
        source.append(f'            EvidencePassage({kt(u["text"])}, {kt(u["section"])}, {u["order"]}, {u["group"]}),')
    source.append('        )),')
source += ['    )', '    fun units(chunk: KnowledgeChunk): List<EvidencePassage>? {',
           '        if (chunk.documentId != ID) return null',
           '        val row = pages[chunk.pageNumber] ?: return null',
           '        val hash = MessageDigest.getInstance("SHA-256").digest(chunk.body.toByteArray()).joinToString("") { "%02x".format(it) }',
           '        return row.second.takeIf { hash == row.first }', '    }', '}', '']
(ROOT / 'app/src/main/java/com/minyook/sllm2/data/SmartIntersectionDocument.kt').write_text('\n'.join(source), encoding='utf8')
print(json.dumps({'pages': len(chunks), 'newPassages': len(passages), 'pdfSha256': pdf_hash}))
