"""Run the same decoder as Android against local JSONL. Keep review output private."""
import json, pathlib, subprocess, sys, time
base = pathlib.Path(__file__).resolve().parent
for model in sys.argv[2:]:
    decoder = subprocess.Popen([base.parent/'app/build/holiday/holiday',model],
        stdin=subprocess.PIPE, stdout=subprocess.PIPE, text=True)
    for line in pathlib.Path(sys.argv[1]).read_text().splitlines():
        row = json.loads(line)
        text = ' '.join(row['text'].split())
        terms = ', '.join(row.get('terms', []))
        assert not any(c in terms+text for c in ['\n','\t','<|'])
        start = time.monotonic()
        print(terms, text, sep='\t', file=decoder.stdin, flush=True)
        reply = decoder.stdout.readline()
        if not reply: raise RuntimeError('decoder stopped')
        out = reply.strip()
        missing = [k for k in row.get('keep', []) if k.lower() not in out.lower()]
        extra = [k for k in row.get('drop', []) if k.lower() in out.lower()]
        print(json.dumps(dict(model=pathlib.Path(model).name,seconds=round(time.monotonic()-start,2),
            output=out, reference=row.get('reference'), missing=missing, extra=extra),ensure_ascii=False),flush=True)
    decoder.stdin.close()
    if decoder.wait(): raise RuntimeError("decoder failed")
