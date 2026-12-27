"""Run recorded Android TV benchmarks with local feeds and guarded remote keys."""
from pathlib import Path
import time

import fixture
from . import BUILD, feeds, report
from .device import Shield, Stop, awake

ROOT = Path(__file__).resolve().parents[1]
QUICK = 40
PER_FORMAT = 250
CONTROL = 20
DWELL = 6
# Seconds during which an opening request will encounter this problem.
FAULTS = [('outage', 3), ('outage', 9), ('unauthorized', 6), ('throttled', 6), ('delay', 6)]
DIAG = 'Settings > Playback > Playback Diagnostics'


def ask(prompt, choices):
    while True:
        value = input(prompt).strip().lower()
        if value in choices:
            return value
        print('Choose one of the listed options. Ctrl+C stops the run.')


def select_mode():
    print(f"""
 COUCHSIDE LABS IPTV   /   BENCHMARK SUITE   /   BUILD {BUILD}

  1   Quick       40 HLS switches and player diagnostics             about 5 min
  2   Full        Control, 500 HLS + TS switches, faults and guide   about 1 hour
  3   Endurance   2-24 hours, first two hours without remote input
  Q   Exit

Use the USB-connected Shield TV Pro alone. No app will be installed.
The runner sends navigation keys only during the announced automation stages.
It saves numeric results locally. No uploads, screenshots or account details.
""")
    mode = {'1': 'Quick', '2': 'Full', '3': 'Endurance', 'q': None}[ask('Choose 1, 2, 3 or Q > ', ('1', '2', '3', 'q'))]
    hours = 0
    if mode == 'Endurance':
        value = ask('Hours from 2 to 24 [Enter for 2] > ', [''] + [str(i) for i in range(2, 25)])
        hours = int(value or '2')
    return mode, hours


class Session:
    def __init__(self, device, server, results):
        self.device = device
        self.lab = server
        self.results = results
        self.run = results.run
        self.current = 'a'
        self.old = ''
        self.began = None

    def checkpoint(self):
        self.run['feed'] = self.lab.counts_copy()
        if self.began is not None:
            self.run['recordedMs'] = round((time.monotonic() - self.began) * 1000)
        self.results.save()

    def stage(self, name):
        self.run['stage'] = name
        print('\n---', name, '---', flush=True)
        self.checkpoint()

    def snapshot(self, label):
        sample = self.device.sample()
        self.run['samples'].append(dict(sample, stage=label, atMs=self.results.ms()))
        cpu = sample['cpu_percent']
        pss = sample['total_pss_kb']
        if pss is None or sample['ui_frames'] is None:
            note = 'Some memory or UI counters were unavailable. Missing readings are left blank.'
            if note not in self.run['notes']:
                self.run['notes'].append(note)
        memory = 'unavailable' if pss is None else f'{pss/1024:.1f} MiB'
        print(f"  {label}   PSS {memory}   CPU " +
              ('unavailable' if cpu is None else f'{cpu}%'), flush=True)

    def require(self, key):
        if self.lab.active() != key:
            raise Stop('Expected local channel missing or changed. Check the Bench H group, order and playback.')

    def ready(self, expected, name):
        while True:
            if ask(f'Type RUN with {name} playing and the remote set down, or Q to stop > ',
                   ('run', 'q')) == 'q':
                raise Stop('Stopped at the setup prompt.')
            self.device.verify_build()
            self.device.guard()
            start = time.monotonic()
            print('Checking live requests and warming the player for 10 seconds...', flush=True)
            time.sleep(10)
            if (self.lab.active() == expected and self.lab.after(start, expected, 'request')
                    and self.lab.after(start, 'a', 'media')):
                self.current = expected
                return
            print('No fresh matching HLS traffic. Keep the window open and select the requested test channel.')

    def switch(self, key, target, stage, fault='', span=0):
        self.require(self.current)
        row = dict(stage=stage, atMs=self.results.ms(), key=key, target=target,
                   format='HLS' if target in ('a', 'b') else 'TS')
        if fault:
            row['case'] = f'{fault}-{span}s'
        self.run['commands'].append(row)
        if stage == 'fault':
            self.lab.opening_fault = fault
        try:
            sent = self.device.press(key)
            row['sent'] = True
            row['sentAtMs'] = round((sent - self.results.start) * 1000)
            # Start dwell at dispatch. Observe the intended channel rather than assuming a key worked.
            end = sent + (span if stage == 'fault' else DWELL)
            time.sleep(max(0, end - time.monotonic()))
            requests = self.lab.after(sent, target, 'request')
            if not requests:
                raise Stop('No request for the next test channel. Check full screen and the four-channel order.')
            row['requestMs'] = round(1000 * (requests[0] - sent))
            if stage == 'fault':
                row['injectedRequests'] = len(self.lab.after(sent, target, fault))
                if not row['injectedRequests']:
                    raise Stop('Expected fault was not exercised. Check the test source.')
        finally:
            self.lab.opening_fault = ''
        if stage == 'fault':
            time.sleep(2)
        media = self.lab.after(sent, target, 'media')
        row['mediaSent'] = bool(media)
        if not media and stage != 'fault':
            raise Stop('The expected test media did not arrive. Stopped before sending more keys.')
        self.require(target)
        self.current = target

    def batch(self, count, pair, stage):
        tag = stage + (' HLS' if pair == 'ab' else ' TS')
        self.stage(f'{tag}   /   {count} switches')
        self.snapshot(tag)
        for n in range(count):
            self.switch('down' if n % 2 == 0 else 'up', pair[1 - n % 2], stage)
            if (n + 1) % 10 == 0 or n + 1 == count:
                print(f'  {n+1} / {count} target requests observed', flush=True)
                if (n + 1) % 50 == 0 or n + 1 == count:
                    self.snapshot(tag)
                self.checkpoint()

    def faults(self):
        self.stage('Controlled live failures and healthy returns')
        self.snapshot('live recovery')
        for name, span in FAULTS:
            print(f'  Injecting {name} for {span}s on B, then returning to healthy A.', flush=True)
            self.switch('down', 'b', 'fault', name, span)
            self.switch('up', 'a', 'restore', name, span)
            self.checkpoint()
        self.snapshot('live recovery')

    def endurance(self):
        self.stage('Endurance')
        start = time.monotonic()
        end = start + self.run['hours'] * 3600
        next_sample = start
        # Keep the first 2h completely steady, then alternate every five minutes.
        next_hop = start + 7200
        self.run['mediaGapChecks'] = 0
        while time.monotonic() < end:
            self.device.guard()
            self.require(self.current)
            now = time.monotonic()
            if not self.lab.after(now - 20, self.current, 'media'):
                if self.run['mediaGapChecks'] == 0:
                    self.run['notes'].append('Endurance found playlist traffic without recent media segments.')
                self.run['mediaGapChecks'] += 1
            if now >= next_hop and now + DWELL < end:
                self.switch('down' if self.current == 'a' else 'up',
                            'b' if self.current == 'a' else 'a', 'periodic')
                next_hop += 300
            if now >= next_sample:
                print(f'  {int((now-start)/60)} / {self.run["hours"]*60} min', end='  ')
                self.snapshot('endurance')
                self.checkpoint()
                next_sample += 60
            time.sleep(max(0, min(10, end - time.monotonic())))
        self.require(self.current)
        self.snapshot('endurance')

    def fetch(self, label):
        print(f"""
REMOTE IS YOURS. No more keys during this step.
Shield > {DIAG} > Save Playback Report
Wait for the saved message. Keep recording ON until the PC confirms retrieval.
""")
        while True:
            if ask('Press Enter to collect, or S to keep partial results > ', ('', 's')) == 's':
                self.run['notes'].append('Skipped ' + label + ' recording.')
                return
            self.device.guard()
            raw = self.device.read_report()
            doc = report.checked(raw, self.old)
            if doc is None:
                print('No new valid report. Save again on the TV, wait for confirmation and retry.')
                continue
            self.results.docs[label] = doc
            self.checkpoint()
            print('Report validated and stored. Turn Record Playback OFF now.')
            return

    def guide(self):
        self.stage('Guide and program search')
        self.lab.catalog = fixture.guide_catalog(self.lab.server_port)
        self.run['guide'] = dict(channels=fixture.LAB_CHANNELS, programs=fixture.LAB_CHANNELS * fixture.LAB_HOURS,
                                 pageKeys=0, searchSent=False)
        print(f"""
Keep recording OFF. Use Guide Lab if already set up, otherwise add another M3U.
  Name       Guide Lab
  Playlist   {feeds.BASE}/large.m3u
  Guide      {feeds.BASE}/large.xml.gz
Play Guide Lab 01 > Station 0001 US full screen. Wait for program listings.
The runner opens the Guide and pauses once before page and search inputs.
""")
        if ask('Enter for Guide, S to skip > ', ('', 's')) == 's':
            self.run['notes'].append('Guide skipped.')
            return
        self.ready('guide', 'Station 0001 US')
        self.snapshot('before Guide')
        self.require('guide')
        self.device.press('guide')
        time.sleep(2)
        print('Check that the Guide Lab GRID is visible and focused. Open it manually if needed.')
        answer = ask('Type GRID once ready for automatic scrolling, S to skip > ', ('grid', 's'))
        if answer == 's':
            self.run['notes'].append('Guide navigation skipped.')
            return
        print('Hands off the remote. Paging, opening program search and returning to live.', flush=True)
        for i in range(4):
            self.snapshot('Guide scroll')
            for _ in range(6):
                self.require('guide')
                self.device.press('page_down' if i < 2 else 'page_up')
                self.run['guide']['pageKeys'] += 1
                time.sleep(.45)
            self.checkpoint()
        self.require('guide')
        self.device.search_guide()
        self.run['guide']['searchSent'] = True
        for _ in range(4):
            time.sleep(2)
            self.snapshot('Orbit search')
        # Play is a live-return shortcut in Labs. Never press OK on a search result.
        self.require('guide')
        self.device.press('play')
        print('Letting the picture settle for 30 seconds...', flush=True)
        time.sleep(30)
        self.require('guide')
        for _ in range(4):
            self.snapshot('Guide return')
            time.sleep(2)
        self.checkpoint()
        print('REMOTE IS YOURS. No further automatic keys.')
        for cue in ('Guide visible', 'Orbit results visible', 'Returned to full screen', 'Smooth playback while browsing'):
            self.observe(cue)
        print('Remove only the optional Guide Lab source after testing.')

    def observe(self, label):
        answer = ask(label + '  [Y]es / [N]o / [Enter] unsure > ', ('', 'y', 'n'))
        self.run['observations'][label] = {'y': True, 'n': False, '': None}[answer]
        if answer != 'y':
            self.run['notes'].append(label + (' unconfirmed.' if not answer else ' needs review.'))

    def extra_recovery(self):
        print("""
Optional provider and movie checks. The runner controls the test server.
You control the TV remote. There are no automatic inputs during these checks.
""")
        if ask('Run these extra checks? [y/N] > ', ('y', 'n', '')) != 'y':
            self.run['observations']['extraRecovery'] = 'skipped'
            return
        self.stage('Guided provider and movie checks')
        self.old = self.device.read_report()
        print(f"""
Reuse or add two local Xtream logins via Settings > Sources & Channels > Add Xtream Login.
Server for both   {feeds.BASE}     Password for both   lab
Usernames         us   and   ca
Start a NEW recording (off then on). Open CA | Discovery HD via Search.
""")
        input('Press Enter with CA playing to simulate a full US account. ')
        self.snapshot('provider')
        try:
            self.lab.fault = 'busy'
            input('Try US | Discovery HD via Search. After refusal press Enter to free the slot. ')
            self.lab.fault = ''
            print('Press OK once to retry. Look for the blue US picture.')
            self.observe('Correct blue US picture after one retry')
            input('Return to CA, then press Enter to delay the next US account check. ')
            self.lab.fault = 'slow-account'
            input('Select US via Search. Press Back during the wait. Wait 5 seconds, then Enter. ')
            self.lab.fault = ''
            self.observe('Old selection stayed closed')
            for state in ('playing', 'paused'):
                input(f'Open Movies > Fixture clock near 20 min, {state}. Note time. Enter for a 12s outage. ')
                self.lab.fault = 'outage'
                print('If buffered, use Home and return during the outage.', flush=True)
                time.sleep(12)
                self.lab.fault = ''
                print('Service restored. Retry with OK on error. Check position within 2s and play state.')
                print('Use Enter for inconclusive if no interruption occurred.')
                self.observe('Clock within 2s and still ' + state)
            self.snapshot('provider')
        finally:
            self.lab.fault = ''
        self.fetch('recovery')

    def execute(self):
        mode = self.run['mode']
        print(f"""
 ON THE SHIELD   /   leave this PC window open
 Open Couchside Labs IPTV {BUILD}. Set Settings > Playback > Live Buffer to Balanced.
 Under Sources & Channels > Add M3U or Channels DVR, add this once or reuse it.
   Name     Bench H
   Address  {feeds.BASE}/bench.m3u
   Guide    leave blank
 In Live TV, expand the provider with OK if needed. Select the Bench H folder.
 Check the order A Blue HLS, B Brown HLS, C Blue TS, D Brown TS.
 Select A. OK previews and OK again expands it. Stay FULL SCREEN with no menus.
 Watch for picture gaps or wrong colors. Keep other remotes and apps idle.
 Ctrl+C stops automation and preserves completed results.
""")
        if mode == 'Full':
            print('CONTROL: Set Record Playback OFF first. This pass measures requests and Android counters only.')
            self.ready('a', 'A Blue HLS')
            self.batch(CONTROL, 'ab', 'control')
            print('REMOTE IS YOURS. Control complete.')
        self.old = self.device.read_report()
        print(f"""
 {DIAG} > Record Playback
 Start a NEW recording. Save older work first, then switch recording OFF and ON.
 Reselect A Blue HLS from the four-channel group and expand it full screen.
""")
        self.ready('a', 'A Blue HLS')
        self.began = time.monotonic()
        if mode == 'Endurance':
            self.endurance()
        else:
            self.batch(QUICK if mode == 'Quick' else PER_FORMAT, 'ab', 'healthy')
            if mode == 'Full':
                self.switch('down', 'b', 'transition')
                self.switch('down', 'c', 'transition')
                self.batch(PER_FORMAT, 'cd', 'healthy')
                self.switch('up', 'b', 'transition')
                self.switch('up', 'a', 'transition')
                self.faults()
        self.checkpoint()
        self.began = None
        self.fetch('playback-baseline')
        if mode == 'Full':
            self.guide()
            self.extra_recovery()
        self.stage('Finished')
        issues = report.evaluate(self.run, self.results.docs.get('playback-baseline'))['review']
        self.run['status'] = 'REVIEW' if issues or self.run['notes'] else 'COLLECTED'


def run_suite(device, root, mode, hours):
    feeds.check_cards(root)
    print(f'Checking USB, Shield model and installed Build {BUILD} APK hash...', flush=True)
    device.connect()
    results = report.Results(root, mode, hours, device.sdk)
    results.save()
    print(f'Verified {BUILD}. Checkpoints are written to Results /', results.path.name)
    try:
        with awake(), feeds.serve(root / 'cards') as lab, device.tunnel():
            session = Session(device, lab, results)
            try:
                session.execute()
            finally:
                session.checkpoint()
    except (KeyboardInterrupt, EOFError):
        results.run['notes'].append('Stopped by operator.')
    except Stop as error:
        results.run['notes'].append(str(error))
    except Exception as error:
        # Keep exception text out of exports. Preserve partial samples even on a USB or I/O error.
        results.run['notes'].append('Unexpected interruption. Check USB, the extracted files and disk space.')
        print('Interrupted:', type(error).__name__)
    finally:
        text = results.save()
        print('\n' + text)
        print('Attach this ONE file from the Results folder in chat:\n ', results.path.name)
        print('Include any visible issues. Turn off recording and USB debugging when finished.')
    return results.run['status'] != 'PARTIAL'


def main():
    try:
        mode, hours = select_mode()
        if not mode:
            return 0
        return 0 if run_suite(Shield.windows(), ROOT, mode, hours) else 1
    except (KeyboardInterrupt, EOFError):
        print('Stopped.')
    except Stop as error:
        print(error)
    except (OSError, ValueError):
        print('Check the extracted folder, free space and write access. Keep any checkpoint ZIP.')
    return 1


if __name__ == '__main__':
    raise SystemExit(main())
