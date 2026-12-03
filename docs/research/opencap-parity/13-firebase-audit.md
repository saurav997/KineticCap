# Firebase audit: what we save and run today

Status: research, not built. Date: 2026-12-03. Part of the OpenCap parity research (see README.md in this folder).

Scope: what KineticCap writes to the phone, to Room and to Firebase today, when it runs sync, what goes wrong, and how to make sync faithful, cheap and idempotent end to end. Capture and pose processing are covered by other notes in this folder; here they matter only as producers of data to store.

## 1. What OpenCap does

OpenCap processes every trial in the cloud. A worker polls a Django REST API, processes the trial, and writes results back keyed by trial and tag. Verified in source:

- **Results are replaced by delete-then-post.** `writeMediaToAPI(..., deleteOldMedia=True)` calls `deleteResult(trial_id, tag)` and then uploads [1] (utils.py:460-484). Each processed artifact (`main_settings`, `pose_pickle`, `marker_data`, `opensim_model`, `session_metadata`, `ik_results`) follows the same pattern [1] (utils.py:1161-1197). `postFileToTrial` uploads to S3 and then POSTs `/results/`; a non-201 response is only printed [1] (utils.py:1286-1306). The two steps are not atomic: a crash between `deleteResult` and the POST leaves the trial with no result for that tag.
- **POST is retried.** `makeRequestWithRetry` retries on 429/500/502/503/504 with `allowed_methods` including POST [1] (utils.py:2127-2160). If the server stored a result but answered 5xx, the retried POST can create a second result row. Whether the server deduplicates is not public, so this is an inference.
- **Claiming.** `app.py` polls `GET trials/dequeue/?workerType=...` [2] (app.py:81-90). In the 2023 opencap-api snapshot (vi3itor fork), dequeue takes `trials[0]` among stopped, unprocessed trials, sets `status='processing'` and calls `save()` with no `select_for_update` [3] (views.py:729-762). Two workers can claim the same trial. The official `opencap-org/opencap-api` repository is not public (the GitHub API returns 404), so current production behaviour is unsourced.
- **Access and storage.** Access is checked per object by `get_session_permission` [3] (views.py:474). Media is stored in S3 [1].
- **Security claims.** The opencap.ai site bundle states: "Data is encrypted in transit and at rest. OpenCap uses HIPAA-compatible cloud infrastructure. You maintain full control over your data." [4]. This is a marketing statement; it is not independently verified.
- **Latency.** OpenCap documents no sync-latency figures (unsourced). A cloud round trip is required before any result exists; there is no offline capture-to-result path.
- **License.** opencap-core is Apache-2.0 (GitHub API).

## 2. What KineticCap does today (with path:line refs)

Line numbers were re-checked on 2026-12-03. `MocapViewModel.kt` is being edited by another session, so its numbers may drift again.

### 2.1 What is saved

Local:

- **One file per session** at `filesDir/sessions/{id}.json`: a `CaptureSession` with every `PoseFrame`, written with `encodeDefaults=true` (`SessionRepository.kt:79-83,165-167`). Each frame holds 33 `LandmarkPoint`s (index, name, and 7 floats: normX/Y/Z, worldX/Y/Z, confidence; `PoseModels.kt:76-86`), 43 anatomical markers and about 32 joint-angle fields (`PoseModels.kt:76-143`). Size per frame is not measured; by field count it is on the order of 10 KB of JSON, so a few MB for 10 s at 30 fps (estimate).
- `config/pipeline_settings.json`, 14 fields (`PoseModels.kt:271-286`).
- `config/calibration_profile.json`, never synced (`SessionRepository.kt:122-125`).
- **Room** `kinetic_account.db` v2: `sync_sessions` (14 metadata columns, no owner column), `sync_settings`, `sync_owner` (one row), `sync_outbox` (`KineticDatabase.kt:14-54`).

Remote (Firestore):

- `users/{uid}/sessions/{sessionId}` and `users/{uid}/settings/pipeline`. Each document is exactly `{payload: <JSON string of SessionSyncRecord or SettingsSyncRecord>, updatedAtEpochMs: <client clock>}` (`FirebaseSyncGateway.kt:139-151`). The payload is opaque to rules and queries. Size is about 0.4 KB per session document (estimate).
- No frames, video or calibration leave the phone. `firebase-storage` is a dependency (`app/build.gradle.kts:117`) but is never called.
- `push()` maps `labProjects` and `labRuns` kinds (`FirebaseSyncGateway.kt:142-143`), but nothing enqueues them.

### 2.2 When sync runs

- Every `saveSession`, `deleteSession` and `saveSettings` enqueues an outbox row and then drains inline (`SessionRepository.kt:104-113,165-192`).
- `loadAllSessions` back-fills an outbox row for any session file without a Room row (`SessionRepository.kt:127-144`).
- Sign-in attaches listeners, pulls the whole collection and drains (`MocapViewModel.kt:946-957`).
- App start registers a 15-minute periodic worker (`MocapViewModel.kt:236`) that pulls the whole collection and then drains (`AccountSyncWorker.kt:23-49`).
- Two snapshot listeners re-apply the whole collection on every event (`MocapViewModel.kt:930-944`; `FirebaseSyncGateway.kt:166-183`).

### 2.3 Findings, worst first

- **F1. A delete on another phone destroys the only copy of a recording.** Phone B holds only a metadata stub (`SessionRepository.kt:218-250`). Deleting it there writes a tombstone (`SessionRepository.kt:176-185`). Phone A's listener applies the tombstone and calls `file.delete()` on the real frames file (`SessionRepository.kt:205-209`). Frames are never in the cloud, so the recording cannot be recovered.
- **F2. Account leak across sign-out.** `signOut()` only stops the listener and calls `FirebaseAuth.signOut` (`MocapViewModel.kt:923-928`; `FirebaseSyncGateway.kt:123-125`). It does not clear the outbox, Room or session files. `SessionRow` and `OutboxRow` have no owner (`KineticDatabase.kt:14-54`). `ownerUid` in `applyRemote` is only blank-checked and then overwritten (`OutboxDrainer.kt:76-77`), so the comment "Rows for a different owner are ignored" (`OutboxDrainer.kt:67-69`) is false. Signing in as B drains A's queued rows into `users/B` (`MocapViewModel.kt:953`), and later edits of A's still-visible sessions also go to B. `docs/FIREBASE_SETUP.md:123` says sign-out hides the sessions; the code does not. Credential Manager `clearCredentialState` is never called, although the Android sign-in guide says to call it on sign-out [25].
- **F3. Guest local-only leak.** The guest saves with `enqueueCloudSync=false` (`MocapViewModel.kt:549-550`), but the next line calls `loadAllSessions` (`MocapViewModel.kt:551`), whose back-fill finds no Room row and enqueues the guest take (`SessionRepository.kt:136-140`). The duplicate skeleton uploads on the next drain. The test asserts only before `loadAllSessions` runs (`AccountSyncTest.kt:146-148`).
- **F4. Demo data pollutes accounts.** Two synthetic sessions with new UUIDs are seeded whenever the folder is empty, through `saveSession` with the default `enqueueCloudSync=true` (`SessionRepository.kt:146-161`). Every new device adds two more to the account, and deleting the last session re-seeds two (`MocapViewModel.kt:984-985`, then `SessionRepository.kt:135-161`).
- **F5. The outbox is not idempotent per entity.** Every enqueue gets a random UUID (`OutboxDrainer.kt:19,34`) with no coalescing key. `pending()` orders globally by time (`KineticDatabase.kt:82`). If row v1 fails it is rescheduled (`OutboxDrainer.kt:59-62`) while v2 of the same entity sends; when v1 retries it overwrites v2 in the cloud. Ten slider moves produce ten rows and ten writes. Unknown kinds return false forever (`FirebaseSyncGateway.kt:144-147`) and backoff has no attempt cap (`SyncModels.kt:63-70`), so a poison row keeps the worker on `Result.retry` (`AccountSyncWorker.kt:34`).
- **F6. Concurrent drains.** Inline drains (save, delete, settings, sign-in) and the worker run with no mutex, read the same pending list and push the same rows. The single static `cloudSyncing` flag is cleared by whichever drain finishes first (`SessionRepository.kt:259-275,437-438`).
- **F7. Unbounded await on the UI path.** `saveSession` awaits the drain (`SessionRepository.kt:165-173`), which awaits the Firestore `set()` Task with no timeout (`SessionRepository.kt:265-270`). The official reference says only that the Task resolves when the write finishes [8]; a Firebase engineer's Stack Overflow answer (secondary, not cited as fact) says it does not complete until the backend commits. `online()` checks `NET_CAPABILITY_INTERNET`, not `VALIDATED` (`FirebaseSyncGateway.kt:68-73`), so on a captive portal the post-save UI and the hub's 3D completion (`MocapViewModel.kt:637-638`) can wait indefinitely. To verify on a device; the fix is the same either way.
- **F8. Stale overwrite and resurrection.** The cloud `updatedAtEpochMs` is the client wall clock (`FirebaseSyncGateway.kt:149`). Inbound apply uses `>=` (`OutboxDrainer.kt:81,89`). Push is a blind `set()`. After a Room reset, back-fill re-enqueues files stamped `createdAt` (`SessionRepository.kt:139`). Sequence: the worker pulls a tombstone, then drains the stale row (`deleted=false`, old time) over it (`AccountSyncWorker.kt:29-33`); the cloud now says alive and new devices show the session. Deleting a file that has no Room row sends no tombstone, so the cloud copy comes back as a stub (`SessionRepository.kt:179-184`).
- **F9. Schema and migration.** Payloads carry no `schemaVersion` (`SyncModels.kt:9-31`). Undecodable payloads are dropped silently (`SnapshotMerger.kt:18-23`). Room uses `exportSchema=false` and `fallbackToDestructiveMigration(dropAllTables=true)` (`KineticDatabase.kt:95-112`). Without a Migration, Room recreates the tables [21], so the next version bump drops unsent outbox rows and tombstones.
- **F10. Read, write and I/O amplification.** Every listener event re-applies the whole collection. Because `>=` matches our own echoes, each event rewrites every session file (read, decode, encode, write) (`SessionRepository.kt:205-250`; `MocapViewModel.kt:935-941`). The settings listener also triggers a full session pass (`FirebaseSyncGateway.kt:171-181`). The worker's full `get()` costs N document reads per run (`FirebaseSyncGateway.kt:157`; `AccountSyncWorker.kt:39`): with 200 sessions and 96 runs a day that is up to 19,200 reads per device per day, against a free quota of 50,000 reads per project per day [6]. 96 runs is a ceiling; WorkManager does not guarantee the 15-minute period [20].
- **F11. Settings sync crosses device boundaries.** `modelChoice` (an ONNX file present on one phone only), `delegate`, `captureQuality`, `useFrontCamera` and `backendServerUrl` (default 127.0.0.1) are synced and applied to other phones (`PoseModels.kt:271-286`; `SessionRepository.kt:252-256`). The running pipeline is not reconfigured after a remote apply (`MocapViewModel.kt:938-940`).
- **F12. Rules and App Check.** The Firestore rule is a recursive wildcard with uid equality only (`firebase/firestore.rules:4-5`): no collection allow-list, no `keys().hasOnly`, no type or size checks, no monotonic check, deletes allowed. A signed-in client can write any document up to the 1 MiB limit at any depth [29]. Storage rules have no size or contentType limit (`firebase/storage.rules:4-5`). App Check is absent (`app/build.gradle.kts:114-119`).
- **F13. Listener death.** Listener errors are ignored (`FirebaseSyncGateway.kt:172,178`). "After an error, the listener will not receive any more events" [7], so live sync silently stops until restart.
- **F14. Google sign-in.** No nonce is passed (`FirebaseSyncGateway.kt:100`) and no email verification is done. For an address whose provider Firebase treats as trusted (Google for @gmail.com), signing in with Google replaces an unverified email/password credential [19]. That is Firebase's intended anti-phishing behaviour; the user-visible risk is losing password sign-in, not account takeover.
- **F15. Two write queues.** Firestore's offline persistence is on by default on Android with a 100 MB cache [5] and queues writes in parallel with the Room outbox, so a write can be queued twice. "terminate() does not cancel any pending writes" [8]. This is harmless today only because blind sets are idempotent per document.

## 3. Options compared

All options are sync infrastructure, so there are no model weights; the weights column is n/a throughout. Accuracy here means fidelity of the synced state (no loss, no duplicates, no resurrection).

| Option | Runs where | Code license | Weights license | Play Store usable | Accuracy (fidelity) | Latency | Maturity |
|---|---|---|---|---|---|---|---|
| A. Status quo: UUID outbox, blind `set()`, opaque payload, full-collection listeners, 15-min full pull | Hybrid | Apache-2.0 (firebase-android-sdk [24], AndroidX) | n/a | Yes | Not faithful: F1, F2, F3, F5, F8, F9 | Save UI blocks on network (F7); every event rewrites all files (F10) | In the app today |
| B. Firestore SDK offline queue only (drop the Room outbox) | Hybrid | Apache-2.0 | n/a | Yes | Last write wins per document [5]; no offline compare-and-set; queue not inspectable; `waitForPendingWrites` Tasks cancelled on user change [8] | Local writes visible to listeners immediately [7]; commit latency unsourced | GA SDK |
| **C. Coalesced per-entity Room outbox + owner column + per-entity `rev` + rules enforcing schema and monotonic `rev` + incremental listener + single-flight drainer (recommended)** | Hybrid | Apache-2.0 | n/a | Yes | One pending row per entity; cloud only moves forward; replays are no-ops; conflicts resolved by explicit client logic (section 5.4) | No network on the UI path; push in background work | Built from GA primitives; new code |
| D. Client transaction per push (read remote rev, write if newer) | Hybrid | Apache-2.0 | n/a | Yes | Strong compare-and-set; transactions fail offline and retry a finite number of times [11] | One extra round trip and billed read per push; online only | GA |
| E. Server-mediated writes through a callable Cloud Function (2nd gen, on Cloud Run) | GCP | MIT (firebase-functions SDK [27]) | n/a | Yes | Server-authoritative; event functions are at-least-once and must be idempotent [13] | Extra hop plus cold starts (unsourced); useless offline | GA |
| F. Opt-in frames backup: binary file to Cloud Storage for Firebase, path keyed by sha256 | Hybrid | Apache-2.0 | n/a | Yes, opt-in and declared in the Data safety form | Lossless if the packer keeps every field; removes the F1 data-loss class and frameless stubs | About 525 KB per 10 s at 30 fps (computed, see notes); transfer time unmeasured | GA |
| G. Self-hosted REST API: Postgres on Cloud SQL + Cloud Run | GCP | PostgreSQL License + own code | n/a | Yes | `SELECT ... FOR UPDATE SKIP LOCKED` for claiming; offline sync must be built | Unsourced; always-on database cost | n/a |
| H. PowerSync (Kotlin SDK, SQLite to Postgres sync) | Hybrid + self-hosted service | Apache-2.0 for powersync-kotlin [23]; repo-level Apache-2.0 for powersync-service [28] (per-package terms not checked) | n/a | Client yes; service terms to confirm | Offline-first SQLite with server-authoritative Postgres | Unsourced | Production SDK; not evaluated in depth |
| I. Option C with Firestore persistence off (memory cache) for the sync gateway | Hybrid | Apache-2.0 | n/a | Yes | Same as C, and removes the second write queue (F15) and the need for `clearPersistence` on sign-out [8] | No SDK offline reads; listener reconnects after 30 min are re-billed (the 30-min free window needs persistence [6]) | GA setting |

Notes:

- **A** is rejected. Keep only Room as the device ledger.
- **B** is simpler but loses owner scoping, a dead-letter path, the guest and demo policies, and any "push only if newer" while offline. The research claim that the SDK queue is scoped per signed-in user is not supported by the docs; only `waitForPendingWrites` is described per active user [8]. Not relied on here.
- **C** is the core of the recommendation. Whether a rule that reads `resource.data` adds a billed read is not stated in the docs (unsourced); `get()`/`exists()` calls in rules are billed, including when the rules reject the request [10].
- **D** is used only inside C's conflict path, not on every push.
- **E** is not needed for metadata. GCP compute is reserved for cleanup and future processing jobs. For account deletion the Firebase "Delete User Data" extension (Apache-2.0, maintained by Firebase) already deletes Firestore paths and Storage prefixes [22]; use it instead of hand-writing that function.
- **F size correction.** A lossless float32 layout of today's frame is 33 landmarks x 7 floats x 4 B = 924 B, 43 markers x 4 floats x 4 B = 688 B, about 32 angles x 4 B = 128 B, plus timestamp, mean confidence and latency: about 1.75 KB per frame, about 525 KB per 10 s at 30 fps (computed from `PoseModels.kt:76-143`). A 1.04 KB layout would drop the normalized coordinates and confidence and would not be lossless.
- **G** is rejected for now: it gives up the offline cache, listeners and rules that Firestore already provides. **H** answers G's offline objection and is worth a spike only if the product moves to a relational backend; it adds a service to run.
- **I** is adopted as part of the recommendation (section 4): Room is already the source of truth, and the Firestore reference advises apps sensitive to cached data between user sessions not to enable persistence [8].

## 4. Recommendation (on-device / GCP cloud / hybrid) and why

**Hybrid: Option C with Firestore persistence off (I), plus opt-in frames backup (F). GCP compute only for cleanup and future processing jobs.**

Why:

- Firestore already provides encryption at rest [26], TLS in transit, listeners, and rules evaluated on every write. The faults in section 2 are client protocol bugs, not missing infrastructure.
- A per-entity `rev` enforced by rules turns every at-least-once path (inline drain, worker, SDK replay after a timeout, a second device) into either a no-op or a clean rejection, with no server and while staying offline-first.
- Server-mediated writes (E) add a hop and need connectivity, without improving correctness over rules plus `rev`.
- Turning SDK persistence off removes the double queue and the test-oriented `clearPersistence` sign-out step. Room keeps the offline ledger and the outbox, so nothing is lost offline.

Priorities:

- **P0, data loss and leaks.**
  1. A remote tombstone never deletes a local frames file. It moves it to a local 30-day "Recently deleted" area. The delete dialog offers "Remove from this phone" (local only, no tombstone) and "Delete everywhere" (tombstone).
  2. Add `ownerUid` to `SessionRow` and `OutboxRow`; stamp the current uid, or `GUEST` when signed out. Drain only rows whose owner equals the current uid. Sign-out stops the listener, cancels unique sync work, calls `clearCredentialState` [25], calls `FirebaseAuth.signOut`, and filters the list to the `GUEST` owner. On the first sign-in with `GUEST` rows, ask before re-stamping them.
  3. Add `syncPolicy` (`CLOUD | LOCAL_ONLY | DEMO`) written at save time. Guest takes are `LOCAL_ONLY` and seeded demos are `DEMO`; neither is ever enqueued. Replace the back-fill in `loadAllSessions` with a one-time migration. Seed demos once per install, tracked by a flag.
- **P1, idempotence.**
  4. Outbox primary key `"$owner:$kind:$entityId"` with `REPLACE`. Each entity has `rev = max(localRev, lastSeenRemoteRev) + 1`, a `writerDeviceId` and a `contentHash`.
  5. One drainer: a process-wide `Mutex` plus a unique one-time expedited WorkManager job with `ExistingWorkPolicy.APPEND_OR_REPLACE` [20]; the periodic job is a fallback. The UI never awaits the network. Each push is wrapped in `withTimeout(20 s)`; the online check uses `NET_CAPABILITY_VALIDATED`.
  6. Typed documents (section 5.3) written in place at `users/{uid}/sessions/{sid}`, with a rule clause that migrates v1 docs (README D3). Only if there are installed builds outside the team (README Q3) use a new path `users/{uid}/s2/{sid}`, so old blind-set clients and new clients do not fight over the same documents during rollout.
  7. Inbound: `docChanges()` only, strict `>` on `rev`, skip documents with `hasPendingWrites`, write Room only, never rewrite frames files, re-attach on error with backoff. The fallback worker queries `serverUpdatedAt > cursor` and is skipped while the listener is attached.
  8. Split settings: `users/{uid}/settings/shared` (filters, cutoff, augmenter, overlays, tutorial) versus device-only fields that never leave the phone (model, delegate, capture quality, camera, backend URL).
- **P2, hardening.**
  9. Firestore and Storage rules as in section 5.5. Tombstones are kept (see 5.4); there is no TTL on session documents.
  10. App Check with Play Integrity: monitor first, then enforce for Firestore, Storage and Auth [17]. Plan for the default quota of 10,000 Play Integrity requests per day [18] (section 8).
  11. Room: `exportSchema=true`, real `Migration(2,3)`, no destructive fallback.
  12. Google sign-in nonce; offer email verification. A clinical tier needs a BAA and a review of which services are covered (section 8).

On-device part: all capture and processing, Room ledger, coalesced outbox, owner scoping, single-flight drainer, incremental apply, local trash, binary frames packer and sha256.

Cloud part: Firestore typed metadata under strict rules and App Check; optional Cloud Storage for frames; the Delete User Data extension [22] for account deletion; one scheduled 2nd-gen Cloud Function that deletes Storage frames for tombstones older than 30 days (idempotent, since deleting a missing object counts as done, and delivery is at-least-once with a 24 h retry window for event functions [13]). Future cloud processing jobs (for example OpenSim IK on a GCP VM) use the job design in 5.6.

Fallback: with Firebase unconfigured or signed out, everything works locally with rows stamped `GUEST` or `LOCAL_ONLY`. If App Check enforcement blocks legitimate users, return to monitoring mode.

## 5. End-to-end design

> **Superseded in part by the folder README, section 2.3.** Where this section and README D2, D3, D4, D6 or D12 disagree, the README wins: the ordering rule is `rev == resource.rev + 1` (create `rev == 1`) or an exact replay with equal `rev` and `editId` (D2), not `rev >` with a `contentHash` replay; typed docs are written in place at `users/{uid}/sessions/{sid}` unless Q3 reports an installed base, then `s2` (D3); pose frames are one lossless `.kcap` blob at `users/{uid}/blobs/sha256/{hex}` (D4, D12), not `frames-{sha}.bin` under `sessions/{sid}/`; jobs are `jobRequests/{jobId}` (client create-only) plus server-only `jobs/{jobId}` (D6). Lines below are edited to match where they name these; the paragraphs on replay (5.2), denial (5.4), Storage rules (5.5) and jobs (5.6) should be read with the same substitutions.

### 5.1 Capture to save (on-device)

Record -> `CaptureSession` frames file written atomically (temp file plus rename) -> one Room transaction: `SessionRow(owner, syncPolicy, rev+1, deleted=false, contentHash)` plus `OutboxRow` keyed `owner:kind:id` with `REPLACE` -> UI banner "Session saved" (no network wait) -> enqueue unique expedited work `kinetic-sync-now`.

### 5.2 Drain (on-device, single flight)

Take the Mutex -> select rows with `owner == currentUid`, `deadLetter == false`, `nextAttemptAt <= now` -> for each row:

1. If backup is on and the session doc does not already record this `framesSha256` (check the Room copy of the last pushed doc, then `getMetadata()` on the Storage path), upload the `.kcap` blob to `users/{uid}/blobs/sha256/{hex}` (README D4, D12). Rules cannot check that the sha in the path matches the bytes [15], so a re-upload is a full billed upload, not a no-op; this check avoids it.
2. `set()` the typed doc under `withTimeout(20 s)`.
3. On success, delete the outbox row only if its `rev` is unchanged (compare-and-delete), so an edit made during the push survives.
4. On permission denied, run the conflict path (5.4).
5. On timeout or offline, reschedule with exponential backoff. After N attempts (open question) set `deadLetter=true` and show it in the sync status.

With persistence off, an abandoned `set()` may still be queued in memory and commit later; the next send then meets an equal `rev`. Rules accept an update whose `rev` and `contentHash` both equal the stored values (see 5.5), so that replay succeeds as a no-op and needs no conflict read.

### 5.3 Typed document

`users/{uid}/sessions/{sid}` in place (or `users/{uid}/s2/{sid}` only if Q3 reports an installed base; README D3):
`{schemaVersion, rev, editId, writerDeviceId, contentHash, clientUpdatedAtMs, serverUpdatedAt (serverTimestamp), deleted, deletedAt, title, activityTag, createdAt, durationMs, fps, frameCount, modelName, reconstruction, trialId, metrics{...}, framesSha256?, framesBytes?}`

`editId` is a random id minted once per local edit and resent unchanged on every retry of that edit; rules use it to tell an identical replay from a real conflict (README D2). `contentHash` is a hash of the user-editable fields and `deleted`, kept as data for the conflict path.

### 5.4 Conflicts and deletes (fixes to the reviewed design)

The rule only accepts `rev == resource.rev + 1` (or an exact replay with equal `rev` and `editId`; README D2). It cannot express "tombstones win ties" or merge. So:

- On denial, server-read the doc (one billed read) and compare:
  - `remote.editId == local.editId`: already applied; drop the row.
  - Local is a tombstone and remote is not: re-push the tombstone at `remote.rev + 1`. Deletes always win.
  - Remote is a tombstone and local is an edit: apply the tombstone locally (move frames to trash); drop the row.
  - Both are edits with different content: field-level merge against the last-seen base (title and tag from the newer `clientUpdatedAtMs`, metrics from the device that recorded the session), re-push at `remote.rev + 1`. If the same field changed on both sides, keep remote and show a "conflict resolved" notice.
- **Tombstones are kept, not TTL-purged.** If a TTL deleted the tombstone, `resource == null` and the create branch would accept any `rev`, so a stale device would resurrect the session. Tombstones are small (strip metrics and frames fields). A scheduled function removes Storage frames for tombstones with `deletedAt` older than 30 days. A TTL would also need billing and is billed as deletes [12]; it is not used for sessions.
- Deleting a file without a Room row still writes a tombstone (fixes F8).

### 5.5 Rules (Firebase)

Firestore:

- Explicit matches only: `users/{uid}/sessions/{sid}` (typed, with a clause that migrates v1 docs; README D3), `users/{uid}/settings/shared`, `users/{uid}/jobRequests/{jobId}` (client create-only; afterwards only `cancelRequested` and `retryNonce` may change) and `users/{uid}/jobs/{jobId}` (client read-only; written by the server only) (README D6). Only if Q3 reports an installed base: typed docs go to `users/{uid}/s2/{sid}`, and the old `sessions` path stays writable during the transition, then becomes read-only, then deny-all.
- `request.auth.uid == uid`; `keys().hasOnly([...])`; type checks; `title.size() <= 200` [9].
- `rev is int && ((resource == null && request.resource.data.rev == 1) || (resource != null && (request.resource.data.rev == resource.data.rev + 1 || (request.resource.data.rev == resource.data.rev && request.resource.data.editId == resource.data.editId))))` (README D2).
- `request.resource.data.schemaVersion >= resource.data.schemaVersion`, so old clients cannot downgrade.
- `request.resource.data.serverUpdatedAt == request.time`, so a client cannot write an arbitrary cursor value and drop out of other devices' incremental queries [9].
- `allow delete: if false` (account deletion goes through the extension with admin privileges).

Storage: `users/{uid}/sessions/{sid}/{file}` with `request.auth.uid == uid`, `request.resource.size < 20 * 1024 * 1024`, `request.resource.contentType == 'application/octet-stream'` [15]. Server-side, a function may compare the object's `md5Hash` metadata if integrity must be proven.

Rules are tested with the Firestore and Storage emulators and `@firebase/rules-unit-testing` before deploy.

### 5.6 Future cloud jobs (GCP)

`users/{uid}/jobs/{sessionId}:{pipelineVersion}:{inputSha}` created create-only by the client. A worker claims it in a transaction (`queued -> processing`, `leaseUntil`, `workerId`) and may re-claim only after the lease expires; transactions give compare-and-set semantics [11]. Results go to deterministic paths with a single `set()`; no delete-then-post and no retried POST.

### 5.7 Other devices and UI

Listener on `sessions` (or `s2` under Q3) with `docChanges()` -> skip `hasPendingWrites` -> strict `rev > local` -> Room metadata upsert -> remote tombstone moves any local frames file to trash -> Sessions list recomposes from Room. Opening a stub with backup on downloads the `.kcap` blob from `users/{uid}/blobs/sha256/{hex}`, verifies sha256, and unpacks.

### 5.8 Sign-out

Stop listener -> cancel unique sync work -> `clearCredentialState` -> `FirebaseAuth.signOut` -> list filtered to `GUEST`. Other owners' rows stay in Room, hidden, and are never drained under another uid.

### 5.9 Export

Export is unchanged (local formats from the local frames file). A session that is only a stub must download its frames first; with backup off, export is disabled for stubs and says why.

### 5.10 Idempotence summary

1. Enqueue: composite key coalesces N edits into one row.
2. Send: doc id is the entity id; a replay with equal `rev` and `contentHash` is accepted with no state change; a stale send is rejected.
3. Remove: compare-and-delete on `rev`.
4. Apply: strict `>` plus echo skip means a repeated snapshot does nothing, with no file I/O.
5. Frames: path keyed by sha256 plus a pre-upload check.
6. Deletes: tombstones persist with a `rev`; Storage cleanup is idempotent under at-least-once delivery [13].
7. Owner scoping: a row is only ever sent under the uid that created it.
8. Jobs: deterministic ids, create-only rules, transactional lease.

### 5.11 Latency budget (targets, not measurements)

| Step | Target | Source |
|---|---|---|
| Stop to "Session saved" | < 300 ms; Room transaction < 50 ms; no network | target, unmeasured |
| Sync-now work starts | about 1 s; expedited work can be deferred by quota | unsourced |
| Metadata push and ack | < 2 s on a validated network; hard timeout 20 s | Firestore commit latency unsourced |
| Second device sees change, both foregrounded | < 5 s | unsourced |
| Frames upload, 10 s clip (~525 KB) | < 3 s at 10 Mbps (about 0.4 s of raw transfer) | computed |
| Sign-out cleanup | < 1 s | target |
| Idle reads | at most 1 billed read per fallback query when nothing changed [6], at most 96 per device per day, fewer when the listener is attached | [6], [20] |

## 6. Acceptance behaviors

Items marked (emulator) can be checked against the Firebase Local Emulator Suite on a single device or emulator; the rest need two phones signed into one account.

1. Tapping Stop shows "Session saved" within 1 s on Wi-Fi, in airplane mode, and on a captive-portal Wi-Fi. The sync line shows "Waiting" offline and returns to "Synced" within 30 s of reconnecting.
2. On a two-phone trial with both phones in the same account, the second phone's Sessions list shows only the hub's "(3D Triangulated)" trial and never a "(guest view)" entry, including after force-stopping and reopening the guest app.
3. Deleting on phone B a session recorded on phone A asks "Remove from this phone" or "Delete everywhere". After "Delete everywhere", phone A shows it under "Recently deleted" within 10 s and can restore it with full playback.
4. "Remove from this phone" on B leaves the session in A's list.
5. Signing out of A and into B on one phone shows none of A's sessions. (emulator) The `users/B` tree contains no document whose id is one of A's sessions.
6. After recording three sessions signed out, the first sign-in asks "Add 3 recordings made while signed out to this account?". Choosing No keeps them on the phone, and (emulator) no document for them appears under the account.
7. Deleting every session does not bring back "Baseline Deep Squat" or "Sagittal Walking Gait". (emulator) A fresh install that signs in adds no demo documents.
8. Moving the Butterworth cutoff slider ten times offline, then reconnecting, leaves the second phone with only the final value within 10 s; its camera, model and backend URL stay unchanged. (emulator) The settings doc's `rev` increased by 1, not 10.
9. Phone A edits a title offline while phone B edits the same title online. Within 10 s of A reconnecting both phones show the same title, and it does not change again over the next minute.
10. Installing an update that changes the database schema, with unsent offline edits, still delivers those edits after the update.
11. With "Back up recordings" on, opening on phone B a session recorded on phone A plays the full skeleton within 5 s on Wi-Fi.
12. (emulator) With 200 sessions and the app idle in the background for 1 h, the emulator's request log shows no full-collection reads, only incremental queries.
13. (emulator) A rules unit test shows: a write with a lower `rev` is denied; an exact replay is allowed; a write with a client-chosen `serverUpdatedAt` is denied; any delete is denied; an unknown field is denied.
14. A session deleted everywhere does not reappear on a phone that was offline for the whole period and then reconnects with stale rows.

## 7. How this beats OpenCap

- OpenCap needs the cloud for every result. KineticCap captures and computes offline, and the save path never waits for the network.
- OpenCap's write-back deletes then re-posts results (leaving a window with no result) [1], retries POST on 5xx (possible duplicates) [1], and its 2023 dequeue claims `trials[0]` without a lock [3]. In this design every hop is idempotent: coalesced outbox, rules-enforced monotonic `rev` with exact-replay acceptance, compare-and-delete, echo-skipping incremental apply, sha256-keyed frames, and lease-based claiming for any future GCP job.
- Security is backed by first-party documents rather than a marketing line: Firestore encrypts data at rest [26], and Firestore, Cloud Storage, Cloud Run and Identity Platform are on Google Cloud's HIPAA list [16]. Strict schema rules and App Check go beyond per-object owner checks.
- Users choose delete scope and get 30-day recovery. OpenCap does not document either (unsourced).

## 8. Risks and open questions

Risks:

- **Rollout.** Old clients push `{payload, updatedAtEpochMs}` blind sets with no `rev` and no attempt cap. Writing new-format docs to a new path (`s2`) avoids rejecting them outright; the old path is made read-only only after a minimum-version gate (Play in-app update or a remote-config check) has moved most users.
- **Concurrent edits.** Field-level merge resolves most cases; same-field edits keep the remote value, which a user may see as their edit being dropped. The notice makes it visible.
- **Persistence off.** No SDK offline reads and listener reconnects after 30 minutes are re-billed [6]. Room covers offline reads, so the user impact is cost only.
- **Privacy.** Frames backup puts movement data in the cloud. It needs a Data safety form update, a privacy policy and explicit consent.
- **HIPAA.** The Google Cloud HIPAA page lists Identity Platform, Firestore, Cloud Storage, Cloud Run and Cloud Run functions, and does not list Firebase Authentication [16]. It also says not to use Identity Platform SDKs and client libraries when interacting with, managing or storing PHI [16]. Firebase-branded paths (Firebase Auth, App Check, the Firebase console) are not named. A clinical tier needs a signed BAA and a design that keeps PHI out of the auth layer.
- **Play Integrity quota.** The default is 10,000 integrity token requests and 10,000 decryptions per day; increases need the project linked in Play Console, are subject to eligibility, and can take up to a week [18]. Request the increase before enforcement and set the App Check token TTL accordingly. Enforcement can lock out uncertified devices and custom ROMs.
- **Expedited work** can be deferred by the OS, so "sync now" latency is not guaranteed [20].
- **set() completion semantics** rest on a secondary source; verify on a device.
- **Lab kinds.** `labProjects`/`labRuns` exist in `push()` (`FirebaseSyncGateway.kt:142-143`) with no enqueue path and no rules; they could ship half-wired while the lab package is being written.

Open questions:

1. Should "Back up recordings" be on by default for signed-in users, opt-in, or a paid tier?
2. Which settings are per person and which per device (for example, the theme)?
3. Should `calibration_profile` (height, mass) sync per account, per subject, or not at all?
4. Is a clinical/HIPAA tier in scope (BAA, region, audit-log retention)?
5. Dead-letter policy: how many attempts, and how dead rows are shown.
6. Should the lab feature sync, and with what schema?
7. Which minimum client version can be forced before the old path is closed?
8. OpenCap's current production API behaviour is private; only the 2023 fork is verifiable.
9. Measurements still needed: session JSON size per second, Firestore commit latency on target phones, listener propagation time.

## 9. Verification notes

Skeptic verdicts and how each was resolved:

- Confirmed and kept: OpenCap delete-then-post [1], non-atomic S3 then POST [1], POST in the retry list [1] (duplicate rows marked as inference), unlocked dequeue in the 2023 fork [3], opencap-core Apache-2.0; code findings F1-F13; listener death after error [7]; 50,000 free reads per day, one-read minimum per query, 30-minute reconnect rule only with persistence [6]; TTL timing and billing [12]; 2nd-gen 24 h retry and idempotence requirement [13]; HIPAA service list [16]; offline defaults and last-write-wins [5]; `waitForPendingWrites` and `clearPersistence` behaviour [8]; transactions [11]; App Check enforcement targets [17]; trusted-provider overwrite [19].
- **Refuted, fixed:** "LandmarkPoint has a name and 8 floats" is index + name + 7 floats (`PoseModels.kt:76-86`).
- **Refuted, fixed:** "Play Integrity quotas are not quantified": the default is 10,000 per day [18].
- **Refuted, fixed:** frames size 1.04 KB/310 KB per 10 s replaced by about 1.75 KB/frame and 525 KB per 10 s for a lossless layout.
- **Refuted, fixed:** "Tombstones win ties" and "re-base at remote.rev + 1" were not enforceable with the proposed rule and the drop-as-superseded policy lost deletes and concurrent edits. Replaced by the `contentHash`-based conflict path in 5.4 with explicit tombstone re-push and field merge.
- **Unsupported, dropped:** "rules reading `resource.data` add no billed read" is now marked unsourced. "The SDK pending queue is per signed-in user" is no longer relied on.
- **Design problems, fixed:** TTL purge of tombstones would allow resurrection, so tombstones are kept and only Storage frames are purged. `terminate()` + `clearPersistence()` sign-out replaced by persistence off [8]. "Content-addressed re-upload is a no-op" replaced by a pre-upload check. `serverUpdatedAt == request.time` added to rules. "A few hundred reads" restated as a ceiling and the acceptance checks moved to emulator equivalents where a console login would otherwise be needed. Rollout poison path addressed with a new collection path and a version gate.
- **License check:** firebase-functions is MIT, not Apache-2.0 (GitHub API, [27]). firebase/extensions is Apache-2.0 [22]. powersync-kotlin is Apache-2.0 [23]; the powersync-service root LICENSE is Apache-2.0 [28], per-package terms not checked.
- **Missed options added:** Delete User Data extension, `serverUpdatedAt` rule, PowerSync, persistence off.
- **Reframed:** F14 is loss of password sign-in, not takeover. The Identity Platform recommendation carries Google's PHI restriction.
- **Line drift:** `MocapViewModel.kt` references re-checked on 2026-12-03 (guest save 549-551, hub save 637-638, signOut 923-928, watchCloud 930-944, sign-in sync 946-957, delete 981-985, worker registration 236).
- **Secondary source noted, not cited as fact:** the Stack Overflow statement on `set()` completion.
- Not re-verified in this pass: the Credential Manager sign-out guidance [25] and the Firestore encryption-at-rest wording [26] come from the research step and were not checked by the skeptic.

## Sources

1. opencap-core `utils.py`: https://github.com/opencap-org/opencap-core/blob/main/utils.py
2. opencap-core `app.py`: https://github.com/opencap-org/opencap-core/blob/main/app.py
3. opencap-api 2023 snapshot (vi3itor fork), `mcserver/views.py`: https://github.com/vi3itor/opencap-api/blob/main/mcserver/views.py
4. opencap.ai site bundle (FAQ text): https://www.opencap.ai/assets/index-Dc141zX7.js
5. Firestore, access data offline: https://firebase.google.com/docs/firestore/manage-data/enable-offline
6. Firestore pricing: https://firebase.google.com/docs/firestore/pricing
7. Firestore, get realtime updates: https://firebase.google.com/docs/firestore/query-data/listen
8. `FirebaseFirestore` Android reference: https://firebase.google.com/docs/reference/android/com/google/firebase/firestore/FirebaseFirestore
9. Firestore rules, control access to specific fields: https://firebase.google.com/docs/firestore/security/rules-fields
10. Firestore rules conditions: https://firebase.google.com/docs/firestore/security/rules-conditions
11. Firestore transactions and batched writes: https://firebase.google.com/docs/firestore/manage-data/transactions
12. Firestore TTL policies: https://firebase.google.com/docs/firestore/ttl
13. Cloud Functions, retry asynchronous functions: https://firebase.google.com/docs/functions/retries
14. Cloud Functions tips: https://firebase.google.com/docs/functions/tips
15. Storage rules conditions: https://firebase.google.com/docs/storage/security/rules-conditions
16. Google Cloud HIPAA compliance: https://docs.cloud.google.com/docs/security/compliance/hipaa
17. App Check, enable enforcement: https://firebase.google.com/docs/app-check/enable-enforcement
18. Play Integrity API setup: https://developer.android.com/google/play/integrity/setup
19. Firebase Auth, users: https://firebase.google.com/docs/auth/users
20. WorkManager, managing work: https://developer.android.com/develop/background-work/background-tasks/persistent/how-to/manage-work
21. Room `RoomDatabase.Builder` reference: https://developer.android.com/reference/androidx/room/RoomDatabase.Builder
22. Firebase Extensions, Delete User Data: https://github.com/firebase/extensions/tree/master/delete-user-data
23. PowerSync Kotlin SDK: https://github.com/powersync-ja/powersync-kotlin
24. firebase-android-sdk: https://github.com/firebase/firebase-android-sdk
25. Android Credential Manager, Sign in with Google: https://developer.android.com/identity/sign-in/credential-manager-siwg
26. Firestore server-side encryption: https://cloud.google.com/firestore/docs/server-side-encryption
27. firebase-functions SDK: https://github.com/firebase/firebase-functions
28. PowerSync service: https://github.com/powersync-ja/powersync-service
29. Firestore usage and limits: https://firebase.google.com/docs/firestore/quotas
