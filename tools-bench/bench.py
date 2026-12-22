#!/usr/bin/env python3
"""Times the bench build of Fucknotes on a device. See docs/performance.md for how to read it.

    ./gradlew :app:assembleBench
    tools-bench/bench.py --serial SERIAL --apk app/build/outputs/apk/bench/app-bench.apk \
        --out tools-bench/results/baseline.json --seed

It only ever installs, starts, stops and taps `com.example.fucknotes.bench`. Before each scenario it
looks at what is in front and gives up if that is neither the bench app nor what was there at the
start, because then somebody is using the device.
"""
import argparse, json, os, re, statistics, subprocess, sys, time
from pathlib import Path

PKG = "com.example.fucknotes.bench"
ACTIVITY = f"{PKG}/com.example.fucknotes.MainActivity"
HERE = Path(__file__).parent
SDK = Path("/opt/homebrew/share/android-commandlinetools")
FILES = f"/sdcard/Android/data/{PKG}/files"
JAR = "/data/local/tmp/fucknotes-bench-driver.jar"


class Device:
    def __init__(self, serial):
        self.serial = serial
        self.was_front = self.front_task = None

    def adb(self, *args, check=True):
        r = subprocess.run(["adb", "-s", self.serial, *args], capture_output=True, text=True, timeout=300)
        if check and r.returncode:
            raise RuntimeError(f"adb {' '.join(args)}: {r.stdout}{r.stderr}")
        return r.stdout

    def sh(self, command, check=True):
        return self.adb("shell", command, check=check)

    def front(self):
        found = re.search(r"mCurrentFocus=Window\{\S+ \S+ ([^/}\s]+)", self.sh("dumpsys window | grep mCurrentFocus"))
        return found.group(1) if found else None

    def look(self):
        """Remembers what is in front, and refuses to start while somebody is touching the screen."""
        self.was_front = self.front()
        task = re.search(r"Recent #0: Task\{\S+ #(\d+) type=standard", self.sh("dumpsys activity recents"))
        self.front_task = task and task.group(1)
        used = re.search(r"mLastInteractivePowerHintTime=\d+ \((\d+) ms ago\)", self.sh("dumpsys power"))
        idle = int(used.group(1)) / 1000 if used else 1e9
        if idle < 120 and self.was_front != PKG and not self.serial.startswith("emulator"):
            raise SystemExit(f"Not started: the device was used {idle:.0f} s ago.")

    def put_back(self):
        """Leaves the screen as it was found."""
        self.stop()
        if self.front_task and self.was_front != PKG:
            self.sh(f"CLASSPATH={JAR} app_process / Driver {self.uid} front:{self.front_task}")

    def guard(self):
        front = self.front()
        home = "com.miui.home" in str(front) or "launcher" in str(front).lower()
        if front not in (None, PKG, self.was_front) and not home and "Application" not in str(front):
            raise SystemExit(f"Stopped: {front} is in front, somebody is using the device.")

    def command(self, cmd, *extra):
        out = self.sh(f"am broadcast --receiver-foreground -a {PKG}.COMMAND -n {PKG}/com.example.fucknotes.bench.BenchReceiver --es cmd {cmd} {' '.join(extra)}")
        return out

    def driver(self, *gestures):
        self.guard()
        out = self.sh(f"CLASSPATH={JAR} app_process / Driver {self.uid} {' '.join(gestures)} 2>&1")
        if "Exception" in out:
            raise RuntimeError(out)
        return [(p[1], int(p[2]), int(p[3])) for p in (l.split() for l in out.splitlines()) if p and p[0] == "I"]

    def events(self):
        self.command("save")
        return Events(self.sh(f"cat {FILES}/events.txt"))

    def start(self, *flags):
        out = self.sh(f"am start -W -n {ACTIVITY} -a android.intent.action.MAIN -c android.intent.category.LAUNCHER {' '.join(flags)}")
        found = re.search(r"TotalTime: (\d+)", out)
        return int(found.group(1)) if found else None, (re.search(r"LaunchState: (\w+)", out) or [None, ""])[1]

    def stop(self):
        self.sh(f"am force-stop {PKG}")

    def nodes(self):
        self.sh("uiautomator dump /data/local/tmp/fucknotes-bench.xml >/dev/null 2>&1; true")
        xml = self.sh("cat /data/local/tmp/fucknotes-bench.xml; rm -f /data/local/tmp/fucknotes-bench.xml")
        found = {}
        for node in re.findall(r"<node [^>]*>", xml):
            box = re.search(r'bounds="\[(-?\d+),(-?\d+)\]\[(-?\d+),(-?\d+)\]"', node)
            for key in ("text", "content-desc"):
                name = re.search(rf' {key}="([^"]*)"', node)
                if name and name.group(1) and box:
                    x1, y1, x2, y2 = map(int, box.groups())
                    found.setdefault(name.group(1), ((x1 + x2) // 2, (y1 + y2) // 2))
        return found


class Events:
    """Frames and milestones of one scenario, in nanoseconds of the device's monotonic clock."""

    def __init__(self, text):
        self.frames, self.marks, self.pen = [], [], []
        for line in text.splitlines():
            p = line.split()
            if p[0] == "F":
                self.frames.append(dict(zip(("intended", "vsync", "total", "deadline", "gpu", "input", "anim", "layout", "draw", "sync", "issue", "dropped"), map(int, p[1:]))))
            elif p[0] == "L":
                self.pen.append((" ".join(p[1:-4]), *map(int, p[-4:])))
            elif p[0] == "M":
                self.marks.append((int(p[1]), int(p[2]), int(p[4]), " ".join(p[6:]), int(p[3]), int(p[5])))

    def shown(self, at):
        """When the frame that was being made at [at], or the next one, reached the screen."""
        done = [f["intended"] + f["total"] for f in self.frames if f["intended"] + f["total"] >= at]
        return min(done) if done else None

    def mark(self, name, after=0):
        return next((m for m in self.marks if m[3].split()[0] == name and m[0] >= after), None)

    def until(self, name, after):
        m = self.mark(name, after)
        done = m and self.shown(m[0])
        return (done - after) / 1e6 if done else None

    def work(self, start="begin", end="end"):
        """What the process did between two marks: processor, drawing thread, allocation, writing."""
        a, b = self.mark(start), self.mark(end, (self.mark(start) or [0])[0])
        return a and b and dict(cpu_ms=b[1] - a[1], ui_cpu_ms=(b[4] - a[4]) / 1e6, alloc_mb=(b[2] - a[2]) / 1e6,
                                written_mb=(b[5] - a[5]) / 1e6)

    def between(self, start, end):
        return [f for f in self.frames if start <= f["intended"] <= end]


def frames(list_):
    """Frame times and how many were late, against the time the display gave each one."""
    total = sorted(f["total"] / 1e6 for f in list_)
    if not total:
        return None
    at = lambda q: round(total[min(len(total) - 1, int(q * len(total)))], 2)
    period = statistics.median(b["intended"] - a["intended"] for a, b in zip(list_, list_[1:])) if len(list_) > 2 else 0
    late = sum(f["total"] > (f["deadline"] or period) for f in list_)
    ui = sorted((f["input"] + f["anim"] + f["layout"] + f["draw"]) / 1e6 for f in list_)
    # Vsyncs between the first and last frame that nothing was drawn for.
    skipped = sum(max(0, round((b["intended"] - a["intended"]) / period) - 1) for a, b in zip(list_, list_[1:])
                  if period and b["intended"] - a["intended"] < 40 * period)
    return dict(n=len(total), p50=at(.5), p90=at(.9), p99=at(.99), worst=round(total[-1], 1), late_pct=round(100 * late / len(total), 1),
                skipped=skipped, hz=round(1e9 / period) if period else 0, ui_p50=round(ui[len(ui) // 2], 2), ui_p99=round(ui[int(.99 * len(ui))], 2),
                gpu_p50=round(statistics.median(f["gpu"] for f in list_) / 1e6, 2))


def spread(values):
    values = sorted(v for v in values if v is not None)
    if not values:
        return None
    q = lambda f: round(values[min(len(values) - 1, int(f * len(values)))], 1)
    return dict(median=round(statistics.median(values), 1), low=round(values[0], 1), p25=q(.25), p75=q(.75), high=round(values[-1], 1), n=len(values))


def works(list_):
    """Medians of what [Events.work] saw in each round, with the smallest and largest."""
    list_ = [w for w in list_ if w]
    return {k: [round(statistics.median(w[k] for w in list_), 1), round(min(w[k] for w in list_), 1), round(max(w[k] for w in list_), 1)]
            for k in (list_[0] if list_ else {})}


class Bench:
    def __init__(self, device, runs):
        self.d, self.runs, self.result = device, runs, {}
        size = re.search(r"cur=(\d+)x(\d+)", device.sh("dumpsys window displays"))
        self.w, self.h = map(int, size.groups())

    def put(self, name, value):
        load = round(os.getloadavg()[0])
        self.result[name] = dict(value, host_load=load) if isinstance(value, dict) else value
        print(f"{name:34} {json.dumps(value)}  load {load}", flush=True)

    def shelf(self):
        """The bench app, fresh, on its shelf."""
        self.d.stop()
        self.d.start()
        time.sleep(2.5)

    def locate(self):
        self.shelf()
        for _ in range(12):
            self.tiles = self.d.nodes()
            if "Bench small" in self.tiles:
                return
            time.sleep(3)
        raise SystemExit("The generated notes are not on the shelf. Was the app seeded?")

    def open_at(self, title):
        self.d.command("clear")
        done = self.d.driver("tap:%d:%d" % self.tiles[title])
        return done[0][2]

    # ---- scenarios -------------------------------------------------------

    def startup(self):
        cold, full, covers, work = [], [], [], []
        for _ in range(self.runs["start"]):
            self.d.guard()
            self.d.stop()
            self.d.sh("logcat -c")
            time.sleep(1.2)
            cold.append(self.d.start()[0])
            time.sleep(2)
            log = self.d.sh(f"logcat -d -s ActivityTaskManager:I | grep -a 'Fully drawn {PKG}' || true")
            m = re.search(r"\+(?:(\d+)s)?(\d+)ms", log)
            full.append(int(m.group(1) or 0) * 1000 + int(m.group(2)) if m else None)
            e = self.d.events()
            work.append(e.work())
            tiles = [x for x in e.marks if x[3] == "cover"]
            if tiles and e.frames:
                covers.append((e.shown(tiles[-1][0]) - e.frames[0]["intended"]) / 1e6)
        self.put("start.cold.first_frame_ms", spread(cold))
        self.put("start.cold.shelf_ms", spread(full))
        self.put("start.cold.first_frame_to_covers_ms", spread(covers))
        self.put("start.cold.first_seconds.work", works(work))
        warm = []
        for _ in range(self.runs["start"]):
            self.d.guard()
            t, state = self.d.start("-f 0x10008000")
            warm.append(t)
            time.sleep(1.2)
        self.put("start.warm_ms", spread(warm))
        hot = []
        for _ in range(self.runs["start"]):
            self.d.guard()
            self.d.sh("input keyevent HOME")
            time.sleep(1.2)
            hot.append(self.d.start()[0])
            time.sleep(.6)
        self.put("start.hot_ms", spread(hot))

    def ready(self, at, rest):
        """The events once the note opened at [at] says all its ink is there, and [rest] seconds more.
        A slow machine can take minutes over the largest notebook; a fixed wait would cut it off."""
        for _ in range(90):
            time.sleep(2)
            if self.d.events().mark("ready", at):
                break
        time.sleep(rest)
        return self.d.events()

    def opening(self, title):
        """The first ever opening, one after a restart, and one straight after leaving."""
        for kind in ("first", "restart", "again"):
            page, ready, lost, work, all_work = [], [], [], [], []
            for _ in range(self.runs["open"]):
                if kind == "first":
                    self.d.command("forget")
                if kind != "again":
                    self.shelf()
                at = self.open_at(title)
                e = self.ready(at, 4 if kind == "first" else 2)
                page.append(e.until("page", at))
                ready.append(e.until("ready", at))
                got = e.mark("ready", at)
                work.append(e.work(end="ready"))
                all_work.append(e.work())
                if got:
                    during = e.between(at, got[0] + 200_000_000)
                    lost.append(max([f["total"] / 1e6 for f in during], default=0))
                self.d.driver("key:4")
                time.sleep(1.5)
            name = f"open.{title.replace('Bench ', '')}.{kind}"
            self.put(name + ".page_ms", spread(page))
            self.put(name + ".ready_ms", spread(ready))
            self.put(name + ".longest_frame_ms", spread(lost))
            self.put(name + ".work", works(work))
            # With whatever the app leaves for after the page can be used.
            self.put(name + ".settled.work", works(all_work))

    def moving(self, name, *gestures, settle=1.0):
        """Frame times over several rounds of the same gestures; one round per number of spread."""
        rounds, work = [], []
        for _ in range(self.runs["move"]):
            self.d.command("clear")
            done = self.d.driver(*gestures)
            time.sleep(settle)
            e = self.d.events()
            rounds.append(e.between(done[0][1], done[-1][2] + 700_000_000))
            work.append(e.work())
        self.put(name, frames([f for r in rounds for f in r]))
        self.put(name + ".work", works(work))
        self.result[name]["p90_by_round"] = [frames(r)["p90"] for r in rounds if r]

    def scrolling(self):
        x, low, high = int(self.w * .7), int(self.h * .8), int(self.h * .25)
        down = [f"fling:{x}:{low}:{x}:{high}:130", "wait:500"] * 4
        up = [f"fling:{x}:{high}:{x}:{low}:130", "wait:500"] * 4
        self.d.command("forget")
        self.shelf()
        self.d.command("clear")
        done = self.d.driver(*down, *up)
        time.sleep(1)
        self.put("shelf.scroll.first", frames(self.d.events().between(done[0][1], done[-1][2] + 700_000_000)))
        self.shelf()
        self.moving("shelf.scroll", *down, *up)

    def page(self, title):
        self.shelf()
        self.ready(self.open_at(title), 3)
        x, low, high = self.w // 2, int(self.h * .8), int(self.h * .3)
        key = title.replace("Bench ", "")
        up, down = high - low, low - high
        # Two fingers, because with the app's usual setting one finger writes.
        self.moving(f"page.{key}.fling", *[f"pan:{x}:{low}:{up}:140", "wait:450"] * 4, *[f"pan:{x}:{high}:{down}:140", "wait:450"] * 4)
        self.moving(f"page.{key}.drag", *[f"pan:{x}:{low}:{up}:1200", f"pan:{x}:{high}:{down}:1200"] * 2)
        self.moving(f"page.{key}.pinch", f"pinch:{x}:{self.h // 2}:420:1100:1400:3")

    def pen(self, title):
        """Handwriting: the frames meanwhile, the frame each lift lands in, and the save after it."""
        self.shelf()
        self.ready(self.open_at(title), 3)
        key = title.replace("Bench ", "")
        self.d.command("watch-pen")
        written, lifted, saves, work, wet = [], [], [], [], []
        for _ in range(self.runs["write"]):
            self.d.command("clear")
            done = self.d.driver(f"write:{int(self.w * .2)}:{int(self.h * .45)}:{int(self.w * .5)}:12")
            time.sleep(3)
            e = self.d.events()
            spans = [d for d in done if d[0] == "write"][0]
            inside = e.between(spans[1], spans[2])
            # Real samples only: a predicted one is drawn before the pen gets there.
            wet += [(drawn - seen) / 1e6 for action, seen, _, drawn, _ in e.pen if "PREDICTED" not in action.upper() and drawn > seen > 0]
            written += inside
            for _, at, _ in (d for d in done if d[0] == "lift"):
                after = [f for f in e.frames if at - 5_000_000 <= f["intended"] <= at + 60_000_000]
                if after:
                    lifted.append(max((f["input"] + f["anim"] + f["layout"] + f["draw"]) / 1e6 for f in after))
            begin, end = [m for m in e.marks if m[3] == "save-begin"], [m for m in e.marks if m[3] == "save-end"]
            saves += [(f[0] - b[0]) / 1e6 for b, f in zip(begin, end)]
            work.append(e.work("save-begin", "save-end"))
        self.put(f"pen.{key}.frames", frames(written))
        self.put(f"pen.{key}.sample_to_wet_ink_ms", spread(wet))
        self.put(f"pen.{key}.lift_ui_ms", spread(lifted))
        self.put(f"save.{key}.ms", spread(saves))
        self.put(f"save.{key}.work", works(work))

    def eraser(self, title):
        """The pen's button swaps in the eraser, as on the owner's pen."""
        self.shelf()
        self.ready(self.open_at(title), 3)
        self.d.sh("input stylus keyevent KEYCODE_PAGE_DOWN")
        time.sleep(.5)
        w, h, undo = self.w, self.h, self.d.nodes()["Undo"]
        rounds, work = [], []
        for i in range(self.runs["write"]):
            self.d.command("clear")
            y = int(h * (.47 + .11 * (i % 4)))
            done = self.d.driver(f"pen:{int(w * .15)}:{y}:{int(w * .85)}:{y + 60}:900")
            time.sleep(1.5)
            e = self.d.events()
            rounds += e.between(done[0][1], done[-1][2] + 100_000_000)
            work.append(e.work())
            # Put back, or the next run would find nothing under the eraser. Each stroke is a step.
            self.d.driver(*["tap:%d:%d" % undo, "wait:60"] * 16)
            time.sleep(2)
        self.d.sh("input stylus keyevent KEYCODE_PAGE_DOWN")
        self.put(f"erase.{title.replace('Bench ', '')}", frames(rounds))
        self.put(f"erase.{title.replace('Bench ', '')}.work", works(work))

    def typing(self, title):
        self.shelf()
        self.open_at(title)
        time.sleep(4)
        self.d.driver(f"tap:{self.w // 2}:{int(self.h * .4)}")
        time.sleep(1.5)
        waits, seen, work = [], [], []
        for _ in range(self.runs["write"]):
            self.d.command("clear")
            done = self.d.driver("type:quick_notes_are_quick_:100")
            time.sleep(1.5)
            e = self.d.events()
            for name, at, _ in done:
                if name == "char":
                    shown = e.shown(at + 1)
                    waits.append((shown - at) / 1e6 if shown else None)
            seen += e.between(done[0][1], done[-1][2])
            work.append(e.work())
        key = title.replace("Bench ", "")
        self.put(f"type.{key}.key_to_screen_ms", spread(waits))
        self.put(f"type.{key}.frames", frames(seen))
        self.put(f"type.{key}.work", works(work))

    def tabs(self, first, second):
        self.shelf()
        self.open_at(first)
        time.sleep(4)
        self.d.driver("key:4")
        time.sleep(1)
        self.open_at(second)
        time.sleep(4)
        bar = self.d.nodes()
        page, ready = [], []
        for i in range(self.runs["open"] * 2):
            title = first if i % 2 == 0 else second
            self.d.command("clear")
            at = self.d.driver("tap:%d:%d" % bar[f"{title} tab"])[0][2]
            time.sleep(2)
            e = self.d.events()
            page.append(e.until("page", at))
            ready.append(e.until("ready", at))
        self.put("tabs.switch.page_ms", spread(page))
        self.put("tabs.switch.ready_ms", spread(ready))

    def search(self):
        self.shelf()
        self.d.driver("tap:%d:%d" % self.tiles["Search"])
        time.sleep(1.5)
        waits, work = [], []
        for word in ("ab", "er", "list", "th", "quo", "no", "an", "st"):
            self.d.command("clear")
            self.d.driver(f"type:{word}:30")
            time.sleep(1.5)
            e = self.d.events()
            asked = [m for m in e.marks if m[3] == "query"]
            if asked:
                waits.append(e.until("results", asked[-1][0]))
                work.append(e.work())
            self.d.driver(*["key:67"] * len(word))
            time.sleep(.6)
        self.put("search.type_to_results_ms", spread(waits))
        self.put("search.work", works(work))

    def costs(self, title):
        """The steps behind an opening and a save, one at a time; see BenchCosts."""
        self.shelf()
        self.d.command("costs", "--es title " + title.replace(" ", "_"))
        time.sleep(2)  # The app takes the last run's answer away first.
        for _ in range(300):
            time.sleep(2)
            text = self.d.sh(f"cat {FILES}/costs.txt 2>/dev/null || true")
            if text:
                break
            if not self.d.sh(f"pidof {PKG} || true").strip():
                raise SystemExit("The app was stopped before it had measured the costs.")
        else:
            raise SystemExit("The costs never came back.")
        for line in text.splitlines():
            name, *rest = line.split()
            if "cpu" in rest:
                cpu, wall = rest[1:rest.index("wall")], rest[rest.index("wall") + 1:rest.index("mb")]
                self.put(f"cost.{name}", dict(cpu_ms=spread(map(float, cpu)), wall_ms=spread(map(float, wall)),
                                              alloc_mb=float(rest[-3]), written_mb=float(rest[-1])))
            else:
                self.put(f"cost.{name}", rest[0])

    def memory(self, title):
        def used():
            out = self.d.sh(f"dumpsys meminfo {PKG}")
            total = re.search(r"TOTAL PSS:\s+(\d+)", out) or re.search(r"TOTAL\s+(\d+)", out)
            return round(int(total.group(1)) / 1024)
        self.shelf()
        self.put("memory.shelf_mb", used())
        self.ready(self.open_at(title), 4)
        self.put(f"memory.{title.replace('Bench ', '')}_mb", used())


def main():
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--serial", required=True)
    ap.add_argument("--apk")
    ap.add_argument("--seed", action="store_true", help="fill a fresh install with the generated shelf")
    ap.add_argument("--compile", choices=["install", "verify", "speed-profile"], default="speed-profile",
                    help="how much of the app is compiled ahead: what the installer left, nothing, or its profiles")
    ap.add_argument("--only", help="comma separated: costs,start,open,shelf,page,pen,erase,type,tabs,search,memory")
    ap.add_argument("--quick", action="store_true")
    ap.add_argument("--out")
    ap.add_argument("--uninstall", action="store_true", help="remove the bench app and the driver, then stop")
    a = ap.parse_args()
    d = Device(a.serial)

    if a.uninstall:
        d.adb("uninstall", PKG, check=False)
        d.sh(f"rm -f {JAR}")
        return

    d.look()
    build = HERE.parent / "build/bench-driver"
    build.mkdir(parents=True, exist_ok=True)
    android = SDK / "platforms/android-36/android.jar"
    java = "/opt/homebrew/opt/openjdk@21"
    subprocess.run([f"{java}/bin/javac", "-nowarn", "-source", "17", "-target", "17", "-cp", android, "-d", build, HERE / "driver/Driver.java"], check=True, stderr=subprocess.DEVNULL)
    subprocess.run([SDK / "build-tools/36.0.0/d8", "--min-api", "34", "--lib", android, "--output", build / "driver.jar", *build.glob("*.class")], check=True, env={"JAVA_HOME": java, "PATH": f"{java}/bin:/usr/bin:/bin"})
    d.adb("push", str(build / "driver.jar"), JAR)
    if a.apk:
        d.adb("install", "-r", a.apk)
    d.uid = int(re.search(r"(?:userId|appId)=(\d+)", d.sh(f"dumpsys package {PKG}")).group(1))
    if a.seed:
        d.start()
        time.sleep(2)
        d.command("seed")
        for _ in range(300):
            time.sleep(2)
            if "seeded" in (said := d.sh(f"cat {FILES}/seeded.txt 2>/dev/null || true")):
                break
            if said:
                raise SystemExit(said)
        print("seeded")
        d.stop()
    state = lambda: re.search(r"\[" + re.escape(PKG) + r"\].*?status=(\S+?)\]", d.sh("dumpsys package dexopt"), re.S)
    installed = state()
    if a.compile != "install":
        # An installer hands the packaged profile to the system; after adb the app has to do it.
        d.sh(f"am broadcast -a androidx.profileinstaller.action.INSTALL_PROFILE {PKG}/androidx.profileinstaller.ProfileInstallReceiver")
        d.sh(f"cmd package compile -m {a.compile} -f {PKG}")

    runs = dict(start=5, open=3, move=2, write=2) if a.quick else dict(start=15, open=7, move=3, write=4)
    b = Bench(d, runs)
    b.put("device", dict(
        model=d.sh("getprop ro.product.model").strip(), sdk=int(d.sh("getprop ro.build.version.sdk")),
        size=f"{b.w}x{b.h}", battery=int(re.search(r"level: (\d+)", d.sh("dumpsys battery")).group(1)),
        power_save=d.sh("settings get global low_power").strip() == "1" or "mIsPowerSaveModeEnabled: true" in d.sh("dumpsys power"),
        thermal=(re.search(r"Thermal Status: (\d)", d.sh("dumpsys thermalservice")) or [0, "?"])[1],
        after_install=installed and installed.group(1), compiled=state() and state().group(1),
    ))
    if a.apk:
        b.put("apk_mb", round(Path(a.apk).stat().st_size / 1e6, 2))
    want = a.only.split(",") if a.only else ["costs", "start", "open", "shelf", "page", "pen", "erase", "type", "tabs", "search", "memory"]
    try:
        if "start" in want: b.startup()
        b.locate()
        if "costs" in want: b.costs("Bench 25k")
        if "open" in want:
            b.opening("Bench small")
            b.opening("Bench 5k")
            b.opening("Bench 25k")
            b.opening("Bench text")
            b.opening("Bench list")
            b.opening("Bench document")
        if "shelf" in want: b.scrolling()
        if "page" in want: b.page("Bench 5k"); b.page("Bench 25k")
        if "tabs" in want: b.tabs("Bench 5k", "Bench 25k")
        if "search" in want: b.search()
        if "memory" in want: b.memory("Bench 25k")
        if "type" in want: b.typing("Bench text"); b.typing("Bench short text"); b.typing("Bench document")
        if "erase" in want: b.eraser("Bench 10k")
        if "pen" in want: b.pen("Bench 1k"); b.pen("Bench 25k")
    finally:
        d.put_back()
        if a.out:
            Path(a.out).parent.mkdir(parents=True, exist_ok=True)
            Path(a.out).write_text(json.dumps(b.result, indent=1))


if __name__ == "__main__":
    main()
