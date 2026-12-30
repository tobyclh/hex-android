import java.io.BufferedReader;
import java.io.File;
import java.io.InputStreamReader;
import java.util.HashSet;
import java.util.Set;
import kotlin.jvm.functions.Function1;
import ly.anoma.hex.speech.DesktopTagger;
import ly.anoma.hex.speech.QwenProse;

/** Run with app_process and the optimized APK. A tab represents a forced
 * ASR cut, and a blank line starts a fresh recording (clears the cache). */
public final class ReplayProse {
    @SuppressWarnings({"rawtypes", "unchecked"})
    public static void main(String[] args) throws Exception {
        long start = System.nanoTime();
        System.load(new File("libhextagger.so").getAbsolutePath());
        if (!DesktopTagger.INSTANCE.open(new File("cleanup-v3").getAbsolutePath()))
            throw new IllegalStateException("model load failed");
        System.err.println("load_ms=" + (System.nanoTime() - start) / 1000000 +
            " threads=" + DesktopTagger.INSTANCE.workers());
        QwenProse prose = new QwenProse();
        BufferedReader reader = new BufferedReader(new InputStreamReader(System.in, "UTF-8"));
        String line;
        while ((line = reader.readLine()) != null) {
            if (line.isEmpty()) {
                prose = new QwenProse();
                continue;
            }
            Set<Integer> cuts = new HashSet<>();
            for (int i = 1; i < line.length(); ++i)
                if (line.charAt(i) == '\t') cuts.add(i - 1);
            String[] timing = {""};
            // Unit is obfuscated in the optimized application.
            Function1 log = entry -> { timing[0] = (String) entry; return null; };
            String rendered = prose.format(line.replace('\t', ' '), cuts, log);
            System.out.println(timing[0] + "\t" + rendered);
        }
        System.exit(0); // end the test process including the model's idle timer
    }
}
