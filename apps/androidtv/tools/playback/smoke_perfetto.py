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

    def shell(self, *args, **options):
        # Close only our emulated TS session just before the host's stop.
        # This forces a real Android missing-key response and a stable file.
        if (not getattr(self, 'preclosed', False) and len(args) == 4 and args[0] == 'perfetto'
                and args[1].startswith('--attach=couchside-') and args[2] == '--stop'):
            super().shell(*args[:3], timeout=15)
            self.preclosed = True
        return super().shell(*args, **options)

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
        assert run['status'] == 'REVIEW' and device.preclosed
        assert info['TS']['stopState'] == 'unavailable' and info['TS']['sessionChecks'] == [2]
        assert info['Guide']['stopState'] == 'confirmed'
        print('Recovered preclosed TS recording. Normal Guide stop confirmed.')
        assert len(run['stages']['TS']['commands']) == 5
        assert run['stages']['Guide']['checks']['pageMoves'] == 24
        assert len(run['guideIntervals']) == 6
        assert run['guideIntervals'][0]['label'] == 'Open and moves 1-6'
        for name in ('TS', 'Guide'):
            assert info[name]['limitBytes'] == 128 * 1024 * 1024
            assert info[name]['missingSpanMs'] <= 1500
            assert info[name]['status'] == 'CAPTURED' and info[name]['mainThreadRuns'] > 0
            print(name, 'compact scheduling bundles', info[name]['compactBundles'])
            assert info[name]['savedLocally'] and info[name]['deviceBytes'] == info[name]['bytes']
            assert (archive.private / (name + '.perfetto-trace')).stat().st_size == info[name]['bytes']
    assert not device.shell('find /data/misc/perfetto-traces -name "couchside-*.perfetto-trace"')
    print('Emulator only. Both private traces verified. Device files removed.')
