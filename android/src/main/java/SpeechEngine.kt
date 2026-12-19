package com.tts

/** Android's text-to-speech engine, as far as the [Speaker] is concerned. */
interface SpeechEngine {

    /** What the engine reports. [id] is the one given to [speak]. */
    interface Listener {
        fun onReady(success: Boolean)
        fun onStart(id: String)
        fun onDone(id: String)
        fun onStop(id: String)
        fun onError(id: String, message: String)
    }

    /** The longest text [speak] accepts. */
    val maxLength: Int
    val isSpeaking: Boolean

    /** Connects to the engine, replacing the previous connection. */
    fun start(listener: Listener)

    /** The installed voices. Asking the engine again is slow enough to be optional. */
    fun voices(refresh: Boolean = false): List<VoiceInfo>

    /** Returns false, changing nothing, when the engine does not have that voice. */
    fun use(voice: VoiceChoice): Boolean

    /** Queues [text]. Returns false when the engine refuses it. */
    fun speak(id: String, text: String, speech: Speech): Boolean

    /** Drops the queue and whatever is being spoken. */
    fun stop()
}

/** Runs actions later, on the thread that everything else happens on. */
fun interface Timer {
    fun after(delayMs: Long, action: () -> Unit)
}
