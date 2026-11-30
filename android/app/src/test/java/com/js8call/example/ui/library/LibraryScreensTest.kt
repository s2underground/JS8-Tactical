package com.js8call.example.ui.library

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import android.widget.EditText
import android.widget.TextView
import androidx.core.os.bundleOf
import androidx.test.core.app.ApplicationProvider
import com.google.android.material.button.MaterialButton
import com.google.android.material.chip.Chip
import com.js8call.example.R
import com.js8call.example.library.GuideText
import com.js8call.example.library.Library
import com.js8call.example.prop.Band
import com.js8call.example.testing.AppScreens
import com.js8call.example.testing.AppScreens.all
import com.js8call.example.testing.AppScreens.find
import com.js8call.example.testing.AppScreens.hasText
import com.js8call.example.testing.AppScreens.idle
import com.js8call.example.testing.ShadowMapLibre
import com.js8call.example.testing.ShadowMapView
import com.js8call.example.testing.ShadowOfflineManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(
    instrumentedPackages = ["org.maplibre.android"],
    shadows = [ShadowMapLibre::class, ShadowMapView::class, ShadowOfflineManager::class]
)
class LibraryScreensTest {
    private val guides get() = Library.all(ApplicationProvider.getApplicationContext())

    @Test fun libraryListsGuidesAndSearches() = AppScreens.withApp { s ->
        val v = AppScreens.open(s, R.id.navigation_library).requireView()
        guides.forEach { assertTrue("lists ${it.meta.title}", hasText(v, it.meta.title)) }
        assertTrue(hasText(v, "REFERENCE MANUALS"))

        val search = find<EditText>(v).first()
        search.setText("qqqq nothing like this")
        idle()
        assertTrue(hasText(v, "Nothing found"))

        search.setText("dipole")
        idle()
        val shown = guides.filter { hasText(v, it.meta.title) }
        assertTrue("dipole matches something", shown.isNotEmpty())
        assertTrue("search narrows the list", shown.size < guides.size)
        assertFalse(hasText(v, "REFERENCE MANUALS"))
    }

    @Test fun tappingAGuideOpensIt() = AppScreens.withApp { s ->
        val v = AppScreens.open(s, R.id.navigation_library).requireView()
        val first = guides.first()
        val card = all(v).first { c -> c.hasOnClickListeners() && c !is MaterialButton && hasText(c, first.meta.title) }
        card.performClick()
        idle()
        assertEquals(R.id.navigation_guide, AppScreens.currentDestination(s))
    }

    @Test fun everyGuideOpensAndDrawsEveryBlock() = AppScreens.withApp { s ->
        guides.forEach { g ->
            val v = AppScreens.open(s, R.id.navigation_guide, bundleOf(GuideFragment.ARG_ID to g.meta.id)).requireView()
            assertTrue("${g.meta.id} title", hasText(v, g.meta.title))
            g.blocks.filterIsInstance<GuideText.Block.Heading>().forEach { assertTrue("${g.meta.id}: ${it.text}", hasText(v, it.text)) }
            val diagrams = find<DiagramView>(v)
            assertEquals("${g.meta.id} diagrams", g.blocks.count { it is GuideText.Block.Diagram }, diagrams.size)
            diagrams.forEach(::draw)
        }
    }

    @Test fun unknownGuideSaysSo() = AppScreens.withApp { s ->
        val v = AppScreens.open(s, R.id.navigation_guide, bundleOf(GuideFragment.ARG_ID to "no-such-guide")).requireView()
        assertTrue(hasText(v, "isn't in this version"))
    }

    /** Where each app link should land (AppLinks: "prop" is a view on the Map tab, "radio" is Monitor). */
    private val appTargets = mapOf(
        "traffic" to R.id.navigation_traffic, "team" to R.id.navigation_team, "map" to R.id.navigation_map,
        "prop" to R.id.navigation_map, "radio" to R.id.navigation_monitor, "digest" to R.id.navigation_digest,
        "settings" to R.id.navigation_settings, "library" to R.id.navigation_library, "reports" to R.id.navigation_reports
    )

    @Test fun guideLinksAndAppLinksGoWhereTheySay() = AppScreens.withApp { s ->
        var checked = 0
        guides.forEach { g ->
            g.blocks.forEach { b ->
                val (label, wantDest, wantGuide) = when (b) {
                    is GuideText.Block.GuideLink -> Triple(b.label, R.id.navigation_guide, b.guideId)

                    is GuideText.Block.AppLink -> if (b.target ==
                        "gps-time"
                    ) {
                        return@forEach
                    } else {
                        Triple(b.label, appTargets.getValue(b.target), null)
                    }

                    else -> return@forEach
                }
                val v = AppScreens.open(s, R.id.navigation_guide, bundleOf(GuideFragment.ARG_ID to g.meta.id)).requireView()
                find<MaterialButton>(v).first { it.text.toString().endsWith(" $label") }.performClick()
                idle()
                assertEquals("${g.meta.id}: \"$label\"", name(wantDest), name(AppScreens.currentDestination(s)))
                if (wantGuide != null) {
                    var shown: String? = null
                    s.onActivity { a ->
                        shown =
                            AppScreens.host(a).childFragmentManager.primaryNavigationFragment?.arguments?.getString(GuideFragment.ARG_ID)
                    }
                    assertEquals("${g.meta.id}: \"$label\"", wantGuide, shown)
                }
                checked++
            }
        }
        assertTrue("links checked: $checked", checked >= 20)
    }

    @Test fun backButtonLeavesTheGuide() = AppScreens.withApp { s ->
        AppScreens.open(s, R.id.navigation_library)
        val v = AppScreens.open(s, R.id.navigation_guide, bundleOf(GuideFragment.ARG_ID to guides.first().meta.id)).requireView()
        find<MaterialButton>(v).first { "Library" in it.text.toString() }.performClick()
        idle()
        assertEquals(R.id.navigation_library, AppScreens.currentDestination(s))
    }

    @Test fun everyAppTargetAGuideCanUseIsOpenable() {
        GuideText.APP_TARGETS.forEach { assertTrue(it, AppLinks.known(it)) }
    }

    @Test fun everyDiagramDraws() = AppScreens.withApp { s ->
        s.onActivity { a ->
            (GuideText.DIAGRAMS + "not-a-diagram").forEach { id ->
                val d = DiagramView(a, id)
                draw(d)
                assertTrue(id, d.contentDescription.isNotBlank())
            }
        }
    }

    // ----------------------------------------------------------------- calculators

    private fun calc(id: String, band: Band? = null, check: (View) -> Unit) = AppScreens.withApp { s ->
        s.onActivity { a -> check(CalcViews.create(a, id, band)) }
    }

    private fun result(v: View) = find<TextView>(v).last { it !is EditText }.text.toString()

    @Test fun bandCalculators() {
        for (id in listOf("dipole", "efhw", "vertical", "nvis", "wavelength")) {
            calc(id) { v ->
                assertTrue(id, result(v).startsWith("At "))
                val freq = find<EditText>(v).single()
                freq.setText("14.078")
                assertTrue("$id typed", result(v).startsWith("At 14.078 MHz"))
                freq.setText("99")
                assertTrue("$id out of range", result(v).startsWith("Pick a band"))
                find<Chip>(v).first { it.text == Band.B20.label }.performClick()
                assertTrue("$id chip", result(v).startsWith("At ${String.format(java.util.Locale.US, "%.3f", Band.B20.mhz)}"))
            }
        }
    }

    @Test fun dipoleLengthsAreRight() = calc("dipole", Band.B40) { v ->
        find<EditText>(v).single().setText("7.078")
        // 468 / 7.078 = 66.1 ft total, 33.1 ft a leg.
        assertTrue(result(v), "66.1" in result(v) && "33.1" in result(v))
    }

    @Test fun feedlineCalculator() = calc("feedline") { v ->
        assertTrue(result(v), "dB loss" in result(v))
        val (length, power) = find<EditText>(v)
        length.setText("0")
        assertEquals("Enter length and power.", result(v))
        length.setText("100")
        power.setText("100")
        val rg8x = result(v)
        find<Chip>(v).first { it.text == "RG-58" || it.text.toString().contains("58") }.performClick()
        assertNotEquals("coax changes the loss", rg8x, result(v))
        find<Chip>(v).first { it.text == Band.B10.label }.performClick()
        assertTrue(result(v), Band.B10.label in result(v))
    }

    @Test fun rfCalculator() = calc("rf", Band.B40) { v ->
        val offset = find<EditText>(v).single()
        for ((hz, area) in listOf("300" to "below", "750" to "heartbeat", "1500" to "traffic area", "2800" to "above")) {
            offset.setText(hz)
            assertTrue("$hz → $area: ${result(v)}", area in result(v))
        }
        offset.setText("9000")
        assertTrue(result(v).startsWith("Enter an offset"))
        offset.setText("1500")
        find<Chip>(v).first { it.text == Band.B20.label }.performClick()
        assertTrue(result(v), "Dial 14.0" in result(v))
    }

    @Test fun swrCalculator() = calc("swr") { v ->
        val swr = find<EditText>(v).single()
        for ((value, verdict) in listOf("1.2" to "Excellent", "1.8" to "Fine", "2.5" to "tuner", "5" to "Too high")) {
            swr.setText(value)
            assertTrue("$value: ${result(v)}", verdict in result(v))
        }
        swr.setText("0.5")
        assertTrue(result(v).startsWith("Enter an SWR"))
    }

    @Test fun airtimeCalculatorAndUnknownCalculator() {
        calc("airtime") { v ->
            find<EditText>(v).single().setText("")
            assertEquals("Type a message.", result(v))
            find<EditText>(v).single().setText("W1AW HELLO")
        }
        calc("no-such-calc") { v -> assertTrue((v as TextView).text.contains("no-such-calc")) }
    }

    private fun name(id: Int?) = id?.let {
        ApplicationProvider.getApplicationContext<android.content.Context>().resources.getResourceEntryName(it)
    }

    private fun draw(d: View) {
        val w = View.MeasureSpec.makeMeasureSpec(900, View.MeasureSpec.EXACTLY)
        d.measure(w, View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
        d.layout(0, 0, d.measuredWidth, maxOf(1, d.measuredHeight))
        d.draw(Canvas(Bitmap.createBitmap(900, maxOf(1, d.measuredHeight), Bitmap.Config.ARGB_8888)))
    }
}
