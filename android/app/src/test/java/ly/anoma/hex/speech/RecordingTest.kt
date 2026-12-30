package ly.anoma.hex.speech

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.*
import org.junit.Test

class RecordingTest {
    @Test fun wavIncludesPausesAndLastPartialBuffer() {
        val samples = ShortArray(16000 * 5) { if (it in 16000..63999) 0 else it.toShort() }
        val count = samples.size - 11
        val out = ByteArrayOutputStream()
        writeRecording(out, samples, count)
        val data = out.toByteArray()
        val header = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals("RIFF", String(data, 0, 4))
        assertEquals(data.size - 8, header.getInt(4))
        assertEquals("WAVEfmt ", String(data, 8, 8))
        assertEquals(1, header.getShort(22).toInt())
        assertEquals(16000, header.getInt(24))
        assertEquals(16, header.getShort(34).toInt())
        assertEquals("data", String(data, 36, 4))
        assertEquals(count * 2, header.getInt(40))
        val decoded = ShortArray(count)
        header.position(44)
        header.asShortBuffer().get(decoded)
        assertArrayEquals(samples.copyOf(count), decoded)
    }
}
