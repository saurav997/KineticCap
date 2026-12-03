# Depth sensing on Android as OpenCap's LiDAR counterpart

Status: research, not built. Date: 2026-12-04. Part of the OpenCap parity research (see README.md in this folder).

Scope: what OpenCap does with iPhone LiDAR, what Android offers instead (ARCore Depth raw and smoothed, Camera2 DEPTH16 time-of-flight, dual-pixel, learned metric depth, a one-off ARCore ground sweep, two-phone triangulation), and an end-to-end design for an opt-in "Depth assist" that feeds KC-Refine (05-monocular-3d.md). The design covers capture, storage in Firebase per 14-firebase-target.md, idempotence, export in OpenCap's own depth layout, and a latency budget. The README's wave plan calls this W5.6 and makes it depend on W3.4 (the KC-Refine build); this file keeps that ordering.

## 1. What OpenCap does

**Capture.** The OpenCap web app has a "Use LiDAR during recording" toggle. Its dialog says "Only iPhones with a LiDAR sensor will capture depth data. Any other phones will record normal RGB video instead" and that LiDAR is available on the iPhone 12 Pro / 12 Pro Max and later Pro and Pro Max models (LidarToggle.vue:53-56, Neutral.vue:398) [1][2].

**Who can use it.** Only staff or testers see the toggle (`canShowLidarToggle({groups})`, Neutral.vue:531, :685-686) [2].

**Frame-rate lock.** Turning LiDAR on caps capture at 60 fps (`lidarMaxFramerate: 60`, Neutral.vue:641), with the message "LiDAR can only caputure at 60 fps…" (typo in the source, :691-692). A 2000 ms cooldown applies when switching LiDAR on or off (`LIDAR_ENABLE/DISABLE_COOLDOWN_MS`, :534-535) [2].

**Storage.**
- The phone uploads a zip with one `.mov`, a `camera_matrix.csv`, and `depth_metadata.json` plus `depth.bin` [3].
- Depth is uint16 little-endian. Frames are length-prefixed or one blob, compressed with `deflate_raw`, `zlib`, `zlib_wrapped`, `lzma` or `none`, with an optional `horizontal_delta` predictor (`_decompressDepthBlob` utils.py:168-177, `_loadDepthFrames` :179-232) [3]. `_loadDepthFrames` requires every decoded frame to be exactly `width*height*2` bytes [3].
- The bundle loader requires exactly one `.mov` (`_findSingleMovFile` raises "No .mov file found in LiDAR zip bundle") [3].
- The server re-encodes depth as `depth_db.depthz`: magic `OCDEPTHDB1\n`, a JSON header, a vertical delta plus `shuffle16` transform, compressed with zstandard at `DEPTH_DB_LEVEL = 10` (utils.py:34-36, :248-279) [3].
- The re-zipped bundle is posted as trial result tag `lidar_data` after `deleteResult(... tag='lidar_data', device_id=...)`, so re-processing replaces the result instead of duplicating it [3].

**How depth is used.**
- `main.py` swaps `CamParams['intrinsicMat']` for `loadLidarIntrinsicMatrix(camera_matrix.csv)` when `useLidarIntrinsics` is set and the file exists (main.py:229-259) [4][5]. `downloadVideosFromServer` passes `use_lidar_intrinsics=isCalibration`, so this applies to calibration trials [3].
- Depth frames are loaded only inside `_compressDepthForDB` to be recompressed. No depth value enters triangulation, IK or the monocular pipeline [3][4][5]. The RGB `.mov` recorded through ARKit is processed like any other video, so the LiDAR capture path feeds the pipeline only through its video and intrinsics.
- OpenCap's LiDAR is today a data-collection feature plus an intrinsics source, not an accuracy feature.

**Apple side.** ARKit `sceneDepth` gives "the distance between a device's camera and objects or areas in the real world, including ARKit's confidence", captured by the LiDAR scanner every frame [6].

**Independent context (not re-fetched for this note, see section 9).** An iPhone 12 Pro LiDAR study reports about 1 cm accuracy on small objects, about ±10 cm on a large scene, about 5 m maximum range, and point density falling from about 7,225 to 150 points/m² between 0.25 and 2.5 m [7]. ARKit body tracking on a LiDAR iPad Pro scored a weighted MAE of 18.80 ± 12.12 deg against Vicon over 8 exercises (n = 10); the study does not isolate the contribution of depth [8].

## 2. What KineticCap does today (path:line refs)

KineticCap has no depth capture of any kind.

- **No ARCore.** `app/build.gradle.kts` has no ARCore dependency. It uses CameraX core, camera2, lifecycle and view (:98-101), MediaPipe `tasks-vision` 0.10.35 (:123) and `onnxruntime-android` 1.32.0 (:126); `minSdk = 26` (:14). No `arcore` or `DEPTH16` reference exists in `app/src/main`.
- **RGBA frames only.** `camera/CameraPoseController.kt` builds `ImageAnalysis` with `STRATEGY_KEEP_ONLY_LATEST` and `OUTPUT_IMAGE_FORMAT_RGBA_8888` in two bindings (:332-335 and :355-357).
- **Intrinsics are estimated** from `LENS_INFO_AVAILABLE_FOCAL_LENGTHS` with a 4.25 mm fallback (:382-383, default field at :38) and `SENSOR_INFO_PHYSICAL_SIZE` (:384). `LENS_INTRINSIC_CALIBRATION` is not read; 06-camera-calibration.md covers that.
- **Sensors.** `camera/DeviceSensorAndThermalMonitor.kt` reads gravity (:50) and thermal headroom (:143), not depth.
- **Every "depth" in the app is computed or invented:**
  - MediaPipe world-landmark Z, which is not metric camera depth (07-pose-models.md, 17-capture-qc.md).
  - `liftCoco17ToBlazePose33` (`ml/OnnxRtmPoseEngine.kt:527`), which synthesizes Z for the ONNX path (07-pose-models.md).
  - The synthetic `normZ = camDepth - camDist` in `ml/BiomechanicalReferenceSimulator.kt:270-280`.
- **Metric depth that does exist:** two-phone DLT triangulation (09-multi-camera.md). That is KineticCap's real depth sensor today.
- **Metric priors KC-Refine already plans without depth:** user height and mass, and the gravity floor normal (05-monocular-3d.md:78). Depth must add something beyond these to be worth building.
- **No storage slot.** The session JSON and the Firestore payload have no depth field. 14-firebase-target.md defines the content-addressed blob manifest this topic plugs into.
- **Earlier rejection.** 17-capture-qc.md option H (:116, :149) rejected ARCore Depth for the distance check because an AR session competes with CameraX. Section 4 keeps that rejection for the default capture path.

## 3. Options compared

| Option | Runs where | Code license | Weights license | Play Store usable | Accuracy | Latency | Maturity |
|---|---|---|---|---|---|---|---|
| A. ARCore Raw Depth (`RAW_DEPTH_ONLY`, or raw under `AUTOMATIC`), ARCore owns the camera | on-device | SDK sources Apache-2.0 [9]; binaries and runtime (Google Play Services for AR) under the ARCore Additional Terms [10] | n/a (closed runtime) | Yes, with `com.google.ar.core` = optional [11]; needs the in-app ARCore privacy disclosure [35] and the terms notice [10] | uint16 mm plus Y8 confidence (0 least, 255 most); invalid pixels 0; not every frame has new depth [12][14]. Most accurate 0.5-5 m [13]. Depth comes from device motion; static-camera and "moving people" gains are attributed to ToF merging, not to the ML path [13]. No published error on a moving person from a static phone (unsourced) | About half the compute of full depth [12]; absolute latency unpublished (unsourced) | Production API; body use unproven |
| B. ARCore full (smoothed) depth | on-device | as A | n/a | Yes | Every pixel filled, no confidence; "works best for static scenes" [14]; "not available if there are no tracked feature points" [17] | About 2x raw [12] | Production |
| C. Camera2 `DEPTH16` ToF stream, no ARCore | on-device | Android platform API | n/a | Yes | 13-bit mm range plus 3-bit confidence (0 = 100%, 1 = 0%, n → (n-1)/7) [18]. DEPTH_OUTPUT cameras must list lens pose, intrinsics and distortion, so registration to RGB is exact [19]; `DEPTH_IS_EXCLUSIVE` may force interleaving [20] | "Depth output operates at a slower frame rate than standard color capture" [19]; per-device fps unsourced | 10 ToF models, all 2019-2020 [16] |
| C2. Camera2 `DEPTH_JPEG` (dynamic depth) | on-device | platform API | n/a | Yes | Still images only [39] | n/a | Rejected for video |
| D. Dual-pixel depth | on-device in principle | research method | not released (unsourced) | No public API for the dual-pixel halves (unsourced; none in Camera2 docs read) | Recoverable "only up to some unknown affine transformation"; scenes 0.5-2 m [21] | unsourced | Rejected |
| E1. Depth-Anything-V2-Metric-Hypersim-Small, post-hoc | on-device (NPU/GPU) | Small model Apache-2.0 [22] | HF card apache-2.0 [24]; READMEs state no licence for metric checkpoints [22][26]; trained on Hypersim (CC BY-SA 3.0; scenes are purchased Evermotion assets) [25] | Blocked on legal review | Indoor, `max_depth` 20 [26]; on human keypoints at 2-5 m unsourced | Proxy: relative DA-V2-Small 518x518 on 8 Gen 3 NPU 34.2 ms float / 19.3 ms w8a16; 8 Gen 1 72.9 / 33.8 ms [27] | Research |
| E2. Metric-Video-Depth-Anything-Small | on-device (post-hoc) | Apache-2.0 for Small [23] | HF card apache-2.0 [24]; trained on Virtual KITTI and IRS [23]; Virtual KITTI 2 is CC BY-NC-SA 3.0 per its terms page [36] (not re-fetched) | Blocked: NonCommercial training data | δ1 KITTI 0.877, NYUv2 0.850 [23] | No mobile figure; 32-frame windows (unsourced on phone) | Research |
| E3. MoGe-2 ViT-S (metric point map) | on-device (post-hoc) | MIT (DINOv2 parts Apache-2.0) [38] | HF card MIT [38]; training-data licences unchecked | Pending training-data check | Metric point map and depth [38]; on bodies unsourced | unsourced | Research |
| F. Two-phone DLT depth (built) | on-device, LAN | KineticCap | n/a | Yes | Metric by geometry; depends on baseline and calibration (09-multi-camera.md, 06-camera-calibration.md) | Live today | Shipped |
| G. Cloud depth on a GCP GPU (PromptDA, DA3METRIC-LARGE, MoGe-2 ViT-L; Metric-VDA-Large and Depth Pro excluded) | cloud (15-gcp-compute.md) | PromptDA Apache-2.0 [28]; DA3 per [37]; MoGe MIT [38]; Depth Pro Apple sample-code licence [29] | PromptDA vitl apache-2.0 [24]; DA3METRIC-LARGE apache-2.0 [37]; MoGe-2 vitl MIT [38]; Metric-VDA-Large cc-by-nc-4.0 [24]; Depth Pro apple-amlr [29] | Server side only; training data of DA3 and MoGe-2 unchecked | PromptDA turns 192x256 ARKit LiDAR into 4K metric depth [28]; on ARCore raw depth or bodies unsourced | 15-gcp-compute.md budgets; model figures unsourced | Not needed for v1 |
| H. ARCore Recording and Playback | on-device | as A | n/a | Yes | Records camera, IMU and tracking to MP4; default CPU track 640x480; recorded depth track "should only be used for preview purposes" [33]. Whether playback re-runs the Depth API is unsourced | n/a | Production API |
| I. ARCore setup sweep for a metric floor | on-device | as A | n/a | Yes | Before mounting, the user sweeps the phone 2-3 s; ARCore gets parallax on a static scene (its best case [13]) and returns a floor plane and the phone's height above it. Tracking continuity after the phone is set on a tripod is unsourced | One-off, a few seconds | Production API; use unproven |

Notes on the table:
- Device coverage. On 2026-12-04, 1,405 of 1,839 rows of Google's device tables contain "Depth API" (the rows include duplicates and the China and iOS tables). There are 11 ToF rows for 10 models (Galaxy S10 5G appears twice). 60 fps under ARCore is listed for 9 rows: Pixel 2, 2 XL, 3, 3 XL (fixed focus at 60 fps), 4, 4 XL, 5, 5a 5G and Mi 11 Ultra [16]. Everything else runs at 30 fps (unsourced default).
- Depth resolution. No ARCore page gives a raw-depth resolution; the raw-depth guide says only "at GPU aspect ratio, in native orientation" [12]. The 160x120 figure from DepthLab [15] could not be verified (paywalled) and is used below only for size arithmetic.
- The Qualcomm latency figures are for the relative-depth DA-V2-Small checkpoint, used as a proxy for the same ViT-S backbone. The Qualcomm card's MIT tag defers to the original implementation's licence; redistributing a Qualcomm-compiled binary may also fall under AI Hub terms (unchecked) [27].

## 4. Recommendation

**On-device only. No cloud path in v1. Spike before design: one day of measurement decides whether Depth assist is built at all.**

1. **Day-1 feasibility spike (go/no-go).** Run Google's `raw_depth_java` sample, or a minimal fork that logs per-pixel validity, on a tripod while a person walks 2-5 m away, on one non-ToF Pixel and one ToF Galaxy (S20+ or Note10+). Google's own wording argues against the non-ToF case: depth "becomes available when the user moves their device" [13], `AUTOMATIC` "works best for static scenes" [14], and it is ToF merging that "enables depth even when the camera is not moving" and gives "better depth… in dynamic scenes with moving people" [13]. If confident raw-depth pixels cover the torso in fewer than half the frames on the non-ToF phone, stop A for non-ToF phones and go to step 2 only.
2. **Option I first: the setup-sweep metric floor.** It plays to ARCore's strength (static scene, moving device) and needs no camera-stack rewrite during the take: a short ARCore session before recording, then CameraX as today. It gives KC-Refine a metric floor plane and camera height, which with gravity and foot contact pins vertical placement and scale. MetricPose's RGB-Ground mode cut camera-local joint error by 31.00% against SAM 3D Body, compared with 12.16% for RGB alone and 54.61% for RGB-D [30], which suggests ground geometry delivers much of the metric-placement gain. Whether this beats the floor normal from gravity plus user height that KC-Refine already uses (05-monocular-3d.md:78) is the thing to measure.
3. **Option A, ARCore raw depth, as an opt-in "Depth assist" in Labs**, only if the spike passes on at least one phone class. Declare `com.google.ar.core` = optional so the Play listing is unaffected [11], probe `isDepthModeSupported` at runtime [14], and switch capture from CameraX to an ARCore session only while the toggle is on. The default CameraX path is unchanged, so 17-capture-qc.md option H stays rejected for the default path; this file disagrees with H only for an explicit opt-in mode. 17's distance check keeps its existing method whenever Depth assist is off.
4. **What depth is for.** A measurement prior, not a new pose source:
   - a live subject-distance chip that feeds 17-capture-qc.md's distance check when available;
   - a sparse per-keypoint depth track (robust median of confident pixels near each 2D keypoint);
   - a robust depth residual in KC-Refine that constrains pelvis translation along the optical axis and global scale.
5. **What the evidence supports.** No published study shows smartphone depth fused with 2D keypoints improving joint angles over OpenCap, and OpenCap itself never uses LiDAR depth for kinematics [3][4]. The nearest evidence is about metric position: MetricPose (figures above) [30] and AugLift's 10.1% lower cross-dataset MPJPE from monocular-depth descriptors [31]. Expect gains in pelvis translation and scale, and small or no gains in joint angles.
6. **Ship gate for leaving Labs** (thresholds are proposals, not sourced). On at least two ARCore-depth phones, tripod-static phone, moving subject at 2-5 m, compared with KC-Refine using height, mass and floor prior but no depth:
   - keypoint depth valid on the torso in at least 60% of frames;
   - pelvis-position MAE against two-phone DLT (option F, 09-multi-camera.md) at least 30% lower;
   - no rotational-DOF regression above 1 deg, measured with 04-validation-benchmark.md.
7. **Option C (direct DEPTH16)** is a research probe only: ARCore already merges ToF where present [13], and the hardware is legacy [16].
8. **Option E** is a later spike for phones without ARCore depth, at low weight, and is **blocked on licence review**: E1 for Hypersim's ShareAlike terms and purchased assets [25]; E2 for NonCommercial Virtual KITTI training data [23][36]; E3 for MoGe-2's unchecked training data.
9. **Rejected:** C2 (stills only), D (affine ambiguity, no API), G (nothing in v1 needs a server; DA3METRIC-LARGE and PromptDA remain candidates for an opt-in research re-processing job).
10. **Store and sync.** Always store the sparse keypoint-depth track. Store the raw depth stream only with an explicit "Keep raw depth (research)" option, and export it in OpenCap's `depth_metadata.json` + `depth.bin` layout so `_loadDepthFrames` can read it [3].

## 5. End-to-end design

### 5.1 Capability probe

Run at app start and when Settings opens. Cache in Room and in `users/{uid}/devices/{installationId}` (device-local settings, 14-firebase-target.md).

- `ArCoreApk.checkAvailability` (AR Optional) [11].
- In a throwaway session: `isDepthModeSupported(RAW_DEPTH_ONLY)` and `(AUTOMATIC)` [14].
- Camera configs with `getDepthSensorUsage`, `getFpsRange` and CPU image size [32].
- Camera2: cameras listing `DEPTH_OUTPUT`, `DEPTH_IS_EXCLUSIVE`, `LENS_POSE_*` and `LENS_INTRINSIC_CALIBRATION` [19][20].
- Result: `DepthCapability {arcoreDepth: NONE|MOTION|TOF, maxFps, cpuImageSize, probedAt, playServicesArVersion}`. Depth assist is shown only when `arcoreDepth != NONE`; otherwise Settings reads "Depth not supported on this phone".
- The client compares the new capability with the cached one and writes to Firestore only when it differs, so an unchanged probe costs no write.

### 5.2 ARCore disclosure

Before the first ARCore session (probe, sweep or Depth assist), show the notice Google requires on the main menu or a notice screen: "This application runs on Google Play Services for AR (ARCore), which is provided by Google and governed by the Google Privacy Policy" [35]. The app's terms must also say the app includes ARCore functionality provided by Google [10]. The Play Data safety implications of Google processing camera data are unchecked (section 8).

### 5.3 Setup sweep (option I)

A short ARCore session before recording: the user sweeps the phone for 2-3 s, ARCore detects a horizontal plane, and the app stores `floor {normal, heightAboveFloorM, planeExtentM, trackingState, arcoreVersion}` in the session. Then the session closes and CameraX records as today. If the phone is moved after mounting, the gyro static-camera check (05-monocular-3d.md) marks the floor stale.

### 5.4 Capture with Depth assist (option A)

New `camera/ArDepthCaptureController.kt` behind the same interface as `CameraPoseController`.

- **Session.** One ARCore session with `DepthMode.RAW_DEPTH_ONLY` (or `AUTOMATIC` if the chip needs smoothed depth), choosing the largest CPU image config that also supports depth. The default recorded CPU image is 640x480 [33]. That is probably enough for pose input (MediaPipe runs at 256x256, RTMPose-m at 256x192, 07-pose-models.md), but it is poor for recorded video (08-session-video.md). SharedCamera can add a Camera2 surface; mid-tier phones may support only one extra YUV stream, and extra surfaces raise the performance load [34]. Depth together with SharedCamera is undocumented (unsourced) and is an open question.
- **Frame rate.** The HUD shows measured fps. Turning depth on locks fps to the config's range, the same idea as OpenCap's 60 fps lock [2]. Only 9 listed rows reach 60 fps [16].
- **Per frame, on the analysis thread:**
  1. Acquire the CPU image and run MediaPipe or RTMPose as today.
  2. Acquire raw depth. It is new only when its timestamp equals the frame timestamp [12]; otherwise skip steps 3-4.
  3. Map each 2D keypoint from CPU-image pixels to the depth image with `Frame.transformCoordinates2d(IMAGE_PIXELS → TEXTURE_NORMALIZED)` and scale to the depth image size. The raw depth is at GPU aspect ratio in native orientation [12], which may differ from the CPU image's aspect, so the crop is handled by that transform [17].
  4. In a 5x5 window, keep pixels with confidence ≥ `confMin` (start at 128 of 255, tunable). Record the median, `nValid` and MAD.
  5. Append one fixed-size little-endian record to `kpdepth.kcd.tmp`, **only for frames with new depth**: `poseFrameTsNs i64, depthTsNs i64`, then for each of 33 joints `{zMm u16, conf u8, nValid u8}` = 148 B. At most 300 records per 10 s at 30 fps, about 44 KB (arithmetic). Because stale depth is never written, KC-Refine cannot over-weight it.
  6. Optional research stream: depth frames go to `depth.bin.tmp` and confidence frames to `confidence.bin.tmp`, separately, each frame length-prefixed, compressed on a background executor (5.6). Depth and confidence must never share a file: `_loadDepthFrames` rejects any frame not exactly `width*height*2` bytes [3]. At an assumed 160x120 [15], depth is 38,400 B/frame raw and confidence 19,200 B/frame, about 17.3 MB per 10 s at 30 fps before compression (arithmetic).
- **Intrinsics.** Write `Camera.getImageIntrinsics()` (CPU-image intrinsics) once per take to `camera_matrix.csv` as a 3x3, as OpenCap does [5], and record `intrinsicsOf: 'cpuImage'` in the session. If the recorded video does not come from the CPU stream, its intrinsics are written separately (06-camera-calibration.md); OpenCap consumers must get the matrix that matches the video.
- **Live chip.** The median depth of valid shoulder and hip samples shows as "Subject 3.1 m" at 4 Hz and feeds 17-capture-qc.md's distance rule.

### 5.5 Storage in Firebase and GCS

Extends 14-firebase-target.md.

- On stop: AtomicFile-finalize each `.tmp`, sha256 the final bytes, write Room blob rows with `kind = kpdepth | depthRaw | depthConf | camMatrix`.
- Trial manifest: `blobs.kpdepth {sha256, size, codec:'kcd-kpdepth-v1', schemaVersion}` and, when kept, `blobs.depthRaw`, `blobs.depthConf`, `blobs.camMatrix`.
- Typed session field: `depth {source:'ARCORE_RAW'|'ARCORE_TOF'|'NONE', confMin, sampleWindow, fpsMeasured, depthFps, validFractionTorso, depthSize, intrinsicsOf, arcoreVersion}` and `floor {...}` from 5.3.
- Storage paths: `kpdepth` and `camMatrix` use the existing `users/{uid}/blobs/sha256/{hex}`. Raw depth and confidence use `users/{uid}/blobs/sha256/{hex}.depth`, so a `matchesSuffix: .depth` lifecycle rule can treat them like video [14-firebase-target.md :112, :152]. This needs the Storage rule in 14 to accept the `.depth` suffix, with a size cap (proposal: 200 MB) and contentType `application/octet-stream`. These belong in 14's rules block, which also closes 13-firebase-audit.md F12 (no size or contentType limits) for this kind.
- Raw blobs are LOCAL_ONLY unless "Keep raw depth (research)" is on; then they upload like video (user-initiated data transfer job on API 34+, otherwise WorkManager, per 14-firebase-target.md).
- Firestore rules admit the typed `depth` and `floor` maps with `keys().hasOnly` (13-firebase-audit.md F12).

### 5.6 Codec details for OpenCap interop

- `horizontal_delta`: per frame, per row, the first sample is stored as is and each later sample as `(x[i] - x[i-1]) mod 2^16`; rows restart. OpenCap decodes with `np.cumsum(axis=2, dtype=uint16)` [3].
- `deflate_raw`: `java.util.zip.Deflater(level, nowrap = true)` with fixed level and strategy, matching OpenCap's zlib `wbits = -15` [3].
- Server-side zstd (OpenCap's level-10 container [3]) is left to a future job; on the phone, zstd would mean zstd-jni native code and the 16 KB page-size check (14-firebase-target.md option E) [40].

### 5.7 Fusion in KC-Refine

- Residual `r(j,t) = (z_model(j,t) + d_skin(j) − z_meas(j,t)) / σ(z, conf, nValid)` with a Huber loss, on records with new depth only. `z_model` is the joint-centre camera Z.
- `d_skin(j)`: per-segment skin-to-joint-centre offset, initially anthropometric (unsourced), later fit on two-phone data.
- `σ` grows with z² (stereo-like error model; assumption, unsourced) and shrinks with confidence.
- Drop samples whose MAD exceeds a threshold or that sit on depth edges; do not give occluded joints the occluder's depth.
- With the 5.3 floor: a plane constraint on stance-foot positions, weighted by plane confidence.
- Outputs `depthResidualRmsMm` and `depthUsedFraction` in `refined.json`.

### 5.8 Export

- **Keypoint depth:** CSV and JSON columns in the normal exports.
- **OpenCap depth bundle** (only when raw depth was kept): `camera_matrix.csv`, `depth_metadata.json` `{format:'uint16', byte_order:'little_endian', width, height, frame_count, bytes_per_pixel:2, frame_layout:'length_prefixed', compression:'deflate_raw', predictor:'horizontal_delta', file:'depth.bin'}`, `depth.bin`, plus KineticCap's `confidence.bin` and `confidence_metadata.json`, which OpenCap ignores. The claim is narrowed to "`_loadDepthFrames`-readable". OpenCap's full bundle path also needs a single `.mov` [3]; KineticCap records MP4, so the bundle includes the video as `<trial>.mov` only after a test shows opencap-core opens an MP4 under that name (unverified).
- **Determinism:** entries sorted by name, STORED (not deflated: `depth.bin` is already compressed and MP4 does not shrink), and a fixed entry time equal to the capture start. `java.util.zip` writes DOS time in local time, so the byte-identical guarantee is scoped to the same device, time zone and app version.

### 5.9 Idempotence

- **Write once at capture, never re-encode.** Canonical bytes are the files finalized at stop; their sha256 names the Storage object and the Room row. No step re-compresses a stored blob, because a different zlib could produce different bytes; codec and version live in the manifest.
- **Deterministic encoding.** Fixed Deflater level and strategy; no wall-clock time, device name or padding inside blobs (capture timestamps are data); fixed-size little-endian records; joint order fixed by `schemaVersion`. A double Save or a crash-and-retry yields one blob.
- **Crash recovery.**
  - `kpdepth.kcd.tmp`: fixed 148 B records, so truncate to the last whole record, then finalize once.
  - `depth.bin.tmp` and `confidence.bin.tmp`: variable-size length-prefixed frames, so walk the prefixes and truncate at the end of the last complete frame. Truncate both to the same frame count.
  - The Room session row stores the recovered frame counts and hashes, so a second recovery is a no-op.
- **Upload.** WorkManager unique work per sha256 with KEEP; probe `blobs/{h}` and skip if verified; persist the resumable `uploadSessionUri`; a rules denial on an existing path counts as success; the server re-hash in `onObjectFinalized` sets verified once (14-firebase-target.md).
- **Metadata.** The `depth` and `floor` maps go through the coalesced per-entity outbox with rev/baseRev/editId (13-firebase-audit.md, 14-firebase-target.md). Toggling Depth assist before sync coalesces to the last state. The capability doc is written only when it changed (5.1).
- **Processing.** KC-Refine's cache key = sha256(pose blob ‖ kpdepth blob ‖ floor ‖ pipelineVersion ‖ paramsHash ‖ confMin ‖ window). Identical inputs return the cached `refined.json`; a new `confMin` creates a new key and keeps the old result. This gives OpenCap's replace-not-duplicate outcome [3] without its window between delete and post in which no result exists.

### 5.10 Latency budget

Live capture at 30 fps (33.3 ms per frame). ARCore's own tracking and depth run on Play Services threads that an analysis-thread budget does not see, and `session.update` in blocking mode includes waiting for the next frame. The budget is therefore stated as whole-process frame time and thermal headroom, measured, not as a sum of steps.

| Step | Budget | Status |
|---|---|---|
| Whole-process frame time with Depth assist on | ≤ 33.3 ms sustained for 60 s, no thermal-headroom drop below the 17-capture-qc.md threshold | target; measure |
| ARCore update + CPU image acquire (compute, excluding frame wait) | measure | unsourced |
| Pose inference | as today; MediaPipe Full about 9 ms on a Pixel 4 GPU (05-monocular-3d.md [31]) | sourced in 05 |
| Keypoint depth sampling (33 joints x 25 px, median) | ≤ 0.5 ms | estimate |
| Record append (148 B) | ≤ 0.1 ms | estimate |
| Optional raw deflate per frame | background executor, never on the analysis thread; measure | unsourced |
| Distance chip | 4 Hz | design |

Depth overhead on the analysis thread: ≤ 3 ms (proposal). Under thermal pressure, drop the raw stream first.

**Stop to saved.** Finalize and hash a ≤ 50 KB kpdepth file in ≤ 50 ms; the optional raw streams (≤ 18 MB raw per 10 s) in ≤ 0.5 s (estimates).

**KC-Refine.** The depth term adds at most T x 33 scalar residuals and must fit inside 05-monocular-3d.md's KC-Refine slice of ≤ 5 s (:166), itself inside the 15 s on-device total (:168).

**Option E fallback, post-hoc (proxy figures).** At 10 fps over a 10 s trial (100 frames), 19.3-34.2 ms/frame on an 8 Gen 3 NPU gives about 2-3.5 s; 33.8-72.9 ms on 8 Gen 1 gives about 3.4-7.3 s (arithmetic on [27]).

**Sync.** A 44 KB kpdepth blob at 10 Mbit/s is about 0.04 s (arithmetic). Raw depth uploads only on opt-in.

## 6. Acceptance behaviors

1. On an ARCore-depth phone, Settings > Capture shows a "Depth assist" switch under Labs. On a phone without Depth API support the switch is absent and the row reads "Depth not supported on this phone". The app installs from Play on both (AR Optional).
2. Before the first ARCore use, the app shows "This application runs on Google Play Services for AR (ARCore), which is provided by Google and governed by the Google Privacy Policy" on a notice screen, and the text stays reachable from the main menu.
3. With Depth assist on, the capture HUD shows a "Depth" chip and the measured fps. If the ARCore config cannot reach the selected fps, a notice states the locked rate (for example "Depth: 30 fps") before recording starts.
4. With the phone on a tripod and a person standing on a tape mark 3.0 m from the lens, the "Subject" chip settles within 2 s and reads 2.7-3.3 m. The ±0.3 m band is a target, not a sourced figure; readings are recorded per device.
5. Doing the setup sweep and then mounting the phone records a floor in the trial; trial details show "Floor: ARCore sweep, camera height X m". Moving the phone after mounting marks the floor stale.
6. After a 10 s take with Depth assist, trial details show "Depth: ARCore raw", the torso valid-frame percentage, and the measured pose and depth fps. A take with Depth assist off shows "Depth: none".
7. Walking straight toward the camera from a 5 m mark to a 2 m mark, the Euclidean pelvis displacement in the exported result is 2.7-3.3 m with Depth assist on. The same walk with depth off is shown next to it.
8. Recording a take with a two-phone DLT pair while the hub has Depth assist on shows a comparison card with pelvis-position MAE (depth-assisted solo vs DLT, and height-and-floor-only solo vs DLT) and per-DOF rotational differences, whether or not they meet the gate.
9. With "Keep raw depth (research)" on, Export > "OpenCap depth bundle" produces a zip with `camera_matrix.csv`, `depth_metadata.json`, `depth.bin` and the separate confidence files. A scripted check calls opencap-core `_loadDepthFrames` on it without error, and the returned frame count equals the trial's depth frame count.
10. Exporting the same bundle twice on the same phone and app version yields byte-identical zips (same sha256 shown in trial details).
11. Force-closing the app 5 s into a take and reopening shows the take recovered with a depth track ending at the last whole record, and raw streams ending at the same last complete frame. Recovering again changes nothing (same sha256).
12. In airplane mode, Depth assist capture, refinement and export all work. On reconnect, exactly one kpdepth object appears under `users/{uid}/blobs/sha256/` with a name equal to the hash in trial details. Raw depth objects (`.depth` suffix) appear only if "Keep raw depth (research)" was on.
13. Tapping Save twice or retrying sync never creates a second kpdepth object or a second refined result. Re-running refinement with unchanged settings returns at once with the same result hash.
14. Signing in on a second phone shows the trial's depth source and valid fraction; opening the trial downloads the kpdepth blob and checks its sha256.

## 7. How this beats OpenCap

1. **Depth is used.** OpenCap stores LiDAR depth and reads only the intrinsics matrix, for calibration trials [3][4]. KineticCap feeds per-joint depth and a metric floor into refinement and shows live subject distance. Whether that improves results beyond height and gravity priors is measured, not assumed (section 4, step 6).
2. **Reach.** OpenCap's toggle is staff/tester-gated and limited to LiDAR iPhones [1][2]. 1,405 of 1,839 ARCore device-table rows list the Depth API [16]. The depth is weaker than LiDAR, especially on a static phone, and the app says which source it used.
3. **Provenance.** Each trial records depth source, confidence threshold, valid fraction, intrinsics source and ARCore version. OpenCap's bundle carries the depth metadata but the pipeline records nothing about how depth was used, because it is not used [3].
4. **Small, private sync.** A 44 KB keypoint-depth track syncs by default; raw depth stays on the phone unless the user opts in. OpenCap uploads the full depth zip [3].
5. **Offline.** Depth needs no server. OpenCap's depth handling runs on its server [3].
6. **Interoperable.** Raw depth exports in a layout opencap-core's `_loadDepthFrames` reads [3].
7. **Idempotent by construction.** Content-addressed write-once blobs and cached refinement, without OpenCap's delete-then-post gap [3].
8. **Validated against a metric reference already shipped.** Two-phone DLT (09-multi-camera.md) is the gate. No published OpenCap evaluation of LiDAR's effect on kinematics was found.

## 8. Risks and open questions

Risks:

- **Static phone, moving subject.** On non-ToF phones depth comes from device motion; Google attributes static-camera depth and moving-people gains to ToF [13] and says `AUTOMATIC` works best for static scenes [14]. Body depth on a tripod may be sparse or smeared into the background. Mitigation: the day-1 spike, option I, confidence and MAD rejection.
- **Camera stack rewrite.** Depth assist replaces CameraX with ARCore during the take (17-capture-qc.md option H). Video quality from a 640x480 CPU stream is the main casualty [33]; SharedCamera surfaces are limited on mid-tier phones [34] and depth with SharedCamera is undocumented.
- **Frame rate.** 60 fps is listed for only 9 rows [16]; Depth assist effectively caps capture at 30 fps (unsourced default), worse than OpenCap's 60 fps lock.
- **Low resolution.** If depth is near 160x120 [15], a forearm or shank at 4 m covers 1-3 depth pixels; expect usable depth mainly on pelvis and torso (unsourced; to measure).
- **Skin vs joint centre.** Depth sees the surface; a wrong `d_skin` biases translation. Fit it on two-phone data.
- **Closed runtime.** Google Play Services for AR can change behaviour across versions; record `arcoreVersion` per trial. The Additional Terms and privacy disclosure apply [10][35].
- **ToF is legacy.** The 10 ToF models are 2019-2020 devices [16].
- **Option E licences.** E1 (Hypersim ShareAlike, purchased Evermotion scenes [25]), E2 (Virtual KITTI NonCommercial [23][36]), E3 (unchecked); HF tags are the only licence statement for the metric checkpoints [22][24][26]. E1's scale is learned from synthetic indoor scenes with `max_depth` 20 [26] and may be confidently wrong on people outdoors.
- **No evidence of better joint angles.** Published gains are in metric position [30][31]; ARKit LiDAR body tracking reached only 18.80 deg wMAE vs Vicon [8]. Depth assist may ship with no angle benefit.
- **Thermal and battery.** ARCore tracking plus depth plus pose raises thermal load; reuse the thermal-headroom monitor and drop the raw stream first.

Open questions:

1. Keypoint-level ARCore raw-depth error on a moving person at 2, 3, 4 and 5 m from a tripod-static phone, on a non-ToF Pixel and a ToF Galaxy. No published figure was found.
2. Does `RAW_DEPTH_ONLY` hold on camera configs with a larger CPU image, and which combinations do the test phones support?
3. Can SharedCamera keep a Camera2 recording surface alongside depth on mid-tier phones, or must video come from ARCore CPU frames (08-session-video.md)?
4. Does ARCore keep tracking (and the swept floor) after the phone is set on a tripod, or does it lose the map once static?
5. Does the depth term or the swept floor improve anything beyond KC-Refine's height, mass and gravity priors (05-monocular-3d.md:78)? Does either help rotational DOFs?
6. Does ARCore Playback (option H) re-run the Depth API on non-ToF phones? If yes, recorded ARCore sessions allow reproducible re-processing with new parameters.
7. Compression ratio of horizontal delta + Deflater on ARCore depth, versus OpenCap's vertical delta + shuffle16 + zstd-10; is native zstd worth it?
8. Should raw depth count against a per-user quota?
9. Licence review: Hypersim and Evermotion for E1, Virtual KITTI 2 and IRS for E2, MoGe-2 and DA3 training data for E3 and G.
10. Play Data safety: does Google's processing of camera data through ARCore need declaring?
11. Does opencap-core's bundle path accept an MP4 named `.mov`?
12. Best `confMin` (0-255) and window size per joint; tune on recorded fixtures.

Effort: about 1 day for the spike; about 3-4 days for option I (sweep, floor storage, KC-Refine plane term); if the spike passes, about 1 week for a throwaway A prototype logging keypoint depth against two-phone DLT, then about 2-3 weeks for the full A build (controller, codec and recovery, KC-Refine residual, session maps and manifest, OpenCap export, rules and tests). Option E is a separate week-long spike after licence review; option C a few days of probe.

Depends on: W3.4 / 05-monocular-3d.md (KC-Refine hosts the residual and floor term), 06-camera-calibration.md, 09-multi-camera.md (gate reference), 04-validation-benchmark.md, 14-firebase-target.md and 13-firebase-audit.md (blobs, outbox, rules), 17-capture-qc.md (distance check), 08-session-video.md (video while ARCore owns the camera), 07-pose-models.md (pose input from ARCore CPU images).

## 9. Verification notes

Refuted or corrected from the research draft:

- **"opencap-core reads KineticCap depth unchanged."** Refuted as drafted: depth and Y8 confidence were interleaved in `depth.bin`, which `_loadDepthFrames` rejects (frame size must be `width*height*2`), and the bundle path requires a `.mov` [3]. Confidence now goes in separate files and the claim is narrowed to `_loadDepthFrames`.
- **"ML enables depth even when the camera is not moving."** Corrected: the ARCore page ties that to ToF merging; for ML it says only "even with minimal motion from a user" [13]. `AUTOMATIC` "works best for static scenes" was added [14]. 17-capture-qc.md (:116, :381) quotes the uncorrected reading; that file should be updated by its owner.
- **Metric-VDA-Small "subject only to the Hypersim question."** Refuted: its metric models are trained on Virtual KITTI and IRS [23]. Virtual KITTI 2's NonCommercial terms [36] block it pending review.
- **"Only PromptDA is commercially clean" in the cloud.** Refuted: DA3METRIC-LARGE is tagged apache-2.0 and MoGe-2 MIT on Hugging Face (checked via the HF API on 2026-12-04) [37][38]; their training data is unchecked.
- **Qualcomm latency** is for the relative DA-V2-Small checkpoint; labelled as a proxy [27].
- **`RAW_DEPTH_ONLY`** is cited from the `Config.DepthMode` reference [14], not the raw-depth guide.
- **ToF rows:** 11 rows for 10 models. Pixel 3 / 3 XL use fixed focus at 60 fps [16].
- **ARCore disclosure:** the in-app privacy notice [35] was missing; added to 5.2 and acceptance item 2.
- **Design fixes from review:** spike before rewrite; option I and DEPTH_JPEG added; coordinate mapping and intrinsics source specified; stale depth not written; recovery for length-prefixed files; STORED zip entries and same-device scope for byte identity; `.depth` suffix for lifecycle; capability doc written only on change; latency stated as whole-process frame time; KC-Refine budget is the 5 s slice, not 15 s; the gate compares against KC-Refine with height and floor priors; the walking acceptance uses Euclidean displacement instead of `pelvis_tx`.
- **zstd citation:** 14-firebase-target.md's zstd README is its [46]; the 16 KB page-size requirement is its [45]. This file cites the zstd README directly [40].

Unsupported and kept only with a label:

- DepthLab's 160x120 depth, 8 m and 1.63 ms [15]: paywalled, not verified; used only for size arithmetic.
- iPhone 12 Pro LiDAR figures [7] and the 18.80 deg ARKit result [8]: not re-fetched in review.
- Virtual KITTI 2 licence [36]: taken from the skeptic review, not re-fetched for this note.

Extra lookups made for this note (2026-12-04): the ARCore privacy-requirements page wording [35]; `Config.DepthMode` text on `RAW_DEPTH_ONLY` and "works best for static scenes" [14]; the ARCore depth page on ToF and moving people [13]; the Video-Depth-Anything README on metric training data and licence [23]; HF API licence tags for DA3METRIC-LARGE, MoGe-2 ViT-S and ViT-L, Metric-Hypersim-Small and Metric-VDA-Small [24][37][38]; MoGe README licence [38]; repo code references in section 2.

Consistency with sibling files:

- README.md now links this file from inventory row 51, W5.6/W5.8 and the scorecard, and records the 17 option H and 14 Storage-rule points as D25.
- 17-capture-qc.md option H: agreed for the default path; this file adds an opt-in mode only (section 4, step 3).
- 14-firebase-target.md: the `.depth` suffix, size cap and contentType need adding to its Storage rule and lifecycle.

## Sources

1. OpenCap viewer, `LidarToggle.vue`. https://github.com/opencap-org/opencap-viewer/blob/HEAD/src/components/ui/LidarToggle.vue
2. OpenCap viewer, `Neutral.vue`. https://github.com/opencap-org/opencap-viewer/blob/HEAD/src/components/pages/Neutral.vue
3. opencap-core, `utils.py`. https://github.com/opencap-org/opencap-core/blob/main/utils.py
4. opencap-core, `main.py`. https://github.com/opencap-org/opencap-core/blob/main/main.py
5. opencap-core, `utilsChecker.py` (`loadLidarIntrinsicMatrix`). https://github.com/opencap-org/opencap-core/blob/main/utilsChecker.py
6. Apple ARKit `sceneDepth` and `ARDepthData`. https://developer.apple.com/documentation/arkit/arframe/scenedepth ; https://developer.apple.com/documentation/arkit/ardepthdata
7. iPhone 12 Pro LiDAR evaluation, Sci Rep 2021. https://doi.org/10.1038/s41598-021-01763-9
8. "Evaluating 3D Human Motion Capture on Mobile Devices", Appl. Sci. 2022, 12, 4806. https://doi.org/10.3390/app12104806
9. ARCore Android SDK LICENSE. https://github.com/google-ar/arcore-android-sdk/blob/main/LICENSE
10. ARCore Additional Terms of Service. https://developers.google.com/ar/develop/terms
11. Enable ARCore (AR Required vs AR Optional). https://developers.google.com/ar/develop/java/enable-arcore
12. ARCore Raw Depth (Java). https://developers.google.com/ar/develop/java/depth/raw-depth
13. ARCore Depth overview. https://developers.google.com/ar/develop/depth
14. ARCore `Config.DepthMode` reference. https://developers.google.com/ar/reference/java/com/google/ar/core/Config.DepthMode
15. Du et al., "DepthLab", UIST 2020 (not verified, paywalled). https://dl.acm.org/doi/10.1145/3379337.3415881
16. ARCore supported devices (scraped 2026-12-04). https://developers.google.com/ar/devices
17. ARCore Depth developer guide (Java). https://developers.google.com/ar/develop/java/depth/developer-guide
18. Android `ImageFormat.DEPTH16`. https://developer.android.com/reference/android/graphics/ImageFormat#DEPTH16
19. `CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_DEPTH_OUTPUT`. https://developer.android.com/reference/android/hardware/camera2/CameraMetadata#REQUEST_AVAILABLE_CAPABILITIES_DEPTH_OUTPUT
20. `CameraCharacteristics.DEPTH_DEPTH_IS_EXCLUSIVE`. https://developer.android.com/reference/android/hardware/camera2/CameraCharacteristics#DEPTH_DEPTH_IS_EXCLUSIVE
21. Garg et al., "Learning Single Camera Depth Estimation using Dual-Pixels". https://arxiv.org/abs/1904.05822
22. Depth-Anything-V2 README (licences). https://github.com/DepthAnything/Depth-Anything-V2
23. Video-Depth-Anything README (metric table, training data, licence). https://github.com/DepthAnything/Video-Depth-Anything
24. Hugging Face model cards: https://huggingface.co/depth-anything/Depth-Anything-V2-Metric-Hypersim-Small ; https://huggingface.co/depth-anything/Metric-Video-Depth-Anything-Small ; https://huggingface.co/depth-anything/Metric-Video-Depth-Anything-Large ; https://huggingface.co/depth-anything/prompt-depth-anything-vitl
25. Hypersim README (CC BY-SA 3.0; Evermotion assets). https://github.com/apple/ml-hypersim
26. Depth-Anything-V2 `metric_depth` README. https://github.com/DepthAnything/Depth-Anything-V2/tree/main/metric_depth
27. Qualcomm AI Hub, Depth-Anything-V2. https://huggingface.co/qualcomm/Depth-Anything-V2
28. Prompt Depth Anything. https://github.com/DepthAnything/PromptDA
29. Apple Depth Pro. https://github.com/apple/ml-depth-pro ; https://huggingface.co/apple/DepthPro
30. MetricPose, arXiv 2611.08954. https://arxiv.org/abs/2611.08954
31. AugLift, arXiv 2508.07112. https://arxiv.org/abs/2508.07112
32. ARCore `CameraConfig` reference. https://developers.google.com/ar/reference/java/com/google/ar/core/CameraConfig
33. ARCore Recording and Playback. https://developers.google.com/ar/develop/recording-and-playback
34. ARCore camera sharing. https://developers.google.com/ar/develop/java/camera-sharing
35. ARCore user privacy requirements. https://developers.google.com/ar/develop/privacy-requirements
36. Virtual KITTI 2 terms, Naver Labs Europe (not re-fetched). https://europe.naverlabs.com/research/computer-vision/proxy-virtual-worlds-vkitti-2/
37. Depth Anything 3 metric model card. https://huggingface.co/depth-anything/DA3METRIC-LARGE
38. MoGe README and model cards. https://github.com/microsoft/MoGe ; https://huggingface.co/Ruicheng/moge-2-vits-normal ; https://huggingface.co/Ruicheng/moge-2-vitl
39. Android `ImageFormat.DEPTH_JPEG`. https://developer.android.com/reference/android/graphics/ImageFormat#DEPTH_JPEG
40. zstd README and licence. https://github.com/facebook/zstd/blob/dev/README.md
