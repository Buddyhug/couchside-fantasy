"""Package the standalone IPTV I Shield benchmarks and the original Test E return build."""
import argparse
import hashlib
import json
from pathlib import Path
import tempfile
from zipfile import ZIP_DEFLATED, ZipFile

from check_test_build import PACKAGE, check_profile, inspect, require
from pack_suite import add_suite
from suite import APK as H_DIGEST

ROOT = Path(__file__).resolve().parent
ORIGINAL = '617cc059b1e58d2eebb5b0b0fa030f9ebf90c9b9b7daddf75d3f6b3cf7678e76'
PREVIOUS = 'E/Couchside-Test-E'
LABS = 'I/Couchside-Labs-IPTV-I'
# Recognize the previous installers without shipping extra APKs.
F_APK = {'bytes': 29059666, 'sha256': '568f9505c14dc0b1c97d8bf4d49c190b60c06ed8956493e3c9bac4be9642b211'}
G_APK = {'bytes': 28470182, 'sha256': '50f776100c90eb7717ab7bf51bcf9f3cd840a3444fa6d79c472f3590d4deaa1d'}
H_APK = {'bytes': 28486566, 'sha256': H_DIGEST}
PASSES = {'1 - Playback': '', '2 - Recovery': ' --recovery', '3 - Guide Lab': ' --catalog'}


def iptv_timer():
    template = (ROOT / 'usb/kit/Shield-Timer.html').read_text(encoding='utf-8')
    before, _, rest = template.partition('<select id="mode">')
    _, end, after = rest.partition('</select>')
    require(end, 'Review the timer controls.')
    html = (before + '<select id="mode"><option value="iptv-off">I - IPTV, recording off</option>'
            '<option value="iptv-on">I - IPTV, recording on</option></select>' + after)
    return (html.replace('COUCHSIDE 2.0 TEST', 'COUCHSIDE LABS IPTV I')
            .replace('Couchside 2.0 Test', 'Couchside Labs IPTV')
            .replace('Test Home screen', 'Home screen')
            .replace('Use A, B and C in this same tab.', 'Time both I passes in this same tab.'))


def launcher(name, args):
    template = (ROOT / 'usb/labs/Install Couchside Labs.cmd').read_text(encoding='ascii')
    cmd = template.replace('Install Couchside Labs', name).replace('"labs.py"', '"guide.py"' + args)
    require('"guide.py"' in cmd, 'Review the USB launcher.')
    return cmd.replace('\n', '\r\n').encode('ascii')



def digest(path):
    with path.open('rb') as handle:
        return hashlib.file_digest(handle, 'sha256').hexdigest()


def pack(tools, old, apk, dm, destination, revision='local'):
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
        manifest['apkLabel'] = 'Couchside Labs IPTV'
        manifest['F'] = {'signingCertificateSha256': signer, 'diagnostics': True}
        manifest['G'] = {'signingCertificateSha256': signer, 'diagnostics': True, 'iptvOnly': True}
        manifest['H'] = {'signingCertificateSha256': signer, 'diagnostics': True, 'iptvOnly': True}
        manifest['I'] = {'signingCertificateSha256': signer, 'diagnostics': True, 'iptvOnly': True}
        manifest['files']['F/Couchside-Labs-F.apk'] = F_APK
        manifest['files']['G/Couchside-Labs-IPTV-G.apk'] = G_APK
        manifest['files']['H/Couchside-Labs-IPTV-H.apk'] = H_APK
        # The earlier APK hashes identify installed builds without redistributing each one.
        manifest['files'] = {name: pin for name, pin in manifest['files'].items()
                             if name.endswith('.apk') or name == PREVIOUS + '.dm' or name.startswith('cards/')}
        files = {PREVIOUS + '.apk': old_apk, PREVIOUS + '.dm': old_dm, LABS + '.apk': apk, LABS + '.dm': dm}
        for name, path in files.items():
            pin = {'bytes': path.stat().st_size, 'sha256': digest(path)}
            if name.startswith('E/'):
                require(pin == manifest['files'][name], 'Return build changed.')
            manifest['files'][name] = pin
        pinned = manifest['files'][LABS + '.apk']['sha256']
        require(not any(pin['sha256'] == pinned for name, pin in manifest['files'].items()
                        if name.endswith('.apk') and name != LABS + '.apk'), 'Use the new Build I APK.')
        package = Path(folder) / 'labs.zip'
        with ZipFile(package, 'w', ZIP_DEFLATED, compresslevel=5) as out:
            for name, path in files.items():
                out.write(path, name)
            for name in source.namelist():
                if name.startswith('runtime/'):
                    out.writestr(name, source.read(name))
            for name, pin in manifest['files'].items():
                if name.startswith('cards/'):
                    media = source.read(name)
                    require(hashlib.sha256(media).hexdigest() == pin['sha256'], 'Test media changed.')
                    out.writestr(name, media)
            add_suite(out, manifest, 'I', pinned, revision, 'BENCHMARKS.txt')
            out.writestr('Shield-Timer.html', iptv_timer())
            for name, args in PASSES.items():
                out.writestr(name + '.cmd', launcher(name, args))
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
    parser.add_argument('--revision', default='local', help='Source revision used to build the APK')
    args = parser.parse_args()
    pack(args.build_tools, args.kit_e, args.apk, args.dm, args.output_zip, args.revision)
