"""Check a Couchside playback-baseline.json locally. Never print fields from an unvalidated file."""
import json
import sys
from collections import Counter
from pathlib import Path

MEDIA = {'LIVE', 'VOD', 'TILE'}
STREAM = {'HLS', 'TS', 'FILE', 'UNKNOWN'}
PROFILE = {'BALANCED', 'STEADY', 'LOW_LATENCY', 'SMALL'}
ACTION = {'STEP', 'FULL', 'PREVIEW', 'VOD', 'RETRY', 'RESUME', 'TILE'}
OUTCOME = {'FIRST_FRAME', 'AUDIO_ONLY', 'CANCELLED', 'FAILED'}
EVENT = OUTCOME | set('CREATED ATTACHED SELECT OPEN PREPARE READY FALLBACK ERROR RECONNECT '
                      'STALL RECOVERED STALL_ENDED DROPS UNDERRUN STOP RELEASE'.split())


def check(condition):
    if not condition:
        raise ValueError('Invalid playback report')


def fields(row, numbers='', enums=None, required=()):
    enums = enums or {}
    check(isinstance(row, dict) and set(required).issubset(row))
    check(set(row) <= set(numbers.split()) | set(enums))
    for key, choices in enums.items():
        check(row.get(key) in choices)
    for key in row.keys() - enums.keys():
        check(type(row[key]) is int and row[key] >= 0)


def decode(raw):
    def unique(pairs):
        result = dict(pairs)
        check(len(result) == len(pairs))
        return result

    return json.loads(raw, object_pairs_hook=unique)


def load(path):
    return decode(Path(path).read_text(encoding='utf-8'))


def verify(data):
    check(isinstance(data, dict) and type(data.get('version')) is int)
    check(isinstance(data.get('retainedFrameStats'), list))
    check(set(data) == {'version', 'report', 'retainedFrameStats'} and data['version'] == 1)
    report = data['report']
    totals = 'durationMs pending stallMs droppedFrames evictedEvents evictedSamples'
    check(isinstance(report, dict) and set(report) == set(totals.split()) | {'samples', 'counts', 'events'})
    fields({key: report[key] for key in totals.split()}, totals)
    counts = report['counts']
    check(isinstance(counts, dict) and set(counts) == EVENT)
    fields(counts, ' '.join(EVENT))
    check(counts['SELECT'] == sum(counts[k] for k in OUTCOME) + report['pending'])
    samples, events = report['samples'], report['events']
    check(isinstance(samples, list) and len(samples) <= 1024)
    check(isinstance(events, list) and len(events) <= 120)
    check(len(samples) + report['evictedSamples'] == counts['SELECT'] - report['pending'])
    check(len(events) + report['evictedEvents'] == sum(counts.values()))
    common = dict(media=MEDIA, stream=STREAM, profile=PROFILE)
    for ev in events:
        fields(ev, 'atMs player selection attempt value bufferedMs', dict(common, type=EVENT),
               ('atMs', 'player', 'selection', 'attempt'))
    check(all(a['atMs'] <= b['atMs'] for a, b in zip(events, events[1:])))
    check(all(ev['atMs'] <= report['durationMs'] for ev in events))
    retained = Counter(ev['type'] for ev in events)
    check(all(retained[k] <= counts[k] for k in EVENT))
    groups = {}
    for row in samples:
        fields(row, 'selection retryOf player startMs prepareMs readyMs elapsedMs attempts tsTargetMs motionMs spinnerMs',
               dict(common, action=ACTION, outcome=OUTCOME),
               ('selection', 'player', 'startMs', 'elapsedMs', 'attempts'))
        check(0 < row['selection'] <= counts['SELECT'])
        check(row['startMs'] + row['elapsedMs'] <= report['durationMs'])
        if 'tsTargetMs' in row:
            check(row['stream'] == 'TS' and row['tsTargetMs'] in {600, 3000})
        for key in ('readyMs', 'motionMs', 'spinnerMs'):
            if key in row:
                check(row['startMs'] + row[key] <= report['durationMs'])
        if 'motionMs' in row:
            check(row['outcome'] == 'FIRST_FRAME' and 'readyMs' in row)
            check(max(row['readyMs'], row['elapsedMs']) <= row['motionMs'])
        if 'retryOf' in row:
            check(row['action'] == 'RETRY' and 0 < row['retryOf'] < row['selection'])
        if row['outcome'] in {'FIRST_FRAME', 'AUDIO_ONLY'}:
            check(row['player'] > 0 and row['attempts'] > 0)
        if row['outcome'] == 'FIRST_FRAME':
            key = (row['media'], row['action'], row['stream'], row['profile'])
            groups.setdefault(key, []).append(row['elapsedMs'])
    check(len(set(row['selection'] for row in samples)) == len(samples))
    completed = Counter(row['outcome'] for row in samples)
    check(all(completed[k] <= counts[k] for k in OUTCOME))
    for group in data['retainedFrameStats']:
        fields(group, 'frames medianMs p95Ms', dict(common, action=ACTION), ('frames','medianMs','p95Ms'))
        key = (group['media'], group['action'], group['stream'], group['profile'])
        check(key in groups)
        values = sorted(groups.pop(key))
        n = len(values)
        check(group['frames'] == n and group['medianMs'] == values[(n-1)//2])
        check(group['p95Ms'] == values[(95*n+99)//100-1])
    check(not groups)
    return report


if __name__ == '__main__':
    if len(sys.argv) != 2:
        sys.exit('Usage: python3 verify.py playback-baseline.json')
    try:
        document = load(sys.argv[1])
        report = verify(document)
    except (OSError, ValueError, KeyError, TypeError, AttributeError, RecursionError):
        sys.exit('Rejected. Check the report schema, counters and fields.')
    print('Whole-run event counts', report['counts'])
    print('Pending', report['pending'], 'Closed stall time (ms)', report['stallMs'],
          'Video frames dropped', report['droppedFrames'])
    print('Events evicted', report['evictedEvents'], 'Samples evicted', report['evictedSamples'])
    for group in document['retainedFrameStats']:
        print('Retained frame statistics', group)
    if report['pending'] or report['evictedSamples'] or not report['samples']:
        sys.exit('Incomplete run. Capture another batch before comparing builds.')
