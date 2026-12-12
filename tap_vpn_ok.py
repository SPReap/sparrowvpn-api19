#!/usr/bin/env python3
"""Reads a uiautomator dump and prints "x y" of what to tap in the system VPN dialog:
the "I trust this application" checkbox (Android 4.x) first, then OK. Prints nothing otherwise."""
import re, sys
import xml.etree.ElementTree as ET

try:
    root = ET.parse(sys.argv[1]).getroot()
except Exception:
    sys.exit(0)
nodes = list(root.iter("node"))
if not any(n.get("package") == "com.android.vpndialogs" for n in nodes):
    sys.exit(0)

def center(n):
    a = list(map(int, re.findall(r"\d+", n.get("bounds", ""))))
    return f"{(a[0] + a[2]) // 2} {(a[1] + a[3]) // 2}" if len(a) == 4 else None

for n in nodes:
    if n.get("class") == "android.widget.CheckBox" and n.get("checked") == "false":
        print(center(n)); sys.exit(0)
for n in nodes:
    if n.get("resource-id") == "android:id/button1" and n.get("enabled") == "true":
        print(center(n)); sys.exit(0)
