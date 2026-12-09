# 2026-12-09 사전 적재·자원 관리와 tmp 정리

[정책과 구현 이유](../../MODEL_STANDBY.md), [검증 결과 JSON](results.json), [APK 검사·SHA-256](apk-audit.json), [삭제 목록](cleanup.json).

## APK 검증

최종 소스로 `:app:testDebugUnitTest :app:assembleDebug :app:assembleSupervisor :app:assembleDebugAndroidTest :app:lintDebug`를 오프라인 실행해 **BUILD SUCCESSFUL**을 확인했다. JDK 클라이언트는 `tmp/sis-ingest/jdk/jdk-21.0.13.1+2`, Gradle 캐시는 `.gradle-codex`를 사용했다. 최종 로그는 `tmp/model-standby-final-build.log`다.

| 검사 | 결과 |
| --- | --- |
| JVM 단위 테스트 | 251개, 통과 240, 조건부 제외 11, 실패·오류 0 |
| 새 보관 정책 테스트 | 4개 통과: 60초 경계, 전면·모니터링 예외, 메모리 우선 회수, 복귀 시 이전 기한 무효화 |
| 기존 엔진 정책 테스트 | 5개 통과: 준비 메모리 조건, 설정 변경, NPU→GPU→CPU 등 |
| 센싱 파이프라인 | 18개 통과 |
| 센싱 원문 검색 | 1개 통과: 고정 ONNX 질의 벡터와 실제 번들 검색·필수 원문 기준 검증 |
| lintDebug | 오류 0, 기존 경고 42. 최신 실행에는 내부 quickfix 예외 없음 |
| 테스트 APK | 실기기 선택 실행용 사전 적재·백그라운드 수명 테스트까지 컴파일 성공. 실행은 하지 않음 |
| ZIP 무결성·패키지 | 두 APK 통과. 새 보관 정책·준비 상태·안전 검증 코드 포함, 이전 작업 서버 클래스 없음 |
| 실행·검색 자산 | 두 APK에 arm64 JNI, Hexagon, OpenCL 라이브러리와 ONNX 검색 모델 포함 |
| ID·시작 Activity | 작업자 `com.minyook.sllm2` / `MainActivity`, 감독관 `com.minyook.sllm2.supervisor` / `SupervisorActivity` |
| APK 서명 | 두 APK 검증 통과. 기존 debug 인증서 SHA-256 `1f0702b54e9ede30e833c2732a20590c55b5664b7955a8b644c295035a2152b9` 유지 |

11개 조건부 제외는 별도 평가 입력이나 Wi-Fi 부하 실험을 활성화하지 않아 제외한 기존 테스트다. 실패한 테스트를 제외 처리한 것이 아니다.

작업자 APK: [`tmp/model-standby-20261209/worker-debug.apk`](../../../tmp/model-standby-20261209/worker-debug.apk), 220,436,068바이트. SHA-256 `1c6ab24ab6e5e51c960ab1a50a7f979e970352558e8b3bef364c7512916103bc`.

감독관 APK: [`tmp/model-standby-20261209/supervisor.apk`](../../../tmp/model-standby-20261209/supervisor.apk), 221,520,750바이트. SHA-256 `059ad822ff075963a9a7d7de2238528a60fcdcc8be145f026d1e02bf400e6106`.

표준 빌드 경로에도 각각 `app/build/outputs/apk/debug/app-debug.apk`, `app/build/outputs/apk/supervisor/app-supervisor.apk`가 있다. APK는 임시 산출물이므로 Git에 포함하지 않는다.

## tmp 정리

프로젝트의 `tmp` 안에서만 경계를 확인해 정리했다. 실행 중인 에뮬레이터는 없었다. 옛 UI 시안용 AVD 이미지, 별도 임시 빌드, 구버전 APK, 사용하지 않는 Q8 임베딩 실험 파일, 압축 해제 완료한 JDK ZIP을 삭제했다. 원본 화면·측정 자료, 문서, 실제 ONNX 자산, EXAONE 관련 빌드 자산, 실행용 JDK, Python 문서 도구는 남겼다.

삭제 항목 25개 합계 **11,225,826,885바이트(약 11.23GB)**. 새 검증 APK 보관분까지 포함한 최종 `tmp`는 약 **1.04GB**이며, 정리 시작 전보다 약 **10.78GB** 작아졌다. 이는 파일 길이의 합계로, NTFS 압축·희소 파일의 실제 디스크 할당량과 다를 수 있다. 새 APK 검증 후 구버전 `sensor-fix-20261209`의 APK도 제거했으며 과거 검사 기록은 남겼다.

## 남은 확인

사용자가 최종 검증을 **APK로 진행**하도록 변경해, 새 APK의 폰 설치·실기기 추론은 하지 않았다. 실제 준비 시간, 첫 답변 단축 폭, NPU 예열 성공과 전환 이유, 짧은 복귀 시 엔진 재사용, 60초 해제·OS 메모리 압박·발열, 여섯 센싱 사례의 실제 생성 답변 검증과 PDF UI 동작은 실기기 실행으로 확인해야 한다. 패키지에 가속 라이브러리가 포함된 것을 실제 NPU 동작 성공으로 해석하지 않는다.
