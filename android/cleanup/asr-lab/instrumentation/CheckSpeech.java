package ly.anoma.hex.asrtest;

import android.app.Instrumentation;
import android.content.Context;
import android.os.Bundle;
import java.io.File;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.util.Arrays;
import ly.anoma.hex.speech.*;

// Smoke test the model from the installed app's own namespace. No microphone, UI or network.
public final class CheckSpeech extends Instrumentation {
    @Override public void onCreate(Bundle args) { super.onCreate(args); start(); }

    @Override public void onStart() {
        Bundle out = new Bundle();
        try {
            Context app = getTargetContext();
            SpeechOptions options = new SpeechPreferences(app).options(null)
                .withFieldHints(Arrays.asList("Vulkan", "VAPER", "Animation Previewer"));
            QwenSpeech engine = QwenSpeech.INSTANCE;
            QwenSession session = engine.session(app, options, DictationPlace.Keyboard, 11, new DecodeProfile(), () -> false, () -> false);
            if (session == null) throw new IllegalStateException("Qwen session disabled");
            if (engine.session(app, options, DictationPlace.SpeechRequest, 12, new DecodeProfile(), () -> false, () -> false) != null)
                throw new IllegalStateException("wrong dictation route");
            File fixture = new File(app.getNoBackupFilesDir(), "hex-asr-test.raw");
            if (fixture.length() != 256000) throw new IllegalStateException("expected 8 seconds of PCM16");
            short[] audio = new short[128000];
            ByteBuffer.wrap(Files.readAllBytes(fixture.toPath())).order(ByteOrder.LITTLE_ENDIAN)
                .asShortBuffer().get(audio);
            long begin = System.nanoTime();
            if (!engine.warm(app)) throw new IllegalStateException("load failed");
            long warm = System.nanoTime();
            String partial = session.update(Arrays.copyOf(audio, 48000), false);
            long shown = System.nanoTime();
            String text = session.update(audio, true);
            long end = System.nanoTime();
            if (partial == null || partial.isEmpty() || text == null || text.length() < 12)
                throw new IllegalStateException("missing speech");
            out.putInt("partialChars", partial.length());
            out.putInt("finalChars", text.length());
            out.putLong("loadMs", (warm - begin)/1000000L);
            out.putLong("previewMs", (shown - warm)/1000000L);
            out.putLong("finalMs", (end - shown)/1000000L);
            finish(-1, out);
        } catch (Throwable e) {
            out.putString("failure", e.toString());
            finish(0, out);
        }
    }
}
