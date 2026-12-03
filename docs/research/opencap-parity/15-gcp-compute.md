# GCP remote processing backbone

Status: research, not built. Date: 2026-12-03. Part of the OpenCap parity research (see README.md in this folder).

Scope: the serverless cloud jobs that run the parts a phone cannot run (OpenSim scaling and IK, Moco kinetics, heavy pose re-inference from video, bulk reprocessing), the Firebase job state that drives them, and how results come back to the app. Model accuracy is covered by the pose, monocular, OpenSim and kinetics topics; this file covers the infrastructure.

## 1. What OpenCap does

- **Processing worker.** `opencap-core/app.py` is a long-running pull loop. It calls `GET trials/dequeue/?workerType=calibration|dynamic|all`. On a 404 it sleeps for a base time plus jitter. It runs `processTrial`, then PATCHes the trial status to done or error. It runs `runTestSession` every 30 minutes [1]. On AWS autoscaling instances it removes scale-in protection when fewer than 5 trials are pending (`max_on_prem_pending_trials = 5`), so on-prem workers get priority. It also removes it after 2 idle minutes when no trial has been in `recording` status in that time [1]. A trial with no video is set to error with the text "No videos uploaded. Ensure phones are connected and you have stable internet connection." [1]
- **Worker packaging.** A three-container docker-compose stack (mobilecap on `stanfordnmbl/opensim-python:4.3`, OpenPose on `stanfordnmbl/openpose-gpu:11.3.1`, and mmpose), all pinned to one NVIDIA GPU [2][3]. GitHub Actions pushes the image to Amazon ECR (us-west-2) and force-redeploys the ECS service `worker` on cluster `opencap-processing-cluster` [4].
- **GPU memory.** The README asks for a GPU with "at least 4GB". The cloud OpenPose settings need 8 GB and the high-resolution settings need at least 24 GB [5].
- **Analysis functions.** Each opencap-analysis function (gait, treadmill gait, squat, max CoM vertical position) is an AWS Lambda container image: `FROM stanfordnmbl/opensim-python:4.3` plus `awslambdaric`, with `handler(event, context)` taking `session_id` and `specific_trial_names` [6][7]. The CI workflow runs `aws lambda update-function-code` [8].
- **Result delivery is polling.** The viewer calls `POST /analysis-functions/{id}/invoke/`, gets a `task_id`, then polls `GET /analysis-result/{task_id}/` every 1000 ms while it returns 202 [9]. Session status polling uses 1500 ms while processing and 1000 ms otherwise [9].
- **Reprocess overwrites.** `utilsServer.batchReprocess` and `main()` take `poseDetector`, `resolutionPoseDetection`, `augmenter_model`, `syncVer` and `scaling_setup` [10][11]. `processTrial` writes media back with `writeMediaToAPI(..., deleteOldMedia=True)`, so a reprocess replaces the earlier results [10].
- **Latency.** The OpenCap FAQ says "Processing typically takes 2-3 minutes per trial, but this depends on server queue length" [12]. In the field study, a squat's kinematics and kinetics were "computed automatically in two and 35 minutes on a single server, respectively", and 100 subjects took "31 hours on a 32-thread CPU (kinetic computation was parallelized)" [13].
- **Licenses.** opencap-core, opencap-analysis and opencap-viewer are Apache-2.0 [1][6][9]. The default cloud pose detector, OpenPose, is licensed for "NONCOMMERCIAL RESEARCH USE ONLY" [14]. KineticCap must not copy that part.

In short: a Django-style REST API holds the queue as trial status, pull workers poll it, the fleet is ECS/EC2 GPU autoscaling plus Stanford on-prem GPUs, analyses run on Lambda, clients poll for results, and a reprocess overwrites the previous results.

## 2. What KineticCap does today (with path:line refs)

KineticCap has no cloud compute. Verified against the code on 2026-12-03:

- The only remote path is "Process on server". `processSessionViaOfflineBackend` POSTs the cutoff frequency and the whole session to `$base/api/v1/process-monocular` with `connectTimeout = 6_000` and `readTimeout = 15_000`, and saves `*_server_*.trc/.mot` (`app/src/main/java/com/kineticcap/mocap/data/SessionRepository.kt:353-405`; endpoint at `:369`, timeouts at `:372-373`, output files at `:401-405`).
- The default server URL is `http://127.0.0.1:8000`, the phone's own loopback (`app/src/main/java/com/kineticcap/mocap/domain/model/PoseModels.kt:285`). The Python server binds `127.0.0.1` (`backend/server.py:153,161`).
- The server only re-smooths the phone's markers (Butterworth filtfilt) and formats TRC/MOT text (`backend/opencap_pipeline.py:403-449`, filtfilt at `:437`). `try_run_opensim_ik` (`backend/opencap_pipeline.py:378`) is never called. Its fallback reports solver `analytical_isb_fallback` (`backend/opencap_pipeline.py:397`) with status ok, which is not honest.
- Firestore sync pushes a blind `doc.set(fields)` of `{payload, updatedAtEpochMs}` (plus session cloud extras such as the quality verdict) for sessions, settings, lab projects and lab runs (`app/src/main/java/com/kineticcap/mocap/data/sync/FirebaseSyncGateway.kt:133-159`, set at `:156`). Listeners watch the whole `users/{uid}/sessions` collection and the settings doc (`FirebaseSyncGateway.kt:173-190`). Outbox rows get random ids (`app/src/main/java/com/kineticcap/mocap/data/sync/OutboxDrainer.kt:19,34`, `UUID.randomUUID()`), and remote apply is last-writer-wins on `updatedAtEpochMs` (`OutboxDrainer.kt:81,89`).
- `firebase-storage` is declared (`app/build.gradle.kts:117`) but no code references FirebaseStorage. There is no `firebase-messaging` dependency (`app/build.gradle.kts:112-117`). WorkManager is present (`app/build.gradle.kts:112`).
- Firestore and Storage rules let the signed-in owner read and write everything under `users/{uid}` (`firebase/firestore.rules:4-6`, `firebase/storage.rules:4-6`). A client could forge any server-written field such as job status or results.
- No video is recorded. `CaptureSession.videoFilePath` is declared and never written (`app/src/main/java/com/kineticcap/mocap/domain/model/PoseModels.kt:209`). So a session cannot be re-run with a different pose engine; only stored landmarks and markers could be re-solved.
- `docs/FIREBASE_SETUP.md:55,82` suggests a Firestore location such as nam5 and Storage in the same location. The live project's actual location is unknown.
- There is no job, queue, GPU, FCM or result-ingest path.

## 3. Options compared

Prices are list prices from the Cloud Run pricing page [17] at the "Default" rate; the jobs free tier is stated "based on us-central1 pricing" [17]. Every latency without a citation is unsourced and must be measured.

| Option | Runs where | Code license | Weights license | Play Store usable | Accuracy | Latency | Maturity |
|---|---|---|---|---|---|---|---|
| A. Cloud Run jobs, CPU (OpenSim scale + IK, Moco kinetics) | GCP | Managed service; workload OpenSim Apache-2.0 [18], opencap-processing Apache-2.0 [19]; solver deps need checking (see notes) | n/a | Yes (server-side) | Same libraries as OpenCap, so same numbers for the same inputs | Start latency undocumented ("as soon as possible" [15]); timeout default 10 min, max 168 h [16] | GA |
| B. Cloud Run jobs, NVIDIA L4 GPU (pose re-inference from video, monocular 3D) | GCP | Managed service; workload must be Apache/MIT (e.g. mmpose Apache-2.0 [24]) | Per checkpoint; OpenPose [14], SMPL and opencap-monocular [25] are non-commercial | Yes only with commercially usable models | Model-dependent; the infrastructure adds no error | GPU instance starts in "approximately 5 seconds" [20]; image pull and model load unsourced; GPU timeout max 12 h, preview [16] | GA (12 h GPU timeout is preview [16]) |
| C. Cloud Run services, L4, HTTP, scale-to-zero | GCP | Managed | Per model | Yes | Same as B | ~5 s instance start [21]; request timeout default 5 min, max 60 min [22] | GA |
| D. Cloud Run delayed jobs (bulk reprocess) | GCP | Managed | Per model | Yes | Same as A/B | Waits for a "low utilization window", up to 12 h; finishes within 24 h [23] | Preview |
| E. Cloud Run worker pools as a pull worker (Pub/Sub) | GCP | Managed | Per model | Yes | Same | No VM boot; GPU pools "cannot be autoscaled" and bill the GPU while running [26] | GA (per skeptic; GPU page not fully read) |
| F. Compute Engine G2 Spot VMs / MIG pull worker | GCP | Managed | Per model | Yes | Same | VM boot unsourced (minutes); Spot preemption with 0 s or 120 s notice [27] | GA |
| G. Cloud Batch on Spot G2 | GCP | Managed | Per model | Yes | Same | Per-job VM provisioning, unsourced | GA; "no additional cost for using Batch" [28] |
| H. GKE Autopilot L4 pods | GCP | Managed | Per model | Yes | Same | Node provisioning time undocumented [29] | GA |
| I. Vertex AI custom jobs | GCP | Managed | Per model | Yes | Same | 5-10+ min startup per a Google Cloud blog [30] | GA |
| J. Firestore 2nd-gen trigger (Cloud Run function) as dispatcher | GCP/Firebase | Managed | n/a | Yes | n/a | Delivery latency undocumented; at-least-once, unordered [31] | GA |
| K. Eventarc Standard (Firestore source) -> Workflows -> Cloud Run jobs connector | GCP | Managed | n/a | Yes | n/a | Undocumented; Eventarc at-least-once, 24 h retention [32] | GA |
| L. Cloud Storage finalize -> Eventarc trigger | GCP | Managed | n/a | Yes | n/a | New trigger takes up to 2 min to propagate [33] | GA |
| M. Cloud Tasks in front of a GPU service | GCP | Managed | n/a | Yes | n/a | Dispatch deadline 15 s to 30 min [34] | GA |
| N. On-device analysis functions (Kotlin port) | Phone | KineticCap's own | n/a | Yes | Same scalars from the same kinematics as OpenCap's handlers [7] | Instant, offline | To build |
| O. nimblephysics / AddBiomechanics for scaling + IK | Phone (NDK) or GCP | nimblephysics BSD-style [35]; AddBiomechanics GPL-3.0 plus a mandatory data-sharing clause [36] | n/a | nimblephysics: likely yes; AddBiomechanics: no | Not assessed here | Not measured | Research code |
| P. MuJoCo / MyoSuite dynamics | Phone or GCP | MuJoCo Apache-2.0 [37] | n/a | Yes (MuJoCo) | Not assessed; needs a converted OpenSim model | Not measured | MuJoCo GA |

Notes:

- **A, CPU jobs.** Quotas: 1000 running executions and 180 executions per 60 s per region, up to 8 vCPU and 32 GiB per instance [38]. Billing is instance-based at $0.000018 per vCPU-second and $0.000002 per GiB-second, with a 1-minute minimum per instance [17]. The jobs free tier is 240,000 vCPU-seconds and 450,000 GiB-seconds per month [17]. Worked from those rates: IK on 4 vCPU / 8 GiB is $0.000088/s ≈ $0.0053/min, and memory limits the free tier to about 625 runs of 90 s. Kinetics on 8 vCPU / 32 GiB is $0.000208/s, so 35 min ≈ $0.44. Per-execution overrides of args, env, task count and timeout [15] let one image serve every job type. Jobs retry a failed task 3 times by default [39], which the design must account for (Section 5). OpenCap uses the `opensim-python:4.3` base [2], opencap-processing installs `opensim=4.5` from conda [19], and OpenSim 4.6 was released on 2026-07-09 [18]. License caveat: opencap-processing's kinetics uses CasADi with IPOPT; IPOPT is EPL-2.0 and the optional HSL solvers (MA27/MA57) need their own license (unsourced in this research; check the image's solver stack before building). The `opensim-python` base image's own license and bundled libraries were not checked. Build from opensim-core sources or audit the image.
- **B, GPU jobs.** L4 needs at least 4 vCPU / 16 GiB; GPU jobs are non-zonal only, with best-effort failover; driver 580 / CUDA 13.0; L4 regions are us-central1, us-east4, europe-west1, europe-west4, asia-southeast1, and asia-south1 by invitation [20]. L4 non-zonal costs $0.0001867 per GPU-second [17]. With 4 vCPU / 16 GiB that is $0.0002907/s ≈ $1.05/h; with the recommended 8 vCPU / 32 GiB, $0.0003947/s ≈ $1.42/h. A 90 s task costs about $0.026-0.036 (1-minute minimum). The job's billing stops when its task ends. GPU quota: the default "Maximum number of container instances with GPU" is 0; new projects creating a service with L4 get 3 automatically, and the jobs GPU page says 3 are granted on first deployment "subject to availability" [38][20]. Plan an explicit quota request. RTMPose-m reaches 75.8% AP on COCO at 430+ FPS on a GTX 1660 Ti [40]; "a 10 s two-camera trial is a few seconds of GPU time" is our estimate and excludes the person detector and decode. mmpose code is Apache-2.0 [24], but each checkpoint's training datasets must be checked (some whole-body and crowd datasets have non-commercial terms). The RTX PRO 6000 shape (20 vCPU / 80 GiB) conflicts with the quotas page's non-increasable 8 vCPU limit [38]; do not rely on it for jobs.
- **C, GPU services.** Cloud Run does not scale on GPU utilization [21]. Instance-based billing charges the GPU for the whole instance lifetime, idle time included, and zonal redundancy is on by default at $0.0002909 per GPU-second [17][21]. The docs recommend retries and idempotent handlers for requests above 15 min [22]. Only worth it for an interactive sub-second feature.
- **D, delayed jobs.** CPU at $0.0000126 per vCPU-second and $0.0000014 per GiB-second [17], so a 35-min 8/32 kinetics run is about $0.31 versus $0.44. "Delayed Jobs Prices are dynamic and can change up to once every 30 days" [17]. The pricing page lists an L4 rate for delayed jobs, but the delayed-jobs doc does not state GPU support [23].
- **E, worker pools.** Closest to OpenCap's pull worker without VMs. Worker pools autoscale on external metrics such as Pub/Sub [26], but GPU worker pools cannot autoscale and bill the GPU continuously [26]. So for GPU this is an always-on worker; reject at KineticCap's scale.
- **F, G2 Spot.** Cheapest per GPU-hour only with a steady backlog. Spot capacity is "finite" and GPU Spot VMs are preempted at host maintenance and cannot auto-restart [27]. The research quoted $0.7068/h on-demand versus $0.4230/h Spot for g2-standard-4; the pricing page did not render for the skeptic, so those numbers are **unverified** (check with the Cloud Billing Catalog API).
- **G, Batch on Spot.** No Batch fee, you pay for VMs [28]. Good for overnight bulk GPU reprocessing, poor for one interactive trial.
- **H, GKE Autopilot.** L4 in quantities 1/2/4/8 with node-based billing [29]. A cluster to operate for no gain here.
- **I, Vertex AI.** Built for training. The 5-10+ min startup is from a Google Cloud blog [30], not product docs; the SDK waits up to 30 min for provisioning [41]. Rejected.
- **J, Firestore trigger.** Events are "delivered at least once, but a single event may result in multiple function invocations", order is not guaranteed [31]; retries are opt-in [42]. A side effect (starting a job) inside a Firestore transaction can fire twice, because transaction bodies are retried. The dedupe must live in the worker's lease claim, not the dispatcher.
- **K, Eventarc -> Workflows.** Eventarc Standard does not list Cloud Run jobs as a destination, but it does list Workflows [32]. Workflows calls `googleapis.run.v1.namespaces.jobs.run` with `overrides.containerOverrides` [43], and can wait for the execution and retry with durable step state. This removes the custom dispatcher code. That Firestore is an Eventarc Standard source routed to Workflows should be confirmed in a spike.
- **L, Storage finalize.** Fires on every new generation, including overwrites, and once per file [33]. A multi-file trial would fire several times. Use only as a hint, never as the trigger.
- **M, Cloud Tasks.** Named tasks fail with ALREADY_EXISTS on a reused id and deleted ids stay blocked up to 24 h [34]. The 30-min deadline rules it out for kinetics. Only relevant if option C is chosen.
- **N, on-device analyses.** OpenCap's analysis handlers post-process kinematics [7], so they can be ported. OpenSim documents builds for "Windows, macOS and Linux (Ubuntu and Debian)" with no Android [44], and opencap-monocular needs an NVIDIA driver >= 520 [25], so OpenSim, Moco and those models stay off the phone for now.
- **O, nimblephysics / AddBiomechanics.** nimblephysics carries a BSD-style license (copyright notice, redistribution conditions) [35] and is a candidate for an NDK scaling+IK build later. AddBiomechanics is GPL-3.0 with a modification requiring that "any data generated or processed using the software must be publicly shared" under a Stanford data-sharing agreement [36]. That is incompatible with private user data. Do not use AddBiomechanics.
- **P, MuJoCo.** Apache-2.0 [37], plain C, portable. Whether a converted OpenSim model gives usable IK or inverse dynamics was not checked. Leave to the kinetics topic.

## 4. Recommendation (on-device / GCP cloud / hybrid) and why

**Hybrid, phone-first.** The phone keeps producing the instant kinematics result at save, offline, and runs the ported analysis functions (option N). Only what cannot run on a phone goes to GCP:

1. **CPU Cloud Run jobs (A)** for OpenSim scaling + IK and Moco kinetics.
2. **GPU Cloud Run jobs on L4 (B)**, opt-in, for pose re-inference from uploaded video and for a commercially licensed monocular 3D model if one is chosen.
3. **Eventarc Standard -> Workflows (K)** to start jobs from a Firestore job document. A small 2nd-gen Firestore function (J) is the fallback if the Firestore -> Workflows route does not work as expected.
4. **Delayed jobs (D)** for opt-in bulk CPU reprocessing; **Batch on Spot G2 (G)** for bulk GPU reprocessing and as the overflow path when L4 quota is short.

Why:

- OpenSim has no documented Android build [44], kinetics took 35 min per squat on a server [13], and opencap-monocular-class models need CUDA [25]. These need a remote computer. Keypoints, filtering, angles, markers, two-phone DLT and scalar analyses already run or can run on the phone.
- Cloud Run jobs scale to zero and stop billing when the task ends [17]. There is no fleet, no scale-in protection and no on-prem priority logic as in OpenCap's `app.py` [1]. Per-execution overrides let one image per hardware class serve every job type [15].
- GPU jobs avoid the idle-instance billing of GPU services (C) and of GPU worker pools (E) [21][26].
- Vertex AI (I) and GKE (H) add startup time or a cluster with no benefit at this scale.
- Region: **us-central1** for the bucket, jobs and Workflows. It has Cloud Run L4 [20], it is one of the Firebase Storage "Always Free" bucket locations [45], and Firebase maps the nam5 Firestore multi-region to us-central1 for functions [46]. This holds only if the live Firestore is nam5 (open question).

## 5. End-to-end design (capture -> compute -> storage in Firebase/GCS -> UI -> export)

### 5.1 Data flow

1. **Capture and save (exists).** The on-device result goes to `sessions/{id}.json`; the Room row and outbox entry are queued.
2. **Build inputs (new).** If "Refine in cloud" is on, a WorkManager chain with a network constraint (and an optional Wi-Fi-only setting) builds a canonical input bundle. Kinematics-only jobs: gzip of 2D/3D keypoints, calibration, fps, subject height and mass, serialized with sorted keys so the bytes are stable. Pose re-inference: the video file(s), which requires the optional video capture from topic 08. Each file's sha256 is computed.
3. **Upload (new).** `getMetadata` on `users/{uid}/blobs/sha256/{hex}` (the one client blob path, README D4); if it exists, skip. Otherwise `putFile` as a resumable upload, persisting the upload session URI in Room so the upload resumes after process death. A PERMISSION_DENIED on an existing object counts as success after a `getMetadata` size check.
4. **Create the job doc (new).** `jobId = hex(sha256(uid | sessionId | jobType | sorted input hashes | pipelineVersion | canonical settings JSON))`. The job doc is created in a Firestore transaction (get; if it exists, treat as success; else set). This is a new outbox kind `KIND_JOB` with its own drain path; it must not use the existing blind `doc.set`, which would be evaluated as an update against an existing doc and be denied, and which would be applied to the local cache first, so the UI could briefly show "queued" over a server "done". Transactions need the network, which the WorkManager constraint already provides.
5. **Dispatch.** Eventarc (document created on `users/{uid}/jobs/{jobId}`) starts a Workflow. The workflow reads the job, exits if `status` is not `queued`, then calls the Cloud Run jobs connector with `containerOverrides` env `JOB_DOC=users/{uid}/jobs/{jobId}`, the job type's args, and the task timeout. It records the execution name in the job doc. A duplicate event may start a second execution; that is harmless because the worker lease (step 6) is the real dedupe and the duplicate exits within its first seconds (billed at the 1-minute minimum).
6. **Worker.** Cloud Run job spec: `maxRetries = 0` [39], so the sweeper owns retries and `attempt` stays accurate.
   1. Claim in a Firestore transaction: allowed if `status in (queued, retrying)` and `cancelRequested != true`, or `status == running` and `leaseUntil < now`. Set `status = running`, `owner = <execution name>`, `leaseUntil = now + timeout`, `attempt += 1`, `stage`, `updatedAt = serverTimestamp`. If the job is done, canceled, or leased by another live execution, exit 0.
   2. Read inputs from GCS, verify sha256 against the job doc.
   3. Run the stages (pose on GPU -> sync and triangulation -> OpenSim scale -> IK -> optional analyses). Between stages, update `stage` and `updatedAt`, re-read `cancelRequested`, and exit 0 with `status = canceled` if set.
   4. Record each output's `{name, sha256, bytes}` in the job doc's attempt manifest in a transaction that requires `owner` to still be this execution, then write the output to `users/{uid}/jobs/{jobId}/out/{attempt}/{name}` (README D4) with `ifGenerationMatch=0`, so "retries of the upload don't accidentally write the object twice" [47]. The attempt number comes from the claim transaction, so only this execution writes under this prefix, and a 412 there means an earlier try of the same upload by this worker already landed: compare the object's sha256 with the manifest entry; equal is success, different fails the attempt. A retry is a new attempt with a new prefix, so GPU and optimizer outputs that differ bit for bit across attempts never collide.
   5. Commit in one transaction, only if `owner` is still this execution and `cancelRequested != true`: `status = done`, an outputs manifest (name, sha256, bytes), metrics, `finishedAt`, `imageDigest`, `updatedAt`.
   6. Send the FCM data message (high priority) to the user's devices, then set `notifiedAt`. If the worker dies between the two, a later sweeper pass resends. Delivery is at-least-once; the app dedupes on the device by notification tag = jobId.
   Kinetics is a separate job type. On IK done, the worker creates a child job doc whose id is the hash of the parent's output manifest plus the kinetics settings, so a re-run of the parent cannot spawn a second child.
7. **Sweeper.** Cloud Scheduler every 5 min: jobs `running` with `leaseUntil < now` go to `retrying` and are re-dispatched if `attempt < 3`, else `failed` with a readable reason (for example "Timed out after 60 min"). Jobs `done` with `notifiedAt == null` get their notification resent.
8. **Retry and cancel from the app.** The client may write only `cancelRequested` and `retryNonce` on an existing job. A Firestore `onDocumentUpdated` function (or a second Eventarc -> Workflows route) reacts: a new `retryNonce` on a `failed` job sets `status = queued` and dispatches again (same jobId, so still one job and one result version); `cancelRequested` on a queued job sets `canceled`, and on a running job calls the Cloud Run execution cancel API (Admin API v2 `executions.cancel`; the API page was not fetched in this research, verify) and relies on the worker's between-stage check and done-transaction guard.
9. **Phone receives results.** A listener on `users/{uid}/jobs` filtered by `updatedAt > lastSeen` (a server-written field) with `includeMetadataChanges` so pending local writes are shown as such. It drives the Sessions chip. On `done` it downloads each manifest output into `sessions/<id>/results/<jobId>/`, verifies sha256, records the version in Room keyed by `(jobId, manifest sha256)`, and exposes the files in Exports.
10. **Other devices.** A second phone or a reinstall sees the same job doc and manifest and fetches the same bytes.
11. **Canary.** A daily scheduled job runs a stored reference trial on each image digest and alerts on failure or drift (OpenCap's in-loop `runTestSession` [1] as a scheduled check).

### 5.2 App changes

- `JobRepository` + `CloudJobWorker` (WorkManager chain: hash -> resumable upload -> transactional job create). Deterministic ids; no random UUIDs for jobs.
- `OutboxDrainer`: new `KIND_JOB` using create-if-absent, separate from the LWW session path.
- `FirebaseSyncGateway.listenJobs` scoped by `updatedAt`, with metadata changes.
- Sessions list chip: Waiting for network / Uploading n% / Queued / Running stage x/y · mm:ss / Done vN / Failed: reason · Retry / Canceled. A Versions sheet with "Make current".
- Result details: jobId, image digest, settings, input and output sha256, created/started/finished timestamps.
- Settings: Cloud processing (off until consented), Wi-Fi only, include video, "Cloud usage" (bytes uploaded by the app, counted in `CloudJobWorker`), "Delete my cloud data".
- `firebase-messaging`, token at `users/{uid}/devices/{installationId}`, channel "Analysis results", notification tag = jobId.
- Ported analysis functions in Kotlin.
- Retire the 127.0.0.1 "Process on server" path, or keep it as "bring your own server" speaking the same job contract; replace its "ok" fallback with an honest status.

### 5.3 Firebase and GCP changes

- **Firestore.** `users/{uid}/jobs/{jobId}` (queue, status, manifest), `users/{uid}/devices/{installationId}`, `users/{uid}/sessions` gains client-owned `currentResultJobId`, written under the README D2 rev rule (`rev == resource.rev + 1`, or an exact replay with equal `editId`, plus `serverUpdatedAt == request.time`), not last-writer-wins.
- **Firestore rules for jobs.** `create` only if `request.resource.data.keys().hasOnly([type, sessionId, trialId, inputs, settings, pipelineVersion, status, createdAt])`, `status == 'queued'`, `createdAt == request.time`, and every `inputs[i].path` starts with `users/{uid}/blobs/sha256/` (list length capped so the check is expressible). `update` only if `diff(resource.data).affectedKeys().hasOnly(['cancelRequested', 'retryNonce'])`. No client delete. Server fields (`execution`, `owner`, `attempt`, `leaseUntil`, `stage`, `outputs`, `metrics`, `error`, `finishedAt`, `notifiedAt`, `imageDigest`, `updatedAt`) are written only by service accounts. These rules must replace today's blanket `users/{uid}/**` write before any backbone ships.
- **Storage rules.** `users/{uid}/blobs/sha256/{hex}`: create with size and contentType limits; whether Storage rules can block an overwrite of an existing object (`resource == null`) is **unverified**; test in the emulator. Rules cannot check that the name equals the content hash; the worker verifies the hash against the job doc and fails the job on mismatch. `users/{uid}/jobs/{jobId}/out/**`: owner read-only.
- **Bucket** in us-central1 with a lifecycle rule deleting inputs and video after N days unless pinned. Outputs kept until the user deletes them.
- **GCP.** Artifact Registry with immutable digests (`kc-biomech-cpu`, `kc-pose-gpu`); Workflows; Eventarc triggers; Cloud Scheduler (sweeper, canary); one service account per image with least privilege; Blaze plan.
- **Abuse and cost controls.** App Check enforcement on Firestore and Storage [48]; a per-user counter doc checked by the workflow before dispatch (jobs per day, GPU minutes per month); GPU job concurrency capped by quota; budget alerts (the budget feature was not researched here).

### 5.4 Idempotence design

| Duplicate source | What absorbs it |
|---|---|
| Re-upload of the same bytes | Name = sha256; `getMetadata` skip; resumable sessions resume |
| Double tap, outbox replay, process death, second phone | Deterministic jobId; transactional create-if-absent; client treats "exists" as success |
| Duplicate trigger event (at-least-once [31][32]) | Workflow exits unless `queued`; any extra execution loses the lease claim and exits 0 |
| Cloud Run task retry | `maxRetries = 0` [39]; sweeper is the only retry path, counted in `attempt` |
| Worker crash mid-run | Lease expiry -> sweeper sets `retrying`; the next claim gets a new `attempt` and writes under a new `out/{attempt}/` prefix, so a dead attempt's partial outputs are never reused; a 412 inside a worker's own prefix is checked against that attempt's manifest sha256 [47] |
| Cancel racing done | Done transaction requires `cancelRequested != true` and current `owner` |
| FCM resend | At-least-once send; device replaces by notification tag = jobId |
| Snapshot redelivery on the phone | Ingest keyed by `(jobId, manifest sha256)` |
| Reprocess with new settings | New jobId -> new version; never overwrite (unlike OpenCap's `deleteOldMedia=True` [10]) |
| Retry after failure | Same jobId; `retryNonce` moves `failed` -> `queued`; one result version |

### 5.5 Latency budget

Kinematics refine for a 10 s two-camera trial on Wi-Fi. Every cloud number below is a **hypothesis** for a spike test, not a documented figure, except the ~5 s GPU instance start [20].

| Step | Target |
|---|---|
| On-device result | at save (exists) |
| Upload keypoint bundle (<1 MB) | ≤3 s |
| Upload two videos (pose re-inference only) | 10-30 s (assumes 10-20 MB each over 10-20 Mbps; unsourced) |
| Firestore write -> Eventarc -> Workflow -> jobs.run | ≤10 s (undocumented) |
| CPU container start | ≤20 s (undocumented) |
| GPU instance ~5 s [20] + image streaming + model load | ≤30 s (unsourced; multi-GB CUDA images may exceed this) |
| Pose re-inference on L4 | ≤20 s (estimate from [40]; detector and decode dominate) |
| Sync + triangulation + scale + IK | unknown; measure (OpenCap's 2 min [13] includes pose) |
| Commit + listener + download | ≤5 s |

Hypothesis targets: p50 ≤ 60 s without video, ≤ 90 s with video re-inference, p95 ≤ 180 s, compared with OpenCap's "2-3 minutes per trial" [12]. Kinetics: OpenCap took 35 min on an unspecified server whose batch work was parallelized [13], so 8 vCPU may be slower. Set the kinetics task timeout per job (start at 3 h, CPU max is 168 h [16]) and tighten it after measurement. Bulk reprocess: ≤ 24 h on delayed jobs [23].

## 6. Acceptance behaviors

Each is observable in the app. Timing behaviors read the timestamps shown in Result details (created, started, finished, downloaded), which come from the job doc and the app.

1. With Cloud processing on and the phone online, after Save on a 10 s trial, Sessions shows the on-device result at once and a "Cloud: Queued" chip within 5 s; the chip then reads "Running stage x/y".
2. For a 10 s two-phone trial without video, the session's Exports list gains a scaled `.osim` and an IK `.mot` labeled "Cloud v1". Result details shows created-to-downloaded time; the spike sets the pass threshold (hypothesis: median of 10 trials ≤ 60 s, all ≤ 180 s).
3. With airplane mode on at save, the chip reads "Cloud: Waiting for network". After airplane mode is turned off, the job starts with no further taps and exactly one "Cloud v1" appears.
4. Tapping "Refine in cloud" five times quickly, or force-stopping the app mid-upload and reopening it, leaves exactly one job row and one result version. A large upload's percentage resumes from where it stopped instead of 0%.
5. With the app in the background, a notification "Analysis ready: <trial title>" appears after the job finishes; tapping it opens that session's result. The notification shade never shows two notifications for one job.
6. Signing in with the same account on a second phone shows the same job status and result files, with the same sha256 values in Result details on both phones.
7. Reprocess with "High-accuracy pose" creates "Cloud v2" with its settings listed. v1 stays selectable, and "Make current" switches which version Exports and charts use.
8. When the worker cannot process a trial (for example too few visible keypoints), the chip reads "Cloud: Failed: <plain-language reason>" with Retry. Tapping Retry runs the job again under the same job row and creates at most one result version.
9. Cancel on a queued or running job shows "Canceled" within 10 s, and no result version for that job appears later.
10. A kinetics job shows "Running stage n/m · mm:ss" and ends in "Done" with joint moments or in "Failed: Timed out after <limit>"; it never stays "Running" more than one sweeper interval past its lease.
11. In airplane mode, the gait and squat analysis cards appear right after save.
12. With Cloud processing off, Settings > Cloud usage shows 0 bytes of trial data uploaded after a full capture, save and export, and every on-device feature works.
13. "Delete my cloud data" removes the user's inputs and results; Sessions marks those cloud versions as removed while on-device results remain, and Cloud usage shows no stored cloud data.

## 7. How this beats OpenCap

1. **Instant first result.** OpenCap shows nothing until the cloud finishes ("2-3 minutes per trial, but this depends on server queue length" [12]). KineticCap shows on-device kinematics and analyses at save, offline; the cloud only refines.
2. **Push, not poll.** OpenCap's viewer polls every 1-1.5 s [9]. KineticCap uses a Firestore listener and an FCM notification.
3. **Scale to zero.** Cloud Run jobs bill only while a task runs (1-minute minimum) [17], with no idle GPU fleet and no scale-in-protection logic [1]. Computed from list prices: about $0.005-0.01 per IK refine (largely inside the free tier) and about $0.03 per GPU re-inference.
4. **Idempotent and versioned.** Content-addressed inputs, deterministic job ids, lease claims and `ifGenerationMatch=0` outputs make retries safe. Reprocessing adds a version instead of OpenCap's `deleteOldMedia=True` overwrite [10], so users can compare engines.
5. **Offline-tolerant capture.** OpenCap errors a trial with "No videos uploaded..." [1]. KineticCap queues the upload and never loses the session.
6. **Shippable licensing.** Apache/MIT/BSD components only; OpenCap's default OpenPose is non-commercial [14] and opencap-monocular is PolyForm Noncommercial with SMPL [25].
7. **Analyses on the phone** instead of one Lambda invocation per analysis [6].
8. **Canary and lease sweeper** instead of an in-loop test session every 30 min [1].

## 8. Risks and open questions

Risks:

- **GPU quota and capacity.** Default GPU instance quota is 0; the grant of 3 is described for services and first deployments, subject to availability [38][20]. GPU jobs have best-effort failover only [20]. Request quota before launch; keep Batch on Spot as overflow.
- **Unmeasured latency.** Job start, trigger delivery, Workflows overhead, image streaming and model load are undocumented. The targets in 5.5 are hypotheses until a spike on real images.
- **Kinetics runtime.** 35 min on an unknown server [13]; 8 vCPU may be much slower. Timeout must be measured, not guessed.
- **Billing traps.** A GPU service with min-instances or a GPU worker pool bills continuously [21][26]; deploy only jobs for GPU.
- **Current rules allow forgery.** `firebase/firestore.rules:4-6` and `firebase/storage.rules:4-6` let the owner write any field. Field-level rules must ship first.
- **Health-like data in the cloud.** Video upload changes consent, retention, residency (EU users vs us-central1) and the Play Data safety declaration. No privacy review exists yet.
- **Model licenses.** SMPL, SMPL-X/H and AMASS-trained weights carry non-commercial terms [25]; mmpose checkpoints must be checked per training dataset. AddBiomechanics' data-sharing clause [36] rules it out.
- **Image licenses and reproducibility.** The `opensim-python:4.3` base (Python 3.8) and conda OpenSim builds were not license-audited; IPOPT/HSL solver licensing was not checked.
- **Delayed jobs are Preview** with prices that can change every 30 days [17][23].
- **Abuse.** Any signed-in user can create jobs; App Check [48], per-user quotas and budget alerts are required.
- **Listener cost.** A whole-collection listener grows with history; scope by `updatedAt`.

Open questions:

1. Which Firestore location did the live project choose? It decides whether us-central1 is co-located.
2. Will KineticCap record and upload video? Without it, cloud pose re-inference and true reprocessing are impossible (topic 08).
3. Commercial or research audience? It decides whether any SMPL-based model can be used.
4. Measured cold start and end-to-end time for both images on Cloud Run jobs.
5. Does Eventarc Standard route Firestore document events to Workflows in this project's region as expected? If not, use the Firestore-trigger function with the same "start, let the lease dedupe" logic.
6. Can Storage rules block overwrites (`resource == null`)? Emulator test.
7. Can scaling and IK move on-device later (nimblephysics NDK build [35], or a custom IK)? That would shrink the cloud to kinetics and GPU models.
8. Per-user allowance and how budget caps are enforced.
9. Offer a europe-west4 processing region for EU users, pinned per account [20]?

## 9. Verification notes

- **Refuted or corrected.**
  - "Default quota is 3 L4 GPUs per project per region": the default GPU instance quota is 0; 3 are auto-granted for new projects deploying L4, subject to availability [38][20]. Corrected; quota request planned.
  - "A direct dispatcher call is needed because Eventarc Standard cannot reach Cloud Run jobs": Eventarc Standard lists Workflows [32], and Workflows has a Cloud Run jobs connector with overrides [43]. Workflows is now the primary dispatcher.
  - Rates were labeled "Tier 1": the pricing page calls them Default rates; the free tier is "based on us-central1 pricing" [17]. Fixed.
  - "FCM sent at most once" + "exactly one notification": not achievable for an external side effect. Changed to at-least-once with on-device dedupe by tag.
- **Unsupported, removed or marked.**
  - "GPU job timeout >1 h is preview": unsourced; the docs mark only the 12 h GPU maximum as preview [16].
  - Spot G2 prices ($0.7068 vs $0.4230/h): pricing page did not render; marked unverified.
  - RTX PRO 6000 20 vCPU / 80 GiB for jobs: contradicts the non-increasable 8 vCPU limit [38]; not relied on.
  - Vertex AI 5-10+ min startup: from a Google Cloud blog [30], not product docs; kept with that label.
  - RTMPose-m 75.8% AP, 430+ FPS on GTX 1660 Ti: re-checked against the arXiv abstract [40]; confirmed. The "few seconds per trial" figure stays labeled as our estimate.
  - Storage rules create-only: unverified; listed as an emulator test.
  - Latency budget: restated as hypotheses; acceptance behavior 2 takes its threshold from the spike.
- **Design problems fixed.**
  - Side effect inside a transaction in the dispatcher: removed; the worker lease is the dedupe.
  - Cloud Run's default 3 task retries [39] compounding with sweeper retries: `maxRetries = 0`.
  - Retry impossible under the rules: added client-writable `retryNonce` and an update handler.
  - Cancel not wired: added an update handler calling execution cancel, between-stage checks and a guarded done transaction.
  - Blind outbox `doc.set` against an existing job doc: replaced with a transactional create-if-absent outbox kind.
  - Rules gaps: added `inputs[].path` prefix check, `createdAt == request.time`, and a server-only `updatedAt`.
  - Kinetics timeout headroom: made configurable, starting at 3 h.
  - Unobservable acceptance hooks (system data usage, FCM timing under Doze): replaced with in-app Cloud usage and Result details timestamps; FCM uses high priority.
- **Missed options added.** Eventarc -> Workflows (K), worker pools (E, rejected for GPU because they cannot autoscale [26]), nimblephysics/AddBiomechanics (O; AddBiomechanics rejected for its GPL-3.0 data-sharing clause [36], read directly from its LICENSE.txt), MuJoCo (P), App Check [48]. Pub/Sub with a dead-letter topic was considered: the Firestore job doc plus lease sweeper already gives retry and failure state, and GPU backpressure is handled by quota and the Batch overflow, so Pub/Sub is not added; revisit if queue depth grows.
- **License findings added.** IPOPT/HSL inside the kinetics image, the `opensim-python` base image, SMPL-X/H and AMASS weights, per-checkpoint mmpose datasets.

## Sources

1. opencap-core app.py — https://github.com/opencap-org/opencap-core/blob/main/app.py
2. opencap-core Dockerfile — https://github.com/opencap-org/opencap-core/blob/main/docker/Dockerfile
3. opencap-core docker-compose — https://github.com/opencap-org/opencap-core/blob/main/docker/docker-compose.yaml
4. opencap-core ECR workflow — https://github.com/opencap-org/opencap-core/blob/main/.github/workflows/ecr.yml
5. opencap-core README — https://github.com/opencap-org/opencap-core/blob/main/README.md
6. opencap-analysis gait Dockerfile — https://github.com/opencap-org/opencap-analysis/blob/main/gait_analysis/Dockerfile
7. opencap-analysis gait handler — https://github.com/opencap-org/opencap-analysis/blob/main/gait_analysis/function/handler.py
8. opencap-analysis gait workflow — https://github.com/opencap-org/opencap-analysis/blob/main/.github/workflows/gait_analysis.yml
9. opencap-viewer Session.vue — https://github.com/opencap-org/opencap-viewer/blob/main/src/components/pages/Session.vue
10. opencap-core utilsServer.py — https://github.com/opencap-org/opencap-core/blob/main/utilsServer.py
11. opencap-core main.py — https://github.com/opencap-org/opencap-core/blob/main/main.py
12. OpenCap web app bundle (FAQ text) — https://www.opencap.ai/assets/index-Dc141zX7.js
13. Uhlrich et al., OpenCap, PLOS Comp Biol 2023 — https://journals.plos.org/ploscompbiol/article?id=10.1371/journal.pcbi.1011462
14. OpenPose LICENSE — https://github.com/CMU-Perceptual-Computing-Lab/openpose/blob/master/LICENSE
15. Cloud Run: execute jobs — https://docs.cloud.google.com/run/docs/execute/jobs
16. Cloud Run: task timeout — https://docs.cloud.google.com/run/docs/configuring/task-timeout
17. Cloud Run pricing — https://cloud.google.com/run/pricing
18. opensim-core releases — https://github.com/opensim-org/opensim-core/releases
19. opencap-processing README — https://github.com/opencap-org/opencap-processing/blob/main/README.md
20. Cloud Run: GPU for jobs — https://docs.cloud.google.com/run/docs/configuring/jobs/gpu
21. Cloud Run: GPU for services and best practices — https://docs.cloud.google.com/run/docs/configuring/services/gpu ; https://docs.cloud.google.com/run/docs/configuring/services/gpu-best-practices
22. Cloud Run: request timeout — https://docs.cloud.google.com/run/docs/configuring/request-timeout
23. Cloud Run: delayed jobs — https://docs.cloud.google.com/run/docs/delayed-jobs
24. mmpose repository — https://github.com/open-mmlab/mmpose
25. opencap-monocular README — https://github.com/utahmobl/opencap-monocular/blob/main/README.md
26. Cloud Run: GPU worker pools — https://docs.cloud.google.com/run/docs/configuring/workerpools/gpu
27. Compute Engine Spot VMs — https://docs.cloud.google.com/compute/docs/instances/spot
28. Batch pricing — https://cloud.google.com/batch/pricing
29. GKE Autopilot GPUs — https://docs.cloud.google.com/kubernetes-engine/docs/how-to/autopilot-gpus
30. Google Cloud blog, Vertex AI persistent resources — https://cloud.google.com/blog/products/ai-machine-learning/vertex-ai-persistent-resources-and-capacity-assurance
31. Firestore triggers (2nd gen) — https://firebase.google.com/docs/firestore/extend-with-functions-2nd-gen
32. Eventarc overview — https://docs.cloud.google.com/eventarc/docs/overview
33. Eventarc Cloud Storage triggers — https://docs.cloud.google.com/eventarc/docs/run/route-trigger-cloud-storage
34. Cloud Tasks REST: tasks and tasks.create — https://docs.cloud.google.com/tasks/docs/reference/rest/v2/projects.locations.queues.tasks ; https://docs.cloud.google.com/tasks/docs/reference/rest/v2/projects.locations.queues.tasks/create
35. nimblephysics LICENSE — https://github.com/keenon/nimblephysics/blob/master/LICENSE
36. AddBiomechanics LICENSE.txt — https://github.com/keenon/AddBiomechanics/blob/main/LICENSE.txt
37. MuJoCo LICENSE — https://github.com/google-deepmind/mujoco/blob/main/LICENSE
38. Cloud Run quotas — https://docs.cloud.google.com/run/quotas
39. Cloud Run: max retries for jobs (default 3) — https://docs.cloud.google.com/run/docs/configuring/max-retries
40. RTMPose, arXiv 2303.07399 — https://arxiv.org/abs/2303.07399
41. Vertex AI: create custom job; persistent resources — https://docs.cloud.google.com/vertex-ai/docs/training/create-custom-job ; https://docs.cloud.google.com/vertex-ai/docs/training/persistent-resource-overview
42. Cloud Functions for Firebase: retries — https://firebase.google.com/docs/functions/retries
43. Workflows tutorial: execute Cloud Run jobs (jobs.run connector with overrides, Eventarc-triggered) — https://docs.cloud.google.com/workflows/docs/tutorials/execute-cloud-run-jobs
44. opensim-core README — https://github.com/opensim-org/opensim-core/blob/main/README.md
45. Cloud Storage for Firebase locations — https://firebase.google.com/docs/storage/locations
46. Cloud Functions for Firebase locations — https://firebase.google.com/docs/functions/locations
47. Cloud Storage request preconditions — https://docs.cloud.google.com/storage/docs/request-preconditions
48. Firebase App Check — https://firebase.google.com/docs/app-check
