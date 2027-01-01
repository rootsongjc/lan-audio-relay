#!/usr/bin/env python3
"""Bench-test live HTTP and audio framing using a local synthetic sine signal."""
from contextlib import contextmanager
from http.client import HTTPConnection, RemoteDisconnected
from pathlib import Path
import subprocess
import tempfile
import time
from urllib.parse import urlsplit

ROOT = Path(__file__).resolve().parents[1]
SOURCE = ROOT / "src/local/jbl/wifiaudio"


def run(*args):
    return subprocess.run(args, check=True, stdout=subprocess.PIPE).stdout


@contextmanager
def fixture(work, mode, renderer, reference, profile="STABLE"):
    with subprocess.Popen(
        ["java", "-cp", work, "local.jbl.wifiaudio.LiveFixture", mode, renderer, reference, profile],
        stdin=subprocess.PIPE, stdout=subprocess.PIPE,
    ) as process:
        endpoint = urlsplit(process.stdout.readline().decode().strip())
        assert endpoint.hostname, "Fixture did not start"
        try:
            yield endpoint, process
        finally:
            process.stdin.close()
            assert process.wait(timeout=5) == 0


@contextmanager
def request(endpoint, method="GET", path=None, headers=None):
    http = HTTPConnection(endpoint.hostname, endpoint.port, timeout=4)
    try:
        http.request(method, path or endpoint.path, headers=headers or {})
        yield http.getresponse()
    finally:
        http.close()


def expect_rejection(endpoint, path=None):
    try:
        with request(endpoint, path=path):
            raise AssertionError("Unauthorized request reached the live body")
    except (RemoteDisconnected, ConnectionResetError):
        return


def verify(wire, demuxer):
    # Decode the bytes emitted by the endpoint, including the app's actual framing.
    pcm = subprocess.run(
        ["ffmpeg", "-v", "error", "-f", demuxer, "-i", "pipe:0", "-f", "s16le", "pipe:1"],
        input=wire, stdout=subprocess.PIPE, check=True,
    ).stdout
    assert len(pcm) > 4000 and any(pcm), f"No decoded samples for {demuxer}"


def main():
    with tempfile.TemporaryDirectory() as work:
        run("javac", "-d", work, *(str(SOURCE / f"{name}.java")
            for name in ("ClipServer", "LiveAudio", "LiveTiming", "LiveProfile", "LiveServer")), str(ROOT / "bench/LiveFixture.java"))
        for mode, mime, demuxer, seconds in (
            ("WAV", "audio/wav", "wav", "0.04"),
            ("AAC", "audio/aac", "aac", "0.35"),
        ):
            reference = str(Path(work) / mode)
            run("ffmpeg", "-v", "error", "-f", "lavfi", "-i", "sine=frequency=680:sample_rate=44100",
                "-ac", "2", "-t", seconds, "-f", "s16le" if mode == "WAV" else "adts", reference)
            for profile in ("STABLE", "LOW_LATENCY"):
                with fixture(work, mode, "127.0.0.1", reference, profile) as (endpoint, process):
                    expect_rejection(endpoint, "/wrong-token")
                    with request(endpoint, method="HEAD") as head:
                        assert head.status == 200 and head.getheader("Content-Type") == mime and head.read() == b""
                    with request(endpoint, headers={"Range": "bytes=50-"}) as seek:
                        assert seek.status == 416
                    with request(endpoint, headers={"Range": "bytes=0-"}) as live:
                        assert live.status == 200 and live.getheader("Content-Type") == mime
                        assert live.getheader("Content-Length") is None
                        assert live.getheader("Transfer-Encoding") is None
                        initial = live.read(8192)
                        assert len(initial) == 8192
                        if mode == "WAV":
                            assert initial[:4] == b"RIFF" and initial[4:8] == b"\xff" * 4
                            start = time.monotonic()
                            for _ in range(280):
                                assert len(live.read(8192)) == 8192
                            assert time.monotonic() - start > 10, "Body arrived as a batch"
                            verify(initial[:44 + (len(initial) - 44) // 4 * 4], demuxer)
                        # AAC decode needs complete frames. Read enough to validate the known initial frames.
                        else:
                            end = 0
                            while end + 7 <= len(initial):
                                size = ((initial[end+3] & 3) << 11) | (initial[end+4] << 3) | (initial[end+5] >> 5)
                                if end + size > len(initial):
                                    break
                                assert size > 7
                                end += size
                            verify(initial[:end], demuxer)
                    with request(endpoint) as reopened:
                        fresh = reopened.read(16)
                        assert fresh.startswith(b"RIFF" if mode == "WAV" else b"\xff\xf1")
                        process.stdin.write(b"x")
                        process.stdin.flush()
                        reopened.read()
                        assert process.wait(timeout=5) == 0, "Stream did not close promptly"
                print(f"{profile} {mode}: passed decode, HEAD, range probes, URL token, GET/write timing, reconnect and Stop")
        with fixture(work, "WAV", "192.0.2.1", str(Path(work) / "WAV")) as (endpoint, _):
            expect_rejection(endpoint)
        print("WAV paced for over 10 seconds on one GET; unauthorized renderer IP rejected.")


if __name__ == "__main__":
    main()
