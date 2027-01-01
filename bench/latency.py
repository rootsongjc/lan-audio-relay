#!/usr/bin/env python3
"""Run the local stable-vs-low-latency TCP benchmark without a phone or renderer."""
from pathlib import Path
import subprocess
import tempfile

ROOT = Path(__file__).resolve().parents[1]
SOURCE = ROOT / "src/local/jbl/wifiaudio"

with tempfile.TemporaryDirectory() as work:
    subprocess.run(["javac", "-d", work, *(str(SOURCE / f"{name}.java")
        for name in ("ClipServer", "LiveAudio", "LiveProfile", "LiveTiming", "LiveServer")),
        str(ROOT / "bench/LatencyBench.java")], check=True)
    subprocess.run(["java", "-cp", work, "local.jbl.wifiaudio.LatencyBench"], check=True)
