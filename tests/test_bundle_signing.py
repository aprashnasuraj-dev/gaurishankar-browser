"""Real JDK test signing, using disposable keys and synthetic bundle payloads only."""
import base64, hashlib, os, shutil, subprocess, tempfile, unittest, zipfile
from test_native import elf
from pathlib import Path
ROOT = Path(__file__).resolve().parents[1]
@unittest.skipUnless(all(shutil.which(x) for x in ('java','keytool','jarsigner')), 'JDK required')
class BundleSigningTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.temp = tempfile.TemporaryDirectory(); cls.addClassCleanup(cls.temp.cleanup)
        cls.p = Path(cls.temp.name); cls.unsigned = cls.p/'unsigned.aab'; cls.signed = cls.p/'signed.aab'; cls.key = cls.p/'test.p12'
        with zipfile.ZipFile(cls.unsigned,'w') as z:
            z.writestr('BundleConfig.pb',b'test'); z.writestr('base/manifest/AndroidManifest.xml',b'test'); z.writestr('base/assets/a',b'content')
        subprocess.run(['keytool','-genkeypair','-alias','fixture','-keyalg','RSA','-keysize','2048','-validity','2','-dname','CN=Disposable Fixture','-storetype','PKCS12','-keystore',str(cls.key),'-storepass','fixture-only'],check=True,capture_output=True)
        cert=subprocess.check_output(['keytool','-exportcert','-alias','fixture','-keystore',str(cls.key),'-storepass','fixture-only'])
        cls.fingerprint=hashlib.sha256(cert).hexdigest()
        subprocess.run(['jarsigner','-keystore',str(cls.key),'-storepass','fixture-only','-signedjar',str(cls.signed),str(cls.unsigned),'fixture'],check=True,capture_output=True)
    def verify(self,*args):
        return subprocess.run(['java',str(ROOT/'ci/VerifyBundle.java'),*map(str,args)],capture_output=True,text=True)
    def test_real_signature(self):
        r=self.verify(self.unsigned,self.signed,self.fingerprint); self.assertEqual(r.returncode,0,r.stderr)
    def test_wrong_cert(self):
        self.assertNotEqual(self.verify(self.unsigned,self.signed,'0'*64).returncode,0)
    def test_presigned_input(self):
        self.assertNotEqual(self.verify('unsigned',self.signed).returncode,0)
    def test_unsigned_extra_entry(self):
        target=self.p/'extra.aab'; shutil.copyfile(self.signed,target)
        with zipfile.ZipFile(target,'a') as z: z.writestr('base/assets/extra',b'unsigned')
        self.assertNotEqual(self.verify(self.unsigned,target,self.fingerprint).returncode,0)
    def test_changed_payload(self):
        target=self.p/'changed.aab'
        with zipfile.ZipFile(self.signed) as src, zipfile.ZipFile(target,'w') as dst:
            for name in src.namelist(): dst.writestr(name,b'changed' if name=='base/assets/a' else src.read(name))
        self.assertNotEqual(self.verify(self.unsigned,target,self.fingerprint).returncode,0)
    def test_different_unsigned_payload(self):
        target=self.p/'different.aab'
        with zipfile.ZipFile(self.unsigned) as src, zipfile.ZipFile(target,'w') as dst:
            for name in src.namelist(): dst.writestr(name,b'changed' if name=='base/assets/a' else src.read(name))
        self.assertNotEqual(self.verify(target,self.signed,self.fingerprint).returncode,0)

    def test_signing_script_end_to_end_fixture(self):
        with tempfile.TemporaryDirectory() as t:
            p=Path(t); source=p/'input'; source.mkdir(); output=p/'output'; output.mkdir()
            commit='a'*40
            (source/'source-commit.txt').write_text(commit+'\n'); (output/'source-commit.txt').write_text(commit+'\n')
            (output/'release.apk').write_bytes(b'placeholder APK, not signed or validated by this test')
            aab=source/'release-unsigned.aab'
            with zipfile.ZipFile(aab,'w') as z:
                z.writestr('BundleConfig.pb',b'fixture'); z.writestr('base/manifest/AndroidManifest.xml',b'fixture'); z.writestr('base/lib/arm64-v8a/libx.so',elf())
            (source/'SHA256SUMS.txt').write_text(hashlib.sha256(aab.read_bytes()).hexdigest()+'  release-unsigned.aab\n')
            env=dict(os.environ,ANDROID_UPLOAD_KEYSTORE_B64=base64.b64encode(self.key.read_bytes()).decode(),ANDROID_UPLOAD_KEY_ALIAS='fixture',ANDROID_UPLOAD_STORE_PASSWORD='fixture-only',ANDROID_UPLOAD_KEY_PASSWORD='fixture-only',ANDROID_UPLOAD_SIGNER_SHA256=self.fingerprint,GITHUB_SHA=commit)
            r=subprocess.run(['bash',str(ROOT/'ci/sign-bundle.sh'),str(source),str(output)],env=env,capture_output=True,text=True)
            self.assertEqual(r.returncode,0,r.stdout+r.stderr)
            self.assertTrue((output/'release.aab').is_file())
            subprocess.run(['sha256sum','--strict','-c','SHA256SUMS.txt'],cwd=output,check=True,capture_output=True)
