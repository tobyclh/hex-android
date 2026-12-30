"""Print one CSV row per inference attempt from a Hex recording trace."""
import bisect
import csv
import sys
from collections import defaultdict


STAGES = "mel_ms encoder_ms prefill_ms decoder_ms prefix_tokens tokens threads".split()
PROSE = "cleanup_ms tagger_calls cached_blocks fallback_blocks vetoed_blocks".split()
ATTEMPT = ["attempt", "prompt_tokens"]


def rows(lines):
    reads, requests, passes = [], defaultdict(dict), {}
    current = None
    stop = None
    for line in lines:
        parts = line.partition(" text=")[0].split()
        if len(parts) < 2 or not parts[0].isdigit():
            continue
        t, event = int(parts[0]), parts[1]
        fields = dict(item.split("=", 1) for item in parts[2:] if "=" in item)
        request = fields.get("request")
        if event == "read" and int(fields["n"]) > 0:
            reads.append((int(fields["end"]), t))
        elif event in ("stop_requested", "auto_stop"):
            stop = t
        elif event == "capture_end" and stop is None:
            stop = t
        elif event == "infer_start":
            key = request, fields["pass"]
            passes[key] = [dict(fields, start=t)]
            requests[request]["pass"] = passes[key]
        elif event == "prompt" and "pass" in requests[request]:
            attempts = requests[request]["pass"]
            if "prompt_tokens" in attempts[-1]:
                # A retry shares the pass and audio range. Split at the
                # next prompt so total inference time remains additive.
                attempts[-1]["finish"] = t
                first = attempts[0]
                attempts.append(dict(kind=first["kind"], first=first["first"], end=first["end"], start=t))
            attempts[-1]["prompt_tokens"] = fields.get("tokens", "")
        elif event == "stages" and "pass" in requests[request]:
            requests[request]["pass"][-1].update({key: fields.get(key, "") for key in STAGES})
        elif event == "infer_end":
            passes[request, fields["pass"]][-1]["finish"] = t
        elif event in ("native_start", "native_end"):
            requests[request]["pass"][-1][event] = t
        elif event in ("queued", "dequeued", "result"):
            requests[request][event] = t
        elif event == "cleanup":
            requests[request]["cleanup"] = fields
        elif event in ("preview_offer", "final_offer"):
            current = requests[request]
            current["offer"] = t
        elif event == "compose" and fields.get("accepted") == "true" and current:
            current["accepted"] = t

    def ms(end, start=0):
        if end is not None and start is not None:
            return round((end - start) / 1e6, 4)
        return ""

    for (request, number), attempts in passes.items():
        r = requests[request]
        index = bisect.bisect_left(reads, (int(attempts[0]["end"]),))
        ready = reads[index][1] if index < len(reads) else None
        cleanup = r.get("cleanup", {})
        for attempt, p in enumerate(attempts, 1):
            yield [request, number, p["kind"], p["first"], p["end"], ms(ready),
                   ms(r.get("queued")), ms(r.get("dequeued"), r.get("queued")),
                   ms(p["start"]), ms(p.get("finish")), ms(p.get("finish"), p["start"]),
                   ms(p.get("native_start")), ms(p.get("native_end"), p.get("native_start")),
                   ms(p.get("finish"), ready), ms(r.get("result")), ms(r.get("offer")),
                   ms(r.get("accepted")), ms(r.get("offer"), ready),
                   ms(r.get("offer"), stop) if request.startswith("f") else "",
                   *(p.get(key, "") for key in STAGES),
                   ms(int(cleanup["ns"])) if "ns" in cleanup else "",
                   *(cleanup.get(key, "") for key in ("calls", "cached", "fallback", "vetoed")),
                   attempt, p.get("prompt_tokens", "")]


if __name__ == "__main__":
    writer = csv.writer(sys.stdout)
    writer.writerow("request pass kind first end ready_ms queued_ms queue_wait_ms start_ms finish_ms "
                    "inference_ms native_start_ms native_ms ready_to_finish_ms result_ms offer_ms "
                    "compose_accepted_ms ready_to_offer_ms stop_to_offer_ms".split() + STAGES + PROSE + ATTEMPT)
    with open(sys.argv[1], encoding="utf-8") as trace:
        writer.writerows(rows(trace))
