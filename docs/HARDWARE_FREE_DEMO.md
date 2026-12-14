# 가스 측정기 없이 시연·검증하기

2026-12-14. 실물 가스 측정기는 필요 없다. 앱의 직접 입력과 PC 시험 송신기를 사용한다. 모든 값은 모의 데이터이며 실제 위험을 재현하지 않는다. 시연 단계는 현장 안전 판단·장비 인증·작업 허가를 대신하지 않는다.

## 준비와 현재 확인 범위

- 작업자 APK: `app/build/outputs/apk/debug/app-debug.apk`.
- 감독관 APK: `app/build/outputs/apk/supervisor/app-supervisor.apk`. 전체 작업 승인 흐름을 보여줄 때 같은 폰에 함께 설치한다.
- 계측 검사 APK: `app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk`.
- 기존 앱을 삭제하지 않고 같은 서명의 APK를 업데이트 설치하면 모델·대화·작업 기록을 유지한다.
- 즉시 경보에는 EXAONE 준비가 필요 없다. 모델 설명을 보여주려면 설정에서 모델 다운로드·준비를 마친다.
- PC 검사 뒤 S24 Ultra에서 4·5단계 실제 팝업·홈 위젯·반복 경보·해소 정지를 확인했다. 각 30초 AOD/비대화 상태에서도 소리·음성·진동이 반복됐다. 잠금 화면은 아이콘만 표시돼 단계 문구 검사는 실패했다. 새 모델 설명 비교도 완료 9회에서 중단됐으며 개선을 확인하지 못했다. [최신 실기기 결과와 남은 문제](validation/phone-20261214/README.md) · [PC 검사·APK 기록](validation/hardware-free-20261214/README.md)

## 앱 하나로 가스 알림과 설명 보여주기

1. 알림 권한과 알람 음량을 확인한다. 홈에 **HybridTech O₂ 가스 상태** 위젯을 추가한다. 실제 AP 수신은 종료한다.
2. **가스 측정 → 센싱 시연**에서 **1단계 기준 이내 → 시연 시작**을 누른다. 값 적용·경보 감시·문서 설명 요청이 한 번에 이어진다.
3. 예시를 **변화 감시 → 주의·상태 점검 → 위험·즉시 대피 → 고위험·비상 대응**으로 바꾸고 **적용하고 다시 판단**을 누른다. 입력·질문은 필요할 때만 펼쳐 수정한다.
4. 2단계에서는 위젯, 3단계에서는 짧은 알림, 4·5단계에서는 상단 알림·위젯·사이렌·진동·대피 음성을 확인한다. 경보는 모델 생성을 기다리지 않는다.
5. 산소 부족, 상한 경계, 복합 위험을 각각 적용해 이유가 해당 가스·수치와 맞는지 본다. 원문 링크로 근거 PDF를 연다.
6. 위험 상태에서 **미측정 포함**을 적용하면 이전 위험 경보가 유지돼야 한다. **기준 이내**의 새 관측이 5초간 이어지면 반복 경보가 멈춘다. 알림을 확인한 것만으로 경보가 해제되지 않는다.
7. 끝나면 **시연 종료**를 누른다. 이것은 합성 세션 종료이며 작업 재승인이나 현장 위험 해소 판정이 아니다.

모든 단계에서 현재 수치와 단위를 확인한다. **자세히**의 생성 방식은 새 기본 경로에서 **확정 사실 기반 설명**으로 표시된다. 모델 응답이 기존 검증을 통과하지 못하면 문서 기준 안내를 표시하며 모델 성공으로 집계하지 않는다. 개발용 원문은 합성 입력 진단에서만 확인한다.

## 모델에 전달하는 내용과 구현 이유

`GasRiskPolicy`가 문서에서 확인한 기준과 시연 정책으로 단계·원인 채널·조치를 먼저 계산한다. `SensorGroundedContext`는 그 불변 스냅샷의 가스별 현재 값·단위, 문서 하한/상한, 비교 관계, 확정 판정, 필수 조치와 출처를 모델에 전달한다. 미측정은 JSON `null`로 유지한다. 문서 기준 안에서 발생한 선제 시연 경보는 문서 기준 이탈과 구분한다.

검색 원문 확인은 계속 필요하다. 확정 사실이 있다고 검색 근거 검사를 건너뛰지 않는다. 기존 ONNX 검색과 검색 결과 재사용, 수치·등급·필수 조치 검사를 유지했다. 모델이 숫자나 단계를 바꾸면 응답을 거절한다. 원문이 이미 검색 문맥에 있으므로 확정 사실에 같은 원문을 반복하지 않고, 재계산이 필요 없는 시연 전체 구간표도 설명 경로에서는 중복 전달하지 않는다.

기존 **모델 독립 판정** 경로도 비교용으로 보존했다. 앱 기본 경로와 실제 센싱·음성의 현재값 설명은 **확정 사실 기반 설명**을 사용한다. 이 경로의 채택률은 설명 일관성 지표이며 모델이 스스로 위험도를 계산한 정답률이 아니다. NPU → GPU → CPU, 모델 파일, 최대 출력 정책은 바꾸지 않았다.

## 화면 꺼짐과 잠금 화면 검사

폰이 준비되면 4·5단계를 각각 유지하고 전원 버튼으로 화면을 끈다. 반복 소리·대피 음성·진동을 직접 확인한 뒤, 화면을 직접 켜고 잠금을 풀기 전에 경고 문구를 확인한다. 잠금 해제 후 다른 앱의 상단 팝업과 실제 보이는 홈 위젯도 확인한다. 전체 재생 주기와 음성 종료 후 0.5초 휴지는 다른 값이다.

자동 검사 `GasScreenOffAlarmDeviceTest`는 비대화 상태와 디스플레이 상태, 그동안 증가한 경보 시도, 전원 키 점등 후 키가드 및 보이는 SystemUI 문구를 기록한다. 절전/AOD와 화면 소등을 같다고 단정하지 않도록 디스플레이 상태도 남긴다. Android의 [PowerManager](https://developer.android.com/reference/android/os/PowerManager#isInteractive())는 대화 가능 상태와 실제 디스플레이 상태를 구분하므로 두 상태를 기록한다. [KeyguardManager](https://developer.android.com/reference/android/app/KeyguardManager#isKeyguardLocked())로 잠금 화면이 보이는지도 확인한다. 잠금 인증은 우회하지 않는다. 오디오 콜백·경보 시도만으로 실제 스피커 소리나 진동을 증명할 수 없어 사람의 확인을 별도로 남겨야 한다.

```powershell
$adb = Join-Path $env:LOCALAPPDATA 'Android/Sdk/platform-tools/adb.exe'
& $adb devices -l
$phone = '<확인한 Android 기기 식별자>'
& $adb -s $phone install -r app/build/outputs/apk/debug/app-debug.apk
& $adb -s $phone install -r -t app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
& $adb -s $phone shell am instrument -w -r -e class com.minyook.sllm2.GasUrgentAlarmDeviceTest -e runUrgentAlarm 1 -e requireHomeWidget 1 -e requireHeadsUp 1 com.minyook.sllm2.test/androidx.test.runner.AndroidJUnitRunner
```

다음 검사는 소리·진동을 발생시키고 폰을 잠근다. 처음에는 화면을 켜고 잠금을 풀어 둔다. 잠금 화면 문구를 검사하려면 PIN·패턴·암호가 설정돼 있어야 하고 생체인증으로 먼저 잠금이 풀리지 않게 관찰한다.

```powershell
& $adb -s $phone shell am instrument -w -r -e class com.minyook.sllm2.GasScreenOffAlarmDeviceTest -e runScreenOffAlarm 1 -e screenOffMs 30000 -e requireLockText 1 com.minyook.sllm2.test/androidx.test.runner.AndroidJUnitRunner
```

화면 검사 결과는 앱 내부 `files/validation-screen-off-alarm/`에 저장한다. 개인정보가 담길 수 있는 전체 잠금·홈 화면 캡처는 Git에 올리지 않는다. 소리·진동은 사용자 음량·채널·기기 설정의 영향을 받으며 검사가 이를 강제로 변경하지 않는다. 잠금 알림이 아이콘 최소 표시인 경우 단계 문구 검사는 실패할 수 있다. `requireLockText` 없이 실행하면 경보 유지·키가드만 끝까지 확인할 수 있지만 문구 검사 통과를 뜻하지 않는다. 전원 키를 눌러도 AOD/DOZE일 수 있어 비대화 상태를 완전 디스플레이 OFF와 같다고 설명하지 않는다.

## 두 생성 방식 비교

시연 서비스와 AP 수신을 끝낸 뒤 모델을 준비한다. 아래 검사는 9가지 예시를 두 방식으로 번갈아 2회씩 총 36회 실행한다. 단계·농도·단위·조치·토큰 한도에 대한 기존 검증기를 둘 다 사용한다. 현재 스냅샷이 요청한 값과 같은지도 검사한다.

```powershell
& $adb -s $phone shell am instrument -w -r -e class 'com.minyook.sllm2.SensorTrialDeviceTest#compareIndependentAndGroundedSnapshots' -e runGroundedComparison 1 com.minyook.sllm2.test/androidx.test.runner.AndroidJUnitRunner
```

결과는 앱 내부 `files/validation-grounded-comparison/results.json`에 저장한다. 독립 판정과 확정 사실 설명을 분리하고 거절·대체 안내도 모두 기록한다. 종료 조건은 확정 사실 설명의 기존 검증 통과이며, 독립 판정의 채택률은 별도로 확인한다. `OK`/`FAILURES`와 JSON을 함께 확인한다. ADB 종료 코드만으로 통과를 판단하지 않는다.

첫 조치·전체 시간, 입력/출력 토큰, 실제 백엔드, 초기화·엔진 재사용, 대체 안내 비율을 비교한다. 이 검증기 채택률만으로 의미 정확도 전체를 보장하지 않으므로 원문과 생성문을 사람이 대조한다. 2026-12-14 실기기 비교에서는 새 경로의 약 2분 출력 한도 도달과 거절을 확인해 9/36회에서 중단했다. 수치 비교 문장은 규칙으로 고정하고 모델에는 문서 조치 근거 요약을 맡기는 후속안을 평가할 필요가 있다. 현재 이 후속안의 추가 모델 호출은 넣지 않았다.

## 작업 요청부터 종료까지 보여주기

앱 내부 모의 경보는 실제 감지기 저장소나 작업 승인·대피 기록을 자동으로 바꾸지 않는다. 전체 8단계와 작업 기록까지 연결하려면 **실물 측정기 대신 PC 시험 송신기**를 폰 AP에 연결해 `test:true` 데이터를 전송한다. 별도 작업 서버는 필요 없다. 연결 코드와 실제 AP 주소는 폰 화면에서 확인하고 환경 변수로 전달한다. [PC 모의 송신](GAS_ALERTS.md#pc에서-모의-값을-보내는-시연)과 [작업자·감독관 시연 순서](WORKFLOW.md)를 따른다.

제조사 측정기의 실제 패킷·송신 주기·교정·누락·자체 경보 설정 검증은 장비 확보 뒤에 진행한다. 모의 데이터나 PC의 TCP 검사를 실제 센서 연동 완료로 기록하지 않는다.
