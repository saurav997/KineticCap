# Monocular 3D with a biomechanically constrained skeleton

Status: research, not built. Date: 2026-12-03. Part of the OpenCap parity research (see README.md in this folder).

Scope: OpenCap Monocular parity (one static phone video to 3D kinematics on a constrained skeleton) and the automatic activity classification that selects its weights. Video recording is specified in `08-session-video.md`, 2D pose models in `07-pose-models.md`, and the validation benchmark in `04-validation-benchmark.md`. Kinetics (GaitDynamics, muscle-driven simulation), Firebase sync idempotence and the GCP processing backend have their own topics; this file only states what it needs from them.

## 1. What OpenCap does

OpenCap Monocular produces 3D kinematics, and for some activities kinetics, from one static smartphone video [1][7].

- **Initialization.** ViTPose 2D keypoints and WHAM world-grounded SMPL pose, with heel and toe contact probabilities [1][7].
- **Two-stage refinement** in PyTorch [3][4][7]:
  - Stage 1 runs 10 outer iterations and fits SMPL shape (beta) and camera extrinsics with the pose held fixed. Terms: confidence-weighted 2D reprojection, a known-height term and a beta prior [3][7].
  - Stage 2 runs `n_iter_opt2 = 75` outer iterations by default and fits pose and camera [3]. Terms: reprojection, camera deviation from stage 1, foot velocity during contact, foot sliding (position variance within contact bouts), flat floor and joint-velocity smoothness [7].
  - Each outer iteration is one `torch.optim.LBFGS` step with `strong_wolfe` line search, and PyTorch's LBFGS performs up to `max_iter` (default 20) inner iterations per step. There is also a 100-step Adam loop in one formulation [4]. The work is therefore up to about 1500 quasi-Newton iterations on a GPU, not 75.
  - Assumptions: static camera, constant shape, known height. Intrinsics come from a database of iOS devices [7].
- **Markers and IK.** 38 virtual skin markers are taken from SMPL mesh vertices (a static set for scaling, a dynamic set for IK). OpenSim scaling and IK produce `.trc`, `.mot`, `_scaled.osim` and `mono.json` for the OpenCap visualizer [1][7].
- **Per-activity parameters** in `params/parameters.yaml` [2]: filter cutoffs walking 6 Hz, squats 4 Hz, sit-to-stand 4 Hz, other 8 Hz. A treadmill weight set zeroes the contact terms but keeps `flat_floor` at 50. `weights_opt2_other` has no `flat_floor` key at all.
- **Activity classification.** The video is posted to a VideoLLaMA3 service (`VIDEOLLAMA_URL`, code default `http://155.98.9.60:8400`, 120 s timeout). It returns `predicted_activity`; `flat_floor` is set True for squatting, sit-to-stand, walking, running, standing and sitting unless the label contains "1 leg" [5][6].
- **Kinetics.** GaitDynamics ML ground-reaction forces for walking, and muscle-driven direct-collocation simulation for sit-to-stand [7]. Covered by the kinetics topic.
- **Accuracy** (n=10; walking, squats, sit-to-stand; marker mocap and force plates) [7]: rotational MAE 4.8 deg over 18 rotational DOF and pelvis translation MAE 3.4 cm. These are 4.5 deg (48%, p=0.036) and 7.6 cm (69%, p<0.001) better than the CV+IK baseline, which the paper defines as the WHAM SMPL prediction fed directly to IK with refinement bypassed. Rotation is within 1 deg of two-camera OpenCap and translation within 2 cm. Pelvis drift after 5 sit-to-stand reps is 4.9 cm against 56.9 cm for CV+IK. Walking vertical GRF MAE is 9.7% BW against 13.6% BW (CV+IK) and 12.2 to 13.5% BW (two-camera OpenCap).
- **Latency.** A 10 s video takes under 2 minutes on an NVIDIA RTX 4090 [7], plus upload and queue time. Nothing is available on the phone until the cloud returns.
- **Where it runs.** Cloud GPU only. Docker, Ubuntu 20.04/22.04, Python 3.9, NVIDIA driver 520 or later [1]. The phone records and uploads; capture is iOS only [7].
- **Licence.** PolyForm Noncommercial 1.0.0 [1]. It requires the SMPL body model, which is MPI non-commercial [8]. Neither can ship in a commercial Google Play app.

## 2. What KineticCap does today (with path:line refs)

Partial on monocular 3D; none on activity classification.

- **3D source.** MediaPipe Pose Landmarker world landmarks: 33 hip-centred metric points per frame, including heels and foot index (`app/src/main/java/com/kineticcap/mocap/ml/MediaPipePoseEngine.kt:223`). Lite, Full and Heavy `.task` bundles are declared at `MediaPipePoseEngine.kt:43-61`; per `07-pose-models.md`, the download script stages only Full and Lite.
- **World mapping.** `GravityAligner.toOpenSimWorldLandmarks` (`app/src/main/java/com/kineticcap/mocap/biomechanics/GravityAligner.kt:97-157`) maps axes (`:108-120`), levels to the IMU gravity vector (`:122-131`), multiplies by one calibration scale factor (`:130`), then shifts every frame independently so the lowest confident foot point sits at y = 0.02 m (`:133-156`, shift at `:147`). It is called per frame from `ml/PosePipelineCoordinator.kt:235`.
  - Consequence: pelvis translation is about zero (the input is hip-centred), and vertical displacement (squat depth, sit-to-stand rise, gait vertical bob) is erased by the per-frame floor shift.
- **Calibration.** `calibrateNeutralPose` (`GravityAligner.kt:163-196`) sets scale = height / measured span (`:173-175`) and a floor offset of 0.52 x height (`:188`).
- **What is missing in the monocular path.** No skeletal model with fixed segment lengths, no joint limits, no 2D reprojection term, no camera model, no foot-contact detection, no flat-floor or anti-sliding term, no trajectory optimization. Joint angles are analytic from landmark vectors. The 43 markers come from anthropometric rules (`biomechanics/OpenCapMarkerAugmenter43.kt`, e.g. `:98-115`), not a fitted model.
- **ONNX RTMPose path.** `liftCoco17ToBlazePose33` fabricates depth and the 16 non-COCO landmarks without a flag (`ml/OnnxRtmPoseEngine.kt:527-717`; see `07-pose-models.md`).
- **No video.** `CaptureSession.videoFilePath` is declared (`domain/model/PoseModels.kt:209`) and never written. `camera/CameraPoseController.kt:326-362` binds Preview and ImageAnalysis only (`bindToLifecycle` at `:340` and `:362`). Post-hoc reprocessing with a heavier model or a cloud initializer is impossible today.
- **Activity.** `activityTag` (`PoseModels.kt:198`) is driven by the user-chosen `SimulatedMovementPreset` (`PoseModels.kt:262`).
- **Backend.** `/api/v1/process-monocular` (`backend/server.py:83`, client at `app/src/main/java/com/kineticcap/mocap/data/SessionRepository.kt:350-418`) re-smooths the phone's own markers. `try_run_opensim_ik` (`backend/opencap_pipeline.py:378`) is never called.
- **Firebase.** Firestore holds metadata only. Each outbox row is a blind `doc.set` (`app/src/main/java/com/kineticcap/mocap/data/sync/FirebaseSyncGateway.kt:156`) of `{payload, updatedAtEpochMs}` (`:149-152`), plus session extras such as the capture quality verdict for session rows (`:153-155`). Inbound apply is last-writer-wins with `>=` (`data/sync/OutboxDrainer.kt:81`, `:89`). No Cloud Storage, no processing-run record, no idempotency key.

## 3. Options compared

Accuracy figures come from different benchmarks and are not comparable across rows unless the same benchmark is named. "Play usable" means shippable inside, or as a server component of, a commercial app distributed on Google Play.

| Option | Runs where | Code license | Weights license | Play usable | Accuracy | Latency | Maturity |
|---|---|---|---|---|---|---|---|
| OpenCap Monocular (WHAM + ViTPose + SMPL refinement + OpenSim) | Cloud GPU | PolyForm NC 1.0.0 [1] | SMPL MPI non-commercial [8]; WHAM MIT, ViTPose Apache, DPVO MIT per README [1] | No | 4.8 deg rot MAE, 3.4 cm pelvis MAE [7] | < 2 min per 10 s video on RTX 4090 [7] | arXiv March 2026; deployed in OpenCap apps [7] |
| WHAM | Cloud GPU | MIT [10] | SMPL outputs, MPI non-commercial [8] | No without commercial SMPL licence | 3DPW PA-MPJPE 35.9 / MPJPE 57.8; EMDB-2 (DPVO) WA 135.6 / W 354.8 mm, RTE 6.0%; with GT gyro WA 131.1 / W 335.3, RTE 4.1% [12] | Network 200 fps [11]; 2.0 s core + 46.0 s preprocessing for 1430 frames on RTX 4090 [12] | CVPR 2024 [11] |
| TRAM | Cloud GPU | MIT [14] | SMPL outputs [8] | No | Not re-verified for this file | Not reported | ECCV 2024 [15] |
| GVHMR | Cloud GPU | Custom: educational, research and non-profit only [13] | Same, plus SMPL-X | No | EMDB-2 (DPVO) WA 111.0 / W 276.5, RTE 2.0%, foot slide 3.5 mm; with GT gyro 109.1 / 274.9 / 1.9% [12] | 0.28 s core + 46.0 s preprocessing for 1430 frames on RTX 4090 [12] | SIGGRAPH Asia 2024 [12] |
| TokenHMR | Cloud GPU | MPI non-commercial research [16] | SMPL | No | Not retrieved | Not retrieved | CVPR 2024 |
| NVIDIA GEM-X | Cloud GPU | Apache-2.0 with OpenMDW-1.1 exceptions [17] | NVIDIA Open Model License, "ready for commercial use" [18][20]; default detector YOLOX-X trained on Human-Art (non-commercial data) [19][21]; DINOv3 ViT-H/16+ backbone under DINOv3 License [22]; includes SAM 3D Body code under SAM License [17] | Conditional: only after the Human-Art detector is replaced and DINOv3/SAM terms pass legal review | 3DPW MPJPE 62.2 / PA 39.56; EMDB-2 with provided camera rotations W 267.2 / WA 112.76, RTE 2.45%, foot slide 4.22 mm, jitter 34.21 [17][18] | Not published; temporal model 46.8M params plus DINOv3 and ViTPose stages [18] | GEM May 2025, GEM-X Oct 2026 [17]; validated on A100 80GB, Ampere only [18] |
| Meta SAM 3D Body (MHR) | Cloud GPU | SAM License [24] | SAM License; MHR body model Apache-2.0 [25] | Yes as server component, subject to SAM License (trade-control, military-use terms) [24] | 3DPW MPJPE 54.8, EMDB 61.7, RICH PVE 60.3 (DINOv3-H+ 840M) [24]; per-frame, no world trajectory | Not published | Released 19 Nov 2025 [24] |
| MotionAGFormer (2D-to-3D lifter) | On-device possible | Apache-2.0 [26] | Released weights trained on Human3.6M, whose EULA is academic only [27] | Code yes; weights no (retrain) | H36M P1 XS 45.1 / S 42.5 / B 38.4 mm; MPI-INF-3DHP 16.2 mm (B) [26]; root-relative | XS 2.2M params, 1.0 GMACs per 27 frames [26]; no mobile latency published | WACV 2024; idle since March 2024 |
| MotionBERT (DSTformer) | Either | Apache-2.0 [28] | H36M-trained [27] | Code yes; weights no | H36M MPJPE 39.2 (scratch) / 37.2 mm (ft); NTU60 x-sub action 97.2% [28] | Checkpoints 162 MB / Lite 61 MB [28]; no mobile latency published | ICCV 2023 |
| RTMPose3D / RTMW3D | Either | Apache-2.0 [29] | Trained on cocktail14 incl. H3WB (derived from Human3.6M) [29][27] | Code yes; weights need provenance check | RTMW3D-L COCO-WholeBody AP 0.678, H3WB MPJPE 0.056 [29] | Only L/X at 384x288 [29] | Tech report July 2024 |
| MediaPipe Pose Landmarker world landmarks (already shipped) | On-device | Apache-2.0 [47] | Google model card terms | Yes (in app) | 3D MAE 36 / 39 / 45 mm (Heavy/Full/Lite) on Google's yoga-domain evaluation, 17 keypoints, 2-4 m [31] | Pixel 4 GPU 22 / 9 / 8 ms (Heavy/Full/Lite) [31] | Production |
| OpenCap MarkerAugmenter (opencap-core) | On-device possible | Apache-2.0 [9] | Same repo; training-data provenance not checked | Code yes; weights pending provenance check | Two-camera augmenter v0.3: 4.1 deg RMSE with HRNet (see `07-pose-models.md`) | Small LSTM models [9]; no mobile latency published | Production in OpenCap |
| Own refinement: scaled OpenSim-topology skeleton, Ceres on NDK ("KC-Refine") | On-device (and Python port in cloud) | Ceres BSD [35]; LaiUhlrich2022 model Apache-2.0 [9][33]; OpenSim Apache-2.0 [32] | None (no learned weights) | Yes | Unvalidated | Unbenchmarked | To be built; Ceres has official Android NDK build docs (r20+, r27 recommended) [35] |
| AddBiomechanics / nimblephysics | Cloud CPU | NOASSERTION in GitHub metadata [45] | n/a | Unknown until licence checked | Not retrieved | Not retrieved | Active research tool |
| NLF; 4D-Humans (HMR2.0) | Cloud GPU | MIT code [46] | NLF weights "noncommercial research use"; HMR2.0 outputs SMPL [46] | No | Not compared | Not compared | Rejected |

Notes:

- **The OpenCap baseline gain does not transfer to MediaPipe.** OpenCap's 9.3-to-4.8 deg improvement is refinement on top of WHAM, a world-grounded initializer, and ViTPose 2D; both arms share them, and the paper reports no loss-term ablation [7]. A refinement started from hip-centred MediaPipe world landmarks starts from a weaker prior with no trajectory. Parity with 4.8 deg / 3.4 cm is a target to measure, not an expectation.
- **GEM-X vs GVHMR.** GEM-X's EMDB-2 numbers use provided camera intrinsics and rotations [17]. The like-for-like row is GVHMR with GT gyro (109.1 / 274.9 / 1.9% / 3.5 mm) [12]. GEM-X is worse on WA-MPJPE, RTE and foot sliding and better only on W-MPJPE. Its jitter (34.21) is on the same "mean jerk / 10" convention and about twice GVHMR's [12][18]; this matters for velocities and GRF. It is the best licence-clean world-grounded candidate found, not the best initializer overall.
- **GEM-X hardware.** The model card lists NVIDIA Ampere only [18]. Cloud Run offers L4 (Ada, 24 GB) and RTX PRO 6000 (Blackwell, 96 GB) [40]; neither is validated.
- **MediaPipe 2D is weaker than ViTPose.** For reprojection targets, MediaPipe Heavy or a licence-checked RTMPose model is needed. The shipped RTMPose-m body7 weights have their own provenance problem (`07-pose-models.md`).
- **MarkerAugmenter** maps video keypoints plus height and mass to OpenCap's 43 anatomical marker names [9], which the app already uses. Used as an observation term or initializer, it would give OpenCap-convention markers and remove the marker-set mismatch between our skeleton FK markers and OpenCap's.
- **Mesh models for vertex markers.** MHR is Apache-2.0 [25]. Anny's code is Apache-2.0 and its native `anny` topology uses CC0 MakeHuman assets; its `smplx` topology is non-commercial and "the free install may download non-commercial only assets" [36]. SOMA-X used SMPL-Body to build its SMPL-to-SOMA correspondence and some identity backends need separately licensed SMPL/MANO files [23]; the native SOMA asset licence was not checked.
- **Sports2D** monocular IK is valid only for single-plane movement per its README [34].
- **Activity classification.** On-device keypoint-feature classification is licence-free (our code and data). MotionBERT's 97.2% on NTU60 [28] shows that skeleton-only action recognition works, but its weights inherit the dataset licence. Gemini via Firebase AI Logic accepts inline video up to a 20 MB request [37], but the video leaves the phone. OpenCap publishes no accuracy for its 6-class use (unsourced).

## 4. Recommendation

**Hybrid, gated by a prototype benchmark.** On-device is the default; the cloud tier is opt-in and conditional on a licence review.

1. **Tier 1, on-device "KC-Refine" (default).** An OpenCap-Monocular-style trajectory optimization on a scaled LaiUhlrich2022-topology skeleton [9][33] instead of SMPL. Observations: MediaPipe 2D keypoints (Heavy where the device allows) as reprojection targets, MediaPipe world landmarks as a root-relative 3D prior, optionally MarkerAugmenter markers as a further prior. Known camera quantities from the phone: gravity (pitch, roll, floor normal), gyro (static-camera check), Camera2 intrinsics, user height and mass. It solves pelvis translation and joint coordinates directly, so IK and refinement are one problem.
2. **Before committing to the XL build: a prototype gate.** Benchmark a Ceres solve on a recorded 10 s trial on a mid-range and a flagship phone, and measure its accuracy against two-phone DLT and `04-validation-benchmark.md` data. OpenCap's own refinement uses up to about 1500 LBFGS iterations on a GPU [4], so phone feasibility is not established by its iteration count.
3. **Tier 2, cloud "Lab-grade" (opt-in, conditional).** Recorded video to a GCP GPU worker running a licence-clean world-grounded initializer (GEM-X with its detector replaced, or SAM 3D Body plus our temporal refinement; choose in a spike), the same refinement (Python port, shared spec, golden-file tests against Kotlin), real OpenSim scaling and IK [32], and kinetics from the kinetics topic. Research-only models (WHAM, GVHMR, OpenCap Monocular) run only in a separate, never-shipped benchmark project.
4. **Activity classifier on the phone** from keypoint time series, shown as an editable chip, using the preset as a prior. It selects the weight set mirrored from OpenCap's `parameters.yaml` [2], including the treadmill set and the "other" set without a flat-floor term.

Why:

- **Licences.** Every ready-made world-grounded model that matches OpenCap's initializer is blocked for a Play app: WHAM, TRAM, TokenHMR and OpenCap Monocular through SMPL, PolyForm NC or MPI terms [1][8][16]; GVHMR through its own licence [13]. GEM-X and SAM 3D Body are the only candidates, and GEM-X's default pipeline needs a detector swap [19][21].
- **The phone knows what OpenCap estimates.** Gravity fixes camera pitch and roll and the floor normal; the gyro verifies the static-camera assumption OpenCap makes [7]; intrinsics come from Camera2 rather than an iOS database [7]; height and mass are entered. Stage A reduces to camera yaw, height and distance plus segment scales. Whether this compensates for the weaker initializer is unproven and is what the prototype gate measures.
- **Offline and private.** Tier 1 gives a result without network, and no video leaves the phone unless the user opts in.
- **Not cloud-only**, because no licence-clean world-grounded initializer runs on a phone today, and OpenSim, GaitDynamics and direct-collocation dynamics are server stacks. Not on-device-only, because Tier 1 accuracy is unproven and kinetics needs the server.

## 5. End-to-end design

### Capture

- CameraX Preview + ImageAnalysis (live MediaPipe) + VideoCapture in one `bindToLifecycle` call. CameraX allows one of each use case; on FULL-or-lower hardware it may use stream sharing with "slightly higher latency and reduced battery life" [38]. Fallback ladder and video format as in `08-session-video.md`.
- Write `capture.json`: per-frame sensor timestamps, gravity vector, gyro statistics (mean and max angular rate), intrinsics, height, mass, device model. Intrinsics from `LENS_INTRINSIC_CALIBRATION` where present, otherwise from focal length, sensor size and the actual stream crop (fixes the K-ignores-crop issue in the prior audit). Availability of `LENS_INTRINSIC_CALIBRATION` across Android devices is unverified; OpenCap's Apache-licensed `CameraIntrinsics/` database and `main_calcIntrinsics.py` checkerboard tool [9] are the model for a fallback per-device table.
- Populate `CaptureSession.videoFilePath` and store `videoSha256`.

### Compute on the phone

1. **Observations.** Live MediaPipe stream for preview. After stop, optionally re-run Heavy in VIDEO mode on the recorded file. The ONNX path stops fabricating landmarks; synthesized points get confidence 0 and are excluded from reprojection.
2. **Contact.** Heel and toe contact from 2D vertical velocity and height above the provisional floor, with hysteresis.
3. **Activity.** Rules plus a small classifier over pelvis-height excursion, horizontal root speed, knee/hip flexion periodicity and seated-height dwell. Classes: squat, sit-to-stand, walking, running, standing, sitting, other, treadmill walking. `flatFloor` follows OpenCap's rule (false if "1 leg") [5].
4. **KC-Refine** (C++17 NDK module, Ceres + Eigen [35], JNI facade `RefineEngine.solve(observations, priors, camera, weights, progress)`, plus a Kotlin reference implementation of each cost for unit tests).
   - Variables: per-frame pelvis 6 DOF plus about 30 rotational DOF; per-trial segment scales initialised from height; static camera yaw and translation (pitch and roll fixed by gravity).
   - Costs: confidence-weighted reprojection through known K; root-relative 3D prior to MediaPipe world landmarks; known height; contact zero velocity and anti-sliding; flat floor at y = 0 from gravity; second-difference smoothness; joint-limit penalties.
   - Stage A (shape and camera), then stage B (pose and camera), sparse banded Levenberg-Marquardt on a background thread with progress. Iteration caps and gates are set by the prototype benchmark, not copied from OpenCap's LBFGS counts.
   - Weights: versioned JSON mirroring `parameters.yaml` [2]: treadmill zeroes contact and keeps flat floor; "other" has no flat-floor term.
5. **Outputs.** `refined.json` (q[T x ~36], scales, camera, contact flags, residuals: reprojection RMSE px, foot slide mm, floor penetration mm, `pipelineVersion`, `paramsHash`). `.mot` with OpenSim coordinate names; the 43 markers from forward kinematics of the scaled skeleton; TRC, BVH, GLB and rig JSON regenerated from the same q. Refine on unfiltered observations and filter once at export with the per-activity cutoff [2], removing the double smoothing. The per-frame floor shift in `GravityAligner` is kept for live preview only and never reaches saved data.

### Compute in the cloud (opt-in)

- Upload: resumable upload of `video.mp4` to Cloud Storage for Firebase at `users/{uid}/blobs/sha256/{hex}.mp4`, the content-addressed blob path shared by every client upload (README D4). The session URI is persisted in Room; Firebase resumable sessions last one week and the file must be unchanged, so the client re-hashes before resuming [39]. Use an `ifGenerationMatch=0` precondition so retries never write the object twice [44].
- Dispatch: after the upload completes (online), the client creates the run document (below). The Firestore write is routed through Eventarc -> Workflows -> the Cloud Run jobs connector, which runs the GPU worker as a Cloud Run job (jobs support GPUs [41]); no Cloud Tasks (README D7). Cloud Tasks was rejected because an HTTP task's `dispatchDeadline` is at most 30 min [42]. Dispatch may run twice; the worker lease on the run, not the dispatcher, is the dedupe.
- Worker: Cloud Run job with an L4 GPU [41], no idle cost. GPU quota: the default GPU instance quota is 0 per project per region; new projects creating a service with L4 GPUs are automatically granted 3, and Google may decrease quota when peak usage is far below it ([Cloud Run quotas](https://docs.cloud.google.com/run/quotas)). Request quota before launch (README D11). Steps: re-hash the video object and fail the run on mismatch (Storage rules cannot check that bytes match a path name); initializer (GEM-X with replaced detector, or SAM 3D Body); refinement (Python port); OpenSim scaling and IK [32]; kinetics per the kinetics topic.

### Storage in Firebase / GCS

- **Session metadata** `users/{uid}/sessions/{sid}` adds `activity`, `activitySource` (`auto|user`), `flatFloor`, `videoSha256`, `refine {runId, version, status, metrics}`. No frames.
- **Run cache at user level** `users/{uid}/runs/{runId}`, referenced from sessions by `runId`, so the same video in two sessions or a re-import does not trigger a second GPU run. Fields: `status` (`queued|running|succeeded|failed|cancelled`), `stage`, `progress`, `attempt`, `leaseExpiresAt`, `workerId`, `inputs {videoPath, videoSha256, intrinsics, heightM, massKg, activity, flatFloor, weightsVersion}`, `outputs {name: {path, sha256, bytes, attempt}}`, `error {code, message, retryable}`, `createdAt`, `finishedAt` (server timestamps), `pipelineVersion`.
- **Outputs** at attempt-scoped paths `users/{uid}/runs/{runId}/out/{attempt}/{mono.json, .trc, .mot, _scaled.osim, grf.mot}`, each written with `ifGenerationMatch=0` [44] and sha256 in object metadata.
- **Optional mirror** of on-device results: `users/{uid}/sessions/{sid}/derived/{localRunId}/refined.json.gz` for cross-device restore.
- **Lifecycle** rule deletes videos after N days unless pinned.
- **Security Rules.** Owner-only read on `users/{uid}/**`. Clients create runs only with `status == 'queued'` and the allowed input fields, and may update only to `cancelled`. Only the worker service account writes status, outputs and leases. Session metadata writes require `request.resource.data.rev > resource.data.rev`, enforced in rules so offline-queued writes still apply in order. Storage: owner writes only `videos/{sha}` with `video/*` content type and a size cap; `out/**` is client read-only. App Check on.
- **Room outbox.** One key per (kind, entityId), coalesced to the latest state; partitioned by uid and cleared on sign-out.

### Idempotence

- **Keys are content, not time.** Cloud `runId = sha256(videoSha256 | cloudPipelineVersion | paramsHash)`. On-device `localRunId = sha256(observationsSha256 | captureJsonSha256 | pipelineVersion | paramsHash)`.
- **Offline.** Firestore transactions fail when the client is offline [43]. "Queued: will upload when online" is therefore a local Room/WorkManager state. The run doc is created only after upload, online, in a create-if-absent transaction; if it already exists the client reattaches its listener.
- **Worker claim** is a compare-and-set transaction: `queued`, or `running` with an expired lease, becomes `running` with `workerId`, `attempt + 1` and a lease. Any other state exits as a no-op, which absorbs duplicate task delivery.
- **Non-deterministic recompute.** GPU and optimizer results are not bit-identical across attempts, so attempts never overwrite each other: each writes under `out/{attempt}/` with `ifGenerationMatch=0`. The final transaction sets `status=succeeded` and points `outputs` at that attempt's paths only if `workerId` and `attempt` still match. A stale worker's late writes land in its own attempt folder and are never referenced; a sweeper deletes unreferenced attempt folders.
- **Expired leases.** A scheduled sweeper re-enqueues `running` runs whose lease expired and sets `failed` after max attempts.
- **Client verification.** The phone downloads the referenced outputs, verifies sha256, and stores them in the session as `cloudRefined`.
- **On-device cache.** Refinement is a pure function of its inputs, so toggling the activity chip back reuses the cached result by `localRunId`.
- **Session metadata** moves from blind `set` plus `>=` apply to a monotonic `rev` enforced by rules and a coalesced outbox (dependency on the Firebase sync topic).

### UI

- Sessions: "Refined 3D" or "Unrefined (reason)" badge; activity chip "Squat (auto)", editable, re-runs refinement.
- Review: pelvis vertical and forward traces, contact strip, residual badges (reprojection px, foot slide mm), "Camera moved: translation not reliable" label when the gyro check fails.
- Trial details: run history, output sha256 values, "Lab-grade" badge.
- Lab-grade button: consent dialog for video upload, Wi-Fi-only option, upload progress that survives process death (WorkManager plus persisted session URI), run-status listener.

### Export

TRC, MOT, BVH, GLB, rig JSON and CSV regenerated from refined q; cloud outputs (`.trc`, `.mot`, `_scaled.osim`, `grf.mot`) exported as downloaded.

### Fallbacks

- No network or cloud declined: Tier 1 only.
- Gyro check fails: drop floor and contact terms, keep root-relative refinement, label the trial.
- Missing intrinsics: estimate focal length in stage A with a field-of-view prior.
- Solve fails or residuals exceed gates: keep today's output, mark "Unrefined".
- Two phones paired: two-phone DLT stays the higher-accuracy path and is used to check Tier 1.

### Latency budget

Sourced figures are cited; everything else is an estimate to be replaced by the prototype benchmark.

| Step (10 s, 300 frames) | Budget | Basis |
|---|---|---|
| Live preview | unchanged; MediaPipe Full/Heavy 9-22 ms/frame on Pixel 4 GPU | [31]; stream sharing may add latency [38] |
| Finalize video + sha256 | < 1 s | estimate |
| Optional Heavy re-run | 6.6 s inference at 22 ms/frame on Pixel 4 GPU, plus video decode and thermal effects not measured | [31]; rest unsourced |
| Activity classification | < 0.2 s | estimate |
| KC-Refine | target <= 5 s; no basis yet | prototype gate |
| Export regeneration | < 1 s | estimate |
| **On-device total** | target "Refined" within 15 s of stop on a mid-range phone, 8 s on a flagship | targets, not measurements |
| Upload 10-20 MB | 3-20 s | estimate |
| Cloud Run instance start | ~5 s with drivers, excluding model load | [40] |
| Model load (DINOv3-H+, ViTPose-huge, detector, motion model) | unknown; likely dominant on cold start | unsourced |
| Initializer for 300 frames | unknown on L4 / RTX PRO 6000 | WHAM/GVHMR's 46 s per 1430 frames [12] includes DPVO and uses lighter backbones, so it does not transfer |
| Refinement + OpenSim IK | 10-30 s | estimate |
| **Cloud total** | target within 90 s of upload on a warm instance; cold target set after the spike | target |

## 6. Acceptance behaviors

Reference trials are recorded fixtures (video + `capture.json`) replayed through the pipeline by an instrumented test, so each check is repeatable.

1. After stopping a 10 s single-phone squat trial, Sessions lists it within 2 s, and within 15 s (mid-range test phone) shows "Refined 3D" and an activity chip reading "Squat (auto)".
2. Replaying the squat fixture, the exported `.mot` `pelvis_ty` drops and rises by at least 20 cm in each rep. The same fixture through today's pipeline shows under 5 cm.
3. Replaying a fixture of a tape-measured 4 m straight walk across the frame, `pelvis_tx` in the exported `.mot` changes by 3.6 to 4.4 m.
4. Replaying a five-rep sit-to-stand fixture, Review shows both feet in continuous contact, the foot-slide badge reads under 20 mm, and the pelvis seated height on rep 5 is within 5 cm of rep 1.
5. In airplane mode, refinement completes and the badge appears. Tapping "Lab-grade" shows "Queued: will upload when online" and no error banner; no Firestore run document exists until the phone is online and the upload finishes.
6. Tapping "Lab-grade" twice quickly, or force-closing mid-upload and reopening: upload progress resumes above 0%, exactly one run appears in the trial's history, and one result arrives.
7. Importing the same video into a second session and tapping "Lab-grade" attaches the existing run (same runId in trial details) and starts no new upload or GPU run.
8. Changing the chip from "Squat" to "Walking" re-runs refinement and shows the result within 15 s; changing it back shows the earlier result with no progress spinner.
9. With "Treadmill" selected on a walking-in-place fixture, `pelvis_tx` stays within 10 cm over 10 s, and the exported TRC heel markers show vertical-velocity periodicity at the step frequency (autocorrelation peak > 0.5).
10. Panning the phone during a take labels the trial "Camera moved: translation not reliable" and still shows joint angles.
11. With Lab-grade on and a warm worker, a 10 s trial shows a "Lab-grade" badge within 90 s of upload completing. A scripted check loads `_scaled.osim` with the OpenSim Python API, runs IK on the `.trc`, and reports marker RMS below a set threshold.
12. Signing in on a second phone with the same account shows the trial's activity, refine status and Lab-grade outputs; downloaded files have the sha256 shown in trial details.
13. Recording one take with a two-phone DLT pair and solo refinement on the hub shows a comparison card with per-DOF mean absolute difference. The target is rotational DOF averaging 6 deg or less; the measured value is reported whether or not it meets the target.

## 7. How this beats OpenCap

Claims below are about capability and engineering; accuracy parity is unproven until measured.

1. **On-device and offline.** OpenCap has no on-device result; it uploads and then needs under 2 minutes on an RTX 4090 [7]. Tier 1 targets a refined, constrained result within about 15 s with no network, and video stays on the phone unless the user opts in.
2. **Fewer unknowns.** Gravity, gyro-verified static camera, Camera2 intrinsics, height and mass are measured; OpenCap estimates extrinsics, assumes a static camera and uses an iOS intrinsics database [7].
3. **Android plus two-phone.** OpenCap capture is iOS only [7]. KineticCap runs on Android and can use a paired second phone as a reference for the monocular path.
4. **Shippable licences.** OpenCap Monocular is PolyForm Noncommercial on SMPL [1][8]. Tier 1 uses MediaPipe (Apache) [47], Ceres (BSD) [35] and OpenSim/opencap-core models (Apache) [9][32]; the cloud tier is restricted to commercially usable components after legal review.
5. **Activity classification without a GPU LLM server.** OpenCap posts the video to a VideoLLaMA3 service whose code default is a raw-IP HTTP endpoint [5]. KineticCap classifies on the phone from keypoints, shows an editable chip, and re-runs from a cache.
6. **Idempotent processing.** Content-addressed uploads, user-level run cache, lease-based claims, attempt-scoped outputs and sha256 verification make retries, double taps and redelivery converge on one result. Nothing comparable is documented for OpenCap (unsourced either way).
7. **Same published targets.** OpenCap's 4.8 deg, 3.4 cm and 4.9 cm drift [7] become explicit validation gates in `04-validation-benchmark.md`.

## 8. Risks and open questions

Risks:

- **Tier 1 accuracy is unproven.** OpenCap's numbers rest on WHAM + ViTPose initialization and SMPL mesh markers [7]. MediaPipe's 36-45 mm is per-keypoint error on yoga data [31], not joint-angle error.
- **On-device solve cost and stability** are unbenchmarked (about 10k variables, thermal throttling after capture). APK size grows with Ceres, Abseil and Eigen [35].
- **Licence provenance.** H36M-trained lifters need retraining [27]. GEM-X needs a detector swap and review of DINOv3 and SAM terms [19][21][22]; the NVIDIA Open Model License requires a NOTICE file, terminates on guardrail bypass and can be updated by NVIDIA, so pin the accepted version [20]. The shipped RTMPose body7 weights already carry a provenance risk (`07-pose-models.md`). MarkerAugmenter training-data provenance is unchecked.
- **GEM-X maturity and hardware.** Released Oct 2026, validated on Ampere only [17][18]; jitter about twice GVHMR's [12][18]. Cloud Run L4 fit and latency are unknown; RTX PRO 6000 needs at least 20 vCPU / 80 GiB [40].
- **Marker-set mismatch.** Skeleton-FK markers differ from OpenCap's SMPL surface markers; downstream tools may expect OpenCap conventions. MarkerAugmenter is the mitigation.
- **Video recording cost.** Stream sharing adds latency and battery drain [38]; some devices may refuse all three use cases (`08-session-video.md`).
- **Intrinsics** may be missing or wrong; bad K degrades reprojection and translation.
- **Activity misclassification** selects wrong weights; a flat-floor term on stairs corrupts results.
- **Privacy.** Uploading identifiable video (often patients) needs consent, retention rules and Play Data-safety disclosures.
- **Sync layer bugs** (blind set, `>=` apply, outbox not partitioned by uid) must be fixed first or run docs inherit them.

Open questions:

- Is KineticCap distributed commercially? If strictly non-commercial research, WHAM or GVHMR could be used in the cloud.
- Which validation data is licensed for our use: OpenCap's dataset, our own two-phone DLT captures, or a lab partner?
- Minimum device tier for on-device refinement; should older devices "refine later on charger"?
- Ship the cloud tier in v1, or Tier 1 only until kinetics is ready?
- GEM-X (detector replaced) vs SAM 3D Body + our temporal refinement on Cloud Run: VRAM fit, cold and warm latency for a 10 s 1080p clip. Needs a spike.
- Skeleton-only markers everywhere, or a permissive mesh (MHR, Anny native topology) for vertex markers in the cloud?
- Video retention period; deleting cloud runs with tombstones that remove Storage objects.
- More activity classes (jump, lunge) and who tunes their weights without force plates.
- Is `LENS_INTRINSIC_CALIBRATION` available on enough target devices?

## 9. Verification notes

Claims from the research that the skeptic refuted or could not support, and how this file treats them:

- **"10 + 75 iterations, so a phone can solve it": refuted.** Each iteration is an LBFGS step with strong Wolfe line search and up to 20 inner iterations, plus an Adam loop [4]. Removed; replaced with a prototype benchmark gate.
- **"Most of OpenCap's gain comes from refinement, so refinement on MediaPipe can approach it": refuted.** CV+IK is WHAM + IK [7]; the gain is refinement on a world-grounded initializer. Parity is now stated as a target to measure.
- **"Regression-only CV+IK baseline": corrected** to WHAM SMPL prediction fed to IK [7].
- **GEM-X "comparable to GVHMR and better than WHAM": unsupported.** The fair comparison is against GVHMR with GT gyro [12]; GEM-X is worse on 3 of 4 metrics and has about twice the jitter. Corrected in section 3.
- **GEM-X licence-clean apart from DINOv3/ViTPose: refuted.** Default YOLOX-X detector trained on Human-Art (non-commercial) [19][21]; SAM 3D Body code under SAM License [17]; DINOv3 License [22]. Now "conditional".
- **GEM-X on Cloud Run L4 "plausible": unsupported.** Model card lists Ampere only [18]. Now an open question.
- **Cloud cold start ~5 s: refuted as an end-to-end figure.** It excludes model load [40]. Budget corrected.
- **Cloud latency extrapolated from WHAM/GVHMR 46 s: unsupported.** Different, lighter stack, includes DPVO [12]. Marked unknown.
- **SOMA "NVIDIA-owned or permissive": unsupported.** SOMA-X README acknowledges SMPL-Body use [23]. Flagged.
- **MediaPipe evaluation "fitness": corrected** to yoga domain [31].
- **Treadmill set: corrected.** Keeps `flat_floor` 50; "other" has no flat-floor key [2].
- **MotionAGFormer per-variant numbers: re-checked.** XS 45.1, S 42.5, B 38.4 mm on H36M and 16.2 mm on MPI-INF-3DHP are for B, not L [26]. The L variant figure was dropped.
- **MotionBERT 97.2% NTU60 and 162/61 MB checkpoints: re-checked and confirmed** in the README [28].
- **Anny "smplx" topology non-commercial: re-checked and confirmed** [36].
- **TRAM and TokenHMR accuracy and latency: not re-verified.** Numbers dropped from the table.
- **Design problems fixed:** attempt-scoped outputs with generation preconditions instead of "identical overwrite" [44]; worker re-hashes content-addressed video; offline queue is local because transactions fail offline [43]; rev enforced in Security Rules; run cache keyed at user level; Cloud Tasks with explicit dispatch deadline [42] or Cloud Run jobs [41] instead of Eventarc push and the inapplicable "Cloud Functions 24 h retry" figure; unobservable acceptance checks replaced with scripted ones (OpenSim API IK check, TRC periodicity check, replayed fixtures).
- **Missed options added:** OpenCap MarkerAugmenter and CameraIntrinsics [9]; AddBiomechanics / nimblephysics [45]; NLF and 4D-Humans listed as rejected [46].
- **RTMPose weights provenance:** the research called RTMPose Play-usable without checking weights; now deferred to `07-pose-models.md`, which flags body7 provenance.

## Sources

1. OpenCap Monocular repository and README. https://github.com/utahmobl/opencap-monocular ; https://raw.githubusercontent.com/utahmobl/opencap-monocular/HEAD/README.md
2. OpenCap Monocular `params/parameters.yaml`. https://raw.githubusercontent.com/utahmobl/opencap-monocular/HEAD/params/parameters.yaml
3. OpenCap Monocular `optimization.py`. https://raw.githubusercontent.com/utahmobl/opencap-monocular/HEAD/optimization.py
4. OpenCap Monocular `utils/optimization_formulations.py`. https://raw.githubusercontent.com/utahmobl/opencap-monocular/HEAD/utils/optimization_formulations.py
5. OpenCap Monocular `utils/utils_activity_classification.py`. https://raw.githubusercontent.com/utahmobl/opencap-monocular/HEAD/utils/utils_activity_classification.py
6. VideoLLaMA3_api repository. https://github.com/utahmobl/VideoLLaMA3_api
7. OpenCap Monocular paper, arXiv 2603.24733v1. https://arxiv.org/html/2603.24733v1
8. SMPL model licence. https://smpl.is.tue.mpg.de/modellicense.html
9. opencap-core (README, LICENSE Apache-2.0, MarkerAugmenter/, utilsAugmenter.py, CameraIntrinsics/, main_calcIntrinsics.py). https://github.com/stanfordnmbl/opencap-core
10. WHAM repository. https://github.com/yohanshin/WHAM
11. WHAM paper. https://arxiv.org/html/2312.07531
12. GVHMR paper (WHAM and GVHMR comparison tables, runtimes). https://arxiv.org/html/2409.06662
13. GVHMR LICENSE. https://raw.githubusercontent.com/zju3dv/GVHMR/main/LICENSE
14. TRAM repository. https://github.com/yufu-wang/tram
15. TRAM paper. https://arxiv.org/html/2403.17346
16. TokenHMR LICENSE. https://raw.githubusercontent.com/saidwivedi/TokenHMR/main/LICENSE
17. GEM-X README (licence, metrics, news, attributions). https://raw.githubusercontent.com/NVlabs/GEM-X/main/README.md
18. GEM-X model card. https://huggingface.co/nvidia/GEM-X
19. GEM-X pretrained models (YOLOX-X Human-Art detector). https://raw.githubusercontent.com/NVlabs/GEM-X/main/docs/PRETRAINED_MODELS.md
20. NVIDIA Open Model License. https://www.nvidia.com/en-us/agreements/enterprise-software/nvidia-open-model-license/
21. Human-Art README (non-commercial). https://raw.githubusercontent.com/IDEA-Research/HumanArt/main/README.md
22. DINOv3 License. https://raw.githubusercontent.com/facebookresearch/dinov3/main/LICENSE.md
23. SOMA-X README. https://raw.githubusercontent.com/NVlabs/SOMA-X/main/README.md
24. SAM 3D Body README and LICENSE. https://raw.githubusercontent.com/facebookresearch/sam-3d-body/main/README.md ; https://raw.githubusercontent.com/facebookresearch/sam-3d-body/main/LICENSE
25. MHR repository (Apache-2.0). https://github.com/facebookresearch/MHR
26. MotionAGFormer repository and paper. https://github.com/TaatiTeam/MotionAGFormer ; https://arxiv.org/abs/2310.16288 ; https://arxiv.org/html/2310.16288
27. Human3.6M EULA. http://vision.imar.ro/human3.6m/eula.php
28. MotionBERT repository and README. https://github.com/Walter0807/MotionBERT
29. mmpose RTMPose3D README. https://raw.githubusercontent.com/open-mmlab/mmpose/dev-1.x/projects/rtmpose3d/README.md
30. RTMPose paper. https://arxiv.org/abs/2303.07399
31. BlazePose GHUM Holistic paper (MediaPipe 3D accuracy and latency). https://arxiv.org/html/2206.11678
32. OpenSim LICENSE. https://raw.githubusercontent.com/opensim-org/opensim-core/main/LICENSE.txt
33. opencap-processing. https://github.com/stanfordnmbl/opencap-processing
34. Sports2D. https://github.com/davidpagnon/Sports2D
35. Ceres Solver LICENSE and installation docs. https://raw.githubusercontent.com/ceres-solver/ceres-solver/master/LICENSE ; https://raw.githubusercontent.com/ceres-solver/ceres-solver/master/docs/source/installation.rst
36. Anny README. https://github.com/naver/anny
37. Firebase AI Logic, analyze video. https://firebase.google.com/docs/ai-logic/analyze-video
38. CameraX architecture (use-case combinations, stream sharing). https://developer.android.com/media/camera/camerax/architecture
39. Cloud Storage for Firebase, Android upload files (resumable sessions). https://firebase.google.com/docs/storage/android/upload-files
40. Cloud Run GPU for services. https://docs.cloud.google.com/run/docs/configuring/services/gpu
41. Cloud Run GPU for jobs. https://docs.cloud.google.com/run/docs/configuring/jobs/gpu
42. Cloud Tasks REST reference, `dispatchDeadline`. https://cloud.google.com/tasks/docs/reference/rest/v2/projects.locations.queues.tasks
43. Firestore transactions ("Transactions will fail when the client is offline"). https://firebase.google.com/docs/firestore/manage-data/transactions
44. Cloud Storage request preconditions (generation-match 0). https://docs.cloud.google.com/storage/docs/request-preconditions
45. AddBiomechanics and nimblephysics. https://github.com/keenon/AddBiomechanics ; https://github.com/keenon/nimblephysics
46. NLF and 4D-Humans. https://github.com/isarandi/nlf ; https://github.com/shubham-goel/4D-Humans
47. MediaPipe repository. https://github.com/google-ai-edge/mediapipe
