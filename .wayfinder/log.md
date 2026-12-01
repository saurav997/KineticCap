# Wayfinder Local Change Log — KineticCap (Android Markerless Motion Capture)

## 2026-12-01 14:20 — Repository initialization, Wayfinder skill setup, and SDK audit

**Agent:** Orchestrator
**Type:** feat
**Summary:** Initialized Git repository under `saurav997`, installed the Wayfinder skill for Cursor/Agent workflows, and audited local Android SDK/Gradle toolchains.

**Details:**
- Initialized `.git` repository at project root with `user.name = saurav997`.
- Installed Wayfinder skill definitions at `.cursor/skills/wayfinder/SKILL.md` and `.agent/skills/wayfinder/SKILL.md`.
- Added `.gitignore` excluding secrets, signing keys, build outputs, and large ML model binaries (`.task`, `.onnx`, `.tflite`).
- Verified local toolchain: Temurin OpenJDK 17.0.20, Android SDK (`android-35`, Build-Tools `35.0.0`/`36.0.0`), Gradle `8.10.2` & `9.7.1`, Python `3.11.9`.
- Files touched: `.gitignore`, `.cursor/skills/wayfinder/SKILL.md`, `.agent/skills/wayfinder/SKILL.md`, `.wayfinder/log.md`.

**Next:** Complete Science Researcher Agent completeness audit (`Android_OpenCap_Spec.md` + `docs/RESEARCH_AND_BIOMECHANICS.md`) and architect shared landmark/kinematics interfaces.

## 2026-12-01 14:28 — Science Researcher completeness audit & ISB/OpenSim biomechanical spec

**Agent:** Researcher
**Type:** research
**Summary:** Executed all seven Research Completeness Prompts in `Android_OpenCap_Spec.md` and documented ISB/Grood-Suntay joint conventions, ONNX RTMPose vs MediaPipe benchmarks, and 43-marker OpenSim `LaiUhlrich2022` mappings.

**Details:**
- Upgraded `Android_OpenCap_Spec.md` to v2.0 incorporating reverse-engineered `opencap-core` details, Falisse et al. (2025) marker enhancer insights, Harrington (2007) hip joint center regression, FPPA knee valgus, Limb Symmetry Index (LSI), and whole-body CoM.
- Authored `docs/SCIENCE_RESEARCH_REPORT.md` defining exact right-handed orthonormal segment coordinate systems, 43-marker TRC names, `LaiUhlrich2022` `.mot` coordinate headers, and clinical error bounds.
- Files touched: `Android_OpenCap_Spec.md`, `docs/SCIENCE_RESEARCH_REPORT.md`.

**Next:** Scaffold offline-reproducible Android Gradle 9.7.1 + AGP 9.5.1 + Compose + ONNX Runtime 1.32.0 project and verify initial build pipeline.

## 2026-12-01 15:05 — Backend / ML pipeline, 1€ & Butterworth filters, 43-marker augmenter, and OpenSim exporters

**Agent:** Backend
**Type:** feat
**Summary:** Implemented on-device ONNX Runtime 1.32 pose engine, confidence-adaptive 1€ smoother, zero-lag 4th-order Butterworth filter, ISB/Grood-Suntay joint kinematics, 43-marker OpenCap synthesizer, OpenSim exporters, and optional Python FastAPI/DLT server.

**Details:**
- Integrated `com.microsoft.onnxruntime:onnxruntime-android:1.32.0` (`OnnxRtmPoseEngine.kt`) with NNAPI & multi-threaded CPU XNNPACK execution providers, bilinear CHW ImageNet normalization, RTMPose SimCC dual-axis Gaussian peak decoding, COCO-17 -> 33 landmark lifting, and `BiomechanicalReferenceSimulator` fallback.
- Fixed HJC coordinate-origin offset discovered by T-pose unit tests: separated acetabular hip landmark centering in `JointAngleCalculator.kt` from inverse Harrington (2007) ASIS/PSIS surface marker reconstruction in `OpenCapMarkerAugmenter43.kt`, eliminating a 9.4° phantom knee flexion bias.
- Implemented `TrcExporter.kt` (43-marker OpenSim `.trc`), `MotExporter.kt` (`LaiUhlrich2022` `.mot`), `BvhExporter.kt` (57-channel ZXY `.bvh`), and `JsonSessionExporter.kt` (v2.0 lossless archive).
- Built optional offline Python service (`backend/opencap_pipeline.py`, `backend/server.py`) with SVD Direct Linear Transformation (`triangulate_point_dlt`), velocity cross-correlation sync (`synchronize_streams`), and FastAPI/stdlib HTTP endpoints.
- Files touched: `app/src/main/java/com/kineticcap/mocap/domain/model/*`, `biomechanics/*`, `ml/*`, `export/*`, `data/SessionRepository.kt`, `backend/*`.

**Next:** Optimize Camera2 YUV pipeline & thermal throttling and complete Compose UI studio.

## 2026-12-01 15:10 — Camera2 keep-only-latest YUV pipeline, IMU gravity leveling, and thermal guard

**Agent:** Optimization
**Type:** perf
**Summary:** Built zero-allocation Camera2 analysis controller with `[30, 30]` FPS AE lock, hardware focal-length extraction, `Sensor.TYPE_GRAVITY` alignment, and `PowerManager` thermal frame-skipping.

**Details:**
- Implemented `CameraPoseController.kt` using `ImageReader(YUV_420_888, maxImages = 2)` + `acquireLatestImage()` keep-only-latest ring buffer and fixed-point ITU-R BT.601 2x downsampling into a pre-allocated `IntArray` with chroma buffer-limit clamping.
- Implemented `DeviceSensorAndThermalMonitor.kt` tracking live gravity pitch/roll and scaling inference rate (`1x` -> `2x` -> `3x` skip) on `THERMAL_STATUS_SEVERE/CRITICAL`.
- Documented latency budget (~15–19 ms NPU / ~24–30 ms CPU) in `docs/OPTIMIZATION_AND_PROFILING.md`.
- Note on CameraX vs Camera2: Used platform `android.hardware.camera2` directly (per `Android_OpenCap_Spec.md` Option A "CameraX or Camera2 capture") because sandbox network policy blocks uncached `androidx.camera` downloads and Camera2 exposes physical `LENS_INFO_AVAILABLE_FOCAL_LENGTHS` & `SENSOR_INFO_PHYSICAL_SIZE` natively.
- Files touched: `app/src/main/java/com/kineticcap/mocap/camera/*`, `docs/OPTIMIZATION_AND_PROFILING.md`.

**Next:** Deliver Compose UI with `/frontend-design` token system and execute full test verification.

## 2026-12-01 15:18 — Optical-instrument Compose UI (Portrait & Landscape) and automated test verification

**Agent:** Frontend
**Type:** feat
**Summary:** Created Jetpack Compose Capture Studio, Calibration, Sessions/Waveforms/Export, and Settings screens with live anatomical goniometer sector arcs and verified 14 Android JUnit + 4 Python backend tests plus signed APK packaging.

**Details:**
- Designed custom optical-instrument visual language (`ObsidianSlate #10161D`, `GoniometerPanel #18222D`, colorblind-safe bilateral `SagittalTeal #19B3A6` Right vs `ContralateralAmber #F08C3A` Left, `tnum` tabular numerals, active-voice sentence-case copy).
- Built `PoseGoniometerCanvas.kt` (sub-pixel `ViewportCoordinateMapper`, confidence-weighted bones, joint-angle sector arcs, CoM plumb line, optional 43-marker cloud) and `KinematicsWaveformChart.kt` (interactive scrubbable bilateral trace).
- Supported both Portrait (`NavigationBar` + bottom control dock) and Landscape (`NavigationRail` + side telemetry panel) orientations.
- Verified `assembleDebug` (`app-debug.apk`), `apksigner verify`, 14 Android JUnit tests, and 4 Python `unittest` tests; authored `scripts/run_device_validation.ps1` and `docs/TEST_AND_VALIDATION_REPORT.md` for host USB device execution.
- Files touched: `app/src/main/java/com/kineticcap/mocap/MainActivity.kt`, `ui/**`, `app/src/test/**`, `scripts/*`, `docs/TEST_AND_VALIDATION_REPORT.md`, `README.md`.

**Next:** Commit atomic milestones and tag `v1.0.0-mvp` under `saurav997`.
