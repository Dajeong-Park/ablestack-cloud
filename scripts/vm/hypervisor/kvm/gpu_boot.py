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

"""Configure and report persistent KVM SR-IOV initialization."""

import json
import os
from pathlib import Path
import stat
import tempfile


CONFIG = Path("/etc/cloudstack/agent/gpu-sriov.conf")
STATUS = Path("/run/cloudstack/gpu/boot-status.json")
CONFIG_STATUS = Path("/run/cloudstack/gpu/configuration-status.json")
BOOT_ID = Path("/proc/sys/kernel/random/boot_id")
SYSTEMD = Path("/etc/systemd/system")
VENDOR_UNIT = "nvidia-sriov.service"
MOLD_UNIT = "mold-gpu-sriov.service"
DROP_IN = SYSTEMD / (VENDOR_UNIT + ".d") / "10-mold-gpu.conf"
MARKER = "# Mold GPU boot policy v1 "
TEMPLATE = Path(__file__).with_name("nvidia-sriov-mold.conf")
ENABLED = {"enabled", "enabled-runtime", "linked", "linked-runtime", "alias"}


def read(path):
    try:
        return path.read_text()
    except FileNotFoundError:
        return None


def replace(path, text):
    if text is None:
        path.unlink(missing_ok=True)
        return
    path.parent.mkdir(parents=True, exist_ok=True)
    mode = stat.S_IMODE(path.stat().st_mode) if path.exists() else 0o644 if path.suffix in (".conf", ".service") else 0o600
    with tempfile.NamedTemporaryFile(mode="w", dir=path.parent, delete=False) as stream:
        temp = Path(stream.name)
        os.fchmod(stream.fileno(), mode)
        stream.write(text)
        stream.flush()
        os.fsync(stream.fileno())
    try:
        temp.replace(path)
    finally:
        temp.unlink(missing_ok=True)


def render(policy):
    return MARKER + json.dumps(policy, sort_keys=True) + "\n" + "".join(
        address + "\n" for address in sorted(policy["targets"])
    )


def configuration(path=None):
    text = read(path or CONFIG)
    if not text or not text.startswith(MARKER):
        return None
    policy = json.loads(text.splitlines()[0][len(MARKER):])
    if (policy["unit"] not in {MOLD_UNIT, VENDOR_UNIT} or not all(
        isinstance(policy[name], dict) for name in ("pinned", "targets")
    ) or render(policy) != text):
        raise ValueError("The Mold boot policy has been modified outside Mold")
    return policy


def unit_file(unit):
    if unit == VENDOR_UNIT:
        return DROP_IN, TEMPLATE.read_text()
    template = TEMPLATE.read_text().split("[Unit]", 1)[1].replace("\nExecStart=\n", "\n")
    content = "[Unit]\nDescription=Restore configured GPU virtual functions at boot\n" + template.lstrip("\n")
    return SYSTEMD / MOLD_UNIT, content + "\n[Install]\nWantedBy=multi-user.target\n"


def unit_info(run, unit):
    result = run("systemctl", "show", "-p", "LoadState", "-p", "UnitFileState",
                 "-p", "ActiveState", "-p", "DropInPaths", "-p", "FragmentPath",
                 "-p", "ExecStartPre", "-p", "ExecStartPost", "-p", "ExecStop", unit, timeout=5)
    return dict(line.split("=", 1) for line in result.splitlines() if "=" in line)


def known_vendor_drop_in(info, path):
    return (info.get("LoadState") == "loaded" and info.get("DropInPaths", "").split() == [str(path)]
            and not any(info.get(key) for key in ("ExecStartPre", "ExecStartPost", "ExecStop")))


def managed_unit_matches(policy, info):
    path, content = unit_file(policy["unit"])
    if read(path) != content:
        return False
    if policy["unit"] == VENDOR_UNIT:
        return known_vendor_drop_in(info, path)
    return info.get("FragmentPath") == str(path) and not info.get("DropInPaths")


def addresses(text, normalize):
    return {
        normalize(line.strip()) for raw in text.splitlines()
        if (line := raw.split("#", 1)[0]).strip()
    }


def ownership(run, normalize):
    policy = configuration()
    vendor = unit_info(run, VENDOR_UNIT)
    mold = unit_info(run, MOLD_UNIT)
    vendor_used = vendor.get("UnitFileState") in ENABLED or vendor.get("ActiveState") == "active"
    mold_present = mold.get("LoadState") not in (None, "not-found")
    if policy:
        candidate = vendor if policy["unit"] == VENDOR_UNIT else mold
        duplicate = mold_present if policy["unit"] == VENDOR_UNIT else vendor_used
        if duplicate or not managed_unit_matches(policy, candidate):
            return policy, "conflict", [], False
        state = "configured" if candidate.get("UnitFileState") == "enabled" else "pending"
        return policy, state, [], False

    text = read(CONFIG)
    if text is not None or vendor_used or mold_present:
        verified_template = read(DROP_IN) == TEMPLATE.read_text() and known_vendor_drop_in(vendor, DROP_IN)
        adoptable = text is not None and verified_template and not mold_present
        current = sorted(addresses(text, normalize)) if adoptable else []
        return None, "conflict", current, adoptable
    return None, "unconfigured", [], False


def snapshot(run, normalize):
    try:
        policy, state, current, adoptable = ownership(run, normalize)
        boot = json.loads(read(STATUS) or "{}")
        if boot.get("boot_id") != (read(BOOT_ID) or "").strip():
            boot = {}
        last_config = json.loads(read(CONFIG_STATUS) or "{}")
        if last_config.get("error") and state != "conflict":
            state = "failed"
        return {"state": state, "adoptable": adoptable, "existing": current, "boot": boot, "version": 1,
                "error": last_config.get("error"),
                "targets": sorted(policy["targets"]) if policy else current,
                "pinned": sorted(policy["pinned"]) if policy else []}
    except (OSError, RuntimeError, ValueError, KeyError, TypeError) as error:
        return {"state": "failed", "error": str(error), "targets": [], "boot": {}}


def record_configuration(error=None):
    replace(CONFIG_STATUS, json.dumps({"error": error}) + "\n" if error else None)


def record_boot(results):
    payload = {"boot_id": (read(BOOT_ID) or "").strip(), "devices": results}
    replace(STATUS, json.dumps(payload) + "\n")


def install(run, policy, previous_policy, state):
    unit = policy["unit"]
    path, content = unit_file(unit)
    previous_content = read(path)
    previous_config = read(CONFIG)
    previous_info = unit_info(run, unit)
    previously_enabled = previous_info.get("UnitFileState") in ENABLED

    if state == "configured" and previous_policy == policy:
        return
    try:
        if previous_content != content:
            replace(path, content)
        if previous_config != render(policy):
            replace(CONFIG, render(policy))
        if previous_content != content or previous_info.get("LoadState") != "loaded":
            run("systemd-analyze", "verify", unit, timeout=8)
            run("systemctl", "daemon-reload", timeout=10)
        if previous_info.get("UnitFileState") != "enabled":
            run("systemctl", "enable", unit, timeout=8)
        if unit_info(run, unit).get("UnitFileState") != "enabled":
            raise RuntimeError(f"{unit} is not enabled for the next boot")
    except (RuntimeError, OSError) as error:
        try:
            try:
                if not previously_enabled and previous_info.get("LoadState") != "masked":
                    run("systemctl", "disable", unit, timeout=8)
            finally:
                replace(path, previous_content)
                replace(CONFIG, previous_config)
                run("systemctl", "daemon-reload", timeout=10)
        except (RuntimeError, OSError) as rollback:
            raise RuntimeError(f"{error}; boot setting rollback failed: {rollback}") from error
        raise


def apply(run, normalize, eligible, identify, persistent, operation, selected=None):
    previous, state, existing, adoptable = ownership(run, normalize)
    if state == "conflict" and (operation != "adopt" or not adoptable):
        if operation == "reconcile":
            return
        raise RuntimeError("Existing SR-IOV boot configuration requires review before it can be managed")
    if operation == "adopt" and not adoptable:
        if not previous or previous["unit"] != VENDOR_UNIT:
            raise RuntimeError("The existing SR-IOV configuration is no longer eligible for adoption")
        operation = "retry"
    if not eligible and previous is None:
        if operation == "reconcile":
            return
        raise RuntimeError("No GPU has a verified SR-IOV initialization adapter")
    if selected and selected not in eligible:
        raise RuntimeError(f"{selected} has no verified SR-IOV initialization adapter")
    if not previous and any(address not in eligible for address in existing):
        raise RuntimeError("The existing boot list includes unsupported or unavailable GPUs")

    pins = previous["pinned"].copy() if previous else {address: identify(eligible[address]) for address in existing}
    old_targets = previous["targets"] if previous else {}
    if operation == "enable":
        pins[selected] = identify(eligible[selected])
    elif operation == "disable":
        if selected in persistent:
            raise RuntimeError(f"{selected} is required by an existing persistent vGPU")
        pins.pop(selected, None)

    desired = pins.copy()
    for address in () if operation == "adopt" else persistent:
        if address in old_targets:
            desired.setdefault(address, old_targets[address])
        elif address in eligible:
            desired.setdefault(address, identify(eligible[address]))
    policy = {"unit": previous["unit"] if previous else VENDOR_UNIT if adoptable else MOLD_UNIT,
              "pinned": pins, "targets": desired}
    install(run, policy, previous, state)
