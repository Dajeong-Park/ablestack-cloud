#!/usr/bin/env python3
# Licensed to the Apache Software Foundation (ASF) under one
# or more contributor license agreements. See the NOTICE file
# distributed with this work for additional information
# regarding copyright ownership. The ASF licenses this file
# to you under the Apache License, Version 2.0 (the
# "License"); you may not use this file except in compliance
# with the License. You may obtain a copy of the License at
#
#   http://www.apache.org/licenses/LICENSE-2.0
#
# Unless required by applicable law or agreed to in writing,
# software distributed under the License is distributed on an
# "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY
# KIND, either express or implied. See the License for the
# specific language governing permissions and limitations
# under the License.

"""RBD cleanup must confirm absence before permitting staging/record deletion."""
import os
from pathlib import Path
import subprocess
import tempfile
import unittest


def cleanup_functions():
    source = Path(__file__).with_name("thirdparty_backup_cleanup.sh").read_text()
    return "\n".join(name + "() {" + source.split("\n" + name + "() {", 1)[1].split("\n}\n", 1)[0] + "\n}"
                     for name in ("rbd_image_absent", "rbd_snapshot_exists", "delete_rbd_snapshot_if_unreferenced"))


class ThirdPartyRbdCleanupTest(unittest.TestCase):
    def test_removed_backup_operations_are_rejected_without_deleting_data(self):
        script = Path(__file__).with_name("thirdparty_backup_cleanup.sh")
        with tempfile.TemporaryDirectory() as directory:
            sentinel = Path(directory, "keep")
            sentinel.write_text("original")
            for provider in ("ablestack-commvault", "ablestack-netbackup", "ablestack-veeam"):
                result = subprocess.run(["bash", str(script), "--provider", provider, "-p", directory,
                                         "-o", "backup-running"], capture_output=True, text=True, timeout=10)
                self.assertNotEqual(0, result.returncode)
                self.assertEqual("original", sentinel.read_text())

    def cleanup(self, mode, image="pool/image"):
        script = r'''
set -euo pipefail
EXIT_CLEANUP_FAILED=20
logFile="$ROOT/log"
log() { :; }
timeout() { shift; "$@"; }
split_csv() { printf '%s\n' "$1"; }
has_child_backup() { [[ "$MODE" == child ]]; }
parse_rbd_uri() { RBD_IMAGE="$1"; }
build_rbd_cmd() { RBD_CMD=(mock_rbd); }
mock_rbd() {
  printf '%s\n' "$*" >> "$ROOT/calls"
  if [[ "$1" == ls ]]; then
    case "$MODE" in
      image_missing) echo '["keep-other-image"]' ;;
      image_list_failure) return 5 ;;
      image_list_malformed) echo 'not-json' ;;
      image_list_object) echo '{"images":[]}' ;;
      image_list_invalid_item) echo '[{"name":"image"}]' ;;
      *) echo '["image","keep-other-image"]' ;;
    esac
  elif [[ "$2" == ls ]]; then
    [[ "$MODE" != list_failure ]] || return 5
    [[ "$MODE" != image_* ]] || return 2
    if [[ "$MODE" == malformed ]]; then
      echo 'not-json'
    elif [[ "$MODE" == absent || -f "$ROOT/removed" ]]; then
      echo '[]'
    else
      echo '[{"id":1,"name":"cp"},{"id":2,"name":"keep-other-snapshot"}]'
    fi
  else
    [[ "$MODE" != remove_failure ]] || return 5
    if [[ "$MODE" != still_present ]]; then touch "$ROOT/removed"; fi
  fi
}
''' + cleanup_functions() + r'''
delete_rbd_snapshot_if_unreferenced "$IMAGE" "cp"
echo CLEANUP_CONFIRMED
'''
        with tempfile.TemporaryDirectory() as directory:
            result = subprocess.run(["bash", "-c", script], env=dict(os.environ, ROOT=directory, MODE=mode, IMAGE=image),
                                    capture_output=True, text=True, timeout=10)
            calls = Path(directory, "calls")
            return result, calls.read_text() if calls.exists() else ""

    def test_success_deletes_only_the_owned_snapshot_and_confirms_absence(self):
        result, calls = self.cleanup("success")
        self.assertEqual(0, result.returncode, result.stderr)
        self.assertIn("CLEANUP_CONFIRMED", result.stdout)
        self.assertEqual(2, calls.count("snap ls"))
        self.assertIn("snap rm pool/image@cp", calls)
        self.assertNotIn("snap rm pool/image@keep-other-snapshot", calls)

    def test_already_absent_snapshot_is_idempotent_without_removal(self):
        result, calls = self.cleanup("absent")
        self.assertEqual(0, result.returncode, result.stderr)
        self.assertNotIn("snap rm", calls)

    def test_deleted_source_image_is_confirmed_from_exact_pool_inventory(self):
        result, calls = self.cleanup("image_missing")
        self.assertEqual(0, result.returncode, result.stderr)
        self.assertIn("CLEANUP_CONFIRMED", result.stdout)
        self.assertIn("ls --pool pool --format json", calls)
        self.assertNotIn("snap rm", calls)

    def test_deleted_namespaced_source_uses_its_own_namespace_inventory(self):
        result, calls = self.cleanup("image_missing", "pool/namespace/image")
        self.assertEqual(0, result.returncode, result.stderr)
        self.assertIn("ls --pool pool --namespace namespace --format json", calls)
        self.assertNotIn("snap rm", calls)

    def test_an_existing_image_or_unconfirmed_inventory_cannot_authorize_cleanup(self):
        for mode in ("image_present", "image_list_failure", "image_list_malformed",
                     "image_list_object", "image_list_invalid_item"):
            with self.subTest(mode=mode):
                result, calls = self.cleanup(mode)
                self.assertEqual(20, result.returncode, result.stderr)
                self.assertNotIn("CLEANUP_CONFIRMED", result.stdout)
                self.assertNotIn("snap rm", calls)

    def test_ambiguous_source_scope_does_not_query_a_different_pool(self):
        for image in ("image", "pool/namespace/extra/image", "/image", "pool/", "pool/image@cp"):
            with self.subTest(image=image):
                result, calls = self.cleanup("image_missing", image)
                self.assertEqual(20, result.returncode, result.stderr)
                self.assertNotIn("CLEANUP_CONFIRMED", result.stdout)
                self.assertNotIn("ls --pool", calls)

    def test_query_or_removal_failure_never_reports_completed_cleanup(self):
        for mode in ("list_failure", "malformed", "remove_failure", "still_present", "child"):
            with self.subTest(mode=mode):
                result, calls = self.cleanup(mode)
                self.assertEqual(20, result.returncode, result.stderr)
                self.assertNotIn("CLEANUP_CONFIRMED", result.stdout)
                if mode in ("list_failure", "malformed", "child"):
                    self.assertNotIn("snap rm", calls)


if __name__ == "__main__":
    unittest.main()
