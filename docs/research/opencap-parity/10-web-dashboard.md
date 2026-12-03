# Web dashboard and 3D visualizer

Status: research, not built. Date: 2026-12-03. Part of the OpenCap parity research (see README.md in this folder).

Scope: the browser side of OpenCap (app.opencap.ai, the opencap-viewer front end, and the standalone OpenCap Visualizer), and what KineticCap needs on the phone, in Firebase and in a web app to match and beat it. This topic does no heavy compute. OpenSim IK, kinetics and analysis functions belong to other topics; they plug into the artifact and manifest contract defined here.

## 1. What OpenCap does

### 1.1 app.opencap.ai (opencap-viewer)

- Stack: Vue ^2.6.11, Vuetify ^2.6.4, three ^0.111.0, Chart.js ^3.8.0 and axios ^0.21.0; license Apache-2.0 [2].
- Routes [1]: `/sessions` (list, searchable by name or ID since v1.0.1 [3]), `/recording-mode` and `/device-check` (monocular and multi-phone since v2.0 [3]), `/:id/connect-devices` and `/connect-devices` (QR pairing of iOS phones), `/:id/calibration`, `/:id/neutral`, `/session/:id`, `/dashboard/:id?`, `/analysis-dashboard/:id`, `/subjects`, `/recycle-bin`, `/profile/:username`, plus `/verify` (email verification), `/license` (an institutional-use gate) and `/register-nmbl`. `routesWithOutAuth` holds Login, Register, Session, ResetPassword, NewPassword, Dashboard, AnalysisDashboard and ProfilePage [1], which is how public sessions are viewable without an account.
- Trial status dots [4]: green, orange and red classes, plus a purple (#9c27b0) state whose code comment says the trial is not really being processed on the server. Clicking an error dot calls `GET /trials/{id}/` and shows the error message. The exact state-to-colour mapping per state name was not checked line by line.
- Session page [5]: trial rename, trash and restore, a "show removed trials" toggle, "Share session publicly" with Facebook, Twitter and LinkedIn share buttons, "Download data" and the 3D visualizer. The trial list polls every 5 s; while recording, session status polls every 2 s.
- Download [5]: `GET /sessions/{id}/async-download/` starts a server task; the page then polls `/logs/{task}/on-ready/` every 1 s until it returns a URL.
- 3D visualizer [5][11]: it loads the trial's `visualizerTransforms-json` result. That JSON, produced by `generateVisualizerJson()` in opencap-core, holds `time` plus, per OpenSim body, the body-fixed XYZ rotation and translation of the body frame in ground per frame (`getTransformInGround(state)`), `scaleFactors` and `attachedGeometries` (mesh file names) [11]. The page fetches OBJ bone meshes from `https://mc-opencap-public.s3.us-west-2.amazonaws.com/geometries/<name>.obj` [5]. It plays the bodies next to the `video-sync` videos with speed control, camera-view presets, follow-subject and, since v2.0, Space, Left and Right keys [3][5].
- Cache [5]: an in-memory `Map` per page (`dataCache.has('trial_' + id)`, logs "Loading trial from cache"); it is gone on reload.
- Performance mode [5]: `checkPerformance()` treats a mobile user agent, `deviceMemory < 4` or fewer than 4 cores as low performance. Pixel ratio becomes `min(devicePixelRatio, 1.5)` and the shadow map 1024 instead of 2048. The computed `renderSettings.antialiasing = false` is never read: the `WebGLRenderer` is always created with `antialias: true`.
- Subjects [6]: name, weight and height with units, birth year, optional sex at birth and gender, characteristics, tags, and a required informed-consent checkbox.
- Recycle bin [1]: restore and permanent delete for sessions, trials and subjects.
- Dashboard [7]: chosen X and Y quantities from the trial's `ik_results` MOT file, with title, axes, colour scale, line and point style, legend position and size, and PNG export on a black or white background.
- AnalysisDashboard [1]: shows server analysis-function results and can be shared publicly.
- Other v2.0.1-era features [3][5]: a LiDAR recording option, a displayed recording frame rate, "New session, same setup", and the participant name on the recording screen. These are capture features and are covered by the capture topics, not here.

### 1.2 Backend that feeds the viewer

- Processing workers poll `trials/dequeue/?workerType=` with a randomized wait, set trial status to done or error, and write `error_msg` and `error_msg_dev` into the trial meta, for example "No videos uploaded. Ensure phones are connected and you have stable internet connection." [9][10]. They upload results tagged `video-sync`, `visualizerTransforms-json` and `ik_results` [10].
- Time to result: "for a single squat, kinematics and kinetics were computed automatically in two and 35 minutes on a single server, respectively" [16].
- Terms: the hosted pipeline "is freely available for academic research use" [12]; the paper's competing-interests statement names the authors as co-founders of Model Health, Inc. [16].

### 1.3 OpenCap Visualizer (visualizer.opencap.ai)

Vue 2 plus three ^0.111, Apache-2.0 [13]. Inputs: OpenCap JSON, `.trc`, GRF `.mot`, `.osim` plus `.mot`, SMPL `.pkl`. Features: multi-subject overlays, screenshots, browser recording, timelapse, share links, an embed demo, a PyPI video renderer, live WebSocket playback from `ws://localhost:8765` fed by a Python helper with smoothing that predicts at most half a stream interval, an MHR (Meta SAM 3D Body) live mesh stream, and a rep-counter overlay [13][14]. The SMPL and MHR paths carry those body models' own licenses (SMPL is non-commercial); this research does not propose copying them.

### 1.4 opensim-viewer

React plus react-three-fiber plus a Django backend that converts `.osim` to glTF; its README calls it work in progress; Apache-2.0 [15].

### 1.5 Feature inventory for this topic

| OpenCap feature | KineticCap today | Covered in |
|---|---|---|
| Web session list with search | None | This doc |
| Trial status with error text | 5 fixed two-phone strings | This doc |
| Rename, trash, restore, recycle bin | Delete is an immediate tombstone | This doc |
| Subjects with consent | One local CalibrationProfile | This doc (records); scaling in the OpenSim topic |
| 3D viewer synced to video | 2D replay on the phone, no video | This doc |
| Plot dashboard with PNG export | Fixed 6-channel waveform on the phone | This doc |
| Download all | Share sheet per file | This doc |
| Public share with social buttons | None | This doc |
| Live 3D stream | None | This doc |
| OpenSim bone-mesh rendering | None | OpenSim IK topic (needs real body frames) |
| Analysis dashboard | None | Analysis topic |
| Email verification, institutional-use gate | Not applicable / none | Auth topic |
| LiDAR option, frame-rate display, "same setup" | Partly | Capture topics |

## 2. What KineticCap does today (with path:line refs)

Verified against the tree on 2026-12-03.

- No web app, no 3D viewer, no video, no cloud copy of motion data. Replay and plots exist only on the phone: `app/src/main/java/com/kineticcap/mocap/ui/screens/SessionsAndExportScreen.kt:60` and `:313`, `app/src/main/java/com/kineticcap/mocap/ui/components/KinematicsWaveformChart.kt:70`.
- Firestore push is a blind write of an opaque string: `app/src/main/java/com/kineticcap/mocap/data/sync/FirebaseSyncGateway.kt:149` does `doc.set(mapOf("payload" to entry.payloadJson, "updatedAtEpochMs" to entry.enqueuedAtEpochMs))`. `updatedAtEpochMs` is the outbox enqueue time, not the record's own time, and nothing server-side rejects a stale write.
- The phone also reads back: `pull()` at `FirebaseSyncGateway.kt:154` and `listen()` at `:166` read only the `payload` field (`:161`, `:173`, `:179`). Any schema change must migrate these readers, not only the writer.
- `SessionSyncRecord` is metadata only, with a `deleted` tombstone: `app/src/main/java/com/kineticcap/mocap/data/sync/SyncModels.kt:9-25`.
- The outbox drains in enqueue order, per time and not per entity: `app/src/main/java/com/kineticcap/mocap/data/sync/OutboxDrainer.kt`.
- Rules: `firebase/firestore.rules` and `firebase/storage.rules` allow owner read and write on `users/{userId}/**` with no field, size or type validation.
- `firebase-storage` is declared and unused: `app/build.gradle.kts:114-117` (firebase-bom 33.13.0: auth, firestore, storage).
- `CaptureSession.videoFilePath` is declared and never written: `app/src/main/java/com/kineticcap/mocap/domain/model/PoseModels.kt:209` is its only reference.
- User-facing failure text is the set of constants at `app/src/main/java/com/kineticcap/mocap/multiview/MultiviewTriangulator.kt:68-73`; most other errors are swallowed (audit, section 8).
- The only path that moves frames off the phone is an optional `HttpURLConnection` POST to a user-configured biomechanics server: `app/src/main/java/com/kineticcap/mocap/data/SessionRepository.kt:350-418`.
- `app/src/main/java/com/kineticcap/mocap/export/GlbArmatureExporter.kt` writes a skinned 18-joint GLB with one animation. The prior audit (item 11) found GLB and rig JSON rest offsets shifted by one joint, so the GLB is not yet a trustworthy viewer input.
- `Kc2vCodec` in `app/src/main/java/com/kineticcap/mocap/multiview/MultiviewWireCodec.kt:177` is a little-endian 2D SoA codec with a magic header (`:241`); it is the pattern for a 3D artifact codec.
- No subjects, no trash, no public share, no live stream off the phone.

## 3. Options compared

| Option | Runs where | Code license | Weights license | Play Store usable | Accuracy | Latency | Maturity |
|---|---|---|---|---|---|---|---|
| three.js 0.187.0 (GLTFLoader, AnimationMixer) [17][18][19] | Browser (web and phone WebView) | MIT [17] | n/a | Yes | Plays GLB as authored; `AnimationMixer.setTime()` gives exact scrubbing [19] | Unmeasured; npm unpacked 21.0 MB, bundle much smaller (gzip size unsourced) [17] | Very mature, ~120k stars [18] |
| Babylon.js @babylonjs/core 9.38 [21][22] | Browser | Apache-2.0 | n/a | Yes | Equivalent glTF playback (no comparative source) | Unmeasured; npm unpacked 74.4 MB [21] | Mature |
| Google `<model-viewer>` 4.4 [23][24] | Browser | Apache-2.0 | n/a | Yes | Plays GLB; external video sync only via `currentTime` (untested) | Unsourced | Mature, ~8.4k stars [24] |
| Rerun web viewer @rerun-io/web-viewer 0.44 [53][54] | Browser (wasm) | MIT (npm); repo Apache-2.0 / MIT | n/a | Yes | Built for synced timelines of video, 3D points and plots | npm unpacked ~76 MB (wasm) [53]; unmeasured | Active, ~11.9k stars [54] |
| Fork opencap-viewer or OpenCap Visualizer [1][13] | Browser + Django REST | Apache-2.0 | n/a; OBJ bone meshes unlicensed (see notes) | Code yes (keep NOTICE); meshes no | Same as OpenCap | Same as OpenCap | Active, but Vue 2 is EOL since 2023-12-31 [25] |
| Emit OpenCap visualizerTransforms JSON from the phone [11] | Phone | Our code; format from Apache-2.0 opencap-core | n/a | Yes, without the meshes | Approximate: our segment frames are not OpenSim body frames | Built at save time | Format stable [11] |
| opensim-viewer [15] | Browser + server | Apache-2.0 | n/a | Code yes | Real OpenSim models via server conversion | Server step, unmeasured | Work in progress [15] |
| SceneView 4.79 (Filament) in-app [27][28] | Phone | Apache-2.0 | n/a | Yes | Native glTF | Unmeasured | Active, ~1.4k stars, fast version churn [27] |
| Web framework: React 19 + Vite + TS / Vue 3 / Compose MP web / Flutter web [29][30][33][34][35] | Browser | MIT / MIT / Apache-2.0 / BSD-3 (Flutter unverified) | n/a | Yes | n/a | React 19.3.1 npm 179 KB, Vue 3.5.47 2.65 MB [29][30] | React, Vue mature; Compose web on Wasm Beta [33]; Flutter Wasm needs Chromium 137+, Safari 26.2+, Firefox 147+ [34] |
| Backend: Firebase (Hosting, Auth, Firestore, Storage, Functions 2nd gen) vs a GCP VM with a REST API [36]-[43] | Managed | Firebase SDKs Apache-2.0 [32] | n/a | Yes, already a dependency | n/a | Quotas below | GA |
| LAN live view: phone HTTP + WebSocket server [46][47][50] | Phone + browser on same Wi-Fi | Java-WebSocket MIT [46]; NanoHTTPD BSD-3 [50] | n/a | Yes | Streams the same filtered frames as the phone | One Wi-Fi hop; unmeasured | Java-WebSocket mature (~10.8k stars); NanoHTTPD unpushed since 2023-07-25 [50] |
| Remote live view: WebRTC with Firestore signaling [48] | Phone + any browser | BSD-style; Android binaries are third-party builds, license per build unverified | n/a | Unverified until a build is chosen | Same frames | Unmeasured | Documented pattern [48] |
| Charts and zip: uPlot 1.6.32, Chart.js, fflate 0.8.3 [51][52] | Browser | MIT | n/a | Yes | Exact: bytes are the phone's exports | No server round trip | Mature |

Notes.

- three.js is the fit. OpenCap and the OpenCap Visualizer both use it [2][13], GLB is native, and an OpenCap-style per-body rotation plus translation maps directly onto `Object3D`, so one viewer can later render OpenSim bodies from the OpenSim IK topic. Sync to video uses `requestVideoFrameCallback`, Baseline since October 2024, whose `mediaTime` is the presented frame's timestamp; MDN warns there is no strict sync guarantee and a callback may fire one vsync late [20], so one-frame tolerance is the realistic target.
- Rerun is the strongest alternative and was missing from the first draft. It gives synced video, 3D and plots in one embeddable component [54]. Against it: no JVM/Kotlin SDK, so `.rrd` files would need the Rust SDK through the NDK or a conversion step, and a ~76 MB npm package [53]. Worth a one-day spike against three.js plus uPlot before committing; the recommendation below does not depend on it.
- `<model-viewer>` is suitable at most for a share-card preview. Babylon brings nothing our 18-joint scenes need and is heavier.
- Forking opencap-viewer is a poor base: Vue 2 is end of life [25], three ^0.111 is old [2], and the viewer is tied to a Django REST API [9]. Mine it for UI and data format.
- The OpenCap OBJ bone meshes are not cleared for distribution. They come from OpenCap's public S3 bucket [5]; their origin, opensim-models, reports no license through the GitHub API and has no LICENSE file [26]. Do not bundle or hot-link them, and do not emit `attachedGeometries` names that make our users' browsers fetch them, until a license is confirmed.
- The visualizerTransforms interop is weaker than first proposed. OpenCap places OpenSim meshes using OpenSim body-frame origins and axes [11]; our armature segments use different origins and axes, so meshes would render offset or misrotated unless we fit OpenSim body frames, which is effectively IK. This moves to the OpenSim IK topic.
- Compose Multiplatform for web on Kotlin/Wasm is Beta [33]; Flutter web renders to a canvas and falls back to dart2js plus CanvasKit on older browsers [34][35]. Both make a DOM `<video>` synced to WebGL awkward. React has the largest three.js ecosystem (react-three-fiber 9.8, MIT [31]); Vue 3 is equally viable.
- Firebase free quotas [36]: Hosting 10 GB stored and 360 MB/day transfer; Firestore 1 GiB stored, 50K reads, 20K writes and 20K deletes per day; Functions 2M invocations per month; Storage on `*.firebasestorage.app` buckets 5 GB-months, 100 GB/month download, 5K uploads and 50K downloads per month, only in us-central1, us-west1 and us-east1. Legacy `*.appspot.com` buckets have different figures. Cloud Storage for Firebase requires the Blaze plan since February 3, 2026 [37]. Firestore limits [38][39]: 1 MiB per document; 500 writes/s on a collection with a sequential indexed field unless the field is exempted. Billing [40]: a listener bills one read per added or changed document, and a listener disconnected for more than 30 minutes is billed as a new query. A GCP VM adds operations cost for no compute need in this topic.
- LAN live view. Chrome 142 Local Network Access lets an HTTPS page reach `http://<private IP>` after a permission prompt, but WebSockets are "not yet gated" on it, and other browsers block HTTPS-to-HTTP as mixed content [47]. So the phone must serve the page itself over plain HTTP. Java-WebSocket is a WebSocket client and server only; it does not serve static files [46]. A static HTTP server is needed: NanoHTTPD (BSD-3, has a WebSocket module, unmaintained since 2023-07 [50]), Ktor CIO (the Ktor engine table does not list Android [49]), or a small allowlisted GET handler on `java.net.ServerSocket`. The OpenCap Visualizer live protocol [13] could also be spoken by our server, but only pages loaded over HTTP or localhost can open `ws://`, so that interop is limited.
- Client-side zip with fflate removes OpenCap's server archive task and its 1 s polling [5].

## 4. Recommendation (on-device / GCP cloud / hybrid) and why

Hybrid, with all computation on the phone and Firebase used only for delivery: local-first, phone-computed, Firebase-delivered.

- The phone computes everything (as today) and, at save, writes immutable content-addressed artifacts: the `.kcap` pose blob (README D12; format in [14](14-firebase-target.md)), the GLB (after the audit item 11 fix), TRC, MOT, CSV, BVH and JSON, and optionally an H.264 video.
- It uploads the artifacts to Cloud Storage for Firebase, then commits one typed, versioned Firestore manifest per session.
- The web dashboard is React 19 + Vite + TypeScript on Firebase Hosting, with three.js for 3D and uPlot for plots. For the signed-in owner it listens to Firestore, fetches artifacts through rules-checked SDK reads, verifies SHA-256 and caches them in IndexedDB by hash. Link and public viewers never read the session doc or the owner's objects: they get a stripped viewer bundle through a 15-minute signed URL from the `resolveLink`/`resolvePublic` function of [11](11-sharing-collaboration.md) §5.1 (items 9-12), which checks expiry, revocation and the subject's `consentStatus` on every read.
- A phone-hosted LAN page (HTTP plus WebSocket) gives live and replay 3D with no account and no internet.
- Cloud Functions 2nd gen do only housekeeping: cascade deletes, hash verification, Open Graph share previews and account-data deletion. No VM.

Why: everything OpenCap's web app shows, except OpenSim-mesh rendering and server analyses, can be produced on the phone. OpenCap shows nothing until about 2 minutes of server kinematics finish [16]; we have kinematics at save. Auth, Firestore and the Storage SDK are already in the app [build.gradle.kts:114-117]. The only cloud requirement is a durable copy and a URL for other machines and people, which needs storage and auth, not compute. Heavier cloud jobs (OpenSim IK, kinetics, analyses) from other topics run as Cloud Run jobs that write artifacts and manifests in the same shape, so the viewer does not change.

Fallback: signed out, Firebase unconfigured, offline or no Blaze plan, sessions show "On this phone only" and the LAN page still works. If Storage is not enabled, the web shows metadata-only rows with "Data on phone; open the phone's LAN page".

## 5. End-to-end design

### 5.1 Capture

- Optional session video: bind CameraX `VideoCapture` with Preview and ImageAnalysis behind a setting ("Record video", off by default). On camera hardware level FULL or lower this can force stream sharing, with "slightly higher latency and reduced battery life" [58]. Record the first video frame's timestamp on the same clock as `PoseFrame.timestampMs` and store it as `startOffsetMs`. Write `CaptureSession.videoFilePath`.
- Persist per-session telemetry: inference ms p50 and p95, fps, dropped frames, peak thermal status, delegate, and the model actually loaded.
- Subject picker on Record; per-session `subjectId` and a calibration snapshot.

### 5.2 Compute (phone)

`export/ArtifactBuilder` runs on `Dispatchers.Default` after the session JSON is saved and the local list has updated:

- `.kcap` pose blob (README D12; layout owned by [14](14-firebase-target.md)): lossless SoA float32 with normalized and world coordinates, confidences, markers, angles and timestamps, about 1.6 KB per frame per README D12. The earlier KC3D layout (~1.16 KB/frame) is dropped because it lost normalized coordinates. Non-finite values are written as NaN, not 0.
- GLB (after the rest-offset fix plus a forward-kinematics round-trip test), TRC, MOT, CSV, BVH, JSON.
- SHA-256 and byte length per artifact.
- No visualizerTransforms JSON in v1 (see section 3 notes).

### 5.3 Storage in Firebase and GCS

Storage layout: `users/{uid}/sessions/{sid}/{kind}-{sha256}.{ext}`.

Firestore manifest `users/{uid}/sessions/{sid}` (schema v2, typed fields, no frames, well under 1 MiB):

```
schemaVersion: 2, rev: int, baseRev: int, clientUpdatedAtMs, serverUpdatedAt: serverTimestamp(),
title, tag, subjectId, createdAtMs, durationMs, fps, frameCount, model, reconstruction, trialId,
summary{...}, telemetry{inferMsP50, inferMsP95, fps, dropped, thermalMax, delegate, modelLoaded},
status: 'queued'|'uploading'|'synced'|'error', error?{code, userMessage, devMessage, helpUrl, stage},
artifacts{pose:{path, sha256, bytes}, glb:{...}, trc:{...}, mot:{...}, csv:{...}, bvh:{...}, json:{...},
          video?:{path, sha256, bytes, startOffsetMs, fps}},
trashedAt: timestamp|null (always written), deleted: bool, deletedAt: timestamp|null, expireAt?: timestamp,
visibility: 'private'|'link'|'public', consentId, viewerBundle?{path, sha256, bytes}
```

Subjects follow [11](11-sharing-collaboration.md) §5.3: `{code, heightCm, massKg, birthYear, sexAtBirth?, gender?, tags[], consentId, consentStatus, sharingLevel, rev, deleted}` with no name field (direct identifiers stay on the phone), and an append-only `consents/{c}` subcollection instead of a `consentAt` field. Links and public views use 11's `shareLinks/{sha256(token)}` (no client get or list) and function-written `publicSessions/{s}`; there is no `shares` collection. Lab docs (`labProjects`, `labRuns`) move to schema v2 in the same migration, because they share the outbox and gateway.

Upload path (phone):

1. Room gets an `artifacts` table (sessionId, kind, sha256, localPath, uploadState) and the outbox gets a unique index on `(uid, kind, entityId)` with REPLACE, so repeated edits coalesce to one row. The drainer drains only the signed-in uid's rows (audit item 18).
2. `UploadWorker` (WorkManager, network CONNECTED, exponential backoff). For each artifact: `getMetadata`; if the object exists with matching `customMetadata.sha256`, skip; otherwise a resumable `putFile` with contentType and `customMetadata {sha256, schema}`, persisting the upload session URI so a restart resumes ("Sessions last one week" [44]). Every Firebase Task gets a timeout (audit item 6).
3. When every required artifact exists, write the manifest with `rev = serverRev + 1`.

Firestore rules (sketch):

```
function owner(uid) { return request.auth != null && request.auth.uid == uid; }
function revOk() {
  return request.resource.data.schemaVersion == 2
    && request.resource.data.rev is int
    && (resource == null || !('rev' in resource.data)          // first v2 write over a v1 doc
        || request.resource.data.rev == resource.data.rev + 1);
}
match /users/{uid}/sessions/{sid} {
  allow get, list: if owner(uid);                             // never public: link/public viewers use the resolver
  allow create, update: if owner(uid) && revOk() && <field type and size checks>;
  allow delete: if false;                                     // D5: only the purge function reduces the doc
}
// shareLinks, publicSessions and viewer bundles: rules as in 11 §5.4 (no client reads).
```

Storage rules (sketch). Owner-only; there is no public-read clause, because public and link reads go through 11's signed URLs:

```
match /users/{uid}/sessions/{sid}/{file} {
  allow create: if owner(uid)
    && request.resource.size < 50 * 1024 * 1024            // video: 300 MB, by kind
    && request.resource.contentType in ['application/octet-stream','model/gltf-binary',
                                        'application/json','text/plain','video/mp4']
    && file.matches('^[a-z0-9]+-' + request.resource.metadata.sha256 + '\\.[a-z0-9]+$');
  allow update: if owner(uid) && request.resource.metadata.sha256 == resource.metadata.sha256;
  allow read: if owner(uid);
}
```

A `firestore.get` in Storage rules is billed as a Firestore read and at most two documents may be read per evaluation [42].

Other Firebase configuration:

- Blaze plan with budget alerts; bucket in us-central1, us-east1 or us-west1 for the free quota unless EU residency is required [36][37].
- CORS on the bucket for the Hosting origin (`gsutil cors set cors.json gs://<bucket>`); without it, browser `getBlob()` fails [45].
- Index exemptions: `clientUpdatedAtMs`, `createdAtMs` if not queried, and `expireAt` (TTL fields should be exempt) [39]. Composite index `(trashedAt, createdAtMs desc)`; because a `== null` filter does not match a missing field, `trashedAt: null` is always written.
- TTL policy on `expireAt` for trash auto-expiry only. TTL deletes "typically within 24 hours" after expiry, fires Functions triggers, does not delete subcollections, and the field must be a timestamp [43]. Session docs have no subcollections.
- App Check (Play Integrity on Android, reCAPTCHA Enterprise on web). reCAPTCHA Enterprise has its own Google Cloud billing, not covered by the Firebase pricing page [36].
- Web: `initializeFirestore` with `persistentLocalCache({tabManager: persistentMultipleTabManager()})`.

Cloud Functions 2nd gen (TypeScript):

1. `onDocumentWritten(users/{uid}/sessions/{sid})`: when `deletedAt` becomes non-null, delete the session's blobs, viewer bundle and job outputs, revoke its `shareLinks`, delete its `publicSessions` doc, then reduce the manifest to the tombstone `{rev, deleted: true, deletedAt}` (README D5). The doc itself is never deleted, so a stale device cannot re-create it. A missing object counts as success, so running twice is safe. This, not TTL, is what makes "Delete forever" fast.
2. `onObjectFinalized`: recompute SHA-256 of the uploaded bytes; on mismatch, delete the object and set the session `error{code:'HASH_MISMATCH'}`. Storage rules can compare the name with the claimed hash but cannot hash the bytes, and GCS itself provides MD5 and CRC32C, not SHA-256 (skeptic review; not re-checked).
3. Share toggle: `onDocumentWritten` keeps `shares/{shareId}.active` equal to `share.active` on the session.
4. Hosting rewrite `/s/**` to a function that returns the SPA HTML with per-trial `og:title` and `og:image` (a thumbnail PNG made on the phone), so social share cards are not blank.
5. Account deletion: Google Play requires a web link where users can request deletion of their account and associated data [55]. The dashboard serves it, and a function deletes `users/{uid}/**` in Firestore and Storage plus `shares` owned by the uid.
6. Nightly orphan sweep: Storage objects not referenced by any manifest and older than 7 days are deleted.

### 5.4 Inbound sync on the phone

`pull()` and `listen()` (`FirebaseSyncGateway.kt:154-183`) are rewritten to read typed v2 fields (falling back to `payload` for v1 docs), merge into Room by `rev`, apply `trashedAt` and `deletedAt`, and update subjects. Conflict rule, deterministic: each local edit stores the `rev` it was based on. On write, the rule requires `rev == serverRev + 1`. If the write is denied, the phone re-reads the doc. If the server doc changed any field the local edit touched since `baseRev`, the server wins: Room takes the server value and the row shows "Changed on another device". Otherwise the phone reapplies its edit at `serverRev + 1`. The phone writes through its own outbox, not the Firestore SDK's offline write queue, so the UI changes once, from the local value to the winner.

### 5.5 UI

Phone:

- Sessions rows get a status dot: grey "On this phone only", orange "Waiting for network" or "Uploading NN%", green "Synced", red error. Tapping red shows `userMessage`, a "How to fix" link and an expandable developer detail with the code.
- A typed `TrialError` (code, userMessage, devMessage, helpUrl, stage) replaces swallowed catches in engines, camera, sync and KC2V decode.
- Subjects screen. Trash and Recycle bin; "Delete forever" sets `deletedAt`.
- Share sheet gains "Copy web link" and a "Public link" toggle.
- "Open on computer" starts the LAN server.

Web (React + Vite + TypeScript on Hosting):

- Pages: Sessions (search, status dots, error detail, rename), Session (3D viewer, optional video, telemetry panel), Dashboard, Subjects, Recycle bin, public share view `/s/{shareId}`, account deletion.
- Artifact fetch: `getBlob()` only, never `getDownloadURL()` for shared content, so every read is rules-checked and revoking a share stops new loads [45]. Exception: the owner's own video may use a download URL for streaming playback. Public shares exclude video in v1.
- SHA-256 check with `crypto.subtle.digest` (secure contexts only [56]), store in IndexedDB keyed by hash, decode KC3D in a Web Worker.
- Viewer: three.js GLB through `AnimationMixer.setTime(video.mediaTime - startOffset)` from `requestVideoFrameCallback` [19][20], or a clock when there is no video. Speed 0.25x to 2x, front, side and top presets, follow-subject, Space, Left and Right. Performance tiers modelled on OpenCap's (pixel ratio cap 1.5, 1024 shadow map), applied for real.
- Dashboard: uPlot from KC3D angles, X and Y channel pickers, title, colours, line width, legend position; export PNG (black or white background) and CSV.
- Download all: fflate zips the cached artifact blobs.

LAN page: a separate, Firebase-free build entry (the same viewer modules, no Auth, no IndexedDB hash cache, no Service Worker), because `http://<LAN IP>` is not a secure context [56]. Served from APK assets by an allowlisted static HTTP handler; frames are pushed over Java-WebSocket [46]. Each WS frame carries the phone capture timestamp; the page estimates clock offset with a ping exchange and shows "latency NN ms" and fps. An optional one-time PIN shown on the phone gates the socket. The server stops on leaving Record or after 10 minutes idle.

### 5.6 Export

Phone exports are unchanged and remain the source of truth. The web zips the uploaded bytes, so web and phone files are byte-identical. Regenerating exports in the browser from KC3D would need a Kotlin Multiplatform port of the exporters and is out of scope for v1.

### 5.7 Idempotence design

1. IDs are minted once on the phone (session, subject, share: UUIDs) and never regenerated on retry. Future cloud jobs use `sha256(inputs + pipelineVersion)` as their doc ID, so double triggers collapse.
2. Artifacts are immutable and content-addressed (`{kind}-{sha256}.{ext}`). A re-upload is a skip or a same-hash update, so retries and duplicate workers cannot create a second copy or a torn file, and browsers can cache by hash forever. A Function verifies the hash server-side.
3. Two-phase commit: all artifacts exist before the manifest is written, so a reader never sees a manifest pointing at a missing object. Orphans from abandoned attempts are swept nightly.
4. `rev` must increase by exactly one, enforced in rules, with a v1 migration clause. Out-of-order outbox replays and a second editor are rejected server-side and resolved by the rule in 5.4.
5. Outbox coalescing per `(uid, kind, entityId)`, bound to the uid, so no cross-account leakage and no slider storms.
6. Deletes are `deletedAt` tombstones handled by a Function that is safe to run twice; TTL only expires trash.
7. Status moves forward only (queued -> uploading -> synced | error; error -> queued on retry), written under the rev guard.

### 5.8 Latency budget

Design targets, unmeasured unless noted; test network pinned at 5 Mbps up and 25 Mbps down, mid-range Android phone, broadband laptop.

| Stage | Target |
|---|---|
| Save to local list | < 0.3 s (today's path) |
| KC3D encode + SHA-256, 60 s at 30 fps | < 0.2 s |
| GLB + text exports | < 1.5 s, after the list updates |
| Upload without video (~2.1 MB KC3D + ~1 MB other) | ~5 s at 5 Mbps (arithmetic) |
| Video at 2 Mbps | 15 MB per minute, ~25 s per minute at 5 Mbps (arithmetic) |
| Manifest write to web list update | < 2 s p50 (Firestore propagation is not published: target only) |
| Web cold load LCP | <= 2.5 s at p75 (web.dev "good" [57]) |
| Open a trial | < 1.5 s first time; < 0.3 s from IndexedDB |
| Scrub sync | within 1 video frame [20] |
| LAN live, capture to browser paint | < 150 ms (target) |
| OpenCap reference | ~2 min of server kinematics per squat before anything shows [16] |

## 6. Acceptance behaviors

Network for timed checks: phone and laptop throttled to 5 Mbps up and 25 Mbps down. Timed checks are reported as p50 over 5 runs. Cloud state is checked with the Admin SDK or `gcloud storage ls`, not by eye.

1. After saving a 60 s single-phone trial while signed in, with video off, the Sessions row shows an orange "Uploading NN%" dot and then a green "Synced" dot within 15 s.
2. With the web dashboard already open under the same account, the trial appears at the top of the list within 3 s of the phone showing "Synced", without a page reload.
3. Clicking the trial on the web plays a 3D skeleton within 2 s. After a page reload, reopening it plays within 0.5 s, and the browser network panel shows no second download of the pose or GLB object.
4. For a trial recorded with video on, the video plays beside the 3D view; dragging the video scrubber moves the skeleton to the same instant, with the frame counters under both differing by at most 1. The 0.25x, 0.5x, 1x and 2x buttons, the front, side and top buttons, and Space, Left and Right all work.
5. Enabling airplane mode with `adb` mid-upload makes the row read "Waiting for network"; disabling it finishes the upload without user action, and a Storage listing shows exactly one object per artifact and Firestore exactly one session document. Force-stopping the app during a video upload and reopening it resumes, and the progress does not restart at 0%.
6. Renaming a trial on the phone while offline and to a different name on the web, then reconnecting the phone, leaves both screens showing the web's title within 5 s; the phone row shows "Changed on another device", and its title changes at most once.
7. Moving a trial to Trash on the web removes it from the phone's Sessions list within 5 s; it is listed under Recycle bin on both, and Restore brings it back with 3D and downloads intact.
8. "Delete forever" on a trashed trial makes a Storage listing of its folder return nothing within 2 minutes, and the trial disappears from both Recycle bins.
9. A two-phone trial whose sync did not lock shows a red dot on phone and web; tapping it shows "Sync did not lock. Raise both arms once and record again.", a "How to fix" link and an expandable developer detail with an error code.
10. On the web Dashboard, choosing X = time and Y = right and left knee flexion draws both curves; changing title, colours, line width and legend position restyles them; "Download PNG" (black or white) and "Download CSV" save files, and the CSV values match the phone's MOT export for the same frames to 3 decimals.
11. "Download all" produces a zip within 5 s for a 60 s trial without video, containing TRC, MOT, CSV, GLB, BVH and JSON files whose SHA-256 values equal those of the phone's exports for that trial.
12. Turning on "Public link" and opening it in a private window without signing in shows the viewer. Turning it off makes a fresh load of the same link show "This trial is not shared" within 5 s. (A copy already cached in that browser cannot be revoked.)
13. Pasting a public link into a social-card preview tool, or fetching it with `curl`, returns HTML with the trial's `og:title` and an `og:image` URL.
14. Creating a subject on the web (name, height 182 cm, mass 80 kg, birth year, consent ticked) makes it selectable in the phone's Record subject picker within 5 s; a trial recorded with it shows the subject's name on the web and its manifest records 182 cm.
15. Tapping "Open on computer" shows a URL and QR such as `http://192.168.1.23:8080`. With the phone and a laptop on a Wi-Fi network that has no internet uplink, opening the URL shows the live skeleton with fps and a "latency NN ms" readout under 150 ms p50.
16. Each trial's web detail panel shows the model actually loaded, inference ms p50 and p95, fps, dropped frames and peak thermal level, equal to the phone's telemetry for that take.
17. Uploading an object whose bytes do not match its name's SHA-256 (test harness) results in the object being deleted and the trial showing a red `HASH_MISMATCH` error.
18. Signed out, or with Firebase unconfigured, rows show "On this phone only", saving never waits on the network, and "Open on computer" still works.
19. The dashboard's "Delete my account and data" link, after confirmation, leaves no documents under `users/{uid}` and no objects under the uid's Storage prefix within 5 minutes.

## 7. How this beats OpenCap

1. Time to result: OpenCap shows nothing until server kinematics finish, about 2 minutes per squat [16]. Our trial is viewable on the phone at save and on the web seconds after upload.
2. Hardware: OpenCap needs iOS devices plus a computer running the web app [12]; we need one or two Android phones, and the browser is optional.
3. Offline live view: the phone-hosted LAN page streams live 3D to any browser on the Wi-Fi with no internet. OpenCap Visualizer live mode needs a Python WebSocket helper on a computer [13].
4. Persistent cache: OpenCap's trial cache is an in-memory Map lost on reload [5]; ours survives reloads and cannot go stale because objects are immutable by hash.
5. Downloads without a server job: OpenCap builds an archive server-side and polls every 1 s [5]; we zip hash-checked phone bytes in the browser.
6. Correctness enforced server-side: rev rule, two-phase commit, hash verification, coalesced uid-bound outbox.
7. Stack: React 19, three r187 and Firebase against Vue 2 (EOL 2023-12-31 [25]) and three ^0.111 [2].
8. Typed errors with fix links and per-trial telemetry, against `error_msg` strings [10].

Not closed by this topic: OpenSim-scaled bone-mesh rendering from real IK, kinetics, analysis dashboards, and OpenCap-viewer interop through visualizerTransforms JSON. These arrive with the OpenSim IK, kinetics and analysis topics through the same manifest contract.

## 8. Risks and open questions

Risks:

- Audit item 11 (GLB rest-offset shift) is a hard prerequisite; a viewer on today's GLB shows wrong limb positions.
- Blaze is mandatory for Storage [37]; costs are unbounded without budget alerts, and video dominates storage and egress. The free Storage quota only exists in three US regions [36], which may conflict with EU residency.
- Privacy and Play policy: subject anthropometrics and face-revealing video are personal, health-adjacent data. Needs consent capture, Data safety form updates, account deletion with a web link [55] and cascades that really delete. Firebase uploads may carry a download token in object metadata; the web never calls `getDownloadURL` for shared content, but whether tokens exist at all on our objects is unverified.
- Kotlin writer and TypeScript reader of KC3D can diverge; golden test vectors decoded on both sides are required.
- CameraX stream sharing with VideoCapture may lower analysis frame rate or resolution and raise latency and battery use [58].
- The LAN server fails on networks with client isolation (gyms, hospitals, eduroam), adds thermal load during capture (unbudgeted), and its HTTP layer is either an unmaintained library (NanoHTTPD [50]) or our own code.
- Firestore listener costs on large histories and reconnect re-billing after 30 minutes offline [40]; rules `firestore.get` reads are billed [42].
- reCAPTCHA Enterprise for web App Check is a separate GCP cost.
- The rev guard means an offline edit can lose to another device; the UI must say so (section 5.4), never drop it silently.
- The sync layer is shared with Lab (`labProjects`, `labRuns`), so the v2 migration must cover them; another session is editing the repo concurrently.
- Firestore propagation latency and three.js frame time on low-end Android browsers are unpublished; every latency target is unmeasured until profiled.
- The OpenSim geometry license is unverified [26].

Open questions:

1. Should video be on by default, and what is its retention (for example delete video after N days, keep pose)?
2. Is a team or lab model (shared subjects and sessions with roles) needed in v1, or per-user plus public links as in OpenCap?
3. Should the web control recording (a Firestore command doc with `commandId` de-duplication), or stay review-only?
4. Region: us-central1 (free quota) or an EU region?
5. React or Vue 3 for the web app?
6. Which anatomical meshes can we legally ship, or must we model our own?
7. Does a Rerun spike beat a hand-built three.js plus uPlot viewer on sync quality and bundle size?
8. Should the LAN page require a PIN by default?
9. Trash retention before purge: 30 days proposed.

## 9. Verification notes

Refuted or corrected:

- "Low-performance mode disables antialiasing": refuted. `renderSettings.antialiasing` is computed but unused; the renderer always uses `antialias: true`, and the pixel ratio is `min(devicePixelRatio, 1.5)`, not a fixed 1.5 [5]. Section 1.1 is corrected.
- "OpenCap Visualizer last pushed 2026-11-25": corrected to 2026-12-03 by the skeptic (GitHub API).
- Baseline omissions added: `/verify`, `/license`, `/register-nmbl`, id-less `/connect-devices` [1]; LiDAR option, frame-rate display, "New session, same setup" [3]; trial-list polling every 5 s [5]; MHR live mesh stream and rep counter in the Visualizer [13].
- "The app only pushes": corrected; `pull()` and `listen()` read `payload` and must be migrated (FirebaseSyncGateway.kt:154-183).
- Storage free-tier figures apply to `*.firebasestorage.app` buckets only; legacy `*.appspot.com` buckets differ [36].

Unsupported, and how resolved:

- "Java-WebSocket serves the viewer bundle": unsupported; it is WebSocket only [46]. The design adds a static HTTP handler and lists NanoHTTPD and Ktor as alternatives.
- "Our visualizer JSON loads in visualizer.opencap.ai and shows the motion": unsupported for correct display, and it would make browsers fetch unlicensed meshes. Removed from v1 and from the acceptance list; deferred to the OpenSim IK topic.

Design problems fixed:

- The Storage share rule referenced a `shareId` not in the path; it now reads the session doc's `share.active`.
- Revocation in 5 s was incompatible with download URLs and copied public objects; shared content is read only through `getBlob()`, there are no public copies, and acceptance 12 says "fresh load" and notes the browser cache cannot be revoked.
- Missing CORS configuration step added [45].
- The rev rule failed on v1 docs; a `!('rev' in resource.data)` clause and reader migration were added.
- Inbound sync and conflict rebase were unspecified; section 5.4 defines them deterministically.
- "Delete forever within 2 minutes" contradicted TTL's 24 h window [43]; purge now runs on the `deletedAt` write, and TTL only expires trash.
- `trashedAt: null` is always written; `expireAt` is exempt from indexing [39]; TTL does not delete subcollections [43] (none are used).
- Content addressing was client-asserted; an `onObjectFinalized` hash check was added.
- The LAN page is not a secure context, so `crypto.subtle` and Service Workers are unavailable [56]; it is a separate Firebase-free build.
- Acceptance checks that needed a human (slow-motion clap video, unplugging the router, reading the console) became timestamped latency readouts, `adb` airplane mode, an isolated Wi-Fi network and SDK listings; a test network profile is pinned.

Added after review: Rerun web viewer option [53][54]; Play account-deletion web link [55]; Open Graph share previews; WebRTC binary license and reCAPTCHA Enterprise cost flagged; SMPL and MHR licenses flagged for the Visualizer's extra inputs.

Not independently re-checked by the writer: the GCS hash types (MD5 and CRC32C only) and the Vue LTS page; both are from the skeptic review. Extra lookups by the writer: the CORS requirement for `getBlob()` [45], the Play deletion web-link requirement [55], CameraX stream sharing [58], `SubtleCrypto` secure-context requirement [56], the opencap-core academic-use line [12], NanoHTTPD license and last push [50], and Rerun's repo license [54].

## Sources

1. https://github.com/opencap-org/opencap-viewer/blob/main/src/router.js
2. https://github.com/opencap-org/opencap-viewer/blob/main/package.json
3. https://github.com/opencap-org/opencap-viewer/blob/main/CHANGELOG.md
4. https://github.com/opencap-org/opencap-viewer/blob/main/src/components/ui/Status.vue
5. https://github.com/opencap-org/opencap-viewer/blob/main/src/components/pages/Session.vue
6. https://github.com/opencap-org/opencap-viewer/blob/main/src/components/ui/SubjectDialog.vue
7. https://github.com/opencap-org/opencap-viewer/blob/main/src/components/pages/Dashboard.vue
8. https://github.com/opencap-org/opencap-viewer/blob/main/src/store/data.js
9. https://github.com/opencap-org/opencap-core/blob/main/app.py
10. https://github.com/opencap-org/opencap-core/blob/main/utilsServer.py
11. https://github.com/opencap-org/opencap-core/blob/main/utilsOpenSim.py
12. https://github.com/opencap-org/opencap-core (README)
13. https://github.com/Seeeeeyo/opencap-visualizer
14. https://github.com/Seeeeeyo/opencap-visualizer/blob/HEAD/paper/paper.md
15. https://github.com/opensim-org/opensim-viewer
16. https://journals.plos.org/ploscompbiol/article?id=10.1371/journal.pcbi.1011462
17. https://registry.npmjs.org/three/latest
18. https://github.com/mrdoob/three.js
19. https://github.com/mrdoob/three.js/blob/dev/src/animation/AnimationMixer.js
20. https://developer.mozilla.org/en-US/docs/Web/API/HTMLVideoElement/requestVideoFrameCallback
21. https://registry.npmjs.org/@babylonjs/core/latest
22. https://github.com/BabylonJS/Babylon.js
23. https://registry.npmjs.org/@google/model-viewer/latest
24. https://github.com/google/model-viewer
25. https://v2.vuejs.org/lts/
26. https://github.com/opensim-org/opensim-models
27. https://github.com/sceneview/sceneview
28. https://github.com/google/filament
29. https://registry.npmjs.org/react/latest
30. https://registry.npmjs.org/vue/latest
31. https://registry.npmjs.org/@react-three/fiber/latest
32. https://registry.npmjs.org/firebase/latest
33. https://kotlinlang.org/docs/multiplatform/supported-platforms.html
34. https://docs.flutter.dev/platform-integration/web/wasm
35. https://docs.flutter.dev/platform-integration/web/renderers
36. https://firebase.google.com/pricing
37. https://firebase.google.com/docs/storage/faqs-storage-changes-announced-sept-2024
38. https://firebase.google.com/docs/firestore/quotas
39. https://firebase.google.com/docs/firestore/best-practices
40. https://firebase.google.com/docs/firestore/pricing
41. https://cloud.google.com/storage/pricing
42. https://firebase.google.com/docs/storage/security/rules-conditions
43. https://firebase.google.com/docs/firestore/ttl
44. https://firebase.google.com/docs/storage/android/upload-files
45. https://firebase.google.com/docs/storage/web/download-files
46. https://github.com/TooTallNate/Java-WebSocket
47. https://developer.chrome.com/blog/local-network-access
48. https://webrtc.org/getting-started/firebase-rtc-codelab
49. https://ktor.io/docs/server-engines.html
50. https://github.com/NanoHttpd/nanohttpd
51. https://registry.npmjs.org/fflate/latest
52. https://registry.npmjs.org/uplot/latest
53. https://registry.npmjs.org/@rerun-io/web-viewer/latest
54. https://github.com/rerun-io/rerun
55. https://support.google.com/googleplay/android-developer/answer/13327111
56. https://developer.mozilla.org/en-US/docs/Web/API/SubtleCrypto
57. https://web.dev/articles/lcp
58. https://developer.android.com/media/camera/camerax/architecture
