# Subjects, sharing, collaboration and consent

Status: research, not built. Date: 2026-12-03. Part of the OpenCap parity research (see README.md in this folder).

Scope: subject records, consent, data-sharing choices, public and link sharing, teams and roles, archive download, data residency, GDPR, and which Firebase and GCP services the Google Cloud BAA covers. Pose, scaling and IK are covered by other topics.

## 1. What OpenCap does

Checked against the opencap-viewer source (Apache-2.0 [45]) and the only public copy of the API, `vi3itor/opencap-api` (Apache-2.0, last pushed 2023-05-04, not a fork; `stanfordnmbl/opencap-api` and `opencap-org/opencap-api` return 404). The live API may differ from that copy. For example, the viewer sends `birth_year` and `subject_tags`, but that copy's `models.py` has only `age` [10].

1. **Public sessions.** `Session.public` is a boolean, default `False` [10]. The session page has a "Share session publicly" dialog with a "Make session public" checkbox and the notice "Making your session public will make your analyses public too." When a session is public, the dialog shows Facebook, Twitter and LinkedIn buttons and a copy-link action. `setPublic` sends `PATCH /sessions/{id}` with `{public}` (Session.vue:331-359, 2180-2182) [1]. The API grants read to anyone for public sessions: permission `IsPublic | (IsOwner | IsAdmin | IsBackend)`, queryset `user == me OR public == True` (views.py:87, 132, 144) [11]. opencap-core ships `Examples/makeSessionsPublic.py` to set the flag in bulk [12].
2. **Archive download.** "Download data" calls `/sessions/{id}/async-download/`, then polls `/logs/{task_id}/on-ready/` every 1 s (`setTimeout(..., 1000)` on HTTP 202) until it gets a URL to `data.zip` (Session.vue:2020-2041) [1]. In the public API copy the zip is built synchronously (`downloadAndZipSession`, views.py:468) [11], so the async task exists only in the live API and is inferred from the viewer. The Subjects page offers "download all data associated to the subject" only when `isSyncDownloadAllowed` is true [4].
3. **Subjects.** Fields: name, weight, height, birth year, required subject tags (at least one; "select Unimpaired" otherwise, SubjectDialog.vue:485), optional sex at birth, gender and characteristics [2]. Tags come from a fixed list of about 30 conditions such as cerebral palsy and amputation levels [5]. A required checkbox reads "I, the research Participant, have provided informed consent to the research Investigator conducting this study..." and links the Terms and Privacy Policy (SubjectDialog.vue:89-164) [2]. Subjects can be trashed, restored and permanently deleted. The trash dialog says "You will be able to restore it for 30 days" (Subjects.vue:109-130, 239-266, 286) [4].
4. **Per-session data-sharing agreement**, required before the neutral trial. A required checkbox agrees to share identified videos and processed data with the OpenCap development team (Neutral.vue:136). A required select, "Please select which data the subject is willing to share publicly" (Neutral.vue:149), has four levels (Neutral.vue:576-581): "Share processed data and identified videos", "Share processed data and de-identified videos", "Share processed data", "Share no data". The choices are sent as `settings_data_sharing` and `subject_data_sharing` (Neutral.vue:1328, 1360) [3].
5. **License gate.** A usage radio (patient care, sports, company, academic research, teaching, other non-commercial) blocks uses outside the license and sends those users to Model Health [8].
6. **Save on phone.** A toggle keeps data only on the recording iPhones until upload [7].
7. **Deep link** `opencap://session/ID`, which can append the auth token (`appendParam(url, 'token', token)`) and the subject's name (`subject_name`) as query parameters (SessionDeepLink.js:6-7, 36-37) [6].
8. **No collaborators, teams or per-session roles.** The only group check is "tester" [9]. A session is either private to its owner or public to everyone.

**Infrastructure and policy** (privacy policy [13]): Django REST plus S3 on AWS. All AWS services run under a Stanford AWS account "covered by an AWS Business Associate Agreement (BAA) and GDPR Standard Contractual Clause". Data is "backed up in S3 in a different region". Videos are treated as PHI; processed data as de-identified (pseudonymized). Since the 18 March 2026 update, monocular videos are processed at the University of Utah and multi-view videos at Stanford. Data is retained 50 years unless the investigator deletes it. Publicly shared data "will not be deleted, unless a participant requests their data be removed". Access requires a 20-character password and two-factor authentication. Investigators must include the four sharing options in their own consent forms. OpenCap may be used in the US, EEA, UK and Switzerland "when a relevant agreement is in place with Stanford University".

## 2. What KineticCap does today (with path:line refs)

KineticCap has no subjects, projects, teams, roles, share links, consent or public sharing.

- **Firestore model.** Only `users/{uid}/sessions/{id}`, `users/{uid}/settings/pipeline`, `labProjects` and `labRuns` (app/src/main/java/com/kineticcap/mocap/data/sync/FirebaseSyncGateway.kt:139-147). Each push is a blind `doc.set(mapOf("payload" to entry.payloadJson, "updatedAtEpochMs" to entry.enqueuedAtEpochMs))` (FirebaseSyncGateway.kt:149). `updatedAtEpochMs` is the device's enqueue time, so device clock skew decides merges.
- **Rules.** Owner-only: `match /users/{userId}/{document=**} { allow read, write: if request.auth != null && request.auth.uid == userId; }` (firebase/firestore.rules:4-6). firebase/storage.rules has the same shape (storage.rules:5).
- **Subject data.** Height and mass live in one global `CalibrationProfile` (`subjectHeightCm`, `subjectMassKg`) together with lens and gravity fields (app/src/main/java/com/kineticcap/mocap/domain/model/PoseModels.kt:146-166). Nothing ties a session to a person.
- **Sharing.** One exported file at a time through `Intent.createChooser` (app/src/main/java/com/kineticcap/mocap/MainActivity.kt:338, 345; SessionRepository.kt:448-460). No bundle, no subject-level export, no URL.
- **Storage.** `com.google.firebase:firebase-storage` is a dependency (app/build.gradle.kts:117) but is never called.
- **Idempotence gaps** that block multi-user sync:
  1. Every edit enqueues a new random-UUID outbox row (app/src/main/java/com/kineticcap/mocap/data/sync/OutboxDrainer.kt:19, 34) instead of one row per entity.
  2. The push is a blind set with no revision guard, so a slower device overwrites a newer cloud row (FirebaseSyncGateway.kt:149).
  3. `applyRemote` uses `>=` (OutboxDrainer.kt:81, 89), so on equal timestamps the remote copy wins.
  4. Two seeded demo sessions are saved on first launch and so enter sync (app/src/main/java/com/kineticcap/mocap/data/SessionRepository.kt:146-161).
  5. `signOut()` stops the listener and signs out but leaves local files, Room rows and the outbox (app/src/main/java/com/kineticcap/mocap/ui/MocapViewModel.kt:923-928). On a shared clinic tablet the next user sees the previous user's sessions.
  6. Room uses `fallbackToDestructiveMigration(dropAllTables = true)` (app/src/main/java/com/kineticcap/mocap/data/sync/KineticDatabase.kt:112), so a schema bump drops the unsent outbox.
- **Positive:** no Crashlytics or Analytics dependency, so no non-BAA Firebase product receives data today (app/build.gradle.kts:114-119).

## 3. Options compared

| Option | Runs where | Code license | Weights license | Play Store usable | Accuracy | Latency | Maturity |
|---|---|---|---|---|---|---|---|
| A. Firestore roles map on a project doc + Security Rules [14] | hybrid (client cache + managed service) | Firebase Android SDK Apache-2.0 [42]; service under Firebase/GCP terms [43] | n/a | yes | n/a; testable in the Rules emulator. Limits: 10 `get()`/`exists()` per single-doc request or query, 20 per multi-doc read, transaction or batch; exceeding returns permission-denied; rejected reads are billed [15] | local cache write first (offline persistence on by default on Android [16]); server commit time unsourced | GA |
| B. Firebase Auth custom claims [18] | cloud | Admin SDK Apache-2.0; managed | n/a | yes | n/a; payload max 1000 bytes; claims reach a device only with a new ID token [18] | up to about 1 h (ID tokens last one hour [19]) or immediate with `getIdToken(true)` | GA |
| C. Self-hosted Supabase (Postgres RLS) on GCP [38] | cloud | Apache-2.0 | n/a | yes | n/a | network round trip; no offline cache equal to Firestore's (unsourced) | active |
| D. OpenFGA on Cloud Run [39] | cloud | Apache-2.0 | n/a | yes | n/a | extra hop per check (unsourced) | active |
| E. App Links on our domain + static viewer on Firebase Hosting [28][29] | hybrid | platform feature; viewer is our code (three.js MIT) | n/a | yes | n/a | verification runs after install (wait at least 20 s); Android 15+ picks up assetlinks changes in up to 7 days; Android 14 and lower only on install or update [29] | GA |
| F. Cloud Storage V4 signed URLs issued by a Cloud Run function [30] | cloud | our code; Cloud Run and Cloud Storage are BAA-listed [25] | n/a | yes | n/a; one authorization point with unlimited reads | one function call plus download; URL lifetime up to 604800 s (7 days) [30]; cold start unsourced | GA |
| G. On-phone deterministic bundle (java.util.zip) vs OpenCap server zip [1][11] | on-device | Android SDK | n/a | yes | byte-exact; `manifest.json` lists SHA-256 per file | not measured; target 2 s or less for a 30 s trial | our code |
| H. Custom Compose consent flow, FHIR R4 Consent-shaped record [33] | on-device | our code; FHIR open standard | n/a | yes | n/a | person's time not measured; write is local-first | standard GA |
| H'. ResearchStack consent module [34] | on-device | Apache-2.0 | n/a | yes | n/a | n/a | last push 2024-03-29 (stale) |
| I. Cloud Healthcare API FHIR store (Consent resource) [25][44] | cloud | managed | n/a | yes | n/a | network round trip (unsourced) | GA; BAA-listed by name |
| J. Firebase Authentication with Identity Platform [26] | cloud | managed; same client SDK | n/a | yes | n/a | same as Firebase Auth (unsourced) | GA |
| K. Firebase App Check [31] | hybrid | Firebase SDK Apache-2.0 | n/a | yes | n/a | attestation token per session (unsourced) | GA |
| L. Encryption of on-phone names: Tink AEAD [41] or SQLCipher for Android [40] | on-device | Tink Apache-2.0; SQLCipher BSD-3-Clause | n/a | yes | n/a | not measured | GA |
| M. Firebase Extension "Delete User Data" [32][46] | cloud | Apache-2.0 (firebase/extensions) | n/a | yes | n/a | runs on Auth user deletion | maintained by Firebase |
| N. MediaPipe face detector for de-identified video [35] | on-device | Apache-2.0 | short-range: Apache-2.0 per HF card metadata [36]; full-range: not checked | yes (confirm full-range weights) | blur coverage not stated (unsourced) | short-range 2.94 ms CPU / 7.41 ms GPU on Pixel 6 [35] | GA |

Notes:

- **A** is the base. Roles live in `projects/{p}.roles{uid: role}`. Firebase's own page suggests moving roles to their own collection for large groups [14], and each map key adds index entries against the 40,000-per-document cap [20].
- **B** only for a single org-admin flag. Per-project roles would exceed 1000 bytes and lag up to an hour on revocation.
- **C and D** are rejected. C replaces Auth, Firestore and the outbox that already work and adds a Postgres to operate. D cannot be called from Firestore Rules, so every read would need a proxy; reconsider only for nested organisations.
- **E** replaces Firebase Dynamic Links, which shut down on 25 August 2025; the FAQ recommends App Links, optionally hosted on Firebase Hosting [28]. Hosting is not BAA-listed [25], so it serves only static viewer code and `assetlinks.json`, never data.
- **F** was missed in the first draft. It removes duplicate link copies of bundles, sidesteps the Storage Rules limit of 2 Firestore documents per evaluation from the default database only [17], and gives public sessions a download path. It is the chosen read path for anyone who is not reading their own project through rules.
- **G** is chosen over a server zip: the phone already holds frames and every exporter, and KineticCap deliberately does not upload frames.
- **H** is chosen. ResearchStack has had no push since 2024-03-29 [34]. Mapping to FHIR Consent (status draft, proposed, active, rejected, inactive, entered-in-error; scope; performer; sourceAttachment; provision) [33] keeps exports interoperable. **I** is the server-side home for consent in HIPAA mode, because it is BAA-listed by name while Firebase-branded products are not.
- **J** is required for any PHI deployment: Google's comparison lists BAA coverage, MFA, multi-tenancy, blocking functions and a 99.95% SLA as Yes for Identity Platform and No for Firebase Authentication [26]. Plain Firebase Authentication "is run only from US data centers" [27]. Identity Platform's data location: unsourced.
- **K** is needed because share-link lookups and the viewer are reachable without sign-in, and denied rule reads are still billed [15].
- **L** fixes a gap in the first draft: Room does not encrypt. Tink field encryption with a Keystore-wrapped key keeps Room unchanged; SQLCipher encrypts the whole database. Either is Play-usable; record the chosen license in the app's notices.
- **N** matters only if KineticCap ever keeps video. Today it keeps none. The short-range model is for faces within about 2 m (selfie) per its card [36]; full-body back-camera capture needs the full-range model, which the MediaPipe page describes as optimized for back-facing camera images [35]. HIPAA Safe Harbor lists "Full face photographic images and any comparable images" as identifiers [37].

## 4. Recommendation

**Hybrid, local-first.** The phone is the source of truth for frames, bundles, direct identifiers and the consent signature. Firestore is a role-gated metadata ledger. Cloud Storage holds optional bundle copies. One small Cloud Run service (Cloud Functions for Firebase 2nd gen) does what the phone cannot: authorize anonymous link and public reads, issue signed URLs, and purge.

Why:

- OpenCap offers owner-only or world-public. Project roles, invites and expiring, revocable links need cross-user authorization, which only a server-side check can give. Firestore Rules do it with no custom API server for the member path.
- Withdrawal and revocation must take effect at read time, not depend on a client reaching every copy. Rules (member reads) and the link function (anonymous reads) both check the subject's `consentStatus` on every read.
- Direct identifiers (name, contact, signature image) never leave the phone. The cloud copy is **pseudonymous, not de-identified**: project-scoped session rows still carry full dates and health tags, so they are PHI under HIPAA (any date element other than year is an identifier, 45 CFR 164.514(b)(2)(i)(C) [37]) and personal data under GDPR. HIPAA mode therefore depends on the BAA question in section 8 and is not offered until it is settled.
- **One Firebase project** with the default Firestore database in `nam5` and a named database in `eur3` (multiple databases with different locations are allowed in one project [22][23]), plus a US and an EU bucket. This lets one installed app join projects in both regions with one account. Because Storage Rules can read only the default database [17], all EU bundle access, and all link and public access, goes through signed URLs from the Cloud Run service deployed in the matching region. Auth remains US-only either way [27], which is stated to EU customers (section 8).

## 5. End-to-end design

### 5.1 Data flow

1. **Project.** Owner creates a project, picks residency US or EU (selects the Firestore database and bucket at runtime; no build flavour). Writes `projects/{p}` with `roles == {uid: 'owner'}`.
2. **Invite.** Owner taps Invite as Viewer or Editor. Phone creates a 128-bit token (`SecureRandom`), writes `projects/{p}/invites/{sha256(token)}` `{role, expiresAt, maxUses, uses: 0}` and shares `https://<domain>/i/<token>`.
3. **Subject.** Add subject: pseudonym code (for example S-0007), height, mass, birth year (shown as 90+ when over 89), optional sex at birth, gender, tags, notes. Real name and contact go into a local Room table, encrypted with Tink AEAD under a Keystore key, never synced. Per-subject height and mass replace `CalibrationProfile.subjectHeightCm/subjectMassKg`; the profile keeps lens and gravity fields.
4. **Consent.** When the flow opens, the phone creates `consentId = UUID` and stores a draft in Room, so retries and double taps reuse it. The flow shows the project's versioned template (markdown plus SHA-256) in full; a separate optional opt-in for KineticCap algorithm development (unbundled, GDPR Art. 7(4)); the four-level public-sharing choice mirroring OpenCap; finger signature or "paper consent on file, form ID"; a guardian field for minors. Signature PNG and a PDF receipt (`android.graphics.pdf.PdfDocument`) stay on the phone; only their SHA-256 syncs. Writes `consents/{consentId}` (create-only) and sets subject `consentStatus='active'`, `consentId`, `sharingLevel`.
5. **Record.** The Record button is disabled unless the selected subject has an active consent on the project's current template version. This gate is client-side; recording is local and rules cannot see it. Rules refuse syncing a session row, uploading its bundle or sharing it without active consent.
6. **Save.** Session JSON stays on the phone. Metadata row goes to `projects/{p}/sessions/{s}` through the outbox.
7. **Bundle.** If the project's `shareBundles` is on, or when a member or link first needs it, the phone builds the deterministic bundle and uploads it once to `bundles/{p}/{s}/{sha256}.kcz`, then writes `bundle{path, sha256, bytes, schemaVersion}` on the session row.
8. **Collaborator.** Gets the row through its snapshot listener; downloads the bundle on demand (US: Storage Rules; EU: signed URL).
9. **Link.** Owner or editor sets visibility Link with expiry (1 h, 7 d, 30 d). Phone creates a 128-bit token, writes `shareLinks/{sha256(token)}` `{projectId, db, sessionId, subjectId, scope:'view', createdBy, expiresAt, revoked:false}` and copies `https://<domain>/s/<token>`. No second bundle copy.
10. **Viewing a link.** The App Link opens the app, or the static Hosting viewer in a browser. The viewer sends the token to the `resolveLink` Cloud Run endpoint (App Check enforced). The function hashes it, reads the link, the session and the subject, and returns 403 with a reason unless `!revoked && expiresAt > now && subject.consentStatus == 'active' && session.visibility in ['link','public'] && !session.deleted`. On success it returns a 15-minute V4 signed URL to a **viewer bundle**.
11. **Viewer bundle.** A stripped bundle (kinematics, TRC, MOT, GLB, angles, manifest; no subject.json beyond height and mass, no birth year, tags, notes or consent.json; `createdAt` truncated to year) at `viewer/{p}/{s}/{sha256}.kcz`. Used for both link and public views.
12. **Public.** Visibility Public is allowed only if the consent's `publicLevel != 'none'`. A Firestore-triggered function maintains `publicSessions/{s}` (code, activity, year, metrics; nothing else) from session and subject changes. Reads of a public session go through the same `resolveLink`-style endpoint (`resolvePublic`). A public gallery is an open question.
13. **Withdrawal.** One small batch: append a consent record with status `inactive` (withdrawal) and set subject `consentStatus='withdrawn'`. Works offline. All member reads (rules), link reads and public reads (function) check `consentStatus`, so access stops at the next server read with no fan-out. The trigger function then, idempotently, sets the subject's sessions to `visibility='project'`, marks their links `revoked`, deletes `publicSessions` docs, and schedules viewer bundles for purge.
14. **Trash and purge.** Trash sets `deleted=true, deletedAt`. A daily scheduled function deletes Storage objects of sessions deleted more than 30 days ago (matching OpenCap's window [4]), viewer bundles of withdrawn or revoked sessions, and `redemptions` subcollections of expired invites (TTL does not delete subcollections [21]). TTL policies on `shareLinks.expiresAt` and `invites.expiresAt` remove documents, typically within 24 h [21]; access is denied exactly at expiry by rules and the function.
15. **Account deletion.** "Delete User Data" extension configured on `users/{uid}` paths and owner-only projects [32]; projects with other owners are transferred, not deleted.
16. **Export.** "Export bundle" (one zip) on session detail; "Export all for subject" is a zip of bundles. Works offline, no account needed.

### 5.2 App changes

- Subjects screen (list, add, edit, trash, restore) and subject picker on Capture.
- Consent flow screen (template viewer, choices, signature pad, guardian, receipt PDF) and a Record gate that states why it is disabled.
- Projects and Team screen: create with residency, invite by link, change roles, leave.
- Session detail: Visibility (Private / Project / Link / Public), Copy link, Revoke link, expiry picker, share sheet; a Conflicts banner (5.5).
- App Links intent filter (`autoVerify`) for `https://<domain>/s/*` and `/i/*`; `DomainVerificationManager` check with an "Open by default" prompt.
- Outbox rework (5.5), Room real migration before any new table ships, sign-out wipe after confirmation, seeded demo sessions excluded from sync.
- Migration: copy `users/{uid}/sessions` into personal project `p_{uid}` (owner = uid). Ids derived, writes rev-guarded, so a rerun changes nothing.

### 5.3 Firestore model (both databases have the same shape)

- `orgs/{o}` `{name, createdBy}`; `orgs/{o}/members/{uid}` `{role: owner|admin|member}`.
- `projects/{p}` `{orgId?, title, residency, roles{uid: owner|editor|viewer}, consentTemplate{id, version, sha256}, hipaaMode, shareBundles, rev, updatedAt, updatedBy}`.
- `projects/{p}/subjects/{s}` `{code, heightCm, massKg, birthYear, sexAtBirth?, gender?, tags[], consentId, consentStatus, sharingLevel, rev, deleted}`.
- `projects/{p}/subjects/{s}/consents/{c}` append-only, FHIR-shaped: `{status, scope:'research', templateVersion, templateSha256, choices{algorithmDev, publicLevel}, collectorUid, deviceTime, serverTime, signatureSha256?, guardian?}`.
- `projects/{p}/sessions/{s}` `{subjectId, consentId, ownerUid, title, activityTag, createdAt, fps, frameCount, model, reconstruction, metrics{}, visibility, bundle{...}?, viewerBundle{...}?, rev, updatedAt, updatedBy, deleted, deletedAt?}`.
- `projects/{p}/invites/{h}` `{role, expiresAt, maxUses, uses}`; `.../redemptions/{uid}`.
- `shareLinks/{h}`; `publicSessions/{s}` (function-written, read-only to clients).
- Indexes: sessions `(subjectId, createdAt desc)`; sessions `(visibility, createdAt desc)`.

### 5.4 Rules sketch

- `role(p) = get(/databases/$(database)/documents/projects/$(p)).data.roles[request.auth.uid]` (1 get).
- `projects`: read if `role(p) != null`; create only with `roles == {uid: 'owner'}` and `rev == 1`; owner may update anything; editor may update if `diff().affectedKeys()` excludes `roles, orgId, hipaaMode, residency`. Self-join: one batch that sets `roles[uid] = invite.role`, increments `invites/{h}.uses`, and creates `redemptions/{uid}`; the project rule checks with `getAfter()` that the redemption exists, the invite is unexpired, and `getAfter(invite).uses == get(invite).uses + 1 <= maxUses`. That is 4 document reads in one batch, within 20 [15].
- `subjects`, `sessions`: read for any role; write for owner and editor with `request.resource.data.rev == resource.data.rev + 1` (create: `rev == 1`) and `updatedBy == request.auth.uid`. Session create or update with `visibility != 'private'`, or with `bundle` set, requires the subject's `consentStatus == 'active'` (1 more get). Visibility `public` also requires `get(consents/consentId).data.choices.publicLevel != 'none'` (1 more get). Worst path: 3 gets.
- `consents`: create for owner and editor with `serverTime == request.time` and `collectorUid == request.auth.uid`; update and delete false.
- `shareLinks`: no client get or list (the function reads them with Admin credentials); create and update (only `revoked`) by owner or editor of `projectId`.
- `publicSessions`: client writes false.
- Storage (US bucket only, default database): `bundles/{p}/{s}/{sha}.kcz` read if role != null and the session's subject is active is 2 Firestore reads, exactly the limit [17]; create only if `resource == null`, no update or delete. `viewer/**` client read false (signed URLs only). EU bucket: all client access false; signed URLs only. Deploy rules per database.
- App Check enforced on Firestore, Storage and the Cloud Run endpoints [31].

### 5.5 Idempotence design

- **One authoritative queue.** The Room outbox is the only queue. Pushes use a Firestore transaction (read current doc, check `rev`, write). Transactions fail when the client is offline [24], so the SDK never queues writes of its own and the outbox stays the single replay source. Cost: one extra read per write.
- **Coalesced rows.** Outbox id = `kind:entityId`; an edit replaces the row's payload and keeps its `baseRev` and `baseSnapshot` (the server version the edit started from). Ten offline edits give one write.
- **Revision guard is first-writer-wins.** If the server `rev` is greater than `baseRev`, the drainer does a field-level three-way merge: fields changed only locally are applied on top of the server version and pushed with `rev + 1`; fields changed on both sides keep the server value and the local value is shown in a Conflicts banner on session detail ("Title changed on another device: keep 'A' or 'B'"). No edit is dropped silently.
- **Remote apply** uses `rev`, not device timestamps; equal `rev` means equal content.
- **Consents.** Id is a UUID created when the flow opens and saved in the draft, so a retry or double tap hits the same doc; a second create is an update and is denied.
- **Bundles.** Content-addressed path plus create-only rules (signed upload URLs carry `x-goog-if-generation-match: 0`, the GCS equivalent). A retried upload of the same bytes is a no-op; changed bytes get a new path. Determinism needs: entries in fixed order; fixed entry time 1980-01-01 00:00 (the earliest DOS time java.util.zip can store); and an audit of every exporter (GLB, BVH, JSON, CSV) for locale-independent float formatting, stable map order and no embedded export timestamps. The audit is a precondition, verified by the byte-identity acceptance test.
- **Links.** Keyed by token hash; revoke is `revoked = true`, safe to repeat.
- **Withdrawal.** Two-op batch, then a trigger that is idempotent (sets target states, does not toggle).
- **Functions.** Purge keys on object path, tolerates at-least-once delivery and treats "not found" as success. Projection writes are full-document sets derived from source docs.
- **Migration.** Target ids `p_{uid}` and source ids preserved; rev-guarded.
- **Sign-out.** If the outbox is not empty, warn ("3 changes not yet synced") and offer Wait or Discard; then delete this account's Room rows, outbox, session files, caches and call `FirebaseFirestore.clearPersistence()` after `terminate()`.

### 5.6 Latency budget (targets, not measurements)

| Step | Target | Basis |
|---|---|---|
| Local UI after an edit | 100 ms or less | Room and Firestore cache write; unsourced target |
| Record unlocks after consent saved | 1 s or less | local state change; target |
| Bundle build, 30 s trial | 2 s or less | not measured |
| Bundle upload, 2 MB on 10 Mbit/s | about 1.6 s plus overhead | arithmetic (2 MB x 8 / 10 Mbit/s) |
| Collaborator sees new row (both online) | 5 s or less | snapshot listener; target, unsourced |
| Link resolve + viewer first render, broadband | 3 s or less | target; Cloud Run cold start unsourced (set min instances 1 if needed) |
| Withdrawal or revocation effect | next server read | rules and the function evaluate per request; reconnection backoff is not documented, so "after reconnect" has no fixed bound |
| Custom-claim role change | up to about 1 h, or immediate with forced refresh | [19] |
| Expired link doc physically removed | typically within 24 h | [21]; access already denied at expiry |

Data already downloaded or cached by a collaborator, or a public bundle someone saved, cannot be recalled. OpenCap's policy has the same limit for public data [13].

### 5.7 Export

Full bundle: `session.json`, TRC, MOT, CSV, GLB, BVH, rig JSON, `subject.json` (pseudonymous), `consent.json` (FHIR-shaped), `manifest.json` (`schemaVersion`, per-file SHA-256). OpenSim `.osim`/IK files join when that topic lands. If any wording or `subjectTags.json` is copied from opencap-viewer, keep its Apache-2.0 NOTICE and attribution.

## 6. Acceptance behaviors

Run against the Firebase Emulator Suite with a debug domain whose `assetlinks.json` lists the debug signing SHA-256, an injectable clock, and a debug menu action "Run purge now".

1. On Capture with no subject selected, Record is disabled and reads "Choose a subject". With a subject who has no consent it reads "Consent needed"; tapping it opens the consent flow.
2. After the consent flow is completed, Record is enabled within 1 s. The subject screen shows "Consent v<N> on <date>, public sharing: <level>" and offers "Share receipt (PDF)".
3. Tapping "Agree" twice quickly, or killing the app during the save and reopening, leaves exactly one consent entry in the subject's consent history.
4. A subject added on phone A appears on phone B in the same project within 5 s while both are online, showing code, height and mass. The real name appears on neither phone B nor in the Emulator UI's Firestore data.
5. "Export bundle" on a 30 s trial produces one .zip within 2 s containing session.json, TRC, MOT, CSV, GLB, BVH, rig JSON, subject.json, consent.json and manifest.json; the SHA-256 values in manifest.json match the files; exporting the unchanged session twice gives byte-identical zips.
6. "Export all for subject" on a subject with 3 sessions produces one zip containing 3 bundles.
7. Owner taps Team, Invite as Viewer, and opens the link on a second phone with the app installed (after verification): the app opens "Join <project> as Viewer". After joining, the viewer sees sessions but no Edit, Delete, Visibility or Invite controls; a debug "force write" shows "You have view access". A link with `maxUses = 1` used a second time shows "This invite has been used".
8. Setting a session to Link with 7-day expiry copies an https URL. Opened in a desktop browser with no sign-in (Hosting emulator), the viewer shows the skeleton animation and joint-angle plots, and shows no birth year, tags or full date. After "Revoke link", reload shows "This link was revoked" and the previously issued download URL is not reissued.
9. Advancing the injectable clock past a link's expiry makes the URL show "This link has expired".
10. Choosing Public for a subject whose consent says "Share no data" is refused with "Subject did not consent to public sharing"; the same write from the debug "force write" action is refused by the rules.
11. Withdrawing consent in airplane mode disables Record for that subject immediately and marks the withdrawal as pending. After reconnecting and the sync line reading "synced", the subject's link and public URLs return "No longer shared", and the sessions show Private.
12. Editing a session title 10 times offline, then reconnecting, sends one write: the sync line goes from "waiting offline (1)" to "synced".
13. Phone A (offline) renames a session to "A" while phone B (online) renames it to "B" and A then reconnects: both phones show one session (no duplicate) titled "B", and phone A shows a Conflicts banner offering "A". An offline change to a different field (activity tag) on A is kept on both phones.
14. Signing out asks "Remove this account's sessions from this phone?" (with an unsynced-change warning when the outbox is not empty). After confirming, Sessions is empty, and signing in as another user never shows the first user's sessions.
15. A project created with residency EU shows "Data stored in the EU (eur3)". Its sessions appear in the `eu` database in the Emulator UI and not in the default database.
16. Trashing a session moves it to "Recently deleted" and Restore brings it back. With the clock advanced 31 days and "Run purge now", the session is a tombstone and its bundle objects are gone from the Storage emulator.
17. A fresh install's seeded demo sessions never appear in Firestore.

## 7. How this beats OpenCap

1. **Collaboration.** OpenCap has no collaborators, teams or roles, only a "tester" group [9], and sessions are owner-only or world-public [11]. KineticCap adds owner, editor and viewer roles per project, invite links with use limits, and expiring, revocable view links.
2. **Less identifying data in the cloud.** OpenCap's server holds the subject's name, birth year, health tags and identified video [2][13]. Video stays on the phone unless the user opts in. The default upload is a de-identified copy that passed the self-audit (08). Names and signature images are never uploaded. This is pseudonymisation, not de-identification; the cloud copy is still PHI and personal data.
3. **Auditable consent.** OpenCap stores a checkbox and sharing strings [2][3]. KineticCap stores append-only, versioned consents with template hash, collector, server time and withdrawal, and its rules and link function enforce them on every read: no sync, sharing or public view without active consent.
4. **Safer links.** OpenCap's deep link can carry the auth token and the subject's name in the URL [6]. KineticCap links are capability tokens for one session's stripped data, stored only as a hash, with expiry and revocation.
5. **Archive.** OpenCap needs a server zip and 1 s polling [1]. KineticCap builds a deterministic, checksummed bundle on the phone, offline, including the consent record.
6. **Residency.** OpenCap runs on US AWS with SCCs and requires an agreement with Stanford [13]. KineticCap offers EU-located Firestore (eur3) and Storage per project, with the Auth caveat in section 8.
7. **Offline-first.** Subjects, consent, recording and export all work with no network.

## 8. Risks and open questions

Risks:

- **BAA coverage of Firebase products is unconfirmed.** Google's HIPAA page lists Firestore, Cloud Storage, Cloud Run functions, Identity Platform, Cloud KMS, Cloud Logging, Cloud Healthcare API and Assured Workloads, and no Firebase-branded product (no "Cloud Firestore", "Cloud Storage for Firebase" or "Firebase Hosting" entry) [25]. Since project-scoped rows are PHI (section 4), HIPAA mode is blocked until Google confirms in writing that access through Firebase SDKs is in scope. Plain Firebase Authentication is not BAA-covered [26]; Identity Platform is required. FCM, Crashlytics, Analytics, Remote Config, Performance Monitoring and Hosting must stay free of PHI.
- **Auth is US-only.** "The Firebase Authentication service is run only from US data centers" [27]. EU projects still send emails and UIDs to the US under Google's processor terms. Identity Platform's location is unsourced. Assured Workloads [25] is Google's documented data-boundary product and should be assessed for EU customers.
- **Rules budgets.** 10 gets per single-doc request, 20 per batch [15]; 2 Firestore docs per Storage evaluation, default database only [17]. The US Storage member path uses both of its 2 reads; any added check must move to the signed-URL function. Keep the hierarchy flat and test in the emulator.
- **Roles-map scale.** Large teams need a members collection [14] and the 40,000 index-entry cap [20] applies.
- **Copies cannot be recalled** once downloaded or cached.
- **Room destructive migration** must be fixed before consents enter the outbox, or unsent consents are lost.
- **App Links propagation:** Android 15+ up to 7 days; Android 14 and lower only on install or update [29]. Until then links open the browser viewer.
- **Function on the read path.** Link and public views and EU bundle reads depend on Cloud Run availability and cold start (unsourced).
- **Determinism** depends on an exporter audit not yet done.
- **Legal.** An in-app template does not replace IRB approval or study-authored wording. GDPR articles cited here (7, 8, 9, 17, 20) were not re-fetched from EUR-Lex in this run; minors' consent ages differ across the EU (Art. 8).
- **Public data** on social networks: HIPAA Safe Harbor requires ages over 89 aggregated and dates other than year removed [37]; the viewer bundle and public projection do this.

Open questions:

1. Will Google confirm BAA coverage of Firestore, Cloud Storage and Cloud Functions accessed via Firebase SDKs? If not, should HIPAA mode store consents in a Cloud Healthcare FHIR store and metadata in Firestore via server-side GCP APIs only?
2. Where does Identity Platform store user records, and can it be pinned to the EU?
3. Bundles: upload automatically for members or on demand? Proposed default: on demand, per-project switch.
4. Which domain hosts App Links and the viewer, and who holds the debug, release and Play app signing fingerprints for `assetlinks.json`?
5. After an erasure request, keep a minimal consent record (proof of consent without subject data)? Needs legal review against GDPR Art. 17.
6. Offer an algorithm-development opt-in like OpenCap's, and where would that dataset live?
7. Public gallery, or per-session public links only?
8. A license gate like OpenCap's depends on the pose-model licenses covered by another topic.

## 9. Verification notes

Skeptic verdicts and how they were resolved:

- **Refuted: "custom-claims role change has no published lag bound".** Fixed: ID tokens last one hour [19], so lag is up to about 1 h or immediate with `getIdToken(true)`.
- **Refuted: "BlazeFace weights license unsourced".** Fixed: the HF card metadata for the short-range model says `apache-2.0` (re-checked via the HF API [36]). Also corrected the model choice: short-range is for about 2 m; full-range is recommended for back-camera full-body video, and its weights license was not checked.
- **Unsupported: "keeping names on the phone makes the cloud copy pseudonymous, privacy by architecture".** Reworded: the cloud copy is pseudonymous but still PHI (full dates, 45 CFR 164.514(b)(2)(i)(C) [37]) and personal data. HIPAA mode is now gated on the BAA question.
- **Unsupported: "rules enforce no recording without consent".** Fixed: the record gate is client-side; rules refuse sync, bundle upload and sharing without active consent.
- **Unsupported: latency figures (bundle 2 s, row 5 s, viewer 3 s, consent 60-90 s).** Kept only as labelled targets; the 60-90 s consent estimate was dropped. The upload arithmetic was confirmed.
- **Design problem: withdrawal as one large client batch.** Replaced by a two-op batch plus read-time checks of `consentStatus` and an idempotent trigger for cleanup, which also covers links made on other devices.
- **Design problem: rev guard described as last-writer-wins and silently dropping edits.** Fixed: it is first-writer-wins; added field-level three-way merge and a visible Conflicts banner; acceptance 13 checks it.
- **Design problem: consent id from device time not double-tap safe.** Fixed: UUID fixed when the flow opens; acceptance 3.
- **Design problem: dual queue (SDK plus outbox).** Fixed: pushes are transactions, which fail offline [24], so the outbox is the only queue.
- **Design problem: residency by build flavour; two Auth pools.** Fixed: one project, named `eur3` database [22][23], EU bucket, signed URLs for EU Storage access. Auth stays US-only and is listed as a risk.
- **Design problem: link copies leak subject.json and consent.json; no public download path.** Fixed: stripped viewer bundle, signed URLs via `resolveLink`/`resolvePublic`; no `links/` copies.
- **Design problem: deterministic zip.** Fixed: fixed 1980 DOS entry time and an exporter audit as a precondition.
- **Design problem: invite `maxUses` not enforceable; TTL leaves redemptions.** Fixed: `uses` counter checked with `getAfter`; purge removes redemptions subcollections [21].
- **Design problem: unobservable acceptance behaviors.** Fixed: emulator, injectable clock, "Run purge now", debug assetlinks; the "within 5 s after going online" withdrawal check now waits for "synced".
- **Corrections applied:** App Links on Android 14 and lower update only on install or update [29]; OpenCap's deep link also carries `subject_name` [6]; the public API copy zips synchronously, so the async task is inferred from the viewer [1][11].
- **Missed options added:** signed URLs (F), App Check (K), Tink or SQLCipher (L), Delete User Data extension (M), Cloud Healthcare FHIR store (I), multi-database residency, Assured Workloads, full-range face detector.
- **License findings:** none block Play. Firebase SDKs, opencap-viewer and opencap-core (Apache-2.0), three.js (MIT), BlazeFace full-range weights, the detector 08 uses for de-identification (Apache-2.0 per its HF card metadata [47]), Tink (Apache-2.0), SQLCipher for Android (BSD-3-Clause). Copying opencap-viewer text or tag lists requires keeping its attribution.

## Sources

1. opencap-viewer Session.vue. https://github.com/opencap-org/opencap-viewer/blob/HEAD/src/components/pages/Session.vue
2. opencap-viewer SubjectDialog.vue. https://github.com/opencap-org/opencap-viewer/blob/HEAD/src/components/ui/SubjectDialog.vue
3. opencap-viewer Neutral.vue. https://github.com/opencap-org/opencap-viewer/blob/HEAD/src/components/pages/Neutral.vue
4. opencap-viewer Subjects.vue. https://github.com/opencap-org/opencap-viewer/blob/HEAD/src/components/pages/Subjects.vue
5. opencap-viewer subjectTags.json. https://github.com/opencap-org/opencap-viewer/blob/HEAD/public/tags/subjectTags.json
6. opencap-viewer SessionDeepLink.js. https://github.com/opencap-org/opencap-viewer/blob/HEAD/src/util/SessionDeepLink.js
7. opencap-viewer LocalDataSaveToggle.vue. https://github.com/opencap-org/opencap-viewer/blob/HEAD/src/components/ui/LocalDataSaveToggle.vue
8. opencap-viewer License.vue. https://github.com/opencap-org/opencap-viewer/blob/HEAD/src/components/pages/License.vue
9. opencap-viewer staffAccess.js. https://github.com/opencap-org/opencap-viewer/blob/HEAD/src/util/staffAccess.js
10. vi3itor/opencap-api models.py. https://github.com/vi3itor/opencap-api/blob/HEAD/mcserver/models.py
11. vi3itor/opencap-api views.py. https://github.com/vi3itor/opencap-api/blob/HEAD/mcserver/views.py
12. opencap-core makeSessionsPublic.py. https://github.com/opencap-org/opencap-core/blob/HEAD/Examples/makeSessionsPublic.py
13. OpenCap privacy policy. https://docs.google.com/document/d/1DBw9LVAuUwgz713037VQjsaD8sj2-AN_hzga_7kXtXI
14. Firestore role-based access. https://firebase.google.com/docs/firestore/solutions/role-based-access
15. Firestore Security Rules conditions (access-call limits, billing). https://firebase.google.com/docs/firestore/security/rules-conditions
16. Firestore offline data. https://firebase.google.com/docs/firestore/manage-data/enable-offline
17. Cloud Storage Security Rules conditions (Firestore access limits). https://firebase.google.com/docs/storage/security/rules-conditions
18. Firebase Auth custom claims. https://firebase.google.com/docs/auth/admin/custom-claims
19. Firebase Auth manage sessions (ID token lifetime). https://firebase.google.com/docs/auth/admin/manage-sessions
20. Firestore quotas and limits. https://firebase.google.com/docs/firestore/quotas
21. Firestore TTL policies. https://firebase.google.com/docs/firestore/ttl
22. Firestore locations. https://firebase.google.com/docs/firestore/locations
23. Firestore manage multiple databases. https://firebase.google.com/docs/firestore/manage-databases
24. Firestore transactions and batched writes. https://firebase.google.com/docs/firestore/manage-data/transactions
25. Google Cloud HIPAA compliance (BAA product list). https://docs.cloud.google.com/docs/security/compliance/hipaa
26. Identity Platform vs Firebase Authentication comparison. https://docs.cloud.google.com/identity-platform/docs/product-comparison
27. Firebase privacy and security. https://firebase.google.com/support/privacy
28. Firebase Dynamic Links deprecation FAQ. https://firebase.google.com/support/dynamic-links-faq
29. Android: verify App Links. https://developer.android.com/training/app-links/verify-android-applinks
30. Cloud Storage signed URLs. https://cloud.google.com/storage/docs/access-control/signed-urls
31. Firebase App Check. https://firebase.google.com/docs/app-check
32. Firebase Extension Delete User Data. https://github.com/firebase/extensions/tree/HEAD/delete-user-data
33. HL7 FHIR R4 Consent. https://hl7.org/fhir/R4/consent.html
34. ResearchStack. https://github.com/ResearchStack/ResearchStack
35. MediaPipe Face Detector. https://developers.google.com/edge/mediapipe/solutions/vision/face_detector
36. Hugging Face model card, BlazeFace short-range. https://huggingface.co/litert-community/MediaPipe-FaceDetector-BlazeFace-Short-Range
37. 45 CFR 164.514. https://www.law.cornell.edu/cfr/text/45/164.514
38. Supabase. https://github.com/supabase/supabase
39. OpenFGA. https://github.com/openfga/openfga
40. SQLCipher for Android. https://github.com/sqlcipher/sqlcipher-android
41. Tink Java. https://github.com/tink-crypto/tink-java
42. Firebase Android SDK. https://github.com/firebase/firebase-android-sdk
43. Firebase terms. https://firebase.google.com/terms
44. Cloud Healthcare API deprecations. https://docs.cloud.google.com/healthcare-api/docs/deprecations
45. opencap-viewer repository (Apache-2.0). https://github.com/opencap-org/opencap-viewer
46. firebase/extensions repository (Apache-2.0). https://github.com/firebase/extensions
47. Hugging Face model card, BlazeFace full-range. https://huggingface.co/litert-community/MediaPipe-FaceDetector-BlazeFace-Full-Range
