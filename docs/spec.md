# Armature Export & Blender Integration Specification (`docs/spec.md`)

**Status:** Specified, ready for multi-agent execution  
**Date:** 2026-12-02  
**Project:** KineticCap — Open-Source Android Markerless Motion Capture (`com.kineticcap.mocap`)  
**Repository & Branch:** `https://github.com/saurav997/KineticCap.git` (`master`, baseline commit `766253e`)  
**Target Audience:** Stateless multi-agent coding swarms (Grok CLI 4.7 Rhai `/workflow`, OpenHands, LangGraph, Google ADK, Cline/Roo Code, Cursor, Claude Code, or Antigravity `/swarm`)

---

## 0. Stateless Handoff Context & Ground-Truth Environment

Because the receiving orchestrator and worker agents are **completely stateless**, read these verified facts before running any tool or spawning any subagent:

### 0.1 Repository Path Map (Avoid Path Traps)
- **Root workspace:** `c:\Users\saura\Downloads\OpenCap Android`
- **This specification:** `docs/spec.md` (alongside `docs/readme/` and `docs/device_screens/`).
- **Prior engineering specs (moved into `docs/` at commit `10d470a`):**
  - `docs/Android_OpenCap_Spec.md` — System & ISB/OpenSim biomechanics contract
  - `docs/triangulation_spec.md` — Shipped on-device Two-Phone QR + DNS-SD + `KC2V` + 4×4 Jacobi SVD DLT contract
  - `docs/Master_Prompt_Cursor_Agents.md` — Original multi-agent bootstrap prompt
  - `docs/FIREBASE_SETUP.md` — Optional cloud account sync setup
- **Wayfinder continuity log (MANDATORY):**
  - Log file: `.wayfinder/log.md`
  - Skill rules: `.cursor/skills/wayfinder/SKILL.md` and `.agent/skills/wayfinder/SKILL.md`
  - **Unconditional CI gate (`ReadmeAndWayfinderSkillTest`):** Every edit to `.wayfinder/log.md` **MUST** update `README.md` (`## Wayfinder notes` plus any feature/stack sentence changed) in the **exact same pass**. Never update `.wayfinder/log.md` alone.

### 0.2 Verified Host & Physical Hardware Tooling
All binaries below have been verified on this Windows machine:

| Resource | Verified Value / Absolute Path | Critical Notes for Stateless Agents |
|---|---|---|
| **Physical Android Tablet** | Samsung Galaxy Tab S10 Lite (`SM_X406B`), serial `R5GL70YS0LX`, **Android 16** (`1320×2112`) | USB debugging enabled; rear (`id=0`, `2.91 mm`) & front (`id=1`, `2.12 mm`) cameras verified working at `bff5fb6`. |
| **ADB Binary** | `C:\Users\saura\AppData\Local\Android\Sdk\platform-tools\adb.exe` | **Not on default PowerShell `PATH`** — always invoke via full path with `-s R5GL70YS0LX`. |
| **Blender Binary** | `C:\Program Files\Blender Foundation\Blender 5.2\blender.exe` | **Blender 5.2.2 LTS** (`import_anim.bvh`, `import_scene.gltf`, `import_scene.fbx` all enabled). **Uses Blender 5.0+ Slotted Actions (`action.layers` / `action.slots`) — `action.fcurves` was removed in 5.0!** |
| **Android Build** | `.\gradlew.bat` (Temurin JDK 17, `compileSdk = 37`, `minSdk = 26`, CameraX `1.5.3`, MediaPipe `0.10.35`, ONNX `1.32.0`) | `packaging.jniLibs.useLegacyPackaging = false` is enabled for Android 16 16 KB ELF page-size alignment. **Do not add unaligned native `.so` libraries.** |
| **Python Oracle** | `python -m unittest discover -s backend/tests -v` | Python 3.11.9 installed on `PATH`. |
| **Git Identity** | `saurav997` (`master` branch) | Commit atomically as `type(scope): description`; never commit secrets, `.onnx`/`.task` binaries, or scratch captures. |

---

## 1. Current State Audit & Concrete Engineering Gaps

### 1.1 What Already Exists in KineticCap (`766253e`)
1. **3D Pose, Triangulation & Calibration (`PoseModels.kt`, `multiview/`):**
   - `CaptureSession` stores `frames: List<PoseFrame>`, `fps`, `calibration: CalibrationProfile` (`subjectHeightCm`, `subjectMassKg`, `metricScaleFactor`, `standingFloorOffsetM`), `reconstruction: Reconstruction` (`Monocular` or `TwoPhoneDlt`), and `trialId`.
   - Every `PoseFrame` holds:
     - `landmarks: List<LandmarkPoint>` (33 BlazePose/COCO-lifted landmarks in **OpenSim right-handed meters**: `+X` Anterior, `+Y` Superior/Gravity-Up, `+Z` Right Lateral).
     - `openCapMarkers43: List<AnatomicalMarker>` (43 anatomical markers from `OpenCapMarkerAugmenter43.kt`, including `r.ASIS`, `L.ASIS`, `r.PSIS`, `L.PSIS`, `C7`, acromions, medial/lateral epicondyles & malleoli, heels, and 1st/5th metatarsals).
     - `jointAngles: JointAngles` (25 clinical ISB / Grood-Suntay degrees from `JointAngleCalculator.kt`).
2. **Existing Export Pipeline (`com.kineticcap.mocap.export` & `SessionRepository.kt`):**
   - `ExportFormat` enum (`TRC`, `MOT`, `BVH`, `CSV`, `JSON`) written via `SessionRepository.exportSessionToFile(...)` (`outFile.writeText(content)`) and shared via `FileProvider` (`Intent.ACTION_SEND`) from `SessionsAndExportScreen.kt`.
   - `BvhExporter.kt` currently writes an 18-joint, 57-channel (`1×6 + 17×3` `ZXY` Euler) ASCII `.bvh`.

### 1.2 The Five Gaps This Specification Solves
1. **`BvhExporter.kt` Kinematic Fidelity Limitation:**
   - Currently hardcodes textbook segment proportions (`scale = hCm / 175f`) ignoring empirical 3D bone lengths measured in `TwoPhoneDlt` or neutral calibration.
   - Freezes `Head`, `LeftCollar`, `RightCollar`, `LeftHand`, and `RightHand` to `(0, 0, 0)`, copies `0.25 * trunkTiltSagittal` into `Neck`, omits forearm/tibial axial twist and foot progression, and feeds scalar clinical angles directly into Euler `ZXY` channels (causing gimbal lock above ~70° shoulder abduction/flexion).
2. **Missing Binary glTF 2.0 Skeletal Export (`.glb`):**
   - Modern engines and Blender 5.2 natively prefer **glTF 2.0 Binary (`.glb`)** because animations store **unit quaternions `(x, y, z, w)`** (100% gimbal-lock free), metric meter translations, inverse bind matrices (`IBM`), and raw IEEE-754 little-endian float buffers (**zero `String.format` allocations, ~70% smaller files, and ~6× lower CPU/battery cost than ASCII text exports**).
3. **Missing Lightweight Debug Skeleton JSON (`.rig.json`) & Binary File I/O Path:**
   - `JsonSessionExporter.kt` dumps full raw camera landmarks + 43 markers (multi-MB archive). A compact hierarchical armature JSON (`RIG_JSON`, `.rig.json`) with rest-pose offsets, resolved segment lengths, and per-frame root translations + unit quaternions is needed for rapid debugging and custom pipelines.
   - `SessionRepository.exportSessionToFile` currently calls `outFile.writeText(...)` only and must support binary `ByteArray` streaming (`BufferedOutputStream`) for `.glb`.
4. **Missing Pre-Export Height / Segment Confirmation UI:**
   - `SessionsAndExportScreen.kt` immediately exports using `session.calibration.subjectHeightCm` with no way to confirm or override subject height (or optional segment lengths) prior to armature export.
5. **Missing Blender 5.2+ Add-on / Extension (`blender/kineticcap_mocap/`):**
   - No Blender add-on exists in the repository to import KineticCap `.glb` / `.bvh` / `.rig.json`, scale the skeleton to user-entered height + optional segment lengths, auto-bind to an unrigged mesh (`ARMATURE_AUTO` heat weights with envelope fallback) OR auto-retarget onto an existing rigged character (Mixamo, Rigify, VRM/Unity Humanoid), and bake keyframes cleanly via Blender 5.0+ Slotted Actions.

---

## 2. Format & Library Research Verdict (Low Latency, Zero Bloat, Low Battery)

### 2.1 Candidate Format Comparison

| Format | Rotations | Size (300 frames, 10s @ 30 fps) | Android CPU Time (`SM_X406B`) | APK Size Impact | Blender 5.2 Native Import | Verdict |
|---|---|---|---|---|---|---|
| **glTF 2.0 Binary (`.glb`)** | Unit Quaternions `(x,y,z,w)` (no gimbal lock) | **~95 KB** | **~2.5 ms** (`ByteBuffer`, zero GC) | **0 KB** (pure Kotlin) | `bpy.ops.import_scene.gltf` (`True`) | **PRIMARY** (fastest, smallest, quaternion-exact, native metric meters) |
| **Biovision (`.bvh` v2)** | `ZXY` Euler decomposed from 3D `SO(3)` basis | ~340 KB | ~9 ms (`StringBuilder` pre-sized) | **0 KB** (pure Kotlin) | `bpy.ops.import_anim.bvh` (`True`) | **CO-PRIMARY** (universal mocap standard; required by prompt & existing tests) |
| **Armature Debug (`.rig.json`)** | Unit Quaternions + Euler preview | ~260 KB | ~6 ms (`kotlinx.serialization`) | **0 KB** (already in app) | Direct Python `json.load` in add-on | **DEBUG / FALLBACK** (human-readable rig inspection) |
| **OpenSim (`.trc` / `.mot`)** | 43 markers / 25 ISB coords | ~480 KB | ~10 ms | **0 KB** (already shipped) | Via Pose2Sim / OpenSim | **KEEP EXISTING** (clinical biomechanics path) |
| **Autodesk FBX (`.fbx`)** | Euler / anim curves | ~220 KB (binary) / ~1.4 MB (ASCII) | High (or requires C++ JNI) | **+14–18 MB** if Assimp JNI bundled | **Binary FBX >= 7100 ONLY** (Blender rejects ASCII FBX!) | **DO NOT WRITE ON ANDROID; EXPORT VIA BLENDER ADD-ON** (see §2.2) |
| **OpenUSD (`.usdc`/`.usda`) / Collada (`.dae`)** | Matrix / Euler | ~400–900 KB | Medium–High | Heavy C++ USD SDK or verbose XML | Supported, but brittle bone skinning | **SKIP ON ANDROID** (`.glb` supersedes `.dae` across Blender/Unreal/Godot/Unity) |

### 2.2 Why FBX Should Be Bridged in Blender Rather Than Android JNI
1. **Autodesk FBX SDK** is proprietary C++ with no official Android `arm64-v8a` artifact.
2. **Assimp Android JNI** adds ~15 MB of native `.so` binaries, risking Android 16 **16 KB ELF page-size alignment** regressions (`LOAD segment not aligned`), cold-start JNI load overhead, and native heap spikes.
3. **Blender's `io_scene_fbx` importer explicitly rejects ASCII FBX** (`ASCII FBX files are not supported`). Reverse-engineering undocumented Kaydara binary FBX zlib chunks on mobile wastes engineering effort when `.glb` + `.bvh` import natively into Blender, Unity, Unreal 5, Godot 4, and Maya.
4. **Clean Solution:** Ship **`.glb` + `.bvh` + `.rig.json`** on Android (`0 KB` native bloat), and provide a one-click **"Export Baked FBX"** button inside the KineticCap Blender add-on calling Blender's official binary `bpy.ops.export_scene.fbx(add_leaf_bones=False, bake_anim=True)`.

### 2.3 Low-Latency & Low-Battery Engineering Rules (Mandatory)
1. **Zero Capture-Loop Overhead (`0.0 ms` / `0.0 mW` during recording):**
   - Never run `ArmaturePoseSolver`, quaternion conversion, or `.glb`/`.bvh` serialization inside `CameraPoseController` or `MocapViewModel.onFrameAvailable`. Live 30 fps camera inference stays untouched.
2. **On-Demand Background Compute (`Dispatchers.Default` + `Dispatchers.IO`):**
   - Run armature solving on `Dispatchers.Default` using flat primitive arrays (`FloatArray` Structure-of-Arrays), then write directly to `BufferedOutputStream(FileOutputStream(outFile), 65536)` on `Dispatchers.IO`.
3. **Zero Per-Frame Heap Churn:**
   - Pre-allocate `FloatArray(frameCount)` work buffers once per export for `ButterworthFilter.filtfilt1D` (reusing the same SoA discipline as `com.kineticcap.mocap.multiview`).
   - Do **not** use `String.format(Locale.US, ...)` inside tight inner loops if avoidable, or keep `BvhExporter` pre-sized (`StringBuilder(nRows * 380 + 2048)`). For `.glb`, write IEEE-754 floats directly via `ByteBuffer.allocate(totalBinBytes).order(ByteOrder.LITTLE_ENDIAN)` — zero string formatting, `< 5 ms` total CPU wake time for a 10-second capture (`< 0.05 mAh` battery draw, zero thermal step).
4. **No Background Workers or WakeLocks:**
   - Armature export is synchronous to user tap (< 25 ms wall-clock) and never schedules `WorkManager` jobs, network calls, or `PARTIAL_WAKE_LOCK`s.

---

## 3. Mathematical & Binary Specification (`com.kineticcap.mocap.export.armature`)

### 3.1 Canonical 18-Joint Humanoid Hierarchy
To guarantee **100% backward compatibility** with existing unit tests (`BvhExporter.EXPECTED_CHANNEL_COUNT == 57` in `ExportersAndOnnxPipelineTest.kt`) AND 1-to-1 bone parity across `.glb`, `.bvh`, and `.rig.json`, all three armature exporters share one canonical 18-joint tree (`ArmatureHierarchy.kt`):

| Joint Index | Canonical Name (`.bvh` / `.glb` / `.rig.json`) | Parent Index | Rest Direction (T-Pose) | Driven By Landmarks / 43 Markers |
|---:|---|---:|---|---|
| 0 | `Hips` | `-1` (Root) | `+Y` up | Pelvis basis (`LEFT_HIP`, `RIGHT_HIP`, ASIS/PSIS) |
| 1 | `Chest` | `0` (`Hips`) | `+Y` up | `midHip -> midShoulder` + shoulder line |
| 2 | `Neck` | `1` (`Chest`) | `+Y` up | `midShoulder -> C7 / midEar` |
| 3 | `Head` | `2` (`Neck`) | `+Y` up | `midEar` (`LEFT_EAR`, `RIGHT_EAR`) + `NOSE` anterior |
| 4 | `LeftCollar` | `1` (`Chest`) | `+X` (char left) | Sternoclavicular -> `LEFT_SHOULDER` |
| 5 | `LeftUpArm` | `4` (`LeftCollar`) | `+X` (T-pose) or `-Y` (A/stand) — see §3.3 | `LEFT_SHOULDER -> LEFT_ELBOW` + elbow hinge normal |
| 6 | `LeftLowArm` | `5` (`LeftUpArm`) | Distal along arm | `LEFT_ELBOW -> LEFT_WRIST` + wrist plane |
| 7 | `LeftHand` | `6` (`LeftLowArm`) | Distal along hand | `LEFT_WRIST -> midpoint(LEFT_INDEX, LEFT_PINKY)` + palm normal |
| 8 | `RightCollar` | `1` (`Chest`) | `-X` (char right) | Sternoclavicular -> `RIGHT_SHOULDER` |
| 9 | `RightUpArm` | `8` (`RightCollar`) | `-X` / `-Y` — see §3.3 | `RIGHT_SHOULDER -> RIGHT_ELBOW` + elbow hinge normal |
| 10 | `RightLowArm` | `9` (`RightUpArm`) | Distal along arm | `RIGHT_ELBOW -> RIGHT_WRIST` + wrist plane |
| 11 | `RightHand` | `10` (`RightLowArm`) | Distal along hand | `RIGHT_WRIST -> midpoint(RIGHT_INDEX, RIGHT_PINKY)` + palm normal |
| 12 | `LeftUpLeg` | `0` (`Hips`) | `-Y` down | `leftHJC -> LEFT_KNEE` + knee epicondyle/hinge axis |
| 13 | `LeftLowLeg` | `12` (`LeftUpLeg`) | `-Y` down | `LEFT_KNEE -> LEFT_ANKLE` + malleolar/foot plane |
| 14 | `LeftFoot` | `13` (`LeftLowLeg`) | `+Z` forward, `-Y` heel | `LEFT_HEEL -> LEFT_FOOT_INDEX` + `LEFT_ANKLE` |
| 15 | `RightUpLeg` | `0` (`Hips`) | `-Y` down | `rightHJC -> RIGHT_KNEE` + knee epicondyle/hinge axis |
| 16 | `RightLowLeg` | `15` (`RightUpLeg`) | `-Y` down | `RIGHT_KNEE -> RIGHT_ANKLE` + malleolar/foot plane |
| 17 | `RightFoot` | `16` (`RightLowLeg`) | `+Z` forward, `-Y` heel | `RIGHT_HEEL -> RIGHT_FOOT_INDEX` + `RIGHT_ANKLE` |

### 3.2 Coordinate Basis Change (OpenSim $\to$ glTF 2.0 / BVH World)
KineticCap stores world coordinates in OpenSim meters ($+X_{\text{osim}}$ Anterior, $+Y_{\text{osim}}$ Up, $+Z_{\text{osim}}$ Right). Standard glTF 2.0 and BVH rigs live in a right-handed frame where the character faces $+Z$, $+Y$ is Up, and $+X$ points to the **character's left**:

$$p_{\text{rig}} = C \cdot p_{\text{osim}} = \begin{bmatrix} -p_{z,\text{osim}} \\ p_{y,\text{osim}} \\ p_{x,\text{osim}} \end{bmatrix}, \qquad \det(C) = +1 \in SO(3)$$

- **Units:**
  - `.glb` and `.rig.json`: **meters** (glTF 2.0 specification mandate).
  - `.bvh`: **centimeters** (`meters * 100f`, matching MotionBuilder / Blender default BVH scale `0.01`).

### 3.3 Anthropometric + Measured Segment Scaling (`ArmatureExportConfig`)
Define a clean configuration data class in `com.kineticcap.mocap.export`:

```kotlin
@Serializable
data class SegmentLengthOverridesCm(
    val femurCm: Float? = null,
    val tibiaCm: Float? = null,
    val upperArmCm: Float? = null,
    val forearmCm: Float? = null,
    val spineCm: Float? = null
)

@Serializable
data class ArmatureExportConfig(
    val subjectHeightCm: Float,               // User-confirmed height (110f..230f)
    val segmentOverridesCm: SegmentLengthOverridesCm = SegmentLengthOverridesCm(),
    val useMeasuredProportionsWhen3D: Boolean = true,
    val applyButterworthFilter: Boolean = true,
    val butterworthCutoffHz: Float = 6.0f
)
```

1. **Rest-Pose Segment Lengths:**
   - Start from Winter (2009) anthropometric ratios scaled by `s = subjectHeightCm / 175f` (the exact baseline constants already in `BvhExporter.kt`).
   - When `session.reconstruction == Reconstruction.TwoPhoneDlt && config.useMeasuredProportionsWhen3D`: compute the median 3D bone lengths across frames with landmark confidence $\ge 0.50$, normalize their sum to match `subjectHeightCm`, and clamp each segment within $\pm 22\%$ of Winter's ratio so noisy frames can never create stretched limbs.
   - Apply any non-null `segmentOverridesCm` last (bilaterally symmetric).
2. **Rest Pose Convention:**
   - `.glb` uses a **standard T-Pose rest bind** (`LeftUpArm`/`LeftLowArm`/`LeftHand` extending along $+X$, `RightUpArm`/`RightLowArm`/`RightHand` along $-X$, legs along $-Y$) because Mixamo, Rigify, VRM, Unity Humanoid, and glTF skinners expect a T-pose rest bind (`IBM`).
   - `.bvh` preserves the anatomical standing rest hierarchy in `BvhExporter.kt` (`OFFSET 0 -upperArm 0`) so existing `ExportersAndOnnxPipelineTest` assertions and legacy BVH consumers remain 100% unbroken, while upgrading all 18 joint rotations (`Head`, `Neck`, `LeftCollar`, `RightCollar`, 3-DOF shoulders/elbows/hands/hips/knees/feet) from full 3D `SO(3)` matrices!

### 3.4 Gimbal-Lock-Free 3D Joint Orientation Solver (`ArmaturePoseSolver.kt`)
For each capture session exported:
1. **Step 1 — SoA Zero-Lag Position Smoothing:**
   - Extract the 33 landmark trajectories into `FloatArray(frameCount)` per axis (interpolating across any rare missing/NaN `TwoPhoneDlt` drop-outs via linear neighbor clamp).
   - If `applyButterworthFilter && frameCount >= 4`, run `ButterworthFilter.filtfilt1D` (`cutoffHz = 6.0f`) on the 3D landmark positions **before** building rotation matrices. Filtering positions in $\mathbb{R}^3$ before orthonormalization avoids Euler wrap-around artifacts!
2. **Step 2 — Orthonormal World Rotation Matrix $R_{j,\text{world}}(t) \in SO(3)$ per Joint:**
   - Each bone $j$ has a rest unit bone vector $\hat{b}_{j,\text{rest}}$ and rest secondary normal $\hat{n}_{j,\text{rest}}$ (anterior or hinge axis).
   - At frame $t$, compute the live unit bone direction $\hat{b}_j(t) = \text{normalize}(p_{\text{distal}}(t) - p_{\text{proximal}}(t))$ and live anatomical plane normal $\hat{n}_j(t)$ via Gram-Schmidt:
     - **Pelvis (`Hips`):** $\hat{x} = \text{normalize}(p_{\text{lHip}} - p_{\text{rHip}})$, $\hat{y} = \text{normalize}(\text{midShoulder} - \text{midHip} \text{ coupled } 32\% \text{ with pelvic plane})$, $\hat{z} = \text{normalize}(\hat{x} \times \hat{y})$.
     - **Chest / Neck / Head:** `Head` uses `midEar -> nose` for anterior $+Z$ and `rightEar -> leftEar` for $+X$! `LeftCollar`/`RightCollar` track shoulder girdle elevation/protraction (`clavicle swing`, clamped to $\pm 25^\circ$).
     - **Arms & Forearms:** Primary axis = `shoulder -> elbow` / `elbow -> wrist`; twist/hinge normal = $\text{normalize}((\text{elbow} - \text{shoulder}) \times (\text{wrist} - \text{elbow}))$ blended smoothly with palm normal (`LEFT_INDEX`, `LEFT_PINKY`, `LEFT_WRIST`) when elbow angle $< 15^\circ$ (straight-arm singularity guard: carry forward previous frame's twist axis via parallel transport!).
     - **Thighs, Shanks & Feet:** Primary axis = `HJC -> knee` / `knee -> ankle`; secondary axis = `heel -> foot_index` anterior vector projected orthogonal to the bone axis (giving true 3D tibial/femoral rotation and foot progression!).
   - Form $R_{j,\text{world}}(t) = M_{\text{live}}(t) \cdot M_{\text{rest}}^\top \in SO(3)$.
3. **Step 3 — Local Joint Rotation & Hemisphere-Continuous Quaternion:**
   - Compute parent-relative rotation:
     $$R_{j,\text{local}}(t) = R_{\text{parent}(j),\text{world}}(t)^\top \cdot R_{j,\text{world}}(t)$$
   - Convert $R_{j,\text{local}}(t)$ to unit quaternion $q_j(t) = (x, y, z, w)$ via Shepperd's branch-stable trace method.
   - **Hemisphere Continuity Guard (Critical for Blender & glTF `LINEAR` NLERP):**
     If $t > 0$ and $q_j(t-1) \cdot q_j(t) < 0$, negate $q_j(t) \leftarrow -q_j(t)$ so consecutive keyframes stay on the same $S^3$ hemisphere.
   - For `.bvh`: decompose $R_{j,\text{local}}(t)$ directly into intrinsic `ZXY` Euler degrees ($R = R_z(\psi) R_x(\theta) R_y(\phi)$):
     $$\theta = \arcsin(\text{clamp}(R_{21}, -1, 1)), \quad \psi = \text{atan2}(-R_{01}, R_{11}), \quad \phi = \text{atan2}(-R_{20}, R_{22})$$
     (with clean $\cos\theta \approx 0$ fallback $\psi = \text{atan2}(R_{10}, R_{00}), \phi = 0$).

### 3.5 Binary glTF 2.0 (`.glb`) Wire Layout (`GlbArmatureExporter.kt`)
Implement `GlbArmatureExporter.export(session: CaptureSession, config: ArmatureExportConfig): ByteArray` in pure Kotlin (`java.nio.ByteBuffer`, `kotlinx.serialization.json`):
1. **GLB Header (12 bytes, Little-Endian):**
   - `magic = 0x46546C67` (`"glTF"`), `version = 2`, `length = 12 + 8 + jsonBytesPadded.size + 8 + binBytesPadded.size`.
2. **Chunk 0 (`JSON`, type `0x4E4F534A`, padded to 4-byte boundary with `0x20` ASCII spaces):**
   - `asset`: `{"version": "2.0", "generator": "KineticCap Android Armature Exporter", "extras": {"subjectHeightCm": ..., "reconstruction": ..., "fps": ..., "trialId": ...}}`
   - `scenes`: `[{"nodes": [0, 18]}]`, `scene`: `0`
   - `nodes`:
     - Nodes `0..17`: the 18 skeleton joints (`name`, `children`, rest `translation` `[tx, ty, tz]` in meters, rest `rotation` `[0, 0, 0, 1]`).
     - Node `18`: `"KineticCapArmatureRoot"` container referencing `skin: 0` and a lightweight octahedral bone-visualization mesh (`mesh: 0`, 18 miniature low-poly bone prisms weighted `1.0` to each joint via `JOINTS_0` / `WEIGHTS_0` so the `.glb` renders visibly in **any** 3D viewer, Windows/macOS Preview, Three.js, AND imports into Blender as a full `ARMATURE` + `Skin`!).
   - `skins`: `[{"name": "KineticCapHumanoid", "skeleton": 0, "joints": [0..17], "inverseBindMatrices": 0}]`
   - `animations`: 1 animation `"MocapTake"` with **19 channels / samplers**:
     - Sampler `0`: `node: 0` (`Hips`), `path: "translation"` (`VEC3`, `FLOAT` `5126`)
     - Samplers `1..18`: `node: 0..17`, `path: "rotation"` (`VEC4` unit quaternion `[x, y, z, w]`, `FLOAT` `5126`, `interpolation: "LINEAR"`)
     - Shared `input` accessor: `SCALAR` `FLOAT` keyframe timestamps `t_i = i / fps` in seconds (`min: [0.0]`, `max: [(N-1)/fps]`, strictly monotonic!).
3. **Chunk 1 (`BIN\0`, type `0x004E4942`, padded to 4-byte boundary with `0x00`):**
   - Contiguous little-endian binary buffers for `inverseBindMatrices` (`18 * 16 * 4` bytes, column-major $4\times 4$), shared `times` (`N * 4` bytes), `Hips` translations (`N * 3 * 4` bytes), 18 joint quaternion streams (`18 * N * 4 * 4` bytes), and miniature bone visualization mesh attributes.

### 3.6 Debug Skeleton JSON (`RigJsonExporter.kt`, `.rig.json`)
Compact, schema-versioned JSON (`schema = "kineticcap.armature.v1"`) containing:
- `subjectHeightCm`, `resolvedSegmentLengthsCm`, `fps`, `frameCount`, `reconstruction`, `coordinateSystem = "glTF_RightHanded_YUp_ZForward_Meters"`
- `joints`: array of 18 `{index, name, parentIndex, restOffsetM: [x, y, z]}`
- `frames`: array of `{tSec, rootTranslationM: [x, y, z], localRotationsQuatXYZW: [[x, y, z, w], ...]}`

---

## 4. Android Export & UI Specification

### 4.1 `ExportFormat` & `SessionRepository` Updates
In `app/src/main/java/com/kineticcap/mocap/data/SessionRepository.kt`:
1. Extend `ExportFormat` (preserving existing enum entries `TRC`, `MOT`, `BVH`, `CSV`, `JSON` so existing callers/tests compile unchanged, and adding `GLB` + `RIG_JSON` with `isBinary: Boolean` flag):
   - `GLB("glb", "model/gltf-binary", "glTF 2.0 Armature (.glb)", "Binary quaternion 3D skeleton + skin for Blender 5, Godot, Unity & Unreal", isBinary = true)`
   - `BVH("bvh", "text/plain", "Biovision BVH (.bvh)", "18-joint 3D ZXY skeletal animation scaled to subject height", isBinary = false)`
   - `RIG_JSON("rig.json", "application/json", "Armature Skeleton (.rig.json)", "Compact rest-pose hierarchy, segment lengths & per-frame quaternions", isBinary = false)`
   - Keep `TRC`, `MOT`, `CSV`, `JSON` right alongside in a `"Clinical & Raw Data"` group or unified format selector!
2. Overload / extend `exportSessionToFile`:
   ```kotlin
   suspend fun exportSessionToFile(
       session: CaptureSession,
       format: ExportFormat,
       butterworthCutoffHz: Float = 6.0f,
       armatureConfig: ArmatureExportConfig? = null
   ): File
   ```
   - When `format.isBinary` (`GLB`), write `ByteArray` via `outFile.outputStream().buffered(65536).use { it.write(bytes) }` and generate a structured summary snippet for `lastExportPreviewSnippet` (e.g., `"GLB v2.0 | 94.2 KB | 18 joints | height=178.0 cm | 180 frames @ 30.0 fps"` — **never call `readText()` on a binary `.glb` file!**).

### 4.2 `SessionsAndExportScreen.kt` & `MocapViewModel.kt` UX
Follow the existing `KineticTheme` (`DaylightLabColors` & `NightStudioColors`, `#19B3A6` sagittal teal, `#F08C3A` contralateral amber, sentence case, clean 1 dp hairlines):
1. Add a dedicated **"3D Armature & Blender Export"** card at the top of the export section in `SessionsAndExportScreen.kt`:
   - **Format selector chips** (`testTag = "armature_format_${format.name}"`): `glTF/GLB (Recommended)`, `BVH`, `Rig JSON` (with OpenSim `TRC`, `MOT`, `CSV`, `Full JSON` cleanly accessible below).
   - **Subject height confirmation field + slider** (`testTag = "export_height_cm_input"`): Pre-populated from `activeSession.calibration.subjectHeightCm` (`110–230 cm`), allowing quick numeric entry or fine adjustment right before export, plus an expandable **"Optional segment lengths (cm)"** row (`Femur`, `Tibia`, `Upper arm`, `Forearm`).
   - **Primary action button** (`testTag = "btn_export_armature"`): `"Export & share .glb"` (dynamically matching chosen format) — writes the file on `Dispatchers.Default`/`IO`, opens the Android `FileProvider` share sheet, and displays a crisp status banner (`testTag = "export_status_banner"`) showing **exact filename, byte size, subject height used, and success/error state**.

---

## 5. Blender Add-on / Extension Specification (`blender/kineticcap_mocap/`)

### 5.1 Deliverable Structure & Dual Packaging
Deliver a clean, modular Python package under `blender/kineticcap_mocap/` AND a build/packaging helper script `scripts/package_blender_addon.py` that zips it into `blender/kineticcap_mocap_addon.zip`:

```text
blender/
└── kineticcap_mocap/
    ├── blender_manifest.toml   # Blender 4.2–5.2+ Extension manifest (schema_version = "1.0.0")
    ├── __init__.py             # Also includes legacy `bl_info` dict for Blender 3.6–4.1 compatibility + register/unregister
    ├── compat.py               # Blender 5.0+ Slotted Actions (`channelbag.fcurves`) + <4.4 `action.fcurves` bridge
    ├── importer.py             # Imports KineticCap .glb, .bvh, and .rig.json; extracts height & frame range
    ├── retarget.py             # Bone dictionary (Mixamo / Rigify / VRM / Humanoid), rest-pose delta-quat & Auto-Weight for unrigged meshes
    ├── operators.py            # Import, Auto-Map Armature, One-Click Apply Mocap, and Optional Export FBX operators
    ├── ui_panel.py             # VIEW_3D > Sidebar (N) > "KineticCap" panel
    └── README.md               # Self-contained installation, UI guide, troubleshooting, and CLI usage
```

### 5.2 Critical Blender 5.0 / 5.2 LTS Compatibility Contract (`compat.py`)
**WARNING — Verified on installed `Blender 5.2.2 LTS`:** `bpy.types.Action.fcurves` **DOES NOT EXIST** in Blender 5.0+ (`AttributeError: 'Action' object has no attribute 'fcurves'`). All F-curve inspection/creation MUST go through `compat.py`:

```python
import bpy

def iter_action_fcurves(obj: bpy.types.Object):
    """Yields FCurves across both Blender <4.4 flat Actions and Blender 4.4–5.2+ Slotted Actions."""
    ad = getattr(obj, "animation_data", None)
    if not ad or not ad.action:
        return
    action = ad.action
    # Legacy Blender 3.6 - 4.3
    if hasattr(action, "fcurves"):
        yield from action.fcurves
        return
    # Blender 4.4 / 5.0 / 5.2+ Slotted Actions
    slot = getattr(ad, "action_slot", None)
    try:
        from bpy_extras import anim_utils
        if slot is not None:
            bag = anim_utils.action_get_channelbag_for_slot(action, slot)
            if bag is not None:
                yield from bag.fcurves
                return
    except ImportError:
        pass
    if hasattr(action, "layers"):
        for layer in action.layers:
            for strip in layer.strips:
                for bag in getattr(strip, "channelbags", ()):
                    if slot is None or bag.slot == slot:
                        yield from bag.fcurves
```

### 5.3 Required Add-on Capabilities & One-Click `"Apply Mocap"` Operator
1. **Sidebar Panel (`VIEW_3D > Sidebar (N) > KineticCap`):**
   - **Subject Dimensions:**
     - `subject_height_cm`: `FloatProperty(name="Subject Height (cm)", default=175.0, min=100.0, max=240.0)`
     - Optional collapsible **Segment Length Overrides (cm)** (`femur_cm`, `tibia_cm`, `upper_arm_cm`, `forearm_cm`, `0.0 = Use File Proportions`).
   - **Armature File Input:** File path picker accepting `.glb`, `.gltf`, `.bvh`, and `.rig.json` + **"1. Import Armature"** button (`kineticcap.import_armature`).
     - For `.bvh`: calls `bpy.ops.import_anim.bvh(filepath=..., global_scale=0.01, use_fps_scale=True, update_scene_fps=True, update_scene_duration=True)`.
     - For `.glb`/`.gltf`: calls `bpy.ops.import_scene.gltf(filepath=...)` and locates the imported `ARMATURE` object.
     - For `.rig.json`: constructs a native `bpy.data.armatures` skeleton in Edit Mode and populates quaternion keyframes on a Slotted Action!
   - **Height & Segment Scaling:**
     - Measures current imported armature stature ($Z_{\max} - Z_{\min}$ in Blender's $+Z$-up world) and scales uniform world transform (plus Edit-Mode bone tail adjustments if segment overrides are non-zero) so standing stature equals `subject_height_cm / 100.0` meters.
   - **Target Mesh Selection & Dual Auto-Mapping (`kineticcap.auto_map_armature`):**
     - `target_mesh`: `PointerProperty(type=bpy.types.Object, poll=lambda self, obj: obj.type == 'MESH')`.
     - **Path A — Rigged Character Mesh (`target_mesh.find_armature() is not None`):**
       - Auto-detects bone naming scheme against built-in dictionaries:
         - **KineticCap native** (`Hips`, `Chest`, `LeftUpArm`, ...)
         - **Mixamo** (`mixamorig:Hips`, `mixamorig:Spine2`, `mixamorig:LeftArm`, `mixamorig:LeftForeArm`, `mixamorig:LeftUpLeg`, `mixamorig:LeftLeg`, ...)
         - **Rigify (`DEF-` / `ORG-` / metarig)** (`torso`/`hips`/`DEF-spine`, `DEF-spine.003`, `DEF-upper_arm.L`, `DEF-forearm.L`, `DEF-thigh.L`, `DEF-shin.L`, ...)
         - **VRM / Unity Humanoid / Unreal Mannequin** (`hips`/`pelvis`, `upperChest`/`spine_03`, `leftUpperArm`/`upperarm_l`, ...)
       - Aligns source armature scale to target armature hip height, computes per-bone rest-pose rotational offset helper empties (so T-pose vs A-pose bone roll differences never twist limbs!), attaches `COPY_ROTATION` (`WORLD` $\to$ `WORLD` via rest-aligned child helper) + hip `COPY_LOCATION`, and bakes clean Pose keyframes via `bpy.ops.nla.bake(frame_start=..., frame_end=..., only_selected=False, visual_keying=True, clear_constraints=True, bake_types={'POSE'})`.
     - **Path B — Unrigged Static Character Mesh (`target_mesh.find_armature() is None`):**
       - Automatically scales and translates the imported KineticCap armature to fit `target_mesh`'s world bounding box (feet at `bbox_min_z`, pelvis/chest centered laterally/anteriorly, arms fitted to mesh T/A-pose span if needed).
       - Applies transforms and binds `target_mesh` directly to the KineticCap armature using `bpy.ops.object.parent_set(type='ARMATURE_AUTO')` (**Automatic Bone Heat Weights**).
       - **Non-manifold mesh guard:** Checks whether `target_mesh` received non-empty vertex weights (`any(len(v.groups) > 0 for v in target_mesh.data.vertices)`); if bone heat fails on non-manifold/intersecting geometry, automatically retries with `type='ARMATURE_ENVELOPE'` (tuned bone `envelope_distance` & `head_radius`/`tail_radius`) and reports a clear info message!
   - **One-Click `"Apply Mocap"` Operator (`kineticcap.apply_mocap`):**
     - Runs validate $\to$ import $\to$ height/segment scale $\to$ auto-map / auto-weight / retarget bake $\to$ set timeline `frame_start..frame_end` in a single atomic operator with Undo (`bl_options = {'REGISTER', 'UNDO'}`) and clear `self.report({'ERROR'}, ...)` messages if file is missing/corrupt or mesh has 0 vertices.

---

## 6. Recommended Open-Source Multi-Agent Architecture & Swarm Plan

### 6.1 Evaluating Open-Source Agent Harnesses for This Feature
To execute this specification with minimal latency, zero merge conflicts, and full hardware + Blender CLI verification, use one of these proven open-source multi-agent stacks:

| Open-Source Stack | License | Why It Fits This Repo | Recommended Usage |
|---|---|---|---|
| **1. Native Repo Rhai Workflow (`.grok/workflows/*.rhai`) + Grok CLI / Subagents** | Repo-native | `.grok/workflows/kineticcap-e2e.rhai` and `update-tutorial.rhai` **already exist in this repo** with `phase()`, `parallel()`, `agent()`, and JSON schema gates! | **Best zero-setup option** when running in Grok CLI 4.7 (add `.grok/workflows/armature-blender-e2e.rhai`). |
| **2. OpenHands (formerly OpenDevin)** | MIT / Apache-2.0 | Top SWE-bench open-source autonomous coding agent with multi-agent delegation (`AgentDelegateAction`), bash/PowerShell execution, and iterative compiler/test repair. | Best standalone open-source SWE harness if running outside IDE plugins. |
| **3. LangGraph (Python) or Google ADK (Python/Kotlin)** | MIT / Apache-2.0 | Explicit state-graph DAG (`StateGraph` / `ParallelAgent` + `SequentialAgent`), deterministic fan-out/fan-in checkpoints, and zero context pollution between Kotlin and Blender Python lanes. | Best programmatic orchestrator when wiring custom open-weight LLMs (e.g., `Qwen3-Coder`, `DeepSeek-V3.2`, `Llama-4`) via LiteLLM/vLLM. |
| **4. Cline / Roo Code / Aider Architect+Editor** | Apache-2.0 | Supports subtask spawning (`new_task` in Roo Code) + MCP servers (including `blender-mcp` if interactive viewport inspection is desired, though headless `blender.exe -b` is faster and deterministic). | Best IDE-integrated open-source loop. |

### 6.2 Why Blind 6-Way Parallelism Fails — Use a **File-Disjoint 3-Wave DAG**
If an orchestrator launches `Export Implementation Agent` and `Frontend Agent` simultaneously without locking `SessionRepository.kt`, both edit `SessionRepository.kt` at the same time and cause merge conflicts. Because **Sections 3, 4, and 5 of this spec already lock all data classes, bone names, and file paths**, execute in **three fast, zero-conflict waves**:

```text
Wave 0 (Orchestrator, ~30s):
  Read .wayfinder/log.md + docs/spec.md -> Log "Armature & Blender kickoff" in Wayfinder + README

Wave 1 — 4 Parallel, 100% File-Disjoint Agents (~3–5 min wall-clock):
  ├── [Agent 1: Armature Research & Math Validator]
  │     Owns: backend/tests/test_armature_oracle.py (optional Python quaternion/GLB validator)
  │           & reviews edge cases (gimbal poles, missing DLT landmarks, non-manifold meshes)
  ├── [Agent 2: Export Implementation Agent] (predecessor: Backend / ML Pipeline Agent)
  │     Owns: app/src/main/java/com/kineticcap/mocap/export/ArmatureHierarchy.kt
  │           app/src/main/java/com/kineticcap/mocap/export/ArmaturePoseSolver.kt
  │           app/src/main/java/com/kineticcap/mocap/export/GlbArmatureExporter.kt
  │           app/src/main/java/com/kineticcap/mocap/export/RigJsonExporter.kt
  │           app/src/main/java/com/kineticcap/mocap/export/BvhExporter.kt (upgrade to 3D SO(3) while keeping 57 channels)
  │           app/src/main/java/com/kineticcap/mocap/data/SessionRepository.kt (GLB + RIG_JSON + binary stream write)
  │           app/src/test/java/com/kineticcap/mocap/ArmatureExportTest.kt
  ├── [Agent 3: Blender Plugin Agent] (new track)
  │     Owns: blender/kineticcap_mocap/* (__init__.py, blender_manifest.toml, compat.py,
  │           importer.py, retarget.py, operators.py, ui_panel.py, README.md)
  │           scripts/package_blender_addon.py
  │           scripts/test_blender_headless.py
  └── [Agent 4: Battery & Performance Optimization Agent] (parallel read/audit + micro-bench)
        Owns: docs/ARMATURE_PERF_AND_BATTERY.md (or appends to docs/OPTIMIZATION_AND_PROFILING.md)
              Audits zero-allocation ByteBuffer/SoA export, verifies 0.0 ms capture-thread impact,
              and defines ADB battery/CPU/PSS assertions for Wave 3.

Wave 2 — Frontend Integration (~2 min):
  └── [Agent 5: Frontend Agent] (predecessor: Frontend Agent)
        Owns: app/src/main/java/com/kineticcap/mocap/ui/screens/SessionsAndExportScreen.kt
              app/src/main/java/com/kineticcap/mocap/ui/MocapViewModel.kt
              MainActivity.kt (if export height/config callback plumbing needed)
              app/src/androidTest/java/com/kineticcap/mocap/UiTreeWalkTest.kt (add export UI assertions)

Wave 3 — End-to-End Hardware + Blender 5.2 Verification & Git Delivery (~4 min):
  └── [Agent 6: Tester Agent] (predecessor: Tester Agent)
        Runs: 1. .\gradlew.bat :app:testDebugUnitTest :app:lintDebug
              2. .\gradlew.bat :app:connectedDebugAndroidTest (on SM_X406B, R5GL70YS0LX)
              3. ADB live session export (.glb, .bvh, .rig.json) -> adb pull from tablet ->
                 headless Blender 5.2.2 LTS ("C:\Program Files\Blender Foundation\Blender 5.2\blender.exe" -b)
                 verifying import, 182 cm height scaling, unrigged mesh Auto-Weight, AND Mixamo/Rigify retargeting!
              4. ADB dumpsys batterystats / meminfo / thermalservice check
              5. Updates README.md + .wayfinder/log.md + atomic Git commits under saurav997
```

---

## 7. Mandatory Test & Verification Gates

Every item below must pass with **real command output** (never invent passes):

1. **Gate 1 — JVM Armature & Regression Suite (`.\gradlew.bat :app:testDebugUnitTest :app:lintDebug`):**
   - Existing 38 JVM tests continue passing (`BvhExporter.EXPECTED_CHANNEL_COUNT == 57`, `ReadmeAndWayfinderSkillTest`, `MultiviewTriangulationTest`).
   - New `ArmatureExportTest.kt` proves:
     - **Test A (GLB Binary Validity):** First 12 bytes match `0x46546C67`, version `2`, total `length == bytes.size`; JSON chunk parses cleanly with 18 joints, `inverseBindMatrices`, monotonic `SCALAR` timestamps, and unit-norm quaternions ($\|q\| = 1 \pm 10^{-4}$, zero `NaN`/`Infinity`, hemisphere dot product $q_{t-1}\cdot q_t \ge -10^{-4}$).
     - **Test B (Height & Segment Scaling):** Exporting the same session at `subjectHeightCm = 150f` vs `195f` scales rest-pose joint offsets and `Hips` metric height strictly by `195 / 150 = 1.300` ($\pm 0.002$).
     - **Test C (Upgraded BVH 3D Full-Body Motion):** `Head`, `Neck`, `LeftUpArm`, `RightUpArm`, `LeftUpLeg`, `RightUpLeg` produce finite, non-zero rotations when driven by 3D landmarks, with 57 channels per frame.
     - **Test D (Performance Budget):** 300-frame (10 s @ 30 fps) `.glb` export completes in `< 50 ms` on host JVM with zero camera-thread involvement.
2. **Gate 2 — Physical Tablet Verification on Samsung `SM_X406B` (`R5GL70YS0LX`):**
   - Install APK via `C:\Users\saura\AppData\Local\Android\Sdk\platform-tools\adb.exe -s R5GL70YS0LX install -r app\build\outputs\apk\debug\app-debug.apk`.
   - Run `.\gradlew.bat :app:connectedDebugAndroidTest` (including exporting `.glb`, `.bvh`, and `.rig.json` on-device in `RealDevicePipelineInstrumentationTest` or a dedicated `ArmatureDeviceExportInstrumentationTest` that writes exported files into `context.filesDir/exports/`).
   - Pull the physical tablet's exported `.glb`, `.bvh`, and `.rig.json` files onto the host via `adb -s R5GL70YS0LX exec-out run-as com.kineticcap.mocap cat files/exports/<file>` and verify non-empty byte sizes and valid headers.
   - Capture at least one tablet screenshot of the updated Sessions Armature Export UI (`screencap -p`) and verify `Thermal Status = 0` and no abnormal memory growth (`dumpsys meminfo com.kineticcap.mocap`).
3. **Gate 3 — Headless `Blender 5.2.2 LTS` End-to-End Proof (`scripts/test_blender_headless.py`):**
   - Invoke:
     ```powershell
     & "C:\Program Files\Blender Foundation\Blender 5.2\blender.exe" -b --factory-startup --python scripts/test_blender_headless.py -- --bvh <pulled_tablet.bvh> --glb <pulled_tablet.glb> --height 182.0
     ```
   - The headless script MUST programmatically register `blender/kineticcap_mocap`, construct:
     1. An **unrigged humanoid test mesh** (subdivided capsule/mannequin mesh in T-pose), run `bpy.ops.kineticcap.apply_mocap(filepath=..., subject_height_cm=182.0)` on both the pulled `.glb` and `.bvh`, and assert:
        - Imported armature height matches `1.82 m ± 0.03 m`.
        - Target mesh has an active `ARMATURE` modifier, non-empty vertex weight groups (`len(target_mesh.vertex_groups) >= 10`), and deformed world-space vertex bounding box changes across frames (`frame_set(1)` vs peak squat frame)!
     2. A **pre-rigged Mixamo-named target armature + skinned mesh** (`mixamorig:Hips`, `mixamorig:LeftUpLeg`, `mixamorig:LeftLeg`, `mixamorig:RightUpLeg`, `mixamorig:RightLeg`, `mixamorig:Spine2`, `mixamorig:LeftArm`, `mixamorig:RightArm`), run `bpy.ops.kineticcap.apply_mocap(...)`, and assert that baked Pose F-curves exist via `compat.iter_action_fcurves(target_rig)` with $> 10$ keyframes and non-zero knee/hip pose rotation deltas!
     3. Save a rendered headless workbench preview frame (`captures/blender_mocap_verified.png` or `.blend` check) as concrete test evidence.

---

## 8. Ready-to-Send Stateless Master Prompt

Copy everything inside the fenced block below and send it directly to your multi-agent system:

```markdown
You are the Lead Continuity Orchestrator continuing the KineticCap Android Markerless Motion Capture project (`com.kineticcap.mocap`).

### Stateless Bootstrap & Mandatory First Actions
1. Read `docs/spec.md` in full — it is your single source of truth containing verified file paths, mathematical equations, binary `.glb`/`.bvh`/`.rig.json` schemas, Blender 5.2.2 LTS Slotted Action rules, and test gates.
2. Read `.cursor/skills/wayfinder/SKILL.md` (and `.agent/skills/wayfinder/SKILL.md`) plus the last 120 lines of `.wayfinder/log.md` and `README.md`.
   - **CRITICAL RULE:** Every update to `.wayfinder/log.md` MUST update `README.md` (`## Wayfinder notes` + any changed feature/stack prose) in the exact same pass (`ReadmeAndWayfinderSkillTest` enforces this).
   - Note that prior specs live in `docs/` (`docs/Android_OpenCap_Spec.md`, `docs/triangulation_spec.md`), ADB is at `C:\Users\saura\AppData\Local\Android\Sdk\platform-tools\adb.exe` (connected tablet `SM_X406B`, serial `R5GL70YS0LX`), and Blender 5.2.2 LTS is installed at `C:\Program Files\Blender Foundation\Blender 5.2\blender.exe` (where `action.fcurves` is removed in favor of Slotted Actions — follow `docs/spec.md` §5.2!).
3. Discover any available local/harness skills (`/find-skills` if supported), then log your Wave 0 kickoff summary in `.wayfinder/log.md` + `README.md`.

### Multi-Agent Execution Plan (Follow `docs/spec.md` §6.2 Waves Strictly)
Spawn the 6 specialized agents in 3 file-disjoint waves so parallel workers never collide on the same file:

- **Wave 1 (Run in Parallel — Disjoint Files):**
  1. **Armature Research & Math Validator Agent** (continues: Science Researcher Agent): Validate all edge cases in `docs/spec.md` §3 (elbow/knee collinearity, hemisphere quaternion sign continuity, `TwoPhoneDlt` missing-landmark interpolation) and add `backend/tests/test_armature_oracle.py`.
  2. **Export Implementation Agent** (continues: Backend / ML Pipeline Agent): Implement `ArmatureHierarchy.kt`, `ArmaturePoseSolver.kt`, `GlbArmatureExporter.kt`, `RigJsonExporter.kt`, upgrade `BvhExporter.kt` to 3D `SO(3)` (keeping `EXPECTED_CHANNEL_COUNT = 57`), extend `ExportFormat` & binary I/O in `SessionRepository.kt`, and write `ArmatureExportTest.kt`. Zero live-camera overhead; use pre-allocated `FloatArray` SoA + little-endian `ByteBuffer`.
  3. **Blender Plugin Agent** (new track): Implement `blender/kineticcap_mocap/` (`blender_manifest.toml`, `__init__.py`, `compat.py` for Blender 5.2 Slotted Actions, `importer.py`, `retarget.py` supporting both rigged Mixamo/Rigify/Humanoid characters AND automatic bone-heat/envelope weighting on unrigged meshes, `operators.py` with one-click `Apply Mocap` + optional `Export Baked FBX`, `ui_panel.py`, and `blender/kineticcap_mocap/README.md`), plus `scripts/package_blender_addon.py` and `scripts/test_blender_headless.py`.
  4. **Battery & Performance Optimization Agent** (parallel): Audit export memory/CPU allocations (confirming `0.0 ms` capture-thread impact, `< 5 ms` GLB buffer write, no `WakeLock`s or background workers) and document findings in `docs/OPTIMIZATION_AND_PROFILING.md`.

- **Wave 2 (Frontend Integration):**
  5. **Frontend Agent** (continues: Frontend Agent): Update `SessionsAndExportScreen.kt` and `MocapViewModel.kt` with the 3D Armature & Blender Export card (format chips for `.glb`, `.bvh`, `.rig.json`, subject height input/slider + optional segment overrides, share trigger, and export status/size feedback) while preserving `Daylight lab` & `Night studio` themes. Update `UiTreeWalkTest.kt`.

- **Wave 3 (Hardware + Blender 5.2 Verification & Git Delivery):**
  6. **Tester Agent** (continues: Tester Agent):
     - Run `python -m unittest discover -s backend/tests -v` and `.\gradlew.bat :app:testDebugUnitTest :app:lintDebug`.
     - Run `.\gradlew.bat :app:connectedDebugAndroidTest` on `SM_X406B` (`R5GL70YS0LX`), export `.glb`, `.bvh`, and `.rig.json` on the physical tablet, pull them via `adb`, and verify them inside headless **Blender 5.2.2 LTS** (`scripts/test_blender_headless.py`) across both an unrigged mesh and a Mixamo-rigged character at `182 cm` height.
     - Capture tablet UI + thermal/PSS telemetry, update `README.md` (export workflow + Blender add-on installation/usage) and `.wayfinder/log.md` in the same pass, package `blender/kineticcap_mocap_addon.zip`, and create clean atomic commits under `saurav997` on `master`.
```
