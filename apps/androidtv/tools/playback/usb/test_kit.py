import contextlib,hashlib,json,importlib,os,subprocess,sys,tempfile,unittest,zipfile
from unittest.mock import patch
from urllib.request import urlopen
from pathlib import Path
root=Path(__file__).resolve().parent
kit=Path(os.environ.get('KIT',root/'kit'))
sys.path.insert(0,str(kit))
if (kit/'apk-manifest.json').is_file():
    import guide as g
else:
    with patch.object(Path,'read_text',return_value='{"package":"com.buddyhug.couchside.benchmark"}'):
        import guide as g
test='com.buddyhug.couchside.benchmark'
base='com.buddyhug.couchside'
assert g.PKG==test and g.REPORT=='/sdcard/Android/data/'+test+'/files/playback-baseline.json'
class Tests(unittest.TestCase):
    def test_identity(self):
        def cmd(*args,**kw):
            return {'get-serialno':'USB_SHIELD', 'ro.product.device':'mdarcy', 'devices':'', 'connect':'', 'get-state':'device', 'ro.product.model':'SHIELD Android TV',
               'ro.product.manufacturer':'NVIDIA','ro.build.version.sdk':'30','disconnect':''}.get(args[-1],'')
        with patch.object(g,'adb',side_effect=cmd) as a,patch('shutil.which',return_value='adb'),patch('builtins.input',return_value=''):
            with g.connect() as sdk:
                self.assertEqual(sdk,30)
                self.assertEqual(os.environ['ANDROID_SERIAL'],'USB_SHIELD')
            self.assertEqual(a.call_args_list[0].args,('-d','get-serialno'))
            self.assertFalse(any(c.args[0] in ('connect','disconnect') for c in a.call_args_list))
    def test_reject_nonshield(self):
        def cmd(*args,**kw):
            return {'get-serialno':'USB_SHIELD', 'ro.product.device':'mdarcy', 'devices':'', 'get-state':'device','ro.product.model':'another tablet','ro.product.manufacturer':'Other'}.get(args[-1],'')
        with patch.object(g,'adb',side_effect=cmd) as a,patch('shutil.which',return_value='adb'),patch('builtins.input',return_value=''):
            with self.assertRaises(g.Stop):
                with g.connect():pass
            self.assertNotIn('install-multiple',str(a.call_args_list))
    def test_unrecognized(self):
        with patch.object(g,'adb',side_effect=['package:'+test,'package:/data/app/other/base.apk','a'*64]) as mock:
            with self.assertRaises(g.Stop):
                g.main({},30)
            self.assertEqual(mock.call_count,3)
    def test_real_feeds(self):
        for ts in (False,True):
            colors=[]
            with patch.object(g,'adb',return_value='') as a,g.lab(ts):
                path='ts.m3u' if ts else 'quick.m3u'
                lines=urlopen('http://127.0.0.1:18787/'+path,timeout=4).read().decode().splitlines()
                self.assertEqual(len(lines),5)
                for url in lines[2::2]:
                    self.assertTrue(url.endswith('.ts') if ts else url.endswith('.m3u8'))
                    pixel=subprocess.check_output(['ffmpeg','-loglevel','error','-nostdin','-threads','1','-probesize','200000',
                        '-analyzeduration','200000','-i',url,'-an','-filter_threads','1','-vf','scale=1:1','-frames:v','1',
                        '-pix_fmt','gray','-threads','1','-f','rawvideo','pipe:1'],timeout=20)
                    colors.append(pixel[0])
                print('TS' if ts else 'HLS', 'decoded US & CA luma',colors)
                self.assertLess(colors[0],colors[1])
            self.assertEqual(a.call_args_list[-1].args,('reverse','--remove','tcp:18787'))
    def test_report_privacy(self):
        answers=['','', 's']
        result={}
        with patch.object(g,'raw_report',side_effect=['previous','{"password":"TEST"}']),patch('builtins.input',side_effect=answers):
            g.report(result,'previous')
        self.assertFalse(result)
    def test_app_switch(self):
        samples=['mResumedActivity: u0 '+test+'/com.buddyhug.couchside.MainActivity',
                 '30','versionCode=1 status=speed-profile','App Summary\n TOTAL PSS: 75890',
                 'Total frames rendered: 111','mResumedActivity: u0 '+base+'/.MainActivity']
        result={}
        with patch.object(g.shield_snapshot,'shell',side_effect=samples),patch('builtins.input',return_value='s'):
            g.snapshot(result,'reference','before')
        self.assertFalse(result)
    def test_pin_integrity(self):
        with tempfile.TemporaryDirectory(dir=root) as temp:
            with patch.object(g,'ROOT',Path(temp)),patch.object(g,'adb') as adb:
                with self.assertRaises(g.Stop):g.files_for('reference')
                adb.assert_not_called()
    def test_app_change_blocks_install(self):
        with patch.object(g,'installed',return_value='unknown'),patch.object(g,'adb') as adb,patch('builtins.input',return_value=''):
            with self.assertRaises(g.Stop):g.install('phase1a','reference')
            adb.assert_not_called()
    def test_standard_cannot_be_target(self):
        with patch.object(g,'adb') as adb:
            with self.assertRaises(g.Stop):g.install('phase1a','current')
            adb.assert_not_called()
    def test_host_transfers(self):
        state=['empty']; appops=[]
        def adb(*args,**kw):
            if args[0]=='reverse':return ''
            if args[0]=='install-multiple':
                label='phase1a' if state[0]=='reference' else 'reference'
                self.assertEqual(args[1],'-R' if state[0]=='empty' else '-r')
                self.assertEqual(args[2:4],('--pkg',test))
                self.assertEqual(list(args[4:]),g.files_for(label))
                state[0]=label
                appops.append(label)
                return 'Success'
            if args[1]=='pm':
                self.assertEqual(args[-1],test)
                if state[0]=='empty':return ''
                if args[2]=='list':return 'package:'+test
                if args[2]=='path':return 'package:/data/app/~~s2l=-/'+test+'-saw23==/base.apk'
            if args[1]=='sha256sum':
                return g.MANIFEST['files'][g.BUILDS[state[0]]+'.apk']['sha256']+' '+args[2]
            self.fail(str(args))
        probe={'total_pss_kb':74839,'ui_frames':222,'version_code':1}
        raw=json.loads((root/'synthetic-trace.json').read_text())
        with patch.object(g,'adb',side_effect=adb),patch('builtins.input',return_value=''),patch.object(g,'raw_report',side_effect=['',json.dumps(raw)]*2),patch.object(g.shield_snapshot,'snapshot',return_value=probe) as snap:
            for i in range(2):
                results={}
                g.main(results,30)
                self.assertEqual(len(results),8)
                self.assertEqual(state[0],'phase1a')
                self.assertEqual(snap.call_count,(i+1)*6)
                self.assertTrue(all(call.args==(test,) for call in snap.call_args_list))
                with tempfile.TemporaryDirectory(dir=root) as temp,patch.object(g,'ROOT',Path(temp)):
                    g.save(results)
                    with zipfile.ZipFile(next(Path(temp).glob('*.zip'))) as z:
                        self.assertIsNone(z.testzip())
                        self.assertEqual(len(z.namelist()),8)
                        for file in z.namelist():
                            self.assertNotIn('USB_SHIELD'.encode(),z.read(file))
                        g.verify.verify(json.loads(z.read('playback-baseline.json')))
        self.assertEqual(appops,['reference','phase1a','reference','phase1a'])
    def test_duplicate_or_unknown_device_stops(self):
        for serial in ['','unknown','devices attached','1.1.1.1:5555','one\ntwo']:
            with patch.object(g,'adb',return_value=serial) as a:
                with self.assertRaises(g.Stop):
                    with g.connect(): pass
                self.assertEqual(a.call_count,1)
    def test_decline_update(self):
        for label in ['empty','reference','unknown']:
            with patch.object(g,'installed',return_value=label),patch.object(g,'adb') as a:
                with self.assertRaises(g.Stop):
                    g.recovery_run({},30)
                a.assert_not_called()
        with patch.object(g,'installed',return_value='phase1a'),patch.object(g,'adb') as a,patch('builtins.input',return_value=''):
            g.recovery_run({},30)
            a.assert_not_called()
    def test_recovery_mode(self):
        from urllib.error import HTTPError
        from urllib.request import Request
        base='http://127.0.0.1:18787'
        def actions():
            yield 'd'
            yield ''
            yield '1'
            with self.assertRaises(HTTPError) as full:
                urlopen(base+'/live/us/lab/1.m3u8',timeout=4)
            self.assertEqual(full.exception.code,403)
            yield '0'
            with urlopen(base+'/live/us/lab/1.m3u8',timeout=4) as resp:
                self.assertIn(b'/segment/us/',resp.read())
            yield '2'
            with self.assertRaises(HTTPError) as outage:
                urlopen(base+'/movie/us/lab/2.mp4',timeout=4)
            self.assertEqual(outage.exception.code,503)
            yield '0'
            with urlopen(Request(base+'/movie/us/lab/2.mp4',headers={'Range':'bytes=0-19'}),timeout=5) as r:
                self.assertIn(b'ftyp',r.read())
            yield 's'
            yield 'f'
            yield ''
        raw=(root/'synthetic-trace.json').read_text()
        with patch.object(g,'installed',side_effect=['phase1a','phase1a','recovery']),patch.object(g,'adb',return_value='Success') as a,patch('builtins.input',side_effect=actions()),patch.object(g,'raw_report',side_effect=['',raw]),patch.object(g.shield_snapshot,'snapshot',return_value={'total_pss_kb':10}):
            results={}
            g.recovery_run(results,30)
            self.assertEqual([c.args[0] for c in a.call_args_list],['install-multiple','reverse','reverse'])
            self.assertEqual(a.call_args_list[0].args,('install-multiple','-r','--pkg',test,*g.files_for('recovery')))
            self.assertEqual(a.call_args_list[-1].args,('reverse','--remove','tcp:18787'))
            self.assertEqual(results["observations"]["requests"]["denied"],1)
            self.assertIn("playback-baseline",results)
    def test_cleanup_on_interruption(self):
        with patch.object(g,'adb',return_value='') as a:
            with self.assertRaises(KeyboardInterrupt):
                with g.lab(recovery=True):
                    raise KeyboardInterrupt
            self.assertEqual(a.call_args_list[-1].args,('reverse','--remove','tcp:18787'))

    def test_candidate_requires_a_confirmed_test_build(self):
        for label in ('empty','reference','unknown','phase1a','recovery'):
            with patch.object(g,'installed',return_value=label), patch.object(g,'adb') as adb, \
                 patch('builtins.input',return_value=''), patch.object(g,'measure') as measure:
                if label in ('empty','reference','unknown'):
                    with self.assertRaises(g.Stop):
                        g.main({},30,candidate=True)
                else:
                    g.main({},30,candidate=True)
                adb.assert_not_called()
                measure.assert_not_called()

    def test_candidate_pass_and_repeated_measurement(self):
        for previous in ('phase1a','recovery','candidate'):
            result = {}
            with patch.object(g,'installed',side_effect=[previous,previous,'candidate']), \
                 patch.object(g,'adb',return_value='Success') as adb, patch.object(g,'lab'), \
                 patch('builtins.input',side_effect=['E','','']), patch.object(g,'measure') as measure:
                g.main(result,30,candidate=True)
                self.assertEqual(result['run']['pass'],'E')
                self.assertEqual(result['run']['starting_build'],previous)
                measure.assert_called_once_with(result,'candidate',True)
                if previous=='candidate':
                    adb.assert_not_called()
                else:
                    self.assertEqual(adb.call_args.args,('install-multiple','-r','--pkg',test,*g.files_for('candidate')))

    def test_candidate_can_return_to_baseline_or_recovery_only(self):
        for target in ('reference','recovery','phase1a'):
            with patch.object(g,'installed',side_effect=['candidate',target]), patch('builtins.input',return_value=''), \
                 patch.object(g,'adb',return_value='Success') as adb:
                if target=='phase1a':
                    with self.assertRaises(g.Stop):
                        g.install(target,'candidate')
                    adb.assert_not_called()
                else:
                    g.install(target,'candidate')
                    self.assertEqual(adb.call_args.args,('install-multiple','-r','--pkg',test,*g.files_for(target)))

    def test_catalog_runs_only_on_verified_candidate_and_never_installs(self):
        for state in ('empty','reference','phase1a','recovery','unknown'):
            with patch.object(g,'installed',return_value=state), patch.object(g,'adb') as adb:
                with self.assertRaises(g.Stop):
                    g.catalog_run({},30)
                adb.assert_not_called()
        with patch.object(g,'installed',return_value='candidate'),patch.object(g,'adb',return_value='') as adb, \
             patch.object(g.shield_snapshot,'snapshot',return_value={'total_pss_kb':80000}) as snap, \
             patch('builtins.input',side_effect=['1','2','3','4','F']),patch.object(g.time,'sleep'):
            results = {}
            g.catalog_run(results,30)
            self.assertEqual(results['run']['programs'],48000)
            self.assertEqual(len(results['catalog']),16)
            self.assertEqual([s['stage'] for s in results['catalog'][::4]], ['baseline','guide','search','return'])
            self.assertTrue(all(call.args==(test,) for call in snap.call_args_list))
            self.assertEqual([call.args[:2] for call in adb.call_args_list],
                             [('reverse','--no-rebind'), ('reverse','--remove')])

    def test_catalog_serves_original_cards_and_matched_guide(self):
        import gzip
        with patch.object(g,'adb',return_value=''), g.lab(catalog=True):
            def read(path):
                with urlopen('http://127.0.0.1:18787/'+path,timeout=5) as response:
                    return response.read()
            self.assertIn(b'A Blue US',read('quick.m3u'))
            self.assertEqual(read('large.m3u').count(b'#EXTINF'),2000)
            self.assertEqual(gzip.decompress(read('large.xml.gz')).count(b'<programme '),48000)
            self.assertIn(b'#EXTM3U',read('live/us/lab/1.m3u8?channel=1'))

if __name__=='__main__':unittest.main()
