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

"""Exercise backup markers and shared provider deletion with real file/dir fsync."""

import os
from pathlib import Path
import subprocess
import tempfile
import unittest

DIRECTORY = Path(__file__).resolve().parent


class BackupScriptDurabilityTest(unittest.TestCase):
    def setUp(self):
        temporary = tempfile.TemporaryDirectory()
        self.addCleanup(temporary.cleanup)
        self.root = Path(temporary.name).resolve()
        self.point = self.root / "mount/vm/current"
        self.point.mkdir(parents=True)
        (self.point / "disk").write_text("current backup")
        self.previous = self.point.parent / "previous"
        self.previous.mkdir()
        (self.previous / "disk").write_text("retained backup")
        self.env = dict(os.environ, TEST_ROOT=str(self.root),
                        TEST_HELPER=str(DIRECTORY / "backup_durability.py"))

    def functions(self, name):
        return (DIRECTORY / name).read_text().split("\nwhile [[ $# -gt 0 ]]; do", 1)[0].replace(
            'source "$(dirname "${BASH_SOURCE[0]}")/ablestack_backup_safety.sh"', ":").replace(
            '"$(dirname "${BASH_SOURCE[0]}")/backup_durability.py"', '"$TEST_HELPER"')

    def run_script(self, code, **environment):
        result = subprocess.run(["bash", "-c", code], env=dict(self.env, **environment),
                                capture_output=True, text=True, timeout=10)
        self.assertEqual("retained backup", (self.previous / "disk").read_text())
        return result

    def nas_marker(self, failure=""):
        code = self.functions("ablestack_nasbackup.sh") + r'''
logFile="$TEST_ROOT/agent.log"
mount_point="$TEST_ROOT/mount"
dest="$mount_point/vm/current"
VM=test-vm CHECKPOINT_NAME=current BACKUP_GUEST_QUIESCE_STATE=FROZEN
mark_backup_in_progress
persist_backup() {
  case "$TEST_FAILURE:$1:$2" in
    temporary:file:*.backup.complete.tmp|complete:file:*.backup.complete|cleanup:deleted:*.backup.inprogress)
      echo 'injected durability failure' >&2; return 1 ;;
  esac
  python3 "$TEST_HELPER" "$1" "$2" --boundary "$mount_point" >> "$logFile" 2>&1
}
mark_backup_complete
'''
        return self.run_script(code, TEST_FAILURE=failure)

    def test_nas_success_marker_is_published_only_after_file_and_directory_barriers(self):
        result = self.nas_marker()
        self.assertEqual(0, result.returncode, result.stdout + result.stderr)
        self.assertTrue((self.point / ".backup.complete").exists())
        self.assertFalse((self.point / ".backup.inprogress").exists())

    def test_nas_marker_failures_remain_in_progress_and_never_report_a_complete_backup(self):
        for failure in ("temporary", "complete", "cleanup"):
            with self.subTest(failure=failure):
                result = self.nas_marker(failure)
                self.assertNotEqual(0, result.returncode)
                self.assertFalse((self.point / ".backup.complete").exists())
                self.assertTrue((self.point / ".backup.inprogress").exists())

    def provider_delete(self, provider, failure=False):
        code = self.functions("thirdparty_backup_cleanup.sh") + r'''
logFile="$TEST_ROOT/agent.log"
PROVIDER="$TEST_PROVIDER"
dest="$TEST_ROOT/mount/vm/current"
validate_cleanup_path() { :; }
sync() { echo 'host-wide sync must not be called' >&2; return 99; }
python3() {
  [[ "$TEST_FAILURE" != yes ]] || return 1
  command python3 "$@"
}
delete_backup
'''
        return self.run_script(code, TEST_PROVIDER="ablestack-" + provider, TEST_FAILURE="yes" if failure else "no")

    def test_shared_delete_for_each_external_provider_propagates_durability_error_and_can_be_retried(self):
        for provider in ("commvault", "netbackup", "veeam"):
            with self.subTest(provider=provider):
                self.point.mkdir(exist_ok=True)
                (self.point / "disk").write_text("current backup")
                failed = self.provider_delete(provider, failure=True)
                self.assertEqual(20, failed.returncode, failed.stdout + failed.stderr)
                self.assertFalse(self.point.exists())
                retried = self.provider_delete(provider)
                self.assertEqual(0, retried.returncode, retried.stdout + retried.stderr)
                self.assertFalse(self.point.exists())


if __name__ == "__main__":
    unittest.main()
