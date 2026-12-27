"""USB-only access to an existing Labs installation. Never install, launch another app or log shell output."""
import contextlib
import ctypes
import os
from pathlib import Path
import re
import subprocess
import sys
import time

import shield_snapshot
from . import APK, BUILD

PKG = shield_snapshot.BENCHMARK_PACKAGE
ACTIVITY = PKG + '/com.buddyhug.couchside.MainActivity'
REPORT = '/sdcard/Android/data/' + PKG + '/files/playback-baseline.json'
PORT = 'tcp:18787'
KEYS = {'down': 20, 'up': 19, 'guide': 172, 'page_down': 93, 'page_up': 92, 'play': 126}


class Stop(Exception):
    """Only fixed, user-safe messages. Never put device data in the exception."""


@contextlib.contextmanager
def awake():
    # Applies to this thread only. Exiting also releases it if the window closes.
    if sys.platform != 'win32':
        yield
        return
    request = ctypes.windll.kernel32.SetThreadExecutionState
    if not request(0x80000001):
        print('Windows could not inhibit sleep. Keep this PC awake manually.')
    try:
        yield
    finally:
        request(0x80000000)


def cpu_percent(raw, package=PKG):
    match = re.search(r'^\s*(\d+(?:\.\d+)?)%\s+\d+/' + re.escape(package) + r':\s', raw, re.M)
    return float(match[1]) if match else None


def focused(activity, windows, component=ACTIVITY):
    def match(text, tag):
        lines = [s for s in text.splitlines() if re.search(tag, s)]
        return bool(lines) and all(re.search(r'(?<![\w.])' + re.escape(component) + r'(?=[\s}]|$)', s)
                                   for s in lines)
    return (match(activity, r'\b(?:mResumedActivity:|topResumedActivity=)')
            and match(windows, r'\bmCurrentFocus='))


class Shield:
    package = PKG
    component = ACTIVITY

    def __init__(self, adb):
        self.adb = str(adb)
        self.serial = None
        self.process = None

    @classmethod
    def windows(cls):
        path = Path(os.environ.get('LOCALAPPDATA', str(Path.home()))) / 'Android/Sdk/platform-tools/adb.exe'
        if not path.is_file():
            raise Stop('Missing adb.exe. Install Android SDK platform-tools in the default Android Studio location.')
        return cls(path)

    def call(self, *args, optional=False, timeout=30):
        target = ['-s', self.serial] if self.serial else ['-d']
        env = {k: v for k, v in os.environ.items() if k.upper() not in (
            'ANDROID_SERIAL', 'ADB_SERVER_SOCKET', 'ANDROID_ADB_SERVER_ADDRESS', 'ANDROID_ADB_SERVER_PORT')}
        try:
            p = subprocess.run([self.adb, *target, *args], timeout=timeout, capture_output=True, env=env)
        except (OSError, subprocess.TimeoutExpired):
            raise Stop('ADB unavailable or timed out. Check the USB data cable and approve the PC on the TV.') from None
        if p.returncode:
            if optional:
                return ''
            raise Stop('ADB command failed. Check the USB connection and TV authorization.')
        return p.stdout.decode('utf-8', errors='replace').strip()

    def shell(self, *args, **options):
        return self.call('shell', *args, **options)

    def connect(self):
        serial = self.call('get-serialno', optional=True)
        if not re.fullmatch(r'[a-zA-Z0-9._-]+', serial) or serial.lower() == 'unknown':
            raise Stop('Connect just one Shield by USB. Enable USB debugging and approve this PC on the TV.')
        self.serial = serial
        if self.call('get-state') != 'device':
            raise Stop('USB debugging is not authorized.')

        def prop(name):
            return self.shell('getprop', 'ro.' + name)

        if (prop('product.manufacturer').lower() != 'nvidia' or prop('product.device') != 'mdarcy'
                or 'shield' not in prop('product.model').lower()):
            raise Stop('This runner only targets NVIDIA Shield TV Pro (mdarcy).')
        self.sdk = prop('build.version.sdk')
        if self.sdk not in {'28', '29', '30'}:
            raise Stop('This kit targets Android 9 through 11.')
        self.connected()

    def connected(self):
        self.verify_build()

    def verify_build(self):
        path = self.shell('pm', 'path', PKG, optional=True)
        match = re.fullmatch(r'package:(/data/app/[a-zA-Z0-9_./=+~-]+/base\.apk)', path)
        if not match or '..' in path or self.shell('sha256sum', match[1], optional=True).split()[:1] != [APK]:
            raise Stop(f'Could not verify the signed Build {BUILD} APK. No install attempted. Check the Labs tile and kit.')

    @contextlib.contextmanager
    def tunnel(self):
        try:
            self.call('reverse', '--no-rebind', PORT, PORT)
        except Stop:
            raise Stop('USB tunnel unavailable. Close other lab scripts and reconnect USB. No tunnel replaced.') from None
        try:
            yield
        finally:
            try:
                self.call('reverse', '--remove', PORT)
            except Stop:
                print('Could not remove the test tunnel. Disconnect USB and turn off debugging.')

    def guard(self):
        pid = self.shell('pidof', '-s', self.package, optional=True)
        if not re.fullmatch('[1-9][0-9]*', pid) or self.process not in (None, pid):
            raise Stop('Labs stopped or restarted. No further keys will be sent.')
        self.process = pid
        if not focused(self.shell('dumpsys', 'activity', 'activities'), self.shell('dumpsys', 'window'), self.component):
            raise Stop('Labs lost focus or a dialog is open. No further keys will be sent.')

    def press(self, key):
        code = KEYS[key]
        self.guard()
        sent = time.monotonic()
        self.shell('input', 'keyevent', str(code))
        return sent

    def search_guide(self):
        # The app already handles ACTION_SEARCH on its foreground MainActivity.
        self.guard()
        self.shell('am', 'start', '-f', '0x20000000', '-n', ACTIVITY, '-a', 'android.intent.action.SEARCH',
                   '--es', 'query', "'Orbit 0001'")

    def read_report(self):
        return self.call('exec-out', 'cat', REPORT, optional=True)

    def sample(self):
        self.guard()
        info = self.shell('dumpsys', 'package', self.package)
        mem = self.shell('dumpsys', 'meminfo', self.package, optional=True)
        gfx = self.shell('dumpsys', 'gfxinfo', self.package, optional=True)
        cpu = cpu_percent(self.shell('dumpsys', 'cpuinfo', optional=True), self.package)
        self.guard()
        return dict(shield_snapshot.metrics(self.sdk, info, mem, gfx), cpu_percent=cpu)
