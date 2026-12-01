$ErrorActionPreference = "Stop"
$projectRoot = Split-Path -Parent $PSScriptRoot
$assetsModelsDir = Join-Path $projectRoot "app\src\main\assets\models"
$tempDir = Join-Path $projectRoot "build\model_downloads"
New-Item -ItemType Directory -Force $assetsModelsDir | Out-Null
New-Item -ItemType Directory -Force $tempDir | Out-Null

$onnxDest = Join-Path $assetsModelsDir "rtmpose_m_256x192.onnx"
$rtmZipUrl = "https://download.openmmlab.com/mmpose/v1/projects/rtmposev1/onnx_sdk/rtmpose-m_simcc-body7_pt-body7_420e-256x192-e48f03d0_20230504.zip"
$zipDest = Join-Path $tempDir "rtmpose_m_sdk.zip"
$extractDir = Join-Path $tempDir "rtmpose_m_extracted"

Write-Host "1. Downloading official OpenMMLab RTMPose-m (256x192 SimCC) ONNX SDK archive..."
curl.exe -fL --retry 2 $rtmZipUrl -o $zipDest

if (Test-Path $extractDir) {
    Remove-Item -Recurse -Force $extractDir
}
Expand-Archive -Path $zipDest -DestinationPath $extractDir -Force

$end2endOnnx = Get-ChildItem -Path $extractDir -Recurse -Filter "end2end.onnx" -File | Select-Object -First 1
if ($null -eq $end2endOnnx) {
    $end2endOnnx = Get-ChildItem -Path $extractDir -Recurse -Filter "*.onnx" -File | Select-Object -First 1
}
if ($null -eq $end2endOnnx -or $end2endOnnx.Length -lt 1048576) {
    throw "Extracted RTMPose-m ONNX model is missing or truncated (< 1 MB)."
}

Copy-Item -Path $end2endOnnx.FullName -Destination $onnxDest -Force
Write-Host "Staged verified RTMPose-m ONNX model ($([math]::Round($end2endOnnx.Length / 1MB, 2)) MB) -> $onnxDest"

Write-Host "2. Downloading MediaPipe Pose Landmarker Full & Lite (.task)..."
$mpFullUrl = "https://storage.googleapis.com/mediapipe-models/pose_landmarker/pose_landmarker_full/float16/1/pose_landmarker_full.task"
$mpFullDest = Join-Path $assetsModelsDir "pose_landmarker_full.task"
curl.exe -fL --retry 2 $mpFullUrl -o $mpFullDest

$mpLiteUrl = "https://storage.googleapis.com/mediapipe-models/pose_landmarker/pose_landmarker_lite/float16/1/pose_landmarker_lite.task"
$mpLiteDest = Join-Path $assetsModelsDir "pose_landmarker_lite.task"
curl.exe -fL --retry 2 $mpLiteUrl -o $mpLiteDest
Write-Host "Model staging complete. Rebuild APK via .\gradlew.bat assembleDebug to bundle weights."
