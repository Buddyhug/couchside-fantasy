"""Run the packaged Perfetto diagnostic on the disposable Android 11 emulator only."""
import json
import os
from pathlib import Path
import sys
from zipfile import ZipFile

root = Path.cwd()
sys.path.insert(0, str(root))
from bench2 import control, tracing


class Emulator(control.Lab):
    def connect(self):
        if os.environ.get('GITHUB_ACTIONS') != 'true' or os.environ.get('RUNNER_ENVIRONMENT') != 'github-hosted':
            raise SystemExit('Hosted CI only')
        self.serial = 'emulator-5554'
        self.sdk = self.shell('getprop', 'ro.build.version.sdk')
        if self.sdk != '30' or self.shell('getprop', 'ro.kernel.qemu') != '1':
            raise SystemExit('Expected the dedicated Android 11 emulator')
        self.connected()

    def press(self, key):
        raise AssertionError('Global input is forbidden')


if __name__ == '__main__':
    device = Emulator('adb')
    archive = tracing.run(device, root)
    with ZipFile(archive.path) as z:
        assert not z.testzip()
        assert not any('perfetto-trace' in n for n in z.namelist())
        info = json.loads(z.read('Perfetto.json'))
        run = json.loads(z.read('run.json'))
        assert run['status'] in ('COLLECTED', 'REVIEW')
        assert len(run['stages']['TS']['commands']) == 5
        assert run['stages']['Guide']['checks']['pageMoves'] == 24
        for name in ('TS', 'Guide'):
            assert info[name]['status'] == 'CAPTURED' and info[name]['mainThreadRuns'] > 0
            assert (archive.private / (name + '.perfetto-trace')).stat().st_size == info[name]['bytes']
    assert not device.shell('find /data/misc/perfetto-traces -name "couchside-*.perfetto-trace"')
    print('Emulator only. Both private traces verified. Device files removed.')
