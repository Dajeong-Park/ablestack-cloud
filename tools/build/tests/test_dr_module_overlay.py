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
from pathlib import Path
import tempfile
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


if __name__ == "__main__":
    unittest.main()
