package com.tts

import android.media.session.MediaController
import android.media.session.MediaSessionManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 29)
class AudioFocusControllerTest {

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val losses = LinkedBlockingQueue<String>()
    private val focus = AudioFocusController(context, losses::add)

    @After
    fun release() {
        focus.release()
        instrumentation.uiAutomation.dropShellPermissionIdentity()
    }

    /** What the screen of a car would control. */
    private fun activeSession(): MediaController? {
        instrumentation.uiAutomation
            .adoptShellPermissionIdentity("android.permission.MEDIA_CONTENT_CONTROL")
        return context.getSystemService(MediaSessionManager::class.java)
            .getActiveSessions(null)
            .find { it.packageName == context.packageName }
    }

    @Test
    fun theSessionIsActiveWhileSpeakingAndCanStopIt() {
        assertNull(activeSession())

        focus.request()
        activeSession()!!.transportControls.stop()
        assertEquals("media_stop", losses.poll(5, TimeUnit.SECONDS))

        focus.release()
        assertNull(activeSession())
    }

    @Test
    fun anotherPlayerTakesTheAudioAway() {
        focus.request()
        AudioFocusController(context) {}.run {
            request()
            release()
        }

        assertEquals("audio_focus_transient_loss", losses.poll(5, TimeUnit.SECONDS))
    }
}
