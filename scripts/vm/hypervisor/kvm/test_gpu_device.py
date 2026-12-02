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

import importlib.util
from pathlib import Path
from tempfile import TemporaryDirectory
import unittest
from unittest.mock import patch


spec = importlib.util.spec_from_file_location("gpu_device", Path(__file__).with_name("gpu-device.py"))
gpu = importlib.util.module_from_spec(spec)
spec.loader.exec_module(gpu)


class GpuReadinessTest(unittest.TestCase):
    def setUp(self):
        self.temp = TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.directory = Path(self.temp.name)

    def pci(self, address, pci_class, **attrs):
        node = self.directory / address
        node.mkdir()
        (node / "class").write_text(pci_class)
        for key, value in attrs.items():
            (node / key).write_text(value)
        return node

    def test_reads_only_pci_and_mdev_addresses_from_matching_running_domain(self):
        guest = "12345678-1234-1234-1234-123456789abc"
        mdev = "8b973ebf-fae7-5401-8417-eb9a23b96e06"
        xml = f"""<domain id="23"><name>i-2-5-VM</name><uuid>{guest}</uuid><devices>
          <hostdev type="mdev"><source><address uuid="{mdev}"/></source></hostdev>
          <hostdev type="pci"><source><address domain="0x0000" bus="0x31" slot="0x00" function="0x1"/></source></hostdev>
          <hostdev type="usb"><source><address bus="1" device="2"/></source></hostdev>
        </devices></domain>"""
        with patch.object(gpu, "invoke", return_value=xml), patch.object(gpu, "read", return_value="test-host-boot"):
            self.assertEqual({"generation": "test-host-boot:23", "addresses": ["0000:31:00.1", mdev]},
                             gpu.vm_gpu_attachments("i-2-5-VM", guest))
            with self.assertRaisesRegex(gpu.GpuError, "identity"):
                gpu.vm_gpu_attachments("i-2-5-VM", mdev)

    def test_vm_usage_rejects_a_device_change_during_sampling(self):
        before = {"generation": "before", "addresses": ["0000:31:00.1"]}
        after = {"generation": "after", "addresses": ["0000:31:00.1"]}
        with patch.object(gpu, "vm_gpu_attachments", side_effect=[before, after]), \
                patch("gpu_usage.collect_usage", return_value={"devices": {}}):
            with self.assertRaisesRegex(gpu.GpuError, "changed during collection"):
                gpu.vm_gpu_usage("i-2-5-VM", "uuid", "before", {"0000:31:00.1"})

    def test_vm_usage_filters_unassigned_device_samples(self):
        current = {"generation": "verified", "addresses": ["0000:31:00.1"]}
        snapshot = {"devices": {"0000:31:00.1": {"test": 1}, "0000:31:00.2": {"test": 2}}}
        with patch.object(gpu, "vm_gpu_attachments", return_value=current), \
                patch("gpu_usage.collect_usage", return_value=snapshot):
            result = gpu.vm_gpu_usage("i-2-5-VM", "uuid", "verified", {"0000:31:00.1", "0000:31:00.2"})
            self.assertEqual({"0000:31:00.1": {"test": 1}}, result["devices"])

    def test_external_and_managed_persistent_devices_are_counted_once(self):
        pf = self.pci("0000:31:00.0", "0x030200")
        vf = self.pci("0000:31:00.4", "0x030200")
        (pf / "virtfn0").symlink_to(vf)
        with patch.object(gpu, "persistent_vf_devices", return_value={pf.name: {"managed"}}), \
                patch.object(gpu, "boot_definition_devices", return_value={vf.name: {"managed", "external"}}):
            self.assertEqual({pf.name: {"managed", "external"}}, gpu.boot_required_devices([pf]))

    def test_sysfs_exposes_legacy_mdev_and_pending_sriov_without_gpu_model_mapping(self):
        legacy = self.pci("0001:81:00.0", "0x038000", vendor="0x8086")
        mdev = legacy / "mdev_supported_types/custom-profile"
        mdev.mkdir(parents=True)
        (mdev / "name").write_text("A different profile")
        (mdev / "available_instances").write_text("3")
        standby = self.pci("0000:88:00.0", "0x120000", vendor="0x1002", sriov_totalvfs="8", sriov_numvfs="0")
        (standby / "iommu_group").symlink_to(self.directory / "15")
        self.pci("0000:00:01.0", "0x030000", boot_vga="1")
        with patch.object(gpu, "PCI", self.directory):
            self.assertEqual({legacy, standby}, set(gpu.gpu_devices()))
        state = gpu.capabilities(legacy)
        self.assertEqual(["mdev"], state["modes"])
        self.assertEqual(3, state["mdev_profiles"][0]["available"])
        self.assertIsNone(state["driver"])
        self.assertIsNone(state["iommu_group"])
        self.assertEqual(8, gpu.capabilities(standby)["sriov_total"])
        self.assertEqual(0, gpu.capabilities(standby)["sriov_enabled"])

    def test_driver_profile_limit_accepts_a_line_terminated_mig_query(self):
        pf = self.directory / "0000:10:00.0"
        result = "GPU 00000000:10:00.0\n    vGPU Type ID : 0x34\n        Max Instances : 2\n"
        with patch.object(gpu, "invoke", side_effect=[result, "Disabled\n"]):
            self.assertEqual(({"52": 2}, True), gpu.nvidia_profile_limits(pf))

    def test_shared_vf_capacity_is_bounded_by_the_driver_and_configured_devices(self):
        pf = self.directory / "0000:10:00.0"
        vf_a = self.directory / "0000:10:00.1"
        vf_b = self.directory / "0000:10:00.2"
        rows = [{"parent": vf.name, "type": "nvidia-52", "name": "test", "available": 1} for vf in (vf_a, vf_b)]
        limits = patch.object(gpu, "nvidia_profile_limits", return_value=({"52": 2}, True))
        configured = patch.object(gpu, "configured_partitions", return_value={"mdev": ["nvidia-52"]})
        with patch.object(gpu, "linked_name", return_value="17"), limits, configured:
            profile, = gpu.profile_capacities(pf, [vf_a, vf_b], rows, [], "nvidia", "17")
        self.assertEqual(2, profile["candidate_capacity"])
        self.assertEqual(1, profile["additional_capacity"])
        self.assertTrue(profile["capacity_is_upper_bound"])
        with patch.object(gpu, "linked_name", return_value="17"):
            profile, = gpu.profile_capacities(pf, [vf_a, vf_b], rows, [], "other-driver", "17")
        self.assertIsNone(profile["additional_capacity"])

    def test_nvidia_retries_busy_and_validates_actual_vf_count(self):
        device = self.pci("0000:30:00.0", "0x030200", sriov_numvfs="0")
        attempts = []

        def run(*args, **_):
            if args[0] == gpu.NVIDIA_SRIOV:
                attempts.append(args[2])
                if len(attempts) == 1:
                    raise gpu.GpuError("Cannot obtain unbindLock for 0000:30:00.0")
                (device / "sriov_numvfs").write_text("8")

        with patch.object(gpu, "invoke", side_effect=run), patch.object(gpu, "ensure_unused"):
            gpu.nvidia_enable(device, pause=0)
        self.assertEqual([device.name, device.name], attempts)

    def test_configuration_validates_all_addresses_before_initializing(self):
        config = self.directory / "requested"
        config.write_text("3b:00.0\nall\n")
        with patch.object(gpu, "enable") as enable:
            with self.assertRaises(gpu.GpuError):
                gpu.configured_devices(config)
        enable.assert_not_called()


    def test_boot_configuration_waits_for_libvirt_before_enabling_either_pf(self):
        config = self.directory / "requested"
        config.write_text("3b:00.0\nd8:00.0\n")
        elapsed = [0]
        enabled = []

        def sleep(delay):
            elapsed[0] += delay

        def probe(*args, **kwargs):
            self.assertEqual(("virsh", "--connect", "qemu:///system", "list", "--name"), args)
            if elapsed[0] < 14:
                raise gpu.GpuError("libvirt socket is not ready")

        def enable(bdf):
            enabled.append((bdf, elapsed[0]))

        with patch.object(gpu, "invoke", side_effect=probe), patch.object(gpu, "enable", side_effect=enable), \
                patch.object(gpu.time, "monotonic", side_effect=lambda: elapsed[0]), \
                patch.object(gpu.time, "sleep", side_effect=sleep):
            gpu.configured_devices(config)

        self.assertEqual([("0000:3b:00.0", 14), ("0000:d8:00.0", 14)], enabled)

    def test_boot_libvirt_timeout_does_not_initialize_any_pf(self):
        config = self.directory / "requested"
        config.write_text("3b:00.0\nd8:00.0\n")
        elapsed = [0]

        def sleep(delay):
            elapsed[0] += delay

        with patch.object(gpu, "invoke", side_effect=gpu.GpuError("socket unavailable")), \
                patch.object(gpu, "enable") as enable, \
                patch.object(gpu.time, "monotonic", side_effect=lambda: elapsed[0]), \
                patch.object(gpu.time, "sleep", side_effect=sleep):
            with self.assertRaisesRegex(gpu.GpuError, "libvirt was not ready after 60 seconds"):
                gpu.configured_devices(config)

        self.assertEqual(60, elapsed[0])
        enable.assert_not_called()

    def test_empty_boot_configuration_does_not_wait_for_libvirt(self):
        config = self.directory / "requested"
        config.write_text("# Keep physical passthrough mode.\n")
        with patch.object(gpu, "invoke") as invoke, patch.object(gpu, "enable") as enable:
            gpu.configured_devices(config)
        invoke.assert_not_called()
        enable.assert_not_called()

    def test_retries_do_not_create_another_partition(self):
        pf = self.pci("0001:81:00.0", "0x038000")
        (pf / "iommu_group").symlink_to(self.directory / "20")
        request = gpu.uuid.uuid4()
        args = gpu.argparse.Namespace(request=str(request), address=pf.name, mode="mdev",
                                      profile="vendor-profile", count=1, persistent=True)
        active = set()
        with patch.object(gpu, "PCI", self.directory), patch.object(gpu, "REQUESTS", self.directory / "records"), \
                patch.object(gpu, "LOCKS", self.directory / "locks"), patch.object(gpu, "ensure_unused"), \
                patch.object(gpu, "available_targets", side_effect=lambda *_: iter([pf])), \
                patch.object(gpu, "active_device", side_effect=lambda e: e["identifier"] in active), \
                patch.object(gpu, "create_device", side_effect=lambda e, _: active.add(e["identifier"])) as create:
            original = gpu.create_partitions(args)
            self.assertEqual(original, gpu.create_partitions(args))
        create.assert_called_once()
        self.assertEqual(1, len(active))

    def test_failed_batch_removes_only_the_current_requests_devices(self):
        pf = self.pci("0000:90:00.0", "0x030200")
        (pf / "iommu_group").symlink_to(self.directory / "30")
        args = gpu.argparse.Namespace(request=str(gpu.uuid.uuid4()), address=pf.name, mode="mdev",
                                      profile="test", count=2, persistent=False)
        targets = iter([pf])
        active = {"manual-partition"}
        with patch.object(gpu, "PCI", self.directory), patch.object(gpu, "REQUESTS", self.directory / "records"), \
                patch.object(gpu, "LOCKS", self.directory / "locks"), patch.object(gpu, "ensure_unused"), \
                patch.object(gpu, "available_targets", return_value=targets), \
                patch.object(gpu, "active_device", side_effect=lambda entry: entry["identifier"] in active), \
                patch.object(gpu, "create_device", side_effect=lambda e, _: active.add(e["identifier"])), \
                patch.object(gpu, "remove_device", side_effect=lambda e, _: active.discard(e["identifier"])):
            with self.assertRaises(gpu.GpuError):
                gpu.create_partitions(args)
        self.assertEqual({"manual-partition"}, active)
        self.assertEqual([], list((self.directory / "records").glob("*.json")))


    def test_vendor_vfio_adapter_uses_driver_supplied_profile_ids(self):
        vf = self.pci("0000:83:00.4", "0x030200")
        driver = vf / "nvidia"
        driver.mkdir()
        current = driver / "current_vgpu_type"
        current.write_text("0")
        (driver / "creatable_vgpu_types").write_text(
            "ID    : vGPU Name\n42    : Any profile\nOther profile\t117\n0: Invalid profile\n210 : \n"
        )
        profiles = list(gpu.vfio_profiles(vf))
        self.assertEqual(["42", "117"], [value["type"] for value in profiles])
        part = {"mode": "vendor-vfio", "parent": vf.name, "identifier": vf.name, "type": "117"}
        with patch.object(gpu, "PCI", self.directory):
            gpu.create_device(part, False)
            self.assertTrue(gpu.active_device(part))
            gpu.remove_device(part, False)
            self.assertEqual("0", current.read_text().strip())

if __name__ == "__main__":
    unittest.main()
