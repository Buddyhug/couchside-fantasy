"""Serve only local test cards. Track transport observations separately from player events."""
from collections import deque
import contextlib
import hashlib
import json
import re
import threading
import time
from urllib.parse import urlsplit, parse_qs

import fixture
from .device import Stop

BASE = 'http://127.0.0.1:18787'
CHANNELS = {'a': 'A Blue HLS', 'b': 'B Brown HLS', 'c': 'C Blue TS', 'd': 'D Brown TS'}
DENIAL = {'unauthorized': 401, 'throttled': 429, 'outage': 503}


def check_cards(root):
    pins = json.loads((root / 'cards.json').read_text(encoding='ascii'))
    required = {f'{zone}{index}.ts' for zone in ('us', 'ca') for index in ['', *range(fixture.SEGMENTS)]}
    required.add('movie.mp4')
    if set(pins) != required or any(
            hashlib.sha256((root / 'cards' / key).read_bytes()).hexdigest() != pins[key] for key in required):
        raise Stop('Test media missing or damaged. Extract the entire suite into a new folder.')


def playlist(port):
    lines = ['#EXTM3U']
    for key, label in CHANNELS.items():
        ext = 'm3u8' if key in 'ab' else 'ts'
        lines += [f'#EXTINF:-1 tvg-id="bench.{key}" group-title="Bench H",{label}',
                  f'http://127.0.0.1:{port}/bench/{key}.{ext}']
    return ('\n'.join(lines) + '\n').encode('ascii')


class Server(fixture.Lab):
    def __init__(self, folder, port=18787):
        super().__init__(folder, port)
        self.RequestHandlerClass = Handler
        self.recent = deque(maxlen=1024)
        self.counts.update(tsAborted10053=0, tsAborted10053Under3s=0)
        self.fault = ''
        self.opening_fault = ''
        self.closing = threading.Event()
        self.ts = {k: (folder / (k + '.ts')).read_bytes() for k in ('us', 'ca')}

    def flag(self, name):
        return bool(name and self.fault == name)

    def mark(self, channel, kind):
        with self.lock:
            self.recent.append((time.monotonic(), channel, kind))

    def after(self, at, channel, kind):
        with self.lock:
            return [t for t, key, typ in self.recent if t >= at and key == channel and typ == kind]

    def active(self):
        with self.lock:
            last = next(((t, key) for t, key, typ in reversed(self.recent) if typ == 'request'), None)
        return last[1] if last and time.monotonic() - last[0] <= 12 else None

    def counts_copy(self):
        with self.lock:
            return dict(self.counts)


class Handler(fixture.Handler):
    def dispatch(self):
        url = urlsplit(self.path)
        lab = self.server
        if url.path == '/bench.m3u':
            return self.send(playlist(lab.server_port), 'audio/x-mpegurl')
        match = re.fullmatch(r'/bench/([ab])\.m3u8|/bench/([cd])\.ts', url.path)
        if match:
            key = match[1] or match[2]
            zone = 'us' if key in 'ac' else 'ca'
            lab.mark(key, 'request')
            fault = lab.opening_fault
            if key == 'b' and fault:
                lab.mark(key, fault)
                if fault in DENIAL:
                    lab.count('denied')
                    return self.send({}, status=DENIAL[fault])
                if fault == 'delay':
                    lab.closing.wait(3)
            if key in 'cd':
                return self.stream_card(zone, key)
            self.path = '/live/' + zone + '/lab/1.m3u8'
        elif re.fullmatch(r'/live/(us|ca)/lab/1\.(m3u8|ts)', url.path):
            # Never confuse the ordinary H lab or the guide with the four-channel test.
            station = parse_qs(url.query).get('channel')
            label = 'guide' if station == ['1'] and '/us/' in url.path else 'other'
            lab.mark(label, 'request')
            if url.path.endswith('.ts'):
                if lab.flag('outage') or ('/us/' in url.path and lab.flag('busy')):
                    return self.send({}, status=503 if lab.flag('outage') else 403)
                return self.stream_card('us' if '/us/' in url.path else 'ca', label)
        elif url.path.startswith('/movie/'):
            lab.mark('movie', 'request')
        elif url.path == '/player_api.php' and 'action' not in parse_qs(url.query):
            if parse_qs(url.query).get('username') == ['us']:
                lab.mark('account', 'check')
        super().dispatch()

    def send(self, data, content_type='application/json', status=200):
        super().send(data, content_type, status)
        if self.command == 'GET' and status == 200:
            segment = re.fullmatch(r'/segment/(us|ca)/[0-9]+\.ts', urlsplit(self.path).path)
            if segment:
                self.server.mark('a' if segment[1] == 'us' else 'b', 'media')

    def stream_card(self, zone, key):
        # Keep the original 16-second TS timestamps. These short clips are only used for
        # six-second switches. Avoid a second decoder or a per-tune FFmpeg process on the PC.
        lab = self.server
        self.send_response(200)
        self.send_header('Content-Type', 'video/mp2t')
        self.send_header('Cache-Control', 'no-store')
        self.end_headers()
        if self.command == 'HEAD':
            return
        data = lab.ts[zone]
        block = 188 * 128
        lab.count('ts_active')
        lab.count('ts_opens')
        try:
            start = time.monotonic()
            for pos in range(0, len(data), block):
                due = start + 16 * pos / len(data)
                if lab.closing.wait(max(0, due - time.monotonic())) or lab.flag('outage'):
                    break
                try:
                    self.wfile.write(data[pos:pos + block])
                except ConnectionAbortedError as exc:
                    # Only mid-response 10053s on the two 16-second switch cards.
                    # First writes, other paths and unexpected socket failures stay visible.
                    if pos == 0 or key not in ('c', 'd') or getattr(exc, 'winerror', None) != 10053:
                        raise
                    with lab.lock:
                        lab.counts['tsAborted10053'] += 1
                        if time.monotonic() - start < 3:
                            lab.counts['tsAborted10053Under3s'] += 1
                        first = lab.counts['tsAborted10053'] == 1
                    if first:
                        print('  Windows closed a TS response mid-stream (10053). Counting repeats in Results.'
                              ' The player and media checks are still running.', flush=True)
                    return
                if pos == 0:
                    lab.mark(key, 'media')
                lab.mark(key, 'chunk')
        finally:
            lab.count('ts_active', -1)


@contextlib.contextmanager
def serve(folder, port=18787):
    try:
        server = Server(folder, port)
    except OSError:
        raise Stop('Local feed unavailable. Check the extracted cards and close other programs using port 18787.') from None
    with server:
        thread = threading.Thread(target=server.serve_forever, daemon=True)
        thread.start()
        try:
            yield server
        finally:
            server.fault = server.opening_fault = ''
            server.closing.set()
            server.shutdown()
            thread.join()
