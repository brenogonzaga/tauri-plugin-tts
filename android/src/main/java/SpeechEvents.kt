package com.tts

import app.tauri.plugin.Channel
import app.tauri.plugin.JSObject

/** Something that happened to an utterance, or to all of them when [id] is null. */
data class SpeechEvent(
    val type: String,
    val id: String? = null,
    val error: String? = null,
    val interrupted: Boolean? = null,
    val reason: String? = null,
) {
    companion object {
        fun start(id: String) = SpeechEvent("speech:start", id)
        fun finish(id: String) = SpeechEvent("speech:finish", id)
        fun error(id: String?, error: String) = SpeechEvent("speech:error", id, error = error)

        /** [interrupted] tells whether some of it was heard. */
        fun cancel(id: String, interrupted: Boolean) =
            SpeechEvent("speech:cancel", id, interrupted = interrupted)

        fun interrupted(reason: String) = SpeechEvent("speech:interrupted", reason = reason)

        val backgroundPause = SpeechEvent("speech:backgroundPause", reason = "app_paused")
    }
}

/** Forwards events to Rust, which re-emits them as `tts://<type>`, the same as on desktop. */
class SpeechEventRelay {
    @Volatile private var channel: Channel? = null

    fun connect(channel: Channel) {
        this.channel = channel
    }

    fun emit(event: SpeechEvent) {
        channel?.send(
            JSObject().apply {
                put("eventType", event.type)
                event.id?.let { put("id", it) }
                event.error?.let { put("error", it) }
                event.interrupted?.let { put("interrupted", it) }
                event.reason?.let { put("reason", it) }
            }
        )
    }
}
