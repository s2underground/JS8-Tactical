package com.js8call.example.ui

import android.app.Application
import androidx.preference.PreferenceManager
import androidx.test.core.app.ApplicationProvider
import com.js8call.example.model.DecodedMessage
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.util.ReflectionHelpers

/** Frame assembly and the saved decode list, through the view model the Monitor screen uses. */
@RunWith(RobolectricTestRunner::class)
class DecodeViewModelRobolectricTest {
    private val app get() = ApplicationProvider.getApplicationContext<Application>()
    private val prefs get() = PreferenceManager.getDefaultSharedPreferences(app)
    private lateinit var vm: DecodeViewModel

    @Before fun setUp() {
        vm = DecodeViewModel(app)
    }

    private fun texts(v: DecodeViewModel = vm) = v.decodes.value.orEmpty().map { it.text }
    private fun frame(text: String, type: Int, freq: Float = 1500f, snr: Int = -10) =
        vm.addDecode(utc = 1200, snr = snr, dt = 0.1f, freq = freq, text = text, type = type, quality = 1f, mode = 0)

    @Test fun aSingleFrameShowsAtOnce() {
        frame("KN4XYZ: CQ", FIRST or LAST)
        assertEquals(listOf("KN4XYZ: CQ"), texts())
    }

    @Test fun framesAreJoinedWhenTheLastArrives() {
        frame("KN4XYZ: N0CALL HELLO", FIRST)
        assertEquals(emptyList<String>(), texts())
        frame(" HOW ARE", 0, freq = 1504f)
        frame(" YOU", LAST, freq = 1497f, snr = -3)
        assertEquals(1, texts().size)
        assertTrue(texts().single(), texts().single().startsWith("KN4XYZ: N0CALL HELLO") && texts().single().endsWith("YOU"))
        assertEquals("last frame's SNR", -3, vm.decodes.value!!.single().snr)
    }

    @Test fun framesOnOtherFrequenciesAreKeptApart() {
        frame("AAA1: ONE", FIRST, freq = 1000f)
        frame("BBB2: TWO", FIRST, freq = 2000f)
        frame(" END2", LAST, freq = 2001f)
        frame(" END1", LAST, freq = 999f)
        assertEquals(2, texts().size)
        assertTrue(texts()[0], texts()[0].startsWith("BBB2: TWO"))
        assertTrue(texts()[1], texts()[1].startsWith("AAA1: ONE"))
    }

    @Test fun aNewFirstFrameReplacesAnUnfinishedMessage() {
        frame("AAA1: OLD", FIRST)
        frame("BBB2: NEW", FIRST, freq = 1502f)
        frame(" TAIL", LAST)
        assertEquals(1, texts().size)
        assertTrue(texts().single(), texts().single().startsWith("BBB2: NEW"))
    }

    @Test fun aSingleFrameClearsAnUnfinishedMessageAtItsFrequency() {
        frame("AAA1: OLD", FIRST)
        frame("CCC3: SHORT", FIRST or LAST)
        frame(" ORPHAN", LAST)
        assertEquals(2, texts().size)
        assertEquals("CCC3: SHORT", texts()[0])
    }

    @Test fun aLastFrameWithItsFirstMissedStillShows() {
        frame(" TAIL ONLY", LAST)
        assertEquals(listOf(" TAIL ONLY").map { it.trim() }, texts().map { it.trim() })
    }

    @Test fun anUnflaggedFrameWaitsForMore() {
        frame("MIDDLE", 0)
        assertEquals(emptyList<String>(), texts())
        frame(" END", LAST, freq = 1503f)
        assertEquals(1, texts().size)
    }

    @Test fun aCompoundCallHelperFrameBecomesTheSender() {
        frame("KN4XYZ EM73", FIRST)
        frame("<....>: N0CALL SNR?", LAST)
        assertEquals(listOf("KN4XYZ: N0CALL SNR?"), texts().map { it.trim() })
    }

    @Test fun aCompoundCallBeforeADirectedHeaderBecomesTheSender() {
        frame("KN4XYZ EM73", FIRST)
        frame("N0CALL SNR?", LAST)
        assertEquals(listOf("KN4XYZ: N0CALL SNR?"), texts().map { it.trim() })
    }

    @Test fun aGridLikeFirstFrameBeforeOrdinaryTextIsLeftAlone() {
        frame("KN4XYZ EM73", FIRST)
        frame("HELLO THERE FRIEND", LAST)
        assertTrue(texts().single(), texts().single().startsWith("KN4XYZ EM73"))
    }

    @Test fun anUnfinishedMessageShowsOnceItGoesStale() {
        frame("AAA1: NEVER ENDS", FIRST)
        // Age the buffered frame past the 90 s timeout.
        @Suppress("UNCHECKED_CAST")
        val buffers = ReflectionHelpers.getField<MutableMap<Int, Any>>(vm, "messageBuffers")
        buffers.values.forEach { ReflectionHelpers.setField(it, "firstTimestamp", System.currentTimeMillis() - 120_000L) }
        frame("BBB2: OTHER", FIRST or LAST, freq = 2500f)
        assertEquals(listOf("AAA1: NEVER ENDS", "BBB2: OTHER"), texts().map { it.trim() })
    }

    @Test fun ownSendsAreAddedButBlankOnesAreNot() {
        vm.addOutgoing("N0CALL: KN4XYZ HELLO", 1500f, 1200)
        vm.addOutgoing("   ", 1500f, 1200)
        assertEquals(listOf("N0CALL: KN4XYZ HELLO"), texts())
        assertTrue(vm.decodes.value!!.single().outgoing)
    }

    @Test fun filterClearCountAndExport() {
        frame("KN4XYZ: CQ CQ", FIRST or LAST)
        frame("W1AW: QST", FIRST or LAST, freq = 900f)
        vm.setFilter("qst")
        assertEquals(listOf("W1AW: QST"), texts())
        assertEquals("qst", vm.filterText.value)
        vm.setFilter(" ")
        assertEquals(2, texts().size)
        assertEquals(2, vm.getDecodeCount())
        val export = vm.exportDecodes().lines()
        assertEquals(2, export.size)
        assertTrue(export[0], export[0].endsWith("KN4XYZ: CQ CQ"))
        vm.clearDecodes()
        assertEquals(0, vm.getDecodeCount())
        assertEquals(emptyList<String>(), texts())
    }

    @Test fun heardCallsignsNewestFirstWithoutOwnSends() {
        frame("KN4XYZ: CQ", FIRST or LAST)
        frame("W1AW: QST", FIRST or LAST, freq = 900f)
        frame("KN4XYZ: AGAIN", FIRST or LAST, freq = 700f)
        vm.addOutgoing("N0CALL: HI", 1500f, 0)
        frame("no colon here", FIRST or LAST, freq = 600f)
        assertEquals(listOf("KN4XYZ", "W1AW"), vm.heardCallsigns())
        assertNull(vm.senderCallsign("ABC: x"))
        assertEquals("K1ABC/P", vm.senderCallsign("k1abc/p: hi"))
    }

    @Test fun savedDecodesComeBackWhenTheSettingIsOn() {
        prefs.edit().putBoolean("persist_decodes", true).commit()
        frame("KN4XYZ: CQ", FIRST or LAST)
        vm.addOutgoing("N0CALL: HI", 1500f, 0)
        vm.persistDecodesOnStop()
        val again = DecodeViewModel(app)
        again.loadPersistedDecodesIfEnabled()
        assertEquals(listOf("KN4XYZ: CQ", "N0CALL: HI"), texts(again))
        assertTrue(again.decodes.value!![1].outgoing)
        again.clearDecodes()
        again.loadPersistedDecodesIfEnabled()
        assertEquals("loaded once only", emptyList<String>(), texts(again))
    }

    @Test fun olderFilesSavedNewestFirstAreReadInOrder() {
        prefs.edit().putBoolean("persist_decodes", true).commit()
        File(app.filesDir, "decoded_messages.json").writeText(
            """[{"utc":2,"text":"NEW","timestamp":2000},{"utc":1,"text":"OLD","timestamp":1000},"junk"]"""
        )
        vm.loadPersistedDecodesIfEnabled()
        assertEquals(listOf("OLD", "NEW"), texts())
    }

    @Test fun aDamagedOrEmptyFileIsIgnored() {
        prefs.edit().putBoolean("persist_decodes", true).commit()
        val f = File(app.filesDir, "decoded_messages.json")
        f.writeText("{not json")
        vm.loadPersistedDecodesIfEnabled()
        assertEquals(emptyList<String>(), texts())
        f.writeText("   ")
        DecodeViewModel(app).apply {
            loadPersistedDecodesIfEnabled()
            assertEquals(emptyList<String>(), texts(this))
        }
        f.writeText("[]")
        DecodeViewModel(app).apply {
            loadPersistedDecodesIfEnabled()
            assertEquals(emptyList<String>(), texts(this))
        }
    }

    @Test fun withTheSettingOffNothingIsSavedAndAnOldFileIsDeleted() {
        val f = File(app.filesDir, "decoded_messages.json").apply { writeText("""[{"text":"OLD"}]""") }
        frame("KN4XYZ: CQ", FIRST or LAST)
        vm.loadPersistedDecodesIfEnabled()
        assertEquals(listOf("KN4XYZ: CQ"), texts())
        vm.persistDecodesOnStop()
        assertTrue(!f.exists())
    }

    private companion object {
        const val FIRST = 1
        const val LAST = 2
    }
}
