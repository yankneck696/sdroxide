"""Drives the app on an emulator against a real SDRoxide whose radio is rig.py.

Usage: smoke.py <apk> <rig log> <picture directory>. Expects SDRoxide's TCI server on this
machine, which the emulator knows as 10.0.2.2.
"""
import re, subprocess, sys, time, xml.etree.ElementTree as ET

apk, rig_log, pictures = sys.argv[1:]
APP = "io.github.yankneck696.sdroxide"


def adb(*a, **k):
    return subprocess.run(["adb", *a], capture_output=True, timeout=120, **k).stdout


def shell(cmd):
    return adb("shell", cmd).decode(errors="replace")


def picture(name):
    open(f"{pictures}/{name}.png", "wb").write(adb("exec-out", "screencap", "-p"))


def screen():
    for _ in range(6):
        shell("uiautomator dump /sdcard/u.xml")
        try:
            return list(ET.fromstring(shell("cat /sdcard/u.xml")).iter("node"))
        except ET.ParseError:
            time.sleep(1)
    return []


def find(text, tries=10):
    for _ in range(tries):
        for n in screen():
            if re.search(text, n.get("text") + "|" + n.get("content-desc") + "|" + n.get("hint", ""), re.I):
                x0, y0, x1, y1 = map(int, re.findall(r"\d+", n.get("bounds")))
                return (x0 + x1) // 2, (y0 + y1) // 2, n
        time.sleep(1)
    picture("missing")
    raise SystemExit(f"never saw {text!r}; on screen: {[n.get('text') for n in screen() if n.get('text')]}")


def tap(text):
    x, y, _ = find(text)
    shell(f"input tap {x} {y}")
    time.sleep(1)


print(adb("install", "-g", apk).decode())
shell("logcat -c")
shell(f"am start -W -n {APP}/.MainActivity")
picture("1-empty")
tap("Add station")
x, y, _ = find("Address, such as")
shell(f"input tap {x} {y}")
shell("input text 10.0.2.2")
tap("^Save|^SAVE")
find("Online")
picture("2-list")
tap("10.0.2.2")
find("Hold to talk")
time.sleep(6)
picture("3-listening")

x, y, _ = find("Tune up")
shell(f"input tap {x} {y}")
time.sleep(2)
print("after one step up:", find("Frequency .*megahertz")[2].get("content-desc"))

x, y, _ = find("Hold to talk")
hold = subprocess.Popen(["adb", "shell", f"input swipe {x} {y} {x} {y} 4000"])
time.sleep(2.5)
picture("4-on-air")
hold.wait()
time.sleep(1.5)
picture("5-after")
rig = open(rig_log).read()
print("rig log:\n" + rig)

tap("Choose a band")
picture("6-bands")
tap("^49 m")
time.sleep(2)
where = find("Frequency .*megahertz")[2].get("content-desc")
print("49 m:", where)
picture("7-shortwave")
tap("Choose a band")
tap("^20 m")
time.sleep(2)
back = find("Frequency .*megahertz")[2].get("content-desc")
print("20 m again:", back)
if "6.05000" not in where or "14.20100" not in back:
    raise SystemExit("FAILED: bands")

shell("input keyevent KEYCODE_HOME")
time.sleep(4)
playing = shell(f"dumpsys audio | grep -A2 -i 'state:started' | head -20")
print("still playing in the background:\n" + playing)
service = shell(f"dumpsys activity services {APP} | grep -E 'isForeground|ServiceRecord'")
print(service)
crash = shell("logcat -d -b crash")
print("crash log:", crash or "(empty)")
ours = [l for l in shell("logcat -d *:W").splitlines() if "sdroxide" in l.lower()]
print("\n".join(ours[-25:]))
unkeyed = re.findall(r"UNKEYED audio=([\d.]+)", rig)
if APP in crash or not unkeyed or float(unkeyed[0]) < 2:
    raise SystemExit("FAILED")
print("PASSED")
