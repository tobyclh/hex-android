"""Measure live previews from Hex recording TXT files, one recording per file.

Snapshot starts at 'queued'. Accepted means compose accepted=true after a
preview offer, not a screen repaint. Audio age runs from the last decoded
sample, interpolated within the microphone read that contains it. This is
not a word timestamp. Gaps include pauses and manual edits. Requests are
grouped by snapshot time in thirds of each capture. Samples are pooled
across files, so longer recordings contribute more observations.

Example: python3 live_latency.py new/*.txt --baseline old/*.txt --max-regression-pct 15
"""
import argparse
import bisect
import json
import math
import statistics
from collections import defaultdict
from pathlib import Path

PHASES = ("early", "middle", "late")
METRICS = ("snapshot", "age", "gap", "queue", "editor", "native", "mel",
           "encoder", "prefill", "generation", "decoder", "cleanup", "vad")


def digits(value):
    return int(value) if value.isascii() and value.isdigit() and len(value) <= 19 else None


def number(fields, name):
    return digits(fields.get(name, ""))


def trace(lines):
    """Return (phase, metric, ms) samples. Ignore missing timings, never impute zero."""
    reads, samples = [], []
    queued, ends = {}, {}
    rate, start, finish = 16000, None, None
    offer = previous = None

    def add(snapshot, metric, ns):
        if ns >= 0:
            samples.append((snapshot, metric, ns / 1e6))

    for line in lines:
        parts = line.partition(" text=")[0].split()
        if len(parts) < 2 or digits(parts[0]) is None:
            continue
        time, event = int(parts[0]), parts[1]
        fields = dict(item.split("=", 1) for item in parts[2:] if "=" in item)
        request = fields.get("request", "")
        if event == "start":
            rate = number(fields, "rate") or rate
        elif event == "capture_start":
            start = time
        elif event == "read":
            end = number(fields, "end")
            count = number(fields, "n")
            if end and count and (not reads or reads[-1][0] < end):
                reads.append((end, time, count))
        elif event == "capture_end":
            finish = time
        elif event == "final_offer":
            offer = None
        elif event == "compose" and offer is not None:
            key, offered = offer
            offer = None
            if fields.get("accepted") != "true" or key not in queued:
                continue
            snapshot = queued[key]
            add(snapshot, "snapshot", time - snapshot)
            add(snapshot, "editor", time - offered)
            if previous is not None:
                add(snapshot, "gap", time - previous)
            previous = time
            end = ends.get(key)
            if end:
                i = bisect.bisect_left(reads, (end,))
                if i < len(reads):
                    last, timestamp, count = reads[i]
                    if last - count < end:
                        add(snapshot, "age", time - timestamp + (last - end) * 1e9 / rate)
        elif event == "preview_offer":
            offer = (request, time)
        elif request.startswith("p"):
            snapshot = queued.get(request, time)
            if event == "queued":
                queued[request] = time
            elif event == "dequeued" and request in queued:
                add(snapshot, "queue", time - snapshot)
            elif event == "infer_start":
                # A multi-pass request only publishes its last pass. Legacy
                # sliding windows have relative endpoints, use snapshot size.
                ends[request] = (digits(request[1:]) if fields.get("pass") == "window"
                                 else number(fields, "end"))
            elif event in ("native", "cleanup", "vad", "boundary"):
                ns = number(fields, "duration_ns" if event == "native" else "ns")
                if ns is not None:
                    add(snapshot, "vad" if event == "boundary" else event, ns)
            elif event == "stages":
                stage = {k: number(fields, k + "_ms") for k in ("mel", "encoder", "prefill", "decoder")}
                # decoder_ms includes prefill_ms. Generation is the remainder.
                if None not in (stage["decoder"], stage["prefill"]):
                    stage["generation"] = stage["decoder"] - stage["prefill"]
                for name, ms in stage.items():
                    if ms is not None:
                        add(snapshot, name, ms * 1e6)

    if start is None:
        start = max(0, reads[0][1] - reads[0][2] * 1e9 / rate) if reads else 0
    if finish is None:
        finish = reads[-1][1] if reads else max(queued.values(), default=0)
    for time, metric, value in samples:
        index = int(3 * (time - start) / max(1, finish - start))
        yield PHASES[min(2, max(0, index))], metric, value


def summarize(values):
    p90 = statistics.quantiles(values, n=10, method="inclusive")[8] if len(values) > 1 else values[0]
    return dict(n=len(values), median=round(statistics.median(values), 3),
                p90=round(p90, 3), maximum=round(max(values), 3), total=round(sum(values), 3))


def report(paths):
    groups = {name: defaultdict(list) for name in ("all", *PHASES)}
    accepted = 0
    for path in paths:
        with path.open(encoding="utf-8", errors="replace") as source:
            before = len(groups["all"]["snapshot"])
            for phase, name, ms in trace(source):
                groups["all"][name].append(ms)
                groups[phase][name].append(ms)
            accepted += len(groups["all"]["snapshot"]) > before
    result = dict(files=len(paths), files_with_accepted=accepted)
    for phase, metrics in groups.items():
        result[phase] = {k: summarize(metrics[k]) for k in METRICS if metrics.get(k)}
    return result


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__,
                                     formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("files", type=Path, nargs="+")
    parser.add_argument("--baseline", type=Path, nargs="+")
    parser.add_argument("--metric", choices=METRICS, default="snapshot", help="p90 to compare or gate")
    parser.add_argument("--phase", choices=("all", *PHASES), default="all",
                        help="Limit p90 checks to this third of each capture")
    parser.add_argument("--max-p90-ms", type=float)
    parser.add_argument("--max-regression-pct", type=float)
    parser.add_argument("--json", action="store_true")
    args = parser.parse_args(argv)
    if args.max_regression_pct is not None and not args.baseline:
        parser.error("--max-regression-pct requires --baseline")
    for limit in (args.max_p90_ms, args.max_regression_pct):
        if limit is not None and (not math.isfinite(limit) or limit < 0):
            parser.error("thresholds must be finite and nonnegative")
    try:
        reports = {"candidate": report(args.files)}
        if args.baseline:
            reports["baseline"] = report(args.baseline)
    except OSError:
        parser.error("cannot read a trace")
    if args.json:
        print(json.dumps(reports, indent=2))
    else:
        for label, result in reports.items():
            print(f"{label}  {result['files_with_accepted']}/{result['files']} files with accepted previews")
            print("phase   metric          n    median       p90       max     total  (ms)")
            for phase in ("all", *PHASES):
                for name, row in result[phase].items():
                    print(f"{phase:7} {name:10} {row['n']:6} {row['median']:9.2f} {row['p90']:9.2f}"
                          f" {row['maximum']:9.2f} {row['total']:9.2f}")
            print("Decoder includes prefill and generation. Native includes all inference stages.")
    if any(args.metric not in data[args.phase] for data in reports.values()):
        parser.error(f"no {args.phase} {args.metric} samples in a requested group")
    value = reports["candidate"][args.phase][args.metric]["p90"]
    failed = args.max_p90_ms is not None and value > args.max_p90_ms
    if args.baseline:
        old = reports["baseline"][args.phase][args.metric]["p90"]
        if not args.json:
            print(f"{args.phase} {args.metric} p90 change {value - old:+.3f} ms")
        if args.max_regression_pct is not None:
            failed |= value > old * (1 + args.max_regression_pct / 100)
    return int(failed)


if __name__ == "__main__":
    raise SystemExit(main())
