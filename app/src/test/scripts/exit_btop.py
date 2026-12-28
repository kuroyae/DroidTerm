"""Android regression test. Requires su and btop. Only scan the test PIDs."""
import fcntl
import os
from pathlib import Path
import pty
import shlex
import struct
import subprocess
import tempfile
import termios
import time

script = Path(__file__).resolve().parents[2] / "main/assets/stop-processes.sh"
prefix = os.environ["PREFIX"]
package = os.environ["TERMUX_APP__PACKAGE_NAME"]


def root(command):
    return subprocess.check_output(["su", "-c", command], text=True).strip()


with tempfile.TemporaryDirectory() as home:
    master, slave = pty.openpty()
    fcntl.ioctl(slave, termios.TIOCSWINSZ, struct.pack("HHHH", 42, 140, 0, 0))
    # Model tsu's env -i, with no TERMUX_APP__* metadata.
    env = f"env -i PREFIX={prefix} HOME={shlex.quote(home)} TERM=xterm-256color LANG=en_US.UTF-8"
    jobs = []
    try:
        for executable in (f"{prefix}/bin/btop", f"{prefix}/bin/btop", "/system/bin/sleep 20"):
            job = subprocess.Popen(["su", "-c", f"exec {env} {executable}"],
                                   stdin=slave, stdout=slave, stderr=slave, start_new_session=True)
            jobs.append(job)
        time.sleep(1)
        btop, other_tab, control = jobs
        assert root(f"readlink /proc/{btop.pid}/exe") == f"{prefix}/bin/btop"
        assert root(f"cat /proc/{btop.pid}/status | grep ^Uid:").split()[1] == "0"
        assert all(job.poll() is None for job in jobs)
        cutoff = int(time.clock_gettime(time.CLOCK_BOOTTIME) * os.sysconf("SC_CLK_TCK"))
        # Never expose live DroidTerm sessions to the test's cleanup.
        glob = "/proc/[0-9]*/environ"
        source = script.read_text()
        assert source.count(glob) == 1
        scoped = source.replace(glob, " ".join(f"/proc/{job.pid}/environ" for job in jobs))
        command = f"/system/bin/sh -s {package} {os.getuid()} {os.getpid()} {cutoff}"
        def cleanup(scope):
            subprocess.run(["/system/bin/su", "-c", f"{command} {scope}"], env={"PATH": "/system/bin"},
                           input=scoped, text=True, check=True, timeout=8)

        cleanup(f"{btop.pid} first-tab")
        btop.wait(timeout=2)
        assert control.poll() is None
        assert other_tab.poll() is None
        cleanup("all")
        other_tab.wait(timeout=2)
        assert control.poll() is None
        print("Tab close stopped only its btop. Exit stopped the other. System sleep survived.")
    finally:
        for job in jobs:
            if job.poll() is None:
                root(f"kill -KILL {job.pid}")
            job.wait()
        os.close(master)
        os.close(slave)
        root(f"chown -R {os.getuid()}:{os.getgid()} {shlex.quote(home)}")
