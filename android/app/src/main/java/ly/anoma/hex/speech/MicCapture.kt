package ly.anoma.hex.speech

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.sqrt
import kotlinx.coroutines.flow.MutableStateFlow

internal enum class SpeechPhase { Idle, Opening, Listening, Transcribing }

private const val LOG_TAG = "HexSpeech"

/** Audio Whisper hears before the first voiced 40 ms block and after the last. A word's soft edges (an
 * initial "h" or "f", a final "s" or "t", a quiet speaker's last syllable) can sit under the voiced test's
 * −48 dBFS for a few hundred milliseconds. The 40 benchmark clips and 15 long ones kept the same text with
 * 0.3, 0.4 and 0.5 s after the speech; the longer end costs nothing measurable, so it gets 0.5 s. */
internal const val SPEECH_LEAD_MS = 300
internal const val SPEECH_TAIL_MS = 500

/** The part of a recording Whisper transcribes: from [SPEECH_LEAD_MS] before the speech ([first], -1 for none:
 * all of it) to [SPEECH_TAIL_MS] after it ([last], where it ends), within the [count] samples recorded ([SpeechEdges]).
 * Quiet around the speech only slows Whisper (3 s of speech in a 60 s recording took 8.5× as long) and
 * invites stray words ("you", a repeated sentence); pauses between words stay. */
internal fun speechSpan(first: Int, last: Int, count: Int, rate: Int = 16_000): IntRange =
    if (first < 0) 0 until count
    else maxOf(0, first - rate * SPEECH_LEAD_MS / 1000) until minOf(count, last + rate * SPEECH_TAIL_MS / 1000)

/** Voiced 40 ms blocks less than SPEECH_GAP_MS apart form a stretch, which is speech once it holds SPEECH_MIN_MS of
 * voice. A click, a knock or the tap on ✓ (one or two loud blocks) away from the speech never is, so it doesn't stretch
 * what Whisper hears; any word is longer. */
internal const val SPEECH_GAP_MS = 300
internal const val SPEECH_MIN_MS = 120

/** Where speech starts ([first], -1 for none yet) and ends ([last]) in a recording, fed its blocks in order. */
internal class SpeechEdges(private val rate: Int = 16_000) {
    var first = -1
        private set
    var last = 0
        private set
    private var start = -1
    private var end = 0
    private var voice = 0
    fun block(at: Int, n: Int, voiced: Boolean) {
        if (!voiced) return
        if (start < 0 || at - end > rate * SPEECH_GAP_MS / 1000) { start = at; voice = 0 }
        voice += n; end = at + n
        if (voice >= rate * SPEECH_MIN_MS / 1000) { if (first < 0) first = start; last = end }
    }
}

/** Labs › Dictation › Speech recognizer for apps: a recording nobody stops with ✓ ends by itself [quietMs] after
 * the speech ([SpeechEdges]) ends, or [waitMs] in when no speech came by then. */
internal class SpeechEnd(private val quietMs: Int, private val waitMs: Int, private val rate: Int = 16_000) {
    /** Whether a recording [count] samples long, its speech where [edges] puts it, has ended. */
    fun reached(edges: SpeechEdges, count: Int) =
        if (edges.first < 0) count >= rate.toLong() * waitMs / 1000
        else count - edges.last >= rate.toLong() * quietMs / 1000
}

/** A microphone's own noise never reads exactly 0, so this long a run of nothing but zero samples, before any other,
 * means the phone muted the capture (Samsung's Modes and Routines when Hex isn't allowed, Android's microphone access
 * switch): the recorder starts and reports recording, but every buffer is silence. */
internal const val SILENCED_MS = 1000

/** Said instead of "No speech heard" when [Silenced] ends a dictation. */
internal const val MIC_MUTED_NOTE = "The phone muted the microphone"

/** Whether a recording has so far read only exact zeros for [SILENCED_MS], fed its samples in order (leaving out the
 * head Labs › Dictation sounds zeroes itself). Once one sample isn't 0 it never is. */
internal class Silenced(private val rate: Int = 16_000) {
    private var zeros = 0
    private var live = false
    fun block(pcm: ShortArray, from: Int, to: Int): Boolean {
        if (live) return false
        for (i in from until to) if (pcm[i].toInt() != 0) { live = true; return false }
        zeros += to - from
        return zeros >= rate * SILENCED_MS / 1000
    }
}

/** Names a dictation's decode to whisper.cpp, in this process (Home and the keyboard share the model). */
private val jobs = AtomicLong()

/** Where a dictation was made, for Labs › Diagnostics' last dictation. */
internal enum class DictationPlace { Keyboard, Home, QuickSettings, SpeechRequest, Recognizer }

/** The speech model when ✓ was tapped: loaded before the dictation, loaded while the person spoke, still loading
 * (ready [DictationTimes.modelReadyMs] after ✓), loaded by the decode itself after ✓, or not known. */
internal enum class ModelAtTick { Loaded, LoadedWhileSpeaking, Loading, LoadedAfter, Unknown }

/** [ModelAtTick] from the times (System.nanoTime) of ✓ ([tick]) and of the model's load ahead of the dictation
 * ([prepared], 0 when it never finished), whether that load read the model ([prepareLoaded]), and whether the
 * decode had to load it ([decodeLoaded]). */
internal fun modelAtTick(tick: Long, prepared: Long, prepareLoaded: Boolean, decodeLoaded: Boolean) = when {
    decodeLoaded -> ModelAtTick.LoadedAfter
    prepared == 0L -> ModelAtTick.Unknown
    prepareLoaded && tick != 0L && prepared > tick -> ModelAtTick.Loading
    prepareLoaded -> ModelAtTick.LoadedWhileSpeaking
    else -> ModelAtTick.Loaded
}

/** The last dictation that reached a speech model, for Labs › Diagnostics: durations only, never what was said or typed.
 * Times are ms after ✓ (after recording stopped when it stopped at 1 minute, [tick] false); [insertedMs] is null
 * when no text went in. [timings] are whisper.cpp's (Whisper.timings; null when today's model didn't run, since the
 * faster model gives no split), [cpuMs] the process's processor time during the decode (-1: unreadable), [ran] the
 * model that wrote the text, [threads] the threads it ran on (0: not known) and [choice] the language Labs › Automatic
 * listens for the language chose (null with the lab off). */
internal class DictationTimes(val place: DictationPlace, val recordedMs: Long, val keptMs: Long, val model: ModelAtTick,
                              val modelReadyMs: Long, val tick: Boolean, val stoppedMs: Long, val decodeStartedMs: Long,
                              val decodeEndedMs: Long, val insertedMs: Long?, val cpuMs: Long, val timings: LongArray?,
                              val ran: RanOn = RanOn.Standard, val threads: Int = 0, val choice: LanguageChoice? = null)

/** Held in memory only, so it goes when Hex's process ends; Home and the keyboard share the process. */
internal val lastDictation = MutableStateFlow<DictationTimes?>(null)

// The IME calls start/finish/cancel on the main thread. One worker records, another transcribes,
// so a dictation can start while the one before is still transcribing (as desktop Hex queues
// them); results are inserted in the order they were spoken. Every posted result belongs to its
// original ticket, including failures.
internal class MicCapture(
    /** Reads Labs › Dictation sounds at each start. */
    private val context: Context,
    private val recognizer: Recognizer,
    private val place: DictationPlace,
    private val update: (SpeechPhase, String?) -> Unit,
    private val meter: (Float) -> Unit,
    /** The text, what was heard, the options it was written with and the field number [start] was given. */
    private val insert: (String, String, SpeechOptions, Int) -> Unit,
    /** Speech began in a recording started with a [SpeechEnd] (Labs › Dictation › Speech recognizer for apps). */
    private val speaking: () -> Unit = {},
) {
    var preview: ((Long, Int, String) -> Unit)? = null
    var discardPreview: ((Long) -> Unit)? = null
    private val pendingPreview = java.util.concurrent.atomic.AtomicBoolean()
    private class Ticket(val options: SpeechOptions, val field: Int, val end: SpeechEnd?, val audio: Context?) {
        val job = jobs.incrementAndGet()
        var session: QwenSession? = null
        @Volatile var listening: PromptInspector.Pass? = null
        var prose: QwenProse? = null
        fun format(raw: String, fallback: SpeechOptions = options, useProse: Boolean = true): String {
            val qwen = session
            if (useProse && qwen != null) prose?.let { return it.format(raw, qwen.forcedCuts, qwen.trace) }
            return SpokenText.format(raw, fallback)
        }
        var fastLive = false
        val profile = DecodeProfile()
        var log: RecordingLog? = null
        var request = ""
        var finalRequest = ""
        var first = 0
        @Volatile var finish = false
        @Volatile var cancelled = false
        @Volatile var alternate = false
        /** The keyboard's field went away: its notes aren't shown in the next one. */
        var left = false
        var done = false
        var note: String? = null
        var text: String? = null
        /** What the model heard, before formatting: Labs › Learn from my fixes follows the raw words. */
        var heard: String? = null
        /** [options] in the language Labs › Automatic listens for the language chose for it, once decoded. */
        var written: SpeechOptions? = null
        // Labs › Diagnostics' last dictation: System.nanoTime of each step (0: not reached) and sample counts.
        @Volatile var tickAt = 0L
        var preparedAt = 0L
        var prepareLoaded = false
        @Volatile var stoppedAt = 0L
        var recorded = 0
        var kept = 0
        var spent: SpeechModel.Spent? = null
        // Labs › Dictation sounds, as it was when the dictation started: whether it plays them, the start sound's length
        // plus START_GUARD_EXTRA_MS, whether the start sound is still to play or be dropped, when the zeroed head of the
        // recording ends (uptime ms: when the start sound played plus that guard; 0: nothing to zero), whether the start
        // sound played, when the stop sound played (uptime ms, 0: not) and whether the dictation failed (the error sound).
        var sounds = false
        var guardMs = 0L
        @Volatile var startPending = false
        @Volatile var muteEndsAt = 0L
        @Volatile var startSounded = false
        var stopSoundAt = 0L
        var failed = false
    }
    private var delivering: Ticket? = null
    fun editorEvent(message: String) { (delivering ?: active)?.log?.event(message) }

    private fun cancelled(ticket: Ticket) {
        ticket.cancelled = true
        ticket.log?.let { log ->
            log.event("cancel")
            recorder.execute { transcriber.execute { log.event("cancelled", finish = true) } }
        }
    }

    private val main = Handler(Looper.getMainLooper())
    private val recorder = Executors.newSingleThreadExecutor { Thread(it, "Hex dictation") }
    private val transcriber = Executors.newSingleThreadExecutor { Thread(it, "Hex transcription") }
    /** The dictation holding the microphone. */
    private var active: Ticket? = null
    /** Dictations that stopped recording, oldest first, until their text is inserted. */
    private val queue = ArrayDeque<Ticket>()
    /** The dictation Whisper is decoding, so discarding it stops the decode. */
    @Volatile private var decoding: Ticket? = null
    var phase = SpeechPhase.Idle
        private set
    /** Whether a new dictation can start: nothing holds the microphone. */
    val canStart get() = active == null

    val activePrompt: PromptInspector.Pass?
        get() = if (phase == SpeechPhase.Listening && ly.anoma.hex.BuildConfig.HOLIDAY)
            active?.let { ticket ->
                QwenSpeech.inspector.promptFor(ticket.job)?.let {
                    if (it.number == 0) ticket.listening ?: it else it
                }
            } else null

    /** [field]: the keyboard's number for the field it is spoken in, handed back with the text. [end]: the recording
     * also stops by itself once the speech ends (null: only ✓ or the 1-minute stop end it). [audio]: the context the
     * microphone is opened with, so Android counts it for the app that asked (null: Hex's own). */
    fun start(options: SpeechOptions, field: Int = 0, end: SpeechEnd? = null, audio: Context? = null) {
        if (active != null) return
        val fastOptions = options.copy(fastEnglish = true)
        val fast = ly.anoma.hex.BuildConfig.HOLIDAY && place == DictationPlace.Keyboard &&
            engineFor(fastOptions) == Engine.English && options.languages.size == 1 &&
            FastLive.enabled(context) && FastLive.bundled(context)
        val ticket = Ticket(if (fast) fastOptions else options, field, end, audio)
        ticket.fastLive = fast
        ticket.session = if (fast) QwenSession(fast = true) { pcm, partial ->
            if (ticket.cancelled) null else recognizer.decode(pcm, pcm.size, ticket.options,
                if (partial) -ticket.job else ticket.job).text
        } else QwenSpeech.session(context, options, place, ticket.job, ticket.profile,
            { ticket.finish || ticket.stoppedAt != 0L }) { ticket.cancelled }
        ticket.log = DebugRecordings.start(context, place)
        if (ticket.session != null && !fast && QwenProse.enabled(options)) {
            ticket.prose = QwenProse(options)
            DesktopTagger.warm(context, ticket.log)
        }
        ticket.log?.let { log ->
            log.event("job=${ticket.job} source=$place engine=${if (fast) "fast" else if (ticket.session != null) "qwen" else engineFor(ticket.options)}")
            val trace: (String) -> Unit = {
                log.event("${it.substringBefore(' ')} request=${ticket.request} ${it.substringAfter(' ')}")
            }
            ticket.session?.trace = trace
            ticket.profile.trace = trace
            ticket.profile.nativeTiming = { start, end ->
                log.at(start, "native_start request=${ticket.request}")
                log.at(end, "native_end request=${ticket.request}")
            }
        }
        DictationSounds.prepare(context)?.let { ticket.sounds = true; ticket.guardMs = it; ticket.startPending = true }
        active = ticket
        publish(SpeechPhase.Opening)
        // The model loads while the person speaks, not after they let go.
        transcriber.execute {
            try {
                if (!ticket.cancelled) {
                    if (fast) FastLive.prepare(context)
                    ticket.prepareLoaded = if (!fast && ticket.session != null) QwenSpeech.warm(context)
                        else recognizer.prepare(ticket.options)
                    ticket.preparedAt = System.nanoTime()
                    ticket.log?.event("prepared loaded=${ticket.prepareLoaded}")
                }
            } catch (e: Throwable) { ticket.log?.event("prepare_error type=${e.javaClass.simpleName}") }
        }
        recorder.execute {
            try {
                record(ticket)
            } catch (_: SecurityException) {
                complete(ticket, "Allow the microphone in Hex", failed = true)
            } catch (e: Exception) {
                ticket.log?.event("error type=${e.javaClass.simpleName}")
                complete(ticket, "Microphone unavailable. Try again.", failed = true)
            }
        }
    }

    /** ✓, a hold's release, or the keyboard hiding with its field still there: the microphone stops now and what
     * was heard is transcribed. */
    fun finish() {
        val ticket = active ?: return
        if (ticket.tickAt == 0L) ticket.tickAt = System.nanoTime()
        ticket.finish = true
        ticket.log?.at(ticket.tickAt, "stop_requested")
        // Negative jobs are disposable previews. Let sealed segments finish.
        if (ticket.fastLive) recognizer.abort(-ticket.job) else if (ticket.session != null) QwenSpeech.abort(-ticket.job)
        publish(SpeechPhase.Transcribing)
    }

    /** Enter sends the editor's current text. Retire every pending result for
     * that field, including a ✓ that is still decoding. Do not erase a preview
     * or cancel a kept dictation belonging to a different editor. Main thread. */
    fun sendVisible(field: Int): Boolean {
        if (active == null && queue.isEmpty()) return false
        fun matches(ticket: Ticket) = ticket.field == field && !ticket.left
        val sending = active?.takeIf(::matches)
        val pending = queue.filter(::matches)
        if (sending == null && pending.isEmpty()) return false
        if (sending != null) active = null
        queue.removeAll(pending)
        for (ticket in listOfNotNull(sending) + pending) {
            ticket.log?.event("send_visible")
            cancelled(ticket)
            if (ticket.session != null && !ticket.fastLive) {
                if (ticket === sending || ticket === decoding) QwenSpeech.abort(ticket.job)
                QwenSpeech.end(ticket.job)
            }
            // Loading Whisper just to abort an unrelated Qwen decode would
            // block the key event. The alternate recognizer has its own job.
            if (decoding === ticket && (ticket.session == null || ticket.fastLive || ticket.alternate))
                recognizer.abort(ticket.job)
        }
        publish(current())
        return true
    }

    /** The ✕: discards the dictation recording now, else the ones still transcribing. Earlier
     * dictations still arrive when a later one is discarded while it records. */
    fun cancelLatest() {
        val ticket = active
        if (ticket != null) {
            // Like the stop sound, only once the start sound has played.
            if (ticket.sounds && ticket.startSounded) DictationSounds.play(SoundCue.Cancel)
            cancelled(ticket)
            discardPreview?.invoke(ticket.job)
            if (ticket.session != null && !ticket.fastLive) {
                QwenSpeech.abort(ticket.job)
                QwenSpeech.end(ticket.job)
            }
            active = null
            publish(current())
        } else cancel(sound = true)
    }

    /** The keyboard's field went away: a recording stops as with ✓ and is still transcribed, and nothing of it is shown
     * in the next field; [insert] gets each text with its old field number, so the keyboard keeps it rather than type it. */
    fun leave() {
        queue.forEach { it.left = true }
        active?.let { it.left = true; finish() }
    }

    /** Nothing recording or transcribing goes in: Next keyboard, Home or the Quick Settings sheet closing. A decode in progress stops too, or the next dictation's load and decode would wait for it. */
    fun cancel(sound: Boolean = false) {
        // Labs › Dictation sounds: the cancel sound only when the person discards a dictation (✕, Cancel, Home's pages)
        // and something was discarded; Hex closing, the screen going off or a field going away discard silently.
        // A recording counts once its start sound played, like the stop sound; a transcribing one already sounded both.
        val discarded = active?.takeIf { it.startSounded } ?: queue.firstOrNull()
        if (sound && discarded?.sounds == true) DictationSounds.play(SoundCue.Cancel)
        active?.let {
            discardPreview?.invoke(it.job)
            cancelled(it)
            if (it.session != null && !it.fastLive) {
                QwenSpeech.abort(it.job)
                QwenSpeech.end(it.job)
            }
        }
        active = null
        queue.forEach {
            discardPreview?.invoke(it.job)
            cancelled(it)
            if (it.session != null && !it.fastLive) QwenSpeech.end(it.job)
        }
        queue.clear()
        decoding?.takeIf { it.cancelled }?.let { recognizer.abort(it.job); if (it.session != null) QwenSpeech.abort(it.job) }
        publish(SpeechPhase.Idle)
    }

    fun close() { cancel(); recorder.execute { transcriber.shutdown() }; recorder.shutdown() }

    private fun current() = when {
        active != null -> phase.takeIf { it == SpeechPhase.Opening || it == SpeechPhase.Listening } ?: SpeechPhase.Listening
        queue.isNotEmpty() -> SpeechPhase.Transcribing
        else -> SpeechPhase.Idle
    }

    private fun publish(value: SpeechPhase, note: String? = null) {
        phase = value
        update(value, note)
    }

    /** A dictation ends: recording stopped with nothing to transcribe, or its text is ready. */
    private fun complete(ticket: Ticket, note: String? = null, text: String? = null, heard: String? = null,
                         written: SpeechOptions? = null, failed: Boolean = false) = main.post {
        if (active === ticket) active = null
        if (ticket.cancelled) { publish(current()); return@post }
        if (ticket.session != null && !ticket.fastLive) QwenSpeech.end(ticket.job)
        ticket.done = true; ticket.note = note; ticket.text = text; ticket.heard = heard; ticket.written = written
        ticket.failed = failed
        if (ticket !in queue) queue.addLast(ticket)
        var shown: String? = null
        while (queue.firstOrNull()?.done == true) {
            val next = queue.removeFirst()
            if (next.text == null) discardPreview?.invoke(next.job)
            if (!next.left) shown = next.note ?: shown
            delivering = next
            try {
                next.text?.let {
                    next.log?.event("final_offer request=${next.finalRequest} text=$it")
                    insert(it, next.heard ?: it, next.written ?: next.options, next.field)
                }
            } finally {
                delivering = null
                next.log?.event("complete failed=${next.failed} left=${next.left} note=${next.note}", finish = true)
            }
            sound(next)
            next.spent?.let {
                val times = durations(next, it, if (next.text != null) System.nanoTime() else 0L)
                lastDictation.value = times
                // Labs › Pick the English model for this phone: numbers only, and never at a dictation's cost.
                try { recognizer.timed(times, next.options) } catch (_: Exception) {}
            }
        }
        publish(current(), shown)
    }

    /** Labs › Dictation sounds once [ticket]'s outcome is shown: the error sound for a failure, and done for text that
     * went in [DONE_AFTER_STOP_MS] or more after the stop sound. Neither plays while another dictation records, which
     * would hear it. */
    private fun sound(ticket: Ticket) {
        if (!ticket.sounds || active != null) return
        when {
            ticket.failed -> DictationSounds.play(SoundCue.Error)
            ticket.text != null && ticket.stopSoundAt != 0L &&
                SystemClock.uptimeMillis() - ticket.stopSoundAt >= DONE_AFTER_STOP_MS -> DictationSounds.play(SoundCue.Done)
        }
    }

    /** The start sound played at [at] (uptime ms), or never (null): the recorder zeroes up to its end and the guard, and
     * stops zeroing everything it reads. */
    private fun startPlayed(ticket: Ticket, at: Long?) {
        if (at != null) { ticket.muteEndsAt = at + ticket.guardMs; ticket.startSounded = true }
        ticket.startPending = false
    }

    /** [ticket]'s durations once its text went in at [inserted] (0: no text). Arithmetic only. */
    private fun durations(ticket: Ticket, spent: SpeechModel.Spent, inserted: Long): DictationTimes {
        val base = if (ticket.tickAt != 0L) ticket.tickAt else ticket.stoppedAt
        fun ms(at: Long) = (at - base) / 1_000_000
        return DictationTimes(place, ticket.recorded * 1000L / 16_000, ticket.kept * 1000L / 16_000,
            modelAtTick(ticket.tickAt, ticket.preparedAt, ticket.prepareLoaded, spent.loaded),
            if (ticket.preparedAt != 0L) ms(ticket.preparedAt) else 0,
            ticket.tickAt != 0L, ms(ticket.stoppedAt), ms(spent.startedAt), ms(spent.endedAt),
            if (inserted != 0L) ms(inserted) else null, spent.cpuMs, spent.timings, spent.ran, spent.threads, spent.choice)
    }

    /** Recording stopped with audio to transcribe: queue it behind earlier dictations. [note] goes with its text. */
    private fun transcribe(ticket: Ticket, pcm: ShortArray, count: Int, note: String?) = main.post {
        if (active === ticket) active = null
        if (ticket.cancelled) { publish(current()); return@post }
        queue.addLast(ticket)
        ticket.finalRequest = "f$count"
        ticket.log?.event("queued request=f$count end=${ticket.first + ticket.kept}")
        publish(current())
        transcriber.execute {
            // Set before the check: cancel() either sees it and stops the decode, or this sees the ticket cancelled.
            decoding = ticket
            try {
                if (ticket.cancelled) return@execute
                ticket.request = "f$count"
                ticket.log?.event("dequeued request=f$count")
                val local = ticket.session?.update(pcm, final = true)
                if (ticket.cancelled) return@execute
                val silent = ticket.session?.confirmedSilence == true
                val heard = if (silent) Heard("")
                    else if (!local.isNullOrBlank()) Heard(local)
                    else {
                        ticket.alternate = true
                        try {
                            if (ticket.cancelled) return@execute
                            ticket.log?.event("infer_start request=f$count pass=alternate kind=alternate first=${ticket.first} end=${ticket.first + ticket.kept} padded_count=$count")
                            recognizer.decode(pcm, count, ticket.options, ticket.job).also {
                                ticket.log?.event("infer_end request=f$count pass=alternate text=${it.text}")
                            }
                        } finally { ticket.alternate = false }
                    }
                ticket.log?.event("result request=f$count text=${heard.text}")
                ticket.spent = recognizer.spent(ticket.job)
                if (ticket.cancelled) return@execute
                if (place == DictationPlace.Keyboard && ticket.session != null && !ticket.fastLive) {
                    val stop = ticket.tickAt.takeIf { it > 0 } ?: ticket.stoppedAt
                    val lag = if (stop > 0) System.nanoTime() - stop else -1L
                    val report = ticket.profile.report(count, lag, !silent && local.isNullOrBlank())
                    ticket.log?.event(report)
                    Holiday.prefs(context).edit().putString("keyboardQwenProfile", report).apply()
                }
                // Labs › Automatic listens for the language: formatted and inserted in the language it was written in.
                val options = heard.spoken?.let(ticket.options::writtenIn) ?: ticket.options
                val editable = ticket.session == null && ly.anoma.hex.BuildConfig.HOLIDAY &&
                    (place == DictationPlace.Keyboard || place == DictationPlace.Home)
                val conservative = editable && Conservative.eligible(options) &&
                    Holiday.prefs(context).getBoolean("conservative", false)
                // Start before SpokenCleanup removes false starts or corrections. Keep explicit user substitutions.
                val formatOptions = if (conservative || ticket.fastLive) options.copy(clean = false) else options
                val prose = ticket.prose.takeUnless { local.isNullOrBlank() }
                when (val text = heard.text?.let { ticket.format(it, formatOptions, prose != null) }) {
                    null -> complete(ticket, "Couldn’t transcribe. Try again.", failed = true)
                    "" -> complete(ticket, "No speech heard")
                    else -> {
                        val edited = when {
                            ticket.cancelled || !editable -> text
                            conservative -> Conservative.edit(text)
                            else -> Holiday.apply(context, text, options)
                        }
                        val original = if (prose != null)
                            SpokenText.format(heard.text, options.copy(clean = false)) else text
                        complete(ticket, dictationNote(note, heard.note), edited, heard.text,
                            if (edited == original) options else options.copy(beforeEdit = original))
                    }
                }
            } catch (_: UnsatisfiedLinkError) {
                complete(ticket, "Speech model unavailable", failed = true)
            } catch (e: Exception) {
                ticket.log?.event("error type=${e.javaClass.simpleName}")
                complete(ticket, "Couldn’t transcribe. Try again.", failed = true)
            } finally {
                decoding = null
            }
        }
    }

    // Transient exclusive audio focus pauses/ducks media while listening, VOICE_RECOGNITION selects Android's
    // speech input path, and API 31 setCommunicationDevice routes connected Bluetooth HFP/BLE headsets.
    // Test builds queue the finished buffer for writing. Neither consumer mutates it after capture.
    @SuppressLint("MissingPermission")
    private fun record(ticket: Ticket) {
        if (ticket.cancelled) return
        val rate = 16_000
        val block = rate / 25
        val minBuffer = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        check(minBuffer > 0)
        val longForm = ly.anoma.hex.BuildConfig.HOLIDAY && (place == DictationPlace.Keyboard || place == DictationPlace.Home)
        val pcm = ShortArray(rate * if (longForm) 180 else 60)
        val audioManager = context.getSystemService(AudioManager::class.java)
        val focusRequest = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE)
            .setAudioAttributes(AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ASSISTANT)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build())
            .setOnAudioFocusChangeListener {}
            .build()
        var hasFocus = false
        var routedBt = false
        val record = AudioRecord.Builder()
            .apply { ticket.audio?.let { setContext(it) } }
            .setAudioSource(MediaRecorder.AudioSource.VOICE_RECOGNITION)
            .setAudioFormat(AudioFormat.Builder().setSampleRate(rate).setChannelMask(AudioFormat.CHANNEL_IN_MONO)
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT).build())
            // Two seconds, so the reader can fall behind while an earlier dictation transcribes.
            .setBufferSizeInBytes(maxOf(minBuffer, rate * 2 * 2)).build()
        var count = 0
        var voiced = 0
        val edges = SpeechEdges(rate)
        var lastUpdate = 0L
        val live = place == DictationPlace.Keyboard && Holiday.prefs(context).getBoolean("preview", false)
        val fast = ticket.options.fastEnglish && ticket.options.spoken == DictationLanguage.English &&
            !ticket.options.translate && ticket.options.languages.size == 1
        val previewStep = if (ticket.fastLive) rate / 2 else if (ticket.session != null) rate else if (fast) rate / 2 else rate * 2
        val previewWindow = rate * if (fast) 4 else 8
        // Include a little right context beyond the 1.25-second preview gate.
        var nextPreview = if (ticket.session != null && !ticket.fastLive) rate * 13 / 10 else previewStep
        var recordingStarted = 0L
        val silence = Silenced(rate)
        var silenced = false
        var spoke = false
        try {
            check(record.state == AudioRecord.STATE_INITIALIZED)
            if (!ticket.cancelled && !ticket.finish) {
                hasFocus = runCatching {
                    audioManager?.requestAudioFocus(focusRequest) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
                }.getOrDefault(false)
                // Prefer a connected USB microphone to a headset's call channel.
                val usb = runCatching {
                    audioManager?.getDevices(AudioManager.GET_DEVICES_INPUTS)?.firstOrNull {
                        it.type == AudioDeviceInfo.TYPE_USB_DEVICE || it.type == AudioDeviceInfo.TYPE_USB_HEADSET ||
                            it.type == AudioDeviceInfo.TYPE_USB_ACCESSORY
                    }
                }.getOrNull()
                val usbRequested = usb != null && runCatching { record.setPreferredDevice(usb) }.getOrDefault(false)
                val btComm = if (usbRequested) null else runCatching {
                    audioManager?.availableCommunicationDevices?.firstOrNull {
                        it.type == AudioDeviceInfo.TYPE_BLE_HEADSET || it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO
                    }
                }.getOrNull()
                if (btComm != null) {
                    routedBt = runCatching { audioManager?.setCommunicationDevice(btComm) == true }.getOrDefault(false)
                    runCatching {
                        audioManager?.getDevices(AudioManager.GET_DEVICES_INPUTS)?.firstOrNull {
                            it.type == AudioDeviceInfo.TYPE_BLE_HEADSET || it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO
                        }?.let(record::setPreferredDevice)
                    }
                }
                record.startRecording()
                ticket.log?.event("capture_start block=$block live=$live bluetooth=$routedBt usb_requested=$usbRequested")
                recordingStarted = SystemClock.uptimeMillis()
                check(record.recordingState == AudioRecord.RECORDSTATE_RECORDING)
                main.post {
                    if (active === ticket && !ticket.finish) {
                        publish(SpeechPhase.Listening)
                        // Labs › Dictation sounds: the microphone is open. What it hears of this is zeroed below.
                        // A start sound still waiting for its set is dropped once the dictation stopped or was discarded,
                        // so it never plays after the microphone closed.
                        if (ticket.sounds) DictationSounds.play(SoundCue.Start,
                            wanted = { active === ticket && !ticket.finish && !ticket.cancelled }) { at -> startPlayed(ticket, at) }
                    } else ticket.startPending = false
                }
            }
            var lastRoute = -1
            var checkRouteAt = 0
            val useVad = ticket.session != null && !ticket.fastLive
            var emptyReads = 0
            while (!ticket.finish && !ticket.cancelled && !silenced && count < pcm.size) {
                val n = record.read(pcm, count, minOf(block, pcm.size - count), AudioRecord.READ_BLOCKING)
                ticket.log?.event("read first=$count end=${count + maxOf(n, 0)} n=$n")
                if (n == 0) {
                    if (++emptyReads <= 10) continue
                    if (count > 0) break
                    error("AudioRecord returned 0")
                }
                if (n < 0) {
                    if (count > 0) break
                    error("AudioRecord read error: $n")
                }
                emptyReads = 0
                if (count >= checkRouteAt && (ticket.log != null || useVad)) {
                    checkRouteAt = count + rate
                    val route = runCatching { record.routedDevice }.getOrNull()
                    if (route != null && route.id != lastRoute) {
                        lastRoute = route.id
                        val kind = when (route.type) {
                            AudioDeviceInfo.TYPE_BUILTIN_MIC -> "Built-in mic"
                            AudioDeviceInfo.TYPE_USB_DEVICE, AudioDeviceInfo.TYPE_USB_HEADSET,
                            AudioDeviceInfo.TYPE_USB_ACCESSORY -> "USB mic"
                            AudioDeviceInfo.TYPE_BLUETOOTH_SCO, AudioDeviceInfo.TYPE_BLE_HEADSET -> "Bluetooth mic"
                            AudioDeviceInfo.TYPE_WIRED_HEADSET -> "Wired mic"
                            else -> "Microphone"
                        }
                        ticket.log?.event("input_route sample=$count type=${route.type} id=${route.id} mic=${kind.replace(' ', '_')}")
                        ticket.listening = PromptInspector.Pass(0, "Listening · $kind", 0)
                    }
                }
                // The start sound and START_GUARD_EXTRA_MS after it are silence to Whisper (0 with the lab off).
                val muted = startMuteSamples(ticket.startPending, ticket.muteEndsAt, recordingStarted, rate)
                if (count < muted) pcm.fill(0, count, minOf(count + n, muted))
                val heardFrom = maxOf(count, muted)
                if (heardFrom < count + n && silence.block(pcm, heardFrom, count + n)) silenced = true
                var energy = 0.0
                for (i in count until count + n) energy += pcm[i].toDouble() * pcm[i]
                val rms = sqrt(energy / n) / 32768.0
                if (rms > .004) voiced += n
                edges.block(count, n, rms > .004)
                count += n
                // One bounded window in flight, on the same decoder queue. Never commit partial text.
                if ((ticket.session != null || (live && count <= previewWindow)) && count >= nextPreview &&
                    (useVad || voiced > rate / 4) && !ticket.finish &&
                    pendingPreview.compareAndSet(false, true)) {
                    val request = "p$count"
                    nextPreview = count + previewStep
                    val chunk = if (ticket.session != null) pcm.copyOf(count) else pcm.copyOfRange(maxOf(0, count - previewWindow), count)
                    ticket.log?.event("queued request=$request end=$count")
                    try {
                        transcriber.execute {
                            try {
                                if (!ticket.cancelled && !ticket.finish) {
                                    ticket.request = request
                                    ticket.log?.event("dequeued request=$request")
                                    val partial = if (ticket.session != null) ticket.session?.update(chunk, final = false)
                                        else {
                                            ticket.log?.event("infer_start request=$request pass=window kind=preview first=0 end=${chunk.size}")
                                            recognizer.decode(chunk, chunk.size, ticket.options, jobs.incrementAndGet()).text.also {
                                                ticket.log?.event("infer_end request=$request pass=window text=$it")
                                            }
                                        }
                                    ticket.log?.event("result request=$request text=$partial")
                                    val display = if (live && ticket.session != null && !ticket.fastLive && partial != null) {
                                        ticket.format(partial)
                                    } else partial
                                    if (live && !display.isNullOrBlank()) main.post {
                                        if (active === ticket && !ticket.cancelled && !ticket.finish && !ticket.left &&
                                            queue.isEmpty() && phase == SpeechPhase.Listening) {
                                            ticket.log?.event("preview_offer request=$request")
                                            preview?.invoke(ticket.job, ticket.field, display)
                                        } else ticket.log?.event("preview_skipped request=$request")
                                    }
                                } else ticket.log?.event("skipped request=$request")
                            } catch (e: Exception) { ticket.log?.event("preview_error request=$request type=${e.javaClass.simpleName}") }
                            catch (_: UnsatisfiedLinkError) { ticket.log?.event("preview_unavailable request=$request") }
                            finally { pendingPreview.set(false) }
                        }
                    } catch (_: java.util.concurrent.RejectedExecutionException) { pendingPreview.set(false) }
                }
                val end = ticket.end
                if (end != null) {
                    if (!spoke && edges.first >= 0) {
                        spoke = true
                        main.post { if (active === ticket && !ticket.cancelled) speaking() }
                    }
                    // The speech ended: stopped as with ✓, which Diagnostics' last dictation counts it as.
                    if (end.reached(edges, count)) { if (ticket.tickAt == 0L) ticket.tickAt = System.nanoTime(); ticket.log?.at(ticket.tickAt, "auto_stop"); break }
                }
                val now = SystemClock.elapsedRealtime()
                if (now - lastUpdate >= 75) {
                    lastUpdate = now
                    main.post { if (active === ticket && phase == SpeechPhase.Listening) meter(rms.toFloat()) }
                }
            }
        } finally {
            try {
                if (record.recordingState == AudioRecord.RECORDSTATE_RECORDING) record.stop()
            } finally {
                try { record.release() } finally {
                    if (routedBt) runCatching { audioManager?.clearCommunicationDevice() }
                    if (hasFocus) runCatching { audioManager?.abandonAudioFocusRequest(focusRequest) }
                    ticket.log?.event("capture_end end=$count silenced=$silenced")
                    ticket.log?.audio(pcm, count)
                }
            }
        }
        ticket.stoppedAt = System.nanoTime()
        // Labs › Dictation sounds: the stop sound once the microphone is closed, so the recording never holds it; a
        // dictation whose start sound never played (stopped before the microphone opened) stays silent.
        if (ticket.sounds && !ticket.cancelled) main.post {
            if (ticket.startSounded && !ticket.cancelled) { ticket.stopSoundAt = SystemClock.uptimeMillis(); DictationSounds.play(SoundCue.Stop) }
        }
        ticket.recorded = count
        val span = speechSpan(edges.first, edges.last, count, rate)
        // Only with "setprop log.tag.HexSpeech DEBUG": how much audio arrived, never the audio or its words.
        if (Log.isLoggable(LOG_TAG, Log.DEBUG)) Log.d(LOG_TAG, "captured $count samples, $voiced voiced, kept ${span.first}..${span.last + 1}")
        if (ticket.cancelled) return
        // A muted capture stops at once with its own note, rather than listening on and reading as a quiet room.
        if (silenced) {
            complete(ticket, MIC_MUTED_NOTE, failed = true)
            return
        }
        // Qwen checks speech on its decoder queue. A quiet mic can deliver a
        // whole sentence without crossing the legacy Whisper volume threshold.
        if (count < rate / 4 || (ticket.session == null || ticket.fastLive) && voiced < rate / 10) {
            complete(ticket, "No speech heard")
            return
        }
        // Whisper hears the speech and its margins, at least 1.1 s (zeros after it, as before).
        if (ticket.session != null) {
            ticket.kept = count
            transcribe(ticket, pcm.copyOf(count), count, if (count < pcm.size) null else "Stopped at 3 minutes")
            return
        }
        val kept = span.last + 1 - span.first
        ticket.first = span.first
        ticket.kept = kept
        val padded = maxOf(kept, rate + rate / 10)
        val trimmed = ShortArray(padded)
        pcm.copyInto(trimmed, 0, span.first, span.last + 1)
        transcribe(ticket, trimmed, padded, if (count < pcm.size) null else if (longForm) "Stopped at 3 minutes" else "Stopped at 1 minute")
    }
}
