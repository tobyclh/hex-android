import ly.anoma.hex.speech.Parakeet;
import ly.anoma.hex.speech.DecodeProfile;
import ly.anoma.hex.speech.DesktopTagger;
import ly.anoma.hex.speech.DesktopVad;
import ly.anoma.hex.speech.QwenNative;
import ly.anoma.hex.speech.QwenHints;
import ly.anoma.hex.speech.QwenProse;
import ly.anoma.hex.speech.QwenSession;
import java.io.File;
import java.nio.*;
import java.nio.file.*;
import java.util.Arrays;
import static java.nio.charset.StandardCharsets.UTF_8;

// Run with app_process against the APK classes and its extracted, signed native library.
public class Replay {
    static long t;
    static double now() { return (System.nanoTime() - t) / 1e9; }

    // Keep timing separate from the transcript so the log can be summarized
    // without disclosing the contents of a recording.
    @SuppressWarnings({"unchecked", "rawtypes"})
    static String display(QwenProse prose, QwenSession session, String text) {
        if (prose == null || text == null) return text;
        kotlin.jvm.functions.Function1 log = entry -> { System.out.println(entry); return null; };
        return prose.format(text, session.getForcedCuts(), log);
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    static void logBoundaries(QwenSession session) {
        kotlin.jvm.functions.Function1 log = entry -> {
            String event = (String) entry;
            if (event.startsWith("boundary ") || event.startsWith("continuation ") || event.startsWith("skip_") || event.startsWith("infer_start "))
                System.out.println(event);
            return null;
        };
        session.setTrace(log);
    }

    // Enter cancels a positive recording ID, even if its current job is
    // a negative preview. The key path never waits for the graph to unwind.
    static void verifyEnter(QwenNative q, short[] pcm, byte[] terms) throws InterruptedException {
        if (pcm.length < 15 * 16000) throw new Error("need 15 seconds");
        short[] small = Arrays.copyOf(pcm, 48000);
        short[] large = Arrays.copyOf(pcm, 240000);
        byte[] reference = q.decode(small, terms, 1);
        if (reference == null || reference.length == 0) throw new Error("need speech in first 3 seconds");
        q.endRecording(1);
        for (long call : new long[]{-2, 4}) {
            long recording = Math.abs(call);
            long[] times = new long[2];
            Thread key = new Thread(() -> {
                try {
                    Thread.sleep(150);
                    times[0] = System.nanoTime();
                    q.abort(recording);
                    times[1] = System.nanoTime();
                } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
            });
            key.start();
            byte[] late = q.decode(large, terms, call);
            long drained = System.nanoTime();
            key.join();
            if (late != null || times[0] == 0 || drained < times[0]) throw new Error("Enter did not abort decode");
            q.endRecording(recording);
            if (!Arrays.equals(reference, q.decode(small, terms, recording + 1)))
                throw new Error("Enter broke next recording");
            q.endRecording(recording + 1);
            System.out.printf("enter kind=%s abort_ns=%d drain_ns=%d recovered=true%n",
                call < 0 ? "preview" : "final", times[1] - times[0], drained - times[0]);
        }
    }

    // Experimental single-pass Qwen. Only look at samples already captured.
    static int quietCut(short[] pcm, int start, int limit) {
        long best = Long.MAX_VALUE;
        int end = limit;
        for (int i = Math.max(start, limit - 24000); i + 1600 <= limit; i += 160) {
            long energy = 0;
            for (int j = i; j < i + 1600; j++) energy += (long)pcm[j] * pcm[j];
            if (energy <= best) { best = energy; end = i + 800; }
        }
        return end;
    }

    public static void main(String[] args) throws Exception {
        boolean fast = args.length > 3 && args[3].equals("--fast");
        System.load(new File(fast ? "libhexenglish.so" : "libhexqwen.so").getAbsolutePath());
        QwenNative q = fast ? null : QwenNative.INSTANCE;
        Parakeet english = fast ? Parakeet.INSTANCE : null;
        t = System.nanoTime();
        String model = new File(args[0]).getAbsolutePath();
        long handle = fast ? english.load(model, 4) : 0;
        if (fast ? handle == 0 : !q.prepare(model.getBytes(UTF_8))) throw new Error("load");
        System.out.printf("loaded %.3f%n", now());
        QwenProse prose = null;
        if (args.length > 3 && args[3].equals("--prose")) {
            double start = now();
            System.load(new File("libhextagger.so").getAbsolutePath());
            if (!DesktopTagger.INSTANCE.open(new File("cleanup-v3").getAbsolutePath()))
                throw new IllegalStateException("cleanup model load failed");
            System.out.printf("tagger %.3f workers %d%n", now() - start, DesktopTagger.INSTANCE.workers());
            prose = new QwenProse();
        }
        short[] pcm = new short[(int)new File(args[1]).length()/2];
        ByteBuffer.wrap(Files.readAllBytes(Paths.get(args[1]))).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(pcm);
        byte[] terms = args[2].getBytes(UTF_8);
        QwenHints hints = new QwenHints(args[2]);
        DecodeProfile profile = new DecodeProfile();
        double duration = pcm.length / 16000.;
        kotlin.jvm.functions.Function2<short[], Boolean, String> decode = (chunk, preview) -> {
            if (fast) {
                byte[] bytes = english.decode(handle, chunk, chunk.length, null, preview ? -1 : 1);
                return bytes == null ? null : new String(bytes, UTF_8).split("\n", 2)[0];
            }
            return profile.measure(chunk.length, () -> now() >= duration, () -> {
                byte[] r = q.decode(chunk, hints.getBytes(), preview ? -1 : 1);
                if (System.getenv("HEX_STAGES") != null) System.err.println(q.stages());
                return r == null ? null : new String(r, UTF_8);
            });
        };
        QwenSession s = new QwenSession(fast, decode);
        if (prose != null) {
            s.setHints(hints);
            logBoundaries(s);
            System.load(new File("libhexenglish.so").getAbsolutePath());
            String detector = new File("silero-vad-v6.2-F32.gguf").getAbsolutePath();
            s.setBoundaries((pcmBlock, first) -> DesktopVad.INSTANCE.segments(detector, pcmBlock, first));
            s.setDetector((pcmBlock, first) -> {
                long start = System.nanoTime();
                Boolean heard = DesktopVad.INSTANCE.checkSpeech(detector, pcmBlock, first);
                if (heard == null) throw new IllegalStateException("speech detector unavailable");
                System.out.printf("vad samples=%d speech=%s ns=%d%n",
                    pcmBlock.length - first, heard, System.nanoTime() - start);
                return heard;
            });
        }
        t = System.nanoTime();
        if (args.length > 3 && args[3].equals("--verify-enter")) {
            try { verifyEnter(q, pcm, terms); }
            finally { q.release(); }
            return;
        }
        if (args.length > 3 && (args[3].equals("--once") || args[3].equals("--long"))) {
            boolean longer = args[3].equals("--long");
            int initialSamples = longer ? 96000 : 56000;
            int subsequentSamples = longer ? 120000 : 96000;
            StringBuilder result = new StringBuilder();
            int start = 0;
            while (start < pcm.length) {
                int target = Math.min(pcm.length, start + (start == 0 ? initialSamples : subsequentSamples));
                Thread.sleep(Math.max(0, (long)Math.ceil((target / 16000. - now()) * 1000)));
                int available = Math.min(pcm.length, Math.max(target, (int)(now() * 16000)));
                int end = available == pcm.length && available - start <= 160000 ? pcm.length
                        : quietCut(pcm, start, Math.min(available, start + 128000));
                String text = decode.invoke(Arrays.copyOfRange(pcm, start, end), false);
                if (text == null || text.trim().isEmpty()) throw new Error("empty segment at " + start);
                if (result.length() > 0) result.append(' ');
                result.append(text.trim());
                start = end;
                System.out.printf("segment %.2f %.2f %d%n", end / 16000., now(), result.length());
            }
            double lag = now() - duration;
            System.out.printf("final %.3f lag %.3f %s%n", duration, lag, result);
            System.out.println(profile.report(pcm.length, (long)(lag * 1e9), false));
            q.release();
            return;
        }
        if (args.length > 3 && args[3].equals("--cold12")) {
            if (pcm.length < 192000) throw new Error("need 12 seconds");
            byte[] cold = q.decode(Arrays.copyOf(pcm, 192000), terms, 1);
            if (cold == null) throw new Error("missing cold reference");
            System.out.println("cold12 " + new String(cold, UTF_8));
            q.release();
            return;
        }
        if (args.length > 3 && args[3].equals("--verify")) {
            if (pcm.length < 15 * 16000) throw new Error("need 15 seconds");
            byte[][] answers = new byte[5][];
            for (int i = 0; i < answers.length; ++i) {
                answers[i] = q.decode(Arrays.copyOf(pcm, (i+1)*48000), terms, -1);
                if (answers[i] == null) throw new Error("empty partial");
            }
            q.endRecording(1);
            int changed = 0;
            for (int i = 0; i < answers.length; ++i) {
                byte[] cold = q.decode(Arrays.copyOf(pcm, (i+1)*48000), terms, i+2);
                if (cold == null) throw new Error("missing cold reference");
                if (!Arrays.equals(cold, answers[i])) {
                    changed++;
                    System.out.printf("changed at %d s%n  cold %s%n  incremental %s%n", (i+1)*3,
                        new String(cold, UTF_8), new String(answers[i], UTF_8));
                } else System.out.printf("matched %d s%n", (i+1)*3);
                q.endRecording(i+2);
            }
            // Abort a real preview inside a graph, then recover on the same recording.
            Thread cancel = new Thread(() -> {
                try { Thread.sleep(150); q.abort(-10); }
                catch (InterruptedException e) { Thread.currentThread().interrupt(); }
            });
            cancel.start();
            if (q.decode(Arrays.copyOf(pcm, 240000), terms, -10) != null) throw new Error("abort ignored");
            cancel.join();
            if (!Arrays.equals(answers[1], q.decode(Arrays.copyOf(pcm, 96000), terms, 10)))
                throw new Error("abort broke final");
            q.endRecording(10);
            q.release();
            System.out.println("recovered");
            if (changed != 0) throw new Error("changed snapshots: " + changed);
            return;
        }
        if (args.length > 3 && args[3].equals("--fixed")) {
            for (int end = 48000; end <= Math.min(240000, pcm.length); end += 48000) {
                double begin = now();
                String text = s.update(Arrays.copyOf(pcm, end), false);
                if (text == null) throw new Error("missing partial");
                System.out.printf("fixed %d %.3f %s%n", end / 16000, now()-begin, text);
            }
            System.out.printf("total %.3f%n", now());
            q.release();
            return;
        }
        Thread stop = new Thread(() -> {
            try { Thread.sleep((long)(duration*1000)); if (fast) english.abort(-1); else q.abort(-1); }
            catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        });
        stop.start();
        boolean legacy = args.length > 3 && args[3].equals("--legacy");
        double step = fast ? 0.5 : legacy ? 3 : 1;
        double next = fast || legacy ? step : 1.3;
        while (next < duration) {
            Thread.sleep(Math.max(0, (long)((next - now()) * 1000)));
            double at = Math.max(next, now());
            if(at >= duration) break;
            String text = display(prose, s, s.update(Arrays.copyOf(pcm,(int)(at*16000)),false));
            System.out.printf("partial %.2f %.2f %d%n",at,now(),text==null?0:text.length());
            next=at+step;
        }
        Thread.sleep(Math.max(0,(long)((duration-now())*1000)));
        double begin=now();
        String result=display(prose, s, s.update(pcm,true));
        System.out.printf("final %.3f wait %.3f lag %.3f %s%n",duration,begin-duration,now()-duration,fast && result != null ? result.length() : result);
        if (!fast) System.out.println(profile.report(pcm.length, (long)((now()-duration)*1e9), false));
        if (result == null) throw new Error("missing final");
        if (fast) { english.free(handle); return; }
        q.endRecording(1);
        q.abort(2);
        if(q.decode(Arrays.copyOf(pcm,32000),terms,2)!=null) throw new Error("abort");
        q.release();
        System.out.println("released");
        if (prose != null) System.exit(0); // the cleanup worker has an idle timer
    }
}
