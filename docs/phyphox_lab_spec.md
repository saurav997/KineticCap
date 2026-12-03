# Lab tab spec: phone-sensor projects, in the manner of phyphox

**Status:** specified, not built.  
**Date:** 2026-12-03  
**App:** KineticCap, `com.kineticcap.mocap`  
**Sources checked:** [phyphox.org/sensors](https://phyphox.org/sensors/), the phyphox Play listing, the phyphox input file-format (sensors, audio, location, camera, depth), and the public experiment collection at `phyphox/phyphox-experiments`.  
**Does not replace:** `docs/spec.md` (armature export) or `docs/triangulation_spec.md` (two-phone motion capture).

phyphox (RWTH Aachen, package `de.rwth_aachen.phyphox`) turns a phone into a pocket physics lab. It shows raw sensor axes and a catalogue of experiments called experiments, started with play, stopped, and exported. This spec adds the same idea to KineticCap as a **Lab** stop, with projects the person can add. It does not copy phyphox source. That code is GPL. KineticCap reimplements the measurements.

## 1. What the person gets

A fifth stop, **Lab**, sits beside Record, Setup, Sessions, and Settings.

- The Lab home is a project list, grouped the way phyphox groups experiments: Raw sensors, Mechanics, Acoustics, Timers, Magnetism, Light and camera, Location.
- Each built-in project has a play control, a live graph, a numeric readout, and a short note of the unit and the axis.
- **Add project** creates a project the person keeps: a name, one or more sensors, a rate, and one graph. That project appears in the list and can be deleted.
- A run is a recording of that project. Raw samples stay on the phone. A short summary can sync to the signed-in Firebase user.
- Record (motion capture) and Lab do not run their heavy hardware at the same time. Starting one stops the other.

## 2. Axes and units

Lab uses the phyphox device axes, and the screen says so.

- **+Z** points out of the screen.
- **+X** points to the right in the device’s natural orientation.
- **+Y** points along the long side toward the top in that orientation. On a tablet whose natural orientation is landscape, **+X** follows the long side. The readout names the axes `x`, `y`, `z` and does not relabel them as OpenSim.
- Motion-capture sessions keep the OpenSim frame (`+X` anterior, `+Y` up, `+Z` to the subject’s right). Lab numbers are not written into `LandmarkPoint.worldX/Y/Z`.

| Quantity | Unit | How it is obtained |
|---|---|---|
| Acceleration with g | m/s² | `TYPE_ACCELEROMETER` |
| Acceleration without g | m/s² | `TYPE_LINEAR_ACCELERATION` |
| Gravity | m/s² | `TYPE_GRAVITY` |
| Absolute acceleration | m/s² | `sqrt(x²+y²+z²)` |
| Rotation rate | rad/s | `TYPE_GYROSCOPE` |
| Absolute rotation rate | rad/s | magnitude of the gyro vector |
| Magnetic field | µT | `TYPE_MAGNETIC_FIELD` |
| Absolute magnetic field | µT | magnitude |
| Pressure | hPa | `TYPE_PRESSURE` |
| Barometric height change | m | `44330 * (1 - (p/p0)^0.1903)` from the pressure at the start of the run |
| Illuminance | lx | `TYPE_LIGHT` |
| Proximity | cm, or near/far | `TYPE_PROXIMITY` |
| Ambient temperature | °C | `TYPE_AMBIENT_TEMPERATURE`, only if the device has it |
| Relative humidity | % | `TYPE_RELATIVE_HUMIDITY`, only if the device has it |
| Attitude, yaw / pitch / roll | ° | `TYPE_ROTATION_VECTOR` converted to Euler angles, plus the warning that this is sensor fusion and drifts on some devices |
| Location | °, m, m/s | latitude, longitude, altitude, speed, bearing, horizontal accuracy |
| Audio amplitude | dB | 20 log10 of the block RMS, relative to a full-scale sine |
| Dominant frequency | Hz | peak of the magnitude FFT |
| Echo distance | m | `c * Δt / 2`, `c = 343 m/s` at the start, adjustable |
| Camera luminance | 0–1 | mean luma of the analysis image |
| Depth | m | Camera2 depth or the ToF sensor when the device has one |

If a sensor is missing, the project says “This phone has no barometer.” It does not invent a number.

## 3. Built-in projects and the numbers they show

These match the phyphox catalogue at the fidelity of the displayed quantity. Each row is one project. “Shown” is what the graph and the big number display.

### Raw sensors

| Project | Shown |
|---|---|
| Acceleration with g | `ax`, `ay`, `az`, absolute, in m/s² |
| Acceleration without g | `lx`, `ly`, `lz`, absolute, in m/s² |
| Gyroscope | `ωx`, `ωy`, `ωz`, absolute, in rad/s |
| Magnetometer | `Bx`, `By`, `Bz`, absolute, in µT |
| Pressure | pressure in hPa, height change in m |
| Light | illuminance in lx |
| Proximity | distance or near/far |
| GPS | lat, lon, altitude, speed, bearing, accuracy |
| Sensor info | the names and rates Android reports, the phyphox “i” screen |

### Mechanics

| Project | Shown |
|---|---|
| Acceleration spectrum | FFT of absolute linear acceleration, peak frequency in Hz |
| Inclination | pitch and roll in ° from gravity |
| Centripetal acceleration | absolute linear acceleration and absolute rotation rate, averaged over 0.5 s, and `a` against `ω²` |
| Pendulum | period `T` in s from the gyro, and `g = 4π²L/T²` once the person enters the length |
| Spring | period from acceleration, and `k = m (2π/T)²` once the person enters the mass |
| Roll | speed of a rolling phone from the gyro and an entered radius, `v = ω r` |
| Elevator | vertical acceleration without g, and velocity integrated from it |
| Magnetic ruler | time between magnetic peaks, speed and distance along a row of magnets |

### Acoustics

| Project | Shown |
|---|---|
| Audio amplitude | level in dB, and the waveform |
| Audio scope | the microphone waveform |
| Audio spectrum | FFT magnitude, peak frequency in Hz |
| Autocorrelation | the autocorrelation trace and the lag of the strongest peak |
| Frequency history | peak frequency against time |
| Sonar | echo time and distance in m |
| Doppler | frequency shift and the speed along the sound axis |
| Acoustic stopwatch | two loud peaks and `Δt` |
| Inelastic collision | bounce times of a ball, drop height, and the fraction of height lost |
| Applause | delay between two phones’ claps, for a speed-of-sound check |

### Timers, light, magnetism

| Project | Shown |
|---|---|
| Motion stopwatch | `Δt` when absolute acceleration crosses a threshold |
| Proximity stopwatch | `Δt` between near and far |
| Optical stopwatch | `Δt` when lux crosses a threshold |
| Camera luminance stopwatch | `Δt` when mean luma crosses a threshold |
| Camera hue stopwatch | `Δt` when hue crosses a threshold |
| Camera HSV | hue, saturation, value of the centre patch |
| Spectroscopy | luma across the image as a spectrum, in arbitrary units, not a calibrated wavelength |
| Magnetic spectrum | FFT of the magnetic magnitude, peak frequency in Hz |

Bluetooth LE accessories (heart rate and other GATT sensors) are a later project type. Version 1 does not scan Bluetooth. The spec names them so they are not forgotten, and so they are not faked.

## 4. Adding a project

**Add project** asks for:

1. A name in sentence case.
2. One or more inputs from section 2.
3. A rate: 5, 10, 25, 50, or 100 Hz for motion sensors. Audio stays at 48 kHz only inside an acoustics project. GPS stays on the balanced provider.
4. A graph of one chosen quantity against time.

The project is stored in Room and listed under “My projects”. Delete removes it from the phone and writes a deleted flag for sync. A built-in project cannot be deleted. It can be duplicated into My projects and then edited.

This is the phyphox “simple experiment” path. A full analysis toolbox (FFT blocks, cross-correlation, the phyphox web editor) is not version 1. The built-in projects already contain those analyses where section 3 names them.

## 5. Hardware, CPU, and battery

Lab is off until the person presses play.

- One `SensorEventListener` is registered, on a dedicated `HandlerThread`, not on the main thread and not on the camera thread.
- The pose model, the capture camera, and the Lab microphone are not open together. Entering Lab releases the pose camera. Entering Record stops Lab and unregisters every sensor.
- Default motion rate is 50 Hz. The listener requests that rate. `SENSOR_DELAY_FASTEST` is not used.
- Events are copied into a preallocated `FloatArray` ring. The graph reads the ring at 15 Hz. The listener allocates nothing per event.
- FFT projects use a fixed 1024-point window and reuse the work buffers.
- Audio projects open `AudioRecord` at 48 kHz, mono, PCM 16-bit, only while that project is playing, and release it on stop and in `onStop` if the person did not choose “Keep measuring in the background”.
- Background measuring, when chosen, is a foreground service with a notification. It holds no wake lock beyond the sensor batch. Leaving the notification stops the service. The default is off.
- The screen may stay on only while a run is visible and the person has turned that on. The default is off.
- GPS is requested only by the GPS project, with `PRIORITY_BALANCED_POWER_ACCURACY`.
- Depth and camera projects use the smallest analysis size that still fills the graph, and they do not run MediaPipe.
- A run longer than 30 minutes of audio, or 2 hours of motion sensors, stops itself and says so.

The capture pipeline’s existing thermal guard is not reused to throttle a Lab graph. Lab simply stops if `THERMAL_STATUS_SEVERE` or worse is reported, and shows “The phone is too warm. The measurement stopped.”

## 6. Firebase, end to end

Lab uses the account that Settings already signs in, email or Google. The folder is `users/{uid}/...`, the same rule: `request.auth.uid == uid`.

New documents, plain JSON, no Android types:

`users/{uid}/labProjects/{projectId}`

- `projectId`, `title`, `builtIn` (false for My projects), `inputs` (list of sensor names), `rateHz`, `graphQuantity`, `updatedAtEpochMs`, `deleted`

`users/{uid}/labRuns/{runId}`

- `runId`, `projectId`, `title`, `startedAtEpochMs`, `durationMs`, `sampleCount`, `rateHz`
- lightweight results only: the peak, the mean, and the last value of each graphed quantity, with its unit
- `updatedAtEpochMs`, `deleted`

Raw rings, audio, and camera frames stay in Room and in files under `filesDir/lab/`. They are not Firestore fields. A later, explicit **Upload CSV** may put one CSV in Storage at `users/{uid}/labRuns/{runId}.csv`. Version 1 does not upload it.

The outbox already used for sessions carries these two document kinds. Offline creates and deletes queue, then drain when online. A second phone signed into the same account sees the project list and the run summaries. It does not see the raw series.

Security rules gain the two paths and no other change. A missing `google-services.json` still builds, and Lab still records locally.

## 7. What version 1 is not

- A copy of the phyphox editor, remote-control website, or Bluetooth device database.
- A calibrated optical spectrometer. The camera spectrum is luma across pixels.
- A change to motion-capture axes, triangulation, or armature export.
- An always-on sensor logger.

## 8. Done means

- Lab is a stop. Built-in projects in section 3 show the named quantities in the named units on a device that has the sensor.
- Add project creates a Room project, and that project can be played.
- Starting Record stops Lab. Starting Lab stops the pose camera.
- A JVM test feeds a sine into the pendulum, sonar, and FFT functions and gets the known period, distance, and peak frequency.
- With Firebase configured, a project and a run summary written offline appear in Room immediately and in the outbox, and a remote snapshot with the same uid updates Room.
- With no `google-services.json`, Lab still records.

## 9. Next duty, after this spec

This section is the job that follows. It is not part of building Lab. Do it in this order, for the whole app, and do not start a later step until the earlier one has a measured result written in `.wayfinder/log.md`.

### Step 1. Firebase communications

1. Confirm `google-services.json` is present for package `com.kineticcap.mocap`, Google sign-in is enabled, and the SHA-1 in `docs/FIREBASE_SETUP.md` is registered. Publish the OAuth consent screen.
2. On the tablet, sign in with Google. Confirm `FirebaseAuth` has a uid and an email.
3. Write one session and one settings change offline. Turn the network off, then on. Confirm the outbox drains in order and the status line moves through offline, syncing, and synced.
4. Sign the same Google account in on a second install. Confirm the session title, `trialId`, `reconstruction`, and the Lab run summary arrive, and that pose frames and Lab raw samples do not.
5. Record the result in Wayfinder. Do not invent a second device if only one is attached.

### Step 2. Firebase schema

1. Keep one payload shape per document: `SessionSyncRecord`, `SettingsSyncRecord`, `LabProjectRecord`, `LabRunRecord`. All are plain JSON.
2. Do not add arrays of landmarks, audio, or video to Firestore. Those stay local or, if the person asks, go to Storage as one file.
3. Add the Lab rules next to the existing `users/{userId}` match. Reject a write whose `updatedAtEpochMs` is missing.
4. On the client, ignore unknown fields so an older install still opens. New fields have defaults.
5. Prove with a unit test that a remote Lab run for a blank uid is ignored, and that a newer `updatedAtEpochMs` replaces an older one.

### Step 3. Battery

1. Measure a 5-minute Record session on `R5GL70YS0LX` with `dumpsys batterystats` and thermal status at the start and the end. Write the two readings. Do not convert them into a milliamp-hour claim unless batterystats prints that charge.
2. Repeat for a 5-minute Lab accelerometer project at 50 Hz, pose camera closed.
3. Repeat for a 1-minute sonar project, then confirm `AudioRecord` is released.
4. Confirm the sync worker does not open the camera or a pose model, and that its backoff stays at 30 seconds or slower.
5. If thermal status reaches severe, the offending path must already have stopped. If it did not, that is a defect, not a number to average away.

### Step 4. CPU

1. Motion sensors and audio callbacks stay off the main thread and off the camera thread.
2. Lab rings and the existing pose path allocate no per-sample objects. Confirm with a short allocation trace during a 30-second run, or with a test that the ring is a reused `FloatArray`.
3. FFT and DLT stay on `Dispatchers.Default` after the samples exist, not inside the sensor callback.
4. The pose model still runs only while Record is the visible stop and a live model is selected.
5. Write the thread names and the allocation result in Wayfinder.

When those four steps have real outputs, the app’s cloud path, schema, battery, and CPU are ready to build Lab on top of them. Building Lab before step 1 is allowed only as the local Room and graph path. Cloud Lab waits until step 2.
