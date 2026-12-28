"""Foreground checks for SuiteActivity. Keep only fixed classifications, never ADB text."""
import re
import time

from suite.device import Stop

GRACE = 15
POLL = .35
RESUMED = re.compile(r'\b(mResumedActivity|topResumedActivity)\s*[:=]\s*')
WINDOW = re.compile(r'\b(mCurrentFocus)\s*[:=]\s*')
SYSTEM = re.compile(r'\b(?:com\.android\.(?:systemui|permissioncontroller|packageinstaller)|'
                    r'com\.google\.android\.permissioncontroller|PermissionController|StatusBar|'
                    r'NotificationShade|Keyguard|GlobalActions)\b', re.I)
DIALOG = re.compile(r'\b(?:dialog|application error|application not responding|crash|anr)\b', re.I)

REASONS = {
    'missing': 'No recognized foreground field in Android output.',
    'null': 'Android reports no foreground owner yet.',
    'unknown': 'Unrecognized foreground record format.',
    'other': 'Another activity or window is in front.',
    'other-couchside': 'A different Couchside component is in front.',
    'system': 'A system window or permission prompt may be in front.',
    'dialog': 'Possible dialog or application error window.',
    'conflict': 'Android returned conflicting foreground records.',
    'no-process': 'The suite process was not found.',
    'gone': 'The suite process disappeared or became unavailable.',
    'changed': 'The suite process restarted.',
    'unstable': 'Could not confirm stable foreground ownership.',
    'app-rejected': 'The suite activity itself reported no window focus.',
    'adb': 'Could not read foreground information over USB.',
}


class FocusStop(Stop):
    """No more input or report requests after failed foreground verification."""


def classify(value, component, kind):
    # Match the actual owner field. A dialog title can mention the suite component.
    if value == 'null':
        return 'null'
    record = re.fullmatch(kind + r'\{\S+\s+u\d+\s+([^{}]+)\}(?:\s+.*)?', value)
    if record:
        owner = record[1].strip()
        if owner == component or (kind == 'ActivityRecord' and
                                  re.fullmatch(re.escape(component) + r'\s+t-?\d+(?:\s+.*)?', owner)):
            return 'suite'
    if DIALOG.search(value):
        return 'dialog'
    if SYSTEM.search(value):
        return 'system'
    if record and re.match(r'[\w.]+/[\w.$]+(?:\s|$)', record[1]):
        return 'other-couchside' if re.match(r'com\.buddyhug\.couchside[./]', record[1]) else 'other'
    return 'unknown'


def classify_dump(raw, field, component):
    groups = {}
    kind = 'Window' if field is WINDOW else 'ActivityRecord'
    for line in raw.splitlines():
        for match in field.finditer(line):
            result = classify(line[match.end():].strip(), component, kind)
            groups[result] = groups.get(result, 0) + 1
    status = 'conflict' if len(groups) > 1 else next(iter(groups), 'missing')
    return status, groups


class Foreground:
    def __init__(self, component, trace):
        self.component = component
        self.start = time.monotonic()
        self.pid = None
        self.trace = trace
        trace.update(expectedComponent=component, graceMs=GRACE * 1000, polls=0, history=[])

    def elapsed(self):
        return round((time.monotonic() - self.start) * 1000)

    def record(self, reason, **fields):
        history = self.trace['history']
        state = dict(result=reason, **fields)
        if not history or history[-1]['state'] != state:
            # Preserve initial acquisition and recent transitions, even on a long run.
            if len(history) >= 48:
                del history[1]
            history.append(dict(atMs=self.elapsed(), state=state, count=0))
        history[-1]['count'] += 1
        self.trace['last'] = reason

    def failure(self, reason):
        self.trace['failure'] = reason
        return FocusStop(REASONS[reason] + ' See Focus.json in the results ZIP.')

    def check(self, shell, deadline=None):
        """One observation. Only the caller's initial acquisition loop may retry."""
        def read(*args, optional=False):
            remaining = 30 if deadline is None else deadline - time.monotonic()
            if remaining <= 0:
                raise self.timeout()
            try:
                return shell(*args, optional=optional, timeout=remaining)
            except Stop as exc:
                if deadline is not None and time.monotonic() >= deadline:
                    raise self.timeout() from exc
                self.record('adb')
                raise self.failure('adb') from exc

        self.trace['polls'] += 1
        pid = read('pidof', '-s', self.component.split('/')[0], optional=True)
        if not re.fullmatch('[1-9][0-9]*', pid):
            reason = 'gone' if self.pid else 'no-process'
            self.record(reason)
            if self.pid or deadline is None:
                raise self.failure(reason)
            return False
        if self.pid and pid != self.pid:
            self.record('changed')
            raise self.failure('changed')
        self.pid = pid
        active, activities = classify_dump(read('dumpsys', 'activity', 'activities'), RESUMED, self.component)
        window, windows = classify_dump(read('dumpsys', 'window'), WINDOW, self.component)
        reason = window if window != 'suite' else active
        self.record(reason, resumed=activities, windows=windows)
        if reason != 'suite' and deadline is None:
            raise self.failure(reason)
        return reason == 'suite'

    def timeout(self):
        reason = self.trace.get('last')
        return self.failure(reason if reason in REASONS else 'unstable')

    def acquire(self, shell):
        """Require two consecutive exact matches, including both independent Android views."""
        deadline = self.start + GRACE
        consecutive = 0
        while time.monotonic() < deadline:
            consecutive = consecutive + 1 if self.check(shell, deadline) else 0
            if consecutive == 2 and time.monotonic() <= deadline:
                self.trace['acquiredMs'] = self.elapsed()
                return
            time.sleep(max(0, min(POLL, deadline - time.monotonic())))
        raise self.timeout()
