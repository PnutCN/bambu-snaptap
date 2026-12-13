# SPDX-License-Identifier: GPL-3.0-or-later
"""Exercise the workflow's signing shell with a stand-in Gradle and no real credentials."""

import os
import re
import subprocess
import tempfile
import textwrap
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
WORKFLOW = (ROOT / ".github/workflows/build.yml").read_text()
GUIDE = (ROOT / "docs/TESTING_AND_CI.md").read_text()
SECRETS = {
    "ANDROID_KEYSTORE_BASE64": "dGVzdA==",
    "ANDROID_KEYSTORE_PASSWORD": "example",
    "ANDROID_KEY_ALIAS": "example",
    "ANDROID_KEY_PASSWORD": "example",
}


class AndroidBuildTests(unittest.TestCase):
    def build(self, ref, event="push", secrets=None, run_number=42, publish=False):
        step = WORKFLOW.split("id: build\n", 1)[1].split("\n      - name:", 1)[0]
        script = textwrap.dedent(step.split("run: |\n", 1)[1])
        with tempfile.TemporaryDirectory() as tmp:
            wrapper = Path(tmp) / "gradlew"
            wrapper.write_text(
                '#!/bin/bash\nset -eu\n'
                '[[ "$1" == assembleRelease ]]\n'
                'if [[ "${ANDROID_REQUIRE_RELEASE_SIGNING:-}" == true ]]; then\n'
                '  [[ "$(cat "$ANDROID_KEYSTORE_PATH")" == test ]]\n'
                'fi\n'
                'echo "gradle:$ANDROID_VERSION_CODE:${ANDROID_VERSION_NAME:-}:${ANDROID_REQUIRE_RELEASE_SIGNING:-}"\n'
            )
            wrapper.chmod(0o700)
            output = Path(tmp) / "output"
            output.touch()
            env = dict.fromkeys(SECRETS, "")
            env.update(secrets or {})
            env.update(PATH=os.environ["PATH"], RUNNER_TEMP=tmp, GITHUB_OUTPUT=str(output),
                       GITHUB_RUN_NUMBER=str(run_number), GITHUB_REF=ref, GITHUB_EVENT_NAME=event,
                       GITHUB_REF_NAME=ref.split("/")[-1], PUBLISH_RELEASE=str(publish).lower())
            result = subprocess.run(["bash", "-c", script], cwd=tmp, env=env, text=True, capture_output=True)
            return result, output.read_text().strip()

    def test_tag_rejects_each_missing_secret_before_gradle(self):
        for missing in SECRETS:
            with self.subTest(missing=missing):
                result, mode = self.build("refs/tags/v2.1.0", secrets={**SECRETS, missing: ""})
                self.assertNotEqual(result.returncode, 0)
                self.assertIn("::error::", result.stdout)
                self.assertNotIn("gradle:", result.stdout)
                self.assertFalse(mode)
        result, _ = self.build("refs/heads/main", "workflow_dispatch", publish=True)
        self.assertNotEqual(result.returncode, 0)

    def test_signed_tags_inject_monotonic_version_code(self):
        for run in (42, 43):
            result, mode = self.build("refs/tags/v2.1.0", secrets=SECRETS, run_number=run)
            self.assertEqual(0, result.returncode, result.stderr)
            self.assertEqual("mode=release-keystore", mode)
            self.assertIn(f"gradle:{100000 + run}:2.1.0:true", result.stdout)

    def test_debug_artifacts_cannot_enter_public_release(self):
        for ref, event in (("refs/pull/1/merge", "pull_request"), ("refs/heads/main", "push")):
            result, mode = self.build(ref, event)
            self.assertEqual(0, result.returncode, result.stderr)
            self.assertEqual("mode=debug-fallback", mode)
        release = WORKFLOW.split("\n  release:\n", 1)[1].split("runs-on:", 1)[0]
        self.assertIn("needs.build-and-verify-apks.outputs.signing == 'release-keystore' &&", release)

    def test_documented_suite_totals_and_app_ids_match_ci(self):
        floor = int(re.search(r'MIN_JVM_TESTS: "(\d+)"', WORKFLOW)[1])
        rows = re.findall(r"^\| (?:data|domain|nfc[.\w]*|ui|vision) \| (\d+) \| (\d+) \|$", GUIDE, re.M)
        self.assertEqual(floor, sum(int(count) for _, count in rows))
        suites = sum(int(count) for count, _ in rows)
        self.assertIn(f"| **Total** | {suites} | {floor} |", GUIDE)
        self.assertIn(f"--min-tests {floor}", GUIDE)
        self.assertIn("com.bambusnaptap", GUIDE)
        self.assertIn("com.spoolsnaptap", GUIDE)
        self.assertIn('applicationId = "com.spoolsnaptap"', (ROOT / "app/build.gradle.kts").read_text())

    def test_protocol_controls_have_minimum_touch_height(self):
        picker = (ROOT / "app/src/main/java/com/bambusnaptap/ui/components/EcosystemPicker.kt").read_text()
        for control in ("EcosystemChip", "EcosystemSetting", "EcosystemPicker"):
            body = picker.split(f"fun {control}(", 1)[1].split("\n}", 1)[0]
            self.assertIn(".heightIn(min = 48.dp)", body, control)


if __name__ == "__main__":
    unittest.main()
