# Camera calibration

Status: research, not built. Date: 2026-12-03. Part of the OpenCap parity research (see README.md in this folder).

Scope: lens intrinsics, two-phone extrinsics, the world frame (origin, floor, axes, metric scale) and a calibration quality gate, for the two-phone KineticCap rig compared with two-camera OpenCap.

## 1. What OpenCap does

OpenCap takes lens intrinsics from a database it computed in advance for each device model. It gets extrinsics from one frame of a printed checkerboard that every camera sees, and the board also sets the world axes.

**Intrinsics database.** `CameraIntrinsics/` in opencap-core holds 112 device folders, from iPhone8,1 to iPhone18,5, iPad7,5 to iPad17,4, plus iPod9,1. Each folder has `Deployed` and per-mode folders such as `Deployed_720_60fps` that contain `cameraIntrinsics.pickle` [1]. `main.py` loads the pickle for the phone's model. If the model is missing it raises "Intrinsics don't exist for your camera model", and the full message adds "OpenCap supports all iOS devices released in 2018 or later". It can also use a per-trial LiDAR `camera_matrix.csv` instead (`useLidarIntrinsics`) [2].

**Orientation.** `rotateIntrinsics` swaps fx and fy and moves the principal point according to the QuickTime video-orientation tag. `getVideoRotation` falls back to 90 degrees (upright portrait, the orientation the intrinsics were recorded in) when the tag is missing. For AVI files it first uses height > width to choose between 90 and 0 [3].

**How the database is built.** `main_calcIntrinsics.py` calls `computeAverageIntrinsics` with `nImages=50` on an 11x8 board with 60 mm squares. The function's own default is 25 [4][3]. `calcIntrinsics` uses `findChessboardCornersSBWithMeta` (EXHAUSTIVE|ACCURACY|LARGER) and `cv2.calibrateCamera`. It rejects the video with "Checkerboard not detected in at least half of intrinsic images" [3]. The paper says intrinsics were precomputed with a 720x540 mm precision board and a 15-parameter pinhole-plus-distortion model in OpenCV [9].

**Per-session intrinsics.** `defaultSessionMetadata.yaml` has the flags `overwriteDeployedIntrinsics` and `saveSessionIntrinsics` [5]. A GitHub code search of opencap-core finds them only in that yaml, so no code reads them (skeptic check, section 9).

**Extrinsics.** `calcExtrinsicsFromVideo` takes one frame about 0.3 s before the end of the calibration video [3]. Detection steps [3]:
- It runs `findChessboardCorners` (ADAPTIVE_THRESH) and then `cornerSubPix`.
- If that fails, it falls back to `findChessboardCornersSBWithMeta` with ACCURACY|LARGER|EXHAUSTIVE and checks the corner order.
- It retries at upsample factors 2, 1 and 0.5.
- It then calls `solvePnPGeneric(SOLVEPNP_IPPE)`. For a planar target this returns 2 solutions [22]. It saves both solutions and the calibration images. If `solvePnPGeneric` fails, it falls back to `solvePnPRansac`.

PR #286 added CALIB_CB_EXHAUSTIVE to the SB fallback. On the PR author's test set, passes went from 109/122 to 114/122 and total time from 69.1 s to 65.5 s [6]. The test-data repo has fixtures for exhaustive-fallback success, no checkerboard and a partial checkerboard [8].

**Choosing between the two IPPE solutions.** `autoSelectExtrinsicSolution` and `computeOptimalCalibrationCombination` work in two steps [3]:
1. They solve the first camera pair jointly over its IPPE solutions.
2. They solve each further camera against the first camera's fixed solution, with cameras ordered by how different their solutions are.

Each candidate is scored by triangulating the body keypoints of the most confident frame; the lowest normalized reprojection error wins. If the best two scores are within 50% of each other, the code prints a warning ("move checkerboard closer ... not straight-on") and uses solution 0. A code comment says the ambiguity "only happens when the vector from checker board origin to camera is < a few degrees" from the board normal, and that offsetting the board vertically resolves it [3].

**World frame.** In `main.py`, placement `backWall`/Perpendicular uses an upside-down test (`R[1,1] < 0`) to choose the rotation to OpenSim axes, and `ground`/Lying uses an x90, y90 rotation [2]. The web app defaults to 4 x 5 inner corners, 35 mm squares and Perpendicular placement. It states that the origin is the top-left black-to-black corner and labels Lying a beta feature [7]. The core yaml defaults to 11x8, 60 mm and `ground` [5].

**Where it runs and how fast.** The iOS app uploads videos, and the server runs calibration in Python/OpenCV as the first step of a session. Cameras must not move afterwards. The paper says a 210x175 mm board printed on A4 is enough for per-session extrinsics. It reports that "kinematics and kinetics were computed automatically in two and 35 minutes on a single server" [9]. Calibration time on its own is not reported (unsourced). The web app's calibration page shows only uploaded/expected counts and a polled status. It gives no live board detection before the user commits [7]. Whether the iOS app's preview shows detection was not checked.

**Accuracy.** With two cameras at about ±45 degrees and HRNet, the paper reports a mean marker error of 32 mm and a joint-angle MAE of 4.5 degrees (range 1.7 to 10.3). A third camera did not improve accuracy, and five cameras gave 29 mm [9]. The paper reports no error for calibration alone.

Pose2Sim's robustness study (8 cameras, OpenPose) simulated a 1 cm calibration error and found 0.19 degrees of sagittal walking error [10]. With two cameras, calibration error propagates into depth more strongly, so that result does not show that calibration is a minor error source for a two-phone rig (unsourced either way).

## 2. What KineticCap does today (with path:line refs)

KineticCap has no board calibration and no stored rig calibration. Every two-phone trial estimates the camera placement again from body keypoints.

- **Intrinsics come from millimetre values.**
  - `CameraPoseController.kt:382-383` reads the first entry of `LENS_INFO_AVAILABLE_FOCAL_LENGTHS` and falls back to 4.25 mm. The sensor size comes from `SENSOR_INFO_PHYSICAL_SIZE`, with a 5.6x4.2 mm fallback (`PoseModels.kt:147-151`).
  - The code never reads `LENS_INTRINSIC_CALIBRATION`, `LENS_DISTORTION`, the pixel, active or pre-correction array sizes, or CameraX's sensor-to-buffer matrix (audit; `CameraPoseController.kt:380-406`).
  - `MultiviewTriangulator.computeCameraIntrinsics` (`MultiviewTriangulator.kt:81-128`) sets `fx = f_mm / sensorW_mm * frameW`, puts the principal point at the image centre and models no distortion.
  - The crop branch (`MultiviewTriangulator.kt:95-107`) never runs, because `MultiviewWireCodec.fromFrames` is called without crop arguments. The crop is therefore NaN and `intrinsicsApproximate` is always true (`MultiviewWireCodec.kt:51-117`; `docs/triangulation_spec.md:149`).
  - Portrait frames are handled by swapping sensor width and height (`MultiviewWireCodec.kt:89-93`).
- **Zoom.** `CameraPoseController.kt:486` calls `setLinearZoom(0f)`. Per the CameraX docs, 0 maps to the minimum zoom ratio [16]. Per Camera2, a minimum below 1.0 widens the field of view [17]. On multi-lens phones that usually means the ultrawide lens (inferred). K ignores both the zoom ratio and the active physical lens. The user-facing `setLinearZoom(linear)` at `:489-491` also changes K without recording anything (inferred from code; not measured on a device).
- **Rotation.** `setOutputImageRotationEnabled(true)` is set at `CameraPoseController.kt:336` and `:358`.
- **Extrinsics.**
  - `estimateCameraPlacement` (`MultiviewTriangulator.kt:656-711`) collects keypoints with confidence ≥ 0.5 on frames where 6 core joints are visible.
  - `estimateRelativePoseEssential` (`MultiviewLinearAlgebra.kt:207-339`) then runs one Hartley-normalized 8-point least-squares fit with no RANSAC. It follows with a 4-way cheirality vote and a fixed 0.15 normalized-ray reprojection gate (`:329`).
  - `MultiviewLinearAlgebra.kt:400` reads `u0[0] * u1[1] - u0[1] * u0[0]`, where the last factor should be `u1[0]`. This corrupts R and t. The audit's Python port measured a median R error of 3.5 to 6.5 degrees before the fix and 0.2 to 1.5 degrees after it, on synthetic data.
  - `MocapViewModel.kt:624` calls `solveTwoPhoneTrial` without `knownRelativePose`. The parameter defaults to null (`MultiviewTriangulator.kt:307`), so `:366` always re-estimates the pose.
- **Scale and world frame.**
  - `MultiviewTriangulator.kt:461-507` sets scale = subject height / (max - min levelled Y over all landmarks) in the first frame where nose, hips and ankles are visible.
  - The topmost landmark is the eyes or ears (or the wrists if the arms are raised), not the top of the head. This biases the scale (inferred; the size of the bias is unsourced).
  - Up comes from the hub's gravity reading, the floor from the lower ankle, and +X points from the person toward the hub.
- **Quality gate.** The only checks are a per-point DLT RMSE ≤ 12 px and an IMU "moved > 5 degrees" check. No calibration-level reprojection metric is computed, shown or stored.
- **Persistence.**
  - `CalibrationProfile` (subject anthropometrics, focal and sensor mm, gravity) syncs as `users/{uid}/settings/pipeline`.
  - All Firestore writes are `set({payload, updatedAtEpochMs})` through a Room outbox (`FirebaseSyncGateway.kt:140-149`).
  - `firebase/firestore.rules` allows read and write only on `users/{userId}/{document=**}`, for the owner, so no shared collection exists.
  - `backend/server.py` accepts K, R and t per camera but has no calibration code (audit).

## 3. Options compared

| Option | Runs where | Code license | Weights license | Play Store usable | Accuracy | Latency | Maturity |
|---|---|---|---|---|---|---|---|
| A. Camera2 factory intrinsics (`LENS_INTRINSIC_CALIBRATION`, `LENS_DISTORTION`, per physical camera), mapped with `ImageInfo.getSensorToBufferTransformMatrix()` | on-device | Android platform API; androidx.camera Apache-2.0 | n/a | yes | Unsourced vs board calibration; must be measured per model | one read per bind (trivial, unsourced) | Platform API (API 23; `LENS_DISTORTION` API 28) [11][12] |
| A2. Per-frame `CaptureResult` intrinsics/distortion via Camera2Interop | on-device | same as A | n/a | yes | Same keys as A; whether values change per frame on real phones is unsourced | per frame, trivial | Platform API [18] |
| B. Corrected pinhole from focal mm (today's method, fixed: active-array pitch, sensor-to-buffer map, zoom ratio) | on-device | own code | n/a | yes | No distortion, centred principal point; residual error unsourced | < 1 ms | own code |
| C. On-device lens calibration with OpenCV (ChArUco or chessboard + `calibrateCamera`) | on-device | Apache-2.0 [19] | n/a | yes | Pose2Sim target ≤ 0.5 px; ChArUco "very slightly less accurate (expect 0.5 px error instead of 0.2)" than a chessboard [24] | detection and solve on a phone unsourced; benchmark | mature; Maven Central 4.9.0 to 5.1.0 [20] |
| D. AprilTag 3 detector + own PnP/calibration | on-device | BSD-2-Clause [25] | n/a | yes | unsourced as a calibration target on phones | unsourced | mature detector; no Android calibration stack |
| E. ARCore `Camera.getImageIntrinsics()` | on-device | ARCore SDK terms (not read; GitHub reports NOASSERTION) | n/a | unverified | fx, fy, cx, cy only [26]; accuracy unsourced | needs an ARCore session that owns the camera | certified devices only [27] |
| F. Static board rig extrinsics: per-phone IPPE, disambiguated, composed into hub←guest | on-device | Apache-2.0 + own code | n/a | yes | Caliscope board vs Qualisys-aligned reference: 0.76 mm, 0.007 deg, 0.09 deg joint angle (9 cameras, circle grid) [29]; 2-phone value unsourced | PnP per phone trivial (unsourced) | standard; OpenCap and Pose2Sim ship it [3][24] |
| G. Body-keypoint self-calibration (today's essential matrix, fixed, + RANSAC + bundle adjustment) | on-device | own code | n/a | yes | Caliscope pose-based: 29.1 mm, 0.25 deg, 0.18 deg joint angle with an oracle scale (9 cameras) [29]; 2-camera value unsourced | essential + RANSAC small; BA unsourced | own code |
| G2. PoseLib minimal solvers + LO-RANSAC + refinement (incl. upright 3-point with known gravity, shared-focal relative pose) | on-device (NDK) | BSD-3-Clause [37] | n/a | yes | unsourced for body keypoints | unsourced; minimal solvers | maintained C++ library |
| G3. OpenCV `findEssentialMat(USAC_MAGSAC)` + `recoverPose`, `solvePnPRefineLM`, `undistortPoints` | on-device | Apache-2.0 | n/a | yes | unsourced for body keypoints | unsourced | mature [22] |
| G4. Known-length stick or wand waved through both views, plus body keypoints | on-device | own re-implementation (paper releases no code) | n/a | yes | synthetic: stick 0.023 deg / 1 mm vs human with guessed height 0.252 deg / 43 mm [30] | unsourced | paper only |
| G5. Scene points of known geometry (taped rectangle, floor tiles), like Pose2Sim `scene` extrinsics | on-device | own code | n/a | yes | unsourced | user tapping time | Pose2Sim lists it [24] |
| H. Toolkits: aniposelib, anipose, Pose2Sim, Caliscope, Ceres, EasyMocap, FreeMoCap, CasCalib | desktop/cloud, or ported | see notes | n/a | see notes | Anipose: < 3 px good, ideally < 1 px [32] | seconds on desktop (unsourced) | mixed |
| I. Per-model community intrinsics database from option C profiles, aggregated by a trusted server | hybrid | own code + Cloud Functions | n/a | yes | OpenCap uses this pattern for 112 iOS models [1]; Android per-unit variance unsourced; Pose2Sim: same-model "small variations can occur" [24] | one cached read | own code |

Notes.

**Option A, Camera2 factory intrinsics.**
- **Values.** `LENS_INTRINSIC_CALIBRATION` is `[fx, fy, cx, cy, s]` in `PRE_CORRECTION_ACTIVE_ARRAY_SIZE` pixels [11]. `LENS_DISTORTION` (API 28) is ordered `[k1, k2, k3, kappa4, kappa5]`, where kappa4 and kappa5 are the tangential terms [12]. OpenCV orders distortion as `(k1, k2, p1, p2, k3)`, so the coefficients must be reordered before `undistortPoints`. The deprecated `LENS_RADIAL_DISTORTION` was defined inconsistently and must not be used [12].
- **Availability.** The keys are optional in general. A camera with DEPTH_OUTPUT, and every camera facing the same way, must list them [13]. The physical cameras behind a LOGICAL_MULTI_CAMERA must list them, but the logical camera itself need not [14]. The code must therefore read them from the active physical camera ID.
- **Mapping into the buffer.** `getSensorToBufferTransformMatrix()` maps from the `SENSOR_INFO_ACTIVE_ARRAY_SIZE` rectangle to `(0, 0, width, height)` of the delivered image, with output rotation enabled or not [15]. Two gaps remain:
  - The offset from the pre-correction array to the active array must be applied first.
  - The page does not say whether zoom or the crop region is included.
- **Accuracy.** No study comparing factory values with a board calibration was found. Accuracy and how many target phones expose the keys are unsourced.
- **Option A2.** `CaptureResult` defines the same keys, and DEPTH_OUTPUT cameras must list them there too [13][18]. Where present, per-frame values address focus breathing and OIS directly. Whether they actually change frame to frame needs a device survey.

**Option B, corrected pinhole.** This is the universal fallback. Today's errors come from the 16:9 crop, the zoom ratio and rotation. The audit puts them at up to about 25% fx error for the crop and up to 2x when the minimum zoom is 0.5; both are inferred. The fix removes them but not the missing distortion or the centred principal point. Keep the "approximate" label.

**Option C, OpenCV lens calibration.**
- **Licence and package.** OpenCV is Apache-2.0 [19]. The 4.12.0 AAR is 117.7 MB in total [21]. The audit measured its arm64 `libopencv_java4.so` at 23.5 MB with 16 KB-aligned LOAD segments. The skeptic did not re-check that, and 4.14.0 is now the newest 4.x on Maven Central [20]. Pin 4.14.0 and re-measure the size and alignment.
- **Board choice.** Pose2Sim says ChArUco is more robust to occlusion and orientation ambiguity, but gives about 0.5 px error against 0.2 px for a chessboard. It also says to use video frames, not photos [24].
- **Cost.** Detection and `calibrateCamera` on a phone are unbenchmarked.

**Option D, AprilTag 3.** Worth it only if OpenCV's size is unacceptable. `calibrateCamera`, IPPE and Levenberg-Marquardt would have to be written by hand.

**Option E, ARCore.**
- **What it gives.** The reference page lists only focal length, principal point and image dimensions [26].
- **Licence.** The ARCore Additional Terms were not read, so Play use is unverified, not confirmed.
- **Fit.** ARCore takes over the camera while it runs, which conflicts with the CameraX pipeline. Optional at most.

**Option F, static board rig extrinsics.**
- **Accuracy context.** The Caliscope board result used a rigid 9x10 circle grid with 9 cameras and a reference aligned to Qualisys. The page does not say whether the board was static [29]. Pose2Sim targets extrinsic error under 1 cm, accepts up to 2.5 cm, and calls the static board its least accurate method [24].
- **Board size.** Pose2Sim recommends large squares for static extrinsics, "e.g. 3x6 on A0" [24].
- **Marker size at distance.** OpenCV's ArUco detector defaults to `minMarkerPerimeterRate = 0.03` [23]. That is about a 38 px perimeter (about 10 px side) on a 1280 px frame. A 25 mm marker at 3.5 m with fx ≈ 900 px images at about 6 px. This is an estimate, not a measurement. A dense A4 ChArUco tuned for lens calibration is therefore likely undetectable as a rig target at OpenCap distances.
- **Consequence.** The rig target must be a separate large-feature board: a plain chessboard (OpenCap parity, no marker decoding) or a ChArUco with few large squares on A3 or bigger, or shown on a screen.

**Options G to G5, no-board paths.**
- **Option G.** Caliscope's pose-based run took its scale from the known longest inter-camera distance, an oracle [29]. Its +1.13 ± 0.90% height-scale figure comes from a separate test [29]. arXiv 2604.17567 (synthetic, 3 to 10 cameras) gives 0.24 to 0.27 degrees and 4.4 to 7.2 cm for human-only methods, and 0.252 degrees / 4.3 cm with height guessed to ±0.1 m [30]. No source covers two cameras, where depth along the baseline is weakly constrained. Treat the two-phone no-board fallback as unvalidated.
- **Option G2, PoseLib.** BSD-3 [37]. It provides LO-RANSAC with minimal solvers and refinement, including `relpose_upright_3pt` (known gravity direction), 5-point relative pose, shared-focal relative pose and p4pf. The upright solver uses the IMU gravity that KineticCap already records. Shared-focal relative pose can estimate focal length when option A is missing.
- **Option G3, OpenCV.** If OpenCV ships anyway, take RANSAC and the essential matrix from OpenCV (`USAC_MAGSAC`) [22] rather than writing more linear algebra by hand. `MultiviewLinearAlgebra.kt:400` shows what hand-written code risks.
- **Option G4, stick or wand.** The paper releases no code and states no software licence. Its numbers can be cited, but the method must be re-implemented [30].

**Option H, toolkit licences.**

| Toolkit | Licence | Use in a Play app |
|---|---|---|
| aniposelib, anipose [31] | BSD-2-Clause | Python: reference for a port, or desktop/cloud audits |
| Caliscope [28] | BSD-2-Clause | Python: reference for a port, or desktop/cloud audits |
| Pose2Sim [24] | BSD-3-Clause | Python: reference for a port, or desktop/cloud audits. Its README says commercial use of keypoint calibration is uncertain. |
| Ceres [36] | New BSD | Usable through the NDK |
| EasyMocap [33] | Project Registration License v1.0 | Registration required before any organizational use, including development and testing. Excluded. |
| FreeMoCap [34] | AGPL-3.0 | Not for a closed-source app |
| CasCalib [35] | No licence | No grant; cannot be used |
| Dynamic Extrinsic Camera Calibrator (lab-camera-dynamic-calibrator) | Pose2Sim's README calls it "not commercially available" [24] | Must not be ported |
| Kineo and HSfM (baselines in [30]) | Not licence-checked | Do not adopt without checking code and weights licences |

**Option I, community database.** Clients must not write a shared document that other users read, so aggregation needs a trusted server.

## 4. Recommendation (on-device / GCP cloud / hybrid) and why

Hybrid. All calibration solving runs on the phone. One small Cloud Function on GCP aggregates community lens profiles and does nothing else.

**Tier 0: fix what exists (no new UX).**
1. Fix `MultiviewLinearAlgebra.kt:400`.
2. Replace the hand-written 8-point solve with OpenCV `findEssentialMat(USAC_MAGSAC)` + `recoverPose` (G3), or PoseLib `relpose_upright_3pt` with IMU gravity (G2), weighting points by confidence.
3. Build K from option A when it is present, otherwise from option B. Map K through the sensor-to-buffer matrix and record that matrix per take.
4. In two-phone mode, lock the zoom ratio to 1.0 with `setZoomRatio(1f)` and record `ZoomState` and the active physical camera ID.
5. Lock AF after focusing. Focus breathing changing f is inferred, not measured.
6. Write the full camera block into every session JSON.

**Tier 1: lens.** Resolve intrinsics in this order, first available wins:
1. personal lens profile (C)
2. community profile (I)
3. Camera2 factory values (A)
4. approximate pinhole (B)

ARCore (E) stays out until its terms are read. Lens calibration uses a dense A4 ChArUco waved for about 20 to 30 s. The phone keeps views that add frame coverage or new angles and runs `calibrateCamera`. The thresholds are provisional and unsourced: pass at RMS ≤ 1.0 px, warn up to 1.5 px, reject above that. Pose2Sim's 0.5 px is the expected ChArUco result, not a hard line [24]. Calibrate the thresholds on device data.

**Tier 2: rig (primary).**
- **Target.** A large-feature rig board, separate from the lens board: a plain chessboard (OpenCap parity) or a ChArUco with few large squares on A3 or larger, or shown full-screen on a laptop.
- **Detection.** Each phone detects the board live and, after 15 stable frames, runs IPPE to get two candidate poses.
- **Resolving the two candidates:**
  - (i) Reject a candidate whose board normal disagrees with IMU gravity for the declared placement: vertical means normal ⟂ g, floor means normal ∥ g. This removes only the pitch part of the flip.
  - (ii) Detect the near-normal case: the camera ray to the board lies within a few degrees of the board normal, or the IPPE reprojection errors of the two candidates are too close. When it occurs, tell the user live to raise or lower the board, which OpenCap's own code comment says resolves it [3]. Do not guess.
  - (iii) Only if the user proceeds anyway, mark the calibration provisional and apply OpenCap's body-keypoint test, with its 50% separability rule, on the first trial.
- **World frame and storage.** The board defines the origin, metric scale and axes. The floor is either the board plane (floor placement) or, for a vertical board, the bottom edge plus a user-entered height above the floor. The result is stored as an immutable RigCalibration and passed as `knownRelativePose` to every trial until the cameras move.

**Tier 3: refine and monitor.**
- **Refinement.** Each trial refines only the relative rotation from confident body keypoints, with the baseline length and the board world frame held fixed. Optionally, allow translation under a tight prior. Two-view bundle adjustment from body points cannot fix scale or gauge, so refining everything would drift away from the metric board calibration.
- **Monitor baseline.** The median body-keypoint reprojection error of the first trial after calibration, not the board-corner RMS. Board RMS is sub-pixel, while body error runs several pixels.
- **Cameras moved.** A later trial above 2x that baseline shows "Cameras may have moved". The 2x factor is unsourced and needs data from deliberate nudges.

**Fallback, no board.** The fixed essential matrix with RANSAC, then bundle adjustment. Scale comes from height using a vertex-to-heel span with an anthropometric correction. The floor comes from a low percentile of foot keypoints. The trial is labelled "Scale: estimated from height" and is presented as unvalidated for two cameras. Later options: a stick or wand of known length (G4) or a taped rectangle (G5) for metric scale without a printer.

Why:
- A metric board scale removes the dependence on typed subject height, which drives today's scale.
- Factory or board intrinsics remove the crop, zoom and rotation errors identified in code.
- Every tier runs on the phone. A server would add no accuracy, and video never needs to leave the device, which matches the app's rule of never syncing frames.
- OpenCV is Apache-2.0 [19] and already contains ChArUco, IPPE and USAC.
- The Caliscope comparison (9 cameras, median of 13 participants [29]) points the same way, though less strongly than its headline suggests. Board vs pose-based: camera-centre error 0.76 vs 29.1 mm, forward/backward joint trajectory error 0.7 vs 14.3 mm RMS, joint angle error 0.09 vs 0.18 deg RMS. The pose-based rig is mostly worse in global position along the walkway, not in joint angles. Use a board when one exists. It was measured with 9 cameras, a circle grid and an oracle scale, so it cannot be quoted as a two-phone expectation.

## 5. End-to-end design

**Capture.**
1. **Bind the camera.** Resolve a camera block:
   - `modelKey = MANUFACTURER|MODEL|logicalId|physicalId|streamWxH|zoomRatio`
   - `K[9]`, `dist[5]` in OpenCV order (reordered from Android [12])
   - `source` (lensProfile | community | camera2 | approximate)
   - `sensorToBuffer[9]`, `rotationDeg`, `distortionCorrectionMode`

   Read `LENS_INTRINSIC_CALIBRATION`, `LENS_DISTORTION`, `LENS_POSE_ROTATION`, `LENS_POSE_REFERENCE`, `PRE_CORRECTION_ACTIVE_ARRAY_SIZE`, `ACTIVE_ARRAY_SIZE`, `PIXEL_ARRAY_SIZE`, `CONTROL_ZOOM_RATIO_RANGE` and the physical camera IDs.
2. **Gravity in camera axes.** Gravity-based IPPE pruning needs the accelerometer vector in the buffer frame: device axes, then sensor axes (`SENSOR_ORIENTATION` / `LENS_POSE_ROTATION`), then buffer axes (the rotation applied by `setOutputImageRotationEnabled(true)`). Unit-test this chain with a synthetic board at known tilts. An axis error here silently picks the wrong candidate.
3. **Lens calibration (optional).** Detect a dense A4 ChArUco at ≤ 10 Hz on its own executor, keep the views that add coverage, run `calibrateCamera` and save a LensProfile locally with its detected corners.
4. **Rig calibration.** Each phone detects the rig board and runs IPPE. The guest sends `CALIB_POSES {candidates[2], corners, gravityCam, cameraBlock}` (under a few KB) over the existing TCP link. The hub then disambiguates, composes `T_hub←guest = T_hub←board · T_board←guest`, runs the gate and saves a RigCalibration. Detected board corners are kept locally, so the calibration can be re-solved after an algorithm upgrade without images.

**Compute per trial.** `solveTwoPhoneTrial(knownRelativePose = rig, cameraBlocks)` runs these steps:
1. Undistort keypoints. Skip this when the capture result's distortion-correction mode says the HAL already corrected the stream, so distortion is not removed twice.
2. Refine rotation only.
3. Compute metrics: the median body reprojection error in px, the baseline in m and the convergence angle in degrees.
4. Triangulate with DLT.
5. Apply the board world frame.

The session JSON embeds the camera blocks, the R and t used, `calibDocId`, `calibContentHash` and the metrics, so a session stays self-contained even if the calibration record is deleted later.

**Storage in Firebase.** No images or corners are uploaded.
- `users/{uid}/rigCalibrations/{calibDocId}`: `{schemaVersion, algoVersion, captureId, cameras[{modelKey, K, dist, source, R, t, imageW, imageH, rotationDeg}], world{placement, boardSpec, originDef, floorOffsetM}, metrics{boardRmsPx, ippeRatio, baselineM, convergenceDeg}, status (ok | provisional | rejected), contentHash, createdAtEpochMs}`. About 1 to 2 KB.
- `users/{uid}/rigMonitors/{calibDocId}`: `{baselineKpMedianPx, baselineSessionId}`. This is mutable and is written by the first trial after calibration. It is kept out of the immutable record.
- `users/{uid}/lensProfiles/{lensProfileId}`: personal profiles, immutable.
- `users/{uid}/lensContributions/{modelKeyHash}`: a user's opt-in contribution for one model `{modelKey, modelKeyHash, K, dist, rmsPx, nViews, imageW, imageH, algoVersion, lensProfileId}`. A path keyed by uid and model gives one vote per account per model by construction, and recalibrating replaces the vote.
- `lensProfilesCommunity/{modelKeyHash}`: `{modelKey, K, dist, n, madFx, madCx, sourceFingerprint, updatedAt}`. Authenticated read only; no client writes.
- **Rules.** Firestore grants access if any matching rule allows it [43]. The existing catch-all `users/{userId}/{document=**}` write rule would therefore override any create-only rule. Replace the catch-all with explicit per-collection matches:
  - For `rigCalibrations` and `lensProfiles`: `allow create`; `allow update: if request.resource.data == resource.data`, so a retried identical write succeeds; `allow delete` for the owner.
  - Keep today's read/write for `sessions`, `settings`, `labProjects`, `labRuns`, `rigMonitors` and `lensContributions`.
  - For `lensProfilesCommunity`: `allow read: if request.auth != null` and no write.
- **Cloud Function (2nd gen on GCP).** `onDocumentWritten("users/{uid}/lensContributions/{modelKeyHash}")` with `retry: true`. Retries are off by default, so without it a failed run drops the event [38]. In one transaction [45] it:
  1. runs a collection-group query on `lensContributions` where `modelKeyHash == X` [44];
  2. rejects values more than 3 MAD from the median on fx or cx;
  3. requires n ≥ 3 distinct accounts (one document per account by path);
  4. computes `sourceFingerprint = SHA-256(sorted(docPath|updateTime))`;
  5. writes the profile only if the fingerprint differs from the stored one.

  The transaction serializes concurrent runs, so a run that read n=3 cannot overwrite one that read n=4. Recomputing from source makes at-least-once delivery harmless [38]. Because the trigger is onWritten, deleting a contribution, including deletion through account deletion, also recomputes the profile.
- **Account deletion.** Google Play requires deleting the user data associated with an account [40]. Keeping contributions under `users/{uid}` means a recursive delete of that subtree removes them. Whether the app already deletes `users/{uid}/**` on account deletion was not checked; it is a dependency.
- **Abuse.** Add App Check, which is not set up today. Personal profiles always win over community profiles.

**Idempotence.**
- `captureId = UUIDv5(ns, hubInstallId|guestInstallId|boardSpecHash|hubCaptureStartNs)` identifies one capture.
- `calibDocId = hex(SHA-256(captureId|algoVersion))[0..32]`. Retrying a push or re-solving the same capture with the same algorithm writes the same document with the same content. A new `algoVersion` creates a new document, and old sessions keep pointing at the record they used.
- `contentHash = SHA-256(canonical JSON)`, with sorted keys and floats rounded to 1e-6 for R, t and dist and 1e-3 px for K.
- `lensProfileId = SHA-256(modelKey|rounded K/dist|algoVersion)`.
- The outbox compares `contentHash` with the last pushed hash and skips the push when equal. If a calibration write comes back PERMISSION_DENIED (a real content conflict), the outbox reads the document: equal `contentHash` counts as success; otherwise the row is marked conflicted and is not retried forever.
- Re-solving a session against a new calibration is an explicit action that writes a new session revision. A lens or rig recalibration never silently changes old sessions.

**UI.**
- **Calibration screen.** It gains "Calibrate lens" and "Calibrate cameras" cards with:
  - live corner overlays and a corner counter
  - a coverage heat map for the lens step
  - the gate numbers
  - a placement picker (Vertical / Floor)
  - board size entry, and a printable board with a 100 mm ruler line to check print scale
- **Hub banner.** It states the lens source, the rig source (board / estimated) and the per-trial reprojection error.
- **Messages and wire format.** The near-normal IPPE case and gate failures each show one concrete action. A new wire message, `CALIB_POSES`, comes with a protocol version bump, so an old peer fails with a clear banner.

**Export.**
- TRC, MOT, BVH and JSON headers or metadata carry the calibration source and reprojection error.
- Add a `calibration.toml` in the format Pose2Sim's converters write: `[cam_n]` sections with `name`, `size`, `matrix`, 4-term `distortions`, Rodrigues `rotation`, `translation` and `fisheye = false` [41]. k3 is dropped in that format; record it in the session JSON.

**Latency budget.** All targets are unsourced and must be benchmarked on the test devices.

| Step | Target |
|---|---|
| Board entering view to overlay | ≤ 100 ms; detection ≤ 50 ms per frame at a 640 to 960 px long side, run at ≤ 10 Hz |
| Rig calibration, both phones see the board to hub result, unambiguous case | ≤ 3 s: about 1.5 s for 15 frames, < 50 ms IPPE, < 100 ms TCP, < 200 ms gate |
| Rig calibration, ambiguous case | Immediate prompt to move the board; no time target |
| Lens calibration | 20 to 30 s of user motion, then `calibrateCamera` ≤ 5 s |
| Per-trial cost added (10 s at 30 fps) | Rotation refine + metrics ≤ 1 s |
| Firestore | Off the critical path via the outbox |
| Community profile | ≤ 1 read per modelKey per day, cached |

## 6. Acceptance behaviors

1. On Calibration > Calibrate cameras, holding the rig board in view of a phone draws corner dots on that phone within 1 s, with a counter such as "Board: 20/20 corners". For a ChArUco board, covering half of it still shows the remaining dots.
2. With the board in view of both paired phones, both kept still, and the board raised or lowered relative to the cameras, the hub shows "Cameras calibrated" within 3 s with the board reprojection error in px, the camera distance in m and the convergence angle in degrees. The guest shows the same calibration id.
3. Holding the board level with a camera and facing it nearly straight on shows "Board too straight-on for Camera N: raise or lower it" within 2 s and does not save a calibration until the geometry changes.
4. If the board reprojection error is above the gate, the hub shows "Calibration rejected" with the measured number and one fix. The two-phone Record button stays labelled "Approximate".
5. After a board calibration, a trial of a person standing still shows "Scale: board" in Sessions. Changing the subject height in Settings and re-solving changes measured shank and thigh lengths by no more than 1%.
6. Without a board, a two-phone trial still solves, and Sessions shows "Scale: estimated from height" and a reprojection error value.
7. Rotating one phone more than 5 degrees between trials shows "The cameras moved. Calibrate again." Sliding one tripod about 10 cm along the floor without rotating it, so the IMU check does not fire, makes the next trial show "Cameras may have moved" if its body reprojection error exceeds 2x the first post-calibration trial's.
8. A trial with the guest in landscape and the hub in portrait solves with a reprojection error within 20% of an all-portrait trial in the same setup.
9. After pinch zoom, starting a two-phone recording either re-locks zoom to 1.0x with a notice or records the zoom and solves with the matching K. Session details show the zoom ratio used.
10. Calibrate lens: waving the A4 lens board for about 30 s ends with "Lens calibrated: RMS x.x px, N views", or a rejection message above the reject threshold. The next two-phone calibration on that phone shows "Lens: calibrated" instead of "Lens: approximate".
11. Turning airplane mode on during a calibration upload and off again leaves exactly one entry in the calibration list. After signing in on a second device, that list still shows one entry.
12. On one phone, signing in as three different accounts in turn, calibrating the lens and opting in to contribute each time, then signing in as a fourth account that has not calibrated, shows "Lens: community profile (n=3)". Deleting one of the three accounts and reopening the app as the fourth account no longer shows a community profile.
13. Exporting a board-calibrated trial produces a `calibration.toml` with two `[cam_n]` sections containing `matrix`, `distortions`, `rotation` and `translation`, and the TRC/MOT headers name the calibration source.

## 7. How this beats OpenCap

1. **Live feedback before committing.** OpenCap's web app shows only upload counts and a polled status, and the board is checked on the server after upload [7][3]. KineticCap shows corners, coverage and gate numbers live on each phone.
2. **The IPPE ambiguity is handled up front.** OpenCap defaults to solution 0 when its body-keypoint test is ambiguous [3]. KineticCap prunes pitch-flipped candidates with IMU gravity and detects the near-normal case live, telling the user to move the board. Gravity does not resolve a yaw-only flip; section 9 explains why that claim was dropped.
3. **No upload and no server.** Calibration and solving finish on the phone in seconds. OpenCap processes on a server [9].
4. **Works without a board.** OpenCap needs a detected board. KineticCap falls back to body-keypoint self-calibration labelled "estimated", and can later use a stick or a taped rectangle for metric scale. The two-camera accuracy of this fallback is not established.
5. **Android device coverage.** OpenCap covers 112 Apple models from a database it built by hand [1]. KineticCap uses Camera2 factory calibration where present, on-phone lens calibration, and a community profile per Android model.
6. **Per-trial checks.** Every trial reports its reprojection error and can flag a moved camera below the IMU's 5-degree threshold. No per-trial movement check was found in OpenCap's `main.py`; other files were not checked.
7. **Reproducibility.** Calibration records are immutable and content-hashed, and each session references the one it used and embeds its camera block. Stored corners allow re-solving without video.
8. **Interop.** A `calibration.toml` export can be used in Pose2Sim [41].

## 8. Risks and open questions

Risks.
- **APK size.** The OpenCV 4.12.0 AAR is 117.7 MB [21]. The audit's 23.5 MB arm64 `.so` figure and its 16 KB alignment must be re-measured on 4.14.0. Use ABI splits or an app bundle; the size of a trimmed custom build is unsourced.
- **Factory intrinsics.** Their accuracy and coverage are unknown. Validate them per model against a board calibration before ranking them above option B.
- **Double distortion correction.** If the HAL applies distortion correction to the analysis stream, `LENS_DISTORTION` must not be applied again. The behaviour on real devices is unverified.
- **Zoom and the sensor-to-buffer matrix.** Whether the matrix includes the zoom crop is undocumented [15]. Locking zoom to 1.0 is the mitigation.
- **Focus breathing and OIS.** Their effect on phones is unsourced. Mitigations: AF lock, plus per-frame CaptureResult intrinsics where available.
- **Print scale.** "Fit to page" printing rescales the squares. Mitigation: the 100 mm ruler check. A figure for printer error is unsourced.
- **Rig board at distance.** Detectability at 3 to 5 m on a 720p analysis stream is unverified, and the marker-size arithmetic in section 3 suggests a dense A4 ChArUco fails there. OpenCap's best-practices page renders with JavaScript, and its distance guidance could not be read.
- **Shared board view.** Both phones must see the same face of the board. Cameras facing each other cannot share a single-sided board.
- **Gravity transform chain.** An error in the device-to-sensor-to-buffer rotation chain would silently pick the wrong IPPE candidate. Mitigation: synthetic tests at known tilts.
- **No-board fallback.** It is unvalidated for two cameras. With 9 cameras Caliscope saw 14.3 mm forward/backward drift [29].
- **Community profiles.** Risks are poisoning and unit-to-unit variance. Mitigations: one vote per account, n ≥ 3, MAD rejection, App Check (not yet set up), and personal profiles first.
- **Rules change.** Replacing the catch-all rule touches every synced collection and must be tested with the emulator.
- **Concurrent edits.** Another session edits `multiview/`, the wire codec, `CameraPoseController` and `docs/` concurrently.
- **The U-typo fix.** Its effect comes from a Python port. Today's tests pass with the bug, so new tests need ground-truth geometry.

Open questions.
1. What fraction of target Android phones return non-null `LENS_INTRINSIC_CALIBRATION` and `LENS_DISTORTION` for the active back physical camera? How close are those values to an on-device board calibration (fx % error, cx/cy px)?
2. Does `getSensorToBufferTransformMatrix` account for the zoom crop and the active physical camera, or must `SCALER_CROP_REGION` / `CONTROL_ZOOM_RATIO` be applied separately?
3. Which distortion-correction mode does CameraX use for ImageAnalysis on the test devices? Do CaptureResult intrinsics change per frame?
4. Which rig board should be the default (plain chessboard or large-square ChArUco; A3, A2 or a screen), and what is its maximum working distance at the analysis resolution?
5. Should rig calibration require a board by default (OpenCap parity), or default to the keypoint fallback and nudge users toward a board?
6. What are the right lens RMS thresholds and the right movement threshold (2x baseline)? Both need device data.
7. Does the community database need a privacy review? Contributions are stored under the account's path, but the published aggregate has no uid.
8. Does the app already recursively delete `users/{uid}` on account deletion?
9. Should the PoseLib (NDK) or OpenCV path be the default no-board solver? This depends on OpenCV shipping at all.

## 9. Verification notes

**Confirmed by the skeptic with corrections applied:**
- OpenCap's SB fallback flags are ACCURACY|LARGER|EXHAUSTIVE, not EXHAUSTIVE alone. A `solvePnPRansac` fallback exists [3].
- `autoSelectExtrinsicSolution` solves the first pair jointly and then each further camera against camera 1, not every combination [3].
- `getVideoRotation` has an AVI special case [3].
- The paper's timing wording is "two and 35 minutes on a single server". The "per squat" qualifier was dropped [9].
- Android distortion coefficient order differs from OpenCV's and must be reordered [12].
- OpenCV 4.14.0 is the newest 4.x; pin it rather than 4.12.0 [20].

**Context added to cited numbers:**
- Caliscope's board result used a 9x10 circle grid, not ChArUco.
- Caliscope's pose-based run used an oracle scale (longest inter-camera distance), not subject height.
- Caliscope's +1.13% height-scale figure comes from a separate test [29].
- Pose2Sim's 0.19-degree result is for 8 cameras and does not transfer to two [10].

**Settled open question.** OpenCap's per-session intrinsics flags are not read anywhere in opencap-core. GitHub code search finds them only in `defaultSessionMetadata.yaml` [5].

**Refuted and removed.** The research claimed that IMU gravity makes straight-on boards solvable. The two IPPE solutions mirror the board normal about the viewing ray. With a camera at board height and offset sideways, both candidate normals are horizontal. Both then pass the gravity test and imply the same gravity in the board frame, so the relative-pose check cannot separate them either.

This is derived from geometry; no paper measures it. OpenCap's code comment agrees that the ambiguity arises near the board normal and that a vertical offset clears it [3]. The design now uses gravity only for pitch flips and detects the near-normal case live.

**Unsupported, now flagged.**
- Static A4 ChArUco at 3 to 4 m: no source; the arithmetic from OpenCV's default minimum marker size [23] suggests it fails. A separate large-feature rig board was added.
- ARCore returns fx, fy, cx, cy without distortion: the reference page lists only those fields [26].
- ARCore usable under non-OSI terms: the terms were not read. Option E is marked unverified and removed from the default chain.

**Design problems fixed.**

| Problem | Fix |
|---|---|
| Per-trial bundle adjustment would drift from the metric board calibration | Rotation-only refinement with the baseline and world frame fixed |
| The movement monitor used the board RMS as its baseline | Baseline is the first post-calibration trial's body error, stored in a mutable `rigMonitors` doc |
| The calibration ID lacked `algoVersion` | `calibDocId` includes `algoVersion` |
| Immutability was not enforced by rules, and the catch-all rule overrides any narrower rule | Rules restructured; equal-content updates allowed; outbox handles conflicts |
| Community votes counted contributions, not accounts | One doc per account per model under `users/{uid}` |
| Aggregator lost updates under concurrency | Transaction with a source fingerprint; `retry: true` set explicitly [38] |
| A shared create-only collection conflicted with Play's account-deletion requirement [40] | Contributions moved under the account; the onWritten trigger recomputes on delete |
| A 0.5 px lens pass line is too strict for ChArUco | Provisional thresholds, to be set from device data |
| The gravity transform chain was unspecified | Specified, with tests |
| Some acceptance behaviors could not be driven | Rewritten: airplane-mode retry, one phone with three accounts, a measured 10 cm slide, inspecting the toml contents |

**Licences added.**
- EasyMocap requires registration even for development use; excluded.
- Pose2Sim's README calls lab-camera-dynamic-calibrator "not commercially available"; excluded.
- arXiv 2604.17567 releases no code; its method must be re-implemented.
- Kineo and HSfM were not checked.

**Missed options added:** PoseLib, OpenCV USAC, per-frame CaptureResult intrinsics, a separate large-feature rig board, stick/wand scale and scene-point extrinsics.

## Sources

1. opencap-core CameraIntrinsics: https://github.com/opencap-org/opencap-core/tree/HEAD/CameraIntrinsics
2. opencap-core main.py: https://github.com/opencap-org/opencap-core/blob/HEAD/main.py
3. opencap-core utilsChecker.py: https://github.com/opencap-org/opencap-core/blob/HEAD/utilsChecker.py
4. opencap-core main_calcIntrinsics.py: https://github.com/opencap-org/opencap-core/blob/HEAD/main_calcIntrinsics.py
5. opencap-core defaultSessionMetadata.yaml: https://github.com/opencap-org/opencap-core/blob/HEAD/defaultSessionMetadata.yaml
6. opencap-core PR #286: https://github.com/opencap-org/opencap-core/pull/286
7. opencap-viewer Calibration.vue: https://github.com/opencap-org/opencap-viewer/blob/HEAD/src/components/pages/Calibration.vue
8. opencap-test-data: https://github.com/stanfordnmbl/opencap-test-data
9. Uhlrich et al., OpenCap, PLOS Comput Biol 2023: https://journals.plos.org/ploscompbiol/article?id=10.1371/journal.pcbi.1011462
10. Pagnon et al., Pose2Sim robustness, Sensors 21(19):6530 (Europe PMC record): https://www.ebi.ac.uk/europepmc/webservices/rest/search?query=DOI:10.3390/s21196530&format=json&resultType=core
11. Android CameraCharacteristics.LENS_INTRINSIC_CALIBRATION: https://developer.android.com/reference/android/hardware/camera2/CameraCharacteristics#LENS_INTRINSIC_CALIBRATION
12. Android CameraCharacteristics.LENS_DISTORTION: https://developer.android.com/reference/android/hardware/camera2/CameraCharacteristics#LENS_DISTORTION
13. Android CameraMetadata DEPTH_OUTPUT: https://developer.android.com/reference/android/hardware/camera2/CameraMetadata#REQUEST_AVAILABLE_CAPABILITIES_DEPTH_OUTPUT
14. Android CameraMetadata LOGICAL_MULTI_CAMERA: https://developer.android.com/reference/android/hardware/camera2/CameraMetadata#REQUEST_AVAILABLE_CAPABILITIES_LOGICAL_MULTI_CAMERA
15. CameraX ImageInfo.getSensorToBufferTransformMatrix: https://developer.android.com/reference/androidx/camera/core/ImageInfo#getSensorToBufferTransformMatrix()
16. CameraX CameraControl.setLinearZoom: https://developer.android.com/reference/androidx/camera/core/CameraControl#setLinearZoom(float)
17. Android CONTROL_ZOOM_RATIO_RANGE: https://developer.android.com/reference/android/hardware/camera2/CameraCharacteristics#CONTROL_ZOOM_RATIO_RANGE
18. Android CaptureResult: https://developer.android.com/reference/android/hardware/camera2/CaptureResult
19. OpenCV LICENSE (Apache-2.0): https://github.com/opencv/opencv/blob/4.x/LICENSE
20. OpenCV Maven metadata: https://repo1.maven.org/maven2/org/opencv/opencv/maven-metadata.xml
21. OpenCV 4.12.0 AAR: https://repo1.maven.org/maven2/org/opencv/opencv/4.12.0/opencv-4.12.0.aar
22. OpenCV calib3d.hpp (SOLVEPNP_IPPE, USAC_MAGSAC): https://github.com/opencv/opencv/blob/4.x/modules/calib3d/include/opencv2/calib3d.hpp
23. OpenCV aruco_detector.hpp (minMarkerPerimeterRate): https://github.com/opencv/opencv/blob/4.x/modules/objdetect/include/opencv2/objdetect/aruco_detector.hpp
24. Pose2Sim README: https://github.com/perfanalytics/pose2sim/blob/main/README.md
25. AprilTag LICENSE: https://github.com/AprilRobotics/apriltag/blob/master/LICENSE.md
26. ARCore CameraIntrinsics: https://developers.google.com/ar/reference/java/com/google/ar/core/CameraIntrinsics
27. ARCore supported devices: https://developers.google.com/ar/devices
28. Caliscope README: https://github.com/mprib/caliscope/blob/main/README.md
29. Caliscope validation: https://mprib.github.io/caliscope/validation/
30. arXiv 2604.17567: https://arxiv.org/html/2604.17567
31. aniposelib: https://github.com/lambdaloop/aniposelib
32. Karashchuk et al., Anipose (bioRxiv): https://www.biorxiv.org/content/10.1101/2020.05.26.117325v2.full
33. EasyMocap LICENSE: https://github.com/zju3dv/EasyMocap/blob/master/LICENSE
34. FreeMoCap: https://github.com/freemocap/freemocap
35. CasCalib: https://github.com/jamestang1998/CasCalib
36. Ceres Solver LICENSE: https://github.com/ceres-solver/ceres-solver/blob/master/LICENSE
37. PoseLib: https://github.com/PoseLib/PoseLib
38. Firebase Cloud Functions retries: https://firebase.google.com/docs/functions/retries
39. Firebase rules.hashing: https://firebase.google.com/docs/reference/rules/rules.hashing
40. Google Play account deletion requirement: https://support.google.com/googleplay/android-developer/answer/13327111
41. Pose2Sim calib_qca_to_toml.py (TOML layout): https://github.com/perfanalytics/pose2sim/blob/main/Pose2Sim/Utilities/calib_qca_to_toml.py
42. OpenCap best practices (JavaScript-rendered, not re-read): https://www.opencap.ai/best-practices
43. Firestore rules structure, overlapping match statements: https://firebase.google.com/docs/firestore/security/rules-structure#overlapping_match_statements
44. Firestore collection group queries: https://firebase.google.com/docs/firestore/query-data/queries#collection-group-query
45. Firestore transactions: https://firebase.google.com/docs/firestore/manage-data/transactions
