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
import unittest
from pathlib import Path
from tempfile import TemporaryDirectory
from unittest.mock import patch

import gpu_boot


FIRST = "0000:3b:00.0"
SECOND = "0000:d8:00.0"


class GpuBootPolicyTest(unittest.TestCase):
    def setUp(self):
        root = self.enter_temp_directory()
        systemd = root / "systemd"
        paths = patch.multiple(gpu_boot, CONFIG=root / "policy", STATUS=root / "status",
                               CONFIG_STATUS=root / "last-config", BOOT_ID=root / "boot-id", SYSTEMD=systemd,
                               DROP_IN=systemd / "nvidia-sriov.service.d" / "10-mold-gpu.conf")
        paths.start()
        self.addCleanup(paths.stop)
        gpu_boot.BOOT_ID.write_text("test-boot")
        self.calls = []
        self.enabled = set()
        self.vendor = False
        self.fail_enable = False

    def enter_temp_directory(self):
        directory = TemporaryDirectory()
        self.addCleanup(directory.cleanup)
        return Path(directory.name)

    def run_command(self, program, *arguments, **kwargs):
        self.calls.append((program, *arguments))
        if arguments[0] == "show":
            unit = arguments[-1]
            file, _ = gpu_boot.unit_file(unit)
            loaded = file.exists() or (unit == gpu_boot.VENDOR_UNIT and self.vendor)
            paths = {"LoadState": "loaded" if loaded else "not-found",
                     "UnitFileState": "enabled" if unit in self.enabled else "disabled",
                     "ActiveState": "inactive", "DropInPaths": "", "FragmentPath": str(file)}
            if unit == gpu_boot.VENDOR_UNIT and file.exists():
                paths["DropInPaths"] = str(file)
            return "\n".join(f"{key}={value}" for key, value in paths.items())
        if arguments[0] == "enable":
            if self.fail_enable:
                raise RuntimeError("cannot enable")
            self.enabled.add(arguments[-1])
        elif arguments[0] == "disable":
            self.enabled.discard(arguments[-1])
        return ""

    def apply(self, operation="reconcile", target=None, eligible=(FIRST, SECOND), persistent=()):
        gpu_boot.apply(self.run_command, str.lower, {address: address for address in eligible},
                       lambda device: "identity-for-" + device, set(persistent), operation, target)

    def test_detected_host_gets_idempotent_empty_boot_plan(self):
        self.apply()
        self.assertEqual({}, gpu_boot.configuration()["targets"])
        self.assertEqual({gpu_boot.MOLD_UNIT}, self.enabled)
        self.assertTrue(any(call[0:2] == ("systemd-analyze", "verify") for call in self.calls))
        self.calls.clear()
        self.apply()
        self.assertTrue(all(call[1] == "show" for call in self.calls))
        self.assertEqual("configured", gpu_boot.snapshot(self.run_command, str.lower)["state"])

    def test_persistent_device_and_explicit_pin_are_independent(self):
        self.apply(persistent=(FIRST,))
        self.assertEqual([FIRST], sorted(gpu_boot.configuration()["targets"]))
        self.apply("enable", SECOND, persistent=(FIRST,))
        with self.assertRaisesRegex(RuntimeError, "existing persistent"):
            self.apply("disable", FIRST, persistent=(FIRST,))
        self.apply()
        self.assertEqual({SECOND: "identity-for-" + SECOND}, gpu_boot.configuration()["targets"])
        self.apply("disable", SECOND)
        self.assertEqual({}, gpu_boot.configuration()["targets"])

    def test_unconfirmed_existing_unit_is_preserved(self):
        self.vendor = True
        self.enabled.add(gpu_boot.VENDOR_UNIT)
        self.apply()
        self.assertFalse(gpu_boot.CONFIG.exists())
        self.assertEqual("conflict", gpu_boot.snapshot(self.run_command, str.lower)["state"])
        with self.assertRaisesRegex(RuntimeError, "no longer|requires review"):
            self.apply("adopt")

    def test_adoption_retains_verified_local_list_and_vendor_unit(self):
        self.vendor = True
        self.enabled.add(gpu_boot.VENDOR_UNIT)
        gpu_boot.replace(gpu_boot.DROP_IN, gpu_boot.TEMPLATE.read_text())
        gpu_boot.replace(gpu_boot.CONFIG, FIRST + " # local policy\n")
        self.apply()
        self.assertEqual(FIRST + " # local policy\n", gpu_boot.CONFIG.read_text())
        self.assertTrue(gpu_boot.snapshot(self.run_command, str.lower)["adoptable"])
        self.apply("adopt", persistent=(SECOND,))
        self.assertEqual([FIRST], sorted(gpu_boot.configuration()["targets"]))
        self.assertEqual({gpu_boot.VENDOR_UNIT}, self.enabled)
        adopted = gpu_boot.CONFIG.read_text()
        self.assertEqual([FIRST], sorted(gpu_boot.configuration()["pinned"]))
        self.apply("adopt")
        self.assertEqual(adopted, gpu_boot.CONFIG.read_text())

    def test_failed_enable_rolls_back_files(self):
        self.fail_enable = True
        with self.assertRaisesRegex(RuntimeError, "cannot enable"):
            self.apply()
        self.assertFalse(gpu_boot.CONFIG.exists())
        self.assertFalse((gpu_boot.SYSTEMD / gpu_boot.MOLD_UNIT).exists())
        self.assertEqual(set(), self.enabled)

    def test_no_verified_adapter_leaves_host_unmodified(self):
        self.apply(eligible=())
        self.assertFalse(gpu_boot.CONFIG.exists())
        self.assertEqual(set(), self.enabled)

    def test_changed_existing_targets_are_kept_on_incomplete_driver_observation(self):
        self.apply(persistent=(FIRST,))
        self.apply(persistent=(FIRST,), eligible=())
        self.assertEqual([FIRST], sorted(gpu_boot.configuration()["targets"]))

    def test_boot_rejects_a_replaced_gpu_at_the_same_pci_address(self):
        self.apply("enable", FIRST)
        spec = importlib.util.spec_from_file_location("gpu_device", Path(__file__).with_name("gpu-device.py"))
        gpu = importlib.util.module_from_spec(spec)
        spec.loader.exec_module(gpu)
        fake = gpu_boot.CONFIG.parent / FIRST
        fake.mkdir()
        with patch.multiple(gpu, PCI=fake.parent), patch.object(gpu, "gpu_devices", return_value=[fake]), \
                patch.object(gpu, "wait_for_boot_libvirt") as readiness, \
                patch.object(gpu, "boot_eligible", return_value=True), \
                patch.object(gpu, "boot_identity", return_value="another-device"), \
                patch.object(gpu, "enable") as enable:
            with self.assertRaisesRegex(gpu.GpuError, "GPU identity"):
                gpu.configured_devices(gpu_boot.CONFIG)
            readiness.assert_called_once()
            enable.assert_not_called()
        result = gpu_boot.snapshot(self.run_command, str.lower)["boot"]["devices"][FIRST]
        self.assertEqual(("failed", "identify"), (result["result"], result["stage"]))

    def test_reports_only_results_from_current_boot(self):
        self.apply()
        gpu_boot.record_boot({FIRST: {"result": "failed", "stage": "libvirt"}})
        self.assertEqual("libvirt", gpu_boot.snapshot(self.run_command, str.lower)["boot"]["devices"][FIRST]["stage"])
        gpu_boot.BOOT_ID.write_text("new-boot")
        self.assertEqual({}, gpu_boot.snapshot(self.run_command, str.lower)["boot"])


if __name__ == "__main__":
    unittest.main()
