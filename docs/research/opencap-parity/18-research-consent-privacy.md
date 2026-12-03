# Research consent, data-sharing levels and privacy

Status: research, not built. Date: 2026-12-04. Part of the OpenCap parity research (see README.md in this folder).

Scope: subject consent, OpenCap's four data-sharing levels, what may leave the phone at each level, face de-identification of video, withdrawal and erasure, backup leakage, Google Play privacy declarations, and the GCP pieces a clinical or research tier needs. This file builds on two siblings and does not repeat them. [11-sharing-collaboration.md](11-sharing-collaboration.md) designs subjects, the consent flow, roles, links and the BAA question. [08-session-video.md](08-session-video.md) designs video recording and the on-device `DeidentifyWorker`. Where this file changes or extends either, it says so.

## 1. What OpenCap does

Checked against opencap-viewer (Apache-2.0 [7]), opencap-core and the opencap.ai web bundle.

1. **Consent attestation is per subject.** Creating a subject requires a checkbox: "I, the research Participant, have provided informed consent to the research Investigator conducting this study." It links the Terms and Privacy Policy and is stored on the subject record (`edited_subject.terms`, SubjectDialog.vue:142-154) [2]. 11 §1 item 3 records the same.
2. **Upload to the OpenCap team is a separate required checkbox, per session.** Before the neutral trial: "The subject understands that the recorded identified videos and processed data are stored in secure PHI-compliant storage and agrees to share them with the OpenCap development team for algorithm development..." (Neutral.vue:136) [1].
3. **The four levels control public sharing, not upload.** The required select is introduced by "Please select which data the subject is willing to share publicly" (Neutral.vue:149) and offers (Neutral.vue:577-580) [1]: "Share processed data and identified videos", "Share processed data and de-identified videos", "Share processed data", "Share no data". opencap-core validates the same four strings as the session metadata key `datasharing` (utils.py:1009-1014) [3]. The Terms say "Data will be shared publicly with the research community in accordance with" the choice [4]. Every level still uploads identified video to OpenCap, because of item 2.
4. **Terms and FAQ** (strings in the opencap.ai bundle; the `/terms-conditions` page renders by JavaScript and is empty to a fetcher) [4]: use is "free of charge for academic or non-profit organization non-commercial research or educational use only. Use of the Service by any commercial entity for any purpose, including research, is prohibited." "All data, including videos, is visible to the OpenCap development team and may be used for algorithm development." De-identified means "videos with face blurring". The Investigator must let the Participant choose "prior to every data collection". FAQ: "Data is encrypted in transit and at rest. OpenCap uses HIPAA-compatible cloud infrastructure."
5. **Public flag.** A per-session `public` boolean is set by the owner, in bulk with `Examples/makeSessionsPublic.py` [6] (11 §1 item 1).
6. **Policy** (summarised in 11 §1 from the privacy policy [5]): AWS under a Stanford BAA; videos treated as PHI, processed data as pseudonymised; retention 50 years unless the investigator deletes; publicly shared data is not deleted "unless a participant requests their data be removed"; investigators must put the four options in their own consent forms.
7. **How OpenCap blurs faces is unsourced.** The public opencap-core tree has no blur or de-identification step (searched independently in 08 §1). No recall figure is published.
8. **Not visible in the public code:** a versioned consent text, a consent history per subject, or a participant-facing withdrawal flow. Withdrawal of public data is by request (item 6).

## 2. What KineticCap does today (path:line refs)

KineticCap has no subject entity, no consent record, no sharing level and no video. Rechecked in the tree on 2026-12-04 (the working tree has uncommitted edits by another session in the sync files; line numbers below are from that working tree).

- **Rules.** Firestore: `match /users/{userId}/{document=**} { allow read, write: if request.auth != null && request.auth.uid == userId; }` (`firebase/firestore.rules:4-6`). Storage has the same shape (`firebase/storage.rules:4-6`). Any client of the owner can rewrite or delete any document, and nothing forces a server timestamp.
- **Push.** `FirebaseSyncGateway.push` picks the doc by outbox kind (`app/src/main/java/com/kineticcap/mocap/data/sync/FirebaseSyncGateway.kt:139-147`), writes `payload` and `updatedAtEpochMs` = the device's enqueue time (`:150-151`), adds `qcStatus` and `qcReasons` for sessions through `sessionCloudExtras` (`:153-155`, defined at `SyncModels.kt:35-38`) and calls a blind `doc.set(fields)` (`:156`). The outbox row id is now `kind:entityId` (`OutboxDrainer.kt:18`), so rows coalesce per entity, but ordering still depends on device clocks.
- **Room.** `kinetic_account.db`, version 4, with migrations 2→3 and 3→4 but still `fallbackToDestructiveMigration(dropAllTables = true)` (`app/src/main/java/com/kineticcap/mocap/data/sync/KineticDatabase.kt:104-122`). A consent record queued in the outbox would be lost on a schema jump without a migration.
- **Backup.** `android:allowBackup="true"` with no `dataExtractionRules` or `fullBackupContent` (`app/src/main/AndroidManifest.xml:15`; `res/xml/` holds only `file_paths.xml`). `targetSdk` is 35 (`app/build.gradle.kts:15`). Session JSON lives in `filesDir/sessions` (`app/src/main/java/com/kineticcap/mocap/data/SessionRepository.kt:94`). Per the Auto Backup docs, `getFilesDir()` and database files are backed up by default, and with no `<device-transfer>` section device-to-device transfer is fully enabled [29].
- **Subject data.** One global `CalibrationProfile.subjectHeightCm` / `subjectMassKg` (`app/src/main/java/com/kineticcap/mocap/domain/model/PoseModels.kt:148-149`). Nothing ties a session to a person. `CaptureSession.videoFilePath` exists but is unused (`PoseModels.kt:209`, 08 §2).
- **Dependencies.** firebase-bom 33.13.0 with auth, firestore, storage (`app/build.gradle.kts:114-117`); MediaPipe `tasks-vision:0.10.35`, which contains the Face Detector task (`:123`); `onnxruntime-android:1.32.0` (`:126`); CameraX 1.5.3 without `camera-video` (`:77`, `:98-101`).
- **Location advice.** `docs/FIREBASE_SETUP.md:55` suggests `nam5` and says the location cannot be changed later.
- **No account deletion and no privacy-policy link** in the app (a search for account or user delete calls finds only local session-file deletes, `SessionRepository.kt:182`, `:213`).
- **Positive:** no Analytics or Crashlytics dependency, so no non-BAA Firebase product receives data (11 §2).

## 3. Options compared

Detectors and blur (for the de-identified video), then consent storage, audit, identity and platform pieces.

| Option | Runs where | Code license | Weights license | Play Store usable | Accuracy | Latency | Maturity |
|---|---|---|---|---|---|---|---|
| A. Pose head box (landmarks 0-10 from the dense pass), inflated (08 option F) | on-device | our code; MediaPipe Apache-2.0 | MediaPipe Pose (Apache-2.0). RTMPose body7 weights are out of Play builds (README D13, 07), so Play builds use MediaPipe keypoints | yes | unmeasured; head keypoints are unreliable or hallucinated when the subject turns away (no source either way) | no extra model; the dense pass already runs (08 §5.2) | our pattern |
| B. MediaPipe Face Detector, BlazeFace full-range | on-device | Apache-2.0 [8] | Apache-2.0 [9] | yes | recall 98.9% (gender), 99.2% (skin tone), 99.3% (subregion); precision 99.8%, 99.6%, but 89.3% (88.1-89.6%) across subregions; faces up to about 5 m, box sides at least 5% of the image; "individuals looking away / back of the head" out of scope [9] | model inference about 145 FPS Pixel 4 CPU (XNNPACK), 165 FPS Pixel 4 GPU, 90 FPS Pixel 3 GPU, 50 FPS one Pixel 3 core [9]; no full-pipeline figure | GA |
| B'. BlazeFace short-range | on-device | Apache-2.0 | Apache-2.0 [10] | yes | for faces within about 2 m (selfie) [10]; misses mocap distance (08 §3) | 2.94 ms CPU / 7.41 ms GPU, Pixel 6, whole task pipeline [8] | GA |
| C. YuNet (opencv_zoo `face_detection_yunet_2023mar`) | on-device | MIT [12] | MIT [12] | yes | WIDER Face val AP easy/medium/hard 0.8844/0.8656/0.7503 fp32, 0.8810/0.8629/0.7503 int8 (README table); the same README's intro gives 0.834/0.824/0.708 [11]; detects faces from about 10x10 px [11] | 160x120 input, OpenCV DNN on single-board computers: 2.30 ms Khadas Edge2, 4.62 ms VIM3, 6.23 ms Raspberry Pi 4B [13]. No ONNX Runtime or phone figure (unsourced) | mature; paper [14] |
| D. deface with CenterFace | cloud (Python CLI) | MIT [15] | MIT [16]; training-data terms not checked | server-side only | no published benchmark (unsourced) | not published (unsourced) | active |
| E. InsightFace SCRFD / RetinaFace | either | MIT (code) | "non-commercial research purposes only" [17] | **no** | not considered | n/a | rejected on weights |
| F. Google ML Kit Face Detection | on-device | proprietary SDK [18] | bundled, proprietary | yes | not published [18] | "fast enough to be used in real-time applications", no number [18] | GA; duplicates B |
| G. Blur baked post-capture by a Media3 Transformer GL effect (08 `DeidentifyWorker`) | on-device | Apache-2.0 | n/a | yes | union of A and B, fail-closed ladder, self-audit (08 §5.2) | at most 1x clip + detector pass (08 §5.7, target) | components GA; blur effect our code |
| G'. Inline blur through CameraX `CameraEffect` on the VIDEO_CAPTURE target [19] | on-device | Apache-2.0 | n/a | yes | no look-ahead: a frame encoded before a face is found cannot be blurred later | adds detector + shader time to every live frame (unmeasured) | GA API; not usable in high-speed sessions (08 §3 C) |
| H. Whole-body anonymised variant: skeleton-only rendered video, or a person silhouette from MediaPipe Image Segmenter | on-device | Apache-2.0 | skeleton: n/a; segmenter weights license not checked | yes (skeleton) | removes face, body shape, clothing, tattoos and background from the frame; motion stays | skeleton render through Transformer + overlay (08 §5.5); segmenter unmeasured | skeleton: our code |
| I. Append-only consent docs in Firestore, create-only, `serverTime == request.time` | cloud + phone outbox | Firebase SDK Apache-2.0 | n/a | yes | rules can force the server write time: for writes with server timestamps, `request.time` "will be equal to the server timestamp" [20]; `diff().affectedKeys().hasOnly()` locks fields [21] | local save first; server write when online | GA |
| J. Cloud Healthcare API FHIR store, `Consent` resource [38] | cloud | managed | n/a | yes | BAA-listed by name [23] | network round trip (unsourced) | GA; 11 option I |
| K. Cloud Storage retention policy with Bucket Lock for an audit copy | cloud | managed | n/a | yes | "Once you lock a policy, you cannot remove it or reduce the retention period"; objects cannot be deleted or replaced before retention; locking puts a lien on the project and the bucket cannot be deleted until every object meets retention [28] | async, trigger-driven | GA |
| L. Identity Platform instead of plain Firebase Authentication | cloud | same client SDK | n/a | yes | BAA-listed, with Google's caveat not to handle PHI in its SDKs [23]; plain Firebase Auth is not listed [23] and runs "only from US data centers" [24] | same as Firebase Auth (unsourced) | GA; 11 option J; Google's comparison lists BAA coverage as Yes for Identity Platform and No for Firebase Authentication [25] |
| M. Firebase App Check with Play Integrity | hybrid | Apache-2.0 SDK | n/a | yes | rejects requests from non-app clients [39] | token per session (unsourced) | GA; README 4.4 P2, 14 option H |
| N. Firestore CMEK database | cloud | managed | n/a | yes | new databases only, set at creation, access-request release; a key unavailable for more than 7 days may lead to deletion; Gen1 functions unsupported [26] | none at read time (unsourced) | restricted release |

Notes:

- **B is the detector.** It is already a dependency, both licenses are Apache-2.0, and full-range covers mocap distance. 11 §3 N marked the full-range weights license "not checked"; it is now checked: the card says Apache-2.0 [9]. The 145 FPS figure is model inference on a Pixel 4; the 2.94 ms figure is the short-range task pipeline on a Pixel 6. They are different measurements and are not compared.
- **C is not a better small-face detector at the benchmarked size.** About 10 px minimum on a 160 px-wide input is about 6% of the width, no smaller than BlazeFace's 5%. The advantage needs a larger input, for which no latency exists. C is kept for one job: an independent second detector in the self-audit (section 5.3), because README B38 notes the self-audit uses the same detector as the blur and cannot catch faces outside BlazeFace's envelope. Its opencv_zoo timings are OpenCV DNN on SBCs, not ONNX Runtime on a phone.
- **G over G'.** A constrained high-speed session allows only preview and encoder surfaces, so no ImageAnalysis frames reach pose or a face detector at 60/120/240 fps (08 §3 C). An inline effect would have no input exactly at OpenCap-parity rates, and it cannot apply a temporal hold backwards. G runs after Stop on the stored MP4 and has neither limit. It also adds nothing to the live frame budget, which is already over target (53.9-58 ms camera-to-overlay against ≤ 50 ms, README §3).
- **A requires B and vice versa.** B excludes faces turned away [9]; A covers them when the head keypoints are right. Neither has a measured recall on full-body rear-camera footage.
- **H** answers a risk G cannot: body shape, clothing and tattoos identify people, and so does motion (section 8). A skeleton-only video is the only variant here that removes appearance entirely.
- **D, E, F** are not used. D is optional as an offline cross-check in GCP; E is blocked by its weights; F duplicates B under a closed license.

## 4. Recommendation

**On-device by default; cloud only for what a phone cannot do (cross-user public data, read-time enforcement, a tamper-resistant record, and erasure when the phone is gone).**

1. **Keep OpenCap's four levels, with OpenCap's meaning: public sharing.** Copy the four strings verbatim (with opencap-viewer's Apache-2.0 attribution, 11 §5.7) and label the control "Public sharing", as 11 §5.1 step 4 does. They decide what may enter a public projection or dataset (11 §5.1 step 12). Reusing the familiar strings for a different meaning would mislead participants who know OpenCap.
2. **Add two separate, unbundled choices** in the same consent record:
   - **Video in the investigator's cloud: None / De-identified / Original.** This caps 08's device setting "Upload video (Off / De-identified / Original)" (08 §5.4): the effective upload is the lower of the two. Default None.
   - **Algorithm development: yes / no** (default no), separate from the public level, as 11 §5.1 step 4 designs (GDPR Art. 7(4) asks whether consent is conditional [34]).
3. **Consent record** is 11's FHIR-shaped, append-only document (11 §5.3), extended with `choices.cloudVideo`. Signature or "paper consent on file, form ID", a PDF receipt and a guardian field stay as in 11. Only hashes sync.
4. **De-identification** is 08's post-capture `DeidentifyWorker` (option G: pose head box ∪ BlazeFace full-range, fail-closed ladder, self-audit), unchanged except: it runs only when consent allows a de-identified upload or public de-identified video, and the self-audit adds YuNet as a second detector once a phone benchmark passes (section 5.3). A skeleton-only variant (option H) is offered for public sharing.
5. **Withdrawal is enforced at read time** (rules and the resolver check `consentStatus` on every read, 11 §5.1 step 13), with an idempotent trigger for cleanup. A fan-out deletion alone would leave access open until it ran.
6. **Writes follow README D1, D4, D10 and D16.** Consent docs are created by plain `set()` from the outbox; rules deny every update; `PERMISSION_DENIED` triggers a read-and-compare. Videos go to `users/{uid}/blobs/sha256/{hex}.mp4` and are trusted only after the server re-hash (`onObjectFinalized`, README 4.2 rule 9).
7. **Platform fixes now (no feature needed):** `dataExtractionRules` excluding sessions and the database from both `<cloud-backup>` and `<device-transfer>`, plus `fullBackupContent` for Android 11 and lower; videos in `noBackupFilesDir` (08); in-app and web account deletion; accurate Data safety and Health apps declarations.
8. **Clinical tier only** (README Q4): Identity Platform (option L), App Check enforced, Bucket-Locked audit copy of consent metadata (option K) after counsel sets the retention, optional FHIR store (option J), CMEK database (option N) in a separate project.

Why on-device: blurring after capture costs at most about one clip length on the phone (08 target) and uses Apache-2.0 parts already in the APK. Identified video reaches our cloud only when the subject picked "Original". That is a smaller cloud footprint than OpenCap's, where every level uploads identified video [1][4]. Data processed only on the device and not sent off it need not be disclosed in Play Data safety [30], so the default configuration (nothing uploaded) declares less.

Why some cloud: a phone cannot stop a link or a public copy from being read after withdrawal when that phone is off or lost, cannot curate data across users, and cannot hold a record its owner cannot edit. Those three need Firestore rules and a small 2nd-gen function, all already in the README architecture (§2.1).

**Disagreement with the research draft this file was built from.** The draft proposed mapping the four strings onto upload gating, an inline encoder-shader blur with "0 s post-processing", a Firestore transaction in the drainer, `users/{uid}/trials/{trialId}/deid_v{algo}.mp4` paths, and asia-south1 as the Firestore default. Each is replaced above: the strings keep OpenCap's public meaning (section 1 item 3); the blur is post-capture (high-speed and look-ahead reasons above); transactions fail offline and README D1 forbids them on the normal path [40]; the path has no deviceId and collides in a multi-phone rig, so README D4 blobs are used; the region is README Q2's decision and must be co-located with GCP compute (15).

## 5. End-to-end design

### 5.1 Data model

Paths are shown under `users/{uid}` (README 2.1). If README Q7 picks teams, the same documents move under `projects/{p}` as in 11 §5.3; nothing else changes.

- `subjects/{s}` `{code, heightCm, massKg, birthYear, tags[], consentId, consentStatus: none|active|withdrawn, publicLevel, cloudVideo, algorithmDev, rev, serverUpdatedAt, deleted}`. `consentStatus` and the three choice fields are copies of the latest consent, written in the same batch as the consent (11 §5.1 step 4). Names and contact stay on the phone, Tink-encrypted (11 option L).
- `subjects/{s}/consents/{c}` (create-only), 11's shape plus `cloudVideo`:
  `{status: active|inactive, scope: 'research', templateVersion, templateSha256, locale, choices{publicLevel, cloudVideo, algorithmDev}, collectorUid, deviceTime, serverTime, signatureSha256?, receiptSha256?, guardian?{relation, signatureSha256}, supersedes?, contentSha256}`.
  `publicLevel` is one of `identified_video | deidentified_video | processed_only | none`, shown with OpenCap's four strings. `contentSha256` is SHA-256 over the canonical JSON of every field except `serverTime`; it identifies the decision for replay checks.
- `sessions/{sid}` gains `{subjectId, consentId}` at create; both are immutable afterwards (`affectedKeys()` excludes them on update) [21]. The consent in force at capture is therefore fixed for that session.
- `sessions/{sid}/videos/{deviceId}_{variant}` (08 §5.3) gains `consentId`; `variant` is `original | deid | skeleton`; `blobSha256` points at `users/{uid}/blobs/sha256/{hex}.mp4` (README D4).
- Phone: Room tables `subject`, `consent` (insert-only DAO, no update or delete queries), `video_asset` (08). Session JSON gains `subjectId`, `consentId`. Signature PNG and receipt PDF in `noBackupFilesDir/consent/{c}/`.

### 5.2 Data flow

1. **Consent.** Opening the flow mints `consentId` (UUID) and stores a Room draft, so double taps and process death reuse it (README 4.2 rule 1). The screen shows the template text in full with its version and SHA-256, then three separate controls: Public sharing (OpenCap's four strings, default "Share no data"), Video in your cloud (None / De-identified / Original, default None), Algorithm development (No / Yes, default No). Then signature or paper-form ID, guardian if the subject is a minor (age rules in section 8), investigator attestation. Save writes the consent row, the subject's copied fields and one outbox row `owner:consent:{c}` in one Room transaction.
2. **Record gate.** Record is disabled until the selected subject has an active consent on the current template version (11 §5.1 step 5). This gate is client-side; rules enforce the consequences (no sync, upload or sharing without active consent).
3. **Capture.** Session JSON gets `subjectId` and `consentId`. If "Record video" is on, the original goes to `noBackupFilesDir/videos/{sessionId}/{deviceId}.mp4` (08 §5.1). It never enters Auto Backup [29].
4. **De-identify (post-capture, WorkManager).** Enqueued only if the consent allows a de-identified variant (`cloudVideo == deidentified`, or `publicLevel == deidentified_video`). Unique work `deid-{sessionId}-{deviceId}-{deidAlgoVersion}`; output keyed `(sourceSha256, deidAlgoVersion)` (08 §5.2). Blur region per frame: dense-pass head box ∪ BlazeFace full-range boxes, dilated; fail-closed ladder from 08: nearest frame's head box, else top third of the person box, else the whole frame. Self-audit in 5.3.
5. **Upload gate (drainer, at send time).** Before sending a video blob the drainer re-reads the subject's latest local consent, not the one at capture. Upload proceeds only if: signed in, email verified, scope = Back up (README 2.1); `consentStatus == active`; the variant is allowed by `min(device setting, consent.cloudVideo)`; for `deid`, the self-audit passed. A withdrawal or downgrade made after capture therefore stops pending uploads on the phone at once.
6. **Sync.** Consent doc and subject copy go in one batch (`set()` for the consent, rev-guarded `set()` for the subject, README D2). Video: resumable upload to the blob path (create-only), then the `videos/{…}` doc after the blob exists (README 4.2 rule 10).
7. **Server.** `onObjectFinalized` re-hashes the blob and marks `blobs/{h}.state = verified` (README 2.1). A Firestore trigger on `consents` maintains public projections (11 §5.1 step 12) and runs withdrawal cleanup (5.4).
8. **Reads.** Member reads go through rules; link and public reads through the resolver (11 §5.1 step 10). Both check `subject.consentStatus == 'active'` and, for video, that the consent allows that variant.

### 5.3 Self-audit (the recall gate)

- Pass 1 (08 §5.2, README B38): full-range BlazeFace over every frame of the output. Any detection: "Blur check failed: not uploaded".
- Pass 2 (new, behind a benchmark gate): YuNet int8 through ONNX Runtime at an input large enough that a face 3% of the frame width is at least 10 px (about 360 px wide). It ships only after it runs on the reference phone within 1x clip length for 60 fps and finds at least one face on a labelled clip set where BlazeFace finds none. Until then the second pass is off, and the README B38 caveat (same detector for blur and audit) stays in the UI help text.
- Sampled manual review: the app shows 12 evenly spaced frames from the blurred file and asks the investigator to confirm before the first upload of each subject. A "No" blocks that subject's uploads and records a `deidReview: rejected` flag in Room.

### 5.4 Withdrawal, downgrade and erasure

- **Withdraw or downgrade.** Append a new consent with `status: inactive` (withdrawal) or new choices (downgrade), and update the subject copy in the same batch. Works offline (11 §5.1 step 13).
- **Read-time effect.** Rules and the resolver check the subject copy on every read, so access stops at the next server read with no fan-out (11 §5.6).
- **Cleanup trigger (2nd-gen function, idempotent).** On a consent whose choices no longer allow a variant: delete `videos/{…}` docs of that subject's sessions for disallowed variants; delete their blobs only if a reference scan finds no other live doc (README D5); remove public projections; revoke links. It sets target states and treats "not found" as success, so redelivery is harmless. It writes `subjects/{s}/enforcement/{consentId}` `{doneAt: serverTime, objectsDeleted}` (doc id = the consent id, so a rerun overwrites with the same state).
- **On the phone.** Withdrawal offers "Also delete this subject's videos from this phone" (default on) and deletes originals, de-identified copies, signature and receipt, keeping session kinematics unless the investigator also chooses "Delete sessions".
- **Account deletion (Play requirement)** [31]: in-app Settings → "Delete my account and data", and a web form. Uses the Delete User Data extension pattern (11 §5.1 step 15). Retained: a minimal consent-proof record per subject (`templateSha256`, `contentSha256`, `serverTime`, `status`; no code, no anthropometrics) only if the study needs proof of consent, disclosed in the privacy policy as Play requires for retained data [31] and justified under GDPR Art. 17(3)(e) (legal claims) [34]; counsel confirms (11 open question 5). If a Bucket-Locked audit copy exists, its objects cannot be deleted before retention ends [28], so it may hold only those minimal fields.

### 5.5 Rules sketch

- `consents`: `allow create` if owner (or editor, 11) and `request.resource.data.serverTime == request.time` [20] and `collectorUid == request.auth.uid` and `choices.publicLevel in [...]` and `choices.cloudVideo in ['none','deidentified','original']` and `keys().hasOnly([...])`; `allow update, delete: if false`.
- `subjects`: rev-guarded (README D2); `consentStatus`, `consentId` and the choice fields may change only in a batch whose `getAfter(consents/{newConsentId})` exists and matches (1 extra read).
- `sessions`: `subjectId`, `consentId` immutable after create; create or update with a `bundle`, or visibility other than private, requires `get(subject).consentStatus == 'active'` (11 §5.4).
- `videos/{deviceId}_{variant}`: create requires the subject active and the variant allowed by the subject's copied `cloudVideo` (`original` needs `cloudVideo == 'original'`; `deid` needs `deidentified` or `original`). 2 gets.
- Storage `users/{uid}/blobs/sha256/{hex}.mp4`: create if owner and `resource == null`; no client update or delete (README D16). Storage rules cannot see consent cheaply for a content-addressed path, so an uploaded blob without a `videos` doc that references it is never readable by others and is removed by the orphan sweep after 8 days (README 4.2 rule 10).
- `enforcement/**`, `publicSessions/**`, audit: client write false.
- App Check enforced on Firestore, Storage and functions [39] (README 4.4 P2).

### 5.6 Idempotence

- **Consent create.** Plain `set()` from the outbox (README D1, D10). First send creates the doc. A replay arrives as an update (`update` applies to writes to existing documents [22]) and is denied, because the update rule is `false` and because `serverTime` on a replay would differ anyway. On `PERMISSION_DENIED` the drainer reads the doc: equal `contentSha256` means already applied, and the row is acked; different means a real conflict (two devices minted the same id, which should not happen), and the row is dead-lettered and shown. **Disagreement with README 4.2 rule 11**, which lists consents among records that accept identical replays (`request.resource.data == resource.data`): a doc with a server timestamp can never compare equal on replay, so for consents the D10 read-and-compare path applies instead. README §2.3 D24 records this and rule 11 now carves consents out.
- **Subject copy.** Rev-guarded `set()` with `editId` replay clause (README D2).
- **De-identified file.** Keyed `(sourceSha256, deidAlgoVersion)`; rerun with the same key is skipped if the file exists and its persisted hash matches (08 §5.6).
- **Video blob.** Content-addressed, create-only; resumable session URI persisted (README 4.2 rule 9). The server re-hash, not client metadata, decides whether a blob is usable, so a truncated or corrupted object is never trusted. The same file uploaded from two sessions is one object; two phones in a rig produce different bytes and different paths.
- **Cleanup trigger.** Sets states, never toggles; "not found" counts as success; enforcement doc id = consent id. Events older than the cutoff are dropped (README 4.3 rule 9).
- **Audit copy (clinical tier).** Written with `ifGenerationMatch=0` to `audit/{uid}/{s}/{c}.json` [41]; redelivery cannot duplicate or alter it.

### 5.7 Backup and device transfer

`res/xml/data_extraction_rules.xml` (Android 12+) with the same exclusions in both `<cloud-backup>` and `<device-transfer>`: `file` `sessions/`, `exports/`, `config/` only if it holds subject data, `database` `kinetic_account.db` (and its `-wal`/`-shm`); keep `sharedpref` UI prefs. `res/xml/backup_rules.xml` with the same `<exclude>` list via `android:fullBackupContent` for Android 11 and lower (minSdk is 26). Reasons: a missing `<device-transfer>` section leaves D2D fully on, and on some devices `allowBackup="false"` does not stop D2D on Android 12+ [29]; Tink keys in the Keystore do not transfer, so a restored encrypted database would be unreadable anyway. Videos, signatures and receipts are in `noBackupFilesDir`, which backup always excludes [29]. Android 16 QPR2 adds a `<cross-platform-transfer>` section [29]; KineticCap does not configure one, and whether data moves without it was not checked.

### 5.8 Play declarations

- **Data safety** [30]: nothing processed only on the device is declared. When signed in and syncing: Personal info (email, user IDs), Health and fitness (Fitness info; Health info if clinical tags are used). When video upload is on: Photos and videos (Videos). Transfers to Google as a service provider are not "sharing" [30].
- **Health apps declaration**: required of every app on Play since 31 August 2024 [32]. Categories: Activity and fitness; "Health subjects research" if offered to studies [32].
- **Account deletion**: in-app path and web link [31].

### 5.9 Latency budget (targets unless sourced)

| Step | Target | Basis |
|---|---|---|
| Consent save to Record enabled | ≤ 1 s | local Room write (11 §5.6) |
| Added cost per live frame | 0 ms | de-identification is post-capture |
| De-identified copy, 10 s clip | ≤ 1x clip + detector pass | 08 §5.7, unmeasured |
| Self-audit pass 1, 600 frames (10 s at 60 fps) | about 4 s model time on a Pixel 4 CPU, about 12 s on one Pixel 3 core, plus decode (unmeasured) | arithmetic from 145 and 50 FPS model inference [9] |
| Consent doc on server after reconnect | ≤ 5 s after the sync line reads "synced" | target; reconnect backoff undocumented (11 §5.6) |
| Withdrawal effect on reads | next server read | rules and resolver per request (11 §5.6) |
| Cleanup of cloud videos after withdrawal | ≤ 15 min p95 | target; trigger latency unsourced |

## 6. Acceptance behaviors

Run against the Firebase Emulator Suite with a debug "force write" action and an injectable clock (as in 11 §6).

1. With a subject who has no consent, Record reads "Consent needed"; tapping it opens the consent flow.
2. The consent screen shows three separate controls: "Public sharing" with OpenCap's four options and "Share no data" preselected; "Video in your cloud" with "None" preselected; "Algorithm development" with "No" preselected. The template version and its first 8 hex of SHA-256 appear at the bottom.
3. Tapping Agree twice quickly, or killing the app during save and reopening, leaves exactly one entry in the subject's consent history; after sync, the emulator shows one consent doc whose `serverTime` equals its write time.
4. Toggling airplane mode three times after an offline consent save produces no second consent doc, and the sync line ends at "synced" (the replay's `PERMISSION_DENIED` is acked by hash).
5. The debug "force write" that edits or deletes a consent doc is refused, and the app shows "Consent records cannot be changed; add a new decision instead".
6. With "Video in your cloud: None" and the device setting "Upload video: De-identified", saving and syncing a trial puts no object in the Storage emulator, and the trial shows "Video kept on this phone".
7. With "Video in your cloud: De-identified", the uploaded file run through full-range BlazeFace frame by frame gives zero detections, and the 12-frame review was shown before the first upload for that subject (08 behavior 12, README B38).
8. A blurred file that fails the self-audit shows "Blur check failed: not uploaded", and nothing reaches the bucket (08 behavior 13).
9. A trial recorded at 120 fps with "De-identified" gets a de-identified copy after Stop; the capture screen never claims live blurring.
10. Changing a subject from "Video in your cloud: Original" to "None": the consent history shows both entries, the old one unchanged. Reads of that subject's original video by a second member return permission-denied at once; within 15 minutes the video docs and their unreferenced blobs are gone from the emulator and the subject shows "Withdrawal applied <time>".
11. Withdrawing consent in airplane mode disables Record for that subject immediately, and a pending video upload for that subject shows "Not uploaded: consent withdrawn" instead of uploading after reconnect.
12. `adb shell bmgr backupnow com.kineticcap.mocap` followed by inspecting the backup set shows no `sessions/` files and no `kinetic_account.db`. A device-to-device transfer to a second phone (Pixel cable or wireless transfer) brings over no sessions and no consent history; the app opens empty on the new phone.
13. Settings → "Delete my account and data" removes subjects, sessions, video docs and blobs from the emulator; the app lists what is retained ("Consent proof: N records, no subject data") with a link to the privacy policy. Signing in again shows no sessions.
14. Exporting a subject bundle includes `consent.json` with the three choices and the template hash, and no signature image.

## 7. How this beats OpenCap

1. **Less identified video in the cloud.** OpenCap uploads identified video to its team for every level [1][4]. KineticCap uploads nothing by default, a self-audited de-identified copy only when the subject chose it, and the original only on explicit "Original".
2. **Choices are not bundled.** OpenCap bundles the team-upload agreement into a required checkbox [1]. KineticCap separates cloud video, public sharing and algorithm development, each defaulting to the least sharing.
3. **Auditable consent.** OpenCap stores a subject checkbox and a per-session string [2][3]. KineticCap stores versioned, hashed, append-only consents with server-set time, binds each session to the consent in force, and enforces withdrawal on every read.
4. **Visible de-identification check.** OpenCap's blurring method and recall are unpublished (section 1 item 7). KineticCap's blur runs on the phone with a self-audit and a manual sample before any upload, and the code path is ours to measure.
5. **Commercially distributable.** OpenCap's service forbids commercial use [4]. Every privacy component here is Apache-2.0 or MIT.
6. **Platform hygiene.** Backup and device transfer exclusions, in-app account deletion, and Play declarations; OpenCap's iOS app is outside this comparison.

Where KineticCap does not beat OpenCap: OpenCap runs under a signed Stanford BAA today [5]; KineticCap's HIPAA tier is blocked until Google confirms BAA scope for Firebase-SDK access (11 §8).

## 8. Risks and open questions

Risks:

- **Face blur is not de-identification.** HIPAA Safe Harbor lists "Full face photographic images and any comparable images" and biometric identifiers among identifiers [33]. Motion itself identifies: 94.33% of 50,000+ users identified from 100 s of head and hand motion in VR [37] (VR controller data, an analogy for body pose, not a measurement of it). "Processed data" must be described as pseudonymous personal data, never anonymous.
- **GDPR.** Art. 9(1) prohibits processing special categories, which include health data, unless an exception such as explicit consent for specified purposes (Art. 9(2)(a)) applies [34]. Withdrawal must be possible at any time (Art. 7(3)) [34]. Child consent for information-society services: 16, or a national age not below 13 (Art. 8(1)) [34]. Only partial EUR-Lex text was fetched; see section 9.
- **India DPDP Act.** Consent must be "free, specific, informed, unconditional and unambiguous with a clear affirmative action" (s.6(1)); withdrawal must be comparable in ease to giving consent (s.6(4)); a child is under eighteen (s.2(f)) and needs verifiable parental consent (s.9(1)) [35]. The Rules were notified on 14 November 2025 with an eighteen-month phased compliance period [36] (some secondary sources give 13 November). Youth-sport and paediatric use needs the guardian path in v1 if India is a launch market.
- **Detector envelope.** BlazeFace excludes faces turned away and faces smaller than 5% of the image [9]; its precision across subregions is 89.3% [9] (false positives only enlarge the blur). Recall on our footage is unmeasured. The fail-closed ladder blurs more than needed rather than less.
- **Region lock-in.** Firestore location cannot change [27]; `FIREBASE_SETUP.md:55` suggests `nam5`. README Q2 must be decided before the production database exists. 11 proposes `nam5` plus a named `eur3` database; compute must sit with Firestore (15).
- **Auth location.** Plain Firebase Auth runs only in US data centres [24]; Identity Platform is required for a HIPAA tier, with no PHI in its SDK calls [23].
- **CMEK** is restricted, new-database-only, and a key missing for 7 days can lose the database [26].
- **Bucket Lock** is irreversible, puts a lien on the project and blocks bucket deletion until retention ends [28]; it conflicts with erasure for anything beyond minimal consent proof.
- **Room destructive fallback** (`KineticDatabase.kt:122`) must be removed before consent rows enter the outbox.
- **Play policy.** Mis-declaring Data safety or the Health apps form is a policy risk [30][32].

Open questions:

1. Who is the controller or data fiduciary: the investigator (OpenCap's model) or KineticCap? This decides consent-manager needs under DPDP and who signs a BAA (README Q4).
2. Is a public dataset in scope (README Q13)? If not, the public level only governs links and public sessions (11) and the curator is dropped.
3. Default for "Video in your cloud" and the device upload setting (README Q5).
4. Retention of the consent-proof record and of any locked audit bucket (counsel; 11 open question 5).
5. Guardian consent and age gating in v1 (DPDP s.9, GDPR Art. 8).
6. Recall target: for example at least 99.5% of frames with a visible face covered on a labelled internal set; needs a dataset of full-body rear-camera clips we do not have.
7. Is the skeleton-only variant enough for public video, so that face-blurred video is never public?

## 9. Verification notes

Skeptic verdicts and how they were resolved:

- **Refuted: "the four levels govern upload."** Fixed: they govern public sharing (Neutral.vue:149 [1], Terms [4]); upload is a separate choice (`cloudVideo`).
- **Refuted: "OpenCap consent is per session only, no subject entity."** Fixed: attestation is per subject (SubjectDialog.vue:142-154 [2]); only the sharing level is per session.
- **Refuted: "Auto Backup fix = cloud-backup exclusions or allowBackup=false."** Fixed: exclusions under both `<cloud-backup>` and `<device-transfer>`, plus `fullBackupContent` for API 30 and lower [29].
- **Refuted: "YuNet is better on small faces."** Dropped; YuNet is kept only as a gated second audit detector, and its timings are labelled OpenCV DNN on SBCs [13].
- **Corrected:** BlazeFace full-range figures are model inference (145/165 FPS Pixel 4 CPU/GPU, 90 FPS Pixel 3 GPU, 50 FPS one Pixel 3 core [9]); the 2.94 ms figure is the short-range pipeline on a Pixel 6 [8]. Re-fetched the card on 2026-12-04.
- **Unsupported, now removed:** "keypoint head mask ≈ 0 ms and covers back of head", "GLES blur ≤ 3 ms", "0 s post-processing". Design moved to 08's post-capture worker.
- **Unsupported, now sourced:** Play Data safety on-device rule [30]; DPDP s.2(f), 6(1), 6(4), 9(1) from the India Code text [35] and the PIB release [36]; GDPR Art. 7(3), 7(4), 8(1), 9(2)(a), 17(3)(e) from EUR-Lex [34]. Art. 9(1) was fetched only up to its opening words; the inclusion of health and biometric data in its list is from the regulation as generally published, not re-read in full this run.
- **Design problems fixed:** inline blur at high fps and without look-ahead (now post-capture); undefined local files per level (5.2 steps 3-5, 5.4); no upload path for identified video (now `cloudVideo: original`); rig path collision (README D4 blobs); client-metadata hash check (server re-hash); transaction in the drainer (D1/D10 read-and-compare); misleading reuse of OpenCap's wording; no read-time withdrawal check (11's model adopted); erasure vs locked audit (minimal retained record, disclosed); latency budget mixing measurements (now post-capture with labelled targets); unmeasurable acceptance (detector pass + sampled review); weak fallback (08's ladder).
- **Missed options added:** Identity Platform (L), FHIR store (J), App Check (M), Media3 post-capture blur (G) and CameraEffect (G'), self-audit gate, server re-hash, whole-body or skeleton variant (H), unbundled algorithm-development opt-in, signature/paper/guardian (from 11), Health apps declaration.
- **License findings:** none block Play for the chosen stack: BlazeFace full-range (Apache-2.0 card [9]), YuNet (MIT, code and weights [12]), MediaPipe (Apache-2.0 [8]). InsightFace weights are non-commercial [17]. RTMPose body7 weights stay out of Play builds (README D13), so the head box uses MediaPipe keypoints there. CenterFace weights' training-data terms not checked (cloud-only, optional). Copying OpenCap's strings requires opencap-viewer's attribution [7].
- **Code references** rechecked in the working tree on 2026-12-04, including `sessionCloudExtras` (missed by the draft) and the now-coalesced outbox id.

Not checked: MediaPipe Image Segmenter weights license; Identity Platform data location; whether Firebase-SDK access to Firestore is in BAA scope (11 open question 1); YuNet latency in ONNX Runtime on a phone; behaviour of cross-platform transfer with no section configured.

## Sources

1. opencap-viewer, Neutral.vue. https://github.com/opencap-org/opencap-viewer/blob/HEAD/src/components/pages/Neutral.vue
2. opencap-viewer, SubjectDialog.vue. https://github.com/opencap-org/opencap-viewer/blob/HEAD/src/components/ui/SubjectDialog.vue
3. opencap-core, utils.py. https://raw.githubusercontent.com/opencap-org/opencap-core/main/utils.py
4. opencap.ai web bundle (Terms and FAQ strings). https://www.opencap.ai/assets/index-Dc141zX7.js ; page: https://www.opencap.ai/terms-conditions
5. OpenCap privacy policy (as cited in 11 [13]). https://docs.google.com/document/d/1DBw9LVAuUwgz713037VQjsaD8sj2-AN_hzga_7kXtXI
6. opencap-core, Examples/makeSessionsPublic.py. https://raw.githubusercontent.com/opencap-org/opencap-core/main/Examples/makeSessionsPublic.py
7. opencap-viewer repository (Apache-2.0). https://github.com/opencap-org/opencap-viewer
8. MediaPipe Face Detector guide. https://developers.google.com/edge/mediapipe/solutions/vision/face_detector
9. BlazeFace full-range model card. https://huggingface.co/litert-community/MediaPipe-FaceDetector-BlazeFace-Full-Range
10. BlazeFace short-range model card. https://huggingface.co/litert-community/MediaPipe-FaceDetector-BlazeFace-Short-Range
11. opencv_zoo YuNet README. https://github.com/opencv/opencv_zoo/tree/main/models/face_detection_yunet
12. opencv_zoo YuNet LICENSE (MIT). https://raw.githubusercontent.com/opencv/opencv_zoo/main/models/face_detection_yunet/LICENSE
13. opencv_zoo benchmark README. https://raw.githubusercontent.com/opencv/opencv_zoo/main/benchmark/README.md
14. Wu et al., "YuNet: A Tiny Millisecond-level Face Detector", Machine Intelligence Research 2023. https://link.springer.com/article/10.1007/s11633-023-1423-y
15. deface LICENSE (MIT). https://raw.githubusercontent.com/ORB-HD/deface/master/LICENSE
16. CenterFace LICENSE (MIT). https://raw.githubusercontent.com/Star-Clouds/CenterFace/master/LICENSE
17. InsightFace model zoo README. https://github.com/deepinsight/insightface/blob/master/model_zoo/README.md
18. ML Kit Face Detection. https://developers.google.com/ml-kit/vision/face-detection
19. CameraX `CameraEffect` reference. https://developer.android.com/reference/androidx/camera/core/CameraEffect
20. Firestore Security Rules, `Request` reference. https://firebase.google.com/docs/firestore/reference/rules/rules.firestore.Request
21. Firestore Security Rules, controlling access to specific fields. https://firebase.google.com/docs/firestore/security/rules-fields
22. Firestore Security Rules structure (create vs update). https://firebase.google.com/docs/firestore/security/rules-structure
23. Google Cloud HIPAA compliance (BAA product list). https://docs.cloud.google.com/docs/security/compliance/hipaa
24. Firebase privacy and security. https://firebase.google.com/support/privacy
25. Identity Platform vs Firebase Authentication. https://docs.cloud.google.com/identity-platform/docs/product-comparison
26. Firestore customer-managed encryption keys. https://firebase.google.com/docs/firestore/cmek
27. Firestore locations. https://firebase.google.com/docs/firestore/locations
28. Cloud Storage Bucket Lock. https://docs.cloud.google.com/storage/docs/bucket-lock
29. Android Auto Backup for Apps. https://developer.android.com/identity/data/autobackup
30. Google Play, Data safety section. https://support.google.com/googleplay/android-developer/answer/10787469
31. Google Play, account deletion requirements. https://support.google.com/googleplay/android-developer/answer/13327111
32. Google Play, Health apps declaration. https://support.google.com/googleplay/android-developer/answer/14738291
33. 45 CFR 164.514. https://www.law.cornell.edu/cfr/text/45/164.514
34. Regulation (EU) 2016/679 (GDPR), EUR-Lex. https://eur-lex.europa.eu/eli/reg/2016/679/oj/eng
35. Digital Personal Data Protection Act, 2023 (India Code). https://www.indiacode.nic.in/bitstream/123456789/22037/2/a2023-22.pdf
36. PIB, "DPDP Rules, 2025 Notified" (17 Nov 2025). https://static.pib.gov.in/WriteReadData/specificdocs/documents/2025/nov/doc20251117695301.pdf
37. Nair et al., "Unique Identification of 50,000+ Virtual Reality Users from Head & Hand Motion Data", USENIX Security 2023. https://www.usenix.org/conference/usenixsecurity23/presentation/nair-identification
38. HL7 FHIR R4 Consent. https://hl7.org/fhir/R4/consent.html
39. Firebase App Check. https://firebase.google.com/docs/app-check
40. Firestore transactions and batched writes. https://firebase.google.com/docs/firestore/manage-data/transactions
41. Cloud Storage request preconditions. https://cloud.google.com/storage/docs/request-preconditions
