"""Build an ephemeral one-second TS candidate in a hosted runner's scratch directory."""
import json
import os
from pathlib import Path
import shutil
import subprocess
import tempfile

from matched_kit import TOOLS, digest, verify


def substitute(path, before, after):
    original = path.read_text(encoding='utf-8')
    if original.count(before) != 1:
        raise ValueError('Unexpected source revision for ' + path.name)
    path.write_text(original.replace(before, after), encoding='utf-8')


def build(kit):
    if os.environ.get('GITHUB_ACTIONS') != 'true' or os.environ.get('RUNNER_ENVIRONMENT') != 'github-hosted':
        raise SystemExit('Temporary hosted experiment only')
    verify(kit)
    with tempfile.TemporaryDirectory(dir=os.environ['RUNNER_TEMP']) as scratch:
        project = Path(scratch) / 'androidtv'
        shutil.copytree(TOOLS.parents[1], project)
        rules = project / 'core/src/main/kotlin/com/buddyhug/couchside/core/LoadRules.kt'
        substitute(rules, 'const val TS_START_MS = 600', 'const val TS_START_MS = 1000')
        subprocess.run(['./gradlew', ':app:assembleSuite', '--console=plain'], cwd=project, check=True)
        output = project / 'app/build/outputs/apk/suite'
        device = kit / 'device'
        shutil.copyfile(output / 'app-suite.apk', device / 'app-suite.apk')
        shutil.copyfile(output / 'baselineProfiles/1/app-suite.dm', device / 'app-suite.dm')

    # The scratch verifier accepts exactly the candidate and reference. The distributed
    # runner and its schema stay pinned to the original 600 and 3000 ms pair.
    substitute(kit / 'verify.py', "row['tsTargetMs'] in {600, 3000}", "row['tsTargetMs'] in {1000, 3000}")
    substitute(kit / 'bench2/results.py', "'TS fast': 600, 'TS': 600", "'TS fast': 1000, 'TS': 1000")
    substitute(kit / 'bench2/results.py', "VERSION = '2.1.1'", "VERSION = '2.1.1-emulator-1000'")
    metadata = dict(source=os.environ['GITHUB_SHA'], apk=digest(device / 'app-suite.apk'),
                    dm=digest(device / 'app-suite.dm'))
    (kit / 'build.json').write_text(json.dumps(metadata), encoding='ascii')



if __name__ == '__main__':
    build(Path.cwd())
