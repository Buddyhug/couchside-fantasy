"""Package a signed Labs F update and the original Test E return build for Windows."""
import argparse
import hashlib
import json
from pathlib import Path
import tempfile
from zipfile import ZIP_DEFLATED, ZipFile

from check_test_build import PACKAGE, check_profile, inspect, require

ROOT = Path(__file__).resolve().parent
ORIGINAL = '617cc059b1e58d2eebb5b0b0fa030f9ebf90c9b9b7daddf75d3f6b3cf7678e76'
PREVIOUS = 'E/Couchside-Test-E'
LABS = 'F/Couchside-Labs-F'


def digest(path):
    with path.open('rb') as handle:
        return hashlib.file_digest(handle, 'sha256').hexdigest()


def pack(tools, old, apk, dm, destination):
    require(digest(old) == ORIGINAL, 'Use the original Build E USB archive.')
    require(not destination.exists(), 'Choose a new output file.')
    manifest = json.loads((ROOT / 'usb/kit/apk-manifest.json').read_text(encoding='utf-8'))
    require(manifest['package'] == PACKAGE, 'Check the benchmark manifest.')
    with tempfile.TemporaryDirectory(dir=destination.parent) as folder, ZipFile(old) as source:
        require(json.loads(source.read('apk-manifest.json')) == manifest, 'Original build pins changed.')
        old_apk = Path(source.extract(PREVIOUS + '.apk', folder))
        old_dm = Path(source.extract(PREVIOUS + '.dm', folder))
        check_profile(old_apk, old_dm)
        signer = inspect(tools, apk, dm, previous=old_apk)
        require(signer == manifest['E']['signingCertificateSha256'], 'Unexpected signing certificate.')
        manifest['apkLabel'] = 'Couchside Labs'
        manifest['F'] = {'signingCertificateSha256': signer, 'diagnostics': True}
        # The earlier APK hashes identify installed builds without redistributing each one.
        manifest['files'] = {name: pin for name, pin in manifest['files'].items()
                             if name.endswith('.apk') or name == PREVIOUS + '.dm'}
        files = {PREVIOUS + '.apk': old_apk, PREVIOUS + '.dm': old_dm, LABS + '.apk': apk, LABS + '.dm': dm}
        for name, path in files.items():
            pin = {'bytes': path.stat().st_size, 'sha256': digest(path)}
            if name.startswith('E/'):
                require(pin == manifest['files'][name], 'Return build changed.')
            manifest['files'][name] = pin
        package = Path(folder) / 'labs.zip'
        with ZipFile(package, 'w', ZIP_DEFLATED, compresslevel=5) as out:
            for name, path in files.items():
                out.write(path, name)
            for name in source.namelist():
                if name.startswith('runtime/'):
                    out.writestr(name, source.read(name))
            for name in ('Install Couchside Labs.cmd', 'Restore Test E.cmd', 'labs.py', 'READ ME.txt'):
                out.write(ROOT / 'usb/labs' / name, name)
            out.write(ROOT / 'usb/kit/guide.py', 'guide.py')
            for name in ('fixture.py', 'shield_snapshot.py', 'verify.py'):
                out.write(ROOT / name, 'lab/' + name)
            out.writestr('apk-manifest.json', json.dumps(manifest, sort_keys=True, indent=2))
        with ZipFile(package) as result:
            require(result.testzip() is None, 'Installer archive verification failed.')
            for name in files:
                require(hashlib.sha256(result.read(name)).hexdigest() == manifest['files'][name]['sha256'],
                        'Packaged APK or installation profile changed.')
        package.rename(destination)
    print('Verified Couchside Labs installer SHA-256', digest(destination))


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    for name in ('build_tools', 'kit_e', 'apk', 'dm', 'output_zip'):
        parser.add_argument(name, type=Path)
    args = parser.parse_args()
    pack(args.build_tools, args.kit_e, args.apk, args.dm, args.output_zip)
