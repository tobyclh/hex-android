package ly.anoma.hex.speech

import org.junit.Assert.*
import org.junit.Test

class DecodeProfileTest {
    @Test fun countsReplaysAndDistinguishesAllowedCoresFromAverageCpuUse() {
        val profile = DecodeProfile()
        profile.sample(48000, 1_000_000_000, 3000, false, "0-7", false, "0-7")
        profile.sample(96000, 3_000_000_000, 9000, false, "0-7", true, "0-3")
        val report = profile.report(96000, 500_000_000, false)
        assertTrue(report.contains("recording 0-7, after stop 0-3"))
        assertTrue(report.contains("6.0 s audio, 9.0 s submitted in 2 calls, 4.0 s decoding"))
        assertTrue(report.contains("averaged 3.0 cores"))
        assertTrue(report.contains("Stop to result 0.50 s"))
    }

    @Test fun unavailableModelDoesNotImplyCpuRestrictions() {
        val report = DecodeProfile().report(16000, -1, true)
        assertTrue(report.contains("unsampled"))
        assertTrue(report.contains("fallback"))
        assertFalse(report.contains("NaN"))
    }
}
