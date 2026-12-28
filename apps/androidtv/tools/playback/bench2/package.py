"""Create a self-contained Windows kit in CI. No customer media or existing APK required."""
import json
from pathlib import Path
import re
import sys
from zipfile import ZipFile

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT))

from bench2.control import digest
from suite import feeds
import fixture


def build(out, revision, python_zip):
    if not re.fullmatch('[a-f0-9]{40}', revision):
        raise ValueError('Expected a revision')
    metadata = dict(source=revision)
    for ext in ('apk', 'dm'):
        metadata[ext] = digest(out / 'device' / ('app-suite.' + ext))
    (out / 'build.json').write_text(json.dumps(metadata), encoding='ascii')
    with ZipFile(python_zip) as src:
        if src.testzip() or 'python314._pth' not in src.namelist() or 'LICENSE.txt' not in src.namelist():
            raise ValueError('Wrong embedded runtime')
        src.extractall(out / 'runtime')
    (out / 'runtime/python314._pth').write_bytes(b'python314.zip\r\n.\r\n..\r\n')
    cards = out / 'cards'
    cards.mkdir()
    fixture.generate(cards)
    (out / 'cards.json').write_text(json.dumps({p.name: digest(p) for p in cards.iterdir()}), encoding='ascii')
    feeds.check_cards(out)
    launchers(out)
    add_tracing(out)
    for module in ('device', 'feeds', 'report', 'runner', '__init__'):
        if not (out / 'suite' / (module + '.py')).is_file():
            raise ValueError('Missing runner dependency')
    print('Verified media and embedded runtime. APK SHA-256', metadata['apk'])


def launchers(out):
    for cmd in (out / 'Run Couchside 2.cmd', out / 'Compare TS.cmd', out / 'Check Shield.cmd'):
        cmd.write_bytes(cmd.read_text(encoding='ascii').replace('\n', '\r\n').encode('ascii'))
    (out / 'READ ME.txt').write_bytes((ROOT / 'bench2/README.md').read_text(encoding='utf-8')
                                      .replace(chr(96), '').replace('\n', '\r\n').encode('utf-8-sig'))


def trace_files():
    """Overlay on a verified 2.1.1 kit without replacing its signed player."""
    src = ROOT / 'bench2'
    for module in ('tracing.py', 'trace_data.py'):
        yield 'bench2/' + module, (src / module).read_bytes()
    cmd = 'Trace Shield.cmd'
    yield cmd, (src / cmd).read_text(encoding='ascii').replace('\n', '\r\n').encode('ascii')
    yield 'TRACE.txt', (src / 'TRACE.md').read_text(encoding='utf-8').replace('\n', '\r\n').encode('utf-8-sig')


def add_tracing(out):
    for name, data in trace_files():
        (out / name).write_bytes(data)


if __name__ == '__main__':
    if sys.argv[1] == '--trace':
        add_tracing(Path(sys.argv[2]).resolve())
    else:
        build(Path(sys.argv[1]).resolve(), sys.argv[2], Path(sys.argv[3]))
