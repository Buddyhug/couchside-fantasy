import struct
import tempfile
import unittest
import zipfile
import zlib
from pathlib import Path
from unittest.mock import patch

from check_test_build import PACKAGE, check_identity, check_profile, inspect

BADGING = (f"package: name='{PACKAGE}'\napplication-label:'Couchside Labs'\n"
           "leanback-launchable-activity: name='com.buddyhug.couchside.MainActivity'")
MANIFEST = f'package="{PACKAGE}"\nE: profileable\nandroid:authorities(0x01010018)="{PACKAGE}.androidx-startup"'


class BuildCheckTest(unittest.TestCase):
    def test_reject_shared_install_or_debug_permissions(self):
        check_identity(BADGING, MANIFEST)
        for unsafe in ('android:sharedUserId', 'android:debuggable', 'permission.WRITE_EPG_DATA',
                       'android:authorities="another.provider"', 'KaraokeHandoverProvider'):
            with self.assertRaises(ValueError):
                check_identity(BADGING, MANIFEST + '\n' + unsafe)
        with self.assertRaises(ValueError):
            check_identity(BADGING.replace('.benchmark', ''), MANIFEST)

    def test_previous_test_label_only_accepted_as_a_predecessor(self):
        previous = BADGING.replace('Couchside Labs', 'Couchside 2.0 Test')
        with self.assertRaises(ValueError):
            check_identity(previous, MANIFEST)
        check_identity(previous, MANIFEST, allow_legacy=True)
        with self.assertRaises(ValueError):
            check_identity(BADGING.replace('Couchside Labs', 'Couchside'), MANIFEST, allow_legacy=True)

    def test_verify_corresponding_dex_and_reject_swapped_profile(self):
        with tempfile.TemporaryDirectory() as folder:
            apk, dm = Path(folder) / 'app.apk', Path(folder) / 'app.dm'
            dex = bytes(88) + struct.pack('<I', 21)
            with zipfile.ZipFile(apk, 'w') as output:
                output.writestr('classes.dex', dex)
            for crc in (zlib.crc32(dex), 0):
                body = struct.pack('<HHIII', 11, 1, 2, crc, 21) + b'classes.dex'
                payload = zlib.compress(body)
                header = b'pro\x00010\x00\x01' + struct.pack('<II', len(body), len(payload))
                with zipfile.ZipFile(dm, 'w') as output:
                    output.writestr('primary.prof', header + payload)
                if crc:
                    check_profile(apk, dm)
                else:
                    with self.assertRaises(ValueError):
                        check_profile(apk, dm)

    def test_reject_signer_change_before_any_profile_check(self):
        signatures = ['V2 Signer: certificate SHA-256 digest: ' + 'a'*64,
                      'Signer #1 certificate SHA-256 digest: ' + 'b'*64]
        output = [BADGING, MANIFEST, signatures[0], BADGING, MANIFEST, signatures[1]]
        with patch('subprocess.check_output', side_effect=output):
            with self.assertRaisesRegex(ValueError, 'certificate changed'):
                inspect(Path('sdk'), Path('test.apk'), Path('test.dm'), Path('old.apk'))
