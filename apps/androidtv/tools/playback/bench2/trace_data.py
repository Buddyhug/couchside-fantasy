"""Read only scheduling fields of the Android 11 Perfetto protobuf on the PC.

No dependencies, text decoding or packet dumps. Only aggregate numbers leave
this module. Reference: perfetto/protos/perfetto/trace/ftrace/{ftrace_event,
ftrace_event_bundle,sched}.proto. The capture explicitly disables compact_sched.
"""
from math import ceil

MAX_BYTES = 32 * 1024 * 1024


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


def inspect(data, pid):
    """Require actual sched_switch events for the verified suite main thread."""
    if not 0 < len(data) <= MAX_BYTES or pid <= 0:
        raise ValueError('Invalid trace size or target')
    first, last, switches, lost = 1 << 64, 0, 0, 0
    events = []
    for tag, packet in fields(memoryview(data)):
        if tag != 1:
            raise ValueError('Expected Trace.packet')
        for key, bundle in fields(packet):
            if key != 1:  # TracePacket.ftrace_events
                continue
            for number, event in fields(bundle):
                if number == 3 and event:
                    lost += 1
                if number != 2:
                    continue
                row = dict(fields(event))
                if 4 not in row and 20 not in row:
                    continue
                stamp = row.get(1)
                if not isinstance(stamp, int):
                    raise ValueError('Missing ftrace clock')
                if 4 in row:  # sched_switch.next_pid
                    switches += 1
                    first, last = min(stamp, first), max(stamp, last)
                    if dict(fields(row[4])).get(6) == pid:
                        events.append((stamp, 'run'))
                elif dict(fields(row[20])).get(2) == pid:  # sched_waking.pid
                    events.append((stamp, 'wake'))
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
                mainThreadRuns=runs, lostEventBundles=lost)
    if waits and not lost:
        waits.sort()
        info.update(wakeSamples=len(waits), wakeToRunP95Ms=round(waits[ceil(.95*len(waits))-1]/1e6, 3),
                    wakeToRunMaxMs=round(waits[-1]/1e6, 3))
    return info
