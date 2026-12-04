#!/usr/bin/env python3
"""Fail closed if the recovered project's source/dependencies are incomplete."""
import argparse
import hashlib
import json
import xml.etree.ElementTree as ET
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
    'data-local/src/main/kotlin/com/gaurishankar/browser/data/EvidenceNoteCodec.kt',
    'security/src/main/kotlin/com/gaurishankar/browser/security/AndroidKeystoreCrypto.kt',
    'webext-core/src/main/kotlin/com/gaurishankar/browser/webext/WebExtensionJsonCodec.kt',
    'engine-gecko/src/main/kotlin/com/gaurishankar/browser/engine/gecko/GeckoEngineAdapter.kt',
)

ROOM_SCHEMA = 'data-local/schemas/com.gaurishankar.browser.data.GaurishankarDatabase/1.json'
DISABLED_ANDROID_WORKFLOW = '.github/workflows-disabled/build-android.yml'
ACTIVE_ANDROID_WORKFLOW = '.github/workflows/build-android.yml'


VERIFICATION_NS = 'https://schema.gradle.org/dependency-verification'
NS = {'dv': VERIFICATION_NS}


def verification_entries(root: ET.Element):
    """Read only Gradle's component/artifact checksum hierarchy."""
    if root.tag != f'{{{VERIFICATION_NS}}}verification-metadata':
        raise ValueError('unexpected Gradle verification metadata namespace or root')
    components = root.findall('./dv:components/dv:component', NS)
    hashes = root.findall('./dv:components/dv:component/dv:artifact/dv:sha256', NS)
    return components, hashes


def check_verification_metadata(path: Path) -> list[str]:
    errors: list[str] = []
    if not path.is_file():
        return [f'missing {path.name}']
    try:
        root = ET.parse(path).getroot()
        components, hashes = verification_entries(root)
    except (ET.ParseError, OSError, ValueError) as exc:
        return [f'invalid Gradle verification metadata: {exc}']

    if not components:
        errors.append('Gradle verification metadata contains no components')
    if not hashes:
        errors.append('Gradle verification metadata contains no SHA-256 checksums')
    for component in components:
        coordinate = ':'.join(component.get(k, '') for k in ('group', 'name', 'version'))
        if any(not component.get(k, '').strip() for k in ('group', 'name', 'version')):
            errors.append('Gradle verification metadata contains incomplete component coordinates')
        artifacts = component.findall('./dv:artifact', NS)
        if not artifacts:
            errors.append(f'Gradle verification metadata contains no artifacts for {coordinate}')
        for artifact in artifacts:
            name = artifact.get('name', '')
            if not name.strip():
                errors.append(f'Gradle verification metadata contains unnamed artifact for {coordinate}')
            if not artifact.findall('./dv:sha256', NS):
                errors.append(f'Gradle verification metadata contains no SHA-256 for {coordinate}/{name}')
    for node in hashes:
        value = node.attrib.get('value', '')
        if len(value) != 64 or any(ch not in '0123456789abcdefABCDEF' for ch in value):
            errors.append('Gradle verification metadata contains malformed SHA-256')
            break
    return errors


def check(root: Path, manifest: dict) -> list[str]:
    errors: list[str] = []
    required = [
        'settings.gradle.kts', 'build.gradle.kts', 'gradle.properties',
        'gradlew', 'gradlew-ci',
        'ci/bootstrap-gradle.sh', 'ci/toolchain.env', 'ci/dependency-locks.init.gradle',
        'app/src/main/AndroidManifest.xml',
        'tests/test_architecture_boundaries.py',
        ROOM_SCHEMA,
        DISABLED_ANDROID_WORKFLOW,
    ]
    required += [f'{module}/build.gradle.kts' for module in MODULES]
    required += list(PRODUCTION_SOURCES)

    for name in required:
        if not (root / name).is_file():
            errors.append(f'missing {name}')

    if (root / ACTIVE_ANDROID_WORKFLOW).exists():
        errors.append(f'APK-producing workflow must remain disabled: {ACTIVE_ANDROID_WORKFLOW}')

    lockfiles = sorted(root.rglob('gradle.lockfile'))
    if not lockfiles:
        errors.append('no Gradle dependency lockfiles found')

    errors += check_verification_metadata(root / 'gradle/verification-metadata.xml')

    for cache in root.rglob('__pycache__'):
        if cache.is_dir():
            errors.append(f'transient cache committed: {cache.relative_to(root)}')
    for pyc in root.rglob('*.pyc'):
        if pyc.is_file():
            errors.append(f'transient bytecode committed: {pyc.relative_to(root)}')
    for packaged in root.rglob('*'):
        if packaged.is_file() and packaged.suffix.lower() in {'.apk', '.aab', '.apks'}:
            errors.append(f'packaged Android artifact committed: {packaged.relative_to(root)}')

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

    lock_count = sum(1 for _ in args.root.rglob('gradle.lockfile'))
    verification_root = ET.parse(args.root / 'gradle/verification-metadata.xml').getroot()
    components, hashes = verification_entries(verification_root)
    component_count = len(components)
    hash_count = len(hashes)
    print(
        'Source preflight passed '
        f'(pinned local dependencies, {lock_count} lockfiles, '
        f'{component_count} verified components, {hash_count} SHA-256 entries, '
        'Room schema present, APK workflow disabled).'
    )


if __name__ == '__main__':
    main()
