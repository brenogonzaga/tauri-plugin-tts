package com.tts

import app.tauri.annotation.InvokeArg
import app.tauri.plugin.Channel

// The Rust side has validated all of these: it is the only caller.

@InvokeArg
class SpeakArgs {
    var text: String = ""
    var language: String? = null
    var voiceId: String? = null
    var rate: Float = 1.0f
    var pitch: Float = 1.0f
    var volume: Float = 1.0f
    var queueMode: String = "flush"

    fun toSpeech() = Speech(
        text = text,
        voiceId = voiceId,
        language = language,
        rate = rate,
        pitch = pitch,
        volume = volume,
        isQueued = queueMode == "add",
    )
}

@InvokeArg
class GetVoicesArgs {
    var language: String? = null
}

@InvokeArg
class PreviewVoiceArgs {
    var voiceId: String = ""
    var text: String = ""

    fun toSpeech() = Speech(text = text, voiceId = voiceId, needsExactVoice = true)
}

@InvokeArg
class SetBackgroundBehaviorArgs {
    var continueInBackground: Boolean = true
}

@InvokeArg
class SetupEventRelayArgs {
    lateinit var channel: Channel
}
