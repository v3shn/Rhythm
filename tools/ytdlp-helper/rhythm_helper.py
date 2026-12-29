"""Serve full YouTube audio to Rhythm on your own network, using yt-dlp on this computer.

GET /                 identifies the helper
GET /audio/<video id> returns the requested byte range of the AAC stream
"""
import argparse
import ipaddress
import json
import re
import shutil
import socket
import threading
import time
import urllib.error
import urllib.parse
import urllib.request
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path

import yt_dlp

AUDIO_PATH = re.compile(r"/audio/([A-Za-z0-9_-]{11})")
BYTE_RANGE = re.compile(r"bytes=(\d{1,12})-(\d{1,12})")
CONTENT_RANGE = re.compile(r"bytes \d+-\d+/\d+")
MAX_RANGE = 10 * 1024 * 1024
MAX_SONGS = 200

songs = {}
locks = {}
guard = threading.Lock()


def options():
    found = {name: {} for name in ("deno", "node") if shutil.which(name)}
    return {
        # Old Android versions decode AAC but not Opus.
        "format": "bestaudio[ext=m4a][acodec^=mp4a][protocol=https]",
        "quiet": True,
        "noprogress": True,
        "noplaylist": True,
        "socket_timeout": 15,
        "cachedir": str(Path(__file__).with_name(".cache")),
        **({"js_runtimes": found} if found else {}),
    }


def resolve(video, stale=None):
    """Return the stream for a video. Pass the URL that failed as stale to look it up again."""
    with guard:
        lock = locks.setdefault(video, threading.Lock())
    with lock:
        song = songs.get(video)
        if song and song["url"] != stale and song["until"] > time.time():
            return song
        with yt_dlp.YoutubeDL(options()) as ydl:
            info = ydl.extract_info(f"https://www.youtube.com/watch?v={video}", download=False)
        url = urllib.parse.urlsplit(info["url"])
        if url.scheme != "https" or not (url.hostname or "").endswith(".googlevideo.com"):
            raise ValueError("Unexpected audio host")
        # YouTube refuses a new link until this time, usually a few seconds away.
        time.sleep(min(max((info.get("available_at") or 0) + 0.5 - time.time(), 0), 12))
        expires = int(urllib.parse.parse_qs(url.query).get("expire", ["0"])[0]) or time.time() + 3600
        song = {"url": info["url"], "headers": dict(info.get("http_headers") or {}), "until": expires - 300}
        with guard:
            songs[video] = song
            while len(songs) > MAX_SONGS:
                oldest = next(iter(songs))
                songs.pop(oldest)
                locks.pop(oldest, None)
        print(f"Ready: {info.get('title')}", flush=True)
        return song


def fetch(video, start, end):
    stale = None
    while True:
        song = resolve(video, stale)
        request = urllib.request.Request(song["url"], headers={
            **song["headers"], "Accept-Encoding": "identity", "Range": f"bytes={start}-{end}"})
        try:
            return urllib.request.urlopen(request, timeout=20)
        except urllib.error.HTTPError as error:
            if error.code not in (403, 404, 410) or stale:
                raise
            error.close()
            stale = song["url"]


class Handler(BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"
    timeout = 60

    def log_message(self, *args):
        pass

    def reply(self, code, body, kind="text/plain; charset=utf-8"):
        data = body.encode()
        self.send_response(code)
        self.send_header("Content-Type", kind)
        self.send_header("Content-Length", str(len(data)))
        self.end_headers()
        self.wfile.write(data)

    def do_GET(self):
        if not ipaddress.ip_address(self.client_address[0]).is_private:
            return self.reply(403, "Local network only")
        if self.path == "/":
            print(f"Found by {self.client_address[0]}", flush=True)
            return self.reply(200, json.dumps({"service": "rhythm-helper",
                                               "ytdlp": yt_dlp.version.__version__}), "application/json")
        path = AUDIO_PATH.fullmatch(self.path)
        if not path:
            return self.reply(404, "Not found")
        wanted = BYTE_RANGE.fullmatch(self.headers.get("Range", ""))
        if not wanted:
            return self.reply(400, "A bounded byte range is required")
        start, end = int(wanted[1]), int(wanted[2])
        if not 0 <= end - start < MAX_RANGE:
            return self.reply(416, "Invalid range")
        try:
            upstream = fetch(path[1], start, end)
        except urllib.error.HTTPError as error:
            error.close()
            print(f"Failed: {path[1]}: YouTube returned HTTP {error.code}", flush=True)
            return self.reply(416 if error.code == 416 else 502, f"YouTube returned HTTP {error.code}")
        except Exception as error:  # yt-dlp raises many types. Keep serving other songs.
            print(f"Failed: {path[1]}: {error}", flush=True)
            return self.reply(502, "Could not load this song")
        with upstream:
            content_range = upstream.headers.get("Content-Range", "")
            length = upstream.headers.get("Content-Length", "")
            if upstream.status != 206 or not CONTENT_RANGE.fullmatch(content_range) or not length.isdigit():
                return self.reply(502, "Unexpected audio response")
            self.send_response(206)
            self.send_header("Content-Type", "audio/mp4")
            self.send_header("Content-Range", content_range)
            self.send_header("Content-Length", length)
            self.end_headers()
            try:
                shutil.copyfileobj(upstream, self.wfile, 64 * 1024)
            except OSError:  # Rhythm skipped or seeked, or YouTube dropped the connection.
                self.close_connection = True


def answer_searches(host, port):
    """Tell Rhythm where this helper is when it asks the whole network."""
    try:
        sock = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
        sock.bind((host, port))
    except OSError as error:
        print(f"Automatic search is limited: {error}", flush=True)
        return
    while True:
        try:
            question, sender = sock.recvfrom(64)
            if question == b"rhythm-helper?" and ipaddress.ip_address(sender[0]).is_private:
                sock.sendto(f"rhythm-helper {port}".encode(), sender)
        except OSError:  # Windows reports a closed client here. Keep listening.
            time.sleep(0.1)


class Server(ThreadingHTTPServer):
    allow_reuse_address = False  # On Windows, reuse would let two helpers share the port.


def main():
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--host", default="0.0.0.0")
    parser.add_argument("--port", type=int, default=8787)
    args = parser.parse_args()
    server = Server((args.host, args.port), Handler)
    names = [args.host]
    if args.host == "0.0.0.0":
        names = sorted({item[4][0] for item in socket.getaddrinfo(socket.gethostname(), None, socket.AF_INET)})
    print(f"Rhythm helper is running with yt-dlp {yt_dlp.version.__version__}.")
    if "js_runtimes" not in options():
        print("Install Node.js or Deno and restart. Without one, YouTube may cut songs short.")
    print("Rhythm finds it automatically on the same network. If not, enter one of these in Rhythm")
    print("under Settings > YouTube helper:")
    for name in names:
        print(f"  http://{name}:{args.port}")
    print("Keep this window open while you listen. Press Ctrl+C to stop.", flush=True)
    threading.Thread(target=answer_searches, args=(args.host, args.port), daemon=True).start()
    try:
        server.serve_forever()
    except KeyboardInterrupt:
        pass


if __name__ == "__main__":
    main()
