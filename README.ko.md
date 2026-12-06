# 퀘스트 주사율 설정 (Quest Refresh Rate)

[English README](README.md)

Meta Quest(Quest 2 / Pro / 3 / 3S)에서 **72Hz / 90Hz / 120Hz**를 원터치로 즉시 적용하고, **메타 퀘스트를 재부팅해도 선택한 주사율이 자동으로 다시 적용**되는 오픈소스 단독(Standalone) Android 앱입니다.

**한국어 / English**를 모두 지원하며, 기기 언어를 자동 감지하고 앱 우측 상단 **EN / 한국어** 버튼으로 언제든 전환할 수 있습니다.

## 주요 기능

- **72Hz / 90Hz / 120Hz 즉시 적용**: 카드를 누르면 로컬 ADB(`libadb-android`)를 통해 `setprop debug.oculus.refreshRate <hz>`를 실행해 즉시 적용합니다.
- **실시간 주사율 표시**: 현재 디스플레이의 실제 주사율(`Display.refreshRate`)과 시스템 속성(`debug.oculus.refreshRate`)을 실시간으로 표시합니다.
- **재부팅 시 자동 재적용 (`BootReceiver` + `BootApplyService`)**: 메타 퀘스트는 재부팅 시 `debug.oculus.refreshRate`와 무선 디버깅 상태를 초기화합니다. 이 앱은 부팅 후 Wi-Fi 연결을 기다린 뒤 `WRITE_SECURE_SETTINGS` 권한으로 무선 디버깅을 자동 활성화하고 저장된 주사율을 다시 적용합니다.
- **내장 무선 디버깅 1회 페어링 UI**: `_adb-tls-pairing._tcp` mDNS 자동 탐색으로 페어링 포트를 자동으로 감지하며, 6자리 페어링 코드만 입력하면 완료됩니다.
- **Quest 2 호환 옵션**: 필요 시 슬립/웨이크 강제 갱신 옵션을 켤 수 있습니다(Quest 3는 기본 OFF 상태로 즉시 적용).

## 설치 및 초기 1회 설정

### 1) APK 다운로드 설치 및 재부팅 자동 권한 부여 (PC 1회)
[GitHub Releases](https://github.com/lesan0622/QRR/releases/latest)에서 최신 APK를 다운로드한 뒤, 퀘스트를 USB로 PC에 연결하고 `install.bat`을 실행하거나 아래 명령을 실행하세요:

```powershell
adb install -r QuestRefreshRate-v1.0.0.apk
adb shell pm grant com.quest.refreshrate android.permission.WRITE_SECURE_SETTINGS
adb shell pm grant com.quest.refreshrate android.permission.POST_NOTIFICATIONS
```

### 2) 퀘스트 내 무선 디버깅 1회 페어링 (PC 없이 재부팅 자동 적용)
1. 퀘스트의 **앱 라이브러리 → 알 수 없는 출처 → 퀘스트 주사율 설정** 실행
2. 앱 하단 **안드로이드 설정 열기 (열린 창에서 [열기] 클릭)** 버튼을 눌러 안드로이드 설정의 **앱 정보** 화면을 연 뒤, 상단의 **열기** 버튼을 누릅니다(Horizon OS v81+ 호환).
3. 안드로이드 설정 맨 아래 **기기 정보(휴대전화 정보) → 빌드 번호**를 7번 탭한 뒤, **시스템 → 개발자 옵션 → 무선 디버깅**(스위치가 아닌 글자)을 눌러 켜고 **이 네트워크에서 항상 허용**을 체크합니다.
4. **페어링 코드로 기기 페어링**을 누른 뒤, 앱 창에 자동 감지된 포트와 6자리 페어링 코드를 입력하고 **페어링 실행**을 클릭합니다.

이후부터는 PC 없이도 앱에서 72/90/120Hz를 즉시 변경할 수 있으며, 메타 퀘스트를 껐다 켜도 Wi-Fi 연결 직후 선택한 주사율이 자동으로 적용됩니다.

## 직접 빌드 방법

```powershell
$env:JAVA_HOME = "C:\Program Files\Java\jdk-21"
.\gradlew.bat assembleDebug
```

생성된 APK 위치: `app\build\outputs\apk\debug\app-debug.apk`

## 라이선스

[GNU General Public License v3.0 (GPL-3.0)](LICENSE)
