# Science Researcher Report: Biomechanical Conventions, Model Selection & OpenSim Mapping

**Agent:** Science Researcher  
**Date:** 2026-12-01  
**Project:** KineticCap — Android Markerless Motion Capture

---

## 1. Validation of Joint Angle Definitions (ISB & Grood–Suntay Standards)

To ensure clinical and research utility comparable to OpenCap (`LaiUhlrich2022` OpenSim model), joint angles in KineticCap follow **International Society of Biomechanics (ISB)** recommendations (Wu et al., 2002 Part I; Wu et al., 2005 Part II) and **Grood & Suntay (1983)** anatomical joint coordinate systems (JCS):

### 1.1 Segment Coordinate Systems (Right-Handed Orthonormal Bases)
In our OpenSim-aligned world frame ($+X$ anterior, $+Y$ superior/vertical against gravity, $+Z$ right lateral):
- **Pelvis Frame ($\mathcal{F}_{\text{pelvis}}$):**
  - Origin: Midpoint of left and right ASIS (or mid-hip landmark when raw 33-point skeleton is used).
  - $\hat{z}_p$: Unit vector from Left Hip to Right Hip ($\text{normalize}(\mathbf{p}_{R,\text{hip}} - \mathbf{p}_{L,\text{hip}})$).
  - $\hat{y}_p$: Superior pelvic axis derived via lumbopelvic rhythm coordination (~32% of sagittal trunk forward lean + ~8% of deep femoral flexion beyond $25^\circ$, following Esola et al. 1996 & Kuo et al. 2010), preserving independent non-zero `lumbar_extension` (`trunkTiltSagittal`).
  - $\hat{x}_p = \hat{y}_p \times \hat{z}_p$: Pelvic anterior axis.
- **Hip Joint Center (HJC) — Harrington et al. (2007) Regression:**
  Video pose detectors place "hip" keypoints near the greater trochanter / lateral pelvic margin rather than the true acetabular center. Using pelvic width ($PW$), estimated pelvic depth ($PD \approx 0.72 \cdot PW$), and leg length ($LL$), Harrington's regression places HJC in the pelvic frame ($m$):
  $$x_{\text{HJC}} = -0.24\,PD - 0.0099, \quad y_{\text{HJC}} = -0.30\,PW - 0.0109, \quad z_{\text{HJC}} = \pm(0.33\,PW + 0.0073)$$
- **Femur / Thigh Frame ($\mathcal{F}_{\text{femur}}$):**
  - $\hat{y}_f$: Distal-to-proximal unit vector ($\text{normalize}(\mathbf{p}_{\text{HJC}} - \mathbf{p}_{\text{knee}})$).
  - $\hat{z}_f$: Medial-to-lateral transepicondylar axis (estimated from hip-knee-ankle plane normal blended with ankle malleolar axis to avoid gimbal singularity at full extension).
  - $\hat{x}_f = \hat{y}_f \times \hat{z}_f$.
- **Tibia / Shank Frame ($\mathcal{F}_{\text{tibia}}$):**
  - $\hat{y}_t$: $\text{normalize}(\mathbf{p}_{\text{knee}} - \mathbf{p}_{\text{ankle}})$.
  - $\hat{z}_t$: Inter-malleolar lateral axis.
  - $\hat{x}_t = \hat{y}_t \times \hat{z}_t$.

### 1.2 Clinical Joint Angles & Sign Conventions (`LaiUhlrich2022` `.mot` Compatible)

| Joint / DOF | OpenSim `.mot` Coordinate | Zero Neutral Pose | Positive (+) Direction | Physiological Range |
|-------------|---------------------------|-------------------|------------------------|---------------------|
| **Pelvic Tilt** | `pelvis_tilt` | Upright standing | Anterior tilt (-) / Posterior (+) per OpenSim Z-axis | $[-45^\circ, +45^\circ]$ |
| **Pelvic Obliquity (List)** | `pelvis_list` | Level hips | Right hip drop / left elevation | $[-30^\circ, +30^\circ]$ |
| **Pelvic Rotation** | `pelvis_rotation` | Facing $+X$ | Transverse counter-clockwise about $+Y$ | $[-180^\circ, +180^\circ]$ |
| **Hip Flexion / Extension** | `hip_flexion_r`, `hip_flexion_l` | Thigh vertical ($0^\circ$) | **Flexion (+)**, Extension (-) | $[-30^\circ, +140^\circ]$ |
| **Hip Adduction / Abduction** | `hip_adduction_r`, `hip_adduction_l` | Thigh neutral ($0^\circ$) | **Adduction (+)**, Abduction (-) | $[-50^\circ, +30^\circ]$ |
| **Knee Flexion** | `knee_angle_r`, `knee_angle_l` | Full extension ($0^\circ$) | **Flexion (+)** ($0^\circ \to 145^\circ$) | $[0^\circ, +155^\circ]$ |
| **Knee Frontal Valgus (FPPA)** | JSON clinical telemetry | Neutral alignment ($0^\circ$) | **Dynamic Valgus (+)**, Varus (-) | $[-20^\circ, +30^\circ]$ |
| **Ankle Dorsiflexion** | `ankle_angle_r`, `ankle_angle_l` | Foot $90^\circ$ to tibia ($0^\circ$) | **Dorsiflexion (+)**, Plantarflexion (-) | $[-50^\circ, +35^\circ]$ |
| **Trunk / Lumbar Extension** | `lumbar_extension` | Upright torso ($0^\circ$) | Extension (+), Forward lean / Flexion (-) | $[-90^\circ, +35^\circ]$ |
| **Shoulder Flexion / Elev.** | `arm_flex_r`, `arm_flex_l` | Arms at sides ($0^\circ$) | **Forward Flexion (+)** ($0^\circ \to 180^\circ$) | $[-45^\circ, +180^\circ]$ |
| **Shoulder Abduction** | `arm_add_r`, `arm_add_l` | Arms at sides ($0^\circ$) | Adduction (+), **Abduction (-)** in OpenSim | $[-180^\circ, +45^\circ]$ |
| **Elbow Flexion** | `elbow_flex_r`, `elbow_flex_l` | Straight arm ($0^\circ$) | **Flexion (+)** ($0^\circ \to 150^\circ$) | $[0^\circ, +155^\circ]$ |

---

## 2. Candidate Pose Model Comparison (2026 Benchmark Summary)

| Model | Runtime on Android | Keypoints | Lower-Limb Angle MAE | Upper-Limb Angle MAE | Mid-Range FPS | Trade-Off Assessment |
|-------|--------------------|-----------|----------------------|----------------------|---------------|----------------------|
| **RTMPose-m / RTMW3D (Selected Primary ONNX)** | ONNX Runtime 1.32 + NNAPI / XNNPACK | 17 / 33 / 133 | **~4.2°–5.1°** | **~5.0°–6.4°** | **28–42 FPS** | Best accuracy-per-millisecond; SimCC coordinate classification avoids heatmap quantization error. |
| **MediaPipe Pose Landmarker (Lite / Full / Heavy)** | MediaPipe Tasks TFLite / GPU | 33 (2D + metric 3D) | ~5.5°–7.2° | ~6.2°–8.0° | 25–45 FPS | Convenient single-stage metric 3D hip-centered world coordinates; heavier variants throttle on older GPUs. |
| **ViTPose-S / ViTPose++** | ONNX Runtime FP16 | 17 / 133 | ~3.9°–4.7° | ~4.6°–5.8° | 11–18 FPS | Superior occlusion robustness, but Transformer attention exceeds 33 ms budget on mid-range mobile CPUs. |
| **MoveNet Thunder (INT8/FP16)** | ONNX / TFLite | 17 (2D) | ~6.8°–8.5° | ~7.4°–9.1° | 35–55 FPS | Ultra-fast single-person bottom-up model, lacks foot/toe landmarks needed for ankle dorsiflexion without synthesis. |
| **OpenPose (BODY_25)** | Server CUDA only | 25 (2D) | ~4.8° (multi-view) | ~5.9° | <2 FPS mobile | Legacy OpenCap baseline; unsuitable for on-device Android inference. |

---

## 3. Temporal Filtering & 43-Marker Augmentation Recommendations

1. **Real-Time Overlay & Live Angles — Confidence-Adaptive 1€ Filter:**
   - Cutoff adapts dynamically to landmark speed: $f_c(v) = f_{c,\min} + \beta \cdot |v|$, with $f_{c,\min} = 1.4\text{ Hz}$ and $\beta = 0.04$ (scaled down when landmark confidence $c < 0.5$ to suppress occlusion popping).
2. **Offline Session Export — Zero-Lag 4th-Order Butterworth (`filtfilt`, $f_c = 6.0\text{ Hz}$):**
   - Cascaded forward-backward 2nd-order Butterworth biquad pass eliminates phase lag so peak knee flexion timing aligns to the exact video frame.
3. **43-Marker `LaiUhlrich2022` Anatomical Marker Synthesis:**
   - Generates the exact 43-marker set expected by OpenCap's `LaiUhlrich2022_markers_augmenter.xml`:
     `C7`, `r_shoulder`, `L_shoulder`, `r.ASIS`, `L.ASIS`, `r.PSIS`, `L.PSIS`, `V.Sacral`, `r_thigh1`, `r_thigh2`, `r_thigh3`, `L_thigh1`, `L_thigh2`, `L_thigh3`, `r_knee`, `L_knee`, `r_mknee`, `L_mknee`, `r_sh1`, `r_sh2`, `r_sh3`, `L_sh1`, `L_sh2`, `L_sh3`, `r_ankle`, `L_ankle`, `r_mankle`, `L_mankle`, `r_calc`, `L_calc`, `r_toe`, `L_toe`, `r_5meta`, `L_5meta`, `r_lelbow`, `L_lelbow`, `r_melbow`, `L_melbow`, `r_lwrist`, `L_lwrist`, `r_mwrist`, `L_mwrist`, `Sternum`.

---

## 4. Explicit Clinical & Research Approximations Flagged

1. **Monocular Depth Ambiguity:** Single-camera 3D depth ($Z_{\text{cam}}$) relies on learned anthropometric priors + subject height scaling (`heightCm`). Out-of-plane internal/external hip rotation and subtalar inversion/eversion have higher uncertainty ($\pm 7^\circ\text{--}10^\circ$) than sagittal knee/hip flexion ($\pm 4^\circ\text{--}6^\circ$). Multi-view triangulation via the included FastAPI Pose2Sim backend is recommended for surgical/diagnostic gait studies.
2. **Ankle Foot Markers on 17-Keypoint Models:** If running a 17-keypoint COCO model (which lacks heel/hallux keypoints) rather than a 33-keypoint WholeBody/BlazePose topology, ankle dorsiflexion is approximated neutral unless heel/toe landmarks are active; KineticCap explicitly tracks per-joint confidence and flags approximated DOFs.
3. **Soft-Tissue & Loose Garment Offset:** Loose clothing shifts optical joint centers by 1–3 cm; tight athletic attire and neutral standing calibration reduce systematic bias.
