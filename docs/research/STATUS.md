# Research completion

Date: 2026-12-03.

This file is the list of what is in the app. A spec stays here until its own status line changes.

## Capture quality (`opencap-parity/17-capture-qc.md`)

Partial. The on-device warnings below are completed. They share one tally, one Firebase session field pair (`qcStatus`, `qcReasons`), and no extra pose model.

Completed: camera still, feet (ankles, heels, and a confident toe outside the frame), head, shoulders, knees, too far, too close, one blocked leg, phone roll, phone pitch, device hot, too dark, low frame rate, frame gap, five-minute stop, one-second pre-roll, Ready, and a warning when the neutral pose is not calibrated.

Left on purpose, because each one spends battery or needs data the phone does not have:

- Image motion and blur need a second look at the camera pixels.
- More than one person needs another model.
- The 30–45° view around the person cannot be measured from gravity.
- A full neutral approval photo is not built. The app only warns when calibration is missing.
- The two phones already save their own reasons. They do not merge one shared quality report.

## Other specs

| Spec | Status |
|---|---|
| 03 Kinetics | Not built. Needs force models. |
| 04 Validation benchmark | Not built. Needs a marker lab. |
| 05 Monocular 3D | Not built as specified. The app already lifts one body with the current skeleton. |
| 06 Camera calibration | Not built as specified. The app calibrates a neutral pose and two phones from the body. |
| 07 Pose models | Not built as specified. MediaPipe Lite, MediaPipe Full, and RTMPose are already selectable. |
| 08 Session video | Not built. Encoding video costs battery. |
| 09 More than two cameras | Not built. |
| 10 Web dashboard | Not built. |
| 11 Sharing and consent | Not built. |
| 12 Activity reports | Not built. |
| 13 Firebase audit | Research note, not a feature. |
| 14 Firebase target layout | Not built. Sessions already sync `qcStatus` and `qcReasons` for the signed-in owner. |
| 15 GCP processing | Not built. Cloud jobs cost battery on the upload and money on the server. |

Counted as 13 feature specs, the directory is not 100%. The capture spec is the only one with shipped checks. The other twelve feature specs are not complete.

## Wave 0 sync fixes started

From `opencap-parity/README.md` section 4.4:

- A local-only or demo session is not enqueued when the session list reloads.
- Demo sessions are saved as `DEMO` and are not uploaded.
- Each outbox row records the signed-in account. Draining account B does not send account A's rows.
- A repeated save of the same session replaces that session's outbox row instead of adding another one.

A remote delete moves the session file into `sessions/deleted` for 30 days instead of erasing the only copy. Auto Backup and device transfer exclude `sessions` and `kinetic_account.db`.

Still open from that list: compare-and-delete after send, rev rules, incremental cloud reads, and removing the destructive database fallback.

Also done from Wave 0 in the plan: the essential-matrix third axis is the cross product of the first two, and a Reference Twin frame is marked `TWIN` and cannot be saved as a trial.
