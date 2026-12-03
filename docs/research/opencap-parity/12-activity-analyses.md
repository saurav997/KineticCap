# Activity analyses and reports

Status: research, not built. Date: 2026-12-03. Part of the OpenCap parity research (see README.md in this folder).

Scope: gait (overground and treadmill), squat, sit-to-stand (STS), jump, timed clinical tests (TUG, 5xSTS, 30-s chair stand), kinematic derivatives (speeds, accelerations, COM, ROM), and a shareable report. Dynamics (joint moments, muscle quantities) belong to the kinetics topic. This document covers only how the analysis layer consumes them.

## 1. What OpenCap does

All of OpenCap's analysis code is Python and runs on a server, after the videos have been uploaded and processed in the cloud. `opencap-processing` and `opencap-analysis` are both Apache-2.0. Both were last pushed on 2026-09-10, and neither repository has a NOTICE file (checked with `gh api .../contents`) [1][2].

**Kinematics library.** `utilsKinematics.kinematics` wraps a scaled OpenSim model plus the IK `.mot`. It returns coordinate values, speeds and accelerations, muscle-tendon lengths, moment arms, COM position, velocity and acceleration, body orientations and angular velocities, and ranges of motion. Each output takes an optional low-pass filter [3].

**Gait** (`ActivityAnalyses/gait_analysis.py`) [4]:
- Events use the Zeni coordinate method [11]. Calcaneus-minus-PSIS and toe-minus-PSIS distances are projected on the pelvis heading in the floor plane. `scipy.signal.find_peaks` gives heel strike (maxima of calc) and toe-off (minima of toe). The prominence values 0.3, then 0.25, then 0.2 are **absolute metres**, not fractions of the signal range. They are relaxed in that order only when the event order comes out wrong (gait_analysis.py:925-934).
- Outputs: stride and step length, step-length symmetry, gait speed (COM displacement over stride time), cadence (120 / stride time), step width, stance, swing, single and double support, midswing dorsiflexion, midswing ankle-height difference, peak angles, ROM per cycle, and curve correlations (gait_analysis.py:234-340).
- Step-length symmetry is the **mean of the per-stride R/L ratios** x 100 (gait_analysis.py:288-296). It is not the ratio of the means.

**Web gait function** (`opencap-analysis/gait_analysis/function/handler.py`) [5]:
- Filters at 6 Hz.
- Analyses only the **right leg** (`legs=['r']`) and **one cycle, the last one** (`n_gait_cycles=1`). It trims the last 0.5 s and falls back to no trim if that fails (lines 79-82).
- Returns 6 scalars with traffic-light bands (lines 137-202):

  | Metric | Green when | Notes |
  |---|---|---|
  | Gait speed | > 67/60 = 1.12 m/s | |
  | Stride length | > 0.45 x height | |
  | Step width | between 4.3 and 7.4 x height-in-m, in cm | |
  | Cadence | > 100 steps/min | |
  | Double support | < 35% | yellow up to +10% |
  | Step-length symmetry | 90-110 | |

  For every higher-is-better metric, the yellow margin is 0.90 x threshold.
- The treadmill variant uses every cycle (`n_gait_cycles=-1`) with `gait_style='treadmill'` (treadmill handler lines 68 and 93) [6].

**Squat** (`squat_analysis.py`, handler filters at 4 Hz) [7][8]:
- Segmentation: minima of `pelvis_ty`, with prominence 0.7 x range and distance 0.5 s. `peak_widths` at rel_height 0.95 gives rep start and end (lines 138-200).
- Single- vs double-leg label: the **difference** between the mean left and right toe heights is above 0.05 m (lines 195-200).
- Outputs: peak angle, peak-angle ratio, ROM, depth (mean and SD), trunk lean relative to the pelvis and to the ground, trunk flexion, and time-normalised curves.

**Sit-to-stand** (`sts_analysis.py`) [9]:
- Segmentation: `pelvis_ty` peaks with height and prominence 0.12 m and distance 0.9 s. A backward search on torso angular velocity (threshold -0.05) finds lean onset, plus 5 cm pelvis thresholds (lines 102, 117, 152, 183).
- Outputs: rise time, STS time, max torso lean, lean and torso angular velocity at lift-off.
- Max knee extension moment needs a dynamic simulation (OpenSimAD / CasADi).

**Max COM height** (`max_centerofmass_vpos`) [10]: returns `np.max(center_of_mass['y'])` after a 10 Hz filter. That is absolute COM height. No standing baseline is subtracted, so it is not a jump height (handler.py:69-80).

**Research code, not in the web app.** `stanfordnmbl/opencap-fshd-dm-analysis` (MIT, README says "tested on MacOS") has featurizers for walk, gait, TUG, 5xSTS, jump, toe stand, arm ROM, curls, run and the Brooke scale [12]. In that code:
- TUG time runs between crossings of 0.3 on normalised hip height.
- The TUG turn comes from **shoulder** heading, with a 1 s Hann-smoothed angular velocity, inside a window within 1 m of the furthest point.
- The jump featurizer outputs only `jump_max_com_vel`, not a height.
- The dataset is on Zenodo under **CC-BY-4.0** (Zenodo API record 13788592) [13].

**Published accuracy**
- Two-camera OpenCap [14]:
  - Joint-angle MAE 4.5 deg, GRF MAE 6.2% BW, joint-moment MAE 1.2% BW*ht.
  - Knee-extension-moment symmetry detected asymmetric squats with AUC 0.90 (field study, 100 participants). Vasti-activation asymmetry gave AUC 0.83 in the lab. These are squat-asymmetry detectors, not disease detectors.
- OpenCap Monocular [15]:
  - 4.8 deg rotational MAE and 3.4 cm pelvis translation.
  - STS knee extension moment MAE 5.8 Nm with r² 0.64, below an 11 Nm clinically meaningful threshold.
  - Walking first-peak KAM MAE 0.36 %BW*ht, against 0.41 for two-camera (Sec. 3.4).
  - Its pipeline uses **WHAM + SMPL** (Sec. 2.2.1, 2.2.3), so it carries SMPL's non-commercial terms.
- Spatiotemporal gait against mocap: ICC >= 0.95 at slow, self-selected and fast speeds, with more speed underestimation at fast speed [16]. This was confirmed from the PMC summary only; the MDPI page returned 403.

**Published latency**
- Two-camera: kinematics about 2 min and kinetics about 35 min, both stated for a single squat [14].
- Monocular: under 2 min for a 10 s video on an RTX 4090. The STS simulation takes "minutes", with no exact figure [15].
- No per-analysis-function runtime is published (unsourced).
- There is no live feedback during capture.

## 2. What KineticCap does today (with path:line refs)

The code was re-read on 2026-12-03. Everything below runs per frame, plus one summary at save.

**What exists**
- Per-frame joint angles (hip, knee, ankle, shoulder, elbow, pelvis, trunk) and a frontal-plane knee "valgus" angle: `domain/model/PoseModels.kt:101-133`.
- Pelvis translation is the pelvis origin (`pelvisTx/Ty/Tz`): `biomechanics/JointAngleCalculator.kt:309-311`.
- Whole-body COM from Winter (2009) segment weights: `JointAngleCalculator.kt:340-368`.
- LSI as `100*(1-|L-R|/max)`, with 100 returned when both sides are under 5 deg: `JointAngleCalculator.kt:370-375`.
- `summarizeSession` (`JointAngleCalculator.kt:378`): peak knee and hip flexion, max valgus, knee ROM symmetry and mean confidence. Its rep counter uses mean-knee hysteresis: a rep starts above 55 deg and is counted when the knee drops back below 28 deg (lines 403-407). It is computed at save (`ui/MocapViewModel.kt:539`, `multiview/MultiviewTriangulator.kt:584`), and the result type is `SessionSummaryMetrics` (`PoseModels.kt:168-179`).

**What is missing**
- Gait events and spatiotemporal metrics.
- STS, TUG, chair-stand and jump analysis.
- Speeds and accelerations.
- Per-rep and per-cycle curves.
- Normative bands.
- A report.

**Monocular world frame**
- MediaPipe world landmarks are hip-centred.
- `biomechanics/GravityAligner.kt:133-156` levels the skeleton to gravity, then shifts only **Y** so that the lowest confident foot point sits at +0.02 m, recomputed **every frame**.
- What still works:
  - Vertical pelvis and COM height above the stance foot, so squat depth and STS pelvis rise work while a foot is on the floor.
  - Same-instant distances between two body points, such as heel-to-heel at heel strike.
- What is lost:
  - Horizontal X/Z root translation, so there is no COM displacement speed and no turn path.
  - Anything during flight: in a jump the lowest foot is re-pinned at 0.02 m, so "both feet above the floor" never fires.
  - Absolute toe height, which the height-based gait fallback needs.
- Two-phone DLT mode has a fixed world frame.

**Foot points on the RTMPose path**
- RTMPose is COCO-17, which has no foot keypoints.
- Heel and toe are synthesised from the ankle with fixed offsets at 0.75x confidence: `ml/OnnxRtmPoseEngine.kt:705-714`.
- So under RTMPose, toe-off, midswing toe clearance, dorsiflexion and the squat single-leg toe flag carry no independent foot information.
- MediaPipe provides real heel and foot-index landmarks.
- The 43-marker set names `r_calc`, `r_toe`, `r.PSIS` and `r.ASIS` (`OpenCapMarkerAugmenter43.kt:151-178`). PSIS and ASIS are rule-derived from the hip.

**Sync**
- `data/sync/SyncModels.kt:9-25`: `SessionSyncRecord` carries title, tag, fps, frame count, model and the two peak knee flexions.
- `data/sync/FirebaseSyncGateway.kt:138-149` writes `users/{uid}/sessions/{id}` (and labProjects and labRuns) with `set({payload, updatedAtEpochMs})`.
- `data/sync/OutboxDrainer.kt:81,89`: remote wins when `remote.updatedAtEpochMs >= local` (wall clock).
- The outbox already has the kinds session, settings, labProject and labRun (lines 98-101).
- `rememberSession` upserts and then enqueues with no transaction, using a random UUID per entry (lines 15-28).

**Share and build**
- `data/SessionRepository.kt:449-454` already shares files through a FileProvider and `ACTION_SEND`.
- `app/build.gradle.kts:14-15`: minSdk 26, targetSdk 35.

**Latency budget.** `docs/OPTIMIZATION_AND_PROFILING.md:30-41`. The angles + 43 markers stage is about 0.6 ms, and the whole pipeline about 15-30 ms, inside a 33.3 ms frame. These are the repo's own estimates, not device measurements.

## 3. Options compared

| Option | Runs where | Code license | Weights license | Play Store usable | Accuracy | Latency | Maturity |
|---|---|---|---|---|---|---|---|
| A. Port opencap-processing / opencap-analysis segmentation and scalars to Kotlin | on-device | Apache-2.0 [1][2] | n/a | Yes, with attribution | Method-level: Zeni coordinate method, see notes [11][17] | O(n); < 1 s expected (unsourced, measure) | Upstream in production; port is new |
| B. Run opencap-processing unchanged (Python + OpenSim) on GCP | cloud | Apache-2.0 | n/a | Yes (server-side), needs marker upload | Same as OpenCap, but needs scaled model + IK that KineticCap does not produce | Upload + IK; ~2 min kinematics per squat at OpenCap [14] | Production at OpenCap |
| C. Pose2Sim `trc_gaitevents.py` (forward_coordinates / height_coordinates / forward_velocity) | either | BSD-3-Clause [18] | n/a | Yes | No numbers in repo (unsourced); documented trade-offs | O(n) | Research community |
| D. Zeni velocity-based event method | either | Published method [11] | n/a | Yes | Impaired treadmill: MS 89%, stroke 75.5% within 1 frame (vs coordinate 67% / 53.6%) [11] | O(n) | Peer-reviewed |
| E. Same-instant inter-heel step length (Stenum-style 2D definition) | on-device | Published method [19] | Use our MediaPipe / RTMPose models | Yes | Side view, 25 Hz: temporal MAE 0.02 s, step length MAE 0.049 m, speed diff < 0.10 m/s [19] | O(n) | Peer-reviewed |
| F. Sports2D (pixel to metre from height, floor angle/origin estimation) | either (reference for a port) | BSD-3-Clause [20] | Its pose models: check per model | Yes if ported | Not evaluated here (unsourced) | O(n) post hoc | Active (pushed 2026-11-30) |
| G. opencap-fshd-dm-analysis featurizers (TUG, 5xSTS, jump, toe stand, ...) | either | MIT [12] | Dataset CC-BY-4.0 [13] | Yes for ported feature code | Feature definitions only; paper figures unverified (see §9) | O(n) | Paper-reproduction code |
| H. gaitmap | either | MIT core; AGPL-3.0 for `gaitmap_mad` [21] | n/a | Core yes; `gaitmap_mad` no for closed source | Built for foot IMUs, not video | n/a | Mature research lib |
| I. mobile-gaitlab (single-camera DNN gait parameters) | cloud | Apache-2.0 code [22] | OpenPose non-commercial; processed trajectories CC BY-NC 2.0; pending Stanford patent [22] | No | Speed r=0.73, cadence r=0.79, GDI r=0.75 [23] | Not reported | Research |
| J. WHAM / GVHMR learned global trajectory | cloud (GPU) | WHAM MIT [24]; GVHMR non-commercial [25] | SMPL non-commercial | No | Not evaluated here | GPU offline | Research SOTA |
| K. OpenSimAD dynamics (STS knee moment, KAM) + muscle-tendon polynomial fitting | cloud | Apache-2.0; OpenSim Apache-2.0; CasADi LGPL-3.0 [26] | n/a (OpenCap model) | Yes, server-side | Monocular STS knee moment MAE 5.8 Nm, r² 0.64 [15] | ~35 min per squat (two-camera) [14]; STS "minutes" [15] | Production (two-camera) |
| L. Foot-keypoint pose model (RTMPose body8-halpe26 / RTMW) via MMPose | on-device | Apache-2.0 (MMPose) [27] | Check per checkpoint (training datasets vary; unchecked) | Probably; verify weights | Not evaluated here | Similar to current RTMPose-m (unsourced) | Mature |
| M. `android.graphics.pdf.PdfDocument` for the report | on-device | AOSP platform | n/a | Yes | n/a | Not benchmarked (unsourced) | API 19+ [28] |
| N. spm1d (SPM curve statistics) | either | GPL-3.0 | n/a | No in a closed app | n/a | n/a | Mature |
| O. kineticstoolkit (filters, derivatives, cycle normalisation) | test tooling | Apache-2.0 | n/a | Not shipped; used for golden fixtures | n/a | n/a | Mature |

Notes:

- **A (port).**
  - The functions are small: `find_peaks`, `peak_widths`, `filtfilt`, `gradient`.
  - The prominences are absolute metres (0.3/0.25/0.2 m) [4]. A fixed 0.3 m prominence on calc-minus-PSIS may fail for short people or slow walkers. Our port keeps upstream values for parity, and adds a height-scaled fallback (prominence = k x leg length, k fitted on our data) as a second pass, flagged in the result.
- **Zeni 2008 accuracy, corrected** [11]. All data at 60 Hz, from markers:
  - Healthy treadmill: 94% of events within 1 frame, for both algorithms combined.
  - Healthy overground: coordinate method 82% within 1 frame and 98% within 2 frames.
  - Impaired treadmill, coordinate method: 67% (MS) and 53.6% (stroke) within 1 frame. The velocity method did better (89% and 75.5%).
  - A 2025 comparison of seven kinematic methods on 4,363 cycles from 588 **able-bodied** subjects found Zeni the most accurate kinematic method [17].
  - The coordinate method is therefore weaker in pathological gait, which is why option D is the second-line detector.
- **C.** Pose2Sim's `forward_coordinates` uses a fixed gait-direction axis, not OpenCap's pelvis-heading projection. `height_coordinates` needs absolute toe height above a fixed floor, so in Monocular it is unavailable until the floor stops being re-anchored per frame (§2), or it must run in 2D pixel space.
- **E.** This is the key finding for Monocular. Step length is the antero-posterior distance between the two heels at the same heel-strike instant. Both heels live in the same hip-centred metric frame, so no root translation is needed. Stride length is the sum of two consecutive steps, and speed is stride length / stride time.
  - Stenum's setup: camera about 1.3 m high and 3.3 m away. Max errors 0.1 s temporal and 0.204 m step length; per-participant mean errors 0.01 s and 0.018 m [19].
  - OpenCap's own step-length definition mixes calc positions at different instants and needs a world frame (gait_analysis.py:259-272) [4].
- **F.** Sports2D is the closest open reference for a Monocular floor plane and metric scale. Port its approach, not its runtime [20].
- **G.** Port the task definitions, not the Snakemake pipeline. Its TUG timing starts at a hip-height crossing, which is not the CDC protocol (see §5). Do not ship the disease classifier.
- **I.** A patent notice is a separate blocker that retraining on our own keypoints would not remove [22].
- **J.** The obvious learned route to Monocular world translation, blocked by licences. OpenCap Monocular itself uses WHAM + SMPL [15], so copying it is not an option for a Play app.
- **L.** This is the cheapest fix for the synthetic-foot problem on the RTMPose path (§2). Until it ships, foot-dependent metrics are disabled under RTMPose.

## 4. Recommendation (on-device / GCP cloud / hybrid) and why

**Approach: hybrid, with nearly everything on-device.**

Build one Kotlin `analysis` module with a streaming half (live cues) and a post-hoc half (on Save). It contains:
- Ports of OpenCap's segmentation and scalar definitions (Apache-2.0, with attribution).
- The Zeni velocity method as the second-line detector, and Pose2Sim `height_coordinates` (BSD-3) as the third.
- The same-instant inter-heel step-length definition, used for Monocular sessions.
- Timed clinical tests built from CDC STEADI protocols and the FSHD-DM definitions (MIT).
- An on-device PDF made with `PdfDocument`.

Results sync to Firestore as small, content-addressed documents.

Only model-based quantities go to an opt-in GCP job that belongs to the kinetics topic: the STS knee extension moment, KAM, and muscle-tendon lengths and moment arms.

**Why**
- Every OpenCap activity metric is an O(n) signal-processing step on trajectories [4][7][9]. On the phone it needs no upload, no cloud wait and no network, it enables live cues, and frames stay on the phone.
- The method evidence holds:
  - Zeni events land within 1-2 frames on healthy marker data [11].
  - Single side-view pose gait reached 0.02 s temporal and 0.049 m step-length MAE [19].
  - OpenCap's spatiotemporal agreement is ICC >= 0.95 [16].
- The learned Monocular trajectory options are non-commercial (J). The same-instant step definition plus a geometric floor anchor is the Play-safe route.
- Dynamics is the one gap a phone cannot close in this stack. OpenSimAD takes minutes to tens of minutes per repetition on a server [14][15], and there is no Android build of OpenSim or IPOPT here (unsourced as to feasibility).

**Prerequisites, re-ranked after the review**
1. **Real foot keypoints, or foot metrics disabled, on the RTMPose path** (option L). This blocks toe-off, clearance, dorsiflexion and the single-leg flag.
2. **A fixed floor for flight phases and height-based events.** Fix the floor plane once at calibration from gravity and the standing pose, instead of re-anchoring every frame. This blocks jump flight detection, COM-rise jump height, `height_coordinates`, and the 30-s chair-stand / TUG fallbacks that use foot height.
3. **Horizontal root translation (WorldFrameAnchor)** in Monocular. This is needed only for COM-displacement gait speed, the TUG turn path and the overground distance walked. It is **not** on the critical path for step length, stride length or speed, which use option E.

## 5. End-to-end design (capture -> compute -> storage in Firebase/GCS -> UI -> export), including the idempotence design and the latency budget

### 5.1 Capture

- Add an activity picker in Capture: `ActivityType` = GAIT_OVERGROUND, GAIT_TREADMILL, SQUAT, SIT_TO_STAND, FIVE_X_STS, CHAIR_STAND_30S, TUG, JUMP_CMJ, SINGLE_LEG_SQUAT_FPPA, FREE.
- The type drives the on-screen instructions:
  - TUG: a 3 m line and a standard arm chair, per CDC STEADI [29].
  - Chair stand: chair height and arms crossed, per CDC STEADI [30].
- **TUG timing follows CDC.** The app plays an audible "Go" and times from that cue until the subject is seated again [29]. Rise-onset time and turn time are reported separately as sub-phases. This avoids FSHD-DM's hip-crossing start, which shortens TUG and biases results against the 12 s cut-off.
- Default 60 fps for gait and jump where CameraX offers it inside the thermal budget, and 30 fps otherwise. Take-off, landing and heel-strike times are interpolated to sub-frame precision.
- `CaptureSession` gains `activityType` and `framesContentHash`, with defaults so old JSON still loads.

### 5.2 Compute

`analysis/Signal.kt` holds the shared signal tools:
- 4th-order zero-phase Butterworth (`filtfilt`).
- Savitzky-Golay derivatives.
- `find_peaks` (height, prominence, distance) and `peak_widths` ports.
- 101-point time normalisation.

It is unit-tested against **golden fixtures** generated by a script with scipy and, independently, kineticstoolkit (O). The fixtures are checked into the repo.

**Streaming** (`StreamingActivityTracker`, causal, constant memory, no allocation per frame, target 1 ms or less per frame):
- Rep and phase state machines for squat, STS and jump.
- Squat depth (pelvis height drop against the standing baseline; works in Monocular today, §2).
- Knee valgus or FPPA at the deepest frame.
- Live cadence from a causal heel-strike detector. It uses a causal 2nd-order low-pass, not the 6 Hz zero-phase filter, then a local maximum of calc-minus-pelvis, confirmed after 3 frames at 30 fps. Expect 1-2 frames of phase-lag bias. Live events are cues, not the reported values.
- TUG, 5xSTS and 30-s chair-stand timers.
- Jump flight detection. This needs prerequisite 2, or a 2D pixel-space foot-lift test against the calibration floor line.

**Post hoc** (`ActivityAnalyzer.run`, on Save):

*Gait*
- Filter at 6 Hz.
- Events, tried in order:
  1. Zeni coordinate method with absolute prominences 0.3, 0.25, 0.2 m.
  2. The same with a height-scaled prominence.
  3. The Zeni velocity method.
  4. `height_coordinates`, only when a fixed floor exists.
- Every stride on **both legs**: step and stride length, step width (ankle medio-lateral distance at 40-60% stance), speed, cadence, stance, swing, single and double support. Clearance and dorsiflexion only with real foot keypoints.
- Mean, SD and n over all cycles.
- Symmetry follows upstream: the mean of the per-stride R/L ratios x 100 [4].
- Step-length definition:
  - Two-phone: OpenCap's world-frame definition.
  - Monocular: the same-instant inter-heel definition (option E).
  - Every result records which definition was used.

*Squat* (4 Hz filter)
- Upstream segmentation.
- Per-rep depth, peak angles, ROM and trunk lean.
- The single-leg flag uses the upstream difference of mean L/R toe heights > 0.05 m. It is disabled under synthetic feet.
- Mean ± SD curves.

*STS*: rise time, STS time, max torso lean, lean and angular velocity at lift-off. These are kinematics only.

*Jump*
- Flight-time height g·t²/8 (interpolated crossings).
- COM rise above the standing COM (needs prerequisite 2 in Monocular).
- Peak COM vertical velocity, as FSHD-DM reports it.
- Both heights are reported, with the method labelled.

*Timed tests*
- TUG total time (from the Go cue), with rise, walk, turn and sit sub-phases. The turn comes from shoulder-heading angular velocity, following FSHD-DM [12].
- 5xSTS time.
- 30-s chair-stand count. A stand that is more than half-way up at 30 s counts as a stand [30].

*Derivatives*: speeds and accelerations for every coordinate and the COM. ROM per cycle or rep.

**Normative bands**, each shown with its source:
- OpenCap's 6 gait bands [5].
- TUG >= 12 s means at risk of falling [29].
- CDC chair-stand age and sex norms [30].
- Cadence >= 100 steps/min as moderate intensity [31].
- Gait speed context: HR 0.88 per 0.1 m/s faster [32].
- LSI is shown without a pass/fail verdict.

### 5.3 Storage, local and Firebase

| Artifact | Where | Written by |
|---|---|---|
| Analysis result | `sessions/{id}.analysis.{analysisKey}.json` (temp file then rename) | Phone |
| PDF | `sessions/{id}.report.{analysisKey}.pdf` | Phone |
| Room row | `analyses(sessionId, analysisKey, activity, algoVersion, resultSha256, scalarsJson, reportPath, computedAtEpochMs)` | Phone, same Room transaction as the outbox entry |
| Analysis doc | `users/{uid}/sessions/{sid}/analyses/{analysisKey}` | Outbox drainer, WriteBatch |
| Session doc | `users/{uid}/sessions/{sid}` gains `activityType`, `activeAnalysisKey`, `headline` (3-6 scalars), `framesContentHash`, `revision`, `deviceId` | Same WriteBatch |
| Report backup (opt-in) | Cloud Storage for Firebase `users/{uid}/reports/{sid}/{analysisKey}.pdf` | Phone |
| Kinetics job (opt-in) | Request `users/{uid}/jobRequests/{jobId}` (client create-only) and state `users/{uid}/jobs/{jobId}` (server-only), both with `type == 'kinetics'` (README D6, D9); the input TRC is a content-addressed blob at `users/{uid}/blobs/sha256/{hex}` and outputs go to `users/{uid}/jobs/{jobId}/out/{attempt}/` (README D4) | Phone creates the request; worker writes the job |

**Analysis document contents**
- The activity, algoVersion, inputHash, params and stepDefinition.
- Scalars, each with value, unit, sd, n, band and bandSource.
- Event times, quality flags, resultSha256, computedAt and a serverTimestamp.
- Curve means and SDs: 101 points x up to 12 channels x 2 sides.

That is estimated at a few tens of KB, against Firestore's 1 MiB document limit. Frames and video never go to Firestore.

### 5.4 Idempotence

- **Content-addressed keys.**
  - `framesContentHash` = SHA-256 over a **fixed binary layout**: little-endian float32 arrays in a defined frame, marker and axis order, plus fps and the landmark count. It is not the JSON encoding, which would shift with serializer or float-format changes.
  - `ALGO_VERSION` is **derived at build time** from a hash of the analysis module sources and its golden fixtures, so a code change cannot ship without changing the key.
  - `analysisKey` = hex(SHA-256(ALGO_VERSION | activityType | canonical params | framesContentHash)), truncated to 32 hex characters.
- **Same key means the same document.** Retries, double taps and outbox replays converge on one local file and one Firestore document ID through `set()`.
  - The drainer first reads the existing document. If it exists with a **different** `resultSha256`, the drainer does not overwrite it. It records a determinism fault, which is a bug signal.
  - A new algorithm version creates a new document. Old reports stay readable, and `activeAnalysisKey` moves to the new one.
- **One write unit.**
  - The Room analyses row and the outbox entry are written in one Room transaction. This fixes the "upsert then enqueue" gap for this kind.
  - The session pointer (`activeAnalysisKey`, `headline`) and the analysis document go out in one Firestore `WriteBatch`, so a reader never sees a pointer to a missing analysis.
  - Readers still tolerate a dangling pointer by showing "analysis syncing".
- **Outbox ordering.**
  - The new kind `analysis` is coalesced per (kind, entityId), keeping only the latest entry.
  - Session writes follow the D2 rev rule ([README](README.md) D2), not wall-clock `>=`: `rev == resource.rev + 1` or an exact `editId` replay. If two phones both send revision 6, the second is rejected and goes through the conflict path (read, compare `editId`, three-way merge against `baseRev`).
  - The same mechanism should replace `OutboxDrainer.kt:81,89` for sessions; that belongs to the Firebase audit topic (13-firebase-audit.md).
- **Deletes.** Firestore does not delete subcollections when a parent document is deleted. Clients never delete documents (README D5, D18): the client only tombstones the session (`deleted`, `deletedAt`, through the rev rule). After the 30-day trash, the server purge function cascades over `analyses/*`, report blobs and job outputs, treats "not found" as success, and reduces the session doc to `{rev, deleted, deletedAt}`. A phone that pulls an analysis whose parent is tombstoned drops it locally.
- **PDF.** The PDF is derived data, identified by `analysisKey` + `resultSha256`. Its "generated" date is `computedAtEpochMs`, not the render time. Re-rendering on another device from the Firestore document gives the same numbers. Byte identity is not guaranteed because of PDF metadata (unsourced).
- **Cloud jobs.** Android `DocumentReference` has no `create()` method [33]. Create-only behaviour is enforced in security rules:

  ```
  match /users/{uid}/jobRequests/{jobId} {
    allow create: if request.auth.uid == uid
                  && resource == null
                  && request.resource.data.type == 'kinetics'
                  && jobId == request.resource.data.jobId;
    // after creation, only these two client fields may change (README D6, 15 §8)
    allow update: if request.auth.uid == uid
                  && request.resource.data.diff(resource.data).affectedKeys()
                       .hasOnly(['cancelRequested', 'retryNonce']);
    allow delete: if false;
    allow read: if request.auth.uid == uid;
  }
  match /users/{uid}/jobs/{jobId} {
    allow create, update, delete: if false;   // server-only (Admin SDK bypasses rules)
    allow read: if request.auth.uid == uid;
  }
  ```

  - `jobId` is SHA-256 over (uid, type, sorted input SHA-256s, pipelineVersion, canonical params), with no sessionId (README D9). The request is sent with plain `set()` from the Room outbox, and `PERMISSION_DENIED` on create means "already submitted", not an error (README D10).
  - Retries keep the same `jobId` (README D8). Cloud Run `maxRetries = 0`; a server sweeper retries a failed or lease-expired job up to 3 attempts and counts `attempt`. A user Retry writes a new `retryNonce` on the same request, rate-limited in the UI. New settings produce a new `jobId` naturally.
- **Worker.**
  - Eventarc cannot target a Cloud Run **job** directly. The documented route is Eventarc -> Workflows -> the Cloud Run Admin API connector [34][35]. The alternative is an Eventarc-triggered Cloud Run **service** that calls `jobs.run`.
  - The worker claims the job in a transaction (queued -> running) with a `leaseExpiresAt`. An expired lease can be reclaimed, so a crashed execution cannot leave a job running forever.
  - Outputs go to `users/{uid}/jobs/{jobId}/out/{attempt}/` with `ifGenerationMatch=0` (README D4), and the final transaction points the job's manifest at that attempt.
  - Firestore-triggered handlers are at-least-once, so the handler is idempotent and drops events older than N hours, as Google recommends [36].
  - No Cloud Tasks (README D7): an HTTP task's dispatch deadline is shorter than a kinetics run. Dispatch may fire twice; the worker lease transaction, not the dispatcher, is the dedupe, and the losing execution exits 0.

### 5.5 UI

- **Capture:** the activity picker, instructions, and HUD chips for reps, depth, valgus at depth, cadence and timers.
- **Sessions cards:** headline scalars with green, amber or red bands.
- **Session detail, Analysis tab:** L/R mean ± SD curves, an event timeline, and per-stride or per-rep tables. Each metric shows its definition and its band source. Quality flags cover low-confidence frames, the view angle, strides detected, synthetic feet and the step definition used.
- **Re-analyse** is enabled only when the build's `ALGO_VERSION` differs from the stored one.
- When gait events fail at every fallback, the tab shows "gait events not detected" and the reason (path not straight, feet occluded, fewer than 2 strides). It never shows zeros.

### 5.6 Export

`report/ReportRenderer.kt` draws an A4 PDF with `PdfDocument` (`startPage`, `getCanvas`, `finishPage`, `writeTo`) [28] and shares it through the existing FileProvider / `ACTION_SEND` path (`SessionRepository.kt:449-454`).

| Page | Contents |
|---|---|
| 1 | Header: alias, date, activity, mode, model, fps, calibration. Headline tiles with bands and band sources. A plain summary. |
| 2 | Curves, event timeline, and per-stride or per-rep table. |
| 3 | Method, limitations (Monocular vs Two-phone, the not-a-medical-device statement), quality flags, and a footer with app version, `ALGO_VERSION` and `analysisKey`. |

A second device re-renders the PDF from the Firestore document, because frames are not synced. Existing TRC, MOT and CSV exports gain an optional events and analysis CSV.

### 5.7 Latency budget

All figures are targets, not measurements.

| Stage | Target |
|---|---|
| Streaming tracker | 1 ms or less per frame added to the 33.3 ms frame (angles + markers ~0.6 ms today) |
| Rep count, depth and valgus shown | 300 ms or less after the rep ends |
| Cadence update | within 1 step of each heel strike, plus 1-2 frames of filter lag |
| TUG, 5xSTS and 30-s timers | start and stop within 2 frames of the cue or detected event |
| Jump flight height shown | 500 ms or less after landing |
| Post-hoc analysis, 900 frames | 1 s or less on a mid-range phone |
| PDF render | 2 s or less |
| Card headline visible | 1.5 s or less after Save |
| Firestore WriteBatch committed | 5 s or less after Save, when online |
| Opt-in kinetics | 10 min or less per STS repetition (stretch target), with a notification when done |

The timing floor: dh/dt = g·t/4 ≈ 1.2 m/s for a 0.5 s flight, so one 33 ms frame is about 4 cm of jump height (derived from the formula). This is why 60 fps and sub-frame interpolation matter.

## 6. Acceptance behaviors (numbered, each observable by driving the app)

Timings are measured against a screen recording whose frame timestamps are aligned to the pose-frame timestamps in the saved session JSON.

1. Choose "Squat" and do 5 bodyweight squats in front of one phone, in Monocular and MediaPipe mode. The HUD rep counter reads 5 within 0.3 s of the last stand-up, and each rep chip shows depth in cm and valgus at the deepest frame.
2. Save a 30 s walking trial in Two-phone mode with at least 3 strides per side. Within 1.5 s of Save, the Sessions card shows cadence, gait speed, stride length and double support %, each coloured green, amber or red. Tapping a tile shows the threshold and its source, for example "OpenCap gait function: > 1.12 m/s".
3. On the same trial, the Analysis tab lists every detected stride for **both** legs, with a mean ± SD and n row. Step-length symmetry equals the mean of the per-stride R/L ratios x 100, recomputable from the table.
4. Walk a taped 5 m path to a 100 steps/min metronome. Reported cadence is 100 ± 3 steps/min. Mean stride length is within 5 cm of the tape in Two-phone mode. In Monocular mode it is within the tolerance measured in validation, or hidden, and the method label reads "same-instant heel distance".
5. With the RTMPose model selected, the Analysis tab shows "needs foot keypoints" for toe-off-based swing, toe clearance, dorsiflexion and the squat single-leg flag, instead of values.
6. Choose "TUG". The app shows the 3 m line and arm-chair instruction and plays a "Go" cue. The timer runs from the cue until the subject is seated again. Within 1 s of sitting, the result shows the total time, a red flag at 12 s or more with the CDC STEADI source, and the rise, walk, turn and sit sub-phase times.
7. Choose "30-s chair stand". The counter stops itself at 30 s, counts a stand that is more than half-way up at 30 s, and compares the count with the CDC age and sex table using the age and sex entered in calibration.
8. Choose "Jump" and do 3 countermovement jumps with the floor fixed at calibration. Each jump shows a flight-time height and a COM-rise height within 0.5 s of landing, and the report labels both methods.
9. Tap "Share report" on an analysed session. The share sheet opens with a 2-3 page PDF within 2 s, and its footer shows the app version, `ALGO_VERSION` and `analysisKey`. Sharing the same session from a second signed-in phone gives a report with identical numbers and the same generated date.
10. In airplane mode, record and save a gait trial, then tap Save and Re-analyse several times. All metrics and the PDF are available offline. After reconnecting, the Firestore console shows exactly one `analyses` document for the session, and the session document's `activeAnalysisKey` matches it.
11. Re-analyse on an unchanged session with an unchanged build does nothing visible and creates no new document. After installing a build whose analysis code changed, Re-analyse creates one new analysis document, and the old report still opens.
12. Delete a session on phone A. After phone B syncs, the card is gone on B and no `analyses` documents remain under that session in the Firestore console.
13. With cloud kinetics off (the default), an instrumented-build test with a fake sync gateway shows that no outbox payload or Cloud Storage upload contains marker or frame arrays, and the Cloud Storage audit log shows no kinetics input TRC blob and no `jobRequests` doc for the user. With it on, the STS report gains a "Peak knee extension moment (Nm)" row after the job finishes, and a notification announces it.
14. Submitting kinetics twice for the same take leaves one `jobs` document and one job execution in Cloud Run job history.
15. Walk diagonally or along a curve. The report either shows events from a fallback detector with a "path not straight" note naming the detector, or "gait events not detected" with the reason. It never shows a silent zero.

## 7. How this beats OpenCap

1. **Instant and offline.** OpenCap's analyses run only after upload and cloud processing: about 2 min of kinematics per squat for two-camera [14], and under 2 min per 10 s video on an RTX 4090 for Monocular [15]. KineticCap targets about 1 s after Save, with no network.
2. **Live feedback.** OpenCap has none during capture. KineticCap shows reps, depth, valgus, cadence and timers while the person moves.
3. **More clinical tasks in the product.** OpenCap's web app exposes overground and treadmill gait, squat and max COM height [2]. KineticCap adds TUG (CDC-protocol timing), 5xSTS, the 30-s chair stand with CDC norms, CMJ height, single-leg squat FPPA and LSI reporting.
4. **Better statistics.** OpenCap's web gait function reports one cycle of the right leg only [5]. KineticCap reports every stride for both legs, with mean, SD and n. OpenCap's "max COM" is absolute COM height [10]; KineticCap reports a jump height by two labelled methods.
5. **Play-safe Monocular.** OpenCap Monocular depends on WHAM + SMPL [15]. KineticCap's Monocular gait uses a geometric same-instant definition with no non-commercial weights.
6. **A shareable PDF** with bands, their sources and a reproducibility key. No PDF export was found in OpenCap's repositories (unsourced as a negative).
7. **Privacy and fidelity.** Frames never leave the phone unless the user opts in to kinetics. Analyses are content-addressed, written atomically, and guarded against silent overwrites.
8. **Kinetics parity on opt-in**, using OpenCap's own Apache-2.0 OpenSimAD on GCP.

## 8. Risks and open questions

**Risks**
- **Foot keypoints.** Under RTMPose (COCO-17), heel and toe are synthetic (`OnnxRtmPoseEngine.kt:705-714`). Until a foot-keypoint model ships, several gait and squat metrics are disabled on that path.
- **Floor re-anchor.** The per-frame floor re-anchor blocks flight detection and the height-based event fallback in Monocular. Fixing the floor at calibration assumes a flat floor and a static phone.
- **Marker quality.** OpenCap's absolute thresholds (0.3 m prominence, 0.05 m toe difference, 0.12 m STS rise) were tuned on OpenCap's LSTM-augmented markers. Ours are rule-based, so the thresholds may need retuning on our own labelled data.
- **Frame rate.** At 30 fps, events are quantised to 33 ms. Zeni's figures are at 60 Hz on markers [11], and the coordinate method is much weaker in impaired gait (53.6-67% within 1 frame).
- **Regulatory.** Fall-risk flags and "good" bands can make the app a medical device in some jurisdictions. Keep the wording informational, show sources, add a not-a-medical-device statement, and ship no disease classifier.
- **FPPA validity.** The review evidence that 2D FPPA agrees poorly with 3D knee angles, and the contested LSI 90% threshold, come from search summaries, not papers read in full (unsourced). Present FPPA and LSI as within-person trends without verdicts.
- **Determinism.** Porting scipy semantics (`find_peaks` prominence, `peak_widths` interpolation) can drift. The golden fixtures from scipy and kineticstoolkit guard this, and the build-hash `ALGO_VERSION` guards against shipping a drift unnoticed.
- **Opt-in kinetics** changes the privacy promise. It needs consent UI and a retention policy, and costs CPU minutes per trial.
- **Licences to avoid.** spm1d is GPL-3.0, so do not port it. gaitmap_mad is AGPL-3.0. mobile-gaitlab is non-commercial and has a patent notice.

**Open questions**
1. What step-length and speed error does the Monocular same-instant definition reach with one tripod side view? Validate against Two-phone DLT and a tape. That number decides whether Monocular distance metrics are shown or hidden.
2. Which RTMPose foot-keypoint checkpoint (halpe26, RTMW) has weights whose training-data terms allow commercial use, and what does it cost in per-frame latency?
3. Which target devices sustain 60 fps with RTMPose-m inside the thermal budget?
4. Who signs off on clinical wording and band choices? Should bands be age- and sex-specific everywhere?
5. Should report PDFs back up to Cloud Storage by default, or only be re-rendered from Firestore on other devices?
6. Is cloud kinetics in scope for v1, or does the STS knee-moment row ship later?
7. Should a quasi-static on-device knee-moment surrogate be offered as an "estimate"? Its validity is unsourced.
8. Should an `ALGO_VERSION` change re-analyse old sessions in the background, or only on demand?

## 9. Verification notes (which claims the skeptic refuted or could not support, and how they were resolved)

| Original claim | Verdict | Resolution |
|---|---|---|
| Zeni prominence 0.3/0.25/0.2 "of the signal range" | Refuted | They are absolute metres (gait_analysis.py:925-934). The spec now says so, and adds a separately flagged height-scaled second pass. |
| Zeni 94% / 89% / 98% accuracy figures | Refuted in part | Corrected in §3: 94% is both algorithms on healthy treadmill. The coordinate method gives 82% / 98% overground, and 67% (MS) and 53.6% (stroke) impaired. 89% is the velocity method for MS. The velocity method was added as option D. |
| Symmetry = 100 x mean R / mean L | Refuted | Upstream is the mean of per-stride ratios. Acceptance 3 uses the upstream definition. |
| Squat single-leg label from absolute toe height | Corrected | It is the difference of mean L/R toe heights > 0.05 m. |
| The web gait handler analyses the last cycle | Confirmed, incomplete | It also uses the right leg only and trims the last 0.5 s. It has a 0.90 x yellow margin. |
| Monocular has no vertical pelvis or COM motion, so squat depth and STS are impossible | Refuted | The Y re-anchor keeps height above the stance foot. Only horizontal translation and flight phases are lost. |
| Step length and speed are impossible in Monocular | Refuted | Same-instant inter-heel definition (option E). WorldFrameAnchor was taken off the critical path for these metrics. |
| Flight-time jump and height-based events stay available in Monocular | Refuted | Both need the fixed-floor prerequisite or 2D pixel-space detection. |
| The 43-marker set is adequate for Zeni | Partly refuted | It is adequate for MediaPipe. Under RTMPose the feet are synthetic, so prerequisite 1 and acceptance 5 were added. |
| TUG starts at rise onset | Design error | CDC times from "Go". The app now uses a Go cue and reports rise onset separately. |
| Jump height "adapted from FSHD-DM" | Refuted | FSHD-DM outputs only `jump_max_com_vel`. The heights are our own definitions. |
| FSHD-DM Zenodo dataset licence unchecked | Resolved | CC-BY-4.0 [13]. |
| NEJM AI: 129 participants, 82% balanced accuracy | Unsupported | The primary page returned 403. Dropped from the argument, and not cited as fact. |
| Monocular KAM in Sec. 3.3 / 2.1 | Corrected | Sec. 3.4. The Monocular pipeline uses WHAM + SMPL, which was added to the licence findings. |
| PLOS ~2 min / ~35 min "per trial" | Corrected | Stated for a single squat. |
| Sensors 2025 ICC >= 0.95 | Supported via summary | The MDPI page returned 403. Confirmed from the PMC summary only, and labelled as such. |
| Firestore `create()` | Refuted | There is no such Android method. Replaced with a security rule (create-only, deny update) and late-rejection UX. |
| An Eventarc trigger starts a Cloud Run job | Refuted | Replaced with Eventarc -> Workflows -> Cloud Run Admin API, or Eventarc -> a Cloud Run service. A lease was added to the claim. |
| Network inspector acceptance | Not observable | Replaced with a fake-gateway payload test plus a Cloud Storage audit-log check. |
| Idempotence gaps: manual ALGO_VERSION, JSON hash, two-entity pointer, revision ties, subcollection cascade | Design problems | Fixed in §5.4: a build-hash version, a binary hash, a WriteBatch, a (revision, deviceId) tiebreak, explicit subcollection deletes, and a resultSha256 overwrite guard. |
| opencap-processing NOTICE | Checked | Neither opencap-processing nor opencap-analysis has a NOTICE file. Attribution goes in our NOTICE and in the source headers. |
| mobile-gaitlab only blocked by OpenPose | Incomplete | It also has a pending-patent notice and CC BY-NC 2.0 data. |
| FPPA reliability and LSI 90% critiques | Unsupported (secondary) | Kept only as a risk, marked unsourced, and the design avoids verdicts on these metrics. |
| Missed options | Added | Sports2D, foot-keypoint models, the Zeni velocity method, the same-instant step definition, kineticstoolkit, and spm1d (GPL, avoid). |

## Sources

1. opencap-processing repository (licence, contents). https://github.com/opencap-org/opencap-processing
2. opencap-analysis repository (licence, functions). https://github.com/opencap-org/opencap-analysis
3. utilsKinematics.py. https://github.com/opencap-org/opencap-processing/blob/main/utilsKinematics.py
4. gait_analysis.py. https://github.com/opencap-org/opencap-processing/blob/main/ActivityAnalyses/gait_analysis.py
5. gait_analysis handler. https://github.com/opencap-org/opencap-analysis/blob/main/gait_analysis/function/handler.py
6. treadmill_gait_analysis handler. https://github.com/opencap-org/opencap-analysis/blob/main/treadmill_gait_analysis/function/handler.py
7. squat_analysis.py. https://github.com/opencap-org/opencap-analysis/blob/main/squat_analysis/function/squat_analysis.py
8. squat_analysis handler. https://github.com/opencap-org/opencap-analysis/blob/main/squat_analysis/function/handler.py
9. sts_analysis.py. https://github.com/opencap-org/opencap-processing/blob/main/ActivityAnalyses/sts_analysis.py
10. max_centerofmass_vpos handler. https://github.com/opencap-org/opencap-analysis/blob/main/max_centerofmass_vpos/function/handler.py
11. Zeni, Richards, Higginson 2008, two simple methods for determining gait events from kinematic data. https://pmc.ncbi.nlm.nih.gov/articles/PMC2384115
12. opencap-fshd-dm-analysis. https://github.com/stanfordnmbl/opencap-fshd-dm-analysis
13. Zenodo record 13788592 (licence cc-by-4.0). https://zenodo.org/api/records/13788592
14. Uhlrich et al. 2023, OpenCap, PLOS Computational Biology. https://journals.plos.org/ploscompbiol/article?id=10.1371/journal.pcbi.1011462
15. OpenCap Monocular, arXiv 2603.24733. https://arxiv.org/html/2603.24733v1
16. Sensors 2025, 25(20):6474, OpenCap spatiotemporal validity (via PMC). https://www.ncbi.nlm.nih.gov/pmc/articles/PMC12568194/
17. arXiv 2503.00794, comparison of kinematic gait-event methods. https://arxiv.org/abs/2503.00794
18. Pose2Sim trc_gaitevents.py. https://github.com/perfanalytics/pose2sim/blob/main/Pose2Sim/Utilities/trc_gaitevents.py
19. Stenum, Rossi, Roemmich 2021, two-dimensional video-based analysis of human gait, PLOS Computational Biology. https://journals.plos.org/ploscompbiol/article?id=10.1371/journal.pcbi.1008935
20. Sports2D. https://github.com/davidpagnon/Sports2D
21. gaitmap (LICENSE). https://github.com/mad-lab-fau/gaitmap
22. mobile-gaitlab. https://github.com/stanfordnmbl/mobile-gaitlab
23. Kidziński et al. 2020, Nature Communications. https://doi.org/10.1038/s41467-020-17807-z
24. WHAM. https://github.com/yohanshin/WHAM
25. GVHMR LICENSE. https://github.com/zju3dv/GVHMR/blob/main/LICENSE
26. CasADi (LGPL-3.0). https://github.com/casadi/casadi
27. MMPose (Apache-2.0). https://github.com/open-mmlab/mmpose
28. Android PdfDocument reference. https://developer.android.com/reference/android/graphics/pdf/PdfDocument
29. CDC STEADI, Timed Up & Go assessment. https://www.cdc.gov/steadi/media/pdfs/STEADI-Assessment-TUG-508.pdf
30. CDC STEADI, 30-Second Chair Stand assessment. https://www.cdc.gov/steadi/media/pdfs/STEADI-Assessment-30Sec-508.pdf
31. Tudor-Locke et al. 2018, cadence thresholds (PubMed 29858465). https://pubmed.ncbi.nlm.nih.gov/29858465/
32. Studenski et al. 2011, gait speed and survival (PubMed 21205966). https://pubmed.ncbi.nlm.nih.gov/21205966/
33. Firestore Android DocumentReference. https://firebase.google.com/docs/reference/android/com/google/firebase/firestore/DocumentReference
34. Eventarc targets. https://docs.cloud.google.com/eventarc/docs/targets
35. Workflows, execute Cloud Run jobs. https://docs.cloud.google.com/workflows/docs/tutorials/execute-cloud-run-jobs
36. Firebase, retry asynchronous functions. https://firebase.google.com/docs/functions/retries
37. Cloud Tasks, tasks.create (no longer cited in the body; Cloud Tasks was dropped per README D7). https://docs.cloud.google.com/tasks/docs/reference/rest/v2/projects.locations.queues.tasks/create
