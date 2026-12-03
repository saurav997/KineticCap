# Kinetics: ground reaction and muscle forces

Status: research, not built. Date: 2026-12-03. Part of the OpenCap parity research (see README.md in this folder).

Scope: ground reaction force (GRF) and centre of pressure (COP), net joint moments including the knee adduction moment (KAM), and muscle forces, activations and medial knee contact force (MCF). It covers what OpenCap computes, what KineticCap lacks, the options for building it, and an end-to-end design with an on-device tier and an optional cloud tier on Google Cloud.

## 1. What OpenCap does

**Muscle-driven tracking simulation (two-camera OpenCap).** OpenCap estimates kinetics offline with `opencap-processing`. The model has 80 lower-limb muscles, 13 ideal torque motors for the lumbar, shoulder and elbow joints, and six foot-ground contact spheres per foot [1]. The contacts are `SmoothSphereHalfSpaceForce`, a smooth Hunt-Crossley element [6]. The simulation outputs muscle forces, activations, net joint moments, resultant and per-sphere GRF, KAM and MCF as `.mot` files plus `optimaltrajectories.npy` [2]. Torque-driven models (2023-07-03) and contact on one side only (2023-06-28) were added later [4].

How it solves: CasADi direct collocation, solved by IPOPT with a limited-memory Hessian, adaptive mu, `max_iter` 5000 and tolerance 10^-3 [6][5]. The mesh density is 100 nodes per second, or 50 for some activities [5]. Pre-tuned settings exist for walking, running, squats, sit-to-stand and drop jump [5]. `example_kinetics.py` recommends simulating trials shorter than 2 s [3]. The README calls tuning the problem "a tedious task with no guarantee of success" [2]. The AD-enabled model is an external function compiled from each subject's scaled model (`<model>_scaled_adjusted_contacts.osim`), and the build step downloads opensimAD binaries from SourceForge at run time [6].

**KAM and MCF.** `computeJointLoading.py` computes KAM from inverse dynamics or joint reaction loads, and computes MCF as Fy/2 + KAM/d with an intercondylar distance d = 0.04 m (citing Lerner 2015). `computeMCF` takes activations or muscle forces and runs OpenSim JointReaction, so MCF needs a muscle solution [7].

**Hybrid ML plus simulation (Miller et al.).** `utahmobl/opencap-processing-grf` predicts GRF with GaitDynamics, predicts COP with a small autoregressive MLP, and runs a torque-driven simulation that tracks the kinematics, GRF and COP while encouraging dynamic consistency [8][10]. Before GaitDynamics, the pipeline runs `FootContactOptimizer` and re-runs OpenSim IK, and it obtains GRF from the Hugging Face Space `alanttan/GaitDynamics` (`/enhanced_predict`) through `gradio_client` rather than from a local model [12][13]. The COP model (`cop_mlp_ar.pt`, 86,758 bytes) is a two-hidden-layer MLP whose inputs are heel and toe marker trajectories from a TRC (`r_calc`, `r_toe`, `L_calc`, `L_toe`) plus stance percent from a 10 N GRF threshold. Its hidden width and history length are read from the checkpoint, not fixed in code [11].

**GaitDynamics.** A diffusion model (`GaitDynamicsDiffusion.pt`, 143,259,205 bytes) and a force refinement transformer (`GaitDynamicsRefinement.pt`, 8,395,671 bytes), MIT licensed [14]. The reference code resamples to 100 Hz, works on 150-frame (1.5 s) windows stepped by 150 frames (no overlap), and freezes the mtp and wrist DOFs [15]. Its input preparation parses the subject's scaled `.osim` with nimblephysics for forward kinematics and COP de-normalisation, and it also needs height, weight, treadmill speed and heading alignment [15].

**OpenCap Monocular.** Uses WHAM, SMPL, ViTPose and Video-LLaMA3 for activity classification. Walking dynamics come from GaitDynamics plus a tracking simulation, and sit-to-stand from a muscle-driven simulation [18].

**Accuracy (all against lab force plates and marker mocap).**

| Pipeline | Activities | Reported accuracy | Source |
|---|---|---|---|
| Two-camera, muscle-driven simulation | walk, squat, STS, drop jump; 10 subjects | GRF MAE 6.2% BW averaged over directions (vertical 11.4, AP 3.5, ML 3.8% BW); joint moments 1.2% BW·ht; early-stance peak KAM r² 0.80, MAE 0.30% BW·ht; STS peak knee extension moment r² 0.65, MAE 5.5 Nm (0.47% BW·ht). No MCF MAE is reported. | [1] |
| Hybrid ML plus simulation (Miller) | walking; 10 subjects | ML and hybrid cut vertical GRF error by 40-44% versus simulation; hybrid improves joint moments by 29-45% and joint contact force by 12-13% versus simulation-only or ML-only, with the largest gains in peak MCF (49%) and KAM impulse (30%). | [8] |
| GaitDynamics with lab mocap kinematics | mostly gait | vertical / AP / ML GRF MAE 3.2 / 1.2 / 0.7% BW, peak vertical 3.6% BW; osteoarthritis 3.8 / 1.6 / 0.9% BW; one post-stroke subject 10.1% BW vertical | [16] |
| Monocular plus GaitDynamics | walking, STS | walking vertical GRF 9.7% BW versus 13.6% for CV+IK; first-peak KAM 0.36% BW·ht versus 0.41% for two-camera OpenCap; STS knee extension moment MAE 5.8 Nm, r² 0.64 | [18] |

**Latency.** PLOS reports 35 minutes on a single server for a single squat trial, and 31 h for 100 subjects on a 32-thread CPU with kinetics parallelised [1]. GaitDynamics generates a 1.5 s trial in under 1 s on an RTX 3050 laptop GPU [16]. Monocular kinematics take under 2 minutes per 10 s video on an RTX 4090, and dynamics run afterwards [18]. The Miller timings for the simulation, ML and hybrid arms are in the preprint full text, which could not be fetched; see section 9.

**Product shape.** Kinetics are not a button in the OpenCap web app. Users run the Python code themselves, and the OpenSimAD build needs CMake and a C++ compiler [2].

## 2. What KineticCap does today (with path:line refs)

KineticCap has no kinetics. No GRF, COP, inverse dynamics, KAM, MCF, muscle model or simulation exists in `app/` or `backend/` (a search for GRF, GroundReaction, InverseDynamics and jointMoment finds nothing). What exists that kinetics would build on:

- Subject mass and height: `CalibrationProfile.subjectHeightCm = 175f`, `subjectMassKg = 72f` (`app/src/main/java/com/kineticcap/mocap/domain/model/PoseModels.kt:148-149`).
- Mass also drives marker placement: the augmenter clamps mass to 30-180 kg, computes BMI and a `breadthScale` from it (`app/src/main/java/com/kineticcap/mocap/biomechanics/OpenCapMarkerAugmenter43.kt:28-32`). Changing mass therefore changes markers, not only force scaling.
- A per-frame whole-body centre of mass from Winter (2009) segment weights (`app/src/main/java/com/kineticcap/mocap/biomechanics/JointAngleCalculator.kt:281`, `:315`, `:362`). It is the one quantity that allows a top-down total-GRF estimate.
- `JointAngles` are geometric angles from landmarks, not scaled-model OpenSim IK. They have pelvis translation and rotation, hip, knee, ankle dorsiflexion, trunk, shoulder and elbow, but no subtalar or mtp angle and no kinetic fields (`PoseModels.kt:102-132`).
- On the ONNX RTMPose-m path, heel and toe landmarks are synthesised from the ankle with fixed offsets at 0.75x confidence (`app/src/main/java/com/kineticcap/mocap/ml/OnnxRtmPoseEngine.kt:705-714`). Foot motion on that path is not measured.
- The MOT exporter writes OpenSim coordinate names (`app/src/main/java/com/kineticcap/mocap/export/MotExporter.kt`).
- ONNX Runtime Android is already a dependency (`app/build.gradle.kts:126`, `onnxruntime-android:1.32.0`).
- Backend: the only OpenSim hook is an optional `opensim-cmd` IK call (`backend/opencap_pipeline.py:378-399`). Routes are `/health`, `process-monocular`, `triangulate-dlt` and `sync-streams` (`backend/server.py:79-97`). No inverse dynamics, no simulation.
- Sync: `SessionSyncRecord` carries metadata only and has no kinetics fields (`app/src/main/java/com/kineticcap/mocap/data/sync/SyncModels.kt:10-25`).
- Rules: Firestore and Storage allow the signed-in owner to read and write anything under `users/{uid}` (`firebase/firestore.rules:4-5`, `firebase/storage.rules:4-5`). Server-owned job and result fields cannot be protected today.

## 3. Options compared

| Option | Runs where | Code license | Weights license | Play Store usable | Accuracy | Latency | Maturity |
|---|---|---|---|---|---|---|---|
| A. OpenSimAD muscle-driven tracking (opencap-processing) | Cloud | Apache-2.0 [9]; CasADi LGPL-3.0 [31]; IPOPT EPL-2.0 [32]; opensimAD SourceForge binaries: license not checked | None (OpenSim models in Apache repos) | Yes, server-side only | GRF 6.2% BW (vertical 11.4), moments 1.2% BW·ht, KAM MAE 0.30% BW·ht [1]. Only path to muscle forces, activations and MCF | 35 min for a squat trial on a server [1]; plus per-subject external-function compile (unmeasured) | Published, 10 subjects; convergence not guaranteed [2] |
| B. Hybrid: GaitDynamics GRF + COP MLP + torque-driven tracking (opencap-processing-grf) | Cloud (ML part could move on-device) | Apache-2.0 [10]; GaitDynamics MIT [14]; CasADi/IPOPT as above | GaitDynamics MIT; `cop_mlp_ar.pt` in Apache repo; trained on AddBiomechanics CC BY 4.0 [20] | Yes; simulation server-side | Walking only: vertical GRF error 40-44% lower than simulation; moments 29-45% better; peak MCF 49% and KAM impulse 30% better [8] | Not verified (section 9) | IEEE TBME 2026 [8]; 10 healthy adults, walking |
| C. On-device GaitDynamics refinement transformer + COP MLP (ONNX Runtime) + inverse dynamics | On-device | MIT + Apache-2.0; our Kotlin ID | MIT (8.4 MB) + Apache | Yes, with attribution | Mocap kinematics: 3.2% BW vertical [16]. With KineticCap kinematics: unmeasured | Phone: unmeasured. ~2.1M parameters, ~0.63 GFLOP per window plus attention (arithmetic from the architecture) | Model published [17]; ONNX export not attempted |
| D. GaitDynamics diffusion (inpainting of missing DOFs) | Cloud, or on-device via asset pack | MIT | MIT (143 MB) | Yes on licence; size is the obstacle | Inpainting adds 0.0-1.9% BW error versus 3.8-20.0% BW for median filling [16] | <1 s per 1.5 s trial on RTX 3050 [16]; phone unsourced | Published |
| E. Physics only: top-down Newton (total GRF = m(a_COM − g)) + Smooth Transition Assumption (STA) for double support + bottom-up ID | On-device | Our code; method from Ren, Jones and Howard 2008 [25] | None | Yes | With lab mocap: "reasonably good" sagittal GRF and moment, worse in other planes; sensitive to segment parameters; best filter cutoff 4.5 Hz [25]. Smartphone video: unsourced | Milliseconds (estimate) | Published method, no implementation |
| F. Server-side OpenSim Static Optimization or MocoInverse + JointReaction on phone GRF/COP ("muscle-lite") | Cloud | Apache-2.0 (opensim-core, Moco inside it) [23] | None | Yes, server-side | Unsourced for OpenCap-style data | Unsourced; MocoInverse prescribes kinematics, so it avoids a tracking solve | Mature library |
| G. OpenSim Inverse Dynamics + `computeKAM` in the cloud | Cloud | Apache-2.0 [7][37] | None | Yes | Reference implementation for checking our ID | Seconds of CPU (estimate) | Mature |
| H. Pinocchio RNEA via the NDK for on-device ID | On-device | BSD-2-Clause [33] | None | Yes | Exact rigid-body ID for a given model | Microseconds per frame class (estimate) | Mature |
| I. OpenCap Monocular kinetics | Cloud | PolyForm Noncommercial 1.0.0 [19] | WHAM and SMPL; SMPL is non-commercial | No | Walking vertical GRF 9.7% BW [18] | Kinematics <2 min per 10 s on RTX 4090 [18] | arXiv 2026, public app |
| J. AddBiomechanics engine and dataset | Offline | GPL-3.0 with a clause requiring public sharing of processed data [21] | Dataset CC BY 4.0 [20] | Engine: no for private user data. Dataset: yes, with attribution | Engine needs measured GRF, so it cannot estimate it | n/a | Production research service |
| K. ForcePose (multi-view pose to GRF transformer) | Either | MIT [34] | Not checked | Code yes; weights unknown | On OpenCap-like data: unknown | Unknown | 2022 research |
| L. MonoMSK, GroundLinkNet | Either | MonoMSK: no code found; GroundLink: not confirmed | SMPL / SMPL-X inputs | No | MonoMSK unitless MAE (GRF 0.0351) [35]; GroundLinkNet [36] | Not reported | Research |

Notes:

- **A** is the only open path to muscle forces, activations and MCF from a tracking solve. It cannot run on a phone: CasADi/IPOPT plus a compiled per-subject external function, and desktop solve times measured in tens of minutes [1][6]. The opensimAD binaries are fetched from SourceForge at run time [6]. A commercial service must vendor and pin them after checking their licence.
- **B** is the most accurate published option for walking [8]. Its published inputs are OpenCap IK from two scaled models, foot-contact refinement, and the Hugging Face Space endpoint [12][13]. Whether `/enhanced_predict` equals the local refinement-only path in `gait_dynamics.py` is not verified. We should not call that Space in production; we should run the MIT weights ourselves.
- **C** is small enough for a phone, but its input contract is larger than "23 coordinates at 100 Hz". It needs model offsets from the scaled `.osim` (nimblephysics, which has no Android build), 6D rotations of the 3D joints, height, weight, treadmill speed, heading alignment, and at least `window_len + 2` frames (Miller pads short trials to 1.51 s) [15][13]. All of that must be ported to Kotlin or C++.
- **D**: median filling of a missing DOF raises GRF error by 10.7 (trunk), 7.8 (pelvis), 20.0 (hip), 10.0 (knee) and 3.8% (ankle) BW in the preprint [16]. Inpainting needs the 143 MB model, so it belongs in the cloud or a Play Asset Delivery pack.
- **E**: STA solves the double-support split in gait [25]. It does not determine the left/right split in squats or sit-to-stand, where both feet carry load at once, and chair or hand contact breaks the assumption that the feet carry all external force. For those activities, show total GRF only.
- **F** and **G** were missed by the first research pass. F could provide walking muscle forces and MCF through the same `computeMCF` routine OpenCap uses [7] without a 2 s-window tracking solve; its runtime must be measured. G is a cheap oracle for validating our on-device ID.
- **H** reduces the risk of sign and frame bugs in KAM compared with hand-written Newton-Euler.
- GaitDynamics training data is predominantly walking and running but includes squat, hopping and idling [16]; AddBiomechanics lists nine activity types [20]. Non-gait coverage is thin and its accuracy unreported, not absent.
- `opensim-org/opensim-moco` is archived [24]. Moco now lives in `opensim-core` under `OpenSim/Moco/` [23].

## 4. Recommendation (on-device / GCP cloud / hybrid) and why

**Hybrid, in two tiers, with every result labelled by its source.**

**Tier 1, on-device, offline, free.** For walking and running: the GaitDynamics refinement transformer and the COP MLP, exported to ONNX and run in the ONNX Runtime the app already ships, feed an inverse dynamics pass (Kotlin, or Pinocchio through the NDK) that yields per-foot GRF/COP, net hip, knee and ankle moments and KAM. For every activity: a physics estimate of total GRF from m(a_COM − g), split per foot with STA only in gait, shown alongside the ML result as a dynamic-consistency score.

**Tier 2, opt-in cloud on GCP.** Walking: the Miller hybrid tracking simulation, fed with the phone's GRF/COP. Squat, sit-to-stand, drop jump, and any request for muscle forces or activations: the OpenSimAD muscle-driven pipeline. A cheaper "muscle-lite" path (option F) is evaluated before committing to A for walking muscle forces. Only kinematics (`.mot`) and subject parameters leave the phone; frames and video never do.

Why:

- GRF quality is cheap, simulation is not. The ML GRF arm matches the hybrid on vertical GRF and beats simulation by 40-44% [8], and Monocular plus GaitDynamics beat two-camera CV+IK on vertical GRF (9.7 versus 13.6% BW) [18]. That part is an 8.4 MB model [14]. The optimal-control solve needs CasADi/IPOPT plus a per-subject compiled function and tens of minutes on a desktop [1][6], with no Android build.
- The hybrid's gain on joint moments (29% lower error than simulation-only, 45% lower than ML-only, per the [bioRxiv preprint abstract](https://www.biorxiv.org/content/10.64898/2025.12.19.695562v1)), and on peak MCF (49%) and KAM impulse (30%) against simulation- or ML-only with no per-comparator split in the TBME abstract [8], justifies a cloud tier for users who want it. Muscle forces and MCF need a muscle model, which only the cloud tier provides.
- Licences: every runtime code component is Apache-2.0, MIT, BSD, LGPL or EPL. The training data is CC BY 4.0 as an aggregate [20], but the terms of its 15 source studies are unverified (section 8, licence hygiene), so the GaitDynamics weights Tier 1 ships in the APK need legal review before release. We exclude opencap-monocular (PolyForm NC) [19], SMPL-based models, and the AddBiomechanics engine (data-sharing clause) [21].

**Hard prerequisite.** Tier 1 rests on kinematics this app does not yet produce: scaled-model OpenSim-compatible IK with subtalar, calibrated pelvis translation, and measured foot keypoints. Until those exist (kinematics topic), Tier 1 must refuse or downgrade. Kinetics must be refused for sessions whose pose model synthesises the feet (`OnnxRtmPoseEngine.kt:705-714`).

## 5. End-to-end design

### 5.1 Capture

- No new capture UI. Kinetics require body mass and height in Setup; the Kinetics card shows "Kinetics need your body mass" until they are set.
- Add a trial flag `overground | treadmill` plus treadmill speed, which GaitDynamics takes as input [15].
- Record the pose model id and its foot-keypoint capability in the session. Sessions without measured foot keypoints get physics-only total GRF and no KAM.

### 5.2 On-device compute (Tier 1)

New package `biomechanics/kinetics/`:

1. `KinematicsCanonicalizer`: resample to 100 Hz (linear, as the reference does [15]), build the GaitDynamics coordinate table from the scaled-model IK (mtp = 0, since it is frozen [15]), and serialise canonical `.mot` bytes (fixed column order, fixed `%.6f`, LF endings). `kinHash = sha256(bytes)`. Pad trials shorter than 152 frames the way Miller's `make_long_ik` does [13], or refuse.
2. `GaitInputBuilder`: Kotlin port of `load_addb` input preparation: model offsets from the scaled model, forward kinematics, 6D joint rotations, heading alignment, MinMax scaler constants exported from the checkpoint [15].
3. Activity gate: walk/run goes to the ML path; anything else goes to physics only.
4. `GaitDynamicsRefiner`: ONNX session, 150-frame windows. The reference steps by 150 with no overlap [15]; a 75-frame stride with blending is a design option to test, not the reference behaviour.
5. `CopPredictor`: ONNX MLP on heel and toe trajectories and stance percent [11].
6. `InverseDynamics`: bottom-up Newton-Euler over the scaled segment tree with de Leva/Winter inertia, or Pinocchio RNEA [33]. GRF applied at the COP. Outputs hip, knee and ankle moments in N·m and %BW·ht, and KAM first peak, second peak and impulse.
7. `PhysicsGrfEstimator`: total GRF = m(a_COM − g) after a 4.5 Hz low-pass (the best cutoff in [25]); per-foot split by STA in gait only.
8. `ConsistencyScorer`: |Σ ML GRF − Newton GRF| in %BW over stance.

Runs on `Dispatchers.Default` after Save. Result key: `kKey = sha256(kinHash | massKg | heightCm | poseModelId | engineVersion | modelSha)`.

### 5.3 Cloud compute (Tier 2, GCP)

- **Image** (`backend/kinetics_job/`, Linux): Python, OpenSim conda, CasADi, IPOPT/MUMPS, `opencap-processing` and `opencap-processing-grf` pinned to commit SHAs, opensimAD binaries vendored into the image (not downloaded per job), GaitDynamics weights pinned by SHA-256. Entry point `run_job.py --job-id`.
- **Pipelines**: `hybrid-walk` (torque-driven tracking of kinematics plus phone GRF/COP), `muscle` (OpenSimAD, windows of 2 s or less [3], or one squat or sit-to-stand repetition), `muscle-lite` (option F, pending a benchmark), `id-check` (option G).
- **External functions are per scaled subject model** [6]. Cache them in GCS at `cache/extfn/{sha256(scaled .osim | contact side | treadmill flag)}/`, so a subject's second job skips the compile. Compile time is part of the first job's budget (unmeasured).
- **Resources**: Cloud Run job, 2 vCPU / 4 GiB, task timeout 3 h per job (the starting value in [15](15-gcp-compute.md) §5.5, tightened after measurement), `maxRetries = 0` so the sweeper owns retries (README D8), lease length equal to the timeout plus margin. Any runtime target (§5.8) must stay strictly below the task timeout.
- **Cost** at list prices of $0.000018 per vCPU-s and $0.000002 per GiB-s [26]: a 35 min run at 2 vCPU / 4 GiB is 2,100 s × (2 × 0.000018 + 4 × 0.000002) ≈ $0.092. The jobs free tier (240,000 vCPU-s and 450,000 GiB-s per month [26]) covers about 53 such runs, bound by memory, and is shared across the billing account. Delayed jobs get a larger free tier and dynamic pricing [26].

### 5.4 Storage in Firebase and GCS

Firestore:

- `users/{uid}/sessions/{trialId}` gains `kineticsSummary {kKey, source, peakVgrfBwR, peakVgrfBwL, kamPeak1BwHtR, kamPeak1BwHtL, consistencyBw, engineVersion, computedAtMs}`. Last-writer-wins on `updatedAt`, as today.
- Kinetics uses the shared job backbone (README D6): client create-only `users/{uid}/jobRequests/{jobId} {type: 'kinetics', trialId, pipeline, kinHash, paramsHash, inputPaths[], createdAt, cancelRequested?, retryNonce?}` and server-only `users/{uid}/jobs/{jobId} {type: 'kinetics', status, attempt, owner, leaseUntil, quotaCharged, createdAt, updatedAt, outputs[{path, sha256, bytes}], summary, error}`.
- `users/{uid}/quota/{yyyymmdd} {count}` written only by the server.

Cloud Storage:

- `users/{uid}/trials/{trialId}/inputs/{kinHash}.mot` and `inputs/{jobId}.grf.mot` (content-addressed, ≤ 2 MB, text only).
- `users/{uid}/trials/{trialId}/kinetics/{jobId}/` outputs (kinetics `.mot`, GRF `.mot`, activations, KAM, MCF, `summary.json`). Never frames or video.

Rules (replacing the current wildcard owner write):

- `jobRequests`: the client may `create` with `type == 'kinetics'` and no server fields; afterwards it may change only `cancelRequested` and `retryNonce` (README D6). `jobs`: client read-only; status, outputs, summary, lease and quota fields are written only by the server. Clients never delete either doc (README D5, D18).
- Storage `inputs/`: `allow create: if resource == null` with size and content-type limits and no update rule, using granular operations [30]. `kinetics/`: client read-only.
- App Check enforced on Firestore, Storage and Functions.

On-device: the session JSON gains `kinetics: Map<kKey, KineticsResult>` and `cloudKinetics: Map<jobId, CloudKineticsResult>`, each with `schemaVersion` and `source` (`device-ml`, `device-physics`, `cloud-hybrid`, `cloud-muscle`).

### 5.5 Idempotence

Every artifact is keyed by its content:

- **On-device result.** Before computing, the engine looks up `kinetics[kKey]`. A hit does no work, so reopening or re-saving an unchanged session never recomputes. This does not depend on bit-identical floating point: the cache hit is what makes it idempotent. Cross-device comparisons use a tolerance, and `engineVersion` and `modelSha` in `kKey` make an engine upgrade a new key rather than a silent overwrite.
- **Job id.** `jobId = sha256(uid | trialId | kinHash | pipeline | paramsHash)[0:32]`. A double tap or an outbox retry (new outbox kind `KINETICS_JOB_REQUEST`, payload `jobId`) maps to the same id. The client creates the `jobRequests/{jobId}` doc in a transaction that succeeds only if the doc is absent. A user Retry sets `retryNonce` on the same `jobId`; new settings give a new `jobId` (README D8).
- **Uploads.** The Firebase Android SDK does not expose GCS `ifGenerationMatch` [29]. Instead, the rule allows create only when the object is absent [30], the client stores `sha256` in custom metadata, and on permission-denied it reads the existing object's metadata and treats a matching hash as success.
- **Trigger.** Firestore events are delivered at least once and unordered [27]. On `jobRequests/{jobId}` create, the dispatcher runs one transaction on `jobs/{jobId}`: if `quotaCharged` is already true, it exits; otherwise it creates the job doc as `queued`, increments the daily quota counter and sets `quotaCharged = true`, and only then starts the job. A redelivered event finds the flag set and does nothing, so the quota is charged exactly once.
- **Dispatch.** Eventarc -> Workflows -> Cloud Run jobs connector, with a 2nd-gen Firestore function as fallback (README D7, [15](15-gcp-compute.md) §5.1). No Cloud Tasks: an HTTP task's dispatch deadline is at most 30 min, shorter than a kinetics run (README D7). A duplicate dispatch is harmless because the worker lease is the de-duplication. Cloud Run `maxRetries = 0`; the sweeper re-queues expired leases, up to 3 attempts, and is the only retry path (README D8).
- **Worker.** A lease-claim transaction moves `queued` (or `running` with an expired lease) to `running` with `leaseUntil = now + timeout` and `attempt + 1`; a `done` or `failed` job exits 0 at once. It downloads the inputs and verifies `kinHash`, solves with a fixed settings snapshot stored in the output, writes outputs to deterministic paths, then flips `status = done` with the manifest in a single transaction. Readers never see partial results, and a crashed attempt is overwritten by the next one.
- **Phone merge.** The snapshot listener downloads the manifest files, verifies each `sha256`, and replaces `cloudKinetics[jobId]`; it never appends.
- **Delete.** Clients never delete job docs. The server purge function (README D5, D18) removes the trial's kinetics `jobRequests`/`jobs` docs and Storage prefixes when the trashed session is purged, treating "not found" as success.

### 5.6 UI

Sessions screen, Kinetics card: per-foot vertical, AP and ML GRF curves in %BW; joint moment curves in %BW·ht; KAM peaks and impulse; a source badge; a consistency badge (amber above threshold); an "out of date" chip when `kKey` no longer matches; a "Run full simulation" button with a status chip (Queued / Running mm:ss / Done / Not converged / Failed). Cloud results appear as a separate tab. The licences screen gains MIT, Apache and CC BY 4.0 (AddBiomechanics) attributions.

### 5.7 Export

GRF `.mot` in the OpenSim ExternalLoads layout (`ground_force_v/p/m` per foot), an ExternalLoads `.xml`, an inverse dynamics `.sto`, and cloud results bundled when present. The Blender add-on draws GRF arrows from the GRF `.mot`.

### 5.8 Latency budget

Tier 1, 10 s walking trial. All figures are targets; none is measured on a phone.

| Step | Target |
|---|---|
| Canonicalise and resample | < 50 ms |
| Input builder (FK, 6D rotations, offsets) | < 100 ms |
| Refinement transformer, 7 windows at stride 150 (or 13 at stride 75) | < 1.0 s |
| COP MLP | < 50 ms |
| Inverse dynamics, 1,000 frames | < 50 ms |
| Physics estimate and consistency | < 20 ms |
| JSON write and UI | < 200 ms |
| **Card visible after Save** | ≤ 1.5 s mid-range 2023 phone, ≤ 3 s low-end |

This budget excludes subject scaling, scaled-model IK with subtalar, and foot-contact refinement. None of these exists on the phone yet. Their cost belongs to the kinematics topic and must be added once measured.

Tier 2: upload of 100-300 KB under 2 s; trigger plus dispatch plus container start, unmeasured; first-job external-function compile, unmeasured; solve times on Cloud Run vCPUs, unmeasured (the only verified reference is 35 min for a squat trial on a server [1]); download and merge under 3 s. User-facing targets (hybrid ≤ 10 min p50, muscle ≤ 60 min p95, push notification when done) are provisional until a benchmark exists. The 3 h task timeout (§5.3) sits well above the muscle p95 target, so jobs inside the target are never killed by the timeout.

## 6. Acceptance behaviors

1. With airplane mode on and body mass set, saving a 10 s single-phone walking trial captured with a foot-keypoint pose model shows a Kinetics card within 3 s. It has left and right vertical GRF curves in %BW with stance peaks around 100-130% BW, a "Source: on-device ML" badge, and first-peak KAM in %BW·ht.
2. Closing and reopening that session, or re-saving it unchanged, shows the same numbers and the same "computed at" time, with no "Computing kinetics" spinner.
3. Changing body mass in Setup and reopening the session shows a "Kinetics out of date" chip. After Recompute, GRF in newtons scales with the new mass; %BW curves may shift because mass also moves the augmented markers, and the card shows the new `computed at`.
4. Saving a squat or sit-to-stand trial shows a card labelled "Source: physics estimate (gait model not applicable)" with total GRF in %BW only, no per-foot split and no KAM.
5. A walking trial in which the subject leaves the frame shows an amber "Low dynamic consistency: X% BW" badge.
6. A session captured on the ONNX RTMPose-m path (synthesised feet) shows "Foot motion not measured: kinetics limited to total GRF", and no KAM.
7. Signed in, tapping "Run full simulation" on a walking trial moves the status chip Queued → Running (with elapsed time) → Done, and the card gains a "Source: cloud hybrid" tab with joint moments and MCF.
8. Tapping "Run full simulation" twice quickly, or toggling airplane mode mid-upload and tapping again, leaves exactly one job for that trial in the job list, and the daily quota shown goes down by exactly one.
9. After a job ends "Failed", tapping Retry starts a new attempt that reaches Running (it is not silently swallowed).
10. Signing in on a second phone shows the same Kinetics summary and the finished cloud results without re-running anything.
11. For a sit-to-stand trial, "Run full simulation" ends in Done with knee extension moment and activation curves, or in "Not converged" with a Retry option.
12. Exporting a trial with kinetics produces a GRF `.mot` and ExternalLoads `.xml` that OpenSim's Inverse Dynamics tool loads without edits; the Blender add-on shows GRF arrows under the feet.
13. The user's Storage holds only `.mot`, `.sto` and `.json` files under the trial prefix. Deleting the session removes its kinetics files and job docs within 5 minutes.

## 7. How this beats OpenCap

- **On the phone, offline, in seconds.** OpenCap's kinetics are an offline Python and C++ toolchain that users run themselves, at 35 minutes for a squat trial on a server [1][2]. KineticCap would show GRF, joint moments and KAM for walking and running shortly after Save, with no video leaving the device.
- **One tap for the full simulation.** The hybrid has 29% lower joint-moment error than OpenCap's default simulation (45% lower than ML-only) ([bioRxiv preprint abstract](https://www.biorxiv.org/content/10.64898/2025.12.19.695562v1)). The TBME abstract also reports its largest gains in peak MCF (49%) and KAM impulse (30%), against simulation- or ML-only without saying which [8]. OpenCap ships neither the hybrid nor the simulation as a button.
- **Results that say when not to trust them.** Every result carries its source and a dynamic-consistency score; OpenCap outputs carry neither.
- **Idempotent across devices.** Content-addressed results and jobs mean retries never double-charge or diverge.
- **Commercially usable.** The stack is Apache, MIT, BSD, LGPL and EPL plus CC BY data, unlike opencap-monocular (PolyForm NC) [19] and SMPL-based alternatives.

Caveat: the accuracy comparisons above were made with OpenCap's own IK and foot-contact refinement [8][13]. KineticCap's kinematics are geometric, so these numbers do not transfer. We cannot claim equal or better accuracy until the validation harness (see 04-validation-benchmark.md) measures our GRF and moments against force plates.

## 8. Risks and open questions

Risks:

- **Kinematic quality dominates.** GaitDynamics goes from 3.2% BW vertical error with mocap kinematics [16] to 9.7% BW with monocular video kinematics [18]. KineticCap lacks scaled-model IK and subtalar, synthesises feet on one pose path, and depends on calibration for pelvis translation. Our error is unmeasured.
- **Input contract port.** `load_addb` uses nimblephysics for the scaled model, forward kinematics and COP de-normalisation [15]. That must be reimplemented and tested against the Python reference.
- **ONNX export and phone latency** are untested. The rotary embedding and scaler may need rewriting.
- **Out-of-distribution input.** One post-stroke subject reached 10.1% BW [16]; non-gait coverage is thin.
- **Non-convergence.** OpenSimAD has "no guarantee of success" [2]. Cloud runtimes on Cloud Run vCPUs are unmeasured.
- **Per-subject compile.** OpenSimAD external functions are built per scaled model [6]; first jobs for each subject pay the compile time.
- **Supply chain.** opensimAD downloads binaries from SourceForge at run time [6]; vendor and pin them and check their licence.
- **Cost abuse.** A 60-minute CPU job per tap needs App Check, quotas and window limits.
- **Rules.** Until `firestore.rules` and `storage.rules` are tightened, a client could forge job status or results.
- **Regulatory.** Showing KAM, MCF or joint loads for clinical decisions may make the app a medical device. Needs research or wellness labelling and legal review (unsourced; a legal question).
- **Licence hygiene.** AddBiomechanics data is CC BY 4.0 and needs attribution [20]; terms of its 15 source studies are not stated there. The Miller preprint text is CC BY-NC, so do not copy its figures into app material. CasADi (LGPL) must not be bundled in the APK without compliance.

Open questions:

1. How do we get scaled-model IK with subtalar on the phone: a Kotlin IK, or a cloud IK before the ML step?
2. Measured ONNX Runtime latency and memory of the refinement transformer on target phones; does fp16 or int8 change GRF MAE by more than 0.5% BW?
3. Does the local refinement-only path reproduce the `/enhanced_predict` output used by Miller?
4. Pass thresholds for validation (for example vertical GRF ≤ 10% BW, KAM first peak ≤ 0.5% BW·ht) and which dataset to use (coordinate with 04-validation-benchmark.md).
5. Can muscle-lite (Static Optimization or MocoInverse plus JointReaction) give usable walking MCF in minutes?
6. Is the cloud tier free with a quota or paid, and which region holds user kinematics?
7. Is AddBiomechanics coverage of squat, sit-to-stand and jumps enough to fine-tune a non-gait GRF model?
8. Can a small torque-driven tracking problem run on-device in under 30 s and remove the cloud for walking?
9. Is 30 fps capture resampled to 100 Hz adequate for GaitDynamics velocities and COM double differentiation?
10. How should sit-to-stand before seat-off be handled in the physics estimate: segment at seat-off, or defer to the cloud?

## 9. Verification notes

Refuted or corrected:

- **Miller et al. was cited as a bioRxiv preprint.** It is published in IEEE TBME (May 2026) [8]. This document cites the journal abstract.
- **Absolute Miller numbers** (vertical GRF 7.3-7.8 versus 12.8% BW, joint moments 0.65% BW·ht, first-peak KAM 0.27% BW·ht, contact force 0.92 versus 1.07 BW) and **Miller timings** (simulation 12.4 min, ML 3.5 s, hybrid 3.5 min) could not be checked: the full text returned HTTP 429. They were dropped. Only the relative results in the journal abstract are used [8].
- **"GaitDynamics runs locally in Miller's pipeline."** Refuted: it calls the Hugging Face Space `alanttan/GaitDynamics` after FootContactOptimizer and IK re-runs [12][13].
- **"The input contract is 23 coordinates at 100 Hz."** Refuted: it also needs the scaled `.osim`, height, weight, treadmill speed, heading alignment and a minimum length [15].
- **Median-filling penalties** of 3.8/36.4/33.4/14.1/3.9% BW were wrong. The source gives 10.7/7.8/20.0/10.0/3.8% BW [16].
- **Peak vertical GRF MAE** is 3.6% BW, not 3.7 [16].
- **"Trained on healthy walking and running only."** Refuted: the data includes squat, hopping and idling [16].
- **"35 min per trial."** PLOS gives 35 minutes for a single squat trial [1].
- **"57 free-tier runs per month."** Memory binds first: about 53 [26].
- **"OpenSim Moco is a maintained repo."** `opensim-org/opensim-moco` is archived; Moco lives in opensim-core [23][24].
- **"OpenSimAD external functions can be precompiled at build time."** Refuted: they are built per scaled subject model [6]. The design caches them by model hash instead.
- **Windowing.** The reference uses non-overlapping 150-frame windows [15]; stride 75 is marked as a design option.
- **COP MLP details.** File size and two hidden layers are confirmed. Hidden width 128, history 16 and 1.5 cm MAE are not visible in code and were dropped [11].
- **6 Hz COM low-pass** was unsourced; replaced by the 4.5 Hz cutoff that Ren et al. found best [25].

Unsupported claims and how they were resolved:

- **Ren, Jones and Howard 2008 and STA.** Confirmed from the journal abstract via Europe PMC [25]. STA is limited to gait double support in this design.
- **`ifGenerationMatch=0` from the Android SDK.** Not documented for Firebase Storage. Replaced by create-only rules plus a hash check [29][30].
- **Bit-identical outputs with `intraOpNumThreads = 1`.** Unsourced, and unnecessary: idempotence comes from the `kKey` cache hit.

Design problems fixed: quota charged once by the trigger function with a flag (not by the client); kinetics moved onto the shared `jobRequests`/`jobs` backbone with Workflows dispatch, `maxRetries = 0`, sweeper-owned retries, no client deletes and a 3 h task timeout (README D5-D8, D18); per-subject external-function cache and vendored binaries; physics estimate gives total GRF only outside gait; acceptance item 3 no longer claims %BW stays fixed when mass changes; kinetics refused for synthesised feet; latency budget states what it excludes; cloud latency targets marked provisional.

Not checked: licence of the opensimAD SourceForge binaries, licence of the `alanttan/GaitDynamics` Space, ForcePose weights licence, GroundLink licence, the OpenCap Monocular sit-to-stand pipeline details beyond the arXiv text.

## Sources

1. Uhlrich et al., "OpenCap: Human movement dynamics from smartphone videos", PLOS Comput Biol 2023. https://journals.plos.org/ploscompbiol/article?id=10.1371/journal.pcbi.1011462
2. opencap-processing, OpenSimAD README. https://github.com/opencap-org/opencap-processing/blob/HEAD/UtilsDynamicSimulations/OpenSimAD/README.md
3. opencap-processing, `example_kinetics.py`. https://github.com/opencap-org/opencap-processing/blob/HEAD/example_kinetics.py
4. opencap-processing, `CHANGELOG.md`. https://github.com/opencap-org/opencap-processing/blob/HEAD/CHANGELOG.md
5. opencap-processing, `settingsOpenSimAD.py`. https://github.com/opencap-org/opencap-processing/blob/HEAD/UtilsDynamicSimulations/OpenSimAD/settingsOpenSimAD.py
6. opencap-processing, `utilsOpenSimAD.py`. https://github.com/opencap-org/opencap-processing/blob/HEAD/UtilsDynamicSimulations/OpenSimAD/utilsOpenSimAD.py
7. opencap-processing, `computeJointLoading.py`. https://github.com/opencap-org/opencap-processing/blob/HEAD/OpenSimPipeline/JointReaction/computeJointLoading.py
8. Miller et al., "Integrating Machine Learning with Musculoskeletal Simulation Improves OpenCap Video-Based Dynamics Estimation", IEEE Trans Biomed Eng, 2026. https://doi.org/10.1109/TBME.2026.3691975 (abstract: https://europepmc.org/article/MED/42113648)
9. opencap-org/opencap-processing repository (Apache-2.0). https://github.com/opencap-org/opencap-processing
10. utahmobl/opencap-processing-grf repository (Apache-2.0). https://github.com/utahmobl/opencap-processing-grf
11. opencap-processing-grf, `COP_Predictor.py` and `cop_mlp_ar.pt`. https://github.com/utahmobl/opencap-processing-grf/blob/HEAD/OpenSimPipeline/ForGaitDynamics/COP_Predictor.py
12. opencap-processing-grf, `FootContactOptimizer.py`. https://github.com/utahmobl/opencap-processing-grf/blob/HEAD/OpenSimPipeline/ForGaitDynamics/FootContactOptimizer.py
13. opencap-processing-grf, `batchDownload_ForGRFTrack.py`. https://github.com/utahmobl/opencap-processing-grf/blob/HEAD/batchDownload_ForGRFTrack.py
14. stanfordnmbl/GaitDynamics repository (MIT, model files). https://github.com/stanfordnmbl/GaitDynamics
15. GaitDynamics, `example_usage/gait_dynamics.py`. https://github.com/stanfordnmbl/GaitDynamics/blob/HEAD/example_usage/gait_dynamics.py
16. Tan et al., GaitDynamics preprint (Research Square), PMC11957236. https://pmc.ncbi.nlm.nih.gov/articles/PMC11957236/
17. GaitDynamics, Nature Biomedical Engineering 2026. https://doi.org/10.1038/s41551-025-01565-8
18. OpenCap Monocular, arXiv 2603.24733v1. https://arxiv.org/html/2603.24733v1
19. utahmobl/opencap-monocular, LICENSE (PolyForm Noncommercial 1.0.0). https://github.com/utahmobl/opencap-monocular
20. AddBiomechanics dataset download page (CC BY 4.0). https://addbiomechanics.org/download_data.html
21. AddBiomechanics engine, LICENSE.txt. https://github.com/keenon/AddBiomechanics/blob/HEAD/LICENSE.txt
22. AddBiomechanics dataset paper, arXiv 2406.18537. https://arxiv.org/abs/2406.18537
23. opensim-core, Moco (`MocoInverse.h`). https://github.com/opensim-org/opensim-core/blob/main/OpenSim/Moco/MocoInverse.h
24. opensim-org/opensim-moco (archived). https://github.com/opensim-org/opensim-moco
25. Ren, Jones, Howard, "Whole body inverse dynamics over a complete gait cycle based only on measured kinematics", J Biomech 2008. https://doi.org/10.1016/j.jbiomech.2008.06.001
26. Cloud Run pricing. https://cloud.google.com/run/pricing
27. Cloud Firestore triggers (delivery guarantees). https://firebase.google.com/docs/functions/firestore-events
28. Cloud Tasks `tasks.create`. https://cloud.google.com/tasks/docs/reference/rest/v2/projects.locations.queues.tasks/create
29. Cloud Storage request preconditions. https://cloud.google.com/storage/docs/request-preconditions
30. Firebase Storage Security Rules core syntax (granular operations). https://firebase.google.com/docs/storage/security/core-syntax
31. CasADi (LGPL-3.0). https://github.com/casadi/casadi
32. IPOPT (EPL-2.0). https://github.com/coin-or/Ipopt
33. Pinocchio (BSD-2-Clause). https://github.com/stack-of-tasks/pinocchio
34. ForcePose (MIT), code and paper. https://github.com/MichiganCOG/ForcePose ; https://arxiv.org/abs/2207.05845
35. MonoMSK, arXiv 2511.19326v1. https://arxiv.org/html/2511.19326v1
36. GroundLink, arXiv 2310.03930v1. https://arxiv.org/html/2310.03930v1
37. opencap-processing, `OpenSimPipeline` (inverse dynamics setup, KAM). https://github.com/opencap-org/opencap-processing/tree/HEAD/OpenSimPipeline
