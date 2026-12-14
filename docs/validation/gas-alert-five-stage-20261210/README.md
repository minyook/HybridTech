# 5단계 가스 알림 최종 APK·회귀 검사

검사일: **2026-12-10**. 기존 미커밋 구현을 보존하고 중단된 최종 검증부터 이어서 진행했다. 이 기록은 게시 전 APK 검증 시점의 결과로, 당시에는 **커밋·푸시, 휴대폰 설치, Android 계측 테스트 실행을 하지 않았다.** 모의 데이터와 PC 검사만 사용했다. 이후 소스 게시 여부는 Git 이력으로 확인한다.

## 실제로 실행한 검사

```powershell
.\gradlew.bat --offline :app:testDebugUnitTest :app:assembleDebug :app:assembleSupervisor :app:assembleDebugAndroidTest :app:lintDebug
node --test tools/gas-demo.test.mjs
```

| 검사 | 결과 | 의미 |
| --- | --- | --- |
| Gradle 통합 실행 | `BUILD SUCCESSFUL`, 5분 28초 | APK 생성·JVM·lint 작업 성공. 이 시간은 앱 응답 시간이 아님 |
| JVM | 48개 suite, 277개 중 **266 통과·11 제외·실패 0·오류 0** | 경계·정책·파이프라인·프로토콜 회귀 |
| Node | **3 통과·실패 0** | 로컬 HTTP 작업 도구·8단계 상태 전이·모의 TCP 송신 검사 |
| lintDebug | **오류 0·경고 46** | 텍스트 리소스, 작은 글자, 레이아웃, KTX 등 경고는 남음 |
| 작업자 디버그 APK | 생성·서명 검증 통과 | 기존 앱 ID·런처 유지 |
| 감독관 APK | 생성·서명 검증 통과 | 별도 앱 ID·SupervisorActivity 런처 |
| Android 계측 테스트 APK | 컴파일·패키징·서명 검증 통과 | 테스트를 휴대폰에서 실행한 것은 아님 |
| APK 내용 | 검사 통과 | 정책 JSON·사이렌이 현재 소스와 일치, ONNX 포함, GGUF 미포함, JNI·Hexagon·OpenCL 라이브러리 포함 |

JVM 제외 11개는 `ConversationRetrievalEvaluationTest` 1개, `LiveQuestionEvaluationTest` 3개, `WifiMeterStressTest` 7개다. 명시적 환경 변수로 선택하는 검사이며 이번 실행 결과에 통과로 포함하지 않았다.

최초 실행에서 예전 4상태를 기대하던 테스트가 실패했던 것은 현재 5단계 기대값과 정책 구분으로 수정했다. 2026-12-09 중간 빌드 성공 이후의 마지막 변경까지 **2026-12-10 최종 실행으로 다시 확인**했다. 이전에 승인 검토의 사용량 한도로 실행되지 못한 명령은 테스트 결과로 집계하지 않았다.

## 새 회귀 검사가 확인하는 것

- `GasFiveStageTest` 10개: 4종 가스의 모든 경계 직전/경계값, 산소 부족·과잉, 실측에 시연 표 미적용, O₂ 19.2% 선제 경보의 근거 구분, 미측정·장비 자체 경보, 과거 기록 호환, 잘못된 정책 거절, 출력 정책, 문서 기준보다 느슨한 위험 경계 거절, PC 시퀀스 5단계 순회.
- `GasAlarmLatchTest` 6개: 4·5단계 즉시 유지, 5초 비위험 관측, 미측정·연결 끊김 시 해소 타이머 취소, 같은 옛 패킷 재생으로 해제 불가, 장비별 유지, 해소 도중 위험 재발.
- `SensorAnswerPipelineTest` 추가 3개: 모델 대역의 5단계 판정문 허용, 시연 선제 경보와 문서 수치 구분, 관심 단계의 잘못된 경보 및 긴급 하향 판정 거절. 기존 수치·조치 누락·취소·시간·대체 안내 검사를 함께 실행했다.

모델 대역의 출력 검사 통과를 실제 EXAONE의 답변 정확도·속도 통과로 해석하지 않는다. 경보의 OS 전달 지연과 실제 소리가 들리는 시각은 JVM에서 측정할 수 없다.

## APK 경로와 무결성

| 종류 | 경로 | 바이트 |
| --- | --- | ---: |
| 작업자 | `app/build/outputs/apk/debug/app-debug.apk` | 220,513,602 |
| 감독관 | `app/build/outputs/apk/supervisor/app-supervisor.apk` | 222,075,743 |
| 계측 테스트 | `app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk` | 1,427,429 |

SHA-256:

```text
worker      489a32189426a2a19b0f3b91e8406bdb36fb098c6986e1004a6bcbd001a51d2d
supervisor  4c8935f52e0366bf26d52293ed3a810b84f3faa28e94b3afc3b8c8110dbcab45
androidTest aba95e64cca2a6d9c9ebecc0360ea8e4999982f049294dc83b35ea6d35ff6785
```

세 APK 모두 `apksigner verify`를 통과했고 같은 인증서 SHA-256을 사용한다.

```text
1f0702b54e9ede30e833c2732a20590c55b5664b7955a8b644c295035a2152b9
```

작업자 `com.minyook.sllm2 / MainActivity`, 감독관 `com.minyook.sllm2.supervisor / SupervisorActivity`, 버전 코드 2를 확인했다. 기존 같은 키의 앱에 덮어 설치하는 구조는 유지한다. 이번에는 실제 설치나 기기 내 기록 보존을 다시 관찰하지 않았다.

검사 상세 JSON은 이 폴더의 [checks.json](checks.json)에 저장한다. APK와 PC 원시 빌드 로그는 Git에 포함하지 않는다. 로컬 로그는 `tmp/gas-alert-five-stage-final.log`, `tmp/gas-alert-node-tests.log`에 있으며 다시 빌드하면 산출물이 바뀔 수 있다.

## 구현했지만 실기기 확인이 남은 항목

1. 상단 팝업·알림 탭 이동, 홈 위젯 단계·CO₂ 표시, 실제 사이렌·진동·한국어 TTS와 반복 간격.
2. 알림 권한·채널 차단, 알람 음량 0, TTS 미설치, 통화·오디오 포커스 전환, 화면 잠금·앱 전환·배터리 정책.
3. 위험 상태에서 확인 버튼을 눌러도 반복 유지, 미측정·AP 중단 시 이전 위험 유지, 새 비위험 관측 5초 후 정지, 서비스 정리·재시작.
4. 실제 EXAONE의 5단계 판정·복합 위험 답변 통과율, NPU → GPU → CPU 실행·전환 이유, 처음/재사용 응답 시간·발열·메모리.
5. PC의 Wi-Fi → 휴대폰 AP 무선 구간과 새 APK의 요청·점검·승인·투입·센싱·대피·종료 전체 흐름.

과거 S24 Ultra NPU·PDF·작업 시연 결과는 이전 기능의 참고 기록이며 위 항목의 현재 통과 증거로 쓰지 않는다. **실제 감지기의 제조사·모델·교정·경보 설정은 미확정**이다. 모의 5단계는 현장 안전 판단 기준이나 인증을 대신하지 않는다. 선행 농도 예측·원격 관리자 자동 통보·물리적 이동 경로 안내는 구현하지 않았다.

## 나중에 실행할 선택형 기기 검사

아래는 **이번에 실행하지 않은 명령**이다. 모의 입력만 사용하지만 실제 소리·진동이 발생하므로 시연 가능한 환경에서 실행한다. AP를 끄고 알림 권한·음량을 먼저 준비한다. EXAONE 모델은 이 알림 검사에 필수가 아니다.

```powershell
& $adb -s '<실제 기기 시리얼>' install -r app/build/outputs/apk/debug/app-debug.apk
& $adb -s '<실제 기기 시리얼>' install -r -t app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
& $adb -s '<실제 기기 시리얼>' shell am instrument -w -e class com.minyook.sllm2.GasAlarmDemoDeviceTest -e runGasAlarmDemo 1 com.minyook.sllm2.test/androidx.test.runner.AndroidJUnitRunner
```

이 검사는 단계·Android 알림 게시·위젯 RemoteViews·반복 시도·미측정 유지·복귀와 실제 측정 저장소 불변 여부를 확인하도록 작성했다. 실제 청취, 물리적 진동, 제조사별 잠금 화면의 관찰까지 자동으로 증명하지는 않는다.

시연 클릭 순서와 가스별 농도 구간은 [GAS_ALERTS.md](../../GAS_ALERTS.md), 프로젝트 전체 구조와 설치는 [README.md](../../../README.md)를 참고한다.
