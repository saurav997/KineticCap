import math
import unittest

import numpy as np

from backend.opencap_pipeline import (
    CameraCalibration,
    butterworth_filtfilt,
    format_opensim_trc,
    process_session_payload,
    synchronize_streams,
    triangulate_point_dlt,
)
from backend.server import handle_multiview_triangulation, handle_sync_request


class TestOpenCapBackendPipeline(unittest.TestCase):
    def test_dlt_multiview_triangulation_recovers_exact_3d_point(self):
        K = np.array([[1000.0, 0.0, 640.0], [0.0, 1000.0, 360.0], [0.0, 0.0, 1.0]])
        cam1 = CameraCalibration(
            camera_id="left_phone",
            intrinsic_matrix=K,
            rotation_matrix=np.eye(3),
            translation_vec=np.array([0.6, 0.0, 3.0]),
        )
        # Second camera shifted 1.2m laterally
        cam2 = CameraCalibration(
            camera_id="right_phone",
            intrinsic_matrix=K,
            rotation_matrix=np.eye(3),
            translation_vec=np.array([-0.6, 0.0, 3.0]),
        )

        true_xyz = np.array([0.12, 0.85, -0.25], dtype=np.float64)
        obs = []
        for cam in (cam1, cam2):
            proj = cam.projection_matrix @ np.append(true_xyz, 1.0)
            u = proj[0] / proj[2]
            v = proj[1] / proj[2]
            obs.append((float(u), float(v), 0.95))

        est_xyz, conf = triangulate_point_dlt([cam1.projection_matrix, cam2.projection_matrix], obs)
        self.assertAlmostEqual(conf, 0.95, places=4)
        np.testing.assert_allclose(est_xyz, true_xyz, atol=1e-5)

        # Single low-confidence view gracefully returns zero confidence instead of crashing
        _, low_conf = triangulate_point_dlt(
            [cam1.projection_matrix, cam2.projection_matrix],
            [(obs[0][0], obs[0][1], 0.95), (obs[1][0], obs[1][1], 0.05)],
        )
        self.assertEqual(low_conf, 0.0)

    def test_velocity_cross_correlation_recovers_exact_frame_lag(self):
        t = np.linspace(0.0, 4.0, 120)
        # Non-periodic chirp-like vertical jump + squat trajectory
        ref = np.exp(-((t - 1.4) ** 2) / 0.08) + 0.5 * np.sin(2.0 * math.pi * 0.7 * t)
        true_lag = 7
        target = np.concatenate([np.zeros(true_lag) + ref[0], ref[:-true_lag]])

        estimated = synchronize_streams(ref.tolist(), target.tolist(), max_lag_frames=25)
        self.assertEqual(estimated, true_lag)

    def test_butterworth_filtfilt_and_monocular_session_processor(self):
        fps = 60.0
        t = np.arange(90) / fps
        clean = np.sin(2.0 * math.pi * 0.6 * t)
        noisy = clean + 0.30 * np.sin(2.0 * math.pi * 22.0 * t)
        smoothed = butterworth_filtfilt(noisy, sample_rate_hz=fps, cutoff_hz=4.0)

        rmse_raw = float(np.sqrt(np.mean((noisy[12:-12] - clean[12:-12]) ** 2)))
        rmse_smooth = float(np.sqrt(np.mean((smoothed[12:-12] - clean[12:-12]) ** 2)))
        self.assertLess(rmse_smooth, rmse_raw * 0.18)

        # Verify session payload -> OpenSim TRC round-trip
        payload = {
            "cutoffHz": 6.0,
            "session": {
                "fps": 30.0,
                "frames": [
                    {
                        "openCapMarkers43": [
                            {"name": "C7", "x": 0.02, "y": 1.45 - 0.01 * i, "z": 0.0},
                            {"name": "r_knee", "x": 0.08, "y": 0.48, "z": 0.14},
                        ]
                    }
                    for i in range(16)
                ],
            },
        }
        resp = process_session_payload(payload)
        self.assertEqual(resp["status"], "ok")
        self.assertEqual(resp["frameCount"], 16)
        self.assertEqual(resp["markerCount"], 2)
        self.assertIn("PathFileType\t4\t(X/Y/Z)", resp["trcContent"])

    def test_server_handlers_edge_cases(self):
        with self.assertRaises(ValueError):
            process_session_payload({"session": {"frames": []}})
        with self.assertRaises(ValueError):
            handle_multiview_triangulation({"cameras": [], "keypoints2d": []})
        sync_res = handle_sync_request({"referenceVertical": [1.0, 2.0], "targetVertical": [1.0, 2.0]})
        self.assertEqual(sync_res["estimatedLagFrames"], 0)


if __name__ == "__main__":
    unittest.main()
