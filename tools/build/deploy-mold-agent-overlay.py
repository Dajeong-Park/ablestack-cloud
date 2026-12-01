#!/usr/bin/env python3
# Licensed to the Apache Software Foundation (ASF) under one
# or more contributor license agreements. See the NOTICE file
# distributed with this work for additional information
# regarding copyright ownership. The ASF licenses this file
# to you under the Apache License, Version 2.0 (the
# "License"); you may not use this file except in compliance
# with the License. You may obtain a copy of the License at
#
#   http://www.apache.org/licenses/LICENSE-2.0
#
# Unless required by applicable law or agreed to in writing,
# software distributed under the License is distributed on an
# "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY
# KIND, either express or implied. See the License for the
# specific language governing permissions and limitations

"""Deploy a verified Mold Agent JAR with a temporary systemd maintenance mask."""

import argparse
import fcntl
import hashlib
import json
import os
from pathlib import Path
import re
import shutil
import signal
import stat
import subprocess
import sys
import tempfile
import time
import zipfile


def require(condition, message):
    if not condition:
        raise RuntimeError(message)


def sha256(path):
    digest = hashlib.sha256()
    with path.open("rb") as stream:
        for block in iter(lambda: stream.read(1024 * 1024), b""):
            digest.update(block)
    return digest.hexdigest()


def systemctl(*args):
    return subprocess.run(["systemctl", *args], text=True, stdout=subprocess.PIPE,
                          check=True, timeout=75).stdout.strip()


def status(unit):
    raw = systemctl("show", unit, "-p", "LoadState", "-p", "ActiveState", "-p", "MainPID",
                    "-p", "ControlPID", "-p", "NRestarts")
    return dict(line.split("=", 1) for line in raw.splitlines() if "=" in line)


def record(stage, name, **details):
    with (stage / "agent-deployment.jsonl").open("a") as log:
        log.write(json.dumps({"state": name, "time": time.time(), **details}) + "\n")
        log.flush()
        os.fsync(log.fileno())
    print(name, flush=True)


def verify_candidate(base, candidate, manifest):
    changed = manifest["entries"]
    require(isinstance(changed, dict) and changed, "Missing candidate entry checksums")
    with zipfile.ZipFile(base) as old, zipfile.ZipFile(candidate) as new:
        installed = set(old.namelist())
        updated = set(new.namelist())
        require(len(installed) == len(old.namelist()) and len(updated) == len(new.namelist()), "Duplicate JAR entry")
        require(set(changed) <= updated and installed <= updated and updated - installed <= set(changed),
                "Unexpected additions or removals in agent JAR")
        require(new.testzip() is None, "Candidate JAR contains a damaged entry")
        for name in installed - changed.keys():
            previous, item = old.getinfo(name), new.getinfo(name)
            require((previous.CRC, previous.file_size) == (item.CRC, item.file_size),
                    f"Unexpected JAR change {name}")
        for name, expected in changed.items():
            require(hashlib.sha256(new.read(name)).hexdigest() == expected, f"Changed JAR entry mismatch {name}")


def replace_jar(source, destination, expected, previous):
    fd, path = tempfile.mkstemp(prefix=".mold-agent-overlay-", dir=destination.parent)
    os.close(fd)
    temp = Path(path)
    try:
        shutil.copy2(source, temp)
        require(sha256(temp) == expected, "Staged agent JAR checksum mismatch")
        owner = destination.stat()
        os.chown(temp, owner.st_uid, owner.st_gid)
        temp.chmod(stat.S_IMODE(owner.st_mode))
        require(sha256(destination) == previous, "Agent JAR changed concurrently")
        os.replace(temp, destination)
        subprocess.run(["restorecon", str(destination)], check=True, timeout=15)
    finally:
        temp.unlink(missing_ok=True)


def verify_started(unit, jar, expected, settle):
    first = status(unit)
    require(first.get("ActiveState") == "active" and first.get("MainPID", "0") != "0",
            "Agent did not start with an active process")
    stop_at = time.monotonic() + settle
    while time.monotonic() < stop_at:
        time.sleep(min(1, max(0, stop_at - time.monotonic())))
        current = status(unit)
        require(current.get("ActiveState") == "active" and current.get("MainPID") == first["MainPID"]
                and current.get("NRestarts") == first["NRestarts"], "Agent restarted or exited during verification")
    require(sha256(jar) == expected, "Agent JAR checksum changed during startup")
    return first["MainPID"]


class AgentMask:
    def __init__(self, unit):
        self.unit = unit
        self.path = Path("/run/systemd/system") / unit
        self.identity = None

    def install(self):
        self.path.symlink_to("/dev/null")
        entry = self.path.lstat()
        self.identity = entry.st_dev, entry.st_ino
        systemctl("daemon-reload")
        require(status(self.unit).get("LoadState") == "masked", "Runtime mask is not effective")

    def owns(self):
        try:
            entry = self.path.lstat()
        except FileNotFoundError:
            return False
        return self.identity == (entry.st_dev, entry.st_ino) and self.path.is_symlink() \
            and os.readlink(self.path) == "/dev/null"

    def remove(self):
        if self.identity is None:
            return
        require(self.owns(), "Runtime mask changed outside this deployment")
        self.path.unlink()
        self.identity = None
        systemctl("daemon-reload")

    def stop(self):
        require(self.owns(), "Maintenance mask is absent")
        systemctl("stop", "--job-mode=replace-irreversibly", self.unit)
        stopped = status(self.unit)
        if stopped.get("ActiveState") == "failed" and stopped.get("MainPID") == "0" and stopped.get("ControlPID") == "0":
            # A failed candidate may have exited before the stop job started.
            # Reset its failure while the unit is masked to allow backup startup.
            systemctl("reset-failed", self.unit)
            stopped = status(self.unit)
        require(stopped.get("LoadState") == "masked" and stopped.get("ActiveState") == "inactive"
                and stopped.get("MainPID") == "0" and stopped.get("ControlPID") == "0",
                f"Agent stop did not finish before JAR replacement: {stopped}")


def deploy(args):
    stage = args.stage
    unit = args.unit
    jar = args.jar
    manifest = json.loads((stage / "manifest.json").read_text())
    current, replacement = manifest["baseline_sha256"], manifest["candidate_sha256"]
    candidate = stage / "candidate.jar"
    require(not jar.is_symlink() and jar.is_file(), "Installed agent JAR must be a regular file")
    require(sha256(jar) == current, "Agent baseline checksum mismatch")
    require(sha256(candidate) == replacement, "Candidate agent JAR checksum mismatch")
    verify_candidate(jar, candidate, manifest)
    backup = stage / "agent-before.jar"
    require(not backup.exists(), "Use a new stage directory for every deployment")
    reserve = 64 * 1024 * 1024
    backup_bytes, temporary_bytes = jar.stat().st_size, max(jar.stat().st_size, candidate.stat().st_size)
    if stage.stat().st_dev == jar.parent.stat().st_dev:
        require(shutil.disk_usage(stage).free >= reserve + backup_bytes + temporary_bytes,
                "Insufficient space for agent backup and candidate")
    else:
        require(shutil.disk_usage(stage).free >= reserve + backup_bytes
                and shutil.disk_usage(jar.parent).free >= reserve + temporary_bytes,
                "Insufficient space for agent backup and candidate")
    initial = status(unit)
    require(initial.get("LoadState") == "loaded" and initial.get("ActiveState") == "active",
            "Agent must be active with its normal systemd unit")
    mask = AgentMask(unit)
    require(not os.path.lexists(mask.path), "An existing runtime unit or mask owns agent maintenance")
    shutil.copy2(jar, backup)
    require(sha256(backup) == current, "Agent backup hash mismatch")
    record(stage, "BACKUP_VERIFIED", sha256=current)
    installation_started = False
    resume_required = False
    try:
        mask.install()
        record(stage, "MASKED", unit=unit)
        resume_required = True
        mask.stop()
        record(stage, "STOPPED", unit=unit)
        installation_started = True
        replace_jar(candidate, jar, replacement, current)
        record(stage, "INSTALLED", sha256=replacement)
        mask.remove()
        systemctl("start", unit)
        pid = verify_started(unit, jar, replacement, args.settle)
        record(stage, "COMMITTED", sha256=replacement, pid=pid)
    except BaseException:
        try:
            if installation_started:
                actual = sha256(jar)
                if actual == replacement:
                    if mask.identity is None:
                        mask.install()
                    mask.stop()
                    replace_jar(backup, jar, current, replacement)
                else:
                    require(actual == current, "Concurrent agent JAR change during rollback")
        finally:
            mask.remove()
            if resume_required and sha256(jar) == current:
                systemctl("start", unit)
        if resume_required:
            pid = verify_started(unit, jar, current, args.settle)
            record(stage, "ROLLED_BACK", sha256=current, pid=pid, backup=str(backup))
        raise


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--stage", type=Path, required=True)
    parser.add_argument("--jar", type=Path, required=True)
    parser.add_argument("--unit", default="mold-agent.service")
    parser.add_argument("--settle", type=float, default=12)
    args = parser.parse_args()
    require(os.geteuid() == 0 and re.fullmatch(r"[A-Za-z0-9_.-]+\.service", args.unit)
            and not args.unit.startswith("-") and 1 <= args.settle <= 90, "Invalid agent deployment arguments")
    args.stage = args.stage.resolve(strict=True)
    lock = Path("/run/lock") / (args.unit + ".overlay.lock")
    with lock.open("a") as held:
        fcntl.flock(held, fcntl.LOCK_EX | fcntl.LOCK_NB)
        deploy(args)


def interrupted(_number, _frame):
    raise InterruptedError("Agent deployment interrupted")


if __name__ == "__main__":
    for sig in (signal.SIGHUP, signal.SIGINT, signal.SIGTERM):
        signal.signal(sig, interrupted)
    try:
        main()
    except (OSError, RuntimeError, ValueError, KeyError, subprocess.SubprocessError) as error:
        sys.exit(str(error))
