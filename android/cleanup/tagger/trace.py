"""Convert Hex TXT logs to ReplayProse stdin. Output contains private speech."""

import sys


def hypotheses(lines):
    seals = {}
    chunks = []
    pauses = set()
    boundaries = set()
    previous_seal = None
    for line in lines:
        header, _, text = line.rstrip("\r\n").partition(" text=")
        parts = header.split()
        if len(parts) < 2 or not parts[0].isdigit():
            continue
        fields = dict(p.split("=", 1) for p in parts[2:] if "=" in p)
        event = parts[1]
        key = fields.get("request"), fields.get("pass")
        if event == "boundary" and fields.get("cut", "0") != "0":
            # A Silero gap can keep all samples, with no skip_silence.
            boundaries.add((fields.get("request"), fields["cut"]))
        elif event == "infer_start" and fields.get("kind") == "seal":
            seals[key] = fields.get("end")
        elif event == "infer_end" and key in seals and text not in ("", "null"):
            chunks.append(text.strip())
            previous_seal = (fields.get("request"), seals.pop(key))
            if previous_seal in boundaries:
                pauses.add(len(chunks) - 1)
        elif event == "skip_silence" and previous_seal == (fields.get("request"), fields.get("first")):
            pauses.add(len(chunks) - 1)
        elif event == "result" and text not in ("", "null"):
            joined = " ".join(chunks)
            if chunks and (text == joined or text.startswith(joined + " ")):
                tail = text[len(joined):].strip()
                text = "".join(word + (" " if i in pauses else "\t")
                               for i, word in enumerate(chunks)) + tail
            yield text.rstrip()


if __name__ == "__main__":
    for path in sys.argv[1:]:
        with open(path, encoding="utf-8") as trace:
            for result in hypotheses(trace):
                print(result)
        print()
