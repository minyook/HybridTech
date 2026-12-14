# S24 Ultra 경보·위젯 검사와 센싱 응답 실측

2026-12-11, Galaxy S24 Ultra(SM-S928N), Android 17(API 37), One UI 버전 코드 90000. 모든 가스값은 모의 데이터다. 실제 위험을 재현하지 않았다. 운영 농도 기준이나 경보기 인증을 검증한 것이 아니다.

## 경보 검사

모의 CO 35 ppm(4단계)과 220 ppm(5단계)을 각각 유지했다. 두 단계 모두 중요도 HIGH(4)의 지속 알림이 등록됐고, 경보 반복이 계속됐다. 사용자도 폰에서 사이렌과 대피 음성이 모두 반복된다고 확인했다. 온전한 반복 주기는 위험 약 6.5초, 고위험 약 6.75초였다. 코드의 0.5초는 음성까지 끝난 뒤의 휴지이며 전체 주기가 아니다. 초기 관측 간격에는 이미 재생 중인 주기의 일부가 포함되므로 전체 주기로 쓰지 않는다.

미측정으로 바꿔도 경보가 유지됐고, 새 비위험 값이 5초간 이어지면 지속 알림이 제거되고 경보가 정지했다. 이후 5초 동안 옛 콜백이 재생을 다시 시작하지 않는 것도 검사했다. 실제 감지기 저장소는 바뀌지 않았다.

처음 검사에는 두 가지 한계가 있었다. 삼성의 자동 그룹 요약 알림을 별도 경보로 읽어 검사 코드가 중단됐고, 접근성 트리에 남은 화면 밖 위젯을 표시 성공으로 읽었다. 검사에서 그룹 요약을 제외하고 실제 보이는 노드만 검사하도록 수정했다. 이전 자동 검사 성공을 실제 위젯 표시 성공으로 사용하지 않는다.

실제 홈 화면에서 ‘위젯을 추가할 수 없습니다’ 오류가 발견됐다. `gas_widget_info.xml`에 초기 레이아웃 등록이 없어 시스템 메타데이터의 `initialLayout`이 0이었다. `@layout/widget_gas_reading`을 등록했고 최종 APK의 리소스에도 포함됐음을 확인했다. 실제 위젯 검사는 새 메타데이터가 0이 아닌지도 확인한다.

위험 채널과 앱의 팝업 허용은 켜져 있었다. 간략한 팝업 스타일에서는 캡처에 경고 문장이 보이지 않아 이 앱만 자세한 팝업 스타일로 바꿨다. 다른 앱의 알림·전체 음량·방해 금지 설정은 변경하지 않았다. 최종 실제 표시 결과는 아래 검사 상태를 기준으로 한다.

초기 레이아웃 수정 APK 설치 도중 USB가 끊겨 **실제 표시 재검사를 기다리고 있다**. 알림 등록·경보 반복과 실제 상단 팝업·홈 위젯의 시각 검증은 구분한다. 잠금 화면, 통화 중 오디오 전환, 다른 폰·태블릿은 이번에 검증하지 않았다.

## 답변 시간과 정확도

같은 NPU 엔진을 재사용하면서 기준 이내·위험·복합 위험 세 입력에 짧은 질문과 상세 질문을 번갈아 두 차례씩 총 12회 실행했다. 검색은 준비된 결과를 재사용한 조건이다. 콜드 스타트나 ONNX 검색 전체가 항상 이 시간이라는 뜻은 아니다.

| 질문 방식 | 횟수 | 전체 시간 범위 | 중앙값 | 생성 토큰 | 모델 답변 채택 |
| --- | ---: | ---: | ---: | ---: | ---: |
| 판정과 조치 | 6 | 1.632~1.741초 | 1.694초 | 14 | 2/6 |
| 이유까지 요청하는 현재 기본 질문 | 6 | 3.681~3.904초 | 3.774초 | 58~61 | 0/6 |

모든 호출의 실제 백엔드는 `NPU · Hexagon`이었다. 검색은 3~9ms, 엔진 재사용 초기화는 1~2ms였다. 출력 한도에는 2,400토큰 이상 여유가 있었으며 한도에 도달한 호출은 없다. 따라서 이번 비교에서는 상세 생성 분량 증가가 시간 차이를 설명한다. 전체 완료 시간과 정상적인 첫 조치 시간도 구분한다. 채택된 위험·간결 답변의 첫 조치는 약 1.674~1.676초였으며 거절된 답변의 첫 조치는 성공 시간으로 집계하지 않는다.

**속도 비교의 정확도 검사는 실패했다.** 12회 중 2회만 모델 답변으로 채택됐고 나머지는 문서 안내로 대체됐다. 기준 이내 입력에 위험을 선택하거나, 복합 위험을 낮게 판정하거나, 상세 설명에 대상 가스·수치가 맞지 않는 문제가 재현됐다. [실측 결과](sensor-comparison.json), [거절된 합성 생성 예](rejected-examples.json)를 보존했다. 거절된 생성 예는 잘못된 답변이며 안전 지침으로 사용하면 안 된다.

프롬프트 중복과 화면용 단계명의 유입을 정리하는 실험도 했지만 채택률 개선이 확인되지 않아 제품 코드에 남기지 않았다. 수치·등급·필수 조치 검사를 느슨하게 하지 않았고 문서 안내를 모델 성공으로 바꾸지 않았다. 모델·ONNX 검색·NPU → GPU → CPU·최대 출력 정책도 바꾸지 않았다. 생성 판단의 정확도 개선은 미해결이다.

## PC 최종 검사

작업자·감독관·계측 APK 3종 빌드와 기존 서명 검사를 통과했다. JVM은 총 306개 중 295개 통과·조건부 제외 11개·실패/오류 0개, lint는 오류 0개·경고 46개다. JVM 및 APK 검사를 통과해도 위에 기록한 실제 모델 정확도 실패와 시각 검사 대기를 해결한 것은 아니다. [APK SHA-256·검사 상태](checks.json)를 함께 확인한다.

## 재현과 산출물

`GasUrgentAlarmDeviceTest`는 `runUrgentAlarm=1`일 때만 실제 모의 경보를 울린다. `requireHomeWidget=1`이면 설치된 홈 위젯의 표시도 검사한다. 검사 종료·실패 시 합성 서비스를 정지한다. 홈에는 작업자 앱의 가스 위젯을 먼저 추가한다. `SensorTrialDeviceTest#compareBriefAndDetailedForSameSnapshots`는 `runSensorComparison=1`일 때만 실제 모델을 호출하며 12회 모두 채택돼야 통과한다. 모델 미설치는 조건부 미실행이다. APK 컴파일 성공은 이 검사의 통과를 뜻하지 않는다.

```powershell
$adb = Join-Path $env:LOCALAPPDATA 'Android/Sdk/platform-tools/adb.exe'
& $adb devices -l
$phone = '<확인한 기기 식별자>'
& $adb -s $phone shell am instrument -w -r -e class com.minyook.sllm2.GasUrgentAlarmDeviceTest -e runUrgentAlarm 1 -e requireHomeWidget 1 com.minyook.sllm2.test/androidx.test.runner.AndroidJUnitRunner
& $adb -s $phone shell am instrument -w -r -e class 'com.minyook.sllm2.SensorTrialDeviceTest#compareBriefAndDetailedForSameSnapshots' -e runSensorComparison 1 com.minyook.sllm2.test/androidx.test.runner.AndroidJUnitRunner
```

Android runner의 `OK`/`FAILURES`와 진단 JSON을 함께 확인한다. ADB 프로세스 종료 코드만으로 통과를 판정하지 않는다. 로컬 로그는 `tmp/phone-alarm-20261211/`에 두고, 개인 홈 화면·다른 앱 알림이 담긴 전체 캡처는 Git에 올리지 않는다.

[프로젝트 안내](../../../README.md) · [단계와 시연 방법](../../GAS_ALERTS.md) · [Android 위젯 메타데이터](https://developer.android.com/reference/android/appwidget/AppWidgetProviderInfo#initialLayout) · [삼성 알림 설정 안내](https://www.samsungsvc.co.kr/solution/36303)
