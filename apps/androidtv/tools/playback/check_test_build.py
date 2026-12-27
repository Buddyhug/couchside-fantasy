"""Offline inspection of a locally built Shield Test APK and its Android 9–11 install profile."""
import argparse
import os
from pathlib import Path
import re
import struct
import subprocess
import sys
import zipfile
import zlib

PACKAGE = 'com.buddyhug.couchside.benchmark'


def require(condition, message):
    if not condition:
        raise ValueError(message)


def check_identity(badging, manifest, *, allow_legacy=False):
    require("package: name='" + PACKAGE + "'" in badging and 'package="' + PACKAGE + '"' in manifest,
            'Expected the separate benchmark package.')
    labels = {"Couchside Labs IPTV"}
    if allow_legacy:
        labels.update(("Couchside 2.0 Test", "Couchside Labs"))
    require(any(f"application-label:'{label}'" in badging for label in labels) and
            "leanback-launchable-activity: name='com.buddyhug.couchside.MainActivity'" in badging,
            'Unexpected development app label or Android TV launcher.')
    require('E: profileable' in manifest, 'Expected an optimized, profileable build.')
    forbidden = ('android:sharedUserId', 'android:debuggable', 'android:testOnly', 'KaraokeHandoverProvider',
                 'permission.WRITE_EPG_DATA', 'com.buddyhug.couchside.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION')
    if not allow_legacy:
        forbidden += ('FloatingIslandService', 'permission.SYSTEM_ALERT_WINDOW', 'permission.RECORD_AUDIO',
                      'permission.FOREGROUND_SERVICE')
    require(not any(text in manifest for text in forbidden), 'Unexpected shared or development-only manifest entry.')
    authorities = re.findall(r'android:authorities(?:\([^)]*\))?="([^"]+)"', manifest)
    require(authorities == [PACKAGE + '.androidx-startup'], 'Check Test content provider isolation.')


def check_player(dex):
    """Check the optimized artifact, including accidentally retained connected entry points."""
    for marker in (b'Playback Diagnostics', b'playback-baseline.json', b'Record Playback'):
        require(marker in dex, 'Missing IPTV measurement controls.')
    for marker in (b'bridge.bin', b'couchside.bridge', b'Bridge & Pairing', b'Set up fantasy', b'Test Bridge Connection', b'Tune NFL RedZone',
                   b'Pair This TV', b'Add Karaoke Page', b'/device/espn', b'/device/sleeper'):
        require(marker not in dex, 'Connected feature retained in the standalone APK: ' + marker.decode('ascii'))


def check_profile(apk_path, dm_path):
    require(apk_path.stem == dm_path.stem, 'The APK and install profile need matching base names.')
    with zipfile.ZipFile(apk_path) as apk, zipfile.ZipFile(dm_path) as profile:
        require(apk.testzip() is None and profile.testzip() is None, 'Corrupt APK or install profile.')
        dexes = [name for name in apk.namelist() if re.fullmatch(r'classes[0-9]*\.dex', name)]
        require(dexes == ['classes.dex'], 'Review the install profile check for a changed DEX layout.')
        raw = profile.read('primary.prof')
        # ART profile 010 starts with a compressed block and a single DEX header on this build.
        require(raw[:9] == b'pro\x00010\x00\x01', 'Use the single-DEX profile for Android API 28–30.')
        size, packed = struct.unpack_from('<II', raw, 9)
        body = zlib.decompress(raw[17:])
        require((size, packed) == (len(body), len(raw) - 17), 'Bad profile length.')
        length, classes, hot, crc, methods = struct.unpack_from('<HHIII', body)
        with apk.open('classes.dex') as dex:
            actual_methods = struct.unpack_from('<I', dex.read(92), 88)[0]
        require(body[16:16+length] == b'classes.dex' and classes and hot and
                crc == apk.getinfo('classes.dex').CRC and methods == actual_methods,
                'Profile belongs to a different APK or contains no compiled methods.')


def inspect(tools, apk, dm, previous=None):
    def run(tool, *args):
        suffix = ('.bat' if tool == 'apksigner' else '.exe') if os.name == 'nt' else ''
        return subprocess.check_output([str(tools / (tool + suffix)), *args],
                                       stderr=subprocess.DEVNULL, text=True)

    def certificate(path):
        result = run('apksigner', 'verify', '--print-certs', path)
        signers = re.findall(r'^(?:Signer #\d+|V[1-4] Signer:) certificate SHA-256 digest: ([a-fA-F0-9]{64})$', result, re.M)
        require(len(signers) == 1, 'Expected one verified signing certificate.')
        return signers[0].lower()

    def check_apk(path, *, allow_legacy=False):
        check_identity(run('aapt2', 'dump', 'badging', path),
                       run('aapt2', 'dump', 'xmltree', path, '--file', 'AndroidManifest.xml'),
                       allow_legacy=allow_legacy)
        return certificate(path)

    signer = check_apk(apk)
    if previous:
        require(check_apk(previous, allow_legacy=True) == signer, 'Signing certificate changed. Preserve the installed copy.')
    run('zipalign', '-c', '-P', '16', '4', apk)
    check_profile(apk, dm)
    with zipfile.ZipFile(apk) as archive:
        check_player(archive.read('classes.dex'))
    return signer


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('build_tools', type=Path, help='Android SDK build-tools version directory')
    parser.add_argument('apk', type=Path)
    parser.add_argument('dm', type=Path)
    parser.add_argument('--previous', type=Path, help='Known Test APK for an update signer comparison')
    args = parser.parse_args()
    try:
        cert = inspect(args.build_tools, args.apk, args.dm, args.previous)
    except ValueError as reason:
        sys.exit(str(reason))
    except (OSError, KeyError, struct.error, zlib.error, subprocess.SubprocessError, zipfile.BadZipFile):
        sys.exit('Build inspection failed. Check Android Build Tools, Java, APK and profile.')
    print('Verified', PACKAGE, 'and its install profile. Signing certificate SHA-256', cert)
    print('Previous Test signer matched.' if args.previous else 'No previous APK supplied. Update signer unchecked.')
