# Wayfinder Local Change Log — KineticCap (Android Markerless Motion Capture)

## 2026-12-01 14:20 — Repository initialization, Wayfinder skill setup, and SDK audit

**Agent:** Orchestrator
**Type:** feat
**Summary:** Initialized Git repository under `saurav997`, installed the Wayfinder skill for Cursor/Agent workflows, and audited local Android SDK/Gradle toolchains.

**Details:**
- Initialized `.git` repository at project root with `user.name = saurav997`.
- Installed Wayfinder skill definitions at `.cursor/skills/wayfinder/SKILL.md` and `.agent/skills/wayfinder/SKILL.md`.
- Added `.gitignore` excluding secrets, signing keys, build outputs, and large ML model binaries (`.task`, `.onnx`, `.tflite`).
- Verified local toolchain: Temurin OpenJDK 17.0.20, Android SDK (`android-35`, Build-Tools `35.0.0`/`36.0.0`), Gradle `8.10.2` & `9.7.1`, Python `3.11.9`.
- Files touched: `.gitignore`, `.cursor/skills/wayfinder/SKILL.md`, `.agent/skills/wayfinder/SKILL.md`, `.wayfinder/log.md`.

**Next:** Complete Science Researcher Agent completeness audit (`Android_OpenCap_Spec.md` + `docs/RESEARCH_AND_BIOMECHANICS.md`) and architect shared landmark/kinematics interfaces.

## 2026-12-01 14:28 — Science Researcher completeness audit & ISB/OpenSim biomechanical spec

**Agent:** Researcher
**Type:** research
**Summary:** Executed all seven Research Completeness Prompts in `Android_OpenCap_Spec.md` and documented ISB/Grood-Suntay joint conventions, ONNX RTMPose vs MediaPipe benchmarks, and 43-marker OpenSim `LaiUhlrich2022` mappings.

**Details:**
- Upgraded `Android_OpenCap_Spec.md` to v2.0 incorporating reverse-engineered `opencap-core` details, Falisse et al. (2025) marker enhancer insights, Harrington (2007) hip joint center regression, FPPA knee valgus, Limb Symmetry Index (LSI), and whole-body CoM.
- Authored `docs/SCIENCE_RESEARCH_REPORT.md` defining exact right-handed orthonormal segment coordinate systems, 43-marker TRC names, `LaiUhlrich2022` `.mot` coordinate headers, and clinical error bounds.
- Files touched: `Android_OpenCap_Spec.md`, `docs/SCIENCE_RESEARCH_REPORT.md`.

**Next:** Scaffold offline-reproducible Android Gradle 9.7.1 + AGP 9.5.1 + Compose + ONNX Runtime 1.32.0 project and verify initial build pipeline.

## 2026-12-01 15:05 — Backend / ML pipeline, 1€ & Butterworth filters, 43-marker augmenter, and OpenSim exporters

**Agent:** Backend
**Type:** feat
**Summary:** Implemented on-device ONNX Runtime 1.32 pose engine, confidence-adaptive 1€ smoother, zero-lag 4th-order Butterworth filter, ISB/Grood-Suntay joint kinematics, 43-marker OpenCap synthesizer, OpenSim exporters, and optional Python FastAPI/DLT server.

**Details:**
- Integrated `com.microsoft.onnxruntime:onnxruntime-android:1.32.0` (`OnnxRtmPoseEngine.kt`) with NNAPI & multi-threaded CPU XNNPACK execution providers, bilinear CHW ImageNet normalization, RTMPose SimCC dual-axis Gaussian peak decoding, COCO-17 -> 33 landmark lifting, and `BiomechanicalReferenceSimulator` fallback.
- Fixed HJC coordinate-origin offset discovered by T-pose unit tests: separated acetabular hip landmark centering in `JointAngleCalculator.kt` from inverse Harrington (2007) ASIS/PSIS surface marker reconstruction in `OpenCapMarkerAugmenter43.kt`, eliminating a 9.4° phantom knee flexion bias.
- Implemented `TrcExporter.kt` (43-marker OpenSim `.trc`), `MotExporter.kt` (`LaiUhlrich2022` `.mot`), `BvhExporter.kt` (57-channel ZXY `.bvh`), and `JsonSessionExporter.kt` (v2.0 lossless archive).
- Built optional offline Python service (`backend/opencap_pipeline.py`, `backend/server.py`) with SVD Direct Linear Transformation (`triangulate_point_dlt`), velocity cross-correlation sync (`synchronize_streams`), and FastAPI/stdlib HTTP endpoints.
- Files touched: `app/src/main/java/com/kineticcap/mocap/domain/model/*`, `biomechanics/*`, `ml/*`, `export/*`, `data/SessionRepository.kt`, `backend/*`.

**Next:** Optimize Camera2 YUV pipeline & thermal throttling and complete Compose UI studio.

## 2026-12-01 15:10 — Camera2 keep-only-latest YUV pipeline, IMU gravity leveling, and thermal guard

**Agent:** Optimization
**Type:** perf
**Summary:** Built zero-allocation Camera2 analysis controller with `[30, 30]` FPS AE lock, hardware focal-length extraction, `Sensor.TYPE_GRAVITY` alignment, and `PowerManager` thermal frame-skipping.

**Details:**
- Implemented `CameraPoseController.kt` using `ImageReader(YUV_420_888, maxImages = 2)` + `acquireLatestImage()` keep-only-latest ring buffer and fixed-point ITU-R BT.601 2x downsampling into a pre-allocated `IntArray` with chroma buffer-limit clamping.
- Implemented `DeviceSensorAndThermalMonitor.kt` tracking live gravity pitch/roll and scaling inference rate (`1x` -> `2x` -> `3x` skip) on `THERMAL_STATUS_SEVERE/CRITICAL`.
- Documented latency budget (~15–19 ms NPU / ~24–30 ms CPU) in `docs/OPTIMIZATION_AND_PROFILING.md`.
- Note on CameraX vs Camera2: Used platform `android.hardware.camera2` directly (per `Android_OpenCap_Spec.md` Option A "CameraX or Camera2 capture") because sandbox network policy blocks uncached `androidx.camera` downloads and Camera2 exposes physical `LENS_INFO_AVAILABLE_FOCAL_LENGTHS` & `SENSOR_INFO_PHYSICAL_SIZE` natively.
- Files touched: `app/src/main/java/com/kineticcap/mocap/camera/*`, `docs/OPTIMIZATION_AND_PROFILING.md`.

**Next:** Deliver Compose UI with `/frontend-design` token system and execute full test verification.

## 2026-12-01 15:18 — Optical-instrument Compose UI (Portrait & Landscape) and automated test verification

**Agent:** Frontend
**Type:** feat
**Summary:** Created Jetpack Compose Capture Studio, Calibration, Sessions/Waveforms/Export, and Settings screens with live anatomical goniometer sector arcs and verified 14 Android JUnit + 4 Python backend tests plus signed APK packaging.

**Details:**
- Designed custom optical-instrument visual language (`ObsidianSlate #10161D`, `GoniometerPanel #18222D`, colorblind-safe bilateral `SagittalTeal #19B3A6` Right vs `ContralateralAmber #F08C3A` Left, `tnum` tabular numerals, active-voice sentence-case copy).
- Built `PoseGoniometerCanvas.kt` (sub-pixel `ViewportCoordinateMapper`, confidence-weighted bones, joint-angle sector arcs, CoM plumb line, optional 43-marker cloud) and `KinematicsWaveformChart.kt` (interactive scrubbable bilateral trace).
- Supported both Portrait (`NavigationBar` + bottom control dock) and Landscape (`NavigationRail` + side telemetry panel) orientations.
- Verified `assembleDebug` (`app-debug.apk`), `apksigner verify`, 14 Android JUnit tests, and 4 Python `unittest` tests; authored `scripts/run_device_validation.ps1` and `docs/TEST_AND_VALIDATION_REPORT.md` for host USB device execution.
- Files touched: `app/src/main/java/com/kineticcap/mocap/MainActivity.kt`, `ui/**`, `app/src/test/**`, `scripts/*`, `docs/TEST_AND_VALIDATION_REPORT.md`, `README.md`.

**Next:** Commit atomic milestones and tag `v1.0.0-mvp` under `saurav997`.

## 2026-12-02 00:10 — Handoff & Continuity Start

**Agent:** Orchestrator
**Type:** research
**Summary:** Resumed as Lead Continuity Engineer, re-read the living spec and the seven Research Completeness Prompts, and recorded the gap between committed history and the dirty working tree.

**Details:**
- Cursor session `2003b51b-2ca5-439c-aa72-bde9da5d7adb` is not on this machine (`session_reader` returned no sessions). Continuity is from `.wayfinder/log.md`, git history, and the current tree.
- Living spec `Android_OpenCap_Spec.md` is v2.0 and no longer contains the prompt text. All seven prompts still live in `Android_OpenCap_Spec (1).md` (reverse engineering, features, open-source alternatives, overall perfection, app architecture, roadmap, references). v2.0 already folded in Harrington HJC, FPPA, LSI, segmental CoM, IMU gravity alignment, and the Falisse 2025 enhancer as a cited target.
- HEAD is `8720d23` (`feat(backend): add FastAPI DLT triangulation server...`, 2026-12-01). Five commits exist on `master`. No `v1.0.0-mvp` tag. `gh` active account and `git config user.name` are `saurav997` (email `saurav997@users.noreply.github.com`).
- Uncommitted work on top of HEAD: about +2825/−922 across 33 tracked files, plus untracked `MediaPipePoseEngine.kt`, `CsvExporter.kt`, `app/src/androidTest/`, `docs/device_screens/`, and `scripts/audit_local_m2.ps1`. The camera path in the working tree is CameraX 1.4.1 plus Camera2Interop, which supersedes the committed Camera2-only controller.
- Not done this turn: no code edits, no commit, no tag, no test re-run. Device USB validation remains unexecuted; the tester report says the sandbox could not bind `adb`.

**Next:** Review the dirty tree, re-run unit tests, then make atomic commits. Hold the `v1.0.0-mvp` tag until a physical-device pass. Highest product gaps after that: trained marker augmenter (current 43-marker set is anthropometric), real OpenSim scale/IK, session video recording, and on-phone FPS/thermal evidence.

## 2026-12-02 00:25 — Atomic commits of the CameraX and MediaPipe wave

**Agent:** Orchestrator
**Type:** feat
**Summary:** Split the dirty tree into five commits after 19 JVM tests and 4 Python tests passed. Left scratch logs untracked.

**Details:**
- `d8936e9` chore(build): CameraX 1.4.1, MediaPipe tasks-vision 0.10.21, androidTest runner, offline-only local Maven.
- `88a7890` feat(biomech): camera-frame gravity mapping and shoulder angles, with `BiomechanicsAndKinematicsTest`.
- `89bfb1f` feat(backend): session MOT processing and CORS on the local server.
- `092a8ca` feat(capture): CameraX studio, MediaPipe engine, ONNX letterbox, CSV export, instrumentation test.
- `679df65` docs(validation): spec, reports, device screenshots, validation scripts.
- Host evidence before the commits: `testDebugUnitTest` BUILD SUCCESSFUL (10 + 5 + 4 tests, 0 failures) and `python -m unittest discover -s backend/tests` (4 tests, OK).
- Not committed: `build_log.txt`, `deps.txt`. No tag. No push. Tablet `SM_X406B` (`R5GL70YS0LX`) was attached and had not been exercised yet.

**Next:** Run the `kineticcap-e2e` workflow: host tests, pipeline audit, then `connectedDebugAndroidTest` on the attached tablet. Fix only a proven failure. Hold `v1.0.0-mvp`.

## 2026-12-02 00:48 — End-to-end workflow run, host green, tablet absent

**Agent:** Tester
**Type:** test
**Summary:** Ran `kineticcap-e2e` after the atomic commits. Host tests passed. The USB tablet was gone before instrumentation, so the on-device suite did not run.

**Details:**
- Workflow file: `.grok/workflows/kineticcap-e2e.rhai`, commit `a6d1457`. Smoke check passed on the canned failure path only. The live run then executed host tests, three parallel audits, the device check, and a no-edit repair.
- Host: JVM `testDebugUnitTest` 19 tests, 0 failures, BUILD SUCCESSFUL. Python `unittest` 4 tests, OK.
- Device: `adb devices -l` listed no device in state `device`. Serial `R5GL70YS0LX` (`SM_X406B`) had been attached earlier in the session and was gone by this phase. `connectedDebugAndroidTest` failed with `DeviceException: No connected devices`. No source files were changed.
- Audit recorded 8 gaps and 0 device-test blockers. They were not independently re-checked in this entry: landscape HUD telemetry, preview-crop versus overlay mapping, in-session rotation, missing MediaPipe Heavy asset, Harrington hip-center marker names, femoral axial hip rotation, no RTMW3D/ViTPose path, and integer rather than sub-frame multi-keypoint sync.
- No `v1.0.0-mvp` tag. No push.

**Next:** Reconnect the tablet with USB debugging and run `/kineticcap-e2e`. Hold the tag until `RealDevicePipelineInstrumentationTest` passes.

## 2026-12-02 01:05 — Published master to saurav997/KineticCap

**Agent:** Orchestrator
**Type:** feat
**Summary:** Created the public GitHub repository under `saurav997` and pushed `master`.

**Details:**
- Remote: `https://github.com/saurav997/KineticCap.git`, branch `master` tracking `origin/master`.
- `gh` active account was `saurav997`. No force push. `build_log.txt` and `deps.txt` stayed untracked.
- No `v1.0.0-mvp` tag.

**Next:** Reconnect the tablet and run the instrumentation tests before tagging.

## 2026-12-02 01:12 — Calm capture UI, guide, icon, and opening ring

**Agent:** Frontend
**Type:** feat
**Summary:** Rebuilt the chrome around one joint number and a short guide, and added a launcher icon plus a single opening ring.

**Details:**
- Night palette `#14161C` / paper `#F3F1EC`. Teal and amber stay on the right and left limbs only. The knee angle is a serif hero. Record is one circle.
- New stops: Guide (`TutorialCatalog`, revision 1) and an opening ring that skips when animator duration scale is 0. Splash uses `Theme.SplashScreen` and `ic_splash_ring`.
- Adaptive icon: `mipmap-anydpi-v26/ic_launcher.xml`.
- Tabs are Record, Setup, Sessions, Guide, Settings. `UiTreeWalkTest` clicks each tag. `TutorialCatalogTest` passed on the JVM.
- Workflow `.grok/workflows/update-tutorial.rhai` is the path for adding a guide step after a feature. Smoke check passed on the canned path only.
- `assembleDebug` succeeded. On `SM_X406B`, `UiTreeWalkTest` passed. Screenshots of Guide, Record, Setup, and Settings were reviewed. The session figure is clipped to its card in a follow-up build; the tablet disconnected before that screen was photographed again.
- Skill search favored generic Material kits. This pass followed the frontend-design brief and Whoop’s quiet layout instead of installing one.

**Next:** Reconnect `SM_X406B` and run `UiTreeWalkTest`, then look at each screen.

## 2026-12-02 01:52 — Widest camera zoom and an armature title

**Agent:** Frontend
**Type:** feat
**Summary:** Both cameras open at the widest field of view they can make, and the name walks in as joints on a bone.

**Details:**
- `CameraPoseController` picks the shortest focal length for the facing, then sets linear zoom to 0. Pinch scales the ratio inside min and max. The Record slider runs from Wide to a closer view.
- Guide step `zoom` added. `TutorialCatalog.revision` is 2. `CameraZoomMathTest` and `TutorialCatalogTest` passed.
- Opening draws KineticCap letter by letter, linked by a bone, and covers the navigation. Reduced motion shows the settled word.
- Motion-title skills found online are for video and 3D, not Compose, so the opening stays in the app.
- On `SM_X406B` the Record screen showed "Widest view" with the slider at the wide end. A mid-walk frame showed the first letter before the splash had fully handed off.

**Next:** Pinch and the slider on the front camera the next time the tablet is in hand. Hold the version tag.

## 2026-12-02 01:57 — Opening: ring drops, name takes its place

**Agent:** Frontend
**Type:** feat
**Summary:** The opening ring now holds the splash position, eases downward, and the name walks into the spot it left.

**Details:**
- The sequence plays on every launch. The old `opening_played` skip is gone, which is why later launches showed only the splash icon.
- On `SM_X406B`, one frame shows the ring alone in the center. The next shows KineticCap in that same place and the ring below it.

**Next:** Leave the opening as this two-beat move unless the drop distance needs a tweak on a phone.

## 2026-12-02 02:10 — Handoff after the calm studio, zoom, and opening

**Agent:** Orchestrator
**Type:** feat
**Summary:** Split the uncommitted studio work into five commits and left this log as the takeover note. `master` is ahead of `origin/master` and has not been pushed.

**Details:**
- Remote: `https://github.com/saurav997/KineticCap.git`. `gh` account and `git config user.name` are `saurav997`. No `v1.0.0-mvp` tag. Do not tag until a fresh device pass of `RealDevicePipelineInstrumentationTest`.
- New commits, oldest first: `b6e38ea` quiet chrome, `75fb104` widest zoom, `ae902ed` guide plus dropping title, `5d50e9c` `update-tutorial` workflow, `fd3104e` tablet screenshots. This handoff commit follows them.
- App: `com.kineticcap.mocap`. Tabs are Record, Setup, Sessions, Guide, Settings (`UiDestination`). Palette is night `#14161C` and paper `#F3F1EC`. Teal is the right limb, amber is the left. The hero number is the knee.
- Opening, every launch: splash ring holds center, eases down, KineticCap walks into the vacated spot (`OpeningRing.kt`). Reduced motion shows the settled name. Do not restore the `opening_played` skip.
- Zoom: `CameraPoseController` picks the shortest focal length for the facing and sets linear zoom to 0. Pinch on Record and Setup. Wide slider on Record. `CameraZoomMathTest` passed. Front-camera pinch was not photographed.
- Guide: `TutorialCatalog` revision 2, including step `zoom`. New user-facing features go through `.grok/workflows/update-tutorial.rhai` with `args.feature`. `TutorialCatalogTest` passed. `UiTreeWalkTest` passed earlier on `SM_X406B` (`R5GL70YS0LX`) before the opening rewrite.
- Host evidence still standing from earlier the same day: JVM `testDebugUnitTest` 19 tests, Python unittest 4 tests. Those were not re-run after the opening rewrite.
- Left untracked on purpose: `build_log.txt`, `deps.txt`.
- Still open: trained marker augmenter, real OpenSim scale and IK, session video, MediaPipe Heavy asset, and a phone-width check of the five-tab bar and the opening drop.

**Next:** Push `master` only if asked. Re-run `UiTreeWalkTest` and `RealDevicePipelineInstrumentationTest` on the tablet before any tag.

## 2026-12-02 02:40 — README pictures and a Wayfinder rule that updates it

**Agent:** Orchestrator
**Type:** docs
**Summary:** Rewrote the README from the shipped feature list and required every Wayfinder invocation to update that README with the log.

**Details:**
- README sections follow `readme-blueprint-generator` (github/awesome-copilot, 9.8K installs). This repo has no `.github/copilot` docs, so the sections were filled from source.
- Generated pictures live in `docs/readme/`: Record with a teal and amber armature, plus Setup, Sessions, Guide, and Settings.
- `.cursor/skills/wayfinder/SKILL.md` now says every invocation updates `README.md` in the same pass as `.wayfinder/log.md`.
- Unfinished, and described as unfinished in README `## Not finished` and `## Wayfinder notes` (2026-12-02 02:40): trained marker augmenter, real OpenSim scale and IK, session video.

**Next:** Keep the README note in the same edit as the next log entry. Do not push unless asked.

## 2026-12-02 03:20 — Email sync, Room outbox, and the six-role handoff

**Agent:** Orchestrator
**Type:** feat
**Summary:** Email accounts sync through an offline outbox. Room is the local copy. Firebase skills and android-battery-optimizer were not on the quality bar, so the local Wayfinder logger and the repo workflow runner were used. The six roles continued their predecessors and were told to read the latest Wayfinder entries first.

**Details:**
- Skills: `npx skills find` for Firebase and for Android battery returned no skill at or above 1K installs. `android-battery-optimizer` was not in the results. Closest used skills are this repo's Wayfinder logger and `.grok/workflows/kineticcap-e2e.rhai` for orchestration. `readme-blueprint-generator` (github/awesome-copilot, 9.8K installs) still governs the README sections.
- Swarm, each continuing the named predecessor and required to read the latest Wayfinder entries before starting: Frontend Agent (predecessor: Frontend Agent), Backend / ML Pipeline Agent (predecessor: Backend / ML Pipeline Agent), CPU/GPU/Camera Optimization Agent (predecessor: CPU/GPU/Camera Optimization Agent), Science Researcher Agent (predecessor: Science Researcher Agent), Tester Agent (predecessor: Tester Agent), Battery Optimization Agent (new track; no battery skill qualified).
- Schema: Firestore `users/{uid}/sessions/{id}` and `users/{uid}/settings/pipeline` store plain JSON (`SessionSyncRecord`, `SettingsSyncRecord`): id, title, activity tag, times, fps, frame count, model name, peak knee flexion left and right. Pose frames stay in the local JSON file. Room tables `sync_sessions`, `sync_settings`, `sync_outbox`, `sync_owner` are the local source of truth for that metadata. Rules in `firebase/firestore.rules` allow read and write only when `request.auth.uid == userId`.
- Battery: `AccountSyncWorker` is a 15-minute WorkManager job that requires a network, uses exponential backoff from 30 seconds, and does not start the camera or a pose model. `SyncBackoff.runsCameraOrPose` is false.
- Gaps: the human must follow `docs/FIREBASE_SETUP.md` and add `app/google-services.json`. Google Sign-In is not required. Storage rules exist but uploads are not required. No iOS app. Trained marker augmenter, real OpenSim scale and IK, and session video are not finished.
- Tester Agent: `AccountSyncTest` drives `OutboxDrainer` and `RoomAccountStore` (offline hold, ordered drain, remote snapshot into Room, backoff, owner-only rules file, guide copy). Device signup was not claimed here; see the captured adb note in the same change.

**Next:** Do not push. Re-run device signup only after `google-services.json` is in `app/`.

## 2026-12-02 03:30 — Remote snapshots land in Room and the session list

**Agent:** Orchestrator
**Type:** feat
**Summary:** Existing session files are copied into Room once, and a signed-in phone applies the account's Firestore snapshot into Room and the session list.

**Details:**
- Skills stay the ones chosen at 03:20. `npx skills find` had no Firebase skill and no `android-battery-optimizer` at or above 1K installs. Closest skills are this repo's Wayfinder logger and `.grok/workflows/kineticcap-e2e.rhai`.
- Swarm, each continuing the named predecessor and required to read the latest Wayfinder entries before starting: Frontend Agent (predecessor: Frontend Agent), Backend / ML Pipeline Agent (predecessor: Backend / ML Pipeline Agent), CPU/GPU/Camera Optimization Agent (predecessor: CPU/GPU/Camera Optimization Agent), Science Researcher Agent (predecessor: Science Researcher Agent), Tester Agent (predecessor: Tester Agent), Battery Optimization Agent (new track; no battery skill qualified).
- Schema is unchanged. Firestore `users/{uid}/sessions/{id}` and `users/{uid}/settings/pipeline` store plain JSON payload strings. `SnapshotMerger` decodes them. `OutboxDrainer.applyRemote` writes Room only when the owner uid is non-blank and `updatedAtEpochMs` is newer. `SessionRepository.applyCloudPayloads` updates the session file the list reads and keeps pose frames already on this phone. A deleted snapshot removes that file. `loadAllSessions` enqueues a JSON trial only when Room has no row for that id.
- `FirebaseSyncGateway.listen` watches the session collection and `settings/pipeline`. `AccountSyncWorker` pulls, applies, then drains. It still does not open the camera or a pose model. Backoff still starts at 30 seconds.
- Tester Agent: `AccountSyncTest` covers the payload path into Room and the session file, a blank owner, an older snapshot, a delete, and the one-time JSON import. `:app:testDebugUnitTest` was BUILD SUCCESSFUL (exit 0, 6m 41s) with no `google-services.json`.
- Battery: `adb devices -l` showed `R5GL70YS0LX` (`SM_X406B`) in state `device`. A point sample while USB powered read level 100, dumpsys temperature 249, thermal status 0. `app/google-services.json` is absent, so a 5–10 minute recording-plus-sync profile was not run. No milliamp-hour delta was computed.
- Gaps: the human still follows `docs/FIREBASE_SETUP.md`. Signup on two devices was not run. Google Sign-In and Storage uploads stay optional. No iOS app. Trained marker augmenter, real OpenSim scale and IK, and session video are not finished.

**Next:** Push `master` to `origin` for `saurav997`. Device signup waits on `app/google-services.json`.

## 2026-12-02 04:05 — Two-phone triangulation spec

**Agent:** Researcher
**Type:** research
**Summary:** Two-phone triangulation is specified and not built. The spec is `docs/MULTICAMERA_ANDROID_SPEC.md`.

**Details:**
- The request is multicamera sync that starts with Android phones only and ends in an in-app triangulated trial. Firebase account sync is a different feature and is unchanged.
- Today each phone records alone. `triangulate_point_dlt` and `synchronize_streams` live in `backend/opencap_pipeline.py`. The app does not call them. `synchronize_streams` is an integer lag on one series.
- The spec makes one phone the hub and one the guest on the same Wi-Fi, aligns six joints to a fraction of a frame, solves the camera pair, scales to body height, and writes a `CaptureSession` with `reconstruction = TwoPhoneDlt`. Monocular recording stays the default. Rejected points stay missing rather than becoming the origin.
- Files: `docs/MULTICAMERA_ANDROID_SPEC.md`, a milestone pointer in `Android_OpenCap_Spec.md`, this log, and the README note. No capture code was changed.

**Next:** Build phase A (the Kotlin math and the JVM fixtures) before any hub UI.

## 2026-12-02 04:24 — Fixed RTMPose SimCC confidence gate and proved full host + SM_X406B e2e green

**Agent:** Tester
**Type:** fix
**Summary:** Fixed RTMPose-m SimCC peak-confidence gating in `OnnxRtmPoseEngine` and verified all 31 JVM tests, 4 Python backend tests, and all 4 physical-device instrumentation tests passing on Samsung `SM_X406B`.

**Details:**
- Audited all 21 Grok 4.7 commits (`d8936e9`..`565cf0e`): CameraX 1.4.1 + widest-FOV pinch/slider zoom, MediaPipe Lite/Full/Heavy fallback, ONNX letterbox + temporal ROI, calm night/paper UI (`#14161C` / `#F3F1EC`) with dropping opening ring and armature title, 5-stop navigation + `TutorialCatalog` rev 2, `.grok/workflows/` (`kineticcap-e2e.rhai`, `update-tutorial.rhai`), and Room + WorkManager + Firestore offline-outbox sync.
- Found a real device failure when running `RealDevicePipelineInstrumentationTest` on `SM_X406B` (`R5GL70YS0LX`, Android 16): `OnnxRtmPoseEngine` returned `0` landmarks on `test_human_pose.jpg` because `rtmpose_m_256x192.onnx` SimCC Gaussian targets (`σ = 6` bins) raise per-axis `std` (`~0.23`), making real human joint `Z` average `3.48` (`prominence ≈ 0.60–0.90`) while blank gray frames have tiny `std` (`prominence ≈ 0.13`, `Z ≈ 5.56`). Pure `(zScore - 3.3) / 2.2` crushed real human confidence to `~0.14` (`< 0.24` blank-frame gate).
- Updated `OnnxRtmPoseEngine.subpixelPeakWithSoftmaxConfidence` to gate unnormalized SimCC logits by peak prominence (`(prominence - 0.22f) / 0.42f` with `zScore >= 2.0f`) while preserving `Z`-score scaling for probability-normalized exports, and added MMPose + blank-corner-spike regression assertions in `ExportersAndOnnxPipelineTest.kt`.
- Fixed `@OptIn(ExperimentalCamera2Interop::class)` on `CameraPoseController.shortestFocalMm` so `:app:lintDebug` passes with 0 errors.
- Synced `.agent/skills/wayfinder/SKILL.md` with `.cursor/skills/wayfinder/SKILL.md` so both agent harnesses enforce simultaneous `README.md` updates.
- Files touched: `app/src/main/java/com/kineticcap/mocap/ml/OnnxRtmPoseEngine.kt`, `app/src/main/java/com/kineticcap/mocap/camera/CameraPoseController.kt`, `app/src/test/java/com/kineticcap/mocap/ExportersAndOnnxPipelineTest.kt`, `.agent/skills/wayfinder/SKILL.md`, `.wayfinder/log.md`, `README.md`.
- Measured impact:
  - Host: `31/31` JVM/Robolectric tests + `4/4` Python backend `unittest` (`0.31s`), `0` failures.
  - Device (`SM_X406B`, `R5GL70YS0LX`): `4/4` `connectedDebugAndroidTest` green (`RealDevicePipelineInstrumentationTest` 3/3 + `UiTreeWalkTest` 1/1). MediaPipe Lite GPU `58.0 ms` (`17.2 fps`), MediaPipe Lite CPU `82.6 ms` (`12.1 fps`), MediaPipe Full GPU `53.9 ms` (`18.6 fps`), ONNX RTMPose-m NNAPI `68.7 ms` (`14.5 fps`, `kneeR=76.4°`, `kneeL=80.7°`). Live APK launch `TOTAL PSS = 297.9 MB`, `Thermal Status = 0` (`AP 31.8°C`, `SKIN 29.7°C`).
- Commit: `9e67b71` (`fix(ml): gate RTMPose SimCC confidence on logit prominence and verify SM_X406B e2e`).

**Next:** Proceed to Two-Phone QR DLT triangulation (`docs/triangulation_spec.md`), UI revamp, and immediate Firebase outbox draining.

## 2026-12-02 04:40 — QR trial id and on-device triangulation contract

**Agent:** Researcher
**Type:** research
**Summary:** The triangulation contract is `docs/triangulation_spec.md`. A QR code shares one trial id. The solve runs on the phone CPU. Documentation markdown now lives in `docs/`.

**Details:**
- `/find-skills` query `android camera qr triangulation documentation spec` returned no skill. Nothing was installed. The local Wayfinder logger is the record for this change.
- The previous draft used a 4-digit hub code. That is not what this contract does. The hub mints a UUID, draws `kineticcap://join?v=1&trialId=<uuid>`, and the guest scan stores that same id.
- Two Firebase accounts are not merged. The rules still allow only `request.auth.uid == uid`. Sign-in is optional. The same account may later upload the hub's metadata under that one uid.
- The solver is `com.kineticcap.mocap.multiview`: float structure-of-arrays, a 4×4 double SVD, `ButterworthFilter.filtfilt1D`, and a little-endian `KC2V` blob. Python stays the test oracle. The phone does not call the Python triangulation route.
- Markdown specs and reports moved from the repo root and from `docs/` into `docs/`. `README.md` stays at the root. Pictures stay in `docs/readme/`. Removed `docs/MULTICAMERA_ANDROID_SPEC.md`.

**Next:** Build phase A from `docs/triangulation_spec.md` before any QR screen.

## 2026-12-02 05:05 — Two-phone QR DLT triangulation, Daylight/Night UI revamp, and interactive tutorial overlays

**Agent:** Orchestrator
**Type:** feat
**Summary:** Implemented on-device two-phone QR + DNS-SD DLT 3D triangulation (`docs/triangulation_spec.md`), revamped the entire UI with Daylight lab (bright) and Night studio (dark) themes plus interactive OpenCap tutorial overlays replacing the static Guide tab, and wired immediate Room-to-Firebase outbox draining.

**Details:**
- Implemented `com.kineticcap.mocap.multiview` per `docs/triangulation_spec.md` §§1–10: SoA `PoseStreamSoA` + little-endian `KC2V` binary codec + strict `JoinQrCodec` (`kineticcap://join?v=1&trialId=<uuid>`), zero-alloc 64-bit 4×4 Jacobi SVD & Hartley-normalized 8-point Essential Matrix solver (`MultiviewLinearAlgebra`), 6-Hz Butterworth velocity cross-correlation + parabolic sub-frame sync + 5° IMU rig-movement guard + metric OpenSim axis alignment (`MultiviewTriangulator`), ZXing offline QR encoder/decoder (`QrPairingHelper`), and `_kineticcap._tcp` DNS-SD + TCP coordinator + 3-second pre-roll landmark ring (`TwoPhoneCoordinator`).
- Updated Python oracle `backend/opencap_pipeline.py::synchronize_streams` to match the 6-Hz Butterworth + parabolic sub-frame float definition (`docs/triangulation_spec.md` §6.2).
- Revamped frontend via `/frontend-design`: dual semantic token system (`DaylightLabColors` `#F4F7FA`/`#FFFFFF` & `NightStudioColors` `#12151B`/`#1A1E27` + `Match device`), removed standalone `GuideScreen.kt` (`Record`, `Setup`, `Sessions`, `Settings` 4-stop chrome), and built `MocapTutorialOverlay.kt` with live screen-driving OpenCap walkthrough + schematic rig/sync diagrams + persistent Settings `Tutorial mode`.
- Upgraded `SessionRepository`, `SyncModels`, and Room `KineticDatabase` (v2) to carry `trialId` + `reconstruction` (`TwoPhoneDlt` vs `Monocular`), keep guest monocular backups local-only (`enqueueCloudSync = false`), and immediately drain `OutboxDrainer` to Firebase Firestore whenever signed in and online.
- Consolidated engineering specifications into `docs/` (`triangulation_spec.md`, `Android_OpenCap_Spec.md`, `FIREBASE_SETUP.md`, reports).
- Verified `38/38` JVM/Robolectric tests (including all 8 JVM code-gate tests in `MultiviewTriangulationTest`), `4/4` Python oracle tests (Tests 9–10), `:app:lintDebug` (`0` errors), and `4/4` physical-device instrumentation tests (`RealDevicePipelineInstrumentationTest` + revamped `UiTreeWalkTest`) plus cold-start visual verification on Samsung `SM_X406B` (`R5GL70YS0LX`).
- Files touched: `docs/*`, `app/build.gradle.kts`, `app/src/main/AndroidManifest.xml`, `app/src/main/java/com/kineticcap/mocap/multiview/*`, `domain/model/PoseModels.kt`, `biomechanics/GravityAligner.kt`, `data/*`, `MainActivity.kt`, `ui/**`, `app/src/test/**`, `app/src/androidTest/**`, `backend/*`, `README.md`, `.wayfinder/log.md`.
- Commits: `2840590` (`feat(multiview)`), `0f262b8` (`feat(sync)`), `304e887` (`feat(ui)`), `10d470a` (`docs(readme)`).

**Next:** Provision `app/google-services.json` per `docs/FIREBASE_SETUP.md` for live cloud account testing, attach a second Android phone for hardware two-device Wi-Fi QR tests (§9 Tests 11–12), and tackle the remaining research backlog (trained marker augmenter, constrained OpenSim Scale/IK, and session video).

## 2026-12-02 10:56 — Rear-camera binding fix on SM_X406B and Android 16 16 KB ELF alignment

**Agent:** Orchestrator
**Type:** fix
**Summary:** Fixed rear-camera CameraX binding failure and duplicate `PreviewView` teardown race on Samsung Galaxy Tab S10 Lite (`SM_X406B`), and resolved Android 16's 16 KB page-size ELF compatibility warning across JNI dependencies.

**Details:**
- Diagnosed on connected `SM_X406B` (Android 16): `widestFacingSelector(frontCamera = false)` failed on Samsung's dual rear HAL layout (`0` and `56`), while `CameraPoseController.start()` had a silent `runCatching`, unvalidated `CONTROL_AF_MODE_CONTINUOUS_VIDEO`/`[30, 30]` AE range interop, and a duplicate `PreviewView` teardown race between `CaptureStudioScreen` (`key(...)`) and `MocapViewModel.updateSettings`.
- Hardened `CameraPoseController.kt` with `AtomicLong` generation tokens, structured `Log` diagnostics, hardware-validated `CONTROL_AF_AVAILABLE_MODES` and `CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES` selection, `FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER`, and multi-tier selector fallback (`widest` -> `DEFAULT_BACK_CAMERA`/`DEFAULT_FRONT_CAMERA` -> default resolution selectors).
- Stabilized `PreviewView` lifecycle in `CaptureStudioScreen.kt` + `MocapViewModel.kt` and added a clear `"Reference Twin active (camera paused) · Use live camera"` viewport banner when `BIOMECH_SIMULATOR` is selected.
- Upgraded `androidx.camera` to `1.5.3` and `com.google.mediapipe:tasks-vision` to `0.10.35` with `packaging.jniLibs.useLegacyPackaging = false` in `app/build.gradle.kts`, eliminating Android 16's 16 KB ELF compatibility popup on clean launches.
- Verified live on `SM_X406B`: clean `pm clear` launch shows zero OS compatibility popups, and both rear (`id=0`, `2.91 mm`, ~22–28 fps) and front (`id=1`, `2.12 mm`, ~25 fps) cameras stream and switch cleanly.
- Files touched: `app/build.gradle.kts`, `app/src/main/java/com/kineticcap/mocap/camera/CameraPoseController.kt`, `app/src/main/java/com/kineticcap/mocap/ui/screens/CaptureStudioScreen.kt`, `app/src/main/java/com/kineticcap/mocap/ui/MocapViewModel.kt`, `README.md`, `.wayfinder/log.md`.
- Commit: `bff5fb6` (`fix(camera): fix rear CameraX binding on SM_X406B and 16 KB ELF alignment`).

**Next:** Provision `app/google-services.json` per `docs/FIREBASE_SETUP.md` for live cloud account testing and run two-phone hardware trials on Wi-Fi.

## 2026-12-02 12:14 — Armature export (GLB/BVH/Rig JSON) & Blender 5.2 LTS add-on specification

**Agent:** Orchestrator
**Type:** research
**Summary:** Authored `docs/spec.md` specifying low-latency, zero-bloat Android 3D armature export (`.glb`, upgraded 3D `SO(3)` `.bvh`, `.rig.json`), a Blender 5.2.2 LTS retargeting & auto-weighting add-on (`blender/kineticcap_mocap/`), and a conflict-free 3-wave multi-agent execution plan.

**Details:**
- Audited `BvhExporter.kt`, `JsonSessionExporter.kt`, `SessionRepository.kt`, `SessionsAndExportScreen.kt`, and local host tooling (`Blender 5.2.2 LTS` at `C:\Program Files\Blender Foundation\Blender 5.2\blender.exe` and `adb.exe` with `SM_X406B` `R5GL70YS0LX`).
- Verified empirically on `Blender 5.2.2 LTS` that legacy `action.fcurves` was removed in Blender 5.0 in favor of Slotted Actions (`action.layers` / `action.slots` / `bpy_extras.anim_utils.action_get_channelbag_for_slot`), and documented the exact cross-version `compat.py` bridge in `docs/spec.md` §5.2.
- Selected pure-Kotlin little-endian Binary glTF 2.0 (`.glb`) + upgraded 57-channel `SO(3)` `.bvh` + `.rig.json` (`0 KB` native `.so` bloat, `0.0 ms` capture-loop impact, `< 5 ms` `ByteBuffer` write) over mobile C++ FBX/Assimp JNI (avoiding +15 MB APK bloat, Android 16 16 KB ELF alignment risk, and Blender's rejection of ASCII FBX, while offering 1-click binary FBX export inside the Blender add-on).
- Defined a 3-wave file-disjoint multi-agent swarm (Wave 1: Research/Oracle, Android Export, Blender Add-on, Battery/Perf Guard in parallel; Wave 2: Compose UI; Wave 3: JVM + `SM_X406B` ADB pull + headless `Blender 5.2.2 LTS` verification) plus a ready-to-paste stateless Master Orchestrator Prompt.
- Files touched: `docs/spec.md`, `README.md`, `.wayfinder/log.md`. No app runtime code changed yet.

**Next:** Execute Wave 1–3 of `docs/spec.md` to ship `.glb`/`.bvh`/`.rig.json` export and `blender/kineticcap_mocap/` verified on `SM_X406B` and `Blender 5.2.2 LTS`.

## 2026-12-02 13:10 — Armature export on the phone

**Agent:** Backend
**Type:** feat
**Summary:** Sessions exports a glTF armature, a 3D BVH, and a rig JSON from confirmed height. The Blender add-on is `blender/kineticcap_mocap/`. Capture does not run the exporter.

**Details:**
- `mux.sh which` found no multiplexer. `HERDR_ENV`, `REX_SESSION`, and `REX_BLOCK` were empty, so the work stayed in this session.
- `ArmaturePoseSolver` builds 18 parent-local unit quaternions from landmarks after the Butterworth position smooth. `GlbArmatureExporter` writes a little-endian glTF 2.0 binary. `BvhExporter` keeps 57 channels and fills them from those rotations. `RigJsonExporter` writes `kineticcap.armature.v1`.
- Sessions shows height and format chips, then shares the file. The solve is not on the camera thread and does not schedule a worker.
- `ArmatureExportTest`, `ExportersAndOnnxPipelineTest`, and `TutorialCatalogTest` passed (`:app:testDebugUnitTest`, BUILD SUCCESSFUL).
- The Blender add-on can import the three files, scale to height, bind an unrigged mesh, or bake onto a named rig. Headless Blender and the tablet export were not run in this pass.
- Files: `export/ArmatureHierarchy.kt`, `ArmaturePoseSolver.kt`, `GlbArmatureExporter.kt`, `RigJsonExporter.kt`, `BvhExporter.kt`, `SessionRepository.kt`, `SessionsAndExportScreen.kt`, `MocapViewModel.kt`, `ArmatureExportTest.kt`, `blender/kineticcap_mocap/`, `scripts/package_blender_addon.py`, `scripts/test_blender_headless.py`.

**Next:** Run `scripts/test_blender_headless.py` inside Blender 5.2 and pull a tablet `.glb` before calling the device gate done.

## 2026-12-02 13:16 — Armature gates on the tablet and in Blender

**Agent:** Tester
**Type:** test
**Summary:** The three armature gates passed. JVM tests and lint were green, the tablet wrote the three files, and Blender 5.2 imported them at 1.820 m.

**Details:**
- Gate 1: `:app:testDebugUnitTest :app:lintDebug` finished BUILD SUCCESSFUL in 8 minutes. After that, the glTF inverse-bind accessor count was corrected from 288 floats to 18 matrices, and `ArmatureExportTest` was run again and passed.
- Gate 2: `:app:connectedDebugAndroidTest` on `R5GL70YS0LX` (`SM-X406B`) passed all 5 instrumentation tests, including `exportsGlbBvhAndRigJsonAtConfirmedHeight`. The fixed build was installed again and that export test passed a second time. Pulled files: `captures/armature_device.glb` (41992 bytes, magic `glTF`), `captures/armature_device.bvh` (42599 bytes, starts `HIERARCHY`), `captures/armature_device.rig.json` (84288 bytes, schema `kineticcap.armature.v1`). Screenshot `captures/tablet_armature.png` shows Sessions with the armature card. `dumpsys thermalservice` reported Thermal Status 0. One `dumpsys meminfo` sample while the app was open reported TOTAL PSS 297605 KB. A second sample was empty because the process was no longer running, so no growth delta was computed.
- Gate 3: Blender 5.2.2 LTS exited 0. Unrigged import of both files reported height 1.820 m and 18 vertex groups. Mixamo bake reported 80 curves and 250 keys. Preview: `captures/blender_mocap_verified.png`. Log line: `KINETICCAP_BLENDER_OK`.

**Next:** Commit the armature export and the inverse-bind fix when asked. Do not tag `v1.0.0-mvp` from this pass.

## 2026-12-02 13:20 — Tutorial mode includes the armature export

**Agent:** Frontend
**Type:** feat
**Summary:** Tutorial mode includes the armature export step. The overlay draws the skeleton and the three file chips. The export commit is `8ce0000`.

**Details:**
- `TutorialCatalog` revision 6 adds step `export_armature` on Sessions. The body tells the person to confirm height and export glTF, BVH, or rig JSON. Existing sign-in, offline, and second-device sentences stay in the catalog.
- `MocapTutorialOverlay` draws that step as a teal and amber stick figure beside three file chips, instead of reusing the velocity trace.
- `TutorialCatalogTest` and `AccountSyncTest.guideExplainsSignInOfflineAndTheSecondDevice` passed.
- The exporter itself is commit `8ce0000` by `saurav997`: `feat(export): write a glTF armature, a 3D BVH, and a rig JSON`.

**Next:** Do not push unless asked. Do not tag `v1.0.0-mvp`.

## 2026-12-02 13:40 — Continue with Google

**Agent:** Frontend
**Type:** feat
**Summary:** Settings has Continue with Google. The Google account becomes the Firebase user id, and that id is the cloud folder. The debug app is installed on the tablet. `google-services.json` is still absent, so the picker cannot finish until Firebase has the SHA-1.

**Details:**
- `FirebaseSyncGateway.signInWithGoogle` uses Credential Manager and `GoogleAuthProvider`. After success it runs the same Room and Firestore sync as email sign-in. Sign-out clears that Firebase user.
- A Gmail address that already has a password account gets a plain sentence instead of a raw Firebase code. `GoogleAuthMessageTest` passed, as did the tutorial catalog and the existing guide-phrase test.
- The tutorial settings step now says to continue with Google. `docs/FIREBASE_SETUP.md` section 3b lists the SHA-1, the Web client, and publishing the OAuth consent screen.
- `:app:installDebug` installed `com.kineticcap.mocap` on `R5GL70YS0LX`. A completed Google sign-in was not run because `app/google-services.json` is not in the project.

**Next:** The human enables Google in Firebase, adds the SHA-1, replaces `google-services.json`, and rebuilds. Then Continue with Google can be tried on the tablet.

## 2026-12-02 13:50 — Sign in with Google is the account picker

**Agent:** Frontend
**Type:** feat
**Summary:** Sign in with Google uses the standard account picker. The app side is finished. The remaining work is the Firebase and Google Cloud setup in `docs/FIREBASE_SETUP.md` section 3b.

**Details:**
- The Settings button calls `GetSignInWithGoogleOption`, then `GoogleAuthProvider`, then the same Room and Firestore sync as email sign-in.
- No Web client id is hardcoded. It is read from `default_web_client_id` after `google-services.json` is added.
- Until that file exists, the button explains that the SHA-1 and the json are still required. It does not start the camera.

**Next:** Human steps only: enable Google, add SHA-1, download `google-services.json` into `app/`, publish the OAuth consent screen, rebuild.

## 2026-12-03 — Phyphox-style Lab spec

**Agent:** Researcher
**Type:** research
**Summary:** A Lab stop in the manner of phyphox is specified in `docs/phyphox_lab_spec.md` and is not built. Engineering notes now live in `docs/`.

**Details:**
- phyphox is the RWTH Aachen sensor lab. The spec lists its inputs, the quantities and units, and the built-in projects (raw sensors, mechanics, acoustics, timers, light, magnetism). KineticCap reimplements those measurements. The phyphox source is GPL and is not copied.
- Lab is a fifth stop with projects the person can add. Raw samples stay on the phone. Firestore, when configured, receives project and run summaries under `users/{uid}/labProjects` and `users/{uid}/labRuns`.
- Sensors run only while a project is playing, off the camera thread, and not together with the pose model. Audio and GPS start only for the projects that need them.
- Section 9 of the spec is the next duty, in order: Firebase sign-in on the tablet, schema rules for the new documents, a 5-minute battery reading on `R5GL70YS0LX`, then a CPU and allocation check.
- Markdown that was in `doc/` is now in `docs/`. Code comments that named those files point at `docs/`.

**Next:** Do not build Lab until section 9 step 1 has a real sign-in result, unless the work is only the local graph. Do not commit unless asked.

## 2026-12-03 — Lab acceleration compared with phyphox

**Agent:** Tester
**Type:** test
**Summary:** Lab shows acceleration with g in m/s². On the tablet, z and the absolute value sat next to phyphox. x and y were not a simultaneous sample.

**Details:**
- No multiplexer was running. The workflow `phyphox-lab` ran three read-only specialists. They agreed the sensor thread and 50 Hz path are in place, and that the full spec is not: no sample ring, no audio or GPS projects, no thermal stop, and no Lab documents in the outbox yet.
- `LabMathTest` and `TutorialCatalogTest` passed. The debug app is installed on `R5GL70YS0LX`.
- Phyphox Simple, Acceleration with g, after the person pressed start: x −0.02 m/s², y 0.56 m/s², z 9.85 m/s², absolute 9.87 m/s².
- KineticCap Lab, Acceleration with g, read immediately after switching back: x 0.393 m/s², y 0.948 m/s², z 9.776 m/s², absolute 9.849 m/s².
- z and the absolute value agree to about 0.1 m/s². x and y moved because the tablet was handled between the two screens. Both apps read `TYPE_ACCELEROMETER` in m/s². This is not a locked simultaneous capture.

**Next:** Hold the tablet still and sample both apps in the same second before calling the match exact. Then add the remaining Lab projects and the Firebase run summary.

## 2026-12-03 — Lab attitude

**Agent:** Frontend
**Type:** feat
**Summary:** Lab includes Attitude: yaw, pitch, and roll from the rotation sensor. The tutorial has a step for it. Inclination remains pitch and roll from gravity only.

**Details:**
- Attitude was not in the built Lab list. Inclination was. Attitude now uses `TYPE_ROTATION_VECTOR` and shows yaw, pitch, and roll in degrees.
- Tutorial revision 9 adds `lab_attitude`. The Lab checklist mentions Attitude.
- A level quaternion `(0, 0, 0, 1)` is yaw 0, pitch 0, roll 0 in `LabMathTest`.

**Next:** Install this build on the tablet and play Attitude next to phyphox Attitude if that experiment is present. Do not commit unless asked.

## 2026-12-03 — Lab instrument panel

**Agent:** Frontend
**Type:** feat
**Summary:** Lab now leads with a live instrument: a teal trace, large tabular numbers, and the project list underneath.

**Details:**
- The selected measurement sits in a panel at the top. Numbers use the studio tabular face. Stop sits on that panel.
- The trace updates about 15 times a second. The sensor thread is unchanged.
- The active project is filled teal. The list stays in sentence case.

**Next:** Do not commit unless asked.

## 2026-12-03 — Lab frame and scales

**Agent:** Frontend
**Type:** feat
**Summary:** The open Lab measurement draws its frame, a named value scale, and a short time scale.

**Details:**
- Vector projects draw the device triad. Teal is +x, amber is +y, the dot is +z out of the screen. The triad follows the hardware axes when the display turns.
- Inclination and attitude use the same angle math as the numbers. Pressure, light, and proximity name the quantity and skip the triad.
- The graph is labeled with the plotted quantity and unit. Tick numbers include the low sample, the high sample, and the current value. Time runs from about −(n−1)/rate to 0.
- `LabGraphTest` and `LabMathTest` passed. The tablet shows the frame on acceleration and the illuminance scale on light.

**Next:** Do not commit unless asked.

## 2026-12-03 — Lab scale reads upward

**Agent:** Frontend
**Type:** fix
**Summary:** Lab tick numbers now sit on the graph with the larger value at the top, and the device triad shows which way the measured vector points.

**Details:**
- `labTickPlaces` puts the highest tick at the top of the plot. The labeled ticks are the low sample, the high sample, and the current value. The trace uses the same padded ends, so the line does not sit on the border.
- Time is still `−(n−1)/rate` on the left and `0` on the right.
- Vector and inclination figures draw arrowheads on +x and +y. A ring means the vector points out of the screen; a cross means it points in. Pressure, light, and proximity still name the quantity and skip the triad.
- `LabGraphTest` (6) and `LabMathTest` (5) passed, failures 0. The new case is `tickPlacesPutTheHighValueAboveTheLowValue`.

**Next:** Do not commit unless asked.

## 2026-12-03 — Lab scale checked on the tablet

**Agent:** Tester
**Type:** test
**Summary:** Lab unit tests now lock every built-in name, unit, and rate span, and the tablet shows the frame with the high tick at the top.

**Details:**
- `LabGraphTest` asserts each built-in quantity and unit, a time span of `(n−1)/rate`, and Natural plus Quarter display turns. Six graph tests and five math tests passed.
- Installed `app-debug.apk` on `R5GL70YS0LX` only. Acceleration shows the triad and `−1.90s` to `0`. Light names illuminance in lx with `−2.60s` to `0`.

**Next:** Do not commit unless asked.

## 2026-12-03 — Lab axes follow the display turn

**Agent:** Frontend
**Type:** fix
**Summary:** A turned display keeps +X and +Y on the hardware edges, and a new Lab project no longer shows the previous sensor.

**Details:**
- ROTATION_90 draws +X up and +Y left. ROTATION_270 draws +X down and +Y right. Natural and 180 were already right.
- Starting a project clears the sample buffer and the on-screen x, y, z, and w. Attitude uses one quaternion w for the numbers and the figure.
- `LabGraphTest` and `LabMathTest` passed, including `aMissingQuaternionWIsZeroWhenTheVectorIsAlreadyUnitLength`.

**Next:** Do not commit unless asked.

## 2026-12-03 — Lab sample stays with its sensor

**Agent:** Backend
**Type:** fix
**Summary:** Switching a Lab measurement waits for the old sensor thread, then ignores any sample that belongs to the previous registration.

**Details:**
- `stop` joins the handler thread before clearing the buffer. Writes and ticker reads both check the registration id.
- A queued acceleration sample cannot become the first light reading. `LabSampleBufferTest` covers that case. Graph and math tests still pass.

**Next:** Do not commit unless asked.

## 2026-12-03 — Record warns when the phone moves

**Agent:** Frontend
**Type:** feat
**Summary:** Record shows whether the phone is still, using the gyroscope, and the session sync document carries that verdict.

**Details:**
- The research note `docs/research/opencap-parity/17-capture-qc.md` calls the gyroscope the check gravity cannot do, because a pan about vertical does not change the gravity vector.
- A one-second window of about 2 degrees says "Hold the phone still." The saved session is WARN with "Camera moved". No gyroscope falls back to gravity and says so.
- The verdict is inside the session payload and also written as `qcStatus` and `qcReasons` on `users/{uid}/sessions/{id}`. Owner-only rules are unchanged.
- The guide step is `camera_still`.

**Next:** Install on the phone once USB debugging is allowed. Do not commit unless asked.

## 2026-12-03 — A pan stops a two-phone solve

**Agent:** Backend
**Type:** fix
**Summary:** A gyroscope pan during a two-phone take is sent as a moved camera, so the hub refuses the solve.

**Details:**
- `camerasMovedForSolve` is true when gravity drifts more than 5° or the still check says "Camera moved".
- The phone then writes a non-finite start gravity on the landmark stream. The existing solver already stops on that.
- A phone with no gyroscope and a level rig can still solve. The guest says the hub will not solve a moved trial.

**Next:** Leave the phone alone until the call ends. Do not commit unless asked.

## 2026-12-03 — Record warns when the feet leave the frame

**Agent:** Frontend
**Type:** feat
**Summary:** Record says "Feet out of view" from the pose already running, and a take that loses the feet is marked on the synced session.

**Details:**
- Ankles and heels must sit inside a 3% margin once a shoulder or hip is visible. An empty preview stays quiet.
- No new sensor and no second model. The check runs on the landmarks each frame already has.
- At least a tenth of the posed frames must lose the feet before the saved session gets the reason. That reason joins `qcReasons` on the existing Firebase session document.

**Next:** Ready for the phone when the user connects it. Do not commit unless asked.

## 2026-12-03 — Record warns before the device overheats

**Agent:** Frontend
**Type:** feat
**Summary:** Record shows "Device hot" from the system's thermal forecast, and a hot take is marked on the synced session.

**Details:**
- `getThermalHeadroom` is read every five seconds, which is slower than the platform's once-a-second limit. A forecast of 0.85 or an already severe status shows the warning.
- No new sensor and no second model. The existing thermal guard still drops the frame rate when the status is severe.
- The reason "Device hot" joins `qcReasons` on the existing Firebase session document.

**Next:** Ready for a device test when the user connects the tablet. Do not commit unless asked.

## 2026-12-03 — Capture QC spec marks the shipped checks

**Agent:** Docs
**Type:** docs
**Summary:** The capture quality spec now says which of its checks are in the app.

**Details:**
- `docs/research/opencap-parity/17-capture-qc.md` is partial. The gyroscope still check, the feet warning, and the device-hot warning are marked completed.
- The rest of that spec stays not built. The other research notes stay "research, not built."

**Next:** Do not commit unless asked.

## 2026-12-03 — Record warns when the head leaves the frame

**Agent:** Frontend
**Type:** feat
**Summary:** Record says "Head out of view" from the nose landmark the pose engine already produced.

**Details:**
- The nose must sit inside the same 3% margin as the feet once a shoulder or hip is visible. An empty preview stays quiet.
- No new sensor and no second model. A take is marked when at least a tenth of its posed frames lose the head.
- The reason joins `qcReasons` on the existing Firebase session document. The capture quality spec marks this check completed.

**Next:** Ready for a device test when the user connects. Do not commit unless asked.

## 2026-12-03 — Record watches light, frame rate, and length

**Agent:** Frontend
**Type:** feat
**Summary:** Record warns when the room is dark or the pose rate drops, and a take stops at five minutes.

**Details:**
- The light sensor is read on change. Under 20 lux shows "Too dark." A tenth of the readings during a take saves that reason.
- The live pose rate shows "Low frame rate." below 15 fps. The saved session uses the same line.
- Five minutes stops the recording and says "Time limit reached, trial saved." The reasons join the existing Firebase session fields.

**Next:** Ready for a device test when the user connects. Do not commit unless asked.

## 2026-12-03 — Ten more capture warnings

**Agent:** Frontend
**Type:** feat
**Summary:** Record now warns for shoulders, knees, distance, a blocked leg, phone tilt, aim, and a stalled frame. A single-phone take keeps one second of pre-roll, and Ready appears after one clear second.

**Details:**
- All ten use the pose, gravity, and timestamps already on the phone. No new model and no new high-rate sensor.
- Saved reasons join `qcReasons` on the existing Firebase session. Ready is only a live word.
- `docs/research/opencap-parity/17-capture-qc.md` lists every completed check.

**Next:** Ready for a device test when the user connects. Do not commit unless asked.

## 2026-12-03 — Capture warnings share one tally

**Agent:** Backend
**Type:** refactor
**Summary:** The take counters reset and report through one tally, and the Record chips share one composable.

**Details:**
- `TakeTally` replaces the duplicated counter blocks on single-phone and two-phone start.
- A confident toe outside the frame counts as feet out. A missing neutral pose is a warning on the same Firebase session fields.
- `docs/research/STATUS.md` lists the capture checks that are done and the twelve feature specs that are not, including why image motion, a second person model, and cloud processing stay out.

**Next:** Ready for a device test when the user connects. Do not commit unless asked.

## 2026-12-04 — Wave 0 sync, geometry, and twin provenance

**Agent:** Orchestrator
**Type:** fix
**Summary:** The research plan's first correctness fixes are in: local-only takes stay local, another account cannot drain the queue, the essential-matrix axis is a real cross product, and the reference twin cannot be saved as a trial.

**Details:**
- New research notes 01, 02, 16, 18, 19 and `opencap-parity/README.md` set Wave 0 before any new model or cloud job.
- `AccountSyncTest` passed, including the owner-queue and local-only reload cases. `SvdCrossTest` passed.
- The tablet was not visible to adb, so the on-device pass did not run.
- Files: SessionRepository, OutboxDrainer, KineticDatabase, PoseModels, PosePipelineCoordinator, MocapViewModel, MultiviewLinearAlgebra.

**Next:** Install on the tablet once USB debugging is visible.

## 2026-12-04 — Remote delete keeps the frames

**Agent:** Backend
**Type:** fix
**Summary:** A session deleted from another phone is moved to a 30-day local trash, and backup no longer copies sessions or the account database.

**Details:**
- `applyCloudPayloads` copies the JSON into `sessions/deleted` before removing it from the list.
- `loadAllSessions` drops trash older than 30 days.
- `data_extraction_rules.xml` and `backup_rules_legacy.xml` exclude `sessions` and `kinetic_account.db`.

**Next:** Confirm on the tablet that Record still opens. Do not push unless asked.

## 2026-12-04 13:00 — Performance and cleanup audit applied, verified on SM_X406B

**Agent:** Orchestrator
**Type:** perf
**Summary:** Applied the four-part optimization audit (capture path, data and sync, Compose UI, build) on branch `perf/audit-cleanup` and verified it on the tablet.

**Details:**
- Crash: a two-phone trial with a rejected point stored NaN and the session encoder threw on save. On-device files now use `AppJson.storage` (NaN allowed); exports and Firestore use strict `AppJson.wire`; the JSON export writes a missing point as 0 with confidence 0, TRC writes NaN (OpenSim reads it as missing). The hub save is guarded.
- Background work: sensors (on a `HandlerThread`, gyro 50 Hz with an O(1) rotation window), the reference-twin ticker and the Lab sensor run only while their screen is started (`setPoseScreenVisible`, Lab `ON_STOP`). Tablet: sensor unregistration logged on leaving Record and Lab; app CPU 0.0% after HOME.
- Twin frames: the fallback twin (camera starting, no person) was tagged LIVE and entered takes through the pre-roll; found on the tablet (18 simulated frames saved from an empty scene). Frames are LIVE only when a model measured a camera image; a take keeps the model it started with.
- Capture path: one native copy per frame into a reused bitmap (was four copies plus a 2x decimation, and `MPImage.close()` recycled a new bitmap every frame); thermal skip before any copy; sensor timestamps; ONNX reuses one direct input tensor, disables spinning, and defaults to XNNPACK (tablet: XNNPACK 68 ms vs NNAPI 108 ms); models are memory-mapped. MediaPipe Lite GPU 47.7 ms (was 58.0), Full GPU 47.1 ms (was 53.9); ONNX knee angles unchanged (76.4/80.7 deg).
- Storage: `SessionStore` keeps the take in `sessions/{id}.json` (written once) and a frameless header in `sessions/index/{id}.json` that the list reads; atomic writes; one process lock; undecodable files go to `sessions/corrupt/`. Demo sessions seed once per install.
- Sync: saving only queues (`SyncRunner`, one drain per process); compare-and-delete outbox rows; dead letters after 10 attempts; strictly-newer remote apply (own echo is a no-op); incremental pulls with a per-account cursor; the listener delivers changed documents only, skips pending writes, and re-attaches on error; 20 s network timeouts; validated networks only. Room keeps version 4, exports its schema, and drops the destructive fallback.
- UI: frame-rate state (`liveState`), Lab and playback moved out of `MocapUiState`; the overlay reads the frame in the draw phase; the root collects only the theme; settings and anthropometric saves are debounced; screen stays on while recording.
- Build: R8 and resource shrinking on release (dex 115 MB to 6.4 MB), phone ABIs only (release APK 153.6 MB, was 338 MB universal), targetSdk 36, debug keystore moved to `.signing/` (survives `clean`), unused dependencies and the local-m2 build hacks removed, tiny ONNX test fixture tracked.
- Tests: 75/75 JVM, 5/5 `connectedDebugAndroidTest` on `SM_X406B` (`R5GL70YS0LX`). Manual drive on the tablet: launch (1.6-1.8 s), Setup, Record (rear and front), empty-scene take refused, twin overlay, Sessions list/replay/TRC export, Lab, Settings theme and sliders, background idle. No crashes or ANRs in logcat.
- Not covered: two-phone capture (one device attached) and Firebase sync (no `google-services.json`). `connectedDebugAndroidTest` uninstalls the app when it finishes, which removed the demo data on the tablet.

**Next:** Run a two-phone trial with a second phone to check the hub save, and sync once `google-services.json` is added.

