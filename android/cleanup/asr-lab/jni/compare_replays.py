"""Compare private paced Qwen Replay logs without printing transcript content."""
from pathlib import Path
import re
import statistics
import sys


def parse(path):
    lines = Path(path).read_text().splitlines()
    previews = []
    final = None
    for line in lines:
        parts = line.split()
        if parts[:1] == ["partial"] and int(parts[3]):
            previews.append((float(parts[1]), float(parts[2])))
        if line.startswith("final "):
            match = re.fullmatch(r"final ([0-9.]+) wait [-0-9.]+ lag ([0-9.]+) (.+)", line)
            if match is None or match[3] == "null":
                raise ValueError(f"{path}: missing paced final")
            duration, lag, final = match.groups()
    if not previews or not final or "released" not in lines:
        raise ValueError(f"{path}: incomplete Qwen run")
    delays = [done - start for start, done in previews]
    print(f"{Path(path).name}: {len(delays)} partials, first {previews[0][1]:.2f}s, "
          f"median decode {statistics.median(delays):.2f}s, stop lag {lag}s")
    return duration, final


if __name__ == "__main__":
    if len(sys.argv) < 3:
        raise SystemExit("Usage: compare_replays.py reference.log candidate.log [...]")
    reference = parse(sys.argv[1])
    differences = 0
    for filename in sys.argv[2:]:
        compared = parse(filename)
        if compared[0] != reference[0]:
            raise ValueError("different audio durations")
        same = compared[1] == reference[1]
        differences += not same
        print("Final matches reference" if same else "Final differs from reference")
    sys.exit(bool(differences))
