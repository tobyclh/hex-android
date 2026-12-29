package ly.anoma.hex

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.*
import ly.anoma.hex.speech.Holiday

@Composable
internal fun HolidaySettings() {
    val app = LocalContext.current.applicationContext
    val prefs = remember { Holiday.prefs(app) }
    var installed by remember { mutableStateOf(Holiday.installed(app)) }
    var message by remember { mutableStateOf<String?>(null) }
    var editing by remember { mutableStateOf(prefs.getBoolean("semantic", false)) }
    var preview by remember { mutableStateOf(prefs.getBoolean("preview", false)) }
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
    Entry("Local editor model", message ?: installed ?: "Choose Qwen3 0.6B or 1.7B Q8_0 GGUF from Downloads",
        action = { if (!busy) picker.launch(arrayOf("*/*")) }, noteLines = 3)
    Toggle("Semantic cleanup · experimental", "Requires Clean up what I say. English keyboard and Home dictation only. Check edits before sending.",
        editing, enabled = installed != null && !busy, noteLines = 4) {
        editing = it
        prefs.edit().putBoolean("semantic", it).apply()
    }
    Toggle("Live preview · experimental", "Show recent speech in the keyboard strip. Inserts only after recording stops.",
        preview, noteLines = 3) {
        preview = it
        prefs.edit().putBoolean("preview", it).apply()
    }
}
