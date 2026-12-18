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

import base64
import hashlib
import hmac
import http.server
import importlib.util
import json
import pathlib
import subprocess
import tempfile
from threading import Thread
import unittest
from urllib.parse import parse_qs, quote

SOURCE = pathlib.Path(__file__).resolve().parents[2] / "main/resources/script/mold-api-trust.py"
MODULE = importlib.util.spec_from_file_location("mold_api_trust", SOURCE)
TRUST = importlib.util.module_from_spec(MODULE)
MODULE.loader.exec_module(TRUST)


class MoldApiTrustTests(unittest.TestCase):
    def certificate(self, root, name, ca="TRUE"):
        path = pathlib.Path(root, name + ".pem")
        subprocess.run(["openssl", "req", "-x509", "-newkey", "rsa:2048", "-nodes",
                        "-keyout", str(path.with_suffix(".key")), "-out", str(path), "-days", "1",
                        "-subj", "/CN=" + name, "-addext", "basicConstraints=critical,CA:" + ca],
                       capture_output=True, check=True)
        return path.read_bytes()

    def test_full_bundle_is_canonical_and_private_keys_rejected(self):
        with tempfile.TemporaryDirectory() as root:
            a, b = (self.certificate(root, name) for name in ("old-ca", "new-ca"))
            bundle, dates = TRUST.validate_bundle(a + b + a)
            self.assertEqual(bundle, TRUST.validate_bundle(b + a)[0])
            self.assertEqual(len(dates), 2)
            with self.assertRaises(TRUST.TrustError):
                TRUST.validate_bundle(a + pathlib.Path(root, "new-ca.key").read_bytes())
            with self.assertRaises(TRUST.TrustError):
                TRUST.validate_bundle(self.certificate(root, "not-ca", "FALSE"))

    def test_reconciled_template_keeps_system_roots_and_removes_only_managed_trust(self):
        for (kind, name), repository in TRUST.TARGETS.items():
            with self.subTest(name=name):
                item = {"kind": kind, "metadata": {"name": name, "namespace": "kube-system"},
                        "spec": {"template": {"spec": {
                            "volumes": [{"name": "config", "secret": {"secretName": TRUST.CONFIG_SECRET}}],
                            "containers": [{"name": name, "image": f"ghcr.io/ablecloud-team/{repository}@sha256:" + "0"*64,
                                            "env": [{"name": TRUST.CA_ENV, "value": "/existing/roots"}]}],
                        }}}}
                TRUST.configure(item, b"old-and-new", b"config")
                volume = next(v for v in item["spec"]["template"]["spec"]["volumes"] if v["name"] == TRUST.CA_MAP)
                volume["configMap"]["defaultMode"] = 0o644
                first = json.dumps(item, sort_keys=True)
                TRUST.configure(item, b"old-and-new", b"config")
                self.assertEqual(json.dumps(item, sort_keys=True), first)
                TRUST.configure(item, b"new-only", b"config")
                self.assertIn(TRUST.digest(b"new-only"), json.dumps(item))
                container = TRUST.configure(item, b"", b"config")
                self.assertEqual(container["env"], [{"name": TRUST.CA_ENV, "value": "/existing/roots"}])
                self.assertNotIn(TRUST.CA_PATH, json.dumps(item))

    def test_http_probe_signs_read_only_request_and_refuses_redirect(self):
        observed = []
        class Server(http.server.BaseHTTPRequestHandler):
            def log_message(self, *_args):
                pass

            def do_POST(self):
                params = {key: values[0] for key, values in parse_qs(
                    self.rfile.read(int(self.headers["Content-Length"])).decode()).items()}
                signature = params.pop("signature")
                canonical = "&".join(key + "=" + quote(params[key], safe="*").replace("~", "%7E")
                                     for key in sorted(params)).lower()
                expected = base64.b64encode(hmac.new(b"fixture-secret", canonical.encode(), hashlib.sha256).digest()).decode()
                observed.append((params["command"], params["signatureversion"], signature == expected))
                if self.path == "/redirect/api":
                    self.send_response(302)
                    self.send_header("Location", "/unexpected/api")
                    self.end_headers()
                else:
                    self.send_response(200)
                    self.end_headers()
                    self.wfile.write(b'{"listzonesresponse":{"count":1}}')

        with http.server.ThreadingHTTPServer(("127.0.0.1", 0), Server) as server:
            thread = Thread(target=server.serve_forever, daemon=True)
            thread.start()
            options = {"api-key": "unique-api-key", "secret-key": "fixture-secret"}
            url = f"http://127.0.0.1:{server.server_port}"
            try:
                self.assertEqual(TRUST.signed_probe(url + "/client/api", options, b""), "")
                with self.assertRaisesRegex(TRUST.TrustError, "redirected") as result:
                    TRUST.signed_probe(url + "/redirect/api", options, b"")
                self.assertNotIn("unique-api-key", str(result.exception))
                self.assertNotIn("fixture-secret", str(result.exception))
            finally:
                server.shutdown()
                thread.join()
        self.assertEqual(observed, [("listZones", "3", True), ("listZones", "3", True)])

    def test_bad_urls_are_rejected(self):
        for url in ("file:///client/api", "https://user@host/client/api",
                    "https://host/client/api?redirect=x", "https://host/client/api#fragment"):
            with self.subTest(url=url), self.assertRaises(TRUST.TrustError):
                TRUST.endpoint(url)


if __name__ == "__main__":
    unittest.main()
