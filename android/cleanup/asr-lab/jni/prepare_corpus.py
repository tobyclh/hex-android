"""Build a private paired Qwen evaluation directory from captured 16 kHz WAVs."""
import argparse
import hashlib
import json
import os
from pathlib import Path
import random
import shutil
import wave


def prepare(root, sources, short, long, seed):
    """Freeze the clip order, prompts and PCM. Refuse to mix runs or overwrite data."""
    if not sources or len({label for label, _ in sources}) != len(sources):
        raise ValueError("each recording directory needs its own label")
    entries = []
    for label, folder in sources:
        if not label.isidentifier() or label == "input":
            raise ValueError("use a short unique source name")
        files = sorted(folder.glob("*.wav"))
        if not files:
            raise ValueError(f"no WAVs in {label}")
        entries.extend((label, path) for path in files)
    random.Random(seed).shuffle(entries)
    root.mkdir(mode=0o700)
    inputs = root / "input"
    inputs.mkdir(mode=0o700)
    for key, value in [("short", short), ("long", long)]:
        text = value.read_text(encoding="utf-8").strip()
        if "\n" in text or "\r" in text or "<|" in text:
            raise ValueError("expected a single line of plain hints")
        (inputs / key).write_bytes(text.encode())
    meta = {}
    jobs = []
    seen = set()
    for label, path in entries:
        with wave.open(str(path)) as source:
            frames = source.getnframes()
            if (source.getnchannels(), source.getsampwidth(), source.getframerate()) != (1, 2, 16000):
                raise ValueError("expected mono 16 kHz signed 16-bit WAV")
            pcm = source.readframes(frames)
        if not frames or len(pcm) != 2 * frames:
            raise ValueError("empty or truncated WAV")
        digest = hashlib.sha256(pcm).hexdigest()
        if digest in seen:
            continue
        seen.add(digest)
        name = f"{len(meta):03d}.raw"
        meta[name] = dict(path=str(path.resolve()), source=label, seconds=frames/16000, sha256=digest)
        (inputs / name).write_bytes(pcm)
        trace = path.with_suffix(".txt")
        if trace.is_file():
            (root / label).mkdir(mode=0o700, exist_ok=True)
            shutil.copyfile(trace, root / label / trace.name)
        for prompt in (("short", "long") if len(meta) % 2 else ("long", "short")):
            jobs.append(f"{len(jobs)+1}\t{name}\t{prompt}\n")
    (root / "meta.json").write_text(json.dumps(meta, indent=2))
    (inputs / "jobs").write_text("".join(jobs))
    print(f"{len(entries)} WAVs, {len(meta)} unique, {len(jobs)} jobs")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("output", type=Path)
    parser.add_argument("--source", action="append", nargs=2, metavar=("LABEL", "DIRECTORY"), required=True)
    parser.add_argument("--short", type=Path, required=True)
    parser.add_argument("--long", type=Path, required=True)
    parser.add_argument("--seed", type=int, default=42)
    args = parser.parse_args()
    os.umask(0o077)
    prepare(args.output, [(label, Path(path)) for label, path in args.source], args.short, args.long, args.seed)
