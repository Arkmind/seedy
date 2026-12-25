#!/usr/bin/env python3
"""Records which of the Android app's code runs at launch and in everyday use (its "baseline profile").

Android compiles what the profile lists when it installs the app; without it a fresh install or an update runs
interpreted, several times slower, until the device's idle maintenance. Record it again now and then: after large
changes to the app's screens, or a Compose update.

    make android-profile                                   # both, one after the other
    python3 scripts/android-profile.py SERIAL [--add]      # one emulator; --add keeps what's recorded already

Each emulator (Android 13 or later; one TV, one phone) must be signed in to a server with a library, the app installed
with the debug key: this builds the release without minifying (-PprofileBuild), installs it over, walks through the app
and writes android/app/src/main/baselineProfiles/{baseline,startup}-prof.txt. R8 renames the rules for the real build.
"""
import os
import re
import subprocess
import sys
import time
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
ANDROID = ROOT / "android"
OUT = ANDROID / "app/src/main/baselineProfiles"
PKG = "io.github.arkmind.seedy"
SDK = Path(os.environ.get("ANDROID_HOME") or re.search(r"sdk\.dir=(.*)", (ANDROID / "local.properties").read_text()).group(1).strip())
ADB = str(SDK / "platform-tools/adb")
UP, DOWN, LEFT, RIGHT, OK, BACK, HOME = 19, 20, 21, 22, 23, 4, 3


def adb(serial: str, *args: str) -> str:
    return subprocess.run([ADB, "-s", serial, *args], capture_output=True, text=True, check=False).stdout


class Device:
    def __init__(self, serial: str):
        self.serial = serial
        self.tv = "android.software.leanback" in self.sh("pm list features")
        size = re.search(r"(\d+)x(\d+)", self.sh("wm size"))
        self.w, self.h = int(size.group(1)), int(size.group(2))

    def sh(self, command: str) -> str:
        return adb(self.serial, "shell", command)

    def keys(self, *codes: int, wait: float = 0.6, delay: int = 200) -> None:
        self.sh(f"input keyevent --delay {delay} {' '.join(map(str, codes))}")
        time.sleep(wait)

    def tap(self, x: float, y: float, wait: float = 1.5) -> None:
        self.sh(f"input tap {int(self.w * x)} {int(self.h * y)}")
        time.sleep(wait)

    def swipe(self, y1: float, y2: float, x1: float = 0.5, x2: float = 0.5, wait: float = 0.7) -> None:
        self.sh(f"input swipe {int(self.w * x1)} {int(self.h * y1)} {int(self.w * x2)} {int(self.h * y2)} 180")
        time.sleep(wait)

    def launch(self, wait: float = 5) -> None:
        self.sh(f"am force-stop {PKG}")
        self.sh(f"am start -W -n {PKG}/.MainActivity")
        time.sleep(wait)

    def rules(self) -> set[str]:
        """What has run since the last reset, as profile rules."""
        self.sh(f"am broadcast -a androidx.profileinstaller.action.SAVE_PROFILE {PKG}/androidx.profileinstaller.ProfileInstallReceiver")
        time.sleep(1.5)
        self.sh(f"pm dump-profiles --dump-classes-and-methods {PKG}")
        text = self.sh(f"cat /data/misc/profman/{PKG}-primary.prof.txt")
        return {line for line in text.splitlines() if re.match(r"^[HSP]*L", line)}


def build() -> Path:
    env = {**os.environ}
    subprocess.run(["./gradlew", "-q", ":app:assembleRelease", "-PprofileBuild", "-PappVersion=99.0.0"], cwd=ANDROID, env=env, check=True)
    tools = sorted((SDK / "build-tools").iterdir())[-1]
    apk = ANDROID / "app/build/outputs/apk/release/app-release-unsigned.apk"
    signed = ANDROID / "app/build/outputs/apk/profile.apk"
    subprocess.run(
        [tools / "apksigner", "sign", "--ks", Path.home() / ".android/debug.keystore", "--ks-pass", "pass:android", "--out", signed, apk], check=True,
    )
    return signed


def tv_walk(d: Device) -> None:
    """Home's rows, a movie's or show's page and back, each place of the rail, Settings, then a few seconds of a video."""
    d.keys(*[RIGHT] * 6, *[LEFT] * 5)
    d.keys(*[DOWN] * 6, wait=1)
    d.keys(OK, wait=3)
    d.keys(DOWN, DOWN, DOWN, UP, UP, UP)
    d.keys(BACK, wait=1.5)
    for place in range(6):
        # From the rail's Home up to Search, then down through the others.
        d.launch(3.5)
        d.keys(LEFT)
        d.keys(*([UP] if place == 0 else [DOWN] * place))
        d.keys(OK, wait=2.5)
        d.keys(DOWN, DOWN, RIGHT, RIGHT, DOWN, DOWN, DOWN, LEFT, UP)
    d.launch(3.5)
    d.keys(LEFT)
    d.keys(*[DOWN] * 9)
    d.keys(OK, wait=2)
    d.keys(*[DOWN] * 6, delay=500)
    d.launch(3.5)
    d.keys(OK, wait=3)
    d.keys(OK, wait=7)
    d.keys(OK, RIGHT, DOWN, UP, wait=2, delay=500)
    d.keys(BACK, BACK, BACK, wait=2, delay=700)


def phone_walk(d: Device) -> None:
    """Home, a title's page and back, each tab, a library, search, then a few seconds of a video."""
    for _ in range(3):
        d.swipe(0.8, 0.3)
    d.swipe(0.5, 0.5, 0.9, 0.2)
    d.tap(0.3, 0.5, wait=3)
    d.swipe(0.8, 0.3)
    d.swipe(0.3, 0.8)
    d.keys(BACK, wait=1.5)
    for tab in range(1, 4):
        d.tap((tab + 0.5) / 4, 0.95, wait=2)
        d.swipe(0.8, 0.3)
        d.tap(0.3, 0.4, wait=2.5)
        d.swipe(0.8, 0.3)
        d.swipe(0.8, 0.3)
        d.launch(3.5)
    d.tap(0.3, 0.55, wait=3)
    d.tap(0.3, 0.55, wait=6)


def record(serial: str, apk: Path) -> tuple[set[str], set[str]]:
    d = Device(serial)
    adb(serial, "install", "-r", "-d", "--no-incremental", str(apk))
    d.sh(f"cmd package compile --reset {PKG}")
    for _ in range(3):
        d.launch(5)
    startup = d.rules()
    (tv_walk if d.tv else phone_walk)(d)
    everything = d.rules() | startup
    print(f"{serial} ({'TV' if d.tv else 'phone'}): {len(startup)} rules at launch, {len(everything)} in all")
    return startup, everything


def write(name: str, rules: set[str], add: bool) -> None:
    path = OUT / name
    if add and path.exists():
        rules = rules | set(path.read_text().splitlines())
    # One rule per class or method, with every flag it was seen with.
    flags: dict[str, set[str]] = {}
    for rule in rules:
        at = rule.index("L")
        flags.setdefault(rule[at:], set()).update(rule[:at])
    OUT.mkdir(parents=True, exist_ok=True)
    path.write_text("".join(f"{''.join(f for f in 'HSP' if f in seen)}{rule}\n" for rule, seen in sorted(flags.items())))
    print(f"{path.relative_to(ROOT)}: {len(flags)} rules, {path.stat().st_size // 1024} KB")


def main() -> None:
    serials = [a for a in sys.argv[1:] if not a.startswith("--")] or re.findall(r"^(\S+)\tdevice$", subprocess.run([ADB, "devices"], capture_output=True, text=True).stdout, re.M)
    if not serials:
        sys.exit("No emulator is running.")
    add = "--add" in sys.argv
    apk = build()
    for serial in serials:
        startup, everything = record(serial, apk)
        write("startup-prof.txt", startup, add)
        write("baseline-prof.txt", everything, add)
        add = True


if __name__ == "__main__":
    main()
