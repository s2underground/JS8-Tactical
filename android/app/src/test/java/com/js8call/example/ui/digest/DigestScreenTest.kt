package com.js8call.example.ui.digest

import android.app.Application
import android.content.DialogInterface
import android.content.Intent
import android.net.Uri
import android.view.View
import android.widget.RadioButton
import androidx.appcompat.app.AlertDialog
import androidx.core.content.IntentCompat
import androidx.preference.PreferenceManager
import androidx.test.core.app.ApplicationProvider
import com.google.android.material.button.MaterialButton
import com.google.android.material.checkbox.MaterialCheckBox
import com.google.android.material.chip.Chip
import com.js8call.example.R
import com.js8call.example.ai.AiModels
import com.js8call.example.testing.AppScreens
import com.js8call.example.testing.AppScreens.all
import com.js8call.example.testing.AppScreens.find
import com.js8call.example.testing.AppScreens.hasText
import com.js8call.example.testing.AppScreens.idle
import com.js8call.example.testing.ShadowMapLibre
import com.js8call.example.testing.ShadowMapView
import com.js8call.example.testing.ShadowOfflineManager
import com.js8call.example.ui.traffic.TrafficViewModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog

/** The Digest screen over the app's demo traffic (stations, team messages, reports, a relay request). */
@RunWith(RobolectricTestRunner::class)
@Config(
    instrumentedPackages = ["org.maplibre.android"],
    shadows = [ShadowMapLibre::class, ShadowMapView::class, ShadowOfflineManager::class]
)
class DigestScreenTest {
    private val app get() = ApplicationProvider.getApplicationContext<Application>()
    private val demoCalls = listOf("KN4XYZ", "AC4LT", "N0DEF", "W4QRP", "KF4MNO")

    @Before fun clean() = AppScreens.resetSingletons()

    private fun digest(
        aiOn: Boolean = false,
        block: (androidx.test.core.app.ActivityScenario<com.js8call.example.MainActivity>, View) -> Unit
    ) {
        PreferenceManager.getDefaultSharedPreferences(app).edit().putBoolean(AiModels.PREF_ENABLED, aiOn).commit()
        AppScreens.withApp { s ->
            TrafficViewModel.of(app).loadDemo()
            idle()
            block(s, AppScreens.open(s, R.id.navigation_digest).requireView())
        }
    }

    private fun nextStarted(): Intent? = shadowOf(app).nextStartedActivity

    @Test fun showsTheDemoTraffic() = digest { _, v ->
        assertTrue("some demo station appears", demoCalls.any { hasText(v, it) })
        assertTrue("several cards", all(v).count { it is android.widget.LinearLayout } > 5)
    }

    @Test fun windowChipsRebuildTheDigest() = digest { _, v ->
        for (label in listOf("6 h", "3 days", "7 days", "24 h")) {
            find<Chip>(v).first { it.text == label }.performClick()
            idle()
            assertTrue(label, find<Chip>(v).first { it.text == label }.isChecked)
        }
        assertTrue(demoCalls.any { hasText(v, it) })
    }

    @Test fun tappingAStationLineOpensItsTraffic() = digest { s, v ->
        val line = all(v).firstOrNull { it.hasOnClickListeners() && it.contentDescription?.contains("Open ") == true }
        assertNotNull("a station line to tap", line)
        line!!.performClick()
        idle()
        assertEquals(R.id.navigation_traffic, AppScreens.currentDestination(s))
    }

    @Test fun shareSendsTheDigestText() = digest { _, v ->
        find<MaterialButton>(v).first { it.text == "Share" }.performClick()
        val chooser = nextStarted()
        assertNotNull(chooser)
        val send = IntentCompat.getParcelableExtra(chooser!!, Intent.EXTRA_INTENT, Intent::class.java)!!
        assertEquals(Intent.ACTION_SEND, send.action)
        assertTrue(send.getStringExtra(Intent.EXTRA_TEXT)!!.isNotBlank())
    }

    /** Runs Export → Share with the given choices and returns the exported text. */
    private fun export(v: View, sanitized: Boolean, raw: Boolean): String {
        find<MaterialButton>(v).first { it.text == v.context.getString(R.string.export_button) }.performClick()
        idle()
        val dialog = ShadowDialog.getLatestDialog() as AlertDialog
        val box = dialog.window!!.decorView
        if (sanitized) find<MaterialCheckBox>(box).single().isChecked = true
        if (raw) find<RadioButton>(box).first { it.text.startsWith(v.context.getString(R.string.export_raw)) }.isChecked = true
        dialog.getButton(DialogInterface.BUTTON_NEUTRAL).performClick()
        var sent: Intent? = null
        val other = mutableListOf<String>()
        val done = AppScreens.idleUntil {
            while (true) {
                val i = nextStarted() ?: break
                if (i.action == Intent.ACTION_CHOOSER) sent = i else other += i.toString()
            }
            sent != null
        }
        assertTrue("export shared (other activities started: $other)", done)
        val send = IntentCompat.getParcelableExtra(sent!!, Intent.EXTRA_INTENT, Intent::class.java)!!
        val uri = IntentCompat.getParcelableExtra(send, Intent.EXTRA_STREAM, Uri::class.java)
        return if (uri != null) {
            java.io.File(app.cacheDir, "exports").listFiles()!!.single().readText()
        } else {
            send.getStringExtra(Intent.EXTRA_TEXT)!!
        }
    }

    @Test fun exportKeepsCallsignsUnlessSanitized() = digest { _, v ->
        val plain = export(v, sanitized = false, raw = false)
        assertTrue("plain export names stations", demoCalls.any { it in plain })
        val clean = export(v, sanitized = true, raw = false)
        demoCalls.forEach { assertFalse("sanitized export leaks $it", it in clean) }
        assertTrue(clean, "STATION-" in clean)
    }

    @Test fun rawLogExportIsSanitizedToo() = digest { _, v ->
        val clean = export(v, sanitized = true, raw = true)
        demoCalls.forEach { assertFalse("sanitized raw log leaks $it", it in clean) }
    }

    @Test fun withAiOnTheOverviewCardShowsAndLinksToAi() = digest(aiOn = true) { s, v ->
        assertTrue(hasText(v, v.context.getString(R.string.ai_overview_title)))
        // No model on a test machine: the card says so and offers the AI settings.
        val open = find<MaterialButton>(v).firstOrNull { it.text == v.context.getString(R.string.settings_ai_open) }
            ?: find<MaterialButton>(v).first { it.text == v.context.getString(R.string.ai_button) }
        open.performClick()
        idle()
        assertEquals(R.id.navigation_ai, AppScreens.currentDestination(s))
    }
}
