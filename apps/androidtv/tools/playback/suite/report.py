"""Build the single export. Only validated, allowlisted device counters ever enter it."""
from collections import defaultdict
from datetime import datetime
import json
import os
import time
import zipfile

import compare
import verify
from . import APK, BUILD, SOURCE

VERSION = 1


def checked(raw, old):
    if not raw or raw == old or len(raw) > 2_000_000:
        return None
    try:
        doc = verify.decode(raw)
        verify.verify(doc)
        return doc
    except (ValueError, KeyError, IndexError, TypeError, AttributeError, RecursionError):
        return None


def evaluate(run, doc):
    """Join only a complete, ordered series. Never label HTTP receipts as rendered frames."""
    flags = []
    result = dict(review=flags, playback={}, health={}, interventions=[])
    if doc is None:
        flags.append('No fresh recording collected.')
        return result
    data = verify.verify(doc)
    result['health'] = compare.totals(doc)
    if any(s['media'] != 'LIVE' for s in data['samples']):
        flags.append('A different player was active in the live recording.')
    if data['pending'] or data['evictedSamples']:
        flags.append('Recorder has pending or evicted selections.')
    if data['durationMs'] + 2000 < run.get('recordedMs', 0):
        flags.append('Recording is shorter than the scheduled playback.')
    if not data['samples'] or not any(s['media'] == 'LIVE' and s['outcome'] == 'FIRST_FRAME'
                                      for s in data['samples']):
        flags.append('No live first frame recorded.')
    observed = sorted((r for r in data['samples'] if r['action'] == 'STEP' and r['media'] == 'LIVE'),
                      key=lambda r: r['selection'])
    expected = [r for r in run['commands'] if r['stage'] != 'control']
    result.update(expectedSteps=len(expected), observedSteps=len(observed))
    if len(expected) != len(observed) or data['evictedSamples']:
        flags.append('Live STEP counts do not match. Pairing withheld.')
        return result
    if len(observed) > 1 and all('sentAtMs' in task for task in expected):
        # Compare relative schedules only. The PC and Shield have different clock origins.
        skew = max(abs((t['sentAtMs'] - expected[0]['sentAtMs']) -
                       (s['startMs'] - observed[0]['startMs'])) for t, s in zip(expected, observed))
        result['maxScheduleSkewMs'] = skew
        if skew > 3000:
            flags.append('Device and PC switch schedules diverged. Pairing withheld.')
            return result
    players = {row['player'] for row in observed if row['player']}
    if len(players) > 1 or data['counts']['CREATED'] > 1:
        flags.append('More than one player observed in the playback run.')
    groups = defaultdict(list)
    for task, sample in zip(expected, observed):
        if task['stage'] in ('fault', 'restore'):
            result['interventions'].append(dict(case=task['case'], stage=task['stage'],
                                                outcome=sample['outcome'], elapsedMs=sample['elapsedMs']))
            if task['stage'] == 'restore' and sample['outcome'] != 'FIRST_FRAME':
                flags.append('A healthy return after a fault did not render.')
            continue
        if sample['profile'] != 'BALANCED' or sample['stream'] != task['format']:
            flags.append('Buffer or format mismatch. Timing comparison withheld.')
            return result
        if task['stage'] == 'transition':
            if sample['outcome'] != 'FIRST_FRAME':
                flags.append('A format transition did not render.')
            continue
        groups[sample['stream']].append(sample)
    for fmt, rows in groups.items():
        frames = [r['elapsedMs'] for r in rows if r['outcome'] == 'FIRST_FRAME']
        result['playback'][fmt] = dict(attempts=len(rows), pictures=len(frames),
                                       firstFrame=compare.latency(frames))
        if len(frames) != len(rows):
            flags.append('Missing first frames during healthy ' + fmt + ' switches.')
    if run['mode'] != 'Full' and any(data['counts'][k] for k in ('STALL', 'ERROR', 'RECONNECT', 'FAILED')):
        flags.append('Stall, error, reconnect or failure during a healthy recording.')
    return result


def resources(samples):
    grouped = defaultdict(list)
    for row in samples:
        grouped[row['stage']].append(row)
    out = {}
    for label, rows in grouped.items():
        mem = [r['total_pss_kb'] for r in rows]
        cpu = [r['cpu_percent'] for r in rows if r.get('cpu_percent') is not None]
        counts = [r['ui_frames'] for r in rows]
        jank = [r.get('ui_janky_frames') for r in rows]
        item = dict(samples=len(mem), startPssKB=mem[0], peakPssKB=max((v for v in mem if v is not None), default=None), endPssKB=mem[-1],
                    cpuSamples=len(cpu), peakCpuPercent=max(cpu, default=None))
        if len(rows) >= 2 and None not in counts + jank and all(
                a <= b for series in (counts, jank) for a, b in zip(series, series[1:])):
            item.update(renderedUI=counts[-1] - counts[0], jankyUI=jank[-1] - jank[0])
        out[label] = item
    return out


def summary(run, analysis, secondary):
    lines = [f'COUCHSIDE LABS IPTV   /   BUILD {BUILD}   /   ' + run['mode'].upper(),
             'Capture status  ' + run['status'], 'Last stage  ' + run['stage'],
             'Planned hours  ' + str(run['hours']) if run['hours'] else '',
             'Active test seconds  ' + str(run.get('recordedMs', 0) // 1000), '']
    for issue in run['notes'] + analysis['review']:
        lines.append('Review  ' + issue)
    if run['mode'] == 'Full':
        lines.append('Recovery requests include deliberate errors. Whole-run totals include these faults.')
    lines += ['', f'PLAYER TIMING   /   selection to first frame inside Build {BUILD}']
    for fmt, item in analysis['playback'].items():
        stat = item['firstFrame']
        detail = f"median {stat['medianMs']} ms, p95 {stat['p95Ms']} ms" if stat else 'no pictures'
        lines.append(f"{fmt}   {item['pictures']}/{item['attempts']} pictures   {detail}")
    h = analysis['health']
    if h:
        lines += [f"Whole recording   {h['STALL']} stalls, {h['stallMs']} ms in closed stalls, "
                  f"{h['droppedFrames']} dropped frames, {h['RECONNECT']} reconnects, {h['ERROR']} errors"]
    for event in analysis['interventions']:
        lines.append(f"{event['case']}  {event['stage']}  {event['outcome']}  {event['elapsedMs']} ms")
    if secondary:
        lines.append('Supplemental recovery recording included.')
    lines += ['', 'ANDROID SAMPLES   /   memory and process CPU']
    for label, r in analysis['resources'].items():
        cpu = str(r['peakCpuPercent']) + '%' if r['cpuSamples'] else 'unavailable'
        values = [r[k] for k in ('startPssKB', 'peakPssKB', 'endPssKB')]
        memory = ' / '.join(str(v) if v is not None else '-' for v in values)
        lines.append(f"{label}   {r['samples']} samples   PSS start / peak / end (KB) "
                     f"{memory}   peak sampled CPU {cpu}")
        if 'renderedUI' in r:
            lines.append(f"  Android UI counter change   {r['jankyUI']} janky / {r['renderedUI']} frames")
    if run['observations']:
        lines += ['', 'TV OBSERVATIONS']
        for question, answer in run['observations'].items():
            lines.append(str(question) + '   ' + {True: 'yes', False: 'no', None: 'unsure'}.get(answer, str(answer)))
    lines += ['', 'LOCAL FEED   /   PC key dispatch to first playlist or transport request']
    for stage, q in analysis['requestTiming'].items():
        if q:
            lines.append(f"{stage}   median {q['medianMs']} ms, p95 {q['p95Ms']} ms")
    lines += ['', 'HTTP requests cannot establish a visible picture or playback quality.',
              'Android UI counters are separate from video frame drops. Verify picture and sound on the TV.',
              'A completed collection is not a release verdict. Send this ZIP and any observations in chat.']
    return '\n'.join(lines) + '\n'


class Results:
    def __init__(self, root, mode, hours, sdk):
        folder = root / 'Results'
        folder.mkdir(exist_ok=True)
        stamp = datetime.now().strftime('%Y%m%d-%H%M%S-%f')
        self.path = folder / f'Couchside-{BUILD}-{mode}-{stamp}.zip'
        self.start = time.monotonic()
        self.run = dict(suiteVersion=VERSION, build=BUILD, source=SOURCE, apkSha256=APK, sdk=int(sdk),
                        mode=mode, hours=hours, status='PARTIAL', stage='setup', notes=[],
                        samples=[], commands=[], observations={}, feed={})
        self.docs = {}

    def ms(self):
        return round((time.monotonic() - self.start) * 1000)

    def save(self):
        run = self.run
        run['elapsedMs'] = self.ms()
        info = evaluate(run, self.docs.get('playback-baseline'))
        info['resources'] = resources(run['samples'])
        groups = defaultdict(list)
        for cmd in run['commands']:
            if cmd.get('requestMs') is not None and cmd['stage'] in ('control', 'healthy', 'periodic'):
                groups[cmd['stage'] + '-' + cmd['format']].append(cmd['requestMs'])
        info['requestTiming'] = {k: compare.latency(v) for k, v in groups.items()}
        text = summary(run, info, 'recovery' in self.docs)
        tmp = self.path.with_suffix('.tmp')
        with zipfile.ZipFile(tmp, 'w', zipfile.ZIP_DEFLATED, compresslevel=3) as z:
            z.writestr('Summary.txt', text)
            for key, value in {'run': run, 'analysis': info, **self.docs}.items():
                z.writestr(key + '.json', json.dumps(value, allow_nan=False, separators=(',', ':')))
        os.replace(tmp, self.path)
        return text
