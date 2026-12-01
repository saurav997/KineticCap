# KineticCap — Open-Source Android Markerless Motion Capture

**KineticCap** is an open-source, privacy-first Android application delivering **OpenCap-compatible 3D markerless kinematics**, **ISB/Grood-Suntay joint angles**, **43-marker anatomical synthesis (`LaiUhlrich2022`)**, and **OpenSim exports (`.trc`, `.mot`, `.bvh`, `.json`)** directly on-device, paired with an optional self-hosted Python **FastAPI / Pose2Sim / DLT** server.

---

## System Architecture

```mermaid
flowchart LR
    subgraph Android["Android On-Device Pipeline (Kotlin + Jetpack Compose)"]
        CAM["Camera2 Keep-Only-Latest\nYUV_420_888 + AE [30,30] Lock"] --> YUV["Zero-GC Fixed-Point\n2x Upright RGB Kernel"]
        IMU["Hardware Gravity IMU\n+ Camera2 Focal Intrinsics"] --> GRAV["GravityAligner\nOpenSim +X Ant / +Y Up / +Z Right"]
        YUV --> ONNX["ONNX Runtime 1.32 Engine\nRTMPose-m (NNAPI / XNNPACK)\n+ Twin Fallback"]
        ONNX --> GRAV
        GRAV --> EURO["Confidence-Adaptive\n1€ Temporal Smoother"]
        EURO --> ISB["ISB / Grood-Suntay\nJointAngleCalculator + Harrington HJC"]
        EURO --> AUG["OpenCapMarkerAugmenter43\n43 Anatomical Markers (LaiUhlrich2022)"]
        ISB --> UI["Compose Capture Studio\nAnatomical Goniometer Arcs\nPortrait & Landscape"]
        AUG --> EXP["Zero-Lag 4th-Order Butterworth\nTRC / MOT / BVH / JSON Exporters"]
        THERM["PowerManager Thermal Guard"] -.->|Adaptive Skip| ONNX
    end

    subgraph Desktop["Optional Offline Server (Python FastAPI / NumPy)"]
        EXP -.->|Explicit User Upload| API["FastAPI / Standalone Server\nDLT SVD Multi-Camera Triangulation\nVelocity Cross-Correlation Sync\nOpenSim / Pose2Sim CLI Bridge"]
    end
```

---

## Key Capabilities

- **Low-Latency Live Anatomical Goniometer Overlay:** Sub-pixel `ViewportCoordinateMapper` across Portrait and Landscape orientations, bilateral color-coded bones (`#19B3A6` Right Teal, `#F08C3A` Left Amber), live angular sector arcs at knees, hips, and elbows, and Center-of-Mass plumb projection.
- **On-Device Neural Inference + Hardware Acceleration:** `com.microsoft.onnxruntime:onnxruntime-android:1.32.0` supporting `RTMPose-m` (SimCC dual-axis logits) and COCO-17/BlazePose-33 keypoint models via Android **NNAPI (NPU/DSP/GPU)** with multi-threaded **CPU XNNPACK** fallback.
- **Zero-Prop Calibration:** Extracts physical lens focal length & sensor dimensions via `CameraCharacteristics`, levels camera pitch/roll continuously via `Sensor.TYPE_GRAVITY`, and scales skeletal segments to subject height (`cm`) and mass (`kg`) via a guided 3-second neutral pose capture.
- **OpenCap 43-Marker & OpenSim Exports:**
  - **`.trc`** — Motion Analysis / OpenSim v4 format with all 43 `LaiUhlrich2022` anatomical markers (`C7`, `r.ASIS`, `L.ASIS`, `r.PSIS`, `L.PSIS`, `V.Sacral`, medial/lateral epicondyles & malleoli, 3-marker thigh & shank clusters, `Sternum`).
  - **`.mot`** — OpenSim `Coordinates` (`inDegrees=yes`, 25 rotational + pelvic translation DOFs).
  - **`.bvh`** — Zero-lag Butterworth-smoothed 57-channel ZXY Euler Biovision Hierarchy for Blender, Unity, and MotionBuilder.
  - **`.csv`** — Clinical time-series table of bilateral ISB angles, dynamic valgus, Center of Mass, and symmetry for Excel, MATLAB, Python, and R.
  - **`.json`** — Self-describing v2.0 archive with lossless round-trip decoding.
- **Multi-Camera Offline Server (`backend/`):** Confidence-weighted SVD Direct Linear Transformation with positive-depth cheirality checks (`triangulate_point_dlt`), full-overlap velocity cross-correlation stream synchronization (`synchronize_streams`), zero-lag 4th-order Butterworth smoothing, and 1-tap `POST /api/v1/process-monocular` upload from the **Sessions** screen.

---

## Quick Start

### 1. Build & Test Android App
```powershell
# Optional: mirror cached Gradle dependencies for offline builds
powershell -ExecutionPolicy Bypass -File .\scripts\setup_local_m2.ps1

# Run unit tests & assemble signed debug APK
.\gradlew.bat testDebugUnitTest assembleDebug
```
Output APK: `app/build/outputs/apk/debug/app-debug.apk`

### 2. Stage Optional Pretrained ONNX / MediaPipe Weights
Large model binaries are excluded from Git per `.gitignore`. Run:
```powershell
powershell -ExecutionPolicy Bypass -File .\scripts\download_models.ps1
```
Or import any `.onnx` RTMPose/MoveNet model directly inside the app under **Settings → Import local .onnx pose model**.

### 3. Run Optional Offline Biomechanics Backend
```powershell
python -m unittest discover -s backend/tests -v
python backend/server.py --port 8000
# Or with FastAPI + Uvicorn:
# uvicorn backend.server:app --host 0.0.0.0 --port 8000
```

### 4. Real-Device USB Validation Protocol
Connect an Android phone with **USB Debugging** enabled and run:
```powershell
powershell -ExecutionPolicy Bypass -File .\scripts\run_device_validation.ps1
```

---

## Documentation
- [Living Specification (`Android_OpenCap_Spec.md`)](Android_OpenCap_Spec.md)
- [Science Researcher & Biomechanics Report (`docs/SCIENCE_RESEARCH_REPORT.md`)](docs/SCIENCE_RESEARCH_REPORT.md)
- [Camera, GPU/NPU & Thermal Optimization Report (`docs/OPTIMIZATION_AND_PROFILING.md`)](docs/OPTIMIZATION_AND_PROFILING.md)
- [Wayfinder Local Change Log (`.wayfinder/log.md`)](.wayfinder/log.md)
