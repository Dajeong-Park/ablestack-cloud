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

"""Backup durability must not wait for, traverse or acknowledge another VM's data."""

import errno
import os
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch

from backup_durability import Durability


class BackupDurabilityTest(unittest.TestCase):
    def setUp(self):
        temporary = tempfile.TemporaryDirectory()
        self.addCleanup(temporary.cleanup)
        self.root = Path(temporary.name).resolve()
        self.point = self.root / "vm" / "current"
        self.point.mkdir(parents=True)
        (self.point / "disk.qcow2").write_bytes(b"backup data")
        (self.point / "checkpoints").mkdir()
        (self.point / "checkpoints" / "current.xml").write_text("checkpoint")
        self.other = self.root / "another-vm"
        self.other.mkdir()
        (self.other / "dirty-disk").write_text("unrelated VM data")
        self.events = []
        self.helper = Durability("test", self.events.append)

    def flushed(self):
        return [Path(item["path"]) for item in self.events if item["state"] == "COMPLETE"]

    def test_tree_persists_files_before_directory_entries_without_touching_a_sibling_vm(self):
        self.helper.tree(self.point, self.root)
        flushed = self.flushed()
        self.assertEqual(set([self.point / "disk.qcow2", self.point / "checkpoints" / "current.xml",
                              self.point / "checkpoints", self.point, self.point.parent, self.root]), set(flushed))
        self.assertLess(flushed.index(self.point / "checkpoints" / "current.xml"),
                        flushed.index(self.point / "checkpoints"))
        self.assertLess(flushed.index(self.point / "disk.qcow2"), flushed.index(self.point))
        self.assertFalse(any(self.other == item or self.other in item.parents for item in flushed))

    def test_single_file_does_not_flush_other_files_in_its_own_directory(self):
        target = self.point / ".backup.complete"
        target.write_text("complete")
        self.helper.file(target, self.root)
        self.assertEqual([target, self.point, self.point.parent, self.root], self.flushed())

    def test_file_or_directory_symlink_cannot_expand_the_flush_to_another_vm(self):
        for name, target in (("redirect-file", self.other / "dirty-disk"), ("redirect-dir", self.other)):
            link = self.point / name
            link.symlink_to(target)
            with self.subTest(name=name):
                with self.assertRaises((OSError, ValueError)):
                    self.helper.tree(self.point, self.root)
                self.assertNotIn(self.other / "dirty-disk", self.flushed())
            link.unlink()

    def test_special_file_is_rejected_without_blocking_for_a_fifo_reader(self):
        os.mkfifo(self.point / "pipe")
        with self.assertRaises(ValueError):
            self.helper.tree(self.point, self.root)

    def test_fsync_failure_is_reported_and_never_acknowledged_as_complete(self):
        with patch("backup_durability.os.fsync", side_effect=OSError(errno.EIO, "injected I/O failure")):
            with self.assertRaises(OSError):
                self.helper.file(self.point / "disk.qcow2", self.root)
        self.assertFalse(self.flushed())
        self.assertEqual("FAILED", self.events[-1]["state"])
        self.assertEqual(errno.EIO, self.events[-1]["errno"])
        self.assertIn("pid", self.events[-1])
        self.assertIn("operationSeconds", self.events[-1])

    def test_deletion_flushes_only_surviving_ancestor_entries_and_can_be_retried(self):
        missing = self.point / "already-removed" / "backup"
        self.helper.deleted(missing, self.root)
        self.assertEqual([self.point, self.point.parent, self.root], self.flushed())
        self.events.clear()
        self.helper.deleted(missing, self.root)
        self.assertEqual([self.point, self.point.parent, self.root], self.flushed())

    def test_delete_is_not_acknowledged_while_the_target_still_exists(self):
        with self.assertRaises(ValueError):
            self.helper.deleted(self.point, self.root)
        self.assertFalse(self.flushed())

    def test_legacy_delete_retry_can_persist_an_already_removed_vm_directory(self):
        self.helper.deleted(self.root / "removed-vm" / "removed-point")
        self.assertEqual([self.root], self.flushed())

    def test_boundary_and_redirected_target_are_refused(self):
        for target, boundary in ((self.root, self.root), (self.other, self.point), (Path("/"), Path("/"))):
            with self.subTest(target=target, boundary=boundary):
                with self.assertRaises(ValueError):
                    self.helper.tree(target, boundary)
        link = self.root / "redirect"
        link.symlink_to(self.point)
        with self.assertRaises(ValueError):
            self.helper.tree(link, self.root)


if __name__ == "__main__":
    unittest.main()
