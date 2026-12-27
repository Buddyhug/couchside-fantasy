"""Compare two complete, matched Couchside v1 batches. Print only validated, aggregate data."""
import argparse
import json
import re
import sys
from collections import Counter, defaultdict

from verify import load, verify


class Unmatched(ValueError):
    """Messages must be constant strings. Never echo a report field, file name or build identifier."""


def batch(document):
    report = verify(document)
    samples = report['samples']
    if report['pending'] or report['evictedSamples'] or not samples:
        raise Unmatched('Incomplete batch. Export after all outcomes and before sample eviction.')
    # Zero is the placeholder for a key press superseded before reaching a player.
    live = {row['player'] for row in samples + report['events'] if row['media'] == 'LIVE' and row['player']}
    live_only = all(row['media'] == 'LIVE' for row in samples + report['events'])
    if len(live) > 1 or (live_only and report['counts']['CREATED'] > 1):
        raise Unmatched('Live player changed during a run. Capture one continuous session.')
    if any(row['player'] == 0 and row['outcome'] != 'CANCELLED' for row in samples):
        raise Unmatched('Missing player identity.')
    profiles = {row['profile'] for row in samples if row['player']}
    if len(profiles) != 1:
        raise Unmatched('Capture a separate batch for each buffer preset.')
    groups = defaultdict(list)
    for row in samples:
        if row['outcome'] in ('FIRST_FRAME', 'AUDIO_ONLY') and (
                'prepareMs' not in row or row['prepareMs'] > row['elapsedMs']):
            raise Unmatched('Missing or invalid time from selection to preparation.')
        groups[row['media'], row['action'], row['stream']].append(row)
    return profiles.pop(), groups


def latency(times):
    values = sorted(times)
    n = len(values)
    if not n:
        return None
    # Match the app's lower median and nearest-rank p95.
    return {'medianMs': values[(n - 1) // 2], 'p95Ms': values[(95 * n + 99) // 100 - 1]}


def summarize(rows):
    outcomes = Counter(row['outcome'] for row in rows)
    frames = [row for row in rows if row['outcome'] == 'FIRST_FRAME']
    return dict(selections=len(rows), frames=len(frames), audioOnly=outcomes['AUDIO_ONLY'],
                failed=outcomes['FAILED'], cancelled=outcomes['CANCELLED'],
                multipleAttempts=sum(row['attempts'] > 1 for row in rows),
                picture=latency(row['elapsedMs'] for row in frames),
                prepare=latency(row['prepareMs'] for row in frames))


def totals(document):
    report = document['report']
    return {key: report[key] for key in ('durationMs', 'stallMs', 'droppedFrames', 'evictedEvents')} | {
        key: report['counts'][key] for key in ('CREATED', 'ATTACHED', 'OPEN', 'PREPARE', 'FALLBACK',
                                               'RECONNECT', 'ERROR', 'STALL', 'UNDERRUN')}


def compare(before, after, builds, mode='build'):
    # V1 deliberately keeps build and device identity out of the report.
    if len(builds) != 2 or not all(re.fullmatch('[a-fA-F0-9]{7,40}', value) for value in builds):
        raise Unmatched('Supply both Git commit IDs from the run notes.')
    a, b = [value.lower() for value in builds]
    same_build = a.startswith(b) or b.startswith(a)
    first, left = batch(before)
    second, right = batch(after)
    if mode == 'build':
        if same_build or first != second:
            raise Unmatched('Build comparison requires distinct commits and one shared preset.')
    elif mode == 'preset':
        if not same_build or first == second:
            raise Unmatched('Preset comparison requires one commit and two different presets.')
    else:
        raise Unmatched('Unknown comparison mode.')
    if left.keys() != right.keys() or any(len(left[k]) != len(right[k]) for k in left):
        raise Unmatched('Selection counts differ by media, action or stream. Match batches before comparing.')
    result = []
    for key in sorted(left):
        old, new = summarize(left[key]), summarize(right[key])
        delta = {}
        for metric in ('picture', 'prepare'):
            delta[metric] = None
            if old[metric] and new[metric]:
                delta[metric] = {k: new[metric][k] - v for k, v in old[metric].items()}
        result.append(dict(media=key[0], action=key[1], stream=key[2], before=old, after=new,
                           change=delta, unequalFrameCounts=old['frames'] != new['frames']))
    return dict(mode=mode, presets=[first, second], before=totals(before), after=totals(after), groups=result)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('before')
    parser.add_argument('after')
    parser.add_argument('--builds', nargs=2, required=True, metavar=('BEFORE_SHA', 'AFTER_SHA'))
    parser.add_argument('--mode', choices=('build', 'preset'), default='build')
    args = parser.parse_args()
    try:
        result = compare(load(args.before), load(args.after), args.builds, args.mode)
    except Unmatched as reason:
        sys.exit(str(reason))
    except (OSError, ValueError, KeyError, TypeError, AttributeError, RecursionError):
        sys.exit('Rejected. Check the report schema, counters and fields.')
    print(json.dumps(result, indent=2))


if __name__ == '__main__':
    main()
