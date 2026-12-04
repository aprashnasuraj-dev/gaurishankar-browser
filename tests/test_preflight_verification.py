"""Regression coverage for Gradle dependency-verification XML preflight."""
import importlib.util
import tempfile
import unittest
from pathlib import Path

SPEC = importlib.util.spec_from_file_location(
    "preflight", Path(__file__).resolve().parents[1] / "ci/preflight.py"
)
preflight = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(preflight)

NS = preflight.VERIFICATION_NS
VALID_HASH = "a" * 64


def artifact(checksum=VALID_HASH):
    return f'<artifact name="library.jar"><sha256 value="{checksum}"/></artifact>'


def component(body):
    return f'<component group="example" name="library" version="1">{body}</component>'


def metadata(body, namespace=NS):
    return f'<verification-metadata xmlns="{namespace}"><components>{body}</components></verification-metadata>'


class VerificationMetadataTests(unittest.TestCase):
    def check(self, xml):
        with tempfile.TemporaryDirectory() as tmp:
            path = Path(tmp) / "verification-metadata.xml"
            path.write_text(xml, encoding="utf-8")
            return preflight.check_verification_metadata(path)

    def test_gradle_default_namespace(self):
        self.assertEqual([], self.check(metadata(component(artifact()))))

    def test_gradle_prefixed_namespace(self):
        xml = f'<v:verification-metadata xmlns:v="{NS}"><v:components><v:component group="g" name="n" version="1"><v:artifact name="a.jar"><v:sha256 value="{VALID_HASH}"/></v:artifact></v:component></v:components></v:verification-metadata>'
        self.assertEqual([], self.check(xml))

    def test_empty_graph(self):
        errors = self.check(metadata(""))
        self.assertTrue(any("no components" in x for x in errors))
        self.assertTrue(any("no SHA-256 checksums" in x for x in errors))

    def test_missing_checksum_on_second_artifact(self):
        errors = self.check(metadata(component(artifact() + '<artifact name="other.jar"/>')))
        self.assertTrue(any("no SHA-256 for" in x for x in errors))

    def test_invalid_checksum(self):
        self.assertTrue(any("malformed SHA-256" in x for x in self.check(metadata(component(artifact("z" * 64))))))

    def test_short_checksum(self):
        self.assertTrue(any("malformed SHA-256" in x for x in self.check(metadata(component(artifact("a" * 63))))))

    def test_wrong_namespace(self):
        self.assertTrue(any("unexpected" in x for x in self.check(metadata(component(artifact()), "urn:unrelated"))))

    def test_unrelated_checksum_not_counted(self):
        body = component('<artifact name="a.jar"/>')
        xml = f'<verification-metadata xmlns="{NS}"><configuration><sha256 value="{VALID_HASH}"/></configuration><components>{body}</components></verification-metadata>'
        self.assertTrue(any("no SHA-256 checksums" in x for x in self.check(xml)))

    def test_no_artifacts(self):
        self.assertTrue(any("no artifacts" in x for x in self.check(metadata(component("")))))

    def test_invalid_xml(self):
        self.assertTrue(any("invalid Gradle verification metadata" in x for x in self.check("<broken")))

    def test_missing_file(self):
        with tempfile.TemporaryDirectory() as tmp:
            self.assertTrue(preflight.check_verification_metadata(Path(tmp) / "missing.xml"))


if __name__ == "__main__":
    unittest.main()
