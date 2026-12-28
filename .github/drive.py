"""Uses the installed release build the way a person would: scan, block, unblock, open every tool."""
import re
import subprocess
import sys
import time
import xml.etree.ElementTree as ET

APP = "com.melaik.wifiguard"


def adb(*args, **kw):
    return subprocess.run(["adb", *args], capture_output=True, timeout=60, **kw).stdout


def shell(*args):
    return adb("shell", *args).decode(errors="replace")


def nodes():
    """Everything on screen as (text, x, y). Tries again while the screen is moving."""
    for _ in range(6):
        shell("rm", "-f", "/sdcard/ui.xml")
        shell("uiautomator", "dump", "/sdcard/ui.xml")
        xml = adb("exec-out", "cat", "/sdcard/ui.xml")
        if xml.startswith(b"<?xml"):
            found = []
            for n in ET.fromstring(xml).iter("node"):
                text = n.get("text") or n.get("content-desc")
                x1, y1, x2, y2 = map(int, re.findall(r"-?\d+", n.get("bounds", "[0,0][0,0]")))
                field = "EditText" in n.get("class", "")
                if text or field:
                    found.append((re.sub("[\u2066-\u2069]", "", text or ""), (x1 + x2) // 2, (y1 + y2) // 2, field))
            return found
        time.sleep(1)
    return []


def fail(message):
    print("FAILED:", message)
    print("on screen:", [n[0] for n in nodes()])
    picture("failed")
    sys.exit(1)


def wait(pattern, seconds=30, field=False):
    end = time.time() + seconds
    while time.time() < end:
        for n in nodes():
            if n[3] if field else re.search(pattern, n[0]):
                return n
        time.sleep(1)
    fail(f"did not see {pattern}")


def tap(pattern, seconds=30, field=False):
    _, x, y, _ = wait(pattern, seconds, field)
    shell("input", "tap", str(x), str(y))
    time.sleep(1)


def picture(name):
    with open(f"screens/live-{name}.png", "wb") as f:
        f.write(adb("exec-out", "screencap", "-p"))


def scroll():
    shell("input", "swipe", "500", "1900", "500", "500", "300")
    time.sleep(1)


def scroll_to(pattern, seconds=60):
    """Scrolls down until the text shows. The list can still grow after the first scroll."""
    end = time.time() + seconds
    while time.time() < end:
        scroll()
        if any(re.search(pattern, n[0]) for n in nodes()):
            return
    fail(f"did not scroll to {pattern}")


def step(text):
    print("ok:", text, flush=True)


shell("am", "start", "-W", "-n", f"{APP}/.MainActivity")
time.sleep(4)
picture("home")
# The home screen changes every second, so its bottom bar is tapped by position.
size = list(map(int, re.findall(r"\d+", shell("wm", "size"))))[-2:]
shell("input", "tap", str(size[0] // 2), str(size[1] - 200))
time.sleep(1)
picture("scanning")
wait("Scan again", 90)
time.sleep(2)
# Brings the last row out from behind the bottom bar.
shell("input", "swipe", "500", "1500", "500", "1100", "300")
time.sleep(1)
seen = [n[0] for n in nodes()]
print("devices:", [s for s in seen if "10.0.2." in s])
picture("devices")
for ip in ("10.0.2.2", "10.0.2.3", "10.0.2.15"):
    if not any(re.search(re.escape(ip) + r"(\D|$)", s) for s in seen):
        fail(f"{ip} is not in the list")
step("scan lists the devices")


def block_guest():
    shell("input", "swipe", "500", "1500", "500", "1100", "300")
    time.sleep(1)
    guest = next(n for n in nodes() if re.search(r"10\.0\.2\.15(\D|$)", n[0]))
    button = min((n for n in nodes() if n[0] == "Block"), key=lambda n: abs(n[2] - guest[2]))
    shell("input", "tap", str(button[1]), str(button[2]))
    time.sleep(1)


block_guest()
wait("Sign in to your router")
for password, outcome in (("wrong", "did not accept"), ("test-pass", "Unblock")):
    tap("", field=True)
    shell("input", "keyevent", "--longpress", *["67"] * 12)
    shell("input", "text", password)
    shell("input", "keyevent", "66")
    if password == "wrong":
        wait(outcome)
        picture("wrong-password")
        step("a wrong password is explained")
    else:
        wait(outcome, 60)
picture("blocked")
scroll_to("^guest-phone$|^02:00:00:00:00:15$")
picture("blocked-list")
step("one tap blocks after signing in")
tap("^Unblock$")
end = time.time() + 40
while any(n[0] in ("Unblock", "Working…") for n in nodes()):
    if time.time() > end:
        fail("still blocked")
step("unblock")
shell("input", "swipe", "500", "700", "500", "1900", "300")
time.sleep(1)
block_guest()
wait("^Unblock$", 60)
wait("^Blocked · 10.0.2.15$")
step("the second block needs no password")

shell("am", "force-stop", APP)
shell("pm", "grant", APP, "android.permission.ACCESS_FINE_LOCATION")
shell("appops", "set", APP, "GET_USAGE_STATS", "allow")
shell("am", "start", "-W", "-n", f"{APP}/.MainActivity")
time.sleep(4)
picture("home-allowed")
shell("input", "tap", str(size[0] * 5 // 6), str(size[1] - 200))
wait("ready to block")
wait("^Unblock$")
wait("02:00:00:00:00:15")
picture("router")
step("sign-in and block list survive a restart")
shell("input", "tap", str(size[0] // 2), str(size[1] - 200))
wait("Checked with your router", 90)
picture("from-router")
scroll_to("^Not in the router's list · 10.0.2.3")
step("the router's list decides who is connected")
shell("input", "tap", str(size[0] // 6), str(size[1] - 200))
time.sleep(1)
scroll()

for tool, expect in (
    ("Data by app", "30 days"), ("Signal strength", "dBm|–"), ("Speed test", "Start test"),
    ("Security check", "encryption"), ("Channels", "Channel|No networks"), ("Network details", "^AS\\d+$"),
):
    # Home keeps its place when a page is closed.
    tap(f"^{tool}$")
    wait(expect)
    if tool == "Speed test":
        tap("Start test")
        wait("Test again", 60)
        print("speed:", [n[0] for n in nodes()][:8])
    if tool == "Channels":
        time.sleep(4)
    picture(tool.lower().replace(" ", "-"))
    print("tool:", tool, [n[0][:60] for n in nodes()][1:9])
    shell("input", "keyevent", "4")
    time.sleep(1)
step("every tool opens")
shell("input", "tap", str(size[0] // 6), str(size[1] - 200))
for _ in range(3):
    scroll()
wait("Made by MKTaps")
picture("about")
tap("^Privacy policy$")
wait("The short version")
picture("privacy")
shell("input", "keyevent", "4")
wait("Made by MKTaps")
tap("mktaps.com")
time.sleep(3)
# The browser shows its own welcome page first, so the request to open the site is read from the log.
opened = [line for line in shell("logcat", "-d", "-s", "ActivityTaskManager:I").splitlines() if "VIEW" in line]
if not any("https://mktaps.com" in line for line in opened):
    print(opened)
    fail("the website did not open")
step("privacy page and website link")
