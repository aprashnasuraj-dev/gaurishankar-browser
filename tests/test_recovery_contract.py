"""Source regression guards; not a substitute for Android runtime qualification."""
import unittest
import xml.etree.ElementTree as ET
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
MAIN = ROOT / "app/src/main/java/com/gaurishankar/pantheon"
PRIME = ROOT / "app/src/prime/java/com/gaurishankar/pantheon"
RES = ROOT / "app/src/main/res/layout"
ANDROID = "{http://schemas.android.com/apk/res/android}"

class RecoveryContractTests(unittest.TestCase):
    def test_overlay_is_above_both_engines(self):
        tree = ET.parse(RES / "activity_browser.xml")
        overlay = next(e for e in tree.iter() if e.get(ANDROID+"id") == "@+id/pantheonOverlayHost")
        self.assertEqual("8dp", overlay.get(ANDROID+"elevation"))
        self.assertEqual("false", overlay.get(ANDROID+"clickable"))
        self.assertIn("frame.addView(geckoView, 0,", (PRIME/"PrimeEngine.kt").read_text())
        self.assertIn("frame.addView(created, 0,", (MAIN/"EchoEngine.kt").read_text())

    def test_router_has_strong_lifecycle_ownership(self):
        s = (MAIN/"ShieldRouter.kt").read_text()
        self.assertIn("private var activeEngine: BrowserEngine?", s)
        self.assertNotIn("WeakReference", s)
        self.assertIn("activeEngine = null", s)

    def test_capture_failure_does_not_switch_engine(self):
        s = (PRIME/"PrimeEngine.kt").read_text()
        install = s.split("private fun scheduleExtensionInstall()")[1]
        self.assertNotIn("host.onPrimeFailure", install)
        self.assertIn("!extensionResolved.get()", install)
        self.assertIn("markPrimeObservationUnavailable", install)
        self.assertIn("onCrash", s)
        self.assertIn("host.onPrimeFailure", s)

    def test_hud_is_recoverable_and_full_metrics_scroll(self):
        tree = ET.parse(RES/"hud_overlay.xml")
        expanded = next(e for e in tree.iter() if e.get(ANDROID+"id") == "@+id/pantheonHudExpanded")
        self.assertEqual("ScrollView", expanded.tag)
        s = (MAIN/"ui/HudManager.kt").read_text()
        self.assertIn("delay(1_000L)", s)
        self.assertIn("fun showExpanded()", s)
        self.assertIn("HUD limited", s)
        self.assertNotIn("hud.visibility = View.GONE", s)
        for name in ("BrowserActivity.kt", "BasicBrowserActivity.kt"):
            self.assertIn("hudManager?.showExpanded()", (MAIN/name).read_text())

    def test_platform_autofill_opt_in(self):
        self.assertIn("setAutofillEnabled(true)", (PRIME/"PrimeEngine.kt").read_text())
        self.assertIn("IMPORTANT_FOR_AUTOFILL_YES", (MAIN/"EchoEngine.kt").read_text())
        for name in ("BrowserActivity.kt", "BasicBrowserActivity.kt"):
            s = (MAIN/name).read_text()
            self.assertIn("IMPORTANT_FOR_AUTOFILL_NO", s)
            self.assertIn("showPasswordSettings", s)
