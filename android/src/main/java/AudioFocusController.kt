package com.tts

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log

/**
 * Holds audio focus and an active [MediaSession] for the duration of an utterance.
 *
 * Focus is requested as `AUDIOFOCUS_GAIN_TRANSIENT`, not `AUDIOFOCUS_GAIN`: the Google TTS
 * engine runs as a separate service and requests its own focus to play the synthesized
 * audio. With a permanent request the system answers that with `AUDIOFOCUS_LOSS` to this
 * listener, which stops the very utterance it was granted for.
 */
class AudioFocusController(
    private val context: Context,
    private val onLoss: (reason: String) -> Unit,
) : AudioFocus {
    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager

    private var request: AudioFocusRequest? = null
    private var isHeld = false

    private val mediaSession = try {
        MediaSession(context, "TtsPlugin").apply {
            setCallback(
                object : MediaSession.Callback() {
                    override fun onStop() = onLoss("media_stop")
                },
                Handler(Looper.getMainLooper()),
            )
            setPlaybackState(stoppedState)
        }
    } catch (e: Exception) {
        Log.e("TtsPlugin", "MediaSession unavailable", e)
        null
    }

    private val listener = AudioManager.OnAudioFocusChangeListener { change ->
        when (change) {
            AudioManager.AUDIOFOCUS_LOSS ->
                onLoss("audio_focus_lost")
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT ->
                onLoss("audio_focus_transient_loss")
            // Ducking is an option, but speech at a lower volume is not worth hearing.
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK ->
                onLoss("audio_focus_duck")
        }
    }

    /** Headphones were unplugged; speaking on would let everybody hear it. */
    private val outputLost = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = onLoss("route_change")
    }

    override fun request() {
        if (isHeld) return
        val granted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
                .setAudioAttributes(speechAttributes)
                .setOnAudioFocusChangeListener(listener)
                .build()
                .also { request = it }
                .let { audioManager?.requestAudioFocus(it) }
        } else {
            @Suppress("DEPRECATION")
            audioManager?.requestAudioFocus(
                listener,
                AudioManager.STREAM_MUSIC,
                AudioManager.AUDIOFOCUS_GAIN_TRANSIENT,
            )
        }

        isHeld = granted == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        if (isHeld) {
            context.registerReceiver(
                outputLost,
                IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY),
            )
            mediaSession?.isActive = true
            mediaSession?.setPlaybackState(playingState)
        }
    }

    override fun release() {
        if (isHeld) context.unregisterReceiver(outputLost)
        isHeld = false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            request?.let { audioManager?.abandonAudioFocusRequest(it) }
            request = null
        } else {
            @Suppress("DEPRECATION")
            audioManager?.abandonAudioFocus(listener)
        }

        mediaSession?.setPlaybackState(stoppedState)
        mediaSession?.isActive = false
    }

    private companion object {
        val speechAttributes: AudioAttributes = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            .build()

        private val playingState: PlaybackState = PlaybackState.Builder()
            .setActions(PlaybackState.ACTION_STOP)
            .setState(PlaybackState.STATE_PLAYING, PlaybackState.PLAYBACK_POSITION_UNKNOWN, 1f)
            .build()

        private val stoppedState: PlaybackState = PlaybackState.Builder()
            .setState(PlaybackState.STATE_STOPPED, PlaybackState.PLAYBACK_POSITION_UNKNOWN, 0f)
            .build()
    }
}
