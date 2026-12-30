import java.io.File;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Paths;
import static java.nio.charset.StandardCharsets.UTF_8;
import ly.anoma.hex.speech.DesktopTagger;
import ly.anoma.hex.speech.DesktopVad;
import ly.anoma.hex.speech.Parakeet;
import ly.anoma.hex.speech.QwenNative;
import ly.anoma.hex.speech.QwenProse;
import ly.anoma.hex.speech.QwenSession;

/** Unpaced final-pass benchmark. Each TSV row is a unique integer job,
 * PCM filename and fixed prompt filename. The manifest controls pairing
 * and order. Output includes private transcripts and belongs off-repo. */
public final class CorpusReplay {
    public static void main(String[] args) throws Exception {
        boolean parakeet = args.length == 3 && args[2].equals("--parakeet");
        if (args.length != 2 && !parakeet)
            throw new IllegalArgumentException("MODEL jobs [--parakeet]");
        if (!parakeet) System.load(new File("libhexqwen.so").getAbsolutePath());
        System.load(new File("libhexenglish.so").getAbsolutePath());
        System.load(new File("libhextagger.so").getAbsolutePath());
        String vad = new File("silero-vad-v6.2-F32.gguf").getAbsolutePath();
        QwenNative q = parakeet ? null : QwenNative.INSTANCE;
        Parakeet english = parakeet ? Parakeet.INSTANCE : null;
        long handle = parakeet ? english.load(new File(args[0]).getAbsolutePath(), 4) : 0;
        if ((parakeet ? handle == 0 : !q.prepare(args[0].getBytes(UTF_8))) ||
            !DesktopTagger.INSTANCE.open(new File("cleanup-v3").getAbsolutePath()))
            throw new IllegalStateException("model load");
        for (String line : Files.readAllLines(Paths.get(args[1]), UTF_8)) {
            String[] row = line.split("\t");
            long job = Long.parseLong(row[0]);
            byte[] audio = Files.readAllBytes(Paths.get(row[1]));
            short[] samples = new short[audio.length / 2];
            ByteBuffer.wrap(audio).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(samples);
            byte[] prompt = Files.readAllBytes(Paths.get(row[2]));
            // Keep the same speech detector and segment boundaries. Only change
            // the decoder. Parakeet rescores a word list and has no prompt tokens.
            String[] terms = parakeet && prompt.length > 0 ? new String(prompt, UTF_8).split(", ") : null;
            int tokens = parakeet || prompt.length == 0 ? 0 : q.countTokens(prompt);
            if (tokens < 0) throw new IllegalArgumentException(row[2]);
            long[] timing = new long[4];
            QwenSession s = new QwenSession((chunk, preview) -> {
                long start = System.nanoTime();
                byte[] text = parakeet ? english.decode(handle, chunk, chunk.length, terms, job)
                    : q.decode(chunk, prompt, job);
                long elapsed = System.nanoTime() - start;
                timing[0] += elapsed;
                timing[1] = Math.max(timing[1], elapsed);
                timing[2]++;
                timing[3] += chunk.length;
                if (text == null) return null;
                String decoded = new String(text, UTF_8);
                // Parakeet appends a timestamp table after the transcript.
                int end = decoded.indexOf('\n');
                return parakeet && end >= 0 ? decoded.substring(0, end) : decoded;
            });
            s.setBoundaries((pcm, first) -> DesktopVad.INSTANCE.segments(vad, pcm, first));
            s.setDetector((pcm, first) -> DesktopVad.INSTANCE.checkSpeech(vad, pcm, first));
            try {
                long start = System.nanoTime();
                String raw = s.update(samples, true);
                long recognized = System.nanoTime();
                String text = raw == null ? null : new QwenProse().format(raw, s.getForcedCuts(), null);
                long end = System.nanoTime();
                String status = raw != null ? "ok" : s.getConfirmedSilence() ? "silence" : "empty";
                System.out.println(line + "\t" + tokens + "\t" + samples.length + "\t" + timing[2] +
                    "\t" + timing[3] + "\t" + timing[0] + "\t" + timing[1] + "\t" + (recognized-start) +
                    "\t" + (end-recognized) + "\t" + status + "\t" + field(raw) + "\t" + field(text));
                System.out.flush();
            } finally {
                if (!parakeet) q.endRecording(job);
            }
        }
        if (parakeet) english.free(handle); else q.release();
        System.exit(0);
    }

    private static String field(String text) {
        return text == null ? "" : text.replaceAll("[\\t\\r\\n]+", " ");
    }
}
