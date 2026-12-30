import json
from pathlib import Path
import tempfile
import unittest
import wave

from prepare_corpus import prepare


class Preparation(unittest.TestCase):
    def test_duplicate_audio_is_run_once_and_order_is_balanced(self):
        with tempfile.TemporaryDirectory() as temp:
            base = Path(temp)
            clips = base / "test"
            clips.mkdir()
            for idx, sample in enumerate([0, 1, 1]):
                with wave.open(str(clips / f"{idx}.wav"), "wb") as out:
                    out.setparams((1, 2, 16000, 0, "NONE", ""))
                    out.writeframes(bytes([sample, 0])*16000)
            prompt = base / "terms"
            prompt.write_text("GPU, Vulkan\n")
            root = base / "run"
            args = (root, [("test", clips)], prompt, prompt, 7)
            prepare(*args)
            with self.assertRaises(FileExistsError):
                prepare(*args)
            self.assertEqual(len(json.loads((root / "meta.json").read_text())), 2)
            lines = (root / "input/jobs").read_text().splitlines()
            self.assertEqual([line.split("\t")[2] for line in lines], ["short", "long", "long", "short"])
            self.assertEqual((root / "input/long").read_text(), "GPU, Vulkan")
            self.assertEqual((root / "input/000.raw").stat().st_size, 32000)


if __name__ == "__main__":
    unittest.main()
