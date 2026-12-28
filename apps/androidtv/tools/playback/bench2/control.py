"""Suite-only ADB adapter. Fixed component, fixed verbs, no global input outside the Remote pass."""
import base64
import hashlib
import json
from pathlib import Path
import re
import secrets
import time
import zlib

from suite.device import Shield, Stop
import verify
from .focus import Foreground

PACKAGE = 'com.buddyhug.couchside.suite21'
ACTIVITY = PACKAGE + '/com.buddyhug.couchside.SuiteActivity'
RECEIVER = PACKAGE + '/com.buddyhug.couchside.SuiteControl'
ERROR = {
    2: 'Session changed. Leave the USB test open on the TV.',
    4: 'Playlist setup failed. Check the USB tunnel and local feed on port 18787.',
    5: 'Channel count, order or stream address changed. Check the matched kit.',
    6: 'Guide data did not load. Retry just Guide.',
    8: 'Recording state changed. Restart this stage with a fresh capture.',
    9: 'Unexpected player, channel or guide screen. Leave the remote idle.',
    11: 'The player did not accept the step. Check focus and the player menu.',
    12: 'Live return was unavailable after search.',
    13: 'The Shield could not encode the recording. Restart this stage.',
}


def digest(path):
    with path.open('rb') as handle:
        return hashlib.file_digest(handle, 'sha256').hexdigest()


def identity(root):
    data = json.loads((root / 'build.json').read_text(encoding='ascii'))
    if not re.fullmatch('[0-9a-f]{7,40}', data['source']):
        raise Stop('Missing package revision.')
    for ext in ('apk', 'dm'):
        if digest(root / 'device' / ('app-suite.' + ext)) != data[ext]:
            raise Stop('APK or install profile changed. Extract the complete kit again.')
    return data


def unpack(response):
    """Bound both sides of the compressed, explicit ADB broadcast reply."""
    match = re.search(r'Broadcast completed: result=1,\s*data="([A-Za-z0-9+/=]{1,200000})"', response)
    if not match:
        return b''
    try:
        payload = base64.b64decode(match[1], validate=True)
        decoder = zlib.decompressobj(16 + zlib.MAX_WBITS)
        raw = decoder.decompress(payload, 2_000_001)
        if decoder.eof and not decoder.unused_data and len(raw) <= 2_000_000:
            return raw
    except (ValueError, zlib.error):
        pass
    return b''


def capture(raw, ticket, seq):
    try:
        if len(raw) > 2_000_000:
            return None
        envelope = verify.decode(raw)
        if (not isinstance(envelope, dict) or envelope.get('ticket') != ticket
                or type(envelope.get('seq')) is not int or envelope['seq'] != seq):
            return None
        doc = envelope['capture']
        verify.verify(doc)
        return doc
    except (KeyError, IndexError, ValueError, TypeError, AttributeError, RecursionError):
        return None


class Lab(Shield):
    package = PACKAGE
    component = ACTIVITY

    def prepare(self, root):
        self.root = root
        self.build = identity(root)
        self.ticket = None
        self.connect()

    def installed(self):
        path = self.shell('pm', 'path', PACKAGE, optional=True)
        if not path:
            packages = self.shell('pm', 'list', 'packages', PACKAGE)
            if not packages:
                return None
            raise Stop('Cannot identify the installed suite. No app was replaced.')
        match = re.fullmatch(r'package:(/data/app/[a-zA-Z0-9_./=+~-]+/base\.apk)', path)
        if not match or '..' in path:
            raise Stop('Unexpected APK location. No installation attempted.')
        value = self.shell('sha256sum', match[1]).split()
        return value[0] if value else 'unknown'

    def verify_build(self):
        if self.installed() != self.build['apk']:
            raise Stop('Another suite APK is installed. Use its matching kit. Never remove Labs IPTV or Couchside.')

    def connected(self):
        # connect() has already verified USB, manufacturer, model and SDK.
        if self.installed() is None:
            if identity(self.root) != self.build:
                raise Stop('Kit changed during setup.')
            print('Installing the separate suite and Android optimization profile...', flush=True)
            files = [str(self.root / 'device' / ('app-suite.' + ext)) for ext in ('apk', 'dm')]
            outcome = self.call('install-multiple', '-R', '--pkg', PACKAGE, *files, timeout=300)
            if 'Success' not in outcome:
                raise Stop('Android did not confirm the isolated install. Check Shield storage.')
        self.verify_build()

    def guard(self):
        if not getattr(self, 'foreground', None):
            raise Stop('No active benchmark session.')
        self.foreground.check(self.shell)

    def command(self, op, *extra, guarded=True):
        if guarded:
            self.guard()
        response = self.shell('am', 'broadcast', '--receiver-foreground', '-n', RECEIVER,
                              '--es', 'ticket', self.ticket, '--es', 'op', op, *extra)
        code = re.search(r'Broadcast completed: result=(-?\d+)', response)
        if not code:
            raise Stop('No acknowledgement from the suite activity. Check the matching app and USB authorization.')
        value = int(code[1])
        if value == 7 and op != 'end':
            self.foreground.record('app-rejected')
            raise self.foreground.failure('app-rejected')
        if value in ERROR:
            raise Stop(ERROR[value])
        if (value < 10 if op in ('state', 'frames') else value != 1):
            raise Stop('The Shield did not confirm the requested test operation.')
        return unpack(response) if op == 'save' else value

    def expect(self, code):
        if self.command('state') != code:
            raise Stop('Unexpected active channel or screen. Check the stage in Summary.txt.')

    def start(self, mode, trace):
        self.verify_build()
        self.ticket = secrets.token_hex(12)
        self.seq = 0
        self.foreground = None
        trace['apkVerified'] = True
        reply = self.shell('am', 'start', '-W', '-n', ACTIVITY, '--es', 'ticket', self.ticket, '--es', 'mode', mode)
        if re.search(r'(?im)^\s*(?:Error(?: type \d+)?[: ]|Exception|Status:\s*(?!\s*ok\b)\S)', reply):
            trace['launch'] = 'rejected'
            raise Stop('Android rejected the benchmark launch. Check the suite installation.')
        trace['launch'] = 'returned'
        self.foreground = Foreground(ACTIVITY, trace)
        print('  Checking the suite process, resumed activity and focused window (up to 15 seconds)...', flush=True)
        self.foreground.acquire(self.shell)
        print('  Confirmed', ACTIVITY, flush=True)
        deadline = time.monotonic() + (100 if mode == 'guide' else 45)
        target = 22 if mode in ('ts', 'tsref') else 20
        while time.monotonic() < deadline:
            status = self.command('state')
            if status == target:
                trace['playerConfirmed'] = True
                return
            if status != 10:
                break
            time.sleep(.6)
        raise Stop('Timed out waiting for the validated playlist and player. Check the USB tunnel.')

    def save(self):
        for _ in range(3):
            self.seq += 1
            raw = self.command('save', '--ei', 'seq', str(self.seq))
            doc = capture(raw, self.ticket, self.seq)
            if doc is not None:
                return doc
            time.sleep(.5)
        raise Stop('No fresh validated recording after three exports. Previous checkpoints retained.')

    def finish(self):
        if self.ticket:
            foreground = self.foreground
            self.foreground = None
            if foreground is None or foreground.trace.get('failure') in ('gone', 'changed', 'no-process'):
                self.ticket = None
                return
            try:
                self.command('end', guarded=False)
                time.sleep(1)
            except Stop:
                print('Could not close the suite. Use Home or wait two minutes for the idle timeout.')
            self.ticket = None
