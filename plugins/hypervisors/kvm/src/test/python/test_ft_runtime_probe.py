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
import pathlib
import unittest
from unittest import mock

source = pathlib.Path(__file__).resolve().parents[2] / "main/resources/ft-runtime-probe.py"
spec = importlib.util.spec_from_file_location("ft_probe", source)
probe = importlib.util.module_from_spec(spec)
spec.loader.exec_module(probe)


class ProbeTest(unittest.TestCase):
    def test_checkpoint_is_not_timeout(self):
        with mock.patch.object(probe, "virsh", side_effect=ValueError("domain is not running")):
            self.assertEqual("checking", probe.guest("vm"))

    def test_channel(self):
        with mock.patch.object(probe, "virsh", side_effect=ValueError("not connected")):
            self.assertEqual("not_configured", probe.guest("vm"))

    def test_timeout_and_recovery(self):
        for second, expected in [(ValueError("timed out"), "unresponsive"), ('{"return":{}}', "responsive"),
                                 (ValueError("domain is not running"), "checking")]:
            with mock.patch.object(probe, "virsh", side_effect=[ValueError("timed out"), second]):
                self.assertEqual(expected, probe.guest("vm"))

    def test_libvirt_sync_deadline_requires_confirmation(self):
        deadline = ValueError("error: Guest agent is not responding: guest agent didn't respond to synchronization within '2' seconds")
        for second, expected in [(deadline, "unresponsive"), ('{"return":{}}', "responsive"),
                                 (ValueError("domain is not running"), "checking"),
                                 (ValueError("not connected"), "not_configured"),
                                 (ValueError("permission denied"), "unknown")]:
            with mock.patch.object(probe, "virsh", side_effect=[deadline, second]) as ping:
                self.assertEqual(expected, probe.guest("vm"))
                self.assertEqual(2, ping.call_count)

    def test_unconfirmed_agent_error_is_not_a_deadline(self):
        with mock.patch.object(probe, "virsh", side_effect=ValueError("Guest agent is not responding")):
            self.assertEqual("unknown", probe.guest("vm"))

    def test_libvirt_lock_is_not_a_guest_timeout(self):
        lock = ValueError("Timed out during operation: cannot acquire state change lock "
                          "(held by agent=remoteDispatchDomainInterfaceAddresses)")
        for errors in [[lock], [ValueError("timed out"), lock]]:
            with mock.patch.object(probe, "virsh", side_effect=errors):
                self.assertEqual("checking", probe.guest("vm"))

    def test_panic_skips_ping(self):
        with mock.patch.object(probe, "virsh", side_effect=["u"] + ['{"return":{"mode":"primary"}}',
                                                                  '{"return":{"status":"guest-panicked"}}'] * 2):
            self.assertEqual("guest_panicked", probe.incident({"vm": "v", "source_vm_uuid": "u"})["fault"])

    def test_no_model_fallback_on_incompatible_source(self):
        req = dict(hosts="host", machine="pc-i440fx-9.2", effective="cpu")
        with mock.patch.object(probe, "cpu_cmd", side_effect=["<cpu><model>Common</model></cpu>", "", ValueError()]):
            result = probe.compare(req)
            self.assertTrue(result["candidate"])
            self.assertFalse(result["compatible"])
