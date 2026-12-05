"""V6 HUD source-integration guards. Android runtime behavior still requires device qualification."""
import re
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
APP = ROOT / "app/src/main"
PANTHEON = APP / "java/com/gaurishankar/pantheon"
UI = PANTHEON / "ui"
SHIELD = PANTHEON / "shield"


class V6HudContractTests(unittest.TestCase):
    def text(self, path):
        return (ROOT / path).read_text(encoding="utf-8")

    def test_v6_identity(self):
        gradle = self.text("app/build.gradle.kts")
        self.assertIn('versionName = "6.0.0"', gradle)
        match = re.search(r"versionCode\s*=\s*(\d+)", gradle)
        self.assertIsNotNone(match)
        self.assertGreaterEqual(int(match.group(1)), 60)

    def test_full_hud_surface_has_stable_ids(self):
        layout = self.text("app/src/main/res/layout/hud_overlay.xml")
        for view_id in (
            "hudLiveCapture", "hudBonusTriggers", "hudProvider", "hudMbte",
            "hudStudio", "hudDiagnostics", "pantheonHudMinimize", "pantheonHudClose",
            "hudActionStatus",
        ):
            self.assertIn(f"@+id/{view_id}", layout)
        self.assertIn('android:text="Bonus Triggers"', layout)
        self.assertIn('android:text="START MBTE"', layout)

    def test_visible_controls_have_real_handlers(self):
        hud = self.text("app/src/main/java/com/gaurishankar/pantheon/ui/HudManager.kt")
        for token in (
            "coordinator.setCaptureUserEnabled(checked)",
            "BonusObservationHub.configure(checked)",
            "HudMbteEngine.run()",
            "Intent(activity, HudStudioActivity::class.java)",
            "Intent(activity, DiagnosticsActivity::class.java)",
            "provider.setOnClickListener",
            "minimize.setOnClickListener",
            "close.setOnClickListener",
        ):
            self.assertIn(token, hud)

    def test_bonus_observation_uses_classified_evidence_not_game_actions(self):
        bridge = self.text("app/src/main/java/com/gaurishankar/pantheon/shield/PantheonBridge.kt")
        hub = self.text("app/src/main/java/com/gaurishankar/pantheon/shield/BonusObservationHub.kt")
        self.assertGreaterEqual(bridge.count("BonusObservationHub.observeOutcome("), 2)
        self.assertIn('source = "echo_outcome"', bridge)
        self.assertIn('source = "financial_round"', bridge)
        self.assertIn("BonusObservationTransition.TRIGGERED", bridge)
        self.assertIn("It never initiates game actions", hub)
        for forbidden in ("performClick(", "loadUrl(", "evaluateJavascript(", "placeBet", "wager("):
            self.assertNotIn(forbidden, hub)

    def test_capture_off_is_explicit_and_gated_before_evidence_ingress(self):
        models = self.text("app/src/main/java/com/gaurishankar/pantheon/ShieldModels.kt")
        coordinator = self.text("app/src/main/java/com/gaurishankar/pantheon/ShieldCoordinator.kt")
        store = self.text("app/src/main/java/com/gaurishankar/pantheon/ShieldStateStore.kt")
        self.assertIn("CaptureStatus { DISABLED, INSTALLING, READY, DEGRADED }", models)
        self.assertIn("captureUserEnabled", coordinator)
        self.assertIn("event.type !in CAPTURE_CONTROL_EVENTS", coordinator)
        self.assertIn("status == CaptureStatus.DISABLED", store)

    def test_bonus_state_is_edge_triggered_and_reset_scoped(self):
        hub = self.text("app/src/main/java/com/gaurishankar/pantheon/shield/BonusObservationHub.kt")
        bridge = self.text("app/src/main/java/com/gaurishankar/pantheon/shield/PantheonBridge.kt")
        self.assertIn("bonus && !current.active", hub)
        self.assertIn("!bonus && current.active", hub)
        self.assertIn("BonusObservationHub.resetPage()", bridge)
        self.assertIn("BonusObservationHub.resetJourney()", bridge)

    def test_mbte_and_notice_queue_have_executable_unit_tests(self):
        self.assertTrue((ROOT / "app/src/test/java/com/gaurishankar/pantheon/ui/HudMbteEngineTest.kt").is_file())
        self.assertTrue((ROOT / "app/src/test/java/com/gaurishankar/pantheon/ui/HudNoticeQueueTest.kt").is_file())
        self.assertTrue((ROOT / "app/src/test/java/com/gaurishankar/pantheon/shield/BonusObservationHubTest.kt").is_file())

    def test_studio_is_read_only_and_registered(self):
        studio = self.text("app/src/main/java/com/gaurishankar/pantheon/HudStudioActivity.kt")
        manifest = self.text("app/src/main/AndroidManifest.xml")
        self.assertIn("read-only local evidence studio", studio)
        self.assertIn("HudStudioActivity", manifest)
        for forbidden in ("WebView(", "loadUrl(", "evaluateJavascript(", "submit("):
            self.assertNotIn(forbidden, studio)

    def test_v6_release_job_is_strictly_gated(self):
        workflow = self.text(".github/workflows/engineering-apk.yml")
        self.assertIn("publish-v6:", workflow)
        self.assertIn("needs: [source-qualification, engineering-package]", workflow)
        self.assertIn("refs/heads/engineering/v6-hud-hardening", workflow)
        self.assertIn('sha256sum --strict -c SHA256SUMS.txt', workflow)
        self.assertIn("v6.0.0-engineering-", workflow)
        self.assertIn("--prerelease", workflow)


if __name__ == "__main__":
    unittest.main()
