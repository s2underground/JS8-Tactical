package com.js8call.example.screenshot

import android.app.Application
import android.text.SpannableString
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.widget.EditText
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.preference.PreferenceManager
import androidx.test.core.app.ApplicationProvider
import com.js8call.example.MainActivity
import com.js8call.example.testing.AppScreens
import com.js8call.example.testing.AppScreens.idle
import com.js8call.example.testing.ShadowMapLibre
import com.js8call.example.testing.ShadowMapView
import com.js8call.example.testing.ShadowOfflineManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog

/** "Sanitized for screenshots": what the screen shows, and that the app's own text never changes. */
@RunWith(RobolectricTestRunner::class)
@Config(
    instrumentedPackages = ["org.maplibre.android"],
    shadows = [ShadowMapLibre::class, ShadowMapView::class, ShadowOfflineManager::class]
)
class ScreenshotModeTest {
    private val app get() = ApplicationProvider.getApplicationContext<Application>()
    private val prefs get() = PreferenceManager.getDefaultSharedPreferences(app)

    @Before fun setUp() {
        AppScreens.resetSingletons()
        prefs.edit().putString("callsign", "Q1ME").putString("grid", "FN31").commit()
        ScreenshotMode.init(app)
    }

    private fun turn(on: Boolean) {
        prefs.edit().putBoolean(ScreenshotMode.PREF_ENABLED, on).commit()
        idle()
    }

    /** What a text view shows on screen (its layout's text), not what [TextView.getText] returns. */
    private fun shown(tv: TextView): String =
        tv.layout?.text?.toString() ?: tv.transformationMethod?.getTransformation(tv.text, tv).toString()

    @Test fun offByDefaultAndOffShowsTheRealText() {
        assertFalse(ScreenshotMode.enabled)
        assertEquals("Q1ABC: GRID FN31", ScreenshotMode.text("Q1ABC: GRID FN31"))
    }

    @Test fun onShowsAliasesAndHidesGrids() {
        turn(true)
        val shown = ScreenshotMode.text("Q1ABC: GRID FN31")
        assertTrue(shown, shown.matches(Regex("Q\\d[A-Z]{3}: GRID XX00")))
        // The same station, the same alias.
        assertEquals(shown, ScreenshotMode.text("Q1ABC: GRID FN31"))
        turn(false)
        assertEquals("Q1ABC: GRID FN31", ScreenshotMode.text("Q1ABC: GRID FN31"))
    }

    @Test fun aliasesSurviveTurningOffAndOnButNotNewAliases() {
        turn(true)
        val first = ScreenshotMode.text("Q1ABC")
        turn(false)
        turn(true)
        assertEquals(first, ScreenshotMode.text("Q1ABC"))
        ScreenshotMode.newAliases(app)
        idle()
        assertNotEquals(first, ScreenshotMode.text("Q1ABC"))
    }

    @Test fun styledTextKeepsItsSpansInPlace() {
        turn(true)
        val text = SpannableString("From Q1ABC now")
        val span = ForegroundColorSpan(0xFFFF0000.toInt())
        text.setSpan(span, 5, 10, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        val shown = ScreenshotMode.text(text) as Spanned
        assertNotEquals(text.toString(), shown.toString())
        assertEquals(text.length, shown.length)
        assertEquals(5, shown.getSpanStart(span))
        assertEquals(10, shown.getSpanEnd(span))
        assertEquals(shown.toString().substring(5, 10), shown.subSequence(5, 10).toString())
    }

    @Test fun textNotNeedingChangesIsReturnedAsIs() {
        turn(true)
        val text = SpannableString("@GHOSTNET SNR -10")
        assertSame(text, ScreenshotMode.text(text))
    }

    @Test fun screensAndDialogsShowAliasesButKeepTheirRealText() {
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup().visible()
        try {
            val a = controller.get()
            idle()
            val content = a.findViewById<android.view.ViewGroup>(android.R.id.content)
            val label = TextView(a).apply { text = "Q1ABC heard Q2XYZ" }
            val box = EditText(a).apply {
                setText("Q1ABC HELLO")
                hint = "To Q1ABC"
            }
            content.addView(label)
            content.addView(box)
            idle()
            assertEquals("Q1ABC heard Q2XYZ", shown(label))

            turn(true)
            val alias = ScreenshotMode.text("Q1ABC")
            assertEquals("$alias heard ${ScreenshotMode.text("Q2XYZ")}", shown(label))
            // The app reads, copies and sends the real text.
            assertEquals("Q1ABC heard Q2XYZ", label.text.toString())
            // What is being typed stays as typed; the hint is masked.
            assertEquals("Q1ABC HELLO", box.text.toString())
            assertEquals("To $alias", box.hint.toString())

            // A dialog opened while it is on (its own window).
            AlertDialog.Builder(a).setTitle("Message").setMessage("From Q1ABC at FN31").show()
            idle()
            val dialog = ShadowDialog.getLatestDialog() as AlertDialog
            val message = dialog.findViewById<TextView>(android.R.id.message)!!
            assertEquals("From $alias at XX00", shown(message))
            assertEquals("From Q1ABC at FN31", message.text.toString())
            dialog.dismiss()
            idle()

            // A bottom sheet built in code, as the JS8-Training scenario controls and many pickers are.
            val sheet = com.google.android.material.bottomsheet.BottomSheetDialog(a)
            val row = TextView(a).apply { text = "Q2XYZ relays to Q1ABC" }
            sheet.setContentView(android.widget.LinearLayout(a).apply { addView(row) })
            sheet.show()
            idle()
            assertEquals("${ScreenshotMode.text("Q2XYZ")} relays to $alias", shown(row))
            sheet.dismiss()
            idle()

            // Text set later is masked too, and turning it off brings everything back.
            label.text = "Q2XYZ"
            idle()
            assertEquals(ScreenshotMode.text("Q2XYZ"), shown(label))
            turn(false)
            assertEquals("Q2XYZ", shown(label))
            assertEquals("To Q1ABC", box.hint.toString())
        } finally {
            controller.pause().stop().destroy()
        }
    }
}
