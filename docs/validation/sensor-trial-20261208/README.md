# 2026-12-08 센싱 RAG·SLM 직접 입력 APK 검사

[사용법과 구현 이유](../../SENSOR_TRIAL.md), [기계 판독 결과](results.json), [실제 ONNX 검색 결과](retrieval.json)를 함께 확인한다. 교수님이 제시한 임의 농도 질문과 SLM 행동 답변·시간 측정이 대상이다.

| 검사 | 최종 결과 |
| --- | --- |
| JVM | 241개 중 230개 통과, 실패·오류 0개, 조건부 미실행 11개 |
| 추가 회귀 | 입력·단위·누락·정답 미제공·검증·실패·취소·시간·한도 12개, 실제 RAG 검색 1개 |
| ONNX 검색 | 번들 고정 모델의 실제 질의 벡터와 운영 Coordinator로 3질의 실행. 5종 농도 기준과 대피 근거 확보 |
| APK 빌드 | 작업자·감독관·Android 테스트 APK 성공 |
| JNI | 변경된 센싱 출력 문법 컴파일, ARM64 라이브러리에 포함됨 |
| APK 서명 | 두 APK 검증 성공, 기존과 동일한 인증서 |
| 패키지 | 기존 작업자·감독관 ID와 versionCode 2, 각 Main/Supervisor Activity 유지 |
| 내용 검사 | 수동 시연 UI·공통 파이프라인 포함, 이전 작업 서버 코드·주소 없음 |
| Lint | 오류 0개, 경고 42개 |
| 공백 검사 | `git diff --check` 통과 |

조건부 미실행 11개는 기존 외부 문서/ONNX 평가 4개와 선택 Wi-Fi 스트레스 7개다. 이번 빌드에서 실행한 것으로 세지 않는다. JVM 생성 검사는 가짜 생성 함수를 이용한 계약·검증 검사이며 실제 EXAONE 품질 검사가 아니다. ONNX 검색 검사는 실제 모델에서 계산한 벡터를 사용하지만 Android 응답 시간 검사는 아니다.

최종 실행:

```powershell
.\gradlew.bat --offline :app:testDebugUnitTest :app:assembleDebug :app:assembleSupervisor :app:assembleDebugAndroidTest :app:lintDebug
```

## 실제 기기 검사와 구분

사용자가 APK 검사로 전환하기 전 S24 Ultra에서 초기 수동 시연을 실행했다. 모델이 출력 선택지를 복사하거나 행동·이유를 완결하지 않는 문제가 검증에서 거절됐다. 이 결과와 진단 실행은 성공한 SLM 속도로 집계하지 않는다.

이후 프롬프트를 보완하고 JNI에서 판정·행동·이유 형식이 끝까지 이어지게 했으며, 모델 판정 자체는 지정하지 않았다. 수치·내용 검증과 실패 시 문서 대체 안내는 유지했다. 최종 변경 후에는 사용자 요청대로 기기를 추가 실행하지 않았다. **최종 EXAONE의 실제 판정·조치 정확도, 첫 조치·완료 시간, 최종 UI·PDF 6상황 검사는 아직 재측정 전**이다. 형식이 맞는다고 내용까지 정확한 것은 아니므로 추후 기기 검사가 필요하다.

기기 검사는 컴파일된 `SensorTrialDeviceTest`에 `runSensorTrial=1`을 주어 실행한다. 성공한 모델 답변만 통과하며 대체 안내나 생성 거절은 실패다. 앱의 **가스 측정 → 센싱 상황 시연**에서도 같은 6개 예시와 임의값을 반복할 수 있다.

## 최종 APK

| 앱 | 앱 ID | 바이트 | SHA-256 |
| --- | --- | --- | --- |
| 작업자 | com.minyook.sllm2 | 222663974 | `8df2d2cdadbd5b77c1ad3238ba5e32a0fab142896f4cbc8285902250073cfeac` |
| 감독관 | com.minyook.sllm2.supervisor | 221520768 | `ded0adaebb73b484019796396d654fff16d10b484ee358f4fdb4f2c772ab19e4` |

빌드 출력은 `app/build/outputs/apk/debug/app-debug.apk`, `app/build/outputs/apk/supervisor/app-supervisor.apk`다. 이번 파일은 `tmp/sensor-trial-20261208/worker-debug.apk`, `tmp/sensor-trial-20261208/supervisor.apk`에도 고정 보관했다. 서명 인증서 SHA-256은 `1f0702b54e9ede30e833c2732a20590c55b5664b7955a8b644c295035a2152b9`다. 최종 파일은 폰에 설치하지 않았다. 기존 앱을 삭제하지 않고 `-r`로 업데이트해야 저장 데이터를 유지한다.

이전 [한 휴대폰 작업 시연](../local-work-20261208/README.md)의 기기 통과 기록과 시간을 이 빌드의 생성 성공 결과로 합치지 않는다. 이번 작업은 커밋·푸시하지 않았으며 기존 미커밋 변경을 보존했다.
