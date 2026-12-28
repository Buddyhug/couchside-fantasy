"""Run one phase at a time. Every measured phase owns its capture and its initial tune."""
import time

import fixture
from suite import feeds
from suite.device import Stop
from suite.runner import FAULTS
from .focus import FocusStop
from .results import analyze, new_stage, FOCUS, TS_TARGETS

DWELL = 6


def index(channel):
    return 20 + 'abcd'.index(channel)


class Phase:
    def __init__(self, device, lab, archive, name):
        self.device, self.lab, self.archive = device, lab, archive
        self.name = name
        self.hours = archive.run['hours']
        self.row = new_stage(name, self.hours)
        archive.run['stages'][name] = self.row
        archive.run['last'] = name
        self.started = None
        self.current = 'guide' if name == 'Guide' else 'c' if name in TS_TARGETS else 'a'
        self.measured = name != 'Control'
        self.windows_start = lab.counts_copy() if name in TS_TARGETS or name == 'Recovery' else None

    def elapsed(self):
        return 0 if self.started is None else round((time.monotonic() - self.started) * 1000)

    def checkpoint(self, export=True):
        self.row['recordedMs'] = self.elapsed()
        if self.windows_start is not None:
            latest = self.lab.counts_copy()
            for counter in ('tsAborted10053', 'tsAborted10053Under3s'):
                self.row['checks'][counter] = latest.get(counter, 0) - self.windows_start.get(counter, 0)
            if self.row['checks']['tsAborted10053Under3s']:
                self.note('A Windows TS response ended within three seconds. Inspect timing and playback.')
        if self.measured and export:
            doc = self.device.save()
            data = doc['report']
            previous = self.archive.docs.get(self.name)
            if previous and data['durationMs'] < previous['report']['durationMs']:
                raise Stop('Recorder restarted. The previous snapshot is preserved.')
            self.archive.docs[self.name] = doc
        self.archive.save()

    def sample(self, label=None):
        sample = self.device.sample()
        if self.name in ('Guide', 'Endurance'):
            frames = self.device.command('frames')
            sample['decoderFrames'] = frames - 100 if frames >= 100 else None
            last = self.row['samples'][-1] if self.row['samples'] else None
            if last and self.elapsed() - last['atMs'] >= 1500:
                previous = last.get('decoderFrames')
                if previous is None or frames < 100:
                    self.note('Video decoder counter unavailable.')
                elif frames - 100 == previous:
                    self.note('No decoded video progress across a sampling interval.')
                elif frames - 100 < previous and self.name == 'Guide':
                    self.note('Video decoder counter reset while browsing.')
        self.row['samples'].append(dict(sample, stage=label or self.name, atMs=self.elapsed()))

    def note(self, text):
        if text not in self.row['notes']:
            self.row['notes'].append(text)

    def require(self, key):
        if self.lab.active() != key:
            raise Stop('No recent request for the selected test channel. Check USB and the last player event.')

    def begin(self):
        self.row['phase'] = 'Checking local feed and player'
        self.checkpoint(False)
        if self.name == 'Guide':
            self.lab.catalog = fixture.guide_catalog(self.lab.server_port)
        mode = {'Control': 'control', 'Guide': 'guide'}.get(self.name, 'live')
        if self.name in TS_TARGETS:
            mode = 'tsref' if TS_TARGETS[self.name] == 3000 else 'ts'
        start = time.monotonic()
        self.row['focus'] = {}
        self.device.start(mode, self.row['focus'])
        self.started = time.monotonic()
        self.row['checks']['recording'] = self.measured
        self.row['checks']['playlistVerified'] = True
        key = self.current
        media = 'a' if key == 'guide' else key
        deadline = self.started + (10 if key == 'c' else 25)
        while time.monotonic() < deadline:
            if self.lab.after(start, key, 'request') and self.lab.after(start, media, 'media'):
                break
            time.sleep(.25)
        else:
            raise Stop('No initial media. Check the USB cable and port 18787. No switch attempted.')
        time.sleep(4)
        self.require(key)
        self.device.expect(index('a' if key == 'guide' else key))
        if self.measured:
            # Export BEFORE the long test. Reject absent, stale or non-video warmups.
            for _ in range(4):
                self.checkpoint()
                data = self.archive.docs[self.name]['report']
                if not data['pending'] and data['samples'] and 'motionMs' in data['samples'][0]:
                    break
                time.sleep(1)
            fmt = 'TS' if key == 'c' else 'HLS'
            sample = data['samples'][0] if data['samples'] else {}
            if (len(data['samples']) != 1 or data['pending'] or sample.get('action') != 'FULL'
                    or sample.get('media') != 'LIVE' or sample.get('profile') != 'BALANCED'
                    or sample.get('outcome') != 'FIRST_FRAME' or sample.get('stream') != fmt):
                raise Stop('Initial Balanced video frame missing or mismatched. Warmup report retained.')
            if self.name in TS_TARGETS and sample.get('tsTargetMs') != TS_TARGETS[self.name]:
                raise Stop('The TS startup target did not match the scheduled pass.')
            if not {'motionMs', 'readyMs', 'spinnerMs'} <= sample.keys():
                raise Stop('Missing startup readiness, motion or spinner timing. Kept the warmup report.')
            self.row['checks'].update(startupFrameMs=sample['elapsedMs'], startupReadyMs=sample['readyMs'],
                                      startupMotionMs=sample['motionMs'], startupSpinnerMs=sample['spinnerMs'])
        self.sample()
        self.row['phase'] = 'Measuring'
        self.checkpoint(False)

    def switch(self, target, kind, fault='', span=0):
        key = 'down' if 'abcd'.index(target) > 'abcd'.index(self.current) else 'up'
        self.device.expect(index(self.current))
        if kind != 'restore':
            self.require(self.current)
        row = dict(stage=kind, key=key, target=target, format='HLS' if target in 'ab' else 'TS')
        self.row['commands'].append(row)
        if fault:
            row['case'] = f'{fault}-{span}s'
        if kind == 'fault':
            self.lab.opening_fault = fault
        try:
            if self.name == 'Remote':
                sent = self.device.press(key)
            else:
                sent = time.monotonic()
                # Local delivery to the foreground Activity. Never inject blindly after a timeout.
                self.device.command(key, guarded=False)
            row['sentAtMs'] = round(1000 * (sent - self.started))
            stop = sent + (span if kind == 'fault' else DWELL)
            time.sleep(max(0, stop - time.monotonic()))
            requests = self.lab.after(sent, target, 'request')
            if not requests:
                raise Stop('Step accepted but no matching stream request arrived. See the last target and capture.')
            row['requestMs'] = round(1000 * (requests[0] - sent))
            if kind == 'fault':
                row['injectedRequests'] = len(self.lab.after(sent, target, fault))
                if not row['injectedRequests']:
                    raise Stop('The requested failure was not exercised.')
        finally:
            self.lab.opening_fault = ''
        if kind == 'fault':
            time.sleep(2)
        row['mediaSent'] = bool(self.lab.after(sent, target, 'media'))
        if not row['mediaSent'] and kind != 'fault':
            raise Stop('The next playlist was requested but no test media followed.')
        self.device.expect(index(target))
        self.current = target

    def switches(self):
        count = self.row['expected']
        pair = 'cd' if self.name in TS_TARGETS else 'ab'
        for i in range(1, count + 1):
            self.row['phase'] = f'Switch {i} of {count}'
            self.switch(pair[i % 2], 'healthy' if self.measured else 'control')
            if i == 1 or i % 10 == 0 or i == count:
                if i % 50 == 0:
                    self.sample()
                self.checkpoint()
                print(f'  {i}/{count}   {i*100//count}%   checkpoint saved', flush=True)
                if self.measured:
                    data = self.archive.docs[self.name]['report']
                    steps = [s for s in data['samples'] if s['action'] == 'STEP']
                    if len(steps) != i or data['pending'] or data['evictedSamples']:
                        raise Stop('Player selection count differs from the schedule. No further keys sent.')
                    if self.name in TS_TARGETS and any(s.get('tsTargetMs') != TS_TARGETS[self.name] for s in steps):
                        raise Stop('Unexpected TS startup target during switching. Comparison stopped.')

    def recovery(self):
        self.row['phase'] = 'Format transitions'
        for target in 'bcba':
            self.switch(target, 'transition')
        self.checkpoint()
        for i, (fault, span) in enumerate(FAULTS, 1):
            self.row['phase'] = f'Fault {i} of {len(FAULTS)}'
            print(' ', self.row['phase'], fault, span, 'seconds', flush=True)
            self.switch('b', 'fault', fault, span)
            self.switch('a', 'restore', fault, span)
            self.checkpoint()

    def endurance(self):
        start = time.monotonic()
        end = start + self.hours * 3600
        minute, step = start + 60, start + 7200
        self.row['phase'] = 'Continuous playback'
        while time.monotonic() < end:
            self.device.expect(index(self.current))
            self.require(self.current)
            now = time.monotonic()
            if not self.lab.after(now - 20, self.current, 'media'):
                raise Stop('Playlists continued without recent media during endurance.')
            if now >= step and now + DWELL < end:
                self.switch('b' if self.current == 'a' else 'a', 'periodic')
                step += 300
            if now >= minute:
                self.sample()
                self.checkpoint()
                print(f'  {int((now-start)/60)}/{self.hours*60} minutes', flush=True)
                minute += 60
            time.sleep(max(0, min(10, end - time.monotonic())))
        self.require(self.current)

    def guide(self):
        checks = self.row['checks']
        self.row['phase'] = 'Guide paging'
        self.device.command('grid')
        time.sleep(3)
        old = self.device.command('state')
        if old < 100:
            raise Stop('The Guide did not open. Check the Guide snapshot.')
        checks.update(channels=fixture.LAB_CHANNELS, pageMoves=0)
        for i in range(24):
            self.require('guide')
            self.device.command('next' if i < 12 else 'previous')
            time.sleep(.45)
            new = self.device.command('state')
            if new < 100 or (new <= old if i < 12 else new >= old):
                raise Stop('Guide focus did not move in the requested direction.')
            old = new
            checks['pageMoves'] += 1
            if (i+1) % 6 == 0:
                self.sample('Guide paging')
                self.checkpoint()
                print(' ', i+1, '/24 verified Guide pages', flush=True)
        self.row['phase'] = 'Program search'
        self.device.command('search')
        for _ in range(30):
            time.sleep(1)
            self.require('guide')
            if self.device.command('state') == 33:
                break
        else:
            raise Stop('The test title did not appear in Guide search.')
        checks['programsFound'] = True
        time.sleep(2)
        self.sample('Search')
        self.device.command('return')
        time.sleep(5)
        self.device.expect(20)
        self.require('guide')
        checks['returnedToPlayer'] = True
        counts = [s['decoderFrames'] for s in self.row['samples'] if s.get('decoderFrames') is not None]
        checks['videoIntervalsAdvancing'] = sum(b > a for a, b in zip(counts, counts[1:]))
        checks['videoIntervalsSampled'] = max(0, len(counts) - 1)

    def execute(self):
        try:
            self.begin()
            if self.name == FOCUS:
                # Exercise the exact reference launch and export path without navigation.
                self.row['phase'] = 'Observing foreground'
                for _ in range(3):
                    time.sleep(1)
                    self.device.expect(index('c'))
                    self.require('c')
            elif self.name == 'Endurance':
                self.endurance()
            elif self.name == 'Recovery':
                self.recovery()
            elif self.name == 'Guide':
                self.guide()
            else:
                self.switches()
            self.sample()
            self.checkpoint()
            self.row['phase'] = 'Finished'
            review = analyze(self.row, self.archive.docs.get(self.name))['review']
            self.row['status'] = 'REVIEW' if review or self.row['notes'] else 'COLLECTED'
            self.checkpoint(False)
        except (Stop, KeyboardInterrupt, OSError) as exc:
            if self.started is not None and self.measured and not isinstance(exc, FocusStop):
                try:
                    self.checkpoint()
                except (Stop, KeyboardInterrupt, OSError):
                    self.row['notes'].append('Final export unavailable. Kept the last confirmed snapshot.')
            # Persist the failed observation before the scoped end command closes the window.
            if isinstance(exc, Stop):
                self.archive.run['issue'] = str(exc)
            self.checkpoint(False)
            raise
        finally:
            self.lab.opening_fault = ''
            self.lab.catalog = None
            self.device.finish()
