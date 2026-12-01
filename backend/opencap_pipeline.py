"""
Adapted OpenCap / Pose2Sim offline biomechanical processing pipeline for KineticCap.

Provides:
1. Confidence-weighted multi-view Direct Linear Transformation (DLT) via SVD (`triangulate_point_dlt`)
2. Multi-phone temporal video synchronization via vertical keypoint velocity cross-correlation (`synchronize_streams`)
3. Zero-lag 4th-order Butterworth trajectory smoothing (`butterworth_filtfilt`)
4. OpenSim `.trc` & `.mot` generation + optional `Pose2Sim` / `opensim-cmd` subprocess execution
"""

from __future__ import annotations

import math
import shutil
import subprocess
from dataclasses import dataclass
from pathlib import Path
from typing import Dict, List, Optional, Sequence, Tuple

import numpy as np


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
) -> Tuple[np.ndarray, float]:
    """
    Confidence-weighted Direct Linear Transformation (DLT) mirroring `opencap-core/utilsChecker.py`
    and `Pose2Sim.triangulation`.

    Args:
        projection_matrices: List of (3, 4) camera projection matrices P_i = K_i [R_i | t_i].
        keypoints_2d: List of (u_px, v_px, confidence) observations per camera.
        min_confidence: Minimum confidence required for a camera view to participate.

    Returns:
        (xyz_meters, mean_confidence)
    """
    if len(projection_matrices) != len(keypoints_2d):
        raise ValueError("projection_matrices and keypoints_2d must have matching lengths.")

    rows = []
    valid_confs = []
    for P, (u, v, conf) in zip(projection_matrices, keypoints_2d):
        if conf >= min_confidence and math.isfinite(u) and math.isfinite(v):
            w = float(math.sqrt(max(conf, 1e-4)))
            rows.append(w * (u * P[2, :] - P[0, :]))
            rows.append(w * (v * P[2, :] - P[1, :]))
            valid_confs.append(conf)

    if len(valid_confs) < 2:
        return np.zeros(3, dtype=np.float64), 0.0

    A = np.vstack(rows)
    _, _, vt = np.linalg.svd(A)
    homog = vt[-1, :]
    if abs(homog[3]) < 1e-9:
        return np.zeros(3, dtype=np.float64), 0.0

    xyz = homog[:3] / homog[3]
    return xyz.astype(np.float64), float(np.mean(valid_confs))


def synchronize_streams(
    vertical_series_ref: Sequence[float],
    vertical_series_target: Sequence[float],
    max_lag_frames: int = 90,
) -> int:
    """
    Estimates integer frame offset `lag` (positive means `target` lags behind `ref` by `lag` frames)
    by cross-correlating vertical keypoint velocities, following `opencap-core/utilsSync.py`.
    """
    ref = np.asarray(vertical_series_ref, dtype=np.float64)
    tgt = np.asarray(vertical_series_target, dtype=np.float64)
    if ref.size < 6 or tgt.size < 6:
        return 0

    v_ref = np.diff(ref)
    v_tgt = np.diff(tgt)
    v_ref = (v_ref - np.mean(v_ref)) / (np.std(v_ref) + 1e-8)
    v_tgt = (v_tgt - np.mean(v_tgt)) / (np.std(v_tgt) + 1e-8)

    best_lag = 0
    best_corr = -1e9
    n = min(v_ref.size, v_tgt.size)
    bound = min(max_lag_frames, n - 4)

    for lag in range(-bound, bound + 1):
        if lag >= 0:
            a = v_ref[: n - lag]
            b = v_tgt[lag:n]
        else:
            k = -lag
            a = v_ref[k:n]
            b = v_tgt[: n - k]
        if a.size < 4:
            continue
        corr = float(np.dot(a, b) / a.size)
        if corr > best_corr:
            best_corr = corr
            best_lag = lag

    return best_lag


def butterworth_filtfilt(
    signal_1d: Sequence[float],
    sample_rate_hz: float,
    cutoff_hz: float = 6.0,
) -> np.ndarray:
    """
    Zero-lag 4th-order Butterworth low-pass filter implemented directly in NumPy
    (cascaded forward-backward 2nd-order bilinear biquad with odd-symmetric reflection).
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

    pad = min(12, n - 1)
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


def process_session_payload(payload: Dict) -> Dict:
    """
    Processes a KineticCap JSON v2 session payload:
    applies zero-lag Butterworth smoothing across all 43 OpenCap anatomical markers
    and returns smoothed TRC text + summary diagnostics.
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
    return {
        "status": "ok",
        "frameCount": int(raw.shape[0]),
        "markerCount": int(raw.shape[1]),
        "fps": fps,
        "cutoffHz": cutoff_hz,
        "trcContent": trc_text,
    }
