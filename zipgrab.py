"""ZipGrab: paste links, get one zip.
Setup:  pip install -U yt-dlp   (install ffmpeg too for best quality)
Run:    python zipgrab.py       then open http://127.0.0.1:8000
"""
import json, shutil, tempfile, threading, time, zipfile
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
import yt_dlp

PHONE = Path.home() / "storage" / "downloads"  # Termux on Android
OUT = PHONE if PHONE.exists() else Path.home() / "Downloads"
state = {"busy": False, "simple": "Paste links to start", "live": "Idle", "log": [], "pct": 0}


def log(msg):
    state["log"] = (state["log"] + [str(msg)])[-200:]


class Logger:
    debug = info = warning = error = staticmethod(log)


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
                    length = d.get("info_dict", {}).get("duration") or 0
                    x = frac * length / max(time.time() - start, 1)
                    speed = f"x{x:.1f}" if x else "?"
                    mb = (d.get("speed") or 0) / 1e6
                    state["pct"] = min(100, int(frac * 100))
                    state["simple"] = f"Downloading video {i} of {len(urls)}, ETA {eta}, speed {speed}"
                    state["live"] = f"{speed} download ({mb:.1f} MB/s), ETA {eta}"

                opts = {
                    "outtmpl": f"{tmp}/{i:02d} - %(title).80s.%(ext)s",
                    "format": "bv*+ba/b" if shutil.which("ffmpeg") else "b",
                    "concurrent_fragment_downloads": 4,
                    "noplaylist": True,
                    "progress_hooks": [hook],
                    "logger": Logger(),
                }
                try:
                    state["simple"] = f"Getting video {i} of {len(urls)}"
                    with yt_dlp.YoutubeDL(opts) as y:
                        y.download([url])
                except Exception as e:
                    failed += 1
                    log(f"Failed: {url}: {e}")

            files = [f for f in Path(tmp).iterdir() if f.suffix not in (".part", ".ytdl")]
            if not files:
                state["simple"] = "Nothing downloaded. Open the console to see why."
                return
            state["simple"] = "Zipping"
            OUT.mkdir(exist_ok=True)
            path = OUT / f"zipgrab-{int(time.time())}.zip"
            with zipfile.ZipFile(path, "w", zipfile.ZIP_STORED) as z:
                for f in files:
                    z.write(f, f.name)
            state["simple"] = f"Saved to {path}" + (f" ({failed} failed)" if failed else "")
            state["pct"] = 100
    except Exception as e:
        state["simple"] = "Something broke. Open the console."
        log(e)
    finally:
        state["live"] = "Idle"
        state["busy"] = False


PAGE = """<!doctype html><meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1"><title>ZipGrab</title>
<style>
body{font:16px system-ui;background:#17233f;color:#f2f5ff;max-width:640px;margin:auto;padding:24px}
h1{font-size:2.4rem;margin:0 0 16px}
textarea{box-sizing:border-box;width:100%;height:170px;padding:12px;border:0;border-radius:6px;font:inherit}
button{background:#ffd23f;color:#17233f;border:0;border-radius:6px;padding:12px 20px;font:600 1rem system-ui;cursor:pointer}
progress{width:100%;height:14px;accent-color:#ffd23f}
#t{position:fixed;right:16px;bottom:16px}
pre{background:#000;color:#9f9;padding:12px;height:260px;overflow:auto;white-space:pre-wrap;border-radius:6px}
</style>
<h1>ZipGrab</h1>
<textarea id="u" placeholder="One video link per line"></textarea>
<p><button id="go">Download zip</button></p>
<p id="s" role="status"></p><progress id="p" max="100" value="0"></progress>
<pre id="c" hidden></pre>
<button id="t" aria-label="Show console">&gt;_</button>
<script>
go.onclick = async () => {
  const r = await fetch('/start', {method:'POST', headers:{'Content-Type':'application/json'},
    body: JSON.stringify(u.value.split(/\\s+/).filter(Boolean))});
  if (!r.ok) alert(await r.text());
};
t.onclick = () => c.hidden = !c.hidden;
setInterval(async () => {
  const d = await (await fetch('/status')).json();
  s.textContent = d.simple; p.value = d.pct; go.disabled = d.busy;
  c.textContent = 'Live status: ' + d.live + '\\n\\n' + d.log.join('\\n');
}, 700);
</script>"""


class App(BaseHTTPRequestHandler):
    def send(self, body, kind="text/plain", code=200):
        self.send_response(code)
        self.send_header("Content-Type", kind + "; charset=utf-8")
        self.end_headers()
        self.wfile.write(body.encode())

    def local(self):
        return self.headers.get("Host") in ("127.0.0.1:8000", "localhost:8000")

    def do_GET(self):
        if not self.local():
            return self.send("Forbidden", code=403)
        if self.path == "/status":
            return self.send(json.dumps(state), "application/json")
        self.send(PAGE, "text/html")

    def do_POST(self):
        if not self.local() or self.headers.get("Content-Type") != "application/json":
            return self.send("Forbidden", code=403)
        urls = json.loads(self.rfile.read(int(self.headers["Content-Length"])))
        urls = [x for x in urls if x.startswith(("https://", "http://"))]
        if not urls or state["busy"]:
            return self.send("Paste at least one link, or wait for the current zip.", code=400)
        state.update(busy=True, pct=0, log=[], simple="Starting")
        threading.Thread(target=download, args=(urls,), daemon=True).start()
        self.send("ok")

    def log_message(self, *args):
        pass


print("Open http://127.0.0.1:8000")
ThreadingHTTPServer(("127.0.0.1", 8000), App).serve_forever()
