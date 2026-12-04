import importlib.util
import struct
import tempfile
import unittest
import zipfile
from pathlib import Path

spec = importlib.util.spec_from_file_location('native', Path(__file__).resolve().parents[1] / 'ci/verify-native.py')
native = importlib.util.module_from_spec(spec)
spec.loader.exec_module(native)


def elf(align=16384, addr=0, machine=183, size=120, count=1):
    ident = b'\x7fELF\x02\x01\x01' + b'\0' * 9
    head = struct.pack('<16sHHIQQQIHHHHHH', ident, 3, machine, 1, 0, 64, 0, 0, 64, 56, count, 0, 0, 0)
    return head + struct.pack('<IIQQQQQQ', 1, 5, 0, addr, 0, size, size, align)


class NativeTests(unittest.TestCase):
    def test_valid(self):
        self.assertEqual(native.elf_loads(elf(), 'arm64-v8a'), [16384])
    def test_larger(self):
        self.assertEqual(native.elf_loads(elf(65536), 'arm64-v8a'), [65536])
    def test_4k(self):
        with self.assertRaises(ValueError): native.elf_loads(elf(4096), 'arm64-v8a')
    def test_nonpower(self):
        with self.assertRaises(ValueError): native.elf_loads(elf(24576), 'arm64-v8a')
    def test_incongruent(self):
        with self.assertRaises(ValueError): native.elf_loads(elf(addr=4096), 'arm64-v8a')
    def test_wrong_machine(self):
        with self.assertRaises(ValueError): native.elf_loads(elf(machine=62), 'arm64-v8a')
    def test_bounds(self):
        with self.assertRaises(ValueError): native.elf_loads(elf(size=121), 'arm64-v8a')
    def test_bad_header(self):
        with self.assertRaises(ValueError): native.elf_loads(elf(count=2), 'arm64-v8a')
    def test_aab(self):
        with tempfile.TemporaryDirectory() as d:
            p = Path(d) / 'a.aab'
            with zipfile.ZipFile(p, 'w') as z: z.writestr('base/lib/arm64-v8a/libx.so', elf())
            self.assertTrue(native.audit(p)['passed'])
    def test_empty(self):
        with tempfile.TemporaryDirectory() as d:
            p = Path(d) / 'a.apk'
            with zipfile.ZipFile(p, 'w') as z: z.writestr('classes.dex', b'x')
            self.assertFalse(native.audit(p)['passed'])
    def test_one_bad_library_fails_all(self):
        with tempfile.TemporaryDirectory() as d:
            p = Path(d) / 'a.apk'
            with zipfile.ZipFile(p, 'w') as z:
                z.writestr('lib/arm64-v8a/good.so', elf())
                z.writestr('lib/arm64-v8a/bad.so', elf(4096))
            self.assertFalse(native.audit(p)['passed'])
