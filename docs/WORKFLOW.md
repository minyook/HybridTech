# 작업 시연

## 휴대폰에서 요청하고 태블릿에서 승인하기

PC에서 기존 작업 서버를 실행하고 두 기기를 USB로 연결합니다. 각 기기가 자기 로컬 주소에서 같은 PC 서버에 접속하도록 USB 포트를 연결합니다. 시연용 빌드에 주소를 넣으므로 앱에서 서버 주소를 입력할 필요가 없습니다.

### 1. PC에서 시연 서버 시작

프로젝트 루트의 PowerShell에서 아래 명령을 실행한 뒤 터미널을 열어 둡니다. 시연 데이터는 `tmp/work-demo/workflow.sqlite`에 저장됩니다.

```powershell
$env:FIELDGUARD_WORK_DB = Join-Path (Get-Location).Path 'tmp/work-demo/workflow.sqlite'
$env:FIELDGUARD_WORK_HOST = '127.0.0.1'
$env:FIELDGUARD_WORK_PORT = '5174'
npm.cmd run work:server
```

다른 PowerShell에서도 같은 DB 경로를 설정하고 오늘의 감독관 코드를 확인합니다. 코드는 감독관 앱에서 입력합니다.

```powershell
$env:FIELDGUARD_WORK_DB = Join-Path (Get-Location).Path 'tmp/work-demo/workflow.sqlite'
npm.cmd run supervisor -- today
```

### 2. USB 포트 연결 및 앱 설치

두 기기에서 USB 디버깅을 켜고 이 PC를 허용합니다. 다음 명령의 `<휴대폰_ID>`, `<태블릿_ID>`를 `adb devices -l` 출력의 각 기기 일련번호로 바꿉니다. `adb`를 찾지 못하면 Android SDK의 `platform-tools` 폴더에 있는 `adb.exe`를 사용합니다.

```powershell
adb devices -l
adb -s <휴대폰_ID> reverse tcp:5174 tcp:5174
adb -s <태블릿_ID> reverse tcp:5174 tcp:5174
.\gradlew.bat :app:assembleDebug :app:assembleSupervisor -PworkServerUrl=http://127.0.0.1:5174
adb -s <휴대폰_ID> install -r app/build/outputs/apk/debug/app-debug.apk
adb -s <태블릿_ID> install -r app/build/outputs/apk/supervisor/app-supervisor.apk
```

Android Studio의 ▶로 빌드하려면 위 명령 대신 프로젝트의 `gradle.properties`에 `workServerUrl=http://127.0.0.1:5174`를 추가하고 Gradle Sync를 실행합니다. 휴대폰에는 `debug`, 태블릿에는 `supervisor` 변형을 각각 실행합니다. USB 포트 연결은 두 방법 모두 필요합니다. USB를 다시 연결했다면 해당 기기의 `adb reverse`를 다시 실행합니다.

### 3. 요청과 승인 확인

1. 휴대폰에서 **O₂ Field Guard → 홈 → 음성으로 작업 요청** 또는 **직접 입력**을 열고 **시연 요청 등록**을 누릅니다.
2. 태블릿에서 **Field Guard 감독관**을 열어 오늘의 코드를 입력합니다. 같은 요청이 목록에 표시됩니다.
3. 요청을 열고 점검 항목 5개, 가스 측정값 4개, 측정 장비, 측정 시각, 시연 유효기한, 감시인, 연락 방법을 입력합니다. 측정 시각은 현재 시각 또는 그 이전으로, 유효기한은 이후로 설정합니다. **점검 내용 저장 → 점검 완료 · 투입 승인 기록**을 누릅니다. 서버가 누락 항목과 시각 등을 검사합니다.
4. 휴대폰 화면에서 승인 결과를 확인하고 **현장 투입 확인**을 진행합니다. 앱이 전면에 있는 동안 3초 간격으로 갱신하며 **작업 상태 새로고침**도 사용할 수 있습니다.
5. 시연을 마치면 태블릿의 **감독관 화면 잠그기**를 누르고, PC 터미널에서 `Ctrl+C`로 서버를 종료합니다.

두 기기 모드의 기록은 PC DB에, 같은 기기 모드의 기록은 작업자 앱에 저장됩니다. 모드 간 자동 이관은 없습니다. 기본 빌드로 돌아가려면 `workServerUrl` 설정을 빼고 다시 빌드합니다.

## 같은 기기에서 작업 시연

같은 프로젝트에서 작업자 앱 **O₂ Field Guard**와 별도 감독관 앱 **Field Guard 감독관**을 빌드합니다. 두 앱을 같은 기기에 설치하면 작업자 앱에 저장된 시연 작업을 감독관 앱에서 읽을 수 있습니다. 작업자 앱은 요청과 현장 기록을, 감독관 앱은 점검·승인·종료를 담당합니다. 화면의 **기기 내 시연** 표시는 작업 요청, 승인, 탈출 기록이 시연에 사용된다는 뜻입니다.

## 시연 순서

1. 작업자 화면에서 현장·위치·작업 내용을 말하거나 직접 입력하고 **시연 요청 등록**을 누릅니다.
2. 별도 **Field Guard 감독관** 앱을 열고 요청을 선택합니다. 다섯 가지 점검 항목을 확인한 뒤 **점검 내용 저장**을 누릅니다. 측정값과 감시인·현장 관리인 정보는 선택 입력입니다.
3. 저장한 항목을 확인하고 **점검 완료 · 투입 승인 기록**을 누릅니다.
4. **O₂ Field Guard**로 돌아와 시연 승인 내용을 확인하고 **현장 투입 확인**을 누릅니다.
5. **음성 문서 지원 열기**로 문서 질문 화면을 엽니다. EXAONE 사용에는 기기에 모델을 준비해야 합니다.
6. **가스 측정 열기**로 이동합니다. 현재 앱의 Wi‑Fi AP 수신 경로를 사용합니다.
7. 측정 화면에서 장비가 전달한 경보를 확인할 수 있습니다. 시연 중에는 **위험 신고**를 열고 상황을 직접 기록할 수 있습니다.
8. 작업자가 집결 위치를 입력하고 **탈출 확인 기록**을 누릅니다. 감독관 앱에서 **감독관 종료 확인**을 누르면 완료됩니다. 정상 퇴장도 기록할 수 있습니다.

## 저장과 역할

`HomeWorkScenario.kt`가 작업자 홈을 표시하고 `SupervisorActivity.kt`가 별도 감독관 앱을 시작합니다. `LocalWorkScenario.kt`가 기기 내 시연 기록과 상태 전이를 관리합니다. `SupervisorWorkProvider.kt`는 같은 키로 서명된 감독관 앱 패키지만 받습니다. 앱을 설치할 수 있는 사람의 범위와 운영자 인증은 별도 운영 환경에서 정해야 합니다.

기기 내 시연과 두 기기 시연은 별도 기록을 사용합니다.

## Android Studio에서 실행

Gradle을 동기화한 뒤 **Build Variants**에서 `app`의 변형을 선택합니다. 작업자는 `debug`, 감독관은 `supervisor`입니다. 상단의 `app` 실행 구성에서 **Launch → Default Activity**를 선택하고 같은 기기에 각각 실행하면 두 앱이 나란히 설치됩니다.

터미널에서는 `gradlew.bat :app:assembleDebug :app:assembleSupervisor`로 두 APK를 빌드합니다. 작업자 APK는 `app/build/outputs/apk/debug/app-debug.apk`이고 앱 ID는 `com.minyook.sllm2`입니다. 감독관 APK는 `app/build/outputs/apk/supervisor/app-supervisor.apk`이고 앱 ID는 `com.minyook.sllm2.supervisor`입니다. 두 앱의 서명 키는 같아야 합니다.

감독관용 계측 APK를 빌드할 때는 `gradlew.bat :app:assembleSupervisorAndroidTest -PtestSupervisor=true`를 사용합니다.
