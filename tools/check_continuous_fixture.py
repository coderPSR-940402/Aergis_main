"""Independently decode the actual Robolectric ZIP with FFmpeg. Run after ContinuousDiagnosticsTest."""
import json
from pathlib import Path
import subprocess
import tempfile
from zipfile import ZipFile


def check(bundle):
    with ZipFile(bundle) as archive, tempfile.TemporaryDirectory() as directory:
        assert archive.testzip() is None
        movie = archive.extract("camera.mkv", directory)
        rows = [json.loads(line) for line in archive.read("timeline.jsonl").splitlines()]
        frames = [row for row in rows if row["kind"] == "video"]
        pts = json.loads(subprocess.check_output([
            "ffprobe", "-v", "error", "-show_frames", "-show_entries", "frame=pts_time",
            "-of", "json", movie]))["frames"]
        pixels = subprocess.check_output(["ffmpeg", "-v", "error", "-i", movie, "-vsync", "0",
                                          "-pix_fmt", "gray", "-f", "rawvideo", "-"])
        assert len(pixels) == 160 * 120 * 9
        times = [round(1000 * float(p["pts_time"])) for p in pts]
        assert len(times) == len(frames) == 9
        assert all(b > a for a, b in zip(times, times[1:]))
        errors = []
        for i, frame in enumerate(frames):
            trace = {r["kind"]: r for r in rows if r.get("frameId") == frame["frameId"]}
            errors.append(abs(trace["ingress"]["ms"] - times[i]))
            assert (pixels[i * 160 * 120 + 60 * 160 + 79] > 128) == (i in (3, 4))
            assert "action_requested" not in trace
            if i == 6:
                assert "analysis" not in trace
            else:
                assert trace["inference_end"]["handsDetected"] == 0
                assert not trace["decision"]["hands"]
        assert max(errors) <= 1
        print(f"Nine frames, PTS {times} ms, max ingress error {max(errors)} ms")


if __name__ == "__main__":
    check(Path("app/build/reports/testing-tools/continuous.zip"))
