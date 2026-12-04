import hashlib
import sys
import tempfile
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / 'ci'))
from preflight import MODULES, check


class PreflightTests(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.root = Path(self.temp.name)
        self.manifest = {'app/libs/test.jar': {'bytes': 3, 'sha256': hashlib.sha256(b'abc').hexdigest()}}

    def write(self, name, content=b'x'):
        path = self.root / name
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_bytes(content)

    def fixture(self):
        for name in ['settings.gradle.kts', 'build.gradle.kts', 'app/src/main/AndroidManifest.xml',
                     'gradle/verification-metadata.xml'] + [f'{m}/build.gradle.kts' for m in MODULES]:
            self.write(name)
        self.write('app/libs/test.jar', b'abc')

    def test_empty_tree_fails(self):
        errors = check(self.root, self.manifest)
        self.assertIn('missing app/src/main/AndroidManifest.xml', errors)
        self.assertIn('missing app/libs/test.jar', errors)

    def test_complete_fixture_passes(self):
        self.fixture()
        self.assertEqual(check(self.root, self.manifest), [])

    def test_same_size_corruption(self):
        self.fixture()
        self.write('app/libs/test.jar', b'xyz')
        self.assertIn('SHA256 mismatch app/libs/test.jar', check(self.root, self.manifest))

    def test_wrong_size(self):
        self.fixture()
        self.write('app/libs/test.jar', b'a')
        self.assertIn('size mismatch app/libs/test.jar', check(self.root, self.manifest))

    def test_missing_module(self):
        self.fixture()
        (self.root / 'webext-core/build.gradle.kts').unlink()
        self.assertIn('missing webext-core/build.gradle.kts', check(self.root, self.manifest))


if __name__ == '__main__':
    unittest.main()
