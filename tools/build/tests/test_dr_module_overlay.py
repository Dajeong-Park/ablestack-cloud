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

import importlib.util
import contextlib
import io
from pathlib import Path
import tempfile
from types import SimpleNamespace
import unittest
from unittest.mock import patch
import zipfile


def load_overlay():
    file = Path(__file__).resolve().parents[1] / "dr-module-overlay.py"
    spec = importlib.util.spec_from_file_location("dr_module_overlay", file)
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


overlay = load_overlay()


class DrModuleOverlayTest(unittest.TestCase):
    def setUp(self):
        directory = tempfile.TemporaryDirectory()
        self.addCleanup(directory.cleanup)
        self.root = Path(directory.name)

    def test_build_jar_preserves_other_entries_and_orders_additions(self):
        base = self.root / "base.jar"
        candidate = self.root / "candidate.jar"
        patch_file = self.root / "changed.class"
        patch_file.write_bytes(b"candidate")
        with zipfile.ZipFile(base, "w") as archive:
            archive.comment = b"unchanged"
            archive.writestr("resources/manifest", b"manifest")
            archive.writestr("Changed.class", b"before")
            archive.writestr("Other.class", b"other")
        overlay.build_jar(base, candidate, {"Changed.class": patch_file, "New.class": patch_file}, {"New.class"})
        with zipfile.ZipFile(candidate) as archive:
            self.assertEqual(archive.comment, b"unchanged")
            self.assertEqual(archive.namelist(), ["resources/manifest", "Changed.class", "Other.class", "New.class"])
            self.assertEqual(archive.read("Other.class"), b"other")
            self.assertEqual(archive.read("Changed.class"), b"candidate")
            self.assertEqual(archive.read("New.class"), b"candidate")

    def test_space_combines_backup_jars_and_static_on_same_device(self):
        jar = self.root / "base.jar"
        jar.write_bytes(b"1234")
        capacity = overlay.MIB * 5
        with patch.object(overlay.shutil, "disk_usage") as disk_usage:
            disk_usage.return_value.free = capacity
            with self.assertRaisesRegex(RuntimeError, "INSUFFICIENT_SPACE"):
                overlay.check_space(self.root, jar, self.root, {}, {}, overlay.MIB)

    def test_required_bean_must_be_present_and_unique(self):
        contract = {"coordinator": "com.cloud.ftctl.Coordinator"}
        template = '<beans xmlns="http://www.springframework.org/schema/beans">{}</beans>'
        bean = '<bean id="coordinator" class="com.cloud.ftctl.Coordinator"/>'
        self.assertEqual(overlay.context_classes(template.format(bean).encode(), "ftctl.xml", contract),
                         {"com/cloud/ftctl/Coordinator"})
        for content in ("", bean + bean, bean.replace("Coordinator", "Other")):
            with self.assertRaisesRegex(RuntimeError, "MISSING_BEAN"):
                overlay.context_classes(template.format(content).encode(), "ftctl.xml", contract)

    def test_ui_payload_cannot_replace_protected_config(self):
        ui = self.root / "ui"
        ui.mkdir()
        (ui / "index.html").write_text("page")
        (ui / "config.json").write_text("{}")
        webapp = self.root / "webapp"
        webapp.mkdir()
        with self.assertRaisesRegex(RuntimeError, "Unsupported UI entry config.json"):
            overlay.static_payload(self.root, webapp)

    def test_ui_payload_rejects_destination_link_and_input_link(self):
        ui = self.root / "ui"
        ui.mkdir()
        webapp = self.root / "webapp"
        webapp.mkdir()
        (ui / "index.html").write_text("page")
        (webapp / "index.html").symlink_to(self.root / "outside")
        with self.assertRaisesRegex(RuntimeError, "UI destination is a link"):
            overlay.static_payload(self.root, webapp)
        (webapp / "index.html").unlink()
        (ui / "index.html").unlink()
        (ui / "index.html").symlink_to(self.root / "outside")
        with self.assertRaisesRegex(RuntimeError, "UI payload contains a link"):
            overlay.static_payload(self.root, webapp)

    def test_failed_browser_gate_restores_and_verifies_changed_static_and_jar(self):
        webapp = self.root / "webapp"
        (webapp / "WEB-INF").mkdir(parents=True)
        config = self.root / "config.json"
        config.write_text("{}")
        (webapp / "config.json").symlink_to(config)
        index = webapp / "index.html"
        index.write_text("original page")
        jar = self.root / "base.jar"
        with zipfile.ZipFile(jar, "w") as original:
            original.writestr("Changed.class", b"original")
        original_hash = overlay.digest(jar)
        patch_class = self.root / "Changed.class"
        patch_class.write_bytes(b"candidate")
        patch_index = self.root / "index.html"
        patch_index.write_text("candidate page")
        log = self.root / "management.log"
        log.touch()
        stage = self.root / "stage"
        stage.mkdir()
        args = SimpleNamespace(webapp=webapp, stage=stage, jar=jar, log=log, client="test", timeout=30)
        manifest = {"role": "target", "baseline_sha256": original_hash}
        with patch.object(overlay, "command"), patch.object(overlay, "wait_management"), \
                patch.object(overlay, "check_start_log"), patch.object(overlay, "journal_cursor"), \
                patch.object(overlay, "verify_runtime_api"), contextlib.redirect_stdout(io.StringIO()), \
                patch.object(overlay, "read_operator", side_effect=[
                    '{"username": "fixture", "password": "fixture", "domain": "/"}', "FAIL",
                ]):
            with self.assertRaisesRegex(RuntimeError, "Mold UI verification failed"):
                overlay.apply(args, manifest, {"Changed.class": patch_class}, {"index.html": patch_index},
                              overlay.protected_webapp(webapp))
        self.assertEqual(overlay.digest(jar), original_hash)
        self.assertEqual(index.read_text(), "original page")
        self.assertTrue((webapp / "config.json").is_symlink())
        self.assertIn('"state": "ROLLED_BACK"', (stage / "deployment.jsonl").read_text())


if __name__ == "__main__":
    unittest.main()
