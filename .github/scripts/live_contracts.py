#!/usr/bin/env python3
"""Run the live contract test task and retry temporary Maven Central failures."""

import json
import os
import random
import re
import subprocess
import time
import xml.etree.ElementTree as ET
from pathlib import Path


TASK = ":server:jellyfin:testDebugUnitTest"
GRADLE = ["./gradlew", "--console=plain", "--info", TASK, "--tests", "*Contract*", "--rerun"]
RESULTS = Path("server/jellyfin/build/test-results/testDebugUnitTest")
BACKOFF_SECONDS = (30, 60)
TASK_REACHED = re.compile(
    rf"^(?:> Task {TASK}(?:\s|$)|{TASK} \(.*\) started\.|"
    rf"Execution failed for task '{TASK}')",
    re.MULTILINE,
)
FAILURE_BLOCK = re.compile(r"^\* What went wrong:\n(.*?)(?=^\* |\Z)", re.MULTILINE | re.DOTALL)
CAUSE = re.compile(r"^(\s*)> (.+)$")
RESOLUTION = re.compile(r"Could not resolve all (?:files|artifacts|dependencies) for configuration ")
MAVEN_REQUEST = re.compile(r"Could not (?:GET|HEAD) 'https://repo\.maven\.apache\.org/maven2/[^']+'")
RETRYABLE_STATUS = re.compile(r"Received status code (429|502|503|504) from server:")


def temporary_maven_errors(log):
    blocks = FAILURE_BLOCK.findall(log)
    if len(blocks) != 1:
        return []

    causes = []
    for line in blocks[0].strip("\n").splitlines():
        match = CAUSE.fullmatch(line)
        if match:
            causes.append((len(match[1]), match[2]))
        elif causes and line.strip():
            return []

    # Check every leaf of the exception tree. A second, unrelated cause makes the retry unsafe.
    parents = []
    statuses = set()
    for index, (indent, message) in enumerate(causes):
        while parents and parents[-1][0] >= indent:
            parents.pop()
        if index + 1 < len(causes) and causes[index + 1][0] > indent:
            parents.append((indent, message))
            continue
        status = RETRYABLE_STATUS.match(message)
        if (
            not status
            or not parents
            or not MAVEN_REQUEST.fullmatch(parents[-1][1].rstrip("."))
            or not any(RESOLUTION.match(parent) for _, parent in parents)
        ):
            return []
        statuses.add(status[1])
    return sorted(statuses)


def junit_results(reports):
    tests = skipped = executor_errors = 0
    failing = []
    invalid = False
    for report in reports:
        try:
            suite = ET.parse(report).getroot()
        except ET.ParseError:
            invalid = True
            continue
        if suite.tag != "testsuite":
            invalid = True
            continue
        for case in suite.findall("testcase"):
            class_name = case.get("classname", "")
            failed = case.find("failure") is not None or case.find("error") is not None
            if class_name.startswith(("Gradle Test Executor", "Gradle Test Run")):
                executor_errors += int(failed)
                continue
            tests += 1
            skipped += int(case.find("skipped") is not None)
            if failed:
                failing.append(f"{class_name}.{case.get('name', 'unknown')}")
    return tests, skipped, failing, executor_errors, invalid


def gradle_attempt(log_path):
    with log_path.open("w", encoding="utf-8", buffering=1) as log, subprocess.Popen(
        GRADLE, stdout=subprocess.PIPE, stderr=subprocess.STDOUT, encoding="utf-8", errors="replace"
    ) as gradle:
        for line in gradle.stdout:
            print(line, end="", flush=True)
            log.write(line)
        return gradle.wait()


def run(log_dir):
    log_dir.mkdir(parents=True, exist_ok=True)
    for report in RESULTS.glob("TEST-*.xml"):
        report.unlink()

    exit_codes = []
    for attempt in range(1, len(BACKOFF_SECONDS) + 2):
        log_path = log_dir / f"gradle-{attempt}.log"
        print(f"Gradle attempt {attempt}/{len(BACKOFF_SECONDS) + 1}", flush=True)
        return_code = gradle_attempt(log_path)
        exit_codes.append(return_code if return_code >= 0 else 128 - return_code)
        reports = sorted(RESULTS.glob("TEST-*.xml"))
        log = log_path.read_text(encoding="utf-8")
        reached_tests = bool(reports or TASK_REACHED.search(log))
        statuses = temporary_maven_errors(log) if return_code == 1 and not reached_tests else []
        if not statuses or attempt > len(BACKOFF_SECONDS):
            break
        delay = BACKOFF_SECONDS[attempt - 1] + random.randint(0, 10)
        print(f"Maven Central returned HTTP {', '.join(statuses)}. Retrying in {delay}s.", flush=True)
        time.sleep(delay)

    tests, skipped, failing, executor_errors, invalid = junit_results(reports)
    if failing:
        category, detail = "test_failure", "Live contract test cases failed."
    elif statuses:
        category = "infra_failure"
        detail = f"Maven Central returned HTTP {', '.join(statuses)} until the retries ran out."
    elif executor_errors:
        category, detail = "build_failure", "The Gradle test executor failed."
    elif return_code:
        category, detail = "build_failure", "Gradle exited with an error."
    elif invalid or not tests or tests == skipped:
        category, detail = "build_failure", "Gradle did not produce usable results for executed tests."
    else:
        category, detail = "success", "Live contract tests passed."

    result = {
        "category": category,
        "phase": "Contract tests" if reached_tests else "Gradle before the test task",
        "detail": detail,
        "attempts": len(exit_codes),
        "exit_codes": exit_codes,
        "reached_tests": reached_tests,
        "tests": tests,
        "skipped": skipped,
        "failed": len(failing),
        "failing": failing[:25],
    }
    return result, 0 if category == "success" else exit_codes[-1] or 1


def main():
    result, exit_code = run(Path(os.environ["RUNNER_TEMP"]) / "live-contract-gradle")
    with open(os.environ["GITHUB_OUTPUT"], "a", encoding="utf-8") as output:
        output.write(f"result={json.dumps(result)}\n")
    return exit_code


if __name__ == "__main__":
    raise SystemExit(main())
