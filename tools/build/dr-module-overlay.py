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

"""Preflight and deploy a checksummed DR module overlay on a Mold management server."""

import argparse
from collections import defaultdict
from contextlib import contextmanager
import fcntl
import hashlib
import http.cookiejar
import json
import os
from pathlib import Path, PurePosixPath
import re
import select
import shlex
import shutil
import signal
import stat
import subprocess
import sys
import tempfile
import time
import urllib.parse
import urllib.request
import xml.etree.ElementTree as ET
import zipfile


FTCTL_XML = "META-INF/cloudstack/ftctl-service/spring-ftctl-service-context.xml"
DR_XML = "META-INF/cloudstack/disaster-recovery/spring-disaster-recovery-context.xml"
RELAY = {
    "beans": {FTCTL_XML: {
        "ftctlDrSiteAgentBrokerServiceImpl": "com.cloud.ftctl.FtctlDrSiteAgentBrokerServiceImpl",
        "ftctlDrReverseExportCoordinator": "com.cloud.ftctl.FtctlDrReverseExportCoordinator",
        "ftctlDrReverseExportStore": "com.cloud.ftctl.FtctlDrReverseExportStore",
    }},
    "schema": ["ftctl_protection.id", "ftctl_dr_reverse_export.plan_uuid"],
    "registered": ["executeFtctlDrSiteAgentCommand"],
    "read": [],
}
ROLES = {"source-relay": RELAY, "target": {
    "beans": {**RELAY["beans"], DR_XML: {
        "drPlanServiceImpl": "com.cloud.dr.DrPlanServiceImpl",
        "drTargetMaterializationServiceImpl": "com.cloud.dr.DrTargetMaterializationServiceImpl",
        "ftctlDrRuntimeProjectionAdapter": "com.cloud.dr.adapter.ftctl.FtctlDrRuntimeProjectionAdapter",
    }},
    "schema": RELAY["schema"] + [
        "dr_plan.id", "dr_run.id", "dr_sync_cycle.sequence", "dr_restore_point.checkpoint_sequence",
    ],
    "registered": RELAY["registered"] + ["listDrPlans", "listDrSites", "listDrRestorePoints"],
    "read": ["listDrPlans", "listDrSites"],
}}
STATIC_DIRS = {"assets", "css", "fonts", "help", "img", "js", "locales", "static"}
STATIC_FILES = {
    "index.html", "cloud.ico", "color.less", "error.html", "example.html",
    "cloud-image-templates.json", "favicon.ico", "robots.txt",
}
SERVICE = "mold"
MIB = 1024 * 1024


def require(condition, message):
    if not condition:
        raise RuntimeError(message)


def digest(path):
    with path.open("rb") as content:
        hashed = hashlib.sha256()
        for block in iter(lambda: content.read(MIB), b""):
            hashed.update(block)
        return hashed.hexdigest()


def archive_names(archive):
    names = archive.namelist()
    require(len(set(names)) == len(names), "Duplicate JAR entry")
    return set(names)


def load_payload(stage, manifest):
    root = stage / "payload"
    payload = {}
    require(isinstance(manifest.get("entries"), dict) and manifest["entries"], "Missing overlay entries")
    for name, expected in manifest["entries"].items():
        path = PurePosixPath(name)
        allowed_xml = path.name.endswith("-context.xml") and any(
            name.startswith(f"META-INF/cloudstack/{module}/") for module in ("ftctl-service", "disaster-recovery")
        )
        allowed_class = path.suffix == ".class" and name.startswith(("com/cloud/", "org/apache/cloudstack/"))
        require(name == path.as_posix() and ".." not in path.parts and not path.is_absolute()
                and (allowed_xml or allowed_class), f"Unsupported overlay entry {name}")
        source = root / name
        require(source.is_file() and source.resolve().is_relative_to(root.resolve()) and not source.is_symlink()
                and digest(source) == expected, f"Overlay entry checksum mismatch {name}")
        payload[name] = source
    actual = {p.relative_to(root).as_posix() for p in root.rglob("*") if p.is_file() or p.is_symlink()}
    require(actual == set(payload), "Unlisted files in overlay payload")
    return payload


def context_classes(xml, context, required):
    require(b"<!DOCTYPE" not in xml.upper(), f"DOCTYPE is invalid in {context}")
    root = ET.fromstring(xml)
    ns = "{http://www.springframework.org/schema/beans}"
    require(root.tag == ns + "beans", f"Not a Spring context {context}")
    bean_types = {key: [] for key in required}
    classes = set()
    for bean in root.iter(ns + "bean"):
        cls = bean.get("class")
        if cls:
            classes.add(cls.replace(".", "/"))
        if bean.get("id") in bean_types:
            bean_types[bean.get("id")].append(cls)
    for name, cls in required.items():
        require(bean_types[name] == [cls], f"MISSING_BEAN {context} {name} {cls}")
    return classes


def verify_dependencies(args, manifest, payload):
    role = ROLES[manifest["role"]]
    beans = {name: dict(values) for name, values in role["beans"].items()}
    for context, required in manifest.get("beans", {}).items():
        existing = beans.setdefault(context, {})
        for bean, cls in required.items():
            require(bean not in existing or existing[bean] == cls, f"Conflicting required bean {bean}")
            existing[bean] = cls
    classes = set(manifest.get("classes", ()))
    class_files = []
    for name, source in payload.items():
        if name.endswith(".class"):
            classes.add(name.removesuffix(".class"))
            class_files.append(str(source))
        else:
            beans.setdefault(name, {})
    with zipfile.ZipFile(args.jar) as baseline:
        names = archive_names(baseline)
        require(set(payload) - names == set(manifest.get("additions", ())),
                "Installed JAR entries disagree with declared additions")
        for context, required in beans.items():
            require(context in payload or context in names, f"MISSING_BEAN_CONTEXT {context}")
            xml = payload[context].read_bytes() if context in payload else baseline.read(context)
            classes.update(context_classes(xml, context, required))
    schema = sorted(set(role["schema"] + manifest.get("schema", [])))
    require(all(re.fullmatch(r"[a-zA-Z0-9_]+\.[a-zA-Z0-9_]+", item) for item in schema),
            "Each required schema item must be a table.column")
    with tempfile.TemporaryDirectory(prefix="dr-module-preflight-") as temporary:
        checks = Path(temporary)
        for name, values in (("classes", sorted(classes)), ("bytecode", class_files), ("schema", schema)):
            (checks / name).write_text("".join(value + "\n" for value in values))
        classpath = os.pathsep.join(map(str, (args.stage / "payload", args.jar, args.jar.parent / "*")))
        subprocess.run(["java", "-cp", classpath, str(Path(__file__).with_name("DrModulePreflight.java")),
                        str(checks / "classes"), str(checks / "bytecode"), str(args.config),
                        str(checks / "schema")], check=True, timeout=120)


def protected_webapp(webapp):
    protected = {}
    for rel in ("WEB-INF", "META-INF", "config.json"):
        path = webapp / rel
        if not path.exists():
            require(rel == "META-INF" and not path.is_symlink(), f"Missing webapp {rel}")
            protected[rel] = None
            continue
        require(rel == "config.json" or path.is_dir(), f"Invalid webapp {rel}")
        link = path.lstat()
        protected[rel] = (link.st_dev, link.st_ino, os.readlink(path) if path.is_symlink() else None,
                          digest(path) if rel == "config.json" else None)
    return protected


def static_payload(stage, webapp):
    root = stage / "ui"
    if not root.exists():
        return {}
    require(root.is_dir() and not root.is_symlink(), "UI payload must be a directory")
    files = {}
    for path in root.rglob("*"):
        rel = path.relative_to(root)
        require(not path.is_symlink(), f"UI payload contains a link {rel}")
        require(rel.parts[0] in STATIC_DIRS or len(rel.parts) == 1 and rel.name in STATIC_FILES,
                f"Unsupported UI entry {rel}")
        dest = webapp / rel
        require(not dest.is_symlink() and dest.resolve().is_relative_to(webapp.resolve()),
                f"UI destination is a link or escapes webapp {rel}")
        if path.is_file():
            require(not dest.exists() or dest.is_file(), f"Invalid UI destination {rel}")
            files[rel.as_posix()] = path
    require("index.html" in files and files["index.html"].stat().st_size > 0, "Missing staged UI index")
    return files


def check_space(stage, jar, webapp, payload, static, reserve):
    storage = defaultdict(lambda: [None, 0])
    jar_size = jar.stat().st_size

    def add(path, size):
        usage = storage[path.stat().st_dev]
        usage[0] = path
        usage[1] += size

    add(stage, jar_size + sum((webapp / name).stat().st_size for name in static if (webapp / name).exists()))
    add(jar.parent, jar_size + sum(source.stat().st_size for source in payload.values()) + 4 * MIB)
    if static:
        add(webapp, sum(item.stat().st_size for item in static.values()))
    for path, expected in storage.values():
        available = shutil.disk_usage(path).free
        require(available >= expected + reserve,
                f"INSUFFICIENT_SPACE {path}: need {expected + reserve}, available {available}")


def build_jar(backup, candidate, payload, additions):
    with zipfile.ZipFile(backup) as baseline, zipfile.ZipFile(candidate, "w") as updated:
        updated.comment = baseline.comment
        for info in baseline.infolist():
            content = payload[info.filename].read_bytes() if info.filename in payload else baseline.read(info)
            updated.writestr(info, content)
        for name in sorted(additions):
            updated.write(payload[name], name, compress_type=zipfile.ZIP_DEFLATED)
    with zipfile.ZipFile(backup) as baseline, zipfile.ZipFile(candidate) as updated:
        require(updated.namelist() == baseline.namelist() + sorted(additions), "JAR entries changed outside overlay")
        for info in baseline.infolist():
            if info.filename not in payload:
                result = updated.getinfo(info.filename)
                require((result.CRC, result.file_size) == (info.CRC, info.file_size),
                        f"Unexpected JAR entry change {info.filename}")
        for name, path in payload.items():
            require(updated.read(name) == path.read_bytes(), f"Updated JAR entry differs {name}")


def command(*args, timeout=150):
    return subprocess.run(args, check=True, text=True, stdout=subprocess.PIPE, timeout=timeout).stdout.strip()


def management_http(base):
    require(command("systemctl", "is-active", SERVICE) == "active", "Mold is inactive")
    with urllib.request.urlopen(base, timeout=6) as response:
        require(response.status == 200 and urllib.parse.urlsplit(response.url).path == "/client/",
                "Management /client/ did not return HTTP 200")


def wait_management(base, timeout):
    deadline = time.monotonic() + timeout
    while time.monotonic() < deadline:
        try:
            management_http(base)
            return
        except (OSError, RuntimeError, subprocess.CalledProcessError):
            time.sleep(2)
    raise RuntimeError("Mold or /client/ did not become ready")


def verify_runtime_api(base, role, credentials):
    api = base + "api"
    opener = urllib.request.build_opener(urllib.request.HTTPCookieProcessor(http.cookiejar.CookieJar()))
    session = None

    def call(command_name, **params):
        data = {"command": command_name, "response": "json", **params}
        if session:
            data["sessionkey"] = session
        request = urllib.request.Request(api, urllib.parse.urlencode(data).encode())
        try:
            with opener.open(request, timeout=15) as response:
                result = json.load(response)
        except (OSError, ValueError):
            raise RuntimeError(f"HTTP/API verification failed for {command_name}") from None
        value = result.get(command_name.lower() + "response")
        require(isinstance(value, dict) and "errorcode" not in value, f"Invalid API response {command_name}")
        return value

    session = call("login", **credentials).get("sessionkey")
    require(session, "Mold API authentication failed")
    try:
        for api_name in role["registered"]:
            entries = call("listApis", name=api_name).get("api", [])
            require(any(entry.get("name") == api_name for entry in entries), f"MISSING_API {api_name}")
        for api_name in role["read"]:
            call(api_name, page=1, pagesize=1)
    finally:
        try:
            call("logout")
        except RuntimeError:
            pass


def journal_cursor():
    result = command("journalctl", "-u", SERVICE, "-n", "1", "--show-cursor", "--no-pager")
    match = re.search(r"^-- cursor: (.+)$", result, re.M)
    require(match, "Could not capture Mold service journal cursor")
    return match.group(1)


def check_start_log(log, base_offset, cursor):
    with log.open("r", errors="replace") as stream:
        stream.seek(base_offset if log.stat().st_size >= base_offset else 0)
        logs = stream.read()
    logs += command("journalctl", "-u", SERVICE, "--after-cursor", cursor, "--no-pager")
    linkage = re.compile(r"NoSuchMethodError|NoSuchFieldError|NoClassDefFoundError|ClassNotFoundException")
    error = re.compile(r"Failed to (?:start|load|initialize)|BeanCreationException|UnsatisfiedDependencyException", re.I)
    dr = re.compile(r"ftctl|disaster.recovery|com\.cloud\.dr\.", re.I)
    lines = logs.splitlines()
    for index, line in enumerate(lines):
        if linkage.search(line) or (error.search(line) and dr.search("\n".join(lines[index:index + 5]))):
            raise RuntimeError("DR startup/linkage failure after restart")


def atomic_copy(source, destination, mode=None):
    destination.parent.mkdir(parents=True, exist_ok=True)
    fd, path = tempfile.mkstemp(prefix=".dr-overlay-", dir=destination.parent)
    os.close(fd)
    candidate = Path(path)
    try:
        shutil.copy2(source, candidate)
        owner = destination.stat() if destination.exists() else destination.parent.stat()
        os.chown(candidate, owner.st_uid, owner.st_gid)
        if mode is not None:
            candidate.chmod(mode)
        os.replace(candidate, destination)
        command("restorecon", str(destination))
    finally:
        candidate.unlink(missing_ok=True)


def record(stage, state, **values):
    with (stage / "deployment.jsonl").open("a") as log:
        log.write(json.dumps({"state": state, "time": time.time(), **values}) + "\n")
        log.flush()
        os.fsync(log.fileno())
    print(state, flush=True)


@contextmanager
def deployment_lock(path):
    with path.open("a") as handle:
        fcntl.flock(handle, fcntl.LOCK_EX | fcntl.LOCK_NB)
        yield


def read_operator(timeout):
    ready, _, _ = select.select([sys.stdin], [], [], timeout)
    require(ready, "Timed out waiting for operator verification")
    line = sys.stdin.readline()
    require(line, "Operator session ended during verification")
    return line.strip()


def verify_baseline(args, expected, protected, static_hashes):
    require(digest(args.jar) == expected, "CONCURRENT_JAR_CHANGE")
    require(protected_webapp(args.webapp) == protected, "CONCURRENT_WEBAPP_CHANGE")
    for rel, hash_before in static_hashes.items():
        path = args.webapp / rel
        require(not path.is_symlink() and (digest(path) if path.exists() else None) == hash_before,
                f"CONCURRENT_STATIC_CHANGE {rel}")


def apply(args, manifest, payload, static, protected, credentials):
    backup = args.stage / "backup"
    baseline_sha = manifest["baseline_sha256"]
    static_hashes = {name: digest(args.webapp / name) if (args.webapp / name).exists() else None
                     for name in static}
    backup.mkdir(mode=0o700)
    backed_jar = backup / "management.jar"
    shutil.copy2(args.jar, backed_jar)
    require(digest(backed_jar) == baseline_sha, "Backup JAR checksum differs from preflight")
    for name, baseline in static_hashes.items():
        if baseline is not None:
            saved = backup / "ui" / name
            saved.parent.mkdir(parents=True, exist_ok=True)
            shutil.copy2(args.webapp / name, saved)
            require(digest(saved) == baseline, f"Backup UI file differs {name}")
    record(args.stage, "BACKUP_VERIFIED", sha256=baseline_sha, static=static_hashes)

    fd, path = tempfile.mkstemp(prefix=".dr-overlay-", dir=args.jar.parent)
    os.close(fd)
    candidate = Path(path)
    service_stopped = False
    jar_changed = False
    static_changes = {}
    try:
        build_jar(backed_jar, candidate, payload, manifest.get("additions", ()))
        candidate_sha = digest(candidate)
        jar_attributes = args.jar.stat()
        candidate.chmod(stat.S_IMODE(jar_attributes.st_mode))
        os.chown(candidate, jar_attributes.st_uid, jar_attributes.st_gid)
        verify_baseline(args, baseline_sha, protected, static_hashes)
        cursor = journal_cursor()
        offset = args.log.stat().st_size
        service_stopped = True
        command("systemctl", "stop", SERVICE)
        verify_baseline(args, baseline_sha, protected, static_hashes)
        os.replace(candidate, args.jar)
        jar_changed = True
        command("restorecon", str(args.jar))
        for name in sorted(static, key=lambda entry: entry == "index.html"):
            destination = args.webapp / name
            static_changes[name] = digest(static[name])
            atomic_copy(static[name], destination, 0o644)
        require(protected_webapp(args.webapp) == protected, "Protected webapp entries changed")
        require(digest(args.jar) == candidate_sha, "Candidate JAR checksum changed after installation")
        record(args.stage, "INSTALLED", sha256=candidate_sha)
        command("systemctl", "start", SERVICE)
        wait_management(args.client, args.timeout)
        check_start_log(args.log, offset, cursor)
        role = ROLES[manifest["role"]]
        verify_runtime_api(args.client, role, credentials)
        record(args.stage, "API_VERIFIED", apis=role["registered"])
        print("CHECK_MOLD_UI " + manifest["role"], flush=True)
        require(read_operator(100) == "PASS", "Mold UI verification failed")
        require(protected_webapp(args.webapp) == protected and digest(args.jar) == candidate_sha,
                "Deployed JAR or protected UI changed during verification")
        require(all(digest(args.webapp / name) == expected for name, expected in static_changes.items()),
                "Deployed UI asset changed during verification")
        check_start_log(args.log, offset, cursor)
        record(args.stage, "COMMITTED", sha256=candidate_sha)
    except BaseException:
        if service_stopped:
            conflicts = []
            try:
                if jar_changed:
                    command("systemctl", "stop", SERVICE)
                    # Avoid overwriting a modification by another administrator.
                    if digest(args.jar) == candidate_sha:
                        atomic_copy(backed_jar, args.jar)
                    else:
                        conflicts.append(str(args.jar))
                    for name, candidate_hash in static_changes.items():
                        destination = args.webapp / name
                        observed = digest(destination) if destination.is_file() else None
                        if destination.is_symlink() or observed not in (static_hashes[name], candidate_hash):
                            conflicts.append(name)
                        elif observed == candidate_hash and observed != static_hashes[name]:
                            if static_hashes[name] is None:
                                destination.unlink()
                            else:
                                atomic_copy(backup / "ui" / name, destination)
            finally:
                command("systemctl", "start", SERVICE)
            wait_management(args.client, args.timeout)
            if conflicts:
                record(args.stage, "ROLLBACK_CONFLICT", files=conflicts, backup=str(backup))
            else:
                verify_baseline(args, baseline_sha, protected, static_hashes)
                record(args.stage, "ROLLED_BACK", sha256=baseline_sha)
        raise
    finally:
        candidate.unlink(missing_ok=True)


def remote(args):
    args.stage = args.stage.resolve(strict=True)
    manifest = json.loads((args.stage / "manifest.json").read_text())
    require(manifest.get("version") == 1 and manifest.get("role") in ROLES, "Unknown manifest version or role")
    expected = manifest.get("baseline_sha256")
    require(isinstance(expected, str) and re.fullmatch(r"[0-9a-f]{64}", expected), "Missing installed JAR checksum")
    require(args.jar.is_file() and not args.jar.is_symlink(), "Invalid management JAR")
    require(args.reserve_mib >= 256 and args.timeout >= 30, "Invalid capacity reserve or startup timeout")
    with deployment_lock(args.lock):
        require(digest(args.jar) == expected, "INSTALLED_BASELINE_CHANGED")
        protected = protected_webapp(args.webapp)
        payload = load_payload(args.stage, manifest)
        static = static_payload(args.stage, args.webapp)
        check_space(args.stage, args.jar, args.webapp, payload, static, args.reserve_mib * MIB)
        verify_dependencies(args, manifest, payload)
        require(digest(args.jar) == expected, "CONCURRENT_JAR_CHANGE")
        management_http(args.client)
        print(f"PREFLIGHT_OK {manifest['role']} {expected}", flush=True)
        if args.apply:
            credentials = json.loads(read_operator(25))
            require(isinstance(credentials, dict) and set(credentials) == {"username", "password", "domain"}
                    and all(isinstance(value, str) and value for value in credentials.values()),
                    "Invalid API credentials envelope")
            apply(args, manifest, payload, static, protected, credentials)


def operator(args):
    require(urllib.parse.urlsplit(args.url).hostname, "Mold UI URL is required")
    credentials = {"username": os.environ.get("DR_MOLD_USER", "admin"),
                   "password": os.environ["DR_MOLD_PW"], "domain": os.environ.get("DR_MOLD_DOMAIN", "/")}
    script = str(PurePosixPath(args.remote_stage) / Path(__file__).name)
    launch = ["python3", script, "remote", "--stage", args.remote_stage, "--jar", args.jar, "--apply"]
    with subprocess.Popen([*shlex.split(args.ssh), args.host, shlex.join(launch)], stdin=subprocess.PIPE,
                          stdout=subprocess.PIPE, text=True, bufsize=1) as server:
        server.stdin.write(json.dumps(credentials) + "\n")
        server.stdin.flush()
        for line in server.stdout:
            print(line.rstrip(), flush=True)
            if line.startswith("CHECK_MOLD_UI "):
                role = line.split()[1]
                try:
                    subprocess.run(["node", str(Path(__file__).with_name("dr-module-ui-probe.cjs")),
                                    args.url, role], check=True, timeout=85)
                    response = "PASS"
                except (subprocess.CalledProcessError, subprocess.TimeoutExpired):
                    response = "FAIL"
                server.stdin.write(response + "\n")
                server.stdin.flush()
        require(server.wait() == 0, "Remote DR deployment failed")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    sub = parser.add_subparsers(dest="command", required=True)
    host = sub.add_parser("remote")
    host.add_argument("--stage", type=Path, required=True)
    host.add_argument("--jar", type=Path, required=True)
    host.add_argument("--apply", action="store_true")
    host.add_argument("--webapp", type=Path, default=Path("/usr/share/cloudstack-management/webapp"))
    host.add_argument("--config", type=Path, default=Path("/etc/cloudstack/management"))
    host.add_argument("--lock", type=Path, default=Path("/run/lock/mold-dr-overlay.lock"))
    host.add_argument("--log", type=Path, default=Path("/var/log/cloudstack/management/management-server.log"))
    host.add_argument("--client", default="http://127.0.0.1:8080/client/")
    host.add_argument("--reserve-mib", type=int, default=256)
    host.add_argument("--timeout", type=int, default=150)
    driver = sub.add_parser("operator")
    driver.add_argument("--host", required=True)
    driver.add_argument("--remote-stage", required=True)
    driver.add_argument("--jar", required=True)
    driver.add_argument("--url", required=True)
    driver.add_argument("--ssh", default="ssh -T")
    args = parser.parse_args()
    if args.command == "operator":
        operator(args)
    else:
        remote(args)


def stop_requested(_signal, _frame):
    raise InterruptedError("DR deployment session interrupted")


if __name__ == "__main__":
    signal.signal(signal.SIGTERM, stop_requested)
    signal.signal(signal.SIGHUP, stop_requested)
    try:
        main()
    except (OSError, ValueError, RuntimeError, subprocess.SubprocessError, KeyError) as exc:
        sys.exit(str(exc))
