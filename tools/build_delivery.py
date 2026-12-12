"""Stage verified Android outputs. No network or release credentials required."""
from datetime import datetime, timezone
import hashlib
import json
import os
from pathlib import Path
import re
import shutil
import subprocess

from verify_apk import verify_abis, verify_device_contract, verify_metadata, verify_models

OUTPUTS = {
    'arm64': ('arm64', 'ARM64-Installable'),
    'debug': ('universal-debug', 'Universal-Debug'),
    'release': ('universal-unsigned', 'Unsigned-Release'),
}


def product(root=Path('.')):
    entries = dict(line.strip().split('=', 1) for line in (root/'baseline.properties').read_text().splitlines()
                   if line.startswith('product.'))
    version, channel = entries['product.version'], entries['product.channel']
    if not re.fullmatch(r'(0|[1-9][0-9]*)(\.(0|[1-9][0-9]*)){2}', version):
        raise ValueError('Invalid semantic product version')
    if channel not in ('preview', 'beta', 'rc', 'stable'):
        raise ValueError('Unknown release channel')
    return version, channel, int(entries['product.versionCode.floor'])


def version_name(version, channel, number, production=False):
    if channel == 'stable':
        if production:
            return version
        channel = 'preview'
    return f'{version}-{channel}.{number or "local"}'


def output(*args):
    return subprocess.check_output(args, text=True).strip()


def metadata(env):
    version, channel, floor = product()
    ci = env.get('GITHUB_ACTIONS') == 'true'
    number = int(env['GITHUB_RUN_NUMBER']) if ci else None
    sha = output('git', 'rev-parse', 'HEAD')
    if ci and sha != env['GITHUB_SHA']:
        raise ValueError('Checkout differs from CI source')
    if not ci and output('git', 'status', '--porcelain'):
        sha += '-dirty'
    origin = ('Local' if not ci else 'PR' if env.get('GITHUB_EVENT_NAME') == 'pull_request'
              else 'Main' if env.get('GITHUB_REF') == 'refs/heads/main' else 'Manual')
    repo = env['GITHUB_REPOSITORY'] if ci else 'unavailable'
    run = int(env['GITHUB_RUN_ID']) if ci else None
    attempt = int(env['GITHUB_RUN_ATTEMPT']) if ci else None
    return dict(product_version=version, channel='preview' if channel == 'stable' else channel,
                version_name=version_name(version, channel, number),
                version_code=floor + number if ci else int(env.get('AERGIS_LOCAL_VERSION_CODE', floor)),
                repository=repo, origin=origin, branch=env.get('GITHUB_REF_NAME'), commit=sha,
                workflow=env.get('GITHUB_WORKFLOW'), pull_request=env.get('AERGIS_PR') or None, run_id=run, run_number=number, run_attempt=attempt,
                run_url=f'https://github.com/{repo}/actions/runs/{run}/attempts/{attempt}' if ci else None,
                baseline_ref='baseline-successful-apk', comparison=env.get('AERGIS_BASE') or None,
                build_date=env['AERGIS_BUILD_DATE'])


def verify_identity(manifest, meta, variant):
    values = ('Aergis', meta['product_version'], meta['channel'], meta['run_number'],
              meta['run_id'], meta['run_attempt'], variant,
              'arm64-v8a' if variant == 'arm64' else 'universal', meta['build_date'],
              meta['commit'], meta['origin'], meta['repository'])
    expected = '|'.join(str(x) if x is not None else 'unavailable' for x in values)
    if f'"{expected}"' not in manifest:
        raise ValueError('Build identity does not match the tested source and workflow')


def filename(meta, variant):
    arch = OUTPUTS[variant][0]
    revision = meta['commit'][:7] + ('-dirty' if meta['commit'].endswith('-dirty') else '')
    return f"Aergis-v{meta['version_name']}-{arch}-{revision}.apk"


def stage(meta, root=Path('build/delivery')):
    tools = Path(os.environ['ANDROID_HOME'])/'build-tools/36.0.0'
    checks = root/'Verification'
    checks.mkdir(parents=True, exist_ok=True)
    hashes = []
    meta['apks'] = {}
    meta['generated_at'] = datetime.now(timezone.utc).strftime('%Y-%m-%dT%H:%M:%SZ')
    for variant, (_, folder) in OUTPUTS.items():
        path = Path('app/build/outputs/apk')/variant
        apk, = path.glob('*.apk')
        badging = output(tools/'aapt', 'dump', 'badging', apk)
        verify_metadata(badging, meta['version_code'], meta['version_name'])
        verify_device_contract(badging)
        verify_models(apk)
        abis = verify_abis(apk, variant)
        manifest = output(tools/'aapt', 'dump', 'xmltree', apk, 'AndroidManifest.xml')
        verify_identity(manifest, meta, variant)
        if variant != 'debug' and 'application-debuggable' in badging:
            raise ValueError('Debuggable release variant')
        output(tools/'zipalign', '-c', '-P', '16', '4', apk)
        (checks/f'{variant}-badging.txt').write_text(badging+'\n')
        signer = None
        if variant != 'release':
            report = output(tools/'apksigner', 'verify', '--verbose', '--print-certs', apk)
            signer = Path('ci/preview-certificate.sha256').read_text().strip()
            if re.findall(r'^Signer #\d+ certificate SHA-256 digest: ([0-9a-f]+)$', report, re.M) != [signer]:
                raise ValueError('Incorrect preview certificate')
            (checks/f'{variant}-signing.txt').write_text(report+'\n')
        elif subprocess.run([tools/'apksigner', 'verify', apk], capture_output=True).returncode == 0:
            raise ValueError('Expected an unsigned release')
        dest = root/folder/filename(meta, variant)
        dest.parent.mkdir(parents=True, exist_ok=False)
        shutil.copyfile(apk, dest)
        if list(dest.parent.iterdir()) != [dest]:
            raise ValueError(f'Unexpected file in {folder}')
        with dest.open('rb') as stream:
            digest = hashlib.file_digest(stream, 'sha256').hexdigest()
        hashes.append(f'{digest}  {dest.name}\n')
        meta['apks'][variant] = dict(filename=dest.name, bytes=dest.stat().st_size, sha256=digest,
                                     abis=abis, certificate_sha256=signer)
    (checks/'apk-sha256.txt').write_text(''.join(hashes))
    (checks/'baseline.json').write_text(json.dumps(meta, indent=2)+'\n')


if __name__ == '__main__':
    stage(metadata(os.environ))
