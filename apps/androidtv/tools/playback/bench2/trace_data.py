"""Read only scheduling fields of the Android 11 Perfetto protobuf on the PC.

No dependencies, text decoding or packet dumps. Only aggregate numbers leave
this module. Reference: perfetto/protos/perfetto/trace/ftrace/{ftrace_event,
ftrace_event_bundle,sched}.proto. Accept both regular and compact scheduling.
"""
from itertools import accumulate
from math import ceil
import mmap

# Shield R2 produced ~1.15 MiB/s without compact scheduling. At that rate
# even the full 90-second safety window fits inside this bounded file.
MAX_BYTES = 128 * 1024 * 1024


def inspect_file(path, pid):
    """Map the PC file read-only instead of copying the entire trace onto the heap."""
    with path.open('rb') as raw, mmap.mmap(raw.fileno(), 0, access=mmap.ACCESS_READ) as data:
        try:
            return inspect(data, pid)
        except (ValueError, TypeError):
            # Drop the parser traceback and any outstanding views before unmapping.
            pass
    raise ValueError('Invalid scheduler trace')


def varint(data, pos):
    value = 0
    for shift in range(0, 64, 7):
        if pos >= len(data):
            break
        byte = data[pos]
        pos += 1
        value |= (byte & 127) << shift
        if byte < 128 and value < 1 << 64:
            return value, pos
    raise ValueError('Invalid protobuf integer')


def fields(data):
    if not isinstance(data, memoryview):
        raise ValueError('Expected embedded message')
    pos = 0
    while pos < len(data):
        tag, pos = varint(data, pos)
        field, wire = tag >> 3, tag & 7
        if not 0 < field < 1 << 29 or wire not in (0, 1, 2, 5):
            raise ValueError('Invalid protobuf field')
        if wire == 0:
            value, pos = varint(data, pos)
        else:
            if wire == 2:
                size, pos = varint(data, pos)
            else:
                size = 8 if wire == 1 else 4
            if pos + size > len(data):
                raise ValueError('Truncated protobuf field')
            value = data[pos:pos + size]
            pos += size
        yield field, value


def packed(data):
    """Read packed varints lazily, accepting an unpacked field as well."""
    if isinstance(data, int):
        yield data
        return
    pos = 0
    while pos < len(data):
        value, pos = varint(data, pos)
        yield value


def compact_events(message):
    """CompactSched keeps separate delta clocks per bundle and per event type."""
    columns = {1: [], 3: [], 7: [], 8: []}
    for tag, value in fields(message):
        if tag in columns:
            columns[tag].append(value)

    def values(tag):
        for chunk in columns[tag]:
            yield from packed(chunk)

    for clock, target, kind in ((1, 3, 'run'), (7, 8, 'wake')):
        for stamp, tid in zip(accumulate(values(clock)), values(target), strict=True):
            if stamp >= 1 << 64:
                raise ValueError('Invalid compact clock')
            yield stamp, tid, kind


def scheduling(number, event):
    if number == 4:
        yield from compact_events(event)
    elif number == 2:
        row = dict(fields(event))
        if 4 in row or 20 in row:
            stamp = row.get(1)
            if not isinstance(stamp, int):
                raise ValueError('Missing ftrace clock')
            if 4 in row:
                yield stamp, dict(fields(row[4])).get(6), 'run'
            else:
                yield stamp, dict(fields(row[20])).get(2), 'wake'


def inspect(data, pid):
    """Require actual sched_switch events for the verified suite main thread."""
    if not 0 < len(data) <= MAX_BYTES or pid <= 0:
        raise ValueError('Invalid trace size or target')
    first, last, switches, lost = 1 << 64, 0, 0, 0
    events = []
    compact = 0
    for tag, packet in fields(memoryview(data)):
        if tag != 1:
            raise ValueError('Expected Trace.packet')
        for key, bundle in fields(packet):
            if key != 1:  # TracePacket.ftrace_events
                continue
            for number, event in fields(bundle):
                if number == 3 and event:
                    lost += 1
                if number == 4:
                    compact += 1
                for stamp, tid, kind in scheduling(number, event):
                    if kind == 'run':
                        switches += 1
                        first, last = min(stamp, first), max(stamp, last)
                    if tid == pid:
                        events.append((stamp, kind))
    if not switches or not any(action == 'run' for _, action in events):
        raise ValueError('Missing suite scheduling events')
    # Per-CPU packets arrive out of order. Match a wake only to the next run.
    waits = []
    pending = None
    runs = 0
    for stamp, action in sorted(events):
        if action == 'wake':
            pending = stamp
        else:
            runs += 1
            if pending is not None:
                waits.append(stamp - pending)
                pending = None
    info = dict(bytes=len(data), schedSpanMs=round((last-first)/1e6), schedSwitches=switches,
                mainThreadRuns=runs, lostEventBundles=lost, compactBundles=compact)
    if waits and not lost:
        waits.sort()
        info.update(wakeSamples=len(waits), wakeToRunP95Ms=round(waits[ceil(.95*len(waits))-1]/1e6, 3),
                    wakeToRunMaxMs=round(waits[-1]/1e6, 3))
    return info
