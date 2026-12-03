# More than two cameras

Status: research, not built. Date: 2026-12-03. Part of the OpenCap parity research (see README.md in this folder).

Scope: capture with 3 to 5 phones (1 hub + up to 4 guests), N-view triangulation, time synchronization across devices, networking without shared infrastructure, a reusable rig calibration ("same setup"), and idempotent storage of the fused trial in Firebase.

## 1. What OpenCap does

- **2 to 5 iOS devices.** The default session metadata lists `Cam0` to `Cam4` [2]. The capture app runs only on iOS [1].
- **Server-side pipeline.** A web app starts and stops recording on all phones, and the videos upload to a server [1]. The server runs 2D pose per camera, synchronizes, triangulates and fills gaps [3].
- **Synchronization (star topology against camera 0).** `synchronizeVideoKeypoints` correlates each camera `iCam > 0` against camera 0 using keypoint vertical velocity or speed. It uses a Gaussian prior on the lag with standard deviation `maxShiftSteps/2`, where `maxShiftSteps = 2*frameRate`. When the found lag exceeds `maxShiftSteps`, the shift is reset to 0 [6]. `utilsSync.py` also contains hand-punch detectors (`clippedHandPunch*`) [6]. Which tasks require a hand punch from the user is not stated in the sources checked here (unsourced).
- **Losing a camera during sync.** A camera is dropped when its keypoints are empty, or when its mean confidence over the overlap window is at most 0.01 (comment: "Looser than sum=0"). The overlap search is then retried over combinations of N-1 cameras [6].
- **Triangulation.** `main.py` calls `triangulateMultiviewVideo(..., ignoreMissingMarkers=False, confidenceDict=confidence, spline3dZeros=True, splineMaxFrames=int(frameRate/5))` and passes `cams2Use` [3]. `triangulateMultiview` has `selectCamerasMinReprojError` and `ransac` options. Both default to `False`, `triangulateMultiviewVideo` calls it without them, and the RANSAC branch is commented "Not clear that this is helpful 4/23/21" [4]. So production triangulates every point with all cameras.
- **The N-view DLT.** `nview_linear_triangulation` multiplies each camera's two DLT rows by that camera's confidence (a NaN confidence becomes 0.5), forms `Q = D^T D`, and takes the SVD of `Q`. It returns zeros with confidence 0 when fewer than 2 weights are non-zero [5]. The count is taken on the raw weights, so a NaN counts as non-zero [5]. Because the rows carry the weight, each camera enters `D^T D` with weight conf squared. The file says it was copied from `smidm/camera.py` [5], which is MIT-licensed [9].
- **Gap fill.** `spline3dPoints` applies `pchip_interpolate` to internal runs of zeros strictly shorter than `splineMaxFrames` (fps/5). Leading and trailing gaps are not filled [4].
- **Calibration.** Neutral and calibration trials require all cameras ("All cameras are required for calibration and neutral pose."). Dynamic trials can be reprocessed with a subset via `camerasToUse` [3]. Extrinsics come from a checkerboard and intrinsics from a per-device database [1].
- **Same setup.** The viewer shows `n_cameras_connected` against `n_calibrated_cameras` and offers "New session, same setup" [8]. `utilsServer.py` has `newSessionSameSetup` and `switchCalibration` [7].
- **What more cameras buy.** The validation used 2 cameras at 720x1280 and 60 Hz, at plus and minus 45 degrees for squats, sit-to-stand and drop jumps and plus and minus 30 degrees for walking [1]. Mean 3D marker error was 32 mm (lower extremity 27 mm, pelvis 38 mm, upper extremity 39 mm). Rotational joint-angle MAE was 4.5 degrees (range 1.7 to 10.3) and translational MAE was 12.3 mm. "Three cameras did not improve accuracy, but using five cameras mildly reduced error (29 mm for HRNet)", and joint kinematics improved by less than 0.3 degrees [1].
- **Latency.** About 2 minutes for kinematics and about 35 minutes for kinetics per trial on a single server; 100 subjects took 31 hours on a 32-thread CPU [1]. Upload time comes on top. The sources give no figure for it (unsourced).

## 2. What KineticCap does today (with path:line refs)

Exactly two phones. Every layer assumes it, and the spec lists "A third phone" as out of scope (`docs/triangulation_spec.md:267`).

All paths below are under `app/src/main/java/com/kineticcap/mocap/` unless they start with `docs/`.

**Network and control**
- The rig mode enum has only `SINGLE_PHONE` and `TWO_PHONES` (`multiview/TwoPhoneCoordinator.kt:31`).
- The hub calls `server.accept()` once and serves one TCP client (`multiview/TwoPhoneCoordinator.kt:191`). A trialId mismatch closes that client and ends pairing. There are no socket timeouts.
- Control is a symmetric two-press handshake: `MSG_READY_START` (3), `MSG_GO_RECORD` (4), `MSG_STOP_NOW` (5) (`multiview/TwoPhoneCoordinator.kt:124-126, 358, 370`). The listen loop handles `READY_START` with no stage guard (`multiview/TwoPhoneCoordinator.kt:460-497`).
- `clockOffsetGuestMinusHubNs` is assigned at `multiview/TwoPhoneCoordinator.kt:146, 210, 314` (half-RTT, one sample) and read nowhere.
- The trialId is both the pairing id and the session id, so one pairing yields one trial. Recording again after COMPLETED or ERROR needs a Reset, which tears the pairing down.

**Timing**
- Pose frames are stamped with `SystemClock.elapsedRealtime()` in milliseconds at analyzer entry (`camera/CameraPoseController.kt:507`), not with the camera sensor timestamp.
- Sync cross-correlates landmark velocity between the two streams (`multiview/MultiviewTriangulator.kt:133-293`). The guest is resampled in frame-index space with one constant lag (`multiview/MultiviewTriangulator.kt:601-654`), so phones at different frame rates drift apart over a take.

**Geometry**
- One relative pose per trial from a hand-written 8-point essential matrix with no RANSAC (`multiview/MultiviewLinearAlgebra.kt:207-339`).
- `svd3x3Proper` has a cross-product typo: `u0[0] * u1[1] - u0[1] * u0[0]` should be `u0[0] * u1[1] - u0[1] * u1[0]` (`multiview/MultiviewLinearAlgebra.kt:400`). It corrupts R and t.
- Triangulation is two-view only (`multiview/MultiviewLinearAlgebra.kt:94-175`), with minimum confidence 0.20 and a 12 px RMSE gate (`multiview/MultiviewTriangulator.kt:428-429`).
- A failed point is stored as NaN world coordinates with confidence 0 (`multiview/MultiviewTriangulator.kt:540-551`). Before angles and the 43-marker augmenter run, `sanitizeNonFiniteForKinematics` replaces every non-finite landmark with the hip midpoint, or (0, 0.90, 0) when no hip is finite (`multiview/MultiviewTriangulator.kt:555-557, 733-750`). A missing knee therefore produces a knee angle computed from a fabricated point, and nothing marks it.
- The relative pose is never persisted, so every trial re-solves geometry from scratch.

**Wire**
- KC2V v1 (`multiview/MultiviewWireCodec.kt:174-233`): per frame 8 bytes of timestamp plus 33 x 3 float32, which is 404 bytes, plus a header of about 70 bytes and the model name. The guest sends one blob after Stop, with no camera index or clock data, and the hub sends no ACK (`multiview/TwoPhoneCoordinator.kt:377-415`).

**Cloud**
- `FirebaseSyncGateway.push` does a blind `doc.set(payload, updatedAtEpochMs)` (`data/sync/FirebaseSyncGateway.kt:133-149`). The last write wins with no ordering guard.
- `SessionRepository.loadAllSessions` enqueues every local session that has no ledger row (`data/SessionRepository.kt:135-141`). A guest's take saved with `enqueueCloudSync = false` (`data/SessionRepository.kt:165-168`) is therefore back-filled into the outbox on the next load.

## 3. Options compared

| Option | Runs where | Code license | Weights license | Play Store usable | Accuracy | Latency | Maturity |
|---|---|---|---|---|---|---|---|
| Port OpenCap N-view weighted DLT + PCHIP fill [4][5] | on-device | Apache-2.0, plus MIT for the code copied from smidm/camera.py [5][9] | n/a | Yes, with both notices | 32 mm (2 cams), 29 mm (5 cams), HRNet on iPhones [1]. Ours unmeasured | Per point: one 4x4 eigen-solve. Phone timing unmeasured | Production since 2022 |
| Pose2Sim triangulation: likelihood-weighted DLT + iterative camera exclusion [10][11] | either (port) | BSD-3-Clause | n/a for triangulation. Its default 2D chain (RTMLib, RTMPose/YOLOX ONNX) is not license-checked here | Yes for a port, with notice | Synthetic: 4 instead of 8 cameras gives 1.50 to 1.60 degrees MAE; 2 px calibration error gives 0.35 to 0.50 degrees [13]. Real, 1 participant: about 3.0 / 4.1 / 4.0 degrees walking / running / cycling [12] | Phone timing unsourced. Worst case at N=5: 26 subsets per point | Active (pushed 2026-11-30) |
| aniposelib: subset search, bundle adjustment from 2D correspondences, bone-length-constrained triangulation [14][15] | either (port) | BSD-2-Clause | n/a | Yes for a port | No human-biomechanics figure checked (unsourced) | Unsourced on phones | Active (pushed 2026-11-05) |
| OpenCV for Android: `findEssentialMat` (RANSAC/LMEDS), `recoverPose`, `solvePnPRansac`, board detection [16] | on-device | Apache-2.0 | n/a | Yes. APK size cost unsourced | Replaces our 8-point solver (typo, no outlier rejection) | Unsourced on phones | Mature |
| PoseLib: LO-RANSAC, gravity-aware `relpose_upright_3pt`, bundle refinement [24] | on-device (NDK) | BSD-3-Clause | n/a | Yes, with notice | Not measured on body keypoints (unsourced) | `relpose_upright_3pt` about 210 ns per minimal solve (desktop, README) [24] | Active (pushed 2026-10-07) |
| Ceres Solver via NDK for N-camera bundle adjustment [17][18] | on-device | BSD-3-style. A build with `WITH_SUITESPARSE=ON` is GPL [18] | n/a | Yes with SuiteSparse off; ship Ceres, Eigen (MPL-2.0) and Abseil notices | Solver only; accuracy depends on the residuals | Unsourced on phones | Mature |
| libsoftwaresync: SNTP clock sync + camera phase alignment [19][20] | on-device | Apache-2.0 | n/a | Yes | Under 250 microseconds capture sync, 5 phones, with phase alignment, Pixel 2/3/4 only [19][20] | Clock sync at pairing; phase alignment iterative | Reference code, not an official Google product, last pushed 2021-08-05 |
| RecSync-android (built on libsoftwaresync) [21][22] | on-device | Apache-2.0 | n/a | Yes | "Sub-millisecond accuracy"; timestamping model checked on 47 devices; drift "less than 1.2 msec per minute for most" [22] | Not reported here | Research app, last pushed 2022-04-04 |
| Twist-n-Sync: gyroscope cross-correlation between phones [23] | on-device | Apache-2.0 | n/a | Yes | Not extracted (unsourced) | Needs a physical twist gesture | Research code, last pushed 2021-09-01 |
| Transport: NSD + TCP on shared LAN (current) | on-device | Android API | n/a | Yes | n/a | Unsourced | Platform |
| Transport: LocalOnlyHotspot (API 26) + `WifiNetworkSpecifier` (API 29) [28][29] | on-device | Android API | n/a | Yes | n/a | Unsourced | Platform. Hotspot has no internet [28] |
| Transport: Wi-Fi Aware (NAN) [26] | on-device | Android API | n/a | Yes. Needs `NEARBY_WIFI_DEVICES` at API 33+, fine location at 32 and below, Location on | n/a | Unsourced | Hardware-dependent. May be unavailable while SoftAP, tethering or Wi-Fi Direct is in use [26] |
| Transport: Wi-Fi Direct [27] | on-device | Android API | n/a | Yes, same permissions | n/a | Unsourced | Platform |
| Transport: Nearby Connections `P2P_STAR` [30][31] | on-device | Proprietary (Google Play services) | n/a | Yes, but not open source and needs GMS | n/a | Timing jitter unmeasured | Google SDK |
| Caliscope (board-based multi-camera calibration) [25] | desktop | BSD-2-Clause | n/a | Port only | Not extracted | Desktop | Active (pushed 2026-12-03) |
| FreeMoCap / skellycam [37][38] | desktop | AGPL-3.0 | depends on tracker | Only if the whole app is released under AGPL. Do not copy code | Not checked | Desktop | Active |
| EasyMocap [39] | desktop/GPU | Project Registration License v1.0 (organizational use must be registered; recipients must register too) | SMPL-family body models (not re-verified) | Not recommended | Not checked | GPU | Research |
| CasCalib / "Human pose as calibration pattern" [40][41] | either | CasCalib repo has no license; Takahashi 2018 is a paper | n/a | No for CasCalib code. The ideas can be implemented from the papers | No numbers extracted (unsourced) | Unsourced | Research |

Notes.

- **OpenCap DLT.** The best baseline for the core math. It slots into our existing 4x4 normal-matrix solver by summing two rows per camera. Weighting must be chosen explicitly: OpenCap weights rows by conf, so the normal matrix carries conf squared [5]. Our two-view code uses sqrt(conf) rows, so the normal matrix carries conf. Section 5 picks one.
- **Pose2Sim.** Demo defaults: `reproj_error_threshold_triangulation = 15` px, `likelihood_threshold_triangulation = 0.3`, `min_cameras_for_triangulation = 2`, `interp_if_gap_smaller_than = 20`, and interpolation kind `linear` [11]. It triangulates with all cameras. While the minimum error is above the threshold, it removes one more camera and tries every combination of that size, stopping at the first size whose best subset is under the threshold [10]. `triangulation.py` contains a working left/right swap search, which defaults to off. The `handle_LR_swap` key sits in the `[pose]` section of the demo config, next to a "Not implemented yet" comment that no longer matches the code [10][11].
- **aniposelib.** `triangulate_ransac` is not MSAC. It calls `triangulate_possible`, which tries camera subsets of size at least `min_cams`, keeps the lowest mean reprojection error (starting from 200), and exits early below 0.5 px [14]. `bundle_adjust_iter` and `bundle_adjust` refine all cameras from 2D correspondences, which can be body keypoints. `triangulate_optim` adds constant segment-length constraints [14]. It depends on opencv-contrib, numba and jax, not PyTorch [15]. We port the methods, not the library.
- **PoseLib.** Every phone already logs gravity in camera coordinates. Upright solvers assume rotation about the y axis [24], so after rotating each camera's bearings into a gravity-aligned frame, the relative pose has one rotational degree of freedom and needs 3 point pairs instead of 5 or 8. Fewer points per hypothesis means fewer RANSAC iterations for a given outlier rate. It also ships LO-RANSAC with reprojection and Sampson refinement [24]. This covers the replacement for our 8-point solver with one small C++/Eigen dependency. Whether gravity error from the phone's IMU is small enough for this to beat a 5-point solver on body keypoints is unmeasured.
- **Ceres.** Refines all N extrinsics jointly, which pairwise chaining cannot do. The Android build needs NDK r20 or later and C++17 [18]. SuiteSparse must stay off to avoid GPL [18]. A pure-Kotlin Levenberg-Marquardt is the alternative if NDK cost is not wanted.
- **Time.** The 250 microsecond figure covers libsoftwaresync's whole method, including phase alignment, on Pixel 2/3/4 [19][20]. The SNTP part runs over UDP with many cycles (`NUM_SNTP_CYCLES = 300` in its `SyncConstants.java` [19]). The README calls the SNTP error bound a "hard upper bound" with real error "an order of magnitude smaller" and gives no number [19]. RecSync is the better cross-OEM reference: its timestamping model was checked on 47 devices and it reports drift under 1.2 ms per minute for most of them [22]. Without phase alignment, 30 fps frames from two phones can be up to half a frame (16.7 ms) out of phase, so time-based interpolation is required, and interpolation error on fast motion will dominate clock error.
- **Transport.** NSD + TCP stays primary. Bandwidth is not a constraint: 404 B per frame per guest is about 12 KB/s at 30 fps (derived from the KC2V layout). For venues without usable Wi-Fi, the app-accessible path is `WifiManager.startLocalOnlyHotspot`: the callback gives the app the SSID and credentials, "communicating this information is up to the application", the network "will not have Internet access", and start can fail with `ERROR_INCOMPATIBLE_MODE` when the user is tethering [28]. Guests join with `WifiNetworkSpecifier` (API 29) [29]. Wi-Fi Aware is an option where `FEATURE_WIFI_AWARE` is present; Android 12+ allows multiple point-to-point links and reports free data paths via `getAvailableAwareResources()` [26]. Nearby Connections `P2P_STAR` is a ready-made 1-to-N transport [30][31], but it is closed source and needs Play services.
- **Not for code reuse.** FreeMoCap (AGPL-3.0), EasyMocap (registration license passed to recipients) and CasCalib (no license). Reading their designs is fine.

## 4. Recommendation (on-device / GCP cloud / hybrid) and why

**On-device.** Generalize the two-phone path into a rig of 1 hub + up to 4 guests (5 cameras, OpenCap's maximum). Guests send 2D landmarks live; the hub solves. No GCP compute.

Why:

1. **More cameras buy robustness, not accuracy.** OpenCap's own data: 3 cameras no better than 2, 5 cameras 29 mm against 32 mm, kinematics under 0.3 degrees better [1]. The value of N > 2 is that one blocked or lost view does not ruin a trial. That needs per-point camera exclusion and graceful camera loss. OpenCap production has neither per-point exclusion (both options default off [4]) nor mid-trial loss handling beyond dropping cameras that saw nobody [6].
2. **The math is small.** Per point, one 4x4 eigen-solve per camera subset. Bundle adjustment over a subsampled trial (for example 4 cameras, 200 frames, 17 keypoints: about 3,400 points, roughly 10,000 parameters) suits a sparse Schur solver. Phone timings must be measured.
3. **The network load is tiny.** About 12 KB/s per guest at 30 fps; no video leaves a phone.
4. **Software clock sync is shown on stock Android.** Sub-millisecond sync on unmodified phones is reported by libsoftwaresync and RecSync [19][22]. With it, sync no longer depends on the subject moving, and our cross-frame-rate drift goes away.
5. **A persisted rig calibration gives "same setup" without a checkerboard,** with an optional board path for users who want one.

**Cloud.** None for compute. Firestore holds metadata and the rig; Firebase Storage optionally holds the raw KC2V streams. Two optional later additions: (a) a browser controller on Firebase Hosting that writes a command document, which the hub turns into a LAN `START_AT`, so the LAN stays the timing authority; (b) a Cloud Run job that re-solves archived KC2V streams with the same solver compiled for the JVM, for weak hubs or solver upgrades. It cannot re-run 2D detection, because no video leaves the phones.

## 5. End-to-end design

### 5.1 Capture

1. **Pairing.** The hub mints `setupId` (UUID) and shows a QR: `kineticcap://join?v=2&setup=<id>&h=<ip>&p=<port>&k=<16-byte join token>`. In hotspot mode the QR also carries the LocalOnlyHotspot SSID and passphrase, because the app must deliver them itself [28]. Guests connect by address from the QR, so multicast-blocking networks still work; NSD remains for discovery when the QR has no address.
2. **Handshake.** Guest sends `HELLO(setupId, token, deviceIdHash, model, stream size, timestampSource, poseModel)`; hub answers `WELCOME(camIndex)`. A wrong token rejects that one client; the hub keeps listening. The accept loop runs until 4 guests, one coroutine per guest, with connect and read timeouts.
3. **Clock sync.** Per guest, a UDP ping socket (libsoftwaresync's method [19]), at least 300 exchanges at pairing, keep the minimum-RTT samples, and repeat at Stop to fit a linear drift (RecSync shows drift is real, under 1.2 ms per minute for most devices [22]). If TCP must be used, set `TCP_NODELAY`. Hold a high-performance or low-latency `WifiLock` during sync and recording (power-save effect on RTT is unsourced; measure it). Store `offsetNs`, `driftPpm` and `uncertaintyNs` per camera; this replaces the unused `clockOffsetGuestMinusHubNs`.
4. **Sensor timestamps.** Stamp each frame with `ImageProxy.imageInfo.timestamp` (ns) as `sensorTimeNs`. CameraX documents no time base for this value ("Details on the timestamp depend on the source providing the image") [32]; Camera2 documents `SENSOR_INFO_TIMESTAMP_SOURCE_REALTIME` for `SENSOR_TIMESTAMP` [33]. So verify per device at runtime: the gap `elapsedRealtimeNanos() - sensorTimeNs` at analyzer entry must be positive and small (tens of ms) and stable. Otherwise flag the camera `timestampApprox` and use the analyzer-entry time. Compute K from `getSensorToBufferTransformMatrix` (maps the active array to the buffer, CameraX 1.1.0+) [32] so crop is known.
5. **Take.** Hub mints `trialId` (UUID) and `takeSeq`, sends `START_AT(trialId, takeSeq, msgSeq, hubNs + 500 ms)` (libsoftwaresync uses a 500 ms future trigger [19]). Each phone records from the first frame whose sensor time, mapped to hub time, is at or after the start. Every control message is idempotent on `(trialId, takeSeq, msgSeq)`; a duplicate is a no-op, which removes the unguarded `READY_START` problem. Control is hub-driven; guests have no Record button during a rig take.
6. **Streaming.** Guests send KC2V v2 chunks every 0.5 s: header `(setupId, trialId, takeSeq, camIndex, deviceIdHash, timestampSource, offset, drift, K, distortion, poseModel)` once, then chunks with `seq` and CRC32. The hub ACKs the highest contiguous `seq`; the guest keeps a local ring until ACKed and resends gaps; duplicates are dropped. The decoder keeps v1.
7. **Stop.** `STOP_AT(hubNs)`. Guests flush, then send `COMMIT(frameCount, sha256(payload))`; the hub verifies. Second clock exchange gives drift.
8. **Camera loss.** A guest that stops ACKing for 3 s during recording is marked `left`, and the hub shows "Camera k left. Continuing with N-1 cameras." If at least 2 cameras remain at Stop, the trial is solved from them; otherwise every phone keeps its monocular take as today.

### 5.2 Compute (on the hub)

1. **Time map.** Map every stream into hub time with offset + drift, then resample by time (not frame index) onto the hub's frame times. Interpolate landmarks linearly between neighbouring frames; mark a sample missing if either neighbour is missing.
2. **Lag refine.** Per guest, velocity cross-correlation restricted to plus or minus 1.5 frames around the clock estimate with a Gaussian prior (OpenCap's prior idea [6]), then a sub-frame search that minimizes reprojection error. If the camera is `timestampApprox` or clock sync failed, widen to plus or minus 2 s and ask the user for an arm raise.
3. **Rig calibration.** Each trial is pinned to the rig version it was first solved with. If no valid rig exists: pairwise robust relative pose of each guest against the hub, or against the camera with the most overlap (PoseLib upright 3-point LO-RANSAC [24], or OpenCV `findEssentialMat` RANSAC + `recoverPose` [16]); chain into a camera graph; refine with bundle adjustment (Ceres via NDK with SuiteSparse off [18], or Kotlin LM) using Huber loss, confidence weights, a gravity prior per camera, and a constant-bone-length prior (aniposelib's segment-length idea [14]). Scale from subject height, as now. A late-joining camera is added with `solvePnPRansac` against the current 3D points [16].
4. **Validity and move detection.** Primary test: median normalized reprojection error of the new trial under the existing rig. Gravity change above 2 degrees on any camera is only an early warning, because gravity cannot see a yaw-only turn or a sideways nudge. If the test fails, recalibrate from this trial and tell the user which camera moved (the one with the largest residual).
5. **Triangulation.** Weighted N-view DLT. Decision on weighting: rows weighted by conf (conf squared in the normal matrix), as in OpenCap [5], so results can be compared with OpenCap's math. Per-model confidence thresholds (MediaPipe visibility and RTMPose scores are on different scales), starting at 0.3 for RTMPose (Pose2Sim's value [11]) and calibrated for MediaPipe. Require at least 2 cameras above threshold.
6. **Exclusion.** If N >= 3 and normalized reprojection error exceeds the threshold, try subsets by removing 1 camera, then 2, down to 2 cameras, stopping at the first size whose best subset passes (Pose2Sim's order [10]). Cap the search at 26 subsets (N=5 worst case) and profile. A 2-camera subset must also pass a plausibility check, because two-view reprojection only measures distance from the epipolar line and a left/right swap can pass it: bone length within 15 percent of the subject's median for that segment, and velocity under a per-joint bound. Record per point the camera mask and the error.
7. **Normalized thresholds.** Express pixel thresholds relative to the long image side: threshold_px = base_px * longSide / 1280. Bases: 15 px exclusion (Pose2Sim default [11]), 8 px median for rig validity. These are starting values to tune on real data.
8. **Gap fill.** PCHIP for internal gaps of 1 to fps/5 - 1 frames (OpenCap's rule [4]). Leading, trailing and longer gaps stay missing with a per-landmark mask. Never write NaN to JSON. Replace `sanitizeNonFiniteForKinematics` with mask-aware kinematics: an angle whose input landmark is missing is itself missing.
9. **Downstream.** Augmenter, angles and exports as today, producing a `CaptureSession` with `id = trialId` and `Reconstruction.Multiview(nCams)`.
10. Fix the SVD typo at `MultiviewLinearAlgebra.kt:400` in any case, then replace the hand-written essential solver.

### 5.3 Storage (Firebase, GCS)

- `users/{uid}/sessions/{trialId}`: metadata only. New fields: `reconstruction = "multiview"`, `nCams`, `cameras[{camIndex, model, fps, lagMs, clockUncertaintyMs, medianReprojPx, framesUsedPct, timestampApprox}]`, `setupId`, `calibDocId` (the calibration the trial was solved with), `rigVersion` (display only), `solverVersion`, `inputsHash`, `solveSeq`, `schemaVersion`, `updatedAt` (serverTimestamp, display only). As in [06](06-camera-calibration.md) §5, the session JSON also embeds the camera blocks it used, so a trial stays self-contained.
- `users/{uid}/rigCalibrations/{calibDocId}`: one immutable record per solve of the rig, in the [06](06-camera-calibration.md) §5 schema, with per camIndex intrinsics, extrinsics, gravity at calibration, median reprojection, `createdFromTrialId`, `setupId` and `contentHash`. `calibDocId = hex(SHA-256(solverVersion | sorted per-camera payload hashes of the calibrating trial))[0..32]`, so re-running the same solve writes the same document. Create-only; an update is allowed only as an identical replay (`request.resource.data == resource.data`, README §4.2 item 11). A recalibration creates a new record and never rewrites the one past trials reference. Far under the 1 MiB document limit [35].
- `users/{uid}/rigs/{setupId}`: a small mutable pointer `{currentCalibId, rigVersion, rev, editId, serverUpdatedAt, schemaVersion}`, ordered by the README D2 rule (`rev == resource.rev + 1`, or an exact replay with equal `editId`). It says which calibration the next trial of this setup uses; it holds no calibration data.
- Optional Storage: `users/{uid}/trials/{trialId}/cam{k}.kc2v`, deterministic path. Persist the resumable `uploadSessionUri`; sessions last one week [34]. Store sha256 in object metadata and skip the upload when the existing object matches (custom metadata is not covered by the page cited [34]; check the Storage metadata docs before building).
- Optional controller: `users/{uid}/rigControl/{setupId}` with `{command, commandSeq, issuedBy}`; the hub acts only on `commandSeq` greater than the last seen.
- Guests write nothing to Firestore for a rig trial. Fix the back-fill: persist a `localOnly` flag in the session file and have `loadAllSessions` skip such sessions.

### 5.4 Idempotence

- **Ids minted once and carried end to end.** `setupId` per pairing, `trialId` per take, `msgSeq` per control message, `seq` per chunk, sha256 per committed camera stream.
- **Pure solve.** `inputsHash = sha256(solverVersion || sorted per-camera payload hashes || calibDocId)`. Re-running the solve on the same inputs yields the same session id. RANSAC uses a fixed seed and fixed iteration counts, and all sorts are stable, so the hub reproduces its own outputs. The hash covers inputs, not outputs, because floating-point results may differ across devices or a JVM.
- **Ordering, not "differs".** Every solve of a trial gets `solveSeq`, a per-trial counter incremented locally on the hub and stored in the session file. A write is accepted only if `solveSeq` is greater than the stored value. This is enforced in Firestore security rules (`request.resource.data.solveSeq > resource.data.solveSeq`, or no existing doc), so offline-queued `set()` calls are guarded on the server too. Transactions are not used for this, because "Transactions will fail when the client is offline" [36]. Within one `solveSeq`, a retry with identical content is harmless.
- **Calibrations are content-addressed; only the pointer moves.** Each solve of the rig is an immutable `rigCalibrations/{calibDocId}` record; a retried write is an identical replay. `rigVersion` is a per-setup counter on the hub, stored only in the `rigs/{setupId}` pointer and advanced together with `currentCalibId` under the D2 `rev` rule. Only the hub that created the setup writes the pointer.
- **Outbox.** One row per `(kind, entityId)`; a newer `solveSeq` replaces the queued payload. A crash mid-sync re-sends the same doc and creates no duplicate.
- **Clocks.** `updatedAtEpochMs` from device wall clocks is not used for ordering. Display uses serverTimestamp.
- **Pinned rig.** A trial references its `calibDocId`, not the `setupId`. A re-solve uses the trial's pinned `calibDocId` unless the user asks to recalibrate; then a new `rigCalibrations` record is written, the trial's `calibDocId` and `solveSeq` change, and the `rigs/{setupId}` pointer advances, all visibly. Older trials keep pointing at the record they were solved with.

### 5.5 UI

- Rig mode `MULTI_PHONE` replaces `TWO_PHONES`; a two-camera rig is one case of it.
- Hub Record screen: one row per camera with model, fps, clock uncertainty, timestamp source, stage, last ACKed chunk.
- After a solved trial: "New trial, same setup" keeps the pairing and rig and mints a new `trialId`; Reset is no longer needed.
- Trial detail: per camera lag in ms and median reprojection error; per frame and landmark "triangulated from k cameras", "filled", or "missing".

### 5.6 Export

TRC, MOT, CSV, JSON, BVH and GLB as today, with gaps written as empty (TRC/CSV) or null (JSON), never NaN. JSON export includes the per-camera calibration and the per-point camera mask.

### 5.7 Latency budget (targets, not measurements; profile on a mid-range phone)

| Step | Target |
|---|---|
| QR scan to "connected" per guest, shared LAN | < 5 s |
| Clock sync, 300 UDP exchanges per guest | < 2 s at pairing, again at Stop |
| Start skew after START_AT | first frame within 1 frame period; post-hoc alignment from sensor time, target <= 2 ms residual |
| Live stream per guest | about 12 KB/s at 30 fps; final flush < 1 s |
| Time map + lag refine, 60 s, 4 cameras, 30 fps | < 0.5 s |
| Triangulation, 1,800 x 33 points, common case 1 subset | < 2 s; worst case up to 26 subsets per point at N=5, about 1.5 million 4x4 solves, must be profiled |
| Bundle adjustment, only when recalibrating | < 5 s |
| Stop to trial in Sessions | < 10 s with reused rig, < 15 s with recalibration |
| Firestore metadata write | < 2 s online, otherwise queued |

For comparison, OpenCap needs about 2 minutes server-side for kinematics, plus upload [1].

## 6. Acceptance behaviors

Each is checked by driving the app on real phones and reading what the app shows or writes (session JSON, the debug log, or a REST read of Firestore).

1. With 3 phones on one Wi-Fi network, after both guests scan the hub's QR, the hub's Record screen lists Camera 1 and Camera 2 with model, fps and clock uncertainty, each row within 5 s of its scan, and the debug log shows a clock uncertainty under 2 ms per guest.
2. On a network with multicast blocked, or with the hub on LocalOnlyHotspot and the QR carrying the SSID and passphrase, a guest that scans the QR connects without NSD.
3. One tap on Record on the hub starts all three phones. The session JSON records, per camera, `START_AT` and the hub-time of its first frame, and every difference is less than one frame period. Guests show no Record button during a rig take.
4. Tapping Stop on a 60 s take makes the fused trial appear in Sessions within 10 s, labelled "3 cameras", with each camera's lag in ms and median reprojection error in px on the detail screen.
5. A take with one phone at 30 fps and one at 24 fps solves, and the session JSON shows a residual lag from end-of-take velocity correlation under one frame for every camera.
6. A take of a person standing still solves without a sync prompt when every camera's timestamp source passes the runtime check, and the detail screen shows "timestamp: sensor" for each camera.
7. Covering one of three cameras for 2 s mid-take leaves leg landmarks present for those frames, and the detail view marks them "triangulated from 2 cameras".
8. Force-stopping the app on one guest mid-take shows "Camera 2 left. Continuing with 2 cameras" on the hub, and after Stop a 2-camera trial appears in Sessions.
9. "New trial, same setup" starts the next take without re-pairing or a calibration step, and the new session's `calibDocId` and `rigVersion` equal the previous one's.
10. Rotating one camera about the vertical axis between takes (yaw only, gravity unchanged) shows "Camera 1 moved. Recalibrating from this trial", the trial solves with a new `calibDocId`, `rigVersion` increments, and a REST read shows the previous `rigCalibrations` record unchanged and still referenced by the earlier trials. In a test build, injecting a 3-degree gravity offset on one camera shows the early warning before recording.
11. Pressing Re-solve twice, or killing the hub during upload and reopening it, leaves exactly one entry for that trial in Sessions on a second signed-in device, and a REST read of `users/{uid}/sessions/{trialId}` returns one doc whose `solveSeq` matches the hub's latest solve.
12. Writing a session doc with a lower `solveSeq` than the stored one (from a test build with a stale outbox row) is rejected by security rules, and the stored doc is unchanged.
13. Guest phones show their local takes but never upload them: after a guest restarts the app, its outbox count stays 0, and the second signed-in device shows only the hub's fused trial.
14. Replay and the JSON, TRC and CSV exports of a rig trial contain no "NaN"; missing points are empty or null, and joint angles that depend on a missing landmark are also empty.

## 7. How this beats OpenCap

1. **Results on the phone in about 10 s (target), offline.** OpenCap: about 2 minutes server-side for kinematics, plus video upload [1].
2. **No video leaves a phone.** Guests send about 12 KB/s of 2D landmarks.
3. **Sync from clocks, not motion.** Sensor timestamps plus SNTP-style clock sync; motion correlation is only a refinement. OpenCap relies on keypoint correlation [6], which needs the subject to move.
4. **Per-point camera exclusion and continuing after a camera drops mid-take.** OpenCap production triangulates every point with all cameras [4] and drops only cameras that saw nobody [6].
5. **No checkerboard required.** The rig calibrates from body keypoints, is stored, and is reused with move detection. OpenCap needs a checkerboard [1]. A board path stays available.
6. **Android, mixed models and mixed frame rates.** OpenCap capture is iOS-only [1].
7. **Ordered, idempotent cloud records,** enforced by security rules, so retries and stale queued writes never duplicate or overwrite.
8. **Explicit gap masks** instead of zeros, with the same PCHIP rule as OpenCap.

Accuracy above OpenCap is not claimed. OpenCap shows more cameras barely improve accuracy [1], and our intrinsics and board-free extrinsics are unvalidated. The win is speed, robustness, privacy and setup effort until a marker-based comparison exists.

## 8. Risks and open questions

Risks:

- **Board-free calibration accuracy is unvalidated.** Pose2Sim's synthetic study shows 2 px calibration error (about 1 cm) already costs 0.35 to 0.50 degrees [13]. Mitigation: optional ChArUco/checkerboard path (OpenCV [16], Caliscope as reference [25]) and per-camera reprojection shown to the user.
- **Intrinsics are approximate today.** An fx error corrupts relative pose and BA. Depends on the camera-intrinsics topic.
- **The SVD typo** at `MultiviewLinearAlgebra.kt:400` already corrupts the two-phone pose; anything built on that solver inherits it.
- **Sensor timestamp base** is not documented by CameraX [32]. The runtime check may fail on some devices; the share is unknown.
- **Cross-OEM clock behaviour.** libsoftwaresync was tested on Pixel 2/3/4 only [19]. RecSync covers 47 devices for timestamping and drift [22], but not our network conditions.
- **Phase offset.** Without phase alignment, time interpolation error on fast movements dominates.
- **Client-isolated venue Wi-Fi** blocks TCP between phones. LocalOnlyHotspot is the fallback, but it has no internet [28] (sync waits in the outbox), may fail while the user is tethering [28], and may disable Wi-Fi Aware on the same device [26].
- **Hub load.** The hub runs its own camera, pose model and the solve. BA time and thermals are unmeasured.
- **Left/right swaps** in side views. The 2-camera plausibility check is our own heuristic and untested.
- **Exclusion cost** at N=5 worst case.
- **Licenses.** Do not copy FreeMoCap, EasyMocap or CasCalib code. Ship notices for opencap-core (Apache-2.0), smidm/camera.py (MIT), Pose2Sim (BSD-3), aniposelib (BSD-2), OpenCV (Apache-2.0), PoseLib (BSD-3), Ceres (BSD-3-style), Eigen (MPL-2.0) and Abseil (Apache-2.0), for whichever are used. Keep Ceres SuiteSparse off.
- **UX.** More phones means more mounts, batteries and pairing steps. Two cameras suffice for most tasks per OpenCap [1], so N > 2 stays optional.

Open questions:

1. Accuracy of board-free BA against a board and against markers on real Android captures.
2. Share of target devices that pass the sensor-timestamp check (log it in the app).
3. Measured clock uncertainty and drift between two OEMs on a home AP versus LocalOnlyHotspot, with and without a WifiLock.
4. Ceres via NDK versus Kotlin LM: APK size and solve time.
5. Does PoseLib's upright 3-point solver beat 5-point on body keypoints with real phone gravity noise?
6. Should a non-camera device (tablet) be allowed as hub, like OpenCap's laptop role?
7. Is the browser controller worth building now?
8. Does Wi-Fi Aware give 4 concurrent data paths on typical hardware (`getAvailableAwareResources`) [26]?
9. Should guest takes ever be archived for later re-solve, given storage cost and privacy?
10. Swap repair: Pose2Sim-style search or temporal tracking?
11. Does `WifiNetworkSpecifier` show a user confirmation dialog on each join (unsourced here), and how does that affect the join time target?

## 9. Verification notes

Refuted or corrected:

- "aniposelib `triangulate_ransac` does MSAC on camera pairs with tau = 10 px": refuted. It is an exhaustive subset search keeping the lowest mean reprojection error, early exit below 0.5 px [14]. Fixed in section 3.
- "aniposelib depends on PyTorch": refuted. It depends on jax, numba and opencv-contrib [15].
- "Pose2Sim `handle_LR_swap` is not implemented": corrected. The key is in `[pose]`, the comment is stale, and `triangulation.py` has a working swap search defaulting off [10][11].
- Pose2Sim's default interpolation is linear, not PCHIP [11].
- OpenCap's camera drop rule is empty keypoints or mean confidence <= 0.01, looser than "all-zero confidence" [6].
- OpenCap's PCHIP fills only internal gaps strictly shorter than fps/5 [4].
- Pose2Sim Part 1's 2 px error corresponds to about 1 cm, and its reference is 8 virtual cameras, not markers [13].
- Ceres must keep SuiteSparse off to avoid GPL; Eigen and Abseil notices are also needed [18].
- Porting OpenCap's N-view DLT carries the MIT notice of smidm/camera.py as well as Apache-2.0 [5][9].
- The plan's Firestore guard ("write if hash differs or stored timestamp is older") was not ordered. Replaced by a rules-enforced monotonic `solveSeq` (section 5.4).
- Transactions for the precondition and for `calibrationVersion` fail offline [36]. Replaced by locally minted counters with rules-enforced checks.
- `updatedAtEpochMs` from device clocks was used for ordering. Replaced by `solveSeq`; serverTimestamp for display only.
- Re-solves could silently pick up a newer rig. Trials are now pinned to a rig version.
- Gravity-only move detection missed yaw and translation. Reprojection on the new trial is now the primary test, and acceptance behavior 10 covers a yaw-only move.
- Clock sync over TCP with 32 samples replaced by UDP with at least 300 exchanges, matching libsoftwaresync [19], plus a WifiLock.
- Pixel thresholds are now normalized by image size, and confidence weighting is stated explicitly (conf on rows, as OpenCap).
- Subjective or unobservable acceptance checks (a clap lining up, red indicators within 0.5 s on three screens, the Firestore console) were replaced with values recorded in session JSON or read over REST.
- Found while re-reading code for this file: `sanitizeNonFiniteForKinematics` feeds fabricated hip-midpoint positions into angles and markers when a landmark is missing (`MultiviewTriangulator.kt:555-557, 733-750`). Section 5.2 step 8 replaces it.

Unsupported, and how handled:

- "OpenCap asks for a hand punch on static or treadmill tasks": the code has hand-punch detectors [6], but no source checked states when users are asked. Now stated as unsourced.
- "Clock sync alone reaches under 250 microseconds": the figure is for the full method with phase alignment on Pixels [19][20]. The claim is narrowed, and RecSync's cross-device results [22] are cited instead.
- "CameraX `ImageInfo.getTimestamp()` shares the `elapsedRealtimeNanos` base under REALTIME": not documented [32]. Replaced by a runtime check per device.
- "sha256 in Storage custom metadata": not covered by the cited page [34]; flagged in section 5.3.
- Pose2Sim Part 2 figures (3.0 / 4.1 / 4.0 degrees) rest on the abstract of [12]; the full MDPI page did not render for the reviewer.
- Missed options added after review: PoseLib [24], RecSync-android [21][22], Twist-n-Sync [23], Nearby Connections [30][31], Caliscope [25], and LocalOnlyHotspot + `WifiNetworkSpecifier`, now sourced from the Android reference [28][29].

## Sources

1. Uhlrich et al., "OpenCap: Human movement dynamics from smartphone videos", PLOS Computational Biology 2023. https://journals.plos.org/ploscompbiol/article?id=10.1371/journal.pcbi.1011462
2. opencap-core, defaultSessionMetadata.yaml. https://github.com/opencap-org/opencap-core/blob/main/defaultSessionMetadata.yaml
3. opencap-core, main.py. https://github.com/opencap-org/opencap-core/blob/main/main.py
4. opencap-core, utilsChecker.py. https://github.com/opencap-org/opencap-core/blob/main/utilsChecker.py
5. opencap-core, utilsCameraPy3.py. https://github.com/opencap-org/opencap-core/blob/main/utilsCameraPy3.py
6. opencap-core, utilsSync.py. https://github.com/opencap-org/opencap-core/blob/main/utilsSync.py
7. opencap-core, utilsServer.py. https://github.com/opencap-org/opencap-core/blob/main/utilsServer.py
8. opencap-viewer, Session.vue. https://github.com/opencap-org/opencap-viewer/blob/main/src/components/pages/Session.vue
9. smidm/camera.py, LICENSE (MIT). https://github.com/smidm/camera.py
10. Pose2Sim, triangulation.py. https://github.com/perfanalytics/pose2sim/blob/main/Pose2Sim/triangulation.py
11. Pose2Sim, Demo_SinglePerson/Config.toml. https://github.com/perfanalytics/pose2sim/blob/main/Pose2Sim/Demo_SinglePerson/Config.toml
12. Pagnon et al., "Pose2Sim ... Part 2: Accuracy", Sensors 22(7):2712, 2022. https://www.mdpi.com/1424-8220/22/7/2712
13. Pagnon et al., "Pose2Sim ... Part 1: Robustness", Sensors 2021. https://pmc.ncbi.nlm.nih.gov/articles/PMC8512754
14. aniposelib, cameras.py. https://github.com/lambdaloop/aniposelib/blob/master/aniposelib/cameras.py
15. aniposelib, setup.py. https://github.com/lambdaloop/aniposelib/blob/master/setup.py
16. OpenCV. https://github.com/opencv/opencv
17. Ceres Solver, LICENSE. https://github.com/ceres-solver/ceres-solver/blob/master/LICENSE
18. Ceres Solver, installation.rst. https://github.com/ceres-solver/ceres-solver/blob/master/docs/source/installation.rst
19. google-research/libsoftwaresync (README, SyncConstants.java). https://github.com/google-research/libsoftwaresync
20. Ansari et al., "Wireless Software Synchronization of Multiple Distributed Cameras", ICCP 2019. https://arxiv.org/abs/1812.09366
21. RecSync-android. https://github.com/MobileRoboticsSkoltech/RecSync-android
22. Akhmetyanov et al., "Sub-millisecond Video Synchronization of Multiple Android Smartphones", 2021. https://arxiv.org/abs/2107.00987
23. Twist-n-Sync. https://github.com/MobileRoboticsSkoltech/twist-n-sync
24. PoseLib (README). https://github.com/PoseLib/PoseLib
25. Caliscope. https://github.com/mprib/caliscope
26. Android Developers, Wi-Fi Aware overview. https://developer.android.com/develop/connectivity/wifi/wifi-aware
27. Android Developers, Wi-Fi Direct (P2P) overview. https://developer.android.com/develop/connectivity/wifi/wifip2p
28. Android API reference, WifiManager (startLocalOnlyHotspot). https://developer.android.com/reference/android/net/wifi/WifiManager
29. Android API reference, WifiNetworkSpecifier. https://developer.android.com/reference/android/net/wifi/WifiNetworkSpecifier
30. Google Nearby Connections, Strategy reference. https://developers.google.com/android/reference/com/google/android/gms/nearby/connection/Strategy
31. Google Nearby Connections, strategies. https://developers.google.com/nearby/connections/strategies
32. AndroidX CameraX, ImageInfo reference. https://developer.android.com/reference/androidx/camera/core/ImageInfo
33. Android API reference, CameraCharacteristics (SENSOR_INFO_TIMESTAMP_SOURCE). https://developer.android.com/reference/android/hardware/camera2/CameraCharacteristics
34. Firebase, Upload files with Cloud Storage on Android. https://firebase.google.com/docs/storage/android/upload-files
35. Firebase, Firestore usage and limits. https://firebase.google.com/docs/firestore/quotas
36. Firebase, Firestore transactions and batched writes. https://firebase.google.com/docs/firestore/manage-data/transactions
37. FreeMoCap. https://github.com/freemocap/freemocap
38. skellycam. https://github.com/freemocap/skellycam
39. EasyMocap, LICENSE. https://github.com/zju3dv/EasyMocap/blob/master/LICENSE
40. Tang et al., CasCalib, FG 2024. https://arxiv.org/abs/2405.06845
41. Takahashi et al., "Human Pose as Calibration Pattern", CVPR Workshops 2018. https://openaccess.thecvf.com/content_cvpr_2018_workshops/w34/html/Takahashi_Human_Pose_As_CVPR_2018_paper.html
