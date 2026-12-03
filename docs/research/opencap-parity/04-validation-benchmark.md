# Accuracy validation against marker-based mocap

Status: research, not built. Date: 2026-12-03. Part of the OpenCap parity research (see README.md in this folder).

Scope: OpenCap's public validation dataset and the scripts that reproduce its results, regression fixtures built from real data, a benchmark of pose models by biomechanical error, and how KineticCap should measure, gate and publish its own accuracy.

## 1. What OpenCap does

**Public dataset.** OpenCap publishes its validation data on SimTK in two parts [2][3]:

- **LabValidation**: 10 subjects doing squats, sit-to-stand (STS), drop jumps (DJ) and walking, including asymmetric variants (for example `DJAsym`, `walkingTS`, `squatsAsym`, `STSweakLegs`) [6]. It contains marker-based mocap, ground reaction forces (GRF), EMG for 10 muscles, RGB video from 5 cameras, and processed OpenSim models, inverse kinematics (IK), inverse dynamics (ID) and simulations [2].
- **FieldStudy**: 100 subjects, processed data only. The video is withheld because the IRB protocol is more restrictive [2].

Download sizes are 19,051 MB for LabValidation with videos, 2,889 MB without videos, and 1,645 MB for FieldStudy. Release v0.1 is dated 2022-10-06, and the video zip was updated 2023-07-29. The download is labelled "Apache 2.0 Use Agreement" [3]. The agreement text sits behind a login-gated confirmation page and has not been read (section 9).

**Lab protocol.** Five iPhone 12 Pro cameras stood at 0, ±45 and ±70 deg and recorded 720x1280 at 60 Hz. The headline results use only the ±45 deg pair [1]. `labValidationVideosToKinematics.py` defines the 2-, 3- and 5-camera setups [5].

**Reproduction scripts.** `opencap-core/ReproducePaperResults` holds `labValidationVideosToKinematics.py`, `computeScalars.py`, `gatherSimulationResults.py` and `makePaperPlots.py` [4]. Two details matter for comparability:

- `labValidationVideosToKinematics.py` defaults to OpenPose (Windows only) and marker augmenter `v0.2`. The paper's HRNet 4.5 deg result needs settings other than these defaults, and the paper used the preprint augmenter model [5][17].
- `computeScalars.py` does **not** score whole trials against `Mocap/IK` .mot files. It loads `OpenSimData/Video/HRNet/2-cameras/Dynamics/{motion}_results.npy` and compares the mocap-based (`ref`) and video-based (`sim`) dynamic-simulation results. Before scoring, it segments each trial: walking stance from the force plates (`segmentWalkStance`), the drop jump by `segmentDJ`, one squat repetition from `pelvis_ty`, and STS as a whole. It then interpolates each segment to N=101 samples and only then computes MAE, RMSE and MAE as % of range. It time-aligns the signals only for DJ [6].

**Regression tests.** The opencap-core `tests/` suite (`test_main`, `test_sync`, `test_calibration`, `test_intrinsics`, `test_api`, `test_getmetadatafromserver`) runs against the `stanfordnmbl/opencap-test-data` submodule [9]. `test_main.py` compares MOT output within these tolerances: rotations 2.5 deg max and 0.5 deg RMSE, `pro_sup` 5 deg and 1 deg, translations 2 mm and 1 mm. TRC output is compared at atol 1e-3, post-augmentation output at 1e-5, and scale factors at 1e-3 [7]. The CHANGELOG v1.1 adds these regression tests [8]. They check that the pipeline reproduces itself. They do not check accuracy against mocap.

**Pose-model benchmark.** OpenCapBench (MIT) ranks 2D pose models by the OpenSim joint-angle RMSE they produce on the LabValidation data. It uses Cam1+Cam3, 16 movements x 10 subjects, with trials 2-8 s long [10][12]. Its time alignment (`benchmarking/metrics.py`) searches shifts in `range(-40, 40)` (that is -40..+39 frames) for the best `knee_angle_r` shift and the best `knee_angle_l` shift, applies the mean of the two (the code calls it "median"), and then reports waveform RMSE per DOF [11]. The same paper introduces SynthPose, which fine-tunes ViTPose and HRNet to output 52 points (17 COCO keypoints plus 35 anatomical markers) [12][19].

**OpenCap Monocular** reuses the lab dataset from a single anterolateral 45 deg camera: WHAM, then camera and pose optimisation, then OpenSim IK. It was validated on walking, squats and STS only, with no drop jumps [13][14].

**Published accuracy.**

| Pipeline | Kinematics | Other metrics | Source |
|---|---|---|---|
| Two-camera, HRNet | 4.5 deg MAE over 18 rotational DOFs (per-DOF range 1.7-10.3) | Pelvis translation 12.3 mm (5-20.3 mm per DOF); GRF 6.2% BW (vertical 11.4, AP 3.5, ML 3.8); joint moments 1.2% BW*ht; marker error 32 mm (upper extremity 39, pelvis 38, lower extremity 27) | [1] |
| Two-camera, OpenPose high-res | 4.3 deg | Marker error 31 mm | [1] |
| Two-camera, OpenPose default | 4.7 deg | Marker error 35 mm | [1] |
| 3 or 5 cameras (HRNet) | 3 cameras: no improvement. 5 cameras: kinematics improve by under 0.3 deg | 5 cameras: marker error 29 mm | [1] |
| OpenCap Monocular | 4.8 deg rotational MAE; 3.4 cm pelvis translation | Walking vertical GRF 9.7% BW (two-camera 12.2-13.5); first-peak KAM MAE 0.36% BW*ht (two-camera 0.41) | [13][14] |
| Monocular paper's CV+IK baseline | about 9.3 deg and 11.0 cm, **derived** from the reported 4.5 deg (48%) and 7.6 cm (69%) improvements | | [13] |
| OpenCapBench, OpenCap HRNet+LSTM | RMSE: knee 4.3, hip flexion 6.8, ankle 6.2, pelvis tilt 7.4, lumbar extension 9.2 deg | | [12] |
| OpenCapBench, COCO-WholeBody HRNet-W48, direct IK, no augmenter | RMSE: hip flexion 23.4, lumbar extension 39.1 deg | | [12] |

Table 2 of the OpenCapBench paper extracted with garbled headers, so its column-to-DOF mapping was inferred from the order in its section 3.3 [12].

**Latency.** None of these pipelines runs in real time. In the field study, setup took about 5 min per participant and collection took 8 h for 100 people. Processing took about 2 min of kinematics and about 35 min of kinetics per squat on one server, 31 h of compute on a 32-thread CPU in total [1]. OpenCap Monocular processes a 10 s video in under 2 min on an NVIDIA RTX 4090 [14].

## 2. What KineticCap does today (with path:line refs)

Nothing has been validated against marker mocap. `docs/TEST_AND_VALIDATION_REPORT.md` lists only PASS/FAIL results on synthetic tests. Every device fps or latency figure in the repo is log prose that was never re-measured. The replay seams mostly exist, but these blockers stand:

1. **Frame drops in the pipeline.** `PosePipelineCoordinator.processFrame(rgba, w, h, captureTimestampMs)` is a usable entry point. It drops frames on purpose in two places: the thermal `dynamicFrameSkip` (`app/src/main/java/com/kineticcap/mocap/ml/PosePipelineCoordinator.kt:136-140`, set at `:109-112`) and `engineLock.tryLock()` (`:143-146`). A replay must turn both off. `SystemClock` is read at `:148-150` and `:200`, `:255-256`, but only for telemetry. The smoother already uses `captureTimestampMs` (`:241`), so the clock does not affect outputs.
2. **Engine state carries over between replays.** MediaPipe runs in `RunningMode.VIDEO` (`app/src/main/java/com/kineticcap/mocap/ml/MediaPipePoseEngine.kt:162`) and clamps timestamps to `max(timestampMs, lastVideoTimestampMs + 1)` (`:209-211`). If a second replay starts at frame 0 on the same engine instance, it gets 1 ms-spaced timestamps, and VIDEO-mode tracking changes. The smoother also keeps state. Every replay needs a fresh landmarker and a reset smoother.
3. **Gravity.** The aligner takes gravity from the phone IMU via the calibration profile (`PosePipelineCoordinator.kt:235-239`, `GravityAligner.toOpenSimWorldLandmarks`). Dataset videos have no IMU, so a harness must derive gravity from OpenCap's extrinsics and the checkerboard placement recorded in each subject's `sessionMetadata.yaml`.
4. **Marker names.** `OPENCAP_43_MARKER_NAMES` (`app/src/main/java/com/kineticcap/mocap/domain/model/BodyLandmarkIndex.kt:94-111`) has a KDoc that claims an "Exact 43 ... matching" set (`:94`). It includes `V.Sacral` (`:99`) and `Sternum` (`:111`), has no `_study` suffix, and lacks OpenCap's `RHJC_study` and `LHJC_study` [16]. Only 41 of 43 names match. Hip-joint centres are already computed in `app/src/main/java/com/kineticcap/mocap/biomechanics/JointAngleCalculator.kt:43` (`computeHipJointCentersFromLandmarks`) and used by `OpenCapMarkerAugmenter43.kt:43`, so the two missing markers are cheap to emit.
5. **MOT export.** `app/src/main/java/com/kineticcap/mocap/export/MotExporter.kt:13-40` has no `subtalar_angle_r/l`, so at most 16 of OpenCap's 18 rotational DOFs can be scored. `:113` writes non-finite values as `0f`, which would bias MAE.
6. **Synthetic tests only.** `app/src/androidTest/java/com/kineticcap/mocap/RealDevicePipelineInstrumentationTest.kt:44-60` feeds one still photo. The JVM "ONNX" test (`app/src/test/java/com/kineticcap/mocap/ExportersAndOnnxPipelineTest.kt:280-286`) only checks that the model file has bytes. The app ships `onnxruntime-android:1.32.0` only (`app/build.gradle.kts:126`). No benchmark compares MediaPipe with RTMPose-m; the engine is chosen by latency. `scripts/run_device_validation.ps1` captures but does not fail on bad results.
7. **No provenance on saved sessions.** `SessionSyncRecord` (`app/src/main/java/com/kineticcap/mocap/data/sync/SyncModels.kt:10-25`) has `modelName` but no pipeline fingerprint and no app version, so a session cannot be tied to a validated configuration. `versionCode = 1` (`app/build.gradle.kts:16`).
8. **No IK.** `backend/opencap_pipeline.py:378` defines `try_run_opensim_ik`, and nothing in `backend/` calls it.

Models in use: RTMPose-m body7 256x192 ONNX (`scripts/download_models.ps1:9`) and MediaPipe Pose Landmarker Full/Lite float16 (`:33-37`).

## 3. Options compared

| Option | Runs where | Code license | Weights / data license | Play Store usable | Accuracy (what it measures or gives) | Latency / size | Maturity |
|---|---|---|---|---|---|---|---|
| OpenCap LabValidation dataset (SimTK) [2][3] | either (stored in GCS) | n/a | Labelled "Apache 2.0 Use Agreement"; text unread | For internal validation and published numbers: likely, pending the agreement. Never ship participant video. | Mocap IK/ID on scaled LaiUhlrich2022, force plates, 5 phone views at 720x1280, 60 Hz [1][2] | 19,051 MB with video [3] | v0.1 (2022), video zip 2023 [3] |
| opencap-core ReproducePaperResults + `opensimPipeline` as reference scorer [4][6][16] | cloud | Apache-2.0 | LSTM augmenter v0.0-v0.3 in repo, Apache-2.0 [17] | Yes | Defines the paper's protocol: segmentation, N=101, MAE/RMSE/%range [6] | Per-trial IK time unsourced | Maintained; v1.1 adds regression tests [8] |
| OpenCapBench method [10][11][12] | cloud or JVM (method only) | MIT | n/a | Yes | Whole-trial RMSE per DOF after a -40..+39 knee shift [11] | Not reported | Research code, last push 2025-01-10 [10] |
| SynthPose weights [19] | cloud (benchmark only) | MIT (bench) | HF card says Apache-2.0; paper lists BEDLAM, Infinity VisionFit, 3DPW, COCO as training data [12] | Benchmark use only; shipping needs legal review | ViTPose-H RMSE: knee 8.3, hip flexion 8.3, ankle 7.6, pelvis tilt 5.1, lumbar 6.2 deg [12] | Server-class (ViTPose-H) | HF release |
| opencap-test-data fixture pattern [7][9] | either | No license (GitHub API) | n/a | Copy the pattern, not the files | Tolerance-based output comparison | n/a | Active |
| Synchronized Dual-System Marker-based and Markerless dataset (Zenodo) [39][40] | JVM | n/a | CC BY 4.0 (data); article CC BY-NC-ND 4.0 | Yes, with attribution | 21 subjects, two smartphones at 30 Hz, OptiTrack C3D at 120 Hz; walking, running, squats, lunges, high knees, jumping jacks. Markerless part is YOLOv8 COCO-17 keypoint CSVs, not video. No degree errors reported. | small | Published 2025-2026 |
| AddBiomechanics Dataset 1.0 [20][21] | cloud | engine repo license: NOASSERTION per GitHub API | CC BY 4.0 (core dataset) | Data yes; engine code license unclear | 273 subjects, 71.47 h, 57.55 h with GRF, >24 M frames; no video | ~4 h download at 50 Mbps [20] | ECCV 2024 |
| BioCV (Bath) [23][24] | cloud | n/a | Files "All Rights Reserved"; use limited to validating and developing mocap technology | Unclear; ask the authors | 15 subjects, 9 JAI cams 200 fps, Qualisys 200 Hz 42 markers, 4 Kistler plates 1000 Hz; CMJ, walking, running | 15 tars of ~15 GB | Sci Data 2024 |
| BMLmovi [25][26] | n/a | n/a | Non-commercial research only, no algorithm training, no redistribution | No | 90 actors, 4 views | n/a | PLOS ONE 2021 |
| Fit3D / Human3.6M [27][28] | n/a | n/a | Non-commercial / academic only | No (without commercial licence) | Joint-centre or mesh truth, not OpenSim coordinates | n/a | Established |
| On-device pixel replay (instrumentation test on Gradle Managed Device or Firebase Test Lab) [29][30] | on-device | Our code; AndroidX Test | MediaPipe Pose Landmarker Apache-2.0 [32]; RTMPose-m body7 see risks | Yes (test-only code) | Exactly what users run, per device and delegate | Device-dependent; repo figures unsourced. FTL: 45 min max per physical run, $5 per physical device-hour, $1 virtual [30] | GMD and FTL Gradle plugin (0.0.1-alpha05) documented [29] |
| JVM replay of landmark streams (Kotlin biomechanics) | JVM in `gradlew test` | Our code | n/a | Yes (test-only) | Exact for everything downstream of landmarks: aligner, filters, angles, markers, triangulation | Seconds | Robolectric/JVM tests exist |
| MediaPipe Tasks Python, CPU delegate, in CI or Cloud Run [31] | cloud / desktop | Apache-2.0 | Apache-2.0 [32] | Yes (test-only) | Regenerates CPU landmark streams from pixels without a device; not GPU/NNAPI numerics | unsourced | First-party |
| OpenSim scale + IK in a Cloud Run Job [18][34] | cloud | Apache-2.0 | n/a | Yes (server-side evaluation) | OpenSim coordinates from our TRC on the same model OpenCap uses | Task timeout default 10 min, max 168 h [34]; per-trial IK time unsourced | Production |
| Pose2Sim as alternative IK driver [38] | cloud | BSD-3-Clause | n/a | Yes | Wraps OpenSim scaling and IK | unsourced | Active (pushed 2026-11-30) |
| OpenCap Monocular (target only) [13][15] | cloud | Repo LICENSE: PolyForm Noncommercial 1.0.0 (paper section 9 says Apache 2.0; the repo file governs) | SMPL-family body models, non-commercial | No | 4.8 deg, 3.4 cm [13] | <2 min per 10 s video on RTX 4090 [14] | arXiv 2026; repo pushed 2026-11-12 |

Notes:

- **LabValidation is the primary benchmark.** OpenCap, OpenCap Monocular and OpenCapBench all report on it, so it is the only set where KineticCap's numbers compare directly. Its videos are `.avi`. Android has no platform extractor for AVI [37], so packs are re-encoded on a desktop or in Cloud Run.
- **Three scoring protocols exist and must not be mixed.** (a) The OpenCap paper protocol: segmented windows interpolated to 101 samples [6]. (b) The OpenCapBench protocol: whole trials, knee-based shift, RMSE [11]. (c) The Monocular paper's MAE, validated on walking, squats and STS only [13]. A number computed one way cannot be compared with a baseline computed another way.
- **The Zenodo dual-system dataset** is the only other licence-clean set found with two smartphones and optical mocap, and its 30 Hz rate matches KineticCap's live capture better than OpenCap's 60 Hz. It ships COCO-17 keypoints, not video, so it can test triangulation and angle code but not the pose models. Its 17 COCO points are a subset of KineticCap's 33 BlazePose points, so fixtures need a mapping, and DOFs that depend on missing points cannot be scored.
- **AddBiomechanics** is useful later for validating a GRF estimator (for example GaitDynamics, MIT [22]) once KineticCap estimates GRF. It could also replace hand-kept OpenSim setup files in the scorer, but its engine repo has no standard SPDX license, and uploads to the public service are shared [20]. Do not send private data to the hosted service.
- **MediaPipe Tasks Python** corrects an earlier assumption that MediaPipe can only be tested on a device. It runs on desktop and Linux [31], so CPU-delegate landmark streams can be regenerated in CI. Device runs remain the only way to measure GPU or NNAPI numerics.

## 4. Recommendation (on-device / GCP cloud / hybrid) and why

**Hybrid.** Measurement of the app's own pipeline runs on-device. Scoring through OpenSim and release aggregation run in a GCP Cloud Run Job. No user-facing feature depends on GCP.

Build a three-tier harness on the LabValidation data, with one pure-Kotlin scorer shared by tests and the app:

- **Tier 0, every commit, JVM.** Recorded landmark streams from real trials run through the exact Kotlin aligner, filters, angle code, marker builder and triangulator, and are scored against mocap IK. Fixtures from the CC BY 4.0 Zenodo set can be committed. Fixtures derived from OpenCap stay in a private bucket until the SimTK agreement is read.
- **Tier 1, nightly.** Pixel replay of 4 trials through the real APK on one Gradle Managed Device emulator and one FTL physical device. A Linux CI job also regenerates CPU landmark streams with MediaPipe Tasks Python and compares them with the committed baselines.
- **Tier 2, per release.** All trials x {mono Cam1, mono Cam3, two-phone Cam1+Cam3} x {MediaPipe Full, RTMPose-m} on FTL physical devices. Then a Cloud Run Job runs OpenSim scaling and IK on our TRC with OpenCap's LaiUhlrich2022 setups and scores everything.

Report four clearly labelled tracks, never merged into one number:

1. **OpenCap-protocol track**: segmentation and N=101 time normalisation ported from `computeScalars.py` (`segmentWalkStance` needs the dataset's force data). Comparable to 4.5 deg.
2. **OpenCapBench track**: whole-trial RMSE after the -40..+39 mean-knee shift. Comparable to the OpenCapBench table.
3. **Monocular-comparable track**: mono only, walking, squats and STS only, excluding DJ. Comparable to 4.8 deg.
4. Each of the above in two variants: **native** (our `JointAngleCalculator` output) and **OpenSim-IK** (our markers through OpenCap's scaling and IK).

Why:

- LabValidation is the only phone-video + mocap + force-plate set found with a permissive label, and it is the set all three OpenCap baselines use. BMLmovi, Fit3D and Human3.6M are non-commercial, and BioCV is "All Rights Reserved".
- Only on-device replay measures what users get, because GPU and NNAPI delegates differ by device.
- A JVM tier on recorded landmarks makes real-data accuracy a per-commit gate at no device cost.
- OpenSim has no Android build [18], so the OpenSim-IK variant has to run on a server. OpenCapBench shows why that variant matters: sparse COCO keypoints with direct IK reach 23.4 deg hip flexion and 39.1 deg lumbar extension RMSE [12]. The harness will show whether KineticCap's rule-based marker set is the bottleneck before anyone claims a number.

Fallbacks: without GCP, a developer desktop runs the same scorer container, and the native track (pure Kotlin) still produces numbers on 16 DOFs. Without FTL, Tiers 1 and 2 run on one USB phone through `connectedAndroidTest`, with a pass/fail exit code.

## 5. End-to-end design

### 5.1 Capture (pack preparation, once per dataset version)

Runs on a desktop or as a Cloud Run task.

- Download LabValidation with videos into a private GCS bucket.
- For each subject, session, trial and camera (Cam1 and Cam3 required), decode the `.avi` with ffmpeg and re-encode it as H.264 MP4 at the analysis size CameraX delivers (360x640 portrait). Write a second variant decimated to 30 fps, since live capture records at about 25-30 fps (repo log prose, unsourced). MP4 packs are megabytes per trial. PNG sequences would be tens of GB, and FTL would push them to every shard.
- Write `manifest.json` per trial, holding:
  - fps and frame count, plus the SHA-256 of each frame **after decode** (generated by decoding the MP4 with the same pixel conversion the app uses);
  - intrinsics, and a gravity vector derived from the extrinsics and the checkerboard placement read from **that subject's** `sessionMetadata.yaml` (not the template `defaultSessionMetadata.yaml`);
  - height and mass;
  - paths to the mocap IK `.mot`, the marker `.trc` and the force `.mot`.
- `datasetManifestSha` = SHA-256 over the sorted manifests.

### 5.2 Compute

**App changes:**

- `ml/PosePipelineCoordinator`: add a `ReplayPolicy` used only by tests and the debug Validation screen. It (1) skips the `dynamicFrameSkip` drop, (2) waits on `engineLock.lock()` instead of `tryLock()`, (3) creates a fresh engine instance and calls `smoother.reset()` at the start of every replay, and (4) feeds `captureTimestampMs = frameIndex * 1000 / fps`. No `FrameClock` injection is needed, because `SystemClock` affects only telemetry. Live capture behaviour is unchanged.
- A replay frame source decodes pack MP4s with `MediaExtractor` + `MediaCodec`, the same path the planned video-import feature uses. It checks each decoded frame's SHA-256 against the manifest before inference. A mismatch means the device decoder differs from the reference and fails the run loudly. Bit-exact H.264 decode across devices is expected but not sourced here; this check enforces it.
- `domain/model/BodyLandmarkIndex` + `export/TrcExporter`: emit OpenCap names with the `_study` suffix, add `RHJC_study`/`LHJC_study` from `computeHipJointCentersFromLandmarks`, keep `V.Sacral` and `Sternum` as extra markers, and fix the "Exact 43" KDoc.
- `export/MotExporter`: write non-finite values as `NaN`, not 0. Add `subtalar_angle_r/l` columns filled with `NaN`.
- New package `validation/` in pure Kotlin, with no Android imports:
  - `MotReader`, `TrcReader`;
  - `Segmenters` (ports of `segmentWalkStance`, `segmentDJ` and the squat segmenter, plus N=101 resampling);
  - `TimeAligner` (OpenCapBench mean-knee shift);
  - `DofMapper` (sign and zero conventions per DOF, verified on static trials);
  - `Metrics` (MAE, RMSE, % range, marker Euclidean error);
  - `ComparisonResult` (`@Serializable`).

  The same package is used by Tier 0, the replay test, the GCP scorer (run as a JVM jar so both sides share one implementation) and the in-app comparison.
- `androidTest/ValidationReplayTest`: pack-driven replay of mono, plus two-phone by feeding the Cam1 and Cam3 streams to `MultiviewTriangulator.solveTwoPhoneTrial`. It writes session JSON, TRC, MOT, a per-frame latency CSV and `outputSha` to `/sdcard/...` for `directoriesToPull` [29].
- Tier 0 `OpenCapFixtureRegressionTest`: runs recorded streams for a few trials (squat, STS, walking, DJ) and asserts per-DOF MAE ≤ `baselines.json` + 0.3 deg. On failure it names the DOF, the old and new MAE, and the trial. A desktop ONNX Runtime JVM dependency, if added for CPU RTMPose regeneration, goes in a separate Gradle module, because it shares the `ai.onnxruntime` package with `onnxruntime-android` and a classpath conflict is likely (unsourced).

**Determinism gate.** On the CPU delegate, two replays on one device must produce an identical `outputSha`. GPU and NNAPI run-to-run bit-exactness is not documented, so for those delegates the gate is a tolerance: max landmark difference and per-DOF MAE delta under thresholds set from the first measured runs.

**GCP Cloud Run Job `kc-validate`.** The container holds OpenSim from conda, the opencap-core `opensimPipeline` setups (Apache-2.0), and the Kotlin scorer jar. It runs one task per trial and device. Each task:

1. scales the model on the static trial;
2. runs IK on our TRC;
3. scores the native and OpenSim-IK variants on all three protocol tracks against mocap IK, and scores marker error against the mocap `.trc`;
4. writes `results.json`.

Pose2Sim (BSD-3) is the fallback IK driver [38].

### 5.3 Storage (GCS and Firebase)

**Run identity (content-derived):**

- `pipelineFingerprint` = SHA-256 of:
  - the model asset SHA-256s;
  - the canonical numerics-affecting subset of `PipelineSettings`;
  - a hash of the source files under `ml/`, `biomechanics/`, `export/` and `validation/`.

  It excludes `appVersionCode` and `assets/validation/`, so a release that changes no numerics keeps its validation, and injecting results does not change what was validated.
- `runId` = SHA-256(`pipelineFingerprint`, `datasetManifestSha`, device model, ABI, delegate, `scorerVersion`).

**GCS:**

- Raw data and packs live in a private bucket.
- Run artifacts live at `gs://…/runs/{runId}/…`, written with `ifGenerationMatch=0`. A retry gets 412 Precondition Failed [35]. The job then compares the existing object's hash. If they match, it treats the 412 as success. If they differ, it flags non-determinism and does not overwrite.

**Firestore, published results:**

- `validation/{pipelineFingerprint}/runs/{runId}`: one doc per device and delegate, written by the CI service account through Admin SDK `create()`, which fails if the doc exists [36].
- `validation/{pipelineFingerprint}/aggregates/{aggregateId}`: `aggregateId` = SHA-256 of the sorted `runId`s it covers. The final task creates it once all shards finish.
- Rules allow public read and `write: false`.
- Payload: per engine/mode/track/DOF MAE and RMSE, n trials, device, delegate, `datasetManifestSha`, `scorerVersion` and report URL, well under 1 MiB.
- Published numbers are never overwritten. A new dataset, scorer or pipeline produces new IDs.

**Firestore, user comparisons:**

- Path: `users/{uid}/comparisons/{comparisonId}`, with `comparisonId` = SHA-256(`sessionId`, reference file SHA-256, `scorerVersion`, alignment parameters).
- The comparison goes through the existing Room outbox as a new kind `COMPARISON`. Its metric payload is byte-deterministic: no `createdAt` and no `serverTimestamp` in the metric fields. Write timing lives only in a separate `syncedAt` field that rules allow on create only.
- Rules allow `create` when `request.auth.uid == uid` and `request.resource.data.comparisonId == comparisonId`. They reject updates that change metric fields; only `deleted` may change. A tombstone follows the session's.
- `users/{uid}/sessions/{id}` gains `pipelineFingerprint` and `appVersionCode`, both defaulted so old JSON still decodes. No frames sync, as today.
- User reference `.mot`/`.trc` files stay on the phone. Only metrics sync.

### 5.4 UI

- **Settings > About > Accuracy.** Reads `assets/validation/aggregate.json`, which a Gradle task injects at build time from the Firestore aggregate for the build's fingerprint. The file is not committed, so the code hash does not change. Rows are keyed by (fingerprint, device model, delegate). If the user's device or delegate has no row, the card shows the nearest measured device's numbers, labelled with that device's name.
- **Session detail.** A chip names the engine, and a line shows the validated MAE for that session's fingerprint, or "Not validated for this configuration".
- **Session detail > Compare with lab mocap.** The user picks a `.mot` or `.trc`. The app shows per-DOF MAE and RMSE, the chosen shift, and a `knee_angle_r` overlay. DOFs the app does not estimate show "not estimated".
- **Debug build: Settings > Developer > Validation.** Lists the packs on the device and runs them, showing progress, a per-DOF table, fps and the output hash.

### 5.5 Export

- A versioned HTML report for each aggregate: per-activity, per-DOF MAE and RMSE for every track, a chart of accuracy against measured ms per frame, and OpenCap reference lines labelled with their protocol.
- `results.json` and `aggregate.json` in GCS.
- Session exports carry `pipelineFingerprint` in the TRC/MOT header comments.

### 5.6 Idempotence summary

- Every unit of work has a content-derived key.
- Every write is create-only (GCS `ifGenerationMatch=0` [35], Firestore Admin `create()` [36]) or a byte-deterministic set under a hash ID.
- Re-running a release reproduces the same object names and doc IDs, so nothing published changes.
- A duplicate user import, an outbox retry or a second phone converges on one comparison doc.
- Inside the app, `ReplayPolicy` removes both drop paths and the engine and smoother state, so CPU replays are bit-reproducible.

### 5.7 Latency budget

All per-frame inference times here are **assumptions**: the repo's 54-69 ms figures are unsourced log prose. The first Tier-1 run measures real values and replaces them.

| Item | Size | Budget |
|---|---|---|
| Tier 0 (JVM) | KB-MB landmark streams | under 60 s added to `gradlew test` (target) |
| Tier 1 (nightly) | 4 trials x 2 cams x 120-480 frames (2-8 s at 60 Hz [12]) = 960-3,840 frames | about 1-4 min of inference at an assumed 60 ms/frame, plus MP4 push of a few MB. Fits FTL's 15 min default timeout and 45 min physical maximum [29][30]. |
| Tier 2 (release) | 160 trials (16 movements x 10 subjects [12]) x 120-480 frames = 19.2k-76.8k frames per cam-engine; 2 cams x 2 engines | at 60 ms: 0.32-1.28 h per cam-engine, 1.3-5.1 device-hours in total. At $5 per physical device-hour, billed per minute and rounded up [30]: about $6-26 plus per-shard setup minutes. Shard each run under 45 min. The 30 fps variant halves this. |
| GCP scoring | one task per trial and device | target under 30 min wall time; per-trial IK time unsourced; well within the 168 h cap [34] |
| In-app comparison | 10 s at 60 Hz, 16 DOFs x 80 shifts x 600 frames ≈ 0.8 M operations | target under 1 s on a mid-range phone (estimate) |
| Accuracy card | asset read | no network |

## 6. Acceptance behaviors

1. In airplane mode, Settings > About > Accuracy shows one row per mode and engine for the installed build. For example: "Two phones · RTMPose-m · Pixel 8 GPU · joint-angle MAE X.X° (16 DOFs, OpenCap-protocol track)". Next to it, OpenCap's reference "4.5° two-camera (18 DOFs)", and on mono rows "4.8° Monocular (walk/squat/STS)". A "Full report" link opens the report.
2. On a device or delegate with no measured row, the Accuracy card shows the nearest measured device's numbers, labelled with that device's name, and never presents them as its own.
3. After saving a trial, the Sessions row shows a chip with the engine name. Tapping the row shows the validated MAE for that session's pipeline fingerprint, or "Not validated for this configuration" when no benchmark row exists. A release build whose numerics-affecting inputs did not change keeps showing the validated MAE after a `versionCode` bump.
4. On a session, Compare with lab mocap with an OpenSim IK `.mot` shows per-joint MAE and RMSE, the chosen shift in frames, and a `knee_angle_r` overlay (ours against lab) within 1 s for a 10 s trial. Subtalar rows read "not estimated", never 0.
5. Importing the same `.mot` again for the same session shows identical numbers and adds no second comparison entry. Turning the network off and on during sync also leaves one entry.
6. A second phone signed in to the same account shows, within 30 s of the first phone going online, a metadata-only comparison row under the synced session row: reference file name, per-DOF MAE and scorer version. It shows no overlay, because session frames do not sync.
7. In a debug build, Settings > Developer > Validation lists the packs on the phone. Running "subject2 squat Cam1" on the CPU delegate shows a frame progress bar, then a per-DOF table and fps. Running it again shows the same output hash. On GPU, the second run shows "within tolerance" with the max landmark difference.
8. A replay whose MP4 decodes to a frame hash that differs from the manifest stops before inference with a message naming the frame index.
9. A change that worsens any DOF's MAE on the Tier-0 fixtures by more than 0.3 deg fails `gradlew test` with a message naming the DOF, the old and new MAE, and the trial.
10. An exported MOT contains `subtalar_angle_r` and `subtalar_angle_l` columns and writes `NaN` where a value is missing. An exported TRC contains `RHJC_study` and `LHJC_study`.
11. After a release run, the report shows per-activity, per-DOF MAE and RMSE for mono Cam1, mono Cam3 and two-phone, per engine, device and track, plus an accuracy-against-ms-per-frame chart with OpenCap reference lines. Re-running the release job leaves the report, the GCS objects and the Firestore docs unchanged. A run on an extra device adds a new `runs/{runId}` doc and a new aggregate without altering the earlier ones.

## 7. How this beats OpenCap

OpenCap validated its pipeline once, for server pipelines that take minutes per trial [1][14]. Its regression tests check that it reproduces itself, not accuracy against mocap [7]. KineticCap would:

1. Publish accuracy per release, per engine, per device and per delegate, on the same dataset and under the same protocols, with every number labelled by its protocol.
2. Report accuracy next to measured on-device latency. OpenCap cannot report that trade-off because it does not run on the phone.
3. Gate every commit on real-data accuracy fixtures.
4. Ship an on-phone "Compare with lab mocap" tool, so a clinic or lab can check KineticCap against its own mocap without Python.
5. Use only Apache, MIT, BSD or CC-BY assets for the harness. OpenCap Monocular's code is PolyForm Noncommercial [15].

Honest targets:

- Two-phone at or below 4.5 deg on the OpenCap-protocol track (16 of 18 DOFs, stated as such).
- Mono first below the derived ~9.3 deg CV+IK baseline, then towards 4.8 deg on walking, squats and STS.
- Marker error below 32 mm.
- GRF % BW once a GRF estimator exists.

KineticCap beats OpenCap only where the measured numbers say so, and the report shows them either way.

## 8. Risks and open questions

**Risks**

- **Current accuracy is unknown and may be far from 4.5 deg.** KineticCap's markers come from anthropometric rules on 33 BlazePose points, not a trained augmenter. OpenCapBench's 23.4 and 39.1 deg results for direct IK on sparse keypoints [12] suggest the first report may be poor. Porting the Apache-2.0 LSTM augmenter [17] is probably needed and belongs to the marker-augmenter topic.
- **Coordinate definitions.** Native angles are not LaiUhlrich2022 coordinates (zero pose, sign, axis order). `DofMapper` must be checked on static trials before native-track numbers are quoted.
- **Only 16 of 18 DOFs**, with no subtalar. Every mean must state its DOF set.
- **Gravity from extrinsics.** An error here biases pelvis tilt and lumbar extension, the worst DOFs in OpenCapBench [12]. Placement must be read per subject.
- **Two-phone geometry.** Per the prior audit, the essential-matrix weakness (a 7 deg rotation error still passes a test) may dominate two-phone error until it is fixed.
- **Shipped model licence (product risk, not only a benchmark risk).** The RTMPose-m body7 weights the app already ships were trained on AI Challenger, COCO, CrowdPose, MPII, sub-JHMDB, Halpe and PoseTrack18 [33]. Several of these have research-only terms (not verified per dataset here). Raise this with the pose-engine topic.
- **SynthPose provenance.** The weights' training data (BEDLAM, 3DPW and others [12]) carry their own terms (not verified). Benchmark-only use is lower risk.
- **Device variance.** GPU and NNAPI numerics vary by device, so no single headline number exists.
- **Dataset bias.** 10 healthy adults, lab lighting, 60 Hz iPhone video [1]. Hence the 30 fps variant and the Zenodo 30 Hz set.
- **FTL limits.** The FTL Gradle plugin is alpha (0.0.1-alpha05), and physical runs cap at 45 min [29].

**Open questions**

- What does the SimTK "Apache 2.0 Use Agreement" allow for derived landmark streams and for frames in a public report? Apache-2.0 is a software licence and does not address participant video. Until the text is read, keep derived fixtures private and put no frames in public artifacts.
- Do per-session checkerboard placements give gravity within 1 deg?
- What are the per-DOF, per-activity two-camera values (PLOS S2 Table) and the Monocular per-joint values (Fig. S1)? Neither was read, and both are needed for a fair 16-DOF subset.
- Which track should be the headline? Proposal: the OpenCap-protocol track, OpenSim-IK variant, because it compares with OpenCap. Show native next to it, because native is what users see.
- Which FTL devices to use: the SM_X406B tablet already used, a Pixel, and a mid-range Samsung?
- Are BioCV's terms compatible with a commercial app? Ask the authors.
- Should the LSTM augmenter port be part of this effort or tracked separately? Proposal: separately.

## 9. Verification notes

- **Refuted: "computeScalars.py computes per-DOF MAE against Mocap/IK on whole trials."** It compares Dynamics `ref` and `sim` results after segmentation and N=101 interpolation [6]. Resolution: sections 1 and 4 describe it correctly, and a separate OpenCap-protocol track ports the segmenters.
- **Unsupported: "video markers are aligned to mocap by the delay minimising mean marker difference, then the mean offset is removed."** No line in the scripts read supports it. Resolution: removed. Marker error is scored with the scorer's own documented alignment and labelled as such.
- **Unsupported: "fixed focus" in the lab protocol.** Removed.
- **Refuted: Tier-2 sizing of 600 frames per trial (96k frames, 6.5 h, $33).** OpenCapBench trials are 2-8 s [12]. Resolution: recomputed as a range (section 5.7), with setup minutes noted.
- **Unsupported: device latencies of 58, 53.9 and 68.7 ms.** These are repo log prose. Resolution: used only as labelled assumptions, to be replaced by Tier-1 measurements.
- **Corrected: the Monocular CV+IK baseline of 9.3 deg and 11.0 cm** is derived from the reported improvements [13] and is labelled as derived. Monocular excludes DJ, so the mono track excludes DJ.
- **Corrected: the OpenCapBench shift** is -40..+39 and uses the mean of the two knee shifts [11].
- **Corrected: `labValidationVideosToKinematics.py` defaults** are OpenPose and augmenter v0.2, not HRNet [5].
- **Recorded conflict: OpenCap Monocular licence.** The paper's section 9 says Apache 2.0, the repo LICENSE says PolyForm Noncommercial 1.0.0. The repo file governs [15].
- **Corrected: SynthPose provenance.** The HF card names no training data. The paper names BEDLAM, Infinity VisionFit, 3DPW and COCO as SMPL-based; it does not say SMPL-X [12][19].
- **Corrected: RTMPose body7 licence risk** applies to the shipped app, not only to benchmarking [33].
- **Corrected: the SystemClock determinism blocker was overstated.** The smoother uses `captureTimestampMs` (`PosePipelineCoordinator.kt:241`). The missing blocker was engine and smoother state across replays (`MediaPipePoseEngine.kt:209-211`). `FrameClock` was dropped and `ReplayPolicy` now re-creates the engine and resets the smoother.
- **Design fixes from the review:**
  - per-device Firestore runs (`runs/{runId}`) with a separate aggregate doc;
  - fingerprint excludes `appVersionCode` and the injected asset;
  - hash gate on CPU only, tolerance on GPU and NNAPI;
  - byte-deterministic comparison payload;
  - second-phone behaviour defined as metadata-only;
  - per-subject checkerboard placement;
  - MP4 packs instead of PNG;
  - desktop ONNX Runtime isolated in its own module.
- **Added options:** the Zenodo dual-system dataset [39][40], MediaPipe Tasks Python in CI [31], AddBiomechanics as a scorer (engine licence is NOASSERTION per the GitHub API), and OpenCap's segmenters.
- **Checked during writing:**
  - The code refs in section 2 were re-read on 2026-12-03.
  - `try_run_opensim_ik` is defined at `backend/opencap_pipeline.py:378`, and nothing in `backend/*.py` calls it.
  - GitHub API licences: Pose2Sim BSD-3-Clause, opensim-core Apache-2.0, GaitDynamics MIT, AddBiomechanics NOASSERTION.
- **Still unsourced:** per-trial OpenSim IK time, the FTL per-shard pack push, determinism of GPU delegates, bit-exact H.264 decode across devices (enforced by the hash check instead), and the ONNX Runtime classpath conflict.

## Sources

1. Uhlrich et al., OpenCap, PLOS Comp Biol 2023. https://journals.plos.org/ploscompbiol/article?id=10.1371/journal.pcbi.1011462
2. SimTK OpenCap project. https://simtk.org/projects/opencap
3. SimTK OpenCap downloads (FRS). https://simtk.org/frs/?group_id=2385
4. opencap-core ReproducePaperResults. https://github.com/opencap-org/opencap-core/tree/HEAD/ReproducePaperResults
5. labValidationVideosToKinematics.py. https://github.com/opencap-org/opencap-core/blob/HEAD/ReproducePaperResults/labValidationVideosToKinematics.py
6. computeScalars.py. https://github.com/opencap-org/opencap-core/blob/HEAD/ReproducePaperResults/computeScalars.py
7. opencap-core tests/test_main.py. https://github.com/opencap-org/opencap-core/blob/HEAD/tests/test_main.py
8. opencap-core CHANGELOG. https://github.com/opencap-org/opencap-core/blob/HEAD/CHANGELOG.md
9. opencap-test-data. https://github.com/stanfordnmbl/opencap-test-data
10. OpenCapBench repo. https://github.com/StanfordMIMI/OpenCapBench
11. OpenCapBench metrics.py. https://github.com/StanfordMIMI/OpenCapBench/blob/HEAD/benchmarking/metrics.py
12. OpenCapBench / SynthPose paper. https://arxiv.org/html/2406.09788
13. OpenCap Monocular (abstract). https://arxiv.org/abs/2603.24733
14. OpenCap Monocular (full text). https://arxiv.org/html/2603.24733
15. opencap-monocular repo and LICENSE. https://github.com/utahmobl/opencap-monocular
16. opencap-core opensimPipeline (LaiUhlrich2022 model, marker set, setups). https://github.com/opencap-org/opencap-core/tree/HEAD/opensimPipeline
17. opencap-core MarkerAugmenter. https://github.com/opencap-org/opencap-core/tree/HEAD/MarkerAugmenter
18. opensim-core. https://github.com/opensim-org/opensim-core
19. SynthPose ViTPose-base model card. https://huggingface.co/yonigozlan/synthpose-vitpose-base-hf
20. AddBiomechanics data download. https://addbiomechanics.org/download_data.html
21. AddBiomechanics Dataset paper. https://arxiv.org/abs/2406.18537
22. GaitDynamics. https://github.com/stanfordnmbl/GaitDynamics
23. BioCV dataset. https://researchdata.bath.ac.uk/1258/
24. BioCV article. https://pmc.ncbi.nlm.nih.gov/articles/PMC11604968/
25. BMLmovi licence page. https://www.yorku.ca/research/biomotionlab/?p=531
26. MoVi paper. https://arxiv.org/abs/2003.01888
27. Fit3D legal. https://fit3d.imar.ro/legal
28. Human3.6M EULA. https://vision.imar.ro/human3.6m/eula.php
29. Gradle Managed Devices and FTL plugin. https://developer.android.com/studio/test/gradle-managed-devices
30. Firebase Test Lab quotas and pricing. https://firebase.google.com/docs/test-lab/usage-quotas-pricing
31. MediaPipe Pose Landmarker. https://developers.google.com/edge/mediapipe/solutions/vision/pose_landmarker
32. MediaPipe Pose Landmarker Full model card. https://huggingface.co/litert-community/MediaPipe-PoseLandmarker-Full
33. MMPose RTMPose README. https://github.com/open-mmlab/mmpose/tree/main/projects/rtmpose
34. Cloud Run Jobs task timeout. https://docs.cloud.google.com/run/docs/configuring/task-timeout
35. Cloud Storage request preconditions. https://docs.cloud.google.com/storage/docs/request-preconditions
36. Firestore DocumentReference.create. https://docs.cloud.google.com/nodejs/docs/reference/firestore/latest/firestore/documentreference
37. Android supported media formats. https://developer.android.com/media/platform/supported-formats
38. Pose2Sim. https://github.com/perfanalytics/pose2sim
39. Synchronized Dual-System Marker-based and Markerless Motion Capture Dataset (Zenodo). https://zenodo.org/records/19720803
40. Dual-system dataset article. https://pmc.ncbi.nlm.nih.gov/articles/PMC13740320
