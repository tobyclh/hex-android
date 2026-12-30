import contextlib
import io
import json
from pathlib import Path
import tempfile
import unittest

from live_latency import main, report, trace


TRACE = """0 start rate=16000
100000000 capture_start
1100000000 read first=0 end=16000 n=16000
1101000000 queued request=p16000 end=16000
1102000000 dequeued request=p16000
1103000000 infer_start request=p16000 pass=1 kind=seal first=0 end=4000
1104000000 prompt request=p16000 pass=1 tokens=1 text=PrivateWord
1105000000 native request=p16000 duration_ns=2000000
1105000000 stages request=p16000 encoder_ms=1 decoder_ms=1 prefill_ms=0
1106000000 infer_start request=p16000 pass=2 kind=preview first=4000 end=14000
1112000000 native request=p16000 duration_ns=6000000
1112000000 stages request=p16000 encoder_ms=2 decoder_ms=4 prefill_ms=3
1113000000 result request=p16000 text=PrivateWord request=p111111
1114000000 cleanup request=p16000 ns=1000000
1115000000 preview_offer request=p16000
1116000000 compose accepted=true chars=11
4100000000 read first=16000 end=64000 n=48000
4101000000 queued request=p64000 end=64000
4102000000 infer_start request=p64000 pass=3 kind=preview first=16000 end=64000
4115000000 preview_offer request=p64000
4116000000 compose accepted=false
4117000000 compose accepted=true
5100000000 read first=64000 end=80000 n=16000
5101000000 queued request=p80000 end=80000
5102000000 infer_start request=p80000 pass=4 kind=seal first=16000 end=80000
5126000000 preview_offer request=p80000
5127000000 compose accepted=true
8100000000 read first=80000 end=128000 n=48000
8101000000 queued request=p128000 end=128000
8102000000 infer_start request=p128000 pass=5 kind=seal first=80000 end=112000
8146000000 preview_offer request=p128000
8147000000 compose accepted=true
9100000000 capture_end
9210000000 native request=f128000 duration_ns=100000000
9211000000 final_offer request=f128000 text=PrivateWord
9212000000 compose accepted=true
"""


class LiveLatencyTest(unittest.TestCase):
    def test_snapshot_last_audio_and_stage_totals(self):
        rows = list(trace(TRACE.splitlines()))
        self.assertEqual([(phase, value) for phase, name, value in rows if name == "snapshot"],
                         [("early", 15), ("middle", 26), ("late", 46)])
        self.assertEqual([v for _, name, v in rows if name == "age"], [141, 27, 1047])
        self.assertEqual([v for _, name, v in rows if name == "gap"], [4011, 3020])
        self.assertEqual([v for _, name, v in rows if name == "native"], [2, 6])
        self.assertEqual([v for _, name, v in rows if name == "generation"], [1, 1])
        self.assertIn(("early", "cleanup", 1), rows)
        self.assertIn(("early", "queue", 1), rows)

    def test_missing_read_and_truncated_trace(self):
        rows = list(trace("""1 queued request=p16000
2 infer_start request=p16000 pass=1 end=16000
3 stages request=p16000 prefill_ms=-1 decoder_ms=23
4 preview_offer request=p16000
1000001 compose accepted=true
1000002 queued request=p32000
1000003 stages request=p32000 decoder_ms=""".splitlines()))
        self.assertFalse(any(name in {"age", "generation", "gap"} for _, name, _ in rows))
        self.assertIn(("early", "snapshot", 1), rows)

    def test_late_regression_is_not_hidden_by_fast_early_updates(self):
        with tempfile.TemporaryDirectory() as directory, contextlib.redirect_stdout(io.StringIO()):
            path = Path(directory) / "trace"
            path.write_text(TRACE)
            args = [str(path), "--max-p90-ms", "44"]
            self.assertEqual(main(args), 0)
            self.assertEqual(main(args + ["--phase", "late"]), 1)
            path.write_text(TRACE.replace("8147000000 compose accepted=true", "8147000000 compose accepted=false"))
            with contextlib.redirect_stderr(io.StringIO()), self.assertRaises(SystemExit) as error:
                main(args + ["--phase", "late"])
            self.assertEqual(error.exception.code, 2)

    def test_multiple_files_never_cross_recordings_and_thresholds_fail_closed(self):
        with tempfile.TemporaryDirectory() as directory:
            first = Path(directory) / "private-one"
            second = Path(directory) / "private-two"
            first.write_text(TRACE)
            second.write_text(TRACE.replace("8147000000", "8247000000"))
            result = report([first, second])
            self.assertEqual(result["all"]["gap"]["n"], 4)
            self.assertEqual(result["all"]["native"]["total"], 16)
            self.assertEqual(result["late"]["snapshot"]["p90"], 136)
            with contextlib.redirect_stdout(io.StringIO()) as out:
                self.assertEqual(main([str(second), "--baseline", str(first),
                                       "--max-regression-pct", "10", "--json"]), 1)
            self.assertNotIn("private", out.getvalue().lower())
            self.assertEqual(json.loads(out.getvalue())["baseline"]["all"]["snapshot"]["p90"], 42)
            with contextlib.redirect_stdout(io.StringIO()), contextlib.redirect_stderr(io.StringIO()):
                self.assertEqual(main([str(first), "--max-p90-ms", "42"]), 0)
                self.assertEqual(main([str(first), "--metric", "age", "--max-p90-ms", "100"]), 1)
                second.write_text("100 preview_offer request=p10\n")
                with self.assertRaises(SystemExit) as err:
                    main([str(second), "--max-p90-ms", "1"])
                self.assertEqual(err.exception.code, 2)


if __name__ == "__main__":
    unittest.main()
