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


"""Validate and reconcile the Mold API trust used by managed Kubernetes add-ons."""

import base64
import configparser
import datetime
import hashlib
import hmac
import http.client
import json
import os
import re
import ssl
import subprocess
import sys
import time
from urllib.parse import quote, urlencode, urlsplit

import yaml


NAMESPACE = "kube-system"
CA_MAP = "mold-api-root-ca"
CA_KEY = "mold-root-ca.crt"
CA_PATH = "/etc/mold-ca"
CA_ENV = "SSL_CERT_DIR"
SYSTEM_CA_DIRS = "/etc/ssl/certs:/etc/pki/tls/certs"
CA_HASH = "mold.ablecloud.io/api-ca-sha256"
CONFIG_HASH = "mold.ablecloud.io/cloud-config-sha256"
CONFIG_SECRET = "cloudstack-secret"
DRIVER = "csi.cloudstack.apache.org"
TARGETS = {
    ("Deployment", "cloud-controller-manager"): "ablestack-kubernetes-provider",
    ("Deployment", "cloudstack-csi-controller"): "ablestack-kubernetes-csi",
    ("DaemonSet", "cloudstack-csi-node"): "ablestack-kubernetes-csi",
}
PEM = re.compile(rb"-----BEGIN CERTIFICATE-----\r?\n[A-Za-z0-9+/=\r\n]+-----END CERTIFICATE-----")


class TrustError(Exception):
    """A diagnostic safe to return without exposing API credentials."""


def kubectl(*args, data=None, timeout=30):
    proc = subprocess.run(
        [os.environ.get("MOLD_KUBECTL", "/opt/bin/kubectl"), "-n", NAMESPACE, *args],
        input=data, capture_output=True, text=True, timeout=timeout,
    )
    if proc.returncode:
        raise TrustError("Kubernetes operation failed: " + " ".join(args[:3]))
    return json.loads(proc.stdout) if args[-2:] == ("-o", "json") and proc.stdout.strip() else None


def digest(data):
    return hashlib.sha256(data).hexdigest()


def validate_bundle(bundle):
    if not bundle:
        return b"", []
    if len(bundle) > 32768 or PEM.sub(b"", bundle).strip():
        raise TrustError("Expected only PEM CA certificates in the Mold API bundle")
    certs = {}
    for pem in PEM.findall(bundle):
        result = subprocess.run(["openssl", "x509", "-noout", "-enddate", "-ext", "basicConstraints"],
                                input=pem + b"\n", capture_output=True, check=False)
        if result.returncode or b"CA:TRUE" not in result.stdout:
            raise TrustError("Invalid or non-CA certificate in the Mold API bundle")
        der = ssl.PEM_cert_to_DER_cert(pem.decode("ascii"))
        expiry = re.search(rb"^notAfter=(.*)$", result.stdout, re.M)
        if not expiry:
            raise TrustError("Mold API CA expiration could not be read")
        canonical = ssl.DER_cert_to_PEM_cert(der).encode("ascii")
        certs[digest(der)] = (canonical, expiry[1].decode("ascii"))
    ordered = [certs[key] for key in sorted(certs)]
    return b"".join(pem for pem, _ in ordered), [date for _, date in ordered]


def endpoint(url):
    parsed = urlsplit(url)
    if (parsed.scheme not in ("http", "https") or not parsed.hostname or parsed.username is not None
            or parsed.query or parsed.fragment or not parsed.path or not parsed.path.endswith("/api")
            or "\\" in url or any(c.isspace() for c in url)):
        raise TrustError("Invalid Mold HTTP/HTTPS API endpoint")
    return parsed


def config():
    data = kubectl("get", "secret", CONFIG_SECRET, "-o", "json")["data"]["cloud-config"]
    raw = base64.b64decode(data, validate=True)
    conf = configparser.ConfigParser(interpolation=None)
    conf.read_string(raw.decode())
    source = conf["Global"]
    if source.getboolean("ssl-no-verify", fallback=False):
        raise TrustError("Mold API TLS verification must be enabled")
    return raw, source


def bundle_from_cluster(api_url):
    if endpoint(api_url).scheme == "http":
        return b""
    ca = kubectl("get", "configmap", CA_MAP, "--ignore-not-found", "-o", "json")
    return ca["data"][CA_KEY].encode() if ca else b""


def signed_probe(api_url, options, bundle):
    target = endpoint(api_url)
    tls = ssl.create_default_context()
    if bundle:
        tls.load_verify_locations(cadata=bundle.decode("ascii"))
    args = {
        "apiKey": options["api-key"], "command": "listZones", "response": "json",
        "signatureversion": "3",
        "expires": (datetime.datetime.now(datetime.timezone.utc) + datetime.timedelta(minutes=5)).strftime("%Y-%m-%dT%H:%M:%SZ"),
    }
    if options.get("project-id"):
        args["projectid"] = options["project-id"]
    query = "&".join(key + "=" + quote(args[key], safe="*").replace("~", "%7E") for key in sorted(args))
    args["signature"] = base64.b64encode(hmac.digest(options["secret-key"].encode(), query.lower().encode(), "sha256")).decode()
    connection = (http.client.HTTPSConnection(target.hostname, target.port, context=tls, timeout=10)
                  if target.scheme == "https" else http.client.HTTPConnection(target.hostname, target.port, timeout=10))
    expires = ""
    try:
        connection.connect()
        if target.scheme == "https":
            expires = connection.sock.getpeercert()["notAfter"]
        connection.request("POST", target.path, urlencode(args), {"Content-Type": "application/x-www-form-urlencoded"})
        reply = connection.getresponse()
        if 300 <= reply.status < 400:
            raise TrustError("Mold API redirected the signed request")
        if reply.status in (401, 403):
            raise TrustError("Mold API rejected the cluster credentials or permissions")
        if reply.status != 200 or "listzonesresponse" not in json.loads(reply.read(1048576)):
            raise TrustError("Mold API did not return a successful read-only response")
    except ssl.SSLCertVerificationError as error:
        if error.verify_code in (62, 64):
            raise TrustError("Mold API TLS hostname or IP SAN does not match") from None
        if error.verify_code == 10:
            raise TrustError("Mold API server certificate or CA chain has expired") from None
        raise TrustError("Mold API TLS CA chain could not be verified") from None
    except (OSError, http.client.HTTPException):
        raise TrustError("Mold API HTTP connection or TLS handshake failed") from None
    finally:
        connection.close()
    return expires


def configure(item, bundle, raw):
    kind, name = item["kind"], item["metadata"]["name"]
    spec = item["spec"]["template"]["spec"]
    matches = [c for c in spec["containers"] if c["name"] == name]
    if (item["metadata"].get("namespace") != NAMESPACE or len(matches) != 1
            or not re.fullmatch(r"ghcr\.io/(?:ablecloud-team|dhslove)/" + TARGETS[kind, name]
                                + r"@sha256:[a-f0-9]{64}", matches[0]["image"])
            or not any(v.get("secret", {}).get("secretName") == CONFIG_SECRET for v in spec.get("volumes", []))):
        raise TrustError("Unexpected managed add-on identity: " + name)
    container = matches[0]
    annotations = item["spec"]["template"].setdefault("metadata", {}).setdefault("annotations", {})
    annotations[CONFIG_HASH] = digest(raw)
    volumes = spec.setdefault("volumes", [])
    mounts = container.setdefault("volumeMounts", [])
    for records, key, expected in (
        (volumes, "name", {"name": CA_MAP, "configMap": {"name": CA_MAP}}),
        (mounts, "mountPath", {"name": CA_MAP, "mountPath": CA_PATH, "readOnly": True}),
    ):
        entry = next((v for v in records if v.get(key) == expected[key]), None)
        if entry and entry != expected:
            # Kubernetes supplies the default file mode when it stores a ConfigMap volume.
            normalized = {**entry, "configMap": {k: v for k, v in entry["configMap"].items()
                                                  if k != "defaultMode" or v != 0o644}} if "configMap" in entry else entry
            if normalized != expected:
                raise TrustError("Mold CA mount conflicts with a managed add-on")
        if bundle and not entry:
            records.append(expected)
        if not bundle and entry:
            records.remove(entry)
    env = container.setdefault("env", [])
    value = next((v for v in env if v["name"] == CA_ENV), None)
    if bundle:
        if value is None:
            value = {"name": CA_ENV, "value": SYSTEM_CA_DIRS}
            env.append(value)
        if "valueFrom" in value:
            raise TrustError("Cannot extend a dynamic SSL_CERT_DIR")
        paths = (value.get("value") or SYSTEM_CA_DIRS).split(":")
        if CA_PATH not in paths:
            value["value"] = ":".join([*paths, CA_PATH])
        annotations[CA_HASH] = digest(bundle)
    else:
        if value and CA_PATH in value.get("value", "").split(":"):
            paths = [v for v in value["value"].split(":") if v != CA_PATH]
            if ":".join(paths) == SYSTEM_CA_DIRS:
                env.remove(value)
            else:
                value["value"] = ":".join(paths)
        annotations.pop(CA_HASH, None)
    return container


def render(source):
    raw, options = config()
    url = options["api-url"]
    bundle, _ = validate_bundle(bundle_from_cluster(url))
    if endpoint(url).scheme == "https":
        signed_probe(url, options, bundle)
    with open(source, encoding="utf-8") as manifest:
        content = list(yaml.safe_load_all(manifest))
    for item in content:
        if item and (item["kind"], item["metadata"]["name"]) in TARGETS:
            configure(item, bundle, raw)
    yaml.safe_dump_all(content, sys.stdout)


def ready_nodes():
    # Check the selected generation on CSINode as well as the DaemonSet rollout.
    deadline = time.monotonic() + 120
    while time.monotonic() < deadline:
        pods = kubectl("get", "pods", "-l", "app.kubernetes.io/name=cloudstack-csi-node", "-o", "json")["items"]
        active = {p["spec"]["nodeName"] for p in pods if not p["metadata"].get("deletionTimestamp")
                  and p["spec"].get("nodeName")}
        nodes = kubectl("get", "csinodes", "-o", "json")["items"]
        registered = {n["metadata"]["name"] for n in nodes
                      if any(d["name"] == DRIVER for d in n["spec"].get("drivers") or [])}
        daemon = kubectl("get", "daemonset", "cloudstack-csi-node", "-o", "json")
        status = daemon["status"]
        desired = status.get("desiredNumberScheduled", 0)
        if desired > 0 and status.get("numberReady") == desired == len(active) and active <= registered:
            return desired
        time.sleep(3)
    raise TrustError("Timed out waiting for all CSI nodes to register")


def reconcile(url, bundle, csi):
    raw, options = config()
    bundle, ca_dates = validate_bundle(bundle)
    expires = signed_probe(url, options, bundle)
    new_raw = re.sub(rb"(?im)^([ \t]*api-url[ \t]*=[ \t]*)[^\r\n]*",
                     lambda m: m[1] + url.encode("ascii"), raw, count=1)
    if not new_raw or url.encode("ascii") not in new_raw:
        raise TrustError("CloudStack Secret API endpoint is missing")
    targets = []
    for (kind, name) in TARGETS:
        if not csi and name.startswith("cloudstack-csi-"):
            continue
        item = kubectl("get", kind.lower(), name, "-o", "json")
        template = item["spec"]["template"]
        before = json.dumps(template, sort_keys=True)
        container = configure(item, bundle, new_raw)
        if before != json.dumps(template, sort_keys=True):
            metadata = template["metadata"]
            patch = {"metadata": {"resourceVersion": item["metadata"]["resourceVersion"]},
                     "spec": {"template": {
                         "metadata": {"annotations": {CONFIG_HASH: metadata["annotations"][CONFIG_HASH],
                                                      CA_HASH: metadata["annotations"].get(CA_HASH)}},
                         "spec": {"volumes": [{"$patch": "replace"}, *template["spec"]["volumes"]],
                                  "containers": [{"name": name,
                                                  "volumeMounts": [{"$patch": "replace"}, *container["volumeMounts"]],
                                                  "env": [{"$patch": "replace"}, *container["env"]]}]},
                     }}}
            targets.append((kind.lower(), name, patch))
    if bundle:
        cm = {"apiVersion": "v1", "kind": "ConfigMap", "metadata": {"name": CA_MAP, "namespace": NAMESPACE},
              "data": {CA_KEY: bundle.decode("ascii")}}
        kubectl("apply", "-f", "-", data=json.dumps(cm))
    if raw != new_raw:
        secret_patch = {"data": {"cloud-config": base64.b64encode(new_raw).decode("ascii")}}
        kubectl("patch", "secret", CONFIG_SECRET, "--type=merge", "--patch-file=/dev/stdin", data=json.dumps(secret_patch))
    for kind, name, patch in targets:
        kubectl("patch", kind, name, "--type=strategic", "--patch-file=/dev/stdin", data=json.dumps(patch))
    # An interrupted operation is still pending even when its templates already have the desired hash.
    for kind, name in TARGETS:
        if csi or not name.startswith("cloudstack-csi-"):
            kubectl("rollout", "status", kind.lower() + "/" + name, "--timeout=150s", timeout=165)
    count = ready_nodes() if csi else 0
    if not bundle:
        kubectl("delete", "configmap", CA_MAP, "--ignore-not-found")
    for date in ca_dates + ([expires] if expires else []):
        if ssl.cert_time_to_seconds(date) - time.time() < 30 * 86400:
            print("MOLD_API_TRUST_WARNING Certificate expiration within 30 days", flush=True)
    print("MOLD_API_TRUST_RESULT " + json.dumps({
        "generation": digest(bundle), "serverNotAfter": expires,
        "caNotAfter": ca_dates, "rollouts": [name for _, name, _ in targets], "registeredCsiNodes": count,
    }, separators=(",", ":")), flush=True)


def main(argv):
    action = argv[1]
    if action == "bundle":
        bundle, _ = validate_bundle(sys.stdin.buffer.read(32769))
        sys.stdout.buffer.write(bundle)
    elif action == "render":
        render(argv[2])
    elif action == "ready":
        _, options = config()
        if endpoint(options["api-url"]).scheme == "https":
            print("MOLD_CSI_NODES_REGISTERED", ready_nodes(), flush=True)
    elif action == "reconcile":
        reconcile(base64.b64decode(argv[2], validate=True).decode("ascii"),
                  base64.b64decode(argv[3], validate=True), argv[4] == "true")
    else:
        raise TrustError("Unsupported Mold API trust operation")


if __name__ == "__main__":
    try:
        main(sys.argv)
    except TrustError as error:
        print("MOLD_API_TRUST_ERROR " + str(error), file=sys.stderr)
        sys.exit(1)
    except (OSError, ValueError, KeyError, configparser.Error, subprocess.SubprocessError, yaml.YAMLError):
        print("MOLD_API_TRUST_ERROR Invalid configuration or timed out operation", file=sys.stderr)
        sys.exit(1)
