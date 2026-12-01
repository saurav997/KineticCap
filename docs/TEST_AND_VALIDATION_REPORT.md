# Tester Agent Verification & Device Validation Protocol Report

**Agent:** Tester Agent  
**Date:** 2026-12-01  
**Build Target:** `com.kineticcap.mocap` (`app/build/outputs/apk/debug/app-debug.apk`)

---

## 1. Automated Deep Verification Matrix (Executed & Verified)

| Test Suite | Scenario Covered | Result |
|------------|------------------|--------|
| `BiomechanicsAndKinematicsTest` | **Static T-Pose:** Bilateral knee extension ($<8^\circ$), shoulder abduction ($80^\circ\text{--}100^\circ$), Limb Symmetry Index ($\approx 100\%$) | **PASS** |
| `BiomechanicsAndKinematicsTest` | **Dynamic Deep Squat (2 Reps):** Peak knee flexion ($>95^\circ$), peak hip flexion ($>80^\circ$), Center-of-Mass vertical descent ($>15\text{ cm}$), hysteresis rep counter (`2 reps`) | **PASS** |
| `BiomechanicsAndKinematicsTest` | **Tilted & 180°-Inverted Camera Gravity Alignment:** Exact Euclidean femur length invariance ($<0.1\text{ mm}$ drift) + stance foot floor grounding ($Y \ge -0.01\text{ m}$) | **PASS** |
| `BiomechanicsAndKinematicsTest` | **OpenCap 43-Marker Augmenter:** Exact 43 `LaiUhlrich2022` marker names, lateral vs. medial epicondyle anatomical ordering, ASIS anterior to PSIS, anthropometric height scaling (`152 cm` vs. `196 cm`) | **PASS** |
| `BiomechanicsAndKinematicsTest` | **Degenerate Edge Cases:** Empty landmark arrays & zero-length collapsed skeletons produce zero `NaN`/`Infinity` values | **PASS** |
| `SignalFilteringAndOverlayTest` | **Confidence-Adaptive 1€ Filter:** $>60\%$ static jitter RMS suppression, `NaN`/`dt=0` resilience, single-frame $>0.65\text{ m}$ limb-swap spike damping | **PASS** |
| `SignalFilteringAndOverlayTest` | **Zero-Lag 4th-Order Butterworth (`filtfilt`):** $>80\%$ 18 Hz noise attenuation on 0.5 Hz squat wave with $\le 1$ frame peak phase shift; short-array & Nyquist clamping | **PASS** |
| `SignalFilteringAndOverlayTest` | **Portrait & Landscape Overlay Alignment:** `ViewportCoordinateMapper` center-crop pixel projection & front-camera horizontal mirroring | **PASS** |
| `ExportersAndOnnxPipelineTest` | **OpenSim `.trc`, `.mot`, `.bvh`, `.json` Exporters:** 131-column 43-marker TRC, 26-column `LaiUhlrich2022` MOT, 57-channel ZXY BVH, lossless JSON v2 round-trip, empty-session error guard | **PASS** |
| `ExportersAndOnnxPipelineTest` | **ONNX Runtime Pipeline:** CHW ImageNet bilinear normalization + RTMPose SimCC dual-axis Gaussian peak decoding $\to$ 33 3D landmarks | **PASS** |
| `backend/tests/test_pipeline.py` | **Python Offline Backend:** Multi-camera confidence-weighted SVD DLT triangulation ($<10^{-5}\text{ m}$ error), velocity cross-correlation sync lag recovery (`7 frames`), Butterworth TRC pipeline | **PASS** |

---

## 2. Physical USB Device Validation Protocol (`scripts/run_device_validation.ps1`)

> **Environment Note:** Within the automated build sandbox, `adb.exe` cannot bind to `%USERPROFILE%\.android` (`Permission denied`), so live physical-phone USB deployment could not be executed from inside the sandboxed runner. Execute `.\scripts\run_device_validation.ps1` from a standard host PowerShell terminal with a USB-debugging-enabled Android phone attached to capture hardware screenshots and thermal/FPS dumps.

### Step-by-Step Physical Phone Checklist
1. **Static Poses (2.5–3.0 m camera distance):**
   - T-pose (run **Calibrate → Capture neutral pose**), arms at sides, arms $90^\circ$ forward, parallel squat hold, single-leg balance.
   - Verify Teal (Right) and Amber (Left) bone overlays align with anatomical acromion, lateral epicondyle, greater trochanter, knee joint line, and lateral malleolus without left/right inversion.
2. **Dynamic Movements:**
   - Walking in place, 5 deep squats, overhead arm raises, forward lunges, chair sit-to-stand.
   - Confirm HUD telemetry stays at `25–30 fps` and perceived overlay lag remains `<150 ms`.
3. **Edge Cases:**
   - Crossed arms (partial occlusion — verify 1€ confidence damping prevents limb popping), backlit window, fast squat ascent, and live **Portrait ↔ Landscape** device rotation (verify `NavigationBar` switches cleanly to `NavigationRail` and `ViewportCoordinateMapper` preserves joint alignment).
4. **Session Replay & OpenSim Export:**
   - Tap **Record session**, perform 3 squats, tap **Save session**, open **Sessions**, scrub waveform chart across all 6 joint channels, and export `.trc`, `.mot`, `.bvh`, and `.json`. Load `.trc` in OpenSim 4.5 Preview Experimental Data (`LaiUhlrich2022`).
5. **5-Minute Thermal Stability:**
   - Monitor HUD `Thermal:` readout and run `adb shell dumpsys thermalservice` + `adb shell dumpsys gfxinfo com.kineticcap.mocap` after 5 minutes continuous capture.
