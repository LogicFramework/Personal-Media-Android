#!/bin/sh
# Dev helper: list on-screen texts with their centre points (adb uiautomator).
adb shell uiautomator dump /sdcard/u.xml >/dev/null 2>&1
adb shell cat /sdcard/u.xml | python -c "
import sys,re
x=sys.stdin.read()
for m in re.finditer(r'<node[^>]*?text=\"([^\"]*)\"[^>]*?content-desc=\"([^\"]*)\"[^>]*?clickable=\"(\w+)\"[^>]*?bounds=\"\[(\d+),(\d+)\]\[(\d+),(\d+)\]\"',x):
    t,d,c,a,b,e,f=m.groups()
    if t or d: print(f'{(int(a)+int(e))//2},{(int(b)+int(f))//2}  {t or d}  click={c}')
"
