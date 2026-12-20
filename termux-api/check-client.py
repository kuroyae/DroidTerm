"""Exercise the CLI broadcast fallback with a mock am and verify APK contents."""
from pathlib import Path
import os
import socket
import subprocess
import sys
import tempfile
import zipfile

CLIENT = Path(__file__).resolve().parent / "client"
SCRIPTS = CLIENT / "assets/api-bin"
COMPONENT = "com.termux/.api.TermuxApiReceiver"


def mock_am():
    args = sys.argv[1:]
    assert args[0] == "broadcast"
    assert args[args.index("-n") + 1] == COMPONENT
    method = args[args.index("api_method") + 1]
    with socket.socket(socket.AF_UNIX) as out, socket.socket(socket.AF_UNIX) as inp:
        out.connect("\0" + args[args.index("socket_output") + 1])
        inp.connect("\0" + args[args.index("socket_input") + 1])
        out.sendall(method.encode() + b":" + inp.recv(128))


def check_transport():
    with tempfile.TemporaryDirectory() as temp:
        root = Path(temp)
        (root / "bin").mkdir()
        am = root / "bin/am"
        am.write_text(f'#!{sys.executable}\n' + Path(__file__).read_text())
        am.chmod(0o700)
        exe = root / "termux-api"
        subprocess.run([os.environ.get("CC", "cc"), "-pthread", "-U__ANDROID__",
                        f'-DPREFIX="{temp}"', "termux-api.c", "termux-api-broadcast.c",
                        "-o", exe], cwd=CLIENT, check=True)
        for command, method in [("termux-battery-status", "BatteryStatus"), ("termux-clipboard-set", "Clipboard")]:
            script = (SCRIPTS / command).read_text().replace("/data/data/com.termux/files/api/bin/termux-api", str(exe))
            output = subprocess.check_output(["bash", "-c", script], input=b"test", timeout=8)
            assert output == method.encode() + b":test", output


def check_apk(path):
    with zipfile.ZipFile(path) as apk:
        for script in SCRIPTS.iterdir():
            assert apk.read("assets/api-bin/" + script.name) == script.read_bytes()
        for abi in ["arm64-v8a", "armeabi-v7a", "x86", "x86_64"]:
            helper = apk.read("assets/api/" + abi + "/termux-api")
            assert helper.startswith(b"\x7fELF") and COMPONENT.encode() in helper


if __name__ == "__main__":
    if Path(sys.argv[0]).name == "am":
        mock_am()
    else:
        check_transport()
        for apk_path in sys.argv[1:]:
            check_apk(apk_path)
        print("OK")
