"""Create research plots from completed real-device measurements (never simulated values)."""
import argparse
import json
from pathlib import Path
import statistics

import matplotlib
matplotlib.use('Agg')
import matplotlib.pyplot as plt
from matplotlib import font_manager
from matplotlib.colors import ListedColormap
from matplotlib.patches import Patch
import numpy as np

parser = argparse.ArgumentParser(description=__doc__)
parser.add_argument('--label', required=True)
args = parser.parse_args()
root = Path(__file__).resolve().parents[1]
folder = root / 'tmp/final-review-20261207' / args.label
report = json.loads((folder / 'enriched-results.json').read_text(encoding='utf-8'))
if report['phase'] != 'complete' or len(report['results']) != 60:
    raise ValueError('Use a completed, unmodified 20-question / 3-repeat run')
font_manager.fontManager.addfont('C:/Windows/Fonts/malgun.ttf')
plt.rcParams.update({'font.family': 'Malgun Gothic', 'font.size': 15, 'axes.unicode_minus': False,
                     'svg.fonttype': 'none', 'axes.spines.top': False, 'axes.spines.right': False})
navy, green, red, amber = '#183554', '#2A7B6D', '#BD5151', '#BA8537'
labels = ['수집 교통자료', '카메라 최소 높이', '평가 기간·시간대', '정기평가 시작·주기', '최상급 정확도',
          '장비 가동 중단', '시간 동기화', '미검지 정의', '과검지 정의', '평가 필수·선택',
          '유효차량 제외', '차종분류 항목', '결과 반올림', '음수 평가값', '유턴차로 제외',
          '최소 차량 수', '복합: 높이·기간', '복합: 주기·중단', '후속 질문', '문서 밖 가격']
groups = {f'sis{i:02}': [r for r in report['results'] if r['id'] == f'sis{i:02}'] for i in range(1, 21)}
assert all(len(runs) == 3 for runs in groups.values())
folder.joinpath('figures').mkdir(exist_ok=True)

def finish(fig, name, note):
    fig.text(.035, .035, note, fontsize=11, color='#596675', va='bottom')
    for extension in ['png', 'svg']:
        fig.savefig(folder / 'figures' / f'{name}.{extension}', dpi=180, facecolor='white')
    plt.close(fig)

fig, axes = plt.subplots(1, 2, figsize=(16, 9), sharex=True)
fig.subplots_adjust(left=.185, right=.96, top=.83, bottom=.25, wspace=.62)
fig.suptitle('스마트교차로 질의별 앱 응답시간', x=.035, ha='left', y=.96, fontsize=27, color=navy, weight='bold')
fig.text(.035, .89, 'Galaxy S24 Ultra · 20문항 × 3회 · 중앙값과 최소–최대 범위', fontsize=17, color=navy)
maximum = max(max(r['appCompletionMs'] for r in runs) / 1000 for runs in groups.values())
for panel, axis in enumerate(axes):
    ids = list(groups)[panel * 10:(panel + 1) * 10]
    y = np.arange(10)
    medians, errors, colors = [], [[], []], []
    for key in ids:
        runs = groups[key]
        seconds = [r['appCompletionMs'] / 1000 for r in runs]
        value = statistics.median(seconds)
        medians.append(value)
        errors[0].append(value - min(seconds)); errors[1].append(max(seconds) - value)
        colors.append(green if all(r['rubricPass'] for r in runs) else red)
    axis.barh(y, medians, color=colors, height=.57, xerr=errors, error_kw={'ecolor': navy, 'capsize': 3, 'elinewidth': 1.2})
    for position, value in enumerate(medians):
        axis.text(max(r['appCompletionMs'] / 1000 for r in groups[ids[position]]) + maximum * .025,
                  position, f'{value:.2f}', va='center', fontsize=13, color=navy)
    axis.set_yticks(y, [f'{panel * 10 + i + 1:02}  {labels[panel * 10 + i]}' for i in range(10)], fontsize=13)
    axis.invert_yaxis(); axis.set_xlim(0, maximum * 1.22); axis.set_xlabel('앱 전체 완료시간 (초)', fontsize=14)
    axis.xaxis.grid(True, alpha=.14); axis.set_axisbelow(True)
fig.legend(handles=[Patch(color=green, label='3회 모두 고정 검사기준 충족'), Patch(color=red, label='검사기준 미충족 회차 있음')],
           loc='lower center', bbox_to_anchor=(.52, .12), ncol=2, frameon=False, fontsize=13)
finish(fig, 'app-latency-20-questions', '2026-12-07 실기기 기록. 질문 전송부터 최종 완료 상태까지 측정. 기본 검색 캐시·생성 엔진 재사용 포함.\n색은 근거·필수문구의 자동 검사 결과이며, 독립적인 답변 정확도 평가가 아님.')

fig, axis = plt.subplots(figsize=(16, 7))
fig.subplots_adjust(left=.09, right=.97, top=.72, bottom=.31)
fig.suptitle('동일 질문 반복 실행의 근거·필수문구 검사', x=.035, ha='left', y=.95, fontsize=26, color=navy, weight='bold')
fig.text(.035, .83, '19개 근거 질문과 1개 문서 밖 질문 · 고정한 검사기준으로 3회씩 확인', fontsize=17, color=navy)
matrix = np.array([[2 if runs[rep]['rubricPass'] else 1 if runs[rep]['pagePass'] else 0 for runs in groups.values()] for rep in range(3)])
axis.imshow(matrix, aspect='auto', cmap=ListedColormap([red, amber, green]), vmin=0, vmax=2, interpolation='nearest')
axis.set_xticks(range(20), [f'{i:02}' for i in range(1, 21)], fontsize=14)
axis.set_yticks(range(3), ['첫 실행', '즉시 반복 1', '즉시 반복 2'], fontsize=16)
axis.set_xlabel('질문 번호 (01–20)', fontsize=15, labelpad=12)
for row in range(3):
    for column in range(20): axis.text(column, row, '충족' if matrix[row, column] == 2 else '누락' if matrix[row, column] == 1 else '실패', color='white', ha='center', va='center', fontsize=11)
fig.legend(handles=[Patch(color=green, label='기준 충족'), Patch(color=amber, label='근거 쪽 충족·필수문구 누락'), Patch(color=red, label='출처 처리기준 미충족')],
           loc='lower center', bbox_to_anchor=(.53, .15), ncol=3, frameon=False, fontsize=13)
finish(fig, 'fixed-rubric-repeat-results', '자동 검사는 정답 근거 쪽과 지정 문구를 확인함. 문장 전체의 의미·조건 보존을 보장하지 않음.\n20번은 문서 밖 질문으로, 문서 근거 없음 처리 여부를 별도 기준으로 검사함.')

runs = groups['sis01']
fig, axis = plt.subplots(figsize=(12, 7))
fig.subplots_adjust(left=.12, right=.95, top=.76, bottom=.21)
values = [r['appCompletionMs'] / 1000 for r in runs]
axis.bar(range(3), values, color=[navy, green, green], width=.52)
axis.set_xticks(range(3), ['동일 질문 첫 실행', '즉시 반복 1', '즉시 반복 2'], fontsize=17)
axis.set_ylabel('앱 전체 완료시간 (초)', fontsize=16); axis.set_ylim(0, max(values) * 1.35)
axis.yaxis.grid(True, alpha=.15); axis.set_axisbelow(True)
for i, r in enumerate(runs):
    native = r.get('nativeMetrics') or {}
    init = native.get('initializationMs')
    subtitle = f'모델 초기화 {init / 1000:.3f}초' if isinstance(init, (int, float)) else '생성 모델 미호출'
    axis.text(i, values[i] + max(values) * .04, f'{values[i]:.2f}초\n{subtitle}', ha='center', va='bottom', fontsize=15, color=navy)
fig.suptitle('같은 질문의 첫 실행과 즉시 반복', x=.04, ha='left', y=.95, fontsize=25, color=navy, weight='bold')
fig.text(.04, .85, '질문: SIS가 교차로에서 모으는 교통 데이터에는 어떤 것들이 있어?', fontsize=15, color=navy)
finish(fig, 'same-question-immediate-repeats', '단일 과정에서의 3회 관찰. 검색 벡터 캐시와 생성 엔진 재사용의 영향이 함께 포함됨.\n모델 초기화 시간은 네이티브 로그 값으로, 앱 전체 지연과 별도의 지표임.')
print('Figures:', folder / 'figures')
