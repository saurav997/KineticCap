# Pose estimation models: live tier and high-accuracy tier

Status: research, not built. Date: 2026-12-03. Part of the OpenCap parity research (see README.md in this folder).

Scope: the 2D keypoint models OpenCap runs and the ones KineticCap should run. Covers foot keypoints for the marker augmenter, subject tracking, the per-session keypoint filter, accelerator runtimes, and the license position of every model's code and weights. Recording the video that the high-accuracy tier re-infers is specified in `08-session-video.md`; this file only states what it needs from that work.

## 1. What OpenCap does

- **Server-side, top-down 2D pose on uploaded iPhone videos.** The web app offers "HRNet (recommended, default)" and OpenPose [9]. The HRNet model is HRNet-W48 DARK+ trained on COCO-WholeBody at 384x288 (133 keypoints), run through MMPose [3][10]. A Faster R-CNN R50 person detector runs first; `defaultOpenCapSettings.json` sets `"hrnet": 0.8`, which `loop_mmpose.py` uses as `bbox_thr` [1][2]. Inference averages flipped heatmaps (flip test) [4].
- **Default is not uniform.** When `main()` is called directly it still defaults `poseDetector='OpenPose'` [8], and the web app text says "We recommend using OpenPose for computation speed" [9].
- **OpenPose modes.** `1x736` (default), `1x736_2scales`, `1x1008_4scales` [1][5]. The web app states OpenPose is restricted to academic or non-profit non-commercial research use [9].
- **Keypoints kept.** 23 MMPose keypoints: COCO-17 plus LBigToe, LSmallToe, LHeel, RBigToe, RSmallToe, RHeel (`getMMposeMarkerNames`) [6]. The v0.3 lower-body augmenter takes 15 inputs: Neck, shoulders, hips, knees, ankles, heels, small toes, big toes (`getOpenPoseMarkers_lowerExtremity2`) [6]. Neck is not among the 23 MMPose points, so on the HRNet path OpenCap derives it from the shoulders [6].
- **Subject tracking.** Heuristics in `utilsChecker.py`: `getLargestBoundingBox`, `keypointsToBoundingBox`, `findClosestBox`, `trackKeypointBox`, `trackBoundingBox` [7].
- **Keypoint filter.** A low-pass on 2D keypoints before triangulation. `main.py` sets `filtFreqs={'gait':12,'default':500}` with the comment "defaults to framerate/2" [8]; the web app caps it at Nyquist and lets the user override it per session via `sessionMetadata['filterfrequency']`, warning that the value applies to all trials of the session [8][9].
- **Accuracy, published.** HRNet-W48 DARK+ 384x288 on COCO-WholeBody val: body AP 0.742, foot AP 0.707, whole AP 0.661 [10]. Downstream, augmenter v0.3 joint-angle RMSE is 4.1 +/- 0.3 deg with HRNet and 4.4 +/- 0.3 deg with OpenPose across 18 DOF (trained on 1475 h of mocap); v0.2 was 4.8 +/- 0.2 deg (708 h) [9].
- **Latency.** Cloud batch only; there is no 2D feedback during capture. End-to-end processing time and HRNet-W48 per-frame GPU time for OpenCap's setup are unsourced.
- **OpenCap Monocular** uses WHAM with ViTPose 2D and per-activity `filter_freq` values: walking 6, squats 4, STS 4, other 8 Hz [11][12]. It is PolyForm Noncommercial 1.0.0 [11] and depends on SMPL.
- **Licensing as presented to users.** The web app says HRNet (MMPose) is Apache-2.0 and OpenPose is non-commercial [9]. It does not address the COCO-WholeBody annotation terms behind the HRNet weights; the COCO-WholeBody README says those annotations are "ONLY for research and non-commercial use" and that the HRNet wholebody model "is provided for research purpose" [26].

## 2. What KineticCap does today (with path:line refs)

Live only; nothing is re-inferred after capture.

- **Engines.** `PoseModelChoice` offers MediaPipe Pose Landmarker Lite (default), Full and Heavy, plus ONNX RTMPose-m (`app/src/main/java/com/kineticcap/mocap/domain/model/PoseModels.kt:214-244`, default at `:272`). The Heavy `.task` is declared (`ml/MediaPipePoseEngine.kt:61`) but `scripts/download_models.ps1` stages only Full and Lite (`:32-37`), with a size check and no checksum.
- **ONNX engine.** Stages `rtmpose-m_simcc-body7_pt-body7_420e-256x192` (COCO-17) (`scripts/download_models.ps1:9`; registry at `ml/OnnxRtmPoseEngine.kt:62-71`). Decodes 17 keypoints (`:382-461`) then `liftCoco17ToBlazePose33` (`:527-717`) fabricates the other 16 of 33 landmarks and their depth, with no flag. The ONNX engine therefore has no real heel, big toe or small toe.
- **MediaPipe engine.** 33 landmarks with heel and foot_index, no small toe [14]. GPU then CPU, `RunningMode.VIDEO`, and `setNumPoses(1)` set explicitly (`ml/MediaPipePoseEngine.kt:146-163`).
- **Delegates.** `AUTO_NPU_GPU`, `NNAPI` and `GPU` all call `addNnapi()`, falling back to XNNPACK; failures are swallowed by `runCatching` (`ml/OnnxRtmPoseEngine.kt:99-153`, branch at `:106-107`). NNAPI is deprecated in Android 15 [40].
- **Subject tracking.** ONNX only: a landmark-driven ROI with smoothing alphas 0.45 (centre) and 0.40 (size), no detector (`ml/OnnxRtmPoseEngine.kt:192-231`). No identity or multi-person logic anywhere.
- **No video.** `CaptureSession.videoFilePath` is declared (`domain/model/PoseModels.kt:209`) and never written; CameraX 1.5.3 without `camera-video` (`app/build.gradle.kts:77,98-101`). A re-inference tier is impossible today.
- **Filtering.** Live 1-euro (min cutoff 1.4 Hz, beta 0.04) feeds recorded frames (`domain/model/PoseModels.kt:275-276`), then a global Butterworth export cutoff of 6.0 Hz (`:277`). `ButterworthFilter.kt:26-28` applies the 0.8022 dual-pass correction inside `tan`, giving an effective cutoff of about 6.4-6.5 Hz for a 6 Hz request at 30 fps (derived from the code; the research computed 6.44, the review 6.46). The armature export hard-wires 6.0 Hz (`export/ArmatureHierarchy.kt:20`, used at `export/ArmaturePoseSolver.kt:42`). Recorded data is double-smoothed and there is no per-session cutoff.
- **Provenance.** `SessionSyncRecord` carries only `modelName` (`data/sync/SyncModels.kt:18`), the requested model, not the engine or delegate actually used. No model hash and no pose-run record.
- **Latency.** Lite GPU 58.0 ms, Full GPU 53.9 ms, ONNX NNAPI 68.7 ms pipeline times exist only as prose in a `.wayfinder` log, not re-measured.
- **Libraries.** `tasks-vision:0.10.35`, `onnxruntime-android:1.32.0` (`app/build.gradle.kts:123,126`).
- **License exposure today.** The shipped RTMPose-m body7 checkpoint is trained on body7 (AI Challenger, COCO, CrowdPose, MPII, sub-JHMDB, Halpe, PoseTrack18) [18]. Halpe's parent AlphaPose is "free for non-commercial use" [20], and AI Challenger's terms are unsourced [54]. This is a present Play distribution risk, not only a future one.

## 3. Options compared

Accuracy numbers come from different benchmarks (COCO AP, COCO-WholeBody AP, Body8 PCK@0.1, MediaPipe PCK@0.2) and are not comparable across rows.

| Option | Runs where | Code license | Weights license | Play Store usable | Accuracy | Latency | Maturity |
|---|---|---|---|---|---|---|---|
| MediaPipe Pose Landmarker Full/Heavy/Lite (BlazePose GHUM) | On-device | Apache-2.0 | Apache-2.0 per model card [16] | Yes | Full: PCK@0.2 91.8% +/- 1.4% over 14 subregions (human 97.5%) [16]. 33 points, heel + foot_index, no small toe [14] | Full: ~18 FPS Pixel 3 CPU, ~40 FPS GPU [16] | Production |
| RTMPose Halpe26 t/s/m/l/x (body7 + COCO-WholeBody feet) | Either | Apache-2.0 (MMPose), rtmlib Apache-2.0 [22] | No separate license. Config trains its COCO part on `coco_wholebody_train_v1.0.json` and maps WholeBody foot points into Halpe26 slots 20-25 [25]; also Halpe/AlphaPose (non-commercial) [19][20], AIC (unsourced) [54] | No, without a COCO-WholeBody commercial license plus dataset review | Body8 PCK@0.1/AUC: m256 94.75/71.91, m384 95.15/73.56, l384 95.56/74.38, x384 95.74/74.82 (flip test) [18] | Halpe26 phone latency unsourced. Same backbones (body-17) ncnn FP16 SD865 CPU: m256 26.44 ms, l256 45.37 ms; l384 6.05 ms TRT FP16 GTX 1660Ti [18] | Mature (2023), default in Pose2Sim [21] |
| RTMPose body7 COCO-17 (what the app ships) | Either | Apache-2.0 | body7 terms (Halpe/AlphaPose, AIC) [18][20] | Needs review; no feet | COCO AP: m256 74.9, l384 78.3 [18] | m256 26.44 ms SD865 CPU ncnn [18] | Mature |
| RTMW-l/x (COCO-WholeBody 133) | Either | Apache-2.0 | COCO-WholeBody (non-commercial) [26] | No | Whole AP/AR: l384 70.1/78.0, x384 70.2/78.1 [18]; abstract says l reaches 70.2 [27] | 17.7 / 29.3 GFLOPs; no mobile latency (unsourced) | 2023-12 |
| DWPose (distilled, COCO-WholeBody + UBody) | Either | Apache-2.0 [28] | COCO-WholeBody (non-commercial) | No | l384: body 0.722, foot 0.704, whole 0.665; m256: 0.685/0.636/0.606 [28] | l384 10.1 GFLOPs, m256 2.2 GFLOPs [28] | ICCV 2023 workshop [29] |
| HRNet-W48 DARK+ WholeBody 384x288 (OpenCap default) | Cloud | Apache-2.0 | COCO-WholeBody (research) [26] | No | body 0.742, foot 0.707, whole 0.661 [10] | 32.9 GFLOPs [32]; phone latency unsourced | Mature |
| AI Hub HRNetPose COCO-17 256x192 | Either | MIT-tagged [31] | Datasets COCO + MPII [31]; MPII terms unsourced | Not established; no feet | COCO 74.4 AP [31] | SD 7 Gen 4 W8A8: 1.339 ms + RTMDet-m detector 8.261 ms [30] | Vendor export |
| ViTPose (COCO-only, MAE) | Cloud | Apache-2.0 | COCO annotations (CC BY 4.0); no separate weights license | Possibly, after review; no feet | COCO val AP: B 75.8, H 79.1 [33] | No phone numbers (unsourced) | NeurIPS 2022 |
| ViTPose++ | Cloud | Apache-2.0 | Includes COCO-WholeBody [33] | No | ++-H 79.4, ++-S 75.8 COCO AP [33] | Unsourced | TPAMI 2023 |
| SynthPose (ViTPose fine-tuned to 17 COCO + 35 anatomical markers) | Cloud (base possibly flagship NPU, unmeasured) | MIT (OpenCapBench) [50] | Apache-2.0 tag [48]; synthetic data made with SMPL-X [50]; huge variant based on ViTPose++ (WholeBody) | Needs review (SMPL-X, WholeBody) | Fine-tuning on synthetic data "leads to twofold reduced joint angle errors" [49] | Unsourced | 2024 research |
| Sapiens pose | Cloud | CC BY-NC 4.0 [35] | CC BY-NC 4.0 [35] | No | 300M-image pretraining at 1024x1024 [34]; pose metrics not extracted | Unsourced | ECCV 2024 |
| RTMO (one-stage multi-person) | Either | Apache-2.0 | body7 terms | Needs review; no feet | COCO AP 640: s 68.6, m 72.6, l 74.8 [36] | l: 141 FPS on V100 (ORT) [37] | CVPR 2024 |
| OpenPose BODY_25 | Cloud | Non-commercial | Non-commercial | No | Augmenter RMSE 4.4 deg vs 4.1 HRNet [9] | GPU only | Excluded |
| Runtime: LiteRT CompiledModel (NPU/GPU/CPU) | On-device | Apache-2.0 | n/a | Yes; AOT models via Play AI Packs [38] | Same as model; validate after conversion | Compiled-artifact caching cut resnet152 init 7465 ms -> 198 ms [38] | Tensor AOT marked Beta [38] |
| Runtime: ORT + QNN EP (HTP) | On-device, Snapdragon | MIT | n/a | Yes for ORT; QNN redistribution terms unsourced | HTP needs quantized models or fp16 [41] | AI Hub RTMPose-m wholebody: 2.428 ms W8A16 SD 7 Gen 4, 1.306 ms float S24 [23] | Tested with QNN 2.22.x [41]; latest artifact 1.29.0 [42] |
| Cloud Run + NVIDIA L4 | GCP | n/a | per model | Server side; video upload opt-in | per model | Instances start in ~5 s, scale to zero [44] | Documented |

Notes:

- **MediaPipe** has the only fully clean chain (Apache code and weights). Its model card lists multiple people, metric Z depth and subjects beyond 4 m as out of scope [16], so a subject lock must not rely on `num_poses > 1`. The AI Hub `mediapipe_pose` numbers (0.40 + 0.305 ms) are for a third-party PyTorch port at 256x256 [17] and are not Pose Landmarker Full latency. Running Heavy on decoded full-resolution frames does not raise accuracy by itself: the landmark model runs on a fixed-size ROI crop [14].
- **Halpe26** natively outputs exactly the augmenter's foot points. Its Neck label is a different definition from OpenCap's shoulder-midpoint Neck [6], so for augmenter input compute Neck as the shoulder midpoint, as OpenCap does. Its license position is the same as DWPose and RTMW because the foot points come from COCO-WholeBody [25][26]. The COCO-WholeBody README is internally inconsistent (text says CC BY 4.0, link goes to by-nc-4.0, and it states "ONLY for research and non-commercial use") [26]; treat it as non-commercial.
- **DWPose-l** matches HRNet-W48 on feet (0.704 vs 0.707 foot AP) at about a third of the compute (10.1 vs 32.9 GFLOPs) [10][28][32], which shows RTMPose-class models reach OpenCap's foot accuracy cheaply. License blocks shipping it.
- **The MMPose pipeline figure** of COCO AP 73.2 (RTMDet-nano + RTMPose-m) is COCO image AP with the COCO-only model and no flip; the 5-frame detection interval applies to the latency measurement only [18].
- **AI Hub export loss.** AI Hub's own eval of its RTMPose-Body2d (wholebody m-256) export reports 51.7 mAP [24], against 58.2-60.6 published upstream [18]. Any conversion must be re-validated.
- **ORT QNN is not the low-change path.** `onnxruntime-android-qnn` tops out at 1.29.0 [42] while the app uses `onnxruntime-android` 1.32.0; adopting it is a runtime downgrade.
- **Missed by the first pass and worth comparing:** SynthPose [48][49][50] (predicts OpenCap-style anatomical markers directly; could replace keypoints + augmenter in a cloud tier, licensing open); ByteTrack [51] and OC-SORT [52] (MIT trackers over detector boxes, a more testable basis than porting OpenCap's heuristics); Pose2Sim/Sports2D [53] (BSD-3 reference pipeline for validating our outputs).

## 4. Recommendation

**Hybrid, with a license gate.** On-device for both tiers; GCP only opt-in.

1. **Live tier: MediaPipe Pose Landmarker Full on GPU**, Lite as the thermal fallback, `numPoses = 1`. Drives the overlay, goniometer and live angles. 1-euro for display only.
2. **HQ tier, model behind one keypoint contract (`KeypointSet`), chosen by build flavour:**
   - **Play build today (license-clean): MediaPipe Heavy** re-run in `VIDEO` mode on the recorded video after Stop. Heel and foot_index map to heel and big toe; small toe is estimated and flagged `estimated` in every export; the augmenter variant is documented as degraded.
   - **Gated: RTMPose-l Halpe26 384x288 with flip test** on LiteRT NPU -> GPU -> CPU. Enabled only after a COCO-WholeBody commercial license (contact on the README [26]) plus Halpe/AlphaPose and AIC review clear it. It is the best accuracy-per-compute option with native feet.
   - **Long-term clean option:** fine-tune RTMPose-l on COCO body annotations (CC BY 4.0; images remain under Flickr terms) plus our own foot annotations, starting from an ImageNet-pretrained CSPNeXt backbone, not the body7 checkpoint the Halpe26 config initialises from [25]. Publish our own weights license.
3. **The currently shipped RTMPose-m body7 ONNX engine** goes behind the same gate (excluded from Play builds until review clears it).
4. **Delete the NNAPI path**, surface the actual delegate, and stage every model with a sha256 manifest and a visible license line.
5. **Cloud (opt-in, off by default): Cloud Run L4** with the same output contract, for phones that miss the on-device budget and for reprocessing old trials after a model upgrade. It is also the natural home for SynthPose or a COCO-only ViTPose if their licenses clear.

Why: the augmenter needs heels, small toes and big toes [6]. Only WholeBody-derived models (Halpe26, DWPose, RTMW, HRNet-W48 wholebody) provide all three natively, and all of them carry COCO-WholeBody's non-commercial terms [25][26]. MediaPipe is the only model with explicit commercial-use weights [16] and gives two of the three foot points. On accuracy, x384 adds only 0.18 PCK@0.1 over l384 [18], so the cloud is for capacity, not accuracy. NNAPI is deprecated [40] and the app routes GPU through it.

## 5. End-to-end design

**Capture.** CameraX binds Preview + ImageAnalysis (live MediaPipe) + VideoCapture (per-camera MP4), as specified in `08-session-video.md`. On FULL-or-lower devices this may use stream sharing with slightly higher latency and battery use [47]. Persist `videoFilePath`, `videoSha256`, first-frame sensor timestamp and a frame-time table.

**Subject lock.** A person detector (license to be reviewed; RTMDet-nano is the candidate in the RTMPose stack [18]) runs every N frames, ByteTrack [51] associates boxes, the user can tap to select, and the default is the largest person at start (OpenCap's `getLargestBoundingBox` semantics [7]). If the locked track is lost for > 0.5 s, frames are marked missing and a "Subject lost" chip appears. In live mode the detector runs at low rate and only gates which ROI MediaPipe is given.

**Compute (HQ worker).** On Stop: Room inserts `PoseRunRow(runKey, status=QUEUED, tier=HQ_DEVICE)` plus an outbox entry `KIND_POSE_RUN`. A WorkManager expedited/foreground job, unique work named by `runKey` with `ExistingWorkPolicy.KEEP`, does MediaCodec decode -> detector + tracker -> crop -> HQ model -> raw keypoints `[T x K x (x, y, conf)]` + boxes to `sessions/<sid>/pose/<runKey>.kc2d` in 64-frame chunks with a checkpoint and a footer checksum. Then the downstream stage: Butterworth zero-phase at the session cutoff (correction placement fixed), triangulation or monocular lift, augmenter, angles, exports.

**Filter policy.** 2D keypoint cutoff per session: OpenCap's defaults, 12 Hz for gait and fps/2 otherwise, capped at fps/2 [8][9]. Monocular's 6/4/4/8 Hz values [12] are applied only as a separate downstream 3D filter preset, not to 2D keypoints before triangulation, where they are unvalidated. Recorded data no longer passes through the 1-euro filter.

**Two-phone HQ.** Each phone keeps its own video and runs HQ locally. The triangulating phone pulls the peer's `.kc2d` over the existing TCP link, addressed by the peer's `runKey`; a transfer is idempotent because the receiver skips any `runKey` whose footer checksum already verifies. Video PTS to sensor timestamp mapping must be verified per device.

**Storage in Firebase/GCS.**
- `users/{uid}/sessions/{sid}`: add `activePoseRunKey`, `keypointSet`, `keypointFilterHz`, `filterSource` (`default` | `user`), `hqStatus`; written under the README D2 rev rule: `rev == resource.rev + 1` (create: `rev == 1`), or an exact replay `rev == resource.rev && editId == resource.editId`, plus `serverUpdatedAt == request.time`. Device clocks (`updatedAtEpochMs`) never order writes.
- `users/{uid}/sessions/{sid}/poseRuns/{runKey}`: write-once immutable provenance `{tier, modelId, modelVersion, modelSha256, detectorId, inputSize, flipTest, precisionClass, videoSha256, cameraId, trim, frameCount, appVersion}`. Security rules allow create, deny update. A replay that finds the doc is treated as success.
- `.../poseRuns/{runKey}/attempts/{attemptId}`: per-attempt stats `{delegateUsed, msPerFrameP50, msPerFrameP95, framesWithSubject, meanConf, startedAt, finishedAt, status}`, so latency and delegate can differ without flipping the provenance doc. No keypoints, frames or video in Firestore.
- Opt-in cloud: video at `gs://<bucket>/users/{uid}/videos/{videoSha256}.mp4`, uploaded with Firebase resumable `putFile`, session URI kept in Room (sessions last one week [46]). The sha256 goes in `customMetadata`, and Storage rules allow create only, so a duplicate upload is rejected; GCS exposes md5, not sha256, so dedupe compares the custom metadata. The client writes `users/{uid}/jobRequests/{jobId}` with `type='pose_hq'` as a plain create-only `set()` of immutable fields through the outbox (no client transaction, which would fail offline; README D6, D10). `jobId = sha256(uid, type, sorted input sha256s, pipelineVersion, canonical params)` with no sessionId (README D9); the `runKey` fields that are not input hashes go in `params`. `PERMISSION_DENIED` on a repeat means "already submitted". The server-only `users/{uid}/jobs/{jobId}` doc (also `type='pose_hq'`) holds state. Eventarc -> Workflows starts a Cloud Run job (README D7, no Cloud Tasks). The worker claims a lease on `jobs/{jobId}` in a server-side transaction (a losing duplicate execution exits 0), infers, and writes the result under `users/{uid}/jobs/{jobId}/out/{attempt}/` with `ifGenerationMatch=0` (README D4). The app downloads, verifies the checksum, and runs the same downstream stage.
- Settings sync gains `defaultFilterPolicy` and preferred HQ tier (`device` | `cloud` | `ask`).

**Idempotence.**
`runKey = sha256(videoSha256 | cameraId | trimStart..trimEnd | frameTableSha256 | modelSha256 | detectorSha256 | inputW x inputH | flipTest | detInterval | precisionClass | preprocVersion | decoderId)`.
`precisionClass` is `fp32`, `fp16` or `int8/w8a16`, because NPU, GPU and CPU paths give different keypoints; the specific delegate is recorded in the attempt doc. Consequences: unique work blocks concurrent duplicates; an existing `.kc2d` with a valid footer exits as "already up to date"; chunk checkpoints resume a crashed run; the write-once `poseRuns` doc converges under outbox replay; the cloud path dedupes by task name, by output-exists check before inference (covers replays after the 24 h window), and by `ifGenerationMatch=0` [45]. Downstream output is keyed by `derivedKey = hash(runKey, keypointFilterHz, augmenterVersion, ikVersion)`, so changing the cutoff never re-infers and changing it back reuses the cache.

**UI.** Sessions shows an HQ badge with progress, then model, delegate and license line, a "Re-run HQ" action and a cutoff field. Settings > Models lists model, version, sha256 prefix, license, delegate in use. Engine init failures show a banner naming the fallback. A debug-only "use fixture MP4 as camera" source makes tracking and HQ testable without a physical scene.

**Export.** TRC/CSV/JSON carry a per-keypoint `estimated` bit. Halpe26 runs export six foot columns unflagged; MediaPipe runs flag the small toes.

**Latency budget** (targets; device figures must be measured before fixing them):
- Live: camera-to-overlay <= 50 ms, >= 25 fps for 5 min on the chosen reference device. Current log prose shows 53.9-58 ms.
- HQ on NPU, RTMPose-l Halpe26 384 with flip: about 10.3 ms per pass, about 20.6 ms per frame, scaled by FLOPs (9.40/2.22) from AI Hub's 2.428 ms W8A16 number on Snapdragon 7 Gen 4 [18][23]. This is a quantized-precision estimate; no fp16 7-class number exists. Target: <= 1.5x clip duration.
- HQ on CPU: RTMPose-l-384 with flip is about 200 ms per frame by the same extrapolation, about 6x clip duration. So the CPU path uses m-256 without flip (26.44 ms ncnn SD865 [18]) and a <= 4x budget; if the in-app estimate exceeds that, the cloud is offered.
- MediaPipe Heavy HQ: unmeasured; measure before setting a budget.
- Re-filter after a cutoff change: <= 2 s for a 60 s trial.
- Cloud: ~5 s instance start [44] plus image pull and model load (unsourced); upload and L4 inference times unsourced. Target result back <= 90 s for a 10 s clip on Wi-Fi.

## 6. Acceptance behaviors

1. After stopping a 10 s single-phone recording, Sessions shows the trial with a "Refining 0-100%" badge; it completes within 1.5x the in-app HQ estimate shown at start, then reads "HQ - <model> - <delegate>" and the replay overlay draws the model's keypoints on every frame where the subject is present.
2. On a Halpe26-enabled build, the replay overlay shows heel, big toe and small toe on each foot, and TRC/CSV export has RBigToe, RSmallToe, RHeel, LBigToe, LSmallToe, LHeel with no `estimated` flags. On a Play (MediaPipe HQ) build, the same export flags both small toes `estimated`.
3. In airplane mode, HQ refinement completes and the sync chip reads "Offline. Changes are waiting on this phone." After reconnecting it reaches "Synced", and a second signed-in phone shows the same model, version and delegate for that trial.
4. Tapping "Re-run HQ" on a refined trial with unchanged model and settings returns "Already up to date" in under 1 s; the Firestore emulator then holds exactly one `poseRuns` document for that trial and camera.
5. Force-stopping the app at about 50% of a refinement and relaunching resumes the badge from at least 40%, and it finishes with one `poseRuns` document.
6. Changing the trial's keypoint filter from "Default (12 Hz gait)" to 6 Hz updates the knee-angle plot within 2 s with no "Refining" badge. Entering 40 Hz on a 30 fps trial clamps to 15 Hz with a visible notice. Setting it back to 12 Hz shows the earlier plot without recomputation.
7. Feeding the debug fixture video in which a second person walks behind the subject, the live overlay and HQ replay stay on the tapped subject (or the largest person at start); when the subject is off-frame for more than 0.5 s a "Subject lost" chip appears and those frames export as missing.
8. Forcing the NPU to fail initialisation (debug toggle) shows "NPU unavailable - using GPU" (or CPU), Settings > Models shows the delegate actually in use, and forcing all engines to fail shows a banner before any Reference Twin appears on the camera screen.
9. Settings > Models lists each model with version, sha256 prefix and license. Importing a corrupt or non-pose file as a model is rejected with a message and the previous model still loads.
10. With "Refine in cloud" enabled, a 10 s trial on Wi-Fi shows "HQ - cloud" within 90 s. Toggling airplane mode mid-upload resumes the upload, and the emulator bucket ends with one video object and one keypoints object for that run.

## 7. How this beats OpenCap

- Live 2D feedback while recording; OpenCap has none.
- HQ refinement runs on the phone, offline, with video staying on the phone by default; OpenCap requires upload and cloud processing.
- A license position stated per model and enforced per build. OpenCap's default HRNet weights rest on COCO-WholeBody research-only annotations [26] that its UI does not mention [9].
- With the Halpe26 gate cleared, the HQ model outputs the augmenter's foot points natively at a third of HRNet-W48's compute class [10][28][32]. A head-to-head with HRNet's 0.707 foot AP needs our own evaluation on one benchmark.
- Provenance users can see: model hash, precision, delegate, per-run latency and confidence.
- Idempotent, content-addressed runs; changing the cutoff re-filters in seconds without re-inference, whereas OpenCap's cutoff is session-wide and needs reprocessing [9].
- Explicit tap-to-select subject lock with a "Subject lost" state instead of an implicit heuristic.

## 8. Risks and open questions

Risks:
- **Weights licensing** is the gating risk: Halpe26 feet come from COCO-WholeBody [25][26]; body7 includes Halpe/AlphaPose (non-commercial) [20] and AIC (unsourced). The currently shipped body7 checkpoint is already exposed.
- **Quantization/conversion loss** (51.7 vs 58.2-60.6 mAP in AI Hub's export [23][24]).
- **NPU fragmentation:** LiteRT covers Qualcomm/MediaTek, Tensor AOT-only Beta, plus Exynos/Intel [38]; ORT QNN is Snapdragon-only and lags the app's ORT version [42].
- **Stream sharing** cost on FULL-or-lower devices [47].
- **Thermal/battery** for back-to-back HQ passes.
- **Live/HQ mismatch:** 33-point live vs HQ keypoints, so angles jump after refinement.
- **Latency is extrapolated**, not measured; the app's own numbers are log prose.
- **2D benchmarks do not map to joint-angle error;** no mocap ground truth to compare with OpenCap's 4.1 deg [9]. See `04-validation-benchmark.md`.
- **Cloud privacy and quota:** body video needs explicit consent and deletion; L4 is only in listed regions and new projects get a small L4 quota [44].
- **Person detector license** (RTMDet-nano training data) not yet reviewed.

Open questions:
- Will we buy a COCO-WholeBody commercial license, or fund our own foot annotation and fine-tune?
- Which reference device and device floor fix the budgets?
- LiteRT vs ORT-QNN: which converts SimCC heads with less loss; is fp16 enough or is W8A16 needed?
- Should the live tier move to RTMPose-m Halpe26 on NPU devices once licensed, for live/HQ consistency?
- Is SynthPose's SMPL-X/WholeBody lineage acceptable, given it could replace keypoints plus augmenter?
- Is the cloud tier worth building once on-device numbers are measured?
- Video retention on phone and how storage cost is shown.
- Does the rule-based `OpenCapMarkerAugmenter43` get replaced by OpenCap's LSTM augmenter (separate topic; it fixes the keypoint contract)?

## 9. Verification notes

- **Refuted, fixed:** "Halpe26 license question is only Halpe/AIC". The Halpe26 config uses COCO-WholeBody annotations for the foot points [25]; verdict changed to "No without a COCO-WholeBody commercial license", and the recommendation inverted so the Play default HQ is MediaPipe.
- **Refuted, fixed:** "Pipeline AP 73.2 with RTMDet-nano every 5th frame". The 5-frame interval describes latency measurement; 73.2 is COCO AP with a COCO-only model, no flip [18].
- **Refuted, fixed:** "DWPose-l at a fifth of HRNet-W48 compute". It is about a third (10.1 vs 32.9 GFLOPs) [28][32].
- **Unsupported, removed:** AI Hub `mediapipe_pose` latency as Pose Landmarker Full latency; it is a PyTorch port [17].
- **Unsupported, removed:** LiteRT GPU efficientnet 3.7 ms on S24; not verified and not decision-relevant.
- **Unsupported, corrected:** NPU HQ estimate "2 x 8-10 ms" is now ~10.3 ms per pass from a W8A16 number, labelled as a quantized estimate.
- **Corrected:** "MediaPipe numPoses default" is `setNumPoses(1)` set explicitly (`MediaPipePoseEngine.kt:163`). The `num_poses = 2` subject lock was dropped because multiple people are out of the model card's scope [16].
- **Corrected:** ORT QNN is not lowest-change (1.29.0 vs 1.32.0) [42].
- **Corrected:** CPU budget did not add up (~6x with flip); CPU path now uses m-256 without flip.
- **Corrected design:** client-side Firestore transaction for `poseJobs` (fails offline) replaced by plain `set()` plus a server-side lease; named the Cloud Function that enqueues tasks; worker checks output existence before inference; video dedupe uses sha256 in `customMetadata` because GCS exposes md5; `runKey` now includes trim, frame table, decoder and precision class; `poseRuns` made write-once with per-attempt stats; two-phone `.kc2d` exchange specified; Monocular cutoffs moved to a downstream 3D filter; "full resolution" removed as an accuracy lever for MediaPipe Heavy.
- **Added:** current shipped body7 checkpoint flagged as a present risk; OpenCap `main()` defaulting to OpenPose [8]; COCO-only ViTPose [33]; SynthPose [48][49][50]; ByteTrack/OC-SORT [51][52]; Pose2Sim [53]; Halpe Neck vs OpenCap shoulder-midpoint Neck [6]; COCO-WholeBody README inconsistency [26]; MPII terms unsourced for AI Hub HRNetPose [31].
- **Acceptance behaviors rewritten** to be agent-drivable: fixture video source, budget relative to the in-app estimate, forced engine failure, Firestore/Storage emulator checks.
- **Still unsourced:** AI Challenger terms; MPII terms; QNN library redistribution terms; Halpe26 phone latency; L4 inference time; HRNet-W48 OpenCap GPU time; video bitrate; RTMDet-nano training-data license.

## Sources

1. https://github.com/opencap-org/opencap-core/blob/HEAD/defaultOpenCapSettings.json
2. https://github.com/opencap-org/opencap-core/blob/HEAD/mmpose/loop_mmpose.py
3. https://github.com/opencap-org/opencap-core/blob/HEAD/mmpose/hrnet_w48_coco_wholebody_384x288_dark_plus.py
4. https://github.com/opencap-org/opencap-core/blob/HEAD/mmpose/mmpose_inference.py
5. https://github.com/opencap-org/opencap-core/blob/HEAD/utilsDetector.py
6. https://github.com/opencap-org/opencap-core/blob/HEAD/utils.py
7. https://github.com/opencap-org/opencap-core/blob/HEAD/utilsChecker.py
8. https://github.com/opencap-org/opencap-core/blob/HEAD/main.py
9. https://github.com/opencap-org/opencap-viewer/blob/HEAD/src/components/pages/Neutral.vue
10. https://github.com/open-mmlab/mmpose/blob/main/configs/wholebody_2d_keypoint/topdown_heatmap/coco-wholebody/hrnet_dark_coco-wholebody.md
11. https://github.com/utahmobl/opencap-monocular/blob/HEAD/README.md
12. https://github.com/utahmobl/opencap-monocular/blob/HEAD/params/parameters.yaml
13. https://journals.plos.org/ploscompbiol/article?id=10.1371/journal.pcbi.1011462
14. https://developers.google.com/edge/mediapipe/solutions/vision/pose_landmarker
15. https://developers.google.com/edge/mediapipe/solutions/vision/pose_landmarker/android
16. https://huggingface.co/litert-community/MediaPipe-PoseLandmarker-Full
17. https://github.com/quic/ai-hub-models/blob/main/src/qai_hub_models/models/mediapipe_pose/manifest.yaml
18. https://github.com/open-mmlab/mmpose/blob/main/projects/rtmpose/README.md
19. https://github.com/Fang-Haoshu/Halpe-FullBody/blob/master/README.md
20. https://github.com/MVIG-SJTU/AlphaPose/blob/master/README.md
21. https://github.com/perfanalytics/pose2sim/blob/main/Pose2Sim/Demo_SinglePerson/Config.toml
22. https://github.com/Tau-J/rtmlib
23. https://github.com/quic/ai-hub-models/blob/main/src/qai_hub_models/models/rtmpose_body2d/perf.yaml
24. https://github.com/quic/ai-hub-models/blob/main/src/qai_hub_models/models/rtmpose_body2d/manifest.yaml
25. https://github.com/open-mmlab/mmpose/blob/main/projects/rtmpose/rtmpose/body_2d_keypoint/rtmpose-l_8xb512-700e_body8-halpe26-384x288.py
26. https://github.com/jin-s13/COCO-WholeBody/blob/master/README.md
27. https://arxiv.org/abs/2407.08634
28. https://github.com/IDEA-Research/DWPose/blob/main/README.md
29. https://arxiv.org/abs/2307.15880
30. https://github.com/quic/ai-hub-models/blob/main/src/qai_hub_models/models/hrnet_pose/perf.yaml
31. https://github.com/quic/ai-hub-models/blob/main/src/qai_hub_models/models/hrnet_pose/manifest.yaml
32. https://github.com/leoxiaobin/deep-high-resolution-net.pytorch/blob/master/README.md
33. https://github.com/ViTAE-Transformer/ViTPose/blob/main/README.md
34. https://github.com/facebookresearch/sapiens/blob/main/README.md
35. https://github.com/facebookresearch/sapiens/blob/main/LICENSE
36. https://github.com/open-mmlab/mmpose/blob/main/configs/body_2d_keypoint/rtmo/body7/rtmo_body7.md
37. https://arxiv.org/abs/2312.07526
38. https://developers.google.com/edge/litert/next/npu
39. https://developers.google.com/edge/litert/next/gpu
40. https://developer.android.com/ndk/guides/neuralnetworks/migration-guide
41. https://onnxruntime.ai/docs/execution-providers/QNN-ExecutionProvider.html
42. https://central.sonatype.com/artifact/com.microsoft.onnxruntime/onnxruntime-android-qnn
43. https://onnxruntime.ai/docs/execution-providers/NNAPI-ExecutionProvider.html
44. https://docs.cloud.google.com/run/docs/configuring/services/gpu
45. https://cloud.google.com/tasks/docs/reference/rest/v2/projects.locations.queues.tasks/create
46. https://firebase.google.com/docs/storage/android/upload-files
47. https://developer.android.com/media/camera/camerax/architecture
48. https://huggingface.co/stanfordmimi/synthpose-vitpose-base-hf
49. https://arxiv.org/abs/2406.09788
50. https://github.com/StanfordMIMI/OpenCapBench
51. https://github.com/ifzhang/ByteTrack
52. https://github.com/noahcao/OC_SORT
53. https://github.com/perfanalytics/pose2sim
54. https://arxiv.org/abs/1711.06475
