package com.js8call.example.ui

import android.app.Application
import android.content.DialogInterface.BUTTON_POSITIVE
import android.content.Intent
import android.net.Uri
import androidx.core.content.IntentCompat
import androidx.fragment.app.DialogFragment
import androidx.preference.EditTextPreference
import androidx.preference.Preference
import androidx.preference.PreferenceFragmentCompat
import androidx.preference.PreferenceGroup
import androidx.preference.PreferenceManager
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import com.js8call.example.MainActivity
import com.js8call.example.R
import com.js8call.example.testing.AppScreens
import com.js8call.example.testing.AppScreens.idle
import com.js8call.example.testing.ShadowMapLibre
import com.js8call.example.testing.ShadowMapView
import com.js8call.example.testing.ShadowOfflineManager
import com.js8call.example.ui.traffic.TrafficViewModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog

@RunWith(RobolectricTestRunner::class)
@Config(
    instrumentedPackages = ["org.maplibre.android"],
    shadows = [ShadowMapLibre::class, ShadowMapView::class, ShadowOfflineManager::class]
)
class SettingsScreenTest {
    private val app get() = ApplicationProvider.getApplicationContext<Application>()
    private val prefs get() = PreferenceManager.getDefaultSharedPreferences(app)

    @Before fun clean() = AppScreens.resetSingletons()

    private fun settings(s: ActivityScenario<MainActivity>) = AppScreens.open(s, R.id.navigation_settings) as PreferenceFragmentCompat

    private fun all(g: PreferenceGroup): List<Preference> = (0 until g.preferenceCount).flatMap { i ->
        val p = g.getPreference(i)
        listOf(p) + if (p is PreferenceGroup) all(p) else emptyList()
    }

    @Test fun callsignIsSavedTrimmedAndUpperCase() = AppScreens.withApp { s ->
        val f = settings(s)
        val call = f.findPreference<EditTextPreference>("callsign")!!
        call.callChangeListener("  kn4xyz/p ")
        idle()
        assertEquals("KN4XYZ/P", prefs.getString("callsign", null))
        assertEquals("KN4XYZ/P", call.text)
    }

    @Test fun everySettingOpensWithoutCrashing() = AppScreens.withApp { s ->
        val keys = all(settings(s).preferenceScreen).filter { it.isVisible && it.isEnabled && it.key != null }.map { it.key }
        assertTrue("settings found: ${keys.size}", keys.size > 20)
        var f = settings(s)
        for (key in keys) {
            if (AppScreens.currentDestination(s) != R.id.navigation_settings) f = settings(s)
            val p = f.findPreference<Preference>(key) ?: continue
            if (!p.isVisible || !p.isEnabled) continue
            p.performClick()
            idle()
            // Close whatever opened: preference dialogs are DialogFragments, the rest are plain dialogs.
            s.onActivity { a ->
                a.supportFragmentManager.fragments.flatMap {
                    listOf(it) + it.childFragmentManager.fragments +
                        it.childFragmentManager.fragments.flatMap { c -> c.childFragmentManager.fragments }
                }
                    .filterIsInstance<DialogFragment>().forEach { it.dismissAllowingStateLoss() }
            }
            ShadowDialog.getLatestDialog()?.takeIf { it.isShowing }?.dismiss()
            idle()
        }
    }

    private fun name(id: Int?) = id?.let { app.resources.getResourceEntryName(it) }

    @Test fun openLibrary() = AppScreens.withApp { s ->
        settings(s).findPreference<Preference>("open_library")!!.performClick()
        idle()
        assertEquals("navigation_library", name(AppScreens.currentDestination(s)))
    }

    @Test fun openAiOnlyOnceAiIsOn() = AppScreens.withApp { s ->
        val f = settings(s)
        // "Open AI" depends on the AI switch: greyed out until it is on.
        assertFalse(f.findPreference<Preference>("open_ai")!!.isEnabled)
        f.findPreference<androidx.preference.SwitchPreferenceCompat>("ai_enabled")!!.isChecked = true
        idle()
        val open = f.findPreference<Preference>("open_ai")!!
        assertTrue(open.isEnabled)
        open.performClick()
        idle()
        assertEquals("navigation_ai", name(AppScreens.currentDestination(s)))
    }

    @Test fun clearingHistoryAsksFirst() = AppScreens.withApp { s ->
        TrafficViewModel.of(app).loadDemo()
        idle()
        settings(s).findPreference<Preference>("history_clear")!!.performClick()
        idle()
        AppScreens.press(AppScreens.dialog(), BUTTON_POSITIVE)
        AppScreens.idleUntil(2_000) { TrafficViewModel.of(app).historySizeBytes() == 0L }
        assertEquals(0L, TrafficViewModel.of(app).historySizeBytes())
    }

    /**
     * The report a user sends from Settings → Share diagnostics must not carry personal details:
     * no callsign, no grid finer than 4 characters (the maintainer's rule: no PII in bug reports).
     */
    @Test fun sharedDiagnosticsHaveNoCallsignOrFineGrid() = AppScreens.withApp { s ->
        prefs.edit().putString("callsign", "KN4XYZ").putString("grid", "FN31ab12").commit()
        TrafficViewModel.of(app).loadDemo()
        idle()
        settings(s).findPreference<Preference>("diagnostics_share")!!.performClick()
        var chooser: Intent? = null
        assertTrue(
            "report shared",
            AppScreens.idleUntil(20_000) {
                while (true) {
                    val i = shadowOf(app).nextStartedActivity ?: break
                    if (i.action == Intent.ACTION_CHOOSER) chooser = i
                }
                chooser != null
            }
        )
        val send = IntentCompat.getParcelableExtra(chooser!!, Intent.EXTRA_INTENT, Intent::class.java)!!
        val text = if (IntentCompat.getParcelableExtra(send, Intent.EXTRA_STREAM, Uri::class.java) != null) {
            java.io.File(app.cacheDir, "diagnostics/js8-tactical-diagnostics.txt").readText()
        } else {
            send.getStringExtra(Intent.EXTRA_TEXT)!!
        }
        assertTrue(text, text.contains("Personal details removed"))
        assertFalse("callsign in the report", text.contains("KN4XYZ"))
        assertFalse("fine grid in the report", text.contains("FN31pr", ignoreCase = true))
        assertTrue("4-character grid kept", text.contains("FN31"))
    }
}
