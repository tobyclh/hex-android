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
        self.assertEqual(first[26:], [""] * 5)
        self.assertEqual(second[13:19], [46, 7047, 7048, 7049, 48, ""])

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
        self.assertEqual(result[26:], [3.5, "1", "2", "0", "1"])


if __name__ == "__main__":
    unittest.main()
