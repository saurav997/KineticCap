param(
    [string]$DeviceSerial = ""
)

$ErrorActionPreference = "Stop"
$projectRoot = Split-Path -Parent $PSScriptRoot
$sdk = if ($env:ANDROID_HOME) { $env:ANDROID_HOME } else { "$env:LOCALAPPDATA\Android\Sdk" }
$adb = Join-Path $sdk "platform-tools\adb.exe"
$apk = Join-Path $projectRoot "app\build\outputs\apk\debug\app-debug.apk"

if (-not (Test-Path $apk)) {
    throw "Debug APK not found at $apk. Run .\gradlew.bat assembleDebug first."
}

$adbArgs = @()
if ($DeviceSerial -ne "") { $adbArgs += @("-s", $DeviceSerial) }

Write-Host "=== 1. Connected ADB Devices ==="
& $adb devices -l

Write-Host "=== 2. Installing KineticCap Debug APK ==="
& $adb @adbArgs install -r -g $apk

Write-Host "=== 3. Launching MainActivity ==="
& $adb @adbArgs shell am start -n com.kineticcap.mocap/.MainActivity
Start-Sleep -Seconds 3

$outDir = Join-Path $projectRoot "captures\device_validation"
New-Item -ItemType Directory -Force $outDir | Out-Null

Write-Host "=== 4. Capturing Portrait Screenshot & Frame/Memory/Thermal Telemetry ==="
& $adb @adbArgs shell screencap -p /sdcard/kineticcap_validation.png
& $adb @adbArgs pull /sdcard/kineticcap_validation.png (Join-Path $outDir "01_capture_studio_portrait.png")
& $adb @adbArgs shell rm /sdcard/kineticcap_validation.png
& $adb @adbArgs shell dumpsys gfxinfo com.kineticcap.mocap | Out-File -Encoding utf8 (Join-Path $outDir "gfxinfo.txt")
& $adb @adbArgs shell dumpsys meminfo com.kineticcap.mocap | Out-File -Encoding utf8 (Join-Path $outDir "meminfo.txt")
& $adb @adbArgs shell dumpsys thermalservice | Out-File -Encoding utf8 (Join-Path $outDir "thermal.txt")
& $adb @adbArgs logcat -d -t 120 | Out-File -Encoding utf8 (Join-Path $outDir "logcat_recent.txt")

Write-Host "Validation artifacts saved under $outDir"
