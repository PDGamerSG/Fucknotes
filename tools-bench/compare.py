#!/usr/bin/env python3
"""Two builds of the bench app, taken in turns on one device, and whether the difference is real.

    tools-bench/compare.py --serial SERIAL --before old.apk --after new.apk --rounds 3 \
        --only costs,search --dir tools-bench/results/emulator [-- extra bench.py arguments]
    tools-bench/compare.py --dir tools-bench/results/emulator            # only the table again

Each round measures one build and then the other, so whatever else the machine is doing falls on
both. A gain counts as shown only when the worst round after is better than the best round before.
"""
import argparse, json, statistics, subprocess, sys
from pathlib import Path

HERE = Path(__file__).parent
SKIP = ("n", "p25", "p75", "low", "high", "hz", "host_load", "p90_by_round", "battery", "sdk")


def leaves(value, name=""):
    if isinstance(value, bool) or value is None:
        return
    if isinstance(value, (int, float)):
        yield name, value
    elif isinstance(value, list) and value and name.split(".")[-2:-1] == ["work"]:
        yield name, value[0]
    elif isinstance(value, dict):
        for key, inner in value.items():
            if key not in SKIP:
                yield from leaves(inner, f"{name}.{key}" if name else key)


def main():
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--serial")
    ap.add_argument("--before")
    ap.add_argument("--after")
    ap.add_argument("--rounds", type=int, default=3)
    ap.add_argument("--only", default="")
    ap.add_argument("--dir", type=Path, required=True)
    ap.add_argument("extra", nargs="*")
    a = ap.parse_args()
    a.dir.mkdir(parents=True, exist_ok=True)
    if a.serial:
        first = len(list(a.dir.glob("before-*.json")))
        for i in range(first, first + a.rounds):
            for side, apk in (("before", a.before), ("after", a.after)):
                only = ["--only", a.only] if a.only else []
                run = subprocess.run([sys.executable, "-u", HERE / "bench.py", "--serial", a.serial, "--apk", apk, *only,
                                      "--out", a.dir / f"{side}-{i}.json", *a.extra])
                if run.returncode:
                    raise SystemExit(run.returncode)
    seen, loads = {}, []
    for side in ("before", "after"):
        for file in sorted(a.dir.glob(f"{side}-*.json")):
            data = json.loads(file.read_text())
            loads += [v["host_load"] for v in data.values() if isinstance(v, dict) and "host_load" in v]
            for name, value in leaves(data):
                seen.setdefault(name, dict(before=[], after=[]))[side].append(value)
    if loads:
        print(f"Load of the machine meanwhile: {min(loads)}-{max(loads)}\n")
    print("| Measure | Before | After | Change |\n|---|---|---|---|")
    for name, s in seen.items():
        b, f = s["before"], s["after"]
        if not b or not f:
            continue
        cell = lambda v: f"{statistics.median(v):.4g} ({min(v):.4g}-{max(v):.4g})"
        mb, mf = statistics.median(b), statistics.median(f)
        if max(f) < min(b):
            change = f"{100 * (mf - mb) / mb:+.0f}%" if mb else "less"
        elif min(f) > max(b):
            change = f"{100 * (mf - mb) / mb:+.0f}% (worse)" if mb else "more"
        else:
            change = "not shown"
        print(f"| {name} | {cell(b)} | {cell(f)} | {change} |")


if __name__ == "__main__":
    main()
