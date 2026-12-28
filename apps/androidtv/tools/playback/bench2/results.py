"""Independent evidence for each stage, plus a single atomic archive and a local resume pointer."""
import csv
from datetime import datetime
import io
import hashlib
import json
import os
from pathlib import Path
import re
import zipfile

import compare
from suite import report
from suite.device import Stop
from .control import digest

VERSION = '2.1.1'
FOCUS = 'Focus diagnostic'
VALIDATE = 'TS validation'
CHECK = 'Check Shield'
AB = ('TS reference', 'TS fast')
TS_TARGETS = {FOCUS: 3000, VALIDATE: 3000, 'TS reference': 3000, 'TS fast': 600, 'TS': 600}
METRICS = {'elapsedMs': 'First frame', 'readyMs': 'Ready', 'motionMs': 'Confirmed motion',
           'spinnerMs': 'Spinner visible'}
STAGES = ('Quick', 'Control', 'HLS', 'TS', 'Recovery', 'Guide', 'Endurance', 'Remote')
FULL = ('Control', 'HLS', 'TS', 'Recovery', 'Guide')
COUNTS = {FOCUS: 0, VALIDATE: 5, 'Quick': 40, 'HLS': 250, 'TS': 250, 'Control': 20,
          'Remote': 40, 'Recovery': 14, **dict.fromkeys(AB, 20)}


def plan(mode, hours):
    if mode in (FOCUS, CHECK) and hours == 0:
        return [FOCUS] if mode == FOCUS else [FOCUS, VALIDATE]
    if mode == 'Compare TS' and hours == 0:
        return list(AB)
    if mode == 'Full' and hours == 0:
        return list(FULL)
    if mode not in STAGES or type(hours) is not int:
        raise Stop('Unknown stage or duration.')
    if not (2 <= hours <= 24 if mode == 'Endurance' else hours == 0):
        raise Stop('Choose an endurance duration between 2 and 24 hours.')
    return [mode]


def new_stage(name, hours):
    expected = COUNTS.get(name, max(0, hours - 2) * 12)
    return dict(name=name, mode=name, status='PARTIAL', phase='Starting', expected=expected,
                commands=[], samples=[], notes=[], checks={}, recordedMs=0)


def startup(row, data, info):
    """Compare only a complete, ordered set of healthy switches. Never pool warmups or faults."""
    fields = data['samples']
    samples = [s for s in fields if s['action'] == 'STEP']
    n = row['expected']
    if (len(samples) != n or len(fields) != n + 1 or fields[0]['action'] != 'FULL'
            or len(row['commands']) != n or any(c.get('mediaSent') is not True for c in row['commands'])
            or any(s['outcome'] != 'FIRST_FRAME' or s['attempts'] != 1 or not METRICS.keys() <= s.keys()
                   for s in samples)):
        info['review'].append('Incomplete switch or motion data. Check the per-selection CSV.')
        return
    target = TS_TARGETS.get(row['name'])
    if target and any(s.get('tsTargetMs') != target or s['stream'] != 'TS' for s in fields):
        info['review'].append('TS buffer target mismatch. Comparison withheld.')
        return
    if not info['playback'] or info.get('maxScheduleSkewMs', 0) > 3000:
        return
    info['startup'] = {k: compare.latency(s[k] for s in samples) for k in METRICS}
    info['underOneSecond'] = sum(s['motionMs'] < 1000 for s in samples)
    info['spinnerCount'] = sum(s['spinnerMs'] > 0 for s in samples)
    info['firstFrameUnder500'] = sum(s['elapsedMs'] < 500 for s in samples)
    info['slowestMotionMs'] = max(s['motionMs'] for s in samples)


def comparison(run, analyses):
    if run['mode'] != 'Compare TS' or run['status'] != 'COLLECTED':
        return None
    if not all(n in analyses and analyses[n].get('startup') and not analyses[n]['review']
               and run['stages'][n]['status'] == 'COLLECTED' for n in AB):
        return None
    old, new = (analyses[n]['startup'] for n in AB)
    return {key: {stat: old[key][stat] - new[key][stat] for stat in ('medianMs', 'p95Ms')}
            for key in METRICS}


def selection_csv(docs):
    out = io.StringIO()
    writer = csv.writer(out)
    writer.writerow(['stage', 'selection', 'action', 'stream', 'outcome', 'ts_target_ms', 'first_frame_ms',
                     'ready_ms', 'motion_ms', 'spinner_ms'])
    for name, doc in docs.items():
        for s in doc['report']['samples']:
            frame = s['elapsedMs'] if s['outcome'] == 'FIRST_FRAME' else ''
            writer.writerow([name, s['selection'], s['action'], s['stream'], s['outcome'], s.get('tsTargetMs'),
                             frame, s.get('readyMs'), s.get('motionMs'), s.get('spinnerMs')])
    return out.getvalue()


def analyze(row, doc):
    if row['name'] == 'Control':
        info = dict(review=[], health=None, playback={}, interventions=[])
    else:
        # Reuse Full's fault-aware treatment only in the isolated fault stage.
        info = report.evaluate(dict(row, mode='Full') if row['name'] == 'Recovery' else row, doc)
        if doc:
            data = doc['report']
            if row['name'] == FOCUS:
                if data['counts']['SELECT'] != 1 or len(data['samples']) != 1:
                    info['review'].append('Expected exactly one initial tune and no channel switches.')
            elif row['phase'] == 'Finished' and row['name'] in (*TS_TARGETS, 'Quick', 'HLS', 'Remote'):
                startup(row, data, info)
            if row['name'] == 'Recovery' and any(
                    s['action'] == 'STEP' and s['outcome'] == 'FAILED' and s['stream'] == 'TS'
                    for s in data['samples']):
                info['review'].append('Failed format transition.')
            if any(s['profile'] != 'BALANCED' for s in data['samples'] if s['player']):
                info['review'].append('The buffer profile changed.')
            if data['droppedFrames']:
                info['review'].append('Check video frame drops against a repeat run.')
            if row['name'] in ('Endurance', 'Guide') and data['counts']['SELECT'] != 1 + len(row['commands']):
                info['review'].append('Unexpected playback selections during continuous playback.')
    info['resources'] = report.resources(row['samples'])
    info['requests'] = compare.latency(c['requestMs'] for c in row['commands']
                                       if 'requestMs' in c and c['stage'] in ('control', 'healthy', 'periodic'))
    info['confirmedMedia'] = sum(bool(c.get('mediaSent')) for c in row['commands'])
    if row['phase'] == 'Finished' and len(row['commands']) != row['expected']:
        info['review'].append('The expected switch schedule did not finish.')
    return info


def summary(run, analyses):
    out = [f'COUCHSIDE LABS IPTV    /    BENCHMARK SUITE {VERSION}    /    ' + run['mode'],
           'Collection  ' + run['status'], 'Player revision  ' + run['source'], 'Last stage  ' + run['last'],
           'Each stage uses a fresh playback session. Resume restarts the interrupted stage.',
           'Times are in milliseconds. Only player events measure rendered video.']
    if run.get('issue'):
        out.append('Stopped  ' + run['issue'])
    if run['mode'] in (FOCUS, CHECK):
        out.append('Startup check only. No fast pass or speed comparison.')
        if run['status'] == 'COLLECTED':
            out.append('Next step    ' + ('Run Check Shield.cmd for five reference switches.'
                       if run['mode'] == FOCUS else 'If the picture stayed smooth, run Compare TS.cmd.'))
        else:
            out.append('Pause testing. Share this ZIP for review before continuing.')
    if run['mode'] == 'Compare TS':
        diff = comparison(run, analyses)
        if diff:
            out += ['', 'TS time saved in ms (reference minus fast, negative means slower)']
            for key, label in METRICS.items():
                out.append(f"{label}    median {diff[key]['medianMs']:+}    p95 {diff[key]['p95Ms']:+}")
        else:
            out.append('Comparison withheld until both passes finish without review flags.')
    for name in run['plan']:
        row = run['stages'].get(name)
        if row is None:
            out += ['', name + '    NOT RUN']
            continue
        info = analyses[name]
        out += ['', name + '    ' + row['status'] + '    ' + row['phase'],
                f"Observed seconds {row['recordedMs']//1000}    Commands {len(row['commands'])}/{row['expected']}"
                f"    Media responses {info['confirmedMedia']}"]
        if focus := row.get('focus'):
            out.append('Suite APK verified    ' + str(focus.get('apkVerified', False)))
            if 'expectedComponent' in focus:
                out.append('Expected    ' + focus['expectedComponent'])
                if 'acquiredMs' in focus:
                    out.append(f"Both foreground checks confirmed in {focus['acquiredMs']} ms")
                out.append(f"Focus polls {focus['polls']}    Last result {focus.get('last', 'unknown')}"
                           f"    Player confirmed {focus.get('playerConfirmed', False)}")
                if focus.get('failure'):
                    out.append('Focus stopped    ' + focus['failure'] + '    See Focus.json')
        if name == 'Control':
            out.append('Recording off by design. Transport and Android counters only.')
        if name == 'Recovery':
            out.append('Deliberate faults here only. Healthy returns are separate selections.')
        if row['checks']:
            out.append('Checks  ' + '   '.join(f'{k}={v}' for k, v in row['checks'].items()))
        for note in row['notes'] + info['review']:
            out.append('Review  ' + note)
        q = info['requests']
        if q:
            out.append(f"PC dispatch to local request    median {q['medianMs']}    p95 {q['p95Ms']}")
        for fmt, group in info['playback'].items():
            q = group['firstFrame']
            times = f"median {q['medianMs']}    p95 {q['p95Ms']}" if q else 'no pictures'
            out.append(f"{fmt} switch to first frame    {group['pictures']}/{group['attempts']}    {times}")
        if 'startup' in info:
            if name in TS_TARGETS:
                out.append(f"TS startup buffer target {TS_TARGETS[name]} ms")
            for key, measurement in info['startup'].items():
                if key != 'elapsedMs':
                    out.append(f"{METRICS[key]}    median {measurement['medianMs']}    p95 {measurement['p95Ms']}")
            out += [f"First frame under 500 ms {info['firstFrameUnder500']}/{row['expected']}"
                    f"    Motion under 1 s {info['underOneSecond']}/{row['expected']}"
                    f"    Slowest motion {info['slowestMotionMs']} ms",
                    f"Switches showing spinner {info['spinnerCount']}/{row['expected']}"]
        for event in info['interventions']:
            out.append(f"{event['case']} {event['stage']}    {event['outcome']}    {event['elapsedMs']}")
        if info['health']:
            h = info['health']
            out += [f"Video drops {h['droppedFrames']}    stalls {h['STALL']}    closed stall ms {h['stallMs']}",
                    f"Reconnects {h['RECONNECT']}    errors {h['ERROR']}    player creations {h['CREATED']}"]
        for label, r in info['resources'].items():
            out.append(f"{label}  {r['samples']} Android samples    peak PSS KB {r['peakPssKB']}"
                       f"    peak sampled CPU % {r['peakCpuPercent']}")
            if 'renderedUI' in r:
                out.append(f"Android UI jank {r['jankyUI']}/{r['renderedUI']} frames")
    out += ['', 'Motion requires two more video buffers and an advancing playback clock after ready.',
            'Spinner time measures the loading animation in the app. No HDMI display timing.',
            'UI jank is separate from video drops. Confirm picture, color, audio and Guide smoothness on the TV.',
            'Collection status describes data coverage. This is not a release verdict.']
    return '\n'.join(out) + '\n'


def write_json(out, name, data):
    out.writestr(name + '.json', json.dumps(data, allow_nan=False, separators=(',', ':')))


class Archive:
    def __init__(self, root, device, mode, hours=0):
        folder = root / 'Results'
        folder.mkdir(exist_ok=True)
        self.pointer = folder / 'last-partial.local'
        self.path = folder / ('Couchside-2-' + datetime.now().strftime('%Y%m%d-%H%M%S-%f') + '.zip')
        # Stays outside the archive. Never upload a device ID.
        self.local = hashlib.sha256((device.serial + ':' + device.build['apk']).encode()).hexdigest()
        self.docs = {}
        if mode == 'Resume':
            self.restore(device)
        else:
            self.run = dict(version=VERSION, mode=mode, hours=hours, plan=plan(mode, hours),
                            apkSha256=device.build['apk'], source=device.build['source'], sdk=int(device.sdk),
                            status='PARTIAL', stages={}, last='Setup')
        self.run.pop('issue', None)
        self.run['status'] = 'PARTIAL'

    def restore(self, device):
        try:
            meta = json.loads(self.pointer.read_text(encoding='ascii'))
            if meta['local'] != self.local or not re.fullmatch(r'Couchside-2-[0-9-]+\.zip', meta['zip']):
                raise ValueError
            path = self.path.parent / meta['zip']
            if digest(path) != meta['sha']:
                raise ValueError
            with zipfile.ZipFile(path) as z:
                prev = json.loads(z.read('run.json'))
                names = plan(prev['mode'], prev['hours'])
                if (prev['plan'] != names or prev['apkSha256'] != device.build['apk']
                        or prev['source'] != device.build['source'] or prev['sdk'] != int(device.sdk)
                        or prev['version'] != VERSION or prev['status'] != 'PARTIAL'):
                    raise ValueError
                completed = {}
                for name in names:
                    row = prev['stages'].get(name)
                    if not row or row['status'] != 'COLLECTED':
                        break
                    doc = None
                    if name != 'Control':
                        doc = report.checked(z.read(name + '/playback-baseline.json').decode('utf-8'), '')
                        if not doc:
                            raise ValueError
                        self.docs[name] = doc
                    if (row['name'] != name or row['phase'] != 'Finished' or row['notes']
                            or analyze(row, doc)['review']):
                        raise ValueError
                    completed[name] = row
                # A short check always starts with a new no-input observation.
                if prev['mode'] in (FOCUS, CHECK):
                    completed.clear()
                    self.docs.clear()
                prev['stages'] = completed
                prev['resumedStages'] = list(completed)
                self.run = prev
        except (ValueError, OSError, KeyError, TypeError, AttributeError, zipfile.BadZipFile, Stop):
            raise Stop('No matching intact checkpoint. Use the original kit and Shield or select an individual test.') from None

    def save(self):
        analyses = {name: analyze(row, self.docs.get(name)) for name, row in self.run['stages'].items()}
        text = summary(self.run, analyses)
        tmp = self.path.with_suffix('.tmp')
        with zipfile.ZipFile(tmp, 'w', zipfile.ZIP_DEFLATED, compresslevel=3) as out:
            out.writestr('Summary.txt', text)
            write_json(out, 'run', self.run)
            write_json(out, 'analysis', analyses)
            write_json(out, 'Focus', {n: row['focus'] for n, row in self.run['stages'].items() if row.get('focus')})
            out.writestr('Selections.csv', selection_csv(self.docs))
            delta = comparison(self.run, analyses)
            if delta:
                write_json(out, 'time-saved-ms', delta)
            for name, doc in self.docs.items():
                write_json(out, name + '/playback-baseline', doc)
        os.replace(tmp, self.path)
        if self.run['status'] == 'PARTIAL':
            tmp = self.pointer.with_suffix('.tmp')
            tmp.write_text(json.dumps(dict(local=self.local, zip=self.path.name, sha=digest(self.path))),
                           encoding='ascii')
            os.replace(tmp, self.pointer)
        elif self.pointer.exists() and self.path.name in self.pointer.read_text(encoding='ascii'):
            self.pointer.unlink()
        return text
