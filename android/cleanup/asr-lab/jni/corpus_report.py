"""Aggregate unpaced CorpusReplay results without printing prompts or transcripts.

python3 corpus_report.py RUN_DIR --reviewed reviewed.jsonl [--json]
RUN_DIR contains meta.json, results.tsv and optionally archived traces under
SOURCE/<original basename>.txt. meta.json maps each raw filename to source,
seconds and the original WAV path. The source is the recording's origin.
Optional references.json maps raw filenames to near-verbatim text, "" for
confirmed silence and null for audio that cannot be scored.
Deltas are long minus short, or candidate minus baseline with --candidate.
Use --candidate RUN_DIR --prompt short to compare builds on the same inputs. A final line still being written is ignored.
"""
import argparse
import hashlib
import json
import math
import re
import statistics
import unicodedata
from collections import Counter, defaultdict
from dataclasses import dataclass
from pathlib import Path

PROMPTS = ("short", "long")
BUILDS = ("baseline", "candidate")


@dataclass(frozen=True)
class Result:
    job: int
    tokens: int
    samples: int
    calls: int
    submitted: int
    native_ns: int
    max_ns: int
    asr_ns: int
    cleanup_ns: int
    status: str
    raw: str
    formatted: str

    @property
    def rtf(self):
        return self.asr_ns / 1e9 / (self.samples / 16000)


def read_results(path, meta):
    rows = defaultdict(dict)
    seen = set()
    partial = False
    with path.open("rb") as stream:
        for number, line in enumerate(stream, 1):
            if not line.endswith(b"\n"):
                partial = True
                break
            try:
                job, name, mode, *fields = line.rstrip(b"\r\n").decode().split("\t")
                item = Result(int(job), *map(int, fields[:8]), *fields[8:])
                seconds = meta[name]["seconds"]
                if (mode not in PROMPTS or mode in rows[name] or item.job in seen or
                        item.status not in ("ok", "empty", "silence") or
                        item.samples <= 0 or abs(item.samples - seconds * 16000) > 0.5 or
                        min(item.tokens, item.calls, item.submitted, item.native_ns, item.max_ns,
                            item.asr_ns, item.cleanup_ns) < 0 or
                        not item.max_ns <= item.native_ns <= item.asr_ns):
                    raise ValueError
            except (KeyError, TypeError, ValueError):
                raise ValueError(f"invalid or duplicate result on line {number}") from None
            seen.add(item.job)
            rows[name][mode] = item
    return rows, partial


def words(text):
    text = unicodedata.normalize("NFKC", text).casefold().replace("’", "'")
    return re.findall(r"\w+(?:'\w+)*", text)


def distance(ref, hyp):
    """Unit-cost word Levenshtein distance, with linear working memory."""
    if len(ref) < len(hyp):
        ref, hyp = hyp, ref
    prev = list(range(len(hyp) + 1))
    for i, a in enumerate(ref, 1):
        row = [i]
        for j, b in enumerate(hyp, 1):
            row.append(min(prev[j] + 1, row[-1] + 1, prev[j - 1] + (a != b)))
        prev = row
    return prev[-1]


def agreements(pairs):
    total = edits = same = 0
    for ref, hyp in pairs:
        a, b = words(ref), words(hyp)
        total += len(a)
        edits += distance(a, b)
        same += a == b
    return dict(n=len(pairs), words=total, edits=edits, exact=same,
                normalized_wer=edits / total if total else None)


def history(trace):
    """Raw final ASR, the formatted offer, or the final available preview only."""
    found = {}
    for line in trace.splitlines():
        match = re.match(r"^\d+ (result|final_offer) request=([fp])\d+ text=(.*)$", line)
        if not match:
            continue
        event, request, text = match.groups()
        if text == "null" or not words(text):
            continue
        if event == "final_offer":
            found["final_offer"] = text
        else:
            found["final_raw" if request == "f" else "preview_only"] = text
    if "final_offer" in found or "final_raw" in found:
        found.pop("preview_only", None)
    return found


def references(root, meta, reviewed):
    refs = defaultdict(dict)
    terms = {}
    segments = defaultdict(list)
    if reviewed:
        with reviewed.open() as fp:
            for line in fp:
                row = json.loads(line)
                segments[Path(row["file"]).name].append(row)
    for name, entry in meta.items():
        path = Path(entry["path"])
        if entry["source"] == "reviewed":
            parts = sorted(segments.get(path.stem, []), key=lambda r: r["start_ms"])
            if parts:
                refs["reviewed"][name] = " ".join(r["reference"] for r in parts)
                # Replays only have whole-recording output. One match cannot
                # establish that a word was spoken in every required segment.
                terms[name] = {kind: {term.casefold() for r in parts for term in r[kind]}
                               for kind in ("keep", "drop")}
            continue
        trace = root / entry["source"] / path.with_suffix(".txt").name
        if trace.is_file():
            for kind, text in history(trace.read_text()).items():
                refs[kind][name] = text
    manual = root / "references.json"
    if manual.exists():
        for key, text in json.loads(manual.read_text()).items():
            if key not in meta or not (text is None or isinstance(text, str)):
                raise ValueError("invalid listening reference")
            if text is not None:
                refs["listening"][key] = text
    return refs, terms


def distribution(values):
    if not values:
        return None
    p90 = statistics.quantiles(values, n=10, method="inclusive")[8] if len(values) > 1 else values[0]
    return dict(median=statistics.median(values), p90=p90, maximum=max(values))


def speed(items):
    seconds = sum(r.samples for r in items) / 16000
    asr = sum(r.asr_ns for r in items) / 1e9
    cleanup = sum(r.cleanup_ns for r in items) / 1e9
    native = sum(r.native_ns for r in items) / 1e9
    return dict(n=len(items), audio_s=seconds, submitted_s=sum(r.submitted for r in items) / 16000,
                calls=sum(r.calls for r in items), native_s=native, asr_s=asr, cleanup_s=cleanup,
                native_rtf=native / seconds, asr_rtf=asr / seconds, pipeline_rtf=(asr + cleanup) / seconds,
                clip_rtf=distribution([r.rtf for r in items]),
                worst_call_s=distribution([r.max_ns / 1e9 for r in items]))


def summarize(names, rows, refs, terms, modes):
    paired = [name for name in names if len(rows.get(name, {})) == 2]
    ok = [name for name in paired if all(r.status == "ok" for r in rows[name].values())]
    group = dict(expected=len(names), paired=len(paired), both_ok=len(ok), results={}, comparisons={})
    for mode in modes:
        items = [rows[n][mode] for n in names if mode in rows.get(n, {})]
        group["results"][mode] = dict(completed=len(items), status=dict(Counter(r.status for r in items)),
                                     tokens=sorted({r.tokens for r in items}))
        if ok:
            group["results"][mode]["speed"] = speed([rows[n][mode] for n in ok])
    if ok:
        first, second = modes
        deltas = [rows[n][second].rtf - rows[n][first].rtf for n in ok]
        group["paired_rtf_delta"] = distribution(deltas)
        group[second + "_faster"] = sum(d < 0 for d in deltas)
    for kind, reference in refs.items():
        # Score all completed pairs, including missing text as deletions.
        matched = [name for name in paired if name in reference]
        if not matched:
            continue
        scores = group["comparisons"][kind] = {}
        for mode in modes:
            scores[mode] = {}
            for field in ("raw", "formatted"):
                outputs = {n: getattr(rows[n][mode], field) for n in matched}
                score = agreements([(reference[n], text) for n, text in outputs.items()])
                if kind == "listening":
                    quiet = [n for n in matched if not words(reference[n])]
                    voice = [n for n in matched if words(reference[n])]
                    score["silence"] = dict(n=len(quiet), with_text=sum(bool(words(outputs[n])) for n in quiet))
                    score["speech"] = agreements([(reference[n], outputs[n]) for n in voice])
                    score["speech"]["missing"] = sum(not words(outputs[n]) for n in voice)
                if kind == "reviewed":
                    for key in ("keep", "drop"):
                        hits = [term in text.casefold() for n, text in outputs.items() for term in terms[n][key]]
                        score[key] = dict(hits=sum(hits), checked=len(hits))
                scores[mode][field] = score
    return group


def build_pairs(root, candidate, meta, baseline, prompt, parakeet):
    """Use one frozen corpus and compare only like-for-like replay jobs."""
    other = json.loads((candidate / "meta.json").read_text())
    if meta.keys() != other.keys():
        raise ValueError("recording sets differ")
    if (root / "input" / prompt).read_bytes() != (candidate / "input" / prompt).read_bytes():
        raise ValueError("prompt bytes differ")
    current, partial = read_results(candidate / "results.tsv", other)
    pairs = defaultdict(dict)
    for name in meta:
        if Path(name).name != name or not name.endswith(".raw"):
            raise ValueError("invalid PCM name")
        for mode, folder, table in zip(BUILDS, (root, candidate), (baseline, current)):
            if hashlib.sha256((folder / "input" / name).read_bytes()).hexdigest() != meta[name]["sha256"]:
                raise ValueError("PCM bytes differ from the baseline manifest")
            if prompt in table.get(name, {}):
                pairs[name][mode] = table[name][prompt]
        if len(pairs[name]) == 2:
            expected = 0 if parakeet else pairs[name]["baseline"].tokens
            if pairs[name]["candidate"].tokens != expected:
                raise ValueError("unexpected candidate prompt token count")
    return pairs, partial


def report(root, reviewed=None, *, candidate=None, prompt=None, parakeet=False):
    meta = json.loads((root / "meta.json").read_text())
    rows, partial = read_results(root / "results.tsv", meta)
    modes = PROMPTS
    if candidate is not None:
        if prompt not in PROMPTS:
            raise ValueError("select a fixed prompt for the build comparison")
        rows, interrupted = build_pairs(root, candidate, meta, rows, prompt, parakeet)
        partial |= interrupted
        modes = BUILDS
    refs, terms = references(root, meta, reviewed)
    sources = sorted({entry["source"] for entry in meta.values()})
    groups = {"all": summarize(meta, rows, refs, terms, modes)}
    for source in sources:
        names = [n for n, item in meta.items() if item["source"] == source]
        groups[source] = summarize(names, rows, refs, terms, modes)
    return dict(modes=modes, fixed_prompt=prompt, parakeet_candidate=parakeet, expected_jobs=2 * len(meta), completed_jobs=sum(map(len, rows.values())),
                expected_audio_s=sum(x["seconds"] for x in meta.values()), unfinished_line=partial,
                reference_counts={k: len(v) for k, v in refs.items()}, groups=groups)


def render(data):
    print(f"{data['completed_jobs']}/{data['expected_jobs']} jobs, {data['expected_audio_s']:.1f}s source audio")
    if data["unfinished_line"]:
        print("Ignored unfinished final row.")
    print("Unpaced final passes. Source labels identify recording devices. Speed uses pairs with two successful decodes.")
    for label, group in data["groups"].items():
        print(f"\n{label}  {group['paired']}/{group['expected']} paired, {group['both_ok']} both ok")
        for mode, result in group["results"].items():
            print(f"  {mode}  {result['status']} tokens={result['tokens']}")
            if stats := result.get("speed"):
                print(f"    {stats['audio_s']:.1f}s audio, {stats['asr_s']:.2f}s ASR including "
                      f"{stats['native_s']:.2f}s native, {stats['cleanup_s']:.2f}s cleanup")
                print(f"    ASR RTF {stats['asr_rtf']:.3f}, clip median/p90 "
                      f"{stats['clip_rtf']['median']:.3f}/{stats['clip_rtf']['p90']:.3f}, "
                      f"slowest native call {stats['worst_call_s']['maximum']:.2f}s")
        if group["both_ok"]:
            second = data["modes"][1]
            print(f"  {second.capitalize()} faster on {group[second + '_faster']}/{group['both_ok']}, "
                  f"median paired RTF change {group['paired_rtf_delta']['median']:+.3f}")
    print("\nNormalized word edits divided by reference words, pooled over completed pairs.")
    print("Logs measure ASR disagreement only. Previews can be truncated. Reviewed text is edited, not verbatim.")
    print("Listening uses near-verbatim references. The pooled score includes insertions on silence.")
    print("Keep/drop count case-insensitive substring hits once per distinct target per recording.")
    for kind, scores in data["groups"]["all"]["comparisons"].items():
        for mode, fields in scores.items():
            for field, score in fields.items():
                rate = score["normalized_wer"]
                percent = "n/a" if rate is None else f"{rate:.1%}"
                checks = "".join(f" {key} {score[key]['hits']}/{score[key]['checked']}"
                                 for key in ("keep", "drop") if key in score)
                if kind == "listening":
                    checks = (f" missing speech {score['speech']['missing']}/{score['speech']['n']}"
                              f" silence with text {score['silence']['with_text']}/{score['silence']['n']}")
                print(f"  {kind} {mode} {field}  n={score['n']} edits={score['edits']}/{score['words']} "
                      f"({percent}) exact={score['exact']}{checks}")


def regressions(data, rtf_pct=None, wer_points=None):
    """Optional gates for a complete corpus. Compare the second arm to the first."""
    if rtf_pct is None and wer_points is None:
        return []
    if any(v is not None and (not math.isfinite(v) or v < 0) for v in (rtf_pct, wer_points)):
        return ["thresholds must be finite and nonnegative"]
    if not data["expected_jobs"] or data["unfinished_line"] or data["completed_jobs"] != data["expected_jobs"]:
        return ["incomplete paired run"]
    group = data["groups"]["all"]
    modes = data["modes"]
    errors = []
    if rtf_pct is not None:
        if not group["both_ok"]:
            errors.append("no paired speech timings")
        else:
            old, new = [group["results"][mode]["speed"]["asr_rtf"] for mode in modes]
            if new > old * (1 + rtf_pct / 100):
                errors.append(f"{modes[1]} exceeded ASR time budget")
    if wer_points is not None:
        refs = group["comparisons"].get("listening", {})
        rates = [refs.get(mode, {}).get("raw", {}).get("normalized_wer") for mode in modes]
        if None in rates:
            errors.append("no listening reference words")
        elif rates[1] > rates[0] + wer_points / 100:
            errors.append(f"{modes[1]} exceeded word error budget")
        if refs:
            baseline, candidate = (refs[mode]["raw"] for mode in modes)
            if candidate["speech"]["missing"] > baseline["speech"]["missing"]:
                errors.append("more speech clips returned no words")
            if candidate["silence"]["with_text"] > baseline["silence"]["with_text"]:
                errors.append("more silent clips returned words")
    return errors


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("directory", type=Path)
    parser.add_argument("--reviewed", type=Path)
    parser.add_argument("--parakeet-candidate", action="store_true", help="Expect zero prompt tokens for the Parakeet word list")
    parser.add_argument("--candidate", type=Path, help="Second run directory for an APK comparison")
    parser.add_argument("--prompt", choices=PROMPTS, help="Fixed prompt for both APKs")
    parser.add_argument("--json", action="store_true", help="Print aggregate JSON without transcripts")
    parser.add_argument("--max-rtf-increase-pct", type=float, help="Maximum relative ASR time increase")
    parser.add_argument("--max-wer-increase-pp", type=float, help="Maximum raw WER increase in percentage points")
    args = parser.parse_args()
    if bool(args.candidate) != bool(args.prompt):
        parser.error("use --candidate and --prompt together")
    if args.parakeet_candidate and not args.candidate:
        parser.error("--parakeet-candidate requires --candidate")
    output = report(args.directory, args.reviewed, candidate=args.candidate,
                    prompt=args.prompt, parakeet=args.parakeet_candidate)
    if args.json:
        print(json.dumps(output, indent=2))
    else:
        render(output)
    failures = regressions(output, args.max_rtf_increase_pct, args.max_wer_increase_pp)
    if failures:
        raise SystemExit(", ".join(failures))
