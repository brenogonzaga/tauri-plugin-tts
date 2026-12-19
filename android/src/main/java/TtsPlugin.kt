package com.tts

import android.app.Activity
import android.util.Log
import androidx.appcompat.app.AppCompatActivity
import app.tauri.annotation.Command
import app.tauri.annotation.TauriPlugin
import app.tauri.plugin.Invoke
import app.tauri.plugin.JSArray
import app.tauri.plugin.JSObject
import app.tauri.plugin.Plugin
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Everything but parsing arguments happens on a thread of its own, in the order the commands
 * arrive: the engine is another process, and takes its time to answer.
 */
@TauriPlugin
class TtsPlugin(activity: Activity) : Plugin(activity) {

    /** The plugin outlives its activity, so that is not what it holds on to. */
    private val context = activity.applicationContext

    private val thread = Executors.newSingleThreadScheduledExecutor()
    private val events = SpeechEventRelay()
    private val focus = AudioFocusController(context) { reason ->
        inOrder { speaker.interrupt(SpeechEvent.interrupted(reason)) }
    }
    private val speaker: Speaker = Speaker(
        engine = AndroidSpeechEngine(context, thread),
        focus = focus,
        timer = { delayMs, action ->
            thread.schedule({ guarded(action) }, delayMs, TimeUnit.MILLISECONDS)
        },
        emit = events::emit,
    )

    private var continueInBackground = true

    init {
        inOrder { speaker.start() }
    }

    // region Commands

    @Command
    fun speak(invoke: Invoke) {
        val args = invoke.parseArgs(SpeakArgs::class.java)
        answering(invoke) { speaker.speak(args.toSpeech()) { answer(invoke, it) } }
    }

    @Command
    fun previewVoice(invoke: Invoke) {
        val args = invoke.parseArgs(PreviewVoiceArgs::class.java)
        answering(invoke) { speaker.speak(args.toSpeech()) { answer(invoke, it) } }
    }

    @Command
    fun stop(invoke: Invoke) = answering(invoke) {
        speaker.stop()
        invoke.resolve(success())
    }

    /** Empty while the engine is starting; `isInitialized` tells when it is done. */
    @Command
    fun getVoices(invoke: Invoke) {
        val args = invoke.parseArgs(GetVoicesArgs::class.java)
        answering(invoke) {
            val voices = JSArray()
            for (voice in VoiceCatalog.listable(speaker.voices(refresh = true), args.language)) {
                voices.put(
                    JSObject()
                        .put("id", voice.id)
                        .put("name", voice.displayName())
                        .put("language", voice.languageTag)
                )
            }
            invoke.resolve(JSObject().put("voices", voices))
        }
    }

    @Command
    fun isSpeaking(invoke: Invoke) = answering(invoke) {
        invoke.resolve(JSObject().put("speaking", speaker.isSpeaking))
    }

    @Command
    fun isInitialized(invoke: Invoke) = answering(invoke) {
        invoke.resolve(
            JSObject()
                .put("initialized", speaker.checkReady())
                .put("voiceCount", VoiceCatalog.listable(speaker.voices(), null).size)
        )
    }

    @Command
    fun pauseSpeaking(invoke: Invoke) =
        invoke.resolve(unsupported("Pause is not supported on Android"))

    @Command
    fun resumeSpeaking(invoke: Invoke) =
        invoke.resolve(unsupported("Resume is not supported on Android"))

    @Command
    fun setBackgroundBehavior(invoke: Invoke) {
        continueInBackground = invoke.parseArgs(SetBackgroundBehaviorArgs::class.java)
            .continueInBackground
        invoke.resolve(success())
    }

    @Command
    fun setupEventRelay(invoke: Invoke) {
        events.connect(invoke.parseArgs(SetupEventRelayArgs::class.java).channel)
        invoke.resolve()
    }

    // endregion

    /** An activity recreated for a new configuration never leaves the screen. */
    override fun onStop(activity: AppCompatActivity) {
        if (continueInBackground || activity.isChangingConfigurations) return
        inOrder { speaker.interrupt(SpeechEvent.backgroundPause) }
    }

    override fun onDestroy(activity: AppCompatActivity) {
        if (activity.isFinishing) inOrder { speaker.stop() }
    }

    private fun inOrder(action: () -> Unit) = thread.execute { guarded(action) }

    /** An exception on an executor would go unnoticed, and cancel nothing but this action. */
    private fun guarded(action: () -> Unit) {
        try {
            action()
        } catch (e: Exception) {
            Log.e(TAG, "unexpected failure of the speech engine", e)
        }
    }

    private fun answering(invoke: Invoke, action: () -> Unit) = thread.execute {
        try {
            action()
        } catch (e: Exception) {
            Log.e(TAG, "${invoke.command} failed", e)
            invoke.reject(e.message ?: e.toString(), "OPERATION_FAILED", e)
        }
    }

    private fun answer(invoke: Invoke, answer: Answer) = when (answer) {
        is Answer.Accepted -> invoke.resolve(
            success().put("utteranceId", answer.utteranceId).apply {
                answer.warning?.let { put("warning", it) }
            }
        )
        is Answer.VoiceMissing ->
            invoke.resolve(JSObject().put("success", false).put("warning", answer.warning))
        is Answer.Failed -> {
            events.emit(SpeechEvent.error(null, answer.message))
            invoke.reject(answer.message, answer.code)
        }
    }

    private fun success(): JSObject = JSObject().put("success", true)

    private fun unsupported(reason: String): JSObject =
        JSObject().put("success", false).put("reason", reason)

    private companion object {
        const val TAG = "TtsPlugin"
    }
}
