"""Static integration guards; Android behavior requires device testing."""
import unittest
from pathlib import Path
ROOT = Path(__file__).resolve().parents[1]
MAIN = ROOT / "app/src/main/java/com/gaurishankar/pantheon"
PRIME = ROOT / "app/src/prime/java/com/gaurishankar/pantheon"
class SiteModeTests(unittest.TestCase):
    def test_both_shells_expose_mode_and_persist_it(self):
        for name in ("BrowserActivity.kt", "BasicBrowserActivity.kt"):
            s = (MAIN/name).read_text()
            self.assertIn('"Desktop site"', s)
            self.assertIn("SiteMode.read(this)", s)
            self.assertIn("SiteMode.write(this, enabled)", s)
            self.assertIn("initialDesktopMode = desktopMode", s)
    def test_prime_changes_both_ua_and_viewport(self):
        s = (PRIME/"PrimeEngine.kt").read_text()
        for token in ("USER_AGENT_MODE_DESKTOP", "USER_AGENT_MODE_MOBILE", "VIEWPORT_MODE_DESKTOP", "VIEWPORT_MODE_MOBILE"):
            self.assertIn(token, s)
        self.assertIn("applySiteMode(session)", s)
    def test_echo_restores_native_mobile_ua(self):
        s = (MAIN/"EchoEngine.kt").read_text()
        self.assertIn("mobileUserAgent = created.settings.userAgentString", s)
        self.assertIn("else mobileUserAgent", s)
        self.assertIn("settings.loadWithOverviewMode = desktopMode", s)
    def test_router_applies_mode_before_start(self):
        s = (MAIN/"ShieldRouter.kt").read_text()
        for engine in ("prime", "echo"):
            self.assertIn(f"{engine}.setDesktopMode(desktopMode); {engine}.start", s)
    def test_publisher_has_strict_gate(self):
        s = (ROOT/".github/workflows/engineering-apk.yml").read_text()
        self.assertIn("needs: [source-qualification, engineering-package]", s)
        self.assertIn("sha256sum --strict -c SHA256SUMS.txt", s)
        self.assertIn("--prerelease --latest=false", s)
