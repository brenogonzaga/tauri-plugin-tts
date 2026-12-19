package com.tts

import java.util.UUID

/** Something to say, and how. */
data class Speech(
    val text: String,
    val voiceId: String? = null,
    val language: String? = null,
    val rate: Float = 1f,
    val pitch: Float = 1f,
    val volume: Float = 1f,
    /** Waits for what is being spoken instead of replacing it. */
    val isQueued: Boolean = false,
    /** Stays silent rather than speaking with any voice but [voiceId]. */
    val needsExactVoice: Boolean = false,
)

/** What became of a request to speak. */
sealed interface Answer {
    /** [warning] is set when another voice than the one asked for speaks. */
    data class Accepted(val utteranceId: String, val warning: String?) : Answer
    data class VoiceMissing(val warning: String) : Answer
    data class Failed(val code: String, val message: String) : Answer
}

/** The right to be heard, shared with the other apps on the device. */
interface AudioFocus {
    fun request()
    fun release()
}

/**
 * Speaks one utterance after the other, and gives each exactly one end.
 *
 * The engine starts late, limits the length of a text, and when its process dies says
 * nothing about the utterances it took along. Callers notice none of that.
 *
 * Lives on a single thread: the one [timer] runs on.
 */
class Speaker(
    private val engine: SpeechEngine,
    private val focus: AudioFocus,
    private val timer: Timer,
    private val emit: (SpeechEvent) -> Unit,
) : SpeechEngine.Listener {

    private enum class State { STARTING, READY, FAILED }

    private class Request(
        val speech: Speech,
        val isRetry: Boolean = false,
        val reply: (Answer) -> Unit,
    )

    /** The engine knows it as several texts when it is longer than the engine allows. */
    private class Utterance(val lastPart: Int) {
        val id = UUID.randomUUID().toString()
        var hasBegun = false

        fun partId(part: Int) = "$id/$part"
    }

    private var state = State.STARTING
    private val waiting = ArrayDeque<Request>()

    /** Oldest first. */
    private val inFlight = ArrayDeque<Utterance>()

    /** Some engines never call back; then [watch] has to tell when an utterance ended. */
    private var engineCallsBack = false
    private var isWatching = false
    private var silenceMs = 0L

    val isSpeaking: Boolean get() = inFlight.isNotEmpty()

    fun start() {
        state = State.STARTING
        engine.start(this)
    }

    /** Looks again when there was no engine, because the user can install one any time. */
    fun checkReady(): Boolean {
        if (state == State.FAILED) start()
        return state == State.READY
    }

    fun voices(refresh: Boolean = false): List<VoiceInfo> =
        if (checkReady()) engine.voices(refresh) else emptyList()

    fun speak(speech: Speech, reply: (Answer) -> Unit) {
        val request = Request(speech, reply = reply)
        if (checkReady()) begin(request) else wait(request)
    }

    fun stop() {
        answerWaiting { Answer.Failed(FAILED, "Stopped before the speech engine was ready") }
        silence()
        focus.release()
    }

    /** Android cannot pause speech, so whatever takes the audio away ends it. */
    fun interrupt(event: SpeechEvent) {
        if (!isSpeaking) return
        emit(event)
        stop()
    }

    // region Requests

    private fun wait(request: Request) {
        if (request.isRetry) waiting.addFirst(request) else waiting.addLast(request)
        timer.after(START_TIMEOUT_MS) {
            if (waiting.remove(request)) {
                request.reply(Answer.Failed(FAILED, "The speech engine did not start in time"))
            }
        }
    }

    private fun answerWaiting(answer: () -> Answer) {
        while (true) (waiting.removeFirstOrNull() ?: return).reply(answer())
    }

    private fun begin(request: Request) {
        val speech = request.speech
        val (voice, warning) = chooseVoice(speech)
        if (speech.needsExactVoice && warning != null) {
            return request.reply(Answer.VoiceMissing("Voice '${speech.voiceId}' not found"))
        }

        if (!speech.isQueued) silence()
        focus.request()
        val isAvailable = engine.use(voice) || voice == VoiceChoice.Default
        val replaced = if (isAvailable) warning else fallBack(speech)

        val parts = splitText(speech.text, engine.maxLength)
        val utterance = Utterance(parts.lastIndex)
        inFlight.add(utterance)
        val isAccepted = parts.withIndex().all { (index, part) ->
            engine.speak(utterance.partId(index), part, speech)
        }

        if (isAccepted) {
            watch()
            request.reply(Answer.Accepted(utterance.id, replaced))
        } else {
            inFlight.remove(utterance)
            recover(request)
        }
    }

    private fun chooseVoice(speech: Speech): Selection {
        val choice = VoiceCatalog.choose(engine.voices(), speech.voiceId, speech.language)
        // The user may have installed it since the voices were listed.
        return if (choice.warning == null) {
            choice
        } else {
            VoiceCatalog.choose(engine.voices(refresh = true), speech.voiceId, speech.language)
        }
    }

    private fun fallBack(speech: Speech): String {
        engine.use(VoiceChoice.Default)
        return speech.voiceId?.let { "Voice '$it' not found, using the default voice" }
            ?: "Language '${speech.language}' has no installed voice, using the default voice"
    }

    /** An engine that refuses to speak lost its connection; a new one usually works. */
    private fun recover(request: Request) {
        endAll { SpeechEvent.error(it.id, "The speech engine was restarted") }
        if (request.isRetry) {
            focus.release()
            request.reply(Answer.Failed(ENGINE_ERROR, "The speech engine refused to speak"))
        } else {
            wait(Request(request.speech, isRetry = true, request.reply))
            start()
        }
    }

    // endregion

    // region Utterances

    private fun silence() {
        endAll { SpeechEvent.cancel(it.id, interrupted = it.hasBegun) }
        engine.stop()
    }

    private fun endAll(event: (Utterance) -> SpeechEvent) {
        while (true) end(inFlight.firstOrNull() ?: return, event)
    }

    private fun end(utterance: Utterance, event: (Utterance) -> SpeechEvent) {
        inFlight.remove(utterance)
        emit(event(utterance))
    }

    private fun begun(utterance: Utterance) {
        if (utterance.hasBegun) return
        utterance.hasBegun = true
        emit(SpeechEvent.start(utterance.id))
    }

    /**
     * Ends the utterances the engine has gone quiet about.
     *
     * An engine known to call back died when it stays silent for long. One that never did is
     * done when it stops speaking; it stops for a moment before the last sounds are heard.
     */
    private fun watch() {
        silenceMs = 0
        if (isWatching) return
        isWatching = true
        tick()
    }

    private fun tick(): Unit = timer.after(TICK_MS) {
        val current = inFlight.firstOrNull()
        if (current == null) {
            isWatching = false
            return@after
        }

        silenceMs = if (engine.isSpeaking) 0 else silenceMs + TICK_MS
        if (silenceMs == 0L && !engineCallsBack) begun(current)

        val isDone = current.hasBegun && !engineCallsBack
        if (silenceMs >= (if (isDone) DONE_AFTER_MS else DEAD_AFTER_MS)) {
            endAll {
                if (isDone) SpeechEvent.finish(it.id)
                else SpeechEvent.error(it.id, "The speech engine stopped responding")
            }
            focus.release()
        }
        tick()
    }

    // endregion

    // region Engine callbacks

    override fun onReady(success: Boolean) {
        state = if (success) State.READY else State.FAILED
        if (success) {
            // Starting over is what begin() may do.
            while (state == State.READY) begin(waiting.removeFirstOrNull() ?: return)
        } else {
            focus.release()
            answerWaiting { Answer.Failed(FAILED, NO_ENGINE) }
        }
    }

    override fun onStart(id: String) = heard(id) { utterance, _ -> begun(utterance) }

    override fun onDone(id: String) = heard(id) { utterance, part ->
        if (part == utterance.lastPart) end(utterance) { SpeechEvent.finish(it.id) }
    }

    override fun onStop(id: String) = heard(id) { utterance, _ ->
        end(utterance) { SpeechEvent.cancel(it.id, interrupted = it.hasBegun) }
    }

    override fun onError(id: String, message: String) = heard(id) { utterance, _ ->
        end(utterance) { SpeechEvent.error(it.id, message) }
    }

    /** Utterances that were stopped or replaced have ended already and are not found. */
    private fun heard(partId: String, action: (Utterance, part: Int) -> Unit) {
        engineCallsBack = true
        silenceMs = 0
        val utterance = inFlight.find { it.id == partId.substringBefore('/') } ?: return
        action(utterance, partId.substringAfter('/').toInt())
        if (inFlight.isEmpty()) focus.release()
    }

    // endregion

    private companion object {
        const val FAILED = "OPERATION_FAILED"
        const val ENGINE_ERROR = "TTS_ENGINE_ERROR"
        const val NO_ENGINE = "There is no working text-to-speech engine on this device. " +
            "Install one in Settings > Accessibility."

        const val START_TIMEOUT_MS = 30_000L
        const val TICK_MS = 250L
        const val DONE_AFTER_MS = 1_500L
        const val DEAD_AFTER_MS = 10_000L
    }
}

/**
 * Cuts [text] into parts of at most [maxLength], where a pause is least noticeable: after a
 * sentence, or else between words.
 */
fun splitText(text: String, maxLength: Int): List<String> {
    val parts = mutableListOf<String>()
    var rest = text
    while (rest.length > maxLength) {
        val window = rest.substring(0, maxLength)
        var end = SENTENCE_END.findAll(window).lastOrNull()?.let { it.range.last + 1 } ?: 0
        if (end == 0) end = window.indexOfLast(Char::isWhitespace) + 1
        // Half an emoji is not a character.
        if (end == 0) end = if (window.last().isHighSurrogate()) maxLength - 1 else maxLength
        parts += rest.substring(0, end)
        rest = rest.substring(end)
    }
    return parts + rest
}

private val SENTENCE_END = Regex("[.!?]\\s|[\n。！？]")
