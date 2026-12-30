package ly.anoma.hex

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import java.text.DateFormat
import java.util.Date
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.*
import ly.anoma.hex.speech.FastLive
import ly.anoma.hex.speech.Holiday
import ly.anoma.hex.speech.QwenSpeech

@Composable
internal fun HolidaySettings() {
    val app = LocalContext.current.applicationContext
    val prefs = remember { Holiday.prefs(app) }
    var installed by remember { mutableStateOf(Holiday.installed(app)) }
    var message by remember { mutableStateOf<String?>(null) }
    var editing by remember { mutableStateOf(prefs.getBoolean("semantic", false)) }
    var preview by remember { mutableStateOf(prefs.getBoolean("preview", false)) }
    var conservative by remember { mutableStateOf(prefs.getBoolean("conservative", false)) }
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            busy = true
            message = "Copying and verifying model…"
            val result = withContext(Dispatchers.IO) { runCatching { Holiday.importModel(app, uri) } }
            installed = Holiday.installed(app)
            message = if (result.isSuccess) null else "Import failed. Check storage and use an original Q8_0 model."
            busy = false
        }
    }
    var asrPresent by remember { mutableStateOf(QwenSpeech.model(app).isFile) }
    var asrOn by remember { mutableStateOf(QwenSpeech.enabled(app)) }
    var asrMessage by remember { mutableStateOf<String?>(null) }
    val asrPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            busy = true
            asrMessage = "Verifying Qwen3-ASR…"
            val imported = withContext(Dispatchers.IO) { runCatching { Holiday.importModel(app, uri, asr = true) } }
            asrPresent = QwenSpeech.model(app).isFile
            asrMessage = if (imported.isSuccess) null else "Import failed. Check storage and select Qwen3-ASR.gguf."
            busy = false
        }
    }
    Entry("Qwen3-ASR 1.7B", asrMessage ?: if (asrPresent) "Verified local speech model" else
        "Select Termux → Hex → Qwen3-ASR.gguf. Requires 2 GB of free space.",
        action = { if (!busy) asrPicker.launch(arrayOf("*/*")) }, noteLines = 3)
    if (remember { FastLive.bundled(app) }) {
        var fast by remember { mutableStateOf(FastLive.enabled(app)) }
        Toggle("Fast live English", "Override the keyboard model with Parakeet for lower latency. Turn this off to use Qwen. Qwen uses local cleanup.",
            fast, noteLines = 5) {
            fast = it
            prefs.edit().putBoolean("fastLive", it).apply()
        }
    }
    Toggle("Use Qwen for English", "Use your vocabulary as a prompt for English keyboard and Home dictation. Select English only. Fast live English overrides the keyboard model.",
        asrPresent && asrOn, enabled = asrPresent && !busy, noteLines = 4) {
        asrOn = it
        prefs.edit().putBoolean("qwenAsr", it).apply()
    }
    if (asrPresent) {
        var fullProject by remember { mutableStateOf(prefs.getBoolean("fullProject", false)) }
        Toggle("Use full Chuchu glossary", "Include up to 100 terms. The first preview may take longer. With this off, Hex favors names in recent replies, project priorities and device names.",
            fullProject, noteLines = 5) {
            fullProject = it
            prefs.edit().putBoolean("fullProject", it).apply()
        }
        PromptDetails()
        var report by remember { mutableStateOf(prefs.getString("keyboardQwenProfile", null)) }
        DisposableEffect(prefs) {
            val listener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { settings, key ->
                if (key == "keyboardQwenProfile") report = settings.getString(key, null)
            }
            prefs.registerOnSharedPreferenceChangeListener(listener)
            onDispose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
        }
        Entry("Last Qwen keyboard recording", report ?: "Dictate in English with Qwen to see CPU access and timing.",
            noteLines = 10)
    }
    Toggle("Conservative cleanup", "With English cleanup on, remove only a few repeated phrases. Skips semantic rewriting. Works offline.",
        conservative, noteLines = 4) {
        conservative = it
        prefs.edit().putBoolean("conservative", it).apply()
    }
    Entry("Local editor model", message ?: installed ?: "Choose Qwen3 0.6B or 1.7B Q8_0 GGUF from Downloads",
        action = { if (!busy) picker.launch(arrayOf("*/*")) }, noteLines = 3)
    Toggle("Semantic cleanup · experimental", "Requires Clean up what I say. English keyboard and Home dictation only. Check edits before sending.",
        editing && !conservative, enabled = !conservative && installed != null && !busy, noteLines = 4) {
        editing = it
        prefs.edit().putBoolean("semantic", it).apply()
    }
    Toggle("Live preview · experimental", "Show speech at the cursor while recording. Revisions replace the draft until you stop.",
        preview, noteLines = 3) {
        preview = it
        prefs.edit().putBoolean("preview", it).apply()
    }
}

@Composable
internal fun RecordingSettings() {
    val app = LocalContext.current.applicationContext
    val prefs = remember { Holiday.prefs(app) }
    var save by remember { mutableStateOf(ly.anoma.hex.speech.DebugRecordings.enabled(app)) }
    var status by remember { mutableStateOf(prefs.getString("recordingStatus", null)) }
    DisposableEffect(prefs) {
        val listener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { settings, key ->
            if (key == "recordingStatus") status = settings.getString(key, null)
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        onDispose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    Toggle("Save test recordings and logs", "Every dictation, even if cancelled, saves audio, words, exact prompts (including chat excerpts) and timing in Downloads/Hex Recordings. Delete WAV and TXT files in My Files. About 1.9 MB/min.",
        save, noteLines = 6) {
        save = it
        prefs.edit().putBoolean("saveRecordings", it).apply()
    }
    status?.let { Entry("Recording history", it, noteLines = 4) }
}

@Composable
private fun PromptDetails() {
    val recording by QwenSpeech.inspector.latest.collectAsState()
    val current = recording
    val first = current?.passes?.firstOrNull()
    if (current == null || first == null) {
        Entry("Last Qwen prompt", "Dictate with the keyboard to see the exact hints here for 10 minutes.", noteLines = 3)
        return
    }
    var visible by remember(current.job) { mutableStateOf(false) }
    val time = remember(current.job) { DateFormat.getTimeInstance(DateFormat.MEDIUM).format(Date(current.started)) }
    Entry("Last Qwen prompt", "${current.source} · $time · ${first.tokens} initial tokens",
        value = if (visible) "Hide" else "Show", action = { visible = !visible })
    if (visible) {
        Label("Exact text sent before the audio. Only changes are shown.", size = 14, muted = true,
            lines = Int.MAX_VALUE, mod = Modifier.padding(horizontal = 16.dp))
        for (pass in current.passes) {
            Label("Pass ${pass.number} · ${pass.tokens} tokens", size = 13, muted = true,
                mod = Modifier.padding(start = 16.dp, top = 12.dp))
            SelectionContainer {
                Label(pass.text.ifEmpty { "No text hints" }, lines = Int.MAX_VALUE,
                    mod = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
            }
        }
        Entry("Clear prompt", "Clears the 10-minute inspector. Existing prompt logs in Downloads remain.",
            value = "Clear", action = { QwenSpeech.inspector.clear(current.job) }, noteLines = 4)
    }
}
