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
    if (not re.fullmatch(r"[a-zA-Z0-9][a-zA-Z0-9_.+-]*", machine)
            or "i440fx" not in machine.lower() or "q35" in machine.lower()):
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


def live_history(lines, req):
    # Only the latest uninterrupted cutback -> failed gate -> live job is admissible.
    step = 0
    for line in lines:
        if req["source"] not in line:
            continue
        event = json.loads(line)
        if event.get("vm") != req["source"]:
            continue
        name, ok = event.get("event"), event.get("result") == "ok"
        data = event.get("details") or {}
        if name == "xcolo.live_cutback":
            step = 1 if ok and data.get("generation") == req["previous"] else 0
        elif name == "reprotect.overlay_generation":
            step = 2 if step == 1 and ok and data.get("previous") == req["previous"] else 0
        elif name == "xcolo.live_reprotect" and data.get("reason") == req["failure"]:
            step = 3 if step == 2 and event.get("result") == "fail" else 0
        elif name in ("protect.job.running", "protect.job.done"):
            start = name == "protect.job.running"
            valid = ok and data.get("job_id") == req["generation"] and step == (3 if start else 4)
            step = step + 1 if valid else 0
    return step == 5


def live_graph(nodes, req):
    files = {node.get("file", "") for node in nodes if node.get("drv") in ("file", "host_device", "rbd")}
    root = "/var/lib/ablestack-vm-ftctl/blockcopy/{source}/xcolo/{generation}/".format(**req)
    overlays = {path for path in files if "/xcolo/" in path}
    expected = set()
    for disk, volume in req["disks"].items():
        expected.add(root + req["role"] + "-active-" + disk + ".qcow2")
        if req["role"] == "secondary":
            expected.add(root + "secondary-hidden-" + disk + ".qcow2")
        if not any((path.startswith("/") and os.path.basename(path) == volume) or
                   (path.startswith("json:") and json.loads(path[5:]).get("image") == volume) for path in files):
            return False
    return bool(expected) and expected == overlays


def live_pair(req):
    uuid = req["uuid"]
    if virsh("domuuid", req["vm"]) != uuid:
        raise ValueError("domain")
    def query(cmd, **args):
        return json.loads(virsh("qemu-monitor-command", uuid, json.dumps({"execute": cmd, "arguments": args})))["return"]
    if req["role"] == "primary":
        with open("/var/log/ablestack-vm-ftctl/events.log", encoding="utf-8") as log:
            log.seek(max(0, os.fstat(log.fileno()).st_size - 67108864))
            if log.tell():
                log.readline()
            if not live_history(log, req):
                raise ValueError("history")
        for attempt in range(5):
            result = guest(uuid)
            if result == "responsive":
                break
            if result not in ("checking", "unknown") or attempt == 4:
                raise ValueError("guest")
            time.sleep(0.137)
    if not live_graph(query("query-named-block-nodes", flat=True), req):
        raise ValueError("disks")
    if query("query-block-jobs") or query("query-colo-status").get("mode") != req["role"]:
        raise ValueError("role")
    return dict(verified=req["generation"], role=req["role"])


def planned_power(req):
    # A failed lookup is not proof that either writer is gone.
    name, uuid, action = req["vm"], req["uuid"], req["power"]
    names = virsh("list", "--name").splitlines()
    if name not in names:
        if uuid in virsh("list", "--uuid").splitlines():
            raise ValueError("unexpected domain")
        return dict(verified="off")
    if virsh("domuuid", name) != uuid:
        raise ValueError("identity")
    if action == "check":
        return dict(verified="on")
    if action not in ("shutdown", "force") or virsh("domstate", uuid) != "running":
        raise ValueError("power")
    jobs = json.loads(virsh("qemu-monitor-command", uuid, '{"execute":"query-block-jobs"}'))["return"]
    colo = json.loads(virsh("qemu-monitor-command", uuid, '{"execute":"query-colo-status"}'))["return"]
    if jobs or colo["mode"] != "none":
        raise ValueError("writer still protected")
    if action == "force":
        virsh("destroy", uuid)
    else:
        virsh("shutdown", uuid, "--mode", "acpi")
    return dict(verified="requested")


if __name__ == "__main__":
    request = json.load(sys.stdin)
    try:
        print(json.dumps({"planned_power": planned_power, "live_pair": live_pair, "incident": incident, "inventory": inventory, "compare": compare}[request["op"]](request), separators=(",", ":")))
    except (ValueError, KeyError, AttributeError, ET.ParseError, subprocess.TimeoutExpired, OSError):
        print(json.dumps({"error": "unconfirmed"}))
