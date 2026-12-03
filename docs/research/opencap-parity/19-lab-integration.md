# Lab instrument integration: force plates and mocap sync

Status: research, not built. Date: 2026-12-04. Part of the OpenCap parity research (see README.md in this folder).

Scope: starting and stopping KineticCap together with a marker-based mocap system (Vicon Nexus, Qualisys QTM, OptiTrack Motive) or a Lab Streaming Layer (LSL) network; putting the two recordings on one clock; importing force-plate and marker data (C3D, OpenSim `.mot`/`.sto`, XDF); and placing the plates in KineticCap's world frame so that measured ground reaction force (GRF) can feed inverse dynamics. This file covers README feature rows 53 (force-plate integration) and 54 (Vicon start/stop sync) and roadmap item W5.5. The inverse-dynamics engine itself is chosen in [03-kinetics.md](03-kinetics.md); this file only delivers forces to it.

## 1. What OpenCap does

**Vicon start/stop (opencap-vicon-sync).** A Python 3.10+ relay runs on the Vicon Nexus PC; Nexus 2.20 is the tested version [1]. It uses Nexus's documented "Start/Stop over network" UDP XML protocol, on port 49150 in OpenCap's configuration [1][2]. Vicon's own page gives port 30 as the default and says the port is configurable [11].

- Two directions: Nexus controls the phone (Nexus *Send*), or the phone controls Nexus (Nexus *Receive*). Nexus cannot Send and Receive at the same time [2].
- The phone talks to the relay over authenticated TCP 51002 (default token `opencap`), and finds it with Bonjour on UDP 5353 [1].
- The relay runs NTP-style `clock_probe` exchanges, deduplicates commands on a stable `command_id`, and has the states Idle, Starting, Capturing, Stopping, AwaitingFiles and Orphaned [2][3].
- In Receive mode it sends CaptureStart with a 250 ms Delay. OpenCap says "the 250 ms target provides preparation time; it is not the expected alignment error" [2]. The relay can confirm a finished trial only by watching the Nexus session folder until the raw files stop changing [2]. Arm/Lock "cannot be verified electronically", and loopback is not accepted [2].
- The README sets a clock uncertainty limit of ≤ 8 ms (in its ARKit-export checklist) and a lab target of one phone frame of start/stop error, and warns that "Ready alone is not a measurement of recording alignment" [1]. These are targets, not reported results.
- `build_frame_sync.py` maps phone frames to Vicon frames from `firstCameraFrameDeltaFromScheduledStart`, the Vicon rate and the first frame [4].
- It needs a Vicon-enabled build from the `opencap-iphone` repository, which "currently require[s] permission" [1]. The relay repository declares no license (GitHub API `license: null`) [5], so no reuse rights are granted by default [6].

**Force plates (opencap-processing, Apache-2.0 [10]).** `Examples/ForcePlateIntegration` is an offline script [7][8]:

- Forces are low-passed at 30 Hz (4th order) [8].
- Time sync: cross-correlation of summed vertical GRF against m·(a_COM + g), with the centre-of-mass (COM) acceleration from OpenCap kinematics low-passed at 4 Hz [8].
- Space: the user places the checkerboard the same way relative to the plates each time and measures the board-to-plate vector and rotation by hand (example `r = [0, -0.191, 0.083]` m, `R = Ry(-90°)`); the script adds OpenCap's `verticalOffset` [8].
- Output: `<trial>_syncd_forces.mot`, then OpenSim inverse dynamics run locally; the user checks the result by eye in the OpenSim GUI ("Associate Motion Data") [7][8].
- No sync or placement accuracy is reported (unsourced).

**Other sources.** The opencap-core README lists "videos collected near-synchronously from another source (e.g., ... marker-based motion capture)" as a use case whose utilities are "under development" [9]. A GitHub code search of the opencap-org organisation for `pylsl` returns zero hits, so OpenCap has no LSL support that I found.

## 2. What KineticCap does today (with path:line refs)

KineticCap has no lab-instrument integration: no external trigger, no import of external data, no LSL, no force data. Networking is phone to phone only. What exists, and what blocks lab-grade timing:

- **Frame time is analysis time, in ms.** `val captureTimeMs = SystemClock.elapsedRealtime()` inside the analyzer (`app/src/main/java/com/kineticcap/mocap/camera/CameraPoseController.kt:507`). Pipeline latency and jitter end up in every timestamp. README W0.4 already plans sensor timestamps on `PoseFrame`.
- **Two-phone clock offset is one sample.** The hub stores `guestNs - hubNs` with no round-trip correction (`app/src/main/java/com/kineticcap/mocap/multiview/TwoPhoneCoordinator.kt:210`); the guest uses one midpoint (`TwoPhoneCoordinator.kt:314`). No re-probe, no drift. [09-multi-camera.md](09-multi-camera.md) §5.1 step 3 already replaces this with UDP SNTP (≥ 300 exchanges at pairing, drift refit at Stop).
- **Start is a dual press between phones**; there is no external trigger (`TwoPhoneCoordinator.kt:337-360`).
- **A 3 s pre-roll ring exists**, but it holds landmarks, not images (`TwoPhoneCoordinator.kt:75`, `PreRollLandmarkRing(windowMs = 3_000L, maxFrames = 120)`).
- **Body-signal sync exists and is reusable.** `docs/triangulation_spec.md:157-172` (section 6.2): 6 Hz low-pass, first difference, z-score, integer lag search over ±2 s, parabolic refinement, reject below score 0.4. Its test recovers a planted 7.4-frame lag within 0.5 frame on a synthetic squat (`docs/triangulation_spec.md:235`).
- **World frame.** Gravity-up, X horizontal toward the hub, floor Y = 0 at the lowest *ankle joint* (`app/src/main/java/com/kineticcap/mocap/multiview/MultiviewTriangulator.kt:502-505, 525`). Imported centres of pressure (COPs) on the floor would sit about one ankle height off until the floor reference moves to the sole (delta to README W0.9).
- **Frame rate.** All capture presets are 30 fps (README feature row 5; [08-session-video.md](08-session-video.md) §2). Half a frame is 16.7 ms, about twice OpenCap's 8 ms clock limit.
- **Storage and sync.** Sessions are `filesDir/sessions/{id}.json` (`app/src/main/java/com/kineticcap/mocap/data/SessionRepository.kt:94, 171`). In the working tree (uncommitted, being edited by another session) the outbox already coalesces rows by `id = "$KIND_SESSION:${record.id}"` and carries `ownerUid` (`app/src/main/java/com/kineticcap/mocap/data/sync/OutboxDrainer.kt:18, 25`); HEAD still uses random UUIDs. Remote apply is still wall-clock `>=` (`OutboxDrainer.kt:82, 90`), README P1 defect.
- **Import entry point.** An `ActivityResultContracts.OpenDocument()` picker already exists (`app/src/main/java/com/kineticcap/mocap/MainActivity.kt:193`).
- **Export.** `MotExporter` writes kinematics `.mot` with no force columns (`app/src/main/java/com/kineticcap/mocap/export/MotExporter.kt`).

## 3. Options compared

| Option | Runs where | Code license | Weights license | Play Store usable | Accuracy | Latency | Maturity |
|---|---|---|---|---|---|---|---|
| A. Vicon Nexus UDP XML, sent/received by the phone (clean-room Kotlin) | On-device | Our code from Vicon's public doc [11] | n/a | Yes | Protocol carries no clock. Fields: Name, Notes, Description, DatabasePath, Delay ("ms the broadcast is made before the capture starts"), PacketID (to discard UDP duplicates), TimeCode [11]. Start error = unknown one-way Wi-Fi delay (unsourced). Receive-mode Delay behaviour undocumented [11]; OpenCap says it must be bench-tested [2] | Delay (250 ms in OpenCap [2]) + one datagram | Vicon-documented; bench-tested by OpenCap with Nexus 2.20 [2] |
| B. KineticCap Lab Bridge on the lab PC (clean-room, after OpenCap's relay design) | Lab PC + phone | Ours (e.g. Apache-2.0); may use qualisys SDKs (MIT [13][14]), Vicon DataStream SDK (MIT source [30]), liblsl (MIT [19]) | n/a | Yes (phone app unchanged; bridge is a separate download) | Clock error ≤ minRTT/2 for the phone-to-PC link (NTP bound). Can watch the Nexus folder and push the C3D | One probe burst; scheduled start | New code; design proven by [2][3] |
| C. Qualisys QTM RT protocol, direct from the phone | On-device | Open spec [12]; qualisys_cpp_sdk MIT (pushed 2026-11-04) [13]; qualisys_python_sdk MIT [14] | n/a | Yes | TakeControl [password], New, Start [RTFromFile], Stop, Save, Trig (only "if the camera system is set to start on external trigger") [12]. Marker timestamp = "number of microseconds from start" [12]. Force and analog components "have their own timestamps in their component data" [12]. Timecode component (type 17: SMPTE, IRIG or camera time) [12]. Events 3 Capture Started, 4 Capture Stopped, 13 Capture Saved, 16 Trigger [12]. GetCaptureC3D downloads the latest capture as C3D [12]. No scheduled-start argument | TCP 22223 (little-endian), discovery UDP 22226 [12]; command = 1 RTT (unsourced) | Mature, v1.28 doc (2026-05-22) [12] |
| D. OptiTrack Motive XML remote trigger | On-device | Our code from Motive docs [15] | n/a | Yes | CaptureStart/Stop carry Name, SessionName, Notes, Assets, Description, DatabasePath, TimeCode, PacketID, HostName, ProcessID; no Delay [15]. Same error as A | XML Broadcast Port default 1512 (Command Port + 2) [15] | Documented |
| E. OptiTrack NatNet commands | On-device | Clean-room client from the documented protocol, or NatNet SDK under the OptiTrack EULA (text not retrieved [16]) | n/a | Own client: likely; SDK: unknown until the EULA is read | Motive's page says NatNet commands "are more robust and offer additional control features" than XML triggers [15] | 1 RTT (unsourced) | Documented by OptiTrack |
| F. LSL via liblsl built with the NDK | On-device | liblsl MIT, bundling pugixml MIT, Boost BSL, Loguru public domain [19]; liblsl-Android MIT (pushed 2020-07-30) [23]; LabRecorder MIT [24]; libxdf BSD-2 [25] | n/a | Yes; needs INTERNET and a `MulticastLock` [21]; NOTICE entries required | Paper: residual "well under 1 ms with most network hardware"; EEG-EMG difference < 0.5 ms; no Android timing results [17]. liblsl code defaults: TimeProbeCount 8, TimeProbeInterval 0.064 s, TimeProbeMaxRTT 0.128 s, TimeUpdateInterval 2.0 s [20]. Paper's WLAN settings: 10, 0.010, 0.100, 0.25 [17]. Online dejitter "settles within a minute or two" [18] | Streaming | Mature (Kothe et al. 2025 [17]); Android CI workflow exists [22] |
| G. LSL vendor apps for force plates | Lab PC | qualisys_lsl_app MIT [26]; App-AMTIForcePlate and App-OptiTrack: no license (reference only) [28][29] | n/a | Not shipped in the app | Inherits LSL | Streaming | Community |
| H. Vicon DataStream SDK (frame number, timecode, force vector, COP) inside the bridge | Lab PC | Source MIT [30]; needs a licensed Vicon host | n/a | Client code yes; Android build unproven (official: Windows, Linux, macOS 10.15+ [30]) | Frame-number-vs-arrival regression gives a clock map (unsourced) | Streaming | Mature, 1.13 current [30] |
| I. Phone timing foundation: sensor timestamps + 09's UDP SNTP module + low-latency Wi-Fi lock | On-device | Our code; libsoftwaresync Apache-2.0, archived (last push 2021-08-05) [36] as reference | n/a | Yes | SNTP bound is a "hard upper bound", real error "an order of magnitude smaller" [36]. RecSync: drift < 1.2 ms/min on most of 47 devices [37]. CameraX documents no time base for `ImageInfo.getTimestamp` [40]; Camera2 documents REALTIME for `SENSOR_TIMESTAMP` [39], so a per-device runtime check is needed (09 §5.1 step 4). `WIFI_MODE_FULL_LOW_LATENCY` is active only when connected to an AP, screen on, app in foreground, and may stop roaming [38] | ≥ 300 exchanges at pairing (09) | Proven method; cross-OEM via [37] |
| J. Wired Ethernet on the phone (USB-C adapter) for the clock link | On-device | n/a | n/a | Yes | Removes Wi-Fi power-save and jitter; gain unsourced, measure | n/a | Hardware workaround |
| K. Hardware or optical sync event: torch or screen flash at a photodiode on an analog input, or a USB-C audio click/TTL into the analog channel | Phone + lab analog input | Our code | n/a | Yes | Wi-Fi-independent; works for static trials. Accuracy unsourced; needs a bench test | One event per trial | Standard lab practice; not validated for phones here |
| L. Data-driven fine alignment: body markers vs keypoints, or vertical GRF vs m·(a_COM + g) | On-device | Our Kotlin (section 6.2 code); OpenCap's formula is Apache-2.0 [8][10] | n/a | Yes | Synthetic only: 7.4-frame lag within 0.5 frame (`triangulation_spec.md:235`). Real lab data: unmeasured. 0.4 threshold tuned for z-scored keypoint velocity; unvalidated for GRF-COM | ~10^4 samples; well under 1 s (estimate, unsourced) | OpenCap and KineticCap both use it |
| M. C3D import: ezc3d via NDK, or a pure-Kotlin reader | On-device | ezc3d MIT, latest 1.7.2 (2026-08-08) [31] | n/a | Yes | ForcePlatforms supports plate types 1-4 only; 5, 6, 7 throw "not supported yet"; 11, 12 (Kistler split-belt treadmill) and 21 (AMTI stairs) throw [32]. Negates ORIGIN for types 1-4 when z > 0 [32]. CORNERS are in the lab frame, ordered (+x,+y), (−x,+y), (−x,−y), (+x,−y) [33][34] | Sub-second for 30 s, 2 plates, 1 kHz (estimate, unsourced) | Maintained |
| N. Other importers: OpenSim `.mot`/`.sto`, XDF (libxdf), vendor plate-software CSV/TXT (AMTI, Bertec, Kistler) | On-device | Ours; libxdf BSD-2 [25] | n/a | Yes | Vendor CSV layouts not researched (unsourced) | Sub-second (estimate) | `.mot`/XDF documented; vendor CSV unknown |
| O. Spatial registration: (A) KineticCap markers to lab markers (Umeyama); (B) plate corner taps + COP-to-stance-foot fit; (C) AprilTag; (D) board frame + measured board-to-plate pose (OpenCap's method) | On-device | Ours; AprilTag BSD-2 [35] | n/a | Yes | All unsourced for our data. D is what OpenCap does [8] | < 100 ms compute (estimate); B needs a one-time ~10 s tap | A, C, D standard; B new |
| P. Reuse opencap-vicon-sync | Lab PC | None declared [5] | n/a | No | ≤ 8 ms target [1] | 250 ms Delay [2] | Reference design only |
| Q. GCP-hosted compute for triggers or sync | Cloud | n/a | n/a | n/a | Cannot reach a lab LAN; Nexus refuses loopback and expects the PC adapter address [2] | n/a | Not applicable |

Notes:

- **C is the strongest direct mode.** QTM gives control, state events and C3D download over one TCP connection [12]. A Lab Bridge is not needed for QTM. The Timecode component (type 17) is a better clock anchor than regressing frame numbers against phone arrival time [12].
- **QTM `Save` is not idempotent.** If the name already exists, QTM appends a counter suffix (`_##`) unless Overwrite is given [12]. A retried Save after a lost reply makes a second file. Start and New need the same care.
- **A gives start/stop only.** With no clock, the start error is the one-way Wi-Fi delay; libsoftwaresync observed network latency of "~100ms or less" between phones [36]. Fine alignment must come from data (L) or a sync event (K).
- **The Lab Bridge (B) is needed only for Nexus Receive** (file confirmation and C3D push) and for networks that block broadcast or client-to-client traffic.
- **E over D for OptiTrack, once checked.** Motive's page prefers NatNet commands [15]. The NatNet SDK path stays off until someone reads the EULA text (the page is rendered by JavaScript and returned nothing) [16]. A clean-room client written from the documented packet format may avoid the SDK; this has not been checked.
- **libsoftwaresync's < 250 µs** covers its whole method including phase alignment, on Pixel 2/3/4, not Wi-Fi clock offset alone (as narrowed in [09-multi-camera.md](09-multi-camera.md) §3) [36].
- **ezc3d cannot do treadmills or stairs** (types 11, 12, 21) [32]. Treadmill support means our own type-11/12 decoding, or refusing those files.
- **References only:** opencap-vicon-sync [5], App-AMTIForcePlate [28] and App-OptiTrack [29] have no license. RECORDA, an Android LSL recorder, is GPL-3.0 [27]; whoever writes the clean-room LSL code should not read it if the project wants to be strict.

## 4. Recommendation (on-device / GCP cloud / hybrid) and why

**On-device, with an optional open-source helper on the lab PC. No GCP compute.**

1. **Timing foundation first (README W0.4 and 09's clock module).** Sensor timestamps with the 09 runtime base check; one clock module (09 §5.1 step 3: UDP SNTP, ≥ 300 exchanges, min-RTT samples, drift refit at Stop) reused for every "clock peer": a guest phone, the Lab Bridge, or, for QTM, the QTM Timecode stream. LSL uses liblsl's own time sync, and its offsets are stored. Hold the low-latency Wi-Fi lock only while the Capture screen is foregrounded, since that is the only time it is active [38].
2. **Triggers through one `LabLink` interface**, built in this order:
   - QTM RT direct (C): control, state events, live force channels, and `GetCaptureC3D` to pull the file.
   - Vicon Nexus UDP direct (A): coarse start/stop, labelled "data-aligned only".
   - LSL (F): a `KineticCap-Events` marker stream and a `KineticCap-Pose` stream, so LabRecorder records KineticCap next to EMG, EEG or force streams.
   - OptiTrack XML (D) now; NatNet commands (E) after the EULA and protocol check.
   - Optional sync event (K): a torch or screen flash, or a USB-C audio click, recorded by the lab's analog input. Off by default until bench-tested.
   - Optional Lab Bridge (B) for Nexus Receive and hostile networks.
3. **Import, align and register on the phone.** C3D (ezc3d, types 1-4; other types refused with a message), `.mot`/`.sto`, XDF. Coarse time from the clock map, fine time from cross-correlation. Space: board frame when the trial has one (README D15 "Board recommended, never required"; W3.1), else marker registration (O-A), else corner taps plus COP-foot fit (O-B), else AprilTag (O-C). Output `<trial>_syncd_forces.mot` with OpenCap's columns plus `Setup_ExternalLoads.xml`, and pass measured GRF/COP to the inverse dynamics of [03-kinetics.md](03-kinetics.md) §5.2 step 6 (labelled "Source: lab force plate").

Why:

- **The compute is small.** Cross-correlating ~10^4 samples, a few 3x3 SVDs and parsing a few MB of C3D all fit a phone CPU (estimates, section 5.6). Cloud compute adds upload latency for nothing.
- **The instruments are reachable only on the lab LAN.** QTM listens on TCP 22223 [12], Nexus UDP must reach the PC's adapter and refuses loopback [2]. A GCP machine cannot drive them.
- **Two independent timing checks.** A recorded clock model and a data lag with a score. Where they disagree beyond the stated uncertainty, the trial is flagged.
- **Licences.** Every shipped component is MIT, BSD, Apache-2.0 or BSL [19][23][25][31][35]. Nothing comes from the unlicensed OpenCap relay [5].

**Disagreement with README W5.5.** W5.5 says "force-plate import into the board world frame" and depends on W3.1. This file makes the board one of four registration paths, consistent with D15, so W5.5 can start after W0.4 and W0.9 without W3.1. W5.5's dependency on W5.1 (cloud kinetics) is also not needed: the on-device Tier 1 inverse dynamics in 03 consumes the forces. README §2.3 D26 records this and W5.5 now matches.

## 5. End-to-end design

### 5.1 Before the trial

1. Settings > Lab instruments: choose QTM (host, password), Vicon Nexus (direction, host, port; default shown is Vicon's 30 [11]), OptiTrack, LSL, or Lab Bridge (found over NSD `_kineticcap-bridge._tcp`, plus a token). Instrument settings are device-local (README 4.1, `devices/{installationId}`), never applied to another phone.
2. `LabLink` connects. The clock module runs its pairing burst against the peer and shows `Clock ±X ms`, where X is the combined uncertainty in 5.6, not minRTT/2 alone. Vicon direct mode has no clock peer and shows "Clock: data-aligned only".
3. Nexus direct mode always shows "Nexus arm not electronically verified", as OpenCap does [2].

### 5.2 Recording

1. **Identity before side effects (README 4.2 rule 1).** On Record, mint `trialId` and `commandId` (UUID) and write them to Room before any packet leaves.
2. **Start.**
   - *Instrument controls the phone:* Nexus CaptureStart received, QTM event 3, or an LSL marker. The phone keeps frames from its pre-roll whose mapped time is ≥ the instrument start.
   - *Phone controls Nexus:* send CaptureStart with Delay 250 and a fresh random 31-bit PacketID per command (not a persisted counter, which resets on reinstall; whether Nexus drops a reused ID is undocumented). Start locally at T = now + Delay.
   - *Phone controls QTM:* `TakeControl`, `New`, `Start`. On a lost reply, query state (`GetState`) or wait for event 3 before any resend.
3. **Pre-roll.** Extend the landmark ring (`TwoPhoneCoordinator.kt:75`) to single-phone lab trials, so a start that arrives late does not lose frames.
4. **Stop.** Same paths. For QTM, send `Save <trialName>` once and wait for event 13 "Capture Saved"; on a lost reply, never resend Save blindly (it would create `<trialName>_01` [12]).
5. **Reconnect.** A reconnect never replays Start; it reports the `trialId` it owns (OpenCap's Orphaned rule [2]). A force-killed app reopens the trial as "Interrupted" and offers "Stop instrument" once.
6. **Clock.** A second burst at Stop fits drift (09). Raw probes stay in the local session JSON only.

### 5.3 Import

1. Sources: QTM `GetCaptureC3D` after event 13 [12], Lab Bridge push (Nexus), the system picker (`MainActivity.kt:193`), or Share.
2. Read bytes, compute `importSha256`, store once at `filesDir/external/{sha256}.{c3d|mot|sto|xdf}`. Two sessions using one C3D share one local file, as README D4 does for blobs. The session references the hash.
3. Parse into `ExternalTrial`: plates (type, CORNERS in the lab frame, ORIGIN, rate), F, M, COP, markers, clock anchors (QTM timecode, XDF stream offsets, Nexus trial name).
4. Refuse plate types other than 1-4 with "Plate type N not supported yet" rather than guessing [32].

### 5.4 Time alignment

1. **Coarse lag** from the clock map: scheduled-start delta, QTM timecode, or LSL offsets.
2. **Fine lag** by cross-correlation, reusing section 6.2 generalised to two sample rates:
   - Markers present: lab marker velocity against matching KineticCap virtual-marker velocity. Reuse the 0.4 threshold, which was tuned for this kind of series.
   - Force only: summed vertical GRF against m·(a_COM + g), both low-passed at 4 Hz as OpenCap does [8]. The threshold for this pair is unvalidated; set it from the LabValidation trials in [04-validation-benchmark.md](04-validation-benchmark.md) and, until then, show the result as "Review required".
3. **Search window.** ±0.5 s around the coarse lag when a clock link exists. Without any link: section 6.2's ±2 s, or up to ±10 s if the user confirms that the recordings were started by hand (a stated maximum; anything outside is refused).
4. **Precision claim.** Fine alignment is reported in ms. At 30 fps half a frame is 16.7 ms, above OpenCap's 8 ms limit [1]; meeting 8 ms needs 60 fps capture (08, README W2.2) or clock-based alignment with sensor timestamps and interpolation. The badge never states a sub-frame figure that the data cannot support.
5. **Static trials.** With no clock link and no sync event (K), the UI refuses to align and says why. With a clock link or a sync event, static trials align on those.
6. **Disagreement check.** If |clock lag − data lag| exceeds the combined uncertainty, the trial is tagged "Clock and data disagree" and the data lag is not applied silently.

### 5.5 Spatial registration and output

1. **Path D (board present).** Use the board world frame (W3.1) and a saved board-to-plate pose, as OpenCap does [8], but entered once per lab setup rather than per trial.
2. **Path A (lab markers present).** After time alignment, fit KineticCap virtual markers to same-named lab markers. Both frames are gravity-aligned, so fit yaw and a 3D translation. Fit scale too, unless the trial is board-calibrated: keypoint-calibrated trials have "Scale: estimated from height" (README D15). Report the fitted scale.
3. **Path B (plates only).** Seed the plate pose from four corner taps on the hub preview (rays through hub intrinsics and pose, intersected with the floor plane; needs [06-camera-calibration.md](06-camera-calibration.md)), then refine yaw and (tx, tz) by least squares between stance-phase COP and the heel/toe midpoint. Accuracy unsourced; ship as "Beta" until measured against path A or D.
4. **Path C.** One AprilTag (BSD-2 [35]) at a plate corner.
5. **Floor.** Move Y = 0 from the lowest ankle joint to the sole (heel/toe keypoints) or the registered plate surface. This is a delta to README W0.9 and to the floor handling in [05-monocular-3d.md](05-monocular-3d.md) and [12-activity-analyses.md](12-activity-analyses.md).
6. **Output.** Transform F, M and COP into the world frame, keep the native force rate, and write `<trial>_syncd_forces.mot` (OpenCap's `R_/L_ground_force_v*`, `_p*`, `ground_torque_*` columns [8]) and `Setup_ExternalLoads.xml`. Writers use temp file, fsync, atomic rename. The 3D viewer draws plate outlines and GRF arrows.
7. **Validation hook.** A lab session with mocap markers also gives a per-site accuracy number; it is offered to the harness in [04-validation-benchmark.md](04-validation-benchmark.md) ("Compare with lab mocap") under its own protocol label.

### 5.6 Latency and uncertainty budget

All figures are targets; none is measured on a phone.

| Item | Target or bound |
|---|---|
| Nexus Delay | 250 ms preparation time [2], not error |
| Clock component | ≤ minRTT/2 per burst (NTP bound); hard limit 8 ms [1] |
| Timestamp component | Residual of the 09 runtime check (`elapsedRealtimeNanos − sensorTimeNs` spread); analyzer-entry time if the check fails |
| Phase component | Up to half a frame period (16.7 ms at 30 fps) unless interpolated (09 §3) |
| Badge `Clock ±X ms` | X = clock + timestamp + phase components, not minRTT/2 alone |
| Import, parse | ≤ 1 s for 30 s, 2 plates, 1 kHz (unsourced) |
| Fine lag | ≤ 0.3 s (unsourced) |
| Registration | ≤ 0.2 s (unsourced) |
| `.mot` and XML write | ≤ 0.5 s (unsourced) |
| Plates visible after import | ≤ 3 s total (unsourced target) |
| Firestore | Queued at once; sent on the next outbox drain |

### 5.7 Storage in Firebase

Follow README 2.3 and 4.2. Never store force samples, markers or probe arrays in Firestore.

- **Session summary (mutable).** `users/{uid}/sessions/{sid}` gains `labSync {instrument, direction, externalTrialName, commandIds[≤64], clock {offsetNs, driftPpb, uncertaintyNs, probes, timestampSource}, activeImport, activeAlignmentKey}`. It is written under the D2 rule (`rev == resource.rev + 1`, or an exact `editId` replay), never ordered by wall clock.
- **Imports (immutable).** `users/{uid}/sessions/{sid}/externalImports/{importSha256} {kind, bytes, rateHz, plateCount, plateTypes[], markerCount, blobShas, schemaVersion}` (`blobShas` holds the raw-file hash when it was uploaded, else is empty; README D5's purge scan reads it). Create-only; an update is allowed only if `request.resource.data == resource.data` (README 4.2 rule 11). Separate docs avoid the lost update two devices would get from appending to an array inside the session doc.
- **Alignments (immutable).** `users/{uid}/sessions/{sid}/alignments/{alignmentKey}` with `alignmentKey = sha256(kcapSha256 | importSha256 | algoVersion | paramsHash)`. It hashes the immutable `.kcap` pose blob (README D12), not the session JSON, so writing `labSync` back into the session never changes the key. Fields: `lagMs, score, method, uncertaintyMs, registration {path, yawDeg, t[3], scale, residualMm}, algoVersion`. Same rule 11.
- **Replays send stored bytes.** The outbox payload for an alignment is the stored result. A second phone never recomputes and re-sends: SVD and correlation results may differ in the last bits across devices, and rule 11 would deny them.
- **Outbox.** New kinds `EXTERNAL_IMPORT` and `ALIGNMENT`, one row per `owner:kind:entityId` with `ownerUid` (README 4.2 rules 3 and 4), matching the working-tree `OutboxDrainer.kt:18, 25`.
- **Raw files (opt-in only).** Upload to `users/{uid}/blobs/sha256/{hex}` (README D4), create-only, verified by the `onObjectFinalized` path. Off by default: force data is research data that may carry ethics constraints (section 8).
- **Rules.** Owner-only; `keys().hasOnly`, sizes bounded (`commandIds ≤ 64`); purge per D5 removes `externalImports` and `alignments` with the session.

### 5.8 Idempotence

1. **Commands.** `commandId` in Room before the send. Nexus: a fresh random PacketID per command; Nexus drops duplicates of the same packet [11]. QTM: state query or event wait before any retry of New, Start or Save [12]. LSL markers carry `commandId`, so a duplicate marker is detectable in the XDF.
2. **Imports.** Content-addressed by SHA-256 locally, in Firestore (doc id = hash) and in Storage (create-only). Re-importing the same bytes is a no-op.
3. **Derived results.** Before computing, look up `alignments[alignmentKey]` locally; a hit does no work. A new `algoVersion` makes a new key; the old result stays active until the user accepts the new one (sets `activeAlignmentKey` through a D2 edit).
4. **Files.** `<trial>_syncd_forces.mot` is named from `alignmentKey`; writers are atomic.
5. **Sync.** Rev rule for the session, rule 11 for immutable docs, owner-keyed outbox rows. An interrupted sync converges on retry.

### 5.9 Cloud

None required. The optional cloud pieces belong to other files: raw-file backup (D4, opt-in) and Tier 2 simulation in [03-kinetics.md](03-kinetics.md) §5.3, which would take measured GRF in place of predicted GRF as a job input.

## 6. Acceptance behaviors

1. With Nexus in *Send* mode and KineticCap set to "Nexus controls KineticCap", pressing Start in Nexus turns KineticCap's Record indicator on within 0.5 s; Stop turns it off; the trial appears in Sessions under the Nexus trial name.
2. In Vicon direct mode the Lab instruments card always shows "Nexus arm not electronically verified" and "Clock: data-aligned only".
3. In phone-controls-Nexus mode (Nexus *Receive*, Armed, Locked), turning Wi-Fi off for 3 s right after tapping Record and back on leaves exactly one new trial in Nexus and one trial in Sessions.
4. With QTM connected, tapping Record starts a QTM capture; tapping Stop saves a QTM file named after the KineticCap trial (no `_01` copy, even after a Wi-Fi drop during Save), and the C3D appears under the session's External data without a manual copy.
5. While a QTM trial records, force channels appear live in the Lab graph.
6. Force-killing KineticCap mid-trial and reopening shows the trial as "Interrupted"; the instrument is not started again, and "Stop instrument" is offered once.
7. With LSL enabled, LabRecorder lists `KineticCap-Events` and `KineticCap-Pose`; the recorded XDF holds one start and one stop marker whose times match the KineticCap trial within the displayed `Clock ±X ms`.
8. The `Clock ±X ms` badge never reads below half a frame period on a trial without interpolation (16.7 ms at 30 fps). If X exceeds 8 ms, Record shows a warning and the saved trial is tagged "Clock above tolerance".
9. "Import forces" on a session with a type 2 or type 4 plate C3D shows plate outlines on the floor and GRF arrows under the stance foot within 3 s; the Alignment card shows lag (ms), score, method, uncertainty (ms) and residual (mm).
10. Importing a C3D with a type 11 or 21 plate shows "Plate type 11 not supported yet" and changes nothing.
11. Importing the same file twice shows "Already imported" and adds no second entry locally or in Firestore.
12. Importing a force file from a trial with no movement, or from a different trial, with no clock link shows "Force sync did not lock. Do one jump on the plate and re-import" and applies nothing.
13. For a static trial with no clock link and no sync event, Import forces refuses with a message naming both missing options.
14. Signing in on a second phone shows the same alignment (same lag, same `alignmentKey`) without recomputing, and the outbox on that phone sends nothing for it.
15. For a plates-only lab, tapping the four plate corners once and importing a walking trial places every stance-phase COP within the heel-to-toe footprint, with a "Beta" label on the registration.
16. Exporting forces writes `<trial>_syncd_forces.mot` and `Setup_ExternalLoads.xml` that OpenSim's Inverse Dynamics tool loads without edits.
17. After the floor fix, imported COPs lie on the floor plane in the 3D view (displayed vertical offset under 1 cm), and the floor touches the soles, not the ankle joints.

## 7. How this beats OpenCap

- **Installable from the Play Store, no private build.** OpenCap's Vicon sync needs a permission-gated iPhone build and an unlicensed Windows relay [1][5]. KineticCap's QTM, Nexus, OptiTrack and LSL modes need no PC install; the optional bridge is open source.
- **More instruments.** OpenCap supports Vicon Nexus only. KineticCap adds QTM (with live forces and direct C3D download), OptiTrack and LSL, which also brings EMG, EEG and IMU streams. No LSL support was found in OpenCap's code.
- **Two timing checks, both reported.** A clock model with a stated uncertainty that includes timestamp and phase error, and a data lag with a score. OpenCap reports neither number for its force sync [7][8].
- **Plates without a checkerboard.** Board, marker, corner-tap or tag registration, against OpenCap's hand-measured board-to-plate vector per setup [8].
- **On the phone in seconds.** Import, sync, 3D GRF overlay and an OpenSim-ready `.mot`, against OpenCap's download-then-run-Python-with-OpenSim workflow [7]. Timings are targets until measured.
- **Idempotent by construction.** Content-addressed imports, keys from the immutable pose blob, state-checked instrument commands.

Caveat: none of these accuracy claims is measured. OpenCap's targets (8 ms, one frame) [1] are themselves targets, and our 30 fps presets cannot meet 8 ms from data alignment alone.

## 8. Risks and open questions

Risks:

- **Nexus Receive is under-documented.** Vicon's page defines Delay only for outgoing broadcasts and says DatabasePath "is not supported" on receive [11]; OpenCap says Delay must be bench-tested [2]. Arm/Lock cannot be verified electronically [2].
- **Wi-Fi.** Client isolation, broadcast filtering, OEM power-save and roaming. The low-latency lock is inactive with the screen off or the app in the background, so it does not help a "Nexus controls KineticCap" wait with the screen off, and it may stop roaming [38]. Android has no public PTP API (unsourced negative). No Android timing results exist for LSL [17].
- **Timestamp base.** CameraX documents none [40]; devices that fail the 09 runtime check fall back to analyzer time and data alignment.
- **Current code bias.** Until W0.4 and 09's clock module land, every clock-based alignment carries analyzer latency and a one-way offset (size unsourced).
- **GRF-COM correlation with our COM.** The COM comes from 43 markers built from anthropometric rules, differentiated twice at 30 fps; it may be too noisy. The 0.4 threshold is unvalidated for this signal pair.
- **Path B registration** is new and has no published accuracy; yaw can be poorly determined with one stance phase.
- **C3D conventions vary**, and ezc3d supports plate types 1-4 only [32].
- **Licences.** opencap-vicon-sync, App-AMTIForcePlate and App-OptiTrack: no license, reference only [5][28][29]. NatNet SDK EULA unread [16]. RECORDA GPL-3.0 [27]. liblsl's GitHub SPDX field reads NOASSERTION, but the LICENSE text is MIT plus the Boost BSL, pugixml and Loguru notices, all of which go in the NOTICE screen [19].
- **Native size.** liblsl, ezc3d and libxdf add per-ABI libraries; check APK size and 16 KB page alignment.
- **Ethics.** Lab force and marker data may come from studies with data-sharing limits; hence upload is opt-in.

Open questions:

1. Does Nexus (2.x, 3.x) honour Delay on received CaptureStart, and what is its real start latency? Bench test with an LED visible to Vicon and the phone.
2. Which target phones pass the 09 timestamp check, and what clock uncertainty does the 09 module reach on a typical lab AP, a hotspot, and USB-C Ethernet (option J)?
3. Does a torch/screen flash or USB-C audio click (option K) give sub-frame alignment on a Vicon or QTM analog input?
4. What GRF-COM correlation threshold separates correct from wrong locks on LabValidation ([04-validation-benchmark.md](04-validation-benchmark.md))?
5. What accuracy do registration paths A and B reach against a surveyed plate, and what residual should block "Forces synced"?
6. Ship and maintain the Lab Bridge, or rely on LSL plus vendor LSL apps and keep only direct modes?
7. Can a clean-room NatNet command client be written from public documentation, and what does the NatNet EULA say?
8. Treadmills and walkways (C3D types 5-7, 11, 12, 21): write our own decoders, or refuse?
9. Which vendor CSV/TXT exports (AMTI, Bertec, Kistler) do plates-only labs use? Not researched.
10. What is KineticCap's own license? It sets the bridge license and the NOTICE text.

## 9. Verification notes

Refuted or corrected (from the skeptic review, applied here):

- **liblsl defaults.** "10 probes over ~200 ms, every 5 s" is the paper's example wording. The code defaults are 8 probes, 0.064 s interval, 0.128 s max RTT, 2.0 s update interval [20]. The design no longer copies either; it reuses 09's clock module.
- **libsoftwaresync < 250 µs** is whole-method capture sync on Pixel 2/3/4, not Wi-Fi clock-offset accuracy [36]; RecSync is cited for cross-device drift [37], as in 09.
- **ezc3d plate types.** Only 1-4 are supported; 5-7, 11, 12 and 21 throw [32]. An earlier draft listed 11, 12 and 21 as supported.
- **Vicon default port** is 30 [11]; 49150 is OpenCap's choice [1].
- **Outbox state.** The working tree already coalesces rows with `ownerUid`; only HEAD uses random UUIDs.
- **"0.5 frame = 8 ms meets OpenCap's tolerance"** assumed 60 fps. At KineticCap's 30 fps presets it is 16.7 ms. Targets are now stated in ms (5.4, 5.6).
- **QTM "Start only accepts RTFromFile"** was a fabricated quotation. The doc gives the syntax `Start [RTFromFile]`; the conclusion (no scheduled-start argument) holds [12].
- **QTM Lab Bridge.** Not needed for QTM: `GetCaptureC3D` returns the file directly [12].
- **Design fixes.** The alignment key hashed the session JSON, which the result itself changes; it now hashes the `.kcap` blob. "set() of the same key is a no-op" is false under README D10; immutable docs now use README 4.2 rule 11 and replay stored bytes. Wall-clock ordering with a revision tie-break replaced by D2. Outbox key now includes the owner. Storage path moved to D4 blobs. Persisted PacketID counter replaced by a random ID per command. QTM Save retry now waits for event 13. The Wi-Fi-drop test now runs in phone-controls-Nexus mode, where it tests dedupe. Umeyama now fits scale for keypoint-calibrated trials (D15). The clock badge now includes timestamp and phase error. The fine-lag window for import-only trials is now ±2 s (or a stated ±10 s), not ±0.5 s around a coarse lag that does not exist. The GRF-COM threshold is marked unvalidated.

Settled by extra lookup:

- **`WIFI_MODE_FULL_LOW_LATENCY` conditions** (unsupported in the review): the Android reference says the lock "is only active when the device is connected to an access point", "only active when the screen is on" and "only active when the acquiring app is running in the foreground", and that the device "may not roam" [38]. `WIFI_MODE_FULL_HIGH_PERF` is deprecated and silently becomes a low-latency lock [38].

Unsupported and dropped or qualified:

- "QTM force and analog components carry their own frame numbers": the doc says only that they "have their own timestamps in their component data" [12]. Frame numbers per force sample are not claimed.
- "ezc3d assumes +Z up": not found in `ForcePlatforms.cpp`; only the ORIGIN negation for types 1-4 is stated [32].
- "NatNet SDK EULA restricts bundling with open source": the EULA page did not render [16]; stated as unread.
- "Mocap-based plate calibration studies report COP errors of 1-3 mm": not verified; dropped.
- "Import and alignment take about 2 s": every component time is an unsourced target, and labelled so.
- Vicon DataStream default TCP port 801: the developer guide PDF was not opened; not used.

Not checked: Nexus 3.x network protocol changes; vendor plate-software export formats; the NatNet packet documentation; liblsl Android build size per ABI.

## Sources

1. opencap-vicon-sync, README.md. https://github.com/opencap-org/opencap-vicon-sync/blob/HEAD/README.md
2. opencap-vicon-sync, PHONE_CONTROLLED_NEXUS.md. https://github.com/opencap-org/opencap-vicon-sync/blob/HEAD/PHONE_CONTROLLED_NEXUS.md
3. opencap-vicon-sync, vicon_sync_relay.py. https://github.com/opencap-org/opencap-vicon-sync/blob/HEAD/vicon_sync_relay.py
4. opencap-vicon-sync, build_frame_sync.py. https://github.com/opencap-org/opencap-vicon-sync/blob/HEAD/build_frame_sync.py
5. GitHub API, opencap-org/opencap-vicon-sync (license: null). https://api.github.com/repos/opencap-org/opencap-vicon-sync
6. GitHub Docs, Licensing a repository. https://docs.github.com/en/repositories/managing-your-repositorys-settings-and-features/customizing-your-repository/licensing-a-repository
7. opencap-processing, ForcePlateIntegration readme. https://github.com/opencap-org/opencap-processing/blob/HEAD/Examples/ForcePlateIntegration/readme.md
8. opencap-processing, example_integrate_forceplates.py. https://github.com/opencap-org/opencap-processing/blob/HEAD/Examples/ForcePlateIntegration/example_integrate_forceplates.py
9. opencap-core, README.md. https://github.com/opencap-org/opencap-core/blob/HEAD/README.md
10. opencap-org/opencap-processing (Apache-2.0). https://github.com/opencap-org/opencap-processing
11. Vicon Nexus 2.15, Start/Stop capture over the network. https://vicon-help.atlassian.net/wiki/spaces/Nexus215/pages/11374978
12. Qualisys, QTM RT protocol documentation (v1.28). https://docs.qualisys.com/qtm-rt-protocol/
13. qualisys/qualisys_cpp_sdk (MIT). https://github.com/qualisys/qualisys_cpp_sdk
14. qualisys/qualisys_python_sdk (MIT). https://github.com/qualisys/qualisys_python_sdk
15. OptiTrack Motive, Data Streaming. https://docs.optitrack.com/motive/data-streaming
16. OptiTrack EULA (page not rendered). https://www.optitrack.com/about/legal/eula
17. Kothe et al., "The Lab Streaming Layer for synchronized multimodal recording", Imaging Neuroscience 2025, PMC12434378. https://pmc.ncbi.nlm.nih.gov/articles/PMC12434378/
18. LSL documentation, Time synchronization. https://labstreaminglayer.readthedocs.io/info/time_synchronization.html
19. sccn/liblsl, LICENSE. https://github.com/sccn/liblsl/blob/HEAD/LICENSE
20. sccn/liblsl, src/api_config.cpp (lines 334-338). https://github.com/sccn/liblsl/blob/HEAD/src/api_config.cpp
21. sccn/liblsl, docs/guide/building.md (Android, lines 136-152). https://github.com/sccn/liblsl/blob/HEAD/docs/guide/building.md
22. sccn/liblsl, .github/workflows/android.yml. https://github.com/sccn/liblsl/blob/HEAD/.github/workflows/android.yml
23. labstreaminglayer/liblsl-Android (MIT). https://github.com/labstreaminglayer/liblsl-Android
24. labstreaminglayer/App-LabRecorder (MIT). https://github.com/labstreaminglayer/App-LabRecorder
25. xdf-modules/libxdf (BSD-2-Clause). https://github.com/xdf-modules/libxdf
26. qualisys/qualisys_lsl_app (MIT). https://github.com/qualisys/qualisys_lsl_app
27. NeuropsyOL/RECORDA (GPL-3.0). https://github.com/NeuropsyOL/RECORDA
28. labstreaminglayer/App-AMTIForcePlate (no license). https://github.com/labstreaminglayer/App-AMTIForcePlate
29. labstreaminglayer/App-OptiTrack (no license). https://github.com/labstreaminglayer/App-OptiTrack
30. Vicon DataStream SDK. https://www.vicon.com/software/datastream-sdk/
31. pyomeca/ezc3d (MIT; release 1.7.2). https://github.com/pyomeca/ezc3d
32. ezc3d, src/modules/ForcePlatforms.cpp (lines 121-155, 209-210). https://github.com/pyomeca/ezc3d/blob/HEAD/src/modules/ForcePlatforms.cpp
33. HAS-Motion Visual3D wiki, FP_CORNERS. https://wiki.has-motion.com/FP_CORNERS
34. HAS-Motion Visual3D wiki, FP_ORIGIN. https://wiki.has-motion.com/FP_ORIGIN
35. AprilRobotics/apriltag (BSD-2-Clause). https://github.com/AprilRobotics/apriltag
36. google-research/libsoftwaresync (Apache-2.0, archived), README. https://github.com/google-research/libsoftwaresync/blob/master/README.md
37. Akhmetyanov et al., "Sub-millisecond Video Synchronization of Multiple Android Smartphones", 2021. https://arxiv.org/abs/2107.00987
38. Android API reference, WifiManager (WIFI_MODE_FULL_LOW_LATENCY). https://developer.android.com/reference/android/net/wifi/WifiManager#WIFI_MODE_FULL_LOW_LATENCY
39. Android API reference, CameraCharacteristics (SENSOR_INFO_TIMESTAMP_SOURCE). https://developer.android.com/reference/android/hardware/camera2/CameraCharacteristics#SENSOR_INFO_TIMESTAMP_SOURCE
40. AndroidX CameraX, ImageInfo reference. https://developer.android.com/reference/androidx/camera/core/ImageInfo
