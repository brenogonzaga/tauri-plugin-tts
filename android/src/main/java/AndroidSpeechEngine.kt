package com.tts

import android.content.Context
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import android.util.Log
import java.util.Locale
import java.util.concurrent.Executor

/** Reports to its listener through [executor]; Android calls back on threads of its own. */
class AndroidSpeechEngine(
    private val context: Context,
    private val executor: Executor,
) : SpeechEngine {

    private var tts: TextToSpeech? = null
    private var voices: List<Voice> = emptyList()

    /** The engine keeps the last voice, and setting one is slow. */
    private var current: VoiceChoice = VoiceChoice.Default

    override val maxLength: Int = TextToSpeech.getMaxSpeechInputLength()

    override val isSpeaking: Boolean get() = tts?.isSpeaking == true

    override fun start(listener: SpeechEngine.Listener) {
        tts?.shutdown()
        tts = null
        voices = emptyList()
        current = VoiceChoice.Default

        try {
            var created: TextToSpeech? = null
            // Called from inside the constructor when the device has no engine at all.
            created = TextToSpeech(context) { status ->
                executor.execute {
                    if (tts === created) listener.onReady(status == TextToSpeech.SUCCESS)
                }
            }
            created.setOnUtteranceProgressListener(Progress(listener))
            tts = created
        } catch (e: Exception) {
            Log.e("TtsPlugin", "the speech engine could not be created", e)
            executor.execute { listener.onReady(false) }
        }
    }

    override fun voices(refresh: Boolean): List<VoiceInfo> {
        if (refresh || voices.isEmpty()) {
            // Some engines throw here, and an engine that lost its connection has none.
            val installed = runCatching { tts?.voices }.getOrNull().orEmpty()
            if (installed.isNotEmpty()) voices = installed.toList()
        }
        return voices.map(VoiceInfo::from)
    }

    override fun use(voice: VoiceChoice): Boolean {
        val tts = this.tts ?: return false
        if (voice == current) return true

        val isSet = when (voice) {
            is VoiceChoice.Default ->
                tts.defaultVoice?.let(tts::setVoice) == TextToSpeech.SUCCESS
            is VoiceChoice.ById ->
                voices.any { it.name == voice.id && tts.setVoice(it) == TextToSpeech.SUCCESS }
            is VoiceChoice.ByLanguage -> {
                val locale = Locale.forLanguageTag(voice.tag.replace('_', '-'))
                tts.setLanguage(locale) >= TextToSpeech.LANG_AVAILABLE
            }
        }
        if (isSet) current = voice
        return isSet
    }

    override fun speak(id: String, text: String, speech: Speech): Boolean {
        val tts = this.tts ?: return false
        tts.setSpeechRate(speech.rate)
        tts.setPitch(speech.pitch)
        val parameters = Bundle().apply {
            putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, speech.volume)
        }
        return tts.speak(text, TextToSpeech.QUEUE_ADD, parameters, id) == TextToSpeech.SUCCESS
    }

    override fun stop() {
        tts?.stop()
    }

    private inner class Progress(
        private val listener: SpeechEngine.Listener,
    ) : UtteranceProgressListener() {

        override fun onStart(id: String?) = report(id, listener::onStart)

        override fun onDone(id: String?) = report(id, listener::onDone)

        override fun onStop(id: String?, interrupted: Boolean) = report(id, listener::onStop)

        @Deprecated("Superseded by onError(String, Int)")
        override fun onError(id: String?) = onError(id, TextToSpeech.ERROR)

        override fun onError(id: String?, errorCode: Int) =
            report(id) { listener.onError(it, describe(errorCode)) }

        private fun report(id: String?, action: (String) -> Unit) {
            if (id != null) executor.execute { action(id) }
        }
    }

    private fun describe(errorCode: Int): String = when (errorCode) {
        TextToSpeech.ERROR_INVALID_REQUEST -> "Invalid request"
        TextToSpeech.ERROR_NETWORK -> "Network error"
        TextToSpeech.ERROR_NETWORK_TIMEOUT -> "Network timeout"
        TextToSpeech.ERROR_NOT_INSTALLED_YET -> "The voice is not installed yet"
        TextToSpeech.ERROR_OUTPUT -> "Output error"
        TextToSpeech.ERROR_SERVICE -> "Service error"
        TextToSpeech.ERROR_SYNTHESIS -> "Synthesis error"
        else -> "Speech synthesis failed ($errorCode)"
    }
}
