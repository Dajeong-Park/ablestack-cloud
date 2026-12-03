#!/usr/bin/env python3
# Licensed to the Apache Software Foundation (ASF) under one or more
# contributor license agreements. See NOTICE. Apache License, Version 2.0.
# http://www.apache.org/licenses/LICENSE-2.0
"""Sign the existing runtime baseline in an isolated SystemVM staging tree."""
import argparse
import ast
import hashlib
import json
import os
from pathlib import Path
import re
import stat
import subprocess
import tempfile


def prepare(root, private_key=None, key_id="systemvm-template-baseline"):
    root = root.resolve(strict=True)
    if not re.fullmatch(r"[A-Za-z0-9][A-Za-z0-9._-]{0,127}", key_id):
        raise ValueError("invalid runtime signing key identifier")

    def source(relative):
        path = root / relative
        if path.is_symlink() or not path.is_file() or not path.resolve().is_relative_to(root):
            raise ValueError("missing or unsafe runtime source: " + relative)
        return path

    module = ast.parse(source("usr/local/lib/ablestack-storage/runtime_updater.py").read_text())
    constants = {}
    for node in module.body:
        if isinstance(node, ast.Assign):
            for target in node.targets:
                if isinstance(target, ast.Name) and target.id in {
                    "MANAGED_FILES", "RUNTIME_ABI_VERSION", "DESIRED_STATE_SCHEMA_VERSION"
                }:
                    constants[target.id] = ast.literal_eval(node.value)
    contract = constants["MANAGED_FILES"]
    profile = json.loads(source("usr/local/lib/ablestack-storage/runtime-baseline-profile.json").read_text())
    expected = {row["path"]: row for row in profile["files"]}
    if len(expected) != len(profile["files"]) or set(expected) != set(contract):
        raise ValueError("runtime baseline managed file set differs")
    files = []
    for name, mode in sorted(contract.items()):
        path = source("usr/local/" + (name if "/" in name else "bin/" + name))
        digest = hashlib.sha256(path.read_bytes()).hexdigest()
        row = expected[name]
        expected_mode = row["mode"] if isinstance(row["mode"], int) else int(row["mode"], 8)
        if row["sha256"] != digest or expected_mode != mode:
            raise ValueError("runtime source differs from baseline: " + name)
        path.chmod(mode)
        files.append(dict(path=name, bytes=path.stat().st_size, sha256=digest,
                          mode=format(mode, "04o"), owner="root", group="root"))
    version = "template-" + hashlib.sha256(
        json.dumps(files, sort_keys=True, separators=(",", ":")).encode()
    ).hexdigest()[:16]
    manifest = dict(manifestFormat=2, payloadLayout=2, bundleVersion=version,
                    runtimeAbiVersion=constants["RUNTIME_ABI_VERSION"],
                    desiredStateSchemaVersion=constants["DESIRED_STATE_SCHEMA_VERSION"],
                    serviceImpact="NONE", keyId=key_id, buildCommit="", buildTime="", files=files)

    # Keep all private key material outside the tree that Packer receives.
    with tempfile.TemporaryDirectory(prefix="systemvm-runtime-signing-") as work:
        work = Path(work)
        if private_key:
            key = Path(private_key).resolve(strict=True)
            if key.is_relative_to(root):
                raise ValueError("runtime private key must be outside the image staging tree")
        else:
            key = work / "private.pem"
            subprocess.run(["openssl", "genpkey", "-algorithm", "ED25519", "-out", str(key)], check=True)
        public = work / "public.pem"
        subprocess.run(["openssl", "pkey", "-in", str(key), "-pubout", "-out", str(public)], check=True)
        trusted = root / "etc/ablestack-storage/runtime-trusted-keys" / (key_id + ".pem")
        if trusted.exists() and trusted.read_bytes() != public.read_bytes():
            raise ValueError("runtime signing key would replace an existing trusted key: " + key_id)
        payload = work / "manifest.json"
        payload.write_text(json.dumps(manifest, sort_keys=True, separators=(",", ":")) + "\n")
        signature = work / "manifest.sig"
        subprocess.run(["openssl", "pkeyutl", "-sign", "-inkey", str(key), "-rawin",
                        "-in", str(payload), "-out", str(signature)], check=True)
        subprocess.run(["openssl", "pkeyutl", "-verify", "-pubin", "-inkey", str(public),
                        "-sigfile", str(signature), "-rawin", "-in", str(payload)],
                       check=True, capture_output=True)
        default = root / "etc/ablestack-storage/runtime-default"
        default.mkdir(parents=True, exist_ok=True)
        trusted.parent.mkdir(parents=True, exist_ok=True)
        for destination, data in ((default / "manifest.json", payload.read_bytes()),
                                  (default / "manifest.sig", signature.read_bytes()),
                                  (trusted, public.read_bytes())):
            destination.write_bytes(data)
            destination.chmod(stat.S_IRUSR | stat.S_IWUSR | stat.S_IRGRP | stat.S_IROTH)
    return dict(bundleVersion=version, keyId=key_id, managedFiles=len(files))


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--root", type=Path, required=True)
    parser.add_argument("--private-key", default=os.environ.get("SYSTEMVM_RUNTIME_SIGNING_KEY"))
    parser.add_argument("--key-id", default=os.environ.get("SYSTEMVM_RUNTIME_KEY_ID", "systemvm-template-baseline"))
    args = parser.parse_args()
    print(json.dumps(prepare(args.root, args.private_key, args.key_id), sort_keys=True))
