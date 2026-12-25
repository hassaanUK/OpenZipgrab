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


def download(urls):
    failed = 0
    try:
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
                    "concurrent_fragment_downloads": 4,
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


PAGE = """<!doctype html><meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1"><title>ZipGrab</title>
<style>
body{font:16px system-ui;background:#17233f;color:#f2f5ff;max-width:640px;margin:auto;padding:24px 24px 80px}
h1{font-size:2.4rem;margin:0 0 16px}
textarea{box-sizing:border-box;width:100%;height:170px;padding:12px;border:0;border-radius:6px;font:inherit;background:#fff;color:#111}
button{background:#ffd23f;color:#17233f;border:0;border-radius:6px;padding:12px 20px;font:600 1rem system-ui;cursor:pointer;-webkit-tap-highlight-color:transparent}
button:disabled{opacity:.55;cursor:default}
button.sec{background:#29395f;color:#f2f5ff;margin-left:8px}
progress{width:100%;height:14px;accent-color:#ffd23f}
#t{position:fixed;right:16px;bottom:16px}
pre{background:#000;color:#9f9;padding:12px;height:260px;overflow:auto;white-space:pre-wrap;border-radius:6px}
</style>
<h1>ZipGrab</h1>
<textarea id="u" placeholder="One video link per line"></textarea>
<p><button id="go">Download zip</button><button id="sh" class="sec" hidden>Share zip</button></p>
<p id="s" role="status"></p><progress id="p" max="100" value="0"></progress>
<pre id="c" hidden></pre>
<button id="t" aria-label="Show console">&gt;_</button>
<script>
go.onclick = async () => {
  const r = await fetch('/start', {method:'POST', headers:{'Content-Type':'application/json'},
    body: JSON.stringify(u.value.split(/\\s+/).filter(Boolean))});
  if (!r.ok) alert(await r.text());
};
sh.onclick = () => { if (window.AndroidZipGrab) window.AndroidZipGrab.shareLastZip(); };
t.onclick = () => c.hidden = !c.hidden;
async function poll() {
  try {
    const d = await (await fetch('/status')).json();
    s.textContent = d.simple; p.value = d.pct; go.disabled = d.busy;
    sh.hidden = !(d.saved && !d.busy && window.AndroidZipGrab);
    c.textContent = 'Live status: ' + d.live + '\\n\\n' + d.log.join('\\n');
  } catch (e) {}
}
poll();
setInterval(poll, 700);
</script>"""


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
            with _STATE_LOCK:
                payload = json.dumps(state)
            return self.send(payload, "application/json")
        self.send(PAGE, "text/html")

    def do_POST(self):
        ctype = (self.headers.get("Content-Type") or "").split(";")[0].strip().lower()
        if not self.local() or ctype != "application/json":
            return self.send("Forbidden", code=403)
        length = int(self.headers.get("Content-Length") or 0)
        urls = json.loads(self.rfile.read(length))
        urls = [x for x in urls if isinstance(x, str) and x.startswith(("https://", "http://"))]
        with _STATE_LOCK:
            if not urls or state["busy"]:
                return self.send("Paste at least one link, or wait for the current zip.", code=400)
            state.update(busy=True, pct=0, log=[], simple="Starting", saved=False)
        if BRIDGE is not None:
            try:
                BRIDGE.setDownloadBusy(True, "Starting…")
            except Exception:
                pass
        threading.Thread(target=download, args=(urls,), daemon=True).start()
        self.send("ok")

    def log_message(self, *args):
        pass


class ReuseThreadingHTTPServer(ThreadingHTTPServer):
    allow_reuse_address = True
    daemon_threads = True


def start_server(bridge=None):
    global BRIDGE, OUT, SERVER_PORT, _SERVER
    with _SERVER_LOCK:
        if _SERVER is not None:
            return SERVER_PORT

        BRIDGE = bridge
        if bridge is not None:
            tmp_dir = str(bridge.getTempDir())
            cache_dir = str(bridge.getCacheDir())
            staging_dir = str(bridge.getStagingDir())
            os.environ["TMPDIR"] = tmp_dir
            os.environ["XDG_CACHE_HOME"] = cache_dir
            tempfile.tempdir = tmp_dir
            OUT = Path(staging_dir)

        try:
            _SERVER = ReuseThreadingHTTPServer(("127.0.0.1", 8000), App)
        except OSError:
            _SERVER = ReuseThreadingHTTPServer(("127.0.0.1", 0), App)
        SERVER_PORT = _SERVER.server_address[1]

        t = threading.Thread(target=_SERVER.serve_forever, name="ZipGrab-HTTP", daemon=True)
        t.start()
        return SERVER_PORT


if __name__ == "__main__":
    p = start_server(None)
    print(f"Open http://127.0.0.1:{p}")
    while True:
        time.sleep(3600)
