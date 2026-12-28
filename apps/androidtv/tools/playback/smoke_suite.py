"""GitHub's disposable Android 11 emulator only. No hardware timings or attached USB input."""
import os
from pathlib import Path
import sys

# Import the actual packaged runner; never mix it with the checkout's Python modules.
root = Path.cwd()
sys.path.insert(0, str(root))
from bench2 import control, engine, results
from suite import feeds


class Emulator(control.Lab):
    def command(self, op, *extra, **options):
        result = super().command(op, *extra, **options)
        if op == 'save' and not control.capture(result, self.ticket, self.seq):
            print('Invalid emulator capture bytes', len(result))
            if result:
                import traceback
                try:
                    data = control.verify.decode(result)
                    print('Session match', data['ticket'] == self.ticket, data['seq'] == self.seq)
                    control.verify.verify(data['capture'])
                except (ValueError, KeyError, TypeError):
                    traceback.print_exc(limit=4)
        return result


def test():
    if os.environ.get('GITHUB_ACTIONS') != 'true' or os.environ.get('RUNNER_ENVIRONMENT') != 'github-hosted':
        raise SystemExit('This smoke test requires the dedicated hosted emulator.')
    device = Emulator('adb')
    device.serial = 'emulator-5554'
    device.sdk = device.shell('getprop', 'ro.build.version.sdk')
    if device.sdk != '30' or device.shell('getprop', 'ro.kernel.qemu') != '1':
        raise SystemExit('Expected only the disposable API 30 emulator.')
    device.build = control.identity(root)
    device.root = root
    device.ticket = None
    device.connected()
    feeds.check_cards(root)
    with feeds.serve(root / 'cards') as lab, device.tunnel():
        failures = []
        ab = results.Archive(root, device, 'Compare TS')
        for name in ('Control', 'Quick', *results.AB, 'TS', 'Guide', 'Recovery'):
            print('Verifying emulator path', name, flush=True)
            archive = ab if name in results.AB else results.Archive(root, device, name)
            phase = engine.Phase(device, lab, archive, name)
            if name in ('Control', 'Quick', *results.TS_TARGETS):
                phase.row['expected'] = 2
            try:
                phase.execute()
                if name != 'Control':
                    samples = archive.docs[name]['report']['samples']
                    if sum(s['outcome'] == 'FIRST_FRAME' for s in samples) < (1 if name == 'Guide' else 3):
                        raise ValueError('Missing video frame callbacks.')
                    if name in (*results.TS_TARGETS, 'Quick'):
                        info = results.analyze(phase.row, archive.docs[name])
                        if 'startup' not in info:
                            raise ValueError('Missing per-tune startup data.')
                        if name in results.AB:
                            print('TS functional probe', name, info['startup'], flush=True)
                            if not info['spinnerCount']:
                                raise ValueError('Expected a spinner on the paced TS card.')
                    if name == 'Recovery':
                        evidence = results.analyze(phase.row, archive.docs[name])
                        returns = [s for s in evidence['interventions'] if s['stage'] == 'restore']
                        if len(returns) != 5 or any(s['outcome'] != 'FIRST_FRAME' for s in returns):
                            raise ValueError('Missing healthy recovery outcome.')
                print('Confirmed emulator path', name, phase.row['checks'].keys(), flush=True)
            except Exception as exc:
                print('Emulator failure', name, phase.row['phase'], type(exc).__name__, str(exc)[:160], flush=True)
                print('Recent commands', [(c['target'], c.get('mediaSent')) for c in phase.row['commands'][-3:]])
                if name in archive.docs:
                    data = archive.docs[name]['report']
                    print('Startup fields', [{k:s.get(k) for k in ('elapsedMs', 'readyMs', 'motionMs', 'spinnerMs',
                                                                               'tsTargetMs')} for s in data['samples'][-3:]])
                    print('Capture flags', data['pending'], [(s['action'], s['profile'], s['stream'], s['outcome'])
                                                            for s in data['samples'][-4:]])
                failures.append(name)
        if failures:
            raise SystemExit('Failed functional checks ' + ', '.join(failures))


if __name__ == '__main__':
    test()
