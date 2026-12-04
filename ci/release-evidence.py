#!/usr/bin/env python3
"""Bind both real-device smoke reports to the exact APK, commit and Actions attempt.
This verifies report consistency, not device authenticity or browser functionality.
"""
import argparse, hashlib, json, re, sys
from pathlib import Path

def sha(path):
    with path.open('rb') as f: return hashlib.file_digest(f, 'sha256').hexdigest()

def verify(apk, reports, commit, run, attempt):
    digest = sha(apk)
    if not re.fullmatch(r'[0-9a-f]{40}', commit) or not re.fullmatch(r'[1-9][0-9]*', run) or not re.fullmatch(r'[1-9][0-9]*', attempt):
        raise ValueError('invalid CI identity')
    devices = set(); rows = []
    for page in (4096, 16384):
        folder = reports / str(page)
        ev = json.loads((folder / 'evidence.json').read_text())
        expected = {'schema': 1, 'commit': commit, 'run_id': run, 'run_attempt': attempt, 'apk_sha256': digest, 'page_size': page, 'result': 'PASS', 'scope': 'install-launch-smoke'}
        for k,v in expected.items():
            if ev.get(k) != v: raise ValueError(f'{page}: {k} mismatch')
        serial = ev.get('device_id_sha256', '')
        if not re.fullmatch(r'[0-9a-f]{64}', serial) or serial in devices: raise ValueError('missing or repeated device identity')
        devices.add(serial)
        evidence_files = ('signature.txt','badging.txt','zipalign.txt','native.json','device.txt','apk.sha256','install.txt','launch.txt','foreground.txt','crash.txt','result.txt','cleanup.txt')
        expected_hashes = ev.get('report_sha256', {})
        if set(expected_hashes) != set(evidence_files): raise ValueError('missing evidence hashes')
        for name in evidence_files:
            if sha(folder/name) != expected_hashes[name]: raise ValueError(f'{page}: report hash mismatch: {name}')
        info = dict(line.split('=',1) for line in (folder/'device.txt').read_text().splitlines())
        if info.get('page_size') != str(page) or 'arm64-v8a' not in info.get('abi','').split(',') or int(info.get('api','0')) < 35: raise ValueError('device characteristics mismatch')
        if (folder/'apk.sha256').read_text().split()[0] != digest: raise ValueError('APK hash mismatch in runtime log')
        if not (folder/'result.txt').read_text().startswith('PASS: installed, launched, foreground'): raise ValueError('missing runtime PASS')
        if (folder/'cleanup.txt').read_text().strip() != 'Success': raise ValueError('device cleanup not verified')
        rows.append(ev)
    return {'schema':1,'commit':commit,'run_id':run,'run_attempt':attempt,'apk_sha256':digest,'scope':'install-launch-smoke only; functional regression and Play qualification not established','result':'PASS','devices':rows}

def main():
    p=argparse.ArgumentParser(); p.add_argument('apk',type=Path); p.add_argument('reports',type=Path); p.add_argument('commit'); p.add_argument('run'); p.add_argument('attempt'); p.add_argument('output',type=Path); a=p.parse_args()
    try: result=verify(a.apk,a.reports,a.commit,a.run,a.attempt)
    except (OSError,ValueError,TypeError,KeyError,IndexError) as e:
        print(f'Runtime evidence gate failed: {e}',file=sys.stderr); return 1
    a.output.write_text(json.dumps(result,indent=2)+'\n'); return 0
if __name__=='__main__': sys.exit(main())
