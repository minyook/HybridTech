"""Collect only this test's report/screenshots and summarize the fixed app-state rubric."""
import argparse
import csv
import json
from pathlib import Path
import re
import statistics
import subprocess

parser = argparse.ArgumentParser(description=__doc__)
parser.add_argument('--label', required=True)
parser.add_argument('--serial', default='R3CX10HP8SX')
args = parser.parse_args()
if not re.fullmatch(r'[a-zA-Z0-9_-]+', args.label):
    raise ValueError('Invalid run label')
root = Path(__file__).resolve().parents[1]
output = root / 'tmp/final-review-20261207' / args.label
output.mkdir(parents=True, exist_ok=True)
adb = 'C:/Users/limmi/AppData/Local/Android/Sdk/platform-tools/adb.exe'
remote = 'files/presentation-evaluation/' + args.label

def device(*command):
    return subprocess.run([adb, '-s', args.serial, *command], capture_output=True, check=True).stdout

files = device('shell', 'run-as', 'com.minyook.sllm2', 'ls', remote).decode().splitlines()
for name in files:
    if re.fullmatch(r'(?:results\.json|[a-zA-Z0-9_-]+-(?:answer|pdf|pdf-error|timeout)\.png)', name):
        (output / name).write_bytes(device('exec-out', 'run-as', 'com.minyook.sllm2', 'cat', remote + '/' + name))
report = json.loads((output / 'results.json').read_text(encoding='utf-8'))
log = (output / 'app-timing.log').read_text(encoding='utf-8-sig', errors='replace') if (output / 'app-timing.log').exists() else ''
measurements = {}
current = None
for line in log.splitlines():
    marker = re.search(r'START run=(\S+) id=(\S+) repeat=(\d+) warmup=(true|false)', line)
    if marker:
        label, case, repeat, warmup = marker.groups()
        current = (case, int(repeat)) if label == args.label and warmup == 'false' else None
    if current:
        record = measurements.setdefault(current, {})
        for field in ['searchMs', 'embeddingWorkMs', 'retrievalMs', 'firstBodyStateMs', 'answerMs']:
            match = re.search(r'\b' + field + r'=(\d+)', line)
            if match:
                record[field] = int(match.group(1))
        origin = re.search(r'answerMs=\d+ origin=([\w-]+)', line)
        if origin:
            record['origin'] = origin.group(1)
    if re.search(r'END run=', line):
        current = None

rows = report['results']
document_ids = set(report.get('documentIds', ['its_sis_performance_2023']))
for row in rows:
    row.update(measurements.get((row['id'], row['repeat']), {}))
groups = {}
for row in rows:
    groups.setdefault(row['id'], []).append(row)

def stats(values):
    values = [x for x in values if isinstance(x, (int, float))]
    return {'n': len(values), 'median': statistics.median(values), 'min': min(values), 'max': max(values)} if values else {'n': 0}

by_question = []
for case, runs in groups.items():
    by_question.append({
        'id': case, 'question': runs[0]['question'], 'category': runs[0]['category'],
        'n': len(runs), 'pagePassCount': sum(r['pagePass'] for r in runs),
        'requiredTermPassCount': sum(r['contentPass'] for r in runs),
        'rubricPassCount': sum(r['rubricPass'] for r in runs),
        'appCompletionMs': stats([r.get('appCompletionMs') for r in runs]),
        'origins': [r.get('origin') for r in runs],
        'actualGenerationBackends': [(r.get('nativeMetrics') or {}).get('backend') for r in runs],
    })
backends = {}
origins = {}
for row in rows:
    backend = (row.get('nativeMetrics') or {}).get('backend', 'not-called')
    backends[backend] = backends.get(backend, 0) + 1
    origin = row.get('origin', 'log-unavailable')
    origins[origin] = origins.get(origin, 0) + 1
summary = {
    'runLabel': args.label, 'phase': report['phase'], 'device': report['device'], 'android': report['android'],
    'questionCount': len(groups), 'runCount': len(rows),
    'automaticPagePasses': sum(r['pagePass'] for r in rows),
    'automaticRequiredTermPasses': sum(r['contentPass'] for r in rows),
    'automaticRubricPasses': sum(r['rubricPass'] for r in rows),
    'questionsPassingAllCollectedRepeats': sum(all(r['rubricPass'] for r in runs) for runs in groups.values()),
    'scope': 'Author-written fixed functional rubric. Page/required-term checks are not full generated-answer accuracy or an unseen benchmark. Timings include unchanged cache and engine reuse; PSS snapshots are not peak memory.',
    'networkValidatedCounts': sorted(set(r['validatedNetworks'] for r in rows)),
    'historyRestored': report.get('historyRestored'), 'settingsUnchanged': report.get('settingsUnchanged'),
    'actualGenerationBackends': backends, 'finalAnswerOrigins': origins,
    'allAppCompletionMs': stats([r.get('appCompletionMs') for r in rows]),
    'firstAttemptAppCompletionMs': stats([r.get('appCompletionMs') for r in rows if r['repeat'] == 1]),
    'immediateRepeatAppCompletionMs': stats([r.get('appCompletionMs') for r in rows if r['repeat'] > 1]),
    'pdfChecks': [dict(id=r['id'], **r['pdfCheck']) for r in rows if 'pdfCheck' in r],
    'questions': by_question,
}
grounded = [r for r in rows if not r.get('noEvidence', r['id'] == 'sis20')]
outside = [r for r in rows if r.get('noEvidence', r['id'] == 'sis20')]
summary['grounded'] = {
    'questionCount': len({r['id'] for r in grounded}), 'runCount': len(grounded),
    'pagePasses': sum(r['pagePass'] for r in grounded),
    'requiredTermPasses': sum(r['contentPass'] for r in grounded),
    'rubricPasses': sum(r['rubricPass'] for r in grounded),
    'questionsPassingAllRepeats': sum(all(r['rubricPass'] for r in runs) for runs in groups.values() if not runs[0].get('noEvidence', runs[0]['id'] == 'sis20')),
}
summary['outOfDocument'] = {'runCount': len(outside), 'noEvidencePasses': sum(r['pagePass'] for r in outside)}
(output / 'enriched-results.json').write_text(json.dumps(report, ensure_ascii=False, indent=2), encoding='utf-8')
(output / 'summary.json').write_text(json.dumps(summary, ensure_ascii=False, indent=2), encoding='utf-8')
columns = ['id', 'repeat', 'category', 'question', 'status', 'pages', 'appCompletionMs', 'firstBodyStateMs', 'searchMs', 'embeddingWorkMs', 'retrievalMs', 'origin', 'backend', 'initializationMs', 'nativeFirstTextMs', 'outputTokens', 'pagePass', 'contentPass', 'rubricPass', 'validatedNetworks']
with (output / 'measurements.csv').open('w', encoding='utf-8-sig', newline='') as stream:
    writer = csv.DictWriter(stream, fieldnames=columns)
    writer.writeheader()
    for row in rows:
        native = row.get('nativeMetrics') or {}
        record = {k: row.get(k, '') for k in columns}
        record.update({k: native.get(k, '') for k in ['backend', 'initializationMs', 'nativeFirstTextMs', 'outputTokens']})
        record['pages'] = ','.join(str(s['page']) for s in row['sources'] if s['documentId'] in document_ids)
        writer.writerow(record)
print(json.dumps({k: v for k, v in summary.items() if k != 'questions'}, ensure_ascii=False, indent=2))
print('Output:', output)
