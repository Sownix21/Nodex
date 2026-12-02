"""Exercise the signed release through its normal UI against the runner's disposable OpenSSH host."""
import os
import re
import shlex
import subprocess
import time
import xml.etree.ElementTree as ET
from pathlib import Path

PACKAGE = "com.sonix21.nodex"


def adb(*args):
    return subprocess.check_output(["adb", *args], text=True, timeout=120 if args[0] == "install" else 30)


def shell(*args):
    return adb("shell", shlex.join(args))


def hierarchy():
    raw = adb("exec-out", "uiautomator", "dump", "/dev/tty")
    start = raw.find("<?xml")
    end = raw.find("</hierarchy>")
    if start < 0 or end < 0:
        raise ET.ParseError("Android has not produced a view hierarchy yet")
    return ET.fromstring(raw[start:end + len("</hierarchy>")])


def open_workspace():
    shell("wm", "dismiss-keyguard")
    activity = PACKAGE + "/.MainActivity"
    shell("am", "start", "-W", "-n", activity)
    deadline = time.monotonic() + 90
    recovered = False
    while time.monotonic() < deadline:
        try:
            root = hierarchy()
        except (ET.ParseError, subprocess.SubprocessError):
            time.sleep(1)
            continue
        nodes = list(root.iter("node"))
        if any(n.get("package") == PACKAGE and n.get("text") == "Add host" for n in nodes):
            return
        # Only recover the launcher's system dialog. A Nodex crash must fail the test.
        launcher_anr = any(n.get("package") == "android" and
                           n.get("text", "").replace("’", "'") == "Pixel Launcher isn't responding"
                           for n in nodes)
        close = next((n for n in nodes if n.get("resource-id") == "android:id/aerr_close"), None)
        if launcher_anr and close is not None and not recovered:
            x1, y1, x2, y2 = map(int, re.findall(r"\d+", close.get("bounds")))
            shell("input", "tap", str((x1+x2)//2), str((y1+y2)//2))
            shell("am", "start", "-W", "-n", activity)
            recovered = True
        time.sleep(1)
    raise AssertionError("Nodex did not reach the fleet screen during emulator startup")


def find(label=None, resource=None, class_name=None, enabled=None, contains=None, timeout=35):
    deadline = time.monotonic() + timeout
    while time.monotonic() < deadline:
        try:
            root = hierarchy()
            for node in root.iter("node"):
                a = node.attrib
                if enabled is not None and a.get("enabled") != str(enabled).lower():
                    continue
                if contains and contains not in (a["text"]+" "+a["content-desc"]):
                    continue
                if label and label not in (a["text"], a["content-desc"]):
                    continue
                if resource and a["resource-id"] != resource:
                    continue
                if class_name and a["class"] != class_name:
                    continue
                bounds = list(map(int, re.findall(r"\d+", a["bounds"])))
                if len(bounds) == 4 and bounds[2] > bounds[0] and bounds[3] > bounds[1]:
                    return bounds
        except (ET.ParseError, subprocess.SubprocessError):
            pass
        time.sleep(.4)
    if 'root' in locals():
        print("Visible labels:", [node.get("text") or node.get("content-desc") for node in root.iter("node") if node.get("text") or node.get("content-desc")],flush=True)
    raise AssertionError(f"Missing UI element: {label or resource or class_name}")


def tap(**query):
    x1, y1, x2, y2 = find(**query)
    shell("input", "tap", str((x1 + x2) // 2), str((y1 + y2) // 2))


def text(value):
    shell("input", "text", value.replace(" ", "%s"))


def hide_keyboard():
    if "mInputShown=true" in shell("dumpsys", "input_method"):
        shell("input", "keyevent", "KEYCODE_BACK")
        time.sleep(.4)


def section(label):
    tap(label="Server sections")
    tap(label=label)


def capture(name):
    dest = Path("workspace-previews") / name
    dest.mkdir(parents=True,exist_ok=True)
    # Capture the disposable emulator's actual display, including secure windows.
    adb("emu", "screenrecord", "screenshot", str(dest.resolve()))


def edit(field, value, replace=False):
    tap(resource=field)
    def current():
        for _ in range(5):
            try:
                for node in hierarchy().iter("node"):
                    if node.get("resource-id") == field and node.get("focused") == "true":
                        return node.get("text", "")
            except (ET.ParseError, subprocess.SubprocessError):
                pass
            time.sleep(.25)
        return None

    existing = current()
    assert existing is not None, f"{field} did not receive focus"
    if replace and existing:
        shell("input", "keyevent", "KEYCODE_MOVE_END", *(["KEYCODE_DEL"] * len(existing)))
    # Android's input tool synthesizes hardware key events. Give the IME time to
    # commit each chunk, and verify the resulting field before submitting a profile.
    for i in range(0, len(value), 2):
        text(value[i:i+2])
        time.sleep(.06)
    actual = current()
    if field == "password":
        assert actual is not None and len(actual) == len(value), "Password input length differs"
    else:
        assert actual == value, f"{field} input differs"
    hide_keyboard()


def terminal_command(command):
    x1, y1, x2, y2 = find(label="SSH terminal")
    shell("input", "tap", str((x1 + x2) // 2), str(y1 + min(35, (y2-y1)//2)))
    time.sleep(.7)
    text(command)
    shell("input", "keyevent", "KEYCODE_ENTER")
    time.sleep(.5)


def proof(name):
    marker = Path(os.environ["SMOKE_PROOFS"]) / name
    for _ in range(40):
        if marker.is_file():
            print("Verified",name,flush=True)
            return
        time.sleep(.5)
    raise AssertionError("SSH shell did not create "+name)


def main():
    adb("install", "-r", "dist/Nodex-android.apk")
    shell("settings","put","secure","show_ime_with_hard_keyboard","1")
    open_workspace()
    capture("fleet")
    tap(label="Add host")
    find(resource="display_name")
    capture("add-host")
    tap(label="Private key")
    find(label="Choose private key")
    tap(label="Password")
    edit("display_name", "Release QA")
    edit("hostname", "10.0.2.2")
    edit("port", "2222", replace=True)
    edit("username", "nodexqa")
    edit("password", os.environ["SMOKE_PASSWORD"])
    tap(label="Save host")
    tap(label="Release QA")
    find(label="Verify host key")
    ui = ET.tostring(hierarchy(), encoding="unicode")
    assert any(key in ui for key in os.environ["SMOKE_FINGERPRINTS"].split()), "Unexpected SSH host fingerprint"
    tap(label="Verified · connect")
    find(label="Online")
    capture("overview")
    section("Terminal")
    # Wait until the PTY is attached; the key row becomes enabled.
    find(label="Esc",enabled=True)
    terminal_command("uname -s")
    find(label="SSH terminal",contains="Linux")
    capture("terminal")
    path = os.environ["SMOKE_PROOFS"]
    terminal_command("cd "+path)
    terminal_command("touch first")
    proof("first")
    hide_keyboard()
    section("Files")
    find(label="readme.txt")
    # Files and Terminal are neighboring pages. Exercise the same horizontal swipe
    # a phone user makes, then verify the existing shell's working directory.
    root = next(hierarchy().iter("node"))
    x1, y1, x2, y2 = map(int, re.findall(r"\d+", root.get("bounds")))
    w = x2 - x1
    y = str(y1 + (y2-y1) * 2 // 3)
    shell("input", "swipe", str(x1 + w * 4 // 5), y, str(x1 + w // 5), y, "270")
    find(label="SSH terminal", contains="Linux")
    terminal_command("touch retained")
    proof("retained")
    hide_keyboard()
    section("Processes")
    find(label="Filter processes")
    find(contains="up to 100 per query")
    capture("processes")
    section("Security")
    find(label="Security score", timeout=55)
    tap(label="Root SSH login")
    find(label="Copy inspection command")
    capture("security")
    section("History")
    find(label="Resource history", timeout=100)
    capture("history")
    section("Network")
    find(label="Interfaces")
    section("Storage")
    find(label="Mounted filesystems")
    find(label="Root")
    capture("storage")
    section("Terminal")
    subprocess.run(["sudo", "pkill", "-KILL", "-u", "nodexqa"], check=True)
    deadline = time.monotonic()+65
    while subprocess.run(["pgrep","-u","nodexqa","-x","bash"], stdout=subprocess.DEVNULL).returncode:
        if time.monotonic() >= deadline:
            raise AssertionError("SSH shell did not reconnect")
        time.sleep(.5)
    find(label="SSH terminal",contains="nodexqa@", timeout=30)
    terminal_command("touch "+path+"/reconnected")
    proof("reconnected")
    print("Passed SSH, visible output, terminal input, retained shell, SFTP, processes and transport recovery",flush=True)


if __name__ == "__main__":
    try:
        main()
    except Exception:
        shell("uiautomator","dump","/sdcard/window.xml")
        root=ET.fromstring(adb("exec-out","cat","/sdcard/window.xml"))
        print("Screen at failure:", [(n.get("class"),n.get("text") or n.get("content-desc")) for n in root.iter("node") if n.get("text") or n.get("content-desc")],flush=True)
        logs = adb("logcat", "-d", "-s", "AndroidRuntime:E", "chromium:E")
        print(logs[-6000:])
        raise
