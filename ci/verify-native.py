#!/usr/bin/env python3
"""Audit every packaged native library's ELF PT_LOAD alignment (not ZIP alignment)."""
import argparse
import json
import re
import struct
import sys
import zipfile
from pathlib import Path

PAGE = 16384
LIB = re.compile(r'^(?:[^/]+/)?lib/([^/]+)/[^/]+\.so$')
MACHINES = {'arm64-v8a': (2, 183), 'armeabi-v7a': (1, 40), 'x86': (1, 3), 'x86_64': (2, 62)}


def elf_loads(data, abi):
    if len(data) < 16 or data[:4] != b'\x7fELF' or data[5] != 1 or data[6] != 1:
        raise ValueError('not a supported little-endian ELF')
    cls = data[4]
    if cls not in (1, 2):
        raise ValueError('unknown ELF class')
    hdr = struct.Struct('<16sHHIQQQIHHHHHH' if cls == 2 else '<16sHHIIIIIHHHHHH')
    ph = struct.Struct('<IIQQQQQQ' if cls == 2 else '<IIIIIIII')
    if len(data) < hdr.size:
        raise ValueError('truncated ELF header')
    h = hdr.unpack_from(data)
    if (cls, h[2]) != MACHINES.get(abi) or h[1] != 3 or h[3] != 1 or h[8] != hdr.size:
        raise ValueError('ELF ABI/type/version/header mismatch')
    offset, entry_size, count = h[5], h[9], h[10]
    if not count or count == 65535 or entry_size != ph.size or offset < hdr.size or offset + count * entry_size > len(data):
        raise ValueError('invalid program header table')
    loads = []
    for i in range(count):
        v = ph.unpack_from(data, offset + i * entry_size)
        if v[0] != 1:
            continue
        if cls == 2:
            _, _, off, addr, _, filesz, memsz, align = v
        else:
            _, off, addr, _, filesz, memsz, _, align = v
        if filesz > memsz or off + filesz > len(data):
            raise ValueError('invalid PT_LOAD bounds')
        if align < PAGE or align & (align - 1) or (addr - off) % align:
            raise ValueError(f'PT_LOAD alignment {align}, offset {off}, vaddr {addr} incompatible with 16 KiB')
        loads.append(align)
    if not loads:
        raise ValueError('no PT_LOAD segments')
    return loads


def audit(path, required_abi='arm64-v8a'):
    results, errors, abis = [], [], set()
    with zipfile.ZipFile(path) as z:
        seen = set()
        for item in z.infolist():
            match = LIB.fullmatch(item.filename)
            if not match:
                continue
            try:
                if item.filename in seen:
                    raise ValueError('duplicate native library path')
                seen.add(item.filename)
                abi = match[1]
                if item.file_size > 256 * 1024 * 1024:
                    raise ValueError('native library exceeds 256 MiB audit limit')
                loads = elf_loads(z.read(item), abi)
                abis.add(abi)
                results.append({'path': item.filename, 'abi': abi, 'load_alignments': loads, 'compression': item.compress_type})
            except (ValueError, struct.error, zipfile.BadZipFile, RuntimeError) as e:
                errors.append(f'{item.filename}: {e}')
    if required_abi not in abis:
        errors.append(f'no verified native libraries for required ABI {required_abi}')
    return {'artifact': str(path), 'required_abi': required_abi, 'libraries': results, 'errors': errors, 'passed': not errors}


def main():
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument('artifact', type=Path)
    p.add_argument('--report', type=Path, required=True)
    p.add_argument('--abi', default='arm64-v8a', choices=MACHINES)
    a = p.parse_args()
    try:
        result = audit(a.artifact, a.abi)
    except (OSError, zipfile.BadZipFile) as e:
        result = {'artifact': str(a.artifact), 'errors': [str(e)], 'passed': False}
    a.report.parent.mkdir(parents=True, exist_ok=True)
    a.report.write_text(json.dumps(result, indent=2) + '\n')
    print(json.dumps(result, indent=2))
    return 0 if result['passed'] else 1


if __name__ == '__main__':
    sys.exit(main())
