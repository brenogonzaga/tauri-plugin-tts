package com.tts

import android.content.Context
import android.os.ParcelFileDescriptor
import android.provider.Settings
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/** The speaker with the engine of the device. */
@RunWith(AndroidJUnit4::class)
class SpeakingTest {

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context: Context = instrumentation.targetContext

    private val executor = Executors.newSingleThreadScheduledExecutor()
    private val events = LinkedBlockingQueue<SpeechEvent>()
    private val speaker = Speaker(
        AndroidSpeechEngine(context, executor),
        object : AudioFocus {
            override fun request() = Unit
            override fun release() = Unit
        },
        { delayMs, action -> executor.schedule(action, delayMs, TimeUnit.MILLISECONDS) },
        events::add,
    )

    @Before
    fun start() = onSpeaker { speaker.start() }

    @After
    fun stop() {
        onSpeaker { speaker.stop() }
        executor.shutdown()
    }

    private fun <T> onSpeaker(action: () -> T): T = executor.submit(Callable(action)).get()

    private fun say(text: String, isQueued: Boolean = false): String {
        val answers = LinkedBlockingQueue<Answer>()
        onSpeaker { speaker.speak(Speech(text, isQueued = isQueued), answers::add) }
        val answer = answers.poll(35, TimeUnit.SECONDS)
        assertTrue("$answer", answer is Answer.Accepted)
        return (answer as Answer.Accepted).utteranceId
    }

    private fun next(seconds: Long = 20): String? =
        events.poll(seconds, TimeUnit.SECONDS)?.let { "${it.type} ${it.id}" }

    @Test
    fun utterancesTakeTurns() {
        val first = say("One")
        val second = say("Two", isQueued = true)

        assertEquals("speech:start $first", next())
        assertEquals("speech:finish $first", next())
        assertEquals("speech:start $second", next())
        assertEquals("speech:finish $second", next())
        assertFalse(onSpeaker { speaker.isSpeaking })
    }

    @Test
    fun aTextLongerThanTheEngineAllowsIsSpoken() {
        val id = say("A sentence that is spoken. ".repeat(400))

        assertEquals("speech:start $id", next())
        assertNull(next(seconds = 2))
        onSpeaker { speaker.stop() }
        assertEquals("speech:cancel $id", next())
        assertNull(next(seconds = 2))
    }

    @Test
    fun anEngineThatDiesEndsItsUtteranceAndTheNextOneIsSpoken() {
        say("Warming up")
        next()
        next()

        val lost = say("This sentence will never be finished. ".repeat(10))
        assertEquals("speech:start $lost", next())
        val engine = Settings.Secure.getString(context.contentResolver, "tts_default_synth")
            ?: "com.google.android.tts"
        shell("am force-stop $engine")
        assertEquals("speech:error $lost", next())

        val id = say("Back again")
        assertEquals("speech:start $id", next())
        assertEquals("speech:finish $id", next())
    }

    private fun shell(command: String) {
        val output = instrumentation.uiAutomation.executeShellCommand(command)
        ParcelFileDescriptor.AutoCloseInputStream(output).use { it.readBytes() }
    }
}
