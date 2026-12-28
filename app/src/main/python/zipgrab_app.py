"""ZipGrab Android backend: paste links, get one zip."""
import json
import os
import shutil
import tempfile
import threading
import time
import zipfile
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
import yt_dlp

PHONE = Path.home() / "storage" / "downloads"
OUT = PHONE if PHONE.exists() else Path.home() / "Downloads"
BRIDGE = None
SERVER_PORT = 8000
_SERVER = None
_SERVER_LOCK = threading.Lock()
_STATE_LOCK = threading.Lock()
_LAST_NOTIF_AT = 0.0

state = {
    "busy": False,
    "simple": "Paste links to start",
    "live": "Idle",
    "log": [],
    "pct": 0,
    "saved": False,
    "concurrent_fragments": 4,
}


def log(msg):
    with _STATE_LOCK:
        state["log"] = (state["log"] + [str(msg)])[-200:]


class Logger:
    debug = info = warning = error = staticmethod(log)


def _notify_progress(text, force=False):
    global _LAST_NOTIF_AT
    if BRIDGE is None:
        return
    now = time.monotonic()
    if force or (now - _LAST_NOTIF_AT) >= 0.8:
        _LAST_NOTIF_AT = now
        try:
            BRIDGE.updateProgress(text)
        except Exception:
            pass


def _normalize_fragments(value):
    try:
        n = int(value)
    except (TypeError, ValueError):
        return 4
    return n if n in (2, 4, 8, 16) else max(1, min(32, n))


def configure(bridge=None):
    global BRIDGE, OUT
    BRIDGE = bridge
    if bridge is not None:
        tmp_dir = str(bridge.getTempDir())
        cache_dir = str(bridge.getCacheDir())
        staging_dir = str(bridge.getStagingDir())
        os.environ["TMPDIR"] = tmp_dir
        os.environ["XDG_CACHE_HOME"] = cache_dir
        tempfile.tempdir = tmp_dir
        OUT = Path(staging_dir)


def get_state_json():
    with _STATE_LOCK:
        return json.dumps(state)


def download(urls, concurrent_fragments=4):
    failed = 0
    cf = _normalize_fragments(concurrent_fragments)
    try:
        log(f"Starting download of {len(urls)} link(s) with --concurrent-fragments {cf}")
        with tempfile.TemporaryDirectory() as tmp:
            for i, url in enumerate(urls, 1):
                start = time.time()

                def hook(d, i=i, start=start):
                    if d["status"] != "downloading":
                        return
                    total = d.get("total_bytes") or d.get("total_bytes_estimate") or 0
                    frac = d.get("downloaded_bytes", 0) / total if total else 0
                    eta = d.get("eta")
                    eta = f"{int(eta // 60)}m {int(eta % 60)}s" if eta is not None else "?"
                    length = (d.get("info_dict") or {}).get("duration") or 0
                    x = frac * length / max(time.time() - start, 1)
                    speed = f"x{x:.1f}" if x else "?"
                    mb = (d.get("speed") or 0) / 1e6
                    pct = min(100, int(frac * 100))
                    simple = f"Downloading video {i} of {len(urls)}, ETA {eta}, speed {speed}"
                    live = f"{speed} download ({mb:.1f} MB/s), ETA {eta}"
                    with _STATE_LOCK:
                        state["pct"] = pct
                        state["simple"] = simple
                        state["live"] = live
                    _notify_progress(simple)

                opts = {
                    "outtmpl": f"{tmp}/{i:02d} - %(title).80s.%(ext)s",
                    "format": "bv*+ba/b" if shutil.which("ffmpeg") else "b",
                    "concurrent_fragment_downloads": cf,
                    "noplaylist": True,
                    "progress_hooks": [hook],
                    "logger": Logger(),
                }
                try:
                    msg = f"Getting video {i} of {len(urls)}"
                    with _STATE_LOCK:
                        state["simple"] = msg
                    _notify_progress(msg, force=True)
                    with yt_dlp.YoutubeDL(opts) as y:
                        y.download([url])
                except Exception as e:
                    failed += 1
                    log(f"Failed: {url}: {e}")

            files = [f for f in Path(tmp).iterdir() if f.is_file() and f.suffix not in (".part", ".ytdl")]
            if not files:
                with _STATE_LOCK:
                    state["simple"] = "Nothing downloaded. Open the console to see why."
                return
            with _STATE_LOCK:
                state["simple"] = "Zipping"
            _notify_progress("Zipping archive…", force=True)
            OUT.mkdir(parents=True, exist_ok=True)
            path = OUT / f"zipgrab-{int(time.time())}.zip"
            with zipfile.ZipFile(path, "w", zipfile.ZIP_STORED) as z:
                for f in files:
                    z.write(f, f.name)
            saved_display = str(path)
            if BRIDGE is not None:
                saved_display = str(BRIDGE.saveToDownloads(str(path), path.name))
            with _STATE_LOCK:
                state["simple"] = f"Saved to {saved_display}" + (f" ({failed} failed)" if failed else "")
                state["pct"] = 100
                state["saved"] = True
    except Exception as e:
        with _STATE_LOCK:
            state["simple"] = "Something broke. Open the console."
        log(e)
    finally:
        with _STATE_LOCK:
            state["live"] = "Idle"
            state["busy"] = False
        if BRIDGE is not None:
            try:
                BRIDGE.setDownloadBusy(False, "Idle")
            except Exception:
                pass


def start_download_json(urls_json, concurrent_fragments=4):
    try:
        raw = json.loads(urls_json)
    except Exception:
        return "Invalid link input."
    if not isinstance(raw, list):
        return "Invalid link input."
    urls = [x for x in raw if isinstance(x, str) and x.startswith(("https://", "http://"))]
    cf = _normalize_fragments(concurrent_fragments)
    with _STATE_LOCK:
        if not urls or state["busy"]:
            return "Paste at least one link, or wait for the current zip."
        state.update(
            busy=True,
            pct=0,
            log=[],
            simple="Starting",
            saved=False,
            concurrent_fragments=cf,
        )
    if BRIDGE is not None:
        try:
            BRIDGE.setDownloadBusy(True, "Starting…")
        except Exception:
            pass
    threading.Thread(target=download, args=(urls, cf), daemon=True).start()
    return ""


class App(BaseHTTPRequestHandler):
    def send(self, body, kind="text/plain", code=200):
        data = body.encode("utf-8")
        self.send_response(code)
        self.send_header("Content-Type", kind + "; charset=utf-8")
        self.send_header("Content-Length", str(len(data)))
        self.end_headers()
        self.wfile.write(data)

    def local(self):
        return self.headers.get("Host") in (f"127.0.0.1:{SERVER_PORT}", f"localhost:{SERVER_PORT}")

    def do_GET(self):
        if not self.local():
            return self.send("Forbidden", code=403)
        if self.path == "/status":
            return self.send(get_state_json(), "application/json")
        self.send("ZipGrab API running", "text/plain")

    def do_POST(self):
        ctype = (self.headers.get("Content-Type") or "").split(";")[0].strip().lower()
        if not self.local() or ctype != "application/json":
            return self.send("Forbidden", code=403)
        length = int(self.headers.get("Content-Length") or 0)
        payload = json.loads(self.rfile.read(length))
        if isinstance(payload, dict):
            urls = payload.get("urls", [])
            cf = payload.get("concurrent_fragments", 4)
        else:
            urls = payload
            cf = 4
        err = start_download_json(json.dumps(urls), cf)
        if err:
            return self.send(err, code=400)
        self.send("ok")

    def log_message(self, *args):
        pass


class ReuseThreadingHTTPServer(ThreadingHTTPServer):
    allow_reuse_address = True
    daemon_threads = True


def start_server(bridge=None):
    global SERVER_PORT, _SERVER
    with _SERVER_LOCK:
        if _SERVER is not None:
            return SERVER_PORT
        configure(bridge)
        try:
            _SERVER = ReuseThreadingHTTPServer(("127.0.0.1", 8000), App)
        except OSError:
            _SERVER = ReuseThreadingHTTPServer(("127.0.0.1", 0), App)
        SERVER_PORT = _SERVER.server_address[1]
        t = threading.Thread(target=_SERVER.serve_forever, name="ZipGrab-HTTP", daemon=True)
        t.start()
        return SERVER_PORT
