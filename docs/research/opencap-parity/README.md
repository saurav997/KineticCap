# OpenCap parity and beyond: research index and plan

Status: plan. Nothing in this plan is built except the capture-quality warnings listed as shipped in `../STATUS.md` and [17-capture-qc.md](17-capture-qc.md). Date: 2026-12-04 (topic files 01, 02, 16, 18 and 19 integrated).

## How to read this folder

Each numbered file covers one topic in the same nine-section shape: what OpenCap does, what KineticCap does today (with `path:line` references), options compared (with code and weights licences), a recommendation, an end-to-end design, acceptance behaviors, how it beats OpenCap, risks, and verification notes. Every factual claim in a topic file carries a numbered source; this README cites primary URLs for the numbers it repeats and otherwise points to the topic file that holds the source.

| File | Topic | Recommendation in one line |
|---|---|---|
| [01-marker-augmenter.md](01-marker-augmenter.md) | Trained marker augmenter (OpenCap LSTM v0.3) | On-device pure-Kotlin LSTM kernel (ONNX as CI oracle and fallback), Linear model for live preview; weights ship after a training-data legal review |
| [02-opensim-scale-ik.md](02-opensim-scale-ik.md) | OpenSim model, scaling, IK | On-device Kotlin OpenSim-compatible scale + IK from opencap-core's own XMLs; real OpenSim 4.6 in the cloud as verifier, optional version and CI oracle |
| [03-kinetics.md](03-kinetics.md) | GRF, joint moments, KAM, muscle forces | On-device GaitDynamics refinement + COP MLP + inverse dynamics for gait; opt-in GCP simulation for the rest |
| [04-validation-benchmark.md](04-validation-benchmark.md) | Accuracy against marker mocap | Three-tier harness on OpenCap LabValidation; one Kotlin scorer; published per build, device and delegate |
| [05-monocular-3d.md](05-monocular-3d.md) | Single-phone 3D | On-device "KC-Refine" (Ceres, OpenSim-topology skeleton) behind a prototype gate; opt-in licence-clean cloud "Lab-grade" |
| [06-camera-calibration.md](06-camera-calibration.md) | Intrinsics, extrinsics, world frame | All on the phone: fix today's solver, Camera2/lens/community intrinsics, board rig calibration, keypoint fallback |
| [07-pose-models.md](07-pose-models.md) | 2D pose, live and high-accuracy tiers | MediaPipe Full live, MediaPipe Heavy re-inference on recorded video; RTMPose Halpe26 behind a licence gate |
| [08-session-video.md](08-session-video.md) | Video, 60/120/240 fps, playback, de-identification, upload | Record and re-infer on the phone; resumable content-addressed upload only on opt-in |
| [09-multi-camera.md](09-multi-camera.md) | 3 to 5 phones | Hub + up to 4 guests on LAN, SNTP clock sync, N-view weighted DLT, persisted rig |
| [10-web-dashboard.md](10-web-dashboard.md) | Web viewer, plots, downloads, LAN live view | Phone computes; Firebase delivers immutable artifacts; React + three.js on Hosting |
| [11-sharing-collaboration.md](11-sharing-collaboration.md) | Subjects, consent, roles, links, residency | Local-first; role-gated metadata; signed-URL link service; HIPAA mode blocked until BAA scope is confirmed |
| [12-activity-analyses.md](12-activity-analyses.md) | Gait, squat, STS, jump, timed tests, PDF | One Kotlin analysis module, live and post-hoc; only model-based quantities go to the cloud |
| [13-firebase-audit.md](13-firebase-audit.md) | What sync does today and what is wrong | Coalesced per-entity outbox, rev rules, Firestore persistence off, local trash |
| [14-firebase-target.md](14-firebase-target.md) | Target Firebase and GCP data architecture | Typed metadata + content-addressed blobs + server-only job and blob state |
| [15-gcp-compute.md](15-gcp-compute.md) | Cloud processing backbone | Cloud Run jobs (CPU for OpenSim, L4 for pose) dispatched by Eventarc -> Workflows from Firestore job docs |
| [16-depth-sensing.md](16-depth-sensing.md) | Android depth as the LiDAR counterpart | On-device only: a one-day ARCore feasibility spike, then a setup-sweep metric floor; ARCore raw-depth "Depth assist" in Labs only if the spike passes |
| [17-capture-qc.md](17-capture-qc.md) | Live capture quality control | One on-device `CaptureQc` module; partly shipped |
| [18-research-consent-privacy.md](18-research-consent-privacy.md) | Consent, sharing levels, de-identification, withdrawal, backup, Play declarations | OpenCap's four strings keep their public-sharing meaning; separate "Video in your cloud" and algorithm-development choices; post-capture blur with self-audit; withdrawal enforced at read time |
| [19-lab-integration.md](19-lab-integration.md) | Force plates, Vicon/QTM/OptiTrack/LSL sync | On-device `LabLink` (QTM RT direct first, Nexus UDP, LSL, OptiTrack XML), C3D/XDF import, cross-correlation fine sync; optional open-source lab-PC bridge; no GCP |

Every topic in the inventory now has a file; numbers 01-19 are all present. The web app labels the shoulder variant "Full body model with ISB shoulder (in beta)" ([01](01-marker-augmenter.md) §1, citing `Neutral.vue`).

Conventions used below:

- "Target" means a design goal nobody has measured. "Measured" is used only where a source measured it. "Unsourced" means no source was found.
- Sizes: S under 1 week, M 1-3 weeks, L 3-6 weeks, XL over 6 weeks, for one engineer. These are our estimates (unsourced).
- Where this README picks between two topic files, the decision is listed in section 2.3 and overrides both files until they are edited to match.

## 1. Feature inventory

"Has it" is checked against the code on 2026-12-03 (the prior audit plus spot checks; for example the essential-matrix typo is still at `app/src/main/java/com/kineticcap/mocap/multiview/MultiviewLinearAlgebra.kt:400`, and the five-minute stop exists at `app/src/main/java/com/kineticcap/mocap/capture/CaptureBudget.kt:8`).

| # | OpenCap feature | KineticCap has it | Gap in one line | Topic file |
|---|---|---|---|---|
| 1 | Multi-camera capture, 2 to 5 devices | partial | Exactly two phones; hub accepts one TCP client | [09](09-multi-camera.md) |
| 2 | Browser-controlled recording (session state machine) | partial | Phone-to-phone LAN control only; no web controller | [09](09-multi-camera.md), [10](10-web-dashboard.md) |
| 3 | QR-code device join | yes | QR + NSD; v2 QR should carry address and hotspot credentials | [09](09-multi-camera.md) |
| 4 | Raw video recording, upload, storage | no | `videoFilePath` never written; no `camera-video` | [08](08-session-video.md) |
| 5 | Selectable 60/120/240 fps with per-rate limits | partial | All presets 30 fps | [08](08-session-video.md) |
| 6 | Time limit, auto-stop, cancel upload | partial | 5-min auto-stop shipped; no per-fps limit, no upload to cancel | [08](08-session-video.md), [17](17-capture-qc.md) |
| 7 | Portrait/landscape with rotation-aware intrinsics | partial | K ignores crop and zoom | [06](06-camera-calibration.md) |
| 8 | Per-device intrinsics database | partial | Camera2 focal mm only, no distortion | [06](06-camera-calibration.md) |
| 9 | Intrinsic calibration tool | no | None | [06](06-camera-calibration.md) |
| 10 | Checkerboard extrinsics and world frame | no | Body-keypoint essential matrix with a known typo | [06](06-camera-calibration.md) |
| 11 | Exhaustive calibration fallback, automatic solution choice | no | One solve, no fallback | [06](06-camera-calibration.md) |
| 12 | Reuse a calibrated setup ("same setup") | no | Pose re-estimated per trial; Reset tears pairing down | [09](09-multi-camera.md), [06](06-camera-calibration.md) |
| 13 | Multi-video time sync (velocity, punch, reprojection refine) | partial | Velocity correlation only; frame-index lag drifts | [09](09-multi-camera.md) |
| 14 | High-accuracy 2D pose with person detection | partial | MediaPipe/RTMPose-m live; RTMPose path fabricates 16 landmarks | [07](07-pose-models.md) |
| 15 | Subject tracking, background-person rejection | partial | ONNX ROI only; no detector or identity | [07](07-pose-models.md), [17](17-capture-qc.md) |
| 16 | Session-level keypoint filter frequency | partial | Global cutoff; data double-smoothed | [07](07-pose-models.md) |
| 17 | Confidence-weighted N-view triangulation, gap fill | partial | Two-view DLT; NaN, no spline fill | [09](09-multi-camera.md) |
| 18 | Pose-keypoint (pickle) download | partial | Landmarks exported, but filtered and not per-camera raw | [08](08-session-video.md) |
| 19 | Learned marker augmenter (LSTM v0.3) | partial | Rule-based 43 markers, not trained; 41 of OpenCap's 43 names, no `_study`, no HJC | [01](01-marker-augmenter.md), [07](07-pose-models.md) |
| 20 | Musculoskeletal model selection (LaiUhlrich2022 or its shoulder variant) | no | No OpenSim model | [02](02-opensim-scale-ik.md) |
| 21 | OpenSim scaling from a neutral pose (upright or "any pose" setup) | partial | One global scale; not idempotent | [02](02-opensim-scale-ik.md), [17](17-capture-qc.md) |
| 22 | OpenSim IK with scaled-model download | no | Analytic angles; backend IK hook never called | [02](02-opensim-scale-ik.md), [04](04-validation-benchmark.md), [15](15-gcp-compute.md) |
| 23 | Muscle-driven simulation (OpenSimAD/Moco) | no | None | [03](03-kinetics.md) |
| 24 | Hybrid ML + simulation GRF (GaitDynamics, COP) | no | None | [03](03-kinetics.md) |
| 25 | KAM, MCF, inverse dynamics | no | None | [03](03-kinetics.md) |
| 26 | Kinematic utilities (speeds, COM, ROM, moment arms) | partial | Angles and COM only | [12](12-activity-analyses.md) |
| 27 | Gait analysis (overground, treadmill) | no | None | [12](12-activity-analyses.md) |
| 28 | Sit-to-stand analysis | no | None | [12](12-activity-analyses.md) |
| 29 | Squat analysis | partial | Rep count and peak flexion only | [12](12-activity-analyses.md) |
| 30 | Jump / max COM height | no | Floor re-anchored per frame | [12](12-activity-analyses.md) |
| 31 | Serverless analysis functions | no | Only a loopback re-smoothing server | [15](15-gcp-compute.md), [12](12-activity-analyses.md) |
| 32 | Cloud GPU processing with queue and health checks | partial | All on-device; no queue | [15](15-gcp-compute.md) |
| 33 | Reprocess with different settings | no | No video kept, so no re-inference | [15](15-gcp-compute.md), [08](08-session-video.md) |
| 34 | Idempotent result write-back and trial claiming | partial | Doc id per session, but stale overwrite and account leak | [13](13-firebase-audit.md), [14](14-firebase-target.md) |
| 35 | Save-on-phone mode | yes | Guest local-only rule defeated by back-fill | [13](13-firebase-audit.md) |
| 36 | Subject management | no | One global profile | [11](11-sharing-collaboration.md), [14](14-firebase-target.md) |
| 37 | Session/trial hierarchy, rename, tags, trash | partial | Flat sessions; delete has no undo | [14](14-firebase-target.md), [10](10-web-dashboard.md) |
| 38 | Per-session processing settings as metadata | partial | `modelName` is the requested model, not what ran | [14](14-firebase-target.md) |
| 39 | Accounts with profile and email verification | partial | No verification, reset or masked password | [14](14-firebase-target.md) |
| 40 | Public sessions and share links | no | File share sheet only | [11](11-sharing-collaboration.md), [10](10-web-dashboard.md) |
| 41 | Session archive and per-subject bulk download | partial | One file at a time | [11](11-sharing-collaboration.md), [10](10-web-dashboard.md) |
| 42 | Programmatic data API and batch download | no | None | [14](14-firebase-target.md) |
| 43 | Web 3D visualizer synced with video | partial | 2D replay on the phone | [10](10-web-dashboard.md) |
| 44 | Custom plotting dashboard | partial | Fixed six-channel chart | [10](10-web-dashboard.md) |
| 45 | Standalone visualizer with live WebSocket | partial | GLB/BVH exports; GLB rest offsets shifted | [10](10-web-dashboard.md) |
| 46 | Trial status with error insight | partial | Five banner strings; many silent catches | [10](10-web-dashboard.md) |
| 47 | OpenCap Monocular | partial | Hip-centred world landmarks; pelvis translation lost | [05](05-monocular-3d.md) |
| 48 | Automatic activity classification | no | User-picked preset | [05](05-monocular-3d.md) |
| 49 | Static-camera verification | partial | Gyroscope guard shipped; no image check | [17](17-capture-qc.md) |
| 50 | Guided setup, neutral verification image | partial | Warnings shipped; no approval photo, no view-angle check | [17](17-capture-qc.md) |
| 51 | LiDAR depth capture | no | No depth; two-phone DLT is the only metric depth | [16](16-depth-sensing.md) |
| 52 | Consent and data-sharing levels, face de-identification | no | None; `allowBackup` with no extraction rules | [18](18-research-consent-privacy.md), [11](11-sharing-collaboration.md), [08](08-session-video.md) |
| 53 | Force-plate integration | no | None | [19](19-lab-integration.md), [03](03-kinetics.md) |
| 54 | Vicon start/stop sync | no | None; frame time is analyzer time | [19](19-lab-integration.md), [09](09-multi-camera.md) |
| 55 | Public validation dataset and reproduction scripts | no | Never validated against mocap | [04](04-validation-benchmark.md) |
| 56 | Regression tests on real-data fixtures | partial | Synthetic fixtures only | [04](04-validation-benchmark.md) |
| 57 | Pose-model biomechanics benchmark | no | Engine chosen by latency | [04](04-validation-benchmark.md) |
| 58 | Disease-specific analyses (FSHD, DM) | no | None; we do not plan to ship a disease classifier ([12](12-activity-analyses.md) §8) | [12](12-activity-analyses.md) |
| 59 | Cloud data security posture | partial | Owner-only rules with no schema checks | [13](13-firebase-audit.md), [14](14-firebase-target.md) |

Count: 2 yes, 31 partial, 26 no.

## 2. Target architecture

### 2.1 Diagram

```
 LIVE ON-DEVICE TIER (during a take, every phone)
 ┌──────────────────────────────────────────────────────────────────────────────┐
 │ CameraX 1.7: Preview + ImageAnalysis (+ VideoCapture when "Record video")   │
 │   sensor timestamps on every frame; zoom locked 1.0x; AF locked (06, 08)     │
 │ MediaPipe Pose Landmarker Full GPU (Lite on thermal) -> overlay, live angles │
 │ CaptureQc: gyro + game rotation, framing, distance, light, fps, thermal,     │
 │   person counter, neutral verifier, Record gate (17)                         │
 │ StreamingActivityTracker: reps, depth, cadence, TUG/chair timers (12)        │
 │ Rig (2-5 phones): QR v2 -> TCP + UDP SNTP clock sync; guests stream KC2V v2  │
 │   2D chunks (~12 KB/s) to the hub; START_AT/STOP_AT from the hub (09)        │
 │ LAN page: phone-hosted HTTP + WebSocket live 3D, no internet needed (10)     │
 │ Live markers: marker-enhancer Linear, labelled "live preview" (01)           │
 │ Consent gate: Record disabled without active consent (11, 18)                │
 │ LabLink: QTM RT / Nexus UDP / LSL / OptiTrack triggers, clock peer (19)      │
 │ Labs only: ARCore session replaces CameraX for "Depth assist" (16)           │
 └───────────────┬──────────────────────────────────────────────────────────────┘
                 │ Stop
 POST-CAPTURE ON-DEVICE TIER (WorkManager, unique work per content key)
 ┌───────────────▼──────────────────────────────────────────────────────────────┐
 │ Finalize: AtomicFile pose blob (.kcap, SoA float32, NaN-safe), MP4 (.part ->  │
 │   rename), SHA-256, Room rows + outbox row in one transaction (13, 14)        │
 │ Dense HQ pose pass on the MP4 (MediaPipe Heavy VIDEO mode) -> .kc2d (07, 08) │
 │ Hub: time map, lag refine, N-view weighted DLT, PCHIP gap fill, masks (09)   │
 │ Rig calibration from board (IPPE) or body keypoints (RANSAC + BA) (06, 09)   │
 │ Marker augmenter: OpenCap LSTM v0.3 Kotlin kernel, 60 Hz, -> .kcm (01)       │
 │ osim module: static window, ScaleTool port, bounded-LM IK -> .osim/.mot (02) │
 │ KC-Refine (Ceres NDK) for single-phone 3D on 02's model layer, optional      │
 │   depth residual + swept floor (05, 16)                                      │
 │ Angles, 2D/3D filters (07)                                                   │
 │ Lab import: C3D/.mot/XDF, time alignment, plate registration (19)            │
 │ Analysis module + PDF report (12); kinetics Tier 1: GaitDynamics refinement  │
 │   + COP MLP (ONNX) + inverse dynamics, physics total GRF (03)                │
 │ De-identify worker (BlazeFace full-range + head box, fail closed) (08)       │
 │ Exports: TRC, MOT, CSV, JSON, BVH, GLB, calibration.toml, bundle zip         │
 │ Room = ledger + the only write queue (outbox keyed owner:kind:entityId)      │
 └───────────────┬──────────────────────────────────────────────────────────────┘
                 │ only when signed in, email verified, scope = Back up
 FIREBASE (delivery, identity, rules)
 ┌───────────────▼──────────────────────────────────────────────────────────────┐
 │ Auth (email verified; Identity Platform only for a HIPAA tier) + App Check   │
 │ Firestore (persistence OFF on the phone): typed, rev-guarded docs            │
 │   users/{uid}/sessions/{sid}(/trials, /videos, /analyses, /poseRuns,         │
 │     /markers, /kinematics(/checks), /externalImports, /alignments)           │
 │   users/{uid}/subjects/{s}/consents (create-only, server time) (18)          │
 │   users/{uid}/subjects, rigCalibrations, lensProfiles, calibrations,         │
 │   qcAttempts, comparisons, devices, prefs, jobRequests (client create-only)  │
 │   users/{uid}/blobs/{sha}, jobs/{jobId}  (server-only)                       │
 │ Cloud Storage for Firebase (Blaze): users/{uid}/blobs/sha256/{hex}[.mp4|     │
 │   .depth] (.depth: research raw depth only, lifecycle rule, 16)              │
 │   create-only (resource == null); jobs/{jobId}/out/{attempt}/ server-only    │
 │ Functions 2nd gen: onObjectFinalized re-hash -> blobs/{h}.state=verified;    │
 │   jobRequest trigger; trash purge; account deletion; community lens          │
 │   aggregation; public projection; consent withdrawal cleanup (18);           │
 │   Open Graph previews                                                        │
 │ Hosting: web dashboard + static share viewer; FCM for "result ready"         │
 │ Remote Config: QC thresholds (hash stored with every verdict)                │
 └───────────────┬──────────────────────────────────────────────────────────────┘
                 │ Eventarc (jobRequests created/updated) -> Workflows
 GCP COMPUTE TIER (us-central1 unless residency says otherwise; scale to zero)
 ┌───────────────▼──────────────────────────────────────────────────────────────┐
 │ Cloud Run jobs, maxRetries=0, worker takes a Firestore lease:                │
 │   kc-biomech-cpu: OpenSim 4.6 scale + IK as verifier / optional version      │
 │     (osim-scale-ik, 02), ID/KAM, Miller hybrid, OpenSimAD, muscle-lite (03)  │
 │   kc-pose-gpu (L4): HQ re-inference for slow phones / reprocessing; gated    │
 │     licence-clean monocular "Lab-grade" initializer (05, 07)                 │
 │ Cloud Scheduler: lease sweeper (5 min), daily canary trial (15)              │
 │ Cloud Run services: share-link resolver issuing 15-min V4 signed URLs (11);  │
 │   researcher data API + Python client (14)                                   │
 │ CI only: kc-validate (OpenSim IK scoring of the validation packs) (04);      │
 │   golden outputs for the device osim module from the same image (02)         │
 │ Not used by: augmenter (01), depth (16), lab integration (19)                │
 └──────────────────────────────────────────────────────────────────────────────┘
 LAB PC (optional, open source, lab LAN only): KineticCap Lab Bridge for Nexus
   Receive file confirmation and C3D push (19)
```

### 2.2 Data flow

1. **Record.** The phone mints `sessionId`/`trialId` (UUIDv4) and an `attemptId` before any I/O ([14](14-firebase-target.md) §5.2, [17](17-capture-qc.md) §5). Frames stream to `pose.kcap.tmp`; video to `*.mp4.part`.
2. **Save.** Atomic rename, hashes, one Room transaction writing the session row, blob rows and the coalesced outbox row. The list updates with no network wait ([13](13-firebase-audit.md) §5.1).
3. **On-device post-processing.** Dense pose, solve or refine, marker augmentation, scale + IK, analyses, Tier 1 kinetics, lab-force alignment, exports. Each result is cached under a content key (`runKey`, `markersKey` (01), `scaleKey` and `kinKey` (02), `derivedKey`, `analysisKey`, `kKey`, `alignmentKey` (19), `localRunId`), so re-running unchanged inputs does no work. The chain is `runKey` -> `markersKey` -> canonical TRC sha -> `scaleKey` -> `kinKey` (D21). "Current" is derived from settings or chosen by a rev-guarded edit on the trial doc, never a flag on an immutable record.
4. **Sync (opt-in by scope).** The single-flight drainer uploads blobs (probe, resumable `putFile`, persisted session URI), then writes typed docs that point at blob hashes. `onObjectFinalized` re-hashes each blob; readers use only blobs whose `blobs/{h}.state == verified` ([14](14-firebase-target.md) §5.4).
5. **Cloud job (opt-in).** The client writes `jobRequests/{jobId}` (create-only). Eventarc -> Workflows starts a Cloud Run job; the worker leases `jobs/{jobId}`, verifies input hashes, writes outputs under `jobs/{jobId}/out/{attempt}/` with `ifGenerationMatch=0`, and commits `succeeded` in a fenced transaction. A sweeper re-queues expired leases ([15](15-gcp-compute.md) §5.1, [05](05-monocular-3d.md) §5).
6. **Delivery.** Other phones and the web listen with `updatedAt > cursor`, download by hash, verify SHA-256, cache by hash. FCM announces finished jobs, deduped by notification tag = `jobId`.
7. **Sharing.** Members read through rules; link and public viewers read a stripped viewer bundle through 15-minute signed URLs from the resolver, which checks expiry, revocation and the subject's `consentStatus` on every read ([11](11-sharing-collaboration.md) §5.1). Video reads also check that the subject's latest consent allows that variant ([18](18-research-consent-privacy.md) §5.2 step 8).

### 2.3 Decisions that override topic files

The topic files were written in parallel and disagree in places. Each decision below names both sides and the reason.

| # | Question | Files and positions | Decision | Reason |
|---|---|---|---|---|
| D1 | Which write queue? | 13: Firestore persistence off, Room outbox is the only queue, 20 s timeout. 14: keep the SDK's persisted queue, no client timeout. 11: every push is a Firestore transaction. | **13.** Persistence off; plain `set()` from the Room outbox; a transaction or read only on the conflict path. | Two queues can send one write twice (13 F15). Transactions fail when the client is offline ([transactions doc](https://firebase.google.com/docs/firestore/manage-data/transactions)); the rev rule in D2 already gives compare-and-set on the server. |
| D2 | Ordering rule for mutable docs | 14, 10, 11: `rev == resource.rev + 1`. 13: `rev > resource.rev` or an exact replay with equal `contentHash`. 09: `solveSeq >`. 17: `updatedAtEpochMs >=`. 07, 08, 03: wall-clock last writer wins. | **`rev == resource.rev + 1` (create: `rev == 1`), or an exact replay `rev == resource.rev && editId == resource.editId`**, plus `serverUpdatedAt == request.time`. `solveSeq` and `qcSpecVersion` stay as data fields. | Exact increment stops a client from jumping ahead (14). The replay clause, adapted from 13, lets a duplicate send of the same edit succeed as a no-op without a conflict read. Device clocks must never order writes (13 F8). |
| D3 | Session doc path during the move to typed docs | 13: new path `users/{uid}/s2/{sid}`. 14, 10: typed fields on `users/{uid}/sessions/{sid}` with a rule clause that migrates v1 docs. | **14/10 in place**, unless the product owner reports installed builds outside the team (Q3), then 13's new path. | `google-services.json` is absent from the repo (audit), so there is no known installed base to protect. |
| D4 | Where blobs live | 14: `users/{uid}/blobs/sha256/{hex}`. 10: `users/{uid}/sessions/{sid}/{kind}-{sha}`. 08: per-session video path. 05, 07: `users/{uid}/videos/{sha}.mp4`. 15: `users/{uid}/inputs/{sha}` and `results/{jobId}/`. 03: `trials/{tid}/inputs/`. | **14 for every client upload** (pose, exports, video, job inputs). **Job outputs at `users/{uid}/jobs/{jobId}/out/{attempt}/`** (05). | One verification and dedupe path; the same video in two sessions reuses one object and one cloud run (05 behavior 7). GPU and optimizer outputs are not bit-identical across attempts, so attempts must not share a path (05 §5). |
| D5 | Deletes and resurrection | 13: tombstones forever, no TTL on sessions. 14: TTL on `purgeAt` deletes session and trial docs. 10: a function deletes the manifest after `deletedAt`. 11, 12: purge after 30-31 days. | **Trash 30 days, then a scheduled function deletes subcollections, and deletes each blob and job output of the session only if nothing else references it, then reduces the session doc to `{rev, deleted, deletedAt, purged: true}`. The doc is never deleted.** Blobs (D4) and job outputs (D9, no sessionId) are shared across sessions, so the reference check is a scan, not a counter: every manifest and `jobRequests` doc carries a `blobShas` array, and the purge runs a collection-group `array-contains` query over the owner's non-purged docs before deleting a hash (and the same for a `jobId`); it never keeps a reference counter, because triggers are at-least-once and would double-decrement. Rules deny every client write when `resource.data.get('purged', false)` is true (a trashed doc has `deleted: true` but no `purged`, so restore from trash still works). TTL only for `shareLinks` and `invites`. Clients cannot delete documents. | A deleted doc lets a stale device re-create it (13 §5.4). Without the `purged` guard, a stale device whose edit carries `rev == tombstone.rev + 1` passes D2 and writes its fields back onto the tombstone. TTL leaves subcollections and gives no ordering ([14](14-firebase-target.md) §3 I). |
| D6 | Job document model | 03 `kineticsJobs`, 05 `runs`, 07 `poseJobs`, 12 `jobs/{jobKey}`, 14 `jobRequests` + server-only `jobs`, 15 one `jobs` doc with server fields. | **14's split**: `jobRequests/{jobId}` (client create-only, and the create carries neither `cancelRequested` nor `retryNonce`; an update is allowed only when it changes exactly one of them, as `cancelRequested` absent/false -> true or `retryNonce == (resource.retryNonce or 0) + 1` up to 3, and is denied otherwise, including a no-op or a full-doc `set()` that resets either field) and `jobs/{jobId}` (server-only), with a `type` field for every job kind. | Server state in a client-writable doc can be forged (15 §2); a separate request doc keeps the rules small. |
| D7 | Dispatcher | 14, 07: named Cloud Tasks. 05: Cloud Tasks or a job. 03: direct `jobs.run`. 12, 15: Eventarc -> Workflows -> Cloud Run jobs. | **15**: Eventarc -> Workflows -> Cloud Run jobs connector; a 2nd-gen Firestore function as fallback if the route fails the spike. No Cloud Tasks. | An HTTP task's dispatch deadline is at most 30 min (15 option M), shorter than kinetics (35 min per squat in [PLOS](https://journals.plos.org/ploscompbiol/article?id=10.1371/journal.pcbi.1011462)). The worker lease, not the dispatcher, is the dedupe. |
| D8 | Retries | 03: `maxRetries 1`. 15: `maxRetries 0`, sweeper owns retries. 12: retry = new jobKey with an attempt suffix. 14: `rerun` counter in the jobId. 15: `retryNonce`, same jobId. | **15**: `maxRetries = 0`, sweeper retries up to 3 attempts, user Retry sets `retryNonce` on the same `jobId`. New settings produce a new `jobId` naturally. | One job row per (inputs, settings); `attempt` stays accurate; Cloud Run's default 3 retries would compound with the sweeper (15 §9). |
| D9 | `jobId` formula | 15 includes `sessionId`; 05 excludes it. | `jobId` = SHA-256 over (uid, type, sorted input SHA-256s, pipelineVersion, canonical params), **with no sessionId**. | Lets two sessions with the same inputs share one run (05). |
| D10 | How the client creates a job | 15: Firestore transaction, online. 14, 07: plain `set()`, `PERMISSION_DENIED` means "already exists". | **14/07** through the outbox. The Android SDK has no create-only write, so a replayed `set()` on an existing doc is evaluated as an update ([rules structure](https://firebase.google.com/docs/firestore/security/rules-structure): `create` "applies to writes to nonexistent documents", `update` "to existing documents"). `PERMISSION_DENIED` means "already submitted" only because D6's update rule denies every replay; Cancel and Retry are separate `update()` calls on one field. | Works offline-queued; 15's worry about a cached "queued" over a server "done" goes away with persistence off (D1). |
| D11 | Default L4 GPU quota | 05: "default 3-GPU quota". 15: default GPU instance quota is 0; 3 are granted on first deployment subject to availability. | **15.** Request quota before launch; Batch on Spot G2 as overflow. | The design runs Cloud Run jobs, so the [GPU jobs page](https://docs.cloud.google.com/run/docs/configuring/jobs/gpu) is the source: a project using nvidia-l4 in a region for the first time is granted 3 GPUs (zonal redundancy off) when its first deployment is created, subject to CPU and memory availability, and the cap counts GPUs across all services, jobs and worker pools. The [quotas page](https://docs.cloud.google.com/run/quotas) footnote adds that Google may decrease the quota if peak GPU usage is not close to it. |
| D12 | Pose blob format | 14: `.kcap` SoA float32 with protobuf header, ~1.6 KB/frame. 10: KC3D, ~1.16 KB/frame. 13: `frames-{sha}.bin`, ~1.75 KB/frame. | **One format, `.kcap`**, lossless: normalized and world coordinates, confidence, markers, angles, timestamps. | 13 showed the ~1.04 KB layout is lossy (drops normalized coordinates and confidence); KC3D also drops normalized coordinates. |
| D13 | RTMPose Halpe26 licence | 12: "Probably; verify weights". 07: not Play-usable without a COCO-WholeBody commercial licence. | **07.** | 07 read the Halpe26 config: its foot points come from COCO-WholeBody, whose README says research and non-commercial only ([README](https://github.com/jin-s13/COCO-WholeBody/blob/master/README.md)). |
| D14 | Trial time limit | 17 (shipped): 5 min for landmark-only takes. 08: 60/30/15 s at 60/120/240 fps with video. | **Both.** Landmark-only takes keep 5 min; video takes use 08's per-rate limits. | The limits protect different budgets: RAM and JSON size versus file size and dense-pass time. |
| D15 | Two-phone calibration default | 06: board rig calibration is primary, keypoints are the fallback. 09: "No checkerboard required" rig from keypoints. | **Board recommended, never required.** Keypoint calibration is always available and is labelled "Scale: estimated from height"; board results are labelled "Scale: board". Final default is Q8. | Board scale removes the dependence on typed height (06 §4); OpenCap's own data shows two-view accuracy is sensitive to calibration (06 §1). |
| D16 | Storage object `update` | 10: allow an update with the same `metadata.sha256`. 14, 08: `resource == null` on create; no update or delete from clients. | **14/08.** Prove in the emulator that an overwrite is denied. | `create` also covers content overwrites in Storage rules (14 §3 note C). |
| D17 | Sign-out | 13: keep other owners' rows on the phone, hidden. 11: ask, then wipe this account's local data. | **11, with 13's owner column as the safety net.** Ask "Remove this account's sessions from this phone?" with an unsynced-changes warning; if declined, rows stay hidden and are never drained under another uid. | A shared clinic tablet is the case 11 names; owner scoping alone still leaves data on the device. |
| D18 | Session subcollection deletes | 12: the client enumerates and deletes `analyses/*`. 10, 14: server cascade. | **Server cascade** in the purge function (D5). | Clients may not delete docs (13 §5.5); the web must be able to delete too. |
| D19 | Augmenter runtime | This README's former W1.4: "port v0.3 to ONNX". 01: pure-Kotlin LSTM kernel; Pose2Sim's ONNX (BSD-3-Clause) on ORT as CI oracle and runtime fallback; Linear model for live preview. | **01.** W1.4 rewritten. | The network is 4-5 plain LSTM layers (about 1.1 M multiply-adds per frame, 01 §3); a Kotlin kernel runs inside `gradlew test` without a desktop ORT, which 04 §5 says conflicts with `onnxruntime-android` on the classpath, and adds no native code. Idempotence rests on the `markersKey` cache hit plus first-writer-wins, not on which runtime ran (01 §5.5-5.6). |
| D20 | Where scaling and IK run | Former W4.2, B30, Q11 and 15 §4 / §6 item 2: cloud OpenSim produces the scaled `.osim` and `.mot` ("Cloud v1"). 04 §3: OpenSim has no Android build, so OpenSim IK scoring runs on a server. 05 §4: KC-Refine solves IK and refinement as one problem; Tier 2 runs real OpenSim in the cloud. 03 Q1: Kotlin IK or cloud IK? 02: on-device Kotlin module is the producer; cloud OpenSim 4.6 is verifier, optional "Make current" version and CI oracle. | **02.** Two-phone and augmented-marker trials get scale + IK from 02's on-device module (W1.7). Monocular trials keep KC-Refine (05) as their IK, built on 02's model layer (one parser, one FK). 04's `kc-validate` keeps real-OpenSim scoring and adds the device module as a scored variant. 15's `osim-scale-ik` job becomes the "Verify with OpenSim" job (W4.2). Q11 is answered. | Kinetics Tier 1 needs scaled-model IK offline (03 §4); after `runIKTool` drops constraints the problem is bound-constrained weighted least squares fully specified by four XML files (02 §4). Real OpenSim stays the arbiter through golden diffs and per-trial checks (02 §5.3). No file disagrees that OpenSim itself cannot run on the phone. |
| D21 | Keypoint contract and key chain between augmenter and pose | 07 §5: `derivedKey = hash(runKey, keypointFilterHz, augmenterVersion, ikVersion)`; small toe "estimated" with no method; RTMPose path in the adapter list. 01: `markersKey` (renamed to avoid the clash), small toe from OpenCap's own virtual-marker geometry (0.12 L back, 0.27 L lateral), RTMPose listed as an input. 02: synthesised feet get weight 0. Training hours: 07 and this README §3 quote 1475 h (web app); 01 quotes 1433 h (paper). | **01 for the key and small-toe rule; 02 for feet weights.** 07's `augmenterVersion` term is `markersKey`; its `ikVersion` term is 02's `kinKey`. Neck and midHip are shoulder and hip midpoints, as opencap-core does for its mmpose path ([utilsDetector.py](https://github.com/stanfordnmbl/opencap-core/blob/main/utilsDetector.py) lines 389-408, checked 2026-12-04). RTMPose body7 heels and toes are fabricated (07 §2), so 01's adapter treats them as invalid, never `estimated` (01 fixed). Both hour figures are quoted with their source. | One name per key; the small-toe rule is checked against OpenCap's XML, Pose2Sim's 0.5 L rule is about twice OpenCap's lateral offset (Pose2Sim `common.py`, verified); fabricated points must never look measured. |
| D22 | Video upload default and what the four sharing levels mean | 08 §5.4: device setting "Upload video (Off / De-identified / Original)", default open (Q5). 11 §5.1: four levels = public sharing, subject field `sharingLevel`; 11 §7 item 2: "the default upload is a de-identified copy". 18: four levels keep OpenCap's public meaning (`Neutral.vue:149`); a separate consent choice `cloudVideo` (None / De-identified / Original, default None) caps 08's setting; subject field `publicLevel`. | **18.** Effective upload = min(08 device setting, consent `cloudVideo`); default None until Q5 says otherwise; `publicLevel` is the one field name on subject and consent. 11 §7 item 2's default is superseded. | OpenCap's select says "share publicly" and its team upload is a separate checkbox (18 §1, verified in `utils.py:1010-1014` strings); unbundled choices defaulting to least sharing follow GDPR Art. 7(4) (18 [34]). |
| D23 | Face blurring | 08 §5.2: post-capture `DeidentifyWorker` (head box ∪ BlazeFace full-range, fail-closed ladder, self-audit). 11 §3 N: full-range weights licence "not checked". 18: same worker; inline `CameraEffect` blur rejected; YuNet (MIT) as a gated second audit detector; skeleton-only variant for public video. | **08 + 18.** Post-capture only; YuNet joins the self-audit only after a phone benchmark; skeleton-only video is the public-video option. | High-speed sessions support no `CameraEffect` and feed no analysis frames (08 §3 C); an encoder cannot blur frames already written. The full-range card states Apache-2.0 ([card](https://huggingface.co/litert-community/MediaPipe-FaceDetector-BlazeFace-Full-Range), re-checked 2026-12-04), closing 11's gap. |
| D24 | Replays of consent docs | This README's former 4.2 rule 11: consents accept identical replays. 18 §5.6: a doc with `serverTime == request.time` never compares equal on replay. | **18.** Consents: create-only, every update denied; `PERMISSION_DENIED` -> read and compare `contentSha256` (D10 path). Rule 11 now excludes consents. | A server timestamp differs on every send ([Request reference](https://firebase.google.com/docs/firestore/reference/rules/rules.firestore.Request)), so the equality clause can never pass for them. |
| D25 | ARCore and depth | 17 option H: ARCore Depth rejected for the distance check (AR session competes with CameraX) and quotes ML "enables depth even when the camera is not moving". 16: that quote belongs to ToF merging; ML depth works best on static scenes; keeps H's rejection for the default path but adds an opt-in Labs "Depth assist" and a pre-recording setup sweep. 14: Storage rule has no `.depth` suffix. | **16.** Default capture stays CameraX; ARCore only in the sweep and in Labs. 14's Storage rule and lifecycle gain `.depth` (size cap, contentType) when W5.8 starts. 17's quote should be corrected by its owner. | ARCore's depth page ties static-camera and moving-people depth to ToF ([depth](https://developers.google.com/ar/develop/depth)); measuring before building avoids a camera-stack rewrite that may not pay off (16 §4). |
| D26 | Lab integration dependencies | Former W5.5: "force-plate import into the board world frame", depends on W3.1 and W5.1. 19: the board is one of four registration paths (D15); forces feed 03's on-device Tier 1 inverse dynamics; no GCP. | **19.** W5.5 depends on W0.4, W0.9, the 09 clock module (W3.3) and W4.3; W3.1 is optional. The floor reference moves from the lowest ankle joint to the sole or plate surface (a delta to W0.9, 05 and 12). | A board is never required (D15); instruments are reachable only on the lab LAN, so a GCP machine cannot drive them (19 §4). |

Three filter layers are **not** a contradiction and stay separate: a per-session 2D keypoint cutoff (07: 12 Hz gait, fps/2 otherwise), per-activity 3D cutoffs mirrored from OpenCap Monocular (05: walking 6, squat 4, STS 4, other 8 Hz), and per-analysis filters (12: gait 6 Hz, squat 4 Hz). The 1-euro filter becomes display-only (07).

## 3. Latency and accuracy budget per feature

Every KineticCap latency below is a **target** from the named topic file unless marked measured; none has been measured on a phone. "Unmeasured" accuracy means it waits for the harness in [04](04-validation-benchmark.md).

| Feature | Runs where | Expected latency | Expected accuracy | OpenCap comparator |
|---|---|---|---|---|
| Live 2D pose and overlay | phone | camera-to-overlay ≤ 50 ms, ≥ 25 fps for 5 min (07); log prose today shows 53.9-58 ms, not re-measured | MediaPipe PCK@0.2 91.8% (Full) / 94.2% (Heavy), mean across 14 geographic subregions in Google's fairness evaluation; the cards give no single overall figure ([Full card](https://huggingface.co/litert-community/MediaPipe-PoseLandmarker-Full), [Heavy card](https://huggingface.co/litert-community/MediaPipe-PoseLandmarker-Heavy)) | No live feedback; HRNet-W48 runs after upload ([PLOS](https://journals.plos.org/ploscompbiol/article?id=10.1371/journal.pcbi.1011462)) |
| HQ re-inference on recorded video | phone | ≤ 3.3x clip length at 60 fps (Heavy ~19 FPS on Pixel 3 GPU, [Heavy card](https://huggingface.co/litert-community/MediaPipe-PoseLandmarker-Heavy)); cloud offered above ~200 s (08) | As the model card; foot small toe estimated on MediaPipe | Server HRNet; ~2 min kinematics per trial ([PLOS](https://journals.plos.org/ploscompbiol/article?id=10.1371/journal.pcbi.1011462)) |
| Cloud HQ re-inference | GCP L4 | ≤ 90 s for a 10 s clip on Wi-Fi (07); GPU instance start ~5 s ([GPU jobs](https://docs.cloud.google.com/run/docs/configuring/jobs/gpu)), model load unsourced | Same model contract as on the phone | "2-3 minutes per trial, depends on queue" ([FAQ bundle](https://www.opencap.ai/assets/index-Dc141zX7.js)) |
| Capture QC | phone | ≤ 1 ms per frame; violation visible ≤ 300 ms; QcReport ≤ 500 ms at stop (17) | False-reject rate unmeasured; checks ship WARN-only until ≤ 2% (Wilson upper bound) on a labelled set (17 §8) | Server-side checks after upload; no published rates (17 §1) |
| Two-phone / N-phone kinematics | hub phone | Stop to trial ≤ 10 s with a reused rig, ≤ 15 s with recalibration (09) | Unmeasured. Target ≤ 4.5 deg joint-angle MAE on 16 of 18 DOFs (04) | 4.5 deg MAE, 32 mm markers (2 cams); 5 cams 29 mm, < 0.3 deg better ([PLOS](https://journals.plos.org/ploscompbiol/article?id=10.1371/journal.pcbi.1011462)) |
| Rig calibration (board) | phone | ≤ 3 s once both phones see the board (06) | Unmeasured for two phones. Caliscope, 9 cameras, median of 13 participants, board vs pose-based: camera-centre error 0.76 vs 29.1 mm; forward/backward joint trajectory 0.7 vs 14.3 mm RMS; joint angle 0.09 vs 0.18 deg RMS (06 [29]) | Server-side checkerboard; calibration time not reported (06 §1) |
| Lens calibration | phone | 20-30 s of waving + ≤ 5 s solve (06) | Pass at RMS ≤ 1.0 px (provisional, 06) | Precomputed iOS database, 112 models (06 §1) |
| Clock sync (rig) | phones | ≤ 2 s per guest at pairing (09) | Target < 2 ms uncertainty; RecSync reports drift < 1.2 ms/min on most of 47 devices (09 [22]) | Keypoint velocity cross-correlation only (09 §1) |
| Single-phone 3D, KC-Refine | phone | "Refined" ≤ 15 s mid-range, ≤ 8 s flagship; solve ≤ 5 s has no basis yet (05) | Unproven. Gate: rotational DOF mean ≤ 6 deg against two-phone DLT (05 behavior 13) | 4.8 deg rot MAE, 3.4 cm pelvis, 4.9 cm drift over 5 STS; < 2 min per 10 s on RTX 4090 ([arXiv 2603.24733](https://arxiv.org/abs/2603.24733)) |
| Single-phone 3D, Lab-grade | GCP L4 | ≤ 90 s after upload on a warm worker; cold start unknown (05) | Unmeasured; licence-clean initializers are weaker than GVHMR on EMDB-2 (05 §3) | Same as above |
| Marker augmenter, LSTM v0.3 post-hoc | phone | ≤ 3 ms per 60 Hz frame (10 s trial ≤ 2 s) from "keypoint track ready" (01 §5.8). Only measurement: ~0.53 ms/frame for both models on a desktop x86 core with ORT (local benchmark, not a primary source, 01 [20]) | OpenCap v0.3: 4.1 +/- 0.3 deg RMSE with HRNet, 4.4 +/- 0.3 deg with OpenPose, over 18 DOF ([Neutral.vue](https://github.com/opencap-org/opencap-viewer/blob/HEAD/src/components/pages/Neutral.vue)); marker-enhancer paper: LSTM 4.1 deg, Linear 5.1 deg, raw keypoints 9.6 deg (01 [10]); ours with MediaPipe inputs unmeasured | Same model, on the server after upload |
| Live markers, Linear | phone | ≤ 0.1 ms per frame; ≤ 1 fps drop (01) | Linear 5.1 deg (01 [10]); labelled "live preview" | None live |
| OpenSim scale + IK, device | phone | "Kinematics ready" ≤ 5 s after "markers ready" for a 10 s trial at 60 fps (IK ≤ 5 ms/frame); ≤ 10 s low-end (02 §5.7) | Same model, XMLs and weights as OpenCap; equivalence gate ≤ 1 deg RMS per rotational coordinate and ≤ 2 mm pelvis vs opensim 4.6 (target, 02 §6 item 5); marker quality is the variable (04) | ~2 min kinematics stage on a server ([PLOS](https://journals.plos.org/ploscompbiol/article?id=10.1371/journal.pcbi.1011462)) |
| OpenSim scale + IK, cloud verifier | GCP CPU | p50 ≤ 60 s, p95 ≤ 180 s from request (hypothesis, 15); off the critical path (02) | Real OpenSim 4.6: the reference the device result is diffed against | Same libraries |
| Activity analyses + PDF | phone | analysis ≤ 1 s for 900 frames; PDF ≤ 2 s; live rep ≤ 300 ms (12) | Zeni events within 1 frame for 94% on healthy treadmill markers; side-view step length MAE 0.049 m (12 [11][19]) | Server functions after processing; spatiotemporal ICC ≥ 0.95 (12 [16]) |
| Kinetics Tier 1 (gait ML + ID) | phone | card ≤ 1.5 s mid-range, ≤ 3 s low-end, excluding IK (03); add the device scale + IK row above | GaitDynamics 3.2% BW vertical with mocap kinematics ([PMC11957236](https://pmc.ncbi.nlm.nih.gov/articles/PMC11957236/)); with our kinematics unmeasured | GRF 6.2% BW, moments 1.2% BW·ht, KAM MAE 0.30% BW·ht ([PLOS](https://journals.plos.org/ploscompbiol/article?id=10.1371/journal.pcbi.1011462)) |
| Kinetics Tier 2 (hybrid, muscle) | GCP CPU | provisional: hybrid ≤ 10 min p50, muscle ≤ 60 min p95 (03) | Hybrid: joint moments 29% better than simulation-only (45% better than ML-only) ([preprint](https://www.biorxiv.org/content/10.64898/2025.12.19.695562v1)); peak MCF 49% better than simulation- or ML-only, comparator not split ([Miller, TBME 2026](https://doi.org/10.1109/TBME.2026.3691975), [abstract](https://europepmc.org/article/MED/42113648)) | 35 min per squat on a server ([PLOS](https://journals.plos.org/ploscompbiol/article?id=10.1371/journal.pcbi.1011462)) |
| Video record, playback | phone | Stop to thumbnail ≤ 3 s; first frame ≤ 500 ms; frame step ≤ 150 ms (08) | Skeleton drawn in the decode pipeline, so locked to the frame (08 E2) | Server-synced video, viewer after processing |
| De-identified copy | phone | ≤ 1x clip + detector pass (08) | BlazeFace full-range average recall 98.9-99.3% across the card's fairness groups (gender, skin tone, subregion); designed for face boxes ≥ 5% of the image and ≤ ~5 m away, an operating envelope rather than the test condition ([card](https://huggingface.co/litert-community/MediaPipe-FaceDetector-BlazeFace-Full-Range)); fails closed | Blurring location unsourced (08 §1) |
| Consent save to Record enabled | phone | ≤ 1 s (18 §5.9) | Withdrawal effective at the next server read (rules + resolver) | Checkbox; no versioned record (18 §1) |
| Depth: setup-sweep floor | phone (ARCore) | one-off 2-3 s sweep (16 §5.3) | Unmeasured. MetricPose RGB-Ground: -31.00% camera-local joint error vs SAM 3D Body, against -12.16% RGB only and -54.61% RGB-D ([arXiv 2611.08954](https://arxiv.org/abs/2611.08954)) | LiDAR read only for intrinsics, never for kinematics (16 §1) |
| Depth assist (Labs, gated) | phone (ARCore) | whole-process frame ≤ 33.3 ms at 30 fps; depth overhead ≤ 3 ms (proposal, 16 §5.10); fps capped at the ARCore config | Gate: pelvis MAE vs two-phone DLT ≥ 30% lower than KC-Refine without depth, no rotational DOF worse by > 1 deg (16 §4) | Staff/tester-gated toggle, 60 fps lock (16 §1) |
| Lab sync and force import | phone (+ lab PC optional) | plates visible ≤ 3 s after import (target, 19 §5.6) | Clock badge = clock + timestamp + phase; ≥ 16.7 ms at 30 fps without interpolation; 8 ms needs 60 fps or clock alignment (19 §5.4) | ≤ 8 ms clock target, one-frame lab target, both unmeasured (19 §1) |
| Metadata sync | phone + Firestore | Save ≤ 300 ms with no network; second phone ≤ 5 s (13, 14) | Fidelity target: no loss, no duplicate, no resurrection (section 4) | No offline result path (13 §1) |
| Blob backup | phone + Storage | 1.5 MB pose blob ≤ 5 s at 10 Mbit/s; 15 MB video ≤ 20 s (14) | Server re-hash before use | Presigned POST under random keys (14 §1) |
| Web trial open | browser | ≤ 1.5 s first, ≤ 0.3 s from cache; scrub within 1 frame (10) | Bytes equal to the phone's exports | In-memory cache lost on reload (10 §1) |
| LAN live view | phone + browser | ≤ 150 ms p50 capture-to-paint (10) | Same frames as the phone | Needs a Python WebSocket helper on a computer (10 §7) |
| Validation run | phone + CI + GCP | Tier 0 ≤ 60 s added to `gradlew test`; Tier 2 ~1.3-5.1 device-hours (04) | Reports per engine, device, delegate and protocol track | Validated once (PLOS); regression tests check self-consistency only (04 §1) |

## 4. Firebase fidelity and idempotence

Sources: [13-firebase-audit.md](13-firebase-audit.md) (today) and [14-firebase-target.md](14-firebase-target.md) (target), with the decisions in 2.3.

### 4.1 What we save, and where

| Data | Phone | Firestore | Cloud Storage | Leaves the phone when |
|---|---|---|---|---|
| Pose frames (`.kcap`) | always | hash and size in the trial manifest | `blobs/sha256/{hex}` | scope = Back up |
| Video (original) | `noBackupFilesDir` | `sessions/{sid}/videos/{device}_{variant}` metadata, with `consentId` | `blobs/sha256/{hex}.mp4` | device setting and consent `cloudVideo` both say Original (D22) |
| Video (de-identified, skeleton-only) | derived, keyed `(sourceSha256, deidAlgoVersion)` | same | same | min(device setting, `cloudVideo`) allows it and the self-audit passed (18) |
| Marker track (`.kcm`) | `sessions/<sid>/markers/<markersKey>.kcm` + Room | immutable `sessions/{sid}/markers/{markersKey}` record | `blobs/sha256/{hex}` | scope = Back up (01) |
| Scaled model, IK `.mot`, marker error `.sto` | `sessions/<id>/kinematics/<kinKey>/` + Room | immutable `kinematics/{kinKey}`, `checks/{jobId}`; trial doc holds only `kinematicsCurrent` | `blobs/sha256/{hex}` | backup or sharing on (02) |
| Keypoint depth track (`kpdepth`, ~44 KB / 10 s) | always, when Depth assist was on | typed `depth` and `floor` maps on the session | `blobs/sha256/{hex}` | scope = Back up (16) |
| Raw depth + confidence | only with "Keep raw depth (research)" | manifest entries | `blobs/sha256/{hex}.depth` | research opt-in (16) |
| Lab imports (C3D, `.mot`, XDF) and alignments | `filesDir/external/{sha256}.*`; `<trial>_syncd_forces.mot` | immutable `externalImports/{sha}`, `alignments/{alignmentKey}`; `labSync` on the session (D2) | `blobs/sha256/{hex}` only on opt-in | metadata when signed in; raw files opt-in (19) |
| Backup and device transfer | sessions, DB, videos, consent files excluded from Auto Backup and D2D (`dataExtractionRules` + `fullBackupContent`) | n/a | n/a | never via Android backup (18 §5.7) |
| Session metadata, subject snapshot, calibration snapshot, engine actually run, model hash, filter params | Room + session file | typed `sessions/{sid}` | no | signed in |
| Subjects (pseudonym code, height, mass, birth year, tags) | Room; real name and contact Tink-encrypted, never synced (11) | `subjects/{id}` | no | signed in |
| Consent records and signature | PDF receipt and signature in `noBackupFilesDir` | append-only consent docs with `choices{publicLevel, cloudVideo, algorithmDev}`, `contentSha256`, server time; signature hash only (11, 18) | no | signed in |
| Rig and lens calibrations | session JSON + Room | immutable `rigCalibrations`, `lensProfiles`; opt-in `lensContributions` | no (corners stay local) | signed in |
| QC verdicts | session JSON + Room | `qcStatus`, `qcReasons` on the session (shipped); `qcAttempts` (planned) | no | signed in |
| Analyses | `sessions/{id}.analysis.{key}.json`, PDF | `sessions/{sid}/analyses/{analysisKey}` (immutable) | PDF only on opt-in | signed in |
| Job requests and results | Room cache of downloaded outputs | `jobRequests`, server-only `jobs` | inputs in `blobs`, outputs in `jobs/{jobId}/out/{attempt}/` | user taps a cloud action |
| Device-local settings (model file, delegate, camera, backend URL) | always | `devices/{installationId}`, never applied to other phones | no | never applied elsewhere |
| Shared preferences (filters, cutoff, theme, tutorial) | always | `prefs/app` | no | signed in |
| Guest takes in a rig, demo sessions | always | never | never | never (`syncPolicy` LOCAL_ONLY / DEMO) |

### 4.2 Rules every write follows

1. **Identity before side effects.** IDs are minted once at the user action (Record, Approve, consent flow open) and stored in Room before any network or file write. Retries reuse them.
2. **Content addressing for immutable data.** Blobs are named by SHA-256 of their canonical bytes; derived results (`runKey`, `markersKey`, `scaleKey`, `kinKey`, `derivedKey`, `analysisKey`, `kKey`, `alignmentKey`, `calibDocId`, `comparisonId`, `jobId`) are hashes of their inputs plus a version. Keys hash immutable inputs only (for example `alignmentKey` hashes the `.kcap` blob, not the session JSON it writes back to), and scaling always starts from the generic model, so nothing compounds (02, 19). Same inputs, same key, no new work.
3. **One queue.** Firestore persistence is off on the phone; the Room outbox is the only queue, one row per `owner:kind:entityId`, upserted. A burst of edits is one write (D1).
4. **Owner-bound.** Every Room row and outbox row carries `ownerUid` (or `GUEST`); the drainer sends only rows of the signed-in uid ([13](13-firebase-audit.md) P0 item 2).
5. **Sync policy at save.** `CLOUD`, `LOCAL_ONLY` or `DEMO` is written once; only `CLOUD` rows are ever enqueued. No back-fill from files.
6. **Rev-guarded mutable docs.** `rev == resource.rev + 1` or an exact `editId` replay; `serverUpdatedAt == request.time`; `schemaVersion` never decreases; `keys().hasOnly`, types and sizes checked (D2).
7. **Compare-and-delete.** After a successful send, the outbox row is deleted only if its `rev`/payload hash is unchanged, so an edit made during the send survives ([17](17-capture-qc.md) §5).
8. **Conflicts are explicit.** On `PERMISSION_DENIED`: read the doc; equal `editId` means already applied; a tombstone wins; otherwise three-way merge against `baseRev` and show "Changed on another device". A rejected stale write is terminal, not retried forever. After N attempts a row is dead-lettered and shown.
9. **Blobs are write-once.** Storage `create` requires `resource == null`; no client update or delete; server writes use `ifGenerationMatch=0` ([preconditions](https://docs.cloud.google.com/storage/docs/request-preconditions)). Resumable uploads persist the session URI (sessions last one week, [upload docs](https://firebase.google.com/docs/storage/android/upload-files)). Readers trust only server-verified blobs.
10. **Two-phase commit.** All blobs of a manifest exist before the doc that points at them is written. A nightly sweep removes orphans, but only blobs older than 8 days (the one-week resumable session in rule 9 plus a day of margin) that no non-purged doc references (same `array-contains` scan as D5). A phone can stay offline longer than that between upload and doc write, so the drainer re-checks each blob's existence (a metadata read) just before writing the manifest doc and re-uploads any that are gone; a reader that finds a referenced blob missing asks the owning phone to re-upload it.
11. **Immutable records accept identical replays.** `poseRuns`, `analyses`, calibrations, comparisons, `markers` (01), `kinematics` and `checks` (02), `externalImports` and `alignments` (19) are create-only; an update is allowed only if `request.resource.data == resource.data` ([06](06-camera-calibration.md) §5). Their timestamps are device data fields, so a replay stays identical. A replay sends the stored bytes and never recomputes; if a second device computed different bytes for the same key, its create is denied and it adopts the first writer's record and blob (01 §5.6, 19 §5.7). **Consents are the exception (D24):** they carry `serverTime == request.time`, every update is denied, and `PERMISSION_DENIED` leads to a read that compares `contentSha256`.
12. **Deletes never remove the parent doc** (D5). Clients cannot delete; the purge is a server function that treats "not found" as success, deletes a shared blob or job output only after a reference scan finds no other live doc, and marks the doc `purged: true`, after which rules deny every client write to it.
13. **Inbound apply is incremental.** `docChanges()` with `updatedAt > cursor`, strict `rev >` local, skip own echoes, write Room only, never rewrite frames files, re-attach listeners on error ([13](13-firebase-audit.md) §5.7).
14. **Verdicts carry their inputs.** QC verdicts store the thresholds hash; analyses store `ALGO_VERSION` (hash of the module and its fixtures); sessions store `pipelineFingerprint`; marker records store augmenter id, model hash, adapter version, rate policy and estimated inputs (01); depth records store source, `confMin` and ARCore version (16). A config change never flips a past result.
15. **Consent gates every egress.** The drainer re-reads the subject's latest local consent at send time, not at capture; uploads, bundles and public projections need `consentStatus == active` and a variant the consent allows; rules check the same on every read (18 §5.2, 11 §5.1).
16. **Instrument commands are idempotent too.** `commandId` is stored before any packet leaves; Nexus gets a fresh random PacketID per command; QTM state is queried before any retry, and Save is never resent blindly (19 §5.8).

### 4.3 Rules every cloud job follows

1. Inputs are uploaded and verified before the job request exists; the request lists input hashes, not paths the client chose.
2. `jobId` is deterministic (D9); the request is create-only and is sent without `cancelRequested` or `retryNonce`; a replay arrives as an update, which D6's rule denies, so `PERMISSION_DENIED` on the outbox create means "already submitted" (D10). A replay can never un-cancel a job or move `retryNonce` backwards.
3. The quota is charged once per `jobId`, in a transaction guarded by a `quotaCharged` flag on the server-side job doc ([03](03-kinetics.md) §5.5). Sweeper re-attempts and user Retries (`retryNonce`, at most 3) are never charged; GPU minutes they use still count toward the per-user minute limit (open question 9).
4. Dispatch may run twice; only the worker that wins the lease transaction works. The losing execution exits 0 (D7).
5. Cloud Run `maxRetries = 0`; the sweeper is the only retry path and counts `attempt` (D8).
6. Outputs go to `out/{attempt}/` with `ifGenerationMatch=0`; the final transaction requires `state == running && leaseId == mine && !cancelRequested` and points the manifest at that attempt.
7. Reprocessing with new settings is a new `jobId` and a new version; nothing is overwritten (OpenCap overwrites with `deleteOldMedia=True`, [15](15-gcp-compute.md) §1).
8. Notifications are at-least-once and deduped on the device by tag = `jobId`.
9. Events older than a cutoff are dropped, as Google advises for at-least-once triggers ([14](14-firebase-target.md) §4).
10. Every image is pinned by digest; `imageDigest` and `pipelineVersion` are written into the result.

### 4.4 Today's defects to fix first

Verified in code on 2026-12-03 where a line is given; the rest are from [13](13-firebase-audit.md) §2.3.

| Pri | Defect | Where | Fix |
|---|---|---|---|
| P0 | A delete on another phone deletes the only copy of the frames (F1) | `SessionRepository.kt:205-209` | Remote tombstone moves frames to a local 30-day "Recently deleted"; delete dialog offers "Remove from this phone" vs "Delete everywhere" |
| P0 | Sign-out leaks account A's queued rows into account B (F2) | `OutboxDrainer.kt:67-77`; no owner column in `KineticDatabase.kt` | `ownerUid` on rows; drain by owner; sign-out per D17 |
| P0 | Guest local-only takes are uploaded by the back-fill (F3) | `SessionRepository.kt:136-140` | `syncPolicy`; replace back-fill with a one-time migration |
| P0 | Demo sessions enter every account (F4) | `SessionRepository.kt:146-161` | `DEMO` policy; seed once per install |
| P1 | Random-UUID outbox rows: a stale row overwrites a newer cloud doc (F5) | `OutboxDrainer.kt:19,34` (verified) | Coalesced key, compare-and-delete, dead letter |
| P1 | Wall-clock `>=` apply (F8) | `OutboxDrainer.kt:81,89` (verified) | Rev rule D2 |
| P1 | Concurrent drains, unbounded await on the save path (F6, F7) | `SessionRepository.kt:165-173,259-275` | Mutex + unique expedited work; UI never waits on network; `NET_CAPABILITY_VALIDATED` |
| P1 | Destructive Room fallback drops the queue on a schema bump (F9) | `KineticDatabase.kt:101-117` (verified: v3, `exportSchema = false`, destructive fallback) | `exportSchema = true`, explicit migrations, no fallback |
| P1 | Full-collection reads and file rewrites on every snapshot (F10) | `FirebaseSyncGateway.kt:161-190` | Incremental apply (4.2 item 13) |
| P1 | Device-local settings applied to other phones (F11) | `PoseModels.kt:271-286` | Split `devices/` and `prefs/` |
| P2 | Owner-only wildcard rules with no schema, monotonic or delete checks (F12) | `firebase/firestore.rules:4-5` (verified) | Explicit per-collection rules, emulator-tested |
| P2 | Listener dies silently on error (F13) | `FirebaseSyncGateway.kt:172,178` | Re-attach with backoff |
| P2 | No App Check, no email verification, no nonce on Google sign-in (F12, F14) | `app/build.gradle.kts:114-119` | App Check (monitor, then enforce; raise the 10,000/day Play Integrity default first), verification before backup |
| P2 | Two write queues (F15) | SDK default | Persistence off (D1) |
| P2 | Non-finite values: NaN breaks JSON, MOT writes 0 (audit item 2; 04 §2) | `MultiviewTriangulator.kt:540-557,733-750`; `MotExporter.kt:113` | Masks in JSON, `NaN` in MOT, mask-aware angles |
| P2 | `modelName` records the requested model, not the engine that ran | `MocapViewModel.kt` save path | Store `actualEngine`, model hash and delegate |
| P1 | Auto Backup and device-to-device transfer copy sessions and `kinetic_account.db` (no `dataExtractionRules`, no `fullBackupContent`) | `AndroidManifest.xml:15` (per 18 §2) | Exclusions under both `<cloud-backup>` and `<device-transfer>`, plus `fullBackupContent` for API ≤ 30 (18 §5.7) |
| P2 | No account deletion or privacy-policy link in the app (Play requirement) | none (18 §2) | In-app and web "Delete my account and data" (18 §5.4) |

## 5. Roadmap in waves

A feature starts only after everything it depends on has shipped. Sizes per the conventions above. "Gate" means a measured result decides whether the next item is built.

### Wave 0: correctness of what exists (no new features)

| Item | Depends on | Size | File |
|---|---|---|---|
| W0.1 Sync P0 and P1 fixes (section 4.4), Room migrations, owner and policy columns | none | L | 13 |
| W0.2 Fix `MultiviewLinearAlgebra.kt:400`; replace the 8-point solver with OpenCV USAC_MAGSAC or PoseLib upright 3-point; add tests with ground-truth geometry | none | M | 06, 09 |
| W0.3 Crop- and zoom-aware K (`getSensorToBufferTransformMatrix`, zoom locked 1.0x, AF lock); camera block in every session | none | M | 06 |
| W0.4 Sensor timestamps on `PoseFrame`; `source` provenance field; Twin never enters a trial | none | S | 08, 17 |
| W0.5 NaN-safe JSON with masks; mask-aware angles; MOT `NaN`; `_study` marker names, `RHJC/LHJC_study`, `subtalar` columns | none | M | 09, 04 |
| W0.6 Single filtering pass at export; 1-euro display-only; per-session 2D cutoff | none | S | 07 |
| W0.7 Licence gate: RTMPose-m body7 out of Play builds until its datasets clear; delete the NNAPI path; sha256 model manifests with licence lines | none | S | 07 |
| W0.8 GLB and rig JSON rest-offset fix with a forward-kinematics round-trip test | none | S | 10 |
| W0.9 Fixed floor at calibration (keep per-frame re-anchor for live preview only); floor at the sole (heel/toe), not the lowest ankle joint (D26) | W0.4 | S | 05, 12, 19 |
| W0.10 `dataExtractionRules` (cloud-backup and device-transfer) + `fullBackupContent` excluding sessions, exports and `kinetic_account.db` | none | S | 18 |

### Wave 1: measure before building more

| Item | Depends on | Size | File |
|---|---|---|---|
| W1.1 Validation Tier 0: `ReplayPolicy`, pure-Kotlin scorer, Zenodo CC BY 4.0 fixtures, per-DOF regression gate | W0.5 | L | 04 |
| W1.2 Read the SimTK "Apache 2.0 Use Agreement"; build LabValidation packs (private bucket) | none | S | 04 |
| W1.3 First accuracy report, native track, MediaPipe Full, mono and two-phone | W1.1, W1.2, W0.2, W0.3 | M | 04 |
| W1.4 Augmenter (D19): export v0.3 body/arm and Linear weights once; pure-Kotlin LSTM kernel (`StrictMath`, fixed loop order, one thread) with golden tests against Keras and Pose2Sim's ONNX within 1e-5 m; MediaPipe adapter (small toe from OpenCap geometry, flagged `estimated`); 60 Hz resampling; `.kcm` + `markersKey`; Linear live preview; compare rule-based, Linear, LSTM and keypoint-only on W1.3. Gate: weights ship in Play builds only after legal review of training-data provenance (16 datasets, 13 linked, no per-dataset terms; 01 §8); until then production IK uses 02's keypoint-only set. Kotlin kernel misses 3 ms/frame on the reference phone -> ORT fallback | W0.5, W1.1; W1.3 for the comparison | M | 01 |
| W1.5 Spike: Ceres-on-NDK KC-Refine prototype on a recorded 10 s trial, mid-range and flagship (the 05 gate) | W0.4, W0.9 | M | 05 |
| W1.6 Spike: Eventarc -> Workflows -> Cloud Run job route, cold start of `kc-biomech-cpu`, OpenSim 4.6 scale + IK on our TRC (the verifier path and golden-file generator for W1.7) | none | M | 15, 02 |
| W1.7 On-device `osim` module (D20): parser + FK + Jacobians, static-window port, ScaleTool port, bounded-LM IK over 33 DOF, `.osim`/`.mot`/`.sto`/setup XML writers, `scaleKey`/`kinKey`; v1 input = opencap-core keypoint-only mmpose set; golden diffs against opensim 4.6. Gate: ≤ 1 deg RMS / 2 mm against opensim 4.6 and ≤ 5 ms/frame on a mid-range phone, else IK solver moves to Ceres (02 option B). Shoulder model only after the parser audit | W0.5, W0.9, W1.6 (golden files) | L | 02 |
| W1.8 Depth feasibility spike: Google's `raw_depth_java` on a tripod, person at 2-5 m, one non-ToF Pixel and one ToF Galaxy; go/no-go for W5.8 | none | S (1 day) | 16 |

### Wave 2: capture the data the rest needs

| Item | Depends on | Size | File |
|---|---|---|---|
| W2.1 Firebase target schema v2: typed docs, rev rules, blob store, `onObjectFinalized` verification, App Check, email verification, Blaze, region chosen (Q2) | W0.1, Q2, Q4 | L | 14 |
| W2.2 Session video: CameraX 1.7, bind fallback ladder, per-rate limits, ExoPlayer + CanvasOverlay playback, `.part` + hash, `noBackupFilesDir`, `dataExtractionRules` | W0.4 | L | 08 |
| W2.3 Dense HQ pose pass (MediaPipe Heavy) with `runKey`, checkpoints, `poseRuns` | W2.2, W0.7 | M | 07, 08 |
| W2.4 Capture QC remainder: neutral verifier with local approval photo, gyro+image static check, person counter, two-phone report merge, calibration gate | W0.4 | M | 17 |
| W2.5 Subjects (local, pseudonymous sync), per-subject height and mass replacing the global profile | W2.1 | M | 11, 14 |
| W2.6 Activity analysis module (gait, squat, STS, jump, TUG, 5xSTS, chair stand), PDF, `analyses` docs | W0.9, W0.5 | L | 12 |
| W2.7 Trash, rename, tags, recycle bin; purge function (D5) | W2.1 | M | 10, 14 |
| W2.8 Account deletion in the app and on the web; Play Data safety and Health apps declarations | W2.1, W2.7 | S | 18, 14 |

### Wave 3: geometry and more cameras

| Item | Depends on | Size | File |
|---|---|---|---|
| W3.1 Board rig calibration (IPPE, gravity pruning, near-normal prompt), immutable `RigCalibration`, "same setup", `calibration.toml` | W0.2, W0.3 | L | 06 |
| W3.2 Lens calibration (ChArUco), personal then community profiles (function with MAD rejection) | W3.1, W2.1 | M | 06 |
| W3.3 Rig of 1 hub + up to 4 guests: accept loop, KC2V v2 with ACKs, SNTP clock sync, N-view DLT, exclusion, PCHIP, camera loss | W0.2, W0.4, W0.5, W3.1 | L | 09 |
| W3.4 KC-Refine build (only if W1.5 passes) + on-device activity classifier and chip | W1.5, W2.3 | XL | 05 |
| W3.5 Second accuracy report with augmenter, device scale + IK, KC-Refine and board calibration | W3.1, W3.4, W1.4, W1.7 | M | 04 |

### Wave 4: cloud backbone and delivery

| Item | Depends on | Size | File |
|---|---|---|---|
| W4.1 Job backbone: `jobRequests`/`jobs`, rules, Workflows, lease, sweeper, FCM, Cloud usage screen, canary | W2.1, W1.6 | L | 15, 14 |
| W4.2 "Verify with OpenSim" cloud job (`osim-scale-ik`): OpenSim 4.6 version with "Make current", device-vs-OpenSim diff stored as an immutable `checks` record (D20) | W4.1, W1.7 | M | 02, 15 |
| W4.3 Kinetics Tier 1 on the phone (GaitDynamics ONNX + COP MLP + ID + physics GRF), refused on synthesized feet; gate: legal review of the weights' training data (AddBiomechanics is CC BY 4.0 as an aggregate, its source-study terms unverified) before the weights ship in the APK | IK source: W1.7 (two-phone) or W3.4 (monocular) (D20); W2.5 | XL | 03 |
| W4.4 Opt-in video upload: de-identification worker, self-audit gate, 12-frame manual review, upload capped by consent `cloudVideo` (D22), resumable upload, cancel | W2.2, W2.1, W2.3 (head box), W4.6 | L | 08, 18 |
| W4.5 Web dashboard (React + three.js + uPlot), status dots with typed errors, download-all zip, LAN live page | W2.1, W0.8 | XL | 10 |
| W4.6 Consent flow (three unbundled choices, D22), data-sharing levels, projects and roles (if Q7 says teams), link resolver with signed URLs and read-time consent checks, withdrawal cleanup trigger, deterministic bundles | W2.5, W2.1, W0.1 (Room migrations), Q1, Q6, Q7 | XL | 11, 18 |
| W4.7 Cloud HQ re-inference on L4 (Play-clean models only) | W4.1, W4.4 | M | 07, 15 |

### Wave 5: beyond parity

| Item | Depends on | Size | File |
|---|---|---|---|
| W5.1 Kinetics Tier 2: Miller hybrid for walking, OpenSimAD for squat/STS/jump, muscle-lite benchmark first; IPOPT/HSL and opensimAD binary licences checked | W4.1, W1.7 (scaled model as job input), W4.3 | XL | 03 |
| W5.2 Lab-grade monocular (GEM-X with detector replaced, or SAM 3D Body) after legal review | W4.4, W4.7, W3.4, Q7 | XL | 05 |
| W5.3 Researcher data API + Python client (signed URLs, Parquet) | W2.1, W4.1 | M | 14 |
| W5.4 Validation Tier 1 nightly and Tier 2 per release on FTL; public Accuracy screen | W3.5 | L | 04 |
| W5.5 Lab integration (D26): `LabLink` with QTM RT direct, Nexus UDP direct, LSL (liblsl NDK), OptiTrack XML; C3D (ezc3d, plate types 1-4), `.mot`/`.sto`, XDF import; coarse + fine time alignment; plate registration (board, marker Umeyama, corner taps beta, AprilTag); `syncd_forces.mot` + ExternalLoads into Tier 1 ID; optional Lab Bridge | W0.4, W0.9, W3.3 (clock module), W4.3; W3.1 optional | L | 19 |
| W5.6 Depth setup-sweep metric floor as a KC-Refine prior (ARCore, AR Optional, privacy notice) | W3.4, W1.8 | S (3-4 days) | 16 |
| W5.7 Browser start/stop controller via a command doc (LAN stays the timing authority) | W3.3, W4.5 | M | 09, 10 |
| W5.8 Labs "Depth assist" (ARCore raw depth, sparse keypoint-depth track, KC-Refine depth residual, OpenCap depth-bundle export, `.depth` Storage suffix); leaves Labs only on the 16 §4 gate | W1.8 passes, W5.6, W3.3 (DLT reference), W2.1 | L | 16, 14 |

## 6. Candidate acceptance behaviors

Each is observable on the real app (two phones where stated) or through the Firebase Emulator Suite with a debug build. They are drawn from the topic files and renumbered; the source behavior is in brackets.

**Sync fidelity (Wave 0, 2)**

- **B1.** Tapping Stop shows "Session saved" within 1 s on Wi-Fi, in airplane mode and on a captive-portal Wi-Fi; offline the sync line reads "Waiting" and returns to "Synced" within 30 s of reconnecting. [13-1]
- **B2.** In a two-phone trial on one account, the second phone lists only the hub's fused trial, never a guest view, including after force-stopping and reopening the guest. [13-2, 09-13]
- **B3.** Signing out of A and into B on one phone shows none of A's sessions; in the emulator `users/B` holds no document for A's sessions. [13-5, 11-14]
- **B4.** Deleting every session does not bring back the demo sessions; a fresh install that signs in writes no demo documents. [13-7]
- **B5.** Moving the cutoff slider ten times offline, then reconnecting, leaves the second phone with only the final value within 10 s, and the settings `rev` rose by 1. Camera, model and backend URL on the second phone do not change. [13-8, 14-21]
- **B6.** Phone A renames offline to "A", phone B online to "B"; after A reconnects both show the same title within 10 s, the losing phone shows "Changed on another device", and the title on both phones does not change during the next 60 s. An offline change to a different field on A is kept. [14-5, 11-13]
- **B7.** "Delete everywhere" on phone B moves the session on phone A to "Recently deleted" within 10 s, restorable with full playback; a phone that was offline throughout and reconnects with stale rows does not resurrect it. [13-3, 13-14]
- **B8.** An app update that changes the database schema still delivers unsent offline edits. [13-10]
- **B9.** Emulator rules tests: lower or skipped `rev` denied, exact replay allowed, client-chosen `serverUpdatedAt` denied, any client delete denied, unknown field denied, overwrite of an existing blob path denied, client write to `jobs` or `blobs` denied, client write onto a purged tombstone denied (including one with `rev == tombstone.rev + 1`) while restore of a trashed, unpurged doc is allowed. On `jobRequests`: a replayed create `set()` after Cancel (would reset `cancelRequested`) denied, a replayed create after a Retry (would reset `retryNonce`) denied, an unchanged replay denied, `cancelRequested` true -> false denied, `retryNonce` skipped, lowered or above 3 denied, a single-field Cancel and a +1 Retry allowed; and a server test that a Retry and a sweeper re-attempt leave the daily quota unchanged. [13-13, 14-17]
- **B10.** With backup on, airplane mode toggled mid-upload and the app force-stopped at ~50%, the upload resumes from ≥ 50% and the bucket holds exactly one object for that hash; saving the same trial again creates no second object. [14-2, 14-3, 14-4]

**Capture and pose (Wave 0, 2)**

- **B11.** Handheld, Record reads "Phone is moving" and is disabled; on a tripod it enables within 1.5 s. A pure yaw pan mid-take shows "Camera moved" within 0.5 s and the saved trial carries that reason. [17-1, 17-3]
- **B12.** "Verify neutral" with knees bent ~20 deg shows "Straighten knees (20 deg)" and captures nothing; after 1 s straight and still an approval photo with Approve/Redo appears; in the exported session JSON of that calibration and of the next trial, every frame has `source` = `CAMERA` and none has `source` = `TWIN` (field defined in 17, section 5, step 2). [17-11, 17-12]
- **B13.** A 10 s squat at 60 fps with Record video on shows a thumbnail, size and "60 fps" within 3 s of Stop; frame-stepping through the knee bend advances exactly one frame per step, and a debug HUD shows the overlay's pose-frame index equal to the decoded video frame's PTS index at every step. [08-1, 08-2, 08-3]
- **B14.** Recording auto-stops at 60/30/15 s for 60/120/240 fps with video, and at 5 min for landmark-only takes. [08-4, 17-13]
- **B15.** After Stop, a "Refining" badge completes within 1.5x the in-app estimate and reads "HQ - <model> - <delegate>"; "Re-run HQ" with unchanged settings returns "Already up to date" in under 1 s with one `poseRuns` doc. [07-1, 07-4]
- **B16.** Changing the keypoint cutoff from 12 Hz to 6 Hz updates the knee plot within 2 s with no re-inference; 40 Hz on a 30 fps trial clamps to 15 Hz with a notice. [07-6]
- **B17.** Forcing every engine to fail shows a banner before any Reference Twin appears; Settings > Models lists version, sha256 prefix, licence and the delegate in use. [07-8, 07-9]

**Geometry and cameras (Wave 0, 3)**

- **B18.** With the rig board visible to both phones, the hub shows "Cameras calibrated" within 3 s with reprojection px, distance and convergence; a nearly straight-on board shows "Board too straight-on for Camera N: raise or lower it" and saves nothing. [06-2, 06-3]
- **B19.** After a board calibration, changing subject height and re-solving changes shank and thigh lengths by ≤ 1%; without a board the trial shows "Scale: estimated from height". [06-5, 06-6]
- **B20.** With 3 phones, one Record tap starts all; with all phones filming one on-screen millisecond counter, the exported first-frame sensor timestamps mapped to the hub clock differ by at most 1/fps, and the counter values in those first frames agree to within 1/fps; the fused "3 cameras" trial appears within 10 s of Stop for a 60 s take. [09-3, 09-4]
- **B21.** Covering one of three cameras for 2 s keeps leg landmarks, marked "triangulated from 2 cameras"; force-stopping a guest shows "Camera 2 left. Continuing with 2 cameras". [09-7, 09-8]
- **B22.** "New trial, same setup" starts without re-pairing and keeps `rigVersion`; a yaw-only camera turn shows "Camera 1 moved. Recalibrating from this trial" and increments `rigVersion`. [09-9, 09-10]
- **B23.** Replay and JSON, TRC and CSV exports contain no "NaN" string; missing points are empty or null and dependent angles are empty; MOT writes `NaN` and has `subtalar_angle_r/l`. [09-14, 04-10]

**Single-phone 3D, analyses, kinetics (Wave 2-4)**

- **B24.** A replayed squat fixture shows `pelvis_ty` falling and rising ≥ 20 cm per rep in the exported `.mot` (today < 5 cm); a 4 m tape walk shows `pelvis_tx` change of 3.6-4.4 m. [05-2, 05-3]
- **B25.** A 10 s single-phone squat shows "Refined 3D" and "Squat (auto)" within 15 s of Stop on a mid-range phone; changing the chip to Walking and back reuses the cached result with no spinner. [05-1, 05-8]
- **B26.** Five monocular bodyweight squats: the HUD reads 5 within 0.3 s of the last stand-up with depth and valgus per rep. [12-1]
- **B27.** A 30 s two-phone walk shows cadence, speed, stride length and double support with bands within 1.5 s of Save; the Analysis tab lists every stride for both legs; on the RTMPose path foot metrics read "needs foot keypoints". [12-2, 12-3, 12-5]
- **B28.** TUG times from an audible "Go" until seated and flags ≥ 12 s with the CDC source; "Share report" produces a 2-3 page PDF within 2 s whose footer carries `ALGO_VERSION` and `analysisKey`. [12-6, 12-9]
- **B29.** In airplane mode with body mass set, a walking trial from a foot-keypoint model shows a Kinetics card within 3 s with per-foot vertical GRF in %BW and "Source: on-device ML"; reopening shows the same numbers and computed-at time; a squat shows "physics estimate" with total GRF only. [03-1, 03-2, 03-4]

**Cloud and delivery (Wave 4-5)**

- **B30.** With cloud processing on, Save shows the on-device kinematics at once; tapping "Verify with OpenSim" twice quickly shows "Cloud: Queued" within 5 s, leaves one `jobRequests` doc, one `jobs` doc and one Storage object per input hash, and the trial gains an "OpenSim 4.6 (cloud)" version with a "max diff X deg" line (D20). [15-1, 02-7]
- **B31.** Tapping "Refine in cloud" five times, or force-stopping mid-upload and reopening, yields one job row, one result version and an upload that resumes; the daily quota drops by exactly one. [15-4, 03-8]
- **B32.** Retry on a failed job runs under the same job row and yields at most one result version; Cancel shows "Canceled" within 10 s and no result appears later. [15-8, 15-9]
- **B33.** Reprocess with "High-accuracy pose" creates "Cloud v2"; v1 stays selectable and "Make current" switches what exports use. [15-7]
- **B34.** With cloud processing off, Settings > Cloud usage shows 0 bytes uploaded after capture, save and export, and every on-device feature works. [15-12]
- **B35.** Importing the same video into a second session and tapping "Lab-grade" attaches the existing run and starts no upload or GPU run. [05-7]
- **B36.** The web dashboard lists a new trial within 3 s of the phone's "Synced" without reload, plays the 3D skeleton within 2 s, and within 0.5 s after reload with no second download; "Download all" files match the phone's exports by SHA-256. [10-2, 10-3, 10-11]
- **B37.** "Open on computer" on a Wi-Fi network with no internet shows the live skeleton in a browser with capture-to-paint latency under 150 ms p50, measured on a test page: the phone sends each frame's capture timestamp, the browser logs paint time minus the estimated phone-browser clock offset, and p50 is read from that log over at least 600 frames. [10-15]
- **B38.** A de-identified upload run through full-range BlazeFace frame by frame finds zero faces; a file that fails the self-audit shows "Blur check failed: not uploaded" and nothing reaches the bucket. The self-audit uses the same detector as the blur pass, so it cannot catch faces outside BlazeFace's envelope (boxes < 5% of the image, > ~5 m away, or turned away from the camera) ([card](https://huggingface.co/litert-community/MediaPipe-FaceDetector-BlazeFace-Full-Range)). [08-12, 08-13]
- **B39.** With no subject selected Record reads "Choose a subject"; an unconsented subject reads "Consent needed"; withdrawing consent offline disables Record at once and, after "synced", link and public URLs return "No longer shared". [11-1, 11-11]
- **B40.** A link URL opens without sign-in and shows no birth year, tags or full date; after Revoke it shows "This link was revoked". [11-8]
- **B41.** "Delete my account and data" (in app and via the web link) leaves no docs under `users/{uid}`, no objects under the uid prefix, and no soft-deleted objects: the user-data bucket's soft-delete retention is 0 (14 sets it so; the GCS default is 7 days), and `gcloud storage ls --soft-deleted` on the prefix returns nothing. [14-16, 10-19]
- **B42.** Settings > About > Accuracy shows, in airplane mode, one row per mode/engine/device with MAE, DOF count and protocol track next to OpenCap's 4.5 deg and 4.8 deg references; a device with no row shows the nearest measured device, named, where nearest = a measured device with the same SoC family, else the highest-scoring measured device in the same device tier. [04-1, 04-2]

**Markers, scaling and IK (Wave 1-3)**

- **B43.** A 10 s single-phone squat in airplane mode shows "Markers: OpenCap LSTM v0.3, 43 markers, small toes estimated" within 3 s of Stop (two-phone: within 3 s of the triangulated track being ready); the TRC export holds the input keypoints including `midHip` plus the 43 `_study` names including `RHJC_study`/`LHJC_study`, with `V.Sacral` and `Sternum` only when "extra markers" is ticked. [01-2, 01-3]
- **B44.** Reopening and re-exporting runs no job ("cached") and the TRC is byte-identical; changing mass 70 -> 80 kg shows "Markers out of date", Recompute keeps the old version under Versions, and setting 70 kg again makes it current with no compute. Pressing Recompute twice or toggling the network mid-upload leaves one `markers/{markersKey}` record and one blob. [01-4, 01-5, 01-9]
- **B45.** `gradlew test`: the Kotlin LSTM kernel matches Keras and ONNX golden outputs within 1e-5 m on a committed non-OpenCap fixture and is byte-identical across two runs. [01-11]
- **B46.** After a still neutral trial the trial shows "Model scaled" with a per-segment scale table within 3 s of "markers ready"; a subject who keeps moving gets "Could not find 0.1 s of standing still" and no scaled model or `kinematics` record; a fixture with perturbed extrinsics fails with "Scaling looks wrong: check camera calibration". [02-1, 02-2, 02-12]
- **B47.** With the router's internet uplink disconnected (two-phone LAN still up), a 10 s two-phone squat shows "Kinematics ready" with marker RMSE within 5 s of "markers ready"; Recompute twice gives the same `.osim` sha256. [02-3, 02-4]
- **B48.** The exported `_scaled.osim` and `.mot` load in OpenSim 4.5 and 4.6; a scripted opensim 4.6 IK run with the exported `Setup_IK.xml` and TRC matches the app within 1 deg RMS per rotational coordinate and 2 mm per pelvis translation (target tolerances). [02-5]
- **B49.** On an RTMPose-engine session (fabricated feet), heel and toe markers get weight 0, the card says "Foot markers not measured", and the augmenter shows "Markers not computed: feet not visible". [02-14, 01-8, D21]

**Depth (Wave 1, 5)**

- **B50.** On a phone without ARCore Depth the Labs row reads "Depth not supported on this phone"; the app installs from Play on both kinds of phone (AR Optional); before any ARCore use a notice reads "This application runs on Google Play Services for AR (ARCore), which is provided by Google and governed by the Google Privacy Policy" and stays reachable from the main menu. [16-1, 16-2]
- **B51.** After a setup sweep, trial details show "Floor: ARCore sweep, camera height X m"; moving the phone after mounting marks the floor stale. [16-5]
- **B52.** A take with Depth assist and a two-phone DLT pair shows a comparison card with pelvis-position MAE of depth-assisted and height-and-floor-only solo against DLT, whether or not the gate is met. [16-8]
- **B53.** With "Keep raw depth (research)" on, the exported OpenCap depth bundle loads with opencap-core `_loadDepthFrames` and its frame count matches; exporting twice on the same phone and app version gives the same sha256; on reconnect exactly one kpdepth object appears, and `.depth` objects only on the research opt-in. [16-9, 16-10, 16-12]

**Consent and privacy (Wave 0, 4)**

- **B54.** The consent screen shows three separate controls, "Public sharing" (OpenCap's four strings, "Share no data" preselected), "Video in your cloud" ("None" preselected) and "Algorithm development" ("No" preselected), plus the template version and hash prefix. With "Video in your cloud: None" and the device setting "Upload video: De-identified", no Storage object appears and the trial shows "Video kept on this phone". [18-2, 18-6]
- **B55.** A double tap on Agree, a kill during save, or three airplane-mode toggles leave exactly one consent doc whose `serverTime` equals its write time and a sync line ending at "synced"; a debug force-write that edits or deletes it is refused with "Consent records cannot be changed; add a new decision instead". [18-3, 18-4, 18-5]
- **B56.** Downgrading "Video in your cloud" from Original to None keeps both history entries, denies a member's read of the original at once, and within 15 minutes removes the video docs and unreferenced blobs, showing "Withdrawal applied <time>". [18-10]
- **B57.** `adb shell bmgr backupnow com.kineticcap.mocap` shows no `sessions/` files and no `kinetic_account.db` in the backup set; a device-to-device transfer brings over no sessions or consent history. [18-12]

**Lab integration (Wave 5)**

- **B58.** With QTM connected, Record starts a capture and Stop saves a file named after the trial with no `_01` copy even after a Wi-Fi drop during Save, and the C3D appears under External data with no manual copy. [19-4]
- **B59.** In phone-controls-Nexus mode, turning Wi-Fi off for 3 s right after Record leaves exactly one Nexus trial and one KineticCap trial; Vicon direct mode always shows "Nexus arm not electronically verified" and "Clock: data-aligned only". [19-2, 19-3]
- **B60.** The `Clock ±X ms` badge never reads below half a frame period on an uninterpolated trial (16.7 ms at 30 fps); X above 8 ms shows a Record warning and tags the trial "Clock above tolerance". [19-8]
- **B61.** Importing a type 2/4 plate C3D shows plate outlines and GRF arrows under the stance foot within 3 s with lag, score, method, uncertainty and residual; a type 11 or 21 plate shows "Plate type N not supported yet" and changes nothing; importing the same file twice shows "Already imported"; a second phone shows the same `alignmentKey` without recomputing. [19-9, 19-10, 19-11, 19-14]
- **B62.** Export writes `<trial>_syncd_forces.mot` and `Setup_ExternalLoads.xml` that OpenSim Inverse Dynamics loads without edits, and imported COPs lie within 1 cm of the floor plane, which touches the soles. [19-16, 19-17]

## 7. Scorecard

"Ahead" means a capability OpenCap does not offer or a documented engineering property it lacks. Accuracy is never claimed ahead until [04](04-validation-benchmark.md) measures it.

| Axis | OpenCap | KineticCap plan | Verdict |
|---|---|---|---|
| Capture platform | iOS devices plus a computer for the web app ([PLOS](https://journals.plos.org/ploscompbiol/article?id=10.1371/journal.pcbi.1011462)) | One or more Android phones; browser optional | Ahead (different market; no iOS) |
| Time to first result | After upload and ~2-3 min processing ([FAQ bundle](https://www.opencap.ai/assets/index-Dc141zX7.js)) | Kinematics at save, offline; analyses ≤ 1.5 s target | Ahead |
| Live feedback during capture | None | Skeleton, angles, reps, QC chips, LAN live view | Ahead |
| Capture QC | Server checks after upload; advice text | Live measured checks; deterministic verdict per attempt | Ahead (rates unmeasured on both sides) |
| Calibration | Checkerboard required; precomputed iOS intrinsics | Board optional, keypoint fallback, Camera2/lens/community intrinsics, live board feedback | Ahead on convenience; accuracy of the fallback unvalidated |
| Time sync | Keypoint correlation needing motion | Sensor timestamps + SNTP clock sync, correlation as refinement | Ahead by design; measured uncertainty pending |
| Cameras | 2-5, all cameras per point | 2-5, per-point exclusion, continues after a dropped camera | Ahead on robustness; accuracy equal at best (OpenCap shows ≤ 0.3 deg from extra cameras) |
| 2D pose accuracy | HRNet-W48 WholeBody, foot AP 0.707 (07) | MediaPipe Heavy; no native small toe | **Trail** until a Play-clean foot model exists (licence, D13) |
| Two-camera kinematic accuracy | 4.5 deg MAE, 32 mm | Unmeasured; rule-based markers today; plan: same LSTM v0.3 on the phone (01) | **Trail / unknown**; the trained augmenter (W1.4) is the main lever, gated by the training-data legal review and by the MediaPipe input offset (synthesised small toes) that 04 must measure |
| OpenSim scaling and IK | Real OpenSim on the server, ~2 min per trial | Same model and XMLs, solved on the phone in seconds offline; real OpenSim 4.6 as per-trial verifier (02) | **Ahead on latency and offline use; equivalence unproven** until the 1 deg / 2 mm gate passes |
| Monocular accuracy | 4.8 deg, 3.4 cm on WHAM + SMPL | KC-Refine on MediaPipe, unproven | **Likely trail**; no licence-clean world-grounded initializer runs on a phone (05) |
| Kinetics, gait | Simulation 35 min; hybrid in research code | On-device ML GRF/KAM in seconds; hybrid in cloud | Ahead on latency; accuracy unmeasured with our kinematics |
| Muscle forces, MCF | OpenSimAD, user-run Python | Same OpenSimAD, one tap in the cloud | Parity on method; ahead on access |
| Analyses | Gait (right leg, last cycle), squat, max COM | Both legs, all strides, TUG, 5xSTS, chair stand, CMJ, PDF | Ahead |
| Web viewer | Vue 2 (EOL), in-memory cache, server zip | React + three.js, hash cache, browser zip, LAN live | Ahead; OpenSim bone meshes trail until IK and a mesh licence exist |
| Sharing and collaboration | Owner-only or public | Roles, invites, expiring revocable links (if Q1) | Ahead |
| Consent | Checkbox + four sharing levels | Versioned append-only consent enforced on every read | Ahead |
| Privacy | Identified video to the cloud by default | Video stays on the phone; opt-in de-identified upload with a self-audit | Ahead |
| HIPAA | "HIPAA-compatible" claim; Stanford AWS BAA (11 §1) | Blocked until Google confirms BAA scope for Firebase SDK access | **Trail** for clinical deployments |
| Idempotence | Random upload keys, delete-then-post, unlocked dequeue in the 2023 fork (13 §1) | Content-addressed blobs, rev rules, leases, attempt-scoped outputs | Ahead (OpenCap production behaviour is unsourced) |
| Reproducibility | A few metadata keys | Engine actually run, model hash, thresholds hash, `ALGO_VERSION`, input/output hashes | Ahead |
| Licensing | OpenPose and Monocular non-commercial; HRNet weights research-only | Play-clean by build flavour | Ahead for commercial distribution |
| Cost to user | Free for academic use | On-device free; cloud cents per job (15) | Depends on Q9 |
| Validation transparency | One paper, self-consistency tests | Per build, engine, device and delegate, labelled by protocol | Ahead once built; until then **trail** (no numbers at all) |
| Depth (LiDAR) | iPhone LiDAR toggle, staff/tester-gated; depth stored, used only for calibration intrinsics, never in kinematics (16 §1) | Setup-sweep floor prior; Labs Depth assist only if the spike passes; OpenCap-readable depth export (16) | **Trail on sensor quality** (no LiDAR on Android; non-ToF depth is weak on a static phone); **ahead on use** only if the 16 gate passes |
| Lab integration | Vicon Nexus only, via a permission-gated iPhone build and an unlicensed PC relay; offline force-plate script (19 §1) | QTM, Nexus, OptiTrack, LSL from a Play build; on-phone C3D import, alignment and registration (19) | **Ahead on reach and access**; timing accuracy unmeasured on both sides, and 30 fps cannot meet OpenCap's 8 ms target from data alignment alone |
| Research consent and privacy | Subject checkbox, required team-upload checkbox, four public-sharing levels (18 §1) | Versioned append-only consent with three unbundled choices, read-time withdrawal, backup exclusions, account deletion (18) | Ahead by design; see the Consent and Privacy rows |
| Public research data | SimTK lab and field datasets | None | **Trail**; no plan to publish a dataset |
| Clinical evidence | Peer-reviewed validation and disease studies | None | **Trail**; needs studies, not code |

Where we will still trail and why: accuracy on every axis until measured (no validation exists, markers are rule-based); monocular accuracy because the world-grounded initializers OpenCap uses are SMPL- or non-commercially licensed; foot keypoints because every model with native heel, big toe and small toe inherits COCO-WholeBody's non-commercial terms; HIPAA because BAA coverage of Firebase-branded access is unconfirmed; depth because Android has no LiDAR and ARCore's non-ToF depth needs device motion (16); lab timing at 30 fps (19); and published evidence because it needs studies, not code.

## 8. Open questions only the product owner can answer

1. **Audience.** Commercial Play distribution, or research-only? This decides whether WHAM/GVHMR-class models may ever run in the cloud (05), whether the RTMPose body7 engine stays, and whether a COCO-WholeBody licence is worth buying (07).
2. **Region and residency.** `us-central1`/nam5 (free storage tier, L4) or an EU database (`eur3`) for some or all users? The choice is treated as irreversible once the database and bucket exist (14 §4, 11 §4).
3. **Installed base.** Are there installed builds outside the team? If yes, use 13's new `s2` path for the typed-doc migration (D3).
4. **Clinical tier.** Is HIPAA or GDPR special-category processing in scope? If yes: Identity Platform, written BAA confirmation from Google, and possibly a Cloud Healthcare FHIR store for consents (11 §8).
5. **Video defaults.** Record video on or off by default? Upload Off, De-identified, or Original by default? Retention on the phone and in the bucket? (08 Q1-Q3). Until answered, both the device setting and the consent's "Video in your cloud" default to the least sharing (D22).
6. **Consent model.** Copy OpenCap's four sharing levels and a required consent per subject before recording, or only when sharing? Who writes the consent template wording?
7. **Teams.** Per-user accounts plus public links (OpenCap's model), or projects with roles from the start? This changes every Firestore path and rule and must be decided before W2.1 (11, 10 Q2).
8. **Calibration default.** Require a printed board for two-phone sessions, or default to keypoint calibration and suggest a board (D15)?
9. **Cloud pricing.** Is cloud processing free with a quota, paid, or off by default? What daily job and GPU-minute limits per user?
10. **Frames backup.** Should "Back up recordings" be on by default for signed-in users, opt-in, or paid (13 Q1)?
11. **IK on the phone or in the cloud first.** Answered by [02](02-opensim-scale-ik.md) and D20: on the phone, from the `osim` module (W1.7), with the cloud as verifier. What remains for the product owner: whether "Verify with OpenSim" is offered to every user or only to research accounts (it counts against Q9's quota).
12. **Regulatory wording.** Who signs off fall-risk flags, normative bands and joint-load numbers, given they may make the app a medical device in some jurisdictions (03 §8, 12 §8)?
13. **Research dataset.** Offer an algorithm-development opt-in like OpenCap's, and where would that data live?
14. **Device floor.** Which reference device and minimum device tier fix the latency budgets and the "refine later on charger" fallback?
15. **Controller or data fiduciary.** Is the investigator the controller (OpenCap's model) or KineticCap? This decides DPDP consent-manager duties, who signs a BAA, and how long consent proof is retained after account deletion (18 §8 Q1, Q4).
16. **Training-data provenance.** Who asks the marker-enhancer authors, and who signs off the legal review, before the LSTM and Linear weights ship in Play builds (01 §8 Q1)? Until then production IK uses keypoint-only markers.
17. **Unknown height or mass.** For anonymous quick captures, use an estimated height and the training-mean mass (66-67 kg), or refuse the LSTM and fall back to keypoint-only markers (01 §8 Q5)?
18. **Lab Bridge.** Ship and maintain an open-source lab-PC helper (needed only for Nexus Receive and hostile networks), or rely on direct modes plus LSL (19 §8 Q6)? This also needs KineticCap's own licence (19 §8 Q10).
19. **Depth in Labs.** If the spike passes, is Depth assist worth replacing CameraX during a take (lower video quality, 30 fps cap) for a pelvis-translation gain, and does raw research depth count against a quota (16 §8 Q8)?
