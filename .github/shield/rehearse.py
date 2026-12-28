"""Exercise the released runner on a disposable hosted Android 11 emulator only."""
import json
import os
from pathlib import Path
import sys
from zipfile import ZipFile

from matched_kit import verify

KIT = Path.cwd()
TRIAL = sys.argv[1:] == ['--trial-1000']
if TRIAL:
    if json.loads((KIT / 'build.json').read_text())['source'] != os.environ['GITHUB_SHA']:
        raise SystemExit('Missing experimental kit')
else:
    verify(KIT)
sys.path.insert(0, str(KIT))
from bench2 import control, main, results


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


class Interrupted(Emulator):
    """Give another window focus between initial confirmation and the first switch."""
    def start(self, mode, trace):
        super().start(mode, trace)
        self.shell('am', 'start', '-W', '-a', 'android.settings.SETTINGS')
        self.guard()
        raise AssertionError('The runner accepted a different foreground window')

    def command(self, op, *args, **kwargs):
        if op not in ('state', 'end'):
            raise AssertionError('Unexpected input during the interruption test')
        return super().command(op, *args, **kwargs)


def require(condition, message):
    if not condition:
        raise AssertionError(message)


def exercise(label, mode, interrupted=False):
    device = Interrupted('adb') if interrupted else Emulator('adb')
    path = main.run(device, KIT, mode, 0)
    evidence = KIT.parent / 'emulator-evidence'
    evidence.mkdir(exist_ok=True)
    path = path.replace(evidence / ('EMULATOR-ONLY-' + label + '.zip'))
    with ZipFile(path) as z:
        require(z.testzip() is None, 'Bad result ZIP')
        run = json.loads(z.read('run.json'))
        focus = json.loads(z.read('Focus.json'))
        info = json.loads(z.read('analysis.json'))
        names = results.plan(mode, 0)
        version = '2.1.1-emulator-1000' if TRIAL else '2.1.1'
        require(run['version'] == version and run['plan'] == names, 'Wrong suite or plan')
        if interrupted:
            name = names[0]
            require(run['status'] == 'PARTIAL' and list(run['stages']) == [name], 'Fast pass started')
            require(focus[name].get('playerConfirmed') and focus[name].get('failure') in
                    ('other', 'system', 'conflict', 'gone', 'null', 'dialog', 'changed', 'unknown'),
                    'Expected an observed foreground loss after confirmed startup')
            require(not run['stages'][name]['commands'] and 'time-saved-ms.json' not in z.namelist(),
                    'Interrupted test sent input or published a speedup')
            return
        require(run['status'] in ('REVIEW', 'COLLECTED'), 'Incomplete run. Inspect the preserved archive.')
        for name in names:
            row = run['stages'][name]
            count = results.COUNTS[name]
            require(focus[name].get('playerConfirmed') and not focus[name].get('failure'), 'Lost focus')
            require(len(row['commands']) == info[name]['confirmedMedia'] == count, 'Incomplete switch schedule')
            doc = json.loads(z.read(name + '/playback-baseline.json'))
            control.verify.verify(doc)
            samples = doc['report']['samples']
            require(len(samples) == count+1 and samples[0]['action'] == 'FULL' and
                    all(s['action'] == 'STEP' for s in samples[1:]), 'Incorrect selection count')
            target = (1000 if TRIAL else 600) if name == 'TS fast' else 3000
            require(all(s['outcome'] == 'FIRST_FRAME' and s.get('tsTargetMs') == target
                        and results.METRICS.keys() <= s.keys() for s in samples), 'Missing per-tune timings')
            require(info[name] == results.analyze(row, doc), 'Saved analysis does not match the capture')
            print('EMULATOR ONLY', name, target, 'ms', row['status'], info[name]['health'], flush=True)
        delta = results.comparison(run, info)
        require(('time-saved-ms.json' in z.namelist()) == bool(delta), 'Incorrect comparison gating')
        if delta:
            require(json.loads(z.read('time-saved-ms.json')) == delta, 'Wrong saved comparison')


if __name__ == '__main__':
    prefix = 'trial-1000-' if TRIAL else ''
    exercise(prefix + 'check', results.CHECK)
    exercise(prefix + 'compare', 'Compare TS')
    if not TRIAL:
        exercise('interruption', 'Compare TS', interrupted=True)
