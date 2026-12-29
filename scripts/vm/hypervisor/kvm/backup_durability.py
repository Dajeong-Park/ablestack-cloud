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

"""Persist one backup's files and directory entries, never the whole host/filesystem.

Run in the caller's process group so its existing timeout/recovery supervisor
continues to own any blocked I/O. Do not replace this with sync or syncfs: even
sync -f waits for unrelated VM writeback on the same filesystem.
"""

import argparse
from contextlib import contextmanager
from datetime import datetime, timezone
import json
import os
from pathlib import Path
import socket
import stat
import sys
import time


@contextmanager
def descriptor(path, directory=False, parent=None):
    flags = os.O_RDONLY | os.O_NOFOLLOW | os.O_NONBLOCK
    if directory:
        flags |= os.O_DIRECTORY
    fd = os.open(path, flags, dir_fd=parent)
    try:
        info = os.fstat(fd)
        if not (stat.S_ISDIR(info.st_mode) if directory else stat.S_ISREG(info.st_mode)):
            raise ValueError("Durability target has an unexpected file type: " + str(path))
        yield fd
    finally:
        os.close(fd)


class Durability:
    def __init__(self, label="backup", emit=None):
        self.label = label
        self.emit = emit or (lambda value: print(json.dumps(value, sort_keys=True), file=sys.stderr, flush=True))
        self.started = time.monotonic()

    def event(self, state, path, kind, **details):
        self.emit(dict(timestamp=datetime.now(timezone.utc).isoformat(), step="BACKUP_FSYNC", state=state,
                       label=self.label, scope=kind, path=str(path), pid=os.getpid(), parentPid=os.getppid(),
                       host=socket.gethostname(), jobId=os.environ.get("NETBACKUP_JOB_ID", ""),
                       backupId=os.environ.get("BACKUP_ID", ""),
                       elapsedSeconds=round(time.monotonic() - self.started, 3), **details))

    def flush(self, fd, path, kind):
        started = time.monotonic()
        self.event("START", path, kind)
        try:
            os.fsync(fd)
        except OSError as error:
            self.event("FAILED", path, kind, errno=error.errno,
                       operationSeconds=round(time.monotonic() - started, 3))
            raise
        self.event("COMPLETE", path, kind, operationSeconds=round(time.monotonic() - started, 3))

    def tree(self, path, boundary=None):
        path, boundary = checked_paths(path, boundary)
        self.event("OPEN", path, "directory")
        with descriptor(str(path), directory=True) as fd:
            self._tree(fd, path)
        self.parents(path.parent, boundary)

    def _tree(self, fd, path):
        # fd-relative traversal refuses symlinks/special files, including races
        # between enumeration and open. Never follow an entry into another VM.
        for name in sorted(os.listdir(fd)):
            self.event("OPEN", path / name, "entry")
            info = os.stat(name, dir_fd=fd, follow_symlinks=False)
            if stat.S_ISDIR(info.st_mode):
                with descriptor(name, directory=True, parent=fd) as child:
                    if os.fstat(child).st_dev != os.fstat(fd).st_dev:
                        raise ValueError("Backup tree contains another filesystem: " + str(path / name))
                    self._tree(child, path / name)
            else:
                with descriptor(name, parent=fd) as child:
                    self.flush(child, path / name, "file")
        self.flush(fd, path, "directory")

    def file(self, path, boundary=None):
        path, boundary = checked_paths(path, boundary)
        self.event("OPEN", path, "file")
        with descriptor(str(path)) as fd:
            self.flush(fd, path, "file")
        self.parents(path.parent, boundary)

    def deleted(self, path, boundary=None):
        if boundary is None:
            # Legacy cleanup can be retried after its entire per-VM directory
            # has disappeared. Persist that deletion at the nearest surviving
            # parent; callers specifying a mount/provider boundary stay within it.
            boundary = Path(os.path.abspath(path)).parent
            while not os.path.lexists(boundary):
                boundary = boundary.parent
        path, boundary = checked_paths(path, boundary)
        if os.path.lexists(path):
            raise ValueError("Deleted backup path still exists: " + str(path))
        self.parents(path.parent, boundary)

    def parents(self, path, boundary):
        # Idempotent cleanup may have already removed a per-VM parent too.
        # Persist the nearest surviving owned ancestor, never go above boundary.
        while not os.path.lexists(path) and path != boundary:
            path = path.parent
        while True:
            self.event("OPEN", path, "directory")
            with descriptor(str(path), directory=True) as fd:
                self.flush(fd, path, "directory")
            if path == boundary:
                break
            path = path.parent


def checked_paths(value, boundary=None):
    path = Path(os.path.abspath(value))
    boundary = Path(os.path.abspath(boundary)) if boundary is not None else path.parent
    if path == Path("/") or path == boundary or boundary not in path.parents:
        raise ValueError("Backup target must be strictly below its durability boundary")
    if path.resolve() != path or boundary.resolve() != boundary:
        raise ValueError("Backup durability paths cannot redirect through symlinks")
    return path, boundary


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("operation", choices=("tree", "file", "deleted"))
    parser.add_argument("path")
    parser.add_argument("--boundary")
    parser.add_argument("--label", default="backup")
    args = parser.parse_args(argv)
    helper = Durability(args.label)
    try:
        getattr(helper, args.operation)(args.path, args.boundary)
    except (OSError, ValueError) as error:
        helper.event("FAILED", args.path, args.operation, error=str(error))
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
