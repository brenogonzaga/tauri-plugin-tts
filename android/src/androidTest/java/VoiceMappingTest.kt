package com.tts

import android.speech.tts.TextToSpeech
import android.speech.tts.Voice
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** The voices Android really reports, turned into the [VoiceInfo] the plugin works with. */
@RunWith(AndroidJUnit4::class)
class VoiceMappingTest {

    private lateinit var engine: TextToSpeech
    private lateinit var installed: List<Voice>
    private val voices get() = installed.map(VoiceInfo::from)

    @Before
    fun initializeEngine() {
        val ready = CountDownLatch(1)
        engine = TextToSpeech(InstrumentationRegistry.getInstrumentation().targetContext) {
            if (it == TextToSpeech.SUCCESS) ready.countDown()
        }
        assertTrue("no speech engine on this device", ready.await(30, TimeUnit.SECONDS))
        installed = engine.voices.orEmpty().toList()
        assertTrue("the engine has no voices", installed.isNotEmpty())
    }

    @After
    fun shutdownEngine() = engine.shutdown()

    @Test
    fun voicesKeepTheFieldsSelectionDependsOn() {
        for (voice in voices) {
            assertTrue("empty id", voice.id.isNotEmpty())
            assertTrue("no language for ${voice.id}", voice.languageTag.isNotEmpty())
            assertTrue("no name for ${voice.id}", voice.displayName().isNotEmpty())
        }
    }

    @Test
    fun listedVoicesExistOnceAndLocalOnesComeFirst() {
        val listed = VoiceCatalog.listable(voices, null)

        assertTrue(installed.map { it.name }.containsAll(listed.map { it.id }))
        assertEquals(listed.size, listed.distinctBy { it.id }.size)
        assertEquals(listed.sortedBy { it.requiresNetwork }, listed)
    }

    @Test
    fun filteringByALanguageKeepsItsVoices() {
        val sample = VoiceCatalog.listable(voices, null).first()
        val matches = VoiceCatalog.listable(voices, sample.languageTag.substringBefore("-"))

        assertTrue(matches.contains(sample))
    }
}
