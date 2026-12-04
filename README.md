# KineticCap

KineticCap is an open-source Android studio for markerless motion capture and 3D joint biomechanics. Stand in frame with one phone for instant monocular tracking, or pair **Two phones** over local Wi-Fi via a single QR scan for Stanford OpenCap-style multi-view DLT 3D triangulation directly on the hub phone's CPU.

## Technology Stack

- Kotlin and Jetpack Compose, `minSdk` 26 / `compileSdk` 37, Java 17 (`Daylight lab` bright mode, `Night studio` dark mode, and `Match device`, with 16 KB uncompressed JNI packaging for Android 16+)
- CameraX 1.5.3 with Camera2 physical lens intrinsics, hardware-validated AF/AE interop, tiered selector fallback, & widest-FOV zoom lock
- MediaPipe Tasks Vision 0.10.35 (`Lite`, `Full`, and `Heavy` fallback — 16 KB ELF page-size aligned)
- ONNX Runtime Android 1.32.0 (`RTMPose-m` SimCC + NNAPI / XNNPACK)
- On-device Two-Phone DLT 3D Solver (`com.kineticcap.mocap.multiview` — ZXing QR pairing, `_kineticcap._tcp` DNS-SD, `KC2V` binary transport, 6-Hz Butterworth sub-frame velocity sync, 8-point Essential Matrix, and 4×4 Jacobi SVD)
- Offline-first Room + WorkManager + Firebase Auth/Firestore sync (`com.kineticcap.mocap.data.sync`)
- Optional local Python service in `backend/`

## Project Architecture

The app has four focused destinations: Record, Setup, Sessions, and Settings. Instead of a static help tab, an interactive **tutorial overlay** launches on first open (and whenever **Tutorial mode** or the header tour button is tapped) to guide the user step by step across live screens through tripod placement, motionless neutral calibration, two-phone QR pairing, single arm-raise synchronization, OpenSim export, and the Sessions armature export of glTF, BVH, and rig JSON.

## Getting Started

Install Temurin 17 and an Android SDK that can build `compileSdk` 37. From the repo root:

```bat
gradlew.bat :app:assembleDebug
```

The debug APK is `app/build/outputs/apk/debug/app-debug.apk`. Python oracle and server checks run with:

```bat
python -m unittest discover -s backend/tests -v
```

## Project Structure

- `app/src/main/java/com/kineticcap/mocap/` — Android application root
- `app/src/main/java/com/kineticcap/mocap/multiview/` — On-device two-phone QR, DNS-SD, `KC2V` wire codec, sub-frame sync, and 4×4 SVD DLT solver (`docs/triangulation_spec.md`)
- `app/src/main/java/com/kineticcap/mocap/ui/` — Record, Setup, Sessions, Settings, `Daylight lab` / `Night studio` theme tokens, and interactive `MocapTutorialOverlay`
- `app/src/main/java/com/kineticcap/mocap/data/sync/` — Room ledger, exponential-backoff outbox drainer, and immediate + periodic Firebase Firestore sync
- `app/src/main/java/com/kineticcap/mocap/export/` — `.trc`, `.mot`, `.bvh`, `.csv`, and `.json` exporters
- `backend/` — optional local Python processing server & test oracle
- `docs/` — living engineering specifications (`Android_OpenCap_Spec.md`, `triangulation_spec.md`, `phyphox_lab_spec.md`, `FIREBASE_SETUP.md`, validation and research reports)
- `docs/spec.md` — stateless multi-agent specification for 3D armature export (`.glb`, `.bvh`, `.rig.json`) & Blender 5.2+ add-on integration
- `.cursor/skills/wayfinder/SKILL.md` & `.agent/skills/wayfinder/SKILL.md` — local change logger synchronized with this README

## Key Features

- **Four clean studio stops:** Record, Setup, Sessions, and Settings, styled in both **Daylight lab** (bright clinical white `#F4F7FA` / `#FFFFFF`) and **Night studio** (anodized optical slate `#12151B` / `#1A1E27`).
- **Live anatomical goniometer:** Record renders a joint armature overlay painting the right limb teal `#19B3A6` and the left limb amber `#F08C3A`, with goniometer arcs at the joints and a serif knee hero readout. Pose engines include MediaPipe Lite, MediaPipe Full, MediaPipe Heavy (falls back to Full when unstaged), RTMPose-m via ONNX, and the kinematic reference twin.
- **Widest optical framing:** Both front and rear cameras open at the widest field of view that lens facing supports. In `Single phone` mode, Pinch zooms the preview and the `Wide` slider adjusts framing.
- **Two-phone QR + DNS-SD 3D triangulation (`Two phones` mode on Record):**
  - Hub mints one UUID `trialId` and displays `kineticcap://join?v=1&trialId=<uuid>` as an on-device ZXing QR code while advertising `_kineticcap._tcp` with TXT `trialId`.
  - Guest scans the QR (or pastes the UUID fallback) and connects strictly to the matching `trialId` advert over Wi-Fi. Both phones lock rear widest zoom so camera matrix `K` stays fixed.
  - Either phone taps Record; both start together when the second phone taps Record, keeping a 3-second pre-roll landmark ring buffer so an early arm raise is preserved.
  - Facing the hub and raising both arms once locks sub-frame temporal alignment via 6-Hz Butterworth vertical velocity cross-correlation + parabolic refinement (`>= 0.4` lock gate) alongside a `5°` IMU tripod-movement guard.
  - Tapping Save on either phone stops both, streams a compact little-endian `KC2V` binary array to the hub, solves metric 3D coordinates (`Two-phone DLT`) off the camera thread, and opens the trial in Sessions.
- **Interactive OpenCap tutorial overlay:** Walks new users (or anyone enabling Tutorial mode in Settings) step by step across Setup, Record, Sessions, and Settings. The Sessions step shows the armature export: confirm height, then share glTF, BVH, or rig JSON.
- **Motionless calibration and armature export:** Setup captures height and mass plus a 3-second standing neutral pose so standing angles start near zero. Sessions replays trials and exports `.trc`, `.mot`, `.bvh`, `.csv`, `.json`, a glTF armature `.glb`, and a `.rig.json`. The armature card confirms height before the file is written. Export runs after the tap, not during capture. An optional local Python server can still accept a posted session.
- **Signature opening:** On launch, the splash ring eases down and the name walks into the spot it left (respecting system reduced-motion settings).
- **Seamless offline + Firebase multi-device sync:** Settings supports Sign in with Google and email with a password (`docs/FIREBASE_SETUP.md`). A Google account becomes the Firebase user id, and that id is the cloud folder. Room is the primary local store; changes save offline into `OutboxDrainer`, drain immediately to Firestore (`users/{uid}/sessions/{id}` and `users/{uid}/settings/pipeline`) whenever signed in and online (including `TwoPhoneDlt` `trialId` & `reconstruction` metadata, while keeping guest monocular backups local-only), and apply remote snapshots across signed-in devices. Pose frames remain private on the recording phone.

![Daylight lab bright mode on Samsung SM_X406B showing Two-phone 3D triangulation QR pairing and editorial serif knee readout](docs/device_screens/16_daylight_lab_hub_qr.png)

![Night studio dark mode on Samsung SM_X406B showing the interactive OpenCap multidevice tutorial overlay over Record](docs/device_screens/15_two_phone_tutorial_step.png)

![A person squatting while Record draws a teal and amber joint armature](docs/readme/record.jpg)

![A person using Setup, with height, mass, and a standing preview](docs/readme/setup.jpg)

![A person reviewing Sessions, with a squat replay and a knee waveform](docs/readme/sessions.jpg)

![A person changing Settings](docs/readme/settings.jpg)

## Development Workflow

Work on `master` under GitHub account `saurav997`. Every meaningful change invokes the Wayfinder skill, updating `.wayfinder/log.md` and `README.md` (`## Wayfinder notes`) in the same pass.

## Testing

- **Python oracle & server (`backend/tests`):**
  ```bat
  python -m unittest discover -s backend/tests -v
  ```
- **Android JVM & Robolectric (`app/src/test`):** `MultiviewTriangulationTest` (all 8 JVM code-gate checks from `docs/triangulation_spec.md` §9 + ZXing QR + TCP `KC2V` loopback), `AccountSyncTest`, `BiomechanicsAndKinematicsTest`, `ExportersAndOnnxPipelineTest`, `SignalFilteringAndOverlayTest`, `CameraZoomMathTest`, `TutorialCatalogTest`, and `ReadmeAndWayfinderSkillTest`.
  ```bat
  gradlew.bat :app:testDebugUnitTest
  ```
- **Connected Android hardware (`app/src/androidTest`):** `RealDevicePipelineInstrumentationTest` and `UiTreeWalkTest`.
  ```bat
  gradlew.bat :app:connectedDebugAndroidTest
  ```

## License

This repository does not yet contain a LICENSE file. Treat the license as unset until one is added.

## Not finished

These are not finished and are not shipped:

- trained marker augmenter is not finished.
- real OpenSim scale and IK is not finished.
- session video is not finished.

## Wayfinder notes

- 2026-12-02 02:40 — README pictures and a Wayfinder rule that updates it. Rewrote the README from the shipped feature list and required every Wayfinder invocation to update that README with the log.
- 2026-12-02 03:20 — Email accounts sync through an offline outbox. Room is the local copy. Firebase skills and android-battery-optimizer were not on the quality bar, so the local Wayfinder logger and the repo workflow runner were used. The six roles continued their predecessors and were told to read the latest Wayfinder entries first.
- 2026-12-02 03:30 — Existing session files are copied into Room once, and a signed-in phone applies the account's Firestore snapshot into Room and the session list. The same six roles continue their predecessors and still read the latest Wayfinder entries first.
- 2026-12-02 04:05 — Two-phone triangulation spec authored in `docs/MULTICAMERA_ANDROID_SPEC.md` before capture code changes.
- 2026-12-02 04:24 — Fixed RTMPose-m SimCC peak-confidence gating in `OnnxRtmPoseEngine` (`9e67b71`) and verified all 31 JVM tests, 4 Python backend tests, and all 4 physical-device instrumentation tests passing on Samsung `SM_X406B`.
- 2026-12-02 04:40 — Finalized QR trial ID and on-device 4×4 SVD DLT triangulation contract in `docs/triangulation_spec.md` and consolidated engineering markdown into `docs/`.
- 2026-12-02 05:05 — Implemented on-device two-phone QR + DNS-SD DLT 3D triangulation (`2840590`), wired immediate Room-to-Firebase outbox draining (`0f262b8`), and revamped the entire UI (`304e887`, `10d470a`) with Daylight lab (bright) and Night studio (dark) themes plus interactive OpenCap tutorial overlays replacing the static Guide tab.
- 2026-12-02 10:56 — Fixed rear-camera CameraX binding and `PreviewView` rebind races on Samsung `SM_X406B` (`bff5fb6`), added a one-tap `"Use live camera"` viewport banner when Reference Twin is active, and enabled 16 KB uncompressed JNI packaging (`CameraX 1.5.3`, `MediaPipe 0.10.35`) to eliminate Android 16's 16 KB ELF compatibility dialog.
- 2026-12-02 12:14 — Authored `docs/spec.md` defining the stateless multi-agent architecture, zero-allocation binary glTF 2.0 (`.glb`) + 3D `SO(3)` `.bvh` + `.rig.json` armature exporters, and Blender 5.2.2 LTS Slotted-Action retargeting & auto-weighting add-on (`blender/kineticcap_mocap/`).
- 2026-12-02 13:10 — Sessions exports a glTF armature, a 3D BVH, and a rig JSON from confirmed height. The Blender add-on is `blender/kineticcap_mocap/`. Capture does not run the exporter.
- 2026-12-02 13:16 — The three armature gates passed. JVM tests and lint were green, the tablet wrote the three files, and Blender 5.2 imported them at 1.820 m.
- 2026-12-02 13:20 — Tutorial mode includes the armature export step. The overlay draws the skeleton and the three file chips. The export commit is `8ce0000`.
- 2026-12-02 13:40 — Settings has Continue with Google. The Google account becomes the Firebase user id, and that id is the cloud folder. The debug app is installed on the tablet. `google-services.json` is still absent, so the picker cannot finish until Firebase has the SHA-1.
- 2026-12-02 13:50 — Sign in with Google uses the standard account picker. The app side is finished. The remaining work is the Firebase and Google Cloud setup in `docs/FIREBASE_SETUP.md` section 3b.
- 2026-12-03 — A Lab stop in the manner of phyphox is specified in `docs/phyphox_lab_spec.md`. The raw acceleration project is on the tablet. z and the absolute value sat within about 0.1 m/s² of phyphox. The rest of the catalogue is not built.
- 2026-12-03 — Lab includes Attitude: yaw, pitch, and roll from the rotation sensor. The tutorial has a step for it. Inclination remains pitch and roll from gravity only.
- 2026-12-03 — Lab leads with a live instrument panel: a teal trace, large tabular numbers, and the project list underneath.
- 2026-12-03 — The open Lab measurement draws its device frame, names the graphed quantity with tick values, and marks time from the start of the trace to now.
- 2026-12-03 — Lab tick numbers sit on the graph with the larger value at the top. A ring on the device triad means the measured vector points out of the screen; a cross means it points in.
- 2026-12-03 — On the tablet, Acceleration with g shows the device triad and a time span ending at 0, and Light names illuminance in lx on the same kind of scale.
- 2026-12-03 — Turning the display keeps the Lab triad on the phone's hardware axes. Switching measurements clears the previous sample before the next sensor reports.
- 2026-12-03 — A Lab sample stays with the sensor that produced it. Changing the measurement drops a reading that was already queued for the previous one.
- 2026-12-03 — Record shows when the phone is still. A turn during the take is saved as camera moved and synced with the session. A two-phone solve stops when either phone moved.
- 2026-12-03 — Record says Feet out of view when the ankles leave the picture. The warning uses the pose already running, and the saved session syncs that reason.
- 2026-12-03 — Record says Device hot before the frame rate drops. The forecast is read every few seconds, and a hot take is synced with the session.
- 2026-12-03 — The capture quality spec marks the gyroscope still check, the feet warning, and the device-hot warning as completed.
- 2026-12-03 — Record says Head out of view when the nose leaves the picture. The warning uses the pose already running, and the saved session syncs that reason.
- 2026-12-03 — Record says Too dark under 20 lux and Low frame rate under 15 fps. A take stops at five minutes, and those reasons sync with the session.
- 2026-12-03 — Record also warns for shoulders, knees, distance, a blocked leg, phone tilt, aim, and a stalled frame. Ready appears when those are clear, and a single-phone take keeps one second from before Record.
- 2026-12-03 — Capture warnings share one tally and one chip style. `docs/research/STATUS.md` lists what is done and what stays out because of battery, a missing lab, or cloud cost.
- 2026-12-04 — Local-only and demo sessions stay on the phone, and one account cannot send another's sync queue. The reference twin cannot be saved as a trial. The essential-matrix third axis is a real cross product.
- 2026-12-04 — A delete from another phone keeps the frames on this phone for 30 days. Auto Backup does not copy sessions or the account database.
- 2026-12-04 — Sensors, the reference twin and the Lab run only while their screen is open, so the app idles at 0% CPU in the background. Saving never waits on the network, sync sends each change once, and the session list reads small headers instead of every frame. A two-phone trial with a hidden point saves without crashing. Release builds are shrunk with R8 and ship phone ABIs only.
