# Licensed to the Apache Software Foundation (ASF) under one
# or more contributor license agreements.  See the NOTICE file
# distributed with this work for additional information
# regarding copyright ownership.  The ASF licenses this file
# to you under the Apache License, Version 2.0 (the
# "License"); you may not use this file except in compliance
# with the License.  You may obtain a copy of the License at
#
#   http://www.apache.org/licenses/LICENSE-2.0
#
# Unless required by applicable law or agreed to in writing,
# software distributed under the License is distributed on an
# "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY
# KIND, either express or implied.  See the License for the
# specific language governing permissions and limitations
# under the License.

"""Require approved RAT licenses for changed files without masking new violations."""

import argparse
import os
from pathlib import Path
import re
import subprocess
from tempfile import TemporaryDirectory
from xml.etree import ElementTree


RAT_GOAL = "org.apache.rat:apache-rat-plugin:0.12:check"
LICENSE_FAILURE = re.compile(
    rf"^\[ERROR\] Failed to execute goal {re.escape(RAT_GOAL)} "
    r".*?: Too many files with unapproved license: (\d+)\b",
    re.MULTILINE,
)


def unapproved_files(report):
    root = ElementTree.parse(report).getroot()
    if root.tag != "rat-report" or root.find("resource") is None:
        raise ValueError(f"Invalid or empty RAT report {report}")
    return {
        entry.attrib["name"] for entry in root.findall("./resource")
        if entry.find("license-approval[@name='false']") is not None
    }


def scan(checkout, report, label):
    command = [
        "mvn", "--batch-mode", "-Dstyle.color=never", "-P", "developer,systemvm",
        "-Dsimulator", "-Dnoredist", "-pl", ".", "-Drat.outputStyle=xml",
        f"-Drat.outputFile={report}", RAT_GOAL,
    ]
    result = subprocess.run(
        command, cwd=checkout, stdout=subprocess.PIPE, stderr=subprocess.STDOUT,
        text=True,
    )
    if not report.is_file():
        print(result.stdout, flush=True)
        raise RuntimeError(f"RAT did not produce a report for {label}")

    unapproved = unapproved_files(report)
    if result.returncode:
        # RAT's own license-limit failure is expected on snapshots with violations.
        # A Maven or RAT execution error must fail the PR check.
        match = LICENSE_FAILURE.search(result.stdout)
        if result.returncode != 1 or not match or int(match[1]) != len(unapproved):
            print(result.stdout, flush=True)
            raise RuntimeError(f"RAT scan failed for {label}")
    print(f"{label}: {len(unapproved)} files with unapproved licenses", flush=True)
    return unapproved


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("base_sha")
    args = parser.parse_args()

    checkout = Path(subprocess.check_output(
        ["git", "rev-parse", "--show-toplevel"], text=True,
    ).strip())

    def git(*arguments, **kwargs):
        return subprocess.run(["git", *arguments], cwd=checkout, check=True, **kwargs)

    git("merge-base", "--is-ancestor", args.base_sha, "HEAD")
    changed = git(
        "diff", "--name-only", "--no-renames", "-z", args.base_sha, "HEAD",
        stdout=subprocess.PIPE,
    ).stdout
    changed_files = {os.fsdecode(path) for path in changed.split(b"\0") if path}

    with TemporaryDirectory(prefix="rat-pr-") as workdir:
        scratch = Path(workdir)
        base = scratch / "base"
        git("worktree", "add", "--detach", "--quiet", base, args.base_sha)
        try:
            baseline = scan(base, scratch / "base.xml", "PR base")
            current = scan(checkout, scratch / "head.xml", "PR merge checkout")
        finally:
            git("worktree", "remove", base)

    violations = (current - baseline) | (current & changed_files)
    for path in sorted(violations):
        print(f"Unapproved license: {path}")
    print(f"Unapproved files requiring a PR fix: {len(violations)}")
    return int(bool(violations))


if __name__ == "__main__":
    raise SystemExit(main())
