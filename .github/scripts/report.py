#!/usr/bin/env python3
"""Publish a readable result of the CI job as a check run.

GitHub Actions artifacts are not used in this repository, so this check run is
where the versions, test totals and the interesting part of the logs end up.
Usage: report.py <log directory> <job status>
"""
import glob
import json
import os
import re
import sys
import urllib.request
import xml.etree.ElementTree as ET

LIMIT = 65000  # GitHub caps output.text at 65535 characters


def test_totals():
    total = failed = skipped = 0
    details = []
    for path in glob.glob("**/build/test-results/**/*.xml", recursive=True):
        try:
            suite = ET.parse(path).getroot()
        except ET.ParseError:
            continue
        for case in suite.iter("testcase"):
            total += 1
            problem = case.find("failure")
            if problem is None:
                problem = case.find("error")
            if problem is not None:
                failed += 1
                details.append("%s.%s: %s" % (case.get("classname"), case.get("name"), (problem.text or "")[:1500]))
            elif case.find("skipped") is not None:
                skipped += 1
    return total, failed, skipped, details


def interesting(text):
    """Keep compiler/patch/test errors with a little context, drop the noise."""
    lines = text.splitlines()
    keep = set()
    marker = re.compile(r"error:|FAILED|FAILURE|Exception|Caused by|What went wrong|rejected|patch does not apply|Failed to", re.I)
    for index, line in enumerate(lines):
        if marker.search(line):
            keep.update(range(max(0, index - 2), min(len(lines), index + 8)))
    picked = [lines[index] for index in sorted(keep)]
    return "\n".join(picked)


def main():
    logs, status = sys.argv[1], sys.argv[2]
    total, failed, skipped, details = test_totals()
    summary = ["Job status: **%s**" % status, "", "Unit tests: %d run, %d failed, %d skipped" % (total, failed, skipped)]
    for path in sorted(glob.glob(os.path.join(logs, "*.summary"))):
        with open(path, encoding="utf-8", errors="replace") as handle:
            summary += ["", handle.read().strip()]
    text = []
    if details:
        text.append("## Failed unit tests\n```\n%s\n```" % "\n\n".join(details))
    for path in sorted(glob.glob(os.path.join(logs, "*.log"))):
        with open(path, encoding="utf-8", errors="replace") as handle:
            content = handle.read()
        name = os.path.basename(path)
        if status != "success":
            errors = interesting(content)
            if errors:
                text.append("## %s: errors\n```\n%s\n```" % (name, errors[:26000]))
        text.append("## %s: last lines\n```\n%s\n```" % (name, content[-2500:]))
    body = "\n\n".join(text)
    if len(body) > LIMIT:
        body = body[:LIMIT] + "\n```\n(truncated)"
    payload = {
        "name": "report",
        "head_sha": os.environ["GITHUB_SHA"],
        "status": "completed",
        "conclusion": "success" if status == "success" else "failure",
        "output": {"title": "%s, %d unit tests, %d failed" % (status, total, failed), "summary": "\n".join(summary)[:LIMIT], "text": body},
    }
    request = urllib.request.Request(
        "%s/repos/%s/check-runs" % (os.environ["GITHUB_API_URL"], os.environ["GITHUB_REPOSITORY"]),
        data=json.dumps(payload).encode(),
        headers={
            "Authorization": "Bearer " + os.environ["GITHUB_TOKEN"],
            "Accept": "application/vnd.github+json",
        },
        method="POST",
    )
    with urllib.request.urlopen(request) as response:
        print("report published:", json.load(response)["html_url"])


if __name__ == "__main__":
    main()
