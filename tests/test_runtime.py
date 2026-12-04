"""Runtime orchestration tests with fake tools; never device evidence."""
import os
import subprocess
import tempfile
import unittest
import zipfile
from pathlib import Path
from test_native import elf

ROOT = Path(__file__).resolve().parents[1]

class RuntimeTests(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.root = Path(self.temp.name)
        self.apk = self.root / 'fixture.apk'
        with zipfile.ZipFile(self.apk, 'w') as z: z.writestr('lib/arm64-v8a/libx.so', elf())
        self.env = dict(os.environ, ANDROID_SDK_ROOT=str(self.root / 'sdk'), ANDROID_SERIAL='fake-device', DEDICATED_TEST_DEVICE='yes', PATH=str(self.root / 'bin') + ':' + os.environ['PATH'])
        self.script('sdk/build-tools/35.0.0/apksigner', 'exit 0')
        self.script('sdk/build-tools/35.0.0/zipalign', 'exit 0')
        self.script('sdk/build-tools/35.0.0/aapt', '''echo "package: name='com.gaurishankar.browser.debug'"
echo "launchable-activity: name='com.gaurishankar.pantheon.SplashActivity'"''')
        self.script('bin/sleep', 'exit 0')
        self.script('sdk/platform-tools/adb', '''shift 2
case "$*" in
  'get-state') echo device;;
  'shell getprop ro.product.cpu.abilist') echo arm64-v8a;;
  'shell getconf PAGE_SIZE') echo "${FAKE_PAGE:-16384}";;
  'shell getprop ro.build.version.sdk') echo 35;;
  'shell pm path com.gaurishankar.browser.debug') [[ ${FAKE_INSTALLED:-no} != yes ]] || echo package:fixture;;
  'logcat -b crash -c') :;;
  install*) echo Success;;
  'shell am start -W -n '*) echo 'Status: ok';;
  'shell dumpsys activity activities') echo 'topResumedActivity: com.gaurishankar.browser.debug/com.gaurishankar.pantheon.SplashActivity';;
  'logcat -b crash -d -v brief') [[ ${FAKE_CRASH:-no} != yes ]] || echo 'FATAL EXCEPTION';;
  *) echo "unexpected command: $*" >&2; exit 9;;
esac
exit 0''')

    def script(self, name, content):
        p = self.root / name
        p.parent.mkdir(parents=True, exist_ok=True)
        p.write_text('#!/usr/bin/env bash\n' + content + '\n')
        p.chmod(0o755)

    def run_case(self, **kwargs):
        return subprocess.run(['bash', str(ROOT/'ci/runtime-smoke.sh'), str(self.apk), str(self.root/'report')], env=dict(self.env, **kwargs), capture_output=True, text=True)

    def test_success_mock(self):
        r = self.run_case()
        self.assertEqual(r.returncode, 0, r.stdout + r.stderr)
        self.assertIn('PASS', (self.root/'report/result.txt').read_text())
    def test_wrong_page_rejected(self):
        self.assertNotEqual(self.run_case(FAKE_PAGE='4096').returncode, 0)
    def test_existing_install_rejected(self):
        self.assertNotEqual(self.run_case(FAKE_INSTALLED='yes').returncode, 0)
    def test_crash_rejected(self):
        self.assertNotEqual(self.run_case(FAKE_CRASH='yes').returncode, 0)
    def test_non_dedicated_rejected(self):
        self.assertNotEqual(self.run_case(DEDICATED_TEST_DEVICE='no').returncode, 0)
