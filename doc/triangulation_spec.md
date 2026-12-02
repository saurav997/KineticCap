# Triangulation spec

**Status:** specified, not shipped.  
**Date:** 2026-12-02  
**App:** KineticCap, `com.kineticcap.mocap`  
**Replaces:** `docs/MULTICAMERA_ANDROID_SPEC.md`. That draft paired phones with a 4-digit hub code and DNS-SD only. It did not use a QR code, and it did not give both phones one session id. This file is the contract.

Two Android phones film one person. A QR code gives both phones the same trial id. The hub phone then triangulates 2D pose into a metric 3D skeleton on its own CPU. A laptop, Firebase, and an iPhone are not required. One phone still records exactly as it does today.

## 1. Pairing decision

The suggestion was: generate a QR code so the session ids of the two app accounts point at one session id.

What this spec does:

- The hub mints one `trialId` (UUID) and draws a QR code of it.
- The guest scans that code and stores the same `trialId`.
- Both local recordings, and the triangulated session, carry that id. That is the join key.

What this spec does not do:

- It does not merge two Firebase accounts into one user. Security rules allow `users/{uid}/...` only when `request.auth.uid == uid`. A QR scan must not grant one account read access to another account.
- It does not require either phone to be signed in. Triangulation is a local-network and on-device operation.
- If both phones are signed into the **same** account, the hub may later upload the triangulated session metadata under that one uid, with this `trialId`. The guest does not upload a second skeleton. Two different accounts keep two private cloud folders. The shared id still matches the two local files.

The earlier 4-digit code is gone. The QR is the pairing UI. A spoken fallback exists only when the scan cannot run.

## 2. What the person does

Record gains **Two phones**. It is a mode on Record, not a sixth stop.

1. Both phones are on the same Wi-Fi. Both will use the back camera at the widest zoom. Pinch stays off for the whole trial, because zoom changes the pixel focal length.
2. The hub shows a QR code. The payload is exactly:

   `kineticcap://join?v=1&trialId=<uuid>`

3. The guest opens **Scan**, reads that code, and shows the same `trialId` (first 8 characters are enough on screen).
4. The hub advertises DNS-SD `_kineticcap._tcp` with TXT `trialId`. The guest connects only to the advert that matches the scanned id. The QR does not contain an IP address. Addresses change. The id does not.
5. If the guest camera cannot scan, the hub also shows the UUID and the guest can paste it. That is the only fallback.
6. The person faces the hub, raises both arms once, then does the movement. Either phone can press Record. Both start when the second press arrives. Each phone keeps a 3-second landmark ring from before the start so an early arm raise is kept.
7. Stop on either phone stops both. The guest sends the binary stream in section 5. The hub solves the trial off the camera thread and opens it in Sessions.
8. The triangulated `CaptureSession.id` is the `trialId`. Its `modelName` is `Two-phone DLT`.

Guide step, added only after the mode exists, through `update-tutorial`. Sentence case, one sentence, under 180 characters:

"Scan the hub QR code so both phones share one trial, then the hub builds a 3D skeleton."

Copy elsewhere is sentence case. Right limb stays teal `#19B3A6`. Left limb stays amber `#F08C3A`.

## 3. Identity

| Field | Who mints it | Meaning |
|-------|----------------|---------|
| `trialId` | Hub, inside the QR | One trial across both phones. This is the session id. |
| `captureId` | Each phone | That phone's own monocular file. Unique per phone. |
| `cameraId` | Each phone | Stable id of that device for this trial. |
| Firebase uid | Optional, already signed in | Owner of a cloud folder. Not part of pairing. |

`CaptureSession` gains two fields with defaults so old JSON still opens:

```kotlin
enum class Reconstruction { Monocular, TwoPhoneDlt }

val reconstruction: Reconstruction = Reconstruction.Monocular
val trialId: String? = null
```

- A normal recording leaves both at the default.
- Each phone's monocular file for this take sets `trialId` and stays `Monocular`.
- The hub's solved file sets `id = trialId`, `trialId = trialId`, and `reconstruction = TwoPhoneDlt`.
- `TwoPhoneDlt` means `worldX/Y/Z` are already metres in the OpenSim frame. The height scaler must not run again. `Monocular` keeps today's scaler.

Cloud metadata, when Firebase is configured and the hub is signed in, may copy `trialId` and `modelName` into the existing session document. It does not upload frames, and it does not write into a second uid.

## 4. Device backend

The solver lives in the app, in `com.kineticcap.mocap.multiview`. The Python functions in `backend/opencap_pipeline.py` are the test oracle only. The phone does not call `/api/v1/triangulate-dlt` or `/api/v1/sync-streams` for this feature.

The hot data is a structure of arrays, the layout the CPU walks linearly. There is no `List<LandmarkPoint>` inside the solver.

```text
frameCount: Int
landmarkCount: Int = 33
timeNs: LongArray          // frameCount
normX: FloatArray          // frameCount * 33, frame-major
normY: FloatArray
confidence: FloatArray
```

Work buffers (`A` is 4×4, a velocity trace, a correlation score) are allocated once per solve and reused for every landmark. The per-landmark loop allocates nothing.

Numerics:

- Streams stay `Float` (32-bit), which is the Android CPU's native width.
- The 4×4 DLT solve accumulates in `Double`, then writes `Float` metres. A 4×4 SVD is a few dozen flops. Thirty-three landmarks at 30 Hz for 60 seconds is about 60,000 such solves, under a second on a mid-range phone core.
- Run the solve on `Dispatchers.Default` after Stop. The camera thread and the pose model do not enter this code.
- Do not put this on a GPU or NNAPI. The launch cost is larger than the solve. Do not add a native library for version 1. A hand-written 4×4 Jacobi SVD in Kotlin is the whole linear algebra dependency.
- Reuse `ButterworthFilter.filtfilt1D` for the sync low-pass. Do not add a second filter implementation.

Input to the solver is `normX` and `normY` only. Monocular `worldX/Y/Z` is not a measurement. A rejected point is stored as a non-finite value with confidence 0. It is never written as the origin.

## 5. Wire format

The guest sends one little-endian blob after Stop. The hub maps it with `ByteBuffer.order(LITTLE_ENDIAN)` straight into the arrays in section 4. There is no JSON parse on this path.

```text
char[4]   magic = 'K' 'C' '2' 'V'
uint16    version = 1
uint16    landmarkCount = 33
uint32    frameCount
uint32    frameWidth
uint32    frameHeight
float32   focalLengthMm, sensorWidthMm, sensorHeightMm
float32   cropLeft, cropTop, cropWidth, cropHeight   // NaN when the crop is unknown
float32   gravityX, gravityY, gravityZ
float32   subjectHeightM
uint16    modelNameBytes
utf8      modelName
int64     timeNs[frameCount]
float32   normX[frameCount * landmarkCount]
float32   normY[frameCount * landmarkCount]
float32   confidence[frameCount * landmarkCount]
```

A 10-minute take is on the order of 1 MB per minute. Video is not in the blob. One send. No retry loop during Record. If the send fails, each phone keeps its monocular file and the hub says "The other phone left the recording."

Both phones must send the same `modelName`. Otherwise the hub says "These phones are using different pose models." and does not solve.

## 6. Algorithm

Pixel for landmark `i` in frame `f`, index `p = f * 33 + i`:

```text
u = normX[p] * frameWidth
v = normY[p] * frameHeight
```

Origin is the top-left of the image the pose model saw. `u` increases to the right. `v` increases downward.

### 6.1 Camera matrix

```text
fx = (focalLengthMm / sensorWidthMm) * cropWidth
fy = (focalLengthMm / sensorHeightMm) * cropHeight
cx = frameWidth / 2
cy = frameHeight / 2
```

When the crop is known, multiply `fx` by `frameWidth / cropWidth` and `fy` by `frameHeight / cropHeight`, because the pose image is the cropped output. When the crop is NaN, use `frameWidth` and `frameHeight` in place of the crop and set `intrinsicsApproximate`. Zoom stays at the widest ratio from Record start to Stop so `K` is constant.

```text
K = [[fx, 0, cx],
     [0, fy, cy],
     [0,  0,  1]]
```

### 6.2 Time

Phones do not share a clock. NTP is not required.

1. One handshake: guest sends `elapsedRealtimeNanos`, hub replies with its own. One-way delay is half the round trip. This only has to fall inside ±2 seconds.
2. The lock is the body. Use landmark indices 11, 12, 15, 16, 27, 28 (both shoulders, both wrists, both ankles).
3. For each, low-pass the vertical pixel series with `ButterworthFilter.filtfilt1D` at 6 Hz, then take the first difference. Z-score it. Skip a series whose mean confidence is below 0.4.
4. Search an integer lag from −2 seconds to +2 seconds at the hub frame rate. Positive lag means the guest sample happens later. The score at a lag is the mean correlation of the kept series on an overlap of at least 4 samples.
5. Refine integer winner `k` with the parabola through `k−1`, `k`, and `k+1`:

```text
lag = k + 0.5 * (s(k−1) − s(k+1)) / (s(k−1) − 2*s(k) + s(k+1))
```

6. If the winning score is below 0.4, do not triangulate. Message: "Sync did not lock. Raise both arms once and record again."
7. Resample guest `normX`, `normY`, and confidence onto hub times with linear interpolation at `lag`. Then triangulate.

Update Python `synchronize_streams` to this definition so the oracle and the phone cannot drift. It returns a float.

### 6.3 Camera placement

On frames where both views see both hips, both shoulders, and both ankles at confidence ≥ 0.5:

1. Normalise pixels by `K`.
2. Estimate the essential matrix from those correspondences.
3. Decompose into the four `(R, t)` poses. `t` has length 1.
4. Keep the pose with the most points in front of both cameras.
5. If fewer than 12 points pass, message: "The person was not seen by both cameras."
6. `P_hub = K_hub [I | 0]`, `P_guest = K_guest [R | t]`.

Compare gravity at Stop with gravity at Start on each phone. A rotation above 5 degrees means the rig moved. Message: "The cameras moved. Calibrate again." Do not write a `TwoPhoneDlt` session.

### 6.4 Point solve and scale

For each hub frame and each landmark, confidence-weighted DLT, same row construction as `triangulate_point_dlt`:

- Drop a view with confidence below 0.20 or a non-finite pixel.
- Weight each row by `sqrt(confidence)`.
- Solve `A x = 0` by the 4×4 SVD. `A` has 4 rows when both views survive.
- Require positive depth in both cameras.
- Keep the point when reprojection RMSE ≤ 12 px.

The Python HTTP endpoint may keep its 65 px gate. The phone uses 12 px. A miss may copy the previous point for at most 2 frames, then confidence is 0.

Scale and axes, once:

1. Triangulate the first frame where both ankles, both hips, and the nose are confident.
2. Rotate by the hub gravity vector so `+Y` is up, using the rotation `GravityAligner` already uses.
3. `scale = subjectHeightM / (highest confident Y − lowest confident Y)`.
4. Multiply every point, and `t`, by `scale`.
5. Translate so the lower ankle on that frame has `Y = 0`.
6. Yaw so `+X` is the horizontal direction from the person toward the hub. The person faced the hub. `+Z = +X × +Y`.

Write those metres into `worldX`, `worldY`, `worldZ`. Leave the hub image coordinates in `normX` and `normY`. Then run the existing `JointAngleCalculator`, the 43-marker augmenter, and the exporters.

If the two phones disagree on height by more than 2 cm, use the hub's height and show "Height came from the hub phone."

## 7. Failure sentences

Shown on the hub, in this wording. Each one leaves the monocular files in place.

- "The other phone left the recording."
- "These phones are using different pose models."
- "The person was not seen by both cameras."
- "Sync did not lock. Raise both arms once and record again."
- "The cameras moved. Calibrate again."

## 8. Battery

Each phone runs one pose model, the same one Record already runs. The guest does not decode the hub's camera. The hub does not run a second pose model. ZXing runs only on the scan screen, then it stops. The blob is sent after Stop, on Wi-Fi, off the camera thread. There is no retry loop while the camera is open.

QR generation and scanning use `com.google.zxing:core` on device. No network call is required to draw or read the code.

## 9. Tests that define done

JVM tests call `com.kineticcap.mocap.multiview` directly. Fixtures are shared with Python so the phone matches the oracle.

1. A known focal length, sensor size, and crop produce `fx` and `fy` within 1 percent.
2. A synthetic squat with a planted lag of 7.4 frames is recovered within 0.5 frame. Two unrelated signals score below 0.4 and are rejected.
3. Two synthetic cameras of a known skeleton, 30 degrees apart, reconstruct the knee within 15 mm and knee flexion within 3 degrees after the height scale.
4. Confidence 0.05 is dropped. The stored point is non-finite and confidence is 0. It is not `(0, 0, 0)`.
5. The `KC2V` blob round-trips into the same arrays the solver reads, little-endian, with no JSON step.
6. A `kineticcap://join?v=1&trialId=` payload parses to that UUID and nothing else. A payload with an extra account id or a second uid is rejected.
7. Old session JSON with no `reconstruction` field loads as `Monocular` and still exports. The monocular scaler still runs for that session.
8. Gravity drift above 5 degrees does not write `TwoPhoneDlt`.

Python:

9. Updated `synchronize_streams` matches the 7.4-frame fixture.
10. `triangulate_point_dlt` still rejects a point behind either camera.

On hardware, only when two phones are attached:

11. Scan copies one `trialId` onto both phones. Sessions shows one trial named `Two-phone DLT` with that id.
12. Wi-Fi off before the send leaves a monocular file on the guest.

Tests 1–10 are the code gate. Tests 11–12 are recorded as not run until two phones are attached. Their absence is not a pass.

## 10. Build order

**A. Solver.** Kotlin arrays, 4×4 SVD, sync, scale, and the JVM fixtures. No QR and no socket. Done when tests 1–5 and 7–10 pass and a one-phone debug build still records.

**B. Pair and send.** QR, DNS-SD match on `trialId`, `KC2V` send, hub writes the `TwoPhoneDlt` session. Done when a second process can speak `KC2V` and Sessions opens the result. Test 6 passes here.

**C. Guide.** The sentence in section 2. Not before the mode exists.

A live 10 Hz preview is not part of done.

## 11. Out of scope

- A third phone. The DLT function may accept more than two views later. The UI, the blob, and the tests are for two.
- The front camera.
- Pinch during the trial.
- Pairing two Firebase accounts, cross-account reads, or a cloud solver.
- iPhones, hardware genlock, a trained marker augmenter, real OpenSim scale and IK, and session video.
- Two people in frame. The trial fails closed.
- Running the Python server on the phone.
