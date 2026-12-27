"""Loopback-only Shield playback lab. Use adb reverse, never a production account."""
import argparse
import gzip
import json
import re
import shutil
import subprocess
import tempfile
import threading
import time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from urllib.parse import parse_qs, urlsplit

FFMPEG = ["ffmpeg", "-nostdin", "-v", "error", "-threads", "1", "-filter_threads", "1"]
SEGMENTS = 8


def generate(folder):
    """Burn the feed ID and elapsed time into the picture. Audio is silent AAC."""
    for name, color in (("us", "0x103054"), ("ca", "0x574644"), ("movie", "0x144536")):
        movie = name == "movie"
        size, rate, seconds = (("640x360", 5, 1260) if movie else ("1920x1080", 25, SEGMENTS * 2))
        output = (["-movflags", "+faststart", "movie.mp4"] if movie else
                  ["-f", "segment", "-segment_time", "2", name + "%d.ts"])
        subprocess.run(FFMPEG + [
            "-f", "lavfi", "-i", f"color=c={color}:s={size}:r={rate}",
            "-f", "lavfi", "-i", "anullsrc=r=48000:cl=stereo",
            "-t", str(seconds), "-vf",
            f"drawtext=text='{name.upper()}  %{{pts\\:hms}}':fontcolor=white:fontsize=h/13:x=(w-tw)/2:y=(h-th)/2",
            "-c:v", "libx264", "-threads", "1", "-preset", "ultrafast", "-pix_fmt", "yuv420p",
            "-g", str(rate), "-sc_threshold", "0", "-c:a", "aac", "-b:a", "64k", *output,
        ], cwd=folder, check=True)
        if not movie:
            with (folder / (name + ".ts")).open("wb") as stream:
                for i in range(SEGMENTS):
                    with (folder / f"{name}{i}.ts").open("rb") as part:
                        shutil.copyfileobj(part, stream)


# Loaded only for the optional catalog pass. Keep the timed reference cards unchanged.
LAB_CHANNELS = 2000
LAB_HOURS = 24


def guide_catalog(port, channels=LAB_CHANNELS, hours=LAB_HOURS):
    start = int(time.time() // 3600 - 1) * 3600
    stamps = [time.strftime('%Y%m%d%H%M%S +0000', time.gmtime(start + n*3600)) for n in range(hours+1)]
    playlist = ['#EXTM3U']
    guide = ['<?xml version="1.0" encoding="UTF-8"?>', '<tv>']
    for index in range(1, channels+1):
        region = 'us' if index % 2 else 'ca'
        station = f'Station {index:04d} {region.upper()}'
        group = f'Guide Lab {(index-1)//100+1:02d}'
        playlist.append(f'#EXTINF:-1 tvg-id="demo.{index}" group-title="{group}",{station}')
        playlist.append(f'http://127.0.0.1:{port}/live/{region}/lab/1.m3u8?channel={index}')
        guide.append(f'<channel id="demo.{index}"><display-name>{station}</display-name></channel>')
    for index in range(1, channels+1):
        for hour in range(hours):
            guide.append(f'<programme channel="demo.{index}" start="{stamps[hour]}" stop="{stamps[hour+1]}">'
                         f'<title>Orbit {index:04d} Part {hour+1}</title>'
                         f'<desc>Generated guide for the local Shield playback test. Station {index}.</desc></programme>')
    guide.append('</tv>')
    xml = '\n'.join(guide).encode()
    return ('\n'.join(playlist)+'\n').encode(), gzip.compress(xml, compresslevel=1, mtime=0), len(xml)


class Lab(ThreadingHTTPServer):
    def __init__(self, folder, port):
        super().__init__(("127.0.0.1", port), Handler)
        self.folder = folder
        self.catalog = None
        self.started = time.monotonic()
        self.lock = threading.Lock()
        self.counts = {"ts_opens": 0, "ts_active": 0, "ts_peak": 0, "manifests": 0,
                       "segment_requests": 0, "movie_requests": 0, "denied": 0}

    def flag(self, name):
        return (self.folder / name).is_file()

    def count(self, key, delta=1):
        with self.lock:
            self.counts[key] += delta
            self.counts["ts_peak"] = max(self.counts["ts_peak"], self.counts["ts_active"])

    def blocked(self):
        return self.flag("outage")


class Handler(BaseHTTPRequestHandler):
    def log_message(self, *_):
        pass  # No request paths, account details or query strings.

    def send(self, data, content_type="application/json", status=200):
        if not isinstance(data, bytes):
            data = data.encode() if isinstance(data, str) else json.dumps(data).encode()
        self.send_response(status)
        self.send_header("Content-Type", content_type)
        self.send_header("Cache-Control", "no-store")
        self.send_header("Content-Length", str(len(data)))
        self.end_headers()
        if self.command != "HEAD":
            self.wfile.write(data)

    def do_HEAD(self):
        self.do_GET()

    def do_GET(self):
        try:
            self.dispatch()
        except (ConnectionResetError, BrokenPipeError, TimeoutError):
            pass

    def dispatch(self):
        path = urlsplit(self.path)
        query = parse_qs(path.query)
        lab = self.server
        folder = lab.folder
        busy = lab.flag("busy")
        if path.path == "/stats":
            with lab.lock:
                return self.send(dict(lab.counts))
        if lab.catalog is not None:
            if path.path == "/large.m3u":
                return self.send(lab.catalog[0], "audio/x-mpegurl")
            if path.path == "/large.xml.gz":
                return self.send(lab.catalog[1], "application/gzip")
        if path.path == "/playlist.m3u":
            base = f"http://127.0.0.1:{lab.server_port}"
            playlist = "#EXTM3U\n"
            for fmt in ("m3u8", "ts"):
                for region in ("us", "ca"):
                    playlist += (f'#EXTINF:-1 tvg-id="lab.{region}",{region.upper()} | Test {fmt}\n'
                                 f"{base}/live/{region}/lab/1.{fmt}\n")
            return self.send(playlist, "audio/x-mpegurl")
        if path.path == "/player_api.php":
            region = query.get("username", ["us"])[0]
            if region not in ("us", "ca"):
                return self.send({}, status=403)
            action = query.get("action", [""])[0]
            if not action:
                if region == "us" and lab.flag("slow-account"):
                    time.sleep(3)
                return self.send({"user_info": {"auth": 1, "status": "Active",
                    "active_cons": int(region == "us" and busy), "max_connections": 1,
                    "allowed_output_formats": ["m3u8", "ts"]}, "server_info": {"timezone": "UTC"}})
            if action in ("get_live_categories", "get_vod_categories"):
                return self.send([{"category_id": "1", "category_name": "Lab"}])
            if action == "get_live_streams":
                return self.send([{"stream_id": 1, "name": region.upper() + " | Discovery HD",
                                   "category_id": "1", "epg_channel_id": "discovery." + region}])
            if action == "get_vod_streams":
                return self.send([{"stream_id": 2, "name": "Fixture clock", "category_id": "1",
                                   "container_extension": "mp4"}])
            if action == "get_vod_info":
                return self.send({"info": {"duration_secs": 1260}, "movie_data": {"container_extension": "mp4"}})
            return self.send([])

        if lab.blocked():
            return self.send({}, status=503)
        if re.fullmatch(r"/movie/(us|ca)/lab/2\.mp4", path.path):
            lab.count("movie_requests")
            return self.movie(folder / "movie.mp4")
        segment = re.fullmatch(r"/segment/(us|ca)/(\d{1,10})\.ts", path.path)
        if segment:
            name, number = segment.groups()
            lab.count("segment_requests")
            return self.send((folder / f"{name}{int(number) % SEGMENTS}.ts").read_bytes(), "video/mp2t")
        live = re.fullmatch(r"/live/(us|ca)/lab/1\.(m3u8|ts)", path.path)
        if not live:
            return self.send({}, status=404)
        name, fmt = live.groups()
        if busy and name == "us":
            lab.count("denied")
            return self.send({}, status=403)
        if name == "us":
            if lab.flag("auth"):
                lab.count("denied")
                return self.send({}, status=401)
            if fmt == "m3u8" and lab.flag("hls404"):
                return self.send({}, status=404)
            if lab.flag("rate-limit"):
                return self.send({}, status=429)
        if fmt == "ts":
            return self.transport_stream(folder / f"{name}.ts")
        lab.count("manifests")
        first = int((time.monotonic() - lab.started) // 2)
        manifest = ("#EXTM3U\n#EXT-X-VERSION:3\n#EXT-X-TARGETDURATION:2\n"
                    f"#EXT-X-MEDIA-SEQUENCE:{first}\n#EXT-X-DISCONTINUITY-SEQUENCE:{first // SEGMENTS}\n")
        for i in range(first, first + 6):
            if i > first and i % SEGMENTS == 0:
                manifest += "#EXT-X-DISCONTINUITY\n"
            manifest += f"#EXTINF:2.000,\n/segment/{name}/{i}.ts\n"
        self.send(manifest, "application/vnd.apple.mpegurl")

    def movie(self, file):
        size = file.stat().st_size
        requested = self.headers.get("Range")
        start, end = 0, size - 1
        if requested:
            m = re.fullmatch(r"bytes=(\d+)-(\d*)", requested)
            if not m:
                return self.send({}, status=416)
            start, end = int(m[1]), min(end, int(m[2] or end))
            if start > end:
                return self.send({}, status=416)
        self.send_response(206 if requested else 200)
        self.send_header("Content-Type", "video/mp4")
        self.send_header("Accept-Ranges", "bytes")
        self.send_header("Content-Length", str(end - start + 1))
        if requested:
            self.send_header("Content-Range", f"bytes {start}-{end}/{size}")
        self.end_headers()
        if self.command == "HEAD":
            return
        with file.open("rb") as stream:
            stream.seek(start)
            while start <= end and not self.server.blocked():
                data = stream.read(min(16384, end + 1 - start))
                if not data:
                    break
                self.wfile.write(data)
                start += len(data)
                time.sleep(0.08)

    def transport_stream(self, file):
        self.send_response(200)
        self.send_header("Content-Type", "video/mp2t")
        self.end_headers()
        if self.command == "HEAD":
            return
        lab = self.server
        lab.count("ts_active")
        try:
            lab.count("ts_opens")
            with subprocess.Popen(FFMPEG + ["-re", "-stream_loop", "-1", "-i", str(file),
                                  "-c", "copy", "-muxdelay", "0", "-f", "mpegts", "pipe:1"],
                                  stdout=subprocess.PIPE, stderr=subprocess.DEVNULL) as process:
                try:
                    while not lab.blocked():
                        block = process.stdout.read(188 * 7)
                        if not block:
                            break
                        self.wfile.write(block)
                finally:
                    process.terminate()
        finally:
            lab.count("ts_active", -1)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--port", type=int, default=18787)
    parser.add_argument("--catalog", action="store_true", help="Also serve the 2,000-channel Guide Lab")
    args = parser.parse_args()
    with tempfile.TemporaryDirectory() as tmp:
        folder = Path(tmp)
        generate(folder)
        with Lab(folder, args.port) as server:
            if args.catalog:
                server.catalog = guide_catalog(server.server_port)
            print(f"Serving on loopback port {args.port}. Create or remove busy / outage files in {tmp}", flush=True)
            try:
                server.serve_forever()
            except KeyboardInterrupt:
                pass
