import unittest

from latency import rows


class LatencyTest(unittest.TestCase):
    def test_pause(self):
        trace = """1000000000 read first=0 end=16000 n=16000
6000000000 read first=16000 end=96000 n=80000
7000000000 read first=96000 end=112000 n=16000
7001000000 queued request=p112000 end=112000
7011000000 dequeued request=p112000
7012000000 infer_start request=p112000 pass=1 kind=seal first=0 end=16000
7013000000 native_start request=p112000
7023000000 native_end request=p112000
7023500000 stages request=p112000 encoder_ms=3 prefill_ms=4 decoder_ms=7 threads=8
7024000000 infer_end request=p112000 pass=1 text=apple
7025000000 skip_silence request=p112000 first=16000 end=96000
7026000000 infer_start request=p112000 pass=2 kind=preview first=96000 end=112000
7046000000 infer_end request=p112000 pass=2 text=banana
7047000000 result request=p112000 text=apple banana
7048000000 preview_offer request=p112000
7049000000 compose accepted=true
"""
        first, second = rows(trace.splitlines())
        self.assertEqual(first[5:14], [1000, 7001, 10, 7012, 7024, 12, 7013, 10, 6024])
        self.assertEqual(first[19:26], ["", "3", "4", "7", "", "", "8"])
        self.assertEqual(first[26:31], [""] * 5)
        self.assertEqual(first[31:], [1, ""])
        self.assertEqual(second[13:19], [46, 7047, 7048, 7049, 48, ""])

    def test_retry_reports_both_attempts_without_losing_the_next_pass(self):
        trace = """1000000 read first=0 end=20 n=20
2000000 infer_start request=p20 pass=1 kind=seal first=0 end=10
3000000 prompt request=p20 pass=1 preview=false tokens=120 text=private
4000000 native_start request=p20
6000000 native_end request=p20
6500000 stages request=p20 decoder_ms=2 tokens=9 pass=1 attempt=1
7000000 prompt_echo request=p20 pass=1 preview=false
8000000 prompt request=p20 pass=1 attempt=2 preview=false tokens=0 text=
9000000 native_start request=p20
14000000 native_end request=p20
14500000 stages request=p20 decoder_ms=5 tokens=4 pass=1 attempt=2
15000000 infer_end request=p20 pass=1 text=brief
16000000 infer_start request=p20 pass=2 kind=preview first=10 end=20
17000000 prompt request=p20 pass=2 preview=true tokens=120 text=private
18000000 native_start request=p20
21000000 native_end request=p20
22000000 infer_end request=p20 pass=2 text=more
23000000 result request=p20 text=brief more
"""
        first, retry, following = rows(trace.splitlines())
        self.assertEqual(first[:5], ["p20", "1", "seal", "0", "10"])
        self.assertEqual(first[:5], retry[:5])
        self.assertEqual(following[:5], ["p20", "2", "preview", "10", "20"])
        self.assertEqual(first[10] + retry[10], 13)
        self.assertEqual(first[11:13], [4, 2])
        self.assertEqual(retry[11:13], [9, 5])
        self.assertEqual(following[11:13], [18, 3])
        self.assertEqual(first[22:25], ["2", "", "9"])
        self.assertEqual(retry[22:25], ["5", "", "4"])
        self.assertEqual(first[31:], [1, "120"])
        self.assertEqual(retry[31:], [2, "0"])
        self.assertEqual(following[31:], [1, "120"])
        self.assertNotIn("private", str(first))

    def test_cleanup_is_separate_from_asr(self):
        trace = """1000000 infer_start request=p10 pass=1 kind=preview first=0 end=10
4000000 infer_end request=p10 pass=1 text=example
4500000 result request=p10 text=example
8000000 cleanup request=p10 ns=3500000 calls=1 cached=2 fallback=0 vetoed=1 chars=7
8200000 preview_offer request=p10
8300000 send_visible
"""
        result, = rows(trace.splitlines())
        self.assertEqual(result[10], 3)
        self.assertEqual(result[26:31], [3.5, "1", "2", "0", "1"])


if __name__ == "__main__":
    unittest.main()
