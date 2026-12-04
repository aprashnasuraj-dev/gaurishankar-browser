#!/usr/bin/env python3
"""Fail closed if the recovered project's source/dependencies are incomplete."""
import argparse
import hashlib
import json
from pathlib import Path

MODULES = (
    'app', 'core-model', 'browser-kernel', 'engine-gecko', 'feature-hud',
    'feature-modes', 'feature-notes', 'feature-offline', 'feature-privacy',
    'feature-identity', 'feature-downloads', 'feature-permissions',
    'feature-bookmarks', 'feature-pdf', 'feature-screenshot', 'feature-ocr',
    'feature-spaces', 'feature-accessibility', 'feature-utility', 'feature-ai-readonly',
    'data-local', 'security', 'webext-core', 'test-site-suite'
)

PRODUCTION_SOURCES = (
    'feature-hud/src/main/kotlin/com/gaurishankar/browser/hud/AndroidHudSignalCollector.kt',
    'feature-modes/src/main/kotlin/com/gaurishankar/browser/modes/AndroidNetworkContextProvider.kt',
    'data-local/src/main/kotlin/com/gaurishankar/browser/data/BrowserDatabase.kt',
    'data-local/src/main/kotlin/com/gaurishankar/browser/data/AndroidAtomicAssetStore.kt',
    'security/src/main/kotlin/com/gaurishankar/browser/security/AndroidKeystoreCrypto.kt',
    'webext-core/src/main/kotlin/com/gaurishankar/browser/webext/WebExtensionJsonCodec.kt',
    'engine-gecko/src/main/kotlin/com/gaurishankar/browser/engine/gecko/GeckoEngineAdapter.kt',
)



def check(root: Path, manifest: dict) -> list[str]:
    errors = []
    required = ['settings.gradle.kts', 'build.gradle.kts',
                'app/src/main/AndroidManifest.xml', 'gradle/verification-metadata.xml']
    required += [f'{module}/build.gradle.kts' for module in MODULES]
    required += list(PRODUCTION_SOURCES)
    for name in required:
        if not (root / name).is_file():
            errors.append(f'missing {name}')
    for cache in root.rglob('__pycache__'):
        if cache.is_dir(): errors.append(f'transient cache committed: {cache.relative_to(root)}')
    for pyc in root.rglob('*.pyc'):
        if pyc.is_file(): errors.append(f'transient bytecode committed: {pyc.relative_to(root)}')
    for name, spec in manifest.items():
        path = root / name
        if not path.is_file():
            errors.append(f'missing {name}')
            continue
        if path.stat().st_size != spec['bytes']:
            errors.append(f'size mismatch {name}')
            continue
        with path.open('rb') as stream:
            actual = hashlib.file_digest(stream, 'sha256').hexdigest()
        if actual != spec['sha256']:
            errors.append(f'SHA256 mismatch {name}')
    return errors


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument('--root', type=Path, default=Path.cwd())
    args = parser.parse_args()
    manifest = json.loads((Path(__file__).parent / 'recovered-dependencies.json').read_text())
    errors = check(args.root, manifest)
    if errors:
        print('Source preflight FAILED:\n' + '\n'.join(f'- {x}' for x in errors))
        raise SystemExit(1)
    print('Source preflight passed (presence and pinned local dependency hashes only).')


if __name__ == '__main__':
    main()
