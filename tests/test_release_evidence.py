import hashlib, importlib.util, json, tempfile, unittest
from pathlib import Path
ROOT=Path(__file__).resolve().parents[1]
spec=importlib.util.spec_from_file_location('evidence',ROOT/'ci/release-evidence.py'); mod=importlib.util.module_from_spec(spec); spec.loader.exec_module(mod)
class EvidenceTests(unittest.TestCase):
    def setUp(self):
        t=tempfile.TemporaryDirectory(); self.addCleanup(t.cleanup); self.p=Path(t.name); self.apk=self.p/'candidate.apk'; self.apk.write_bytes(b'fixture'); self.commit='a'*40
        for page in (4096,16384):
            d=self.p/str(page); d.mkdir()
            content={'signature.txt':'fixture','badging.txt':'fixture','zipalign.txt':'fixture','native.json':'{}','device.txt':f'abi=arm64-v8a\npage_size={page}\napi=35\n','apk.sha256':mod.sha(self.apk)+'  candidate.apk\n','install.txt':'Success','launch.txt':'Status: ok','foreground.txt':'fixture','crash.txt':'','result.txt':'PASS: installed, launched, foreground after 15 seconds','cleanup.txt':'Success\n'}
            for n,v in content.items(): (d/n).write_text(v)
            e={'schema':1,'commit':self.commit,'run_id':'123','run_attempt':'1','apk_sha256':mod.sha(self.apk),'page_size':page,'result':'PASS','scope':'install-launch-smoke','device_id_sha256':hashlib.sha256(str(page).encode()).hexdigest(),'report_sha256':{n:mod.sha(d/n) for n in content}}
            (d/'evidence.json').write_text(json.dumps(e))
    def verify(self): return mod.verify(self.apk,self.p,self.commit,'123','1')
    def edit(self,page,**kw):
        p=self.p/str(page)/'evidence.json'; data=json.loads(p.read_text()); data.update(kw); p.write_text(json.dumps(data))
    def test_valid(self): self.assertEqual(self.verify()['result'],'PASS')
    def test_stale_attempt(self):
        self.edit(4096,run_attempt='2'); self.assertRaises(ValueError,self.verify)
    def test_wrong_commit(self):
        self.edit(16384,commit='b'*40); self.assertRaises(ValueError,self.verify)
    def test_wrong_apk(self):
        self.apk.write_bytes(b'changed'); self.assertRaises(ValueError,self.verify)
    def test_missing_report(self):
        (self.p/'16384/evidence.json').unlink(); self.assertRaises(OSError,self.verify)
    def test_duplicate_device(self):
        self.edit(4096,device_id_sha256=hashlib.sha256(b'16384').hexdigest()); self.assertRaises(ValueError,self.verify)
    def test_tampered_report(self):
        (self.p/'4096/crash.txt').write_text('fatal'); self.assertRaises(ValueError,self.verify)
    def test_wrong_page(self):
        self.edit(4096,page_size=16384); self.assertRaises(ValueError,self.verify)
