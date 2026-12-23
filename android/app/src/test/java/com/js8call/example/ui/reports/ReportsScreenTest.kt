package com.js8call.example.ui.reports

import android.app.Application
import android.content.DialogInterface.BUTTON_POSITIVE
import android.os.Looper
import android.view.View
import android.widget.EditText
import android.widget.TextView
import androidx.preference.PreferenceManager
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import com.google.android.material.button.MaterialButton
import com.google.android.material.chip.Chip
import com.google.android.material.materialswitch.MaterialSwitch
import com.js8call.example.MainActivity
import com.js8call.example.R
import com.js8call.example.reports.ReportStore
import com.js8call.example.testing.AppScreens
import com.js8call.example.testing.AppScreens.dialog
import com.js8call.example.testing.AppScreens.find
import com.js8call.example.testing.AppScreens.hasText
import com.js8call.example.testing.AppScreens.idle
import com.js8call.example.testing.AppScreens.press
import com.js8call.example.testing.ShadowMapLibre
import com.js8call.example.testing.ShadowMapView
import com.js8call.example.testing.ShadowOfflineManager
import com.js8call.example.ui.TransmitViewModel
import com.js8call.example.util.argBundle
import java.time.Duration
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** The report editor and list. The editor promises it shows exactly what goes on air: held to that here. */
@RunWith(RobolectricTestRunner::class)
@Config(
    instrumentedPackages = ["org.maplibre.android"],
    shadows = [ShadowMapLibre::class, ShadowMapView::class, ShadowOfflineManager::class]
)
class ReportsScreenTest {
    private val app get() = ApplicationProvider.getApplicationContext<Application>()
    private val store get() = ReportStore.of(app)
    private val queued get() = TransmitViewModel.of(app).queue.value.orEmpty().map { it.message.text }

    @Before fun clean() {
        AppScreens.resetSingletons()
        PreferenceManager.getDefaultSharedPreferences(app).edit().putString("callsign", "N0CALL").putString("grid", "FN31").commit()
    }

    /** Lets the editor's save-as-you-type (debounced) happen. */
    private fun saveSettles() = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(2))

    private fun editor(s: ActivityScenario<MainActivity>, id: String? = null): View =
        AppScreens.open(s, R.id.navigation_report_edit, id?.let { argBundle("id", it) }).requireView()

    private fun chip(v: View, text: String) = find<Chip>(v).first { it.text.toString() == text }
    private fun preview(v: View) =
        find<TextView>(v).first { it.typeface == android.graphics.Typeface.MONOSPACE && it !is EditText }.text.toString()

    @Test fun aReportIsBuiltSavedAndSentExactlyAsPreviewed() = AppScreens.withApp { s ->
        val v = editor(s)
        val title = find<EditText>(v).first()
        title.setText("Morning check-in")
        chip(v, "CHECKIN").performClick()
        idle()
        chip(v, "GOOD").performClick()
        chip(v, "@ALLCALL").performClick()
        idle()
        saveSettles()

        val shown = preview(v)
        assertTrue(shown, shown.startsWith("@ALLCALL") && "GOOD" in shown)
        val saved = store.list().single()
        assertEquals("Morning check-in", saved.title)
        assertEquals("CHECKIN", saved.kind)
        assertEquals("@ALLCALL", saved.to)

        find<MaterialButton>(v).first { it.text == v.context.getString(R.string.reports_send_now) }.performClick()
        idle()
        press(dialog(), BUTTON_POSITIVE)
        AppScreens.idleUntil(3_000) { queued.isNotEmpty() }
        assertEquals("what goes on air is what was previewed", listOf(shown), queued)
        assertTrue(store.get(saved.id)!!.lastSentMs != null)
    }

    @Test fun aBlankReportIsNotSent() = AppScreens.withApp { s ->
        val v = editor(s)
        find<MaterialButton>(v).first { it.text == v.context.getString(R.string.reports_send_now) }.performClick()
        idle()
        assertTrue(queued.isEmpty())
    }

    @Test fun asMessageExplainsWhereItLands() = AppScreens.withApp { s ->
        val v = editor(s)
        val sw = find<MaterialSwitch>(v).first { it.text == v.context.getString(R.string.reports_as_message) }
        sw.isChecked = true
        chip(v, "@ALLCALL").performClick()
        idle()
        saveSettles()
        assertTrue(store.list().single().asMessage)
    }

    @Test fun duplicateAndDelete() = AppScreens.withApp { s ->
        val v = editor(s)
        find<EditText>(v).first().setText("Patrol report")
        saveSettles()
        val original = store.list().single()
        find<MaterialButton>(v).first { it.text == v.context.getString(R.string.reports_duplicate) }.performClick()
        idle()
        assertEquals(2, store.list().size)
        assertTrue(store.list().any { it.id != original.id && "Patrol report" in it.title })

        val v2 = editor(s, original.id)
        find<MaterialButton>(v2).first { it.text == v2.context.getString(R.string.reports_delete) }.performClick()
        idle()
        press(dialog(), BUTTON_POSITIVE)
        assertNull(store.get(original.id))
    }

    @Test fun everyReportKindBuildsItsForm() = AppScreens.withApp { s ->
        val v = editor(s)
        for (kind in com.js8call.example.reports.Reports.ALL) {
            chip(v, kind.tag).performClick()
            idle()
            kind.fields.forEach { f -> assertTrue("${kind.tag}: ${f.label}", hasText(v, f.label.uppercase())) } // labels show in capitals
            find<EditText>(v).drop(2).forEach { it.setText("X") }
            saveSettles() // the preview redraws once typing pauses
            assertTrue("${kind.tag} preview: ${preview(v)}", preview(v).contains(kind.tag))
        }
    }

    @Test fun theListShowsReportsAndOpensThem() = AppScreens.withApp { s ->
        val d = store.create()
        store.put(d.copy(title = "Supply run", to = "@TEAM"))
        val v = AppScreens.open(s, R.id.navigation_reports).requireView()
        assertTrue(hasText(v, "Supply run"))
        find<MaterialButton>(v).first { it.text == v.context.getString(R.string.reports_new) }.performClick()
        idle()
        assertEquals(2, store.list().size)
    }
}
