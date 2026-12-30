"""Native UI helpers for a disposable emulator and the QA application only."""
import json
import re
import subprocess
import sys
import time
from pathlib import Path
from xml.etree import ElementTree as ET

PKG = "com.z2846852.mytodo.qa"
COMPONENT = PKG + "/com.z2846852.mysoul.MainActivity"
SERIAL = "emulator-5554"
OUT = Path(sys.argv[1]) if len(sys.argv)>1 else Path("ui-evidence")


def adb(*args, **kw):
    return subprocess.run(["adb", "-s", SERIAL, *map(str, args)], check=True,
                          capture_output=True, timeout=kw.pop("timeout", 30), **kw).stdout


def verify_device():
    OUT.mkdir(parents=True, exist_ok=True)
    assert adb("shell", "getprop", "ro.kernel.qemu").strip() == b"1", "Emulator required"
    assert b"package:" in adb("shell", "pm", "path", PKG), "QA application missing"
    # CI also uses a one-off signing certificate. Do not operate on an everyday emulator.
    name = adb("emu", "avd", "name").decode().splitlines()[0].strip()
    assert name == "todo-actions", "Use the isolated todo-actions test AVD, never a personal one"


def launch():
    adb("shell", "am", "start", "-W", "-n", COMPONENT)


def back():
    adb("shell", "input", "keyevent", "4")
    time.sleep(.3)


def stop():
    adb("shell", "am", "force-stop", PKG)


def dump():
    # Android may briefly return an idle-state error while an IME/permission animates.
    for attempt in range(3):
        try:
            adb("shell", "uiautomator", "dump", "/sdcard/mytodo-smoke.xml")
            raw = adb("exec-out", "cat", "/sdcard/mytodo-smoke.xml")
            return list(ET.fromstring(raw).iter("node"))
        except (subprocess.SubprocessError, ET.ParseError):
            if attempt == 2:
                raise
            time.sleep(.3)


def bounds(node):
    return tuple(map(int, re.findall(r"-?\d+", node.get("bounds", ""))))


def find(nodes, words, attr=None, prefix=False, contains=False, *, enabled_only=False):
    """Presence includes disabled controls; only interactions require an enabled match."""
    if isinstance(words, str):
        words = [words]
    for word in words:
        for node in nodes:
            if enabled_only and node.get("enabled") == "false":
                continue
            attrs = [attr] if attr else ["text", "content-desc"]
            for a in attrs:
                v = node.get(a, "")
                if v == word or (prefix and v.startswith(word)) or (contains and word in v):
                    return node
    return None


def seek(words, attr=None, prefix=False, contains=False, scroll=False, *, enabled_only=False):
    direction = 1
    visited = set()
    for attempt in range(13 if scroll else 5):
        nodes = dump()
        node = find(nodes, words, attr, prefix, contains, enabled_only=enabled_only)
        if node is not None:
            return node
        if scroll and attempt:
            containers = [b for n in nodes if n.get("scrollable") == "true"
                          if len(b := bounds(n)) == 4 and b[3]-b[1] > 130]
            if containers:
                signature = tuple((n.get("text"), n.get("content-desc"), n.get("bounds"))
                                  for n in nodes if n.get("text") or n.get("content-desc"))
                if (signature, direction) in visited:
                    if direction < 0:
                        break
                    direction = -1
                visited.add((signature, direction))
                l,t,r,b = max(containers, key=lambda a: (a[3]-a[1])*(a[2]-a[0]))
                x = (l+r)//2
                near, far = t+(b-t)//5, t+(b-t)*4//5
                a,z = (far, near) if direction>0 else (near, far)
                adb("shell","input","swipe", x, a, x, z, 360)
        time.sleep(.25)
    raise AssertionError(f"Missing control {words!r}; visible: " +
                         " | ".join(n.get("text") or n.get("content-desc") or ""
                                    for n in nodes if n.get("text") or n.get("content-desc"))[:1200])


def tap_node(node):
    x1, y1, x2, y2 = bounds(node)
    assert x2 > x1 and y2 > y1, node.attrib
    adb("shell", "input", "tap", (x1+x2)//2, (y1+y2)//2)
    time.sleep(.25)


def tap(words, attr=None, prefix=False, contains=False, scroll=False):
    tap_node(seek(words, attr, prefix, contains, scroll, enabled_only=True))


def screenshot(name):
    image = adb("exec-out", "screencap", "-p")
    assert image.startswith(b"\x89PNG\r\n\x1a\n"), "screencap did not produce PNG"
    (OUT / (name+".png")).write_bytes(image)


def fail_artifact(name):
    try:
        screenshot(name)
        dump()
        (OUT/(name+".xml")).write_bytes(adb("exec-out","cat","/sdcard/mytodo-smoke.xml"))
    except Exception as exc:
        print(f"Could not collect all failure evidence: {exc}", file=sys.stderr)


def enter(page):
    """Tap the native bottom item or the documented toolbox shortcut."""
    labels = {"home": "首页", "txt":"TXT", "backup":"备份","tools":"工具箱"}
    # A visible page caption may match a navigation label. Use the actual
    # accessible navigation control instead (not an unrelated matching title).
    tap(labels[page], "content-desc")


def environment_summary():
    return {"api":adb("shell","getprop","ro.build.version.sdk").decode().strip(),
            "size":adb("shell","wm","size").decode().strip(),
            "density":adb("shell","wm","density").decode().strip(),
            "fontScale":adb("shell","settings","get","system","font_scale").decode().strip()}
