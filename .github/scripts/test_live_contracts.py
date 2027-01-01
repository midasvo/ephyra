import contextlib
import io
import json
import os
import tempfile
import unittest
from pathlib import Path
from unittest.mock import call, patch

import live_contracts


RATE_LIMIT = """+FAILURE: Build failed with an exception.

* What went wrong:
Configuration cache state could not be cached: error writing value of type 'org.gradle.api.internal.provider.DefaultProvider'
> Could not resolve all files for configuration ':testing:compileClasspath'.
   > Could not download junit-jupiter-6.1.3.jar (org.junit.jupiter:junit-jupiter:6.1.3)
      > Could not get resource 'https://repo.maven.apache.org/maven2/org/junit/jupiter/junit-jupiter/6.1.3/junit-jupiter-6.1.3.jar'.
         > Could not GET 'https://repo.maven.apache.org/maven2/org/junit/jupiter/junit-jupiter/6.1.3/junit-jupiter-6.1.3.jar'.
            > Received status code 429 from server: Too Many Requests
   > Could not download kotlin-test-2.5.0.jar (org.jetbrains.kotlin:kotlin-test:2.5.0)
      > Could not get resource 'https://repo.maven.apache.org/maven2/org/jetbrains/kotlin/kotlin-test/2.5.0/kotlin-test-2.5.0.jar'.
         > Could not GET 'https://repo.maven.apache.org/maven2/org/jetbrains/kotlin/kotlin-test/2.5.0/kotlin-test-2.5.0.jar'.
            > Received status code 429 from server: Too Many Requests

* Try:
> Run with --stacktrace option to get the stack trace.
"""
STARTED = ":server:jellyfin:testDebugUnitTest (Thread[Execution worker,5,main]) started.\n"
PASSED = '<testsuite><testcase classname="ItemsContractTest" name="listsMovies"/></testsuite>'
FAILED = (
    '<testsuite><testcase classname="ItemsContractTest" name="listsMovies">'
    '<failure message="expected 1 but got 0"/></testcase></testsuite>'
)

FAKE_GRADLE = """\
#!/usr/bin/env python3
import json
import os
from pathlib import Path

cache = Path(os.environ["GRADLE_USER_HOME"]) / "attempt"
attempt = int(cache.read_text()) + 1 if cache.exists() else 1
cache.write_text(str(attempt))
exit_code, log, report = json.loads(Path("attempts.json").read_text())[attempt - 1]
print(log, end="", flush=True)
if report:
    results = Path("server/jellyfin/build/test-results/testDebugUnitTest")
    results.mkdir(parents=True, exist_ok=True)
    (results / "TEST-contract.xml").write_text(report)
raise SystemExit(exit_code)
"""


class LiveContractsTest(unittest.TestCase):
    def run_contracts(self, attempts, *, stale_report=None):
        with tempfile.TemporaryDirectory() as directory, contextlib.chdir(directory):
            root = Path(directory)
            gradle = root / "gradlew"
            gradle.write_text(FAKE_GRADLE, encoding="utf-8")
            gradle.chmod(0o755)
            Path("attempts.json").write_text(json.dumps(attempts), encoding="utf-8")
            cache = root / "gradle-home"
            cache.mkdir()
            if stale_report:
                live_contracts.RESULTS.mkdir(parents=True)
                (live_contracts.RESULTS / "TEST-stale.xml").write_text(stale_report, encoding="utf-8")
            output = root / "output"
            env = {"RUNNER_TEMP": directory, "GITHUB_OUTPUT": str(output), "GRADLE_USER_HOME": str(cache)}
            with (
                patch.dict(os.environ, env),
                patch.object(live_contracts.time, "sleep") as sleep,
                patch.object(live_contracts.random, "randint", return_value=7),
                contextlib.redirect_stdout(io.StringIO()),
            ):
                code = live_contracts.main()
            result = json.loads(output.read_text(encoding="utf-8").removeprefix("result="))
            self.assertEqual(int((cache / "attempt").read_text()), result["attempts"])
            for attempt, (_, log, _) in enumerate(attempts[:result["attempts"]], 1):
                artifact = root / "live-contract-gradle" / f"gradle-{attempt}.log"
                self.assertEqual(artifact.read_text(encoding="utf-8"), log)
            return code, result, sleep.call_args_list

    def test_maven_429_retries_and_can_pass(self):
        code, result, waits = self.run_contracts([(1, RATE_LIMIT, None), (0, STARTED, PASSED)])
        self.assertEqual(code, 0)
        self.assertEqual(result["category"], "success")
        self.assertEqual(result["exit_codes"], [1, 0])
        self.assertEqual(waits, [call(37)])

    def test_persistent_maven_429_stops_after_three_attempts(self):
        code, result, waits = self.run_contracts([(1, RATE_LIMIT, None)] * 3)
        self.assertEqual(code, 1)
        self.assertEqual(result["category"], "infra_failure")
        self.assertEqual(result["exit_codes"], [1, 1, 1])
        self.assertEqual(waits, [call(37), call(67)])
        self.assertFalse(result["reached_tests"])

    def test_test_failure_does_not_retry_even_if_output_mentions_429(self):
        code, result, waits = self.run_contracts([(1, STARTED + RATE_LIMIT, FAILED)])
        self.assertEqual(code, 1)
        self.assertEqual(result["category"], "test_failure")
        self.assertEqual(result["attempts"], 1)
        self.assertEqual(result["failing"], ["ItemsContractTest.listsMovies"])
        self.assertEqual(waits, [])

    def test_started_test_task_stops_a_retry_even_without_xml(self):
        code, result, waits = self.run_contracts([(1, STARTED + RATE_LIMIT, None)])
        self.assertEqual(code, 1)
        self.assertEqual(result["category"], "build_failure")
        self.assertTrue(result["reached_tests"])
        self.assertEqual(waits, [])

    def test_stale_xml_does_not_block_a_retry(self):
        code, result, waits = self.run_contracts(
            [(1, RATE_LIMIT, None), (0, STARTED, PASSED)], stale_report=FAILED
        )
        self.assertEqual(code, 0)
        self.assertEqual(result["tests"], 1)
        self.assertEqual(waits, [call(37)])

    def test_non_retryable_and_mixed_errors_fail_without_retries(self):
        for log in (
            RATE_LIMIT.replace("429", "404"),
            RATE_LIMIT.replace("429", "404", 1),
            RATE_LIMIT.replace("repo.maven.apache.org", "repo.maven.apache.org.example.org"),
            "* What went wrong:\nExecution failed for task ':testing:compileKotlin'.\n",
        ):
            with self.subTest(log=log):
                code, result, waits = self.run_contracts([(1, log, None)])
                self.assertEqual(code, 1)
                self.assertEqual(result["category"], "build_failure")
                self.assertEqual(waits, [])

    def test_success_without_executed_tests_fails_the_job(self):
        skipped = PASSED.replace("/></testsuite>", "><skipped/></testcase></testsuite>")
        for report in (None, skipped, "<truncated"):
            with self.subTest(report=report):
                code, result, waits = self.run_contracts([(0, STARTED, report)])
                self.assertEqual(code, 1)
                self.assertEqual(result["category"], "build_failure")
                self.assertEqual(waits, [])

    def test_gradle_executor_error_is_a_build_failure(self):
        report = FAILED.replace("ItemsContractTest", "Gradle Test Executor 1")
        code, result, waits = self.run_contracts([(1, STARTED, report)])
        self.assertEqual(code, 1)
        self.assertEqual(result["category"], "build_failure")
        self.assertEqual(result["failing"], [])
        self.assertEqual(waits, [])


if __name__ == "__main__":
    unittest.main()
