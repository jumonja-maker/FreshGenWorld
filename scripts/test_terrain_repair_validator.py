"""The local package check stays portable without letting archived CI gates invent evidence."""
import hashlib
import os
from pathlib import Path
import subprocess
import sys
import tempfile
import unittest
from unittest.mock import patch

from release_identity import release_sha
import validate_terrain_repair as validator


class TerrainRepairInputsTest(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.root = Path(temp.name)
        self.local = self.root / 'workspace.jar'
        self.dist = self.root / 'dist.jar'
        self.external = self.root / 'external.jar'
        self.valid = b'published baseline'
        self.local.write_bytes(self.valid)
        self.enterContext(patch.dict(os.environ))
        os.environ.pop(validator.BASELINE_ENV, None)
        self.enterContext(patch.multiple(validator, BASELINE=self.local, DIST_BASELINE=self.dist,
                                         BASELINE_SHA=hashlib.sha256(self.valid).hexdigest()))

    def test_manifest_only_used_without_jar_or_override(self):
        self.local.unlink()
        with patch.object(validator, 'BASELINE_SHA', 'ac9423cca905034f83af66564168b52ec428a65f1ece8c0984709fc184e6981c'):
            self.assertIn('fabric.mod.json', validator.baseline_contract()['entries'])
            with self.assertRaises(FileNotFoundError):
                validator.baseline_contract(self.external)
            self.dist.write_bytes(b'untrusted')
            with self.assertRaises(AssertionError):
                validator.baseline_contract()
            self.dist.unlink()
            with patch.object(validator, 'BASELINE_MANIFEST_SHA', '0' * 64):
                with self.assertRaisesRegex(AssertionError, 'Damaged baseline'):
                    validator.baseline_contract()

    def test_lookup_prefers_dist_and_does_not_fall_back_on_digest_mismatch(self):
        self.assertEqual(self.valid, validator.baseline_bytes())
        self.dist.write_bytes(b'unknown')
        with self.assertRaisesRegex(AssertionError, 'Wrong 0.9.0 baseline'):
            validator.baseline_bytes()
        self.dist.write_bytes(self.valid)
        self.local.unlink()
        self.assertEqual(self.valid, validator.baseline_bytes())

    def test_explicit_path_before_env_before_defaults(self):
        os.environ[validator.BASELINE_ENV] = str(self.external)
        with self.assertRaisesRegex(FileNotFoundError, 'external.jar'):
            validator.baseline_bytes()
        self.assertEqual(self.valid, validator.baseline_bytes(self.local))
        self.external.write_bytes(self.valid)
        self.local.write_bytes(b'different')
        self.assertEqual(self.valid, validator.baseline_bytes())
        with self.assertRaisesRegex(AssertionError, 'Expected SHA-256'):
            validator.baseline_bytes(self.local)

    def test_missing_default_explains_both_locations(self):
        self.local.unlink()
        with self.assertRaisesRegex(FileNotFoundError, 'dist.jar.*workspace.jar.*--baseline'):
            validator.baseline_bytes()

    def test_cli_rejects_missing_file_without_a_traceback(self):
        result = subprocess.run([sys.executable, validator.__file__, '--baseline', str(self.external)],
                                text=True, capture_output=True)
        self.assertEqual(2, result.returncode)
        self.assertIn(validator.BASELINE_ENV, result.stderr)
        self.assertIn('SHA-256', result.stderr)
        self.assertNotIn('Traceback', result.stderr)


class ArchivedReleaseIdentityTest(unittest.TestCase):
    def test_source_commit_is_required_even_for_build(self):
        with patch.dict(os.environ, {}, clear=True):
            with self.assertRaisesRegex(SystemExit, 'GITHUB_SHA'):
                release_sha(publish=False)
            os.environ['GITHUB_SHA'] = 'HEAD'
            with self.assertRaisesRegex(SystemExit, '40-character'):
                release_sha(publish=False)

    def test_only_publish_needs_the_run_url(self):
        with patch.dict(os.environ, {'GITHUB_SHA': 'a' * 40}, clear=True):
            self.assertEqual('a' * 40, release_sha(publish=False))
            with self.assertRaisesRegex(SystemExit, 'GITHUB_RUN_ID'):
                release_sha()
            os.environ.update(GITHUB_SERVER_URL='https://github.com', GITHUB_REPOSITORY='example/repo',
                              GITHUB_RUN_ID='13')
            self.assertEqual('a' * 40, release_sha())


@unittest.skipUnless(validator.CANDIDATE.is_file(), 'Requires the current Gradle build')
class RuntimeClassManifestTest(unittest.TestCase):
    target = 'dev/freshgenerator/mixin/client/WeatherEffectRendererMixin.class'

    @classmethod
    def setUpClass(cls):
        with validator.ZipFile(validator.CANDIDATE) as jar:
            cls.entries = {n: jar.read(n) for n in jar.namelist() if not n.endswith('/')}

    def check_runtime(self, entries):
        with tempfile.TemporaryDirectory() as temp:
            path = Path(temp) / 'candidate.jar'
            with validator.ZipFile(path, 'w') as archive:
                for name, body in entries.items():
                    archive.writestr(name, body)
            with validator.ZipFile(path) as archive:
                digests = {name: hashlib.sha256(archive.read(name)).hexdigest() for name in entries}
                return validator.validate_runtime(archive, digests, validator.ROOT / 'build')

    def test_unmodified_classes_survive_repack(self):
        manifest = self.check_runtime(self.entries)
        self.assertIn(self.target, manifest)

    def test_missing_class(self):
        entries = self.entries.copy()
        del entries[self.target]
        with self.assertRaisesRegex(AssertionError, 'inventory mismatch.*WeatherEffectRendererMixin'):
            self.check_runtime(entries)

    def test_other_class_under_same_path(self):
        entries = self.entries.copy()
        entries[self.target] = entries['dev/freshgenerator/FreshGenerator.class']
        with self.assertRaisesRegex(AssertionError, 'Wrong this_class.*WeatherEffectRendererMixin'):
            self.check_runtime(entries)

    def test_body_changed_with_original_name(self):
        entries = self.entries.copy()
        # In extractPhysicalRain, change the first setRainQuads(state, 0) to 1.
        old = entries[self.target]
        offset = old.index(b'\x19\x04\x03\xb8') + 2
        entries[self.target] = old[:offset] + b'\x04' + old[offset + 1:]
        validator.check_class_name(self.target, entries[self.target])
        with self.assertRaisesRegex(AssertionError, 'bytecode mismatch.*WeatherEffectRendererMixin'):
            self.check_runtime(entries)

    def test_format_and_truncation(self):
        body = self.entries[self.target]
        for broken in (b'', b'\0' + body[1:], body[:6] + b'\0\x44' + body[8:], body[:10], body[:28]):
            with self.subTest(length=len(broken)), self.assertRaises(AssertionError):
                validator.check_class_name(self.target, broken)
