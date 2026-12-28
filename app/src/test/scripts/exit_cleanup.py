"""Run on Android with Termux Python. Pass --root to include a temporary su job."""
import os
from pathlib import Path
import signal
import subprocess
import sys
import time
import uuid

script = Path(__file__).resolve().parents[2] / "main/assets/stop-processes.sh"
package = "test." + uuid.uuid4().hex
uid = str(os.getuid())
jobs = []


def spawn(name=package, owner=uid, stubborn=False, root=False, tab="other"):
    env = dict(os.environ, TERMUX_APP__PACKAGE_NAME=name, TERMUX_APP__UID=owner, DROIDTERM_TAB_ID=tab)
    command = ("trap '' TERM; " if stubborn else "") + "echo ready; exec /system/bin/sleep 12"
    job = subprocess.Popen(["su" if root else "/system/bin/sh", "-c", command],
                           env=env, start_new_session=True, stdout=subprocess.PIPE)
    jobs.append(job)
    assert job.stdout.readline() == b"ready\n"
    return job


try:
    normal = spawn()
    detached = spawn(tab="first")
    stubborn = spawn(stubborn=True)
    excluded = spawn()
    unrelated = spawn(name=package + ".other")
    wrong_uid = spawn(owner=uid + "0")
    root = spawn(root=True) if "--root" in sys.argv else None
    time.sleep(0.1)
    cutoff = int(time.clock_gettime(time.CLOCK_BOOTTIME) * os.sysconf("SC_CLK_TCK"))
    new = spawn()
    args = [package, uid, str(excluded.pid), str(cutoff), "all"]
    command = ["/system/bin/sh", "-s", *args]
    if root:
        command = ["su", "-c", " ".join(command)]
    tab_command = ["/system/bin/sh", "-s", *args[:-1], str(normal.pid), "first"]
    subprocess.run(tab_command, input=script.read_bytes(), timeout=8, check=True)
    assert detached.wait(timeout=1) == -signal.SIGTERM
    assert stubborn.poll() is None
    subprocess.run(command, input=script.read_bytes(), timeout=8, check=True)
    assert normal.wait(timeout=1) == -signal.SIGTERM
    assert stubborn.wait(timeout=1) == -signal.SIGKILL
    if root:
        assert root.wait(timeout=1) != 0
    assert all(job.poll() is None for job in (excluded, unrelated, wrong_uid, new))
    print("Exit cleanup passed", "with root" if root else "without root")
finally:
    for job in jobs:
        if job.poll() is None:
            job.kill()
        job.wait()
