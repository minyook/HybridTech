# Field Guard · Sllm2

밀폐공간의 가스 센싱값을 받아 상태와 조치를 안내하고, 기기 내 문서 검색·EXAONE 답변으로 근거를 확인하는 Android 프로젝트입니다. **센싱 → 즉시 경보 → 필요할 때 문서 기반 설명**, **작업 요청 → 감독관 점검·승인 → 투입 → 감시 → 대피·종료**를 시연합니다. 텍스트 질문, 별도 음성 대화, PDF 원문 보기와 기존 대화 기록도 제공합니다. 스마트교차로(SIS) 문서 검색 기능도 함께 보존했습니다.

작업자 앱 ID는 `com.minyook.sllm2`, 버전은 `1.1`(코드 2)입니다. 감독관은 같은 프로젝트의 별도 APK `com.minyook.sllm2.supervisor`입니다. 같은 서명 키로 만든 APK를 `-r`로 덮어 설치하면 기존 앱 데이터를 유지합니다. 모델·대화 기록 보존이 필요하면 앱을 삭제하지 마세요.

**5단계 가스 알림은 모의 데이터 시연용입니다. 현장 안전 판단 기준·측정기 인증·작업 허가를 대신하지 않습니다.** 실제 유해가스를 발생시키지 않고 입력값이나 시험 송신기로만 시연합니다.

## 현재 구현·검증 상태

2026-12-14 측정기 없는 시연 구현과 S24 Ultra 실기기 검사 기준입니다. **구현 완료와 실기기 검증 완료는 구분합니다.**

| 항목 | 상태·근거 |
| --- | --- |
| 통합 시연 UI | 구현·APK 빌드 완료. 값 적용 연결 JVM 7개 통과, UI fixture 4개 컴파일·미실행 |
| 대응 안내·대피 요령 | 모든 단계의 5종 농도·단위와 가스별 원인·단계별 조치 표시. 상황 구분 JVM 8개 통과, 기기 화면은 미검증 |
| 5단계 판정·알림 정책, 위험 유지·해소 | 구현 완료. 경계·미측정·장비 경보·5초 해소·옛 패킷 재전송을 JVM 검사 |
| 상단 알림·반복 사이렌·진동·오프라인 TTS·홈 위젯 | S24 Ultra에서 4·5단계의 실제 팝업·홈 위젯·반복·해소 정지 확인. 각 30초 AOD/비대화 상태에서도 4회 반복, 사용자가 소리·음성·진동 확인. 잠금 화면은 아이콘만 보여 단계 문구 검사는 실패 |
| 작업자·감독관·Android 계측 테스트 APK | 모두 빌드 성공, 서명 검사 통과. 계측 테스트 APK를 만든 것은 기기에서 테스트를 실행한 것과 다름 |
| JVM 회귀 테스트 | 총 316개: **305개 통과·조건부 제외 11개·실패/오류 0개** |
| PC 송신·레거시 작업 도구 Node 테스트 | 2026-12-14 재실행 **3개 통과**. Android 간 통신 실측을 뜻하지 않음 |
| lint | **오류 0개·경고 46개**. 경고를 모두 해결한 상태는 아님 |
| 센싱 설명 경로 | 확정 단계·원인 가스·문서 기준을 전달하는 기본 경로 구현·PC 계약 검사. 실제 비교는 완료 9회에서 중단: 독립 판정 0/5·확정 사실 설명 0/4 채택. 새 경로에 약 2분 출력 한도 도달 2회 등 문제가 있어 개선 확인 실패 |
| 기존 독립 판정의 실측 | 2026-12-11 S24 Ultra NPU 12회 중 2회 채택·10회 대체. 새 설명 경로의 성능으로 사용하지 않음 |

[최신 폰 검사·모델 실패·남은 항목](docs/validation/phone-20261214/README.md) · [구현·PC 검사·APK](docs/validation/hardware-free-20261214/README.md) · [5단계 알림 구현·시연](docs/GAS_ALERTS.md) · [작업자·감독관 실행 순서](docs/WORKFLOW.md)

**가스 측정기가 없어도 시연할 수 있습니다.** [장비 없는 시연 순서](docs/HARDWARE_FREE_DEMO.md)를 따르면 앱 직접 입력으로 경보·문서 설명을 실행하고, PC 시험 송신기로 전체 작업 흐름을 연결할 수 있습니다. 현재 센싱 설명은 확정된 단계·원인 가스·기준치를 모델에 전달하지만 실제 NPU 비교에서는 품질·속도 개선을 확인하지 못했습니다. 거절된 생성은 문서 안내로 표시하며 모델 성공으로 집계하지 않습니다. 즉시 경보는 별도의 수치 판정으로 먼저 동작합니다. 잠금 문구는 폰의 최소 표시 설정에서 노출되지 않았으며 상세 표시 조건의 재검증이 남았습니다.

추가한 9쪽 스마트교차로 문서와 재생성·검증 절차는 [스마트교차로 RAG 문서](docs/SMART_INTERSECTION_RAG.md)를 참고하세요.

다운로드 후 첫 질문 전에 모델을 적재·예열하고, 짧은 앱 전환에는 재사용하며 메모리 부족·백그라운드 장기 대기에는 해제합니다. 허용 조건, 60초 대기 정책, 구현 이유와 검사 범위는 [모델 사전 적재·자원 관리](docs/MODEL_STANDBY.md)에 정리했습니다.

교수님이 제안한 첫 센싱 검증은 **가스 측정 → 센싱 시연**에서 기기 연결 없이 진행합니다. 임의의 5종 가스값으로 RAG 검색과 확정 사실에 대한 EXAONE 설명을 실행합니다. 시연 기본 질문은 문제된 가스와 이유를 설명하도록 요청하며, 현재 수치와 문서 조치는 별도로 정확히 표시합니다. 사전 준비·문서 검색·첫 조치·전체 시간과 실제 백엔드를 구분하고 문서 대체 안내는 SLM 성공으로 집계하지 않습니다. [직접 입력 시연·구현 이유·시간 정의](docs/SENSOR_TRIAL.md)

센싱 경보는 **기준 이내 → 변화 감시 → 주의·상태 점검 → 위험·즉시 대피 → 고위험·비상 대응**의 시연 단계와 별도 **측정 확인 필요** 상태를 표시합니다. 3단계는 짧은 알림, 4·5단계는 반복 대피 경보입니다. 문서 기준과 별도로 정한 시연 구간은 합성 입력·`test:true` 송신기에만 적용합니다. 실제 감지기는 문서 기준과 장비 자체 경보를 사용합니다. [농도표·출처·적용 범위](docs/GAS_ALERTS.md#농도-구간)

2026-12-11 시연 UI를 **예시/값 선택 → 시연 시작 → 경보·문서 답변**으로 통합했습니다. 전송·질문을 각각 누르지 않습니다. 서비스가 현재 요청의 값을 적용했는지 확인한 뒤 동일 스냅샷으로 한 번만 판단하며, 같은 사건의 자동 설명과 중복 생성하지 않습니다. 값·질문 수정, 실행 진단은 접어서 표시하고 실제 측정기 연결은 별도 화면으로 전환합니다.

대응 안내는 모든 단계에서 판단에 사용한 **O₂·H₂S·CO·CO₂·LEL 농도와 단위**를 표시합니다. 기본 화면의 개발용 검증 문구는 없애고, 모델 응답이 채택되지 않으면 **문서 기준 안내**로 구분합니다. 문서 조치는 번들 가이드 21·29·34·35·44쪽을 확인한 뒤 단계에 필요한 항목만 표시합니다. 1단계는 측정·환기 유지, 2단계는 해당 가스의 다음 값 비교, 3단계는 측정기·환기 점검, 4단계는 즉시 대피, 5단계는 긴급 전파와 추가 출입 통제를 안내합니다. 구조 요청은 재해자 발견 조건을 붙여 안내하며 낮은 단계마다 같은 비상 문단을 반복하지 않습니다. 문서 근거는 채팅과 같은 작은 링크로 문서별로 묶고 실제 쪽은 메뉴에서 선택합니다. 추가 모델 호출은 하지 않으며 이 문서 요령을 모델 생성 성공으로 집계하지 않습니다.

## 단계별 안내와 짧은 반복 경보

| 단계 | 화면 명칭 | 상황에 맞춘 조치 |
| --- | --- | --- |
| 1 | 기준 이내 | 환기·측정과 작업허가 조건 확인. 일상 안내에 대피·119 문구를 반복하지 않음 |
| 2 | 변화 감시 | 해당 가스의 다음 측정값 비교·외부 감시인과 정보 공유. 단일 수치로 상승 추세를 단정하지 않음 |
| 3 | 주의·상태 점검 | 원인 가스 공유, 측정기·환기 상태 점검 요청. 위험 기준 이탈·장비 위험 경보·환기 중단 시 대피 |
| 4 | 위험·즉시 대피 | 작업 중단·외부 대피, 원인 수치 전달·퇴장 인원 확인 |
| 5 | 고위험·비상 대응 | 즉시 대피·긴급 전파·추가 출입 통제 요청. 재해자 발견 시 119 신고·무리한 구조 진입 금지 |

미측정은 별도 **측정 확인 필요** 상태이며 정상 단계로 취급하지 않습니다. 이 명칭은 앱 시연 설정이며 공식 재난 경보 등급이나 현장 작업 허가가 아닙니다. 숫자 경계와 기록의 enum 코드는 유지하고 화면 명칭을 구분했습니다. 같은 단계라도 CO 35 ppm, 황화수소 12 ppm, 산소 부족·상한 이탈과 복합 위험의 원인·대상 가스·후속 점검을 다르게 설명합니다. 생성 설명도 현재 문제된 가스 이름을 포함하도록 요구합니다.

4·5단계는 상단 알림·홈 위젯을 즉시 갱신하고 단계 상승 시 다시 알립니다. 수신마다 팝업을 반복하지 않고, 소리·진동은 **사이렌·음성 종료 후 약 0.5초 휴지**를 두고 이어갑니다. S24 Ultra에서 최저 알람 음량으로 실제 팝업·홈 위젯과 AOD/비대화 상태의 반복 소리·음성·진동을 확인했습니다. 잠금 화면의 단계 문구는 아이콘 최소 표시 조건에서 보이지 않았습니다.

## 빌드 및 실행

Android Studio에서 루트 폴더를 열고 SDK 경로를 설정합니다. Android SDK Platform/Build-tools 37, NDK 28.2.13676358, CMake 3.22.1과 Gradle 데몬용 JDK 25가 필요합니다. Wrapper는 Gradle 9.5를 사용합니다. SDK Manager에서 필요한 구성요소를 설치하고 Gradle 동기화를 마칩니다. Node.js는 검색 자산 준비·PC 검색 평가·모의 송신에 사용하며 앱 실행용 작업 서버는 필요 없습니다.

```powershell
node tools/prepare-semantic.mjs
.\gradlew.bat :app:testDebugUnitTest :app:assembleDebug :app:assembleSupervisor :app:assembleDebugAndroidTest :app:lintDebug

# adb가 PATH에 없으면 Android Studio의 SDK Location 아래 platform-tools/adb.exe를 사용합니다.
$adb = Join-Path $env:ANDROID_HOME 'platform-tools/adb.exe'
& $adb devices -l
& $adb -s '<실제 기기 시리얼>' install -r app/build/outputs/apk/debug/app-debug.apk
& $adb -s '<실제 기기 시리얼>' install -r app/build/outputs/apk/supervisor/app-supervisor.apk
```

`ANDROID_HOME`은 SDK Location으로 설정합니다. 여러 기기가 연결돼 있으면 예시의 시리얼을 `devices -l` 출력값으로 바꿉니다. 감독관 앱은 전체 작업 시연을 할 때만 필요하며 **같은 휴대폰**에 설치합니다. Android Studio에서는 Build Variants의 `debug`가 작업자, `supervisor`가 감독관입니다. 실행 구성은 **Launch → Default Activity**를 사용합니다.

첫 명령은 번들 검색 모델의 고정 리비전·파일 크기·SHA-256을 확인합니다. 문서 벡터 인덱스는 저장소의 버전을 사용합니다. 첫 네이티브 빌드에는 고정된 llama.cpp 소스와 Snapdragon 아카이브가 필요하며 Gradle/CMake가 다운로드해 검증합니다. 네트워크가 있는 환경에서 의존성과 자산을 준비한 이후에는 `--offline`으로 Gradle 캐시를 재사용할 수 있습니다. 첫 체크아웃부터 완전 오프라인 빌드가 가능하다는 의미는 아닙니다.

| 산출물 | 경로 |
| --- | --- |
| 작업자 디버그 APK | `app/build/outputs/apk/debug/app-debug.apk` |
| 감독관 APK | `app/build/outputs/apk/supervisor/app-supervisor.apk` |
| 작업자 계측 테스트 APK | `app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk` |

앱의 **설정 → 기기 내 EXAONE**에서 생성 모델을 내려받습니다. 다운로드가 끝나면 자원 정책에 따라 미리 적재·예열합니다. 알림만 시연할 때는 생성 모델이 없어도 됩니다. 음성 질문·답변 읽기는 기기에 설치한 한국어 인식/TTS 서비스도 준비해야 합니다.

같은 모델 카드의 **실행 순서 및 토큰**에서 백엔드 우선순위를 확인하고 문맥 한도를 설정합니다. 상단의 인터넷 표시는 Android가 확인한 기본 네트워크의 인터넷 상태를 반영합니다. 가스 측정과 텍스트 질문은 하단 탭에서 열 수 있고, 음성 대화는 홈이나 텍스트 질문의 마이크 버튼에서 엽니다.

## 발표할 때 따라가는 시연 순서

### 1. 휴대폰 한 대로 센싱과 알림 보여주기

1. 알림 권한·알람 음량을 확인하고 Android 홈 화면에 **HybridTech O₂ 가스 상태** 위젯을 추가합니다. AP 수신은 종료합니다.
2. **가스 측정 → 센싱 시연**의 예시 메뉴에서 **기준 이내 → 시연 시작**을 누릅니다. 값 적용·경보 감시·상황 질문이 함께 실행됩니다. 화면·위젯의 1단계와 모의 데이터 표시를 설명합니다.
3. 예시 메뉴에서 **변화 감시 → 적용하고 다시 판단**으로 2단계 위젯과 문서 답변을 보여줍니다. 이어서 **주의·상태 점검 → 적용하고 다시 판단**으로 3단계 상단 알림과 짧은 소리를 보여줍니다.
4. **위험·즉시 대피 → 적용하고 다시 판단**, 이어서 **고위험·비상 대응 → 적용하고 다시 판단**을 누릅니다. 4·5단계 빨간 배너·상단 알림·사이렌·진동·대피 음성이 반복되는지 확인합니다. 한국어 오프라인 TTS가 없으면 그 상태를 표시합니다.
5. **미측정 포함 → 적용하고 다시 판단**으로 값이 없다는 이유로 이전 위험이 해제되지 않는 것을 보여줍니다. **기준 이내 → 적용하고 다시 판단** 후 새 비위험 관측이 5초 이어지면 경보가 멈추는 것을 확인합니다.
6. 같은 실행의 **대응 안내**에서 RAG·EXAONE 판정·행동, PDF 원문과 전체 시간을 확인합니다. **자세히**를 펼치면 문서 검색/모델 호출/첫 조치/검증 내용을 볼 수 있습니다. 모델 미설치·근거 누락·검증 거절은 **문서 기준 대체 안내**이며 SLM 성공이 아닙니다.
7. **시연 종료**로 합성 세션을 끝냅니다. 시험 종료를 위험 해소 판정이라고 설명하지 않습니다.

시연은 적용한 값을 1초마다 재생하며 매 패킷마다 추론하지 않습니다. 예시나 입력을 바꾼 뒤 **적용하고 다시 판단** 한 번으로 경보와 설명이 함께 갱신됩니다. **시연 설정·진단 → 값 전송 없이 답변만 검사**는 모델 단독 평가용이며 값을 전송하지 않습니다. 실측 저장소·작업 기록은 합성 시연으로 변경하지 않습니다. 자세한 농도표, 예상 결과와 잠금 화면 확인 항목은 [알림 시연 안내](docs/GAS_ALERTS.md)에 있습니다.

### 2. 작업 요청부터 감독관 종료까지 보여주기

| 순서 | 앱에서 할 일 | 화면에서 볼 결과 |
| --- | --- | --- |
| 1 작업 요청 | 작업자 홈 **음성으로 작업 요청** 또는 **직접 입력** → **시연 요청 등록** | 현장·작업자·위치·내용을 가진 요청 |
| 2 점검 | 같은 휴대폰의 감독관 앱에서 요청 선택 → 5항목 점검 → **점검 내용 저장** | 가스·보호구·통신·환기·작업자 점검 기록 |
| 3 승인 | 감독관 **점검 완료 · 투입 승인 기록** | 작업자 앱에서 승인 결과 확인 |
| 4 투입 | 작업자 **작업 진행 보기 → 현장 투입 확인** | 투입 상태와 승인 내역 |
| 5 현장 지원 | **현장 모니터링 시작** | 센싱 화면, 모델·문서 준비 상태 |
| 6 모니터링 | **시연 종료 → 실제 측정기 연결 → 휴대폰 AP 시작** → 시험 송신기 → **이 작업에 선택 감지기 연결** | 실시간 수치·단위·신선도·문서 출처 |
| 7 위험 경보 | 시험 송신 시퀀스의 4·5단계 진입 | 반복 대피 경보, 연결한 작업의 위험 기록, 감독관 조회 |
| 8 탈출·종료 | 작업자 **탈출 확인 기록** 및 집결 위치 → 감독관 **감독관 종료 확인** | 탈출·집결·종료 기록. 수치 복귀만으로 재진입 승인되지 않음 |

PC 송신은 USB 대신 휴대폰 AP의 Wi-Fi를 이용합니다. 명령과 단계별 시간은 [5단계 PC 모의 송신](docs/GAS_ALERTS.md#pc에서-모의-값을-보내는-시연), 두 앱 설치와 상세 클릭 순서는 [WORKFLOW.md](docs/WORKFLOW.md)를 따릅니다. 두 앱의 역할 분리는 앱 패키지·서명 권한에 의한 시연 구조이며 사람의 감독관 자격을 인증하는 운영 시스템은 아닙니다.

## 센싱 데이터가 경보·설명으로 이어지는 과정

```mermaid
flowchart TD
    A[AP/TCP 수신 또는 별도 합성 시연] --> B[단위·순번·신선도와 문서 기준 검사]
    B --> C[즉시 수치 판정 / 시연 5단계]
    C --> D[위험 유지·해소 검사]
    D --> E[앱 배너·상단 알림·사이렌·진동·음성·위젯]
    C --> F[상태 변경 스냅샷]
    F --> G[연결한 로컬 작업의 기록]
    F -->|위험 전환 또는 사용자 질문| H[ONNX·하이브리드 RAG]
    H --> I[EXAONE 생성 및 수치·판정·행동 검사]
    I --> J[검증된 설명·원문 PDF·구간별 시간]
```

- **경보와 설명을 분리합니다.** 위험 알림을 모델 생성 뒤에 두면 모델 준비·검색·생성 오류가 경보를 지연시킵니다. 문서에서 추출한 수치로 먼저 비교하고, 기본 설명 경로에는 확정 단계·현재값·문서 비교 사실을 전달합니다. 별도 독립 판정 비교 경로에는 확정 등급을 주지 않습니다. 두 경로의 지표는 구분하며 모두 생성 결과를 검증합니다.
- **위험을 유지하는 별도 상태가 있습니다.** 알림 확인·연결 끊김·한 번의 정상값으로 해제하지 않습니다. 완전하고 새로운 비위험 관측이 5초 이어져야 소리를 멈춥니다. 4·5단계는 사이렌·음성을 마친 뒤 약 0.5초 쉬고 다시 반복합니다. 이 시간은 앱 정책이며 법정 기준이 아닙니다.
- **모델 호출을 수신 빈도와 분리합니다.** 같은 단계의 매 패킷을 추론 대기열에 넣지 않습니다. 전면 UI·모델이 준비된 위험 전환과 사용자 질문에서 현재 스냅샷을 설명합니다. 1~3단계의 자동 장문 생성은 하지 않습니다.
- **출처가 다른 숫자를 섞지 않습니다.** 문서 기준과 `fiveStageDemo` 앱 설정을 별도 근거로 전달합니다. 실제 감지기에 임시 시연 농도표를 적용하지 않습니다. 정책 원문을 읽을 수 없거나 기준이 충돌하면 수치를 임의로 채우지 않습니다.

## 질문이 답변으로 처리되는 과정

1. **질문과 대화 문맥을 해석합니다.** [ConversationContext.kt](app/src/main/java/com/minyook/sllm2/data/ConversationContext.kt)가 후속 질문에서 생략된 대상을 찾습니다. [QuestionUnderstanding.kt](app/src/main/java/com/minyook/sllm2/data/QuestionUnderstanding.kt)가 검색 표현을 정규화합니다. 검색어를 정규화하면서도 화면과 기록에는 사용자가 입력한 원문을 보존합니다.
2. **문서 구절을 검색합니다.** [SemanticEncoder.kt](app/src/main/java/com/minyook/sllm2/data/SemanticEncoder.kt)가 EmbeddingGemma 300M Q4 ONNX로 질문의 768차원 벡터를 계산합니다. 문서 벡터는 미리 계산해 앱에 넣으므로 기기에서는 질문만 인코딩합니다. [HybridRetrieval.kt](app/src/main/java/com/minyook/sllm2/data/HybridRetrieval.kt)는 의미와 어휘 순위를 결합합니다. 의미 검색은 표현 차이를 흡수하고, 어휘 검색은 가스명·장비명과 같은 대상 식별에 기여합니다. 검색 인덱스의 구절을 ObjectBox 원문과 대조하며 정확한 제목이나 특정 장비·가스 질문에는 원문을 선택하는 경로도 있습니다.
3. **질문과 검색 근거를 EXAONE에 전달합니다.** [DocumentAnswerPlan.kt](app/src/main/java/com/minyook/sllm2/data/DocumentAnswerPlan.kt)가 선택한 구절, 문서 기반 대체 답변, PDF 페이지 ID를 묶습니다. [QuestionAnswerPipeline.kt](app/src/main/java/com/minyook/sllm2/data/QuestionAnswerPipeline.kt)는 검색 결과와 모델 상태를 바탕으로 원문 표시, 문서 기반 생성, 일반 지식 생성 중 필요한 경로를 실행합니다. 질문에 형식 요구가 있으면 생성에 반영합니다.
4. **생성 답변을 검사한 뒤 공개합니다.** [DocumentGeneration.kt](app/src/main/java/com/minyook/sllm2/data/DocumentGeneration.kt)는 출처와 다른 수치·단위·비교 조건, 근거에 없는 일부 작업 시점·허가 단정, 불완전한 문장 조각 등을 검사합니다. 출력 한도에 닿거나 검증에 실패하면 선택된 문서 구절로 구성한 답변을 보여줍니다. 이 검사는 규칙 기반이며 모든 문장의 사실을 보증하지는 않습니다. PDF 링크는 검색이 반환한 문서 ID와 쪽수로 연결합니다.
5. **근거가 없는 질문과 검색 오류를 구분합니다.** 검색을 마친 뒤 문서 근거가 확인되지 않은 일반 질문에는 EXAONE 일반 지식 경로를 사용하고 화면에 이를 표시합니다. 검색 실패나 질문 대상이 모호한 경우에는 각각의 상태를 안내합니다. 생성 중에는 부분 검증을 통과한 본문을 표시하고 완료되면 검증된 본문과 소요 시간을 표시합니다. 화면·복사·TTS에는 같은 최종 본문을 사용합니다.

## 로컬 모델과 토큰 정책

| 부분 | 구현과 이유 |
| --- | --- |
| 생성 모델 | [LG AI Research 공식 EXAONE 4.0 1.2B Q4_K_M GGUF](https://huggingface.co/LGAI-EXAONE/EXAONE-4.0-1.2B-GGUF)와 llama.cpp `b12248` JNI를 사용합니다. 약 812 MB 모델은 APK 밖에 저장해 APK에 가중치를 넣지 않고, 다운로드 이후 기기에서 생성할 수 있게 했습니다. Gemma/LiteRT-LM 생성 및 모델 비교 화면은 제거했습니다. |
| 모델 설치 | [ModelDownloadWorker.kt](app/src/main/java/com/minyook/sllm2/model/ModelDownloadWorker.kt)가 WorkManager의 고유 작업으로 다운로드를 관리합니다. HTTP Range로 임시 파일을 이어받고, [LocalModel.kt](app/src/main/java/com/minyook/sllm2/model/LocalModel.kt)에 고정한 크기와 SHA-256이 일치한 파일만 설치합니다. |
| 실행 순서 | Hexagon NPU → Adreno OpenCL GPU → CPU로 고정합니다. 이전 버전에 저장된 GPU 우선·CPU 설정도 이 순서를 적용합니다. 가속은 Android 14 이상 arm64 Snapdragon SM8650·SM8750·SM8850을 대상으로 시도합니다. Galaxy S24 Ultra `SM-S928N / S928NKSS6DZH2`는 OpenCL에서 앱 종료가 반복되어 해당 조합에서만 GPU를 건너뜁니다. 실제 백엔드와 전환 이유는 모델 화면에 표시합니다. |
| JNI와 취소 | [llama_bridge.cpp](app/src/main/cpp/llama_bridge.cpp)가 토큰화, 디코딩, UTF-8 스트리밍을 담당합니다. Kotlin 런타임은 추론 요청을 직렬화하고 설정이 같은 엔진을 재사용합니다. JNI 콜백은 취소를 확인합니다. 채팅·음성 화면이 대기 중일 때 ONNX를 준비하고, 메모리에 여유가 있으면 생성 중에도 검색 세션을 유지합니다. 메모리 여유가 부족하면 생성 전에 세션을 해제합니다. |
| 출력 토큰 | 앱은 별도의 답변 상한 없이 설정된 문맥에서 실제 질문·근거·대화 토큰을 뺀 나머지 전부를 출력에 사용할 수 있게 합니다. 모델은 답변을 마치면 종료할 수 있습니다. 실제 문맥 한도에 도달하면 안내를 표시합니다. 총 문맥 크기는 기기 메모리 한도 안에서 설정합니다. |

## Android 기능과 기기 내 작업

- **화면과 기록** — [MainActivity.kt](app/src/main/java/com/minyook/sllm2/MainActivity.kt)가 [TossFieldGuardApp.kt](app/src/main/java/com/minyook/sllm2/ui/TossFieldGuardApp.kt)에 상태와 이벤트를 연결합니다. [ChatHistoryStore.kt](app/src/main/java/com/minyook/sllm2/data/ChatHistoryStore.kt)가 대화와 PDF 출처 ID를 기기에 저장합니다.
- **PDF** — [SourcePdfRepository.kt](app/src/main/java/com/minyook/sllm2/data/SourcePdfRepository.kt)가 번들 원문을 열고 지정된 쪽을 Android PdfRenderer로 렌더링합니다. 같은 화면에서 검색용 추출 텍스트도 확인할 수 있습니다.
- **음성** — [VoiceConversationController.kt](app/src/main/java/com/minyook/sllm2/ui/VoiceConversationController.kt)가 기기에 설치된 한국어 인식·읽기 서비스를 사용합니다. 인식한 문장은 텍스트 채팅과 같은 검색 경로를 거칩니다.
- **가스 수신** — `gas/`의 로컬 Wi-Fi AP와 TCP 서버가 계측기 데이터를 받습니다. 프로토콜과 수신 테스트는 [Wi-Fi AP 문서](docs/ANDROID_WIFI_AP.md)를 참고하세요.
- **작업 흐름** — 작업자 앱에서 시연 요청을 등록하고 별도 감독관 앱에서 점검·승인·종료를 기록합니다. 같은 기기의 두 앱은 Android 서명 권한으로 보호된 작업 기록을 공유합니다. 작업자 앱은 문서 지원과 Wi‑Fi AP 가스 측정을 제공합니다. [작업 시연 절차와 두 APK 빌드 방법](docs/WORKFLOW.md)

## 파일 구조

- Android 진입점에서부터 읽으려면 `MainActivity → FieldGuardActions → FieldGuardViewModel → QuestionAnswerPipeline` 순으로 확인하세요. [FieldGuardUiState.kt](app/src/main/java/com/minyook/sllm2/ui/FieldGuardUiState.kt)는 Compose가 읽는 상태를 정의합니다. ViewModel은 진행 상태와 기록을 관리하고, 파이프라인은 검색·생성·검증을 한 요청으로 묶습니다.
- 작업 시연은 `WorkScenarioState → LocalWorkScenario`와 같은 휴대폰의 감독관용 `SupervisorWorkScenario/ContentProvider`로 이어집니다. Android 앱의 작업 서버 주소·HTTP 연결·감독관 서버 코드 화면을 제거했으며, 두 앱은 같은 키로 서명해 한 휴대폰에 설치합니다. 센싱 기록도 작업자 앱 내부에 저장합니다. [한 휴대폰 시연 방법](docs/WORKFLOW.md)

| 유지보수 시작점 | 책임·이렇게 나눈 이유 |
| --- | --- |
| `ui/FieldGuardUiState`, `FieldGuardActions`, `FieldGuardViewModel` | Compose는 상태를 읽고 사용자 이벤트를 올립니다. Android 화면 처리와 비동기 검색·생성 조정을 분리합니다. |
| `data/QuestionAnswerPipeline`, `SensorAnswerPipeline` | 일반 문서 질문과 센싱 질문을 각각 조정합니다. 센싱은 단위·현재값·미측정·긴급 조치의 검사가 필요해 일반 질문과 계약을 분리했습니다. |
| `gas/GasRiskPolicy`, `GasDemoBands`, `GasAlertPolicy`, `GasAlarmLatch` | 수치 판정·출력 정책·위험 유지를 Android 오디오 API와 분리해 JVM에서 경계를 재현합니다. |
| `gas/GasAlarmAnnouncer`, `GasAlarmDemoService`, `GasMonitoringService` | 플랫폼 알림·자원 해제, 명시적 합성 시연, 실제 AP 수신의 수명을 각각 담당합니다. 시연 중 실제 기록을 바꾸지 않도록 분리했습니다. |
| `gas/GasAlarmHub`, `GasMonitoringHub`, `GasAlarmDemoHub` | 서비스 상태를 StateFlow로 화면·위젯에 전달합니다. 경보 소유권을 검사해 종료된 서비스가 새 세션 상태를 지우지 않게 합니다. |
| `model/LocalModelRuntime`, `ModelStandbyPolicy` | JNI 호출 직렬화·엔진 재사용·사전 적재·메모리 회수를 한 경로에서 관리합니다. |
| `ui/LocalWorkScenario`, `SupervisorWorkProvider` | 작업 상태 전이·역할 검사를 UI 버튼에서 분리합니다. 동일 서명의 감독관만 공유 기록에 접근합니다. |

```text
app/
  build.gradle                      앱 ID, SDK, ONNX 및 네이티브 패키징
  objectbox-models/                 기존 문서 DB 스키마와 ID
  src/main/
    AndroidManifest.xml             앱, 권한, 서비스, 위젯 등록
    java/com/minyook/sllm2/
      MainActivity.kt               Android 화면 진입점
      ui/                           Compose 화면, 상태, Markdown, PDF, 음성
      data/                         문서 DB, 하이브리드 검색, 검증, 대화 기록
      model/                        EXAONE 설치, JNI 호출, 실행 설정
      gas/                          Wi-Fi AP/TCP, 수치 정책, 위험 유지, 경보·합성 시연·위젯
    cpp/                            CMake, 고정 llama.cpp, JNI 브리지
    assets/                         문서, PDF, 검색 인덱스와 준비된 ONNX 자산
    res/                            아이콘, 테마, 위젯 XML, 직접 만든 사이렌 WAV
  src/test/                         JVM 단위 및 검색 회귀 테스트
  src/androidTest/                  앱 화면, 실기기 검색·생성 및 PDF 테스트
  src/supervisor/                   감독관 APK의 Activity와 별도 런처 등록
server/                             이전 두 기기 실험용 도구 보관, 현재 Android 앱에서 사용하지 않음
tools/                              모델 자산 준비, PC 검색 평가, 가스 테스트 도구
docs/                               기능 설명과 이전 실험 기록
datasets/                           질문 평가와 분석 자료, gas-demo 모의 송신 시퀀스
gradle/                             Wrapper, JDK 기준, 의존성 버전
```

<a id="data-storage"></a>

## 데이터 저장 위치

| 데이터 | 위치 |
| --- | --- |
| 대화·출처·토큰 설정 | Android 앱의 SharedPreferences |
| 검색할 문서 원문 | 번들 자산에서 초기 적재한 앱 내부 ObjectBox |
| EXAONE GGUF 및 다운로드 임시 파일 | 앱의 `noBackupFilesDir/models/` |
| PDF 렌더링용 원문 사본 | 앱의 `noBackupFilesDir/source-pdfs/` |
| 현재 작업·승인·센싱 기록 | 작업자 앱의 로컬 저장소, 동일 서명 감독관 앱이 ContentProvider로 조회 |
| 합성 알림 시연의 현재값·반복 경보 상태 | 프로세스 메모리. 실측 저장소·작업 승인 기록과 분리 |
| 검증 거절된 생성 원문 | 합성 시연의 현재 메모리에서만 별도 펼쳐 보기. 정상 답변·TTS·실측 기록에 사용하지 않음 |

## 검증 방법과 범위

최신 결과는 위의 [현재 구현·검증 상태](#현재-구현검증-상태)와 [2026-12-14 최신 검사 기록](docs/validation/hardware-free-20261214/README.md)을 기준으로 합니다. 이전 [2026-12-09 검사 기록](docs/validation/sensor-action-review-20261209/README.md)은 당시 소스의 기록으로 보존합니다.

```powershell
.\gradlew.bat --offline :app:testDebugUnitTest :app:assembleDebug :app:assembleSupervisor :app:assembleDebugAndroidTest :app:lintDebug
node --test tools/gas-demo.test.mjs
```

JVM 검사 중 `ConversationRetrievalEvaluationTest` 1개, `LiveQuestionEvaluationTest` 3개, `WifiMeterStressTest` 7개는 환경 변수로 선택 실행하도록 되어 있어 이번 실행에서는 제외됐습니다. 검색·파이프라인 회귀의 모델 대역 검사는 실제 EXAONE 응답 속도나 모든 자연어 답변의 정확성을 증명하지 않습니다.

- `.\gradlew.bat :app:testDebugUnitTest`로 검색·근거 규칙·답변 검증·가스 프로토콜을 검사합니다. Android 테스트 자산의 검색 평가 문항은 웹앱 없이 실행됩니다.
- PC에서 실제 ONNX 검색을 검증하려면 루트에서 `npm ci`를 실행하고 `FIELDGUARD_DIRECT_QUESTION=1`을 설정한 뒤 `LiveQuestionEvaluationTest`의 대표 질문 테스트를 실행합니다.
- 모델을 설치한 기기에서는 `RestartChecklistGenerationTest`의 `runDocumentGeneration=true`, `RestartChecklistScreenTest`의 `runProductionChat=true`로 ONNX 검색, EXAONE 답변과 PDF 화면을 확인할 수 있습니다. `FieldGuardSearchLatency`는 ONNX 준비·토큰화·임베딩 시간, `FieldGuardAnswerLatency`는 벡터 계산을 제외한 검색과 본문 표시 시간, `FieldGuardGenerationLatency`는 실제 백엔드·출력 예산·사용 토큰·한도 도달 여부를 기록합니다.
- 과거 Galaxy S24 Ultra 검사에서는 실제 ONNX 검색, Hexagon NPU 생성, CPU 실행과 당시 GPU 우선 실험의 CPU 전환, 답변 화면 및 PDF 연결을 확인했습니다. **현재 운영 순서는 NPU → GPU → CPU로 고정**이며 이전 기기 결과를 이번 5단계 알림 APK의 재검증으로 간주하지 않습니다. 다른 Snapdragon 펌웨어의 OpenCL 실행과 전체 질문의 생성 정확도는 전수 검증하지 않았습니다.
- `GasAlarmDemoDeviceTest`는 `runGasAlarmDemo=1`로 명시적으로 선택하는 실기기 검사입니다. 합성 시연의 단계·알림·위젯·반복·미측정 유지·복귀를 검사하도록 작성하고 테스트 APK에 컴파일했습니다. **이번에는 실행하지 않았으며 실행하면 실제로 소리·진동이 발생합니다.** 직접 청취와 OS별 백그라운드 관찰은 별도입니다.

## 남은 확인과 다음 개선

1. 실제 휴대폰에서 알림 허용/차단, 음량 0, 한국어 오프라인 음성 없음, 화면 잠금·앱 전환, 반복 경보·5초 해소·위젯을 모의 데이터로 확인합니다.
2. 같은 센싱 입력으로 첫 준비와 준비 완료 후 실행을 나눠 NPU/GPU/CPU의 문서 검색·첫 조치·전체 시간, 검증 통과율·거절 사유·발열·메모리를 측정합니다. 현재 APK의 응답 시간 단축 수치는 아직 제시하지 않습니다.
3. PC → 폰 AP의 실제 무선 구간과 동일 기기의 작업자·감독관 전체 흐름을 새 APK로 다시 시연합니다. 일반 센싱값 복귀가 작업 재승인을 만들지 않는지도 확인합니다.
4. 실제 감지기의 제조사·모델·교정·경보 설정을 확보한 뒤 실측용 정책을 검토합니다. 현재 5단계는 인증된 현장 경보 체계가 아닙니다.
5. lint 경고 46개와 Gradle/Android 플러그인의 사용 중단 예정 API를 별도 유지보수합니다. 1~2분 선행 위험 예측, 이동 경로 기반 탈출 유도, 원격 관리자 자동 통보는 현재 구현·검증 범위에 없습니다.
