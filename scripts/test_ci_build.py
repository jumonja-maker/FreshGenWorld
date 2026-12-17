from pathlib import Path
import os
import shutil
import subprocess
import tempfile
import unittest


@unittest.skipUnless(shutil.which("bash"), "requires Bash")
class ConfigurationRetryTest(unittest.TestCase):
    def run_fixture(self, mode):
        with tempfile.TemporaryDirectory() as root:
            directory = Path(root)
            # Git Bash prepends /usr/bin to PATH, so use a shell function to skip real waits.
            shim = directory / "test-env.sh"
            shim.write_text('sleep() { echo "$1" >> waits; }\n', newline='')
            source = """
echo "$*" >> calls
if [[ "$SCENARIO" == "recover" && -f waits ]]; then exit 0; fi
if [[ "$SCENARIO" == "compile" ]]; then echo '> Task :compileJava FAILED'; fi
if [[ "$SCENARIO" == "other" ]]; then echo 'test failure'; exit 3; fi
echo "Could not GET 'https://repo.maven.apache.org/maven2/example.pom'"
echo 'Received status code 429 from server: Too Many Requests'
exit 7
"""
            path = directory / "gradle"
            path.write_text('#!/usr/bin/env bash\n' + source + '\n', newline='')
            path.chmod(0o755)
            shutil.copyfile(Path(__file__).with_name('ci_build.sh'), directory / 'ci_build.sh')
            env = dict(os.environ, PATH=root + os.pathsep + os.environ['PATH'], SCENARIO=mode,
                       BASH_ENV=shim.as_posix())
            result = subprocess.run(['bash', 'ci_build.sh'], cwd=root, env=env,
                                    capture_output=True, text=True, timeout=15)
            calls = (directory / 'calls').read_text().splitlines()
            self.assertEqual(['--no-daemon --console=plain build'] * len(calls), calls)
            waits = directory / 'waits'
            return result.returncode, len(calls), waits.read_text().splitlines() if waits.exists() else []

    def test_transient_and_persistent_rate_limits(self):
        self.assertEqual((0, 2, ['30']), self.run_fixture('recover'))
        self.assertEqual((7, 3, ['30', '60']), self.run_fixture('limit'))

    def test_never_retry_task_failures_or_other_errors(self):
        self.assertEqual((7, 1, []), self.run_fixture('compile'))
        self.assertEqual((3, 1, []), self.run_fixture('other'))
