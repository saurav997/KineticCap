$ErrorActionPreference = "Stop"
$projectRoot = Split-Path -Parent $PSScriptRoot
$assetsModelsDir = Join-Path $projectRoot "app\src\main\assets\models"
New-Item -ItemType Directory -Force $assetsModelsDir | Out-Null

Write-Host "Downloading MediaPipe Pose Landmarker Full (.task) for reference..."
$mpUrl = "https://storage.googleapis.com/mediapipe-models/pose_landmarker/pose_landmarker_full/float16/1/pose_landmarker_full.task"
$mpDest = Join-Path $assetsModelsDir "pose_landmarker_full.task"
curl.exe -L $mpUrl -o $mpDest

Write-Host "Note: Place exported RTMPose-m SimCC ONNX model at:"
Write-Host "  $assetsModelsDir\rtmpose_m_256x192.onnx"
Write-Host "Or import it at runtime via Settings -> Import local .onnx pose model."
