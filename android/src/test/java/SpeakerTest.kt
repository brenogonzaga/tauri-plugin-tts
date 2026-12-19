package com.tts

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

private class FakeEngine : SpeechEngine {
    lateinit var listener: SpeechEngine.Listener
    var starts = 0
    var refusals = 0
    var missingLanguage = false
    val voice = mutableListOf<VoiceChoice>()

    /** What it was told to say and has not finished or dropped, as ID to text. */
    val queue = mutableListOf<Pair<String, String>>()

    override val maxLength = 20
    override var isSpeaking = false

    override fun start(listener: SpeechEngine.Listener) {
        starts++
        this.listener = listener
        queue.clear()
    }

    override fun voices(refresh: Boolean) = listOf("en-us-x-a", "pt-br-x-b").map {
        VoiceInfo(it, it.take(5), "", "", requiresNetwork = false)
    }

    override fun use(voice: VoiceChoice): Boolean {
        if (voice is VoiceChoice.ByLanguage && missingLanguage) return false
        this.voice += voice
        return true
    }

    override fun speak(id: String, text: String, speech: Speech): Boolean {
        if (refusals > 0) return false.also { refusals-- }
        queue += id to text
        return true
    }

    override fun stop() {
        queue.toList().also { queue.clear() }.forEach { listener.onStop(it.first) }
    }

    fun startNext() = listener.onStart(queue.first().first)
    fun finishNext() = listener.onDone(queue.removeAt(0).first)
}

private class FakeTimer : Timer {
    private var now = 0L
    private val actions = mutableListOf<Pair<Long, () -> Unit>>()

    override fun after(delayMs: Long, action: () -> Unit) {
        actions += now + delayMs to action
    }

    fun advance(ms: Long) {
        val end = now + ms
        while (true) {
            val next = actions.filter { it.first <= end }.minByOrNull { it.first } ?: break
            actions.remove(next)
            now = next.first
            next.second()
        }
        now = end
    }
}

private class FakeFocus : AudioFocus {
    val log = mutableListOf<String>()
    override fun request() { log += "request" }
    override fun release() { log += "release" }
}

class SpeakerTest {
    private val engine = FakeEngine()
    private val timer = FakeTimer()
    private val focus = FakeFocus()
    private val events = mutableListOf<SpeechEvent>()
    private val speaker = Speaker(engine, focus, timer, events::add)

    private val ids = mutableListOf<String>()
    private val log get() = events.map { "${it.type.removePrefix("speech:")} ${ids.indexOf(it.id)}" }

    @Before
    fun start() = speaker.start()

    private fun ready() = speaker.onReady(true)

    private fun ask(text: String, build: Speech.() -> Speech = { this }): () -> Answer? {
        var answer: Answer? = null
        speaker.speak(Speech(text).build()) {
            assertNull("answered twice", answer)
            answer = it
        }
        return { answer }
    }

    private fun say(text: String, build: Speech.() -> Speech = { this }): Answer.Accepted =
        (ask(text, build)() as Answer.Accepted).also { ids += it.utteranceId }

    private fun queue(text: String) = say(text) { copy(isQueued = true) }

    @Test
    fun `an utterance starts, finishes and gives the audio back`() {
        ready()
        assertNull(say("Hello").warning)
        assertTrue(speaker.isSpeaking)

        engine.startNext()
        engine.finishNext()
        assertEquals(listOf("start 0", "finish 0"), log)
        assertFalse(speaker.isSpeaking)
        assertEquals("release", focus.log.last())
    }

    @Test
    fun `speaking replaces what is being spoken and what is queued`() {
        ready()
        say("one")
        queue("two")
        engine.startNext()
        say("three")
        engine.startNext()
        engine.finishNext()

        assertEquals(listOf("start 0", "cancel 0", "cancel 1", "start 2", "finish 2"), log)
        assertEquals(listOf(true, false), events.mapNotNull { it.interrupted })
        assertFalse("the audio was given back in between", focus.log.dropLast(1).contains("release"))
    }

    @Test
    fun `queued utterances take turns`() {
        ready()
        say("one")
        queue("two")
        repeat(2) {
            engine.startNext()
            engine.finishNext()
        }

        assertEquals(listOf("start 0", "finish 0", "start 1", "finish 1"), log)
        assertEquals(1, focus.log.count { it == "release" })
    }

    @Test
    fun `stopping ends everything once`() {
        ready()
        say("one")
        queue("two")
        engine.startNext()
        speaker.stop()
        speaker.stop()

        assertEquals(listOf("start 0", "cancel 0", "cancel 1"), log)
        assertFalse(speaker.isSpeaking)
    }

    @Test
    fun `a text longer than the engine allows is still one utterance`() {
        ready()
        say("First sentence. Second sentence. Third.")
        assertEquals(
            listOf("First sentence. ", "Second sentence. ", "Third."),
            engine.queue.map { it.second },
        )

        repeat(3) {
            engine.startNext()
            engine.finishNext()
        }
        assertEquals(listOf("start 0", "finish 0"), log)
    }

    @Test
    fun `a failing part fails the utterance`() {
        ready()
        say("First sentence. Second.")
        engine.startNext()
        engine.listener.onError(engine.queue.first().first, "Network error")

        assertEquals(listOf("start 0", "error 0"), log)
        assertEquals("Network error", events.last().error)
    }

    @Test
    fun `requests wait for the engine in order`() {
        val first = ask("one")
        val second = ask("two") { copy(isQueued = true) }
        assertNull(first())

        ready()
        assertTrue(first() is Answer.Accepted && second() is Answer.Accepted)
        assertEquals(listOf("one", "two"), engine.queue.map { it.second })
        timer.advance(60_000)
        assertEquals(1, engine.starts)
    }

    @Test
    fun `an engine that never starts fails the request`() {
        val answer = ask("one")
        timer.advance(29_000)
        assertNull(answer())
        timer.advance(1_000)
        assertEquals("OPERATION_FAILED", (answer() as Answer.Failed).code)
    }

    @Test
    fun `stopping forgets requests that are waiting`() {
        val answer = ask("one")
        speaker.stop()
        ready()

        assertTrue(answer() is Answer.Failed)
        assertTrue(engine.queue.isEmpty())
    }

    @Test
    fun `an engine installed later is found`() {
        val failed = ask("one")
        speaker.onReady(false)
        assertTrue((failed() as Answer.Failed).message.contains("no working"))
        assertFalse(speaker.isSpeaking)

        assertFalse(speaker.checkReady())
        assertEquals(2, engine.starts)
        ready()
        assertTrue(speaker.checkReady())
        assertTrue(speaker.voices().isNotEmpty())
    }

    @Test
    fun `an engine that refuses is replaced once`() {
        ready()
        say("one")
        engine.refusals = 1
        val retried = ask("two")
        assertNull(retried())
        assertEquals("cancel 0", log.last())

        ready()
        assertTrue(retried() is Answer.Accepted)
        assertEquals(listOf("two"), engine.queue.map { it.second })

        engine.refusals = 2
        val refused = ask("three")
        ready()
        assertEquals("TTS_ENGINE_ERROR", (refused() as Answer.Failed).code)
        assertEquals("release", focus.log.last())
    }

    @Test
    fun `an engine that dies ends what it was saying`() {
        ready()
        say("one")
        queue("two")
        engine.isSpeaking = true
        engine.startNext()
        timer.advance(60_000)
        assertEquals(listOf("start 0"), log)

        engine.isSpeaking = false
        timer.advance(9_000)
        assertTrue(speaker.isSpeaking)
        timer.advance(2_000)
        assertEquals(listOf("start 0", "error 0", "error 1"), log)
        assertEquals("release", focus.log.last())
    }

    @Test
    fun `an engine without callbacks is followed by listening to it`() {
        ready()
        say("one")
        timer.advance(1_000)
        engine.isSpeaking = true
        timer.advance(1_000)
        assertEquals(listOf("start 0"), log)

        // Shorter than the silence an engine falls into before the last sounds are heard.
        engine.isSpeaking = false
        timer.advance(1_000)
        engine.isSpeaking = true
        timer.advance(5_000)
        assertTrue(speaker.isSpeaking)

        engine.isSpeaking = false
        timer.advance(2_000)
        assertEquals(listOf("start 0", "finish 0"), log)
    }

    @Test
    fun `an engine that never begins is given up`() {
        ready()
        say("one")
        timer.advance(11_000)

        assertEquals(listOf("error 0"), log)
    }

    @Test
    fun `losing the audio ends the speech and says why`() {
        ready()
        speaker.interrupt(SpeechEvent.backgroundPause)
        assertTrue(log.isEmpty())

        say("one")
        engine.startNext()
        speaker.interrupt(SpeechEvent.interrupted("audio_focus_lost"))
        assertEquals(listOf("start 0", "interrupted -1", "cancel 0"), log)
        assertEquals("audio_focus_lost", events[1].reason)
    }

    @Test
    fun `each request chooses its own voice`() {
        ready()
        say("one") { copy(voiceId = "pt-br-x-b") }
        say("two")
        say("three") { copy(language = "pt") }

        assertEquals(
            listOf(
                VoiceChoice.ById("pt-br-x-b"),
                VoiceChoice.Default,
                VoiceChoice.ByLanguage("pt"),
            ),
            engine.voice,
        )
    }

    @Test
    fun `a missing voice or language is replaced with a warning`() {
        ready()
        assertTrue(say("one") { copy(voiceId = "gone") }.warning!!.contains("'gone'"))

        engine.missingLanguage = true
        assertTrue(say("two") { copy(language = "xx") }.warning!!.contains("'xx'"))
        assertEquals(VoiceChoice.Default, engine.voice.last())
    }

    @Test
    fun `a preview never speaks with another voice`() {
        ready()
        say("one")
        val answer = ask("two") { copy(voiceId = "pt-br-x-gone", needsExactVoice = true) }

        assertTrue(answer() is Answer.VoiceMissing)
        assertEquals("what was being spoken goes on", listOf("one"), engine.queue.map { it.second })
    }
}

class SplitTextTest {

    private fun split(text: String) = splitText(text, 10).also {
        assertEquals(text, it.joinToString(""))
        assertTrue("too long: $it", it.all { part -> part.length in 1..10 })
    }

    @Test
    fun `a text that fits stays whole`() {
        assertEquals(listOf("0123456789"), split("0123456789"))
        assertEquals(listOf("a. b. c."), split("a. b. c."))
    }

    @Test
    fun `sentences are kept together before words are`() {
        assertEquals(listOf("One. Two. ", "Three four"), split("One. Two. Three four"))
        assertEquals(listOf("3.14 is ", "more than ", "3.15"), split("3.14 is more than 3.15"))
        assertEquals(listOf("一二三。", "四五六七八九十"), split("一二三。四五六七八九十"))
    }

    @Test
    fun `a word longer than the limit is cut, but never a character`() {
        assertEquals(listOf("aaaaaaaaaa", "aa"), split("a".repeat(12)))
        assertEquals(listOf("aaaaaaaaa", "😀a"), split("aaaaaaaaa😀a"))
    }
}
