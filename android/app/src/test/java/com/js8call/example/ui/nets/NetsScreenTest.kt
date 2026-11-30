package com.js8call.example.ui.nets

import android.app.Application
import android.content.DialogInterface.BUTTON_NEUTRAL
import android.content.DialogInterface.BUTTON_POSITIVE
import android.view.View
import android.widget.EditText
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import com.google.android.material.button.MaterialButton
import com.google.android.material.chip.Chip
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.textfield.TextInputLayout
import com.js8call.example.MainActivity
import com.js8call.example.R
import com.js8call.example.nets.NetSchedule
import com.js8call.example.nets.NetStore
import com.js8call.example.testing.AppScreens
import com.js8call.example.testing.AppScreens.dialog
import com.js8call.example.testing.AppScreens.find
import com.js8call.example.testing.AppScreens.hasText
import com.js8call.example.testing.AppScreens.idle
import com.js8call.example.testing.AppScreens.press
import com.js8call.example.testing.ShadowMapLibre
import com.js8call.example.testing.ShadowMapView
import com.js8call.example.testing.ShadowOfflineManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The Nets tab: the Net Switcher's schedule of nets, its between-nets setting and its on/off. */
@RunWith(RobolectricTestRunner::class)
@Config(
    instrumentedPackages = ["org.maplibre.android"],
    shadows = [ShadowMapLibre::class, ShadowMapView::class, ShadowOfflineManager::class]
)
class NetsScreenTest {
    private val app get() = ApplicationProvider.getApplicationContext<Application>()
    private val store get() = NetStore.of(app)

    @Before fun clean() = AppScreens.resetSingletons()

    private fun nets(s: ActivityScenario<MainActivity>) = AppScreens.open(s, R.id.navigation_nets).requireView()
    private fun switcher(v: View) = find<MaterialSwitch>(v).first()

    /** The dialog's text field labelled [hint]. */
    private fun field(box: View, hint: String) = find<TextInputLayout>(box).first { it.hint == hint }.editText!!

    private fun addNet(v: View, name: String, mhz: String, daysChip: String? = null) {
        find<MaterialButton>(v).first { it.text == v.context.getString(R.string.nets_add) }.performClick()
        idle()
        val d = dialog()
        val box = d.window!!.decorView
        field(box, v.context.getString(R.string.nets_f_name)).setText(name)
        field(box, v.context.getString(R.string.nets_f_freq)).setText(mhz)
        daysChip?.let { t -> find<Chip>(box).first { it.text == t }.performClick() }
        press(d, BUTTON_POSITIVE)
    }

    @Test fun theSwitcherNeedsANetFirst() = AppScreens.withApp { s ->
        val v = nets(s)
        switcher(v).isChecked = true
        idle()
        assertFalse(switcher(v).isChecked)
        assertFalse(store.enabled)
    }

    @Test fun aNetIsAddedAndTheSwitcherTurnsOn() = AppScreens.withApp { s ->
        var v = nets(s)
        addNet(v, "Regional net", "7.107", daysChip = v.context.getString(R.string.nets_weekdays))
        val n = store.nets().single()
        assertEquals("Regional net", n.name)
        assertEquals(7_107_000L, n.dialHz)
        assertEquals(31, n.days) // Monday to Friday
        v = nets(s)
        assertTrue(hasText(v, "Regional net"))
        switcher(v).isChecked = true
        idle()
        assertTrue(store.enabled)
    }

    @Test fun aBadFrequencyKeepsTheDialogOpen() = AppScreens.withApp { s ->
        val v = nets(s)
        addNet(v, "Bad", "not a number")
        assertTrue(dialog().isShowing)
        assertNotNull(field(dialog().window!!.decorView, v.context.getString(R.string.nets_f_freq)).error)
        assertTrue(store.nets().isEmpty())
    }

    @Test fun aPresetChipFillsTheFrequency() = AppScreens.withApp { s ->
        val v = nets(s)
        find<MaterialButton>(v).first { it.text == v.context.getString(R.string.nets_add) }.performClick()
        idle()
        val d = dialog()
        val box = d.window!!.decorView
        val freq = field(box, v.context.getString(R.string.nets_f_freq))
        find<Chip>(box).first { it.text.isNotBlank() && it.text[0].isDigit() }.performClick()
        assertTrue(freq.text.toString(), freq.text.toString().toDoubleOrNull() != null)
        press(d, BUTTON_POSITIVE)
        assertEquals(1, store.nets().size)
    }

    @Test fun aNetCanBeEditedAndDeleted() = AppScreens.withApp { s ->
        store.put(NetSchedule.Net("n1", "Old name", 14_078_000L, NetSchedule.EVERY_DAY, 600, 660))
        var v = nets(s)
        AppScreens.all(v).first { it.hasOnClickListeners() && hasText(it, "Old name") && it !is MaterialButton }.performClick()
        idle()
        val d = dialog()
        field(d.window!!.decorView, v.context.getString(R.string.nets_f_name)).setText("New name")
        press(d, BUTTON_POSITIVE)
        assertEquals("New name", store.nets().single().name)

        v = nets(s)
        AppScreens.all(v).first { it.hasOnClickListeners() && hasText(it, "New name") && it !is MaterialButton }.performClick()
        idle()
        press(dialog(), BUTTON_NEUTRAL)
        press(dialog(), BUTTON_POSITIVE)
        assertTrue(store.nets().isEmpty())
    }

    @Test fun betweenNetsFrequencyIsSaved() = AppScreens.withApp { s ->
        val v = nets(s)
        AppScreens.all(v).first { it.hasOnClickListeners() && hasText(it, v.context.getString(R.string.nets_home_stay)) }.performClick()
        idle()
        val d = dialog()
        find<EditText>(d.window!!.decorView).first().setText("3.578")
        press(d, BUTTON_POSITIVE)
        assertEquals(3_578_000L, store.home().dialHz)
    }

    @Test fun holdAfterABandChangeIsChosen() = AppScreens.withApp { s ->
        val v = nets(s)
        find<Chip>(v).first { it.text == v.context.getString(R.string.nets_hold_off) }.performClick()
        assertEquals(0, store.holdAfterBandChangeMin)
        find<Chip>(v).first { it.text.endsWith(" min") }.performClick()
        assertTrue(store.holdAfterBandChangeMin > 0)
    }
}
