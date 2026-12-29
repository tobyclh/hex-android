"""Prepare private audio for manual reference editing. No uploader or network access."""
import argparse
import json
import pathlib
import subprocess
import tempfile

root = pathlib.Path(__file__).resolve().parent.parent
parser = argparse.ArgumentParser()
parser.add_argument('audio', type=pathlib.Path, nargs='+')
parser.add_argument('--model', type=pathlib.Path, default=root/'app/build/generated/whisper/assets/whisper-tiny.bin')
parser.add_argument('--language', default='en')
parser.add_argument('--terms', default='')
args = parser.parse_args()
for audio in args.audio:
    with tempfile.TemporaryDirectory() as tmp:
        wav = pathlib.Path(tmp)/'audio.wav'
        subprocess.run(['ffmpeg','-v','error','-i',audio,'-vn','-ac','1','-ar','16000','-c:a','pcm_s16le',wav],check=True)
        subprocess.run([root/'app/build/holiday-asr/bin/whisper-cli','-m',args.model,'-l',args.language,
                        '-t','4','-np','-oj','-of',str(wav),'-f',wav], stdout=subprocess.DEVNULL,check=True)
        segments = json.loads(pathlib.Path(str(wav)+'.json').read_text())['transcription']
        group = []
        for seg in segments:
            group.append(seg)
            duration = seg['offsets']['to'] - group[0]['offsets']['from']
            if duration >= 45000 or (duration >= 24000 and seg['text'].rstrip().endswith(('.','?','!'))) or seg is segments[-1]:
                print(json.dumps(dict(file=audio.name,start_ms=group[0]['offsets']['from'],end_ms=seg['offsets']['to'],
                    text=' '.join(s['text'].strip() for s in group),terms=[t.strip() for t in args.terms.split(',') if t.strip()],
                    reference=None,keep=[],drop=[]),ensure_ascii=False))
                group = []
