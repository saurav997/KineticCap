# Session video recording and playback

Status: research, not built. Date: 2026-12-03. Part of the OpenCap parity research (see README.md in this folder).

Scope: record video alongside live pose, play it back with an overlay locked to each frame, 60/120/240 fps capture, re-run pose on stored video, resumable upload to Firebase Storage, face de-identification, and idempotent storage of all of it.

## 1. What OpenCap does

- **Keeps the raw video of every trial and device.** The API's `Video` model has per-device `video`, `video_thumb`, `keypoints` and `parameters` fields. Uploaded files are named `uuid4-filename` [3]. Reprocessing and download work from these stored videos. The pipeline posts the synchronized videos back as result tag `video-sync` and the per-camera 2D detector output as `pose_pickle` [7][8].
- **Capture format.** 720x1280 at 60 Hz [1]. The web app's advanced settings offer 60 fps (60 s maximum, the default), 120 fps (30 s maximum) and 240 fps (15 s maximum), filtered by what the paired devices report (`framerates_available`) [4]. Recording stops by itself at the limit.
- **How the time limit is enforced.** In the web client: a `setTimeout` re-arms every 500 ms and compares whole seconds (`moment().diff(..., 'seconds')`) with `recordingTimeLimit` [5].
- **Upload status.** A banner shows a count of videos uploaded against the expected count, not byte progress [6]. There is a "Cancel Upload" button [5].
- **Upload mechanism (2023 snapshot only).** In the only public copy of the API we found, the server issues an S3 presigned POST with key `str(uuid4()) + '.mov'` and `ExpiresIn=1200` [2]. That code has no multipart or resume path. Every upload gets a new random key, so a retried upload creates a new object. Results are replaced by `deleteResult(tag)` followed by `postFileToTrial` [7], so a crash between the two leaves no result. Caveat: `vi3itor/opencap-api` is a non-fork third-party copy, last pushed 2023-05-04. We found no official public `opencap-api` repository. How the current production service uploads is unsourced.
- **Data-sharing consent.** Before recording, the user picks one of four options: identified videos, de-identified videos ("faces blurred"), processed data only, or no data [4]. The public `opencap-core` code has no face-blurring step. A code search finds "blur" only in `tests/test_sync.py`, where it blurs sync signals, and finds "deidentified" nowhere. Where and how OpenCap blurs faces is unsourced.
- **Server processing.** The server synchronizes cameras by cross-correlating keypoint velocities and runs pose in the cloud (OpenPose or HRNet) [1][7]. PLOS reports that kinematics take about 2 minutes and kinetics about 35 minutes on a single server [1]. During capture the phone shows only the camera preview.
- **Out of scope for this file.** The current viewer has a "Use LiDAR during recording" option (depth stored alongside video, capped at 60 fps, limited to the "tester" group). It also has monocular sessions (`n_calibrated=1`) and synchronization v1.1 [4][46]. Depth capture and monocular mode belong to other topics in this folder.
- **Platform.** OpenCap's capture app runs only on iOS devices [1].

## 2. What KineticCap does today (with path:line refs)

KineticCap records no video. Everything called "playback" today is skeleton-only.

- **Camera binding.** CameraX binds only Preview and ImageAnalysis, with `STRATEGY_KEEP_ONLY_LATEST` (`app/src/main/java/com/kineticcap/mocap/camera/CameraPoseController.kt:334,340`; fallback bind at `:356,362`).
- **Dependencies.** CameraX is 1.5.3 (`app/build.gradle.kts:77`). There is no `camera-video`, `camera-effects` or Media3 artifact (`:98-101`). `firebase-storage` is declared but unused (`:117`). `minSdk` is 26 (`:14`) and the Java target is 17 (`:48-49`). MediaPipe `tasks-vision` is 0.10.35 (`:123`), Room is 2.7.2 (`:109-111`) and WorkManager is 2.10.1 (`:112`).
- **Pose timestamps.** Each pose frame is stamped with `SystemClock.elapsedRealtime()` when the analyzer starts on it (`CameraPoseController.kt:507`), not with the camera sensor timestamp (`ImageProxy.imageInfo.timestamp`). That adds queueing jitter, and video frames could not be matched to pose samples.
- **Frame rate.** All three `CaptureQuality` presets fix 30 fps (`app/src/main/java/com/kineticcap/mocap/domain/model/PoseModels.kt:255-258`). The AE target FPS range is set to match (`CameraPoseController.kt:448`).
- **Video field.** `CaptureSession.videoFilePath` is declared but nothing reads or writes it (`PoseModels.kt:209`).
- **Saving a take.** `finishAndSaveRecording` stores no video. It computes fps afterwards as frames/duration, clamped to 5..120, and has no duration cap (`app/src/main/java/com/kineticcap/mocap/ui/MocapViewModel.kt:498,525`).
- **Playback.** `togglePlayback` steps through the saved frames with a coroutine `delay` of 1000/fps, with fps clamped to 10..60 (`MocapViewModel.kt:1003-1014`). It draws on `PoseGoniometerCanvas` with no image behind (`app/src/main/java/com/kineticcap/mocap/ui/screens/SessionsAndExportScreen.kt:219`).
- **Session storage and backup.** Sessions are JSON files under `filesDir/sessions` (`app/src/main/java/com/kineticcap/mocap/data/SessionRepository.kt:93`), and the manifest sets `allowBackup="true"` (`app/src/main/AndroidManifest.xml:15`). A video placed in `filesDir` would count toward the 25 MB Auto Backup quota [43].
- **Outbox.** It enqueues a new random UUID row on every change, with no dedupe key per entity (`app/src/main/java/com/kineticcap/mocap/data/sync/OutboxDrainer.kt:19,34`). The gateway writes the whole payload with `doc.set(...)` (`app/src/main/java/com/kineticcap/mocap/data/sync/FirebaseSyncGateway.kt:149`). That is harmless for small Firestore docs but wrong for multi-MB uploads.
- **Sync record.** `SessionSyncRecord` has no video fields (`app/src/main/java/com/kineticcap/mocap/data/sync/SyncModels.kt:10`).
- **Storage rules.** `firebase/storage.rules` lets the owner read and write anything under `users/{uid}/**`, with no size, type or overwrite limits.

## 3. Options compared

| Option | Runs where | Code license | Weights license | Play Store usable | Accuracy | Latency | Maturity |
|---|---|---|---|---|---|---|---|
| A. CameraX Preview + VideoCapture(Recorder) + ImageAnalysis, with per-frame sensor timestamps | on-device | Apache-2.0 | n/a | yes | Pose and video share the sensor timestamp [13]. Per-encoded-frame mapping is not documented (see notes) | Live pose unchanged, except that stream sharing may add "slightly higher latency and reduced battery life" [9] | VideoCapture stable; OverlayEffect/Frame since 1.4.0 [12][13] |
| B. Raw Camera2: PRIV PREVIEW + YUV RECORD, the same buffers feed pose and a MediaCodec encoder | on-device | Apache-2.0 (AOSP) | n/a | yes | Exact: one buffer, one SENSOR_TIMESTAMP | Unsourced. The CPU copy into the encoder competes with pose | Mature API, high effort (camera stack rewrite) |
| C. High-speed 120/240 fps: HighSpeedVideoSessionConfig (Preview + VideoCapture only), dense pose pass after Stop | on-device | Apache-2.0 | Apache-2.0 (MediaPipe) [22] | yes | Dense: VIDEO mode "processes every frame in order and never drops frames" [21] | No live skeleton. Post-pass: Heavy at about 19 FPS on Pixel 3 GPU [22] gives about 190 s for 3600 frames | Experimental in 1.5.x; stable from 1.6.0 [16] |
| D. On-device dense re-run on stored video (MediaCodec decode, then Pose Landmarker VIDEO mode or RTMPose-m) | on-device | Apache-2.0 | MediaPipe Apache-2.0 [22]. RTMPose checkpoint dataset terms not verified | MediaPipe yes; RTMPose pending a checkpoint check | Heavy PCK@0.2 94.2% average over 14 subregions [22]. RTMPose-m 75.8% AP COCO [23] | Heavy about 19 FPS GPU / 4 FPS CPU on Pixel 3 [22]. RTMPose-s 70+ FPS on Snapdragon 865 [23] | Production (tasks-vision already in app) |
| E1. Playback: Media3 ExoPlayer + Compose overlay driven by VideoFrameMetadataListener | on-device | Apache-2.0 | n/a | yes | The callback fires before each frame's release [26], but the Compose redraw is not synced to SurfaceView presentation | Unsourced | Listener is @UnstableApi |
| E2. Playback: ExoPlayer.setVideoEffects with a Media3 CanvasOverlay drawing the skeleton in the GL pipeline | on-device | Apache-2.0 | n/a | yes | Locked to the frame: `onDraw(Canvas, presentationTimeUs)` draws into the decoded frame [28] | Unsourced (one GL pass) | Production library; effects API @UnstableApi |
| F. Face de-identification: pose head box unioned with BlazeFace full-range, blur baked by a Media3 Transformer GL effect | on-device | Apache-2.0 | Apache-2.0 [32] | yes | Full-range: about 5 m, faces at least 5% of the image, average recall 98.9-99.3% [32]. Faces turned away are out of scope [32] | Full-range: about 90 FPS Pixel 3 GPU, about 50 FPS on one CPU core [32]. Transcode speed unsourced | Components production; blur effect is our code |
| G. Firebase Storage resumable `putFile`, session URI persisted, content-addressed path, create-only rules | hybrid | Apache-2.0 | n/a | yes | Byte check via server-side `md5Hash` [34] | size / uplink; sessions "last one week" [33] | Production |
| H. GCP GPU re-run: Cloud Run job (or service) with NVIDIA L4, triggered by a deterministic job document | cloud | Our code + Apache-2.0 MMPose / ONNX Runtime | Model-dependent; OpenPose excluded (labelled "non-commercial research use only" in the OpenCap viewer [4]) | yes, with cleared checkpoints | Allows models too heavy for a phone; gain for this app unsourced | About 5 s instance start with drivers pre-installed [39]; RTMPose-m 430+ FPS on GTX 1660 Ti [23]; L4 throughput unsourced | Services GPU page [39] and jobs GPU page [40] exist; launch stage not stated on either |

Notes.

**A.**
- *Stream sharing.* The CameraX docs say binding Preview + VideoCapture + ImageAnalysis on FULL-or-lower devices "may force CameraX to duplicate the camera's PRIV stream", with "slightly higher latency and reduced battery life" [9]. The release notes tie StreamSharing to binding four use cases [16], so whether three use cases trigger it varies by device.
- *Binding.* Each `Quality` from `getSupportedQualities` "works for VideoCapture alone or combined with Preview", but adding ImageAnalysis "can fail to bind" [10]. A bind fallback ladder is therefore required.
- *Why stream sharing exists.* Camera2 guarantees PRIV PREVIEW + YUV PREVIEW on LEGACY and PRIV PREVIEW + YUV RECORD on LIMITED. No LIMITED or FULL row guarantees PRIV PREVIEW + PRIV RECORD + a third YUV stream, except a 10-bit-only row [11].
- *Recording limits.* `FileOutputOptions.Builder.setDurationLimitMillis` (since 1.3.0) finalizes with `ERROR_DURATION_LIMIT_REACHED`, and `setFileSizeLimit` with `ERROR_FILE_SIZE_LIMIT_REACHED` [15]. How exactly the stop lands against the limit is unsourced.
- *Timestamps, option 1: OverlayEffect.* `Frame.getTimestampNanos()` "will match the value of ImageInfo#getTimestamp()" for the same frame [13]. An `OverlayEffect` on the `VIDEO_CAPTURE` target with `queueDepth=0`, whose listener returns `true` without drawing, could log those timestamps [12][45]. No document says the encoder keeps every frame the effect renders, or how sensor timestamps map to MP4 PTS. The effect also adds a GL pass.
- *Timestamps, option 2: Camera2Interop.* A session `CaptureCallback` added through `Camera2Interop.Extender` [9] logs `SENSOR_TIMESTAMP` per capture without touching the video path.
- *Either way.* Treat the timestamp log as a hint, and validate it against the MP4 sample table.
- *Codec.* The CameraX video guide says codec and container are "not currently configurable" in the Recorder it documents [10]. CameraX 1.7.0 adds `Recorder.setVideoMimeType` and `getSupportedVideoMimeTypes` [16][19]. HEVC therefore needs the upgrade.

**B.** This is the guaranteed LIMITED combination for in-app processing of high-resolution video [11]. On REALTIME-timestamp devices, `SENSOR_TIMESTAMP` is in the `elapsedRealtimeNanos` timebase. On UNKNOWN devices it is monotonic but cannot be compared with other clocks [20]. Use it only if measured stream-sharing cost under A is unacceptable. It means rewriting AE, AF, zoom and the widest-lens logic.

**C.**
- *Surfaces.* A constrained high-speed session allows at most 2 output surfaces, both preview or video encoder, so ImageReader cannot be one of them [11]. Preview is typically limited to at least 30 FPS [18].
- *Device support.* `Recorder.getHighSpeedVideoCapabilities()` returns null when the device lacks support [19]. Record with `setSlowMotionEnabled(false)` so the stored frame rate is real [17][18].
- *Constraints.* `HighSpeedVideoSessionConfig` does not support `CameraEffect` or `ViewPort`. Its VideoCapture "must not have its mirror mode set", and explicit target frame rates on its use cases are not allowed [18]. So option A's OverlayEffect timestamp log cannot be used here, and the high-speed path needs its own VideoCapture instance.
- *Stability.* The API is experimental (`@ExperimentalHighSpeedVideo`, `@ExperimentalSessionConfig`) in 1.5.x [17]. It is stable from CameraX 1.6.0 (2026-03-25), and the current release is 1.7.0 (2026-11-18) [16].
- *Coverage.* The share of Android phones that expose a high-speed CamcorderProfile is unsourced.

**D.**
- *Pass cost.* At the sourced anchor (Heavy, about 19 FPS on a Pixel 3 GPU [22]), the dense pass costs about 3.2x real time at 60 fps and about 12.6x at 240 fps (arithmetic). Lite and Full throughput are not published on the MediaPipe guide [21]. Measure them on our devices.
- *Out-of-scope inputs.* The Heavy card marks people beyond 4 m and frames where the head is not visible as out of scope [22].
- *RTMPose speed.* RTMPose-s runs at 70+ FPS on a Snapdragon 865 with 72.2% AP [23].
- *RTMPose license.* MMPose code is Apache-2.0 [24]. The terms of the training datasets behind the specific checkpoint the app ships are not verified here.

**E.** `onVideoFrameAboutToBeRendered(presentationTimeUs, releaseTimeNs, ...)` runs on the playback thread [26]. A Compose overlay redrawn on the main thread from that callback can lead or lag the picture by a frame, so E1 is acceptable only while paused or frame-stepping. E2's `CanvasOverlay` draws into each decoded frame [28]. The same overlay class can also drive a Transformer export of "video with skeleton" [27].
- *Scrubbing.* ExoPlayer has a scrubbing mode (`setScrubbingModeEnabled`, Media3 1.8.0) for frequent user-driven seeks [29]. Its frame accuracy is unsourced.
- *Seek cost.* Exact seeks into long-GOP H.264 decode from the previous keyframe, so frame-step cost depends on the keyframe interval. Whether CameraX Recorder lets the app set that interval is unsourced.

**F.**
- *Detector choice.* BlazeFace short-range is designed for faces within about 2 m and needs faces of at least 20% of the image [31]. It would miss the subject at mocap distance. Full-range covers about 5 m and faces as small as 5% of the image [32], so use full-range.
- *Fail-closed.* Neither detector covers faces turned away [32]. The pose head box (landmarks 0-10) is therefore unioned in, and the design fails closed.
- *Transformer behavior.* Transformer can preview the same effects in ExoPlayer with `setVideoEffects` [27]. It transmuxes only "if the input media format already matches" [27]. That applying effects forces a re-encode is implied but not stated.
- *Model card scope.* The model cards place "surveillance or identity recognition" out of scope. De-identification is neither.

**G.**
- *Resume.* `putFile` returns a task whose `getUploadSessionUri` can be saved and resumed after process death. Sessions "last one week", and the app must ensure "the file has not changed". `pause()`, `resume()` and `cancel()` exist, and progress listeners report bytes [33]. Resumption is documented only for `putFile`.
- *What rules can check.* Rules can check `request.resource.size`, `contentType`, `md5Hash`, `crc32c` and custom `metadata` [34]. They can split write into `create`, `update` and `delete` [35], and support string range slicing `[i:j]` [36].
- *Create vs update.* Per [35], `create` covers writes to file contents, while `update` covers updates to pre-existing file metadata. An overwrite of content is therefore evaluated as `create`. Overwrite protection must come from a `resource == null` check on `create`. The Firebase docs show no example of that idiom, so verify it in the emulator.
- *Plan.* Buckets created after September 2024 use `PROJECT_ID.firebasestorage.app`, and provisioning a new default bucket needs the Blaze plan. Since 2026-02-03, Spark projects have no read or write access to any Cloud Storage, including existing `appspot.com` buckets [37]. Storage use therefore requires Blaze.
- *Download URLs.* The download docs [38] do not say whether URLs from `getDownloadUrl` are bound by rules or expire. For health video, default to authenticated `getFile` or `getStream` into the cache until token semantics are verified.

**H.**
- *Instance shape.* L4 needs at least 4 vCPU and 16 GiB. Instances scale to zero, and the GPU is billed for the whole instance lifetime [39].
- *Regions.* us-central1, us-east4, europe-west1 and europe-west4, plus asia-southeast1 and asia-south1 by invitation. An RTX PRO 6000 option also exists [39].
- *Jobs.* Cloud Run jobs support GPU (L4, RTX PRO 6000), with `--no-gpu-zonal-redundancy` required [40]. Jobs suit batch re-processing better than a request-bound service called from a Firestore-triggered function.
- *Retries.* Cloud Functions delivery is at-least-once. Retries are off by default, and the 2nd-gen retry window is 24 h [41].

## 4. Recommendation (on-device / GCP cloud / hybrid) and why

**Hybrid, with every required feature on the device.** Concretely:

- **Upgrade CameraX** to 1.7.0, which makes the high-speed and SessionConfig APIs stable and adds the codec choice [16]. The app's Java 17 target meets 1.7.0's Java 11 requirement.
- **Record** with option A. Fix pose timestamps to sensor timestamps.
- **Run a dense pass** on the phone after Stop (option D). It is mandatory for 120/240 fps (option C).
- **Play back** with ExoPlayer and an in-pipeline `CanvasOverlay` (E2).
- **Store** raw video in `noBackupFilesDir`.
- **De-identify** on the phone (option F, full-range BlazeFace + pose head box, fail-closed).
- **Upload** only on opt-in, through resumable, content-addressed Firebase Storage uploads (option G).
- **Cloud GPU** (option H, as a Cloud Run job) is an optional fallback for heavy models and batch re-runs.

Why:
- Every OpenCap video feature can be built from documented, Apache-licensed parts that run on the phone: raw video, thumbnails, reprocessing, 60/120/240 Hz with limits, auto-stop, upload progress and cancel, de-identified videos, and per-camera keypoints. The phone already holds the frames, the encoder and the pose models.
- Sending video to a server only to get pose back adds upload time, Blaze-plan storage and egress costs, and privacy exposure, with no accuracy gain we can source.
- The one thing the phone cannot do is live inference during a high-speed session, because the session allows only preview and encoder surfaces [11][18]. The post-Stop dense pass closes that gap.
- The cloud is justified only by speed: a dense Heavy pass at 240 fps costs about 12.6x real time on a Pixel 3 GPU (arithmetic from [22]). A threshold based on measured device speed decides when to offer it.

## 5. End-to-end design

### 5.1 Capture

1. **Dependencies.** Add `androidx.camera:camera-video` (and `camera-effects` only if the OverlayEffect timestamp log is chosen) at the upgraded CameraX version. Add `androidx.media3:media3-exoplayer`, `media3-ui`, `media3-effect` and `media3-transformer` (Apache-2.0 [47]).
2. **Normal-rate bind (30/60 fps).** Preview + VideoCapture(Recorder, `QualitySelector` HD with fallback, target bitrate as a design parameter (8 Mbps at 720p60 as a starting point to measure), MP4, no audio) + ImageAnalysis. Front camera: `MIRROR_MODE_ON_FRONT_ONLY` on this VideoCapture only.
   - **Fallback ladder:** (a) all three use cases; (b) Preview + VideoCapture, live skeleton off, dense pass after Stop; (c) today's Preview + ImageAnalysis with the notice "This phone can't record video while tracking."
3. **Timestamps.**
   - **Pose samples.** Change `CameraPoseController.kt:507` to `imageProxy.imageInfo.timestamp` (ns), and record `SENSOR_INFO_TIMESTAMP_SOURCE` [20] in the session.
   - **Per-frame log.** Log per-frame sensor timestamps with a `Camera2Interop` session `CaptureCallback` (preferred: no GL pass), or an `OverlayEffect` on VIDEO_CAPTURE.
   - **Check after Finalize.** Compare the log against the MP4 sample table read with `MediaExtractor`. If the counts match, store the per-frame sensor timestamps. If they do not, store only `firstSensorTsNs` and align by PTS offset.
4. **High-speed bind (120/240 fps).** Offer these rates only when `Recorder.getHighSpeedVideoCapabilities()` is non-null [19]. Use a separately built VideoCapture with no mirror mode and no effect, in `HighSpeedVideoSessionConfig` with slow motion off [18]. The screen shows "Skeleton appears after you stop". These trials align by MP4 PTS only, and two-phone sync uses keypoint-velocity cross-correlation, as OpenCap does [1].
5. **Output.** Write through `FileOutputOptions` to `noBackupFilesDir/videos/{sessionId}/{deviceId}.mp4.part`, with `setDurationLimitMillis(60000 / 30000 / 15000)` for 60/120/240 fps and `setFileSizeLimit` [15]. `ERROR_DURATION_LIMIT_REACHED` shows "Recording finished at the N s limit".
6. **On Finalize.**
   - Rename the `.part` file atomically.
   - Stream SHA-256 and MD5 off the UI thread.
   - Extract a thumbnail with `MediaMetadataRetriever`.
   - Write a `VideoAsset {relPath, sha256, md5, bytes, w, h, nominalFps, codec, frameCount, firstSensorTsNs, perFrameTs?, timestampSource, rotation, mirrored}` into the session JSON in place of `videoFilePath`.

### 5.2 Compute (on-device)

- **DensePoseWorker.** A WorkManager `CoroutineWorker` with `setForeground` and unique name `pose-{sessionId}-{deviceId}-{modelId}`, policy KEEP. It decodes every frame and runs Pose Landmarker in VIDEO mode with PTS-ms timestamps [21] (or RTMPose-m once its checkpoint license is cleared). It writes `poseVersions/{modelId}-{sha16}.json` next to the session. The live take stays as version `live`. Progress shows as "Finding pose in every frame".
- **DeidentifyWorker.** Unique name `deid-{sessionId}-{deviceId}-{deidAlgoVersion}`.
  - *Blur region per frame:* the union of the dense-pass head box (landmarks 0-10, inflated) and the full-range BlazeFace boxes.
  - *Fail-closed:* if a frame has neither, blur the head box from the nearest frame that has one. If no frame has one, blur the top third of the person box. If there is no person at all, blur the whole frame.
  - *Output:* a custom GL blur in Media3 Transformer writes `{deviceId}-deid-v{deidAlgoVersion}.mp4`.
  - *Keying:* the derived file is keyed by `(sourceSha256, deidAlgoVersion)`, not by its own bytes, because a re-encode produces different bytes. Its own sha256/md5 is persisted before any upload. A rerun with the same key is skipped if the persisted file exists and matches.
  - *Self-audit:* run full-range BlazeFace over the output. Any detection marks the file "blur check failed", and the file cannot be uploaded.

### 5.3 Storage in Firebase / GCS

- **Object path:** `users/{uid}/sessions/{sessionId}/video/{deviceId}-{variant}-{key16}.mp4`. Here `key16` is the first 16 hex of the source sha256 for `original`, and of `sha256(sourceSha256 + deidAlgoVersion)` for `deid`. Custom metadata: `{sourceSha256, variant, deidAlgoVersion, frameCount}`.
- **Storage rules** (to verify in the emulator):
  - `create`: owner, `request.resource.size < 300 MB`, `contentType == 'video/mp4'`, the name matches the metadata key, and `resource == null`.
  - `delete`: owner.
  - `read`: owner.
  - `update` (metadata only): denied.
  - `users/{uid}/sessions/{sid}/pose/**`: owner read, writes only by the service account.
- **Byte verification.** After upload, or on the "already uploaded?" check, compare the server-computed `md5Hash` from `getMetadata` [34] with the local MD5. The client-asserted metadata is not trusted.
- **Firestore.** One subdocument per video, `users/{uid}/sessions/{sid}/videos/{deviceId}_{variant}`, fields `{sourceSha256, objectSha256, md5, bytes, storagePath, fps, w, h, state, deidAlgoVersion, updatedAtEpochMs}`. Pose versions follow the same pattern under `.../poseVersions/{deviceId}_{modelId}`. This avoids the lost update that a `videos[]` array inside a whole-document `set()` would cause when two phones write the same trial. No download URLs are stored. `SessionSyncRecord` itself stays compatible.
- **Cloud jobs (optional).** The client writes `users/{uid}/jobRequests/{jobId}` with a plain create-only `set()` through the outbox (README D6, D10), where `jobId = sha256(uid, type='pose_hq', sorted input sha256s, pipelineVersion, canonical params)` and contains no `sessionId` or `deviceId` (README D9). `deviceId` and `modelId` travel inside `params`. `jobs/{jobId}` is server-only (D6). `PERMISSION_DENIED` on a re-tap means "already submitted" and is shown that way. Eventarc -> Workflows starts a Cloud Run (GPU) job execution [40]; there is no Cloud Tasks hop (README D7). The worker wins a lease on `jobs/{jobId}` before computing, writes outputs under `users/{uid}/jobs/{jobId}/out/{attempt}/` with `ifGenerationMatch=0` (README D4), and commits the job state in a fenced transaction.
- **Plan and retention.** Requires Blaze [37]. Retention or lifecycle days per variant are an open question.

### 5.4 UI

- **Settings:** Record video (on/off); Frame rate (only the supported list); Upload video (Off / De-identified / Original); Wi-Fi only; Storage used by videos.
- **Sessions screen:**
  - player with an in-pipeline skeleton (E2);
  - frame step ±1 (scrubbing mode [29]); 0.25x and 0.5x speed;
  - a "Live pose" / "Every-frame pose" badge and toggle;
  - an upload banner with byte percentage, Cancel and Retry;
  - size per trial; "Delete video only".
- **Two-phone trials:** both views side by side, aligned by sensor timestamp plus the existing hub/guest clock offset when both phones report `SENSOR_INFO_TIMESTAMP_SOURCE_REALTIME` [20], and by cross-correlation otherwise.

### 5.5 Export

- **Raw keypoints (per camera):** unfiltered, one row per frame `{sensorTsNs, ptsUs, x_px, y_px, conf}...`, taken from the active dense pose version. This is the equivalent of OpenCap's `pose_pickle`.
- **Video files:** MP4 original, MP4 de-identified, and optionally "video with skeleton" through Transformer + `CanvasOverlay` [27][28], shared through FileProvider.

### 5.6 Idempotence

1. **Local files.** A recording is a `.part` until Finalize succeeds, then it is renamed. A crash never leaves a half file that looks complete. Hashes are computed once and stored, and every later step is keyed by them.
2. **Work.** WorkManager unique names with KEEP. A Room table `video_assets` with primary key `(sessionId, deviceId, variant)` holds `{sourceSha256, objectSha256, md5, bytes, localPath, storagePath, uploadSessionUri, bytesSent, state, attempt, nextAttemptAt}`. The outbox gains a dedupe key `(kind, entityId)` so repeated saves collapse into one row.
3. **Upload.**
   - *Already uploaded?* Before sending, call `getMetadata` on the target path. If the object exists and its `md5Hash` matches, mark the row uploaded and write the Firestore subdoc without sending bytes.
   - *Resume.* The session URI is persisted in Room and resumed after process death. If the session is more than 7 days old [33], or the local hash differs, restart from byte 0 at the same path.
   - *Races.* Create-only rules stop two workers from overwriting each other. The loser receives a permission error, then runs the md5 check.
4. **Firestore.** Per-video subdocs mean each writer touches only its own document. Replays write identical content. Last-writer-wins by `updatedAtEpochMs` applies per subdoc.
5. **Derived files.** The de-identified variant is keyed by `(sourceSha256, deidAlgoVersion)`. A new algorithm version uploads a new object and then deletes the superseded one, with 404 counting as success. So each trial and variant has exactly one live object.
6. **Cloud jobs.** A deterministic job id with create-only rules dedupes taps. The server checks the output first and uses the event ID, because delivery is at-least-once [41]. Outputs are content-addressed, so a rerun with the same model and video does nothing.
7. **Delete.** A tombstone on the session doc, then Storage deletes in which 404 counts as success.
8. **Backup and restore.** `dataExtractionRules` and `fullBackupContent` must keep sessions and the database under 25 MB. Over quota, nothing is backed up [43]. On start, the app reconciles `video_assets` rows whose `localPath` is missing to "Video not on this phone", plus "Download" if `storagePath` is set.

### 5.7 Latency budget

Targets are for a 720p60, 30 s trial on a 2022-or-newer mid- or high-tier phone. The numbers are our targets, to be measured, unless a source is cited.

| Step | Target | Basis |
|---|---|---|
| Stop to MP4 finalized | ≤ 1 s | unsourced; measure from `VideoRecordEvent.Finalize` |
| Finalize to trial visible with thumbnail | ≤ 2 s | hashing about 30 MB streams in the background; the thumbnail goes first |
| Tap Play to first frame with skeleton | ≤ 500 ms | unsourced; local file |
| Frame step | ≤ 150 ms | unsourced; depends on keyframe interval and scrubbing mode [29] |
| Dense pass, 60 fps, 30 s (1800 frames) | ≤ 100 s (about 3.3x real time) | Heavy about 19 FPS on Pixel 3 GPU [22] gives 95 s; Lite/Full on newer phones should beat it (unsourced) |
| Dense pass, 240 fps, 15 s (3600 frames) | ≤ 200 s; above that, offer the cloud re-run | same anchor: about 190 s |
| De-identify transcode | ≤ 1x clip duration plus the detector pass | unsourced; hardware encoder |
| Upload | bytes / uplink | 8 Mbps × 30 s ≈ 30 MB, so about 24 s at 10 Mbps (arithmetic) |
| Second phone sees the cloud badge | ≤ 5 s after upload completes | unsourced; Firestore listener |
| Cloud re-run | about 60 s after upload | about 5 s instance start [39] + download + inference (RTMPose-m 430+ FPS on GTX 1660 Ti [23]; L4 unsourced) |

Storage per trial at the chosen bitrates (arithmetic):

- 720p60 at 8 Mbps: about 60 MB/min.
- 120 fps at 16 Mbps for 30 s: about 60 MB.
- 240 fps at 24 Mbps for 15 s: about 45 MB.

For comparison, Android's playback table recommends 2 Mbps for 720p30 [44]. That rate is too low for fast motion.

## 6. Acceptance behaviors

1. With Record video on and 60 fps chosen, record a 10 s squat and tap Stop. Within 3 s, Sessions shows the trial with a video thumbnail, its size in MB and "60 fps".
2. Open the trial and tap Play. The camera video plays with the skeleton drawn on the body. Pause and step frame by frame through the fastest part of the knee bend: in every frame the skeleton sits on the joints.
3. Each frame-step press advances exactly one video frame. The time shown changes by about 16.7 ms at 60 fps, 8.3 ms at 120 fps and 4.2 ms at 240 fps.
4. Recording stops by itself, with "Recording finished at the N s limit", at 60 s for 60 fps, 30 s for 120 fps and 15 s for 240 fps. The saved duration matches the limit within one frame. (The CameraX docs do not guarantee this precision; check it with this test.)
5. A phone with no high-speed support offers only 30/60 fps. On a phone that supports 120 or 240 fps, the capture screen says "Skeleton appears after you stop". After Stop, "Finding pose in every frame" finishes within the budget in 5.7 or offers "Re-run in cloud". Playback then shows a skeleton on every frame.
6. A new trial first shows a "Live pose" badge, which switches to "Every-frame pose" when the dense pass finishes. Both versions can be toggled. Running "Re-run pose" again with the same model adds no duplicate version.
7. With Upload video set to De-identified and airplane mode on, the trial shows "Video waiting to upload". With the network back, a banner shows a rising percentage that ends in "Uploaded".
8. Force-stop the app at about 50% of an upload and reopen it within a day. The upload resumes near 50%, not 0%.
9. "Cancel upload" stops the banner, and the trial shows "Video on this phone only". Listing the Storage bucket shows no object for that trial. A later "Upload" completes normally.
10. Tapping Upload or Retry repeatedly on an uploaded trial finishes immediately without the progress bar running. The bucket holds exactly one object for that trial and variant, checked by listing the prefix.
11. Sign in with the same account on a second phone. The trial shows a cloud badge within 5 s of the first phone's "Uploaded". Measure this with both screens in one external camera recording. Play streams the de-identified video with the skeleton.
12. Download the uploaded de-identified file and run full-range BlazeFace over every frame: zero face detections. A manual review of 30 sampled frames, including side-on and walking-away segments, shows no recognizable face. On the recording phone the original plays unblurred. "Video (de-identified)" from the export sheet is the blurred file.
13. If the de-identified file fails its self-audit, the trial shows "Blur check failed: not uploaded", and nothing appears in the bucket.
14. Deleting a trial removes its video. "Storage used by videos" drops by that size. When online, the cloud object is gone and the trial disappears from the second phone within a minute.
15. "Raw keypoints (per camera)" exported after the dense pass has one unfiltered row per video frame with a timestamp column. The row count equals the frame count that `MediaExtractor` reports for the MP4.
16. In a two-phone 60 fps trial, Sessions plays both views side by side. A hand clap lands on the same frame in both views, within one frame. Check this by stepping to the first frame where the hands touch in each view.
17. After a Google backup and restore onto a new phone, sessions appear and each video shows "Video not on this phone". Uploaded videos show "Download".
18. On a phone where the three-use-case bind fails, recording falls back to the ladder in 5.1 step 2 with the stated notice, and the app does not crash.

## 7. How this beats OpenCap

- **Live skeleton and immediate replay.** OpenCap shows only the preview until the server finishes, which PLOS puts at about 2 minutes for kinematics [1]. KineticCap shows the skeleton during capture. A video-plus-skeleton replay is ready seconds after Stop, with no network.
- **Dense pose on the phone, including 120/240 Hz.** No upload is needed for any capture rate.
- **Frame alignment.** Pose samples carry the camera sensor timestamp of the frame they came from [13][20], checked against the MP4 sample table. OpenCap aligns per camera on the server [1].
- **Time limit enforcement.** The Recorder finalizes at the limit on the device [15]. OpenCap's web client polls every 500 ms and compares whole seconds [5].
- **Privacy by default.** Only an on-device, self-audited, face-blurred copy leaves the phone by default, and only on opt-in. OpenCap's public code shows no blurring step, and where its blurring happens is unsourced.
- **Upload reliability.** KineticCap uses byte-level progress, resumable sessions valid for a week [33], content-addressed create-only objects, and server-side md5 verification. In the 2023 public snapshot of OpenCap's API, uploads are single presigned POSTs with 1200 s expiry under random uuid4 keys, and results are replaced by delete-then-post [2][7]. Current OpenCap production behavior is unsourced, so this comparison is with that snapshot. OpenCap's banner counts videos uploaded, not bytes [6].
- **Platform.** KineticCap runs on Android. OpenCap capture is iOS-only [1].
- **Optional cloud models.** These use Apache-licensed code with cleared checkpoints, avoiding OpenPose, which OpenCap's own viewer labels non-commercial [4].

## 8. Risks and open questions

Risks:

- **Stream sharing cost.** It may lower live pose below today's 22-28 fps (prior audit figure) or worsen thermal throttling. Some devices will not bind all three use cases [9][10]. Test the fallback ladder on the reference tablet and on low-end phones.
- **Per-frame timestamp log.** No document guarantees one encoded sample per logged timestamp, or how sensor timestamps map to MP4 PTS. The design validates the log and falls back to PTS-offset alignment.
- **High-speed limits.** High-speed trials cannot carry per-frame sensor timestamps through an effect [18], and coverage across Android phones is unsourced. On `SENSOR_INFO_TIMESTAMP_SOURCE_UNKNOWN` devices, two-phone sync depends on cross-correlation [20].
- **Missed faces.** Face blur can miss faces turned away or occluded [32]. One missed frame in an uploaded file is a privacy incident, so the self-audit gate and the fail-closed head box are both required.
- **Phone storage.** About 60 MB per minute at 720p60 and 8 Mbps. A storage meter and a retention policy are needed.
- **Cost.** Blaze is required [37]. Cross-device streaming incurs egress. GPU instances bill for their whole lifetime [39].
- **Health data.** Patient video may fall under HIPAA or GDPR special-category rules. Compliance of this Firebase setup is not verified.
- **Download URL semantics.** Whether `getDownloadUrl` tokens bypass rules is unsourced in [38]. The design defaults to authenticated downloads.
- **RTMPose checkpoint terms.** Training-dataset terms are unchecked [24].
- **Old sessions.** They keep analyzer-entry timestamps, so mixed-session tools must tolerate both kinds.
- **Repo churn.** Changes to `CameraPoseController`, `MocapViewModel`, the Room schema and the outbox will conflict with the other session's ongoing edits.

Open questions:

1. Should Record video default to on? Should upload default to Off or De-identified? Should we copy OpenCap's four-choice consent screen [4]?
2. Audio: off by default (it needs `RECORD_AUDIO`)?
3. What retention applies on the phone (N GB cap, or delete originals after upload), and what lifecycle days apply in the bucket per variant?
4. Which default codec and bitrate: H.264 or HEVC (HEVC needs CameraX 1.7.0 [16][19]), at what bitrate for fast motion? Can the keyframe interval be set for frame stepping?
5. Is the measured live-pose fps under stream sharing acceptable, or is option B worth the rewrite?
6. Do we certify specific phone models for 120/240 fps? What measured dense-pass speed triggers the cloud offer?
7. Should originals ever be uploaded? If so, under which compliance posture (BAA, region pinning)?
8. Which cloud models (whole-body with foot keypoints), and are their checkpoints cleared for commercial use?
9. If a web viewer is planned, it needs an access model, CORS and URL policy for video.
10. Does `resource == null` on `create` reliably block overwrites? Check in the emulator.
11. Should Android depth capture (the counterpart of OpenCap's LiDAR option) be stored alongside video? Handled by another topic.

## 9. Verification notes

Each item below names what the skeptic refuted or flagged, and how this file resolves it.

- **Blaze date: refuted.** The research tied 2026-02-03 to "new default buckets require Blaze". Per [37], 2026-02-03 is when Spark projects lost all Cloud Storage access. The Blaze requirement for a new default bucket has no stated start date, and `firebasestorage.app` naming applies to buckets created after September 2024. Corrected in 3 (G).
- **BlazeFace full-range: refuted.** The research called its figures unsourced. The model card [32] gives about 5 m, at least 5% face size, 98.9-99.3% recall, about 90 FPS on a Pixel 3 GPU and Apache-2.0. Option F now uses full-range.
- **Cloud Run jobs GPU: refuted.** The research said jobs GPU support was unstated. It is documented [40]. Option H now prefers a job for batch work. The research's "GA" label was removed because neither GPU page states a launch stage.
- **OverlayEffect as a per-encoded-frame log: unsupported.** Kept only as a validated hint, with a Camera2Interop CaptureCallback added as the preferred logger. It cannot be used in high-speed sessions, because `CameraEffect` is not supported there [18]. High-speed trials align by PTS.
- **Mirror mode: design problem.** The high-speed VideoCapture must not set mirror mode [18]. The high-speed path now builds its own VideoCapture.
- **"Transmuxing is skipped whenever effects are applied": unsupported.** Restated as implied, not stated [27].
- **"Skeleton cannot drift" with a Compose overlay: unsupported.** Playback now uses an in-pipeline `CanvasOverlay` [28]. The Compose overlay is kept only for paused or frame-step states.
- **Frame step ≤ 100 ms: unsupported.** It is now a ≤ 150 ms target to measure, with scrubbing mode [29] named as the mechanism.
- **Dense pass ≤ 1x clip duration: unsupported.** Replaced by targets derived from the only sourced anchor [22] (about 3.3x real time at 60 fps), with a cloud offer above about 200 s.
- **Storage rules create/update: design problem.** Removed "deny update of content". Overwrite protection rests on `resource == null` on `create`, which must be verified in the emulator. Byte verification uses server-side `md5Hash` [34], not client-asserted sha256.
- **Lost update from `videos[]` in a whole-document `set()` across two phones: design problem.** Replaced with per-video subdocuments.
- **Content addressing of the de-identified variant: design problem.** Now keyed by `(sourceSha256, deidAlgoVersion)`, with superseded objects deleted.
- **Stale OpenCap API source: correction.** [2][3] are a 2023-05-04 third-party copy. Upload-mechanism claims are labelled as describing that snapshot.
- **OpenCap upload banner: correction.** It counts videos uploaded, not bytes [6].
- **High-speed APIs experimental: correction.** They are experimental only in 1.5.x and stable from 1.6.0 [16]. The recommendation is to upgrade to 1.7.0.
- **HEVC choice: correction.** It needs Recorder `setVideoMimeType` from 1.7.0 [16][19].
- **Raw keypoints row count: design problem.** It holds only for the dense version. Acceptance 15 now names the dense version.
- **Backup and restore: design problem.** `dataExtractionRules` and start-up reconciliation are now required steps (5.6 item 8).
- **Cloud trigger: design problem.** Replaced the synchronous function call with Eventarc to Cloud Tasks or a Cloud Run job. `PERMISSION_DENIED` on a duplicate job is handled as "already queued".
- **Download URLs for health video: unsourced.** The default is now authenticated download.
- **Unobservable acceptance behaviors: design problem.** The face-blur check is now a detector pass with zero detections plus sampled manual review. The 5 s and clap checks now state a measurement method.
- **Confirmed by the skeptic:** stream-sharing wording [9], the Frame timestamp match [13], the binding wording [10], the duration and size limits [15], the high-speed constraints [18][19], the Camera2 tables [11], MediaPipe VIDEO mode and Heavy figures [21][22], RTMPose figures [23], resumable upload semantics [33], the rules fields [34][36], the Cloud Run L4 details [39], at-least-once delivery [41], `noBackupFilesDir` and the 25 MB quota [43], the 2 Mbps 720p30 table [44], all OpenCap viewer and PLOS facts [1][4][5], and all KineticCap code references (rechecked against the tree on 2026-12-03).

## Sources

1. Uhlrich et al., "OpenCap: Human movement dynamics from smartphone videos", PLOS Comput Biol 2023. https://journals.plos.org/ploscompbiol/article?id=10.1371/journal.pcbi.1011462
2. vi3itor/opencap-api (third-party copy, last push 2023-05-04), views.py. https://github.com/vi3itor/opencap-api/blob/HEAD/mcserver/views.py
3. vi3itor/opencap-api, models.py. https://github.com/vi3itor/opencap-api/blob/HEAD/mcserver/models.py
4. opencap-viewer, Neutral.vue. https://github.com/opencap-org/opencap-viewer/blob/HEAD/src/components/pages/Neutral.vue
5. opencap-viewer, Session.vue. https://github.com/opencap-org/opencap-viewer/blob/HEAD/src/components/pages/Session.vue
6. opencap-viewer, UploadStatusBanner.vue. https://github.com/opencap-org/opencap-viewer/blob/HEAD/src/components/ui/UploadStatusBanner.vue
7. opencap-core, utilsServer.py. https://github.com/opencap-org/opencap-core/blob/HEAD/utilsServer.py
8. opencap-core, utils.py. https://github.com/opencap-org/opencap-core/blob/HEAD/utils.py
9. CameraX architecture. https://developer.android.com/media/camera/camerax/architecture
10. CameraX video capture. https://developer.android.com/media/camera/camerax/video-capture
11. Camera2 CameraDevice reference. https://developer.android.com/reference/android/hardware/camera2/CameraDevice
12. OverlayEffect reference. https://developer.android.com/reference/androidx/camera/effects/OverlayEffect
13. Frame reference. https://developer.android.com/reference/androidx/camera/effects/Frame
14. Recorder.Builder reference. https://developer.android.com/reference/androidx/camera/video/Recorder.Builder
15. FileOutputOptions.Builder reference. https://developer.android.com/reference/androidx/camera/video/FileOutputOptions.Builder
16. CameraX release notes. https://developer.android.com/jetpack/androidx/releases/camera
17. Android Developers Blog, "High-speed capture and slow motion" (2025-10). https://android-developers.googleblog.com/2025/10/high-speed-capture-and-slow-motion.html
18. HighSpeedVideoSessionConfig reference. https://developer.android.com/reference/androidx/camera/video/HighSpeedVideoSessionConfig
19. Recorder reference. https://developer.android.com/reference/androidx/camera/video/Recorder
20. CameraCharacteristics SENSOR_INFO_TIMESTAMP_SOURCE. https://developer.android.com/reference/android/hardware/camera2/CameraCharacteristics#SENSOR_INFO_TIMESTAMP_SOURCE
21. MediaPipe Pose Landmarker guide. https://developers.google.com/edge/mediapipe/solutions/vision/pose_landmarker
22. MediaPipe Pose Landmarker Heavy model card. https://huggingface.co/litert-community/MediaPipe-PoseLandmarker-Heavy
23. Jiang et al., "RTMPose", arXiv:2303.07399. https://arxiv.org/abs/2303.07399
24. MMPose repository. https://github.com/open-mmlab/mmpose
25. MediaPipe repository. https://github.com/google-ai-edge/mediapipe
26. Media3 VideoFrameMetadataListener reference. https://developer.android.com/reference/androidx/media3/exoplayer/video/VideoFrameMetadataListener
27. Media3 Transformer transformations. https://developer.android.com/media/media3/transformer/transformations
28. Media3 CanvasOverlay reference. https://developer.android.com/reference/androidx/media3/effect/CanvasOverlay
29. Android Developers Blog, "Media3 1.8.0 – What's new" (2025-08). https://android-developers.googleblog.com/2025/08/media3-180-whats-new.html
30. MediaPipe Face Detector guide. https://developers.google.com/edge/mediapipe/solutions/vision/face_detector
31. BlazeFace Short-Range model card. https://huggingface.co/litert-community/MediaPipe-FaceDetector-BlazeFace-Short-Range
32. BlazeFace Full-Range model card. https://huggingface.co/litert-community/MediaPipe-FaceDetector-BlazeFace-Full-Range
33. Firebase Storage, Upload files on Android. https://firebase.google.com/docs/storage/android/upload-files
34. Firebase Storage rules conditions. https://firebase.google.com/docs/storage/security/rules-conditions
35. Firebase Storage rules core syntax. https://firebase.google.com/docs/storage/security/core-syntax
36. Firebase rules.String reference. https://firebase.google.com/docs/reference/rules/rules.String
37. Firebase Storage FAQ on changes announced September 2024. https://firebase.google.com/docs/storage/faqs-storage-changes-announced-sept-2024
38. Firebase Storage, Download files on Android. https://firebase.google.com/docs/storage/android/download-files
39. Cloud Run GPU for services. https://docs.cloud.google.com/run/docs/configuring/services/gpu
40. Cloud Run GPU for jobs. https://docs.cloud.google.com/run/docs/configuring/jobs/gpu
41. Cloud Functions for Firebase, retries. https://firebase.google.com/docs/functions/retries
42. Cloud Functions for Firebase, Cloud Storage triggers. https://firebase.google.com/docs/functions/gcp-storage-events
43. Android Auto Backup. https://developer.android.com/identity/data/autobackup
44. Android supported media formats. https://developer.android.com/media/platform/supported-formats
45. UseCaseGroup.Builder reference. https://developer.android.com/reference/androidx/camera/core/UseCaseGroup.Builder
46. opencap-viewer, staffAccess.js. https://github.com/opencap-org/opencap-viewer/blob/HEAD/src/util/staffAccess.js
47. androidx/media repository. https://github.com/androidx/media
