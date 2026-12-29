#!/usr/bin/env python3
# Licensed to the Apache Software Foundation (ASF) under one
# or more contributor license agreements. See the NOTICE file
# distributed with this work for additional information
# regarding copyright ownership. The ASF licenses this file
# to you under the Apache License, Version 2.0 (the
# "License"); you may not use this file except in compliance
# with the License. You may obtain a copy of the License at
#
# http://www.apache.org/licenses/LICENSE-2.0
#
# Unless required by applicable law or agreed to in writing,
# software distributed under the License is distributed on an
# "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY
# KIND, either express or implied. See the License for the
# specific language governing permissions and limitations
# under the License.

"""Run the actual parent POST against owned temporary data, including fsync/retry failures."""

import json
import os
from pathlib import Path
import shutil
import subprocess
import tempfile
import unittest

DIRECTORY = Path(__file__).resolve().parent


class NetBackupPostDurabilityTest(unittest.TestCase):
    def setUp(self):
        temporary = tempfile.TemporaryDirectory()
        self.addCleanup(temporary.cleanup)
        self.root = Path(temporary.name).resolve()
        self.scripts = self.root / "scripts"
        self.scripts.mkdir()
        for name in ("netbackup-host-bpend-notify.sh", "netbackup-host-bpstart-notify.sh", "netbackup-host-common.sh",
                     "backup_durability.py", "netbackup_hook_runner.py", "thirdparty_bootstrap.py"):
            shutil.copyfile(DIRECTORY / name, self.scripts / name)
        with (self.scripts / "netbackup-host-common.sh").open("a") as stream:
            stream.write(r'''
supervise_netbackup_hook() { :; }
acquire_lock() { :; }
cleanup_stale_transient_state() { :; }
cleanup_runtime_history() { :; }
load_policy_schedule_config() {
  NETBACKUP_PARENT_PAYLOAD_PATH="$TEST_ROOT/staging/bootstrap/policy"
  MOLD_CREATE_BACKUP_API_URL=http://mold.test/client/api
}
invoke_mold_api() { printf '%s\n' "$*" >> "$TEST_ROOT/api-calls"; echo '{}'; }
''')
        self.state = self.root / "state"
        (self.state / "contexts").mkdir(parents=True)
        (self.state / "sessions").mkdir()
        (self.state / "runtime/policy").mkdir(parents=True)
        self.context = self.state / "contexts/policy__schedule__host.env"
        self.marker = self.context.with_suffix(".inprogress")
        self.cache = self.state / "sessions/policy__schedule__host.listVirtualMachines.json"
        self.runtime = self.state / "runtime/policy/backup-1.json"
        self.context.write_text("BACKUP_ID=backup-1\nNETBACKUP_JOB_ID=1\nRUNTIME_FILE=" + str(self.runtime) + "\n")
        self.marker.write_text("BACKUP_ID=backup-1\n")
        self.cache.write_text("{}")
        self.point = self.root / "staging/vm/current"
        self.point.mkdir(parents=True)
        (self.point / "disk").write_text("current backup")
        self.previous = self.point.parent / "previous"
        self.previous.mkdir()
        (self.previous / "disk").write_text("previous retained backup")
        self.env = dict(os.environ, TEST_ROOT=str(self.root), STATE_ROOT=str(self.state),
                        BACKUP_STAGING_ROOT=str(self.root / "staging"), LOG_FILE=str(self.root / "hook.log"),
                        ABLESTACK_NETBACKUP_HOOK_WORKER="POST", BACKUP_ID="backup-1", NETBACKUP_JOB_ID="1",
                        NETBACKUP_SUCCESS_CONFIRM_CMD="true")

    def payload(self, empty=False, **changes):
        value = dict(backupid="backup-1", policy="policy", schedule="schedule", client="host",
                     status="MOLD_BACKUP_SKIPPED_NO_TARGET" if empty else "MOLD_BACKUP_READY_ALL",
                     success_count=0 if empty else 1, failed_count=0,
                     vm_results=[] if empty else [dict(vm="vm", vm_id="vm-id", status="SUCCESS", backup_path=str(self.point))])
        value.update(changes)
        self.runtime.write_text(json.dumps(value))
        return value

    def post(self, status="0", **environment):
        result = subprocess.run(["bash", str(self.scripts / "netbackup-host-bpend-notify.sh"),
                                 "policy", "schedule", "host", status],
                                env=dict(self.env, **environment), text=True, capture_output=True, timeout=15)
        self.assertEqual("previous retained backup", (self.previous / "disk").read_text())
        return result

    def assert_success(self, result):
        errors = "\n".join(line for line in (self.root / "hook.log").read_text().splitlines()
                           if not line.startswith("{"))
        self.assertEqual(0, result.returncode, result.stdout + result.stderr + errors)
        self.assertTrue(self.context.exists())
        self.assertFalse(self.marker.exists())
        self.assertFalse(self.cache.exists())

    def test_zero_target_post_neither_confirms_a_native_job_nor_visits_any_payload(self):
        self.payload(empty=True)
        result = self.post(NETBACKUP_SUCCESS_CONFIRM_CMD='touch "$TEST_ROOT/native-confirmation"; false')
        self.assert_success(result)
        self.assertTrue((self.point / "disk").exists())
        self.assertFalse((self.root / "native-confirmation").exists())
        self.assertFalse((self.root / "api-calls").exists())
        self.assertEqual("NBU_NO_TARGET_FINALIZED", json.loads(self.runtime.read_text())["status"])
        events = [json.loads(line) for line in (self.root / "hook.log").read_text().splitlines() if line.startswith("{")]
        self.assertFalse(any(str(self.point) in item["path"] for item in events))
        self.assert_success(self.post())

    def test_confirmed_legacy_job_removes_only_its_own_payload_and_duplicate_post_does_not_repeat_catalog_update(self):
        self.payload()
        self.assert_success(self.post())
        self.assertFalse(self.point.exists())
        calls = (self.root / "api-calls").read_text()
        self.assertIn("updateNetBackup", calls)
        self.assert_success(self.post())
        self.assertEqual(calls, (self.root / "api-calls").read_text())

    def test_unconfirmed_or_failed_job_keeps_data_context_and_catalog_untouched(self):
        for status in ("0", "1", "150"):
            with self.subTest(status=status):
                self.payload()
                result = self.post(status, NETBACKUP_SUCCESS_CONFIRM_CMD="false")
                self.assertNotEqual(0, result.returncode)
                self.assertTrue(self.context.exists())
                self.assertTrue((self.point / "disk").exists())
                self.assertFalse((self.root / "api-calls").exists())

    def test_prepared_legacy_vm_is_not_proof_of_the_native_job_success(self):
        self.payload()
        result = self.post(NETBACKUP_SUCCESS_CONFIRM_CMD="")
        self.assertNotEqual(0, result.returncode)
        self.assertTrue((self.point / "disk").exists())
        self.assertTrue(self.context.exists())
        self.assertFalse((self.root / "api-calls").exists())

    def native_record(self, record):
        binary = self.root / "bin"
        binary.mkdir(exist_ok=True)
        command = binary / "bpdbjobs"
        command.write_text("#!/bin/sh\nprintf '%s\\n' '" + record + "'\n")
        command.chmod(0o755)
        return dict(PATH=str(binary) + os.pathsep + os.environ["PATH"], NETBACKUP_SUCCESS_CONFIRM_CMD="")

    def test_native_status_zero_does_not_acknowledge_a_running_or_queued_legacy_job(self):
        for record in ("1,0,0,0", "1,0,1,0", "1,0,3,1", "2,0,3,0", ""):
            with self.subTest(record=record):
                self.payload()
                self.assertNotEqual(0, self.post(**self.native_record(record)).returncode)
                self.assertTrue((self.point / "disk").exists())
                self.assertTrue(self.context.exists())
                self.assertFalse((self.root / "api-calls").exists())

    def test_native_done_status_zero_can_complete_legacy_cleanup(self):
        self.payload()
        self.assert_success(self.post(**self.native_record("1,0,3,0")))
        self.assertFalse(self.point.exists())

    def test_state_durability_failure_precedes_any_payload_or_catalog_cleanup(self):
        self.payload()
        (self.scripts / "backup_durability.py").write_text('raise OSError("injected state fsync failure")\n')
        self.assertNotEqual(0, self.post().returncode)
        self.assertTrue(self.context.exists())
        self.assertTrue((self.point / "disk").exists())
        self.assertFalse((self.root / "api-calls").exists())

    def test_actual_empty_pre_and_its_post_persist_only_the_owned_state(self):
        for file in (self.context, self.marker, self.runtime):
            file.unlink(missing_ok=True)
        with (self.scripts / "netbackup-host-common.sh").open("a") as stream:
            stream.write(r'''
sanity_checks() { :; }
prepare_parent_policy_staging() { touch "$TEST_ROOT/unexpected-staging-probe"; return 1; }
context_process_identity() { printf boot-token:123; }
cache_mold_virtual_machines() { printf '{}' > "$MOLD_VM_CACHE_FILE"; }
list_target_vms() { :; }
''')
        result = subprocess.run(["bash", str(self.scripts / "netbackup-host-bpstart-notify.sh"),
                                 "policy", "schedule", "host", "fixed-time"],
                                env=dict(self.env, ABLESTACK_NETBACKUP_HOOK_WORKER="PRE"),
                                capture_output=True, text=True, timeout=15)
        self.assertEqual(0, result.returncode, result.stdout + result.stderr)
        self.assertEqual("MOLD_BACKUP_SKIPPED_NO_TARGET", json.loads(self.runtime.read_text())["status"])
        self.assertFalse((self.root / "unexpected-staging-probe").exists())
        self.assert_success(self.post())

    def test_zero_count_without_owned_empty_runtime_never_deletes_staging(self):
        for changes in (dict(backupid="another-job"), dict(success_count=0), dict(status="INITIALIZING")):
            with self.subTest(changes=changes):
                self.payload(**changes)
                self.assertNotEqual(0, self.post().returncode)
                self.assertTrue((self.point / "disk").exists())
                self.assertTrue(self.context.exists())
                self.assertFalse((self.root / "api-calls").exists())

    def read_targets(self, content):
        cache = self.root / "candidate-cache.json"
        cache.write_text(content)
        return subprocess.run(["bash", "-c", 'source "$TEST_COMMON"; MOLD_VM_CACHE_FILE="$TEST_CACHE"; list_target_vms'],
                              env=dict(self.env, TEST_COMMON=str(self.scripts / "netbackup-host-common.sh"),
                                       TEST_CACHE=str(cache)), text=True, capture_output=True, timeout=10)

    def test_confirmed_empty_candidate_response_returns_an_empty_target_set(self):
        result = self.read_targets(json.dumps(dict(candidate=[])))
        self.assertEqual(0, result.returncode, result.stderr)
        self.assertEqual("", result.stdout)

    def test_unreadable_candidate_response_never_becomes_a_successful_zero_target_result(self):
        result = self.read_targets("invalid JSON")
        self.assertNotEqual(0, result.returncode)

    def test_damaged_runtime_cannot_delete_outside_the_staging_boundary(self):
        outside = self.root / "unrelated"
        outside.mkdir()
        (outside / "disk").write_text("unrelated")
        self.payload(vm_results=[dict(vm_id="vm-id", status="SUCCESS", backup_path=str(outside))])
        self.assertNotEqual(0, self.post().returncode)
        self.assertEqual("unrelated", (outside / "disk").read_text())
        self.assertTrue(self.context.exists())

    def test_deleted_directory_fsync_failure_retains_retry_identity_without_claiming_catalog_success(self):
        self.payload()
        with (self.scripts / "netbackup-host-common.sh").open("a") as stream:
            stream.write(r'''
original_durability="$(declare -f netbackup_durability)"
eval "${original_durability/netbackup_durability/netbackup_durability_original}"
netbackup_durability() {
  if [[ "$1" == deleted && "$2" == "$TEST_ROOT/staging/vm/current" && ! -e "$TEST_ROOT/retry" ]]; then
    echo 'injected directory fsync failure' >&2
    return 1
  fi
  netbackup_durability_original "$@"
}
''')
        result = self.post()
        self.assertNotEqual(0, result.returncode)
        self.assertTrue(self.context.exists())
        self.assertFalse((self.root / "api-calls").exists())
        (self.root / "retry").touch()
        self.assert_success(self.post())
        self.assertEqual(1, (self.root / "api-calls").read_text().count("updateNetBackup"))

    def test_volume_pipeline_retry_uses_saved_bootstrap_identity_after_source_path_is_gone(self):
        backup = "07d03010-a77d-4e72-82c7-1c6c02d767db"
        self.payload(vm_results=[dict(vm_id="vm-id", status="SUCCESS", backup_path=str(self.point), bootstrap_id=backup)])
        shutil.rmtree(self.point)
        parent = self.root / "staging/bootstrap/policy"
        parent.mkdir(parents=True)
        owned = parent / (backup + ".json")
        owned.write_text(json.dumps(dict(version=1, backupUuid=backup, sourceMarker=str(self.point / ".volume-bootstrap"))))
        other = parent / "another-job.json"
        other.write_text("another job's payload")
        self.assert_success(self.post(NETBACKUP_SUCCESS_CONFIRM_CMD=""))
        self.assertFalse(owned.exists())
        self.assertEqual("another job's payload", other.read_text())
        self.assertFalse((self.root / "api-calls").exists())


if __name__ == "__main__":
    unittest.main()
