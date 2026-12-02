"""
Adapted OpenCap / Pose2Sim offline biomechanical processing pipeline for KineticCap.

Provides:
1. Confidence-weighted multi-view Direct Linear Transformation (DLT) via SVD with cheirality & reprojection checks (`triangulate_point_dlt`)
2. Multi-phone temporal video synchronization via vertical keypoint velocity cross-correlation across unequal stream lengths (`synchronize_streams`)
3. Zero-lag 4th-order Butterworth trajectory smoothing (`butterworth_filtfilt`)
4. OpenSim `.trc` & `.mot` generation + optional `Pose2Sim` / `opensim-cmd` subprocess execution
"""

from __future__ import annotations

import math
import shutil
import subprocess
from dataclasses import dataclass
from pathlib import Path
from typing import Any, Dict, List, Optional, Sequence, Tuple

import numpy as np


MOT_COORDINATE_COLUMNS: List[str] = [
    "time",
    "pelvis_tilt",
    "pelvis_list",
    "pelvis_rotation",
    "pelvis_tx",
    "pelvis_ty",
    "pelvis_tz",
    "hip_flexion_r",
    "hip_adduction_r",
    "hip_rotation_r",
    "knee_angle_r",
    "ankle_angle_r",
    "hip_flexion_l",
    "hip_adduction_l",
    "hip_rotation_l",
    "knee_angle_l",
    "ankle_angle_l",
    "lumbar_extension",
    "lumbar_bending",
    "lumbar_rotation",
    "arm_flex_r",
    "arm_add_r",
    "elbow_flex_r",
    "arm_flex_l",
    "arm_add_l",
    "elbow_flex_l",
]


@dataclass
class CameraCalibration:
    camera_id: str
    intrinsic_matrix: np.ndarray  # (3, 3)
    rotation_matrix: np.ndarray   # (3, 3) world-to-camera
    translation_vec: np.ndarray   # (3,) or (3, 1) world-to-camera

    @property
    def projection_matrix(self) -> np.ndarray:
        t = self.translation_vec.reshape(3, 1)
        extrinsic = np.hstack([self.rotation_matrix, t])
        return self.intrinsic_matrix @ extrinsic


def triangulate_point_dlt(
    projection_matrices: Sequence[np.ndarray],
    keypoints_2d: Sequence[Tuple[float, float, float]],
    min_confidence: float = 0.20,
    max_reproj_rmse_px: float = 65.0,
) -> Tuple[np.ndarray, float]:
    """
    Confidence-weighted Direct Linear Transformation (DLT) mirroring `opencap-core/utilsChecker.py`
    and `Pose2Sim.triangulation`, with positive-depth cheirality and reprojection RMSE validation.
    """
    if len(projection_matrices) != len(keypoints_2d):
        raise ValueError("projection_matrices and keypoints_2d must have matching lengths.")

    rows = []
    valid_views: List[Tuple[np.ndarray, float, float, float]] = []
    for P, (u, v, conf) in zip(projection_matrices, keypoints_2d):
        if conf >= min_confidence and math.isfinite(u) and math.isfinite(v):
            w = float(math.sqrt(max(conf, 1e-4)))
            rows.append(w * (u * P[2, :] - P[0, :]))
            rows.append(w * (v * P[2, :] - P[1, :]))
            valid_views.append((P, float(u), float(v), float(conf)))

    if len(valid_views) < 2:
        return np.zeros(3, dtype=np.float64), 0.0

    A = np.vstack(rows)
    _, _, vt = np.linalg.svd(A)
    homog = vt[-1, :]
    if abs(homog[3]) < 1e-9:
        return np.zeros(3, dtype=np.float64), 0.0

    xyz = (homog[:3] / homog[3]).astype(np.float64)
    homog_unit = np.append(xyz, 1.0)

    # Cheirality & reprojection consistency check: point must lie in front of cameras (depth > 0)
    positive_depths = 0
    sq_err_sum = 0.0
    for P, u_obs, v_obs, _ in valid_views:
        proj = P @ homog_unit
        if proj[2] > 1e-4:
            positive_depths += 1
            du = (proj[0] / proj[2]) - u_obs
            dv = (proj[1] / proj[2]) - v_obs
            sq_err_sum += du * du + dv * dv

    if positive_depths < 2:
        return np.zeros(3, dtype=np.float64), 0.0

    reproj_rmse = math.sqrt(sq_err_sum / positive_depths)
    if reproj_rmse > max_reproj_rmse_px:
        return np.zeros(3, dtype=np.float64), 0.0

    mean_conf = float(np.mean([v[3] for v in valid_views]))
    return xyz, mean_conf


def synchronize_streams_with_score(
    vertical_series_ref: Sequence[float],
    vertical_series_target: Sequence[float],
    max_lag_frames: int = 90,
    sample_rate_hz: float = 30.0,
    cutoff_hz: float = 6.0,
) -> Tuple[float, float]:
    """
    Estimates sub-frame offset `lag` (positive means `target` sample index occurs `lag` frames later than `ref`)
    and winning correlation score by 6-Hz Butterworth smoothing, first-differencing, Z-scoring, integer lag search
    on >= 4 overlapping samples, and 3-point parabolic vertex refinement.
    """
    ref = np.asarray(vertical_series_ref, dtype=np.float64)
    tgt = np.asarray(vertical_series_target, dtype=np.float64)
    if ref.size < 6 or tgt.size < 6:
        return 0.0, 1.0

    ref_lp = butterworth_filtfilt(ref, sample_rate_hz=sample_rate_hz, cutoff_hz=cutoff_hz)
    tgt_lp = butterworth_filtfilt(tgt, sample_rate_hz=sample_rate_hz, cutoff_hz=cutoff_hz)

    v_ref = np.diff(ref_lp)
    v_tgt = np.diff(tgt_lp)
    std_ref = float(np.std(v_ref))
    std_tgt = float(np.std(v_tgt))
    if std_ref < 1e-7 or std_tgt < 1e-7:
        return 0.0, 0.0
    v_ref = (v_ref - np.mean(v_ref)) / (std_ref + 1e-8)
    v_tgt = (v_tgt - np.mean(v_tgt)) / (std_tgt + 1e-8)

    max_pos_lag = min(max_lag_frames, v_tgt.size - 4)
    max_neg_lag = min(max_lag_frames, v_ref.size - 4)
    if -max_neg_lag > max_pos_lag:
        return 0.0, 0.0

    scores: Dict[int, float] = {}
    best_lag = 0
    best_corr = -1e9

    for lag in range(-max_neg_lag, max_pos_lag + 1):
        if lag >= 0:
            overlap = min(v_ref.size, v_tgt.size - lag)
            if overlap < 4:
                continue
            a = v_ref[:overlap]
            b = v_tgt[lag : lag + overlap]
        else:
            k = -lag
            overlap = min(v_ref.size - k, v_tgt.size)
            if overlap < 4:
                continue
            a = v_ref[k : k + overlap]
            b = v_tgt[:overlap]
        corr = float(np.dot(a, b) / overlap)
        scores[lag] = corr
        if corr > best_corr:
            best_corr = corr
            best_lag = lag

    refined_lag = float(best_lag)
    if (best_lag - 1) in scores and (best_lag + 1) in scores:
        s_m1 = scores[best_lag - 1]
        s_0 = scores[best_lag]
        s_p1 = scores[best_lag + 1]
        denom = s_m1 - 2.0 * s_0 + s_p1
        if denom < -1e-9:
            delta = 0.5 * (s_m1 - s_p1) / denom
            if -1.0 <= delta <= 1.0:
                refined_lag = float(best_lag) + delta

    return refined_lag, float(best_corr)


def synchronize_streams(
    vertical_series_ref: Sequence[float],
    vertical_series_target: Sequence[float],
    max_lag_frames: int = 90,
    sample_rate_hz: float = 30.0,
    min_score: float = 0.4,
) -> float:
    """
    Returns sub-frame float lag between `ref` and `target` per `doc/triangulation_spec.md` §6.2.
    Returns `float('nan')` when the winning correlation score falls below `min_score` (0.4).
    """
    lag, score = synchronize_streams_with_score(
        vertical_series_ref=vertical_series_ref,
        vertical_series_target=vertical_series_target,
        max_lag_frames=max_lag_frames,
        sample_rate_hz=sample_rate_hz,
    )
    if score < min_score:
        return float("nan")
    return lag


def butterworth_filtfilt(
    signal_1d: Sequence[float],
    sample_rate_hz: float,
    cutoff_hz: float = 6.0,
) -> np.ndarray:
    """
    Zero-lag 4th-order Butterworth low-pass filter implemented directly in NumPy
    (cascaded forward-backward 2nd-order bilinear biquad with frequency-adaptive odd-symmetric reflection).
    """
    x = np.asarray(signal_1d, dtype=np.float64)
    x = np.where(np.isfinite(x), x, 0.0)
    n = x.size
    if n < 4 or sample_rate_hz <= 1.0:
        return x.copy()

    nyquist = 0.5 * sample_rate_hz
    safe_fc = min(max(cutoff_hz, 0.2), nyquist * 0.85)
    dual_pass_factor = 0.8022
    wc = math.tan(math.pi * min(safe_fc / dual_pass_factor, nyquist * 0.92) / sample_rate_hz)
    k1 = math.sqrt(2.0) * wc
    k2 = wc * wc

    a0 = k2 / (1.0 + k1 + k2)
    a1 = 2.0 * a0
    a2 = a0
    b1 = 2.0 * a0 * (1.0 / k2 - 1.0)
    b2 = 1.0 - (a0 + a1 + a2 + b1)

    desired_pad = max(15, int(2.5 * sample_rate_hz / safe_fc))
    pad = min(desired_pad, n - 1)
    left_pad = 2.0 * x[0] - x[pad:0:-1]
    right_pad = 2.0 * x[-1] - x[-2 : -pad - 2 : -1]
    padded = np.concatenate([left_pad, x, right_pad])

    def biquad_pass(arr: np.ndarray) -> np.ndarray:
        out = np.empty_like(arr)
        x1 = x2 = y1 = y2 = arr[0]
        for idx in range(arr.size):
            xi = arr[idx]
            yi = a0 * xi + a1 * x1 + a2 * x2 + b1 * y1 + b2 * y2
            out[idx] = yi
            x2, x1 = x1, xi
            y2, y1 = y1, yi
        return out

    fwd = biquad_pass(padded)
    bwd = biquad_pass(fwd[::-1])[::-1]
    return bwd[pad : pad + n]


def format_opensim_trc(
    marker_names: Sequence[str],
    trajectories_m: np.ndarray,
    fps: float,
    file_name: str = "session_43markers.trc",
) -> str:
    """
    Formats `(num_frames, num_markers, 3)` array into OpenSim `.trc` v4 text.
    """
    if trajectories_m.ndim != 3 or trajectories_m.shape[2] != 3:
        raise ValueError("trajectories_m must have shape (num_frames, num_markers, 3).")
    num_frames, num_markers, _ = trajectories_m.shape
    if len(marker_names) != num_markers:
        raise ValueError("marker_names length must match trajectories_m.shape[1].")
    if num_frames == 0:
        raise ValueError("Cannot write TRC with 0 frames.")

    lines = [
        f"PathFileType\t4\t(X/Y/Z)\t{file_name}",
        "DataRate\tCameraRate\tNumFrames\tNumMarkers\tUnits\tOrigDataRate\tOrigDataStartFrame\tOrigNumFrames",
        f"{fps:.2f}\t{fps:.2f}\t{num_frames}\t{num_markers}\tm\t{fps:.2f}\t1\t{num_frames}",
        "Frame#\tTime\t" + "\t\t\t".join(marker_names) + "\t\t",
        "\t\t" + "\t".join(f"X{i}\tY{i}\tZ{i}" for i in range(1, num_markers + 1)),
    ]

    clean = np.where(np.isfinite(trajectories_m), trajectories_m, 0.0)
    for f in range(num_frames):
        t_sec = f / max(fps, 1.0)
        coords = "\t".join(
            f"{clean[f, m, 0]:.5f}\t{clean[f, m, 1]:.5f}\t{clean[f, m, 2]:.5f}"
            for m in range(num_markers)
        )
        lines.append(f"{f + 1}\t{t_sec:.5f}\t{coords}")

    return "\n".join(lines) + "\n"


def format_opensim_mot(
    frames: Sequence[Dict[str, Any]],
    fps: float,
    cutoff_hz: float = 6.0,
) -> str:
    """
    Formats session `jointAngles` frames into zero-lag Butterworth-smoothed OpenSim `.mot`
    (`LaiUhlrich2022` 26-column coordinate table).
    """
    n_rows = len(frames)
    n_cols = len(MOT_COORDINATE_COLUMNS)
    if n_rows == 0:
        raise ValueError("Cannot write MOT with 0 frames.")

    raw_channels = np.zeros((n_rows, n_cols - 1), dtype=np.float64)
    for idx, frame in enumerate(frames):
        a = frame.get("jointAngles", {}) or {}
        raw_channels[idx, :] = [
            float(a.get("pelvisTilt", 0.0)),
            float(a.get("pelvisList", 0.0)),
            float(a.get("pelvisRotation", 0.0)),
            float(a.get("pelvisTx", 0.0)),
            float(a.get("pelvisTy", 0.90)),
            float(a.get("pelvisTz", 0.0)),
            float(a.get("hipFlexionRight", 0.0)),
            float(a.get("hipAdductionRight", 0.0)),
            float(a.get("hipRotationRight", 0.0)),
            float(a.get("kneeFlexionRight", 0.0)),
            float(a.get("ankleDorsiflexionRight", 0.0)),
            float(a.get("hipFlexionLeft", 0.0)),
            float(a.get("hipAdductionLeft", 0.0)),
            float(a.get("hipRotationLeft", 0.0)),
            float(a.get("kneeFlexionLeft", 0.0)),
            float(a.get("ankleDorsiflexionLeft", 0.0)),
            float(a.get("trunkTiltSagittal", 0.0)),
            float(a.get("trunkLateralLean", 0.0)),
            float(a.get("trunkRotation", 0.0)),
            float(a.get("shoulderFlexionRight", 0.0)),
            -float(a.get("shoulderAbductionRight", 0.0)),
            float(a.get("elbowFlexionRight", 0.0)),
            float(a.get("shoulderFlexionLeft", 0.0)),
            -float(a.get("shoulderAbductionLeft", 0.0)),
            float(a.get("elbowFlexionLeft", 0.0)),
        ]

    smoothed = np.empty_like(raw_channels)
    for ch in range(raw_channels.shape[1]):
        smoothed[:, ch] = butterworth_filtfilt(raw_channels[:, ch], fps, cutoff_hz)

    header = [
        "Coordinates",
        "version=1",
        f"nRows={n_rows}",
        f"nColumns={n_cols}",
        "inDegrees=yes",
        "",
        "Units are S.I. units (second, meters, Newtons, ...)",
        "Angles are in degrees.",
        "",
        "endheader",
        "\t".join(MOT_COORDINATE_COLUMNS),
    ]

    t0_ms = float(frames[0].get("timestampMs", 0.0)) if frames else 0.0
    rows = []
    for i in range(n_rows):
        raw_t = (float(frames[i].get("timestampMs", 0.0)) - t0_ms) / 1000.0
        t_sec = (i / max(fps, 1.0)) if (i > 0 and raw_t <= 0.0) else max(0.0, raw_t)
        vals = "\t".join(f"{smoothed[i, ch]:.4f}" for ch in range(smoothed.shape[1]))
        rows.append(f"{t_sec:.5f}\t{vals}")

    return "\n".join(header + rows) + "\n"


def try_run_opensim_ik(trc_path: Path, ik_setup_xml: Optional[Path] = None) -> Dict[str, str]:
    """
    Invokes `opensim-cmd` if installed on the host machine; otherwise returns graceful instructions.
    """
    opensim_bin = shutil.which("opensim-cmd")
    if opensim_bin and ik_setup_xml and ik_setup_xml.exists():
        res = subprocess.run(
            [opensim_bin, "run-tool", str(ik_setup_xml)],
            capture_output=True,
            text=True,
            timeout=120,
            check=False,
        )
        return {
            "solver": "opensim-cmd",
            "status": "ok" if res.returncode == 0 else "error",
            "log": (res.stdout + "\n" + res.stderr).strip()[:1000],
        }
    return {
        "solver": "analytical_isb_fallback",
        "status": "ok",
        "log": f"TRC ready at {trc_path.name}; install opensim-cmd or Pose2Sim for musculoskeletal Moco tracking.",
    }


def process_session_payload(payload: Dict[str, Any]) -> Dict[str, Any]:
    """
    Processes a KineticCap JSON v2 session payload:
    applies zero-lag Butterworth smoothing across all 43 OpenCap anatomical markers
    and joint coordinate trajectories, returning smoothed `.trc` and `.mot` text + diagnostics.
    """
    session = payload.get("session", payload)
    frames = session.get("frames", [])
    if not frames:
        raise ValueError("Session payload contains no frames.")

    fps = float(session.get("fps", 30.0))
    cutoff_hz = float(payload.get("cutoffHz", 6.0))

    first_markers = frames[0].get("openCapMarkers43", [])
    if first_markers:
        marker_names = [m["name"] for m in first_markers]
        raw = np.array(
            [[[m["x"], m["y"], m["z"]] for m in f["openCapMarkers43"]] for f in frames],
            dtype=np.float64,
        )
    else:
        first_lms = frames[0].get("landmarks", [])
        if not first_lms:
            raise ValueError("Session frames contain neither openCapMarkers43 nor landmarks.")
        marker_names = [lm["name"].replace(" ", "_") for lm in first_lms]
        raw = np.array(
            [[[lm["worldX"], lm["worldY"], lm["worldZ"]] for lm in f["landmarks"]] for f in frames],
            dtype=np.float64,
        )

    smoothed = np.empty_like(raw)
    for m_idx in range(raw.shape[1]):
        for axis in range(3):
            smoothed[:, m_idx, axis] = butterworth_filtfilt(raw[:, m_idx, axis], fps, cutoff_hz)

    trc_text = format_opensim_trc(marker_names, smoothed, fps=fps)
    mot_text = format_opensim_mot(frames, fps=fps, cutoff_hz=cutoff_hz)
    return {
        "status": "ok",
        "frameCount": int(raw.shape[0]),
        "markerCount": int(raw.shape[1]),
        "fps": fps,
        "cutoffHz": cutoff_hz,
        "trcContent": trc_text,
        "motContent": mot_text,
    }
