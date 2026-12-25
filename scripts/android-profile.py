#!/usr/bin/env python3
"""Records which of the Android app's code runs at launch and in everyday use (its "baseline profile").

Android compiles what the profile lists when it installs the app; without it a fresh install or an update runs
interpreted, several times slower, until the device's idle maintenance. Record it again now and then: after large
changes to the app's screens, or a Compose update. Every method that ran is written as hot ("H"): the others are listed
in vain, Android only compiles hot ones (dex2oat's ShouldCompileBasedOnProfile).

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
# The TV's screens and what both apps draw with, whole: a page the walk missed would run interpreted on the slowest devices.
OWN = {f"HPLio/github/arkmind/seedy/{module}/**->**(**)**" for module in ("tv", "ui")}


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

    def save(self) -> None:
        """Has the app write down what has run so far: Android forgets it when the app is stopped."""
        self.sh(f"am broadcast -a androidx.profileinstaller.action.SAVE_PROFILE {PKG}/androidx.profileinstaller.ProfileInstallReceiver")
        time.sleep(1.5)

    def launch(self, wait: float = 5) -> None:
        if self.sh(f"pidof {PKG}").strip():
            self.save()
        self.sh(f"am force-stop {PKG}")
        self.sh(f"am start -W -n {PKG}/.MainActivity")
        time.sleep(wait)

    def rules(self) -> set[str]:
        """What has run since the last reset, as profile rules."""
        self.save()
        self.sh(f"pm dump-profiles --dump-classes-and-methods {PKG}")
        text = self.sh(f"cat /data/misc/profman/{PKG}-primary.prof.txt")
        return {line for line in text.splitlines() if re.match(r"^[HSP]*L", line)}


def version(serials: list[str]) -> str:
    """The highest version installed on them, so the build installs over it and a normal one still does afterwards."""
    found = [re.search(r"versionName=(\d+\.\d+\.\d+)", adb(s, "shell", f"dumpsys package {PKG}")) for s in serials]
    return max((m.group(1) for m in found if m), key=lambda v: [int(n) for n in v.split(".")], default="1.0.0")


def build(name: str) -> Path:
    subprocess.run(["./gradlew", "-q", ":app:assembleRelease", "-PprofileBuild", f"-PappVersion={name}"], cwd=ANDROID, check=True)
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
    d.launch(3.5)
    # The hero's (i), then its Play at the end (a 1080 x 2400 screen).
    d.tap(0.89, 0.515, wait=3)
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
    d.tap(0.3, 0.515, wait=8)
    d.tap(0.5, 0.5, wait=1)
    d.keys(BACK, wait=1.5)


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


def pattern(rule: str) -> str:
    """A rule's wildcards (** anything, * within a name, ? one letter) as a regular expression."""
    out = re.escape(rule).replace(r"\*\*", ".*").replace(r"\*", "[^/;]*")
    return out.replace(r"\?", ".")


class Known:
    """Rules in force already (the libraries bring their own): what they cover needn't be recorded."""

    def __init__(self, lines: list[str]):
        self.exact: dict[str, set[str]] = {}
        self.of_class: dict[str, list] = {}
        self.wide: list = []
        for line in lines:
            if "L" not in line or line.startswith("#"):
                continue
            flags, rule = split(line)
            if "*" not in rule and "?" not in rule:
                self.exact.setdefault(rule, set()).update(flags)
                continue
            owner, _, member = rule.partition("->")
            if "*" in owner or "?" in owner:
                self.wide.append((flags, re.compile(pattern(rule) + ("" if member else "(->.*)?"))))
            else:
                self.of_class.setdefault(owner, []).append((flags, re.compile(pattern(member))))

    def covers(self, flags: set[str], rule: str) -> bool:
        owner, _, member = rule.partition("->")
        return (
            (rule in self.exact and flags <= self.exact[rule])
            or any(flags <= f and r.fullmatch(member) for f, r in self.of_class.get(owner, []))
            or any(flags <= f and r.fullmatch(rule) for f, r in self.wide)
        )


def split(line: str) -> tuple[set[str], str]:
    at = line.index("L")
    return set(line[:at]), line[at:]


def write(name: str, lines: set[str], known: Known) -> None:
    """One line per class, one per method used in it (all hot), or one for the whole class from three methods on."""
    classes: dict[str, set[str]] = {}
    methods: dict[str, dict[str, set[str]]] = {}
    for line in lines:
        flags, rule = split(line)
        owner, _, member = rule.partition("->")
        if member:
            flags |= {"H"}
        if known.covers(flags, rule):
            continue
        if member:
            methods.setdefault(owner, {}).setdefault(member, set()).update(flags)
        else:
            classes[rule] = flags
    out = set(classes)
    for owner, used in methods.items():
        if len(used) >= 3 or "**(**)**" in used:
            used = {"**(**)**": set().union(*used.values())}
        out |= {"".join(f for f in "HSP" if f in flags) + owner + "->" + member for member, flags in used.items()}
    OUT.mkdir(parents=True, exist_ok=True)
    path = OUT / name
    path.write_text("".join(f"{line}\n" for line in sorted(out, key=lambda line: line[line.index("L"):])))
    print(f"{path.relative_to(ROOT)}: {len(out)} rules, {path.stat().st_size // 1024} KB")


def recorded(name: str) -> set[str]:
    path = OUT / name
    return set(path.read_text().splitlines()) if path.exists() else set()


def main() -> None:
    serials = [a for a in sys.argv[1:] if not a.startswith("--")] or re.findall(r"^(\S+)\tdevice$", subprocess.run([ADB, "devices"], capture_output=True, text=True).stdout, re.M)
    if not serials:
        sys.exit("No emulator is running.")
    add = "--add" in sys.argv
    apk = build(version(serials))
    # What the libraries bring, as the build merged it (the app's own rules are left out of it).
    libraries = Known(next((ANDROID / "app/build/intermediates/merged_art_profile/release").rglob("*.txt")).read_text().splitlines())
    startup = recorded("startup-prof.txt") if add else set()
    everything = recorded("baseline-prof.txt") if add else set()
    for serial in serials:
        first, all_ = record(serial, apk)
        startup |= first
        everything |= all_
    # At launch it's about which classes sit together in the APK, the libraries' too.
    write("startup-prof.txt", {line[line.index("L"):].partition("->")[0] for line in startup}, Known([]))
    write("baseline-prof.txt", everything | OWN, libraries)


if __name__ == "__main__":
    main()
