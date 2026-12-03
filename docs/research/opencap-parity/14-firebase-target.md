# Firebase and GCP target data architecture with idempotence

Status: research, not built. Date: 2026-12-03. Part of the OpenCap parity research (see README.md in this folder).

Scope: where full-fidelity capture data, metadata, processing jobs and deletions should live once KineticCap backs up to the cloud, and how every save, upload and job stays idempotent under retries, redelivery and several phones. The audit of what is saved today is in `13-firebase-audit.md`; this note is the target that audit points at. No ML model is involved, so the weights-license column in section 3 is "n/a" throughout.

## 1. What OpenCap does

OpenCap keeps every record on a central server. The server source used here is the `vi3itor/opencap-api` fork. The Stanford-owned API repository is not public (the GitHub API returns 404), so everything below is "as published in that fork" and may differ from what OpenCap runs in production.

- **Stores.** Django REST on PostgreSQL (`django.db.backends.postgresql`, settings.py:116) and files in AWS S3 `us-west-2` through django-storages `S3Boto3Storage` (settings.py:171-172) [3].
- **Models** [1]: `User` (institution, profession, country, otp_verified, newsletter); `Session` (UUID, qrcode, trashed, trashed_at); `Trial` (UUID, status string defaulting to `recording`, trashed, trashed_at); `Video` (video, video_thumb and keypoints file fields); `Result` (media file with a tag); `Subject` (name, weight in kg, height in m, age, gender, sex_at_birth, characteristics, trashed, trashed_at). The API offers rename, trash, restore and permanent_remove for sessions, trials and subjects, plus set_metadata [2].
- **Uploads.** `get_presigned_url` calls `s3_client.generate_presigned_post`, and object names come from `random_filename()`, which returns `'{uuid4}-{filename}'` (utils.py:14-15) [4][2]. A retried upload writes a second object. Nothing is addressed by content hash.
- **Job claiming.** GPU workers in `opencap-core/app.py` loop on `GET trials/dequeue/?workerType=...`, sleep between polls, retry after 15 s on connection errors, and PATCH the trial status to `done` or `error` [5]. `dequeue()` filters trials with `status='stopped'` and no result, takes `trials[0]`, sets `status='processing'` and calls `save()` (views.py:729-761) [2]. There is no `select_for_update` and no conditional update, so two workers polling at the same moment can claim the same trial. A trial counts as uploaded when no `Video` row with an empty video field was updated in the last 15 minutes [2].
- **Reproducibility.** `main.py` reads session metadata keys (`augmentermodel`, `scalingsetup`, `sync_ver`, `filterfrequency`) and stores `main_settings` as a result [6].
- **Local mode.** The web app has a "Save on phone" toggle whose text says: "The data will be saved only on the recording phone(s), not on this computer and not in the cloud during recording", and "Make sure each recording phone has the OpenCap iOS app version 2.1.2 or later" (LocalDataSaveToggle.vue:53,56) [7]. Processing still needs the cloud.
- **Account security.** django_otp `EmailDevice` one-time codes [1][3].
- **Bulk access.** DRF routers plus the Python helpers `download_session`, `get_user_sessions`, `get_subject_sessions` and `batchDownload.py` in opencap-processing [8][9].
- **Latency.** None of these repositories publishes an upload-to-result latency (unsourced). A worker finds a job only on its next poll.
- **Fidelity.** Videos and result files are stored in full, but storage is not content-addressed and dequeue is not atomic, so duplicate objects and double processing are possible by construction. This is read from code; it has not been observed in production.

## 2. What KineticCap does today (with path:line refs)

Line numbers re-checked on 2026-12-03. `MocapViewModel.kt` and the sync files are being edited by another session, so numbers may drift.

**Where data lives**

- Full sessions, every frame, are JSON files at `filesDir/sessions/<id>.json`, written with `File.writeText` (`app/src/main/java/com/kineticcap/mocap/data/SessionRepository.kt:165-167`). The write is not atomic. A decode failure drops the session from the list without a message (`SessionRepository.kt:127-131`).
- Calibration is written locally and never synced (`SessionRepository.kt:122-125`).
- Room `kinetic_account.db` is now version 3: a metadata mirror plus an outbox, built with `exportSchema = false` (`data/sync/KineticDatabase.kt:100-103`). A real `MIGRATION_2_3` now exists (it adds `qcStatus` and `qcReasons`, `KineticDatabase.kt:193-196`), but `fallbackToDestructiveMigration(dropAllTables = true)` is still set (`KineticDatabase.kt:116-117`), so any future version without a migration wipes unsent outbox rows.
- Firestore holds `users/{uid}/sessions/{id}` and `users/{uid}/settings/pipeline`. Each document is `{payload: <JSON string>, updatedAtEpochMs}` written with a blind `doc.set` (`data/sync/FirebaseSyncGateway.kt:133-159`, the set at :156). Session documents also get two typed fields, `qcStatus` and `qcReasons`, copied out of the payload (`FirebaseSyncGateway.kt:153-155`, `data/sync/SyncModels.kt:35-38`). Everything else is opaque to rules and queries.
- The sync record has no schema version, subject, calibration or blob manifest (`data/sync/SyncModels.kt:11-28`).
- Cloud Storage is declared (`firebase-storage` in `app/build.gradle.kts:114-117`, rules in `firebase/storage.rules:1-8`) but never called. No App Check dependency exists.
- Rules check ownership only: `allow read, write: if request.auth != null && request.auth.uid == userId` (`firebase/firestore.rules:1-8`, `firebase/storage.rules:1-8`). There is no schema, size, type or ordering check.

**Idempotence and fidelity defects found in code**

1. **Stale overwrite.** Every edit enqueues a new outbox row with a random UUID (`data/sync/OutboxDrainer.kt:15-43`, UUIDs at :19 and :34). Rows are not coalesced per entity. A failed row is rescheduled with backoff while a newer row for the same session can still succeed (`OutboxDrainer.kt:45-64`, reschedule at :61). The older row later succeeds with a blind set and rolls the cloud document back. The originating phone then ignores the older remote copy because its local `updatedAt` is newer, so the cloud stays stale while the phone reports it is synced.
2. **Wall-clock last-writer-wins with `>=`.** `applyRemote` compares device clocks (`OutboxDrainer.kt:81,89`). Clock skew decides winners, and a tie lets the remote copy overwrite.
3. **Back-fill uses `createdAtEpochMs` as the update time** (`SessionRepository.kt:139`), and enqueues every local session that has no Room row, including sessions saved with `enqueueCloudSync = false` by the guest phone (`ui/MocapViewModel.kt:731-732`). The two seeded demo sessions are saved through `saveSession` and therefore enqueued (`SessionRepository.kt:146-162`).
4. **Settings sync as one blob** stamped with `System.currentTimeMillis()` (`SessionRepository.kt:104-113`), mixing device-local fields with preferences.
5. **Frame-less stubs.** `applyCloudPayloads` writes a `CaptureSession` with no frames for sessions that exist only in the cloud (`SessionRepository.kt:199-251`), so they appear in the list with nothing to replay or export.
6. **Full-collection reads.** `pull()` reads the whole sessions collection, and the listener watches the whole collection (`FirebaseSyncGateway.kt:161-190`), so billed reads grow with the session count.
7. **Delete has no trash.** `deleteSession` deletes the file and enqueues a `deleted = true` tombstone (`SessionRepository.kt:176-185`); there is no restore.
8. **Half-wired kinds.** The gateway routes `labProject` and `labRun` (`FirebaseSyncGateway.kt:142-143`), but nothing enqueues them yet.
9. **Model name.** `modelName` is set from `modelDisplayName`, the selected model choice, at save (`ui/MocapViewModel.kt:708,717,761`). The audit recorded that this is the requested model even when the Reference Twin fallback ran; re-check before relying on it.
10. **Missing entities.** There is no subject entity, job model, reproducibility manifest, App Check, email verification, data API or deletion pipeline.

## 3. Options compared

| Option | Runs where | Code license | Weights license | Play Store usable | Accuracy (fidelity) | Latency | Maturity |
|---|---|---|---|---|---|---|---|
| A. Status quo: Firestore metadata only, opaque JSON payload, wall-clock LWW | hybrid | Firebase Android SDK Apache-2.0 [53]; service proprietary | n/a | yes | Frames never leave the phone; cloud metadata can silently diverge (section 2) | 1 Firestore round trip per edit | shipped, untested without `google-services.json` |
| B. Frames chunked into Firestore documents | cloud | Apache-2.0 SDK | n/a | yes | Lossless if stored as bytes | Many billed writes per session; 1 MiB document limit, 10 MiB request limit [10]; $0.09 per 100,000 writes, $0.03 per 100,000 reads [12]; 100 MB default offline cache would churn [13] | possible, anti-pattern |
| C. **Firestore typed metadata and manifests + Cloud Storage for Firebase content-addressed blobs + Cloud Functions 2nd gen + Eventarc/Workflows + Cloud Run jobs** | hybrid | SDKs Apache-2.0 [53]; firebase-tools MIT [54]; services proprietary | n/a | yes; Blaze plan required for Cloud Storage for Firebase from 3 February 2026 [14] | Lossless float32 blobs named by SHA-256; integrity proven by a server re-hash (see note C) | 1.5 MB pose blob at 10 Mbit/s uplink about 1.2 s (arithmetic) | GA services; App Check replay protection beta [41] |
| D. Blob encoding: plain JSON (kotlinx.serialization, current) | on-device | Apache-2.0 [52] | n/a | yes | NaN cannot round-trip unless `allowSpecialFloatingPointValues` is enabled (not enabled today; unsourced beyond code reading); verbose decimal text | about 10 KB per frame (estimate) | shipped |
| E. Blob encoding: KC2V-style little-endian SoA float32 container with protobuf/Wire header, Deflater or zstd | on-device | protobuf BSD-3-Clause [48]; Wire Apache-2.0 [49]; zstd BSD or GPLv2 (elect BSD) [46]; zstd-jni BSD-2-Clause [47]; `java.util.zip` platform | n/a | yes (zstd-jni native `.so` must meet the 16 KB page-size requirement [45]) | Lossless, NaN-safe, schema-versioned | about 1.6 KB per frame raw, about 1.4 MB per 30 s at 30 fps (arithmetic); zstd -1 ratio 2.896 at 510/1550 MB/s, zlib -1 ratio 2.743 at 105/390 MB/s on Silesia, i7-9700K desktop [46] | mature libraries; KC2V codec already in repo |
| F. Blob encoding: FlatBuffers or Apache Arrow/Parquet | either | Apache-2.0 [50][51] | n/a | yes | Lossless | no phone benchmark found (unsourced) | mature; Android Arrow footprint unsourced |
| G. Dispatch: Firestore trigger -> named Cloud Task -> Cloud Run **service** (HTTP target, OIDC) | cloud | services proprietary; client libraries Apache-2.0 | n/a | yes (server side) | Exactly-once effects from named tasks, a Firestore lease and content-addressed outputs | named-task creation has "significantly increased latency" (not quantified) [25]; HTTP task dispatch deadline 15 s to 30 min [26] | GA |
| G2. Dispatch: Firestore trigger -> named Cloud Task -> Cloud Run **job** execution | cloud | as G | n/a | yes | as G | GPU job instance start about 5 s with preinstalled drivers [27]; jobs capped at 180 executions per 60 s per region and 1,000 running executions per project-region [29] | GA |
| H. Auth hardening: email verification, password reset, optional Identity Platform MFA, App Check with Play Integrity | hybrid | Apache-2.0 SDKs | n/a | yes | MFA needs the Identity Platform upgrade and email verification; documented factor on Android is SMS [38][39]; App Check token TTL 1 h by default (30 min to 7 days) [40] | token refresh around half the TTL [40] | GA except replay protection (beta) [41] |
| I. Deletion and retention: Firestore TTL, GCS lifecycle, GCS soft-delete setting, custom account-delete function (vs Delete User Data extension) | cloud | extension Apache-2.0; services proprietary | n/a | yes, when an in-app path and a web link both exist [37] | TTL deletes "typically within 24 hours" and leave subcollections [35]; soft delete keeps deleted objects 7 days by default [34] | asynchronous, up to about 24 h | GA |
| J. Data API on Cloud Run issuing V4 signed URLs, plus a Python client | cloud | own code; client libraries Apache-2.0 | n/a | yes (server side) | Download verified by SHA-256; signed URL lifetime at most 604,800 s [42] | bounded by egress ($0.12/GiB, 0-10 TiB) [32] | standard pattern |
| K. Firebase Data Connect (managed Postgres) for relational metadata | cloud | proprietary service | n/a | yes | Server-side relational constraints instead of rule logic; listed among App Check-enforceable products [40] | not evaluated | not evaluated here |

**Notes**

- **A** is rejected as the target. It cannot back up or share full-fidelity data and is not idempotent under retry.
- **B** is rejected. Bulk immutable frames belong in Cloud Storage; Firestore should hold small mutable metadata and manifests that point at blobs.
- **C, integrity.** Cloud Storage rejects an upload whose supplied CRC32C or MD5 does not match with a 400 [16], but only when the uploader supplies the hash. The Firebase Android `StorageMetadata.Builder` has no MD5 or CRC32C setter [17], so client `putFile` uploads get no server-side checksum check. Integrity therefore rests on an `onObjectFinalized` function that re-hashes the object. Until then the object is "claimed", and readers must use only blobs the server has marked verified. A server-issued signed resumable upload carrying `x-goog-hash` would give the 400 check on the client path at the cost of a server round trip; not chosen for v1.
- **C, write-once.** Server-side writes use `ifGenerationMatch=0`, which "only proceeds if no object with the specified name exists", fails with 412 otherwise, and means "retries of the upload don't accidentally write the object twice" [15]. From the client, Firebase Storage rules give write-once only with an explicit `resource == null` check: on the core-syntax page `create` applies to "writes to file contents" and `update` only to "(pre-existing) file metadata" [18], so omitting `update` does not stop overwrites. The rules reference shows the immutability pattern `allow write: if resource == null` [19].
- **D** stays as a human-readable export only.
- **E** is recommended for the canonical pose blob. Start with `java.util.zip.Deflater` (no native code) and adopt zstd-jni only if on-phone measurement shows a clear win and the AAR passes 16 KB alignment [45]. The cited compression figures are desktop numbers on Silesia, not float pose data [46].
- **F.** FlatBuffers adds little over a raw SoA container. Parquet is better as an output of the data API (J) for researchers than as the on-phone format.
- **G vs G2.** Cloud Run jobs are capped at 180 executions per 60 s per region, 1,000 running executions per project-region, and Admin API writes at 180 per 60 s [29]; one execution per user job limits scale and adds an API hop [30]. A Cloud Run service fed by a rate-limited Cloud Tasks queue gives per-request dispatch and backpressure. But an HTTP task's dispatch deadline is at most 30 minutes [26] and a service request timeout is at most 60 minutes [31], so work longer than that goes to G2 (GPU job tasks may run up to 12 h [29]). Neither is chosen: the README's D7 picks Eventarc -> Workflows -> Cloud Run jobs with no Cloud Tasks, because kinetics jobs can exceed the 30-minute task deadline (see section 4). Every route uses the same Firestore lease, so the choice does not change correctness.
- **H** is recommended in stages: email verification and password reset now, App Check before any blob upload ships, TOTP or SMS MFA later. Neither MFA page documents an email one-time-code factor, so matching OpenCap's emailed code exactly would need custom code (feasibility unsourced).
- **I.** The Delete User Data extension "will only delete data that it is explicitly configured to delete" [36]; a custom function over the single `users/{uid}` prefix is simpler to keep complete. GCS soft delete is on by default with 7-day retention and soft-deleted objects stay billable and recoverable, including objects removed by lifecycle [34]; the user-data bucket needs its soft-delete retention set to 0 (or short) for real erasure.
- **K** was not evaluated in depth. It would give OpenCap-like relational queries and unique constraints. It is listed so the choice is explicit; Firestore is kept because the app already uses it. Its offline persistence is on by default on Android [13], but the README's D1 turns it off so that the Room outbox is the only write queue; the reason to keep Firestore is the existing integration, not the SDK cache.

## 4. Recommendation (on-device / GCP cloud / hybrid) and why

**Hybrid, local-first.** Option C with encoding E, and components H, I and J. Dispatch follows the README's D7: Eventarc Standard -> Workflows -> Cloud Run jobs connector (see `15-gcp-compute.md` option K), with a 2nd-gen Firestore function as the fallback; no Cloud Tasks. Options G and G2 above are kept as the comparison that led there: the 30-minute HTTP task deadline [26] is too short for kinetics jobs.

- The phone stays the system of record for capture and analysis. Everything in this topic except off-phone backup, multi-device access, heavy reprocessing, account-wide deletion and the bulk-export API works on-device. Those five need a server and run on GCP.
- Firestore holds small, typed, schema-versioned mutable metadata and manifests. Cloud Storage for Firebase holds immutable blobs named by SHA-256. Server-owned state (blob verification, job state, reference counts) lives in documents only the server writes, never in client-revisioned documents.
- Firestore triggers are "delivered at least once" and "Ordering is not guaranteed" [20]; function retries are off by default, so a failed invocation is dropped, and the docs advise using the event ID as an idempotency key and discarding old events [21]. Exactly-once effects therefore come from deterministic IDs, transactions and content addressing, not from the delivery layer.
- Rule-enforced revision numbers fix the stale-overwrite bug without client transactions, which fail offline [22].
- **Region.** Decide before creating the database and bucket. Default `us-central1`: the Always Free Cloud Storage tier for `*.firebasestorage.app` buckets applies only in US-CENTRAL1, US-EAST1 and US-WEST1 [14], and L4 GPUs are offered there [27]. An EU region loses the free storage tier. Whether locations can be changed later is unsourced here; treat the choice as irreversible.
- **Fallback.** Without Blaze, Storage or `google-services.json`, the app stays fully functional local-only ("Saved on this phone"), and export (TRC/MOT/BVH/GLB plus a single-file `.kcap` bundle with manifest and hashes) is the backup route. If the Eventarc -> Workflows route fails its spike, a 2nd-gen Firestore function starts the Cloud Run job directly (D7); either way the lease transaction, not the dispatcher, guarantees exactly-once effects, at the cost of duplicate starts that exit immediately.

## 5. End-to-end design

### 5.1 Data layout

All paths sit under one user prefix so that a prefix delete erases everything.

Firestore (client-writable unless marked server-only):

| Path | Contents |
|---|---|
| `users/{uid}` | profile: institution, profession, country, schemaVersion |
| `users/{uid}/subjects/{subjectId}` | pseudonym code (for example S-0007), heightM, massKg, birthYear, optional sexAtBirth and gender, tags, trashedAt, purgeAt, rev, editId, updatedAt, schemaVersion. **No name**: the real name and contact stay in a local Room table, Tink-encrypted, never synced (`11-sharing-collaboration.md` section 5, README 4.1) |
| `users/{uid}/sessions/{sessionId}` | subjectId, subject snapshot at capture, calibration snapshot, device and camera intrinsics, engineVersion, modelId, modelSha256, actualEngine (records the Twin fallback truthfully), filter params, reconstruction, title, tags, scope (`LOCAL_ONLY` or `CLOUD`), trashedAt, purgeAt, rev, editId, updatedAt, schemaVersion |
| `users/{uid}/sessions/{sessionId}/trials/{trialId}` | name (OpenCap-style `_N` de-duplication), blobs manifest `{pose: {sha256, size, codec, schemaVersion}, video_hub, video_guest, exports...}` with hashes only, no state; rev, editId, updatedAt, trashedAt, purgeAt |
| `users/{uid}/blobs/{sha256}` | **server-only**: kind, size, state (`verified` or `rejected`), refs, verifiedAt |
| `users/{uid}/jobRequests/{jobId}` | created by client: type, pipelineVersion, inputs (sorted hashes), params; afterwards the client may change only `cancelRequested` and `retryNonce` (D6, D8) |
| `users/{uid}/jobs/{jobId}` | **server-only**: state, attempt, leaseId, leaseUntil, outputs manifest, timings, error class |
| `users/{uid}/devices/{installationId}` | device-local settings (camera facing, delegate, backend URL); not applied to other phones |
| `users/{uid}/prefs/app` | synced preferences (theme, tutorial state, filter defaults) |
| `users/{uid}/labProjects/{id}`, `labRuns/{id}` | the kinds another session added; they move to the same typed, rev-checked shape |

Cloud Storage: `users/{uid}/blobs/sha256/{hex}` for pose and export blobs and `users/{uid}/blobs/sha256/{hex}.mp4` for video, so a lifecycle rule can target video with `matchesSuffix` [33]. Custom metadata `{sha256, kind, schemaVersion}`. De-duplication is per user only, never across users, so there is no cross-user existence oracle.

### 5.2 Identity and conflict rules

- `sessionId` and `trialId`: random UUIDv4 minted once at Record and persisted in Room before any I/O. Random rather than time-ordered, because Firestore warns that monotonically increasing IDs can cause hotspots [11]. Two-phone per-phone records use UUIDv5(trialId, role).
- `blobId` = SHA-256 of the canonical encoded bytes.
- `jobId` = SHA-256 of (uid, type, sorted input SHA-256s, pipelineVersion, canonical params JSON), with no sessionId (README D9). A user "Retry" after a failure sets a new `retryNonce` on the same `jobRequests/{jobId}` document, which moves the job from `failed` back to `queued` under the same `jobId` (D8); new settings produce a new `jobId` naturally.
- Mutable documents carry `rev`, `editId` (a UUID per edit) and `updatedAt = serverTimestamp()`. Rules require `rev == 1` on create and `request.resource.data.rev == resource.data.rev + 1` on update (exact increment, so a client cannot jump to an arbitrary rev), and `request.time == request.resource.data.updatedAt`, the documented server-timestamp check [23].
- A local edit sets `rev = lastSeenRemoteRev + 1` and records `baseRev = lastSeenRemoteRev`.

### 5.3 Phone side

1. **Capture.** Frames stream to an append-only `sessions/<id>/pose.kcap.tmp` (KC2V-style SoA float32, NaN-safe, protobuf header with schemaVersion). Finalize with `AtomicFile`, which ensures the file "has been completely written and sync'd to disk before renaming" [44]. SHA-256 and CRC32C are computed in the same streaming pass. JSON becomes an export.
2. **Room v4 ledger.** `exportSchema = true`, keep the existing `MIGRATION_2_3`, add an explicit `Migration(3,4)`, and remove the destructive fallback. Tables: sessions, trials, subjects, blobs (sha256 PK, path, size, crc32c, localState `local|uploading|uploaded`, uploadSessionUri, attempts), outbox with `UNIQUE(kind, entityId)` plus rev, baseRev and editId. Edits upsert the outbox row, so only the latest state is queued.
3. **Outbox drain.** Typed fields, never JSON string payloads. On success, delete the row only `WHERE kind=? AND entityId=? AND rev=?`, so a newer edit that replaced the row while the send was in flight is kept. Firestore offline persistence is turned off (README D1), so the Room outbox is the only write queue and each row is sent with a plain `set()`; a duplicate send of the same edit (`rev == resource.rev && editId == resource.editId`) succeeds as a no-op under the D2 replay clause. On `PERMISSION_DENIED`, read the remote document: if its `editId` equals ours, the write already applied, so mark success. Otherwise it was superseded: three-way merge per field against `baseRev` (fields changed only locally win; fields changed on both sides take the remote and show "Changed on another device"), set rev = remote rev + 1, and re-enqueue.
4. **Blob upload.** WorkManager unique work per sha256 (`KEEP`); on Android 14+ use a user-initiated data transfer job for video, which Google recommends for long user-started transfers, with WorkManager below API 34 [43]. Steps: probe `users/{uid}/blobs/{h}`; if verified, done. Otherwise `putFile(file, metadata{sha256, kind, schemaVersion})`, persisting `getUploadSessionUri` to Room as soon as it is non-null so a killed process resumes ("Sessions last one week") [24]. The upload doc warns that the caller must ensure the file has not changed between uploads [24]; content-addressed files never change. A rules denial because the object exists counts as success.
5. **Sync reads.** Listeners and pulls are scoped to `updatedAt > cursor` and paged. Cloud-only sessions show as "In cloud, tap to download" rows built from the manifest; download is by hash and verified before use. No frame-less stubs.
6. **Scope.** Each recording is `Phone only` or `Back up` (OpenCap "Save on phone" parity). Back-fill respects scope; demo sessions are `LOCAL_ONLY`; the guest phone defaults to `Phone only`.
7. **Auth and App Check.** App Check Play Integrity provider installed in `Application.onCreate` before other Firebase calls, debug provider in debug builds [40]. `sendEmailVerification`, `sendPasswordResetEmail`, masked password field, profile form. Backup stays disabled until the email is verified.

### 5.4 Firebase and GCP side

- **Storage rules.**
  ```
  match /users/{uid}/blobs/sha256/{name} {
    allow read: if request.auth.uid == uid;
    allow create: if request.auth.uid == uid
                  && request.auth.token.email_verified
                  && resource == null
                  && request.resource.size < capFor(name)
                  && request.resource.contentType.matches('application/octet-stream|video/mp4')
                  && name.matches('^' + request.resource.metadata.sha256 + '(\\.mp4)?$');
    allow update, delete: if false;
  }
  ```
  `resource == null` is what makes the path write-once [19]. Emulator tests must prove an overwrite is denied.
- **Firestore rules.** Per-collection `keys().hasOnly`, types and sizes; rev and server-timestamp checks (5.2); immutable `createdAt` and IDs; `email_verified` for writes; `blobs` and `jobs` server-only; `jobRequests` created with a fixed field set, after which an update may change only `cancelRequested` and `retryNonce` (D6). Because the Android SDK has no create-only write outside transactions, a second `set()` on an existing job request is evaluated as an update and denied; the client treats `PERMISSION_DENIED` on a job request as "already exists" and listens to `jobs/{jobId}`.
- **`onObjectFinalized`.** Re-hash the object. On match, a transaction sets `blobs/{h}` to verified (setting verified twice is a no-op). On mismatch, delete that generation with an `ifGenerationMatch` precondition [15] and set `rejected`.
- **Jobs.** `onDocumentCreated(jobRequests/{jobId})`: in a transaction, create `jobs/{jobId}` with `state=queued` if absent, else stop. Dispatch follows README D7: Eventarc Standard routes the document event to Workflows, which starts a Cloud Run job execution through the jobs connector (`15-gcp-compute.md` option K); a 2nd-gen Firestore function is the fallback. Dispatch may run twice; only the execution that wins the lease transaction works, and the loser exits 0. Cloud Run `maxRetries = 0`, so the sweeper is the only retry path (D8). An `onDocumentUpdated(jobRequests/{jobId})` handler moves a `failed` job back to `queued` when `retryNonce` changes. The worker runs a transaction `queued -> running` with leaseId and leaseUntil, downloads inputs by hash, computes, writes outputs with `ifGenerationMatch=0` [15], then a fenced transaction requires `state == running && leaseId == mine` and sets `succeeded` with the outputs manifest, timings and pipelineVersion. Failures are retryable (the sweeper sets attempt+1 and re-queues after backoff, at most 3 attempts, D8) or permanent. A scheduled sweeper re-queues expired leases and re-dispatches jobs stuck in `queued`; it is mandatory because a failed trigger is dropped by default [21]. Events older than a cutoff are discarded [21].
- **Trash and purge.** Trash sets `trashedAt` and `purgeAt = trashedAt + 30 days` on the session and its trials (rev+1). After `purgeAt`, a scheduled function (Cloud Scheduler) purges per README D5: it deletes the trials and other subcollection documents, decrements `blobs/{h}.refs` transactionally for each manifest it removes, deletes blobs at refs 0 with a generation precondition [15], deletes job outputs, and reduces the session document to `{rev, deleted, deletedAt}`. The session document itself is never deleted, so a stale device cannot re-create it, and "not found" counts as success, so the purge is re-runnable. Clients cannot delete documents. No TTL policy on subjects, sessions or trials: TTL leaves subcollections and gives no ordering [35]; TTL is used only for `shareLinks` and `invites` (D5).
- **Lifecycle.** Video (`matchesSuffix: .mp4`) to Nearline at 90 days, past the 30-day trash window, so trashed video does not incur Nearline early-deletion charges (minimum durations per [32]); export bundles deleted at 7 days. No `AbortIncompleteMultipartUpload` rule: Firebase uses resumable uploads, not XML multipart. Lifecycle changes "can take up to 24 hours" [33].
- **Soft delete.** Set the user-data bucket's soft-delete retention to 0 [34], so deleted blobs are erased and not billed for 7 days.
- **Account deletion.** A callable function (App Check replay protection with `consume` [41]) and a web page for the Play web-link requirement [37] recursively delete `users/{uid}` in Firestore, the `users/{uid}/` Storage prefix, then the Auth user. Re-runnable until nothing remains.
- **Data API (J).** Cloud Run service verifying a Firebase ID token or a hashed personal access token, plus `X-Firebase-AppCheck` for app clients [41]. Endpoints: list subjects, sessions and trials (paged by updatedAt), a manifest per session, V4 signed URLs (7 days at most [42]), and an async export-bundle job writing zip or Parquet to blobs. A pip-installable Python client skips files whose hash it already has.
- **Testing.** `firebase.json` with auth, firestore, storage and functions emulators; rules tests with `@firebase/rules-unit-testing` (`initializeTestEnvironment`, `assertFails`, `withSecurityRulesDisabled`) [55] run in CI via `firebase emulators:exec`.

### 5.5 Data flow

RECORD: Room inserts session and trial rows (UUIDv4, scope, subject and calibration snapshots, engine/model/filter manifest); frames stream to `pose.kcap.tmp`. SAVE: AtomicFile finalize, hashes, Room blob row, list updates. Stop here if `LOCAL_ONLY` or signed out. SYNC: outbox writes session and trial documents; BlobUploadWorker probes, uploads, resumes; `onObjectFinalized` verifies; all phones see `blobs/{h}` turn verified. OTHER PHONE: listener shows "In cloud"; open downloads by hash and checks SHA-256. CLOUD PROCESS (optional): client creates `jobRequests/{jobId}`; trigger creates `jobs/{jobId}` and Workflows starts a Cloud Run job execution; worker leases, computes, writes outputs write-once, fenced transaction sets succeeded; the phone downloads outputs by hash. EXPORT: from the local blob, or from the data API for researchers.

### 5.6 Idempotence summary

| Operation | Idempotency key | Mechanism |
|---|---|---|
| Blob upload | SHA-256 | Object name is the hash; `resource == null` rule; `ifGenerationMatch=0` server side [15]; persisted resumable URI [24]; server re-hash before verified |
| Metadata write | (entityId, rev, editId) | Rule `rev == resource.rev + 1` and server timestamp [23]; coalesced outbox; conditional row delete; own-write detection by editId |
| Session and trial identity | UUID minted at Record; UUIDv5(trialId, role) | Re-save writes the same document |
| Job request | jobId = SHA-256(uid, type, sorted input hashes, pipelineVersion, params) | Create rule with a fixed field set (later only `cancelRequested`, `retryNonce`); trigger creates job if absent in a transaction; user retry sets `retryNonce` on the same jobId |
| Dispatch | jobId plus lease | Eventarc -> Workflows -> Cloud Run job (D7); a duplicate execution loses the lease transaction and exits 0 |
| Job state | leaseId | Lease transaction and fenced final transaction [22]; content-addressed outputs |
| Blob GC | (blob, manifest) | Transactional refcount; generation-precondition deletes |
| Account delete | uid prefix | Recursive delete, re-runnable |

### 5.7 Latency budget

All figures are targets to be measured; the only sourced number is the GPU instance start.

| Step | Target | Basis |
|---|---|---|
| Save to row visible (30 s take, about 1.4 MB) | 300 ms | target |
| Rename, trash, restore visible locally | 100 ms | target |
| Metadata on a second phone's listener (Wi-Fi) | 2 s | target, unsourced |
| 1.5 MB pose blob uploaded and verified at 10 Mbit/s | 5 s | about 1.2 s transfer (arithmetic) plus re-hash and function start (unmeasured) |
| 15 MB 30 s video at 10 Mbit/s | 20 s | about 12 s transfer (arithmetic) |
| Job dispatch | unknown | Eventarc delivery, Workflows overhead, job start and image pull are unquantified (`15-gcp-compute.md`) |
| GPU instance start | about 5 s | [27] |
| CPU reprocessing of a 30 s trial, tap to result | 2 min | target with no evidence; measure |

### 5.8 Cost per 30-second session (list-price arithmetic)

Firestore default table $0.03 / $0.09 / $0.01 per 100,000 reads / writes / deletes; free 50,000 reads, 20,000 writes, 20,000 deletes per day and 1 GiB, with TTL deletes not in the free tier [12]. GCS Standard single-region about $0.02/GiB-month, egress $0.12/GiB [32]. Cloud Run $0.000018/vCPU-s, $0.000002/GiB-s, L4 non-zonal $0.0001867/s; free 240,000 vCPU-s and 450,000 GiB-s per month, no GPU free tier [28].

- Pose blob 1.5 MB: about $0.00003 per month. Video 15 MB: about $0.0003 per month in Standard.
- About 10 writes and 10 reads: about $0.00001.
- CPU job, 2 vCPU, 4 GiB, 60 s: (2 x 0.000018 + 4 x 0.000002) x 60 = about $0.0026.
- L4 job, 4 vCPU, 16 GiB, 120 s: (4 x 0.000018 + 16 x 0.000002 + 0.0001867) x 120 = about $0.035.

## 6. Acceptance behaviors

1. With airplane mode on, record and save a 30-second trial. It appears at the top of Sessions within 1 s with a "Saved on this phone" badge, and replay and export work.
2. Turn the network on while signed in with a verified email. Within 10 s the badge reads "Backed up". The Firebase console shows one session document with typed fields (no `payload` string) and exactly one object under `users/{uid}/blobs/sha256/` whose name equals the hash shown in session details.
3. Start backing up a trial with video, force-stop the app at about 50 % progress, and reopen it. Progress resumes from 50 % or more, and the console shows exactly one object for that hash.
4. Save the same trial twice, or export and re-import the same `.kcap`. No second Storage object appears and Sessions shows one entry.
5. On phone A offline, rename a session to "Squat A". On phone B online, rename it to "Squat B". Bring A online. Both phones show the same title within 10 s, the phone whose edit lost shows "Changed on another device" with an option to reapply, and the title never flips back after it settles.
6. Make three quick renames on a flaky network, then wait. The console and a second phone show the final name, never an earlier one.
7. Record with "Phone only", then sign in and wait 5 minutes. The session never appears in the console and stays badged "Phone only". The two demo sessions never appear in the console.
8. On a second phone on the same account, a backed-up session shows "In cloud". Tapping it downloads the frames, and the exported TRC has the same SHA-256 as the first phone's export.
9. Create subject "P01" (1.80 m, 75 kg), record three sessions, open the subject: it lists them. Change mass to 80 kg. Old sessions still show 75 kg in their Reproducibility card; new sessions show 80 kg.
10. A session's Reproducibility card shows the engine version, the engine that actually ran ("Reference Twin (fallback)" when the neural model was unavailable), the model file hash, filter cutoffs and the calibration snapshot.
11. Move a session to Trash. It leaves Sessions and appears in Recently deleted with "Deletes in 30 days". Restore it: it returns with all frames on both phones.
12. In the emulator, set a session's `purgeAt` in the past and run the scheduled purge function. Its trials and its unreferenced blob are removed; a blob still referenced by another trial stays; the session document remains as `{rev, deleted, deletedAt}`. Running the purge a second time changes nothing.
13. Tap "Process in cloud" twice quickly, and also on a second phone. One job card appears on both phones, the console shows one `jobs` document and one result object, and the card moves queued, running, succeeded.
14. In the emulator, let a running job's lease expire and run the sweeper. The job returns to queued and finishes once, with one result object.
15. After a job failure, "Retry" sets `retryNonce` on the same `jobRequests/{jobId}`; the same job card moves back to queued and on to succeeded, `attempt` increases, and the console still shows one `jobs` document for that jobId.
16. Delete the account in Settings (and separately via the web link). The app signs out and clears local data. In the emulator the user's Firestore tree and Storage prefix are empty; in production, `gcloud storage ls --soft-deleted` on the prefix shows nothing, confirming soft-delete retention is 0.
17. The rules test suite passes in CI under `firebase emulators:exec`, including: user B cannot read user A's sessions; a stale or skipped rev is denied; a client cannot write `jobs` or `blobs`; a blob whose name does not match `metadata.sha256` is denied; a second write to an existing blob path is denied.
18. With App Check enforced, a request with a valid ID token but no App Check token (for example from curl) is rejected, and the Play build works normally.
19. Sign up with email and password. Backup stays disabled with "Verify your email to back up" until the link is clicked. "Forgot password" sends a reset email. The password field is masked.
20. The Python client downloads everything for subject P01 with verified hashes. Running it again downloads 0 bytes and reports everything up to date.
21. Change the theme on phone A and it changes on phone B. Change the camera facing or delegate on phone A and phone B is unchanged.

## 7. How this beats OpenCap

1. **Local-first.** OpenCap needs its cloud to produce any result; "Save on phone" only defers upload [7]. KineticCap captures, analyses and exports offline, and backs up full-fidelity data with a per-recording scope the code enforces.
2. **Write-once storage.** OpenCap names uploads `'{uuid4}-{filename}'` [4], so a retry creates a duplicate. KineticCap names blobs by SHA-256, writes them once, verifies them server-side, and de-duplicates within an account.
3. **Exactly-once processing.** OpenCap's published dequeue claims `trials[0]` without a lock and workers poll [2][5]. KineticCap derives jobIds from input hashes, dispatches through Eventarc and Workflows, and fences state with a lease, so double taps, redelivered events and dead workers cannot double-process or lose a job.
4. **Reproducibility.** OpenCap records a handful of metadata keys [6]. KineticCap records engine version, model hash, the engine that actually ran, filter parameters, subject and calibration snapshots, and input and output hashes, so re-exports are byte-identical.
5. **Safe multi-device sync.** Server timestamps and exact rev increments mean a late retry cannot roll data back, and conflicts produce a visible notice.
6. **Deletion and cost.** In-app and web account deletion meet the Play policy [37]; trash has a 30-day restore; soft delete is disabled for real erasure. Data costs about $0.0003 per session-month at list prices; compute costs cents per job, only when asked.
7. **Researcher access.** A token-authenticated API with signed URLs, Parquet/TRC/MOT bundles and an incremental, hash-verified Python client, the counterpart of `batchDownload.py` [9].

## 8. Risks and open questions

**Risks**

- Rules cannot hash content. Between upload and the server re-hash, a wrong object can sit at a hash path; readers must trust only `blobs/{h}.state == verified`.
- The exact-increment rev rule turns concurrent edits into denials. The merge and editId logic must be correct or a client can loop; it needs unit tests through the existing `OutboxDrainer` test seam.
- Firestore triggers are at-least-once and unordered, and retries are off by default [20][21]; the sweeper is mandatory.
- Eventarc -> Workflows dispatch latency is undocumented, and the Firestore -> Workflows route needs a spike (`15-gcp-compute.md`).
- Cloud Run job execution limits [29] bound throughput; L4 quota defaults to 3 GPUs per region for new projects and GPU jobs need non-zonal redundancy [27].
- Blaze is required for Cloud Storage for Firebase [14], so self-hosted forks need billing. Video and egress drive cost.
- Subject demographics plus motion data are sensitive personal data: consent flow, privacy policy, Play Data safety declaration, possibly an EU region and processing agreements.
- zstd-jni native code must be 16 KB page-aligned [45]; size and alignment of the AAR are unverified. Deflater avoids the risk.
- Play Integrity needs Google Play services; sideloaded, emulator and de-Googled devices fail App Check without debug tokens. Play Integrity quota is not on the provider page (unsourced).
- The repo is edited concurrently; the migration must cover the `labProject` and `labRun` kinds.
- Moving the canonical store from JSON to `.kcap` needs a one-time migration; a decode failure must quarantine and show the file, not drop it.
- TTL, lifecycle and recursive deletes are asynchronous; the UI must not promise immediate erasure.

**Open questions**

- Region: `us-central1` (free storage tier, L4, lowest list prices) or an EU region for residency? Must be decided before creating the database and bucket.
- Upload raw video by default, per session, or per subject consent?
- Retention defaults: 30-day trash? Video to Nearline at 90 days? A per-account cap?
- Is OpenCap's emailed one-time code required, or are email verification plus optional MFA enough? Identity Platform pricing was not researched.
- Team or lab sharing would change the `users/{uid}` prefix to an `orgs/{orgId}` model and the rules (see `11-sharing-collaboration.md`).
- Personal access tokens versus Firebase sign-in from Python; who owns revocation UX?
- Firestore Standard or Enterprise edition? This design assumes Standard pricing and TTL behavior.
- Measurements still needed: `.kcap` encode time and size for 30 s and 5 min takes at 30 and 60 fps; backup time on LTE and Wi-Fi; Cloud Run cold start including image pull; named-task creation latency.
- Which cloud workers from other topics (OpenSim IK and dynamics, server-side re-inference) consume the job pipeline, and how their params are canonicalized so jobIds stay stable.

## 9. Verification notes

The skeptic's review was applied as follows.

- **Refuted: "Cloud Storage rejects uploads whose CRC32C/MD5 does not match" as a client-path fidelity guarantee.** The 400 exists [16], but the Firebase Android `StorageMetadata.Builder` cannot supply these hashes [17]. Removed from the accuracy claim; integrity now rests on the `onObjectFinalized` re-hash, and readers gate on the server-only `blobs/{h}` state.
- **Refuted: "allow create and no update" gives write-once.** Storage `create` covers content overwrites [18]. The rule now includes `resource == null` [19], and an overwrite-denied emulator test is an acceptance behavior.
- **Refuted: "no objects under `users/{uid}/` within 24 h" proves erasure.** GCS soft delete keeps deleted objects for 7 days by default, billable and recoverable [34]. The design sets soft-delete retention to 0 and the acceptance check lists soft-deleted objects.
- **Unsupported: cloud-job latency targets** ("dispatch under 2 s", "result within 2 min"). Kept only as labelled targets; the only sourced number is the 5 s GPU start [27].
- **Design problems fixed:** server-owned state moved out of client-revisioned trial documents into server-only `blobs` and `jobs`; job requests split from job state, with `PERMISSION_DENIED` treated as "exists" and a `rerun` field in the jobId; outbox row delete made conditional on rev, the client resend-on-timeout removed, and own-write detection by `editId` added so the SDK's own queued retry is not misread as a conflict; rev rule tightened from `>` to `== +1`; TTL extended to trials because TTL leaves subcollections [35]; `AbortIncompleteMultipartUpload` dropped; video Nearline transition moved past the trash window; acceptance tests for TTL and lease expiry moved to the emulator; region choice surfaced as irreversible.
- **Corrections applied:** server-timestamp rule check cited to `rules.firestore.Request` [23]; Cloud Tasks ID reservation "up to 24 hours (or 9 days for queue.yaml/queue.xml)" [25]; Cloud Run job limits added [29]; TTL deletes have no free tier [12]; GPU region list in [27] also includes asia-southeast1 and asia-south1 (invitation only) and an RTX PRO 6000 option, not used here.
- **Missed options added:** Cloud Tasks to a Cloud Run service (G) [29][30]; UIDT jobs for large uploads [43]; bucket soft-delete retention [34]; Firebase Data Connect (K, not evaluated) [40].
- **Extra lookups made for this note:** Cloud Tasks HTTP dispatch deadline "[15 seconds, 30 minutes]" [26]; GCS lifecycle supports `matchesSuffix` [33]; Cloud Run request timeout ceiling of 60 minutes [31]; `AtomicFile` wording [44]; rules unit-testing API names [55].
- **Code re-read on 2026-12-03 (second pass):** Room moved from v2 to v3 with a real `MIGRATION_2_3` but kept the destructive fallback; the gateway now writes typed `qcStatus`/`qcReasons` next to the payload; line numbers in section 2 were updated to match.
- **Code re-read:** the skeptic noted `updatedAtEpochMs` is the enqueue time. In code the outbox copies `record.updatedAtEpochMs` (`OutboxDrainer.kt:23`), which `saveSession` sets to the save time but back-fill sets to `createdAtEpochMs` (`SessionRepository.kt:139`); section 2 records the back-fill case.
- **Aligned with the README decisions (2026-12-04):** Firestore persistence off, Room outbox the only queue (D1); scheduled purge function, session doc reduced to a tombstone and never deleted, TTL only for share links and invites (D5); Eventarc -> Workflows -> Cloud Run jobs dispatch, no Cloud Tasks (D7); `retryNonce` on the same jobId replaces the earlier `rerun` field (D8); jobId hashes uid and type, no sessionId (D9); subjects sync a pseudonym code, never a name (11 section 5); the conflict notice reads "Changed on another device" (B6).
- **Baseline caveat:** OpenCap server claims come from the `vi3itor/opencap-api` fork, not a Stanford-owned repository.
- **Licenses:** no blocker. All listed code is Apache-2.0, MIT, BSD or BSD-electable; ship notices in an open-source-licenses screen.

## Sources

1. vi3itor/opencap-api, `mcserver/models.py`. https://github.com/vi3itor/opencap-api/blob/HEAD/mcserver/models.py
2. vi3itor/opencap-api, `mcserver/views.py`. https://github.com/vi3itor/opencap-api/blob/HEAD/mcserver/views.py
3. vi3itor/opencap-api, `mcserver/settings.py`. https://github.com/vi3itor/opencap-api/blob/HEAD/mcserver/settings.py
4. vi3itor/opencap-api, `mcserver/utils.py`. https://github.com/vi3itor/opencap-api/blob/HEAD/mcserver/utils.py
5. opencap-core, `app.py`. https://github.com/opencap-org/opencap-core/blob/HEAD/app.py
6. opencap-core, `main.py`. https://github.com/opencap-org/opencap-core/blob/HEAD/main.py
7. opencap-viewer, `LocalDataSaveToggle.vue`. https://github.com/opencap-org/opencap-viewer/blob/HEAD/src/components/ui/LocalDataSaveToggle.vue
8. opencap-processing, `utils.py`. https://github.com/opencap-org/opencap-processing/blob/HEAD/utils.py
9. opencap-processing, `batchDownload.py`. https://github.com/opencap-org/opencap-processing/blob/HEAD/batchDownload.py
10. Firestore usage and limits. https://firebase.google.com/docs/firestore/quotas
11. Firestore best practices. https://firebase.google.com/docs/firestore/best-practices
12. Firestore pricing. https://cloud.google.com/firestore/pricing
13. Firestore offline data. https://firebase.google.com/docs/firestore/manage-data/enable-offline
14. Cloud Storage for Firebase pricing-plan changes FAQ. https://firebase.google.com/docs/storage/faqs-storage-changes-announced-sept-2024
15. GCS request preconditions. https://docs.cloud.google.com/storage/docs/request-preconditions
16. GCS hashes and ETags. https://docs.cloud.google.com/storage/docs/hashes-etags
17. Firebase Android `StorageMetadata.Builder`. https://firebase.google.com/docs/reference/android/com/google/firebase/storage/StorageMetadata.Builder
18. Storage Security Rules core syntax. https://firebase.google.com/docs/storage/security/core-syntax
19. Storage Security Rules reference. https://firebase.google.com/docs/reference/security/storage
20. Cloud Functions Firestore triggers. https://firebase.google.com/docs/functions/firestore-events
21. Cloud Functions retries. https://firebase.google.com/docs/functions/retries
22. Firestore transactions and batched writes. https://firebase.google.com/docs/firestore/manage-data/transactions
23. Rules reference, `rules.firestore.Request`. https://firebase.google.com/docs/reference/rules/rules.firestore.Request
24. Upload files on Android (resumable sessions). https://firebase.google.com/docs/storage/android/upload-files
25. Cloud Tasks `tasks.create`. https://docs.cloud.google.com/tasks/docs/reference/rest/v2/projects.locations.queues.tasks/create
26. Cloud Tasks `Task` resource (dispatchDeadline). https://docs.cloud.google.com/tasks/docs/reference/rest/v2/projects.locations.queues.tasks
27. Cloud Run jobs with GPUs. https://docs.cloud.google.com/run/docs/configuring/jobs/gpu
28. Cloud Run pricing. https://cloud.google.com/run/pricing
29. Cloud Run quotas and limits. https://docs.cloud.google.com/run/quotas
30. Execute Cloud Run jobs. https://docs.cloud.google.com/run/docs/execute/jobs
31. Cloud Run request timeout. https://docs.cloud.google.com/run/docs/configuring/request-timeout
32. Cloud Storage pricing. https://cloud.google.com/storage/pricing
33. GCS Object Lifecycle Management. https://docs.cloud.google.com/storage/docs/lifecycle
34. GCS soft delete. https://docs.cloud.google.com/storage/docs/soft-delete
35. Firestore TTL policies. https://firebase.google.com/docs/firestore/ttl
36. Delete User Data extension. https://extensions.dev/extensions/firebase/delete-user-data
37. Google Play account deletion requirements. https://support.google.com/googleplay/android-developer/answer/13327111
38. Firebase Auth multi-factor on Android. https://firebase.google.com/docs/auth/android/multi-factor
39. Identity Platform MFA. https://docs.cloud.google.com/identity-platform/docs/web/mfa
40. App Check with Play Integrity on Android. https://firebase.google.com/docs/app-check/android/play-integrity-provider
41. App Check for a custom backend. https://firebase.google.com/docs/app-check/custom-resource-backend
42. GCS signed URLs. https://docs.cloud.google.com/storage/docs/access-control/signed-urls
43. Android user-initiated data transfer jobs. https://developer.android.com/develop/background-work/background-tasks/uidt
44. Android `AtomicFile`. https://developer.android.com/reference/android/util/AtomicFile
45. Android 16 KB page sizes. https://developer.android.com/guide/practices/page-sizes
46. zstd README and license. https://github.com/facebook/zstd/blob/dev/README.md
47. zstd-jni LICENSE. https://github.com/luben/zstd-jni/blob/master/LICENSE
48. protobuf LICENSE. https://github.com/protocolbuffers/protobuf/blob/main/LICENSE
49. Square Wire LICENSE. https://github.com/square/wire/blob/master/LICENSE.txt
50. FlatBuffers LICENSE. https://github.com/google/flatbuffers/blob/master/LICENSE
51. Apache Arrow LICENSE. https://github.com/apache/arrow/blob/main/LICENSE.txt
52. kotlinx.serialization LICENSE. https://github.com/Kotlin/kotlinx.serialization/blob/master/LICENSE.txt
53. firebase-android-sdk LICENSE. https://github.com/firebase/firebase-android-sdk/blob/main/LICENSE
54. firebase-tools LICENSE. https://github.com/firebase/firebase-tools/blob/main/LICENSE
55. Firebase Security Rules unit tests. https://firebase.google.com/docs/rules/unit-tests
