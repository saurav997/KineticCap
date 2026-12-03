# Trained marker augmenter

Status: research, not built. Date: 2026-12-04. Part of the OpenCap parity research (see README.md in this folder).

Scope: OpenCap's trained marker augmenter (the LSTM v0.3, the same network as the marker-enhancer reference LSTM). It turns sparse video keypoints into 43 anatomical markers before OpenSim scaling and IK. This file covers what OpenCap runs, what KineticCap has instead, the options for building it, and an on-device design with idempotent storage in Firebase. It answers the README inventory row 19 and the W1.4 spike. The choice of musculoskeletal model (`LaiUhlrich2022` or `LaiUhlrich2022_shoulder`) and scaling setup belongs to 02-opensim-scale-ik.md. It is summarised here only where it touches the augmenter: it does not change the augmenter.

## 1. What OpenCap does

**Where it runs.** After triangulation, opencap-core `main.py` calls `augmentTRC(...)` with the subject's `mass_kg` and `height_m` (`main.py:498-502`) [1]. The default `augmenter_model` is `'v0.3'` (`main.py:42`), and a session's `augmentermodel` metadata overrides it (`main.py:103-104`) [1]. When the server's session settings dict has no `augmentermodel` key, `utils.py` falls back to `'v0.2'` (`utils.py:764-766`, again at `:796-798`) [3]. Augmentation runs only on OpenCap's servers, after upload.

**Two networks.** One lower-body ("body") and one upper-body ("arm") model. Each has `reference_marker = "midHip"` in its metadata [4].

**Inputs (v0.3).** Body: 15 keypoints (Neck, R/L Shoulder, R/L Hip, R/L Knee, R/L Ankle, R/L Heel, R/L SmallToe, R/L BigToe), so 15 x 3 + 2 = 47 features. Arm: 7 keypoints (Neck, R/L Shoulder, R/L Elbow, R/L Wrist), so 7 x 3 + 2 = 23 features (`getOpenPoseMarkers_lowerExtremity2` at `utils.py:1792-1812`, `getMarkers_upperExtremity_noPelvis2` at `:1862-1872`) [3]. The keypoints are defined as OpenSim virtual markers on the model in `LaiUhlrich2022_markers_openpose.xml` [5]. Examples: `Neck` is on `torso` at (0.0032, 0.3715, 0); `RHip` is on `pelvis` at (-0.0203, -0.0785, 0.0948); `midHip` is on `pelvis` at (-0.0203, -0.0785, 0); on `calcn_r`, `RHeel` is at (0.0182, 0.010, -0.0202), `RBigToe` at (0.2276, 0, -0.0152) and `RSmallToe` at (0.2003, 0, 0.0405) [5].

**Pre- and post-processing** (`utilsAugmenter.py`) [2]. Subtract `midHip` from every keypoint, divide by height, append height (m) and mass (kg) as two constant features, then standardise with the model's `mean.npy` and `std.npy`. After inference: multiply by height, add `midHip` back, then offset the whole TRC in y so that the global minimum over all frames and all predicted markers sits at +0.01 m (`offset=True`). The training means of height and mass, read from the last two entries of `mean.npy`, are 1.701 m / 66.18 kg (body) and 1.713 m / 67.27 kg (arm) [4]. The predicted markers are added to the loaded input TRC, so OpenCap's augmented TRC keeps the input keypoints and adds the markers [2].

**Outputs.** 35 body + 8 arm = 43 markers with a `_study` suffix: r/L ASIS and PSIS, knee and medial knee, ankle and medial ankle, toe, 5th metatarsal, calcaneus, r/L shoulder, C7, thigh1-3, sh1-3, `RHJC_study` and `LHJC_study` (body); lateral and medial elbow and wrist (arm) [3].

**Frame rate.** OpenCap does not resample before augmenting. The frame rate comes from the video's `CAP_PROP_FPS` [19], and `augmentTRC` feeds the whole trial at that rate as one (1, T, F) sequence [2]. The web app's default is 60 fps; 120 and 240 fps are offered to some access groups (`Neutral.vue:593-595`) [8], and those are fed unresampled to a model trained at 60 Hz.

**Architecture** (`model.json`, Keras 2.12) [4].

| Model | Layers | Parameters | `weights.h5` |
|---|---|---|---|
| v0.3 body | 4 x LSTM(128, `return_sequences`) + TimeDistributed Dense(105) | 498,409 | 2,020,848 B |
| v0.3 arm | 5 x LSTM(128) + TimeDistributed Dense(24) | 607,256 | 2,460,832 B |

The parameter counts follow from the layers: 90,112 + 3 x 131,584 + 13,545 = 498,409 and 77,824 + 4 x 131,584 + 3,096 = 607,256. The LSTMs are unidirectional: marker-enhancer's `settings.py` has `"bidirectional": False` and `"num_frames": 60` [9]. The network is therefore causal: the output at frame t depends only on frames up to t.

**Versions** (`versions.txt`) [6].

| Version | Notes | Reported accuracy |
|---|---|---|
| v0.0 | deprecated | - |
| v0.1 | models of the OpenCap paper; 108 h of mocap | test marker RMSE 8.0 mm (body), 15.2 mm (arm) [7] |
| v0.2 | default until 2023-07-30; 708 h | 4.8 +/- 0.2 deg joint-angle RMSE over 18 DOF [8] |
| v0.3 | "models 77 and 93 from marker-augmenter repository" | 4.4 +/- 0.3 deg with OpenPose, 4.1 +/- 0.3 deg with HRNet [8] |

The v0.3 `weights.h5` files are the same Git blobs as marker-enhancer's `reference_models/lstm/{body,arm}/weights.h5` (body `9a974dce...`, arm `20d507f7...`) [4][9].

**Training data (marker enhancer, Falisse et al.)** [10]. 1176 subjects and 221.3 h of mocap from 16 datasets, each processed with OpenSim/AddBiomechanics. Video keypoints (n = 20) and anatomical markers (n = 43) were synthesised as virtual markers on the scaled models. Augmentation: scaling by discrete factors of 90, 95, 105 and 110%, Gaussian noise of 18 mm per timestep, 6 rotations about vertical and 2 random rotations [9][10]. The total is 1433 h in the paper [10]; the OpenCap web app's tooltip says v0.3 was "trained on 1475 hours" [8]. The two primary sources disagree; this file quotes the paper. Training used 1 s windows at 60 Hz, a doubled loss weight on foot markers, and one RTX 3090 [10]. The marker-enhancer README links 13 Google Drive dataset folders (one points to CMU mocap) and states no data licence; three of the paper's 16 datasets are not linked [9].

**Marker-enhancer results** [10].

| Model | Test RMSE body / arm | Accuracy task (OpenCap LabValidation, HRNet, 2 iPhones), rotations | Generalisability (Total Capture) | Parameters body / arm |
|---|---|---|---|---|
| LSTM (= v0.3) | 10.0 / 16.3 mm | 4.1 +/- 0.3 deg; pelvis translations 12.8 mm | 4.1 +/- 1.3 deg | 498,409 / 607,256 |
| Transformer | 8.6 / 15.3 mm | 4.4 deg | 4.5 deg | 1,618,793 / 1,591,832 |
| Linear | 16.5 / 31.3 mm | 5.1 deg | 7.4 deg | 5,040 / 576 |
| Previous OpenCap model | - | 5.3 deg | 40.4 deg | - |
| Raw keypoints, no augmenter | - | 9.6 deg (max 43.1) | - | - |

The paper says the LSTM was put into OpenCap because it "is easier to use across different operating systems" [10]. The 16.3 mm arm RMSE for the LSTM was on a line of the PDF text that was truncated in our fetch (see section 9).

**Model selection (from 02).** The web app offers "Full body model (default)" (`LaiUhlrich2022`, 33 DOF) and "Full body model with ISB shoulder (in beta)" (`LaiUhlrich2022_shoulder`, a 6-DOF shoulder complex), plus the scaling setups `upright_standing_pose` (default) and `any_pose` [8]. `main.py` picks the `_shoulder` marker and IK setup when `openSimModel` contains "shoulder" (`main.py:531-535`) and the any-pose scaling setup at `:541-544` [1]. The two `.osim` files have 35 and 41 `Coordinate` elements; both have 80 `Millard2012EquilibriumMuscle`s and 13 `CoordinateActuator`s; the shoulder variant replaces `arm_flex/add/rot` with `sh_plane_elev`, `sh_elev`, `sh_axial_rot` and `sh_tx/ty/tz` [12]. The augmenter is the same for both models; only the marker XML and setups differ. 02-opensim-scale-ik.md §1 has the details.

## 2. What KineticCap does today (path:line refs)

KineticCap has no trained augmenter. All paths are under `app/src/main/java/com/kineticcap/mocap/`.

- **Rule-based markers.** `biomechanics/OpenCapMarkerAugmenter43.kt:20` (`augment`) builds markers per frame by geometry from the 33 MediaPipe-topology landmarks and `CalibrationProfile` height and mass. Mass is clamped to 30-180 kg and turned into a BMI-based `breadthScale` (`:28-32`). The pelvis comes from an inverse Harrington construction (`:39-55`). The femur and tibia frames use the heel-to-toe vector as the anterior hint (`:79-82`), so foot rotation leaks into the knee, thigh and shank markers. Epicondyle widths and cluster offsets are fixed. Each marker's confidence is copied from one landmark (`:144-190`).
- **Names.** It emits `SkeletonTopology.OPENCAP_43_MARKER_NAMES` (`:193`): no `_study` suffix, `V.Sacral` (`:155`) and `Sternum` (`:190`) present, `RHJC`/`LHJC` and `midHip` absent. Only 41 names match OpenCap's 43 (04-validation-benchmark.md, 02 §2).
- **Call sites, all per frame.** Live: `ml/PosePipelineCoordinator.kt:243-245`, gated by `settingsSnap.enable43MarkerAugmenter`, on 1-euro-smoothed landmarks. Two-phone: `multiview/MultiviewTriangulator.kt:557`. Demo sessions: `data/SessionRepository.kt:489`. Export fallback: `export/TrcExporter.kt:28-30` recomputes markers for any frame whose list is empty.
- **Storage.** Markers sit in `PoseFrame.openCapMarkers43` (`domain/model/PoseModels.kt:140`) inside the session JSON, with no augmenter id, model hash, filter or input provenance.
- **Runtime already present.** `onnxruntime-android:1.32.0` (`app/build.gradle.kts:126`), MediaPipe `tasks-vision:0.10.35` (`:123`), `work-runtime-ktx:2.10.1` (`:112`).
- **Inputs available.** Capture runs at 30 fps today; 60/120/240 fps is planned (README row 5, 08). MediaPipe has `heel` and `foot_index` but no small toe (07-pose-models.md). No OpenSim model, scaling or IK exists (02 §2), and accuracy against mocap has never been measured (04).

## 3. Options compared

| Option | Runs where | Code license | Weights license | Play Store usable | Accuracy | Latency | Maturity |
|---|---|---|---|---|---|---|---|
| A. v0.3 LSTM (body + arm) as a pure-Kotlin inference kernel; weights exported once to a float32 asset | On-device CPU; same code in JVM unit tests | Our Kotlin; reference maths from `utilsAugmenter.py`, Apache-2.0 [1][2] | Apache-2.0 repo licence of opencap-core and marker-enhancer; no separate weights licence [1][9]. Training-data terms not stated (see §8) | Yes for code and weights with Apache-2.0 attribution; training-data provenance gated by legal review | 4.1 +/- 0.3 deg, pelvis 12.8 mm (HRNet inputs) [10]; with MediaPipe inputs unmeasured | About 1.10 M multiply-adds per frame for both models (arithmetic from §1). Phone time unmeasured | Model published and in OpenCap production; port not started |
| B. Same weights through ONNX Runtime Android, using Pose2Sim's converted `model.onnx` or our own tf2onnx export with explicit h/c state inputs | On-device via `onnxruntime-android` (already a dependency) | Pose2Sim BSD-3-Clause [11]; ORT MIT [14] | Derived from the Apache-2.0 v0.3 weights; Pose2Sim's files are 2,080,428 B + 2,523,263 B [11] | Yes; add BSD-3-Clause notice for Pose2Sim's files | Same model as A | Local desktop measurement (x86, ORT 1.31.1, 1 thread): about 0.53 ms per frame for both models [20]. Android unmeasured | Pose2Sim uses it in production (`ort.InferenceSession`) [11] |
| C. v0.3 converted to LiteRT | On-device LiteRT | Apache-2.0 | Apache-2.0 (derived) | Yes | Same as A | Unmeasured. LiteRT converts "only stateless Keras LSTM" [13] | Adds a third ML runtime |
| D. Marker-enhancer Linear model (body 47 -> 105, arm 23 -> 24) | On-device, per frame, stateless | Apache-2.0 [9] | Apache-2.0; `weights.h5` 30,400 B + 12,544 B [9] | Yes (same data caveat as A) | 5.1 deg accuracy task, 7.4 deg generalisability; test RMSE 16.5 / 31.3 mm [10] | 5,487 multiply-adds per frame (47 x 105 + 23 x 24) | Published reference model |
| E. Marker-enhancer Transformer | Cloud, or flagship phone (unmeasured) | Apache-2.0 [9] | Apache-2.0; TF SavedModels of 11.7 MB graph + 19.2-19.5 MB variables each, about 62 MB total [9] | Yes in principle; size is the obstacle | Lowest marker RMSE (8.6 / 15.3 mm) but 4.4 deg on joint angles, worse than the LSTM [10] | About 1.6 M parameters per model plus attention; unmeasured | Published reference model |
| F. Retrain or fine-tune on MediaPipe-defined keypoints with marker-enhancer's training code | Training on a GCP GPU once; inference as A | Apache-2.0 (`train_lstm_linear.py`) [9] | Ours, bound by each dataset's terms | Only after a per-dataset licence review | Unknown. Needs MediaPipe-like virtual markers on the scaled models, or paired video and mocap | Same as A | Not reproducible from public links alone: 13 of 16 datasets are linked [9][10] |
| G. Static per-keypoint offset adapter: add MediaPipe-like virtual markers to the scaled models and regress the MediaPipe-to-OpenPose offset, then feed A | Fitting offline; runs on-device | Ours | n/a (a few hundred numbers) | Yes | Unmeasured; a middle ground between A's raw adapter and F | Negligible | Idea only |
| H. SynthPose: video to anatomical markers directly | Cloud GPU (07-pose-models.md) | MIT (OpenCapBench) | Under review in 07 | Needs 07's review | 07 reports about twofold lower joint-angle error than keypoints alone; the marker-enhancer paper says a related approach was "not as high as" the enhancer [10] | Unsourced | Research |
| I. Keypoint-only marker set (opencap-core mmpose XML and setups), no augmenter | On-device, as input to 02's IK | Apache-2.0 [12] | None | Yes | Expected worse than augmented markers; unmeasured (02 option I) | None | 02's v1 IK input |
| J. AddBiomechanics | Cloud service | GitHub reports NOASSERTION [15]; 02 found GPL-3.0 plus a data-sharing clause | n/a | n/a | Not an augmenter: it scales and runs IK from markers | n/a | Source of the enhancer's training data only |
| K. Keep `OpenCapMarkerAugmenter43` (rule-based) | On-device | Ours | n/a | Yes | Unmeasured; fixed anthropometric offsets; foot vector contaminates the femur frame (`:79-82`) | Negligible | Shipped |

Notes:

- **A versus B.** They run the same weights. A is a few hundred lines of Kotlin with no native code, runs inside `gradlew test` (04 Tier 0) and gives full control of the numerics. B already exists as a file and is the oracle for A. Pose2Sim's ONNX graph is tf2onnx output with Loop and MatMul ops rather than a fused LSTM [11]; the ORT prebuilt Android package includes all operators [14], so B will run, but its speed on a phone is unknown.
- **D** is the cheapest trained model, beats OpenCap's previous augmenter on the accuracy task (5.1 versus 5.3 deg) and is stateless, so it is rate-independent. It suits a live preview, not the canonical record.
- **E** is rejected: larger, slower and worse on joint angles than the LSTM.
- **F and G** are phase 2, taken only if 04's harness shows the input adapter is the error source.
- **I** is 02's v1 IK input and stays the fallback whenever the trained augmenter is unavailable (legal gate not passed, inputs refused).

## 4. Recommendation

**On-device. No cloud path is needed for the augmenter.** GCP is used only for an optional one-off fine-tune (F) and for 02's cloud OpenSim verifier, which consumes our marker TRC.

1. **Canonical: v0.3 LSTM as a Kotlin kernel (A)**, run post-hoc on every trial once its keypoint track is ready. B (Pose2Sim's ONNX, and Keras on the desktop) is the CI oracle. If phone profiling shows the Kotlin kernel misses its budget (§5.8), the post-hoc path switches to B; idempotence does not depend on which one runs (§5.5).
2. **Rate policy: resample to 60 Hz.** The model was trained on 60 Hz windows [10]. Trials captured at 30 fps are upsampled to 60 Hz; trials at 120 or 240 fps are downsampled to 60 Hz; the output is resampled back to capture timestamps. This differs from OpenCap, which feeds 120/240 fps unresampled [2][19]. The harness (04) compares "resample to 60" with "native rate" on 60 and 120 fps trials; the policy is recorded in every output so it can change without overwriting results.
3. **Live preview: Linear (D) per frame**, labelled "live preview" and never persisted as the canonical record. A streaming LSTM is not the default live tier, because at 30 fps it would feed a 60 Hz-trained model at half rate, and its input (1-euro smoothed) differs from the post-hoc input (zero-phase filtered), so the two would not match anyway.
4. **Input adapter (MediaPipe 33, RTMPose, later Halpe26 -> OpenPose names).** `Neck` = shoulder midpoint, `midHip` = hip midpoint. opencap-core does the same for its mmpose (HRNet) path: it takes the midpoint of the two 2D keypoints and the lower of their two confidences, per camera, before triangulation (`utilsDetector.py:389-408`) [21]; Pose2Sim does the same [11]. Our adapter takes the 3D midpoint after triangulation or lifting, which differs slightly under perspective; 04's harness compares the two. Hip, Knee, Ankle, Shoulder, Elbow and Wrist map directly; Heel = `heel`; BigToe = `foot_index`. SmallToe is synthesised from OpenCap's own virtual-marker geometry, not from Pose2Sim's rule (§5.2). SmallToe is flagged `estimated` in every output. When 07's licence-gated Halpe26 tier exists, its native small toes replace the synthesised ones.
5. **Marker names.** Emit OpenCap's 43 `_study` names, including `RHJC_study` and `LHJC_study`. `V.Sacral` and `Sternum` are not part of the 43; they are kept only as unweighted extras for the rig and BVH exports, as 02 §4 says.
6. **Fallback chain for IK input.** LSTM v0.3 markers -> 02's keypoint-only set (I). The rule-based class is renamed `RuleBasedMarkerAugmenter`, kept for legacy sessions and test fixtures, and used only when the user selects it explicitly. Linear is never the IK input by default; it may be selected explicitly and is labelled.
7. **Model selection** stays in 02: `openSimModel` and `scalingSetup` are session settings that pick the marker XML and setups for 02's on-device IK. The shoulder model is offered only after 02's parser audit passes. Changing either reuses the existing marker track.
8. **Gate.** The v0.3 and Linear weights ship in the APK only after the legal review of training-data provenance (README W1.4/W4.3 gate, §8). Until then the build ships the kernel and tests with the weights in a debug-only asset, and production IK uses option I.

**Disagreement with README, stated.** README W1.4 says "port OpenCap LSTM augmenter v0.3 to ONNX". This file picks a Kotlin kernel for the canonical path and keeps ONNX as the oracle and fallback, because the network is small and plain, a Kotlin kernel is testable on the JVM without a second ORT build (04 §5 warns that a desktop ORT dependency conflicts with `onnxruntime-android` on the classpath), and it adds no native code. README §2.3 records this as D19, and W1.4 has been rewritten to match.

## 5. End-to-end design

### 5.1 Modules (`biomechanics/augment/`)

- `interface MarkerAugmenter { val id: AugmenterId; fun augmentTrial(track: KeypointTrack3D, subject: QuantisedAnthro): MarkerTrack }`
- `interface FrameMarkerAugmenter { fun step(frame: Keypoints3D, subject: QuantisedAnthro): Markers43 }` for the live tier (Linear only).
- Implementations: `LstmV03Augmenter` (Kotlin kernel), `LinearAugmenter`, `RuleBasedMarkerAugmenter` (today's code, renamed).
- `KeypointAdapter`: MediaPipe 33, RTMPose and Halpe26 to the OpenPose-15/7 names. The shipped RTMPose body7 engine outputs COCO-17 only and fabricates heel and toe points (07-pose-models.md §2), so those points count as invalid input, never as `estimated`; such trials hit the feet-not-visible refusal in §5.2 (02 gives the same points weight 0). It returns positions plus per-point `estimated` flags, and refuses the trial when a required point is below a confidence threshold for more than a set share of frames (threshold and share set on the harness; unsourced today).
- `AugmenterRegistry`: id -> implementation and `modelSha256`. Ids: `opencap-lstm-v0.3`, `enhancer-linear-v1`, `rule-based-v1`.
- Assets: `assets/augmenter/opencap_lstm_v0.3_{body,arm}.bin`, `enhancer_linear_{body,arm}.bin`, each with `mean`/`std`, a `manifest.json` of sha256s, and the Apache-2.0 text plus a "converted from weights.h5 by KineticCap" note (Apache-2.0 §4(b)). Neither opencap-core nor marker-enhancer has a NOTICE file, so there is no upstream NOTICE to copy [1][9]. If B ships Pose2Sim's `.onnx` files, Pose2Sim's BSD-3-Clause copyright notice and disclaimer are added too [11].

### 5.2 Input adapter details

- **Small toe from OpenCap's geometry.** In `LaiUhlrich2022_markers_openpose.xml`, with L = |BigToe - Heel| (about 0.210 m on the generic model), the small toe sits about 0.12 L behind the big toe along the heel-to-toe direction and 0.27 L lateral of it (arithmetic from the coordinates in §1 [5]). The adapter uses those ratios: `SmallToe = BigToe - 0.12 L d + 0.27 L n`, with d the unit heel-to-toe vector and n the unit lateral direction (hip axis, outward for that side, made orthogonal to d). Pose2Sim's rule (`add_smalltoe_data`, `common.py:457-500`) uses 0.5 L lateral and 0.2 L back [11], about twice OpenCap's lateral offset; it is kept as a harness variant only.
- **Gaps.** Cubic-spline fill up to a set number of frames; frames still missing are marked invalid in the output, never invented.
- **Feet out of frame.** If both feet are invalid for more than half the trial, the augmenter refuses the trial with "Markers not computed: feet not visible". The IK input then falls back to the keypoint-only set (I) if 02 accepts it, otherwise to keypoints only.

### 5.3 Kernel

- A script in `scripts/` exports `weights.h5` once to little-endian float32 blobs in Keras gate order (i, f, c, o), with a manifest of sha256s. It is run by hand, not in the build.
- Step: z = x W + h U + b; i = sigmoid(z_i), f = sigmoid(z_f), c' = tanh(z_c), o = sigmoid(z_o); c = f c + i c'; h = o tanh(c). Four layers (body) or five (arm), then the Dense layer, frame by frame. State is 2 x 128 floats per layer.
- **Numerics.** `+`, `*`, `/` on `Float` are IEEE 754 on Java 17 and later, where JEP 306 made all floating-point strict [17]. `java.lang.Math` functions, which `kotlin.math.exp` and `tanh` call, are "not defined to return the bit-for-bit same results" across implementations [16]. The kernel therefore computes sigmoid and tanh from `StrictMath.exp` (or a fixed polynomial), uses fixed loop order, no `Math.fma`, and one thread. That makes the output reproducible on the JVM; reproducibility on ART is tested (§6 item 11), not assumed. This matches 02 §5.5's position.

### 5.4 Post-hoc flow

Trigger: the trial's keypoint track becomes ready (single phone: at Stop; two-phone: after guest transfer and triangulation, 09). WorkManager unique work named by `markersKey`, `ExistingWorkPolicy.KEEP`.

1. Load the keypoint track (07's `.kc2d` after its keypoint cutoff, then the triangulated or lifted 3D track; 05, 09). The augmenter adds no filter of its own: the 2D keypoint cutoff is 07's layer and is applied before triangulation, as OpenCap does (README §2.3 filter layering).
2. Convert to the OpenSim world, Y up (`GravityAligner`).
3. Adapter (§5.2); gaps filled; invalid frames marked.
4. Resample to 60 Hz (cubic), per §4 item 2.
5. Quantise height to 1 mm and mass to 0.1 kg. The kernel is fed the quantised values, which are also the values in `markersKey`.
6. Normalise as `utilsAugmenter.py`: subtract `midHip`, divide by height, append height and mass, (x - mean) / std [2].
7. Run body and arm models over the whole sequence.
8. Un-normalise, resample back to capture timestamps, apply OpenCap's floor offset (global min y over predicted markers -> +0.01 m) [2], and record the offset applied.
9. Write `MarkerTrack` (header; T x 43 x 3 float32; per-frame validity; the input keypoints including `midHip`; footer sha256) to `sessions/<sid>/markers/<markersKey>.kcm` with `AtomicFile`.
10. Insert a Room `markers` row (`markersKey` PK, trialId, file, sha256, augmenterId, modelSha256, adapterVersion, rate policy, estimatedInputs, floorOffsetM, status).
11. Exports and 02's IK read the `MarkerTrack`. `TrcExporter.kt:28-30` stops recomputing markers per frame. The TRC is written in canonical bytes (02 §5.5: fixed column order, `%.6f`, LF), so 02's `staticTrcSha`/`dynamicTrcSha` chain from it.

Call-site changes: `MultiviewTriangulator.kt:557` and `SessionRepository.kt:489` stop computing markers per frame and enqueue the job; `PosePipelineCoordinator.kt:243-245` calls `LinearAugmenter` for the overlay when "Live markers" is on.

Legacy sessions: frames with rule-based markers stay readable, are labelled "Rule-based (legacy)", and offer "Recompute with OpenCap LSTM". Nothing is rewritten silently.

### 5.5 Idempotence

- **Key.** `markersKey = sha256(canonical JSON {inputTrackSha256, keypointFilterHz, adapterVersion, augmenterId, modelSha256 (body | arm | mean | std), ratePolicy, resampleHz, heightMm, massHg, floorOffsetPolicy, kernelVersion})`. It is named `markersKey`, not `derivedKey`, because 07 already defines `derivedKey = hash(runKey, keypointFilterHz, augmenterVersion, ikVersion)`. 07's `augmenterVersion` term becomes `markersKey`, and 02's `scaleKey`/`kinKey` chain from the TRC built from it.
- **Cache hit before work.** If `<markersKey>.kcm` exists with a valid footer hash, the job exits "up to date". Double taps, process death and reopening never run twice (unique work with `KEEP`). Idempotence comes from this lookup, not from bit-identical floating point (same position as 02 §5.5 and 03-kinetics.md §5.5).
- **New inputs give a new key.** Changing height, mass, filter, rate policy or augmenter creates a new file; the old one is kept. Switching back makes the old key current again with no compute. OpenCap's reprocess deletes old media instead (15-gcp-compute.md).
- **"Current" is derived, not stored.** The current marker track is the one whose key equals `markersKey(current trial settings)`. The settings (augmenterId, subject snapshot, filter) already live on the session and trial docs (14), so there is no mutable "current" flag to merge.
- **Crash safety.** `AtomicFile` leaves either no file or a complete one.
- **Determinism.** Within one device and kernel version, recompute is expected to be byte-identical and is tested. Across devices, identical bytes are expected but not relied on; §5.6 defines first-writer-wins for the case where they differ (for example the ORT fallback).

### 5.6 Storage in Firebase and on the phone

Consistent with 14-firebase-target.md and 02 §5.4.

- **Phone.** `sessions/<sid>/markers/<markersKey>.kcm` plus the Room `markers` table. Frames never go to Firestore.
- **Firestore record.** `users/{uid}/sessions/{sid}/markers/{markersKey}`: an immutable record, create-only, identical replay allowed (README §4.2 rule 11). Fields: `trialId`, `augmenterId`, `modelSha256`, `adapterVersion`, `kernelVersion`, `inputTrackSha256`, `keypointFilterHz`, `ratePolicy`, `resampleHz`, `heightMm`, `massHg`, `estimatedInputs` (e.g. `["RSmallToe","LSmallToe"]`), `floorOffsetM`, `validFrameShare`, `blobSha256`, `blobShas` (`[blobSha256]`, for the README D5 purge scan), `size`, `computedAtMs` (device value, so a replay is identical), `schemaVersion`.
- **Blob.** The `MarkerTrack` is a content-addressed blob at `users/{uid}/blobs/sha256/{hex}`, custom metadata `{sha256, kind: 'markers', schemaVersion}`, uploaded only when the trial's scope is cloud. Upload is unique work per sha256; a rules denial because the object exists counts as success; the server's `onObjectFinalized` re-hash marks it verified (14).
- **Trial doc.** Unchanged shape: the trial's blobs manifest keeps holding only primary content (14: hashes only, no state). Marker records are found by `trialId`.
- **First-writer-wins.** If a second device computes different bytes for the same `markersKey`, its create of the record is denied (not an identical replay). It then reads the existing record, downloads that blob by hash, verifies it, and replaces its local file. One key maps to one blob everywhere.
- **Outbox.** Kind `MARKERS_RECORD`, `UNIQUE(kind, entityId)` with `entityId = markersKey` (14 §5).
- **Other devices.** A device that sees a record whose key it already holds skips the download; otherwise it downloads by hash and verifies the sha256.
- **Delete.** The server purge (README D5, D18) removes `markers` records with the trial and deletes a marker blob only after the reference scan finds no other live doc (D5 keeps no reference counters, because triggers are at-least-once), as for 02's `kinematics`. The record therefore carries `blobShas` for that scan.
- **Cloud jobs.** 02's cloud verifier and 03's kinetics job list the marker TRC's sha256 among their inputs, so the job id is deterministic and no cloud re-augmentation happens.

### 5.7 UI

- Settings > Processing: "Marker augmenter" with OpenCap LSTM v0.3 (default once the legal gate passes), Linear (fast) and Rule-based (legacy). "Live markers" toggle. Model and scaling pose appear per 02 §5.1 (shoulder only after the audit).
- Session screen: a chip such as "Markers: OpenCap LSTM v0.3, 43 markers, small toes estimated", a progress indicator while the job runs, "Markers out of date" when settings changed, and "Versions" to pick an earlier key.

### 5.8 Latency budget

**Measured (local, not a primary source [20]).** Desktop Intel (family 6 model 186, 16 logical CPUs), onnxruntime 1.31.1 CPU, `intra_op_num_threads = 1`, Pose2Sim's v0.3 ONNX:

| Frames | Body | Arm |
|---|---|---|
| 60 | 16.8 ms | 17.5 ms |
| 300 | 71.5 ms | 90.6 ms |
| 600 | 150.8 ms | 165.8 ms |
| 1800 | 437.5 ms | 520.4 ms |

About 0.53 ms per frame for both models. No Android figure exists.

**Targets (design goals, unsourced, to be measured on a mid-range phone, CPU, one thread).** Time is measured from "keypoint track ready", so it excludes the two-phone transfer and triangulation (09).

| Stage | Target |
|---|---|
| Post-hoc LSTM, body + arm | at most 3 ms per 60 Hz frame: 10 s trial (600 frames) within 2 s; 60 s (3600) within 12 s; 5 min landmark-only take (18,000) within 60 s, in a foreground worker with progress |
| Adapter, resampling, I/O | at most 10% on top |
| Live Linear | at most 0.1 ms per frame; at most 1 fps drop versus "Live markers off" within the existing per-frame kinematics time in `PosePipelineCoordinator` |
| Memory | weights 4.4 MB fp32; state about 9 KB; output T x 43 x 3 x 4 B (18,000 frames = 9.3 MB) |
| APK | about +4.5 MB (LSTM + Linear weights, fp32). fp16 storage is not used: it changes the weights and so the outputs |

If the Kotlin kernel misses 3 ms per frame on the reference phone, the post-hoc path uses B, and §5.6's first-writer-wins covers cross-device byte differences.

## 6. Acceptance behaviors

1. Settings > Processing lists "Marker augmenter" with OpenCap LSTM v0.3 (default), Linear (fast) and Rule-based (legacy). The choice persists across restarts and syncs to a second signed-in phone.
2. Record a 10 s single-phone squat in airplane mode. Within 3 s of Stop the session shows "Markers: OpenCap LSTM v0.3, 43 markers, small toes estimated". For a two-phone trial, the same chip appears within 3 s of the triangulated track being ready.
3. Export TRC from that trial. The header has the input keypoints (including `midHip`) and the 43 OpenCap `_study` names, including `RHJC_study` and `LHJC_study`. `V.Sacral` and `Sternum` appear only when "extra markers" is ticked. Running 02's IK with `LaiUhlrich2022_markers_augmenter.xml` writes a marker-error `.sto` with 43 tracked markers, none NaN on valid frames.
4. Reopen the session and export again. No job runs (the chip reads "cached") and the TRC is byte-identical to the first.
5. Change subject mass from 70 to 80 kg. The session shows "Markers out of date". Recompute adds a new version; the old one stays under "Versions". Setting mass back to 70 kg makes the original current again with no compute.
6. Select Rule-based. The chip reads "Rule-based (legacy)" and the TRC header comment and Firestore record carry `augmenter=rule-based-v1`.
7. With "Live markers" on, markers render on the overlay labelled "live preview", and the debug HUD's FPS drops by at most 1 versus off.
8. A trial where both feet are out of frame for more than half the take shows "Markers not computed: feet not visible". No augmented markers are exported for it.
9. Signed in with cloud scope: the console shows one `sessions/{sid}/markers/{markersKey}` record with `augmenterId`, `modelSha256`, `estimatedInputs` and `blobSha256`, and exactly one `users/{uid}/blobs/sha256/{hex}` object. Pressing Recompute twice, or toggling the network mid-upload, leaves one record and one object.
10. Opening a session that was recorded before this change shows its markers as "Rule-based (legacy)" with a "Recompute" action; its existing exports are unchanged until the user recomputes.
11. CI (`gradlew test`): on a committed fixture (synthetic, or from 04's CC BY 4.0 Zenodo set), `LstmV03Augmenter` matches golden outputs produced by Keras and Pose2Sim's ONNX within 1e-5 m (provisional; OpenCap's own regression test uses `atol=1e-5` on post-augmentation TRC coordinates in metres [18]) and is byte-identical across two runs. An instrumentation test on a phone produces the same output sha256 as the JVM; a mismatch is reported, and falls back to §5.6's first-writer-wins rather than failing the build. OpenCap-derived fixtures such as marker-enhancer's `test_data/squats.trc` (from LabValidation) stay in 04's private bucket.
12. 04's Tier-0 harness reports marker error and joint-angle RMSE for rule-based, Linear, LSTM and keypoint-only (I) on the same fixtures, and for both small-toe rules and both rate policies.

## 7. How this beats OpenCap

1. **Offline, on the phone, in seconds.** OpenCap augments only on its servers after upload [1]. KineticCap augments with no network and the markers are usable before any sync.
2. **Live trained markers.** The Linear enhancer gives a trained live overlay during capture; OpenCap shows none.
3. **Versions, not overwrites.** Every (augmenter, filter, rate policy, height, mass) result is kept under its `markersKey`; switching back is instant. OpenCap's reprocess deletes old media (15).
4. **Provenance in every output.** Augmenter id, model hash, adapter version, rate policy, floor offset and estimated inputs are in the Firestore record and file headers. OpenCap stores the augmenter version only in session settings [1].
5. **One key, one blob.** Content addressing plus first-writer-wins means sync and cloud jobs dedupe by hash, even if two devices disagree in the last bit.
6. **Explicit tiers.** Linear for preview, LSTM for the record, keypoint-only for IK when the LSTM is gated, rule-based only on request. Nothing falls back silently.
7. **Model choice without reprocessing.** Changing the OpenSim model or scaling setup (02) reuses the marker track instead of rerunning pose estimation.

## 8. Risks and open questions

Risks:

- **Input-domain mismatch (main accuracy risk).** v0.3 was trained on keypoints defined as OpenSim virtual markers plus 18 mm noise [9][10]. MediaPipe's hip, shoulder and ankle landmarks have different, undocumented anatomical definitions, and monocular depth is noisier. A systematic offset larger than the training noise could bias pelvis and hip-joint-centre markers. Mitigation: measure on 04's harness; then G (offset adapter) or F (fine-tune).
- **Synthesised small toes** feed foot markers whose loss was double-weighted in training [10]. Ankle and subtalar angles may suffer. Flagged `estimated`; Halpe26 (07) removes it.
- **Training-data licence.** The code and weight files are Apache-2.0 [1][9]. The paper's 16 datasets have no per-dataset terms in the repo; 13 are linked and 3 are not [9][10]. CMU mocap's terms and AddBiomechanics' aggregate CC BY 4.0 status were not verified here. Only the authors and a legal review can settle this. Linear has the same issue, so the fallback while gated is 02's keypoint-only set (I), not Linear.
- **Rate.** Training used 60 Hz [10]; OpenCap feeds native rate [2][19]. Our 60 Hz resampling is an assumption until 04 compares it with native rate.
- **Kotlin performance** on low-end CPUs is unmeasured, and `StrictMath.exp` may be slower than `Math.exp` (unsourced). If the budget fails, B is used.
- **Postures.** Training rotations were about vertical plus 2 random ones [9]; Total Capture generalisation was 4.1 deg [10], but lying tasks are untested. 17-capture-qc.md should warn for prone and supine trials.
- **Floor offset.** OpenCap's offset assumes the feet reach the floor somewhere in the trial [2]. Seated or lying trials may misplace the floor. The offset is recorded and shown.
- **Legacy sessions.** Existing sessions hold rule-based markers under non-`_study` names. The migration must keep them readable and labelled (§6 item 10).
- **Shoulder model.** It is "beta" in OpenCap [8], and the 7 arm keypoints give little information about scapular translation. 02 gates it behind a parser audit; shoulder IK quality is unvalidated.

Open questions:

1. Does Apache-2.0 on the repos clear the v0.3 and Linear weights for commercial Play distribution, given datasets whose terms are not stated? Ask the authors; legal review.
2. What are the Android latencies of the Kotlin kernel and of B on the reference phone?
3. How large is the MediaPipe-versus-OpenPose keypoint offset per keypoint (mm) on LabValidation or the Zenodo set (04)? Is a static offset (G) enough, or is F needed?
4. Resample to 60 Hz or feed native rate, for 30, 60, 120 and 240 fps?
5. When height or mass is unknown (anonymous quick capture), use an estimated height and the training-mean mass (66-67 kg [4]), or refuse the LSTM and use option I?
6. Do the JVM and ART produce the same output hash with `StrictMath`?

## 9. Verification notes

Refuted or corrected during review:

- **Linear compute.** 5,616 is the Linear parameter count (5,040 + 576) [10], not its multiply-adds. Multiply-adds are 47 x 105 + 23 x 24 = 5,487.
- **"Whether OpenCap resamples before augmenting is unsourced."** It is answerable: OpenCap does not resample. It uses the video frame rate [19] and feeds the whole trial to the model [2].
- **1e-5 tolerance.** opencap-core's `tests/test_main.py:394` uses `atol=1e-5` on post-augmentation TRC coordinates in metres [18], not on normalised network units.
- **Training-mean height and mass** are cited from opencap-core's own `mean.npy` [4], not Pose2Sim's copy.
- **Scaling augmentation** used discrete factors of 90, 95, 105 and 110% [10], not a continuous range.
- **Hours of training data.** The paper says 1433 h [10]; the web app says 1475 h [8]. Both are stated.
- **Datasets.** The paper used 16; the README links 13 [9][10]. F cannot be reproduced from public links alone.
- **Pose2Sim small toe.** Its offset is 0.2 L backward and 0.5 L lateral [11], about twice OpenCap's lateral geometry [5]. The design uses ratios from OpenCap's XML.
- **v0.2 fallback** applies when server session settings lack `augmentermodel` (`utils.py:764-766`, `:796-798`) [3], not to every session without metadata.
- **Determinism.** "Plain Kotlin float loops are bit-reproducible across ARM and x86" was unsupported: `Math` functions are not bit-for-bit specified [16]. The kernel uses `StrictMath` and tests ART; idempotence rests on the key lookup.
- **02 status.** 02-opensim-scale-ik.md exists and recommends on-device Kotlin scale + IK with cloud OpenSim as verifier. This file's IK references follow it; the earlier "cloud IK with the ISB shoulder model" acceptance item was dropped, and the shoulder model is gated by 02's audit.
- **"Exactly 43 markers" in the TRC** was dropped. OpenCap's augmented TRC keeps the input keypoints [2], and 02 needs `midHip` for the static-window root.
- **"Loads in OpenSim without unknown-marker warnings"** was replaced with an observable IK marker-error check (§6 item 3).
- **Firestore shape.** A `markers` array with a `current: true` flag inside the trial manifest conflicted with 14 ("hashes only, no state", map shape, per-field merge). Replaced with immutable per-key records and a derived "current".
- **Key name.** The research's `derivedKey` clashed with 07's `derivedKey`. Renamed `markersKey`, with 07's key chaining from it.
- **Quantised anthropometrics.** The kernel is now fed the same rounded height and mass that go into the key.
- **Live streaming LSTM** was dropped as the default live tier: rate mismatch at 30 fps, and its result would not match post-hoc anyway.
- **CI fixture.** marker-enhancer's `test_data/squats.trc` comes from OpenCap LabValidation; per 04 it stays private.
- **Two-phone timing** is measured from "keypoint track ready", not from Stop.
- **Filter layer.** The augmenter adds no filter; it uses 07's keypoint cutoff applied before triangulation (README §2.3).

Settled in the README integration pass (2026-12-04): opencap-core builds `Neck` and `midHip` for mmpose inputs as 2D midpoints with the minimum confidence [21].

Not checked: CMU mocap and AddBiomechanics data terms (a CMU fetch failed on a TLS error); the 16.3 mm LSTM arm RMSE line in full (truncated in the fetched PDF text); any phone latency; ART behaviour of `StrictMath`.

The desktop latency table and the observation that prefix outputs of the ONNX model are identical (max difference 0.0) come from a local script [20], not from a primary source. Prefix equality is expected from the unidirectional LSTM [9].

## Sources

1. opencap-core `main.py` (Apache-2.0 repository). https://github.com/stanfordnmbl/opencap-core/blob/main/main.py
2. opencap-core `utilsAugmenter.py`. https://github.com/stanfordnmbl/opencap-core/blob/main/utilsAugmenter.py
3. opencap-core `utils.py`. https://github.com/stanfordnmbl/opencap-core/blob/main/utils.py
4. opencap-core `MarkerAugmenter/LSTM` (v0.3_lower and v0.3_upper: `model.json`, `metadata.json`, `mean.npy`, `std.npy`, `weights.h5`). https://github.com/stanfordnmbl/opencap-core/tree/main/MarkerAugmenter/LSTM
5. opencap-core `LaiUhlrich2022_markers_openpose.xml`. https://github.com/stanfordnmbl/opencap-core/blob/main/opensimPipeline/Models/LaiUhlrich2022_markers_openpose.xml
6. opencap-core `MarkerAugmenter/LSTM/versions.txt`. https://github.com/stanfordnmbl/opencap-core/blob/main/MarkerAugmenter/LSTM/versions.txt
7. Uhlrich et al., "OpenCap: Human movement dynamics from smartphone videos", PLOS Comput Biol 2023. https://journals.plos.org/ploscompbiol/article?id=10.1371/journal.pcbi.1011462
8. opencap-viewer `Neutral.vue` (augmenter tooltip, model and scaling options, frame rates; Apache-2.0). https://github.com/opencap-org/opencap-viewer/blob/main/src/components/pages/Neutral.vue
9. stanfordnmbl/marker-enhancer (README, LICENSE Apache-2.0, `settings.py`, `train_lstm_linear.py`, `reference_models`, `test_data`). https://github.com/stanfordnmbl/marker-enhancer
10. Falisse et al., "Marker data enhancement for markerless motion capture", bioRxiv 2024.07.13.603382, published in IEEE Trans Biomed Eng 2025. https://www.biorxiv.org/content/10.1101/2024.07.13.603382.full.pdf ; https://doi.org/10.1109/TBME.2025.3530848
11. Pose2Sim (BSD-3-Clause): `markerAugmentation.py`, `common.py` (`add_smalltoe_data`, `add_neck_hip_data`), `MarkerAugmenter/LSTM/v0.3_{lower,upper}/model.onnx`. https://github.com/perfanalytics/pose2sim/blob/main/Pose2Sim/markerAugmentation.py ; https://github.com/perfanalytics/pose2sim/tree/main/Pose2Sim/MarkerAugmenter/LSTM
12. opencap-core `opensimPipeline/Models` (`LaiUhlrich2022.osim`, `LaiUhlrich2022_shoulder.osim`, marker XMLs). https://github.com/stanfordnmbl/opencap-core/tree/main/opensimPipeline/Models
13. LiteRT, "TensorFlow RNN conversion". https://developers.google.com/edge/litert/models/rnn
14. ONNX Runtime install docs (Android package). https://onnxruntime.ai/docs/install/
15. AddBiomechanics repository. https://github.com/keenon/AddBiomechanics
16. Java SE 17 `java.lang.Math` API documentation. https://docs.oracle.com/en/java/javase/17/docs/api/java.base/java/lang/Math.html
17. JEP 306, "Restore Always-Strict Floating-Point Semantics". https://openjdk.org/jeps/306
18. opencap-core `tests/test_main.py`. https://github.com/stanfordnmbl/opencap-core/blob/main/tests/test_main.py
19. opencap-core `utilsChecker.py` (frame rate from `CAP_PROP_FPS`, `:1568`) and `utilsSync.py` (`:72`). https://github.com/stanfordnmbl/opencap-core/blob/main/utilsChecker.py ; https://github.com/stanfordnmbl/opencap-core/blob/main/utilsSync.py
20. Local benchmark, not a primary source: onnxruntime 1.31.1 CPU, one thread, Pose2Sim v0.3 ONNX, script `C:/Users/saura/AppData/Local/Temp/claude/878206474210e37d/48333bc6-abbf-437f-b079-cbbb9b01aae7/scratchpad/scripts/bench.py` (scratchpad; may be cleared).
21. opencap-core `utilsDetector.py` (mmpose-to-OpenPose conversion; `midHip` and `Neck` as midpoints, lines 389-408). https://github.com/stanfordnmbl/opencap-core/blob/main/utilsDetector.py

Sibling files relied on: README.md, 02-opensim-scale-ik.md, 03-kinetics.md, 04-validation-benchmark.md, 05-monocular-3d.md, 07-pose-models.md, 08-session-video.md, 09-multi-camera.md, 14-firebase-target.md, 15-gcp-compute.md, 17-capture-qc.md.
