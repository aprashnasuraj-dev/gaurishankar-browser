import re
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]

PURE_MODULES = ("core-model", "browser-kernel")
CONTRACT_ONLY_MODULES = (
    "feature-notes", "feature-offline", "feature-privacy", "feature-identity",
    "feature-downloads", "feature-permissions", "feature-bookmarks", "feature-pdf",
    "feature-screenshot", "feature-ocr", "feature-spaces", "feature-accessibility",
    "feature-utility", "feature-ai-readonly", "test-site-suite",
)
NO_GECKO_MODULES = (
    "core-model", "browser-kernel",
    "feature-hud", "feature-modes", "feature-notes", "feature-offline",
    "feature-privacy", "feature-identity", "feature-downloads", "feature-permissions",
    "feature-bookmarks", "feature-pdf", "feature-screenshot", "feature-ocr",
    "feature-spaces", "feature-accessibility", "feature-utility", "feature-ai-readonly",
    "data-local", "security", "webext-core", "test-site-suite",
)

IMPORT_RE = re.compile(r"^\s*import\s+([^;\s]+)", re.MULTILINE)


def source_files(module: str):
    root = ROOT / module
    if not root.exists():
        return []
    return [p for p in root.rglob("*") if p.suffix in {".kt", ".java"} and "/build/" not in p.as_posix()]


class ArchitectureBoundaryTests(unittest.TestCase):
    def test_domain_and_kernel_are_platform_independent(self):
        violations = []
        for module in PURE_MODULES:
            for path in source_files(module):
                text = path.read_text(encoding="utf-8")
                imports = IMPORT_RE.findall(text)
                bad = [i for i in imports if i.startswith(("android.", "androidx.", "org.mozilla.geckoview."))]
                if bad:
                    violations.append(f"{path.relative_to(ROOT)}: {bad}")
        self.assertEqual([], violations)

    def test_only_engine_and_app_may_import_geckoview(self):
        violations = []
        for module in NO_GECKO_MODULES:
            for path in source_files(module):
                text = path.read_text(encoding="utf-8")
                imports = IMPORT_RE.findall(text)
                bad = [i for i in imports if i.startswith("org.mozilla.geckoview.")]
                if bad:
                    violations.append(f"{path.relative_to(ROOT)}: {bad}")
        self.assertEqual([], violations)

    def test_gecko_dependency_is_owned_by_engine_module(self):
        app_build = (ROOT / "app/build.gradle.kts").read_text(encoding="utf-8")
        engine_build = (ROOT / "engine-gecko/build.gradle.kts").read_text(encoding="utf-8")
        self.assertIn('project(":engine-gecko")', app_build)
        self.assertNotIn("geckoview-ceno-", app_build)
        self.assertIn("geckoview-ceno-", engine_build)

    def test_removed_legacy_app_shortcuts_do_not_return(self):
        for relative in (
            "app/src/main/java/com/gaurishankar/browser/BrowserDataStore.java",
            "app/src/main/java/com/gaurishankar/browser/BrowserNavigation.java",
        ):
            self.assertFalse((ROOT / relative).exists(), relative)

    def test_declared_feature_modules_have_real_source_contracts(self):
        missing = [m for m in CONTRACT_ONLY_MODULES if not source_files(m)]
        self.assertEqual([], missing)

    def test_contract_only_modules_do_not_depend_on_android_implementations(self):
        violations = []
        forbidden = ('project(":data-local")', 'project(":security")', 'id("com.android.library")')
        for module in CONTRACT_ONLY_MODULES:
            path = ROOT / module / "build.gradle.kts"
            text = path.read_text(encoding="utf-8")
            found = [token for token in forbidden if token in text]
            if found:
                violations.append(f"{path.relative_to(ROOT)}: {found}")
        self.assertEqual([], violations)


if __name__ == "__main__":
    unittest.main()
