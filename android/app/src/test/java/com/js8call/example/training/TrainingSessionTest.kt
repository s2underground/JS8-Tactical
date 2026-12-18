package com.js8call.example.training

import android.app.Application
import android.os.Looper
import androidx.preference.PreferenceManager
import androidx.test.core.app.ApplicationProvider
import com.js8call.example.testing.AppScreens
import java.time.Duration
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/** The bundled sample scenario played end to end into a stand-in for the engine service's receive path. */
@RunWith(RobolectricTestRunner::class)
class TrainingSessionTest {
    private val app get() = ApplicationProvider.getApplicationContext<Application>()
    private val frames = mutableListOf<ScenarioPlayer.Output.Frame>()
    private val tunes = mutableListOf<Long>()
    private val radio = object : TrainingSession.Radio {
        override fun frame(frame: ScenarioPlayer.Output.Frame) {
            frames += frame
        }

        override fun tune(dialHz: Long) {
            tunes += dialHz
        }
    }

    @Before fun clean() {
        AppScreens.resetSingletons()
        // Playback follows the looper's clock, which the test moves.
        val base = 1_700_000_000_000L
        TrainingSession.clock = { base + android.os.SystemClock.uptimeMillis() }
    }

    @After fun off() {
        TrainingSession.detach()
        TrainingSession.clock = { System.currentTimeMillis() }
    }

    private fun advance(ms: Long) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))

    @Test fun theSampleScenarioPlaysToTheEnd() {
        val scenario = ScenarioLibrary.find(app, "ice-storm-ridge")
        assertNotNull(scenario)
        TrainingSession.select(app, scenario!!)
        val prefs = PreferenceManager.getDefaultSharedPreferences(app)
        assertEquals("Q0YOU", prefs.getString("callsign", null))
        assertTrue(prefs.getString("my_groups", "")!!.contains("@GHOSTNET"))

        TrainingSession.attach(app, radio)
        assertEquals(listOf(7_078_000L), tunes)
        TrainingSession.setSpeed(60.0)
        TrainingSession.play()

        // The welcome note pauses playback until it is closed.
        advance(2_000)
        assertEquals("Welcome", TrainingSession.note.value?.title)
        assertFalse(TrainingSession.state.value!!.playing)
        assertTrue(frames.isEmpty())
        TrainingSession.dismissNote()

        // Other notes come up as the scenario reaches them; close each as it shows.
        repeat(120) {
            advance(500)
            if (TrainingSession.note.value != null) TrainingSession.dismissNote()
        }
        val s = TrainingSession.state.value!!
        assertTrue(s.finished)
        assertFalse(s.wantPlaying)
        assertNull(TrainingSession.note.value)
        assertTrue(frames.any { it.text.startsWith("Q1ABC: @GHOSTNET MSG") })
        assertEquals(listOf(7_078_000L, 3_578_000L), tunes)
        assertEquals(scenario.events.count { it is Scenario.Event.Note }, TrainingSession.notesSoFar().size)
    }

    @Test fun nothingPlaysWithTheReceiverOff() {
        TrainingSession.select(app, ScenarioLibrary.find(app, "ice-storm-ridge")!!)
        TrainingSession.play()
        advance(60_000)
        assertTrue(frames.isEmpty())
        assertFalse(TrainingSession.state.value!!.playing)
        assertTrue(TrainingSession.state.value!!.wantPlaying)
    }
}
