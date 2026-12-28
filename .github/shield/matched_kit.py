"""Reproduce the published 2.1.1 Windows file set using the original signed 2.1 artifact."""
from hashlib import sha256
from pathlib import Path
import shutil
import sys
from zipfile import ZipFile

TOOLS = Path(__file__).resolve().parents[2] / 'apps/androidtv/tools/playback'
ORIGINAL = 'e9c123194edbd854317985677dca6333b39ae3a56c5c8a8465c19fabb463dcc4'
MATCHED = '10d358cca59e8cd0903a548beacdc55031488ec0fa1b449c3b01f28865abae1c'
PLAYER = 'f2d2a7f1c1596527b8916d8354436620fa217e07b330c4fc990ea737edc5fba9'


def digest(file):
    return sha256(file.read_bytes()).hexdigest()


def verify(root):
    names = sorted(p.relative_to(root).as_posix() for p in root.rglob('*') if p.is_file())
    manifest = ''.join(digest(root / n) + '  ' + n + '\n' for n in names)
    if sha256(manifest.encode('ascii')).hexdigest() != MATCHED:
        raise ValueError('File set differs from the released Windows kit')
    if digest(root / 'device/app-suite.apk') != PLAYER:
        raise ValueError('Wrong signed player')
    print('Verified all', len(names), 'matched kit files. SHA-256 of manifest', MATCHED)


def assemble(source, root):
    if digest(source) != ORIGINAL:
        raise ValueError('Expected the unchanged Suite 2.1 ZIP from run 52207852130')
    sys.path.insert(0, str(TOOLS))
    from bench2.package import launchers

    root.mkdir()
    with ZipFile(source) as z:
        z.extractall(root)
    for name in ('__init__', 'control', 'engine', 'focus', 'main', 'results'):
        path = Path('bench2', name + '.py')
        shutil.copyfile(TOOLS / path, root / path)
    for name in ('Check Shield.cmd', 'Compare TS.cmd', 'Run Couchside 2.cmd'):
        shutil.copyfile(TOOLS / 'bench2' / name, root / name)
    launchers(root)
    verify(root)


if __name__ == '__main__':
    if len(sys.argv) == 3:
        assemble(Path(sys.argv[1]), Path(sys.argv[2]))
    else:
        verify(Path(sys.argv[1]))
