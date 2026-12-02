# Android Markerless Motion Capture App Specification

**Version:** 1.1  
**Date:** 2026-12-01  
**Purpose:** End-to-end specification for building a free, open-source Android application that delivers OpenCap-level (or better) markerless 3D kinematics and musculoskeletal dynamics from smartphone video.

> **Research Integrity Notice**  
> Every research section below is incomplete by nature. After reading each section, you are required to actively search for and document any additional features, capabilities, edge cases, failure modes, or improvements that were missed. The goal is a near-perfect app. Do not treat any list as exhaustive.

---

## 1. Reverse Engineering the OpenCap Codebase

### Primary Repositories

| Repository | URL | License | Role |
|------------|-----|---------|------|
| **opencap-core** | https://github.com/opencap-org/opencap-core | Apache 2.0 | Main processing pipeline (pose estimation → triangulation → LSTM marker augmenter → OpenSim IK) |
| **opencap-processing** | https://github.com/stanfordnmbl/opencap-processing | Apache 2.0 | Dynamic simulations, muscle-driven tracking, force estimation |
| **opencap-monocular** | https://github.com/utahmobl/opencap-monocular | Open source | Single-camera variant (WHAM + ViTPose + optimization) |
| Official site | https://opencap.ai | — | Web app, documentation, academic terms of use |

### Recommended Reverse-Engineering Workflow

1. **Clone and map the pipeline**
   ```bash
   git clone https://github.com/opencap-org/opencap-core.git
   cd opencap-core
   ```
   Study the six-stage orchestrator in `main.py`:
   - Camera calibration (`utilsChecker.py`)
   - Pose detection (`utilsDetector.py` — OpenPose or MMPose/HRNet containers)
   - Video synchronization (`utilsSync.py`)
   - 3D reconstruction / triangulation (`utilsChecker.py`)
   - Marker augmentation (`utilsAugmenter.py` + `MarkerAugmenter/LSTM/`)
   - OpenSim scaling + inverse kinematics (`utilsOpenSim.py`)

2. **Inspect the marker augmenter**
   - Location: `MarkerAugmenter/LSTM/`
   - Two bidirectional LSTM models (body + arm) that map ~20 sparse 3D video keypoints → 43 anatomical markers.
   - Versions: v0.0 through v0.3+ (v0.3 is the current default).

3. **Pose detection containers**
   - OpenPose Docker image and settings in `openpose/`
   - HRNet / MMPose Docker image in `mmpose/`
   - Default resolution and thresholds in `defaultOpenCapSettings.json`.

4. **Run locally for understanding**
   - Follow the README hardware requirements (CUDA GPU ≥ 4–8 GB).
   - Process sample sessions from the SimTK project or public examples.
   - Compare outputs (`.trc`, `.mot`, OpenSim model) against the web app.

5. **Related papers for ground truth understanding**
   - Uhlrich et al., *PLOS Computational Biology* (2023) — original OpenCap paper.
   - Falisse et al., *IEEE TBME* (2025) — improved marker enhancer.

**Note:** The official iOS app is closed-source. The open-source value is the processing pipeline, models, and OpenSim integration. Camera intrinsics for supported iPhones are pre-computed; Android requires its own calibration strategy.

### Research Completeness Prompt — Reverse Engineering
**Do not trust the repository list or workflow above as complete.**  
Actively explore the full GitHub organization, all branches, issues, pull requests, related SimTK projects, Dockerfiles, configuration files, and academic papers. List every additional repository, utility, preprocessing step, post-processing script, hidden feature flag, edge-case handler, or undocumented capability you discover. Document anything that could improve accuracy, robustness, or Android portability. The goal is to miss nothing that would make the app near-perfect.

---

## 2. OpenCap Features and Capabilities (Inventory)

### Data Collection
- Multi-device synchronized video recording (2+ iOS devices).
- Checkerboard-based extrinsic calibration.
- Neutral standing pose for subject-specific model scaling.
- Web-app guided workflow (QR pairing, field-of-view preview, recording control).
- Single-camera monocular mode (OpenCap Monocular).

### Computer Vision & Machine Learning
- 2D pose estimation with **OpenPose** (25 keypoints) or **HRNet** (via MMPose, WholeBody).
- Confidence-weighted multi-view triangulation (Direct Linear Transformation).
- Temporal synchronization via keypoint velocity cross-correlation (or arm-raise detection).
- **LSTM marker augmenter**: sparse 3D keypoints → dense 43-marker anatomical set (body + arm models).
- Subject height and mass as additional features to the LSTM.

### Biomechanical Analysis (OpenSim)
- Generic musculoskeletal model scaling (Lai/Uhlrich/Rajagopal-based, ~33 DOF, 80+ muscle-tendon units).
- Inverse kinematics → joint angles (rotational MAE ~4.5° in validation).
- Muscle-driven dynamic simulations (optimal control) for:
  - Ground reaction forces
  - Joint moments
  - Muscle activations and forces
- No force plates required.

### Outputs & Visualization
- TRC marker trajectories
- MOT joint kinematics
- Scaled `.osim` model
- Web-based 3D visualizer
- Export for further analysis

### Validation & Limitations (Known)
- Strongest on lower-limb and gait-related tasks included in training data.
- Upper extremity is simpler (limited shoulder complexity).
- Performance degrades on movements outside the marker-augmenter training distribution.
- Official deployment is iOS + cloud only; commercial use requires contacting authors.

### Research Completeness Prompt — Features & Capabilities
**This inventory is incomplete.**  
Systematically review the OpenCap website, all documentation, webinars, GitHub READMEs, issues, the PLOS paper, the monocular paper, SimTK downloads, and user forums. List every additional feature, supported activity, export format, visualization option, privacy control, error-handling behavior, or clinical use case that was missed. Also document known failure modes and any planned but unimplemented capabilities. The app should incorporate or improve upon every relevant capability.

---

## 3. Open-Source Alternatives for Each Major Feature

| OpenCap Feature | Recommended Open-Source Alternative(s) | Notes / Android Suitability |
|-----------------|----------------------------------------|-----------------------------|
| 2D Pose Estimation | **MediaPipe Pose** (Google), **MoveNet**, **RTMPose**, **ViTPose**, **YOLO-Pose**, **MMPose** (HRNet, RTMPose) | MediaPipe is the easiest high-quality on-device option for Android (TFLite / native). RTMPose and ViTPose offer higher accuracy. |
| Multi-view triangulation | **Anipose**, **Pose2Sim**, custom DLT / OpenCV, **FreeMoCap** | Pose2Sim and Anipose are mature Python pipelines that accept any 2D keypoints. |
| Marker augmentation / dense landmarks | Custom LSTM/Transformer (train on AMASS or public mocap), **SynthPose** approach, direct dense keypoint models | Can retrain a lightweight temporal model or use models that already predict denser keypoints. |
| 3D reconstruction from monocular video | **WHAM**, **SLAHMR**, **MotionBERT**, **MediaPipe** world landmarks, **MobilePoser** (IMU-assisted) | WHAM is used in OpenCap Monocular. MediaPipe gives metric 3D on-device. |
| Musculoskeletal modeling & IK | **OpenSim** (official, free), **MyoSuite**, **Biorbd**, **OpenSim-Python** bindings | OpenSim remains the gold standard; can be called via server or (with effort) embedded. |
| Dynamic / force estimation | OpenSim optimal control (as in opencap-processing), **MyoSuite**, physics-based tracking | Heavy; usually better as cloud or offline post-process. |
| Calibration | OpenCV checkerboard / ChArUco, **Anipose** calibration, custom Android Camera2 API intrinsics | Must implement for Android device diversity. |
| Real-time visualization | Unity, Godot, or custom OpenGL / Filament on Android; Blender for offline | On-device skeleton overlay is straightforward with MediaPipe. |
| Full end-to-end markerless pipeline | **Pose2Sim**, **FreeMoCap**, **Anipose** | These are the closest complete open-source alternatives to OpenCap. |

**Strong Android-native starting points:**
- Google **ML Kit Pose Detection** (33 landmarks, world-space 3D, on-device).
- **Mimic** (example Android-native mocap engine using ML Kit → BVH).
- **MediaPipe** solutions for pose + hands + face.

### Research Completeness Prompt — Open-Source Alternatives
**Do not treat the alternatives table as complete or current.**  
Search GitHub, Papers with Code, arXiv, Android ML model hubs, and recent biomechanics repositories for superior or complementary open-source tools. List every additional pose estimator, temporal model, monocular 3D method, calibration library, visualization engine, or full pipeline that could improve accuracy, speed, robustness, or on-device performance. Explicitly note any model released after the original OpenCap papers that should replace entries above. The target is the best possible open-source stack, not the one listed here.

---

## 4. Encouragement to Find Better Alternatives & Missed Features

**This specification is a starting point, not a ceiling.**

The models and architectures available in late 2026 are already superior in many dimensions to the original OpenCap design (2022–2023):

- Newer pose estimators (RTMPose, ViTPose, DWPose, etc.) outperform OpenPose and early HRNet on accuracy, speed, and keypoint density.
- Transformer-based temporal models often beat LSTMs for marker refinement.
- Monocular 3D methods (WHAM, 4D-Humans, MotionBERT, etc.) have improved dramatically.
- On-device inference (MediaPipe, TFLite, ONNX Runtime, Qualcomm AI Hub, etc.) makes real-time Android performance practical.
- Hybrid approaches (vision + phone IMU) can resolve scale and drift better than pure vision.

**You are explicitly encouraged to:**
- Replace any component listed above with a better open-source model you discover.
- Train or fine-tune your own marker augmenter on more diverse data.
- Experiment with single-camera real-time pipelines instead of multi-view cloud processing.
- Contribute improvements back to the open-source community.
- Ignore parts of this spec if a cleaner, simpler, or more accurate approach emerges during implementation.

### Research Completeness Prompt — Overall Perfection
**Actively list every additional feature that would make this app near-perfect.**  
Consider (but do not limit yourself to): real-time multi-person tracking, clothing/occlusion robustness, clinical reporting templates, longitudinal progress dashboards, activity auto-classification, injury-risk scoring, integration with wearable IMUs, offline-first operation, accessibility features, multi-language support, advanced privacy controls, automatic quality scoring of recordings, comparison to normative data, export to common clinical formats, and any other capability found in commercial or research markerless systems. Document each missed item and propose how to implement or improve it.

The goal is a high-quality Android markerless mocap tool, not a line-by-line clone of OpenCap.

---

## 5. Proposed Android App — End-to-End Specification

### High-Level Architecture Options

**Option A — On-device first (recommended for MVP)**
1. CameraX or Camera2 capture.
2. MediaPipe Pose (or RTMPose via ONNX) for real-time 2D/3D landmarks.
3. Optional lightweight temporal smoother or simple marker augmenter.
4. On-device skeleton overlay + basic joint-angle estimation.
5. Export TRC / BVH / JSON for later OpenSim processing on desktop.

**Option B — Hybrid (closer to OpenCap fidelity)**
1. Multi-phone or phone + external camera recording.
2. Upload videos to a self-hosted or local Python pipeline (Pose2Sim or adapted opencap-core).
3. Return kinematics and visualizations to the phone.

**Option C — Full monocular research mode**
- Integrate or wrap OpenCap Monocular / WHAM-style pipeline (server-side or quantized on-device).

### Core User Features (MVP → Advanced)

| Priority | Feature | Description |
|----------|---------|-------------|
| P0 | Real-time pose overlay | Live skeleton on camera feed |
| P0 | Record & export video + keypoints | Save session for offline analysis |
| P0 | Basic joint angles | Hip, knee, ankle, shoulder, elbow (2D or approximate 3D) |
| P1 | Calibration helper | Checkerboard or known-size object guidance |
| P1 | Subject scaling | Height input → simple model scaling |
| P1 | Session library & playback | Review past recordings with skeleton |
| P2 | Multi-view sync | Two-phone recording or phone + external |
| P2 | Dense marker / OpenSim export | TRC + instructions or cloud processing |
| P2 | Muscle / force estimates | Via server-side OpenSim simulation |
| P3 | Activity classification | Walking, squat, sit-to-stand, etc. |
| P3 | Longitudinal tracking | Progress charts over time |

### Technical Stack Recommendations

- **Language / Framework:** Kotlin + Jetpack Compose
- **Camera:** CameraX
- **On-device ML:** MediaPipe Tasks, TensorFlow Lite, or ONNX Runtime
- **3D visualization:** Filament, Sceneform, or Unity as a library
- **Export formats:** JSON, CSV, TRC, BVH, MOT
- **Backend (optional):** FastAPI + adapted Pose2Sim or opencap-core
- **Storage:** Room database for sessions + encrypted local files

### Privacy & Ethics
- Default to fully on-device processing.
- Explicit consent for any cloud upload.
- No facial recognition beyond optional anonymized pose.
- Clear academic / non-commercial use guidance if reusing OpenCap models.

### Research Completeness Prompt — App Features & Architecture
**The feature list and architecture options above are incomplete.**  
Review commercial markerless systems, clinical motion-analysis software, recent Android ML apps, and user needs in rehabilitation, sports, and research. List every additional user-facing feature, technical capability, edge-case handler, or architectural improvement that would move the app from “good” to “near-perfect.” Prioritize items that improve accuracy, usability, reliability, or clinical utility.

---

## 6. Implementation Roadmap

1. **Week 1–2:** Real-time MediaPipe pose overlay + recording + export.
2. **Week 3–4:** Basic joint-angle calculation + session playback.
3. **Week 5–6:** Calibration tools + improved 3D consistency.
4. **Ongoing:** Evaluate RTMPose / ViTPose, experiment with temporal models, connect to OpenSim pipeline, explore monocular 3D methods.

### Research Completeness Prompt — Roadmap
**Treat the roadmap as a draft only.**  
After completing the research completeness checks above, revise the roadmap to include every high-value missed feature. Add milestones for accuracy validation against marker-based systems, user testing with clinicians, and continuous model upgrades.

---

## 7. References & Starting Links

- OpenCap core: https://github.com/opencap-org/opencap-core
- Pose2Sim: https://github.com/perfanalytics/pose2sim
- FreeMoCap: https://github.com/freemocap/freemocap
- MediaPipe Pose: https://developers.google.com/mediapipe/solutions/vision/pose_landmarker
- OpenSim: https://simtk.org/projects/opensim
- OpenCap Monocular: https://github.com/utahmobl/opencap-monocular

### Research Completeness Prompt — References
**Expand this list.**  
Add every additional high-quality paper, repository, dataset (AMASS, etc.), Android library, or clinical guideline you discover during the completeness checks above.

---

**Final note:** Build the best tool you can. Use this document as a map, not a prison. Better models, cleaner architectures, and novel ideas are welcome and expected. After every section, list what was missed so the final app approaches perfection.
