"""Aggregate ggml split diagnostics and Vulkan timestamps, omitting transcript text."""
import collections
import csv
import re
import sys


def summarize(lines):
    kernels = collections.defaultdict(float)
    splits = collections.defaultdict(lambda: [0, 0, 0, 0])
    for line in lines:
        if line.startswith("SPLIT "):
            _, backend, nodes, size, prep, compute, _ = line.split()
            stats = splits[backend]
            stats[0] += int(nodes)
            stats[1] += int(size)
            stats[2] += int(prep)
            stats[3] += int(compute)
        match = re.match(r"(.+): \d+ x \S+ us = (\S+) us", line)
        if match:
            kernels[match[1]] += float(match[2])
    return splits, kernels


if __name__ == "__main__":
    writer = csv.writer(sys.stdout)
    writer.writerow(["file", "backend", "operation", "nodes", "bytes", "input_ms", "compute_ms"])
    for path in sys.argv[1:]:
        with open(path) as f:
            splits, kernels = summarize(f)
        for backend, (nodes, size, prep, compute) in splits.items():
            writer.writerow([path, backend, "splits", nodes, size, prep/1000, compute/1000])
        for op, time in sorted(kernels.items(), key=lambda item: -item[1]):
            writer.writerow([path, "Vulkan", op, "", "", "", round(time/1000, 4)])
