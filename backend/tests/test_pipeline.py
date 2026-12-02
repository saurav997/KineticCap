import io
import json
import math
import unittest

import numpy as np

from backend.opencap_pipeline import (
    CameraCalibration,
    butterworth_filtfilt,
    format_opensim_mot,
    format_opensim_trc,
    process_session_payload,
    synchronize_streams,
    triangulate_point_dlt,
)
from backend.server import (
    StandaloneBiomechRequestHandler,
    handle_multiview_triangulation,
    handle_sync_request,
)


class TestOpenCapBackendPipeline(unittest.TestCase):
    def test_dlt_multiview_triangulation_recovers_exact_3d_point_and_rejects_behind_camera(self):
        K = np.array([[1000.0, 0.0, 640.0], [0.0, 1000.0, 360.0], [0.0, 0.0, 1.0]])
        cam1 = CameraCalibration(
            camera_id="left_phone",
            intrinsic_matrix=K,
            rotation_matrix=np.eye(3),
            translation_vec=np.array([0.6, 0.0, 3.0]),
        )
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

        # Single low-confidence view gracefully returns zero confidence
        _, low_conf = triangulate_point_dlt(
            [cam1.projection_matrix, cam2.projection_matrix],
            [(obs[0][0], obs[0][1], 0.95), (obs[1][0], obs[1][1], 0.05)],
        )
        self.assertEqual(low_conf, 0.0)

        # Point behind both cameras (cheirality violation: Z_cam < 0) must be rejected!
        behind_xyz = np.array([0.1, 0.2, -5.5], dtype=np.float64)
        behind_obs = []
        for cam in (cam1, cam2):
            proj = cam.projection_matrix @ np.append(behind_xyz, 1.0)
            behind_obs.append((float(proj[0] / proj[2]), float(proj[1] / proj[2]), 0.95))
        _, behind_conf = triangulate_point_dlt([cam1.projection_matrix, cam2.projection_matrix], behind_obs)
        self.assertEqual(behind_conf, 0.0)

    def test_velocity_cross_correlation_recovers_lag_across_equal_and_unequal_streams(self):
        t = np.linspace(0.0, 4.0, 120)
        ref = np.exp(-((t - 1.4) ** 2) / 0.08) + 0.5 * np.sin(2.0 * math.pi * 0.7 * t)
        true_lag = 7
        target = np.concatenate([np.zeros(true_lag) + ref[0], ref[:-true_lag]])
        self.assertAlmostEqual(
            synchronize_streams(ref.tolist(), target.tolist(), max_lag_frames=25),
            float(true_lag),
            delta=0.5,
        )

        # Spec §9 Test 9: Planted fractional sub-frame lag of 7.4 frames recovered within 0.5 frame,
        # and two unrelated signals score < 0.4 -> rejected (NaN).
        fps = 30.0
        idx = np.arange(150, dtype=np.float64)
        planted_subframe_lag = 7.4

        def squat_curve(k_arr: np.ndarray) -> np.ndarray:
            ts = k_arr / fps
            pulse = 95.0 * np.exp(-((ts - 1.1) ** 2) / 0.045)
            wave = 60.0 * np.sin(2.0 * math.pi * 0.55 * np.maximum(ts - 1.6, 0.0))
            return 320.0 - pulse + wave

        sub_ref = squat_curve(idx)
        sub_tgt = squat_curve(idx - planted_subframe_lag)
        est_sub = synchronize_streams(sub_ref.tolist(), sub_tgt.tolist(), max_lag_frames=60, sample_rate_hz=fps)
        self.assertLessEqual(abs(est_sub - planted_subframe_lag), 0.5)

        unrel_a = 200.0 + 40.0 * np.sin(idx * 0.13)
        unrel_b = 200.0 + 40.0 * np.cos(idx * 0.47 + ((idx * 37) % 29) / 29.0 * 2.1)
        rejected = synchronize_streams(unrel_a.tolist(), unrel_b.tolist(), max_lag_frames=40, sample_rate_hz=fps)
        self.assertTrue(math.isnan(rejected))

        # Unequal stream lengths: target started 55 frames earlier and ran 30 frames longer (185 vs 100 frames)
        short_ref = ref[:100]
        large_lag = 55
        long_target = np.concatenate([
            np.full(large_lag, short_ref[0]),
            short_ref,
            np.full(30, short_ref[-1]),
        ])
        self.assertAlmostEqual(
            synchronize_streams(short_ref.tolist(), long_target.tolist(), max_lag_frames=80),
            float(large_lag),
            delta=0.5,
        )

    def test_butterworth_filtfilt_and_monocular_trc_plus_mot_processor(self):
        fps = 60.0
        t = np.arange(90) / fps
        clean = np.sin(2.0 * math.pi * 0.6 * t)
        noisy = clean + 0.30 * np.sin(2.0 * math.pi * 22.0 * t)
        smoothed = butterworth_filtfilt(noisy, sample_rate_hz=fps, cutoff_hz=4.0)

        rmse_raw = float(np.sqrt(np.mean((noisy[12:-12] - clean[12:-12]) ** 2)))
        rmse_smooth = float(np.sqrt(np.mean((smoothed[12:-12] - clean[12:-12]) ** 2)))
        self.assertLess(rmse_smooth, rmse_raw * 0.18)

        payload = {
            "cutoffHz": 6.0,
            "session": {
                "fps": 30.0,
                "frames": [
                    {
                        "timestampMs": i * 33,
                        "openCapMarkers43": [
                            {"name": "C7", "x": 0.02, "y": 1.45 - 0.01 * i, "z": 0.0},
                            {"name": "r_knee", "x": 0.08, "y": 0.48, "z": 0.14},
                        ],
                        "jointAngles": {
                            "kneeFlexionRight": 15.0 + 3.0 * i,
                            "hipFlexionRight": 12.0 + 2.5 * i,
                            "trunkTiltSagittal": -10.0,
                        },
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
        self.assertIn("Coordinates\nversion=1\nnRows=16\nnColumns=26\ninDegrees=yes", resp["motContent"])

    def test_server_handlers_and_query_string_routing(self):
        with self.assertRaises(ValueError):
            process_session_payload({"session": {"frames": []}})
        with self.assertRaises(ValueError):
            handle_multiview_triangulation({"cameras": [], "keypoints2d": []})
        sync_res = handle_sync_request({"referenceVertical": [1.0, 2.0], "targetVertical": [1.0, 2.0]})
        self.assertEqual(sync_res["estimatedLagFrames"], 0)

        # Exercise StandaloneBiomechRequestHandler GET /health?probe=1 in-memory without opening a socket
        class DummyHandler(StandaloneBiomechRequestHandler):
            def __init__(self):
                self.path = "/health?probe=1"
                self.headers = {}
                self.rfile = io.BytesIO(b"")
                self.wfile = io.BytesIO()
                self.response_code = None

            def send_response(self, code, message=None):
                self.response_code = code

            def send_header(self, keyword, value):
                pass

            def end_headers(self):
                pass

        h = DummyHandler()
        h.do_GET()
        self.assertEqual(h.response_code, 200)
        body = json.loads(h.wfile.getvalue().decode("utf-8"))
        self.assertEqual(body["status"], "ok")


if __name__ == "__main__":
    unittest.main()
