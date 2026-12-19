#!/usr/bin/env python3
"""Collect app ART rules after running the Android journeys on a rooted test emulator.
Install the unminified debug APK and run the journeys first. Do not run while a test is active.
"""
from pathlib import Path
import os
import re
import subprocess

root = Path(__file__).resolve().parents[1]
sdk = Path(os.environ.get("ANDROID_HOME", str(Path.home() / "Android/Sdk")))
adb = str(sdk / "platform-tools/adb")
def device(*args):
    return subprocess.run([adb, *args], capture_output=True, text=True, check=True).stdout

apk = device("shell", "pm", "path", "org.rivu.app").strip().removeprefix("package:")
if not apk:
    raise SystemExit("Install Rivu's unminified debug APK and exercise the journeys first.")
# SAVE_PROFILE flushes JIT data if the app is running; an existing saved profile also works.
device("shell", "am", "broadcast", "-a", "androidx.profileinstaller.action.SAVE_PROFILE",
       "-n", "org.rivu.app/androidx.profileinstaller.ProfileInstallReceiver")
profile = device("shell", "/apex/com.android.art/bin/profman", "--dump-classes-and-methods",
                 "--profile-file=/data/misc/profiles/cur/0/org.rivu.app/primary.prof", "--apk=" + apk)
rules = sorted(set(line for line in profile.splitlines() if re.match(r"^[HSP]*Lorg/rivu/app/", line)))
if len(rules) < 100:
    raise SystemExit("Insufficient original app rules. Use an unminified APK on a rooted emulator and run the journeys.")
out = root / "app/src/main/baseline-prof.txt"
out.write_text("\n".join(rules) + "\n")
print(f"Collected {len(rules)} observed app ART rules to {out}")
