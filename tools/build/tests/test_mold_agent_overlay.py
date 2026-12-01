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

import hashlib
import importlib.util
from pathlib import Path
import tempfile
import unittest
import zipfile


script = Path(__file__).resolve().parents[1] / "deploy-mold-agent-overlay.py"
spec = importlib.util.spec_from_file_location("deploy_mold_agent_overlay", script)
overlay = importlib.util.module_from_spec(spec)
spec.loader.exec_module(overlay)


class AgentOverlayTest(unittest.TestCase):
    def setUp(self):
        directory = tempfile.TemporaryDirectory()
        self.addCleanup(directory.cleanup)
        self.root = Path(directory.name)
        self.base = self.jar("base.jar", {"changed": b"old", "retained": b"keep"})
        self.manifest = {"entries": {"changed": hashlib.sha256(b"new").hexdigest()}}

    def jar(self, name, entries):
        file = self.root / name
        with zipfile.ZipFile(file, "w") as archive:
            for entry, content in entries.items():
                archive.writestr(entry, content)
        return file

    def test_valid_overlay(self):
        candidate = self.jar("candidate.jar", {"changed": b"new", "retained": b"keep"})
        overlay.verify_candidate(self.base, candidate, self.manifest)

    def test_undeclared_change_is_rejected(self):
        candidate = self.jar("candidate.jar", {"changed": b"new", "retained": b"other"})
        with self.assertRaisesRegex(RuntimeError, "Unexpected JAR change retained"):
            overlay.verify_candidate(self.base, candidate, self.manifest)

    def test_undeclared_removal_is_rejected(self):
        candidate = self.jar("candidate.jar", {"changed": b"new"})
        with self.assertRaisesRegex(RuntimeError, "Unexpected additions or removals"):
            overlay.verify_candidate(self.base, candidate, self.manifest)

    def test_declared_change_is_checked(self):
        candidate = self.jar("candidate.jar", {"changed": b"wrong", "retained": b"keep"})
        with self.assertRaisesRegex(RuntimeError, "Changed JAR entry mismatch"):
            overlay.verify_candidate(self.base, candidate, self.manifest)


if __name__ == "__main__":
    unittest.main()
