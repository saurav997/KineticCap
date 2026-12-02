# KineticCap

KineticCap is an open-source Android app for markerless motion capture. A person stands in frame, the phone estimates a 3D pose on the device, and the screen draws a joint armature over the body with a live knee number.

## Technology Stack

- Kotlin and Jetpack Compose, `minSdk` 26, Java 17
- CameraX 1.4.1 with Camera2 intrinsics
- MediaPipe Tasks Vision 0.10.21
- ONNX Runtime Android 1.32.0
- Optional local Python service in `backend/`

## Project Architecture

The phone captures video, runs a pose model, smooths landmarks, and computes joint angles. Record shows the camera with the armature. Setup stores height, mass, and a neutral stance. Sessions keeps trials and writes export files. Guide explains the gestures. Settings chooses the model, the delegate, and the capture size. An optional Python process can accept a posted session for multi-view math. It does not replace the on-device path.

## Getting Started

Install Temurin 17 and an Android SDK that can build `compileSdk` 37. From the repo root:

```bat
gradlew.bat :app:assembleDebug
```

The debug APK is `app/build/outputs/apk/debug/app-debug.apk`. Python checks, when you want the optional server covered, are:

```bat
python -m unittest discover -s backend/tests -v
```

## Project Structure

- `app/src/main/java/com/kineticcap/mocap/` — Android app
- `app/src/main/java/com/kineticcap/mocap/ui/` — Record, Setup, Sessions, Guide, Settings
- `app/src/main/java/com/kineticcap/mocap/export/` — `.trc`, `.mot`, `.bvh`, `.csv`, and `.json`
- `backend/` — optional local Python processing server
- `doc/` — specifications and setup guides, including `doc/triangulation_spec.md`
- `docs/readme/` — generated pictures of the app in use
- `.cursor/skills/wayfinder/SKILL.md` — local change log plus this README

## Key Features

The five stops are Record, Setup, Sessions, Guide, and Settings.

Record is a live pose view. A joint armature overlay paints the right limb teal `#19B3A6` and the left limb amber `#F08C3A`, with goniometer arcs at the joints and the knee as the large number. Pose choices are MediaPipe Lite, MediaPipe Full, MediaPipe Heavy (falls back to Full when the Heavy asset is not staged), RTMPose-m via ONNX, and the kinematic reference twin.

The front camera and the back camera each open at the widest field of view that facing can make. Pinch zooms the preview. The Record slider runs from Wide to a closer view.

Setup asks for height and mass, then a neutral pose so later angles start near zero.

Sessions exports a trial as `.trc`, `.mot`, `.bvh`, `.csv`, and `.json`.

An optional local Python processing server can take a session for offline multi-view work.

The in-app guide lists the gestures and grows when a feature ships (`TutorialCatalog`, workflow `update-tutorial`).

The opening plays on every launch. The ring eases down and the name walks into the spot it left.

Settings lets a person create an account with email and a password. Room on the phone is the copy that recording uses. Session files already on the phone are copied into Room once. With no network, and with no Firebase file, capture still works. Offline writes wait in an outbox and sync when the phone is online. While signed in, the phone listens for that account's session metadata, settings, and the lightweight knee result, and a newer snapshot updates Room and the session list. Pose frames stay on the phone that recorded them. The Settings screen shows whether the phone is offline with changes waiting, syncing, or synced.

![A person squatting while Record draws a teal and amber joint armature](docs/readme/record.jpg)

![A person using Setup, with height, mass, and a standing preview](docs/readme/setup.jpg)

![A person reviewing Sessions, with a squat replay and a knee waveform](docs/readme/sessions.jpg)

![A person reading the Guide](docs/readme/guide.jpg)

![A person changing Settings](docs/readme/settings.jpg)

## Development Workflow

Work on `master`. Log meaningful changes with the Wayfinder skill in this repo. That invocation updates `.wayfinder/log.md` and this README in the same pass. Do not tag `v1.0.0-mvp` until a tablet run of `RealDevicePipelineInstrumentationTest` is green. Push only when asked. The GitHub account for this project is `saurav997`.

## Coding Standards

Kotlin stays in the package layout above. User-facing copy is sentence case. Teal and amber are limb colors, not chrome. A new screen is a `UiDestination` and needs a guide step.

## Testing

JVM tests live in `app/src/test`. `TutorialCatalogTest` checks that every stop has a guide step. `CameraZoomMathTest` checks pinch limits. `ReadmeAndWayfinderSkillTest` checks this file and the Wayfinder skill. `UiTreeWalkTest` is the on-device walk of the five stops. Python tests live in `backend/tests`.

```bat
gradlew.bat :app:testDebugUnitTest --tests com.kineticcap.mocap.ReadmeAndWayfinderSkillTest
```

## Contributing

Match the surrounding Kotlin. Add a guide step for a new user-facing feature by running the `update-tutorial` workflow with `args.feature`. Keep the README phrases in Key Features true when behavior changes.

## License

This repository does not yet contain a LICENSE file. Treat the license as unset until one is added.

## Not finished

These are not finished and are not shipped:

- trained marker augmenter is not finished.
- real OpenSim scale and IK is not finished.
- session video is not finished.
- two-phone sync and in-app triangulation is not finished. The spec is `doc/triangulation_spec.md`.

## Wayfinder notes

- 2026-12-02 02:40 — README pictures and a Wayfinder rule that updates it. Rewrote the README from the shipped feature list and required every Wayfinder invocation to update that README with the log.
- 2026-12-02 03:20 — Email accounts sync through an offline outbox. Room is the local copy. Firebase skills and android-battery-optimizer were not on the quality bar, so the local Wayfinder logger and the repo workflow runner were used. The six roles continued their predecessors and were told to read the latest Wayfinder entries first.
- 2026-12-02 03:30 — Existing session files are copied into Room once, and a signed-in phone applies the account's Firestore snapshot into Room and the session list. The same six roles continue their predecessors and still read the latest Wayfinder entries first.
- 2026-12-02 04:24 — Fixed RTMPose-m SimCC peak-confidence gating in `OnnxRtmPoseEngine` and verified all 31 JVM tests, 4 Python backend tests, and all 4 physical-device instrumentation tests passing on Samsung `SM_X406B`.
- 2026-12-02 04:05 — Two-phone triangulation is specified and not built. The spec is `docs/MULTICAMERA_ANDROID_SPEC.md`.
- 2026-12-02 04:40 — The triangulation contract is `doc/triangulation_spec.md`. A QR code shares one trial id. The solve runs on the phone CPU. Documentation markdown now lives in `doc/`.
