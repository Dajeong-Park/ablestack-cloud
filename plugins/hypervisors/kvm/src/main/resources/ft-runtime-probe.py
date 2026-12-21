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
import json
import os
import re
import subprocess
import sys
import tempfile
import time
import xml.etree.ElementTree as ET


def virsh(*args):
    run = subprocess.run(["virsh", "-c", "qemu:///system", *args], capture_output=True,
                         text=True, timeout=6 if args[0] == "qemu-agent-command" else 5, env=dict(os.environ, LC_ALL="C"))
    if run.returncode:
        raise ValueError(run.stderr.strip()[:300])
    return run.stdout.strip()


def guest(uuid):
    for attempt in range(2):
        try:
            reply = virsh("qemu-agent-command", uuid, '{"execute":"guest-ping"}', "--timeout", "2")
            return "responsive" if "return" in json.loads(reply) else "unknown"
        except ValueError as error:
            text = str(error).lower()
            if "domain is not running" in text:
                return "checking"
            if "not configured" in text or "not connected" in text:
                return "not_configured"
            # libvirt also reports a guest-sync deadline without the word "timeout".
            sync_timeout = "guest agent didn't respond to synchronization within '2' seconds" in text
            if "state change lock" in text or "cannot acquire" in text:
                return "checking"
            if not sync_timeout and "timed out" not in text and "timeout" not in text:
                return "unknown"
            if attempt:
                return "unresponsive"
            time.sleep(0.137)


def incident(req):
    uuid = req["source_vm_uuid"]
    if virsh("domuuid", req["vm"]) != uuid:
        return {"guest": "unknown"}
    def status():
        def query(cmd):
            return json.loads(virsh("qemu-monitor-command", uuid, json.dumps({"execute": cmd})))["return"]
        if query("query-colo-status").get("mode") != "primary":
            return "unknown"
        return query("query-status")["status"]
    first = status()
    result = guest(uuid) if first in ("running", "colo") else "unknown"
    last = status()
    if last == "guest-panicked":
        return {"guest": "unmeasured", "fault": "guest_panicked"}
    if last not in ("running", "colo") or virsh("domuuid", req["vm"]) != uuid:
        return {"guest": "unknown"}
    return {"guest": result, "fault": "guest_unresponsive" if result == "unresponsive" else "none"}


def cpu_cmd(cmd, xml, machine):
    with tempfile.NamedTemporaryFile(mode="w") as out:
        out.write(xml)
        out.flush()
        return virsh(cmd, out.name, "--virttype", "kvm", "--arch", "x86_64", "--machine", machine,
                     "--error" if cmd.endswith("compare") else "--migratable")


def inventory(req):
    machine = req["machine"]
    if not re.fullmatch(r"pc-i440fx-[0-9.]+", machine):
        raise ValueError("machine")
    caps = ET.fromstring(virsh("domcapabilities", "--machine", machine, "--virttype", "kvm"))
    if caps.findtext("arch") != "x86_64" or caps.findtext("machine") != machine:
        raise ValueError("arch or machine")
    host = caps.find("./cpu/mode[@name='host-model'][@supported='yes']")
    host.tag = "cpu"
    host.attrib.clear()
    models = [m.text for m in caps.findall("./cpu/mode[@name='custom']/model[@usable='yes']")]
    effective = None
    if req.get("running"):
        domain = ET.fromstring(virsh("dumpxml", req["uuid"]))
        if domain.findtext("uuid") != req["uuid"] or domain.find("./os/type").get("machine") != machine:
            raise ValueError("identity")
        effective = domain.find("cpu")
        if effective.get("mode") == "host-passthrough":
            effective = host
        elif effective.get("mode") != "custom":
            raise ValueError("unresolved model")
    xml = ET.tostring(host, encoding="unicode")
    return dict(host=xml, models=models, machine=machine, version=virsh("version"),
                effective=ET.tostring(effective, encoding="unicode") if effective is not None else "")


def compare(req):
    machine = req["machine"]
    baseline = ET.fromstring(cpu_cmd("hypervisor-cpu-baseline", req["hosts"], machine))
    model = req.get("model") or baseline.findtext("model")
    if not model or not re.fullmatch("[a-zA-Z0-9._+-]+", model):
        raise ValueError("model")
    candidate = "<cpu mode='custom' match='exact'><model fallback='forbid'>" + model + \
        "</model><feature policy='require' name='hypervisor'/></cpu>"
    def supported(xml):
        try:
            cpu_cmd("hypervisor-cpu-compare", xml, machine)
            return True
        except ValueError:
            return False
    return dict(model=model, candidate=supported(candidate), compatible=bool(req.get("effective")) and supported(req["effective"]))


if __name__ == "__main__":
    request = json.load(sys.stdin)
    try:
        print(json.dumps({"incident": incident, "inventory": inventory, "compare": compare}[request["op"]](request), separators=(",", ":")))
    except (ValueError, KeyError, AttributeError, ET.ParseError, subprocess.TimeoutExpired, OSError):
        print(json.dumps({"error": "unconfirmed"}))
