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

"""Read GPU utilization without changing device or inventory state."""

import ctypes as c
from pathlib import Path
import time
import uuid


class Utilization(c.Structure):
    _fields_ = [("gpu", c.c_uint), ("memory", c.c_uint)]


class Memory(c.Structure):
    _fields_ = [("total", c.c_ulonglong), ("free", c.c_ulonglong), ("used", c.c_ulonglong)]


class SampleValue(c.Union):
    _fields_ = [("unsigned_int", c.c_uint), ("alignment", c.c_ulonglong)]


class VgpuSample(c.Structure):
    _fields_ = [("instance", c.c_uint), ("timestamp", c.c_ulonglong),
                ("sm", SampleValue), ("memory", SampleValue),
                ("encoder", SampleValue), ("decoder", SampleValue)]


class NvidiaUsage:
    def __enter__(self):
        try:
            self.lib = c.CDLL("libnvidia-ml.so.1")
        except OSError:
            self.lib = None
        self.initialized = self.call("nvmlInit_v2") == 0
        return self

    def __exit__(self, *_):
        if self.initialized:
            self.call("nvmlShutdown")

    def call(self, name, *args):
        operation = getattr(self.lib, name, None)
        return operation(*args) if operation is not None else 3

    def physical(self, address):
        handle = c.c_void_p()
        if not self.initialized or self.call("nvmlDeviceGetHandleByPciBusId_v2",
                                             address.encode("ascii"), c.byref(handle)) != 0:
            return {}, {}
        metrics = {}
        utilization = Utilization()
        result = self.call("nvmlDeviceGetUtilizationRates", handle, c.byref(utilization))
        if result == 0 and utilization.gpu <= 100:
            metrics["utilizationPercent"] = utilization.gpu
        else:
            metrics["utilizationStatus"] = "unsupported" if result == 3 else "pending"
        memory = Memory()
        if self.call("nvmlDeviceGetMemoryInfo", handle, c.byref(memory)) == 0:
            metrics.update(memoryUsedBytes=memory.used, memoryTotalBytes=memory.total)
        temperature, power = c.c_uint(), c.c_uint()
        if self.call("nvmlDeviceGetTemperature", handle, c.c_uint(0), c.byref(temperature)) == 0:
            metrics["temperatureCelsius"] = temperature.value
        if self.call("nvmlDeviceGetPowerUsage", handle, c.byref(power)) == 0:
            metrics["powerWatts"] = power.value / 1000
        return metrics, self.virtual(handle)

    def read_list(self, name, prefix, entry):
        """NVML arrays advertise their length with an insufficient-size response."""
        count = c.c_uint()
        result = self.call(name, *prefix, c.byref(count), None)
        if result != 7 or not 0 < count.value <= 4096:
            return []
        for _ in range(2):
            array = (entry * count.value)()
            result = self.call(name, *prefix, c.byref(count), array)
            if result == 0:
                return array[:min(count.value, len(array))]
            if result != 7 or not len(array) < count.value <= 4096:
                break
        return []

    def virtual(self, handle):
        instances = self.read_list("nvmlDeviceGetActiveVgpus", (handle,), c.c_uint)
        if not instances:
            return {}
        latest = {}
        value_type = c.c_uint()
        after = c.c_ulonglong(0)
        for sample in self.read_list("nvmlDeviceGetVgpuUtilization",
                                     (handle, after, c.byref(value_type)), VgpuSample):
            if sample.instance not in latest or latest[sample.instance].timestamp < sample.timestamp:
                latest[sample.instance] = sample
        results = {}
        for instance in instances:
            instance_id = c.c_uint(instance)
            buffer = c.create_string_buffer(80)
            if self.call("nvmlVgpuInstanceGetMdevUUID", instance_id,
                         buffer, c.c_uint(len(buffer))) != 0:
                continue
            try:
                address = str(uuid.UUID(buffer.value.decode("ascii")))
            except (UnicodeError, ValueError):
                continue
            metrics = {}
            sample = latest.get(instance)
            if sample is not None and value_type.value == 1 and sample.sm.unsigned_int <= 100:
                metrics["utilizationPercent"] = sample.sm.unsigned_int
            used, total, profile = c.c_ulonglong(), c.c_ulonglong(), c.c_uint()
            if self.call("nvmlVgpuInstanceGetFbUsage", instance_id, c.byref(used)) == 0:
                metrics["memoryUsedBytes"] = used.value
            if (self.call("nvmlVgpuInstanceGetType", instance_id, c.byref(profile)) == 0 and
                    self.call("nvmlVgpuTypeGetFramebufferSize", profile, c.byref(total)) == 0):
                metrics["memoryTotalBytes"] = total.value
            results[address] = metrics
        return results


def read_sysfs(path):
    try:
        return path.read_text().strip()
    except OSError:
        return ""


def amd_metrics(device):
    metrics = {}
    for file, key in (("gpu_busy_percent", "utilizationPercent"),
                      ("mem_info_vram_used", "memoryUsedBytes"),
                      ("mem_info_vram_total", "memoryTotalBytes")):
        value = read_sysfs(device / file)
        if value.isdecimal() and (key != "utilizationPercent" or int(value) <= 100):
            metrics[key] = int(value)
    return metrics


def collect_usage(pci=Path("/sys/bus/pci/devices"), mdev=Path("/sys/bus/mdev/devices")):
    devices = {}
    with NvidiaUsage() as nvidia:
        for device in sorted(pci.iterdir()):
            if not read_sysfs(device / "class").startswith("0x03") or (device / "physfn").is_symlink():
                continue
            vendor = read_sysfs(device / "vendor")
            if vendor == "0x10de":
                metrics, virtual = nvidia.physical(device.name)
                for address, values in virtual.items():
                    if (mdev / address).exists():
                        devices[address] = {"status": "available" if values else "pending",
                                            "scope": "vgpu", "metrics": values}
            elif vendor == "0x1002":
                metrics = amd_metrics(device)
            else:
                metrics = {}
            status = "available" if metrics.keys() - {"utilizationStatus"} else metrics.get("utilizationStatus", "unsupported")
            devices[device.name] = {"status": status, "scope": "physical", "metrics": metrics}
    return {"observedAt": time.time_ns() // 1_000_000, "devices": devices}
