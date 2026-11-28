#!/usr/bin/env python3
"""Measure the isolated performance APK on a named emulator and compare repeat runs."""
import argparse
import calendar
import csv
import datetime
import hashlib
import importlib.util
import itertools
import json
import math
import mmap
import os
import platform
import re
import statistics
import subprocess
import sys
import uuid
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
spec = importlib.util.spec_from_file_location("compatibility", ROOT / "scripts/test-compatibility.py")
compatibility = importlib.util.module_from_spec(spec)
spec.loader.exec_module(compatibility)
CLASS = "com.poyal.perilog.measure.JournalBenchmark"
DRIVER = "com.poyal.perilog.measure"
TARGET = "com.poyal.perilog.benchmark"
START = ("coldStart", "warmStart", "hotStart")
FRAMES = ("recordList", "tableScrollAndZoom", "statsPeriod", "stockHistory", "saveAndCheckStock")
ARCHIVE_CHART = "statsFullHistory"
MIXED_JOURNEYS = ("visitForecast", "partialDelivery")
SAMPLES = {"recordList": ("listReadyMs",), "saveAndCheckStock": ("saveToStockMs", "saveReadyMs", "stockReadyMs"),
           ARCHIVE_CHART: ("fullStatsReadyMs",),
           "visitForecast": ("forecastReadyMs",), "partialDelivery": ("deliveryReadyMs",),
           "backupRoundTrip": ("exportMs", "restoreMs", "readMs", "protectMs", "replaceMs"),
           **{mode + "Start": (mode + "HomeReadyMs",) for mode in ("cold", "warm", "hot")}}
EXCESSIVE_TTID = {"coldStart": 5000, "warmStart": 2000, "hotStart": 1500}

def archive_days(latest, years):
    """Daily records including both ends. The oldest precedes the calendar anniversary by a day."""
    year = latest.year - years
    anniversary = latest.replace(year=year, day=min(latest.day, calendar.monthrange(year, latest.month)[1]))
    return (latest - anniversary).days + 2


def excessive_startups(candidate_runs):
    exceeded = []
    for key in candidate_runs[0]:
        _, method, metric = key.split("/")
        if metric == "timeToInitialDisplayMs" and all(
            run[key] >= EXCESSIVE_TTID[method] for run in candidate_runs
        ):
            exceeded.append(key)
    return exceeded


def frozen_charts(runs):
    return sorted({key for row in runs for key, value in row.items()
                   if key.endswith("FrozenFrames") and value > 0})


def fixture_inventory(output):
    records = re.findall(r"^INSTRUMENTATION_STATUS: perilog_fixture=(.+)$", output, re.M)
    keys = ("rows", "machines", "recent", "active", "audit", "receipts", "dbBytes")
    inventories = []
    for record in records:
        fields = {key: int(value) for key, value in re.findall(r"\b(\w+)=(\d+)", record)}
        inventories.append({key: fields[key] for key in keys})
    if not inventories or any(any(row[k] != inventories[0][k] for k in keys[:-1]) for row in inventories):
        raise ValueError("Missing or inconsistent archive inventory")
    sizes = [int(v) for v in re.findall(r"^INSTRUMENTATION_STATUS: perilog_json_bytes=(\d+)", output, re.M)]
    return {**{k: inventories[0][k] for k in keys[:-1]}, "dbBytes": [r["dbBytes"] for r in inventories],
            "exportBytes": sizes}


def percentile(values, fraction):
    values = sorted(values)
    if not values or not all(math.isfinite(v) for v in values):
        raise ValueError("Missing or invalid metric samples")
    index = (len(values) - 1) * fraction
    lo = math.floor(index)
    return values[lo] + (values[math.ceil(index)] - values[lo]) * (index - lo)


def median_duration(values):
    if not values or any(v <= 0 for v in values):
        raise ValueError("Missing or nonpositive duration")
    return percentile(values, .5)


def calibrate(reference):
    if len(reference) != 4 or not reference[0]:
        raise ValueError("Four complete reference runs are required")
    if any(row.keys() != reference[0].keys() for row in reference):
        raise ValueError("Metric inventory changed")
    result = {}
    for key in sorted(reference[0]):
        base = [r[key] for r in reference]
        noise = percentile([abs(a - b) for a, b in itertools.combinations(base, 2)], .95)
        result[key] = dict(baseline=base, median=statistics.median(base), noiseP95=noise)
    return result


def compare(reference, candidates):
    """A,A,B,A,B,A. Each candidate is bracketed by reference runs."""
    result = calibrate(reference)
    if len(candidates) != 2 or any(row.keys() != reference[0].keys() for row in candidates):
        raise ValueError("Two matching candidate runs are required")
    for key, row in result.items():
        base = row["baseline"]
        deltas = [candidate[key] - statistics.median(base[i+1:i+3]) for i, candidate in enumerate(candidates)]
        row.update(candidates=[candidate[key] for candidate in candidates], changes=deltas,
                   regression=all(d > row["noiseP95"] for d in deltas))
    return result


def verify_traces(report, directory, iterations):
    for entry in report.get("benchmarks", []):
        outputs = [o for o in entry.get("profilerOutputs", []) if o["type"] == "PerfettoTrace"]
        names = {o["filename"] for o in outputs}
        if len(names) != iterations or len(outputs) != iterations:
            raise ValueError(f"{entry['name']}: incomplete or duplicate Perfetto traces")
        for name in names:
            path = directory / name
            if Path(name).name != name or not path.is_file() or path.stat().st_size == 0:
                raise ValueError(f"{entry['name']}: missing Perfetto trace {name}")
            # Trace is a protobuf stream of length-delimited TracePackets. Detect
            # truncated pulls even when the destination exists and is nonempty.
            with path.open("rb") as source, mmap.mmap(source.fileno(), 0, access=mmap.ACCESS_READ) as data:
                while data.tell() < len(data):
                    if data.read(1) != b"\x0a":
                        raise ValueError(f"Invalid TracePacket header: {name}")
                    length = 0
                    for shift in range(0, 64, 7):
                        byte = data.read(1)
                        if not byte:
                            raise ValueError(f"Truncated TracePacket length: {name}")
                        length |= (byte[0] & 127) << shift
                        if byte[0] < 128:
                            break
                    else:
                        raise ValueError(f"Invalid TracePacket length: {name}")
                    if length > len(data) - data.tell():
                        raise ValueError(f"Truncated TracePacket: {name}")
                    data.seek(length, 1)


def chart_frames(report, directory, transcript, iterations, processor):
    entry = next(e for e in report["benchmarks"] if e["name"] == ARCHIVE_CHART)
    files = sorted(o["filename"] for o in entry["profilerOutputs"] if o["type"] == "PerfettoTrace")
    windows = re.findall(r"^INSTRUMENTATION_STATUS: perilog_chart_window=(\d+),(\d+),(\d+)\s*$", transcript, re.M)
    if len(windows) != iterations or len(files) != iterations:
        raise ValueError("Incomplete chart phase windows")
    command = [sys.executable, processor] if str(processor).endswith(".py") else [processor]
    rows = []
    for index, (name, window) in enumerate(zip(files, windows)):
        start, boundary, end = map(int, window)
        if not start < boundary < end:
            raise ValueError("Invalid chart phase boundaries")
        sql = f"""
          SELECT CASE WHEN f.ts < {boundary} THEN 'apply' ELSE 'scroll' END AS phase,
                 count(*) AS frames, max(f.dur)/1e6 AS maxMs, sum(f.dur>700000000) AS frozen
          FROM actual_frame_timeline_slice f JOIN process p USING (upid)
          WHERE p.name='{TARGET}' AND f.dur>0 AND f.ts BETWEEN {start} AND {end}
            AND EXISTS (SELECT 1 FROM slice b WHERE b.name='measureBlock' AND b.dur>0
                        AND f.ts BETWEEN b.ts AND b.ts+b.dur)
          GROUP BY phase
        """
        answer = subprocess.run([*command, str(directory / name), "-Q", sql], capture_output=True, text=True, timeout=120, check=True)
        phases = list(csv.DictReader(answer.stdout.splitlines()))
        if {p["phase"] for p in phases} != {"apply", "scroll"}:
            raise ValueError(f"Missing app frames in {name}")
        rows.extend(dict(iteration=index, trace=name, phase=p["phase"], frames=int(p["frames"]),
                         maxMs=float(p["maxMs"]), frozen=int(p["frozen"])) for p in phases)
    return rows


def metrics(report, transcript, methods, iterations):
    result = {}
    expected = set(methods) - {"backupRoundTrip", "historyMemory"}
    entries = report.get("benchmarks", [])
    if len(entries) != len(expected) or {e["name"] for e in entries} != expected:
        raise ValueError("Missing, duplicate or unexpected AndroidX benchmark")
    def runs(entry, group, name):
        # AndroidX prefixes metric names for explicitly acknowledged emulator warnings.
        found = [v["runs"] for k, v in entry.get(group, {}).items() if k == name or k.endswith("_" + name)]
        if len(found) != 1 or len(found[0]) != iterations:
            raise ValueError(f"{entry['name']}: incomplete {name}")
        return found[0]
    for entry in entries:
        method = entry["name"]
        if method in START:
            # A hot resume reuses an already reported activity. Android supplies
            # no second fully-drawn event; the UI readiness probe covers it.
            names = ["timeToInitialDisplayMs"]
            if method != "hotStart":
                names.append("timeToFullDisplayMs")
            for name in names:
                result[f"{method}/{name}"] = median_duration(runs(entry, "metrics", name))
        else:
            frames = runs(entry, "sampledMetrics", "frameOverrunMs")
            if any(not frame for frame in frames):
                raise ValueError("Empty frame iteration")
            samples = [v for frame in frames for v in frame]
            for p in (95, 99):
                result[f"{method}/frameOverrunMsP{p}"] = percentile(samples, p / 100)
    for method in methods:
        for name in SAMPLES.get(method, ()):
            values = re.findall(r"^INSTRUMENTATION_STATUS: perilog_sample=" + name + r"=([^\s]+)", transcript, re.M)
            if len(values) != iterations:
                raise ValueError(f"{method}: incomplete {name}")
            result[f"{method}/{name}"] = median_duration([float(v) for v in values])
    return result


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--serial", required=True)
    parser.add_argument("--avd", required=True)
    parser.add_argument("--output", type=Path, required=True)
    parser.add_argument("--apk", type=Path, default=ROOT / "app/build/outputs/apk/benchmark/app-benchmark.apk")
    parser.add_argument("--driver", type=Path, default=ROOT / "macrobenchmark/build/outputs/apk/benchmark/macrobenchmark-benchmark.apk")
    mode = parser.add_mutually_exclusive_group()
    mode.add_argument("--reference", type=Path, help="Identically instrumented reference APK for A/A and A/B comparisons")
    mode.add_argument("--calibrate", action="store_true", help="Measure the same APK in four independent rounds to estimate variability")
    size = parser.add_mutually_exclusive_group()
    size.add_argument("--days", type=int, nargs="+", help="Daily records per dataset, from 0 to 4000 (default: 0 30 1000)")
    size.add_argument("--years", type=int, choices=(1, 5, 10), nargs="+",
                      help="Use daily records spanning one day past each calendar anniversary")
    parser.add_argument("--iterations", type=int, default=5)
    parser.add_argument("--fixture", choices=("daily", "mixed"), default="daily")
    parser.add_argument("--trace-processor", default=os.environ.get("PERILOG_TRACE_PROCESSOR", "trace_processor_shell"),
                        help="Official Perfetto trace processor binary or Python launcher for full-history chart traces")
    parser.add_argument("--methods", nargs="+", choices=START + FRAMES + MIXED_JOURNEYS + (ARCHIVE_CHART, "backupRoundTrip", "historyMemory"))
    args = parser.parse_args()
    if args.methods and "historyMemory" in args.methods and (args.methods != ["historyMemory"] or args.reference or args.calibrate):
        parser.error("Run historyMemory alone, separately from timing and calibration")
    if args.iterations < 1 or not re.fullmatch(r"emulator-\d+", args.serial) or not args.avd.startswith("perilog_compat_"):
        parser.error("Specify a disposable perilog_compat_ AVD and positive iterations")
    sizes = args.years or args.days or [0, 30, 1000]
    if any(n < 0 or n > 4000 for n in sizes):
        parser.error("Specify between 0 and 4000 daily records")
    if len(set(sizes)) != len(sizes) or args.methods and len(set(args.methods)) != len(args.methods):
        parser.error("Duplicate dataset or method")
    adb = Path(os.environ.get("ANDROID_HOME", ROOT / ".tools/android-sdk")) / "platform-tools/adb"
    def run(*command, timeout=180):
        result = subprocess.run([str(adb), "-s", args.serial, *map(str, command)], stdout=subprocess.PIPE,
                                stderr=subprocess.STDOUT, encoding="utf-8", errors="replace", timeout=timeout)
        if result.returncode:
            raise RuntimeError(result.stdout[-3000:])
        return result.stdout.strip()
    def shell(*command, **kwargs):
        return run("shell", *command, **kwargs)
    if compatibility.emulator_name(shell, run) != args.avd or shell("getprop", "ro.kernel.qemu") != "1":
        raise RuntimeError("Wrong emulator")
    if int(shell("getprop", "ro.build.version.sdk")) < 31:
        raise RuntimeError("Frame deadlines require API 31+")
    anchor = datetime.date.fromisoformat(shell("date", "+%Y-%m-%d"))
    latest = anchor - datetime.timedelta(days=1)
    args.days = [archive_days(latest, years) for years in args.years] if args.years else sizes
    default_methods = list(START + FRAMES) + ([ARCHIVE_CHART] if args.years else []) + ["backupRoundTrip"]
    if args.fixture == "mixed" and args.years:
        default_methods.extend(MIXED_JOURNEYS)
    if args.methods and set(args.methods).intersection(MIXED_JOURNEYS) and (args.fixture != "mixed" or min(args.days) < 28):
        parser.error("Visit and delivery journeys require a mixed archive with 28 days of history")
    args.output.mkdir(parents=True, exist_ok=False)
    def write(name, value):
        (args.output / name).write_text(json.dumps(value, ensure_ascii=False, indent=2), encoding="utf-8")
    apks = [args.apk, args.driver] + ([args.reference] if args.reference else [])
    metadata = {"avd": args.avd, "iterations": args.iterations, "compilationMode": "Full",
                "mode": "calibration" if args.calibrate else ("comparison" if args.reference else "measurement"),
                "runnerSha256": hashlib.sha256(Path(__file__).read_bytes()).hexdigest(),
                "hostOS": platform.platform(), "hostCPU": platform.processor(), "hostCPUs": os.cpu_count(),
                "fontScale": 1.0, "fingerprint": shell("getprop", "ro.build.fingerprint"),
                "resolution": shell("wm", "size"), "density": shell("wm", "density"), "serial": args.serial,
                "display": shell("dumpsys", "display"), "cpu": shell("cat", "/proc/cpuinfo"),
                "memory": shell("cat", "/proc/meminfo").splitlines()[0], "days": args.days,
                "seedDate": anchor.isoformat(), "fixture": args.fixture,
                "calendarSpans": [{"years": y, "calendarDays": n, "firstDate": (anchor-datetime.timedelta(days=n)).isoformat(),
                                   "lastDate": latest.isoformat()} for y, n in zip(args.years or [], args.days)],
                "methods": args.methods or default_methods,
                "apkSha256": {str(p): hashlib.sha256(p.read_bytes()).hexdigest() for p in apks}}
    write("environment.json", metadata)
    # Check identities before install -r, even when given custom reference and driver paths.
    sdk = adb.parent.parent
    aapt = next(iter(sorted((sdk / "build-tools").glob("*/aapt.exe" if os.name == "nt" else "*/aapt"), reverse=True)))
    for apk, package in [(args.apk, TARGET), (args.driver, DRIVER)] + ([(args.reference, TARGET)] if args.reference else []):
        badging = subprocess.check_output([str(aapt), "dump", "badging", str(apk)], encoding="utf-8", errors="replace")
        if not badging.startswith(f"package: name='{package}'"):
            raise ValueError(f"Unexpected package in {apk}")
    run("install", "-r", args.driver)
    original = shell("settings", "get", "global", "airplane_mode_on")
    timeout = shell("settings", "get", "system", "screen_off_timeout")
    font = shell("settings", "get", "system", "font_scale")
    results = {}
    fixture_counts = {}
    schedule = ["A1", "A2", "A3", "A4"] if args.calibrate else ["B1"]
    if args.reference:
        schedule = ["A1","A2","B1","A3","B2","A4"]
    try:
        shell("cmd", "connectivity", "airplane-mode", "enable")
        shell("settings", "put", "system", "screen_off_timeout", "2147483647")
        shell("settings", "put", "system", "font_scale", "1.0")
        shell("input", "keyevent", "KEYCODE_WAKEUP")
        shell("wm", "dismiss-keyguard")
        for label in schedule:
            run("install", "-r", args.reference if args.reference and label.startswith("A") else args.apk)
            # The file benchmark calls the real backup implementation directly,
            # outside MacrobenchmarkRule. Give it the same AOT mode even when
            # selected on its own with no preceding startup or frame benchmark.
            if args.methods and any(m in args.methods for m in ("backupRoundTrip","historyMemory")):
                compiled = shell("cmd", "package", "compile", "-f", "-m", "speed", TARGET, timeout=300)
                if not compiled.startswith("Success"):
                    raise RuntimeError(f"Full compilation of {TARGET} failed: {compiled}")
            results[label] = {}
            for days in args.days:
                methods = args.methods or default_methods
                if days == 0:
                    methods = [m for m in methods if m not in ("saveAndCheckStock","tableScrollAndZoom",ARCHIVE_CHART,"historyMemory")]
                if not methods:
                    raise ValueError("No applicable methods for this dataset")
                directory = args.output / f"{label}-{days}d"
                directory.mkdir()
                remote = "/sdcard/Android/media/" + DRIVER + "/run-" + uuid.uuid4().hex
                shell("mkdir", "-p", remote)
                transcript = directory / "instrumentation.txt"
                command = [str(adb), "-s", args.serial, "shell", "am", "instrument", "-w", "-r",
                           "-e", "class", ",".join(CLASS + "#" + m for m in methods),
                           "-e", "days", str(days), "-e", "seedDate", anchor.isoformat(), "-e", "fixture", args.fixture,
                           "-e", "iterations", str(args.iterations),
                           "-e", "additionalTestOutputDir", remote, "-e", "androidx.benchmark.suppressErrors",
                           "EMULATOR", DRIVER + "/androidx.test.runner.AndroidJUnitRunner"]
                try:
                    # Keep the transcript available during long runs and after interruptions.
                    with transcript.open("wb") as stream:
                        status = subprocess.run(command, stdout=stream, stderr=subprocess.STDOUT, timeout=7200)
                    run("pull", remote + "/.", directory, timeout=600)
                except (KeyboardInterrupt, subprocess.TimeoutExpired):
                    shell("am", "force-stop", DRIVER)
                    raise
                finally:
                    shell("rm", "-r", remote)
                output = transcript.read_text(encoding="utf-8", errors="replace")
                junit = compatibility.parse_instrumentation(output, {(CLASS,m) for m in methods}, status.returncode)
                write(directory.relative_to(args.output)/"result.json", junit)
                if junit["status"] != "PASS":
                    raise RuntimeError(f"{label}/{days}: {junit['problems']} (see {directory})")
                inventory = fixture_inventory(output)
                counts = {key: value for key, value in inventory.items() if key not in ("dbBytes", "exportBytes")}
                if fixture_counts.setdefault(days, counts) != counts:
                    raise ValueError(f"{label}/{days}: reference and candidate fixture counts differ")
                write(directory.relative_to(args.output)/"fixture.json", inventory)
                files = list(directory.rglob("*benchmarkData.json"))
                if not files and set(methods) <= {"backupRoundTrip", "historyMemory"}:
                    report = {}
                elif len(files) == 1:
                    report = json.loads(files[0].read_text(encoding="utf-8"))
                    verify_traces(report, files[0].parent, args.iterations)
                else:
                    raise RuntimeError(f"Expected one benchmarkData.json in {directory}")
                values = metrics(report, output, methods, args.iterations)
                if methods == ["historyMemory"]:
                    memory = [tuple(map(int, row)) for row in re.findall(
                        r"^INSTRUMENTATION_STATUS: perilog_memory=(\d+),(\d+),(\d+),(\d+)",output,re.M)]
                    if [v[0] for v in memory] != [0,10,20] or len({v[1] for v in memory}) != 1:
                        raise ValueError("Incomplete memory checkpoints or target process restarted")
                    write(directory.relative_to(args.output)/"memory.json", [
                        dict(cycle=cycle,pid=pid,pssKiB=pss,gc=gc,gcSinceStart=gc-memory[0][3])
                        for cycle,pid,pss,gc in memory])
                if ARCHIVE_CHART in methods:
                    phases = chart_frames(report, files[0].parent, output, args.iterations, args.trace_processor)
                    write(directory.relative_to(args.output)/"chart-frames.json", phases)
                    for phase in ("apply","scroll"):
                        frames = [r for r in phases if r["phase"] == phase]
                        values[f"{ARCHIVE_CHART}/{phase}FrozenFrames"] = sum(r["frozen"] for r in frames)
                        values[f"{ARCHIVE_CHART}/{phase}MaxFrameMs"] = max(r["maxMs"] for r in frames)
                results[label].update({f"{days}d/{k}":v for k,v in values.items()})
                write(directory.relative_to(args.output)/"startup-vitals.json", {
                    m: {"medianMs": values[m+"/timeToInitialDisplayMs"], "thresholdMs": limit,
                        "excessive": values[m+"/timeToInitialDisplayMs"] >= limit}
                    for m, limit in EXCESSIVE_TTID.items() if m in methods})
                write("measurements.json", results)
                print(f"{label}: {days} days, {len(values)} metrics", flush=True)
    finally:
        shell("cmd", "connectivity", "airplane-mode", "enable" if original == "1" else "disable")
        for key, value in (("screen_off_timeout", timeout), ("font_scale", font)):
            if value == "null":
                shell("settings", "delete", "system", key)
            else:
                shell("settings", "put", "system", key, value)
    if args.calibrate:
        write("calibration.json", calibrate(list(results.values())))
        excessive = excessive_startups(list(results.values()))
        frozen = frozen_charts(results.values())
        write("verdict.json", {"mode": "calibration", "status": "FAIL" if excessive or frozen else "PASS",
                               "excessiveStartups": excessive, "frozenChartFrames": frozen})
        return int(bool(excessive or frozen))
    candidates = [results["B1"], results["B2"]] if args.reference else [results["B1"]]
    regressions = []
    if args.reference:
        comparison = compare([results[k] for k in ("A1","A2","A3","A4")], candidates)
        write("comparison.json", comparison)
        regressions = [key for key, row in comparison.items() if row["regression"]]
    excessive = excessive_startups(candidates)
    frozen = frozen_charts(candidates)
    passed = not (excessive or regressions or frozen)
    write("verdict.json", {"status": "PASS" if passed else "FAIL", "excessiveStartups": excessive,
                           "relativeRegressions": regressions, "frozenChartFrames": frozen})
    return int(not passed)


if __name__ == "__main__":
    raise SystemExit(main())
