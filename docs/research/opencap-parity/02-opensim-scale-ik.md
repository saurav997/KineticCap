# OpenSim scaling and inverse kinematics

Status: research, not built. Date: 2026-12-04. Part of the OpenCap parity research (see README.md in this folder).

Scope: choosing the musculoskeletal model (`LaiUhlrich2022` or its shoulder variant), scaling it to the subject from a neutral trial (upright or "any pose" setup), running inverse kinematics (IK) on each trial, and exporting a scaled `.osim` and IK `.mot` that open in OpenSim. It covers README inventory rows 20-22 and answers README open question 11 (IK on the phone or in the cloud first). Marker quality comes from [01-marker-augmenter.md](01-marker-augmenter.md). The cloud backbone is in 15-gcp-compute.md and the data model is in 14-firebase-target.md. This file depends on both.

## 1. What OpenCap does

**Model.** OpenCap's pipeline ships `LaiUhlrich2022.osim` and `LaiUhlrich2022_shoulder.osim` [7][9]. The full-body file has 35 coordinates: 33 degrees of freedom (DOF) plus two patellofemoral "beta" coordinates driven by `CoordinateCouplerConstraint`s. It also has 22 bodies, 80 `Millard2012EquilibriumMuscle`s and 13 `CoordinateActuator`s [7][1]. Its joints are 10 `CustomJoint`s, 10 `PinJoint`s and 2 `WeldJoint`s. The `CustomJoint` transform axes use only four function types: `Constant` (21), `LinearFunction` (23), `PolynomialFunction` (10) and `SimmSpline` (6). The model has 44 `WrapCylinder`s and 81 `mesh_file` references [7]. The opencap-core `Models` folder ships no Geometry meshes [9]. The model credits "Rajagopal et al. (2016), Lai et al. (2017), Uhlrich et al. (2022)" [7]. The shoulder variant is selected when the session's `openSimModel` contains "shoulder" (README, citing `main.py` [2]). It uses its own marker set and `Setup_IK_shoulder.xml`, but the same scaling setup as the full-body model [2][9].

**Marker sets.** The default input is the 43 LSTM-augmented markers in `LaiUhlrich2022_markers_augmenter.xml`. All of them carry the `_study` suffix, and they include `RHJC_study` and `LHJC_study`. 35 are `fixed=false`, which lets the marker placer move them. The 8 `fixed=true` markers are the lateral and medial elbow and wrist markers [8]. opencap-core also ships keypoint-only setups: `LaiUhlrich2022_markers_mmpose.xml` (Neck, R/LShoulder, R/LHip, midHip, R/LKnee, R/LAnkle, R/LHeel, R/LElbow, R/LWrist, R/LSmallToe), `..._openpose.xml`, `Setup_scaling_LaiUhlrich2022_mmpose.xml` and `Setup_IK_mmpose.xml`. `utilsOpenSim.runScaleTool` picks the marker file from the setup file name [3][9].

**Static window.** `getScaleTimeRange` looks for a 1 s window in the neutral trial in which the markers stay still. It shrinks the window by 0.1 s down to a 0.1 s minimum [3]. Before testing, it subtracts the `midHip` marker as the root, inside a try/except that silently skips the subtraction when `midHip` is missing [3]. The test covers a fixed list of 31 markers: 23 lower-body and trunk markers, including the hip joint centres, plus the 8 arm markers [3]. `main.py` retries the position threshold from 3 mm to 15 mm in 1 mm steps (`thresholdTime = 0.1`, `removeRoot = True`). On failure it raises an error pointing to `https://www.opencap.ai/best-pratices` [2].

**Scaling.** `Setup_scaling_LaiUhlrich2022.xml` uses `scaling_order` "measurements", with 11 measurements over 37 marker pairs: foot, tibia r/l, femur r/l, pelvis XY from ASIS-PSIS pairs, pelvis Z, torso XY, torso Z, humerus and radius. It sets `preserve_mass_distribution = true` and uses the subject's mass and height [4]. The MarkerPlacer is on. Its marker weights are 10 for ASIS, PSIS, HJC, knee, ankle and foot markers, 20 for C7, 5 for shoulders and wrists, and 1 for lateral elbows. It has no medial-elbow tasks [4]. Coordinate tasks with weight 0.1 pull hips, knees and lumbar to 0 and the ankles to 0.0873 rad (5 deg). The two `hip_rotation` tasks have `apply = false` [4]. `Setup_scaling_LaiUhlrich2022_any_pose.xml` is the same file with every `IKCoordinateTask` removed [5]. Unused markers and measurements are pruned at run time [3].

**Sanity check.** After scaling, `utilsOpenSim.py:140-159` reads each body's attached-geometry scale factors. For each axis it takes the maximum minus the minimum across all bodies, and it fails the trial if the largest of these exceeds 1, meaning one segment was scaled more than twice another relative to the generic model. The error text says camera calibration probably went wrong [3]. The check runs across bodies, not within one body.

**IK.** `runIKTool` removes the patella bodies, their coupler constraints and all muscles "to make IK faster" [3]. `Setup_IK.xml` sets accuracy `1e-5`, `constraint_weight` `Inf`, and time range `-Inf Inf` (the whole trial) [6]. Its weights are 60 for calcaneus, 30 for knee, medial knee, ankle, medial ankle, toe and 5th metatarsal, 25 for ASIS, PSIS and HJC, 5 for C7, shoulders, elbows and wrists, and 4 for the thigh and shank clusters. It has no coordinate tasks [6]. With the patellae removed, 33 coordinates remain, none of them locked in the file, so IK solves 33 free DOF per frame [7]. OpenSim's `AssemblySolver` defaults to accuracy `1e-4`, which the setup overrides with `1e-5` [11]. It calls Simbody's `Assembler`, whose source says the Optimizer "will choose LBFGS for unconstrained (or just bounds-constrained) problems, InteriorPoint for constrained problems" [12]. After the constraints are removed, OpenCap's IK is a bound-constrained weighted marker least-squares problem.

**What ScaleTool does to the model** (needed for a faithful re-implementation):
- `CustomJoint::extendScale` scales the joint's `SpatialTransform` by the parent body's scale factors [15].
- `SpatialTransform::scale` touches only the three translation axes. It skips a `LinearFunction` with coefficients (1, 0), because that axis is a DOF. It multiplies every other function by the axis-weighted scale factor `|axis| · s`, wrapping the function in a `MultiplierFunction` or updating an existing one [13]. The knee's `SimmSpline` and `PolynomialFunction` translations are therefore scaled, not re-fitted.
- `Millard2012EquilibriumMuscle::extendPostScale` multiplies `optimal_fiber_length` and `tendon_slack_length` by the ratio of the scaled path length to the pre-scale path length [14].

**Accuracy and latency.** With two cameras and HRNet, kinematics against marker-based mocap processed through the same OpenSim pipeline give 4.5 deg mean absolute error (MAE), range 1.7-10.3 deg, and 12.3 mm pelvis translation MAE, range 5-20.3 mm [1]. The paper reports kinematics and kinetics "computed automatically in two and 35 minutes on a single server" [1]. The 2 minutes covers the whole kinematics stage, so the share taken by IK is unsourced. The 32-thread CPU the paper mentions belongs to the 31-hour batch field study, not to this figure [1].

## 2. What KineticCap does today (path:line refs)

KineticCap has no OpenSim model, no scaling and no IK. The facts below were re-read in code for this file.

- **Joint angles are analytic.** `JointAngleCalculator` computes geometric angles from landmarks. `MotExporter` writes them under OpenSim coordinate names with `inDegrees=yes` (`app/src/main/java/com/kineticcap/mocap/export/MotExporter.kt:9`, `:15`, `:100`). The resulting `.mot` corresponds to no `.osim`, so OpenSim cannot animate a model with it in a meaningful way.
- **Neutral calibration is one global scale.** `GravityAligner.calibrateNeutralPose` (`app/src/main/java/com/kineticcap/mocap/biomechanics/GravityAligner.kt:163`) computes `scaleFactor = (targetHeightM / measuredSpanM).coerceIn(0.55f, 1.85f)` (`:175`). It also sets a floor offset of `0.52 × height` (`:188`) and neutral hip, knee and ankle offsets clamped to -12..12, -10..12 and -12..12 deg (`:189-191`). It is called from `app/src/main/java/com/kineticcap/mocap/ui/MocapViewModel.kt:894`. There is no per-segment scaling. The prior audit found that a second calibration compounds, because the measured span already carries the first scale, so the result is not idempotent.
- **The 43 markers are rule-based.** `OpenCapMarkerAugmenter43.augment` (`app/src/main/java/com/kineticcap/mocap/biomechanics/OpenCapMarkerAugmenter43.kt:20`) clamps mass to 30-180 kg and derives a BMI-based `breadthScale` (`:28-31`). It emits 43 names (`:151-190`). Compared with OpenCap's set, the names have no `_study` suffix (`r.ASIS` rather than `r.ASIS_study`), `RHJC`/`LHJC` are missing, and `V.Sacral` (`:155`) and `Sternum` (`:190`) are extra. No `midHip` marker is emitted. That leaves 41 names in common with OpenCap. The augmenter is called per frame from `TrcExporter.kt:29`, `SessionRepository.kt:489`, `PosePipelineCoordinator.kt:244` and `MultiviewTriangulator.kt:557` (all under `app/src/main/java/com/kineticcap/mocap/`).
- **Synthesised feet.** On the ONNX RTMPose-m path, heel and toe landmarks are synthesised from the ankle (`app/src/main/java/com/kineticcap/mocap/ml/OnnxRtmPoseEngine.kt:705-714`, per 03-kinetics.md and 07-pose-models.md). They must not drive scaling or IK as if measured.
- **Subject parameters.** `CalibrationProfile.subjectHeightCm = 175f` and `subjectMassKg = 72f` (`app/src/main/java/com/kineticcap/mocap/domain/model/PoseModels.kt:148-149`).
- **Backend IK hook.** `try_run_opensim_ik` (`backend/opencap_pipeline.py:378-399`) runs `opensim-cmd` if it is installed. Otherwise it returns `solver: analytical_isb_fallback` with `status: ok`, which is not honest. Per the audit and 15-gcp-compute.md, nothing calls it.
- **Sync.** `FirebaseSyncGateway.push` maps outbox kinds to `sessions`, `labProjects` and `labRuns` (`app/src/main/java/com/kineticcap/mocap/data/sync/FirebaseSyncGateway.kt:140-143`). It writes `payload` plus `updatedAtEpochMs` (`:151`) and, for sessions, the typed `qcStatus`/`qcReasons` extras (`:154`) with a blind `doc.set(fields)` (`:156`). There is no rev guard. Firestore rules give the owner read and write on everything under `users/{uid}` (`firebase/firestore.rules:4-5`), so a client could forge server-owned job state (13-firebase-audit.md).

## 3. Options compared

| Option | Runs where | Code license | Weights license | Play Store usable | Accuracy | Latency | Maturity |
|---|---|---|---|---|---|---|---|
| A. Own OpenSim-compatible scale + IK: Kotlin `.osim` parser, kinematic tree and forward kinematics (FK) with analytic Jacobians, bounded Levenberg-Marquardt (LM). Reads opencap-core's model and setup XMLs at run time | On-device | Own code. Bundled model and setup XMLs Apache-2.0 via opencap-core [10] | None (no learned weights) | Yes, with Apache-2.0 text and attribution | Solves the same problem as OpenSim with the same weights and bounds. Equivalence must be measured against opensim 4.6 (gate in §6). End-to-end accuracy is bounded by marker quality | Unmeasured. Per frame: 129 residuals (43 × 3) × 33 DOF | New code |
| B. Same as A, with the solver on Ceres + Eigen in the NDK, sharing the core with KC-Refine (05-monocular-3d.md) | On-device | Ceres BSD [33] (05), Eigen MPL2 (unsourced here) | None | Yes | As A | Unmeasured; adds JNI and NDK build cost | Ceres has official Android build docs (05) |
| C. opensim-core 4.6 + Simbody cross-compiled with the NDK (JNI) | On-device | opensim-core and Simbody Apache-2.0 [16][18]. Simbody's vendored IPOPT is under the Common Public License (CPL) [19]. BLAS/LAPACK is vendored only on Windows; on UNIX it uses `find_package`, so Android needs OpenBLAS or reference LAPACK [18] (licence entry not checked) | None | Yes on licence, provided modifications to the CPL-covered source are offered | Reference: the same code OpenCap runs | Phone: unsourced. Size: the Linux Python wheel is 59.8 MB and the C++ zips are 126.8-176.1 MB [17] | No Android or WASM build found. conda-forge has Simbody 3.8 for `linux-aarch64` [20]. OpenSim Creator (Apache-2.0) [21] has multi-toolchain build scripts as prior art |
| D. Cloud OpenSim 4.6 (Python wheel) running opencap-core's own code on GCP Cloud Run jobs (`kc-biomech-cpu`, 15-gcp-compute.md option A) | Cloud | Apache-2.0 [16][10]. Libraries bundled in the wheel not audited | None | Yes, server-side | Identical to OpenCap's kinematics stage for identical markers | OpenCap: about 2 min for the kinematics stage on a server [1]. README hypothesis p50 ≤ 60 s, p95 ≤ 180 s (15) | Production-proven (OpenCap runs it) |
| E. Pose2Sim `kinematics()` | Cloud | BSD-3-Clause [24] | None | Yes, server-side | Same OpenSim solver on its own model (Beaucage-Gauvreau-based) and marker names [22]. Accuracy versus mocap not found | README "Too slow for you?": the whole `kinematics()` stage (scaling + IK) on its Demo trial goes from 9 s to 0.7 s with `use_simple_model` (stiff spine, ball-joint shoulders, no muscles) [22]. Not comparable to LaiUhlrich2022 | Mature research tool |
| F. AddBiomechanics engine / Nimble `MarkerFitter` | Cloud | AddBiomechanics: GPL-3.0 plus a Data-Sharing Agreement requiring that "any data generated or processed using the software must be publicly shared" [25]. Nimble: BSD-style (DART-derived) [27] | None | AddBiomechanics: no, for a private-by-default app. Nimble: licence yes, but no Android build | Joint scaling, marker registration and IK. Running: 1.5 cm marker RMSE versus 4.3 cm for expert processing. Multi-activity: 1.6 cm, similar to expert. Synthetic walking: 1.6 deg RMSE [26] | 3-5 min for scaling + IK per subject on a desktop [26] | Production research service |
| G. MuJoCo / MyoConverter (+ mink IK) | Either | Apache-2.0 [28][29][30] | None | Yes | No marker-IK-versus-OpenSim result found | Unsourced | Physics engine mature; output is MJCF, not a scaled `.osim` |
| H. Pinocchio (BSD-2-Clause [31]) or RBDL (zlib [32]) as the FK/Jacobian core under A or B | On-device | BSD-2 / zlib | None | Yes | Exact rigid-body FK; `CustomJoint` spline couplings need custom joint models (not evaluated) | Unmeasured | Mature; Android cross-compile not checked |
| I. Keypoint-only marker input: opencap-core's mmpose marker set and setups, fed with KineticCap's triangulated keypoints | Input option for A-D | Apache-2.0 [9] | None | Yes | Fewer markers, so expected to be worse than the augmenter set. Unmeasured for KineticCap | No extra cost | Shipped by opencap-core [9] |

Notes:

- **A versus B (one core, not two).** 05-monocular-3d.md plans KC-Refine, a C++17 NDK module (Ceres + Eigen) on a scaled LaiUhlrich2022-topology skeleton that emits a `.mot` and the 43 markers by FK, with "a Kotlin reference implementation of each cost for unit tests". That Kotlin reference already needs an `.osim` parser and FK. The model layer (parser, kinematic tree, FK, Jacobians, ScaleTool) should therefore be one Kotlin module that both topics use. KC-Refine's C++ solver should take a compiled tree exported from it rather than parse `.osim` a second time. Per-frame marker IK (33 DOF, 129 residuals) is a small dense problem. Kotlin is enough for it, so scale + IK does not wait on KC-Refine's prototype gate (README W1.5). If the 5 ms per frame target in §5.7 fails on a mid-range phone, the IK backend moves to B with no change to the model layer.
- **C** gives bit-level fidelity. It has no prior art on Android, has an unknown size (likely tens of MB, unsourced), and would need 16 KB page alignment [36], a cross-compiled LAPACK, and a source offer for the CPL-covered IPOPT. Moco/CasADi is controlled by `OPENSIM_WITH_CASADI`, which defaults to ON in opensim-core's main `CMakeLists.txt` (lines 205-206) and OFF in `dependencies/CMakeLists.txt` (lines 207-208) [16]. A port must set it OFF in both. `ezc3d` is optional: `OPENSIM_C3D_PARSER` defaults to None [16]. C stays a fallback spike only (§8).
- **D** is the reference. It is the golden oracle for A and an optional per-trial "OpenSim 4.6 (cloud)" version. It is not the primary path, because OpenCap's 2-minute server stage plus upload is what this design beats.
- **E** contributes ideas: scaling from a dynamic trial without a static trial, dropping frames with hip or knee flexion above 90 deg, a 50% trimmed mean (`trimmed_extrema_percent = 50`, although an in-code comment says 20%), and right/left symmetry [23]. It is not the engine, because its model and marker names differ from OpenCap's.
- **F**: AddBiomechanics' data-sharing clause rules it out for user data. Nimble alone would add a second physics stack for little gain over D.
- **I** removes the hard dependency on the trained augmenter for a v1. KineticCap can map its triangulated keypoints to the mmpose names today. `midHip` and `Neck` are not MediaPipe landmarks. opencap-core builds them for its mmpose path as the midpoints of the 2D hip and shoulder keypoints, with the lower confidence (`utilsDetector.py:389-408`) [37]; KineticCap takes the same midpoints in 3D (01-marker-augmenter.md §4 item 4). MediaPipe has `foot_index` (big toe), not a small toe, so the toe marker is approximate. Synthesised landmarks (RTMPose path) get weight 0.
- **H** is the alternative to hand-written FK in A. RBDL and Pinocchio have no ready-made OpenSim `CustomJoint` with spline-coupled translations, so the knee would still be custom code. A keeps the model in plain Kotlin, with no NDK.

## 4. Recommendation

**Hybrid, on-device first. A for compute, D for verification and as an optional version, I as the v1 input, the trained augmenter as v2 input.**

1. **On-device `osim` module (option A).** It bundles opencap-core's model, marker and setup XMLs, pinned to a commit, and reads all weights, measurements, coordinate tasks and bounds from them at run time. It ports `getScaleTimeRange`, ScaleTool (measurements, `preserve_mass_distribution`, `SpatialTransform` scaling, muscle post-scale, marker placer), OpenCap's cross-body sanity check, and per-frame IK. It produces `<name>_scaled.osim`, `<name>.mot`, a marker error `.sto` and the setup XMLs within seconds of the markers being ready, offline. The same module is the model layer under KC-Refine (05).
2. **Marker input, two versions.** v1 uses the keypoint-only mmpose set (option I), labelled "Markers: video keypoints". v2 uses the 43 augmenter markers once 01-marker-augmenter.md delivers OpenCap names. KineticCap's 43 must become OpenCap's 43: add `_study` suffixes, add `RHJC_study`/`LHJC_study` within the 43, keep `V.Sacral` and `Sternum` only as unweighted extras, and add `midHip` to the TRC for the static-window root.
3. **Cloud (option D) on the shared backbone.** Job type `osim-scale-ik` in the `kc-biomech-cpu` image. It runs opencap-core's `utilsOpenSim` code paths on the same TRCs and produces a version labelled "OpenSim 4.6 (cloud)". The user can "Make current" it (README W4.2 and B30). The same image generates the golden files that CI checks the Kotlin solver against.
4. **Not now:** NDK opensim-core (C), Pose2Sim (E), AddBiomechanics (F), MuJoCo (G).

Why:

- The OpenSim stage OpenCap runs is fully specified by four XML files and about 200 lines of `utilsOpenSim.py` [3][4][6]. After `runIKTool` drops the constraints, IK is bound-constrained weighted least squares [3][12]. That size of problem can be re-implemented and tested against the reference file by file.
- The re-implementation adds no native payload and has no licence entanglement beyond Apache-2.0 attribution. It works offline, which matters because kinetics Tier 1 needs scaled-model IK on the phone (03-kinetics.md §4 "Hard prerequisite").
- Real OpenSim stays the arbiter. Every solver change is checked against opensim 4.6 output on a golden set, and a user can get a real-OpenSim result per trial.

**Disagreement with README, stated.** The README's earlier sections 2-5, W4.2 and B30 made cloud OpenSim the producer of the scaled `.osim` and `.mot` ("Cloud v1"). This file makes the device the producer and the cloud a verifier and optional version. README open question 11 is answered "on the phone, from this module". Monocular trials keep KC-Refine's joint coordinates (05), computed on this module's model layer. README §2.3 records this as D20; its rows, W-plan (W1.7 device scale + IK before W4.3; W4.2 is now the verifier) and latency table (device row) match. The cloud job design is unchanged from README D6-D10.

## 5. End-to-end design (incl. idempotence and latency budget)

### 5.1 Capture

- Neutral trial as in OpenCap: stand still, upright by default. A "Scaling pose: upright / any pose (beta)" setting maps to the two setup XMLs [4][5]. Live QC (17-capture-qc.md) warns when the subject moves during the neutral trial.
- Subject mass and height are required before scaling. The scaling result records the values it used.
- Model choice in Advanced settings: full body (v1) or shoulder. Shoulder is offered only after the parser audit in §8 passes on `LaiUhlrich2022_shoulder.osim`.

### 5.2 On-device modules (`biomechanics/osim/`)

1. `OsimModelParser`: bodies (mass, COM, inertia), `CustomJoint` `SpatialTransform` with `Constant`/`LinearFunction`/`PolynomialFunction`/`SimmSpline`/`MultiplierFunction`, `PinJoint`, `WeldJoint`, coordinate ranges and `clamped`/`locked` flags, `MarkerSet`, muscles' path points and wrap objects (kept for scaling and export, not used in IK). Anything else fails loudly.
2. `KinematicTree`: FK and analytic Jacobians in double precision, using `StrictMath` so that results are reproducible on one device and code version. It exports a compact tree for KC-Refine's C++ side (05).
3. `StaticWindowDetector`: port of `getScaleTimeRange`. It uses the fixed 31-marker list and `midHip` root subtraction, with windows from 1 s down to 0.1 s and thresholds from 3 to 15 mm [2][3]. Unlike OpenCap, a missing `midHip` is an error, not a silent skip.
4. `OsimScaler`: measurement-based scale factors from the static window's mean marker positions. It scales body frames, joint offsets, markers, path points and wrap objects; applies the `SpatialTransform` translation rule [13]; redistributes mass with `preserve_mass_distribution`; and runs the muscle post-scale [14]. Then the marker placer: a one-frame IK with the scaling weights and coordinate tasks (none for any pose) [4][5], which moves the 35 non-fixed markers [8]. Then OpenCap's cross-body per-axis sanity check (fail if > 1) [3]. **The input is always the generic model**, never a previously scaled one.
5. `OsimIkSolver`: removes the patellae, couplers and muscles as `runIKTool` does [3]. Per frame it runs bounded LM over 33 coordinates with the `Setup_IK` weights [6] and stops at a convergence threshold matched to OpenSim's `1e-5` accuracy setting. The first frame starts from the scaled default pose; later frames start from the previous solution. Outputs are the `.mot` in model coordinate order (degrees, `pelvis_t*` in m) and per-frame marker RMSE and max error.
6. `OsimXmlWriter`: stream-edits the generic `.osim` XML, replacing only the values that scaling changes and keeping element order and number formatting fixed. The scaled file therefore loads in OpenSim and diffs cleanly against an OpenSim-scaled model. It also writes `Setup_scaling.xml` (with the static TRC and time range, so the OpenSim GUI can re-run the full ScaleTool including the marker placer) and `Setup_IK.xml`.
7. Exports: `MotExporter`'s analytic path stays for live angles only. OpenSim exports use the module's `.mot`. The Blender add-on's marker-name contract gets the `_study` names.

### 5.3 Cloud (`osim-scale-ik` job type)

Everything follows README §4.3 and 15-gcp-compute.md §5:

- **Inputs.** Canonical static TRC, dynamic TRC(s) and `subject.json` (mass, height, model variant, scaling setup, marker set), uploaded to `users/{uid}/blobs/sha256/{hex}` (README D4, 14-firebase-target.md).
- **Request.** `users/{uid}/jobRequests/{jobId}` with `type: 'osim-scale-ik'`, sorted input hashes, `pipelineVersion` and params. `jobId = sha256(uid | 'osim-scale-ik' | sorted input sha256s | pipelineVersion | canonical params)` (README D9). `pipelineVersion` names the image digest and the opencap-core commit. **The device solver version is not part of it**, so a phone update never re-runs an unchanged OpenSim job. The request is sent through the outbox with a plain `set()`. A replayed `set()` on an existing doc is evaluated as an update [35], which D6 denies, so `PERMISSION_DENIED` means "already submitted" (README D10).
- **Dispatch.** Eventarc -> Workflows -> Cloud Run jobs connector, `maxRetries = 0`, with the sweeper as the only retry path (README D7, D8; 15 option K). Cloud Run's default of 3 task retries would otherwise compound with the sweeper [34].
- **Worker** in `kc-biomech-cpu`: lease claim, then input hash check, then opencap-core's `getScaleTimeRange` -> `runScaleTool` -> `runIKTool` at the pinned commit [2][3]. Outputs `<name>_scaled.osim`, `<name>.mot` and the OpenSim marker error file go to `users/{uid}/jobs/{jobId}/out/{attempt}/` with `ifGenerationMatch=0`. A fenced transaction then sets `done` with the manifest, `imageDigest` and `pipelineVersion` (15 §5 step 6). Server state lives only in `jobs/{jobId}`.
- **Diff.** The phone, not the worker, compares the cloud `.mot` with its own result. The worker therefore needs no device version as input. The phone stores the diff as an immutable record (§5.4).
- **CI oracle.** The same image regenerates golden outputs (OpenCap sample data plus KineticCap recordings) whenever the opencap-core commit or the image changes. JVM unit tests run the Kotlin module against those files on every build. CI never calls Cloud Run.

### 5.4 Storage in Firebase and on the phone

Phone: `sessions/<id>/kinematics/<kinKey>/{scaled.osim, ik.mot, ik_errors.sto, scale_report.json, Setup_scaling.xml, Setup_IK.xml}`. Cloud versions are downloaded to `sessions/<id>/results/<jobId>/` (15 §5 step 9). Room gets a `kinematics` table: `kinKey` primary key, `scaleKey`, `trialId`, source `device|cloud`, `jobId?`, output sha256s, RMSE, status.

Firestore (metadata only, never frames or files):

- `users/{uid}/sessions/{sid}/kinematics/{kinKey}`: an **immutable record** (README §4.2 rule 11; create-only, identical replay allowed). Fields: `trialId`, `scaleKey`, `source`, `solver {id, version}`, `model {id: 'LaiUhlrich2022@opencap-core:<commit>', sha256}`, `setupShas`, `markerSet`, `staticWindow [t0, t1]`, `scaleFactors`, `sanityMaxAxisSpread`, `markerRmseMm`, `markerMaxMm`, `outputs [{name, sha256, bytes}]`, `blobShas` (for the D5 purge scan), `computedAtMs`, `schemaVersion`. The timestamp is a data field from the device, not a server timestamp, so an identical replay stays identical.
- `.../kinematics/{kinKey}/checks/{jobId}`: immutable `{maxDiffDeg, rmsDiffDegByCoord, maxDiffMmPelvis}`, computed on the phone.
- The trial doc (`.../trials/{tid}`, rev-guarded with `rev == resource.rev + 1` or an exact `editId` replay, plain `set()`, README D2) gains only the client's choice: `kinematicsCurrent {source, key}`. "Make current" is an ordinary rev+1 edit. No server state goes on the trial doc (14-firebase-target.md).
- Outbox rows: `UNIQUE(kind, entityId)` with kinds `KINEMATICS_RECORD` (entityId = `kinKey`), `JOB_REQUEST` (entityId = `jobId`) and the existing `TRIAL` (14-firebase-target.md §5).
- Output blobs (`.osim`, `.mot`) are uploaded to `blobs/sha256/` only when cloud backup or sharing is on, under the same rules as other blobs.

Rules: replace the owner-wildcard rule (`firebase/firestore.rules:4-5`) with 14's per-collection rules. `kinematics` and `checks` are create-only with identical replay. `jobs` is server-only. `jobRequests` follows D6.

Licences screen: the Apache-2.0 text and an attribution for opencap-core's model and setup files. Bundled modified files, including the generated scaled `.osim`, carry a "modified by KineticCap" note per Apache-2.0 §4(b). opencap-core has no NOTICE file, so §4(d) adds nothing [10].

### 5.5 Idempotence

- **Keys.** `scaleKey = sha256(staticTrcSha | massKg (0.1) | heightCm (0.1) | modelSha | scalingSetupSha | markerSetId | solverId@version)`. `kinKey = sha256(scaleKey | dynamicTrcSha | ikSetupSha | solverId@version)`. The TRCs are canonical bytes: fixed column order, fixed `%.6f`, LF line endings.
- **No compounding.** Scaling is a pure function of the generic model, the static TRC, mass and height. It never reads a previously scaled model, which fixes the `calibrateNeutralPose` compounding bug.
- **Cache hit before work.** Reopening, re-saving or re-exporting an unchanged trial looks up `kinKey` in Room and does nothing. Idempotence comes from the cache hit, not from bit-identical floating point across devices (the same position as 03-kinetics.md §5.5). Within one device and version, recompute is expected to be byte-identical (`StrictMath`, fixed iteration order, fixed formatting). That is tested, not assumed (§6 item 3).
- **New inputs give a new key.** A mass change, a new static trial or a solver upgrade produces new keys and new records. Old records are kept, and the trial shows "out of date" until recomputed.
- **Firestore.** Immutable records replay safely (rule 11). Trial edits use D2. Job requests use D9 and D10. The quota is charged once per `jobId` (README §4.3 rule 3).
- **Cloud outputs** are attempt-scoped (README D4), so a crashed attempt's partial objects never block or corrupt a retry. The phone verifies each sha256 before replacing local files and keys the downloaded version by `(jobId, manifest sha256)` (15 §5 step 9).
- **Delete.** The server purge (README D5, D18) removes `kinematics`, `checks` and the trial's job docs. It deletes blobs and job outputs only after the reference scan finds no other live doc.

### 5.6 UI

Sessions, per trial:

- A "Kinematics" card with the source badge (device / OpenSim 4.6 (cloud)), the marker set badge, marker RMSE and max error, a per-segment scale-factor table, and a neutral-pose image rendered from the scaled skeleton. We draw our own capsules, not OpenSim meshes, which we do not ship.
- A "Verify with OpenSim" action with a status chip, and "Make current" on any version.
- Exports: `_scaled.osim`, `.mot`, `.trc`, and the setup XMLs.
- Failure messages mirror OpenCap's: "Could not find 0.1 s of standing still" with a link to the recording tips, and "Scaling looks wrong: check camera calibration" for the sanity check.

### 5.7 Latency budget

Everything here is a target. Nothing is measured on a phone, and no phone benchmark of OpenSim-equivalent IK was found. Clock: from "markers ready" (TRC written) to "Kinematics ready". The steps before it are owned elsewhere and must be added once measured: guest-phone data transfer and triangulation (09-multi-camera.md), and trained augmentation (01-marker-augmenter.md §5.8).

| Step | Target (mid-range 2022+ arm64) |
|---|---|
| Static-window detection | ≤ 50 ms |
| Scaling incl. marker placer and sanity check | ≤ 1.5 s |
| IK, 10 s trial at 60 fps (600 frames) | ≤ 5 ms per frame, ≤ 3 s |
| `.osim`, `.mot`, `.sto` and setup writes | ≤ 0.5 s |
| **Kinematics ready after markers ready** | **≤ 5 s** (≤ 10 s low-end) |

The cloud path is off the critical path. README hypothesis: p50 ≤ 60 s, p95 ≤ 180 s from request (15). For comparison, OpenCap's kinematics stage takes about 2 min on a server [1]. The README latency table should gain a device row with the targets above.

## 6. Acceptance behaviors

1. After a neutral trial in which the subject stands still, the trial shows "Model scaled" with a per-segment scale table and a neutral skeleton image. Trial details show the time from "markers ready" to "scaled" as at most 3 s on a mid-range phone.
2. If the subject keeps moving through the neutral trial, the app shows "Could not find 0.1 s of standing still" with a link to the recording tips, and no scaled model or `kinematics` record is created.
3. Tapping "Recompute" twice on the same neutral trial gives the same scale factors to 3 decimals and the same `.osim` sha256 in trial details. Without "Recompute", reopening the session shows no spinner and the same "computed at" time.
4. With the router's internet uplink disconnected (the local two-phone link still up), a 10 s two-phone squat trial shows "Kinematics ready" with a marker RMSE value within 5 s of "markers ready".
5. Exported `<name>_scaled.osim` and `<name>.mot` load without errors in OpenSim 4.5 and 4.6 (File > Open Model, File > Load Motion). A scripted check with the opensim 4.6 Python API runs the exported `Setup_IK.xml` on the exported TRC. Each rotational coordinate is within 1 deg RMS of the app's `.mot` and each pelvis translation within 2 mm. The heel markers' lowest height during the static window is within 10 mm of the floor. All three tolerances are design gates to be confirmed in the W-plan spike, not sourced figures.
6. Running the same check on the exported `Setup_scaling.xml` in the OpenSim GUI reproduces the app's scale factors within 1%.
7. Tapping "Verify with OpenSim" twice quickly leaves one `jobRequests` doc and one `jobs` doc for that trial in the Firebase console, and one Storage object per input hash. The trial then shows an "OpenSim 4.6 (cloud)" version and a check line "max diff X deg".
8. Killing the app during verification and reopening it shows the same job finishing. No second input upload appears in Storage, and the `jobs` doc's `attempt` stays at 1 unless the worker itself died.
9. "Make current" on the cloud version switches what Export produces. The device version is still listed and can be made current again.
10. With "any pose" selected, a neutral trial taken sitting still produces a scaled model labelled "any pose (beta)".
11. Without trained augmenter markers, the trial is labelled "Markers: video keypoints". Its `.mot` still loads in OpenSim with the same model.
12. A neutral trial with a deliberately corrupted calibration (one camera's extrinsics perturbed in a test fixture) fails with "Scaling looks wrong: check camera calibration", and no scaled model is saved.
13. Changing body mass shows "Kinematics out of date" on that session's trials. After "Recompute", a new `kinematics` record exists and the old one is kept.
14. A session captured on the RTMPose path (synthesised feet) produces kinematics in which heel and toe markers have weight 0. The card says "Foot markers not measured".

## 7. How this beats OpenCap

- **Seconds on the phone, offline.** OpenCap needs its server for any kinematics, at about 2 min per trial for the stage [1]. KineticCap would produce a scaled `.osim` and `.mot` locally from the same model and setup files.
- **Reproducible and versioned.** Content keys make recalibration and re-export repeatable, with the sha256 visible. Reprocessing adds a version instead of overwriting; OpenCap reprocesses with `deleteOldMedia=True` (15-gcp-compute.md §1).
- **Errors caught at capture.** Marker RMSE, the scale table and OpenCap's own static-window and sanity checks run before the subject leaves.
- **Measured equivalence.** An optional real-OpenSim run records a per-trial device-versus-OpenSim diff. OpenCap has one path and nothing to compare against.
- **Same files.** The same model, marker names and weights mean outputs open in OpenSim and compare directly with OpenCap's.

Caveat: accuracy is bounded by the markers. OpenCap's 4.5 deg MAE uses trained augmenter markers from HRNet keypoints [1]. KineticCap's v1 keypoint markers and its rule-based 43 are untested. No accuracy claim is made until 04-validation-benchmark.md measures it.

## 8. Risks and open questions

Risks:

- **ScaleTool fidelity.** The behaviours listed in §1 [13][14][15] are the ones found. Others (wrap-object scaling, marker-placer details, mass redistribution with `preserve_mass_distribution`) must be matched by golden diffs. An `.osim` that loads but differs from OpenSim's would be silent. Mitigation: diff every scaled property against opensim 4.6 output.
- **Local minima.** Shoulder and hip rotation can converge differently from Simbody's LBFGS. Mitigation: the same bounds, a warm start, and multi-start on the first frame.
- **Phone latency** is unmeasured. Thermal throttling right after a two-phone capture may push the budget past its targets.
- **Keypoint-only v1 accuracy** is unknown. With no HJC, ASIS or PSIS markers, pelvis and hip DOFs are weakly observed.
- **Licence provenance.** opencap-core is Apache-2.0 [10], but the model credits Rajagopal 2016 and Lai 2017 [7]. Their original SimTK distribution terms were not checked, so it is unsourced whether Apache-2.0 covers the whole lineage. Check before release. OpenSim Geometry meshes are not shipped, and their licence is unchecked.
- **Cloud image audit.** The opensim 4.6 wheel's bundled BLAS/LAPACK, and whether it includes CasADi/IPOPT (the main CMake default is ON [16]), were not audited. 15-gcp-compute.md flags the same gap.
- **Two sources of truth.** Device and cloud versions can confuse users unless "current" is always shown on the card and in exports.
- **Concurrent edits.** Renaming markers touches the exporters, the Blender add-on and files another session is editing.

Open questions:

1. Does the shoulder model use joint or function types beyond the four in the full-body model? Run the parser audit before offering it.
2. Should the exported `.osim` keep all 80 muscles (scaled, so users can run Static Optimization or Moco) or ship muscle-free? The default proposed here is to keep them, because OpenCap's download does.
3. Is 1 deg RMS / 2 mm the right equivalence tolerance, given OpenSim's own `1e-5` accuracy?
4. Does any-pose scaling hold up with keypoint-only markers, or should Pose2Sim-style dynamic-trial scaling [23] be the fallback?
5. Answered in the README integration pass: opencap-core derives `Neck` and `midHip` for mmpose as 2D midpoints [37]. Open part: whether the 3D midpoint KineticCap uses changes IK results measurably (04 harness).
6. If the Kotlin IK misses the latency target, is it better to move the solver to Ceres (B) or to reduce work (fewer IK frames, then interpolate)?
7. The `jobs` region and whether TRC uploads need EU residency (shared with 15).

## 9. Verification notes

Refuted or corrected from the research pass:

- **Scale sanity check.** It is the across-body, per-axis max minus min of geometry scale factors, failing above 1 [3]. It is not a within-body spread.
- **"About 31 free DOF."** There are 33 after the patellae are removed; no coordinate is locked [7].
- **Static window "every marker".** It uses a fixed list of 31 markers, and `midHip` is removed only when present [3].
- **Pose2Sim "IK 9 s to 0.7 s".** That figure covers the whole `kinematics()` stage (scaling + IK) on Pose2Sim's own model and Demo data [22]. It is not IK alone and not comparable to LaiUhlrich2022.
- **"Apache NOTICE required."** opencap-core has no NOTICE file. The licence text and attribution are required, plus a modification note [10].
- **"Simbody vendors BLAS/LAPACK."** Only on Windows [18]. **"ezc3d is a dependency."** It is optional [16]. **"`OPENSIM_WITH_CASADI` off by default."** The two CMake files disagree [16].
- **"43 + 2 `_study` markers."** OpenCap's 43 already include the HJCs [8].
- **PLOS 2-minute figure.** It is the kinematics stage per trial in general, not specifically per squat trial. The 32-thread CPU belongs to the batch study [1].
- **Shoulder model scaling.** There is no separate scaling XML; only the IK setup changes [2].
- **"Firestore sync is a full overwrite of `{payload, updatedAtEpochMs}`."** It now also writes `qcStatus`/`qcReasons` and handles lab kinds, still as a blind `set()` (`FirebaseSyncGateway.kt:140-156`).

Design problems fixed from the research pass:

- A separate `osimJobs/{inputHash}` collection with `create()`. Replaced with the shared `jobRequests`/`jobs` backbone, because the Android SDK has no create-only write outside transactions and transactions fail offline (14-firebase-target.md, README D10).
- A `jobId` without uid and type and with the device solver version. Replaced with README D9.
- Outputs written next to inputs. Replaced with attempt-scoped outputs (README D4).
- Direct Eventarc-to-job dispatch. Replaced with Eventarc -> Workflows -> connector, plus `maxRetries = 0` (README D7, D8).
- "Verified" on the client-revisioned trial doc. Moved to immutable `checks` records, with server state only in `jobs`.
- `set(merge)` with a monotonic rev. Replaced with D2's exact rev+1.
- An outbox keyed by `inputHash`. Replaced with `UNIQUE(kind, entityId)`.
- An incomplete latency budget. It now starts at "markers ready" and names the upstream steps it excludes.
- "Airplane mode", which breaks the two-phone link. Replaced with "router uplink disconnected".
- Missing `midHip`. Added.
- Unobservable "feet on the floor". Given a metric.
- The "manual scale factors" fallback. Replaced by exporting `Setup_scaling.xml` with the static TRC and time range.
- A separate Kotlin solver that would duplicate KC-Refine. Now one model layer shared with 05.

Settled by extra lookups: AddBiomechanics' GPL-3.0 plus data-sharing clause [25], its accuracy and timing figures [26], and Nimble's BSD-style licence [27]. Also: opencap-core's mmpose and openpose setups and marker sets exist [9]; OpenSim's `SpatialTransform` and muscle post-scale behaviour [13][14]; Pinocchio is BSD-2-Clause [31], RBDL is zlib [32] and OpenSim Creator is Apache-2.0 [21]; conda-forge Simbody 3.8 has a `linux-aarch64` build [20].

Not checked: the Rajagopal 2016 and Lai 2017 SimTK terms; the OpenSim Geometry mesh licence; the libraries bundled in the opensim 4.6 wheel; Eigen's licence (taken from 05); Pinocchio and RBDL Android builds; any phone latency figure.

## Sources

1. Uhlrich et al., "OpenCap: Human movement dynamics from smartphone videos", PLOS Comput Biol 2023. https://journals.plos.org/ploscompbiol/article?id=10.1371/journal.pcbi.1011462
2. opencap-core, `main.py`. https://github.com/opencap-org/opencap-core/blob/main/main.py
3. opencap-core, `utilsOpenSim.py` (`getScaleTimeRange`, `runScaleTool`, sanity check at lines 140-159, `runIKTool` at lines 181-212). https://github.com/opencap-org/opencap-core/blob/main/utilsOpenSim.py
4. opencap-core, `Setup_scaling_LaiUhlrich2022.xml`. https://github.com/opencap-org/opencap-core/blob/main/opensimPipeline/Scaling/Setup_scaling_LaiUhlrich2022.xml
5. opencap-core, `Setup_scaling_LaiUhlrich2022_any_pose.xml`. https://github.com/opencap-org/opencap-core/blob/main/opensimPipeline/Scaling/Setup_scaling_LaiUhlrich2022_any_pose.xml
6. opencap-core, `Setup_IK.xml`. https://github.com/opencap-org/opencap-core/blob/main/opensimPipeline/IK/Setup_IK.xml
7. opencap-core, `LaiUhlrich2022.osim`. https://github.com/opencap-org/opencap-core/blob/main/opensimPipeline/Models/LaiUhlrich2022.osim
8. opencap-core, `LaiUhlrich2022_markers_augmenter.xml`. https://github.com/opencap-org/opencap-core/blob/main/opensimPipeline/Models/LaiUhlrich2022_markers_augmenter.xml
9. opencap-core, `opensimPipeline` Models, Scaling and IK folders (shoulder model, mmpose and openpose marker sets and setups). https://github.com/opencap-org/opencap-core/tree/main/opensimPipeline
10. opencap-core, LICENSE (Apache-2.0; no NOTICE file at the repo root). https://github.com/opencap-org/opencap-core/blob/main/LICENSE
11. opensim-core, `AssemblySolver.cpp`. https://github.com/opensim-org/opensim-core/blob/main/OpenSim/Simulation/AssemblySolver.cpp
12. Simbody, `Assembler.cpp` (Optimizer choice, lines 754-755). https://github.com/simbody/simbody/blob/master/Simbody/src/Assembler.cpp
13. opensim-core, `SpatialTransform.cpp` (`scale`, lines 166-194). https://github.com/opensim-org/opensim-core/blob/main/OpenSim/Simulation/SimbodyEngine/SpatialTransform.cpp
14. opensim-core, `Millard2012EquilibriumMuscle.cpp` (`extendPostScale`, lines 811-825). https://github.com/opensim-org/opensim-core/blob/main/OpenSim/Actuators/Millard2012EquilibriumMuscle.cpp
15. opensim-core, `CustomJoint.cpp` (`extendScale`, lines 104-114). https://github.com/opensim-org/opensim-core/blob/main/OpenSim/Simulation/SimbodyEngine/CustomJoint.cpp
16. opensim-core, LICENSE.txt and `CMakeLists.txt` (`OPENSIM_WITH_CASADI` lines 205-206, `OPENSIM_C3D_PARSER` line 550) and `dependencies/CMakeLists.txt` (lines 207-208). https://github.com/opensim-org/opensim-core/blob/main/CMakeLists.txt ; https://github.com/opensim-org/opensim-core/blob/main/dependencies/CMakeLists.txt
17. opensim-core release 4.6 (asset sizes). https://github.com/opensim-org/opensim-core/releases/tag/4.6
18. Simbody, `CMakeLists.txt` (BLAS/LAPACK lines 87-91, 462-467) and LICENSE. https://github.com/simbody/simbody/blob/master/CMakeLists.txt
19. Simbody, vendored IPOPT (`SimTKmath/Optimizers/src/IpOpt`, Common Public License). https://github.com/simbody/simbody/tree/master/SimTKmath/Optimizers/src/IpOpt
20. conda-forge `simbody` package (3.8, `linux-aarch64`). https://anaconda.org/conda-forge/simbody
21. OpenSim Creator (Apache-2.0). https://github.com/ComputationalBiomechanicsLab/opensim-creator
22. Pose2Sim README ("Too slow for you?"). https://github.com/perfanalytics/pose2sim/blob/main/README.md
23. Pose2Sim, `kinematics.py`. https://github.com/perfanalytics/pose2sim/blob/main/Pose2Sim/kinematics.py
24. Pose2Sim LICENSE (BSD-3-Clause). https://github.com/perfanalytics/pose2sim/blob/main/LICENSE
25. AddBiomechanics LICENSE.txt (GPL-3.0 with Data-Sharing Agreement). https://github.com/keenon/AddBiomechanics/blob/main/LICENSE.txt
26. Werling et al., "AddBiomechanics", PLOS ONE 2023. https://journals.plos.org/plosone/article?id=10.1371/journal.pone.0295152
27. nimblephysics LICENSE. https://github.com/keenon/nimblephysics/blob/master/LICENSE
28. MuJoCo LICENSE (Apache-2.0). https://github.com/google-deepmind/mujoco/blob/main/LICENSE
29. MyoConverter README. https://github.com/MyoHub/myoconverter/blob/main/README.md
30. mink. https://github.com/kevinzakka/mink
31. Pinocchio (BSD-2-Clause). https://github.com/stack-of-tasks/pinocchio
32. RBDL LICENSE (zlib). https://github.com/rbdl/rbdl/blob/master/LICENSE
33. Ceres Solver installation docs (Android). https://raw.githubusercontent.com/ceres-solver/ceres-solver/master/docs/source/installation.rst
34. Cloud Run, create jobs (task retries). https://cloud.google.com/run/docs/create-jobs
35. Firestore security rules structure (create versus update). https://firebase.google.com/docs/firestore/security/rules-structure
36. Android, support 16 KB page sizes. https://developer.android.com/guide/practices/page-sizes
37. opencap-core, `utilsDetector.py` (mmpose-to-OpenPose conversion, lines 389-408). https://github.com/opencap-org/opencap-core/blob/main/utilsDetector.py
