"""Synthetic examples for reconstructing audio cuts without a recording."""

import unittest

from tagger.trace import hypotheses


class TraceTest(unittest.TestCase):
    def test_vad_pause_with_no_discarded_audio_then_forced_cut(self):
        trace = """1 boundary request=p1 first=0 end=35 cut=10 ns=10
2 infer_start request=p1 pass=1 kind=seal first=0 end=10
3 infer_end request=p1 pass=1 text=First.
4 boundary request=p1 first=10 end=35 cut=0 ns=10
5 infer_start request=p1 pass=2 kind=seal first=10 end=30
6 infer_end request=p1 pass=2 text=This looks more.
7 result request=p1 text=First. This looks more. Natural now.
"""
        self.assertEqual(list(hypotheses(trace.splitlines())), ["First. This looks more.\tNatural now."])

    def test_pause_does_not_create_a_forced_cut(self):
        trace = """1 infer_start request=p1 pass=1 kind=seal first=0 end=10
2 infer_end request=p1 pass=1 text=First.
3 skip_silence request=p1 first=10 end=20
4 result request=p1 text=First. This looks more.
5 infer_start request=p2 pass=2 kind=seal first=20 end=30
6 infer_end request=p2 pass=2 text=This looks more.
7 result request=p2 text=First. This looks more.
8 skip_silence request=p3 first=31 end=45
9 result request=p3 text=First. This looks more. Natural now.
10 result request=f4 text=First. This looks more. Natural now.
"""
        self.assertEqual(list(hypotheses(trace.splitlines())), [
            "First. This looks more.", "First. This looks more.",
            "First. This looks more.\tNatural now.", "First. This looks more.\tNatural now.",
        ])

    def test_missed_chunk_and_alternate_decode(self):
        trace = """1 infer_start request=p1 pass=1 kind=seal first=0 end=10
2 infer_end request=p1 pass=1 text=null
3 result request=p1 text=null
4 infer_start request=f2 pass=2 kind=seal first=0 end=10
5 infer_end request=f2 pass=2 text=Try again.
6 result request=f2 text=Replaced entirely.
"""
        self.assertEqual(list(hypotheses(trace.splitlines())), ["Replaced entirely."])


if __name__ == "__main__":
    unittest.main()
