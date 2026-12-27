"""Real HTTP, generated placeholder bytes, no provider or decoder required."""
import gzip
import json
import xml.etree.ElementTree as ET
import tempfile
import threading
import unittest
from pathlib import Path
from urllib.error import HTTPError
from urllib.request import Request, urlopen

from fixture import Lab, SEGMENTS, guide_catalog


class FixtureTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.tmp = tempfile.TemporaryDirectory()
        cls.folder = Path(cls.tmp.name)
        (cls.folder / 'movie.mp4').write_bytes(b'0123456789')
        for n in range(SEGMENTS):
            (cls.folder / f'us{n}.ts').write_bytes(b'us')
        cls.lab = Lab(cls.folder, 0)
        cls.base = f'http://127.0.0.1:{cls.lab.server_port}'
        cls.thread = threading.Thread(target=cls.lab.serve_forever)
        cls.thread.start()

    @classmethod
    def tearDownClass(cls):
        cls.lab.shutdown()
        cls.thread.join()
        cls.lab.server_close()
        cls.tmp.cleanup()

    def tearDown(self):
        for name in ['busy', 'outage', 'slow-account', 'auth', 'hls404', 'rate-limit']:
            (self.folder / name).unlink(missing_ok=True)

    def read(self, path, headers=None):
        with urlopen(Request(self.base + path, headers=headers or {}), timeout=5) as r:
            return r.read()

    def test_opt_in_guide_catalog_matches_playlist_and_real_hls_handlers(self):
        with self.assertRaises(HTTPError):
            self.read('/large.m3u')
        self.lab.catalog = guide_catalog(self.lab.server_port, channels=101, hours=3)
        try:
            lines = self.read('/large.m3u').decode().splitlines()
            self.assertEqual(len(lines), 203)
            self.assertIn('group-title="Guide Lab 02"', lines[-2])
            self.assertIn(b'#EXTM3U', self.read(lines[2].removeprefix(self.base)))
            self.assertIn(b'#EXTM3U', self.read(lines[4].removeprefix(self.base)))
            xml = gzip.decompress(self.read('/large.xml.gz'))
            self.assertEqual(len(xml), self.lab.catalog[2])
            guide = ET.fromstring(xml)
            self.assertEqual(len(guide.findall('channel')), 101)
            self.assertEqual(len(guide.findall('programme')), 303)
            for channel, line in zip(guide.findall('channel'), lines[1::2]):
                self.assertIn('tvg-id="' + channel.attrib['id'] + '"', line)
            self.assertEqual(guide.find("programme[@channel='demo.101']/title").text, "Orbit 0101 Part 1")
        finally:
            self.lab.catalog = None

    def test_busy_and_recovery(self):
        (self.folder / 'busy').touch()
        account = '/player_api.php?username=us'
        self.assertEqual(1, json.loads(self.read(account))['user_info']['active_cons'])
        with self.assertRaises(HTTPError) as error:
            self.read('/live/us/lab/1.m3u8')
        self.assertEqual(403, error.exception.code)
        self.assertIn(b'/segment/ca/', self.read('/live/ca/lab/1.m3u8'))
        (self.folder / 'busy').unlink()
        self.assertEqual(0, json.loads(self.read(account))['user_info']['active_cons'])
        self.assertIn(b'/segment/us/', self.read('/live/us/lab/1.m3u8'))

    def test_us_only_errors_restore_without_restarting_server(self):
        for switch, code in [('auth', 401), ('hls404', 404), ('rate-limit', 429)]:
            with self.subTest(switch=switch):
                (self.folder / switch).touch()
                with self.assertRaises(HTTPError) as failure:
                    self.read('/live/us/lab/1.m3u8')
                self.assertEqual(code, failure.exception.code)
                self.assertIn(b'/segment/ca/', self.read('/live/ca/lab/1.m3u8'))
                (self.folder / switch).unlink()
                self.assertIn(b'/segment/us/', self.read('/live/us/lab/1.m3u8'))

    def test_slow_account_only_delays_the_us_check(self):
        from unittest.mock import patch
        (self.folder / 'slow-account').touch()
        with patch('fixture.time.sleep') as sleep:
            self.read('/player_api.php?username=us')
            self.read('/player_api.php?username=ca')
            self.read('/live/us/lab/1.m3u8')
            sleep.assert_called_once_with(3)

    def test_shared_name_conflicting_regions(self):
        def channel(region):
            return json.loads(self.read('/player_api.php?action=get_live_streams&username=' + region))[0]
        us, ca = channel('us'), channel('ca')
        self.assertEqual(us['name'][2:], ca['name'][2:])
        self.assertNotEqual(us['epg_channel_id'], ca['epg_channel_id'])
        self.assertEqual(4, self.read('/playlist.m3u').count(b'#EXTINF'))

    def test_vod_range_and_outage(self):
        path = '/movie/us/lab/2.mp4'
        self.assertEqual(b'345', self.read(path, {'Range': 'bytes=3-5'}))
        with self.assertRaises(HTTPError) as error:
            self.read(path, {'Range': 'bytes=100-'})
        self.assertEqual(416, error.exception.code)
        (self.folder / 'outage').touch()
        with self.assertRaises(HTTPError) as error:
            self.read(path)
        self.assertEqual(503, error.exception.code)
        (self.folder / 'outage').unlink()
        self.assertEqual(b'789', self.read(path, {'Range': 'bytes=7-'}))

    def test_hls_window_rolls_without_end_tag(self):
        def segments():
            manifest = self.read('/live/us/lab/1.m3u8').decode()
            self.assertNotIn('#EXT-X-ENDLIST', manifest)
            return [line for line in manifest.splitlines() if line.startswith('/segment/')]
        first = segments()
        self.assertEqual(6, len(first))
        self.lab.started -= 20
        second = segments()
        self.assertFalse(set(first) & set(second))
        self.assertEqual(b'us', self.read(second[0]))
        self.assertNotIn(b'live/', self.read('/stats'))
