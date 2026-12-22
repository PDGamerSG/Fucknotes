#!/usr/bin/env python3
"""Records which code the app runs, so the installer can compile it and the build can put it together.

    ./gradlew :app:assembleBench -PreadableNames
    tools-bench/record_profile.py --serial SERIAL --apk app/build/outputs/apk/bench/app-bench.apk [--seed]

Starts the shelf a few times and writes down what that took, then goes through opening, reading,
writing, erasing, typing and searching. The first list becomes the startup profile, which decides
what lies at the front of the app's code, and both together the baseline profile, which decides
what is compiled before the first start. Without R8, because rules name methods as the source does.
"""
import argparse, re, subprocess, sys, time
from pathlib import Path
from bench import HERE, PKG, Bench, Device

MAIN = HERE.parent / "app/src/main"
SAVE = f"am broadcast --receiver-foreground -a androidx.profileinstaller.action.SAVE_PROFILE {PKG}/androidx.profileinstaller.ProfileInstallReceiver"


def recorded(d):
    """Every rule the runtime has collected since the last reset."""
    time.sleep(2)
    d.sh(SAVE)
    time.sleep(3)
    d.sh(f"cmd package dump-profiles --dump-classes-and-methods {PKG}")
    rules = d.sh(f"cat /data/misc/profman/{PKG}-primary.prof.txt")
    # What the bench build adds is not in the app people install.
    return {r for r in rules.splitlines() if re.match(r"[HSP]*L", r) and "/fucknotes/bench/" not in r}


def merged(*lists):
    """One rule for each method: how it was used in any of the lists.

    The installer compiles only what is marked hot, and three starts are too few to make everything
    a start needs hot, so all of it is marked. What ran once, after the start, is left out."""
    flags = {}
    for rule in set().union(*lists):
        mark, name = re.match(r"([HSP]*)(L.*)", rule).groups()
        flags[name] = flags.get(name, set()) | set(mark) | ({"H"} if "S" in mark else set())
    return sorted("".join(f for f in "HSP" if f in mark) + name for name, mark in flags.items() if mark != {"P"})


def main():
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--serial", required=True)
    ap.add_argument("--apk", required=True)
    ap.add_argument("--seed", action="store_true")
    a = ap.parse_args()
    subprocess.run([sys.executable, HERE / "bench.py", "--serial", a.serial, "--apk", a.apk, "--compile", "verify",
                    "--only", "none", *(["--seed"] if a.seed else [])], check=True)
    d = Device(a.serial)
    d.look()
    d.uid = int(re.search(r"(?:userId|appId)=(\d+)", d.sh(f"dumpsys package {PKG}")).group(1))
    try:
        d.sh(f"cmd package compile --reset {PKG}")
        for _ in range(3):
            d.stop()
            d.start()
            time.sleep(4)
        startup = recorded(d)
        b = Bench(d, dict(start=2, open=1, move=1, write=1))
        b.locate()
        for title in ("Bench 1k", "Bench 5k", "Bench text", "Bench list"):
            b.opening(title)
        b.scrolling()
        b.page("Bench 5k")
        b.tabs("Bench 1k", "Bench 5k")
        b.search()
        b.typing("Bench short text")
        b.eraser("Bench 1k")
        b.pen("Bench 1k")
        everything = recorded(d)
    finally:
        d.put_back()
    (MAIN / "baselineProfiles").mkdir(exist_ok=True)
    (MAIN / "baselineProfiles/startup-prof.txt").write_text("\n".join(merged(startup)) + "\n")
    (MAIN / "baseline-prof.txt").write_text("\n".join(merged(startup, everything)) + "\n")
    print(f"{len(startup)} rules for the start, {len(merged(startup, everything))} in all")


if __name__ == "__main__":
    main()
