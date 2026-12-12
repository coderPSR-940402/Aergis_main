import io
import json
import os
from pathlib import Path
import subprocess
import tempfile
import unittest
from unittest.mock import patch
from zipfile import ZipFile

from build_delivery import (filename, metadata, product, verify_abis, verify_identity,
                            version_name)
from verify_apk import UNIVERSAL
from changelog import generate, history, prior_sizes, measurements
from production_release import source_version, sign

ROOT = Path(__file__).resolve().parents[1]


class DeliveryTests(unittest.TestCase):
    def test_milestone_and_update_order(self):
        version, channel, floor = product(ROOT)
        with patch('build_delivery.output', return_value='a'*40):
            env = dict(GITHUB_ACTIONS='true', GITHUB_EVENT_NAME='pull_request',
                       GITHUB_REPOSITORY='example/app', GITHUB_SHA='a'*40, AERGIS_BUILD_DATE='2026-01-01T00:00:00Z',
                       GITHUB_RUN_NUMBER='532', GITHUB_RUN_ID='2222', GITHUB_RUN_ATTEMPT='1')
            a = metadata(env)
            retry = metadata(dict(env, GITHUB_RUN_ATTEMPT='2'))
            b = metadata(dict(env, GITHUB_RUN_NUMBER='533', GITHUB_EVENT_NAME='push', GITHUB_REF='refs/heads/main'))
        self.assertEqual((a['origin'], b['origin']), ('PR', 'Main'))
        self.assertEqual(a['version_code'], floor + 532)
        self.assertEqual(a['version_code'], retry['version_code'])
        self.assertNotEqual(a['run_attempt'], retry['run_attempt'])
        self.assertEqual(a['product_version'], b['product_version'])
        self.assertEqual(b['version_code'], a['version_code']+1)
        self.assertIn(f'v{version}-{a["channel"]}.532-arm64-aaaaaaa.apk', filename(a, 'arm64'))
        self.assertIn('unsigned', filename(a, 'release'))
        self.assertEqual('1.0.0', version_name('1.0.0', 'stable', 1, True))
        self.assertEqual('1.0.0-preview.1', version_name('1.0.0', 'stable', 1))
        for name in ('beta', 'rc'):
            self.assertEqual(f'1.0.0-{name}.1', version_name('1.0.0', name, 1))

    def test_historical_rollback_and_current_source(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            (root/'app').mkdir()
            (root/'app/build.gradle.kts').write_text('    versionName = "0.9.0-preview"\n')
            self.assertEqual('0.9.0', source_version(root, 99)['version_name'])
            (root/'baseline.properties').write_text('product.version=1.2.3\nproduct.channel=rc\nproduct.versionCode.floor=1000\n')
            self.assertEqual('1.2.3-rc.99', source_version(root, 99)['version_name'])

    def test_wrong_architecture_missing_jni_and_wrong_run_fail(self):
        for abis in (UNIVERSAL, {'arm64-v8a'}, set()):
            archive = io.BytesIO()
            with ZipFile(archive, 'w') as z:
                for abi in abis:
                    z.writestr(f'lib/{abi}/libmediapipe_tasks_jni.so', b'test')
                z.writestr('lib/arm64-v8a/helper.so', b'test')
            for variant in ('arm64', 'release', 'debug'):
                if abis and (variant == 'arm64') == (len(abis) == 1):
                    self.assertEqual(sorted(abis), verify_abis(archive, variant))
                else:
                    with self.assertRaises(ValueError):
                        verify_abis(archive, variant)
        with self.assertRaises(ValueError):
            verify_identity('"Aergis|wrong"', metadata({'AERGIS_BUILD_DATE': 'date'}), 'debug')

    def test_primary_artifact_is_isolated(self):
        workflow = (ROOT/'.github/workflows/ci.yml').read_text()
        for name in ('ARM64-Installable', 'Universal-Debug', 'Unsigned-Release', 'Verification',
                     'Diagnostics', 'Test-Reports', 'Changelog'):
            self.assertEqual(1, workflow.count('name: Aergis-'+name+'\n'))
        primary = workflow.split('name: Aergis-ARM64-Installable\n')[1].split('      - name:')[0]
        self.assertIn('path: build/delivery/ARM64-Installable/\n', primary)
        self.assertEqual(primary.count('path:'), 1)

    def test_optional_measurements_use_only_the_requested_source(self):
        sha = 'b'*40
        with tempfile.TemporaryDirectory() as tmp:
            archive = Path(tmp)/'previous.zip'
            with ZipFile(archive, 'w') as z:
                z.writestr('baseline.json', json.dumps(dict(commit=sha)))
                z.writestr('app/build/outputs/apk/debug/app-debug.apk', b'1234')
                z.writestr('app/build/outputs/apk/release/app-release-unsigned.apk', b'123')
            with patch.dict(os.environ, AERGIS_PREVIOUS_ARCHIVE=str(archive)):
                self.assertEqual({'debug': 4, 'release': 3}, measurements(dict(origin='Local', comparison=sha)))
                self.assertEqual({}, measurements(dict(origin='Local', comparison='a'*40)))
            responses = [dict(workflow_runs=[dict(head_sha=sha, event='push', id=12)]),
                         dict(artifacts=[dict(name='Aergis-apks-'+sha, id=3, expired=False)])]
            with patch.dict(os.environ, GH_TOKEN='fixture'), patch('changelog.output',
                    side_effect=[json.dumps(r) for r in responses]), patch('changelog.subprocess.check_output',
                    return_value=archive.read_bytes()):
                meta = dict(origin='PR', repository='test/repo', comparison=sha, commit='c'*40)
                self.assertEqual({'debug': 4, 'release': 3}, measurements(meta))

    def test_modified_request_rejected_before_key_access(self):
        with patch.dict(os.environ, AERGIS_REQUEST_DIGEST='0'*64), patch.object(Path, 'read_bytes', return_value=b'{}'):
            with self.assertRaisesRegex(ValueError, 'changed after source selection'):
                sign()

    def test_history_and_measurements(self):
        with tempfile.TemporaryDirectory() as tmp:
            cwd = Path.cwd()
            self.addCleanup(os.chdir, cwd)
            os.chdir(tmp)
            def git(*args):
                return subprocess.check_output(['git', *args], text=True).strip()
            git('init', '-q', '-b', 'main')
            git('config', 'user.name', 'Test')
            git('config', 'user.email', 'a@example.invalid')
            git('commit', '--allow-empty', '-qm', 'initial')
            base = git('rev-parse', 'HEAD')
            git('switch', '-qc', 'topic')
            git('commit', '--allow-empty', '-qm', 'fix: restore access')
            git('switch', '-q', 'main')
            git('merge', '--no-ff', '-qm', 'Merge pull request #23 from example/topic', 'topic')
            head = git('rev-parse', 'HEAD')
            for missing in (None, head, '0'*40):
                self.assertFalse(any(history(missing, head)[1].values()))
            archive = io.BytesIO()
            with ZipFile(archive, 'w') as z:
                z.writestr('baseline.json', json.dumps(dict(commit=base, apks={'debug': {'bytes': 90}})))
            self.assertEqual({}, prior_sizes(archive, head))
            meta = dict(commit=head, comparison=base, origin='PR', repository='test/repo',
                        version_name='1.2.3-beta.5', product_version='1.2.3', channel='beta', run_number=5,
                        run_attempt=2, build_date='2026-01-01', apks={'debug': {'bytes': 120}})
            with patch.dict(os.environ, GITHUB_STEP_SUMMARY='summary'):
                generate(meta, prior_sizes(archive, base), Path('out'))
            data = json.loads(Path('out/changelog.json').read_text())
            self.assertEqual(30, data['sizes']['debug']['difference'])
            self.assertEqual('PR validation', data['context'])
            self.assertEqual(1, sum(map(len, data['sections'].values())))
            self.assertEqual(23, data['sections']['Bug fixes'][0]['pr'])
            self.assertEqual(Path('summary').read_text(), Path('out/changelog.md').read_text())
            os.chdir(cwd)
