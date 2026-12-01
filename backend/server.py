"""
KineticCap Offline Biomechanics Service (FastAPI + zero-dependency stdlib HTTP fallback).

Usage with FastAPI / Uvicorn:
    uvicorn backend.server:app --host 0.0.0.0 --port 8000

Usage without external web packages (stdlib Python 3.11+ + NumPy):
    python backend/server.py --port 8000
"""

from __future__ import annotations

import argparse
import json
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from typing import Any, Dict, List
from urllib.parse import urlsplit

import numpy as np

try:
    from backend.opencap_pipeline import (
        CameraCalibration,
        process_session_payload,
        synchronize_streams,
        triangulate_point_dlt,
    )
except ImportError:
    from opencap_pipeline import (  # type: ignore
        CameraCalibration,
        process_session_payload,
        synchronize_streams,
        triangulate_point_dlt,
    )


def handle_multiview_triangulation(payload: Dict[str, Any]) -> Dict[str, Any]:
    cameras_raw: List[Dict[str, Any]] = payload.get("cameras", [])
    observations_raw: List[List[float]] = payload.get("keypoints2d", [])
    if len(cameras_raw) < 2:
        raise ValueError("At least 2 calibrated cameras are required for DLT triangulation.")

    proj_matrices = []
    for cam in cameras_raw:
        cal = CameraCalibration(
            camera_id=str(cam.get("cameraId", "cam")),
            intrinsic_matrix=np.asarray(cam["K"], dtype=np.float64),
            rotation_matrix=np.asarray(cam["R"], dtype=np.float64),
            translation_vec=np.asarray(cam["t"], dtype=np.float64),
        )
        proj_matrices.append(cal.projection_matrix)

    obs_tuples = [(float(o[0]), float(o[1]), float(o[2])) for o in observations_raw]
    xyz, conf = triangulate_point_dlt(proj_matrices, obs_tuples)
    return {
        "status": "ok",
        "worldXyzMeters": [float(xyz[0]), float(xyz[1]), float(xyz[2])],
        "meanConfidence": conf,
    }


def handle_sync_request(payload: Dict[str, Any]) -> Dict[str, Any]:
    ref = payload.get("referenceVertical", [])
    tgt = payload.get("targetVertical", [])
    lag = synchronize_streams(ref, tgt, max_lag_frames=int(payload.get("maxLagFrames", 90)))
    return {"status": "ok", "estimatedLagFrames": lag}


# Mount FastAPI application if `fastapi` is installed in the Python environment
try:
    from fastapi import FastAPI, HTTPException

    app = FastAPI(
        title="KineticCap OpenCap/Pose2Sim Offline Service",
        version="2.0.0",
        description="Local privacy-first multi-camera triangulation, Butterworth filtering, and OpenSim TRC/MOT server.",
    )

    @app.get("/health")
    def health() -> Dict[str, str]:
        return {"status": "ok", "service": "kineticcap-biomechanics-backend"}

    @app.post("/api/v1/process-monocular")
    def api_process_monocular(payload: Dict[str, Any]) -> Dict[str, Any]:
        try:
            return process_session_payload(payload)
        except ValueError as exc:
            raise HTTPException(status_code=400, detail=str(exc)) from exc

    @app.post("/api/v1/triangulate-dlt")
    def api_triangulate(payload: Dict[str, Any]) -> Dict[str, Any]:
        try:
            return handle_multiview_triangulation(payload)
        except (ValueError, KeyError) as exc:
            raise HTTPException(status_code=400, detail=str(exc)) from exc

    @app.post("/api/v1/sync-streams")
    def api_sync(payload: Dict[str, Any]) -> Dict[str, Any]:
        return handle_sync_request(payload)

except ImportError:
    app = None


class StandaloneBiomechRequestHandler(BaseHTTPRequestHandler):
    def _send_cors_headers(self) -> None:
        self.send_header("Access-Control-Allow-Origin", "*")
        self.send_header("Access-Control-Allow-Methods", "GET, POST, OPTIONS")
        self.send_header("Access-Control-Allow-Headers", "Content-Type")

    def _write_json(self, code: int, body: Dict[str, Any]) -> None:
        encoded = json.dumps(body).encode("utf-8")
        self.send_response(code)
        self._send_cors_headers()
        self.send_header("Content-Type", "application/json; charset=utf-8")
        self.send_header("Content-Length", str(len(encoded)))
        self.end_headers()
        self.wfile.write(encoded)

    def do_OPTIONS(self) -> None:  # noqa: N802
        self.send_response(204)
        self._send_cors_headers()
        self.end_headers()

    def do_GET(self) -> None:  # noqa: N802
        route = urlsplit(self.path).path
        if route == "/health":
            self._write_json(200, {"status": "ok", "service": "kineticcap-standalone-backend"})
        else:
            self._write_json(404, {"error": f"Unknown route {route}"})

    def do_POST(self) -> None:  # noqa: N802
        route = urlsplit(self.path).path
        length = int(self.headers.get("Content-Length", "0"))
        raw = self.rfile.read(length) if length > 0 else b"{}"
        try:
            payload = json.loads(raw.decode("utf-8"))
            if route == "/api/v1/process-monocular":
                self._write_json(200, process_session_payload(payload))
            elif route == "/api/v1/triangulate-dlt":
                self._write_json(200, handle_multiview_triangulation(payload))
            elif route == "/api/v1/sync-streams":
                self._write_json(200, handle_sync_request(payload))
            else:
                self._write_json(404, {"error": f"Unknown route {route}"})
        except Exception as exc:  # noqa: BLE001
            self._write_json(400, {"status": "error", "detail": str(exc)})

    def log_message(self, format: str, *args: Any) -> None:  # noqa: A002
        return


def run_standalone_server(host: str = "127.0.0.1", port: int = 8000) -> None:
    httpd = ThreadingHTTPServer((host, port), StandaloneBiomechRequestHandler)
    print(f"KineticCap offline biomechanics backend listening on http://{host}:{port}")
    httpd.serve_forever()


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description="Run KineticCap offline biomechanics server")
    parser.add_argument("--host", default="127.0.0.1")
    parser.add_argument("--port", type=int, default=8000)
    args = parser.parse_args()
    run_standalone_server(args.host, args.port)
