"""Assemble the standalone Windows runner from the immutable H kit, excluding both installers."""
import argparse
import hashlib
import json
from pathlib import Path
from zipfile import ZipFile, ZIP_DEFLATED

from suite import APK, BUILD, SOURCE
from suite.device import PKG

ROOT = Path(__file__).resolve().parent
ORIGINAL = 'b54b118ce005868f1cc37b49bae055b5d5a316eb39b814f20d6e91c62a2720e3'
LAUNCH = 'Run Couchside Benchmarks.cmd'


def add_suite(out, meta, build, apk, revision, instructions):
    """Share the runtime and media already in the archive. Pin exactly one APK per runner."""
    name = f'{build}/Couchside-Labs-IPTV-{build}.apk'
    if meta['package'] != PKG or meta['files'][name]['sha256'] != apk:
        raise ValueError('Runner and installation identity differ.')
    pins = {path[6:]: pin['sha256'] for path, pin in meta['files'].items() if path.startswith('cards/')}
    out.writestr('cards.json', json.dumps(pins, sort_keys=True))
    for module in ('fixture', 'shield_snapshot', 'compare', 'verify'):
        out.write(ROOT / (module + '.py'), module + '.py')
    out.writestr('suite/__init__.py', f'BUILD = {build!r}\nAPK = {apk!r}\nSOURCE = {revision!r}\n')
    for module in ('device', 'feeds', 'report', 'runner'):
        out.write(ROOT / 'suite' / (module + '.py'), 'suite/' + module + '.py')
    cmd = (ROOT / 'suite' / LAUNCH).read_text(encoding='ascii')
    out.writestr(LAUNCH, cmd.replace('\n', '\r\n'))
    out.writestr(instructions, (ROOT / 'suite/README.md').read_text(encoding='utf-8')
                 .replace('**', '').replace(chr(96), '').replace('\n', '\r\n').encode('utf-8-sig'))


def pack(source, destination):
    with source.open('rb') as f:
        if hashlib.file_digest(f, 'sha256').hexdigest() != ORIGINAL:
            raise ValueError('Use the original Couchside-Labs-IPTV-H.zip.')
        f.seek(0)
        with ZipFile(f) as original:
            meta = json.loads(original.read('apk-manifest.json'))
            with ZipFile(destination, 'x', ZIP_DEFLATED, compresslevel=5) as out:
                for name in original.namelist():
                    if name.startswith(('runtime/', 'cards/')):
                        out.writestr(name, original.read(name))
                add_suite(out, meta, BUILD, APK, SOURCE, 'READ ME.txt')
    with ZipFile(destination) as kit:
        if kit.testzip() or kit.read('runtime/python314._pth').splitlines() != [b'python314.zip', b'.', b'..']:
            raise ValueError('Invalid archive or Python path.')
    print('Verified suite SHA-256', hashlib.sha256(destination.read_bytes()).hexdigest())


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('kit_h', type=Path)
    parser.add_argument('output_zip', type=Path)
    args = parser.parse_args()
    pack(args.kit_h, args.output_zip)
