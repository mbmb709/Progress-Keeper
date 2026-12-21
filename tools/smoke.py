"""Install the APK, record a day's readings and check earnings after restart."""
import re
import subprocess
import time
import xml.etree.ElementTree as ET

def adb(*args):
    return subprocess.check_output(["adb", *args], text=True)

def shell(*args):
    return adb("shell", *args)

def nodes():
    shell("uiautomator", "dump", "/sdcard/window.xml")
    return ET.fromstring(shell("cat", "/sdcard/window.xml")).findall(".//node")

def tap(node):
    x, y, right, bottom = map(int, re.findall(r"\d+", node.get("bounds")))
    shell("input", "tap", str((x + right) // 2), str((y + bottom) // 2))

def find(label):
    for attempt in range(5):
        visible = nodes()
        print(label, [node.get("text") for node in visible if node.get("text")], flush=True)
        for node in visible:
            if " ".join(node.get("text", "").casefold().split()) == " ".join(label.casefold().split()):
                return node
        if attempt >= 1:
            width,height=map(int,re.findall(r"([0-9]+)x([0-9]+)",shell("wm","size"))[-1])
            shell("input","swipe",str(width//2),str(height*3//4),str(width//2),str(height//3),"450")
        time.sleep(1)
    raise AssertionError(label)

def launch():
    shell("am", "start", "-W", "-n", "ro.panousolar.app/.Main")

adb("install", "-r", "Panou-Solar.apk")
launch()
tap(find("Introdu o zi manual"))
for i, amount in [(1, "10"), (2, "5")]:
    fields = [node for node in nodes() if node.get("class") == "android.widget.EditText"]
    tap(fields[i])
    shell("input", "text", amount)
    if "mInputShown=true" in shell("dumpsys", "input_method"):
        shell("input", "keyevent", "4")
tap(find("Continuă"))
time.sleep(2)
print(shell("run-as", "ro.panousolar.app", "cat", "shared_prefs/solar.xml"), flush=True)
shell("am", "force-stop", "ro.panousolar.app")
launch()
find("15,00 lei  ·  beneficiu estimat")
print("Android 13: dashboard, manual readings, earnings and persistence OK")
