$ErrorActionPreference = "Stop"

$adb = Get-Command adb -ErrorAction SilentlyContinue | Select-Object -ExpandProperty Source
if (-not $adb) {
    $fallback = "$env:LOCALAPPDATA\Android\Sdk\platform-tools\adb.exe"
    if (Test-Path $fallback) { $adb = $fallback }
}
if (-not $adb) {
    Write-Error "adb.exe를 찾을 수 없습니다. Android SDK Platform-Tools를 설치하거나 PATH에 추가해주세요."
    exit 1
}

$apk = Join-Path $PSScriptRoot "app\build\outputs\apk\debug\app-debug.apk"
if (-not (Test-Path $apk)) {
    Write-Error "APK 파일을 찾을 수 없습니다: $apk`n먼저 .\gradlew.bat assembleDebug 로 빌드해주세요."
    exit 1
}

Write-Host "[1/4] 연결된 메타 퀘스트 확인 중..." -ForegroundColor Cyan
& $adb devices

Write-Host "[2/4] 앱 설치 중 ($apk)..." -ForegroundColor Cyan
& $adb install -r $apk

Write-Host "[3/4] 재부팅 자동 적용 필수 권한 부여 중 (WRITE_SECURE_SETTINGS)..." -ForegroundColor Cyan
& $adb shell pm grant com.quest.refreshrate android.permission.WRITE_SECURE_SETTINGS
& $adb shell pm grant com.quest.refreshrate android.permission.POST_NOTIFICATIONS 2>$null

Write-Host "[4/4] 로컬 TCP ADB(5555) 즉시 사용 활성화 중..." -ForegroundColor Cyan
& $adb tcpip 5555

Write-Host ""
Write-Host "설치 및 1회 권한 설정이 완료되었습니다!" -ForegroundColor Green
Write-Host "- 퀘스트 앱 라이브러리 > '알 수 없는 출처' > '퀘스트 주사율 설정'을 실행하세요."
Write-Host "- 재부팅 후에도 PC 없이 자동 적용하려면 앱 내 '2단계 무선 디버깅 1회 페어링'을 한 번 완료해주세요."
