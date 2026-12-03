# Real-time capture quality control and guided setup

Status: partial. Date: 2026-12-03. Part of the OpenCap parity research (see README.md in this folder).

## Shipped

These checks from this spec are in the app. Each one is a warning, except the five-minute stop and the one-second pre-roll. None of them starts another pose model. The verdict is stored on the existing session as `qcStatus` (`PASS` or `WARN`) and `qcReasons`, both inside the payload and as fields on `users/{uid}/sessions/{sessionId}`.

| Check | Status | What shipped |
|---|---|---|
| Static camera, gyroscope slice | Completed | Record shows "Camera still.", "Hold the phone still.", or "Camera still. Gravity only." A turn of about 2° in one second is saved as "Camera moved". A two-phone solve stops when either phone moved. |
| Framing, feet only | Completed | Record shows "Feet out of view." when the ankles or heels leave a 3% margin and a shoulder or hip is visible. An empty preview stays quiet. A take is marked when at least a tenth of its posed frames lose the feet. |
| Framing, head only | Completed | Record shows "Head out of view." when the nose leaves that same margin, or the nose is not confident while the torso is visible. A take is marked on the same tenth-of-frames rule. |
| Thermal forecast | Completed | Record shows "Device hot. Expect a lower frame rate." when the thermal forecast is at least 0.85, or the device is already severe. The forecast is read every five seconds. A hot take is saved as "Device hot". |
| Light | Completed | Record shows "Too dark." when the light sensor is under 20 lux. The sensor reports on change. A take is marked when at least a tenth of those readings are dim. The reason is "Too dark". |
| Frame rate | Completed | Record shows "Low frame rate." when the live rate is at least 1 and below 15 fps. A saved take under 15 fps is marked "Low frame rate". |
| Time limit | Completed | A recording stops at 5 minutes. The banner says "Time limit reached, trial saved." The session reason is "Time limit reached". |
| Framing, shoulders | Completed | "Shoulders out of view." when either shoulder leaves the 3% margin while a hip is visible. Saved when at least a tenth of the posed frames do this. |
| Framing, knees | Completed | "Knees out of view." on the same rule for either knee. |
| Distance, too far | Completed | "Step closer." when the nose and both ankles are inside the frame and the body spans less than 40% of the picture. |
| Distance, too close | Completed | "Step back." when that span is more than 90% of the picture. |
| Occlusion, one leg | Completed | "Leg blocked." when one knee is not confident and the other knee is. |
| Phone roll | Completed | "Level the phone." when the roll passes 20°. The saved reason is "Phone tilted". |
| Phone pitch | Completed | "Aim at the person." when the pitch passes 60°. The saved reason is "Camera aimed away". |
| Frame gap | Completed | "Frame gap." when two pose frames are more than 250 ms apart. The largest gap in the take is saved. |
| Pre-roll | Completed | A single-phone take keeps the last one second of pose frames from before Record was pressed. |
| Ready | Completed | "Ready." appears after the live warnings have all been clear for one second while a person is in frame. It is not saved. |
| Foot index | Completed | A confident toe outside the 3% margin counts as feet out of view. A missing toe does not. |
| Neutral pose | Completed | Record says "Calibrate neutral." until a neutral pose is saved, and the session reason is "Neutral pose not calibrated". The approval photo is not built. |

Not built from this spec, on purpose: the image motion check, blur and sharpness, multiple people, the 30–45° view around the person, the neutral approval photo, and a merged two-phone quality report. Image motion, blur, and a second person model would spend battery. The around-the-person angle is not in the gravity vector. See `docs/research/STATUS.md`.

Scope: checking, before and during a trial, that the camera is static, the whole body is in frame and not occluded, the view angle and distance are inside OpenCap's guidance, the light is adequate, only one person is in the foreground, the frame rate holds and the time limit is enforced. Also neutral-pose verification with an approval image, and guided setup. Out of scope here: depth capture (OpenCap's LiDAR toggle, see "Missed options" in section 3), video recording (08-session-video.md) and pose model choice (07-pose-models.md).

## 1. What OpenCap does

OpenCap's automated quality control runs on the server after upload. Everything else is advice text on its website.

**Static camera (Monocular only, server side).** `detect_static_camera()` returns a `CameraMotionCheckResult` with `is_static`, `reason`, counts of sampled, checked, valid and moving frame pairs, maximum and median translation (px), maximum and median rotation (deg) and maximum scale delta [1]. A moving camera makes the API return HTTP 422 "Moving camera detected" with the user message "We currently only support static-camera recordings..." [2]. The check is on by default (`ENABLE_STATIC_CAMERA_CHECK` true). If the check itself throws, the API logs a warning and continues processing, and the check also passes clips it cannot judge (too short, too few features) [1][2]. How it works [1]:

- It samples `ceil(duration / 0.75 s)` frame pairs, clipped to 2..6.
- Frames are downscaled to 320 px wide, converted to grayscale and blurred with a 5x5 Gaussian.
- Up to 250 Shi-Tomasi corners are picked inside a mask covering the outer 20% border. They are tracked with pyramidal Lucas-Kanade (21x21 window, `maxLevel=3`, which in OpenCV means 4 pyramid levels, 0..3).
- A RANSAC partial-affine (similarity) transform is fitted (`estimateAffinePartial2D`, 2.5 px reprojection threshold, 2000 iterations). At least 14 tracked points and 14 inliers are required.
- A pair counts as moving above 3.5 px translation, 0.8 deg rotation or 0.010 scale change. If the border mask fails, it falls back to the full frame with 6.0 px, 1.5 deg and 0.015.
- "Strong" motion is 2.5x the threshold (2x for scale). The clip is judged non-static if any pair shows strong motion, or if the moving pairs reach `max(2, ceil(50% of valid pairs))`.

The file has a single commit ("Sync", 2026-11-12) and no tests or validation data in the repo [43]. The repository is PolyForm Noncommercial 1.0.0 [3].

**Neutral pose.** The web app's Neutral page lists rules: "Upright standing posture with feet pointing forward", "Straight back and no bending or rotation at the hips, knees, or ankles", "The subject should stand still", "Nothing in the way of cameras view" [9]. It also offers an "Any pose" scaling setup [9]. On the server, `getScaleTimeRange` looks for a still window in the 3D markers after triangulation and marker augmentation. Positions are taken relative to the midHip root, and every marker's range must stay under a threshold. The window shrinks in 0.1 s steps down to a minimum of 0.1 s [6]. `main.py` starts the threshold at 3 mm and raises it 1 mm at a time up to 15 mm [5]. If nothing qualifies, the trial fails with "could not detect a static phase..." [6]. The 1 s starting window length was not re-verified line by line. The server then takes one frame per camera at the start of the still window (`popNeutralPoseImages`, `main.py`) and posts it with tag `neutral-img`. Calibration images are posted with tag `calibration-img` [4][5]. opencap-core is Apache-2.0 [8].

**Neutral approval image is vestigial in today's web UI.** In the current viewer, `Neutral.vue` declares `imgs: null` and never assigns it. When the status is `done` it routes straight on, and it polls `/sessions/{id}/neutral_img/` with a 1 s `setTimeout` [9]. `ApproveImage.vue` last changed on 2023-01-20 [12]. That no other file references it rests on a GitHub code search that the reviewer did not repeat.

**Multiple people.** opencap-core's `getLargestBoundingBox` keeps the person with the largest box who also has at least 10 keypoints above 0.4 confidence, a mean foot confidence of at least 0.5 and a mean confidence above 0.6. It never warns [7]. Monocular maps WHAM errors to "Multiple people appear in the video" [2]. The best-practice text says not to have two people in the foreground, and that people in the distant background are fine [14].

**View angle, distance, lighting, framing: advice only** [14]:
- Monocular: "30-45 deg from front of the participant. Pure frontal and pure sagittal views work poorly". For walking, "closer to 30 deg". "Results degrade when the camera is too sagittal (e.g., 60 deg+)".
- Two-camera: "30-45 deg off of the line facing forward", with 40-90 deg separation between cameras. Checkerboard within +/-60 deg of perpendicular. The troubleshooting text includes "Camera angles too close together".
- Participant "less than 5 meters from the camera".
- "Use normal lighting conditions (avoid harsh shadows or very dim environments)".
- "Ensure the entire person stays in frame".
- "Start recording at least 1s before the participant begins the movement".

The OpenCap Monocular paper is arXiv 2603.24733 [15]. The claim that it validated only a 45 deg anterolateral view was not re-verified in review. Treat it as unverified.

**Frame rate and time limits.** The settings offer "60fps (max recording time: 60s, default)", "120fps (max recording time: 30s)" and 240 fps (15 s) [9]. The Monocular API rejects clips over `MONO_MAX_VIDEO_DURATION_SEC=300` or `MONO_MAX_VIDEO_FRAMES=18000` and downsamples to `MONO_TARGET_FPS=60` [2].

**Guided setup.** The viewer has the routes `/device-check`, `/recording-mode`, `/:id/connect-devices`, `/:id/calibration` and `/:id/neutral`, with example images [13]. `/device-check` only asks "Are you on the device you'll use to record?". It is not a hardware check [11].

**Depth capture.** `Neutral.vue` has a staff-gated "Use LiDAR during recording" toggle (iPhone 12 Pro and later), a frame-rate lock (`lidarMaxFramerate` 60) and a switch cooldown [9]. This belongs to a depth topic, not this one.

**Latency.** All automated checks are post hoc. The camera check runs before WHAM. The neutral check runs only after pose estimation, triangulation, augmentation and scaling. The viewer polls once a second [9]. No end-to-end time is published: unsourced. The iOS capture app is not open source, so whether it runs any live check cannot be verified.

**Accuracy.** No false-reject or false-accept rate is published for any OpenCap check: unsourced.

## 2. What KineticCap does today (with path:line refs)

Line numbers are from the tree on 2026-12-03. Another session is editing the repo, so they may drift.

- **Static camera.** At stop, the recording compares the start and stop gravity vectors and flags the trial if the angle exceeds 5 deg (`app/src/main/java/com/kineticcap/mocap/ui/MocapViewModel.kt:566`). The two-phone solve does the same per phone (`app/src/main/java/com/kineticcap/mocap/multiview/MultiviewTriangulator.kt:324,328`). Gravity cannot see rotation about the vertical axis (pan), or a bump that returns to the start orientation. The sensor monitor registers `TYPE_GRAVITY` (falling back to the accelerometer) at `SENSOR_DELAY_UI` and never uses the gyroscope (`app/src/main/java/com/kineticcap/mocap/camera/DeviceSensorAndThermalMonitor.kt:39-42`).
- **Framing, occlusion, distance, view angle, lighting, multiple people.** No checks. MediaPipe runs with `setNumPoses(1)` and 0.45 thresholds (`app/src/main/java/com/kineticcap/mocap/ml/MediaPipePoseEngine.kt:160-167`). Per-landmark confidence is `min(visibility, presence)`, and the normalized coordinates are clamped to [-0.15, 1.15] (`MediaPipePoseEngine.kt:242-256`), so points outside the frame can still be detected. The RTMPose path uses a temporal person ROI and has no person detector (`app/src/main/java/com/kineticcap/mocap/ml/OnnxRtmPoseEngine.kt:58-59,189-192`).
- **Neutral pose.** `runGuidedNeutralCalibration` (`MocapViewModel.kt:679-745`) does the following:
  - If no neural engine is ready, it switches the animated Reference Twin to `T_POSE` and calibrates against it (`:684-686`).
  - It counts down 3 x 900 ms (`:687-690`), then takes 15 samples 35 ms apart (`:693-698`).
  - The only rejection is having fewer than 33 landmarks (`:708`, `:740`).
  - It has no stillness check and no posture check, and shows no approval image.
  - Neutral offsets are clamped and absorbed silently (`app/src/main/java/com/kineticcap/mocap/biomechanics/GravityAligner.kt:163-196`, clamp at `:189-191`).
- **Frame provenance.** `PoseFrame` has no source field (`app/src/main/java/com/kineticcap/mocap/domain/model/PoseModels.kt:136-144`), so Twin frames cannot be told apart from camera frames.
- **Frame rate.** The camera requests an AE target FPS range (`app/src/main/java/com/kineticcap/mocap/camera/CameraPoseController.kt:425-456`). The saved fps is frames/duration, clamped to 5..120 (`MocapViewModel.kt:498-525`). There is no dropped-frame or effective-fps verdict, even though the thermal guard can cut the inference rate.
- **Time limit.** None. `recordedBuffer` is an in-RAM `ArrayList<PoseFrame>(1800)` with no cap (`MocapViewModel.kt:111`). Trials under 5 frames are refused (`MocapViewModel.kt:498-525`).
- **Pre-roll.** A 3 s ring exists but feeds only two-phone trials (`MocapViewModel.kt:112,482-485`).
- **Record gate.** `toggleRecording` has no quality gate (`MocapViewModel.kt:440-474`).
- **Sync.**
  - `SessionSyncRecord` has no QC fields (`app/src/main/java/com/kineticcap/mocap/data/sync/SyncModels.kt:9-25`).
  - The gateway writes `set({payload: <json string>, updatedAtEpochMs})`, so nothing inside the payload can be queried (`app/src/main/java/com/kineticcap/mocap/data/sync/FirebaseSyncGateway.kt:149`).
  - The written `updatedAtEpochMs` is `entry.enqueuedAtEpochMs`, which the drainer sets to the entity's `record.updatedAtEpochMs` (`app/src/main/java/com/kineticcap/mocap/data/sync/OutboxDrainer.kt:23,38`). Drain order (`ORDER BY enqueuedAtEpochMs ASC, id ASC`, `app/src/main/java/com/kineticcap/mocap/data/sync/KineticDatabase.kt:82`) is therefore entity-time order.
  - Every enqueue mints a random UUID (`OutboxDrainer.kt:19,34`), so the same entity can be queued several times.
  - After a successful send, `removeOutbox(entry.id)` deletes the row by id alone (`OutboxDrainer.kt:57`).
  - `firebase/firestore.rules` checks ownership only.
- **Guided setup.** An 8-step tutorial overlay (TutorialCatalog revision 7).

## 3. Options compared

| Option | Runs where | Code license | Weights license | Play Store usable | Accuracy | Latency | Maturity |
|---|---|---|---|---|---|---|---|
| A. Gyroscope rotation guard (`TYPE_GYROSCOPE` short windows + `TYPE_GAME_ROTATION_VECTOR` long-term, gravity fallback) | on-device | Android API, own code | n/a | yes | Sees pan, tilt and roll. Blind to pure translation. False-reject rate unsourced | Sensor events at the requested period (100 Hz requested, under the 200 Hz cap [20]); detection below 50 ms plus our 250 ms debounce | Platform API |
| B. Image static check: clean-room border/background feature tracking + similarity fit (OpenCV LK + `estimateAffinePartial2D`, or pure Kotlin block matching) | on-device | OpenCV Apache-2.0 [21]; OpenCap's file is PolyForm NC [3], do not port | n/a | yes (own code or OpenCV) | Same signal as OpenCap's server check, including translation and zoom. Fails open on textureless scenes | Mobile timing unsourced; target 5 ms or less per pair at 2 Hz | OpenCV mature; Maven 4.9.0-5.1.0 [22] |
| C. `TYPE_STATIONARY_DETECT` | on-device | Android API | n/a | yes | Fires after at least 5 s stationary [16]; optional sensor | 5-10 s [16] | Platform API |
| D. MediaPipe Pose Landmarker visibility/presence/coords + optional segmentation mask | on-device | Apache-2.0 [26] | Apache-2.0 [24] | yes | PDJ (PCK@0.2) lite 87.0 / full 91.8 / heavy 94.2 [24]. Multi-person and far subjects out of scope [24] | Rules under 0.1 ms (estimate). Inference 0.975 ms landmark + 2.148 ms detector on Snapdragon 8 Gen 1 NPU, excluding pre/post [25] | Production |
| E. RTMPose-m keypoint scores | on-device | Apache-2.0 [28] | Released in Apache-2.0 repo; trained on AIC + COCO, dataset terms not reviewed | yes, pending dataset-terms check | COCO AP 75.8; Body8 PCK@0.1 94.13 [27]. Scores not calibrated visibilities | ncnn FP16 26.44 ms on Snapdragon 865 [27] | Mature research release |
| F1. MediaPipe second `PoseLandmarker` (IMAGE mode, numPoses=2) sampled at 1-2 Hz | on-device | Apache-2.0 | Apache-2.0 | yes | Card: multi-person out of scope, tracks one person [24]; needs testing | Second model instance; on-device cost unsourced | Production |
| F2. MediaPipe Object Detector EfficientDet-Lite0 int8 "person" | on-device | Apache-2.0 | Apache-2.0 | yes | COCO 80 labels [29] | Pixel 6: int8 CPU 29.31 ms; fp32 CPU 61.30 ms / GPU 27.83 ms [29] | Production |
| F3. RTMDet-nano person | on-device | Apache-2.0 [30] | Trained on COCO + Objects365 (`coco-obj365-person`) [27]; dataset terms not reviewed | yes, pending dataset-terms check | 40.3 AP, 0.99 M params, 0.31 GFLOPs [27] | Mobile timing unsourced | Mature research |
| F4. Ultralytics YOLO | on-device | AGPL-3.0 [31] | AGPL-3.0 or enterprise | no (excluded) | n/a | n/a | Mature |
| G. View angle and distance from pose geometry + intrinsics + gravity | on-device | own code | n/a (uses D/E) | yes | Unsourced; depends on correct `fy` and on the yaw alignment of world landmarks | Under 0.1 ms (estimate) | New code |
| H. ARCore Depth for distance | on-device | Client SDK Apache-2.0; runtime is Google Play Services for AR under Google's terms | n/a | yes, supported devices only | Most accurate 0.5-5 m [32]. Valid depth needs device motion, though ML "enables depth even when the camera is not moving" [32] | Unsourced | Production |
| I. Exposure/ISO/AE state/timestamps from `CaptureResult` via Camera2Interop + luma histogram + ROI sharpness | on-device | AOSP / AndroidX Apache-2.0 | n/a | yes | Blur estimate is physics; luma and sharpness thresholds unsourced | Under 0.5 ms (estimate) | Platform API |
| J. Neutral verifier: still window (port of Apache-2.0 `getScaleTimeRange` logic) + posture rules + approval image | on-device | opencap-core Apache-2.0 [8] + own code | n/a | yes, with attribution | Thresholds tuned by us (unsourced) | Under 0.2 ms per frame; JPEG encode unsourced | New code on proven logic |
| K. Two-phone calibration quality gate (essential-matrix inlier ratio, reprojection error, baseline angle) | on-device (hub) | own code | n/a | yes | Mirrors OpenCap's separation guidance [14]; thresholds unsourced | Runs once per solve | New code |
| L. Cloud post-upload QC on GCP Cloud Run | cloud | own code (not opencap-monocular) | n/a | yes (server) | Same algorithms as B/D/F, after upload | Upload + cold start + decode: unsourced | Pattern used by OpenCap [2] |

Notes:

- **A (gyroscope).** This is the primary static-camera signal: live, cheap, and it works in the dark and in front of blank walls.
  - The CDD requirements (at least 100 Hz reporting, at least 1000 deg/s range) apply only *if* a handheld includes a 3-axis gyroscope (7.3.4/H-3-1, H-3-2) [18]. The CDD strongly recommends an accelerometer on handhelds (7.3.1/H-SR-1), not a gyroscope [18]. The no-gyroscope path is therefore a first-class path.
  - `registerListener` delivery is capped at 200 Hz unless the app holds `HIGH_SAMPLING_RATE_SENSORS` [20]. We request an explicit `samplingPeriodUs = 10_000` (100 Hz), not `SENSOR_DELAY_GAME`, which is only a hint.
  - Integrating the raw gyroscope over a 300 s trial accumulates residual bias. The design therefore uses two signals:
    - A short-window criterion on the raw gyroscope: integrated angle over a sliding 1 s window.
    - A start-versus-now orientation from `TYPE_GAME_ROTATION_VECTOR`. Its accelerometer fusion corrects pitch and roll, but its yaw reference "is allowed to drift by the same order of magnitude as the gyroscope drifts around the Z axis" [17].
  - The long-term yaw criterion therefore uses a drift allowance measured per device during the pre-record ready phase. The drift allowance is our design and unsourced.
  - Derived equivalence (ours, not from a source): OpenCap's 3.5 px at 320 px wide is about 1.1% of the frame width. At about 70 deg horizontal field of view that is about 0.8 deg of pan, which matches OpenCap's 0.8 deg rotation threshold.
- **B (image check).** It catches tripod slip and translation, which the gyroscope cannot see. It is also the only check that works on imported video.
  - It must be a clean-room re-implementation. Reusing OpenCap's published numeric thresholds and its general approach (sampled pairs, background mask, sustained-vote rule) is a decision for legal sign-off, recorded in a clean-room note. No code from `camera_motion.py` may be copied or translated [3].
  - Instead of a fixed 20% border, mask out the subject with the pose box or the segmentation mask.
  - The OpenCV AAR is 112,288,832 bytes for 4.10.0 with all ABIs (Content-Length of `opencv-4.10.0.aar` on Maven Central) [22]. Prefer pure Kotlin block matching or an arm64-only split.
- **Stabilization confounds B and G.** Electronic stabilization crops and warps frames, which changes the effective intrinsics and moves the image independently of the device. During a QC-gated trial, set `CONTROL_VIDEO_STABILIZATION_MODE` off and record `LENS_OPTICAL_STABILIZATION_MODE` and the stabilization state from `CaptureResult` [33][38].
- **C** is too slow (5-10 s [16]) to gate a trial. It is at most a "phone has settled" hint.
- **D (MediaPipe).**
  - It outputs 33 landmarks with visibility and presence in [0,1], and world landmarks in metres with the origin at the hip midpoint [23].
  - The model card lists "Multiple people in an image" and people "further than 14 feet/4 meters" as out of scope. The 4 m figure is given as an example ("e.g."), not as a measured cutoff, so our 4 m limit is a heuristic [24].
  - The card also puts "metric accurate depth" out of scope, says Z is "not metric but up to scale", and says Z comes from synthetic GHUM data [24]. Yaw computed from world landmarks must therefore be validated before any acceptance criterion relies on it.
- **E (RTMPose).** SimCC scores are not calibrated visibility probabilities, so each engine needs its own thresholds (unsourced; learn from labelled data). The RTMPose weights were trained on AI Challenger and COCO. The mmpose repo is Apache-2.0, but the AIC terms, which may restrict commercial use, have not been reviewed. Play usability stays conditional until they are checked.
- **F (multiple people).** `numPoses` cannot be changed per call on a LIVE_STREAM landmarker. F1 needs a second `PoseLandmarker` instance in IMAGE mode, at the cost of extra memory and a second inference. On the MediaPipe path, F2 is cheaper and better characterized (29.31 ms int8 CPU on Pixel 6 [29]). F3's weights include Objects365 (terms not reviewed). F4 is excluded under AGPL-3.0 [31]. Any detector also gives a box to re-seed the RTMPose ROI tracker.
- **G (view angle and distance).**
  - View angle = yaw of the gravity-levelled pelvis/shoulder normal relative to the camera axis. For walking, use the angle between the camera axis and the hip-midpoint path.
  - Distance `D = fy * L_world / L_px` over near-vertical segments (hip to ankle), with `L_world` taken from the entered height.
  - `fy` must be in analysis-frame pixels after any crop or stabilization. The audit flags `fy` as possibly about 25% low on 16:9 crops (unverified HAL crop), which would bias distance by the same amount. G depends on fixing the intrinsics first.
  - G is also the source of the two-phone camera-separation readout, checked against OpenCap's 40-90 deg guidance [14].
- **H (ARCore Depth).** Not recommended. An AR session competes with CameraX, only listed devices are supported, and the source says depth needs device motion except via its ML path [32].
- **I (lighting, blur, frame rate).**
  - Blur in px is about `v * t_exp * fy / D`. With our example assumptions (3 m/s limb, 1/30 s, `fy` 500 px, 3 m) that is about 17 px.
  - We added a direct sharpness measure: variance of the Laplacian inside the pose box on the 2 Hz thumbnail. This is a standard technique, unsourced here. It catches defocus, which exposure time cannot.
  - Effective fps and the maximum frame gap come from `SENSOR_TIMESTAMP` [33] or `ImageProxy` timestamps, not from the requested range.
  - `CameraConstrainedHighSpeedCaptureSession` is "only targeted at high speed video recording (>=120fps)" with preview and recording surfaces [34]. With both surfaces, preview runs at 30 fps or more [34]. So pose cannot run live at full 120/240 fps, but low-rate live analysis of the preview through the GPU/SurfaceTexture remains possible.
- **Thermal prediction.** `PowerManager.getThermalHeadroom(forecastSeconds)` (API 30) estimates the headroom before severe throttling. The docs say to call it no more than about once a second [36]. Use it before recording to warn "device hot, expect an fps drop", instead of only grading effective fps afterwards.
- **J (neutral verifier).** OpenCap's still-window search is Apache-2.0 [6][8] and may be ported with attribution. Its absolute 3-15 mm thresholds apply to triangulated, augmented 3D markers. For monocular landmarks we use a scale-free range: under 1.5% of body pixel height over 1.0 s, on raw (unfiltered) landmarks. That figure is unsourced and must be tuned.
  - Our posture rules: knee and hip flexion |angle| < 10 deg, trunk-to-gravity < 10 deg, foot progression < 20 deg, arms below the shoulders. These thresholds are ours. OpenCap states the rule only qualitatively [9].
  - Add OpenCap's "Any pose" alternative [9] for patients who cannot stand neutral.
- **Face blurring.** Needed before any future upload of the approval image. MediaPipe Face Detector (BlazeFace short-range) is on-device and Apache-2.0 [37].
- **K (two-phone calibration gate).** KineticCap calibrates two phones from body keypoints, not a checkerboard. The essential-matrix solve should report the inlier count and ratio, the median reprojection error and the angle between the cameras. It should refuse or warn on a bad solve, mirroring OpenCap's "Camera angles too close together" troubleshooting text [14]. Thresholds are unsourced.
- **L (cloud).** Not needed for gating. KineticCap does not upload frames, and every check above runs on the phone. Keep it only as defence in depth if a cloud video path ships. It would re-run B/D/F on the uploaded video before any GPU work, mirroring the order in OpenCap's `mono_api.py` [2].

## 4. Recommendation (on-device / GCP cloud / hybrid) and why

**On-device. No GCP compute for this topic.** Firebase is used only for metadata, thresholds and analytics.

Build one pure-Kotlin `CaptureQc` module. Its inputs:
- the pose stream, with provenance;
- the gyroscope and game rotation vector;
- Camera2 capture results;
- a 2 Hz luma thumbnail;
- a 1-2 Hz person detector.

It produces a typed `QcState` every frame. Record is enabled once the ready state has been green for 1.0 s continuously. A long-press overrides the gate, and the override is recorded. During recording, `CaptureQc` keeps a timeline of violations. At stop it produces a deterministic `QcReport`: PASS, WARN or FAIL, with reasons and metrics.

Checks and sources:
1. **Static camera:** A (primary), with gravity fallback, plus B at 2 Hz. Completed for the gyroscope and the gravity fallback. The image check B is not built.
2. **Framing and occlusion** from D/E: shoulders, hips, knees, ankles, heels and foot_index inside a 3% margin at or above the engine's confidence threshold. Graded as percent of frames OK and longest gap. Completed for the nose, shoulders, knees, ankles, and heels, plus one blocked leg. Foot index and the longest gap are not built.
3. **View angle and distance** from G. The 30-45 deg band (30 deg for walking) comes from [14]. The distance limit is a heuristic: 4 m for MediaPipe (model card example [24]), 5 m for RTMPose (OpenCap guidance [14]). Completed for phone roll, phone pitch, and a too-close or too-far body span. The angle around the person is not built.
4. **Light, blur and sharpness** from I. Completed for a light-sensor "Too dark" warning. Exposure, ISO, blur, and sharpness are not built.
5. **Multiple people** from F2 (EfficientDet-Lite0 int8) at 1-2 Hz on both engine paths. Second box height at least 50% of the subject's is our rule (unsourced).
6. **Frame rate and time limit:** effective fps and maximum gap from sensor timestamps, plus a thermal-headroom pre-warning and a hard time limit with auto-stop. Completed for the thermal warning, a live rate under 15 fps, a gap over 250 ms, and a 5 minute auto-stop.
7. **Provenance:** a source field on every `PoseFrame`. Twin frames never enter a trial or a neutral calibration.
8. **Neutral verifier** J, with an approval image and Approve/Redo.
9. **Pre-roll:** the 3 s ring is extended to single-phone trials, so OpenCap's "start at least 1 s early" rule [14] is met automatically.
10. **Two-phone:** each phone runs `CaptureQc`. The guest sends its `QcReport` (with a schema version) to the hub. The hub refuses the solve on any FAIL and applies the calibration gate K.

**Rollout.** Every check starts as WARN-only, except Twin provenance (always blocking) and the camera-moved verdict, which is blocking for two-phone solves. A check is promoted to blocking only after its false-reject rate is measured (section 8).

**Why.**
- Every check OpenCap runs or only advises can be computed from data already on the phone.
- All the chosen code is platform API or Apache-2.0.
- Per-frame cost is arithmetic, apart from the sampled detectors.
- Catching problems before and during the trial avoids OpenCap's upload-then-fail loop.
- The only OpenCap reference implementation of camera-motion checking is non-commercial [3], so it is re-implemented clean-room. The neutral still-window logic is Apache-2.0 [8] and is ported with attribution.

**Fallbacks.**

| Condition | Behaviour |
|---|---|
| No gyroscope | Gravity plus image check B, with a "reduced static check" WARN |
| Textureless scene | B fails open, as OpenCap's check does [1], and records "static check inconclusive" |
| No pose engine ready | QC gate and neutral are disabled with "Load a pose model first" |
| Thresholds unavailable | Compiled defaults |
| User disagrees | Long-press override, stored as `qcOverridden=true` |

## 5. End-to-end design (capture -> compute -> storage in Firebase/GCS -> UI -> export), including the idempotence design and the latency budget

### Data flow

1. **Capture.** CameraX `ImageAnalysis`, plus a Camera2Interop session `CaptureCallback` [35], produces per frame: sensor timestamp, exposure, ISO, AE state, stabilization state, and the frame itself.
2. **Pose.** The pose engine produces a `PoseFrame` with new fields `source = CAMERA | TWIN | IMPORT` and `sensorTimestampNs`.
3. **Sensors.** In parallel:
   - The gyroscope listener (100 Hz) feeds a `RotationWindow` (1 s integrated angle).
   - The game rotation vector feeds a `RotationDrift` (start versus now, with a per-device yaw drift allowance).
   - The 2 Hz luma thumbnail, with the subject masked, feeds an `ImageMotionEstimator` (B) and `Sharpness`.
   - The 1-2 Hz `PersonCounter` runs F2.
   - `ThermalHeadroom` polls once a second [36].
4. **Evaluate.** All of these feed `CaptureQc.update()`, which emits `QcState` (StateFlow). That drives the Record-screen chips and the Record-button gate.
5. **Record.**
   - Mint `attemptId` (UUID).
   - Write a Room `qc_attempt` row `{attemptId, startedAt, thresholdsHash, qcSpecVersion, status=RUNNING}` before the first frame.
   - Drain the pre-roll ring into the buffer.
   - Append violations to the timeline as `(tNs, code, value)`.
   - Auto-stop at `maxDurationMs`.
6. **Stop.** `QcReport` = a pure function of (timeline, per-frame metrics, thresholds snapshot, `qcSpecVersion`), serialized as canonical JSON. Then:
   - The session JSON gets a `qc` block.
   - The Room session row and `qc_attempt` row are updated.
   - The outbox is upserted with a deterministic key.
   - WorkManager drains it to Firestore `set()`.
7. **Neutral.** Setup, then "Verify neutral", shows a live checklist: visible, still, knees, hips, trunk, feet, arms.
   - When every item passes for the 1.0 s still window, take the middle frame, draw the skeleton over it, and write a JPEG to `filesDir/calibrations/{calibrationId}/neutral.jpg`.
   - An Approve/Redo sheet appears.
   - On Approve, compute the calibration from the window's raw landmarks and store `{calibrationId, neutralMetrics, imageSha256, approvedAt, engine}`, then upsert it to the outbox.
   - If a raw neutral offset exceeds the existing clamp, refuse and show the measured angle instead of absorbing it.
8. **Two-phone.** The guest's `QcReport`, with `qcReportSchemaVersion`, travels in the `MultiviewWireCodec` stream payload. The hub rejects an unknown schema version with "Update both phones". The hub merges both reports with its own solve gate K and refuses the solve on any FAIL. It shows the camera separation in deg.
9. **Export.** TRC/MOT/BVH/CSV/JSON exports include the `qc` block in the JSON export and a one-line QC header comment where the format allows. FAIL trials are excluded from default batch export unless the user taps "Keep anyway".

### App changes

- **New package `capture/qc`.** `CaptureQc`, `RotationWindow`, `RotationDrift`, `ImageMotionEstimator` (clean-room), `Sharpness`, `FramingRules`, `ViewGeometry`, `LightingRules`, `PersonCounter`, `FrameRateMonitor`, `ThermalHeadroom`, `NeutralVerifier` (Apache-2.0 port with attribution), and `@Serializable` `QcReport`/`QcThresholds` with canonical JSON.
- **`DeviceSensorAndThermalMonitor`.** Add the gyroscope and game rotation vector listeners at an explicit 10,000 us period. Expose thermal decimation events.
- **`CameraPoseController`.** Add the Camera2Interop `CaptureCallback`. Pass `ImageProxy.imageInfo.timestamp` with each frame. Set video stabilization off while QC is active.
- **`MediaPipePoseEngine` / `OnnxRtmPoseEngine`.** Optional `outputSegmentationMasks` (MediaPipe). The `PersonCounter` sampler is shared by both paths.
- **`PoseFrame` / `MocapViewModel`.**
  - Add the provenance field.
  - Drop non-CAMERA frames from `recordedBuffer`.
  - Remove the `T_POSE` fallback (`MocapViewModel.kt:684-686`).
  - Gate `toggleRecording` on `QcState.ready`, with a logged override.
  - Use the pre-roll for single-phone trials.
  - Add `maxDurationMs` (default 300 s, matching the Monocular API [2]; configurable) and cap the buffer.
  - Replace the start/stop 5 deg gravity test with the rotation verdicts.
- **UI.**
  - Record screen: chips for Static, In frame, Distance m, View deg, Light, People, fps.
  - Sessions list: QC badge and reasons, plus a "Re-check QC" action.
  - Setup: approved neutral thumbnail with its time.
  - Tutorial steps updated, and the seen-key bug fixed so a TutorialCatalog revision bump re-shows the tour.
- **Debug-only `QcReplay` hook.** Feeds recorded fixtures (gyroscope, pose, CaptureResult, person boxes) into `CaptureQc` in place of live sources, so behaviours can be driven reproducibly (section 6).

### Firebase changes

- **`users/{uid}/sessions/{sessionId}`.** Keep `payload`, and add top-level queryable fields: `qcStatus` (`PASS|WARN|FAIL`), `qcReasons` (array of codes), `qcSpecVersion` (int), `qcThresholdsHash` (hex SHA-256 of the canonical thresholds JSON) and `qcOverridden` (bool). Add the matching fields to `SessionSyncRecord`.
- **`users/{uid}/qcAttempts/{attemptId}`.** One document for every Record press, including aborted and FAIL attempts, under 4 KB: `sessionId|null`, `startedAt`, `durationMs`, `qcStatus`, `reasons`, key metrics (`maxRotationDeg`, `imageMaxTranslationPx`, `pctFramesInFrame`, `distanceM` p50/p95, `viewDeg` p50, `effectiveFps`, `maxGapMs`, `peopleMax`, exposure p50, `stabilizationMode`), `engine`, `deviceModel`, `qcSpecVersion`, `qcThresholdsHash`, `overridden`, `updatedAtEpochMs`. This is far below Firestore's 1 MiB document limit [40].
- **`users/{uid}/calibrations/{calibrationId}`.** Neutral metrics, `imageSha256`, `approvedAt` and `engine`. The image stays on the phone. A later opt-in could upload a face-blurred JPEG [37] to Cloud Storage at the deterministic path `users/{uid}/calibrations/{calibrationId}/neutral.jpg`.
- **Remote Config `qc_thresholds_json`.** Compiled defaults via `setDefaultsAsync`, plus a real-time `addOnConfigUpdateListener` [41]. Thresholds are snapshotted at Record press, and their hash is stored with the verdict.
- **Outbox (fixes the lost-update race in a naive keyed outbox).**
  - The row id becomes `"${kind}:${entityId}"`, upserted.
  - Deletion after a successful send becomes compare-and-delete: `DELETE FROM sync_outbox WHERE id = :id AND payloadHash = :sentHash`. A newer payload written during the send then survives and syncs next.
  - The upsert keeps the existing `nextAttemptAtEpochMs` and `attemptCount` when a row already exists, so a burst of re-saves cannot bypass backoff.
  - The upsert is skipped when the payload hash is unchanged.
  - The existing `updatedAtEpochMs = record.updatedAtEpochMs` behaviour (`OutboxDrainer.kt:23,38`) is already correct and stays.
- **`firestore.rules`.**
  - Keep owner-only.
  - Add `qcStatus in ['PASS','WARN','FAIL']`.
  - Order writes by the D2 rev rule ([README](README.md) D2), never by a device clock: on create `rev == 1`; on update `request.resource.data.rev == resource.data.rev + 1`, or an exact replay `request.resource.data.rev == resource.data.rev && request.resource.data.editId == resource.data.editId`; and `serverUpdatedAt == request.time`. `updatedAtEpochMs` stays as display data only. `qcSpecVersion` and `qcThresholdsHash` are data fields, not ordering keys.
  - Make `qcAttempts` immutable after creation except for `request.resource.data.diff(resource.data).affectedKeys().hasOnly(['overridden','updatedAtEpochMs'])` with `overridden` going false to true [42].
- **Gateway.** A `PERMISSION_DENIED` from a rule-rejected stale write is terminal. The drainer deletes the entry (compare-and-delete) and logs it, instead of rescheduling it forever.
- **Optional BigQuery export.** The `firestore-bigquery-export` extension (Apache-2.0) [39] on `qcAttempts`, for fleet-wide false-reject estimation from override and redo behaviour. No frames or images are exported.

### Idempotence

1. **Identity is minted before any side effect.** `attemptId` is minted at Record press, and the Room row is written first. `sessionId = attemptId` for monocular trials; two-phone trials keep `trialId`. `calibrationId` is minted at Approve. A crash and restart resumes the same ids. A `RUNNING` attempt found at startup is closed as `ABORTED` exactly once, keyed by its id.
2. **`QcReport` is a pure function** of its inputs, serialized as canonical JSON (sorted keys, fixed float rounding). "Re-check QC" yields byte-identical output, so the payload hash is unchanged and nothing is enqueued.
3. **The keyed outbox coalesces retries and re-saves** into one row holding the latest state. Compare-and-delete prevents the lost update. `set()` on a deterministic document path is idempotent. The D2 rev rule (`rev == resource.rev + 1`, or an exact `editId` replay) stops an older retry from overwriting a newer record while letting a duplicate send of the same edit succeed as a no-op; a stale rejection is terminal, not a poison loop.
4. **Thresholds hash per verdict.** A Remote Config change never flips past verdicts. Re-grading under new thresholds is an explicit, versioned action that writes a new `qcSpecVersion`/`qcThresholdsHash`.
5. **Content-addressed approval image** (`imageSha256`) at a deterministic local path (and Storage path, if opted in). Re-approving the same frame is a no-op.
6. **Two-phone.** The hub stores the guest report under the shared `trialId`, so a re-delivered guest stream replaces it rather than duplicating it.

### Latency budget

All figures in this budget are our targets, not measurements. They must be measured with `PerformanceTelemetry` on a mid-range phone and the tablet before shipping. The project's own profiling doc describes an ImageReader pipeline the code no longer uses, so it cannot serve as a baseline.

| Stage | Target |
|---|---|
| `CaptureQc.update` per analysis frame (30 fps, 33 ms frame) | 1.0 ms or less |
| Image-motion pair, 2 Hz, off the analysis thread | 5 ms or less |
| Sharpness, 2 Hz | 1 ms or less |
| EfficientDet-Lite0 int8, 1-2 Hz, off thread | about 30 ms (29.31 ms CPU on Pixel 6 [29]) |
| Gyroscope event handling | O(1) per event at 100 Hz |
| Violation visible in UI | within 300 ms (250 ms debounce + one frame) |
| Ready gate | 1.0 s of continuous green |
| Stop to `QcReport` + badge, 300 s trial (9,000 frames at 30 fps) | 500 ms or less |
| Neutral: still to approval sheet | 1.5 s or less (1.0 s window + JPEG encode) |
| Sync | Next WorkManager drain; existing 30 s initial backoff after a failure |

## 6. Acceptance behaviors (numbered, each observable by driving the app)

Each behaviour can be observed in two ways: (a) physically on a device, and (b) with the debug `QcReplay` hook feeding a recorded fixture while an agent drives the UI. The pure `CaptureQc` logic is also covered by JVM tests on the same fixtures. Firestore assertions use the Firestore emulator or a REST read of the user's documents.

1. With the pose model running and the phone hand-held (or replaying the `handheld_gyro` fixture), Record reads "Phone is moving: put it on a tripod" and is disabled. Within 1.5 s of the phone resting on a tripod (or switching to the `tripod_still` fixture), Record is enabled and the Static chip is green.
2. During a recording, a pan of about 2 deg (or the `nudge_2deg_at_7s` fixture) shows a red "Camera moved at 00:07" chip within 0.5 s. After Stop, Sessions shows the trial with a QC badge reading "Camera moved (2.x deg at 7.x s)".
3. Panning the phone about the vertical axis (or the `yaw_pan_only` fixture, in which gravity does not change) produces the "Camera moved" chip. Today's gravity guard cannot see this.
4. A 300 s recording on a static tripod (or the `still_300s_bias` fixture, with realistic gyroscope bias) does not produce "Camera moved".
5. Sliding the tripod sideways without rotating it (or the `translate_no_rotation` fixture: gyroscope still, image shifting 8 px at 320 px) produces "Camera moved (image)". With a blank-wall fixture, the trial is marked "static check inconclusive", not PASS or FAIL on image grounds.
6. When the feet leave the bottom of the frame (or the `feet_out` pose fixture), a "Feet out of view" chip appears within 0.5 s with the ankle and heel dots highlighted, and clears within 0.5 s of their return.
7. With MediaPipe selected and the subject about 6 m away (or the `distance_6m` fixture), the Distance chip reads about "6 m: move within 4 m" in amber, and Record needs the long-press override. With RTMPose selected, the shown limit is 5 m.
8. With the subject square to the camera (or the `frontal` fixture), the View chip reads about "0 deg: turn 30-45 deg", and at about 40 deg it turns green. This item is accepted only after the protractor validation in section 8 passes. Until then the chip shows the angle without a verdict.
9. With a second person about as tall in frame as the subject (or the `two_people_foreground` fixture), a "Second person in view" chip appears within 1 s, and a trial recorded that way saves with QC WARN "Multiple people". A person under half the subject's height in frame (`person_background` fixture) does not trigger it.
10. In a dark room (or a CaptureResult fixture with 1/30 s and ISO 3200), the Light chip shows "Too dark: 1/30 s, ISO 3200", and the trial is marked WARN "Motion blur risk".
11. Pressing "Verify neutral" with the knees bent about 20 deg (or the `neutral_knees_20` fixture) shows "Straighten knees (20 deg)", and nothing is captured. After 1 s straight and still, a photo with the skeleton overlay appears with Approve and Redo. Redo returns to the checklist. Approve shows "Calibration saved", and Setup shows the thumbnail with its time.
12. With no pose model loaded, "Verify neutral" is disabled with "Load a pose model first". No calibration is ever produced from Twin frames, and no Twin frame appears in any saved trial (check `source` in the session JSON).
13. A recording auto-stops at the configured limit (set to 10 s through Remote Config in the test build; default 5:00) with "Time limit reached, trial saved". Sessions shows that duration.
14. With thermal decimation forced in the debug menu (or the `thermal_halving` fixture), the saved trial shows "Effective ~15 fps (target 30): WARN". When `getThermalHeadroom` reports high headroom use before recording, a "Device hot" hint is shown.
15. Starting a single-phone recording while the subject is already moving gives a trial whose first frame is 1-3 s before the Record tap (compare the first frame's timestamp with the logged tap time), with no "started late" warning.
16. In two-phone mode, the `nudge_2deg_at_7s` fixture on the guest makes the hub show "Solve refused: guest camera moved" instead of a skeleton. A guest running an older `qcReportSchemaVersion` makes the hub show "Update both phones".
17. With networking off, record three attempts (one PASS, one FAIL, one cancelled within 1 s), then turn networking on. The emulator or Firestore then holds three `qcAttempts` documents and two `sessions` documents with `qcStatus` PASS and FAIL. Forcing a resync without new recordings adds no documents and leaves `updatedAtEpochMs` unchanged.
18. "Re-check QC" on a saved session shows the same verdict and reasons. The outbox stays empty, and the Firestore `updatedAtEpochMs` does not change.
19. Saving a session, then editing it while its first sync is in flight (a debug delay on the gateway), ends with Firestore holding the edited version. The compare-and-delete outbox does not lose the newer write.

## 7. How this beats OpenCap

- **When problems are caught.** OpenCap's automated checks run in the cloud after upload [2][5]. A bumped camera or a fidgeting subject costs an upload and a processing wait before the user finds out. KineticCap checks live, offline, before and during the trial, with feedback targeted within 300 ms.
- **Advice becomes measurement.** View angle, distance, lighting, framing, multiple people and the 1 s early start are advice text in OpenCap [14]. Here each one is a measured readout (deg, m, exposure, sharpness, people count, fps) with a plain fix. Pre-roll meets the 1 s rule automatically.
- **Pan and mid-trial bumps.** The gyroscope catches pan and brief bumps that a check sampling at most 6 frame pairs about 0.75 s apart [1] can miss. So can our current start/stop gravity test. Image check B still covers translation, as OpenCap's does.
- **Neutral pose.** Checked live with posture numbers, and an approval image is shown and kept privately on the device. In OpenCap's current web UI the neutral image is posted [4] but never assigned for display [9].
- **Engine-specific limits.** For example, a 4 m heuristic for BlazePose from its own model card [24], instead of one generic 5 m.
- **Two-phone grading.** Each phone grades itself, the hub refuses a solve from a bad view or a weak calibration, and camera separation is reported against OpenCap's 40-90 deg guidance [14].
- **Measured failure rates.** A deterministic, idempotently synced QC record exists for every attempt, so false-reject rates can be measured. OpenCap publishes none.

## 8. Risks and open questions

**Risks**
- **Unknown false-reject and false-accept rates for every check.** All thresholds other than OpenCap's camera-motion and still-window numbers are ours (unsourced).
  - Mitigation: WARN-only first, and log `qcAttempts` and overrides.
  - Promote a check to blocking only after a labelled test set (100 or more good and 100 or more bad trials per check, on at least 3 devices) shows a false-reject rate of 2% or less (Wilson 95% upper bound).
- **License.**
  - `camera_motion.py` is PolyForm Noncommercial [3]. It must not be ported. Only the published idea and parameters are reused, recorded in a clean-room note, with legal sign-off on reusing the parameter values.
  - opencap-core is Apache-2.0 [8]: port with attribution.
  - Ultralytics is AGPL-3.0 [31]: excluded.
  - Dataset terms of the RTMPose weights (AI Challenger, COCO) and RTMDet-nano weights (COCO, Objects365) are unreviewed, so E and F3 are not cleared for Play until they are checked.
  - ARCore runtime terms are Google's, not open source.
- **Intrinsics.** Distance and view angle inherit intrinsics error (`fy` possibly about 25% low on 16:9 crops, per the audit, unverified). EIS changes the effective intrinsics. This topic depends on the camera-intrinsics fix.
- **View angle from MediaPipe world landmarks may be biased.** The card says Z is "not metric but up to scale" and comes from synthetic data [24]. Behaviour 8 waits on a protractor validation.
- **Gyroscope availability and drift.** A gyroscope is optional on handhelds [18]. Game-rotation-vector yaw can drift as much as the gyroscope does [17]. Some trials will be "static check inconclusive" (no gyroscope plus a blank wall).
- **Unmeasured cost.** Per-frame QC cost and second-model costs (segmentation mask, second landmarker, detector) are unmeasured on our devices.
- **Approval images contain faces.** They stay local. Any upload needs consent, BlazeFace blurring [37] and a retention policy.
- **Remote Config drift.** A threshold change could make the same motion pass one day and fail the next. Mitigated by the per-verdict threshold hash.
- **Over-strict gating** frustrates clinicians, for example with patients who cannot reach the neutral posture. Mitigated by an "Any pose" mode and a logged override.
- **Concurrent edits.** The repo is being edited by another session, so line references may drift.

**Open questions**
- Should FAIL block saving, or save and flag (proposed)? Which checks are blocking from day one (proposed: Twin provenance, and camera-moved for two-phone solves)?
- What default and maximum trial length should we use? 300 s matches the Monocular API [2], but frames are held in RAM and written as one JSON file. What are the memory and JSON size per 1,000 frames on the lowest supported device?
- Should we record MP4 alongside landmarks (08-session-video.md)? That would allow post-hoc image QC and 120/240 fps capture, with live pose limited to the 30 fps preview [34].
- Who signs off the neutral posture thresholds?
- Is the MediaPipe world-landmark frame camera-aligned in yaw? Verify with a protractor test.
- Should `qcAttempts` sync for users who have not opted into analytics?
- Two-phone calibration approval: should the hub show both phones' first frames with skeletons for approval, as OpenCap posts `calibration-img` [4]?

## 9. Verification notes (which claims the skeptic refuted or could not support, and how they were resolved)

| Claim | Status | Resolution |
|---|---|---|
| The CDD makes a gyroscope "strongly recommended" on handhelds | Refuted | The CDD's gyroscope requirements are conditional on one being present. STRONGLY RECOMMENDED applies to the accelerometer (7.3.1/H-SR-1) [18]. Fixed: the no-gyroscope path is treated as first-class. |
| Gateway writes the enqueue time as `updatedAtEpochMs`; fix needed | Refuted | `OutboxDrainer.kt:23,38` sets `enqueuedAtEpochMs = record.updatedAtEpochMs`, and the gateway writes that (`FirebaseSyncGateway.kt:149`), re-read in the code. The fix was dropped as a no-op. |
| LK "3 levels" | Corrected | `maxLevel=3` means 4 pyramid levels. |
| `TYPE_STATIONARY_DETECT` fires after 5 s with up to 5 s more latency | Unsupported in review | Settled by an extra lookup. The SensorEvent reference says "stationary for at least 5 seconds with a maximal latency of 5 additional seconds" [16]. Kept. |
| Per-frame cost and latency targets | Unsupported | Kept, labelled as our targets, to be measured. |
| OpenCV AAR 112,288,832 bytes | Corrected | The version is stated: 4.10.0 [22]. |
| BlazePose 4 m limit | Corrected | It is an "e.g." example in the model card [24]. Our 4 m is labelled a heuristic. |
| ARCore depth weak on a static tripod "inferred" | Corrected | The source says valid depth needs device motion, but ML enables depth when static [32]. Both are quoted. |
| Live pose impossible at 120/240 fps | Corrected | The constrained session also delivers at least 30 fps preview [34], so low-rate live analysis is possible. Full-rate analysis is not. |
| numPoses=2 at 2 Hz on the live landmarker | Design problem | `numPoses` is fixed per instance. F1 is rewritten as a second IMAGE-mode instance. F2 is recommended instead. |
| Gyroscope "start versus now" over 300 s | Design problem | Fixed: a 1 s raw-gyroscope window plus a game rotation vector with a measured yaw drift allowance [17]. Acceptance behaviour 4 added. |
| `SENSOR_DELAY_GAME` versus "100 Hz" | Design problem | Fixed: explicit 10,000 us period, under the 200 Hz listener cap [20]. |
| Keyed outbox with REPLACE | Design problem | Lost-update race and backoff reset. Fixed with compare-and-delete on the payload hash and an upsert that preserves backoff. Behaviour 19 added. |
| Monotonic rule causes poison retries | Design problem | Fixed: `PERMISSION_DENIED` on a stale write is terminal. The immutability rule is written as a `diff().affectedKeys().hasOnly(...)` field diff [42]. |
| Two-phone report without versioning | Design problem | Fixed: `qcReportSchemaVersion` in the wire payload. Behaviour 16 checks it. |
| Acceptance behaviours not agent-observable | Design problem | Fixed: a debug `QcReplay` fixture hook, JVM tests, and the Firestore emulator for sync checks. |
| RTMPose / RTMDet weights "Play-usable: yes" | License issue | Downgraded to "pending dataset-terms check" (AIC, Objects365). |
| Clean-room reuse of OpenCap parameters | License issue | Requires a clean-room note and legal sign-off. |
| ARCore "Apache-2.0" | License issue | Corrected: only the client SDK is Apache-2.0. The runtime is under Google's terms. |
| `ApproveImage.vue` unreferenced; 1 s initial still window; Monocular paper validated only 45 deg | Not re-verified | Stated as unverified where used. The approval-image conclusion rests mainly on `imgs` never being assigned in `Neutral.vue`, which was confirmed. |
| Missed options | Added | K (two-phone calibration gate), the OpenCap LiDAR toggle (noted, out of scope), thermal headroom [36], the game rotation vector [17], the BlazeFace blur [37], the ROI sharpness metric (unsourced technique), and the stabilization state [38]. |

## Sources

1. opencap-monocular `utils/camera_motion.py`: https://github.com/utahmobl/opencap-monocular/blob/HEAD/utils/camera_motion.py (raw: https://raw.githubusercontent.com/utahmobl/opencap-monocular/HEAD/utils/camera_motion.py)
2. opencap-monocular `mono_api.py`: https://github.com/utahmobl/opencap-monocular/blob/HEAD/mono_api.py
3. opencap-monocular LICENSE (PolyForm Noncommercial 1.0.0): https://github.com/utahmobl/opencap-monocular/blob/HEAD/LICENSE
4. opencap-core `utilsServer.py`: https://github.com/opencap-org/opencap-core/blob/HEAD/utilsServer.py
5. opencap-core `main.py`: https://github.com/opencap-org/opencap-core/blob/HEAD/main.py
6. opencap-core `utilsOpenSim.py` (`getScaleTimeRange`): https://github.com/opencap-org/opencap-core/blob/HEAD/utilsOpenSim.py
7. opencap-core `utilsChecker.py` (`getLargestBoundingBox`): https://github.com/opencap-org/opencap-core/blob/HEAD/utilsChecker.py
8. opencap-core LICENSE (Apache-2.0): https://github.com/opencap-org/opencap-core/blob/HEAD/LICENSE
9. opencap-viewer `Neutral.vue`: https://github.com/opencap-org/opencap-viewer/blob/HEAD/src/components/pages/Neutral.vue
10. opencap-viewer `Calibration.vue`: https://github.com/opencap-org/opencap-viewer/blob/HEAD/src/components/pages/Calibration.vue
11. opencap-viewer `DeviceCheck.vue`: https://github.com/opencap-org/opencap-viewer/blob/HEAD/src/components/pages/DeviceCheck.vue
12. opencap-viewer `ApproveImage.vue`: https://github.com/opencap-org/opencap-viewer/blob/HEAD/src/components/ui/ApproveImage.vue
13. opencap-viewer `router.js`: https://github.com/opencap-org/opencap-viewer/blob/HEAD/src/router.js
14. OpenCap best practices, https://www.opencap.ai/best-practices (JS-rendered; strings read from https://www.opencap.ai/assets/index-Dc141zX7.js)
15. OpenCap Monocular paper: https://arxiv.org/abs/2603.24733
16. Android `SensorEvent` reference: https://developer.android.com/reference/android/hardware/SensorEvent
17. AOSP sensor types: https://source.android.com/docs/core/interaction/sensors/sensor-types
18. Android 15 CDD: https://source.android.com/docs/compatibility/15/android-15-cdd
19. Android `Sensor` reference: https://developer.android.com/reference/android/hardware/Sensor
20. Android sensors overview (rate limiting, 200 Hz): https://developer.android.com/develop/sensors-and-location/sensors/sensors_overview
21. OpenCV LICENSE: https://github.com/opencv/opencv/blob/4.x/LICENSE
22. OpenCV on Maven Central: https://repo1.maven.org/maven2/org/opencv/opencv/maven-metadata.xml and https://repo1.maven.org/maven2/org/opencv/opencv/4.10.0/opencv-4.10.0.aar
23. MediaPipe Pose Landmarker guide: https://developers.google.com/edge/mediapipe/solutions/vision/pose_landmarker
24. BlazePose GHUM 3D model card: https://storage.googleapis.com/mediapipe-assets/Model%20Card%20BlazePose%20GHUM%203D.pdf
25. Qualcomm AI Hub, MediaPipe Pose Estimation: https://huggingface.co/qualcomm/MediaPipe-Pose-Estimation
26. MediaPipe repository: https://github.com/google-ai-edge/mediapipe
27. mmpose RTMPose README: https://github.com/open-mmlab/mmpose/blob/main/projects/rtmpose/README.md
28. mmpose LICENSE: https://github.com/open-mmlab/mmpose/blob/main/LICENSE
29. MediaPipe Object Detector guide: https://developers.google.com/edge/mediapipe/solutions/vision/object_detector
30. mmdetection LICENSE: https://github.com/open-mmlab/mmdetection/blob/main/LICENSE
31. Ultralytics LICENSE (AGPL-3.0): https://github.com/ultralytics/ultralytics/blob/main/LICENSE
32. ARCore Depth: https://developers.google.com/ar/develop/depth
33. Camera2 `CaptureResult`: https://developer.android.com/reference/android/hardware/camera2/CaptureResult
34. `CameraConstrainedHighSpeedCaptureSession`: https://developer.android.com/reference/android/hardware/camera2/CameraConstrainedHighSpeedCaptureSession
35. CameraX `Camera2Interop.Extender`: https://developer.android.com/reference/androidx/camera/camera2/interop/Camera2Interop.Extender
36. `PowerManager.getThermalHeadroom`: https://developer.android.com/reference/android/os/PowerManager#getThermalHeadroom(int)
37. MediaPipe Face Detector: https://developers.google.com/edge/mediapipe/solutions/vision/face_detector
38. Camera2 `CaptureRequest`: https://developer.android.com/reference/android/hardware/camera2/CaptureRequest
39. Firebase extension `firestore-bigquery-export`: https://github.com/firebase/extensions/tree/master/firestore-bigquery-export
40. Firestore quotas and limits: https://firebase.google.com/docs/firestore/quotas
41. Firebase Remote Config real-time updates: https://firebase.google.com/docs/remote-config/real-time
42. Firestore Security Rules `MapDiff`: https://firebase.google.com/docs/reference/rules/rules.MapDiff
43. GitHub commits for `utils/camera_motion.py`: https://api.github.com/repos/utahmobl/opencap-monocular/commits?path=utils/camera_motion.py
