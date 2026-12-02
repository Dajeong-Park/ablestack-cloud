#!/usr/bin/env python3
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

"""Read KVM GPU capabilities and initialize explicitly configured physical devices."""

import argparse
import contextlib
import fcntl
import json
import os
from pathlib import Path
import platform
import re
import subprocess
import sys
import tempfile
import time
import uuid
import xml.etree.ElementTree as ET

import gpu_boot


PCI = Path("/sys/bus/pci/devices")
MDEVS = Path("/sys/bus/mdev/devices")
LOCKS = Path("/run/lock/cloudstack/gpu")
REQUESTS = Path("/var/lib/cloudstack/gpu/requests")
NVIDIA_SRIOV = "/usr/lib/nvidia/sriov-manage"
PCI_ADDRESS = re.compile(r"(?:(?P<domain>[0-9a-f]{4}):)?(?P<device>[0-9a-f]{2}:[0-9a-f]{2}\.[0-7])")


class GpuError(RuntimeError):
    pass


def address(value):
    match = PCI_ADDRESS.fullmatch(value.lower())
    if not match:
        raise GpuError(f"Invalid PCI address: {value}")
    return f"{match.group('domain') or '0000'}:{match.group('device')}"


def read(path):
    try:
        return path.read_text().strip()
    except FileNotFoundError:
        return ""


def linked_name(path):
    return path.resolve().name if path.is_symlink() else None


def number(path):
    value = read(path)
    return int(value) if value else None


def invoke(*args, timeout=10):
    try:
        result = subprocess.run(args, capture_output=True, text=True, timeout=timeout, check=False)
    except (OSError, subprocess.TimeoutExpired) as error:
        raise GpuError(f"{args[0]} failed: {error}") from error
    if result.returncode:
        raise GpuError(result.stderr.strip() or result.stdout.strip() or f"{args[0]} exited {result.returncode}")
    return result.stdout


def mdev_profiles(device):
    for profile in sorted((device / "mdev_supported_types").glob("*")):
        available = number(profile / "available_instances")
        name = read(profile / "name")
        if name and available is not None:
            yield {"type": profile.name, "name": name, "available": available}


def functions(device):
    return [link.resolve() for link in sorted(device.glob("virtfn*")) if link.is_symlink() and link.is_dir()]


def nvidia_profile_limits(device):
    try:
        supported = invoke("nvidia-smi", "vgpu", "-s", "-v", "-i", device.name, timeout=4)
        mig_mode = invoke("nvidia-smi", "-i", device.name, "--query-gpu=mig.mode.current",
                          "--format=csv,noheader", timeout=4)
    except GpuError:
        return {}, False
    profile = None
    limits = {}
    for line in supported.splitlines():
        key, separator, value = line.partition(":")
        if not separator:
            continue
        key, value = key.strip(), value.strip()
        if key == "vGPU Type ID":
            profile = None
            if re.fullmatch(r"0[xX][0-9a-fA-F]+|[0-9]+", value):
                profile = str(int(value, 16 if value.lower().startswith("0x") else 10))
        elif key == "Max Instances" and profile and value.isdecimal():
            limits[profile] = int(value)
    return limits, mig_mode.strip() == "Disabled"


def configured_partitions(pf, vfs):
    parents = {pf.name, *(vf.name for vf in vfs)}
    mdev_types = {}
    defined = json.loads(invoke("mdevctl", "list", "--defined", "--dumpjson", timeout=4))
    for record in defined:
        for parent, devices in record.items():
            if parent in parents:
                for device in devices:
                    for identifier, config in device.items():
                        mdev_types[identifier] = config["mdev_type"]
    for device in MDEVS.iterdir() if MDEVS.is_dir() else ():
        node = device.resolve()
        if node.parent.name in parents:
            profile = linked_name(node / "mdev_type")
            if not profile:
                raise GpuError("A configured mdev profile could not be determined")
            mdev_types[device.name] = profile
    vfio_types = []
    for vf in vfs:
        value = read(vf / "nvidia" / "current_vgpu_type")
        if re.fullmatch(r"0[xX][0-9a-fA-F]+|[0-9]+", value):
            profile = int(value, 16 if value.lower().startswith("0x") else 10)
            if profile:
                vfio_types.append(str(profile))
    return {"mdev": list(mdev_types.values()), "vendor-vfio": vfio_types}


def profile_capacities(pf, vfs, mdev, vfio, driver, group):
    profiles = {}
    for mode, rows in (("mdev", mdev), ("vendor-vfio", vfio)):
        for row in rows:
            key = (mode, row["type"])
            profile = profiles.setdefault(key, {"mode": mode, "type": row["type"], "name": row["name"],
                                                "candidate_capacity": 0})
            if group and linked_name(PCI / row["parent"] / "iommu_group"):
                profile["candidate_capacity"] += row["available"]

    limits, configured = {}, {}
    if vfs and driver == "nvidia" and any(p["candidate_capacity"] for p in profiles.values()):
        try:
            reported, homogeneous_limits = nvidia_profile_limits(pf)
            if homogeneous_limits:
                configured = configured_partitions(pf, vfs)
                limits = reported
        except (GpuError, OSError, ValueError, KeyError, TypeError):
            # The VF counters alone do not establish a PF-wide capacity.
            pass

    for (mode, type_id), profile in profiles.items():
        candidates = profile["candidate_capacity"]
        bound = 0 if not candidates else None
        if candidates and not vfs:
            bound = candidates
        elif candidates:
            limit = limits.get(type_id.removeprefix("nvidia-"))
            if limit is not None:
                bound = min(candidates, max(0, limit - configured[mode].count(type_id)))
        profile["additional_capacity"] = bound
        profile["capacity_is_upper_bound"] = bool(vfs and bound is not None and bound > 0)
    return list(profiles.values())


def capabilities(device):
    total = number(device / "sriov_totalvfs")
    enabled = number(device / "sriov_numvfs")
    driver = linked_name(device / "driver")
    group = linked_name(device / "iommu_group")
    vfs = functions(device)
    devices = [device, *vfs]
    profiles = [
        {"parent": parent.name, **profile}
        for parent in devices for profile in mdev_profiles(parent)
    ]
    modes = []
    if group:
        modes.append("pci")
    if profiles:
        modes.append("mdev")
    if any((vf / "nvidia" / "creatable_vgpu_types").is_file() for vf in vfs):
        modes.append("vendor-vfio")
    vfio = [{"parent": vf.name, **profile} for vf in vfs for profile in vfio_profiles(vf)]
    return {
        "address": device.name,
        "vendor": read(device / "vendor"),
        "device": read(device / "device"),
        "driver": driver,
        "iommu_group": group,
        "sriov_total": total,
        "sriov_enabled": enabled,
        "can_enable_sriov": boot_eligible(device),
        "modes": modes,
        "mdev_profiles": profiles,
        "vfio_profiles": vfio,
        "profile_capacities": profile_capacities(device, vfs, profiles, vfio, driver, group),
    }


def gpu_devices():
    for candidate in sorted(PCI.iterdir()):
        device = candidate.resolve()
        pci_class = read(device / "class")
        if (pci_class.startswith("0x03") or pci_class == "0x120000") and (
            not (device / "physfn").exists() and read(device / "boot_vga") != "1"
        ):
            yield device


def boot_eligible(device):
    return bool(number(device / "sriov_totalvfs") and linked_name(device / "iommu_group") and
                read(device / "vendor") == "0x10de" and linked_name(device / "driver") == "nvidia" and
                os.access(NVIDIA_SRIOV, os.X_OK))


def boot_identity(device):
    # The supported adapter reports an immutable device identity, independent of PCI enumeration.
    identity = invoke("nvidia-smi", "-i", device.name, "--query-gpu=uuid",
                      "--format=csv,noheader", timeout=5).strip()
    if not re.fullmatch(r"GPU-[a-f0-9-]{36}", identity, re.IGNORECASE):
        raise GpuError(f"{device.name}: no stable GPU identity reported by the initialization adapter")
    return identity.lower()


def persistent_vf_devices(exclude=None):
    parents = {}
    for path in REQUESTS.glob("*.json"):
        record = json.loads(path.read_text())
        target, mode, _, _, persistent = record["parameters"]
        if mode != "mdev" or not persistent:
            continue
        for entry in record["devices"]:
            if entry["identifier"] != exclude and entry["parent"] != target:
                parents.setdefault(address(target), set()).add(entry["identifier"])
    return parents


def boot_definition_devices(exclude=None):
    definitions = {}
    if Path("/etc/mdevctl.d").is_dir():
        for line in invoke("mdevctl", "list", "--defined", timeout=5).splitlines():
            fields = line.split()
            if len(fields) >= 4 and fields[3] == "auto" and fields[0] != exclude:
                definitions.setdefault(fields[1], set()).add(fields[0])
    return definitions


def boot_required_devices(physical, exclude=None):
    required = persistent_vf_devices(exclude)
    if physical:
        definitions = boot_definition_devices(exclude)
        for device in physical:
            for vf in functions(device):
                if vf.name in definitions:
                    required.setdefault(device.name, set()).update(definitions[vf.name])
    return required


def apply_boot_policy(operation, target=None, exclude=None):
    eligible = {device.name: device for device in gpu_devices() if boot_eligible(device)}
    target = address(target) if target else None
    if operation == "enable" and target in eligible:
        ensure_unused(eligible[target], {target})
    previous = gpu_boot.configuration()
    planned = previous["targets"] if previous else {}
    retained = [device for bdf, device in eligible.items() if bdf in planned or bdf == target]
    try:
        gpu_boot.apply(invoke, address, eligible, boot_identity, set(boot_required_devices(retained, exclude)), operation, target)
    except RuntimeError as error:
        raise GpuError(str(error)) from error


def inspect():
    services = {}
    for service in ("mold-agent", "libvirtd", "virtqemud"):
        try:
            services[service] = invoke("systemctl", "show", "--value", "-p", "ActiveState", service).strip()
        except GpuError:
            services[service] = "unknown"
    physical = list(gpu_devices())
    try:
        required = boot_required_devices([device for device in physical if boot_eligible(device)])
    except GpuError:
        required = persistent_vf_devices()
    return {
        "kernel": platform.release(),
        "os": read(Path("/etc/os-release")),
        "services": services,
        "boot_policy": gpu_boot.snapshot(invoke, address),
        "persistent_vf_parents": sorted(required),
        "persistent_vf_counts": {target: len(identifiers) for target, identifiers in required.items()},
        "devices": [capabilities(device) for device in physical],
        "managed_partitions": [entry for path in REQUESTS.glob("*.json")
                               for entry in json.loads(path.read_text())["devices"] if active_device(entry)],
    }


@contextlib.contextmanager
def device_lock(bdf):
    LOCKS.mkdir(parents=True, exist_ok=True)
    with (LOCKS / bdf).open("a", encoding="utf-8") as lock:
        try:
            fcntl.flock(lock, fcntl.LOCK_EX | fcntl.LOCK_NB)
        except BlockingIOError as error:
            raise GpuError(f"Another GPU operation is active for {bdf}") from error
        yield


def pci_source(node):
    parts = ("domain", "bus", "slot", "function")
    if not all(key in node.attrib for key in parts):
        return None
    return "%04x:%02x:%02x.%x" % tuple(int(node.get(key), 16) for key in parts)


def vm_gpu_attachments(name, expected_uuid):
    # Domain names and UUIDs come from Mold, never from a host or device supplied by a user.
    expected_uuid = str(uuid.UUID(expected_uuid))
    if not re.fullmatch(r"[A-Za-z0-9][A-Za-z0-9_.-]{0,127}", name):
        raise GpuError("Invalid domain name")
    xml = ET.fromstring(invoke("virsh", "--connect", "qemu:///system", "dumpxml", name, timeout=4))
    domain_id = xml.get("id", "")
    if not domain_id.isdecimal() or xml.findtext("uuid") != expected_uuid or xml.findtext("name") != name:
        raise GpuError("The running VM identity could not be verified")
    boot_id = read(Path("/proc/sys/kernel/random/boot_id"))
    if not boot_id:
        raise GpuError("The host boot identity could not be verified")
    devices = set()
    for hostdev in xml.findall("./devices/hostdev"):
        source = hostdev.find("./source/address")
        if source is None:
            continue
        if hostdev.get("type") == "mdev" and source.get("uuid"):
            devices.add(str(uuid.UUID(source.get("uuid"))))
        elif hostdev.get("type") == "pci":
            bdf = pci_source(source)
            if bdf:
                devices.add(bdf)
    return {"generation": boot_id + ":" + domain_id, "addresses": sorted(devices)}


def vm_gpu_usage(name, expected_uuid, generation, candidates):
    from gpu_usage import collect_usage

    before = vm_gpu_attachments(name, expected_uuid)
    if before["generation"] != generation:
        raise GpuError("The VM attachment generation changed")
    snapshot = collect_usage(PCI, MDEVS)
    if vm_gpu_attachments(name, expected_uuid) != before:
        raise GpuError("The VM GPU attachments changed during collection")
    snapshot["devices"] = {key: value for key, value in snapshot["devices"].items()
                           if key in candidates and key in before["addresses"]}
    return snapshot


def ensure_unused(device, identifiers=None):
    pci_ids = {device.name, *(vf.name for vf in functions(device))}
    for uuid in MDEVS.glob("*"):
        if uuid.is_symlink() and pci_ids.intersection(part.name for part in uuid.resolve().parents):
            pci_ids.add(uuid.name)
    keys = pci_ids if identifiers is None else identifiers
    for name in invoke("virsh", "--connect", "qemu:///system", "list", "--name").splitlines():
        if not name:
            continue
        xml = ET.fromstring(invoke("virsh", "--connect", "qemu:///system", "dumpxml", name))
        for source in xml.findall("./devices/hostdev/source/address"):
            if (source.get("uuid") or pci_source(source)) in keys:
                raise GpuError(f"GPU {device.name} is attached to active domain {name}")


def nvidia_enable(device, retries=6, pause=2):
    for attempt in range(retries):
        try:
            invoke("virsh", "--connect", "qemu:///system", "uri")
            invoke("nvidia-smi", "-i", device.name, "--query-gpu=pci.bus_id", "--format=csv,noheader")
        except GpuError:
            if attempt + 1 == retries:
                raise
        else:
            ensure_unused(device)
            try:
                invoke(NVIDIA_SRIOV, "-e", device.name, timeout=25)
            except GpuError as error:
                if "Cannot obtain unbindLock" not in str(error) or attempt + 1 == retries:
                    raise
                print(f"{device.name}: driver busy; retrying VF initialization", file=sys.stderr)
            else:
                if not number(device / "sriov_numvfs"):
                    raise GpuError(f"{device.name}: vendor tool returned without active VFs")
                return
        time.sleep(pause)


def enable(bdf):
    bdf = address(bdf)
    with device_lock(bdf):
        device = (PCI / bdf).resolve()
        if device not in gpu_devices():
            raise GpuError(f"{bdf} is not a usable physical GPU")
        state = capabilities(device)
        if not state["iommu_group"] or not state["sriov_total"]:
            raise GpuError(f"{bdf} does not expose an IOMMU group and SR-IOV capacity")
        if state["sriov_enabled"]:
            return
        if not state["can_enable_sriov"]:
            raise GpuError(f"No VF initialization adapter is available for {bdf}")
        nvidia_enable(device)


def wait_for_boot_libvirt(timeout=60, pause=2):
    deadline = time.monotonic() + timeout
    waiting = False
    while True:
        remaining = max(0.01, deadline - time.monotonic())
        try:
            invoke("virsh", "--connect", "qemu:///system", "list", "--name", timeout=min(5, remaining))
            return
        except GpuError as error:
            remaining = deadline - time.monotonic()
            if remaining <= 0:
                raise GpuError(f"libvirt was not ready after {timeout} seconds: {error}") from error
            if not waiting:
                print("Waiting for libvirt before enabling boot-time GPU VFs", file=sys.stderr)
                waiting = True
            time.sleep(min(pause, remaining))


def configured_devices(path):
    policy = gpu_boot.configuration(path)
    if policy is not None:
        results = {}
        try:
            if policy["targets"]:
                wait_for_boot_libvirt()
        except GpuError as error:
            results = {target: {"result": "failed", "stage": "libvirt", "error": str(error)}
                       for target in policy["targets"]}
            gpu_boot.record_boot(results)
            raise
        errors = []
        for target, identity in policy["targets"].items():
            device = (PCI / address(target)).resolve()
            stage = "identify"
            try:
                if device not in gpu_devices() or not boot_eligible(device) or boot_identity(device) != identity:
                    raise GpuError(f"{target}: GPU identity or adapter no longer matches the boot policy")
                stage = "enable-vfs"
                enable(target)
                results[target] = {"result": "success", "vfs": number(device / "sriov_numvfs"), "identity": identity}
            except (GpuError, OSError, ValueError) as error:
                results[target] = {"result": "failed", "stage": stage, "error": str(error)}
                errors.append(str(error))
        gpu_boot.record_boot(results)
        if errors:
            raise GpuError("; ".join(errors))
        return

    # Validate the complete list before touching the first device.
    devices = dict.fromkeys(
        address(line) for raw in path.read_text().splitlines()
        if (line := raw.split("#", 1)[0].strip())
    )
    if devices:
        wait_for_boot_libvirt()
    errors = []
    for bdf in devices:
        try:
            enable(bdf)
        except GpuError as error:
            errors.append(str(error))
    if errors:
        raise GpuError("; ".join(errors))


def vfio_profiles(device):
    state = device / "nvidia" / "current_vgpu_type"
    if read(state) != "0":
        return
    for line in read(device / "nvidia" / "creatable_vgpu_types").splitlines():
        identifier, delimiter, name = line.partition(":")
        if not delimiter or not identifier.strip().isdecimal():
            fields = line.rsplit(None, 1)
            if len(fields) != 2:
                continue
            name, identifier = fields
        identifier, name = identifier.strip(), name.strip()
        if name and identifier.isdecimal() and int(identifier) > 0:
            yield {"type": identifier, "name": name, "available": 1}


def available_targets(parent, mode, type_id):
    for device in (parent, *functions(parent)):
        if not linked_name(device / "iommu_group"):
            continue
        profiles = mdev_profiles(device) if mode == "mdev" else vfio_profiles(device)
        if any(p["type"] == type_id and p["available"] > 0 for p in profiles):
            yield device


def write_request(path, data):
    path.parent.mkdir(parents=True, exist_ok=True, mode=0o700)
    with tempfile.NamedTemporaryFile(mode="w", dir=path.parent, delete=False) as stream:
        json.dump(data, stream)
        temp = Path(stream.name)
    try:
        temp.replace(path)
    finally:
        temp.unlink(missing_ok=True)


def active_device(entry):
    if entry["mode"] == "mdev":
        node = MDEVS / entry["identifier"]
        return node.is_dir() and node.resolve().parent.name == entry["parent"]
    return read(PCI / entry["parent"] / "nvidia" / "current_vgpu_type") == entry["type"]


def create_device(entry, persistent):
    device = entry["parent"]
    if entry["mode"] == "mdev":
        invoke("mdevctl", "start", "--uuid", entry["identifier"], "--parent", device, "--type", entry["type"])
        if persistent:
            invoke("mdevctl", "define", "--auto", "--uuid", entry["identifier"],
                   "--parent", device, "--type", entry["type"])
    else:
        (PCI / device / "nvidia" / "current_vgpu_type").write_text(entry["type"] + "\n")
    if not active_device(entry):
        raise GpuError(f"Missing host device after creating {entry['identifier']}")


def remove_device(entry, persistent):
    if entry["mode"] == "mdev":
        if active_device(entry):
            invoke("mdevctl", "stop", "--uuid", entry["identifier"])
        if persistent:
            # --defined treats inactive definitions separately from running vGPUs.
            definitions = invoke("mdevctl", "list", "--defined").splitlines()
            if any(line.split()[:2] == [entry["identifier"], entry["parent"]] for line in definitions):
                invoke("mdevctl", "undefine", "--uuid", entry["identifier"], "--parent", entry["parent"])
    elif active_device(entry):
        (PCI / entry["parent"] / "nvidia" / "current_vgpu_type").write_text("0\n")
    if active_device(entry):
        raise GpuError(f"Host device {entry['identifier']} is still active")


def create_partitions(args):
    request = uuid.UUID(args.request)
    target = address(args.address)
    if args.count < 1 or not re.fullmatch(r"[A-Za-z0-9_-]+", args.profile):
        raise GpuError("A valid profile and positive device count are required")
    if args.mode == "vendor-vfio" and args.persistent:
        raise GpuError("Persistent restore is not available for the vendor VFIO adapter")
    path = REQUESTS / f"{request}.json"
    signature = [target, args.mode, args.profile, args.count, args.persistent]
    with device_lock(f"request-{request}"), device_lock(target):
        pf = (PCI / target).resolve()
        if pf not in gpu_devices() or not linked_name(pf / "iommu_group"):
            raise GpuError(f"{target} is not an isolated physical GPU")
        ensure_unused(pf, {pf.name})
        if path.exists():
            old = json.loads(path.read_text())
            if old["parameters"] != signature or any(not active_device(e) for e in old["devices"]):
                raise GpuError("The previous GPU operation needs reconciliation before reusing its request ID")
            if len(old["devices"]) == args.count:
                return old["devices"]
            raise GpuError("The previous GPU operation is incomplete")
        profile = next((item for item in capabilities(pf)["profile_capacities"]
                        if item["mode"] == args.mode and item["type"] == args.profile), None)
        if profile is not None and profile["additional_capacity"] is not None and args.count > profile["additional_capacity"]:
            raise GpuError("Requested profile has insufficient live capacity")
        devices = []
        try:
            for slot in range(args.count):
                candidate = next(available_targets(pf, args.mode, args.profile), None)
                if candidate is None:
                    raise GpuError("Requested profile has insufficient live capacity")
                identifier = str(uuid.uuid5(request, str(slot))) if args.mode == "mdev" else candidate.name
                entry = {"identifier": identifier, "mode": args.mode, "type": args.profile, "parent": candidate.name}
                if active_device(entry):
                    raise GpuError(f"Device {identifier} already exists outside this request")
                devices.append(entry)
                write_request(path, {"parameters": signature, "devices": devices})
                create_device(entry, args.persistent)
            if args.persistent and any(entry["parent"] != target for entry in devices):
                apply_boot_policy("sync")
        except (GpuError, OSError) as original:
            leftovers = []
            for entry in reversed(devices):
                try:
                    ensure_unused(pf, {entry["identifier"]})
                    remove_device(entry, args.persistent)
                except (GpuError, OSError) as cleanup:
                    leftovers.append(entry)
                    print(cleanup, file=sys.stderr)
            if leftovers:
                write_request(path, {"parameters": signature, "devices": leftovers})
                raise GpuError(f"{original}; host cleanup incomplete for {len(leftovers)} device(s)") from original
            path.unlink(missing_ok=True)
            raise
        return devices


def remove_partition(identifier):
    for path in REQUESTS.glob("*.json"):
        record = json.loads(path.read_text())
        for entry in record["devices"]:
            if entry["identifier"] != identifier:
                continue
            target, _, _, _, persistent = record["parameters"]
            with device_lock(target):
                current = json.loads(path.read_text())
                if entry not in current["devices"]:
                    return
                ensure_unused((PCI / target).resolve(), {identifier})
                update_boot = persistent and entry["mode"] == "mdev" and entry["parent"] != target
                if update_boot:
                    apply_boot_policy("sync", exclude=identifier)
                try:
                    remove_device(entry, persistent)
                except (GpuError, OSError):
                    if update_boot:
                        apply_boot_policy("sync")
                    raise
                current["devices"].remove(entry)
                write_request(path, current)
            return
    raise GpuError("This GPU partition is not owned by Mold")


def migration_fingerprints(identifiers):
    fingerprints = {}
    version = invoke("virsh", "--connect", "qemu:///system", "version", timeout=5).strip()
    if "Running hypervisor:" not in version:
        raise GpuError("Cannot establish the running KVM migration stack")
    topology = [re.sub(r"\x1b\[[0-9;]*m", "", line)
                for line in invoke("nvidia-smi", "topo", "-m", timeout=5).splitlines()]
    header = next((line.split() for line in topology if line.lstrip().startswith("GPU0")), [])
    width = len([column for column in header if re.fullmatch(r"GPU[0-9]+", column)])
    if not width:
        raise GpuError("Cannot establish the GPU interconnect topology")
    for value in identifiers:
        identifier = str(uuid.UUID(value))
        device = (MDEVS / identifier).resolve(strict=True)
        function = device.parent
        upstream = function / "physfn"
        physical = upstream.resolve(strict=True) if upstream.is_symlink() else function
        if linked_name(physical / "driver") != "nvidia" or not linked_name(function / "iommu_group"):
            raise GpuError("The host has no verified migration adapter for this mdev")
        settings = invoke("nvidia-smi", "-i", physical.name,
                          "--query-gpu=index,driver_version,ecc.mode.current,mig.mode.current",
                          "--format=csv,noheader", timeout=5).strip().split(",")
        if len(settings) != 4:
            raise GpuError("Incomplete GPU migration settings")
        index, driver, ecc, mig = (value.strip() for value in settings)
        if not driver or ecc not in ("Enabled", "Disabled") or mig != "Disabled":
            raise GpuError("The physical GPU has an unverified ECC or MIG configuration")
        row = next((line.split()[1:width + 1] for line in topology if line.split()[:1] == ["GPU" + index]
                    and "X" in line.split()[1:width + 1]), [])
        if len(row) != width or "N/A" in row:
            raise GpuError("Incomplete GPU interconnect topology")
        parameters = read(device / "nvidia" / "vgpu_params")
        if re.search(r"(?:enable_uvm|enable_debugging|enable_profiling)\s*=\s*(?!0(?:\s|,|$))[^\s,]+", parameters):
            raise GpuError("The vGPU configuration enables a feature incompatible with live migration")
        hardware = [read(physical / name) for name in ("vendor", "device", "subsystem_vendor", "subsystem_device")]
        profile = linked_name(device / "mdev_type")
        if not all(hardware) or not profile:
            raise GpuError("Incomplete GPU PCI identity or mediated profile")
        fingerprints[identifier] = {
            "backend": "nvidia-mdev", "hardware": hardware, "driver": driver, "ecc": ecc, "mig": mig,
            "profile": profile, "kernel": platform.release(), "stack": version, "topology": sorted(row),
            "parameters": parameters,
        }
    return fingerprints


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    commands = parser.add_subparsers(dest="command", required=True)
    commands.add_parser("inspect")
    commands.add_parser("usage")
    attachments = commands.add_parser("vm-gpu-attachments")
    attachments.add_argument("name")
    attachments.add_argument("uuid")
    usage = commands.add_parser("vm-gpu-usage")
    usage.add_argument("name")
    usage.add_argument("uuid")
    usage.add_argument("generation")
    usage.add_argument("candidates", nargs="+")
    commands.add_parser("migration-fingerprint").add_argument("identifiers", nargs="+")
    commands.add_parser("enable-sriov").add_argument("address")
    commands.add_parser("enable-configured").add_argument("config", type=Path)
    boot = commands.add_parser("boot-policy")
    boot.add_argument("operation", choices=("reconcile", "enable", "disable", "adopt", "retry"))
    boot.add_argument("target", nargs="?")
    create = commands.add_parser("create-partitions")
    create.add_argument("address")
    create.add_argument("mode", choices=("mdev", "vendor-vfio"))
    create.add_argument("profile")
    create.add_argument("count", type=int)
    create.add_argument("request")
    create.add_argument("--persistent", action="store_true")
    commands.add_parser("remove-partition").add_argument("identifier")
    args = parser.parse_args()
    try:
        if args.command == "inspect":
            print(json.dumps(inspect()))
        elif args.command == "usage":
            from gpu_usage import collect_usage
            print(json.dumps(collect_usage(PCI, MDEVS)))
        elif args.command == "vm-gpu-attachments":
            print(json.dumps(vm_gpu_attachments(args.name, args.uuid)))
        elif args.command == "vm-gpu-usage":
            print(json.dumps(vm_gpu_usage(args.name, args.uuid, args.generation, set(args.candidates))))
        elif args.command == "migration-fingerprint":
            print(json.dumps(migration_fingerprints(args.identifiers)))
        elif args.command == "enable-sriov":
            enable(args.address)
            print("{}")
        elif args.command == "enable-configured":
            configured_devices(args.config)
        elif args.command == "boot-policy":
            if bool(args.target) != (args.operation in ("enable", "disable")):
                raise GpuError("A physical GPU address is required only when changing a GPU's boot policy")
            with device_lock("boot-policy"):
                try:
                    apply_boot_policy(args.operation, args.target)
                except (GpuError, OSError, ValueError, KeyError, TypeError) as error:
                    if not args.target:
                        gpu_boot.record_configuration(str(error))
                    raise
                if not args.target:
                    gpu_boot.record_configuration()
            print(json.dumps(gpu_boot.snapshot(invoke, address)))
        elif args.command == "create-partitions":
            with device_lock("boot-policy"):
                print(json.dumps(create_partitions(args)))
        else:
            with device_lock("boot-policy"):
                remove_partition(args.identifier)
            print("{}")
    except (RuntimeError, OSError, ValueError, KeyError, TypeError, ET.ParseError) as error:
        print(error, file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
