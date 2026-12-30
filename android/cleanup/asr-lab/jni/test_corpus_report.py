import hashlib
import json
import unittest
from pathlib import Path
from tempfile import TemporaryDirectory

from corpus_report import agreements, history, read_results, report, regressions


def row(job, name, mode, seconds=1, elapsed=1, raw="Hello", formatted="Hello.", status="ok"):
    ns = int(elapsed * 1e9)
    fields = [job, name, mode, 25, 16000 * seconds, 1, 16000 * seconds,
              ns, ns, ns, 1000, status, raw, formatted]
    return "\t".join(map(str, fields)) + "\n"


class CorpusReportTest(unittest.TestCase):
    def setUp(self):
        temp = TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.root = Path(temp.name)
        self.results = self.root / "results.tsv"
        self.meta = {
            "a": dict(source="phone", path="original/alpha.wav", seconds=1),
            "b": dict(source="tablet", path="original/beta.wav", seconds=3),
        }
        self.save_meta()

    def save_meta(self):
        (self.root / "meta.json").write_text(json.dumps(self.meta))

    def test_order_independent_pairing_weights_time_by_audio(self):
        self.results.write_text(row(1, "a", "short") + row(2, "a", "long", elapsed=0.5) +
                                row(3, "b", "long", 3, 2) + row(4, "b", "short", 3, 1))
        groups = report(self.root)["groups"]
        self.assertEqual(groups["tablet"]["both_ok"], 1)
        self.assertEqual(groups["all"]["long_faster"], 1)
        speed = groups["all"]["results"]["short"]["speed"]
        self.assertEqual(speed["asr_rtf"], 0.5)
        self.assertEqual(speed["clip_rtf"]["p90"], 0.1 * (1 / 3) + 0.9)

    def test_incomplete_line_and_unpaired_recording_are_not_scored(self):
        self.results.write_bytes((row(1, "a", "short") + row(2, "a", "long") +
                                  row(3, "b", "short", 3)).encode() + b"4\tb\tlong\t\xe2")
        data = report(self.root)
        self.assertTrue(data["unfinished_line"])
        self.assertEqual((data["completed_jobs"], data["expected_jobs"]), (3, 4))
        self.assertEqual(data["groups"]["all"]["paired"], 1)
        self.assertEqual(data["groups"]["all"]["results"]["short"]["speed"]["audio_s"], 1)

    def test_reject_corruption_without_exposing_transcript(self):
        original = row(1, "a", "short")
        for bad in [original, row(2, "a", "short"), row(1, "a", "long"),
                    row(2, "b", "long", 2), "bad\tprivate text\n"]:
            self.results.write_text(original + bad)
            with self.assertRaisesRegex(ValueError, "invalid or duplicate result on line 2$"):
                read_results(self.results, self.meta)

    def test_edited_reference_is_combined_per_recording(self):
        self.meta["a"] = dict(source="reviewed", path="/original/talk.m4a.wav", seconds=1)
        self.save_meta()
        refs = self.root / "reviewed.jsonl"
        segments = [dict(file="talk.m4a", start_ms=start, reference=text,
                         keep=["Vulkan"], drop=["Vulcan"]) for start, text in [(400, "Vulkan."), (0, "Use")]]
        refs.write_text("".join(json.dumps(item) + "\n" for item in segments))
        self.results.write_text(row(1, "a", "short", raw="Use Vulcan", formatted="use Vulkan!") +
                                row(2, "a", "long", raw="", formatted="", status="empty"))
        group = report(self.root, refs)["groups"]["all"]
        self.assertEqual(group["both_ok"], 0)
        self.assertEqual(group["results"]["long"]["status"], {"empty": 1})
        scores = group["comparisons"]["reviewed"]
        self.assertEqual(scores["short"]["raw"]["normalized_wer"], 0.5)
        self.assertEqual(scores["short"]["formatted"]["exact"], 1)
        self.assertEqual(scores["short"]["formatted"]["keep"], {"hits": 1, "checked": 1})
        self.assertEqual(scores["short"]["raw"]["drop"], {"hits": 1, "checked": 1})
        self.assertEqual(scores["long"]["formatted"]["edits"], 2)
        self.assertNotIn("Vulkan", json.dumps(group))

    def test_final_and_preview_proxies_are_distinct(self):
        trace = ("1 result request=p200 text=earlier\n2 result request=p300 text=last\n"
                 "3 result request=p400 text=null\n4 send_visible\n")
        self.assertEqual(history(trace), {"preview_only": "last"})
        trace += "5 result request=f500 text=raw draft\n6 final_offer request=f500 text=Final.\n"
        self.assertEqual(history(trace), {"final_raw": "raw draft", "final_offer": "Final."})
        (self.root / "phone").mkdir()
        (self.root / "phone/alpha.txt").write_text(trace)
        self.results.write_text(row(1, "a", "short", raw="RAW draft", formatted="Final!") +
                                row(2, "a", "long", raw="", formatted="", status="silence"))
        comparisons = report(self.root)["groups"]["phone"]["comparisons"]
        self.assertEqual(comparisons["final_raw"]["short"]["raw"]["exact"], 1)
        self.assertEqual(comparisons["final_offer"]["short"]["formatted"]["exact"], 1)
        self.assertEqual(comparisons["final_offer"]["long"]["formatted"]["edits"], 1)

    def test_missing_speech_and_false_transcripts_on_silence(self):
        (self.root / "references.json").write_text(json.dumps({"a": "Test GPU", "b": ""}))
        self.results.write_text(row(1, "a", "short", raw="Test GPU") +
                                row(2, "a", "long", raw="", status="empty") +
                                row(3, "b", "long", 3, raw="Vulkan") +
                                row(4, "b", "short", 3, raw="", status="silence"))
        scores = report(self.root)["groups"]["all"]["comparisons"]["listening"]
        self.assertEqual(scores["long"]["raw"]["normalized_wer"], 1.5)
        self.assertEqual(scores["long"]["raw"]["speech"]["missing"], 1)
        self.assertEqual(scores["long"]["raw"]["silence"]["with_text"], 1)
        self.assertEqual(scores["short"]["raw"]["normalized_wer"], 0)
        self.assertNotIn("Test GPU", json.dumps(scores))

    def test_word_budget_cannot_mask_silence_or_dropped_speech_regressions(self):
        (self.root / "references.json").write_text(json.dumps({"a": "Hello", "b": ""}))
        self.results.write_text(row(1, "a", "short", raw="Many many wrong words") +
                                row(2, "a", "long", raw="", status="empty") +
                                row(3, "b", "long", 3, raw="Hello") +
                                row(4, "b", "short", 3, raw="", status="silence"))
        data = report(self.root)
        self.assertEqual(regressions(data, wer_points=0),
                         ["more speech clips returned no words", "more silent clips returned words"])
        for invalid in [-1, float("nan"), float("inf")]:
            self.assertTrue(regressions(data, rtf_pct=invalid))

    def test_regression_gates_require_complete_pairs_and_listening_references(self):
        self.results.write_text(row(1, "a", "short"))
        self.assertTrue(regressions(report(self.root), rtf_pct=10))
        self.results.write_text(row(1, "a", "short") + row(2, "a", "long", elapsed=2, raw="Goodbye") +
                                row(3, "b", "long", 3) + row(4, "b", "short", 3))
        self.assertTrue(regressions(report(self.root), wer_points=0))
        (self.root / "references.json").write_text(json.dumps({"a": "Hello", "b": "Hello"}))
        data = report(self.root)
        self.assertEqual(len(regressions(data, rtf_pct=10, wer_points=5)), 2)
        self.assertFalse(regressions(data, rtf_pct=50, wer_points=50))
        self.assertFalse(regressions(data))

    def test_apk_comparison_requires_identical_audio_and_prompt(self):
        newer = self.root / "other"
        pcm = bytes(32000)
        self.meta = {"a.raw": dict(source="phone", path="a.wav", seconds=1,
                                   sha256=hashlib.sha256(pcm).hexdigest())}
        for path in (self.root, newer):
            (path / "input").mkdir(parents=True)
            (path / "input/a.raw").write_bytes(pcm)
            (path / "input/short").write_bytes(b"GPU")
            (path / "meta.json").write_text(json.dumps(self.meta))
        self.results.write_text(row(1, "a.raw", "long", elapsed=5) + row(2, "a.raw", "short"))
        (self.root / "references.json").write_text(json.dumps({"a.raw": "Hello"}))
        (newer / "results.tsv").write_text(row(2, "a.raw", "short", elapsed=2, raw="Goodbye"))

        def compare():
            return report(self.root, candidate=newer, prompt="short")

        data = compare()
        self.assertEqual(data["completed_jobs"], 2)
        self.assertEqual(regressions(data, rtf_pct=10, wer_points=5),
                         ["candidate exceeded ASR time budget", "candidate exceeded word error budget"])
        with self.assertRaisesRegex(ValueError, "token count"):
            report(self.root, candidate=newer, prompt="short", parakeet=True)
        native = row(2, "a.raw", "short").replace("\t25\t", "\t0\t")
        (newer / "results.tsv").write_text(native)
        with self.assertRaisesRegex(ValueError, "token count"):
            compare()
        self.assertEqual(report(self.root, candidate=newer, prompt="short", parakeet=True)["completed_jobs"], 2)
        (newer / "results.tsv").write_text(row(1, "a.raw", "long"))
        self.assertEqual(regressions(compare(), rtf_pct=10), ["incomplete paired run"])
        (newer / "input/short").write_bytes(b"CPU")
        with self.assertRaisesRegex(ValueError, "prompt bytes"):
            compare()
        (newer / "input/short").write_bytes(b"GPU")
        (newer / "input/a.raw").write_bytes(bytes([1]) * len(pcm))
        with self.assertRaisesRegex(ValueError, "PCM bytes"):
            compare()

    def test_normalization_and_insertions(self):
        scores = agreements([("We’ll test.", "We'll TEST!"), ("one", "one two three"), ("", "extra")])
        self.assertEqual((scores["edits"], scores["words"], scores["exact"]), (3, 3, 1))
        self.assertIsNone(agreements([("", "extra")])["normalized_wer"])


if __name__ == "__main__":
    unittest.main()
