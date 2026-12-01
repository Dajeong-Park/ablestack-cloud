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
import time
import xml.etree.ElementTree as ET


PCI = Path("/sys/bus/pci/devices")
MDEVS = Path("/sys/bus/mdev/devices")
LOCKS = Path("/run/lock/cloudstack/gpu")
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
    return {
        "address": device.name,
        "vendor": read(device / "vendor"),
        "device": read(device / "device"),
        "driver": driver,
        "iommu_group": group,
        "sriov_total": total,
        "sriov_enabled": enabled,
        "modes": modes,
        "mdev_profiles": profiles,
    }


def gpu_devices():
    for candidate in sorted(PCI.iterdir()):
        device = candidate.resolve()
        pci_class = read(device / "class")
        if (pci_class.startswith("0x03") or pci_class == "0x120000") and (
            not (device / "physfn").exists() and read(device / "boot_vga") != "1"
        ):
            yield device


def inspect():
    services = {}
    for service in ("mold-agent", "libvirtd", "virtqemud"):
        try:
            services[service] = invoke("systemctl", "show", "--value", "-p", "ActiveState", service).strip()
        except GpuError:
            services[service] = "unknown"
    return {
        "kernel": platform.release(),
        "os": read(Path("/etc/os-release")),
        "services": services,
        "devices": [capabilities(device) for device in gpu_devices()],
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


def ensure_unused(device):
    pci_ids = {device.name, *(vf.name for vf in functions(device))}
    for uuid in MDEVS.glob("*"):
        if uuid.is_symlink() and pci_ids.intersection(part.name for part in uuid.resolve().parents):
            pci_ids.add(uuid.name)
    for name in invoke("virsh", "--connect", "qemu:///system", "list", "--name").splitlines():
        if not name:
            continue
        xml = ET.fromstring(invoke("virsh", "--connect", "qemu:///system", "dumpxml", name))
        for source in xml.findall("./devices/hostdev/source/address"):
            if (source.get("uuid") or pci_source(source)) in pci_ids:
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
        if state["vendor"] != "0x10de" or state["driver"] != "nvidia" or not os.access(NVIDIA_SRIOV, os.X_OK):
            raise GpuError(f"No VF initialization adapter is available for {bdf}")
        nvidia_enable(device)


def configured_devices(path):
    # Validate the complete list before touching the first device.
    devices = dict.fromkeys(
        address(line) for raw in path.read_text().splitlines()
        if (line := raw.split("#", 1)[0].strip())
    )
    errors = []
    for bdf in devices:
        try:
            enable(bdf)
        except GpuError as error:
            errors.append(str(error))
    if errors:
        raise GpuError("; ".join(errors))


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    commands = parser.add_subparsers(dest="command", required=True)
    commands.add_parser("inspect")
    commands.add_parser("enable-sriov").add_argument("address")
    commands.add_parser("enable-configured").add_argument("config", type=Path)
    args = parser.parse_args()
    try:
        if args.command == "inspect":
            print(json.dumps(inspect()))
        elif args.command == "enable-sriov":
            enable(args.address)
        else:
            configured_devices(args.config)
    except (GpuError, OSError, ValueError, ET.ParseError) as error:
        print(error, file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
