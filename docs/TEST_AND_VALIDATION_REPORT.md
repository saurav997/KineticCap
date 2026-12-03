# Tester Agent Verification & Device Validation Protocol Report

**Agent:** Tester Agent  
**Date:** 2026-12-01  
**Build Target:** `com.kineticcap.mocap` (`app/build/outputs/apk/debug/app-debug.apk`)

---

## 1. Automated Deep Verification Matrix (Executed & Verified)

| Test Suite | Scenario Covered | Result |
|------------|------------------|--------|
| `BiomechanicsAndKinematicsTest` | **Static T-Pose & Shoulder Pole Stability:** Bilateral knee extension ($<8^\circ$), shoulder abduction ($82^\circ\text{--}98^\circ$), zero gimbal explosion across T-pose ($\pm Z$) and $90^\circ$ Arms-Forward ($+X$) poles | **PASS** |
| `BiomechanicsAndKinematicsTest` | **Lumbopelvic Rhythm & Forward Trunk Lean:** $45^\circ$ sagittal bow produces non-zero `lumbar_extension` ($22^\circ\text{--}38^\circ$) and anterior pelvic tilt ($-22^\circ\text{ to }-8^\circ$) | **PASS** |
| `BiomechanicsAndKinematicsTest` | **Dynamic Deep Squat (2 Reps):** Peak knee flexion ($>95^\circ$), peak hip flexion ($>80^\circ$), lumbar lean ($>10^\circ$), CoM descent ($>15\text{ cm}$), hysteresis rep counter (`2 reps`), LSI ($\ge 95\%$) | **PASS** |
| `BiomechanicsAndKinematicsTest` | **IMU Gravity Pitch/Roll & Landscape Mapping:** $20^\circ$ downward camera pitch corrects sagittal tilt with $0^\circ$ false coronal roll; `ROTATION_90` & `ROTATION_270` keep 3D skeleton upright | **PASS** |
| `BiomechanicsAndKinematicsTest` | **Neutral Pose Calibration Offsets:** Standing neutral capture stores and applies bounded joint zeroing biases (`neutralHip/Knee/AnkleOffsetDeg`) | **PASS** |
| `BiomechanicsAndKinematicsTest` | **OpenCap 43-Marker Augmenter & Degenerate Guards:** Exact 43 `LaiUhlrich2022` marker names, lateral/medial epicondyle ordering, ASIS anterior to PSIS, zero `NaN`/`Infinity` on collapsed inputs | **PASS** |
| `SignalFilteringAndOverlayTest` | **Confidence-Adaptive 1€ & Zero-Lag Butterworth (`filtfilt`):** $>60\%$ jitter suppression, $>80\%$ 18 Hz noise attenuation with $\le 1$ sample lag, low-cutoff linear ramp fidelity, 2D+3D session smoothing | **PASS** |
| `SignalFilteringAndOverlayTest` | **`TextureView` Matrix $\equiv$ `ViewportCoordinateMapper` Equivalence:** Sub-pixel ($<0.05\text{ px}$) preview-to-overlay alignment across Portrait, Landscape-Left, Landscape-Right, Upside-Down, Phone (`90°/270°`), and Tablet (`0°`) sensors | **PASS** |
| `ExportersAndOnnxPipelineTest` | **OpenSim `.trc`, `.mot`, `.bvh`, `.csv`, `.json` Exporters:** 131-column TRC, 26-column MOT, 57-channel Butterworth BVH, 26-column CSV, lossless JSON v2 round-trip | **PASS** |
| `ExportersAndOnnxPipelineTest` | **ONNX 4-Tap Bilinear Letterbox, ROI Tracker & COCO-17 3D Chirality:** True 4-tap bilinear interpolation, 16:9 letterbox + zoomed ROI un-mapping, right-handed frontal chirality (`pelvisRotation ≈ 0°`), foreshortened squat depth ($>75^\circ$) | **PASS** |
| `backend/tests/test_pipeline.py` | **Python Offline Backend:** SVD DLT triangulation ($<10^{-5}\text{ m}$) + behind-camera cheirality rejection, unequal-length stream sync (`lag = 55`), Butterworth `.trc` + `.mot` output, HTTP query-string routing | **PASS** |

---

## 2. Physical USB Device Validation Protocol (`scripts/run_device_validation.ps1`)

> **Environment Note:** Within the automated build sandbox, `adb.exe` cannot bind to `%USERPROFILE%\.android` (`Permission denied`), so live physical-phone USB deployment could not be executed from inside the sandboxed runner. Execute `.\scripts\download_models.ps1` followed by `.\gradlew.bat assembleDebug` and `.\scripts\run_device_validation.ps1` from a standard host PowerShell terminal with a USB-debugging-enabled Android phone attached.

### Step-by-Step Physical Phone Checklist
1. **Static Poses (2.5–3.0 m camera distance):**
   - T-pose (run **Calibrate -> Capture neutral pose** with live camera preview), arms at sides, arms $90^\circ$ forward, parallel squat hold, single-leg balance.
   - Verify Teal (Right) and Amber (Left) bone overlays align with anatomical acromion, lateral epicondyle, greater trochanter, knee joint line, and lateral malleolus without left/right inversion on both rear and front cameras.
2. **Dynamic Movements:**
   - Walking in place, 5 deep squats, overhead arm raises, forward lunges, chair sit-to-stand.
   - Confirm HUD telemetry stays at `25–30 fps` and perceived overlay lag remains `<150 ms`.
3. **Edge Cases:**
   - Crossed arms (partial occlusion — verify 1€ confidence damping prevents limb popping), backlit window, fast squat ascent, camera front/rear switching, and live **Portrait <-> Landscape** device rotation.
4. **Session Replay, Offline Server & OpenSim Export:**
   - Tap **Record session**, perform 3 squats, tap **Save session**, open **Sessions**, drag-scrub the waveform chart across all 6 joint channels, and export `.trc`, `.mot`, `.bvh`, `.csv`, and `.json` (plus optional **Process on server** against `python backend/server.py`).
5. **5-Minute Thermal Stability:**
   - Monitor HUD `Thermal:` readout and run `adb shell dumpsys thermalservice` + `adb shell dumpsys gfxinfo com.kineticcap.mocap` after 5 minutes continuous capture.
