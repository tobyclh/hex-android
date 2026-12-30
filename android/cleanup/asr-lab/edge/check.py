"""Compare full windowed replay and incremental replay from experiments.sh."""
import re
import sys
from pathlib import Path

def parse(section):
    pattern = r'^(\S+\.wav) ([\d.]+) (\d+) (.*)$'
    return [(wav, float(t), text.strip()) for wav,t,rss,text in re.findall(pattern, section, re.M)]

def compare(path):
    log = path.read_text()
    hybrid, rest = log.split('\nwindow\n')
    first, cached = rest.split('\ncached\n')
    baseline, incremental = parse(first), parse(cached)
    if [r[0] for r in baseline] != ['10.wav','16.5.wav','pack-22.86.wav']:
        raise ValueError(f'{path}: incomplete baseline')
    if any(not r[2] for r in baseline) or [(w,s) for w,_,s in baseline] != [(w,s) for w,_,s in incremental]:
        raise ValueError(f'{path}: missing or changed text')
    if not re.search(r'window_hits=[1-9]',cached) or not re.search(r'prefix_kv=[1-9]',cached):
        raise ValueError(f'{path}: no cache reuse')
    print(path, 'hybrid empty output', [w for w,_,s in parse(hybrid) if not s])
    for (wav, before, _), (_, after, _) in zip(baseline,incremental):
        print(f'{wav}: {before:.3f} -> {after:.3f} s, identical text')

if __name__ == '__main__':
    for name in sys.argv[1:]:
        compare(Path(name))
